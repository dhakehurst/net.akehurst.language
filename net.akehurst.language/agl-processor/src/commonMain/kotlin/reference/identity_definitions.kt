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

package net.akehurst.language.reference.asm

import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.FunctionCall
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.PropertyDeclaration
import net.akehurst.language.types.api.SingletonType
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.ValueType

/** identity design rule 1: where an identity is unique */
enum class IdentityDefinitionKind {
    /** 'globally-identify T by e': unique in the domain */
    GLOBAL,

    /** 'identify T by e' or 'idn' properties: unique under the uniqueness parent (rule 6) */
    SCOPED
}

/**
 * One declared identity (identity design v5.1, rule 1; Part I Definition of Idf).
 * Definitions are told apart by declaration, not by text: compare them with '===' only (this class does not override equals).
 */
class IdentityDefinition(
    /** the type that declares the definition; objects are compared and indexed under it */
    val declaringType: TypeDefinition,
    val kind: IdentityDefinitionKind,
    /** 'e' of the line that declares it; null when the definition is given only by 'idn' properties */
    val expression: Expression?,
    /** the 'idn' properties of [declaringType] (also inherited ones, supertypes first, Q18); empty if none */
    val idnProperties: List<PropertyDeclaration>,
    /** 'shared T' or 'identify shared T by e' (rule 8) */
    val shared: Boolean,
    /** the types S of the 'scope S { identify T by e }' blocks that declare it (rule 6); empty for top-level lines, 'idn' and 'globally-identify' */
    val scopeFor: List<TypeDefinition>,
    /** the declarations (lines, or the 'idn' properties) that give it, for messages */
    val declarations: List<Any>
) {
    /**
     * the same declaration (rule 1: definitions are told apart by declaration): the same object, or the definition of the same declaring type
     * in another table of the same domain (a table is built per references definition, e.g. by an accessor-mutator and by semantic analysis)
     */
    fun sameAs(other: IdentityDefinition): Boolean = this === other || this.declaringType === other.declaringType

    /** the properties of the object itself that it reads (directly, or the 'idn' properties), which may not be written after construction (rule 3) */
    val readProperties: Set<String> by lazy {
        idnProperties.map { it.name.value }.toSet() + (expression?.let { net.akehurst.language.types.processor.TypesDefiningExpressions.sameObjectReads(it) } ?: emptySet())
    }

    override fun toString(): String = "identity of ${declaringType.qualifiedName.value}" + (expression?.let { " by ${it.asString()}" } ?: " by idn ${idnProperties.joinToString { it.name.value }}")
}

/** a static problem found while building the identity definitions (identity design Part C); the semantic analyser reports it */
class IdentityDefinitionProblem(
    val kind: Kind,
    /** the declaration it is about (a line, or the type when it has no line) */
    val location: Any?,
    val message: String
) {
    enum class Kind {
        /** identity on a 'value' type or a singleton */
        ON_VALUE_OR_SINGLETON,

        /** 'idn' properties and a line whose expression is not exactly those properties */
        IDN_AND_LINE_DIFFER,

        /** two supertypes with different definitions, the type declares none */
        TWO_SUPERTYPE_DEFINITIONS,

        /** one type with lines of different expressions (several 'scope' blocks, top-level and 'globally-identify') */
        DIFFERENT_EXPRESSIONS
    }
}

/**
 * An 'identify' or 'globally-identify' line whose type is resolved: [scopeFor] is the S of the 'scope S { }' block it is in, null at top level
 * and for 'globally-identify'.
 */
class IdentityLine(
    val type: TypeDefinition,
    val kind: IdentityDefinitionKind,
    val expression: Expression,
    val scopeFor: TypeDefinition?,
    val shared: Boolean,
    val declaration: Any
)

/**
 * The identity definitions of the types of one domain (identity design v5.1, rule 1): at most one per data or interface type,
 * declared on the type or inherited. Without a references file only 'idn' properties give one ([lines] empty).
 */
