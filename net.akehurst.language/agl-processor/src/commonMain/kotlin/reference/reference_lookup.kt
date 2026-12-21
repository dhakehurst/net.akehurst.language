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
    private val _globalCache = mutableMapOf<QualifiedName, CrossReferenceMatch<GlobalIdentifiable>>()
    private val _references = mutableListOf<ResolvedReferenceDefinition>()

    private val _nameContext = mutableMapOf<ByIdentity, NameContext>()

    /** the top-level 'import-into-scope' declarations of all namespace blocks */
    val importsIntoScope: List<ScopeImport> by lazy {
        crossReferenceDomain.declarationsForNamespace.flatMap { decl ->
            decl.findOwnedScopeDefinitionForTypeOrNull(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last)?.scopeImports?.filter { it.intoScope } ?: emptyList()
        }
    }
    private val _distanceCache = mutableMapOf<Pair<TypeDefinition, TypeDefinition>, Int?>()
    private val _isScopeCache = mutableMapOf<QualifiedName, Boolean>()
    private val _identifyCache = mutableMapOf<Pair<QualifiedName, QualifiedName>, CrossReferenceMatch<Identifiable>>()
    private val _scopeImportsCache = mutableMapOf<QualifiedName, List<ScopeImport>>()
    private val _referencesCache = mutableMapOf<QualifiedName, List<CrossReferenceMatch<ReferenceExpression>>>()

    init {
        for (decl in crossReferenceDomain.declarationsForNamespace) {
            val typesNamespace = typesDomain.findNamespaceOrNull(decl.namespace.qualifiedName)
            val imported = decl.importedNamespaces.mapNotNull { typesDomain.findNamespaceOrNull(it.asQualifiedName) }
            val nameContext = NameContext(typesNamespace, imported, decl.globalPrefix)
            decl.scopeDefinition.forEach { sd -> sd.scopeImports.forEach { _nameContext[ByIdentity(it)] = nameContext } }
            decl.references.forEach { ref -> ref.referenceExpressionList.forEach { addNameContext(it, nameContext) } }
            for (scopeDef in decl.scopeDefinition) {
                val scopeTypeName = scopeDef.scopeForType.key
                val ids = scopeDef.identifiables.mapNotNull { id ->
                    resolveTypeOrNull(typesNamespace, imported, id.typeDefinition.key)?.let { ResolvedIdentifiable(it, id) }
                }
                if (CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last == scopeTypeName) {
                    _everywhere.addAll(ids)
                } else {
                    resolveTypeOrNull(typesNamespace, imported, scopeTypeName)?.let { _scopes.add(ResolvedScope(it, ids, scopeDef)) }
                }
            }
            for (gid in decl.globalIdentifiable) {
                resolveTypeOrNull(typesNamespace, imported, gid.typeDefinition.key)?.let { _global.add(Pair(it, gid)) }
            }
            for (ref in decl.references) {
                resolveTypeOrNull(typesNamespace, imported, ref.inType.key)?.let { _references.add(ResolvedReferenceDefinition(it, ref)) }
            }
        }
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
                                candidates.add(Candidate(listOf(0, scopeDistance, typeDistance), id.identifiable))
                            }
                        }
                    }
                    // top-level identify applies in every scope, after any scope block
                    for (id in _everywhere) {
                        val typeDistance = distance(type, id.type) ?: continue
                        candidates.add(Candidate(listOf(1, 0, typeDistance), id.identifiable))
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
                    for (re in ref.definition.referenceExpressionList) {
                        byKey.getOrPut(keyFor(re)) { mutableListOf() }.add(Candidate(listOf(d), re))
                    }
                }
                byKey.values.map { CrossReferenceMatch(nearest(it).distinctBy { re -> re.asString() }) }
            }
        }
    }

    private fun keyFor(re: ReferenceExpression): String = when (re) {
        is ReferenceExpressionProperty -> "property " + re.referringPropertyNavigation.asString()
        is ReferenceExpressionCollection -> "forall " + re.expression.asString() + " " + re.ofTypeName.joinToString(" | ") { it.value } + (re.condition?.let { " when " + it.asString() } ?: "")
        else -> re.asString()
    }

    private fun <T> nearest(candidates: List<Candidate<T>>): List<T> {
        val comparator = Comparator<List<Int>> { a, b ->
            a.zip(b).map { (x, y) -> x.compareTo(y) }.firstOrNull { it != 0 } ?: 0
        }
        val min = candidates.map { it.key }.minWithOrNull(comparator) ?: return emptyList()
        return candidates.filter { comparator.compare(it.key, min) == 0 }.map { it.item }
    }

    /**
     * the type named 'typeName' in a type reference of 'declaration' (a ReferenceExpression or ScopeImport of the domain),
     * resolved like the other declared type names (see class comment).
     * For an object that is not a declaration of the domain only a qualified name is resolved.
     */
    fun findTypeNamedIn(declaration: Any, typeName: PossiblyQualifiedName): TypeDefinition? {
        val ctx = _nameContext[ByIdentity(declaration)]
        return when {
            null != ctx -> resolveTypeOrNull(ctx.typesNamespace, ctx.imported, typeName)
            typeName is QualifiedName -> typesDomain.findTypeByQualifiedNameOrNull(typeName)
            else -> null
        }
    }

    /** the 'global-prefix' of the namespace block that holds 'declaration', null if it has none (or 'declaration' is not a declaration of the domain) */
    fun globalPrefixFor(declaration: Any): String? = _nameContext[ByIdentity(declaration)]?.globalPrefix

    private fun addNameContext(re: ReferenceExpression, nameContext: NameContext) {
        _nameContext[ByIdentity(re)] = nameContext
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
