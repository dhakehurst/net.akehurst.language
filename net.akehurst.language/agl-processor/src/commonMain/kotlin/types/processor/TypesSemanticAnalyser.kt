/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.OptionHolder
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.UnionType
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.api.TupleTypeInstance
import net.akehurst.language.types.api.PrimitiveType
import net.akehurst.language.types.api.SingletonType
import net.akehurst.language.types.api.TupleType
import net.akehurst.language.types.api.CollectionType
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.asm.TypeInstanceSimple
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.types.asm.StdLibDefault

/** a type named in a types definition: [item] is the property, parameter or type it is used in (for the location) */
/** a property or tuple field [what] that is marked [characteristic] ('cmp' or 'ref'), or unmarked (null, a stored property or a tuple field); [item] is used for the location */
internal class CompositeReferenceToCheck(val owner: TypeDefinition, val item: Any, val what: String, val characteristic: PropertyCharacteristic?, val typeInstance: TypeInstance)

internal class TypeReferenceToCheck(val namespace: QualifiedName, val owner: TypeDefinition, val item: Any, val typeInstance: TypeInstance, val usedAs: String)

internal class TypesSemanticAnalyser : SemanticAnalyser<TypesDomain, SentenceContext> {

    companion object {
        const val OPTION_INCLUDE_STD = "include-std"


        private fun isGeneratedName(name: String) = name.contains('$')

        /** an error for each name in [asm] that only a generated type can have, see [AglTypes.OPTIONS_KEY_ALLOW_GENERATED_NAMES] */
        fun checkNoGeneratedNames(asm: TypesDomain, locationMap: LocationMap?): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            fun error(item: Any, owner: Any?, what: String, name: String) = issues.error(
                locationMap?.get(item) ?: owner?.let { locationMap?.get(it) }, TypesIssues.TYP_001_GENERATED_NAME,
                "The $what name '$name' contains '$', such names are only generated and can't be defined"
            )
            fun checkTypeInstance(item: Any, owner: Any, ti: TypeInstance) {
                if (ti is TupleTypeInstance) {
                    ti.typeArguments.forEach { if (isGeneratedName(it.name.value)) error(item, owner, "tuple type argument", it.name.value) }
                }
                ti.typeArguments.forEach { checkTypeInstance(item, owner, it.type) }
            }
            asm.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                if (isGeneratedName(ns.qualifiedName.value)) error(ns, null, "namespace", ns.qualifiedName.value)
                ns.ownedTypes.forEach { td ->
                    if (isGeneratedName(td.name.value)) error(td, null, "type", td.name.value)
                    td.typeParameters.forEach { if (isGeneratedName(it.name.value)) error(td, null, "type parameter", it.name.value) }
                    if (td is EnumType) td.literals.forEach { if (isGeneratedName(it)) error(td, null, "enum literal", it) }
                    td.supertypes.forEach { checkTypeInstance(td, td, it) }
                    if (td is UnionType) td.alternatives.forEach { checkTypeInstance(td, td, it) }
                    td.property.forEach { p ->
                        if (isGeneratedName(p.name.value)) error(p, td, "property", p.name.value)
                        checkTypeInstance(p, td, p.typeInstance)
                    }
                    td.method.forEach { m ->
                        if (isGeneratedName(m.name.value)) error(m, td, "method", m.name.value)
                        m.parameters.forEach { pd ->
                            if (isGeneratedName(pd.name.value)) error(m, td, "method parameter", pd.name.value)
                            checkTypeInstance(m, td, pd.typeInstance)
                        }
                        checkTypeInstance(m, td, m.returnType)
                    }
                    val constructors = when (td) {
                        is DataType -> td.constructors
                        is ValueType -> td.constructors
                        else -> emptyList()
                    }
                    constructors.forEach { c ->
                        c.parameters.forEach { pd ->
                            // a parameter that sets a property is already checked with the property
                            if (null == pd.property) {
                                if (isGeneratedName(pd.name.value)) error(pd, td, "constructor parameter", pd.name.value)
                                checkTypeInstance(pd, td, pd.typeInstance)
                            }
                        }
                    }
                }
            }
            return issues
        }

        /**
         * The properties and tuple fields written in [definition] that say 'cmp' or 'ref', and the stored properties and tuple fields that say neither.
         * Collected before the transform domain adds the types created from the grammar to the same domain object,
         * so that only what the types definition says is checked, see [checkCompositeReference].
         */
        fun compositeReferenceIn(definition: TypesDomain): List<CompositeReferenceToCheck> {
            val items = mutableListOf<CompositeReferenceToCheck>()
            fun cmpRef(chrs: Set<PropertyCharacteristic>) = chrs.firstOrNull { it == PropertyCharacteristic.COMPOSITE || it == PropertyCharacteristic.REFERENCE }
            fun tupleFields(item: Any, owner: TypeDefinition, ti: TypeInstance, usedAs: String) {
                if (ti is TupleTypeInstance) {
                    ti.typeArguments.forEach { ta ->
                        items.add(CompositeReferenceToCheck(owner, item, "Tuple field '${ta.name.value}' $usedAs", cmpRef(ta.characteristics), ta.type))
                    }
                }
                ti.typeArguments.forEach { tupleFields(item, owner, it.type, usedAs) }
            }
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.forEach { td ->
                    td.supertypes.forEach { tupleFields(td, td, it, "(in a supertype of '${td.name.value}')") }
                    if (td is UnionType) td.alternatives.forEach { tupleFields(td, td, it, "(in an alternative of union '${td.name.value}')") }
                    td.property.forEach { p ->
                        val cr = cmpRef(p.characteristics)
                        if (null != cr || p.isStored) items.add(CompositeReferenceToCheck(td, p, "Property '${p.name.value}' of '${td.name.value}'", cr, p.typeInstance))
                        tupleFields(p, td, p.typeInstance, "(in the type of property '${p.name.value}' of '${td.name.value}')")
                    }
                    td.method.forEach { m ->
                        m.parameters.forEach { pd -> tupleFields(m, td, pd.typeInstance, "(in the type of parameter '${pd.name.value}' of method '${m.name.value}' of '${td.name.value}')") }
                        tupleFields(m, td, m.returnType, "(in the return type of method '${m.name.value}' of '${td.name.value}')")
                    }
                }
            }
            return items
        }

        /**
         * 'cmp' and 'ref' say whether objects with identity (instances of data or interface types) are owned or referred to.
         *  - A property or tuple field whose type cannot hold such an object (primitive, enum, value, singleton or tuple type,
         *    or a collection of only those) must not say 'cmp' or 'ref': an ERROR (TP4, David 18 Dec 2026).
         *  - Nor may one whose type can hold anything (Any, a type parameter, or a collection of those), because it cannot be checked:
         *    an ERROR; it is left unmarked and treated as 'cmp' (TP20 d, David 23 Dec 2026).
         *  - Every other stored property or tuple field whose type can hold an object (a data, interface or union type, or a collection of those)
         *    must say 'cmp' or 'ref': an ERROR if it says neither (TP21 a, David 23 Dec 2026).
         *  - One whose type can hold values as well as such objects (a mixed union, e.g. 'String | Item', or a collection of one)
         *    must not say 'ref', only 'cmp': an ERROR (EP79, David 24 Dec 2026).
         * A type that does not resolve is not checked (see [checkTypeReferencesFound]).
         */
        fun checkCompositeReference(items: List<CompositeReferenceToCheck>, locationMap: LocationMap?): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            items.forEach { item ->
                val loc = locationMap?.get(item.item) ?: locationMap?.get(item.owner)
                val ti = item.typeInstance
                val sig = ti.signature(item.owner.namespace, 0)
                val chr = item.characteristic
                when {
                    // a type that does not (yet) resolve, or holds one that does not (e.g. std not added yet), is checked once it does
                    isFullyResolved(ti).not() -> Unit
                    null != chr && ti.canHoldObject.not() -> issues.error(
                        loc, TypesIssues.TYP_002_CHARACTERISTIC_ON_VALUE_TYPE,
                        "${item.what} is marked '${chr.asString()}', but its type '$sig' cannot hold an object with identity, 'cmp' and 'ref' are only for data and interface types (or collections, unions of them)"
                    )

                    null != chr && ti.canHoldAnything -> issues.error(
                        loc, TypesIssues.TYP_003_CHARACTERISTIC_ON_ANY,
                        "${item.what} is marked '${chr.asString()}', but its type '$sig' can hold any value or object, so 'cmp'/'ref' cannot be checked"
                    )

                    chr == PropertyCharacteristic.REFERENCE && isMixedUnion(ti) -> issues.error(
                        loc, TypesIssues.TYP_004_REF_ON_MIXED_TYPE,
                        "${item.what} is marked 'ref', but its type '$sig' can hold values as well as objects with identity, and 'ref' is only for types that hold only objects"
                    )

                    null == chr && ti.canHoldObject && ti.canHoldAnything.not() -> issues.error(
                        loc, TypesIssues.TYP_005_CHARACTERISTIC_MISSING,
                        "${item.what} must be marked 'cmp' or 'ref', because its type '$sig' can hold an object with identity"
                    )

                    else -> Unit
                }
            }
            return issues
        }

        /**
         * true if [ti] is a mixed union, one that can hold values (primitive, enum, value, singleton or tuple types, or collections of only those)
         * as well as objects with identity, or a collection with such a union as a type argument (EP79).
         * Each type argument is asked on its own: 'Map<String, B>' is not mixed, its keys are values and its values objects.
         */
        private fun isMixedUnion(ti: TypeInstance): Boolean {
            val def = ti.resolvedDefinitionOrNull ?: return false
            return when (def) {
                is CollectionType -> ti.typeArguments.any { isMixedUnion(it.type) }
                is UnionType -> ti.canHoldObject && canHoldValue(ti, mutableSetOf())
                else -> false
            }
        }

        private fun canHoldValue(ti: TypeInstance, visited: MutableSet<TypeDefinition>): Boolean {
            val def = ti.resolvedDefinitionOrNull ?: return false
            return when (def) {
                is PrimitiveType, is EnumType, is ValueType, is SingletonType, is TupleType -> true
                is CollectionType -> ti.canHoldObject.not()
                is UnionType -> visited.add(def) && def.alternatives.any { canHoldValue(it, visited) }
                else -> false
            }
        }

        /** true if [ti], its type arguments and (for a union) its alternatives all resolve; a type parameter counts as resolved */
        private fun isFullyResolved(ti: TypeInstance, visited: MutableSet<TypeDefinition> = mutableSetOf()): Boolean {
            val def = ti.resolvedDefinitionOrNull
            return when {
                null == def -> (ti as? TypeInstanceSimple)?.namesTypeParameterOfContext ?: (ti is net.akehurst.language.types.asm.TypeParameterReference)
                ti.typeArguments.any { isFullyResolved(it.type, visited).not() } -> false
                def is UnionType && visited.add(def) -> def.alternatives.all { isFullyResolved(it, visited) }
                else -> true
            }
        }

        /**
         * The type references written in [definition] (property, constructor parameter, supertype and union alternative types).
         * Collected before the transform domain adds the types created from the grammar to the same domain object,
         * so that only what the types definition says is checked. (issue #20)
         */
        fun typeReferencesIn(definition: TypesDomain): List<TypeReferenceToCheck> {
            val refs = mutableListOf<TypeReferenceToCheck>()
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.forEach { td ->
                    fun add(item: Any, ti: TypeInstance, usedAs: String) = refs.add(TypeReferenceToCheck(ns.qualifiedName, td, item, ti, usedAs))
                    td.supertypes.forEach { add(td, it, "(a supertype of '${td.name.value}')") }
                    when (td) {
                        is UnionType -> td.alternatives.forEach { add(td, it, "(an alternative of union '${td.name.value}')") }
                        else -> Unit
                    }
                    td.property.forEach { p -> add(p, p.typeInstance, "(of property '${p.name.value}' of '${td.name.value}')") }
                    td.method.forEach { m ->
                        m.parameters.forEach { pd -> add(m, pd.typeInstance, "(of parameter '${pd.name.value}' of method '${m.name.value}' of '${td.name.value}')") }
                        add(m, m.returnType, "(the return type of method '${m.name.value}' of '${td.name.value}')")
                    }
                    val constructors = when (td) {
                        is DataType -> td.constructors
                        is ValueType -> td.constructors
                        else -> emptyList()
                    }
                    constructors.forEach { c ->
                        // a parameter that sets a property is already checked with the property
                        c.parameters.filter { null == it.property }.forEach { pd ->
                            add(pd, pd.typeInstance, "(of constructor parameter '${pd.name.value}' of '${td.name.value}')")
                        }
                    }
                }
            }
            return refs
        }

        /**
         * Each import of a namespace of [definition] must name a namespace of [complete], the types domain once std,
         * the grammar namespaces and the types created by the transform are added (e.g. by '#create-missing-types').
         * The [locationMap] is that of the types definition.
         */
        fun checkImportsFound(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.import.forEach { imp ->
                    if (null == complete.findNamespaceOrNull(imp.asQualifiedName)) {
                        issues.error(
                            locationMap?.get(ns), TypesIssues.TYP_006_IMPORT_NOT_FOUND,
                            "Import '${imp.value}' in namespace '${ns.qualifiedName.value}' is not found: there is no such namespace in the types definition, the grammar or the transform"
                        )
                    }
                }
            }
            return issues
        }

        /**
         * Each type named in [refs] (and in its type arguments) must be found in [complete], the types domain once std,
         * the grammar namespaces and the types created from the grammar are added; looked up as documented in types.md:
         * own types, imports, then the other namespaces of the domain (std last).
         * A name that is a type parameter of the type it is used in is not a type reference.
         * A generic type must be given as many type arguments as it has type parameters (EP76).
         * The [locationMap] is that of the types definition. (issue #20)
         */
        fun checkTypeReferencesFound(refs: List<TypeReferenceToCheck>, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            refs.forEach { ref ->
                val completeNs = complete.findNamespaceOrNull(ref.namespace) ?: return@forEach
                val typeParams = ref.owner.typeParameters.map { it.name }.toSet()
                fun notFound(ti: TypeInstance): List<PossiblyQualifiedName> = when (ti) {
                    is TypeInstanceSimple -> {
                        val n = ti.qualifiedOrImportedTypeName
                        val self = when {
                            n is SimpleName && typeParams.contains(n) -> emptyList()
                            null == (completeNs.findVisibleTypeByPossiblyQualifiedNameOrNull(n) ?: complete.findFirstDefinitionByPossiblyQualifiedNameOrNull(n)) -> listOf(n)
                            else -> emptyList()
                        }
                        self + ti.typeArguments.flatMap { notFound(it.type) }
                    }

                    else -> ti.typeArguments.flatMap { notFound(it.type) }
                }
                notFound(ref.typeInstance).forEach { n ->
                    issues.error(
                        locationMap?.get(ref.item) ?: locationMap?.get(ref.owner), TypesIssues.TYP_007_TYPE_NOT_FOUND,
                        "Type '${n.value}' ${ref.usedAs} is not found in namespace '${ref.namespace.value}', its imports, or the other namespaces of the types domain"
                    )
                }
                // EP76 (David 2026-12-22): a generic type is always given its type arguments, e.g. 'List<String>', never 'List'
                fun wrongArgumentCount(ti: TypeInstance): List<Triple<PossiblyQualifiedName, Int, Int>> = when (ti) {
                    is TypeInstanceSimple -> {
                        val n = ti.qualifiedOrImportedTypeName
                        val def = when {
                            n is SimpleName && typeParams.contains(n) -> null
                            else -> completeNs.findVisibleTypeByPossiblyQualifiedNameOrNull(n) ?: complete.findFirstDefinitionByPossiblyQualifiedNameOrNull(n)
                        }
                        val self = when {
                            null == def -> emptyList()
                            def.typeParameters.size != ti.typeArguments.size -> listOf(Triple(n, def.typeParameters.size, ti.typeArguments.size))
                            else -> emptyList()
                        }
                        self + ti.typeArguments.flatMap { wrongArgumentCount(it.type) }
                    }

                    else -> ti.typeArguments.flatMap { wrongArgumentCount(it.type) }
                }
                wrongArgumentCount(ref.typeInstance).forEach { (n, expected, given) ->
                    issues.error(
                        locationMap?.get(ref.item) ?: locationMap?.get(ref.owner), TypesIssues.TYP_008_TYPE_ARGUMENT_COUNT,
                        "Type '${n.value}' ${ref.usedAs} needs $expected type argument(s), $given given"
                    )
                }
            }
            return issues
        }

        /**
         * F11 (formal typing, David 25 Dec 2026): a property with the name of an inherited property redefines it; its type must conform
         * to the inherited type (so a value read through the supertype has the type the supertype says),
         * and be the same type if either property is 'var' (a value written through the supertype must fit the redefined type).
         * Checked on [complete] (once std and the grammar types are added), reported at the property of [definition].
         * A type that does not resolve (reported elsewhere) or names a type parameter is not checked.
         */
        fun checkRedefinedProperties(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.filterIsInstance<StructuredType>().forEach { dtd ->
                    val td = complete.findTypeByQualifiedNameOrNull(dtd.qualifiedName) as? StructuredType ?: dtd
                    td.property.forEach { p ->
                        val pt = p.typeInstance
                        if (null == pt.resolvedDefinitionOrNull) return@forEach
                        td.supertypes.forEach { st ->
                            val inherited = if (null == st.resolvedDefinitionOrNull) null else st.findAllResolvedPropertyOrNull(p.name)
                            val it = inherited?.typeInstance
                            if (null != inherited && null != it && null != it.resolvedDefinitionOrNull) {
                                // only a var in the supertype can be written through it; a var redefining a val is written through the subtype only
                                val invariant = inherited.isReadWrite
                                val ok = pt.conformsTo(it) && (invariant.not() || it.conformsTo(pt))
                                if (ok.not()) {
                                    val ptS = pt.signature(ns, 0)
                                    val itS = it.signature(ns, 0)
                                    val sts = st.signature(ns, 0)
                                    val need = if (invariant) "the same type as" else "a type that conforms to"
                                    val hint = if (invariant) "Give it the type '$itS', a 'var' property can be written through '$sts'" else "Give it '$itS' or a subtype of it"
                                    issues.error(
                                        locationMap?.get(dtd.findOwnedPropertyOrNull(p.name) ?: dtd) ?: locationMap?.get(dtd),
                                        null,
                                        "Property '${p.name.value}' of '${td.name.value}' redefines property '${p.name.value}' of '$sts' and must have $need '$itS', it has '$ptS'",
                                        "$hint (see 'Redefined properties' in the types documentation)."
                                    )
                                }
                            }
                        }
                    }
                }
            }
            return issues
        }

        /**
         * W1: the supertype relation on the types of [definition] is acyclic; W3: no unguarded cycle through named unions (review decision C5a,
         * David 27 Dec 2026): a named union occurring as an alternative (directly, or as an alternative of an alternative that is a named union)
         * is unguarded; inside a type argument or a tuple field it is guarded, and recursion through it is allowed ('union Json = String | List<Json>').
         * Each type on a cycle is reported (review item A5). Supertypes and alternatives that do not resolve (yet) are not followed.
         */
        /**
         * R4c (B25-E, David 28 Dec 2026): which properties may be 'idn' (part of the identity used by '=='). An 'idn' property must be
         * a property of a data type; a stored 'val' set by the constructor, or a derived property implemented in Kotlin
         * (a derived 'idn' with no Kotlin implementation is an ERROR until the types DSL has defining expressions, issue #84);
         * not a 'var' and not a 'ref' (a reference is resolved later, the key is fixed when the constructor ends).
         */
        fun checkIdnProperties(definition: TypesDomain, locationMap: LocationMap?): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.filterIsInstance<StructuredType>().forEach { td ->
                    td.property.filter { it.isIdentity }.forEach { p ->
                        val why = when {
                            td !is DataType -> "only properties of a data type can be 'idn'"
                            p.isReference -> "a 'ref' property can't be 'idn' (a reference is resolved later, the identity is fixed when the constructor ends)"
                            p.isReadWrite -> "a 'var' property can't be 'idn' (the identity is fixed when the constructor ends)"
                            p.isDerived && null == td.implementation -> "a derived 'idn' property needs a Kotlin implementation (defining expressions in the types DSL are issue #84)"
                            p.isStored && p.isConstructor.not() -> "a stored 'idn' property must be set by the constructor"
                            else -> null
                        }
                        if (null != why) issues.error(
                            locationMap?.get(p) ?: locationMap?.get(td), TypesIssues.TYP_030_IDN_PROPERTY,
                            "Property '${p.name.value}' of '${td.name.value}': $why"
                        )
                    }
                }
            }
            return issues
        }

        fun checkCycles(definition: TypesDomain, locationMap: LocationMap?): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            fun sig(td: TypeDefinition) = td.qualifiedName.value
            // a path from [start] back to [start] through [next], or null
            fun cycleFrom(start: TypeDefinition, next: (TypeDefinition) -> List<TypeDefinition>): List<TypeDefinition>? {
                val visited = mutableSetOf<TypeDefinition>()
                fun dfs(td: TypeDefinition, path: List<TypeDefinition>): List<TypeDefinition>? {
                    for (n in next(td)) {
                        if (n == start) return path + n
                        if (visited.add(n)) dfs(n, path + n)?.let { return it }
                    }
                    return null
                }
                return dfs(start, listOf(start))
            }
            fun supertypeDefs(td: TypeDefinition) = td.supertypes.mapNotNull { it.resolvedDefinitionOrNull }
            fun unguardedUnions(td: TypeDefinition): List<TypeDefinition> {
                if (td !is UnionType) return emptyList()
                val result = mutableListOf<TypeDefinition>()
                fun alt(ti: TypeInstance) {
                    when (ti) {
                        is net.akehurst.language.types.asm.UnionTypeInstance -> ti.writtenAlternatives.forEach { alt(it) }
                        else -> (ti.resolvedDefinitionOrNull as? UnionType)?.let { if (ti.typeArguments.isEmpty()) result.add(it) }
                    }
                }
                td.alternatives.forEach { alt(it) }
                return result
            }
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.forEach { td ->
                    cycleFrom(td, ::supertypeDefs)?.let { cycle ->
                        issues.error(
                            locationMap?.get(td), TypesIssues.TYP_016_SUPERTYPE_CYCLE,
                            "Type '${td.name.value}' is its own supertype: ${cycle.joinToString(separator = " : ") { sig(it) }}"
                        )
                    }
                    if (td is UnionType) {
                        cycleFrom(td, ::unguardedUnions)?.let { cycle ->
                            issues.error(
                                locationMap?.get(td), TypesIssues.TYP_017_UNGUARDED_UNION_CYCLE,
                                "Union '${td.name.value}' is one of its own alternatives: ${cycle.joinToString(separator = " -> ") { sig(it) }}"
                            )
                        }
                    }
                }
            }
            return issues
        }

        /**
         * W8 (review decision C6a, David 27 Dec 2026): a property name inherited from several supertypes, and not redefined in the type,
         * must have (after substitution) one inherited type that conforms to every other inherited type of that name and is the same as each one that is 'var';
         * that property is the one the type gets. Equal types never clash. Otherwise an ERROR, whose hint is to redefine the property (W6 then checks it).
         * Checked on [complete] (once std and the grammar types are added), reported at the type of [definition].
         * A type that does not resolve (reported elsewhere) is not checked.
         */
        fun checkPropertiesFromSeveralSupertypes(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.filterIsInstance<StructuredType>().forEach { dtd ->
                    val td = complete.findTypeByQualifiedNameOrNull(dtd.qualifiedName) as? StructuredType ?: dtd
                    if (td.supertypes.size < 2) return@forEach
                    val self = td.type(td.typeParameters.map { net.akehurst.language.types.asm.TypeParameterReference(td, it.name).asTypeArgument }, false)
                    val bySupertype = (self as? net.akehurst.language.types.asm.TypeInstanceAbstract)?.resolvedPropertiesBySupertype() ?: return@forEach
                    val owned = td.property.map { it.name }.toSet()
                    val names = bySupertype.flatMap { it.second.keys }.distinct().filter { it !in owned }
                    names.forEach { n ->
                        val inherited = bySupertype.mapNotNull { (st, props) -> props[n]?.let { Pair(st, it) } }
                        val types = inherited.map { it.second.typeInstance }
                        if (inherited.size < 2 || types.any { null == it.resolvedDefinitionOrNull && it !is net.akehurst.language.types.asm.TypeParameterReference }) return@forEach
                        val ok = inherited.any { (_, c) ->
                            inherited.all { (_, o) -> c.typeInstance.conformsTo(o.typeInstance) && (o.isReadWrite.not() || o.typeInstance.conformsTo(c.typeInstance)) }
                        }
                        if (ok.not()) {
                            val list = inherited.joinToString { (st, p) -> "'${p.typeInstance.signature(ns, 0)}' (${if (p.isReadWrite) "var" else "val"}) from '${st.signature(ns, 0)}'" }
                            issues.error(
                                locationMap?.get(dtd), TypesIssues.TYP_018_INHERITED_PROPERTY_CONFLICT,
                                "Property '${n.value}' of '${td.name.value}' is inherited with the types $list, and none of them conforms to all the others"
                            )
                        }
                    }
                }
            }
            return issues
        }

        private val OptionHolder.includeStd:Boolean get() = this[OPTION_INCLUDE_STD] ?: false
    }

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private val _resolvedReferences = mutableListOf<ResolvedReference>()


    override fun clear() {
        _issues.clear()
        _resolvedReferences.clear()
    }

    // a type reference that is not found (e.g. 'id: Strin') can't be checked here: std, the grammar namespaces and the types
    // created from the grammar are added to the domain after this analysis, see [checkTypeReferencesFound], called by the language processor.
    override fun analyse(sentenceIdentity: Any?, asm: TypesDomain, locationMap: LocationMap?, options: SemanticAnalysisOptions<SentenceContext>): SemanticAnalysisResult {
        if (options.other[AglTypes.OPTIONS_KEY_ALLOW_GENERATED_NAMES] as Boolean? != true) {
            _issues.addAllFrom(checkNoGeneratedNames(asm, locationMap))
        }
        if (asm.options.includeStd) {
            asm.addNamespace(StdLibDefault)
        }
        // types that resolve in the definition alone (e.g. with '#include-std') are checked here,
        // the others once the grammar namespaces and std are added (the same issue is only reported once)
        asm.resolveImports()
        _issues.addAllFrom(checkCycles(asm, locationMap))
        _issues.addAllFrom(checkCompositeReference(compositeReferenceIn(asm), locationMap))
        _issues.addAllFrom(checkIdnProperties(asm, locationMap))
        asm.reportDuplicateDefinitionName(_issues, locationMap, "type", TypesIssues.TYP_014_DUPLICATE_TYPE)
        return SemanticAnalysisResultDefault(_resolvedReferences, _issues)
    }

}