class IdentityDefinitions(
    lines: List<IdentityLine>,
    /** the types of 'shared T' lines (rule 8): T and its subtypes are shared, no new definition */
    private val sharedTypes: List<TypeDefinition> = emptyList()
) {

    private val _linesByType: Map<TypeDefinition, List<IdentityLine>> = lines.groupBy { it.type }
    private val _definition = mutableMapOf<TypeDefinition, IdentityDefinition?>()
    private val _visiting = mutableSetOf<TypeDefinition>()
    private val _problems = mutableListOf<IdentityDefinitionProblem>()
    private val _problemTypes = mutableSetOf<TypeDefinition>()

    init {
        // problems of lines on types that cannot have an identity, which definitionFor never visits
        for ((type, ls) in _linesByType) {
            if (type is ValueType || type is SingletonType) {
                ls.forEach { problem(type, IdentityDefinitionProblem.Kind.ON_VALUE_OR_SINGLETON, it.declaration, "'${type.name.value}' is a ${if (type is ValueType) "'value' type" else "singleton"}, it cannot have an identity") }
            }
        }
    }

    /**
     * rule 8: objects of [type] are shared (parts of one when their qualified identities are equal): its definition is declared 'identify shared',
     * or [type] or a supertype is named by a 'shared T' line
     */
    fun isShared(type: TypeDefinition): Boolean = true == definitionFor(type)?.shared || conformsToShared(type, mutableSetOf())

    private fun conformsToShared(type: TypeDefinition, seen: MutableSet<TypeDefinition>): Boolean = when {
        !seen.add(type) -> false
        sharedTypes.any { it === type } -> true
        else -> type.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.any { conformsToShared(it, seen) }
    }

    /** the problems found so far; call [definitionFor] for every type of interest (or [checkAll]) first */
    val problems: List<IdentityDefinitionProblem> get() = _problems

    /** builds the definitions of [types], so that [problems] holds the problems of all of them */
    fun checkAll(types: Iterable<TypeDefinition>) {
        types.forEach { definitionFor(it) }
    }

    /** the identity definition of [type] (rule 1), declared on it or inherited; null if it has none (or a problem prevents it) */
    fun definitionFor(type: TypeDefinition): IdentityDefinition? = when {
        _definition.containsKey(type) -> _definition[type]
        type !is DataType && type !is InterfaceType -> null
        _visiting.contains(type) -> null // a supertype cycle is reported by the types analyser
        else -> {
            _visiting.add(type)
            val d = computeFor(type)
            _visiting.remove(type)
            _definition[type] = d
            d
        }
    }

    private fun problem(type: TypeDefinition, kind: IdentityDefinitionProblem.Kind, location: Any?, message: String) {
        _problemTypes.add(type)
        _problems.add(IdentityDefinitionProblem(kind, location, message))
    }

    private fun computeFor(type: TypeDefinition): IdentityDefinition? {
        val st = type as StructuredType
        val ownLines = _linesByType[type] ?: emptyList()
        val ownIdn = st.property.filter { it.isIdentity }
        val allIdn = idnInOrder(type)
        val inherited = type.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.mapNotNull { definitionFor(it) }
            .fold(mutableListOf<IdentityDefinition>()) { acc, d -> if (acc.none { it === d }) acc.add(d); acc }
        return when {
            ownLines.isNotEmpty() || ownIdn.isNotEmpty() -> ownDefinition(type, ownLines, allIdn, inherited)
            inherited.isEmpty() -> null
            1 == inherited.size -> inherited[0]
            else -> {
                problem(
                    type, IdentityDefinitionProblem.Kind.TWO_SUPERTYPE_DEFINITIONS, type,
                    "'${type.name.value}' inherits different identity definitions (${inherited.joinToString { "from '${it.declaringType.name.value}'" }}), it must declare its own"
                )
                null
            }
        }
    }

    private fun ownDefinition(type: TypeDefinition, ownLines: List<IdentityLine>, allIdn: List<PropertyDeclaration>, inherited: List<IdentityDefinition>): IdentityDefinition? {
        val texts = ownLines.map { it.expression.asString() }.distinct()
        if (texts.size > 1) {
            ownLines.forEach {
                problem(type, IdentityDefinitionProblem.Kind.DIFFERENT_EXPRESSIONS, it.declaration, "'${type.name.value}' is identified by different expressions (${texts.joinToString { t -> "'$t'" }}), one expression per type")
            }
            return null
        }
        val kinds = ownLines.map { it.kind }.distinct()
        if (kinds.size > 1) {
            ownLines.forEach {
                problem(type, IdentityDefinitionProblem.Kind.DIFFERENT_EXPRESSIONS, it.declaration, "'${type.name.value}' has both an 'identify' and a 'globally-identify' line, write one of them")
            }
            return null
        }
        // a line may be written with 'idn' properties only if its expression is exactly those properties; an inherited line counts when 'idn' is added
        val line = ownLines.firstOrNull()
        val expr = line?.expression ?: inherited.firstOrNull { null != it.expression }?.expression
        if (allIdn.isNotEmpty() && null != expr && !isExactlyIdn(expr, allIdn)) {
            val location = line?.declaration ?: type
            problem(
                type, IdentityDefinitionProblem.Kind.IDN_AND_LINE_DIFFER, location,
                "'${type.name.value}' has 'idn' properties (${allIdn.joinToString { it.name.value }}) and is identified by '${expr.asString()}', which is not exactly those properties; write one of them"
            )
            return null
        }
        return IdentityDefinition(
            declaringType = type,
            kind = line?.kind ?: IdentityDefinitionKind.SCOPED,
            expression = line?.expression,
            idnProperties = allIdn,
            shared = ownLines.any { it.shared },
            scopeFor = ownLines.mapNotNull { it.scopeFor }.fold(mutableListOf()) { acc, s -> if (acc.none { it === s }) acc.add(s); acc },
            declarations = ownLines.map { it.declaration }.ifEmpty { allIdn }
        )
    }

    /** the 'idn' properties of [type] and its supertypes, supertypes first, then in declaration order (Q18) */
    private fun idnInOrder(type: TypeDefinition): List<PropertyDeclaration> {
        val result = mutableListOf<PropertyDeclaration>()
        val seen = mutableSetOf<TypeDefinition>()
        fun visit(t: TypeDefinition) {
            if (!seen.add(t)) return
            t.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.forEach { visit(it) }
            (t as? StructuredType)?.property?.filter { it.isIdentity }?.forEach { p -> if (result.none { it.name == p.name }) result.add(p) }
        }
        visit(type)
        return result
    }

    companion object {
        /** rule 1: 'e' is exactly the 'idn' properties: 'p' for one, 'List(p1, p2, ..)' in their order for several */
        fun isExactlyIdn(expr: Expression, idn: List<PropertyDeclaration>): Boolean {
            val names = idn.map { it.name.value }
            return when {
                expr is RootExpression && !expr.asReference -> listOf(expr.name) == names
                expr is FunctionCall && "List" == expr.possiblyQualifiedName.simpleName.value ->
                    expr.arguments.all { it is RootExpression && !it.asReference } && expr.arguments.map { (it as RootExpression).name } == names
                else -> false
            }
        }
    }
}

