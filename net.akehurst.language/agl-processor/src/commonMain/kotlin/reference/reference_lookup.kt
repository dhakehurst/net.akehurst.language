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

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.key
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.reference.api.*
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.types.api.UnionType
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesNamespaceAbstract
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.kotlinx.utils.ResolvableReference

/**
 * Resolves a type name written in a cross-reference definition (identify, scope, in, refers-to, of-type),
 * relative to the namespace block that holds it.
 * Such a name is the type of an item the language puts in scope, i.e. one of the language's own types or of a namespace imported explicitly.
 * The import of std that every namespace generated from a grammar has (for the types of properties, e.g. String, List) is not used here:
 *  - a qualified name is looked up as is,
 *  - a simple name:
 *      1. in the types namespace with the same name as the namespace block,
 *      2. in the namespaces that namespace imports (e.g. of extended or embedded grammars), except std,
 *      3. in the imports of the namespace block, std (if imported) last.
 * null if not found.
 */
fun TypesDomain.findCrossReferenceTypeOrNull(typesNamespace: TypesNamespace?, imported: List<TypesNamespace>, name: PossiblyQualifiedName): TypeDefinition? =
    when (name) {
        is QualifiedName -> this.findTypeByQualifiedNameOrNull(name)
        is SimpleName -> {
            val isStd = { qn: QualifiedName -> qn == StdLibDefault.qualifiedName }
            val importedByTypesNamespace = typesNamespace?.import
                ?.filterNot { isStd(it.asQualifiedName) }
                ?.mapNotNull { this.findNamespaceOrNull(it.asQualifiedName) }
                ?: emptyList()
            val (importedStd, importedOther) = imported.partition { isStd(it.qualifiedName) }
            (listOfNotNull(typesNamespace) + importedByTypesNamespace + importedOther + importedStd)
                .firstNotNullOfOrNull { it.findOwnedTypeOrNull(name) }
        }
    }

/**
 * true if objects of the type can be referred to ('refers-to'): a data type, an interface type (the targets are the objects
 * whose type conforms to it, e.g. a metamodel's abstract class), or a union type of which every alternative is referable
 */
val TypeDefinition.isReferableType: Boolean
    get() = when (this) {
        is DataType -> true
        is InterfaceType -> true
        is UnionType -> this.alternatives.all { it.resolvedDefinition.isReferableType }
        else -> false
    }

/**
 * The types namespace that holds the UnionType made from each 'type-union' of a namespace block (TP22).
 * It is private to the cross-reference definition: it is not added to the language's types domain.
 */
class TypeUnionNamespace(
    override val qualifiedName: QualifiedName
) : TypesNamespaceAbstract(OptionHolderDefault(null, emptyMap()), emptyList()) {
    override fun findInOrCloneTo(other: TypesDomain): TypesNamespace = error("A type-union namespace is not part of a types domain")
}

/** true if this is the UnionType made from a 'type-union' of a cross-reference definition */
val TypeDefinition.isTypeUnion: Boolean get() = this is UnionType && this.namespace is TypeUnionNamespace

/**
 * The resolved types of these references ('refers-to', 'of-type'), each type union (the UnionType made from a 'type-union')
 * replaced by its types, transitively; distinct, in order. A reference that is not resolved is left out.
 * Any other UnionType (e.g. one of the types domain) is kept as it is.
 */
fun List<ResolvableReference<ReferenceKey, TypeDefinition>>.resolvedTypesWithTypeUnionsOpened(): List<TypeDefinition> {
    val result = mutableListOf<TypeDefinition>()
    val visited = mutableSetOf<TypeDefinition>()
    fun open(td: TypeDefinition) {
        when {
            td.isTypeUnion -> if (visited.add(td)) (td as UnionType).alternatives.forEach { alt -> alt.resolvedDefinitionOrNull?.let { open(it) } }
            result.none { it === td } -> result.add(td)
        }
    }
    this.forEach { ref -> ref.resolved?.let { open(it) } }
    return result
}

/**
 * Sets the target of each type reference written in this namespace block: 'in', 'scope', 'identify', 'globally-identify',
 * the members of each 'type-union', 'refers-to' and 'of-type'; a name that is not found is marked as failed.
 * Type names are resolved as by findCrossReferenceTypeOrNull. The name of a 'type-union' resolves to a UnionType of its members (TP22),
 * made in a [TypeUnionNamespace] of its own. The root scope's name refers to no type and is left unresolved.
 * A 'type-union' that uses itself (directly or through others) is passed to [onTypeUnionCycle], with the names on the way.
 * Used by the semantic analysis of a cross-reference definition and, for the TypesDomain it is used with, by [CrossReferenceLookup].
 */
