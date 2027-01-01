/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.ExpressionExt.freeVariables
import net.akehurst.language.expressions.asm.groupedByPrecedence
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.m2mTransform.api.RuleWhen

/**
 * A 'related'/'mapped' call in a 'when' (Boolean 'when', item 11, David 28 Dec 2026).
 *
 * @param binds A2: the call stands alone or is joined only by 'and', so it binds the bare variable given for its target domain
 * @param negative A3: the call is under an odd number of 'not'
 * @param allowed A6: the call is an operand of 'and', 'or', 'not' or parentheses only (else a static ERROR)
 */
internal class WhenCallSite(val call: RuleWhen, val binds: Boolean, val negative: Boolean, val allowed: Boolean)

internal object M2mWhenCalls {

    const val AND = "and"
    const val OR = "or"
    const val NOT = "not"

    /** every 'related'/'mapped' call in the 'when' expression [expr], left to right */
    fun sites(expr: Expression?): List<WhenCallSite> {
        val found = mutableListOf<WhenCallSite>()
        fun walk(e: Expression, binds: Boolean, negative: Boolean, allowed: Boolean) {
            when (e) {
                is RuleWhen -> found.add(WhenCallSite(e, binds && allowed, negative, allowed))
                is GroupExpression -> walk(e.expression, binds, negative, allowed)
                is PrefixExpression -> when (e.operator) {
                    NOT -> walk(e.expression, false, negative.not(), allowed)
                    else -> walk(e.expression, false, negative, false)
                }

                is InfixExpression -> when (val g = e.groupedByPrecedence) {
                    is InfixExpression -> when {
                        1 == g.operators.size && AND == g.operators[0] -> g.expressions.forEach { walk(it, binds, negative, allowed) }
                        1 == g.operators.size && OR == g.operators[0] -> g.expressions.forEach { walk(it, false, negative, allowed) }
                        else -> g.expressions.forEach { walk(it, false, negative, false) }
                    }

                    else -> walk(g, binds, negative, allowed)
                }

                else -> subExpressions(e).forEach { walk(it, false, negative, false) }
            }
        }
        expr?.let { walk(it, true, false, true) }
        return found
    }

    /** the free variables of [e], also where it has 'related'/'mapped' calls (those of their arguments) */
    fun freeVariables(e: Expression): List<String> = when {
        hasCall(e).not() -> e.freeVariables
        else -> subExpressions(e).flatMap { freeVariables(it) }
    }

    /** the variables named in the calls of [n] (those a binding call may bind among them) */
    internal fun callVariables(n: WhenNode): List<String> = when (n) {
        is WhenNode.Atom -> if (hasCall(n.expression)) freeVariables(n.expression) else emptyList()
        is WhenNode.Not -> callVariables(n.child)
        is WhenNode.And -> callVariables(n.left) + callVariables(n.right)
        is WhenNode.Or -> callVariables(n.left) + callVariables(n.right)
    }

    /** whether an expression (not a call) in [n] reads one of [vars] */
    internal fun readsUnbound(n: WhenNode, vars: Set<String>): Boolean = vars.isNotEmpty() && when (n) {
        is WhenNode.Atom -> hasCall(n.expression).not() && freeVariables(n.expression).any { it in vars }
        is WhenNode.Not -> readsUnbound(n.child, vars)
        is WhenNode.And -> readsUnbound(n.left, vars) || readsUnbound(n.right, vars)
        is WhenNode.Or -> readsUnbound(n.left, vars) || readsUnbound(n.right, vars)
    }

    /**
     * A7: the value of the 'when' [expr] in a guard, with Kleene logic: a call is unknown (null), and so is an expression with a variable
     * that is not in [bound]; other expressions are given by [evaluate]
     */
    fun kleene(expr: Expression, bound: Set<String>, evaluate: (Expression) -> Boolean): Boolean? {
        fun k(n: WhenNode): Boolean? = when (n) {
            is WhenNode.Atom -> when {
                hasCall(n.expression) -> null
                freeVariables(n.expression).all { it.startsWith("$") || it in bound } -> evaluate(n.expression)
                else -> null
            }

            is WhenNode.Not -> k(n.child)?.not()
            is WhenNode.And -> when (val l = k(n.left)) {
                false -> false
                else -> when (val r = k(n.right)) {
                    false -> false
                    else -> if (true == l && true == r) true else null
                }
            }

            is WhenNode.Or -> when (val l = k(n.left)) {
                true -> true
                else -> when (val r = k(n.right)) {
                    true -> true
                    else -> if (false == l && false == r) false else null
                }
            }
        }
        return k(WhenNode.of(expr))
    }