/**
 * Part I, moving out of a temporary (DP90a as changed, review A8): an implicit move out of the place Q.p is refused when an identity definition
 * reads p of Q, decided by declaration: through any path, redefinitions in subtypes included, whether or not the key is computed yet (W9).
 * This is the static set of (type, property) pairs that the identity definitions of [definitions] read: their expressions, their 'idn' properties
 * and what the derivations of these read, followed through navigations. Where the type of a navigation is not known statically (after a method
 * call, on a lambda parameter, through an index into a non-collection) the property counts for every type ([readOnAnyType]).
 */
class IdentityReadPlaces(definitions: Iterable<IdentityDefinition>) {

    private val _read = mutableMapOf<String, MutableList<TypeDefinition>>()
    private val _readOnAnyType = mutableSetOf<String>()
    private val _visitedDerived = mutableSetOf<Pair<TypeDefinition, String>>()

    /** the names read where the type is not known: such a property is taken as read for every type */
    val readOnAnyType: Set<String> get() = _readOnAnyType

    init {
        definitions.forEach { d ->
            val t = d.declaringType as? StructuredType
            d.idnProperties.forEach { p -> readProperty(t, p.name.value) }
            d.expression?.let { walk(t, it, emptyMap()) }
        }
    }

    /** true if an identity definition reads property [name] of an object whose type is [type] (by declaration, subtypes included) */
    fun isRead(type: TypeDefinition, name: String): Boolean =
        name in _readOnAnyType || (_read[name]?.any { it === type || type.conformsTo(it) } ?: false)

