/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.reference.asm

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.api.DeclarationsForNamespace
import net.akehurst.language.reference.api.ReferenceExpression
import net.akehurst.language.reference.api.ReferenceExpressionCollection
import net.akehurst.language.reference.api.ReferenceExpressionProperty
import net.akehurst.language.reference.api.withWhenOptions
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.types.api.UnionType
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesNamespaceSimple
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.Namespace
import net.akehurst.language.base.asm.NamespaceAbstract

/**
 * Reading the definitions that a references text extends (q29b.6): an extended definition of another language is shared read-only,
 * with the types namespaces its lines use.
 */
object ReferencesExtension {

    /**
     * The types namespace the lines of [decl] read: its qualified name (q29b.3). Where there is no types namespace of that name (e.g. the types
     * are in a namespace with a one-part name), a namespace of that name with no types of its own that imports what the definition's namespace
     * imports, so that the lines find their types only through the imports (David 2 January 2027; not an error).
     */
    fun typesNamespaceFor(decl: DeclarationsForNamespace, typesDomain: TypesDomain): TypesNamespace =
        typesDomain.findNamespaceOrNull(decl.qualifiedName)
            ?: TypesNamespaceSimple(decl.qualifiedName, import = decl.importedNamespaces).also {
                @Suppress("UNCHECKED_CAST")
                it.resolveImports(typesDomain as Domain<Namespace<TypeDefinition>, TypeDefinition>)
            }

    /**
     * For each 'extends' entry of the definitions of [domain] that names no definition of [domain] itself,
     * the qualified names it may stand for: a qualified name as it is, a simple name in the definition's namespace, then in each of its imports.
     */
    fun extendedNamesNotInText(domain: CrossReferenceDomain): List<List<QualifiedName>> {
        val own = domain.declarationsForNamespace
        return own.flatMap { d ->
            d.extends.mapNotNull { ref ->
                val ns = ref.localNamespace
                val names = when (val pqn = ref.reference.asPossiblyQualifiedName) {
                    is QualifiedName -> listOf(pqn)
                    is SimpleName -> (listOf(ns.qualifiedName) + ns.import.map { it.asQualifiedName }).map { pqn.asQualifiedName(it) }
                }
                when {
                    names.any { n -> own.any { it.qualifiedName == n } } -> null
                    else -> names
                }
            }
        }
    }

    /** [definitions] and the definitions they extend, directly or through others, each once */
    fun withBases(definitions: List<DeclarationsForNamespace>): List<DeclarationsForNamespace> {
        val result = mutableListOf<DeclarationsForNamespace>()
        (definitions + definitions.flatMap { ReferencesFlattening.allBasesOf(it) }).forEach { d -> if (result.none { it === d }) result.add(d) }
        return result
    }

    /**
     * The types namespaces that the lines of [definitions] use: the namespaces of the types they name, and of the types those use
     * (supertypes, property types, all types of a namespace, the namespaces it imports), transitively; std is left out.
     */
    fun typesNamespacesUsedBy(definitions: List<DeclarationsForNamespace>): List<TypesNamespace> {
        val types = mutableListOf<TypeDefinition>()
        fun addType(t: TypeDefinition?) {
            if (null == t || t.isTypeUnion) return
            if (types.none { it === t }) types.add(t)
        }

        fun addRefs(refs: List<ResolvableReference<ReferenceKey, TypeDefinition>>) = refs.forEach { r ->
            val t = r.resolved
            when {
                null == t -> Unit
                t.isTypeUnion -> (t as UnionType).alternatives.forEach { addType(it.resolvedDefinitionOrNull) }
                else -> addType(t)
            }
        }

        fun visit(list: List<ReferenceExpression>) {
            list.withWhenOptions().forEach { re ->
                when (re) {
                    is ReferenceExpressionProperty -> addRefs(re.refersTo)
                    is ReferenceExpressionCollection -> {
                        addRefs(re.ofType); visit(re.referenceExpressionList)
                    }
                }
            }
        }
        for (b in definitions) {
            b.scopeDefinition.forEach { sd ->
                sd.scopeForType.resolved?.let { addType(it) }
                sd.identifiables.forEach { addType(it.typeDefinition.resolved) }
                sd.scopeImports.forEach { addRefs(it.ofType) }
            }
            b.globalIdentifiable.forEach { addType(it.typeDefinition.resolved) }
            b.sharedDeclaration.forEach { addType(it.typeDefinition.resolved) }
            b.typeGroup.forEach { addRefs(it.typeDefinition) }
            b.references.forEach { r -> addType(r.inType.resolved); visit(r.referenceExpressionList) }
        }
        val namespaces = mutableListOf<TypesNamespace>()
        var i = 0
        while (i < types.size) {
            val t = types[i++]
            val ns = t.namespace
            if (ns.qualifiedName != StdLibDefault.qualifiedName && namespaces.none { it === ns }) {
                namespaces.add(ns)
                ns.ownedTypes.forEach { addType(it) }
                // the namespaces it imports, as they were resolved in its own language (its lines and types may name their types)
                (ns as? NamespaceAbstract<*>)?.resolvedImportedNamespaces?.forEach { imp -> (imp as? TypesNamespace)?.ownedTypes?.forEach { addType(it) } }
            }
            t.supertypes.forEach { addType(it.resolvedDefinitionOrNull) }
            (t as? StructuredType)?.property?.forEach { pd ->
                addType(pd.typeInstance.resolvedDefinitionOrNull)
                pd.typeInstance.typeArguments.forEach { ta -> addType(ta.type.resolvedDefinitionOrNull) }
            }
        }
        return namespaces
    }

}
