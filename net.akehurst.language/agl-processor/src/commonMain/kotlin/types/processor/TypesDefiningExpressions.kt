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

package net.akehurst.language.types.processor

import net.akehurst.language.expressions.api.*
import net.akehurst.language.types.api.MethodDefinition
import net.akehurst.language.types.api.MethodDefinitionResolved
import net.akehurst.language.types.api.PropertyDeclaration
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.MethodDefinitionDerivedSimple
import net.akehurst.language.types.asm.PropertyDeclarationDerived
import net.akehurst.language.types.asm.PropertyDeclarationStored
import net.akehurst.language.types.asm.TypeParameterReference
import net.akehurst.language.types.asm.viewsAsSupertype

/**
 * Issue #84 (TE1-TE10, David 29 Dec 2026): the defining expressions of the types DSL, derivations ('drv p: T = e'), initialisers of stored
 * properties ('val p: T = e') and method bodies ('fun f(x: T): R = e'), as text; helpers to find them, parse them and walk them.
 */
object TypesDefiningExpressions {

    private val parsed = mutableMapOf<String, Expression?>()

    /** the expression [text] parsed (cached), null if it does not parse */
    fun parse(text: String): Expression? = parsed.getOrPut(text) {
        val res = net.akehurst.language.agl.Agl.registry.agl.expressions.processor!!.process(text)
        if (res.allIssues.errors.isEmpty()) res.asm else null
    }

    /** the declaration a resolved view was made from */
    fun declarationOf(p: PropertyDeclaration): PropertyDeclaration = (p as? PropertyDeclarationResolved)?.original?.let { declarationOf(it) } ?: p
    fun declarationOf(m: MethodDefinition): MethodDefinition = (m as? MethodDefinitionResolved)?.original?.let { declarationOf(it) } ?: m

    /** the derivation of a derived property, null if it has none (implemented by a Kotlin mapping, TE8) */
    fun derivationOf(p: PropertyDeclaration): String? = (declarationOf(p) as? PropertyDeclarationDerived)?.expression?.takeIf { it.isNotBlank() }

    /** the initialiser of a stored property, null if it has none */
    fun initialiserOf(p: PropertyDeclaration): String? = (declarationOf(p) as? PropertyDeclarationStored)?.initialiser

    /** the body of a method, null if it has none (implemented by a Kotlin mapping) */
    fun bodyOf(m: MethodDefinition): String? = (declarationOf(m) as? MethodDefinitionDerivedSimple)?.body

    /** the defining expression of a member (a property or method declaration), null if none */
    fun expressionOf(member: Any): String? = when (member) {
        is PropertyDeclaration -> derivationOf(member) ?: initialiserOf(member)
        is MethodDefinition -> bodyOf(member)
        else -> null
    }

