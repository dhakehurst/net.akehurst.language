/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */
package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.GroupExpression
import net.akehurst.language.expressions.api.InfixExpression
import net.akehurst.language.expressions.api.PrefixExpression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2MTransformRelation
import net.akehurst.language.m2mTransform.api.PropertyTemplateRhs
import net.akehurst.language.m2mTransform.api.RuleWhen

/**
 * MT-Q35 (David 26 Dec 2026): in check mode the 'when' of a relation is a precondition on the values of the source domains
 * (every domain but the checked one, MT-Q34), so it is evaluated before the checked domain is matched.
 * A variable of the 'when' must then get its value from the source domains: from a rule parameter, a source domain's variable,
 * a source template that binds it ('p == v', a named object template 'v:T { }', a named gap 'v:...'), or, for a 'when' call,
 * an argument of the call that is only that variable (the call finds it).
 * Otherwise (e.g. the variable of the checked domain, or a variable that could only be found by inverting an expression of a
 * source template) the relation cannot be checked in that direction: the interpreter reports one ERROR and skips the relation there.
 */
object M2mCheckDirection {

    /**
     * the variables of the 'when' of [rule] that have no value when it is checked towards [checked];
     * [alsoBound] are names that have values already (e.g. the domain variables a 'where' call gives arguments for)
     */
    fun problems(rule: M2MTransformRelation, checked: DomainReference, alsoBound: Set<String> = emptySet()): List<String> {
        val w = rule.when_ ?: return emptyList()
        // only names that are variables of the rule (others, e.g. 'E' of an enum literal 'E.A', are not values a domain gives)
        val ruleVariables = mutableSetOf<String>()
        ruleVariables.addAll(rule.parameters.map { it.name.value })
        ruleVariables.addAll(rule.pivot.map { it.name.value })
        rule.domainSignature.forEach { ruleVariables.add(it.variable.name.value) }
        rule.domainTemplate.forEach { bindIn(it.rhs, ruleVariables) }

        val sourceBound = mutableSetOf<String>()
        sourceBound.addAll(alsoBound)
        sourceBound.addAll(rule.parameters.map { it.name.value })
        rule.domainSignature.filter { it.domainRef != checked }.forEach { sourceBound.add(it.variable.name.value) }
        rule.domainTemplate.filter { it.domainRef != checked }.forEach { bindIn(it.rhs, sourceBound) }
        val bindingCalls = M2mWhenCalls.sites(w).filter { it.binds }.map { it.call }
        val (used, boundByCall) = whenVariables(w, bindingCalls)
        sourceBound.addAll(boundByCall)
        return used.filter { it in ruleVariables && it !in sourceBound }.distinct()
    }

    /** the text of the ERROR for [variables] of [rule] towards [checked] */
    fun message(rule: M2MTransformRelation, checked: DomainReference, variables: List<String>): String {
        val vs = variables.joinToString(", ") { "'$it'" }
        val have = if (variables.size == 1) "has" else "have"
        return "Relation '${rule.name.value}' cannot be checked towards domain '${checked.value}': its 'when' uses $vs, which $have no value before domain '${checked.value}' is matched."
    }

    /** the variables a 'when' uses, and those that a 'when' call binds (an argument that is only a variable) */
    private fun whenVariables(e: Expression, bindingCalls: List<RuleWhen>): Pair<List<String>, List<String>> = when (e) {
        is RuleWhen -> {
            // A2: a call under 'not' or 'or' binds nothing; a bare variable given to it matches any value
            val binds = bindingCalls.any { it === e }
            val bound = mutableListOf<String>()
            val used = mutableListOf<String>()
            e.domainArgument.forEach { a ->
                val ex = a.expression
                when {
                    ex is RootExpression && plainVariable(ex) -> if (binds) bound.add(ex.name)
                    else -> used.addAll(whenVariables(ex, bindingCalls).first)
                }
            }
            e.ruleArgument.forEach { a -> used.addAll(whenVariables(a.expression, bindingCalls).first) }
            Pair(used, bound)
        }

        is InfixExpression -> e.expressions.map { whenVariables(it, bindingCalls) }.let { l -> Pair(l.flatMap { it.first }, l.flatMap { it.second }) }
        is GroupExpression -> whenVariables(e.expression, bindingCalls)
        is PrefixExpression -> whenVariables(e.expression, bindingCalls)
        else -> Pair(M2mWhenCalls.freeVariables(e).filterNot { it.startsWith("$") }, emptyList())
    }

    private fun plainVariable(e: RootExpression) = M2mEnforceDirection.plainVariable(e)
    private fun bindIn(rhs: PropertyTemplateRhs, bound: MutableSet<String>) = M2mEnforceDirection.bindIn(rhs, bound)
}
