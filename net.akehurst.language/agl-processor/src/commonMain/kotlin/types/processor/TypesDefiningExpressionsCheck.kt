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

import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.expressions.api.CreateObjectExpression
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.MethodDefinition
import net.akehurst.language.types.api.PropertyDeclaration
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.isValueKind
import net.akehurst.language.types.asm.PropertyDeclarationStored
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.viewsAsSupertype

/**
 * Issue #84: the static checks of the defining expressions of a written types definition (derivations, initialisers, method bodies).
 * W15 (i) typing, (ii)/(iii) initialiser scope, order and parameters (TE3, TE4), TE6 same-object cycles of derived reads (TYP-045),
 * DP47a/K1 inherited expressions (TYP-049), W9 (b) derived 'idn' (TYP-050), I5.
 */
object TypesDefiningExpressionsCheck {

    private val E = TypesDefiningExpressions

    fun check(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
        val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
            ns.ownedTypes.filterIsInstance<StructuredType>().forEach { dtd ->
                val td = (complete.findTypeByQualifiedNameOrNull(dtd.qualifiedName) as? StructuredType) ?: dtd
                val loc = locationMap?.get(dtd)
                checkLookups(td, loc, { locationMap?.get(it) }, issues)
                // a type in a supertype cycle (TYP-016) or with a supertype that is not found (TYP-007), both reported elsewhere, is not checked:
                // its inherited members are not defined; nor is a type that has no defining expression, own or inherited
                if (supertypesBroken(td) || hasNoDefiningExpression(td)) return@forEach
                checkType(td, loc, { locationMap?.get(it) }, definition, complete, issues)
            }
        }
        checkKeyCycles(definition, locationMap, complete, issues)
        return issues
    }

    /**
     * D7d (David 29 Dec 2026): a static ERROR (TYP-051) where no object of a type could ever get a key: the type-level dependency of keys has a cycle
     * that goes only through single-valued, non-nullable 'ref' properties. An edge from A to B where a derived 'idn' derivation of A reads such a property
     * of type B (bare or after '\$self') and uses B's key: reads an 'idn' property of B, or holds the B object itself (B has 'idn' properties).
     */
    private fun checkKeyCycles(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain, issues: IssueHolder) {
        val types = definition.namespace.filter { it !is StdLibDefault }.flatMap { it.ownedTypes }.filterIsInstance<StructuredType>()
            .map { (complete.findTypeByQualifiedNameOrNull(it.qualifiedName) as? StructuredType) ?: it }
        val edges = mutableMapOf<TypeDefinition, MutableSet<TypeDefinition>>()
        types.filter { supertypesBroken(it).not() }.forEach { td ->
            td.allProperty.filter { it.isIdentity && it.isDerived }.forEach { p ->
                val e = E.derivationOf(p)?.let { E.parse(it) } ?: return@forEach
                keyEdges(td, e).forEach { edges.getOrPut(td) { mutableSetOf() }.add(it) }
            }
        }
        val reported = mutableSetOf<Set<TypeDefinition>>()
        for (start in types.filter { it in edges }) {
            val prev = mutableMapOf<TypeDefinition, TypeDefinition>()
            val queue = ArrayDeque(listOf<TypeDefinition>(start))
            var found: TypeDefinition? = null
            while (queue.isNotEmpty() && null == found) {
                val t = queue.removeFirst()
                for (n in edges[t] ?: emptySet()) {
                    if (n == start) { found = t; break }
                    if (n !in prev) { prev[n] = t; queue.addLast(n) }
                }
            }
            val last = found ?: continue
            val cycle = generateSequence(last) { if (it == start) null else prev[it] }.toList().reversed()
            if (reported.add(cycle.toSet()).not()) continue
            issues.error(
                locationMap?.get(start), TypesIssues.TYP_051_KEY_CYCLE,
                "The key of '${start.name.value}' depends on keys in a cycle through single, non-nullable 'ref' properties, so no object could get a key: ${(cycle + start).joinToString(" -> ") { it.name.value }}"
            )
        }
    }

    /** the types whose key a key derivation [e] of [td] uses through a single, non-nullable 'ref' property (see [checkKeyCycles]) */
    private fun keyEdges(td: StructuredType, e: Expression): Set<TypeDefinition> {
        fun refTarget(name: String): TypeDefinition? {
            val p = td.findAllPropertyOrNull(PropertyName(name)) ?: return null
            val ti = p.typeInstance
            return if (p.isReference && ti.isNullable.not()) (ti.resolvedDefinitionOrNull as? StructuredType)?.takeIf { it !is net.akehurst.language.types.api.CollectionType } else null
        }
        fun hasIdn(t: TypeDefinition) = t.allProperty.any { it.isIdentity }
        fun from(x: Expression): Set<TypeDefinition> = when {
            x is net.akehurst.language.expressions.api.RootExpression && x.isSelf.not() -> refTarget(x.name)?.takeIf { hasIdn(it) }?.let { setOf(it) } ?: emptySet()
            x is net.akehurst.language.expressions.api.NavigationExpression -> {
                val start = x.start
                val parts = x.parts
                val (name, rest) = when {
                    start is net.akehurst.language.expressions.api.RootExpression && start.isSelf && parts.firstOrNull() is net.akehurst.language.expressions.api.PropertyCall ->
                        Pair((parts.first() as net.akehurst.language.expressions.api.PropertyCall).propertyName, parts.drop(1))
                    start is net.akehurst.language.expressions.api.RootExpression && start.isSelf.not() -> Pair(start.name, parts)
                    else -> Pair(null, parts)
                }
                val target = name?.let { refTarget(it) }
                val own = when {
                    null == target -> emptySet()
                    rest.isEmpty() -> if (hasIdn(target)) setOf(target) else emptySet()
                    else -> (rest.first() as? net.akehurst.language.expressions.api.PropertyCall)?.let { pc ->
                        if (true == target.findAllPropertyOrNull(PropertyName(pc.propertyName))?.isIdentity) setOf(target) else emptySet()
                    } ?: emptySet()
                }
                own + E.subExpressions(x).drop(1).flatMap { from(it) }
            }
            else -> E.subExpressions(x).flatMap { from(it) }.toSet()
        }
        return from(e)
    }

    private fun checkType(td: StructuredType, loc: InputLocation?, locOf: (Any) -> InputLocation?, definition: TypesDomain, complete: TypesDomain, issues: IssueHolder) {
        val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        val resolver = ExpressionTypeResolver(
            complete, td.namespace, exprIssues, strict = true,
            typeLookup = { name -> td.namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(name) ?: complete.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) }
        )
        resolver.typeParameterContext = td
        val self = E.selfTypeOf(td)
        val tn = td.name.value

        // the types DSL extends Expressions, so the text was parsed as an expression already and parses again; if not, it is not checked
        @Suppress("UNUSED_PARAMETER")
        fun parsed(text: String, what: String, l: InputLocation?): Expression? = E.parse(text)

        // W15 (i): derivations and method bodies, typed with '$self' (and the method's parameters)
        td.property.forEach { p ->
            val text = E.derivationOf(p) ?: return@forEach
            // a lookup is not an expression to type: checkLookups checks it (W14)
            if (ValueLookup.callsLookup(text)) return@forEach
            val what = "The derivation of '$tn.${p.name.value}'"
            val e = parsed(text, what, locOf(p) ?: loc) ?: return@forEach
            resolver.checkMemberExpression(e, what, self, emptyMap(), p.typeInstance, locOf(p) ?: loc)
        }
        td.method.forEach { m ->
            val text = E.bodyOf(m) ?: return@forEach
            val what = "The body of method '$tn.${m.name.value}'"
            val e = parsed(text, what, locOf(m) ?: loc) ?: return@forEach
            resolver.checkMemberExpression(e, what, self, m.parameters.associate { it.name.value to it.typeInstance }, m.returnType, locOf(m) ?: loc)
        }

        // W15 (ii)/(iii), TE3, TE4: initialisers
        checkInitialisers(td, loc, locOf, resolver, issues, ::parsed)

        exprIssues.errors.distinctBy { it.message }.forEach { i -> issues.error(i.location ?: loc, i.code, i.message, i.hint, data = i.data) }

        checkDerivedCycles(td, loc, issues)
        checkInheritedExpressions(td, loc, issues)
        checkDerivedIdentity(listOf(definition, complete), td, loc, locOf, issues)
    }

    /**
     * W14 lookup properties (value lookups, David 1 January 2027): a value type's body declares only lookup properties 'drv q: T? = lookup(c, n)',
     * c and n stored properties of the value type, T a data or interface type (TYP-056, TYP-057); 'lookup' in any other derivation is TYP-056.
     */
    private fun checkLookups(td: StructuredType, loc: InputLocation?, locOf: (Any) -> InputLocation?, issues: IssueHolder) {
        val tn = td.name.value
        val valueInterface = td is InterfaceType && td.isValue
        val own = when {
            td is ValueType -> ValueLookup.bodyPropertiesOf(td)
            // W17: a value interface declares only 'val' properties (set by the constructors of the value types below it) and lookup properties
            valueInterface -> td.property.filter { it.isStored.not() || it.isReadOnly.not() }
            else -> td.property
        }
        own.forEach { p ->
            val l = locOf(p) ?: loc
            val text = E.derivationOf(p)
            val pn = "'$tn.${p.name.value}'"
            when {
                td.isValueKind.not() -> if (null != text && ValueLookup.callsLookup(text)) {
                    issues.error(l, TypesIssues.TYP_056_LOOKUP_FORM, "$pn: 'lookup' is allowed only in a derived property of a value type or value interface")
                }

                valueInterface && p.isStored -> issues.error(l, TypesIssues.TYP_056_LOOKUP_FORM, "$pn: a stored property of a value interface is 'val', not 'var'")
                p.isDerived.not() || null == text -> issues.error(
                    l, TypesIssues.TYP_056_LOOKUP_FORM,
                    if (valueInterface) "$pn: a value interface declares only 'val' properties and lookup properties ('drv q: T? = lookup(c, n)')"
                    else "$pn: a value type declares only lookup properties ('drv q: T? = lookup(c, n)') besides its constructor parameters"
                )
                // W17: on a value interface, a derivation that is not a lookup is not a lookup property at all
                valueInterface && null == ValueLookup.formOfText(text) -> issues.error(
                    l, TypesIssues.TYP_056_LOOKUP_FORM, "$pn: a value interface declares only 'val' properties and lookup properties ('drv q: T? = lookup(c, n)'), not the derivation '$text'"
                )
                else -> {
                    val form = ValueLookup.formOfText(text)
                    val stored = when (td) {
                        is ValueType -> ValueLookup.constructorPropertiesOf(td).filter { it.isStored }
                        else -> ValueLookup.storedPropertiesOf(td as InterfaceType)
                    }.map { it.name.value }.toSet()
                    when {
                        null == form -> issues.error(l, TypesIssues.TYP_056_LOOKUP_FORM, "$pn: the derivation of a property of a value type is 'lookup(c, n)', not '$text'")
                        form.contextProperty !in stored -> issues.error(l, TypesIssues.TYP_056_LOOKUP_FORM, "$pn: the context '${form.contextProperty}' of the lookup is not a stored property of '$tn'")
                        form.nameProperty !in stored -> issues.error(l, TypesIssues.TYP_056_LOOKUP_FORM, "$pn: the name '${form.nameProperty}' of the lookup is not a stored property of '$tn'")
                    }
                    val ti = p.typeInstance
                    if (ti.isNullable.not() || ValueLookup.canBeFound(ti.resolvedDefinitionOrNull).not()) {
                        issues.error(l, TypesIssues.TYP_057_LOOKUP_TYPE, "$pn: a lookup property has type 'T?' for a data or interface type T (not a value interface), not '${ti.signature(td.namespace, 0)}'")
                    }
                }
            }
        }
    }

    private fun hasNoDefiningExpression(td: TypeDefinition): Boolean {
        val visited = mutableSetOf<TypeDefinition>()
        fun has(t: TypeDefinition): Boolean = visited.add(t) && (
            t.property.any { null != E.expressionOf(it) } || t.method.any { null != E.expressionOf(it) } ||
                t.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.any { has(it) })
        return has(td).not()
    }

    private fun supertypesBroken(td: TypeDefinition): Boolean {
        val onPath = mutableSetOf<TypeDefinition>()
        val done = mutableSetOf<TypeDefinition>()
        fun visit(t: TypeDefinition): Boolean {
            if (t in done) return false
            if (onPath.add(t).not()) return true
            if (t.supertypes.any { null == it.resolvedDefinitionOrNull }) return true
            val r = t.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.any { visit(it) }
            onPath.remove(t); done.add(t)
            return r
        }
        return visit(td)
    }

    /** A4: [t], written in the declaration [decl], as seen from [td] (the declaring type's parameters replaced by the arguments of [td]'s view of it) */
    private fun viewed(td: TypeDefinition, decl: PropertyDeclaration, t: TypeInstance): TypeInstance {
        val owner = decl.owner
        if (owner == td || owner.typeParameters.isEmpty()) return t
        val view = E.selfTypeOf(td).viewsAsSupertype(owner).firstOrNull() ?: return t
        val map = owner.typeParameters.zip(view.typeArguments.map { it.type }).toMap()
        return t.resolved(map)
    }

    private fun constructorsOf(td: TypeDefinition) = when (td) {
        is DataType -> td.constructors
        is ValueType -> td.constructors
        else -> emptyList()
    }

    /**
     * W15 (ii)/(iii), TE3, TE4, K2: each initialiser of the type's own properties is typed with the constructor parameters and the properties
     * initialised before it in the run order (supertypes first) as variables; reading a property initialised later, itself, or a property
     * that is not initialised is TYP-046. For a type that can be created (it has constructors), each parameter that any initialiser in its run order
     * reads must be a parameter of every constructor (TYP-047).
     */
    private fun checkInitialisers(
        td: StructuredType, loc: InputLocation?, locOf: (Any) -> InputLocation?, resolver: ExpressionTypeResolver, issues: IssueHolder,
        parsed: (String, String, InputLocation?) -> Expression?
    ) {
        val order = E.initialiserOrder(td)
        if (order.isEmpty()) return
        val tn = td.name.value
        val ctors = constructorsOf(td)
        val paramTypes = mutableMapOf<String, TypeInstance>()
        ctors.forEach { c -> c.parameters.forEach { if (it.name.value !in paramTypes) paramTypes[it.name.value] = it.typeInstance } }
        val initialisedNames = order.map { it.first }.toSet()
        val available = mutableMapOf<String, TypeInstance>()
        order.forEachIndexed { idx, (name, decl) ->
            val own = decl.owner == td || td.property.any { it.name.value == name }
            val e = E.parse(decl.initialiser!!)
            val l = locOf(decl) ?: loc
            if (null == e) {
                if (own) parsed(decl.initialiser!!, "The initialiser of '$tn.$name'", l)
                available[name] = decl.typeInstance
                return@forEachIndexed
            }
            val reads = E.sameObjectReads(e)
            var orderOk = true
            reads.forEach { n ->
                val laterOrSelf = n in initialisedNames && n !in available
                val otherProperty = n !in initialisedNames && n !in paramTypes && null != td.findAllPropertyOrNull(PropertyName(n))
                if (own && (laterOrSelf || otherProperty)) {
                    orderOk = false
                    val why = when {
                        n == name -> "it reads itself"
                        laterOrSelf -> "'$n' is initialised after it"
                        else -> "'$n' is not a constructor parameter or a property initialised before it"
                    }
                    issues.error(l, TypesIssues.TYP_046_INITIALISER_ORDER, "The initialiser of '$tn.$name' reads '$n': $why")
                }
            }
            // TE4: every parameter read must be in every constructor of the created type
            if (ctors.isNotEmpty()) {
                reads.filter { n -> n !in available && n !in initialisedNames && (n in paramTypes || (own.not() && null == td.findAllPropertyOrNull(PropertyName(n)))) }
                    .forEach { n ->
                        val missing = ctors.filter { c -> c.parameters.none { it.name.value == n } }
                        if (missing.isNotEmpty()) issues.error(
                            loc, TypesIssues.TYP_047_INITIALISER_PARAMETER_MISSING,
                            "The initialiser of '${decl.owner.name.value}.$name' reads constructor parameter '$n', but ${missing.size} constructor(s) of '$tn' do not have it: add parameter '$n', or redefine '$name' in '$tn' with its own initialiser"
                        )
                    }
            }
            // W15 (i), (iii) (definition 30 Dec 2026, 13:36): an initialiser that reads no parameter is typed once, at its declaring type; one that
            // reads parameters is typed at each created type (one with constructors), once per constructor, with that constructor's parameter types
            // and the declaring type's arguments as seen from the created type (A4); an ERROR is reported at the created type, naming the constructor
            val readsParams = reads.any { it !in available && it !in initialisedNames }
            val declaredHere = viewed(td, decl, decl.typeInstance)
            when {
                orderOk.not() -> Unit
                readsParams.not() -> if (own) resolver.checkInitialiser(e, "The initialiser of '${decl.owner.name.value}.$name'", available.toMap(), declaredHere, l)
                else -> ctors.forEachIndexed { i, c ->
                    val ctorName = "constructor(${c.parameters.joinToString(", ") { it.name.value }})"
                    resolver.checkInitialiser(
                        e, "The initialiser of '${decl.owner.name.value}.$name' in '$tn', with $ctorName,",
                        c.parameters.associate { it.name.value to it.typeInstance } + available, declaredHere, if (own) l else loc
                    )
                }
            }
            available[name] = declaredHere
        }
    }

    /** a derived property with a derivation, or a parameterless method with a body: a node of the TE6 same-object graph (TE10 pending) */
    private fun memberExpressionInType(td: StructuredType, name: String): Pair<Any, String>? {
        td.findAllPropertyOrNull(PropertyName(name))?.let { p -> return E.derivationOf(p)?.let { Pair(p, it) } }
        return td.allMethod.firstOrNull { it.name.value == name && it.parameters.isEmpty() }?.let { m -> E.bodyOf(m)?.let { Pair(m, it) } }
    }

    /**
     * TE6 (David 29 Dec 2026): a cycle of derived reads on one object is a static ERROR (TYP-045). Nodes: the derived properties with a derivation
     * and the parameterless methods with a body, as the run-time declarations in this type; an edge to each such member read on the same
     * object (a bare name or '\$self.x'). Reported at the type that declares a member of the cycle, once per cycle.
     */
    private fun checkDerivedCycles(td: StructuredType, loc: InputLocation?, issues: IssueHolder) {
        val names = (td.allProperty.map { it.name.value } + td.allMethod.filter { it.parameters.isEmpty() }.map { it.name.value }).distinct()
        val nodes = names.mapNotNull { n -> memberExpressionInType(td, n)?.let { n to it } }.toMap()
        if (nodes.isEmpty()) return
        val edges = nodes.mapValues { (_, me) -> E.parse(me.second)?.let { E.sameObjectReads(it) }?.filter { it in nodes }?.toSet() ?: emptySet() }
        val reported = mutableSetOf<Set<String>>()
        for (start in nodes.keys) {
            // only report cycles that pass through a member this type declares (inherited cycles are reported at their own type)
            val prev = mutableMapOf<String, String>()
            val queue = ArrayDeque(listOf(start))
            var found: String? = null
            while (queue.isNotEmpty() && null == found) {
                val t = queue.removeFirst()
                for (n in edges[t] ?: emptySet()) {
                    if (n == start) { found = t; break }
                    if (n !in prev) { prev[n] = t; queue.addLast(n) }
                }
            }
            val last = found ?: continue
            val cycle = generateSequence(last) { if (it == start) null else prev[it] }.toList().reversed()
            val declaredHere = cycle.any { n -> nodes[n]!!.first.let { (it as? PropertyDeclaration)?.owner ?: (it as MethodDefinition).owner } == td }
            if (declaredHere.not() || reported.add(cycle.toSet()).not()) continue
            issues.error(
                loc, TypesIssues.TYP_045_DERIVED_CYCLE,
                "Reading '${td.name.value}.$start' on an object leads back to itself on the same object: ${(cycle + start).joinToString(" -> ")}"
            )
        }
    }

    /**
     * W15 (viii), DP47a (David 29 Dec 2026), K1: a member that the type does not declare itself, inherited with defining expressions from
     * several declarations (left out: those another inherited one redefines), or from one declaration under different type arguments,
     * is a static ERROR at the type (TYP-049), unless exactly one remaining declaration has the expression and legally redefines the others.
     */
    private fun checkInheritedExpressions(td: StructuredType, loc: InputLocation?, issues: IssueHolder) {
        val memberNames = (td.allSuperTypes.mapNotNull { it.resolvedDefinitionOrNull }.flatMap { st ->
            st.property.map { "p:" + it.name.value } + st.method.map { "m:" + it.name.value }
        }).distinct()
        memberNames.forEach { key ->
            val name = key.substring(2)
            val own: (TypeDefinition) -> Any? = when {
                key.startsWith("p:") -> { t -> t.property.firstOrNull { it.name.value == name } }
                else -> { t -> t.method.firstOrNull { it.name.value == name } }
            }
            val remaining = E.inheritedRunTimeDeclarations(td, own)
            val withExpr = remaining.filter { null != E.expressionOf(it.first) }
            // several remaining declarations with expressions, or one seen under different type arguments; whether a single bodied
            // declaration legally redefines bodiless ones is checked with the signatures (W12, TYP-025)
            val differ = withExpr.size > 1 || (withExpr.size == 1 && withExpr[0].second.size > 1)
            if (differ) {
                val owners = remaining.joinToString(", ") { "'${it.first.ownerOf().name.value}'" }
                issues.error(
                    loc, TypesIssues.TYP_049_INHERITED_EXPRESSIONS_DIFFER,
                    "'${td.name.value}' inherits '$name' from $owners with different defining expressions: redefine '$name' in '${td.name.value}'"
                )
            }
        }
    }

    private fun Any.ownerOf(): TypeDefinition = when (this) {
        is PropertyDeclaration -> this.owner
        is MethodDefinition -> this.owner
        else -> error("not a member")
    }

    /**
     * W9 (b), A10, I5: a derived 'idn' property's derivation reads, on the same object, only 'val' properties set at creation (a constructor
     * parameter or an initialiser) or derived properties with a derivation that pass the same check; no '\$identity', no '\$self' as a value,
     * a method of the object with an agl body only when that body passes the same check (Q33; one without an agl body is not checked, Q34), no association-owned end (DP73a) (TYP-050). An 'idn' val whose initialiser reads a 'ref' property is TYP-050 (I5).
     */
    /** DP73a: [name] is an association-owned end of [td] (by qualified names: the complete domain may hold copies of the definition's types) */
    private fun readsOwnedEnd(domains: List<TypesDomain>, td: StructuredType, name: String): Boolean {
        val names = (listOf(td) + td.allSuperTypes.mapNotNull { it.resolvedDefinitionOrNull }).map { it.qualifiedName }.toSet()
        return domains.flatMap { it.namespace }.flatMap { it.association }.flatMap { it.ownedProperty }.any { it.name.value == name && it.owner.qualifiedName in names }
    }

    private fun checkDerivedIdentity(domains: List<TypesDomain>, td: StructuredType, loc: InputLocation?, locOf: (Any) -> InputLocation?, issues: IssueHolder) {
        val tn = td.name.value
        // Q32 (W9): an identity creates objects of 'value' types only, whose '==' is by content
        fun createdDataType(e: Expression): TypeDefinition? {
            if (e is CreateObjectExpression) {
                val created = (td.namespace as? TypesNamespace)?.findVisibleTypeByPossiblyQualifiedNameOrNull(e.possiblyQualifiedTypeName)
                if (null != created && created !is ValueType) return created
            }
            return E.subExpressions(e).firstNotNullOfOrNull { createdDataType(it) }
        }

        fun badExpression(e: Expression, bound: Set<String>, visiting: Set<String>): String? {
            if (E.readsIdentity(e)) return "it reads '\$identity'"
            if (E.usesSelfAsValue(e)) return "it uses '\$self' as a value"
            createdDataType(e)?.let { return "it creates an object of '${it.name.value}', which is not a 'value' type (an identity must equal itself when computed again; use a value type)" }
            E.sameObjectReads(e, bound).forEach { n ->
                val q = td.findAllPropertyOrNull(PropertyName(n))
                when {
                    null == q -> when {
                        // Q33 (W9): a method of the object with an agl body may be called when that body passes this same check;
                        // Q34: a method without one (Kotlin, or a binding) is not checked, its writer promises W9 (as W9 (c))
                        td.allMethod.any { it.name.value == n } -> td.allMethod.filter { it.name.value == n }.forEach { m ->
                            val decl = E.declarationOf(m)
                            val body = E.bodyOf(decl)?.let { E.parse(it) } ?: return@forEach
                            val key = "${decl.name.value}(${decl.parameters.size})"
                            if (key !in visiting) badExpression(body, decl.parameters.map { it.name.value }.toSet(), visiting + key)?.let { return "it calls method '$n', and $it" }
                        }
                        // DP73a: association links are never part of a key
                        readsOwnedEnd(domains, td, n) -> return "it reads the association-owned end '$n'"
                    }
                    q.isDerived -> when {
                        n in visiting -> {}
                        null == E.derivationOf(q) -> return "it reads derived property '$n', which has no derivation"
                        else -> E.parse(E.derivationOf(q)!!)?.let { badExpression(it, emptySet(), visiting + n) }?.let { return "it reads '$n', and $it" }
                    }
                    q.isReadWrite -> return "it reads 'var' property '$n'"
                    q.isConstructor.not() && null == E.initialiserOf(q) -> return "it reads '$n', which is not set when the object is created"
                }
            }
            return null
        }

        fun bad(p: PropertyDeclaration, visiting: Set<String>): String? {
            val e = E.derivationOf(p)?.let { E.parse(it) } ?: return null
            return badExpression(e, emptySet(), visiting)
        }
        td.property.filter { it.isIdentity }.forEach { p ->
            val why = when {
                p.isDerived -> bad(p, setOf(p.name.value))
                else -> E.initialiserOf(p)?.let { E.parse(it) }?.let { e ->
                    E.sameObjectReads(e).firstOrNull { n -> td.findAllPropertyOrNull(PropertyName(n))?.isReference == true }?.let { "its initialiser reads 'ref' property '$it'" }
                }
            }
            if (null != why) issues.error(locOf(p) ?: loc, TypesIssues.TYP_050_DERIVED_IDN_READS, "'idn' property '$tn.${p.name.value}': $why")
        }
    }
}