    private fun readProperty(t: StructuredType?, name: String): StructuredType? {
        if (null == t) {
            _readOnAnyType.add(name)
            return null
        }
        val list = _read.getOrPut(name) { mutableListOf() }
        if (list.none { it === t }) list.add(t)
        val p = t.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName(name)) ?: return null
        if (p.isDerived && _visitedDerived.add(Pair(t, name))) {
            net.akehurst.language.types.processor.TypesDefiningExpressions.derivationOf(p)
                ?.let { net.akehurst.language.types.processor.TypesDefiningExpressions.parse(it) }
                ?.let { walk(t, it, emptyMap()) }
        }
        return nextTypeOf(p.typeInstance)
    }

    /** the structured type that a read of a value of [ti] leads to: the element type of a collection, the type itself otherwise */
    private fun nextTypeOf(ti: net.akehurst.language.types.api.TypeInstance): StructuredType? {
        val def = ti.resolvedDefinitionOrNull
        return when (def) {
            is net.akehurst.language.types.api.CollectionType -> ti.typeArguments.lastOrNull()?.type?.let { nextTypeOf(it) }
            is StructuredType -> def
            else -> null
        }
    }

    /** walks [e] evaluated on an object of type [self] (null: not known), with the variables [bound] and their types; gives the type of [e] */
    private fun walk(self: StructuredType?, e: Expression, bound: Map<String, StructuredType?>): StructuredType? = when (e) {
        is RootExpression -> when {
            e.isSelf -> self
            e.isNothing || e.name.startsWith("$") -> null
            bound.containsKey(e.name) -> bound[e.name]
            else -> readProperty(self, e.name)
        }

        is net.akehurst.language.expressions.api.NavigationExpression -> {
            var t = walk(self, e.start, bound)
            e.parts.forEach { p ->
                t = when (p) {
                    is net.akehurst.language.expressions.api.PropertyCall -> if (p.propertyName.startsWith("$")) null else readProperty(t, p.propertyName)
                    is net.akehurst.language.expressions.api.MethodCall -> {
                        p.arguments.forEach { a -> walk(self, a, bound) }
                        null
                    }

                    is net.akehurst.language.expressions.api.IndexOperation -> {
                        p.indices.forEach { i -> walk(self, i, bound) }
                        t
                    }

                    else -> null
                }
            }
            t
        }

        is net.akehurst.language.expressions.api.LambdaExpression -> {
            walk(self, e.expression, bound + e.variables.ifEmpty { listOf("it") }.associateWith { null })
            null
        }

        is net.akehurst.language.expressions.api.StatementBlockExpression -> {
            var b = bound
            e.assignment.forEach { a -> b = b + (a.variable.name to walk(self, a.rhs, b)) }
            walk(self, e.expression, b)
        }

        is net.akehurst.language.expressions.api.WithExpression -> walk(walk(self, e.withContext, bound), e.expression, bound)

        else -> {
            net.akehurst.language.types.processor.TypesDefiningExpressions.subExpressions(e).forEach { walk(self, it, bound) }
            null
        }
    }
}