fun DeclarationsForNamespace.resolveTypeReferences(
    typesDomain: TypesDomain,
    typesNamespace: TypesNamespace?,
    imported: List<TypesNamespace>,
    onTypeUnionCycle: (TypeGroup, List<SimpleName>) -> Unit = { _, _ -> }
) {
    val decl = this
    val findType = { name: PossiblyQualifiedName -> typesDomain.findCrossReferenceTypeOrNull(typesNamespace, imported, name) }
    fun resolveType(ref: ResolvableReference<ReferenceKey, TypeDefinition>) {
        when (val t = findType(ref.key.asPossiblyQualifiedName)) {
            null -> ref.resolutionFailed()
            else -> ref.resolved = t
        }
    }

    val unionNamespace = TypeUnionNamespace(QualifiedName("${decl.qualifiedName.value}.\$typeUnion"))
    val unionByName = mutableMapOf<SimpleName, UnionType>()
    lateinit var typeOrUnion: (PossiblyQualifiedName, List<SimpleName>) -> TypeDefinition?
    // a simple union name is the definition's own union, else one of a definition it extends (directly or through others; sentence check T2)
    val bases by lazy { net.akehurst.language.reference.asm.ReferencesFlattening.allBasesOf(decl) }
    fun inheritedUnionOrNull(name: SimpleName): UnionType? {
        val found = bases.mapNotNull { b -> b.typeGroup.firstOrNull { it.isOverride.not() && it.name == name } as? TypeGroupDefault }
        return found.firstOrNull()?.unionType
    }
    fun unionOrNull(name: SimpleName, visiting: List<SimpleName>): UnionType? {
        val grp = decl.typeGroup.firstOrNull { it.name == name && it.isOverride.not() } ?: return inheritedUnionOrNull(name)
        if (grp.name in visiting) onTypeUnionCycle(grp, visiting + grp.name)
        unionByName[name]?.let { return it }
        val union = unionNamespace.findOwnedUnionTypeOrCreate(grp.name) { }
        unionByName[name] = union // before the members, so a cycle of unions terminates
        grp.typeDefinition.forEach { member ->
            when (val t = typeOrUnion(member.key.asPossiblyQualifiedName, visiting + grp.name)) {
                null -> member.resolutionFailed()
                else -> {
                    member.resolved = t
                    union.addAlternative(t.type())
                }
            }
        }
        (grp as? TypeGroupDefault)?.unionType = union
        return union
    }
    typeOrUnion = { key, visiting -> (if (key is SimpleName) unionOrNull(key, visiting) else null) ?: findType(key) }

    fun resolveTypeOrUnion(ref: ResolvableReference<ReferenceKey, TypeDefinition>) {
        when (val target = typeOrUnion(ref.key.asPossiblyQualifiedName, emptyList())) {
            null -> ref.resolutionFailed()
            else -> ref.resolved = target
        }
    }

    fun visit(list: List<ReferenceExpression>) {
        list.withWhenOptions().forEach { re ->
            when (re) {
                is ReferenceExpressionProperty -> re.refersTo.forEach { resolveTypeOrUnion(it) }
                is ReferenceExpressionCollection -> {
                    re.ofType.forEach { resolveTypeOrUnion(it) }
                    visit(re.referenceExpressionList)
                }
            }
        }
    }
    decl.typeGroup.forEach { tg ->
        when {
            tg.isOverride.not() -> unionOrNull(tg.name, emptyList())
            // 'override type-union b.N = ...' (DP119): its members are resolved here; the union it makes stands for 'b.N'
            // TODO: late binding of the inherited lines that name 'b.N' to this union (DP119 b) is not done yet
            else -> {
                val union = unionNamespace.findOwnedUnionTypeOrCreate(SimpleName("override\$" + tg.name.value)) { }
                tg.typeDefinition.forEach { member ->
                    when (val t = typeOrUnion(member.key.asPossiblyQualifiedName, emptyList())) {
                        null -> member.resolutionFailed()
                        else -> {
                            member.resolved = t
                            union.addAlternative(t.type())
                        }
                    }
                }
                (tg as? TypeGroupDefault)?.unionType = union
            }
        }
    }
    decl.globalIdentifiable.forEach { resolveType(it.typeDefinition) }
    decl.scopeDefinition.forEach { sd ->
        if (CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last != sd.scopeForType.key.asPossiblyQualifiedName) resolveType(sd.scopeForType)
        sd.identifiables.forEach { resolveType(it.typeDefinition) }
        sd.scopeImports.forEach { si -> si.ofType.forEach { resolveTypeOrUnion(it) } }
    }
    decl.references.forEach { ref ->
        resolveType(ref.inType)
        visit(ref.referenceExpressionList)
    }
}