    /** the expressions directly inside [e] */
    fun subExpressions(e: Expression): List<Expression> = when (e) {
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

    /**
     * The names read on the object the expression is evaluated on: a bare name that is not a variable bound inside [e]
     * (by a lambda or a block), and the first property or method after '\$self'. Inside the body of a 'with' the current object changes,
     * so its bare names are not counted. Conservative: every branch counts.
     */
    fun sameObjectReads(e: Expression, bound: Set<String> = emptySet()): Set<String> = when (e) {
        is RootExpression -> when {
            e.isSelf || e.isNothing || e.name.startsWith("$") || e.name in bound -> emptySet()
            else -> setOf(e.name)
        }
        is NavigationExpression -> {
            val start = e.start
            val first = e.parts.firstOrNull()
            val selfMember = when {
                start is RootExpression && start.isSelf && first is PropertyCall -> setOf(first.propertyName)
                start is RootExpression && start.isSelf && first is MethodCall -> setOf(first.methodName)
                else -> emptySet()
            }
            selfMember + subExpressions(e).flatMap { sameObjectReads(it, bound) }
        }
        is LambdaExpression -> sameObjectReads(e.expression, bound + e.variables.ifEmpty { listOf("it") })
        is StatementBlockExpression -> {
            val names = bound + e.assignment.map { it.lhsName }
            e.assignment.flatMap { sameObjectReads(it.rhs, names) }.toSet() + sameObjectReads(e.expression, names)
        }
        is WithExpression -> sameObjectReads(e.withContext, bound)
        else -> subExpressions(e).flatMap { sameObjectReads(it, bound) }.toSet()
    }

    /** true if [e] reads '.\$identity', '.\$qualifiedIdentity' or '.\$qualifiedPath' (W9 b: a key does not use the identity) */
    private val IDENTITY_PROPERTIES = setOf("\$identity", "\$qualifiedIdentity", "\$qualifiedPath")

    fun readsIdentity(e: Expression): Boolean = when {
        e is RootExpression && e.name in IDENTITY_PROPERTIES -> true
        e is NavigationExpression && e.parts.any { it is PropertyCall && it.propertyName in IDENTITY_PROPERTIES } -> true
        else -> subExpressions(e).any { readsIdentity(it) }
    }

    /** true if '\$self' is used in [e] other than to read a property or call a method on it (W9: 'drv idn k: List<T> = List(\$self)') */
    fun usesSelfAsValue(e: Expression): Boolean = when (e) {
        is RootExpression -> e.isSelf
        is NavigationExpression -> {
            val start = e.start
            val selfStart = start is RootExpression && start.isSelf && e.parts.firstOrNull().let { it is PropertyCall || it is MethodCall }
            (selfStart.not() && usesSelfAsValue(start)) || subExpressions(e).drop(1).any { usesSelfAsValue(it) }
        }
        else -> subExpressions(e).any { usesSelfAsValue(it) }
    }

    private val VariableAssignmentStatement.lhsName: String get() = this.variable.name

    /** the type [td] with its own type parameters as type arguments */
    fun selfTypeOf(td: TypeDefinition): TypeInstance = td.type(td.typeParameters.map { TypeParameterReference(td, it.name).asTypeArgument }, false)

    /**
     * W15 (ii), TE4, K2 (round-4 recheck), A6: the initialisers that run when an object of [td] is created, in order: those of the
     * supertypes first (each supertype's, in its order; a diamond once), then the type's own in written order. A redefinition takes the
     * place of the inherited declaration; an initialiser runs only if the run-time declaration of its property in [td] is the one that has it.
     * Gives (property name, run-time declaration) for each property that has an initialiser.
     */
    fun initialiserOrder(td: TypeDefinition): List<Pair<String, PropertyDeclarationStored>> {
        val visited = mutableSetOf<TypeDefinition>()
        fun order(t: TypeDefinition): LinkedHashMap<String, PropertyDeclaration> {
            val seen = LinkedHashMap<String, PropertyDeclaration>()
            if (visited.add(t).not()) return seen
            t.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.forEach { st ->
                order(st).forEach { (n, d) -> if (n !in seen) seen[n] = d }
            }
            t.property.forEach { p -> seen[p.name.value] = p }
            return seen
        }
        return order(td).mapNotNull { (n, d) ->
            (declarationOf(d) as? PropertyDeclarationStored)?.takeIf { null != it.initialiser }?.let { Pair(n, it) }
        }
    }

    /**
     * true if the initialiser of [p] (in the run order [order]) reads a constructor parameter, directly or through an initialised property
     * that does (DP46c): every name it reads that is not an initialised property of the order is a parameter
     */
    fun dependsOnParameter(p: PropertyDeclarationStored, order: List<Pair<String, PropertyDeclarationStored>>, visiting: Set<PropertyDeclarationStored> = emptySet()): Boolean {
        val e = p.initialiser?.let { parse(it) } ?: return false
        val initialised = order.associate { it.first to it.second }
        return sameObjectReads(e).any { n ->
            val q = initialised[n]
            when {
                null == q -> true
                q === p || q in visiting -> false
                else -> dependsOnParameter(q, order, visiting + p)
            }
        }
    }

    /**
     * W15 (viii), DP47a, K1 (round-4 recheck): the inherited declarations of member [name] of [td] that remain once every declaration that
     * another inherited one redefines is left out, each with the views of its owner from [td] (type arguments applied). Empty if [td]
     * declares the member itself. [own] gives the declaration of the member in a type, or null.
     */
    fun inheritedRunTimeDeclarations(td: StructuredType, own: (TypeDefinition) -> Any?): List<Pair<Any, Set<String>>> {
        if (null != own(td)) return emptyList()
        val visited = mutableSetOf<TypeDefinition>()
        fun candidates(t: TypeDefinition): List<Pair<Any, TypeDefinition>> = t.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.flatMap { st ->
            when {
                visited.add(st).not() -> emptyList()
                else -> own(st)?.let { listOf(Pair(it, st)) } ?: candidates(st)
            }
        }
        val all = mutableListOf<Pair<Any, TypeDefinition>>()
        candidates(td).forEach { c -> if (all.none { it.first === c.first }) all.add(c) }
        val remaining = all.filter { (_, owner) -> all.none { (_, o2) -> o2 != owner && o2.conformsTo(owner) } }
        val self = selfTypeOf(td)
        return remaining.map { (d, owner) -> Pair(d, self.viewsAsSupertype(owner).map { it.signature(null, 0) }.toSet()) }
    }
}