    /** true if [expr] has a 'related'/'mapped' call anywhere in it */
    fun hasCall(expr: Expression?): Boolean = when (expr) {
        null -> false
        is RuleWhen -> true
        else -> subExpressions(expr).any { hasCall(it) }
    }

    /** the expressions directly inside [e] (for a 'related'/'mapped' call: the expressions of its arguments) */
    fun subExpressions(e: Expression): List<Expression> = when (e) {
        is RuleWhen -> e.ruleArgument.map { it.expression } + e.domainArgument.map { it.expression }
        is GroupExpression -> listOf(e.expression)
        is PrefixExpression -> listOf(e.expression)
        is InfixExpression -> e.expressions
        is CastExpression -> listOf(e.expression)
        is TypeTestExpression -> listOf(e.expression)
        is NavigationExpression -> listOf(e.start) + e.parts.flatMap { p ->
            when (p) {
                is MethodCall -> p.arguments
                is IndexOperation -> p.indices
                else -> emptyList()
            }
        }

        is CreateObjectExpression -> (e.constructorArguments + e.propertyAssignments).map { it.rhs }
        is CreateTupleExpression -> e.propertyAssignments.map { it.rhs }
        is OnExpression -> listOf(e.expression) + e.propertyAssignments.map { it.rhs }
        is FunctionCall -> e.arguments
        is LambdaExpression -> listOf(e.expression)
        is StatementBlockExpression -> e.assignment.map { it.rhs } + e.expression
        is WithExpression -> listOf(e.withContext, e.expression)
        is WhenExpression -> listOfNotNull(e.subject) + e.options.flatMap { listOf(it.condition, it.expression) } + e.elseOption.expression
        is TernaryConditionExpression -> listOf(e.condition, e.trueExpression, e.falseExpression)
        else -> emptyList()
    }
}

/** a 'when' as a tree of 'and', 'or', 'not' over atoms (a call, or an expression without calls), for its evaluation (A5, A8) */
internal sealed class WhenNode {
    /** @param binds A2: a call that binds the bare variable given for its target domain */
    class Atom(val expression: Expression, val binds: Boolean) : WhenNode()
    class Not(val child: WhenNode) : WhenNode()
    class And(val left: WhenNode, val right: WhenNode) : WhenNode()
    class Or(val left: WhenNode, val right: WhenNode) : WhenNode()

    companion object {
        fun of(expr: Expression): WhenNode = of(expr, true)

        private fun of(e: Expression, binds: Boolean): WhenNode = when {
            e is RuleWhen -> Atom(e, binds)
            M2mWhenCalls.hasCall(e).not() -> Atom(e, false)
            e is GroupExpression -> of(e.expression, binds)
            e is PrefixExpression && M2mWhenCalls.NOT == e.operator -> Not(of(e.expression, false))
            e is InfixExpression -> when (val g = e.groupedByPrecedence) {
                is InfixExpression -> when {
                    1 == g.operators.size && M2mWhenCalls.AND == g.operators[0] -> And(of(g.expressions[0], binds), of(g.expressions[1], binds))
                    1 == g.operators.size && M2mWhenCalls.OR == g.operators[0] -> Or(of(g.expressions[0], false), of(g.expressions[1], false))
                    else -> Atom(g, false) // A6: a call in another position, an ERROR of the semantic analysis
                }

                else -> of(g, binds)
            }

            else -> Atom(e, false) // A6: a call in another position, an ERROR of the semantic analysis
        }
    }
}

/**
 * the value of (part of) a 'when': A5, an ERROR is neither true nor false, and 'not' keeps it;
 * B2, enforce: WAIT, the answer is not known yet as a binding that has not run yet could still build a partner;
 * nested waits (1'): UNKNOWN, a call about an ancestor binding met in the pre-evaluation of a unit, which takes no part in it
 */
internal enum class WhenValue { TRUE, FALSE, ERROR, WAIT, UNKNOWN }

/** a step of the evaluation of a [WhenNode] (see M2mTransformInterpreterCombined.executeWhenInternal) */
internal class WhenFrame(val node: WhenNode, val evcIn: EvaluationContext) {
    var phase = 0

    /** for 'and' / 'or': the value of the left operand */
    var left = WhenValue.TRUE
}