/**
 * Looks up scope, identify and reference ('in') declarations for the type of an element.
 *
 * Declared type names are resolved once against the TypesDomain, see findCrossReferenceTypeOrNull.
 *
 * A declaration for type T applies to every element whose type conforms to T (T itself, a supertype, or a union type that contains it).
 * The nearest declaration wins (the type itself has distance 0, a direct supertype or union 1, and so on),
 * except the 'import'/'inherit' lines of scope blocks: those of all the blocks that apply are combined, nearest first.
 * Different declarations at the same distance are ambiguous.
 */
class CrossReferenceLookup(
    val crossReferenceDomain: CrossReferenceDomain,
    val typesDomain: TypesDomain
) {

    private class ResolvedScope(val type: TypeDefinition, val identifiables: List<ResolvedIdentifiable>, val definition: ScopeDefinition)
    private class ResolvedIdentifiable(val type: TypeDefinition, val identifiable: Identifiable)
    private class ResolvedReferenceDefinition(val type: TypeDefinition, val definition: ReferenceDefinition)
    private data class Candidate<T>(val key: List<Int>, val item: T)

    /** where simple type names of a declaration are resolved: the types namespace with the name of the namespace block, and the block's imports */
    private class NameContext(val typesNamespace: TypesNamespace?, val imported: List<TypesNamespace>, val globalPrefix: String?)

    /** an object used as a key by identity, so equal declarations in different namespace blocks are different keys */
    private class ByIdentity(val obj: Any) {
        override fun equals(other: Any?): Boolean = other is ByIdentity && other.obj === obj
        override fun hashCode(): Int = obj.hashCode()
    }

    private val _scopes = mutableListOf<ResolvedScope>()
    private val _everywhere = mutableListOf<ResolvedIdentifiable>()
    private val _global = mutableListOf<Pair<TypeDefinition, GlobalIdentifiable>>()
    private val _shared = mutableListOf<TypeDefinition>()
    private val _globalCache = mutableMapOf<QualifiedName, CrossReferenceMatch<GlobalIdentifiable>>()
    private val _references = mutableListOf<ResolvedReferenceDefinition>()

    private val _nameContext = mutableMapOf<ByIdentity, NameContext>()

    /** the top-level 'import-into-scope' declarations of all namespace blocks */
    val importsIntoScope: List<ScopeImport> by lazy {
        crossReferenceDomain.flatDefinition.flatMap { decl ->
            decl.findOwnedScopeDefinitionForTypeOrNull(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last)?.scopeImports?.filter { it.intoScope } ?: emptyList()
        }
    }
    private val _distanceCache = mutableMapOf<Pair<TypeDefinition, TypeDefinition>, Int?>()
    private val _isScopeCache = mutableMapOf<QualifiedName, Boolean>()
    private val _identifyCache = mutableMapOf<Pair<QualifiedName, QualifiedName>, CrossReferenceMatch<Identifiable>>()
    private val _scopeImportsCache = mutableMapOf<QualifiedName, List<ScopeImport>>()
    private val _referencesCache = mutableMapOf<QualifiedName, List<CrossReferenceMatch<ReferenceExpression>>>()

    init {
        val own = crossReferenceDomain.declarationsForNamespace
        for (decl in crossReferenceDomain.flatDefinition) {
            // the types namespace the definition reads is its qualified name (as namespace N with grammar G gives N.G; q29b.3)
            val typesNamespace = ReferencesExtension.typesNamespaceFor(decl, typesDomain)
            val imported = decl.importedNamespaces.mapNotNull { typesDomain.findNamespaceOrNull(it.asQualifiedName) }
            // the type references (in particular 'refers-to' and 'of-type', read through ofTypeDefinition and refersToTypeDefinition) are resolved
            // against the TypesDomain of this lookup, as the names below are; the definition may not have been analysed with it (e.g. one built in code)
            // a definition of another language (an extended one, shared read-only, q29b.6) was resolved when its language was built
            val original = (decl as? DeclarationsForNamespaceView)?.original ?: decl
            if (own.any { it === original }) decl.resolveTypeReferences(typesDomain, typesNamespace, imported)
            val nameContext = NameContext(typesNamespace, imported, decl.globalPrefix)
            decl.scopeDefinition.forEach { sd -> sd.scopeImports.forEach { _nameContext[ByIdentity(it)] = nameContext } }
            decl.references.forEach { ref -> ref.referenceExpressionList.forEach { addNameContext(it, nameContext) } }
            for (scopeDef in decl.scopeDefinition) {
                val scopeTypeName = scopeDef.scopeForType.key.asPossiblyQualifiedName
                val ids = scopeDef.identifiables.mapNotNull { id ->
                    resolveTypeOrNull(typesNamespace, imported, id.typeDefinition.key.asPossiblyQualifiedName)?.let { ResolvedIdentifiable(it, id) }
                }
                if (CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last == scopeTypeName) {
                    _everywhere.addAll(ids)
                } else {
                    resolveTypeOrNull(typesNamespace, imported, scopeTypeName)?.let { _scopes.add(ResolvedScope(it, ids, scopeDef)) }
                }
            }
            for (sd in decl.sharedDeclaration) {
                resolveTypeOrNull(typesNamespace, imported, sd.typeDefinition.key.asPossiblyQualifiedName)?.let { _shared.add(it) }
            }
            for (gid in decl.globalIdentifiable) {
                resolveTypeOrNull(typesNamespace, imported, gid.typeDefinition.key.asPossiblyQualifiedName)?.let { _global.add(Pair(it, gid)) }
            }
            for (ref in decl.references) {
                resolveTypeOrNull(typesNamespace, imported, ref.inType.key.asPossiblyQualifiedName)?.let { _references.add(ResolvedReferenceDefinition(it, ref)) }
            }
        }
    }

    /**
     * identity design v5.1 rule 1: the identity definitions of the types of [typesDomain], from the 'identify' lines (top-level and in 'scope' blocks),
     * the 'globally-identify' lines and the 'idn' properties
     */
    val identityDefinitions: IdentityDefinitions by lazy {
        // 'refer-to' lines give names only, no identity
        val lines = _everywhere.filterNot { it.identifiable.referTo }.map { IdentityLine(it.type, IdentityDefinitionKind.SCOPED, it.identifiable.identifiedBy, null, it.identifiable.shared, it.identifiable) } +
                _scopes.flatMap { sc -> sc.identifiables.filterNot { it.identifiable.referTo }.map { IdentityLine(it.type, IdentityDefinitionKind.SCOPED, it.identifiable.identifiedBy, sc.type, it.identifiable.shared, it.identifiable) } } +
                _global.map { (t, gid) -> IdentityLine(t, IdentityDefinitionKind.GLOBAL, gid.identifiedBy, null, false, gid) }
        IdentityDefinitions(lines, _shared)
    }

    fun isScopeDefinedFor(typeQualifiedName: QualifiedName): Boolean = _isScopeCache.getOrPut(typeQualifiedName) {
        val type = typesDomain.findTypeByQualifiedNameOrNull(typeQualifiedName)
        when (type) {
            null -> false
            else -> _scopes.any { null != distance(type, it.type) }
        }
    }

    fun identifyingExpressionFor(scopeForTypeQualifiedName: QualifiedName, typeQualifiedName: QualifiedName): CrossReferenceMatch<Identifiable> =
        _identifyCache.getOrPut(Pair(scopeForTypeQualifiedName, typeQualifiedName)) {
            val type = typesDomain.findTypeByQualifiedNameOrNull(typeQualifiedName)
            when (type) {
                null -> CrossReferenceMatch.none()
                else -> {
                    val scopeType = when (scopeForTypeQualifiedName) {
                        CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME -> null
                        else -> typesDomain.findTypeByQualifiedNameOrNull(scopeForTypeQualifiedName)
                    }
                    val candidates = mutableListOf<Candidate<Identifiable>>()
                    if (null != scopeType) {
                        for (scope in _scopes) {
                            val scopeDistance = distance(scopeType, scope.type) ?: continue
                            for (id in scope.identifiables) {
                                val typeDistance = distance(type, id.type) ?: continue
                                // rule 9: 'refer-to' lines come before the identity ('identify' lines)
                                candidates.add(Candidate(listOf(0, if (id.identifiable.referTo) 0 else 1, scopeDistance, typeDistance), id.identifiable))
                            }
                        }
                    }
                    // top-level identify applies in every scope, after any scope block
                    for (id in _everywhere) {
                        val typeDistance = distance(type, id.type) ?: continue
                        candidates.add(Candidate(listOf(1, if (id.identifiable.referTo) 0 else 1, 0, typeDistance), id.identifiable))
                    }
                    CrossReferenceMatch(nearest(candidates).distinctBy { it.identifiedBy.asString() })
                }
            }
        }

    /** the 'globally-identify' for the type: the nearest declared type that it conforms to wins, equally near different declarations are ambiguous */
    fun globalIdentifyingExpressionFor(typeQualifiedName: QualifiedName): CrossReferenceMatch<GlobalIdentifiable> = _globalCache.getOrPut(typeQualifiedName) {
        val type = typesDomain.findTypeByQualifiedNameOrNull(typeQualifiedName)
        when (type) {
            null -> CrossReferenceMatch.none()
            else -> {
                val candidates = _global.mapNotNull { (t, gid) -> distance(type, t)?.let { Candidate(listOf(it), gid) } }
                CrossReferenceMatch(nearest(candidates).distinctBy { it.identifiedBy.asString() })
            }
        }
    }

    private val _byIndexCache = mutableMapOf<QualifiedName, Boolean>()

    /** the data and interface types of the domain that conform to [type], [type] included */
    fun typesConformingTo(type: TypeDefinition): List<TypeDefinition> =
        typesDomain.namespace.flatMap { it.ownedTypes }.filter { (it is DataType || it is InterfaceType) && null != distance(it, type) }

    /** true if a 'refer-to' line (top-level or in a 'scope' block) names [type] or a supertype of it */
    fun hasReferToLine(type: TypeDefinition): Boolean =
        (_scopes.flatMap { it.identifiables } + _everywhere).any { it.identifiable.referTo && null != distance(type, it.type) }

    /**
     * identity design v5.1 rule 9: a reference to the type, written without 'by', is looked up through the identity index when no 'refer-to' line
     * names the type or a subtype, and the identity of the type is a 'globally-identify' (or, when the type has none, the identities of
     * its subtypes that have one all are)
     */
    fun isLookedUpByIdentityIndex(typeQualifiedName: QualifiedName): Boolean = _byIndexCache.getOrPut(typeQualifiedName) {
        val type = typesDomain.findTypeByQualifiedNameOrNull(typeQualifiedName) ?: return@getOrPut false
        val family = typesConformingTo(type).ifEmpty { listOf(type) }
        when {
            family.any { hasReferToLine(it) } -> false
            else -> when (val d = identityDefinitions.definitionFor(type)) {
                null -> {
                    val subDefs = family.mapNotNull { identityDefinitions.definitionFor(it) }
                    subDefs.isNotEmpty() && subDefs.all { it.kind == IdentityDefinitionKind.GLOBAL }
                }
                else -> d.kind == IdentityDefinitionKind.GLOBAL
            }
        }
    }

    private val _allIdentifiablesCache = mutableMapOf<QualifiedName, List<Identifiable>>()

    /** every 'identify' (of any 'scope' block, and top-level) whose declared type the type conforms to */
    fun allIdentifiablesFor(typeQualifiedName: QualifiedName): List<Identifiable> = _allIdentifiablesCache.getOrPut(typeQualifiedName) {
        val type = typesDomain.findTypeByQualifiedNameOrNull(typeQualifiedName)
        when (type) {
            null -> emptyList()
            else -> (_scopes.flatMap { it.identifiables } + _everywhere)
                .filter { null != distance(type, it.type) }
                .map { it.identifiable }
                .distinct()
        }
    }

    /**
     * the 'import' and 'inherit' declarations of the scope definitions for the type and its supertypes, nearest first
     */
    fun scopeImportsFor(typeQualifiedName: QualifiedName): List<ScopeImport> = _scopeImportsCache.getOrPut(typeQualifiedName) {
        val type = typesDomain.findTypeByQualifiedNameOrNull(typeQualifiedName)
        when (type) {
            null -> emptyList()
            else -> {
                // the lines of all scope blocks for the type and its supertypes, nearest first (a line in several blocks counts once)
                val candidates = _scopes.mapNotNull { sc -> distance(type, sc.type)?.let { Candidate(listOf(it), sc.definition) } }
                candidates.sortedBy { it.key.first() }.flatMap { it.item.scopeImports }.distinctBy { it.asString() }
            }
        }
    }

    fun referencesFor(typeQualifiedName: QualifiedName): List<CrossReferenceMatch<ReferenceExpression>> = _referencesCache.getOrPut(typeQualifiedName) {
        val type = typesDomain.findTypeByQualifiedNameOrNull(typeQualifiedName)
        when (type) {
            null -> emptyList()
            else -> {
                // key: what the reference expression is about, so a nearer 'in' block replaces a farther one for the same property
                val byKey = linkedMapOf<String, MutableList<Candidate<ReferenceExpression>>>()
                for (ref in _references) {
                    val d = distance(type, ref.type) ?: continue
                    for (re in ref.definition.referenceExpressionList.withWhenOptions()) {
                        byKey.getOrPut(keyFor(re)) { mutableListOf() }.add(Candidate(listOf(d), re))
                    }
                }
                byKey.values.map { cands ->
                    val found = nearest(cands).distinctBy { re -> re.asString() }
                    when {
                        // 'forall' blocks with one header in 'in T' blocks of several definitions (a base and an extending one) are one block:
                        // a line inside has the key (T, forall..., property), so their lines are merged (Definition refdef)
                        found.size > 1 && found.all { it is ReferenceExpressionCollection } ->
                            CrossReferenceMatch(listOf(ReferenceExpressionCollectionView(found.first() as ReferenceExpressionCollection, found.flatMap { (it as ReferenceExpressionCollection).referenceExpressionList })))

                        else -> CrossReferenceMatch(found)
                    }
                }
            }
        }
    }

    private fun keyFor(re: ReferenceExpression): String = when (re) {
        is ReferenceExpressionProperty -> "property " + re.referringPropertyNavigation.asString()
        is ReferenceExpressionCollection -> "forall " + re.expression.asString() + " " + (re.ofTypeDefinition.map { it.qualifiedName.value } + re.ofType.filter { null == it.resolved }.map { it.key.asString(".") }).joinToString(" | ") + (re.condition?.let { " when " + it.asString() } ?: "")
        else -> re.asString()
    }

    private fun <T> nearest(candidates: List<Candidate<T>>): List<T> {
        val comparator = Comparator<List<Int>> { a, b ->
            a.zip(b).map { (x, y) -> x.compareTo(y) }.firstOrNull { it != 0 } ?: 0
        }
        val min = candidates.map { it.key }.minWithOrNull(comparator) ?: return emptyList()
        return candidates.filter { comparator.compare(it.key, min) == 0 }.map { it.item }
    }

    /** the 'global-prefix' of the namespace block that holds 'declaration', null if it has none (or 'declaration' is not a declaration of the domain) */
    fun globalPrefixFor(declaration: Any): String? = _nameContext[ByIdentity(declaration)]?.globalPrefix

    private fun addNameContext(re: ReferenceExpression, nameContext: NameContext) {
        _nameContext[ByIdentity(re)] = nameContext
        if (re is ReferenceExpressionPropertyWhen) re.optionAsProperty.forEach { addNameContext(it, nameContext) }
        if (re is ReferenceExpressionCollection) re.referenceExpressionList.forEach { addNameContext(it, nameContext) }
    }

    private fun resolveTypeOrNull(typesNamespace: TypesNamespace?, imported: List<TypesNamespace>, name: PossiblyQualifiedName): TypeDefinition? =
        typesDomain.findCrossReferenceTypeOrNull(typesNamespace, imported, name)

    /**
     * number of steps from 'type' to 'target' through supertypes and union types,
     * null if 'type' does not conform to 'target'
     */
    fun distance(type: TypeDefinition, target: TypeDefinition): Int? = distance(type, target, 0)

    private fun distance(type: TypeDefinition, target: TypeDefinition, depth: Int): Int? {
        val key = Pair(type, target)
        return if (_distanceCache.containsKey(key)) {
            _distanceCache[key]
        } else {
            val d = when {
                type == target -> 0
                depth > MAX_DEPTH -> null
                else -> {
                    val viaUnion = when (target) {
                        is UnionType -> target.alternatives.mapNotNull { distance(type, it.resolvedDefinition, depth + 1) }.minOrNull()?.plus(1)
                        else -> null
                    }
                    val viaSupertype = type.supertypes.mapNotNull { distance(it.resolvedDefinition, target, depth + 1) }.minOrNull()?.plus(1)
                    val viaAny = when (target) {
                        StdLibDefault.AnyType.resolvedDefinition -> ANY_DISTANCE
                        else -> null
                    }
                    listOfNotNull(viaUnion, viaSupertype, viaAny).minOrNull()
                }
            }
            _distanceCache[key] = d
            d
        }
    }

    private companion object {
        const val MAX_DEPTH = 100
        const val ANY_DISTANCE = 1000
    }
}
