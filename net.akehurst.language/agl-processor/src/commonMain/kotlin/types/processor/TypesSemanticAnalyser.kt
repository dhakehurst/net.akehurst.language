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
import net.akehurst.language.objectgraph.api.checkImplementations
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.UnionType
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.api.isValueKind
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.api.SpecialType
import net.akehurst.language.types.asm.BottomKind
import net.akehurst.language.types.asm.bottomKind
import net.akehurst.language.types.asm.firstDeclarationsOfDefault
import net.akehurst.language.types.asm.viewsAsSupertype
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
import net.akehurst.language.types.asm.PropertyDeclarationStored
import net.akehurst.language.types.asm.PropertyDeclarationDerived
import net.akehurst.language.types.asm.TypeArgumentNamedSimple

/** a type named in a types definition: [item] is the property, parameter or type it is used in (for the location) */
/** a property or tuple field [what] that is marked [characteristic] ('cmp' or 'ref'), or unmarked (null, a stored property or a tuple field); [item] is used for the location */
internal class CompositeReferenceToCheck(
    val owner: TypeDefinition, val item: Any, val what: String, val characteristic: PropertyCharacteristic?, val typeInstance: TypeInstance,
    /** DP40a: the mark ('cmp' or 'ref') of a property marked as a whole, which marks each field of its tuple types that can hold an object with identity */
    val markedByProperty: PropertyCharacteristic? = null
)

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
            fun tupleFields(item: Any, owner: TypeDefinition, ti: TypeInstance, usedAs: String, markedByProperty: PropertyCharacteristic? = null) {
                if (ti is TupleTypeInstance) {
                    ti.typeArguments.forEach { ta ->
                        items.add(CompositeReferenceToCheck(owner, item, "Tuple field '${ta.name.value}' $usedAs", cmpRef(ta.characteristics), ta.type, markedByProperty))
                    }
                }
                // DP40a: the shorthand reaches every tuple in the property's type, at any depth (W4)
                ti.typeArguments.forEach { tupleFields(item, owner, it.type, usedAs, markedByProperty) }
                if (ti is net.akehurst.language.types.asm.UnionTypeInstance) ti.writtenAlternatives.forEach { tupleFields(item, owner, it, usedAs, markedByProperty) }
            }
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.forEach { td ->
                    td.supertypes.forEach { tupleFields(td, td, it, "(in a supertype of '${td.name.value}')") }
                    if (td is UnionType) td.alternatives.forEach { tupleFields(td, td, it, "(in an alternative of union '${td.name.value}')") }
                    td.property.forEach { p ->
                        val cr = cmpRef(p.characteristics)
                        if (null != cr || p.isStored) items.add(CompositeReferenceToCheck(td, p, "Property '${p.name.value}' of '${td.name.value}'", cr, p.typeInstance))
                        tupleFields(p, td, p.typeInstance, "(in the type of property '${p.name.value}' of '${td.name.value}')", cr)
                    }
                    // D5a (David 29 Dec 2026): the rules for 'ref' fields hold wherever a tuple type is written, also in plain constructor parameters
                    val constructors = when (td) {
                        is DataType -> td.constructors
                        is ValueType -> td.constructors
                        else -> emptyList()
                    }
                    constructors.forEach { c ->
                        c.parameters.filter { null == it.property }.forEach { pd -> tupleFields(c, td, pd.typeInstance, "(in the type of constructor parameter '${pd.name.value}' of '${td.name.value}')") }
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
        fun checkCompositeReference(items: List<CompositeReferenceToCheck>, locationMap: LocationMap?, complete: TypesDomain? = null): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            // DP40a: the items that are fields of the tuple types of a property marked as a whole, by property
            val failed = mutableSetOf<Any>()
            items.forEach { item ->
                val before = issues.errors.size
                checkCompositeReferenceItem(item, locationMap, issues)
                if (issues.errors.size > before) failed.add(item.item)
            }
            // DP40a (David 29 Dec 2026): 'ref' on a property of tuple type is a shorthand for 'ref' on each field that can hold an object with identity;
            // the property is given that type (a 'cmp' mark is not part of a tuple type, so the 'cmp' shorthand needs no change of type)
            items.forEach { item ->
                val pd = item.item as? PropertyDeclarationStored
                if (null != pd && item.characteristic == PropertyCharacteristic.REFERENCE && pd.isReference && pd !in failed && isRefShorthand(pd.typeInstance)) {
                    val marked = withRefMarks(pd.typeInstance)
                    // the complete domain (with std and the grammar's types) may hold its own copy of the type
                    val inComplete = complete?.findTypeByQualifiedNameOrNull(item.owner.qualifiedName)?.findOwnedPropertyOrNull(pd.name) as? PropertyDeclarationStored
                    // (a property declaration is equal to another with the same owner name and name, so compare by identity)
                    listOfNotNull(pd, inComplete?.takeIf { it !== pd }).filter { it.isReference }.forEach { it.expandReferenceShorthand(marked) }
                }
            }
            return issues
        }

        /** DP40a: true if 'ref' on a property of type [ti] is the shorthand, [ti] can't hold an object itself but holds tuple types */
        private fun isRefShorthand(ti: TypeInstance): Boolean = isFullyResolved(ti) && ti.canHoldObject.not() && tuplesAt(ti).isNotEmpty()

        /** DP40a: [ti] with 'ref' on each field (of each tuple type written in it, at any depth) that can hold an object with identity and has no mark */
        private fun withRefMarks(ti: TypeInstance): TypeInstance = when {
            ti is TupleTypeInstance -> net.akehurst.language.types.asm.TupleTypeInstanceSimple(
                ti.namespace,
                ti.typeArguments.map { f ->
                    when {
                        null != cmpRefOfField(f) -> f
                        f.type.canHoldObject && f.type.canHoldAnything.not() -> TypeArgumentNamedSimple(f.name, f.type, f.characteristics + PropertyCharacteristic.REFERENCE)
                        else -> TypeArgumentNamedSimple(f.name, withRefMarks(f.type), f.characteristics)
                    }
                },
                ti.isNullable
            )

            ti is net.akehurst.language.types.asm.UnionTypeInstance ->
                net.akehurst.language.types.asm.UnionTypeInstance(ti.namespace, ti.writtenAlternatives.map { withRefMarks(it) }, ti.isNullable)

            ti.resolvedDefinitionOrNull is CollectionType && ti.typeArguments.isNotEmpty() ->
                ti.resolvedDefinition.type(ti.typeArguments.map { withRefMarks(it.type).asTypeArgument }, ti.isNullable)

            else -> ti
        }

        private fun checkCompositeReferenceItem(item: CompositeReferenceToCheck, locationMap: LocationMap?, issues: IssueHolder) {
                val loc = locationMap?.get(item.item) ?: locationMap?.get(item.owner)
                val ti = item.typeInstance
                val sig = ti.signature(item.owner.namespace, 0)
                // DP40a, D5a: a field with no mark of its own, of a property marked as a whole, has the property's mark if it can hold an object with identity
                val chr = item.characteristic
                    ?: item.markedByProperty?.takeIf { isFullyResolved(ti) && ti.canHoldObject && ti.canHoldAnything.not() }
                val tuples = tuplesAt(ti)
                when {
                    // a type that does not (yet) resolve, or holds one that does not (e.g. std not added yet), is checked once it does
                    isFullyResolved(ti).not() -> Unit

                    // DP40a (David 29 Dec 2026): a Pair that can hold an ownable object cannot say whether it owns or refers to it
                    pairHoldingObject(ti) -> issues.error(
                        loc, TypesIssues.TYP_040_PAIR_HOLDS_OBJECT,
                        "${item.what} has the type '$sig', a Pair that can hold an object with identity, which can't be marked 'cmp' or 'ref'"
                    )

                    // DP40a: 'cmp' or 'ref' on a property of tuple type (or a collection of tuples) marks each field that can hold an object with identity
                    null != item.characteristic && null == item.markedByProperty && ti.canHoldObject.not() && tuples.any { t -> t.typeArguments.any { cmpRefOfField(it) != null } } -> issues.error(
                        loc, TypesIssues.TYP_041_PROPERTY_AND_FIELD_MARKED,
                        "${item.what} is marked '${chr!!.asString()}' as a whole, and a tuple type in its type '$sig' also marks fields"
                    )

                    null != item.characteristic && tuples.isNotEmpty() && ti.canHoldObject.not() -> when {
                        tuples.none { t -> t.typeArguments.any { it.type !is TupleTypeInstance && it.type.canHoldObject } } -> issues.error(
                            loc, TypesIssues.TYP_002_CHARACTERISTIC_ON_VALUE_TYPE,
                            "${item.what} is marked '${chr!!.asString()}', but no field of a tuple type in its type '$sig' can hold an object with identity"
                        )

                        else -> Unit
                    }

                    // DP35a, DP36a (David 29 Dec 2026): a singleton has identity but is never owned, so 'cmp' on a type that holds only singletons (and values) is an error
                    chr == PropertyCharacteristic.COMPOSITE && ti.canHoldObject.not() && holdsSingleton(ti) -> issues.error(
                        loc, TypesIssues.TYP_036_CMP_ON_SINGLETON,
                        "${item.what} is marked 'cmp', but its type '$sig' holds singletons (and no other objects with identity), and a singleton is never owned"
                    )

                    // DP32.5c, DP35a (David 29 Dec 2026): 'ref' may refer to a value or singleton type as well as to a data or interface type
                    null != chr && ti.canHoldObject.not() && (chr != PropertyCharacteristic.REFERENCE || canBeReferred(ti).not()) -> issues.error(
                        loc, TypesIssues.TYP_002_CHARACTERISTIC_ON_VALUE_TYPE,
                        when (chr) {
                            PropertyCharacteristic.REFERENCE -> "${item.what} is marked 'ref', but its type '$sig' cannot hold an object with identity, nor a value object, to refer to ('ref' is for data, interface, value and singleton types)"
                            else -> "${item.what} is marked '${chr.asString()}', but its type '$sig' cannot hold an object with identity that can be owned, 'cmp' is only for data and interface types (or collections, unions of them)"
                        }
                    )

                    null != chr && ti.canHoldAnything -> issues.error(
                        loc, TypesIssues.TYP_003_CHARACTERISTIC_ON_ANY,
                        "${item.what} is marked '${chr.asString()}', but its type '$sig' can hold any value or object, so 'cmp'/'ref' cannot be checked"
                    )

                    // DP13a (David 28 Dec 2026): no 'ref' on a ListSeparated, its separators are tokens, not referents
                    chr == PropertyCharacteristic.REFERENCE && referredPositionOf(ti, includeCollections = true) { it.resolvedDefinitionOrNull == StdLibDefault.ListSeparated } -> issues.error(
                        loc, TypesIssues.TYP_028_REF_ON_LIST_SEPARATED,
                        "${item.what} is marked 'ref', but its type '$sig' is (or holds) a ListSeparated"
                    )

                    chr == PropertyCharacteristic.REFERENCE && isMixedUnion(ti) -> issues.error(
                        loc, TypesIssues.TYP_004_REF_ON_MIXED_TYPE,
                        "${item.what} is marked 'ref', but its type '$sig' can hold values as well as objects with identity, and 'ref' is only for types that hold only objects"
                    )

                    // W14: a property of a value type (or value interface, W17) holds only values, which checkValueTypeProperties reports (TYP-037)
                    null == chr && ti.canHoldObject && ti.canHoldAnything.not() && item.owner.isValueKind.not() -> issues.error(
                        loc, TypesIssues.TYP_005_CHARACTERISTIC_MISSING,
                        "${item.what} must be marked 'cmp' or 'ref', because its type '$sig' can hold an object with identity"
                    )

                    else -> Unit
                }
        }

        /**
         * DP43a, D5a (David 29 Dec 2026): why a tuple field of type [ti] can't be marked 'ref' (the W4/DP21 referent rules), null if it can;
         * for tuple types written outside the types DSL (expressions). [ti] is checked once it is fully resolved.
         */
        internal fun referenceFieldTypeIssueOrNull(ti: TypeInstance, sig: String): String? = when {
            isFullyResolved(ti).not() -> null
            ti.canHoldObject.not() && canBeReferred(ti).not() ->
                "its type '$sig' cannot hold an object with identity, nor a value object, to refer to ('ref' is for data, interface, value and singleton types)"
            ti.canHoldAnything -> "its type '$sig' can hold any value or object, so 'ref' cannot be checked"
            referredPositionOf(ti, includeCollections = true) { it.resolvedDefinitionOrNull == StdLibDefault.ListSeparated } -> "its type '$sig' is (or holds) a ListSeparated"
            isMixedUnion(ti) -> "its type '$sig' can hold values as well as objects with identity, and 'ref' is only for types that hold only objects"
            else -> null
        }

        /**
         * true if [test] holds for a referred position of [ti] (Def. Stored type): [ti] itself, the element of a collection (the value of a Map),
         * an alternative of a union; with [includeCollections] the collections on the way are tested too
         */
        private fun referredPositionOf(ti: TypeInstance, includeCollections: Boolean = false, visited: MutableSet<TypeDefinition> = mutableSetOf(), test: (TypeInstance) -> Boolean): Boolean {
            val def = ti.resolvedDefinitionOrNull ?: return false
            return when (def) {
                StdLibDefault.Map -> (includeCollections && test(ti)) || (ti.typeArguments.getOrNull(1)?.let { referredPositionOf(it.type, includeCollections, visited, test) } ?: false)
                is CollectionType -> (includeCollections && test(ti)) || (ti.typeArguments.firstOrNull()?.let { referredPositionOf(it.type, includeCollections, visited, test) } ?: false)
                is UnionType -> visited.add(def) && def.alternatives.any { referredPositionOf(it, includeCollections, visited, test) }
                else -> test(ti)
            }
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

        /**
         * DP32.5c, DP35a (David 29 Dec 2026): true if every referred position of [ti] (itself, collection elements, Map values, union alternatives)
         * is a data, interface, value or singleton type, so that 'ref' can refer to what it holds
         */
        private fun canBeReferred(ti: TypeInstance, visited: MutableSet<TypeDefinition> = mutableSetOf()): Boolean {
            val def = ti.resolvedDefinitionOrNull ?: return false
            return when (def) {
                StdLibDefault.Map -> ti.typeArguments.getOrNull(1)?.let { canBeReferred(it.type, visited) } ?: false
                is CollectionType -> ti.typeArguments.firstOrNull()?.let { canBeReferred(it.type, visited) } ?: false
                is UnionType -> visited.add(def).not() || (def.alternatives.isNotEmpty() && def.alternatives.all { canBeReferred(it, visited) })
                is DataType, is InterfaceType, is ValueType, is SingletonType -> true
                else -> false
            }
        }

        /**
         * DP40a: the tuple types written in [ti] at any depth (W4): itself, in the fields of a tuple, the type arguments of a collection,
         * the alternatives of a union written in the type. A named union type is a declaration of its own, so its tuples keep their own marks.
         */
        private fun tuplesAt(ti: TypeInstance): List<TupleTypeInstance> = when {
            ti is TupleTypeInstance -> listOf(ti) + ti.typeArguments.flatMap { tuplesAt(it.type) }
            ti is net.akehurst.language.types.asm.UnionTypeInstance -> ti.writtenAlternatives.flatMap { tuplesAt(it) }
            ti.resolvedDefinitionOrNull is CollectionType -> ti.typeArguments.flatMap { tuplesAt(it.type) }
            else -> emptyList()
        }

        private fun cmpRefOfField(ta: net.akehurst.language.types.api.TypeArgumentNamed) =
            ta.characteristics.firstOrNull { it == PropertyCharacteristic.COMPOSITE || it == PropertyCharacteristic.REFERENCE }

        /** DP40a: true if [ti] is, or holds in a collection or union, a Pair whose type can hold an ownable object */
        private fun pairHoldingObject(ti: TypeInstance, visited: MutableSet<TypeDefinition> = mutableSetOf()): Boolean {
            val def = ti.resolvedDefinitionOrNull ?: return false
            return when (def) {
                // Pair is a data type in std, so its type arguments say what it holds
                StdLibDefault.Pair -> ti.typeArguments.any { it.type.canHoldObject && it.type.canHoldAnything.not() }
                is CollectionType -> ti.typeArguments.any { pairHoldingObject(it.type, visited) }
                is UnionType -> visited.add(def) && def.alternatives.any { pairHoldingObject(it, visited) }
                else -> false
            }
        }

        /** true if a referred position of [ti] is a singleton type (DP36a) */
        private fun holdsSingleton(ti: TypeInstance): Boolean = referredPositionOf(ti) { it.resolvedDefinitionOrNull is SingletonType }

        private fun canHoldValue(ti: TypeInstance, visited: MutableSet<TypeDefinition>): Boolean {
            val def = ti.resolvedDefinitionOrNull ?: return false
            return when (def) {
                // DP32.5c, DP35a (David 29 Dec 2026): value and singleton objects can be referred to, so they do not make a union mixed for 'ref'
                is PrimitiveType, is EnumType, is TupleType -> true
                is ValueType, is SingletonType -> false
                is CollectionType -> ti.canHoldObject.not() && canBeReferred(ti).not()
                // DP40a: a Pair of values is a value (one holding objects is TYP-040)
                StdLibDefault.Pair -> ti.canHoldObject.not()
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
         * every declaration of property [name] inherited by [td], hidden (redefined) ones included, each with the supertype instance that declares it,
         * with the type arguments substituted (W6 is checked against each inherited declaration, DP4a); a supertype cycle (W1) is not followed round
         */
        private fun <T> inheritedDeclarations(td: TypeDefinition, select: (TypeDefinition, Map<net.akehurst.language.types.api.TypeParameter, TypeInstance>) -> List<T>): List<Pair<TypeInstance, T>> {
            val result = mutableListOf<Pair<TypeInstance, T>>()
            val seen = mutableSetOf<TypeInstance>()
            fun walk(st: TypeInstance, visiting: Set<TypeDefinition>) {
                val def = st.resolvedDefinitionOrNull ?: return
                if (def in visiting || seen.add(st).not()) return
                val typeArgMap = def.typeParameters.mapIndexed { i, tp -> Pair(tp, st.typeArguments.getOrNull(i)?.type ?: StdLibDefault.AnyType) }.toMap()
                select(def, typeArgMap).forEach { result.add(Pair(st, it)) }
                def.supertypes.forEach { walk(it.resolved(typeArgMap), visiting + def) }
            }
            td.supertypes.forEach { walk(it, setOf(td)) }
            return result
        }

        private fun inheritedPropertyDeclarations(td: TypeDefinition, name: net.akehurst.language.types.api.PropertyName) =
            inheritedDeclarations(td) { def, m -> def.property.filter { it.name == name }.map { it.resolved(m) } }

        private fun inheritedMethodDeclarations(td: TypeDefinition, name: net.akehurst.language.types.api.MethodName) =
            inheritedDeclarations(td) { def, m -> def.method.filter { it.name == name }.map { it.resolved(m) } }

        /** a type that can be compared: it resolves, or is a type parameter */
        private fun comparable(ti: TypeInstance) = ti is net.akehurst.language.types.asm.TypeParameterReference || null != ti.resolvedDefinitionOrNull

        /** [p] is the property of an end without 'owned' (by qualified names: the complete domain may hold copies of the definition's types) */
        private fun isClassOwnedEnd(domains: List<TypesDomain>, p: net.akehurst.language.types.api.PropertyDeclaration): Boolean {
            val o = (p as? net.akehurst.language.types.api.PropertyDeclarationResolved)?.original ?: p
            return o.opposite.isNotEmpty() || domains.flatMap { it.namespace }.flatMap { it.association }.any { a ->
                a.property.any { it !in a.ownedProperty && it.name == o.name && it.owner.qualifiedName == o.owner.qualifiedName }
            }
        }

        private fun cmpRefOf(p: net.akehurst.language.types.api.PropertyDeclaration) = when {
            p.characteristics.contains(PropertyCharacteristic.COMPOSITE) -> "cmp"
            p.characteristics.contains(PropertyCharacteristic.REFERENCE) -> "ref"
            else -> null
        }

        /**
         * W6 (F11, David 25 Dec 2026, as changed by DP2a, DP4a and DP8a, David 28 Dec 2026): a property with the name of an inherited property redefines it.
         * Against EACH inherited declaration (hidden ones included): its type must conform to the inherited type; if the inherited one is 'var'
         * it must itself be 'var' (TYP-020) with the same type; it keeps 'cmp' / 'ref' (TYP-021). A type parameter conforms only to Any? (DP2a).
         * Checked on [complete] (once std and the grammar types are added), reported at the property of [definition].
         * A type that does not resolve (reported elsewhere) is not checked.
         */
        fun checkRedefinedProperties(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.filterIsInstance<StructuredType>().forEach { dtd ->
                    val td = complete.findTypeByQualifiedNameOrNull(dtd.qualifiedName) as? StructuredType ?: dtd
                    td.property.forEach { p ->
                        val pt = p.typeInstance
                        if (comparable(pt).not()) return@forEach
                        val loc = locationMap?.get(dtd.findOwnedPropertyOrNull(p.name) ?: dtd) ?: locationMap?.get(dtd)
                        val pn = p.name.value
                        inheritedPropertyDeclarations(td, p.name).forEach { (st, inherited) ->
                            val it = inherited.typeInstance
                            val sts = st.signature(ns, 0)
                            if (isClassOwnedEnd(listOf(definition, complete), inherited)) {
                                // N7, G3: an opposite write sets the end without seeing a redefinition, so a redefined end keeps everything
                                val why = when {
                                    p.isDerived -> "is derived, an end must stay stored"
                                    comparable(it) && (pt.conformsTo(it) && it.conformsTo(pt)).not() -> "has type '${pt.signature(ns, 0)}', it must have the same type '${it.signature(ns, 0)}'"
                                    p.isReadWrite != inherited.isReadWrite -> "is '${if (p.isReadWrite) "var" else "val"}', it must stay '${if (inherited.isReadWrite) "var" else "val"}'"
                                    null != cmpRefOf(p) && cmpRefOf(p) != cmpRefOf(inherited) -> "is '${cmpRefOf(p)}', it must stay '${cmpRefOf(inherited)}'"
                                    else -> null
                                }
                                if (null != why) issues.error(
                                    loc, TypesIssues.TYP_055_END_REDEFINITION,
                                    "Property '$pn' of '${td.name.value}' redefines the association end '$pn' of '$sts' and $why"
                                )
                                return@forEach
                            }
                            if (comparable(it)) {
                                // only a var in the supertype can be written through it; a var redefining a val is written through the subtype only
                                val invariant = inherited.isReadWrite
                                val ok = pt.conformsTo(it) && (invariant.not() || it.conformsTo(pt))
                                val ptS = pt.signature(ns, 0)
                                val itS = it.signature(ns, 0)
                                when {
                                    ok.not() -> {
                                        val need = if (invariant) "the same type as" else "a type that conforms to"
                                        val hint = when {
                                            invariant -> "Give it the type '$itS', a 'var' property can be written through '$sts'"
                                            // DP2a: a type parameter may be given a nullable type argument
                                            pt is net.akehurst.language.types.asm.TypeParameterReference && it.resolvedDefinitionOrNull == StdLibDefault.AnyType.resolvedDefinitionOrNull ->
                                                "A type parameter may be given a nullable type, so it conforms only to 'Any?': declare the inherited property 'Any?' in '$sts'"
                                            else -> "Give it '$itS' or a subtype of it"
                                        }
                                        issues.error(
                                            loc, TypesIssues.TYP_019_REDEFINED_PROPERTY_TYPE,
                                            "Property '$pn' of '${td.name.value}' redefines property '$pn' of '$sts' and must have $need '$itS', it has '$ptS': $hint"
                                        )
                                    }

                                    invariant && p.isReadWrite.not() -> issues.error(
                                        loc, TypesIssues.TYP_020_VAL_REDEFINES_VAR,
                                        "Property '$pn' of '${td.name.value}' is 'val' but redefines the 'var' property '$pn' of '$sts'"
                                    )
                                }
                            }
                            val pc = cmpRefOf(p)
                            val ic = cmpRefOf(inherited)
                            if (null != pc && null != ic && pc != ic) {
                                issues.error(
                                    loc, TypesIssues.TYP_021_CMP_REF_CHANGED,
                                    "Property '$pn' of '${td.name.value}' is '$pc' but redefines the '$ic' property '$pn' of '$sts'"
                                )
                            }
                        }
                    }
                }
            }
            return issues
        }

        /**
         * DP19a (David 28 Dec 2026): a default of a constructor or method parameter is an expression with no variables and no '\$self'
         * (the object does not exist yet, the arguments are evaluated before it is made); it must conform to the parameter's type.
         * A default that does not parse is reported too. Checked on [complete], reported at the type of [definition].
         */
        fun checkParameterDefaults(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            // DP32.9: the graph of parameters with defaults, an edge to each parameter a creation or call in the default leaves out
            val edges = mutableMapOf<DefaultParameter, MutableSet<DefaultParameter>>()
            val nameOf = mutableMapOf<DefaultParameter, String>()
            val locOf = mutableMapOf<DefaultParameter, InputLocation?>()
            val construction = ConstructionGraph(complete, edges, nameOf, locOf)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.forEach { dtd ->
                    val td = complete.findTypeByQualifiedNameOrNull(dtd.qualifiedName) ?: dtd
                    val loc = locationMap?.get(dtd)
                    construction.addOwn(td, loc)
                    // (what, parameter, node)
                    val params = buildList {
                        val constructors = when (td) {
                            is DataType -> td.constructors
                            is ValueType -> td.constructors
                            else -> emptyList()
                        }
                        constructors.forEach { c ->
                            c.parameters.forEachIndexed { i, it -> add(Triple("constructor parameter '${it.name.value}' of '${td.name.value}'", it, DefaultParameter(c, i))) }
                        }
                        td.method.forEach { m ->
                            m.parameters.forEachIndexed { i, it -> add(Triple("parameter '${it.name.value}' of method '${m.name.value}' of '${td.name.value}'", it, DefaultParameter(m, i))) }
                        }
                    }.filter { null != it.second.defaultValue }
                    if (params.isEmpty()) return@forEach
                    val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
                    val resolver = net.akehurst.language.expressions.processor.ExpressionTypeResolver(
                        complete, td.namespace, exprIssues, strict = true,
                        typeLookup = { name -> td.namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(name) ?: complete.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) }
                    )
                    resolver.typeParameterContext = td
                    params.forEach { (what, p, node) ->
                        nameOf[node] = when (val o = node.owner) {
                            is net.akehurst.language.types.api.MethodDefinition -> "${td.name.value}.${o.name.value}(${p.name.value})"
                            else -> "${td.name.value}(${p.name.value})"
                        }
                        locOf[node] = loc
                        val out = edges.getOrPut(node) { mutableSetOf() }
                        // a method parameter left out takes the default of its first declaration (DP32.10a)
                        resolver.onLeftOut = { owner, index ->
                            when (owner) {
                                is net.akehurst.language.types.api.MethodDefinition -> owner.firstDeclarationsOfDefault(index).forEach { out.add(DefaultParameter(it, index)) }
                                else -> out.add(DefaultParameter(owner, index))
                            }
                        }
                        construction.hook(resolver, out)
                        val parsed = net.akehurst.language.agl.Agl.registry.agl.expressions.processor!!.process(p.defaultValue!!)
                        val expr = parsed.asm
                        when {
                            parsed.allIssues.errors.isNotEmpty() || null == expr -> issues.error(loc, TypesIssues.TYP_026_DEFAULT_NOT_AN_EXPRESSION, "The default of $what does not parse as an expression: '${p.defaultValue}'")
                            else -> resolver.checkParameterDefault(expr, what, p.typeInstance)
                        }
                    }
                    resolver.onLeftOut = null
                    construction.unhook(resolver)
                    exprIssues.errors.distinctBy { it.message }.forEach { i -> issues.error(loc, i.code, i.message, i.hint, data = i.data) }
                }
            }
            construction.complete()
            checkDefaultCycles(edges, nameOf, locOf, issues, construction)
            return issues
        }

        /**
         * Issue #84, DP46c (David 29 Dec 2026), round-4 B2, K2, K3: the nodes the defining expressions add to the DP32.9 graph of defaults.
         * A node for each initialiser (index -1) and for each derivation or method body (index -2, so that edges go through them, B2).
         * From a default, initialiser or member expression: an edge to each default left out (DP32.9), to each initialiser that runs when an object
         * of a created type is created (W15 ii, K2), and to each derivation or body read or called (every declaration with an expression of that name
         * in the receiver's type and its subtypes, as any of them may run).
         */
        private class ConstructionGraph(
            val complete: TypesDomain, val edges: MutableMap<DefaultParameter, MutableSet<DefaultParameter>>,
            val nameOf: MutableMap<DefaultParameter, String>, val locOf: MutableMap<DefaultParameter, InputLocation?>
        ) {
            val E = TypesDefiningExpressions
            private val pending = ArrayDeque<DefaultParameter>()
            private val typeLoc = mutableMapOf<TypeDefinition, InputLocation?>()
            val initialiserNodes = mutableSetOf<DefaultParameter>()
            val memberNodes = mutableSetOf<DefaultParameter>()

            private fun ownerOf(decl: Any): TypeDefinition = when (decl) {
                is net.akehurst.language.types.api.PropertyDeclaration -> decl.owner
                is net.akehurst.language.types.api.MethodDefinition -> decl.owner
                else -> error("not a member")
            }

            private fun node(decl: Any, index: Int): DefaultParameter {
                val n = DefaultParameter(decl, index)
                if (n !in edges) {
                    edges[n] = mutableSetOf()
                    val owner = ownerOf(decl)
                    nameOf[n] = when (decl) {
                        is net.akehurst.language.types.api.PropertyDeclaration -> if (index == -1) "${owner.name.value}.${decl.name.value} (initialiser)" else "${owner.name.value}.${decl.name.value}"
                        is net.akehurst.language.types.api.MethodDefinition -> "${owner.name.value}.${decl.name.value}()"
                        else -> "?"
                    }
                    locOf[n] = typeLoc[owner]
                    if (index == -1) initialiserNodes.add(n) else memberNodes.add(n)
                    pending.addLast(n)
                }
                return n
            }

            fun addOwn(td: TypeDefinition, loc: InputLocation?) {
                typeLoc[td] = loc
                td.property.forEach { p ->
                    if (null != E.initialiserOf(p) && E.declarationOf(p) === p) node(p, -1)
                    if (null != E.derivationOf(p) && E.declarationOf(p) === p) node(p, -2)
                }
                td.method.forEach { m -> if (null != E.bodyOf(m) && E.declarationOf(m) === m) node(m, -2) }
            }

            private fun membersNamed(receiver: TypeDefinition, name: String, method: Boolean): List<Any> {
                val all = complete.namespace.flatMap { it.ownedTypes }.filter { it == receiver || it.conformsTo(receiver) }
                return all.flatMap { t ->
                    when {
                        method -> t.method.filter { it.name.value == name && null != E.bodyOf(it) && E.declarationOf(it) === it }
                        else -> t.property.filter { it.name.value == name && null != E.derivationOf(it) && E.declarationOf(it) === it }
                    }
                }
            }

            fun hook(resolver: net.akehurst.language.expressions.processor.ExpressionTypeResolver, out: MutableSet<DefaultParameter>) {
                resolver.onCreateObject = { created ->
                    E.initialiserOrder(created).forEach { (_, decl) -> out.add(node(decl, -1)) }
                }
                resolver.onPropertyRead = { owner, name, asRef ->
                    if (asRef.not()) owner.resolvedDefinitionOrNull?.let { r -> membersNamed(r, name, false).forEach { out.add(node(it, -2)) } }
                }
                resolver.onMethodCall = { owner, m ->
                    owner.resolvedDefinitionOrNull?.let { r -> membersNamed(r, m.name.value, true).forEach { out.add(node(it, -2)) } }
                }
            }

            fun unhook(resolver: net.akehurst.language.expressions.processor.ExpressionTypeResolver) {
                resolver.onCreateObject = null
                resolver.onPropertyRead = null
                resolver.onMethodCall = null
            }

            /** the edges out of each initialiser and member node, following newly reached nodes */
            fun complete() {
                while (pending.isNotEmpty()) {
                    val n = pending.removeFirst()
                    val decl = n.owner
                    val owner = ownerOf(decl)
                    val text = E.expressionOf(decl) ?: continue
                    val e = E.parse(text) ?: continue
                    val out = edges.getOrPut(n) { mutableSetOf() }
                    val ignored = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
                    val resolver = net.akehurst.language.expressions.processor.ExpressionTypeResolver(
                        complete, owner.namespace, ignored, strict = true,
                        typeLookup = { name -> owner.namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(name) ?: complete.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) }
                    )
                    resolver.typeParameterContext = owner
                    resolver.onLeftOut = { lo, index ->
                        when (lo) {
                            is net.akehurst.language.types.api.MethodDefinition -> lo.firstDeclarationsOfDefault(index).forEach { out.add(DefaultParameter(it, index)) }
                            else -> out.add(DefaultParameter(lo, index))
                        }
                    }
                    hook(resolver, out)
                    when {
                        n.index == -1 -> {
                            // typed with every parameter of the owner's constructors (the types are checked elsewhere)
                            val vars = mutableMapOf<String, TypeInstance>()
                            val ctors = when (owner) { is DataType -> owner.constructors; is ValueType -> owner.constructors; else -> emptyList() }
                            ctors.forEach { c -> c.parameters.forEach { if (it.name.value !in vars) vars[it.name.value] = it.typeInstance } }
                            E.initialiserOrder(owner).forEach { (nm, d) -> if (nm !in vars) vars[nm] = d.typeInstance }
                            val pd = decl as net.akehurst.language.types.api.PropertyDeclaration
                            resolver.checkInitialiser(e, "initialiser", vars, pd.typeInstance)
                        }
                        decl is net.akehurst.language.types.api.MethodDefinition ->
                            resolver.checkMemberExpression(e, "body", E.selfTypeOf(owner), decl.parameters.associate { it.name.value to it.typeInstance }, decl.returnType)
                        else -> resolver.checkMemberExpression(e, "derivation", E.selfTypeOf(owner), emptyMap(), (decl as net.akehurst.language.types.api.PropertyDeclaration).typeInstance)
                    }
                    edges.getOrPut(n) { mutableSetOf() }.addAll(out)
                }
            }

            /** DP46c: an initialiser that reads a constructor parameter, directly or through an initialised property that does */
            fun dependsOnParameter(n: DefaultParameter): Boolean {
                val decl = n.owner as? PropertyDeclarationStored ?: return false
                return E.dependsOnParameter(decl, E.initialiserOrder(decl.owner))
            }
        }

        /** a parameter (by [index]) of a constructor, method or function ([owner]) that has a default: a node of the DP32.9 graph; equal by identity of [owner] */
        private class DefaultParameter(val owner: Any, val index: Int) {
            override fun equals(other: Any?): Boolean = other is DefaultParameter && other.owner === owner && other.index == index
            override fun hashCode(): Int = 31 * net.akehurst.language.agl.simple.identityHashCodeOf(owner) + index
        }

        /**
         * DP23a (David 28 Dec 2026), made precise by DP32.9 (David 29 Dec 2026): a cycle in the graph of parameters with defaults is a static ERROR (TYP-032).
         * There is an edge from x to each parameter that a creation or call inside x's default leaves out (also through the bodies of user functions it calls;
         * for a method, to the parameter that declares the default). Conservative: every creation and call counts, also inside a lambda or a branch that is not taken.
         * Each cycle is reported once, at the type of its first parameter in the order written, with the cycle named.
         */
        private fun checkDefaultCycles(
            allEdges: Map<DefaultParameter, Set<DefaultParameter>>, nameOf: Map<DefaultParameter, String>, locOf: Map<DefaultParameter, InputLocation?>, issues: IssueHolder,
            construction: ConstructionGraph
        ) {
            // DP46c, K3: the graph without the initialisers that depend on a constructor parameter (such a cycle may diverge, like recursion)
            val removed = construction.initialiserNodes.filter { construction.dependsOnParameter(it) }.toSet()
            val edges = allEdges.filterKeys { it !in removed }.mapValues { (_, out) -> out.filter { it !in removed }.toSet() }
            val reported = mutableSetOf<Set<DefaultParameter>>()
            // only cycles through a default or an initialiser: one through derivations and bodies alone is TE6 (TYP-045) or recursion through other objects
            for (start in edges.keys.filter { it !in construction.memberNodes }) {
                // a shortest path start -> ... -> start, breadth first
                val prev = mutableMapOf<DefaultParameter, DefaultParameter>()
                val queue = ArrayDeque(listOf(start))
                var found: DefaultParameter? = null
                while (queue.isNotEmpty() && null == found) {
                    val t = queue.removeFirst()
                    for (n in edges[t] ?: emptySet()) {
                        if (n == start) { found = t; break }
                        if (n !in prev && n != start) { prev[n] = t; queue.addLast(n) }
                    }
                }
                val last = found ?: continue
                val cycle = generateSequence(last) { if (it == start) null else prev[it] }.toList().reversed()
                if (reported.add(cycle.toSet()).not()) continue
                val names = (cycle + start).joinToString(" -> ") { nameOf[it] ?: "?" }
                if (cycle.any { it in construction.initialiserNodes }) {
                    issues.error(
                        locOf[start], TypesIssues.TYP_048_INITIALISER_CYCLE,
                        "Creating an object runs initialisers (and defaults) in a cycle, none of which depends on a constructor parameter: $names (each creation counts, also inside a lambda or a branch not taken)"
                    )
                    continue
                }
                issues.error(
                    locOf[start], TypesIssues.TYP_032_DEFAULT_CYCLE,
                    "The parameter defaults leave out parameters with defaults in a cycle: $names (each creation or call in a default counts, also inside a lambda or a branch not taken)"
                )
            }
        }

        /**
         * W12 (DP6b, David 28 Dec 2026): a method with the name of an inherited method redefines it. Against EACH inherited declaration:
         * the same number of parameters, each inherited parameter type conforms to the redefined one's (parameters may be wider),
         * and the redefined result type conforms to the inherited one (TYP-024). A method name inherited from several supertypes and not redefined
         * needs one declaration that satisfies this against all the others (TYP-025). Equal signatures never clash.
         * A type that does not resolve (reported elsewhere) is not checked.
         */
        fun checkRedefinedMethods(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            fun sig(m: net.akehurst.language.types.api.MethodDefinition, ns: net.akehurst.language.types.api.TypesNamespace) =
                "${m.name.value}(${m.parameters.joinToString { "${it.name.value}: ${it.typeInstance.signature(ns, 0)}" }}): ${m.returnType.signature(ns, 0)}"
            // null if [m] may redefine [inherited], else why not
            fun mismatch(m: net.akehurst.language.types.api.MethodDefinition, inherited: net.akehurst.language.types.api.MethodDefinition, ns: net.akehurst.language.types.api.TypesNamespace): String? {
                if (m.parameters.size != inherited.parameters.size) return "it has ${m.parameters.size} parameter(s), the inherited one ${inherited.parameters.size}"
                m.parameters.zip(inherited.parameters).forEach { (mp, ip) ->
                    val a = ip.typeInstance
                    val b = mp.typeInstance
                    if (comparable(a) && comparable(b) && a.conformsTo(b).not())
                        return "the inherited parameter type '${a.signature(ns, 0)}' of '${ip.name.value}' does not conform to '${b.signature(ns, 0)}'"
                }
                val r = m.returnType
                val ir = inherited.returnType
                if (comparable(r) && comparable(ir) && r.conformsTo(ir).not())
                    return "the result type '${r.signature(ns, 0)}' does not conform to the inherited '${ir.signature(ns, 0)}'"
                return null
            }
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.filterIsInstance<StructuredType>().forEach { dtd ->
                    val td = complete.findTypeByQualifiedNameOrNull(dtd.qualifiedName) as? StructuredType ?: dtd
                    val ownNames = td.method.map { it.name }.toSet()
                    td.method.forEach { m ->
                        // DP32.10a (David 29 Dec 2026): only a first declaration gives a default, a redefinition inherits it
                        if (inheritedMethodDeclarations(td, m.name).isNotEmpty()) m.parameters.filter { null != it.defaultValue }.forEach { p ->
                            issues.error(
                                locationMap?.get(dtd), TypesIssues.TYP_038_DEFAULT_IN_REDEFINITION,
                                "Parameter '${p.name.value}' of method '${sig(m, ns)}' of '${td.name.value}' has a default, but the method redefines an inherited one"
                            )
                        }
                        inheritedMethodDeclarations(td, m.name).forEach { (st, inherited) ->
                            mismatch(m, inherited, ns)?.let { why ->
                                issues.error(
                                    locationMap?.get(dtd), TypesIssues.TYP_024_REDEFINED_METHOD,
                                    "Method '${sig(m, ns)}' of '${td.name.value}' redefines '${sig(inherited, ns)}' of '${st.signature(ns, 0)}', but $why"
                                )
                            }
                        }
                    }
                    // DP32.10a: the defaults a type inherits for one parameter must be the same (one first declaration, the same type arguments)
                    val inheritedNames = td.supertypes.flatMap { st -> st.allResolvedMethod.map { it.name } }.distinct()
                    inheritedNames.forEach { n ->
                        val views = td.supertypes.mapNotNull { st -> st.findAllResolvedMethodOrNull(n)?.let { Pair(st, it) } }
                        val count = views.minOfOrNull { it.second.parameters.size } ?: 0
                        for (i in 0 until count) {
                            // the same default: one first declaration, reached with the same type arguments (the default may use them, 'x: Box<T> = Box<T>()')
                            val defaults = views.flatMap { (st, rm) ->
                                rm.firstDeclarationsOfDefault(i).flatMap { d -> st.viewsAsSupertype(d.owner).map { v -> Pair(d, v.signature(null, 0)) }.ifEmpty { listOf(Pair(d, "")) } }
                            }.distinctBy { Pair(net.akehurst.language.agl.simple.identityHashCodeOf(it.first), it.second) }
                            val decls = defaults.map { it.first }.distinctBy { net.akehurst.language.agl.simple.identityHashCodeOf(it) }
                            if (decls.size > 1 || defaults.size > 1) {
                                val pn = views.first().second.parameters[i].name.value
                                issues.error(
                                    locationMap?.get(dtd), TypesIssues.TYP_039_INHERITED_DEFAULTS_DIFFER,
                                    "Type '${td.name.value}' inherits different defaults for parameter '$pn' of method '${n.value}', from ${defaults.joinToString { "'${it.second.ifEmpty { it.first.owner.name.value }}'" }}"
                                )
                            }
                        }
                    }
                    // a name from several supertypes, not redefined
                    val bySupertype = td.supertypes.map { st -> Pair(st, st.allResolvedMethod.associateBy { it.name }) }
                    bySupertype.flatMap { it.second.keys }.distinct().filter { it !in ownNames }.forEach { n ->
                        val inherited = bySupertype.mapNotNull { (st, ms) -> ms[n]?.let { Pair(st, it) } }.distinctBy { it.second.original }
                        if (inherited.size < 2) return@forEach
                        val ok = inherited.any { (_, c) -> inherited.all { (_, o) -> c === o || null == mismatch(c, o, ns) } }
                        if (ok.not()) {
                            issues.error(
                                locationMap?.get(dtd), TypesIssues.TYP_025_INHERITED_METHOD_CONFLICT,
                                "Method '${n.value}' of '${td.name.value}' is inherited as ${inherited.joinToString { (st, m) -> "'${sig(m, ns)}' from '${st.signature(ns, 0)}'" }}, and none of them fits all the others"
                            )
                        }
                    }
                }
            }
            return issues
        }

        /**
         * W11 (DP3a, David 28 Dec 2026; Kennedy and Pierce, FOOL 2007): no expansive supertypes. A graph on the type parameters of all definitions:
         * for each declared supertype S of D, each application E<r1..rm> in S (S included) and each parameter a of D in some rj, a plain edge a -> E.j
         * if rj is exactly a (with or without '?'), an expansive edge a => E.j if a occurs strictly inside rj. No cycle may contain an expansive edge (TYP-022).
         */
        fun checkExpansiveSupertypes(definition: TypesDomain, locationMap: LocationMap?): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            data class Node(val def: TypeDefinition, val param: SimpleName)
            data class Edge(val from: Node, val to: Node, val expansive: Boolean, val owner: TypeDefinition)
            val edges = mutableListOf<Edge>()
            val done = mutableSetOf<TypeDefinition>()
            // the parameter of [d] that [ti] is exactly, or null
            fun exactParam(ti: TypeInstance, d: TypeDefinition): SimpleName? = when {
                ti is net.akehurst.language.types.asm.TypeParameterReference && ti.context == d -> ti.typeParameterName
                ti is TypeInstanceSimple && ti.typeArguments.isEmpty() && null == ti.resolvedDefinitionOrNull ->
                    d.typeParameters.firstOrNull { it.name.value == ti.typeName.value }?.name
                else -> null
            }
            fun paramsIn(ti: TypeInstance, d: TypeDefinition, acc: MutableSet<SimpleName>) {
                exactParam(ti, d)?.let { acc.add(it); return }
                when (ti) {
                    is net.akehurst.language.types.asm.UnionTypeInstance -> ti.writtenAlternatives.forEach { paramsIn(it, d, acc) }
                    else -> ti.typeArguments.forEach { paramsIn(it.type, d, acc) }
                }
            }
            fun addEdges(d: TypeDefinition) {
                if (done.add(d).not()) return
                fun app(ti: TypeInstance) {
                    if (ti is net.akehurst.language.types.asm.UnionTypeInstance) { ti.writtenAlternatives.forEach { app(it) }; return }
                    val e = ti.resolvedDefinitionOrNull
                    ti.typeArguments.forEachIndexed { j, ta ->
                        val rho = ta.type
                        val target = e?.typeParameters?.getOrNull(j)?.name
                        if (null != e && null != target && ti !is TupleTypeInstance) {
                            val exact = exactParam(rho, d)
                            val inside = mutableSetOf<SimpleName>().also { paramsIn(rho, d, it) }
                            inside.forEach { a -> edges.add(Edge(Node(d, a), Node(e, target), a != exact, d)) }
                        }
                        app(rho)
                    }
                }
                d.supertypes.forEach { st ->
                    app(st)
                    st.resolvedDefinitionOrNull?.let { addEdges(it) }
                }
            }
            val own = definition.namespace.filter { it !is StdLibDefault }.flatMap { it.ownedTypes }
            own.forEach { addEdges(it) }
            val next = edges.groupBy { it.from }
            // an expansive edge a => b lies on a cycle if a is reachable from b
            fun reaches(from: Node, to: Node): Boolean {
                val seen = mutableSetOf(from)
                val todo = ArrayDeque(listOf(from))
                while (todo.isNotEmpty()) {
                    val n = todo.removeFirst()
                    if (n == to) return true
                    next[n]?.forEach { if (seen.add(it.to)) todo.add(it.to) }
                }
                return false
            }
            val reported = mutableSetOf<TypeDefinition>()
            edges.filter { it.expansive && it.owner in own && reaches(it.to, it.from) }.forEach { e ->
                if (reported.add(e.owner)) {
                    issues.error(
                        locationMap?.get(e.owner), TypesIssues.TYP_022_EXPANSIVE_SUPERTYPE,
                        "The supertypes of '${e.owner.name.value}' are expansive: its type parameter '${e.from.param.value}' is passed, inside a larger type, round a cycle of supertypes back to itself"
                    )
                }
            }
            return issues
        }

        /**
         * W13 (DP17a, David 28 Dec 2026): a data, value, singleton or interface type has no std supertype except Any; only a collection type may
         * have a std collection supertype; Reference, Type and Pair are not supertypes of user types (TYP-023). Supertypes that do not resolve are not checked.
         */
        /**
         * D6b (David 29 Dec 2026): a Map key type contains no field marked 'ref', at any depth (no agl Map key changes at resolution);
         * D7d: nor does the type of an 'idn' property (a key holds no reference). Checked in every type written in the definition:
         * property, constructor and method parameter and result types, union alternatives and supertypes, also inside type arguments and tuple fields.
         * Elements of a Set, OrderedSet or Bag may hold references (they merge at resolution).
         */
        fun checkReferencesInKeys(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain? = null): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.forEach { dtd ->
                    val td = complete?.findTypeByQualifiedNameOrNull(dtd.qualifiedName) ?: dtd
                    val written = buildList {
                        td.property.forEach { add(Triple(it as Any, "Property '${it.name.value}' of '${td.name.value}'", it.typeInstance)) }
                        when (td) {
                            is DataType -> td.constructors.forEach { c -> c.parameters.filter { null == it.property }.forEach { add(Triple(c as Any, "Constructor parameter '${it.name.value}' of '${td.name.value}'", it.typeInstance)) } }
                            is ValueType -> td.constructors.forEach { c -> c.parameters.filter { null == it.property }.forEach { add(Triple(c as Any, "Constructor parameter '${it.name.value}' of '${td.name.value}'", it.typeInstance)) } }
                            else -> Unit
                        }
                        td.method.forEach { m ->
                            m.parameters.forEach { add(Triple(m as Any, "Parameter '${it.name.value}' of method '${m.name.value}' of '${td.name.value}'", it.typeInstance)) }
                            add(Triple(m as Any, "The result of method '${m.name.value}' of '${td.name.value}'", m.returnType))
                        }
                        td.supertypes.forEach { add(Triple(td as Any, "A supertype of '${td.name.value}'", it)) }
                        if (td is UnionType) td.alternatives.forEach { add(Triple(td as Any, "An alternative of union '${td.name.value}'", it)) }
                    }
                    written.forEach { (item, what, ti) ->
                        val loc = locationMap?.get(item) ?: locationMap?.get(dtd)
                        mapKeysIn(ti).firstOrNull { holdsReferenceField(it, mutableSetOf()) }?.let { k ->
                            issues.error(
                                loc, TypesIssues.TYP_042_REFERENCE_IN_MAP_KEY,
                                "$what has type '${ti.signature(ns, 0)}', whose Map key type '${k.signature(ns, 0)}' holds a tuple field marked 'ref'"
                            )
                        }
                        // DP45b: nor a type whose key is set at resolution (its objects have no key before it)
                        mapKeysIn(ti).flatMap { objectTypesIn(it) }.firstOrNull { keyIsSetAtResolution(it, complete) }?.let { k ->
                            issues.error(
                                loc, TypesIssues.TYP_044_MAP_KEY_SET_AT_RESOLUTION,
                                "$what has type '${ti.signature(ns, 0)}', whose Map key type holds '${k.signature(ns, 0)}', and the key of a '${k.signature(ns, 0)}' is set only when references are resolved"
                            )
                        }
                    }
                    td.property.filter { it.isIdentity && holdsReferenceField(it.typeInstance, mutableSetOf()) }.forEach { p ->
                        issues.error(
                            locationMap?.get(p) ?: locationMap?.get(dtd), TypesIssues.TYP_043_REFERENCE_IN_KEY,
                            "Property '${p.name.value}' of '${td.name.value}' is 'idn', but its type '${p.typeInstance.signature(ns, 0)}' holds a tuple field marked 'ref'"
                        )
                    }
                }
            }
            return issues
        }

        /**
         * DP45b, D7d (David 29 Dec 2026): true if the key of an object of [type] is set at resolution, not when agl first sees the object.
         * For a derived 'idn' implemented in Kotlin (no agl expression), agl cannot see what the getter reads, so it is decided from the declaration:
         * the type has a 'ref' property or a field marked 'ref' at any depth (own or inherited, also through the DP40a shorthand),
         * or an 'idn' property's type holds, at any depth, an object type whose key is set at resolution.
         * A derived 'idn' with an agl derivation (#84, D7d) is decided by what the derivation reads, with the types of [domain]: it reads a 'ref' property
         * or a field marked 'ref' (at any step of a navigation), or a derived property whose derivation does, or a Kotlin-implemented derived property of a
         * type that holds references. Without [domain] (the types are not known), the derivation counts as reading references if the type holds any.
         */
        internal fun keyIsSetAtResolution(type: TypeInstance, domain: TypesDomain? = null): Boolean = keyIsSetAtResolution(type, domain, mutableSetOf())

        private fun keyIsSetAtResolution(type: TypeInstance, domain: TypesDomain?, visited: MutableSet<TypeDefinition>): Boolean {
            val td = type.resolvedDefinitionOrNull as? DataType ?: return false
            if (visited.add(td).not()) return false
            val props = type.allResolvedProperty
            val idn = props.filter { it.isIdentity }
            if (idn.isEmpty()) return false
            val holdsReferences = props.any { it.isReference || holdsReferenceField(it.typeInstance, mutableSetOf()) }
            val derivedKey = idn.filter { it.isDerived }.any { p ->
                val decl = TypesDefiningExpressions.declarationOf(p) as? PropertyDeclarationDerived
                when {
                    null == decl || decl.expression.isBlank() -> holdsReferences
                    null == domain -> holdsReferences
                    else -> derivationReadsReference(decl, domain, mutableSetOf())
                }
            }
            return derivedKey || idn.any { p -> objectTypesIn(p.typeInstance).any { keyIsSetAtResolution(it, domain, visited) } }
        }

        /** D7d: true if the derivation of [decl] reads through a reference (see [keyIsSetAtResolution]); cached on the declaration */
        private fun derivationReadsReference(decl: PropertyDeclarationDerived, domain: TypesDomain, visiting: MutableSet<PropertyDeclarationDerived>): Boolean {
            decl.derivationReadsReference?.let { return it }
            if (visiting.add(decl).not()) return false
            val e = TypesDefiningExpressions.parse(decl.expression) ?: return true
            val owner = decl.owner
            var reads = false
            val ignored = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            val resolver = net.akehurst.language.expressions.processor.ExpressionTypeResolver(
                domain, owner.namespace, ignored, strict = true,
                typeLookup = { name -> owner.namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(name) ?: domain.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) }
            )
            resolver.typeParameterContext = owner
            resolver.onPropertyRead = { ownerType, name, _ ->
                val ownerDef = ownerType.resolvedDefinitionOrNull
                val p = ownerDef?.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName(name))
                val field = (ownerType as? TupleTypeInstance)?.typeArguments?.firstOrNull { it.name.value == name }
                when {
                    null != field -> if (field.characteristics.contains(PropertyCharacteristic.REFERENCE) || holdsReferenceField(field.type, mutableSetOf())) reads = true
                    null == p -> Unit
                    p.isReference || holdsReferenceField(p.typeInstance, mutableSetOf()) -> reads = true
                    p.isDerived -> {
                        val d = TypesDefiningExpressions.declarationOf(p) as? PropertyDeclarationDerived
                        val pr = when {
                            null == d || d.expression.isBlank() -> ownerType.allResolvedProperty.any { it.isReference || holdsReferenceField(it.typeInstance, mutableSetOf()) }
                            else -> derivationReadsReference(d, domain, visiting)
                        }
                        if (pr) reads = true
                    }
                }
            }
            resolver.checkMemberExpression(e, "derivation", TypesDefiningExpressions.selfTypeOf(owner), emptyMap(), decl.typeInstance)
            visiting.remove(decl)
            decl.derivationReadsReference = reads
            return reads
        }

        /** the types written in [ti], itself included, through type arguments, tuple fields and written union alternatives */
        private fun objectTypesIn(ti: TypeInstance): List<TypeInstance> = listOf(ti) + when (ti) {
            is net.akehurst.language.types.asm.UnionTypeInstance -> ti.writtenAlternatives.flatMap { objectTypesIn(it) }
            else -> ti.typeArguments.flatMap { objectTypesIn(it.type) }
        }

        /** the key types of the Maps written in [ti], at any depth (type arguments, tuple fields, unions written in the type) */
        private fun mapKeysIn(ti: TypeInstance): List<TypeInstance> {
            val own = if (ti.resolvedDefinitionOrNull == StdLibDefault.Map) listOfNotNull(ti.typeArguments.getOrNull(0)?.type) else emptyList()
            val inner = when (ti) {
                is net.akehurst.language.types.asm.UnionTypeInstance -> ti.writtenAlternatives
                else -> ti.typeArguments.map { it.type }
            }
            return own + inner.flatMap { mapKeysIn(it) }
        }

        /** true if [ti] holds a tuple field marked 'ref' at any depth (tuple fields, type arguments, union alternatives, named unions entered once) */
        private fun holdsReferenceField(ti: TypeInstance, visited: MutableSet<TypeDefinition>): Boolean {
            val def = ti.resolvedDefinitionOrNull
            return when {
                ti is TupleTypeInstance -> ti.typeArguments.any { it.characteristics.contains(PropertyCharacteristic.REFERENCE) || holdsReferenceField(it.type, visited) }
                ti is net.akehurst.language.types.asm.UnionTypeInstance -> ti.writtenAlternatives.any { holdsReferenceField(it, visited) }
                def is UnionType -> visited.add(def) && def.alternatives.any { holdsReferenceField(it, visited) }
                else -> ti.typeArguments.any { holdsReferenceField(it.type, visited) }
            }
        }

        /**
         * DP12, W12 (David 29 Dec 2026): the problems of the types of [definition] as [policy] implements them (see [checkImplementations]),
         * at the location of each type; a language processor checks its written types definition with its default mapping (AsmStructures)
         */
        fun checkImplementations(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain, policy: net.akehurst.language.objectgraph.api.ObjectMappingPolicy): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            val pairs = definition.namespace.filter { it !is StdLibDefault }.flatMap { ns -> ns.ownedTypes.map { dtd -> Pair(dtd, complete.findTypeByQualifiedNameOrNull(dtd.qualifiedName) ?: dtd) } }
            val found = policy.checkImplementations(pairs.map { it.second })
            found.forEach { (td, mi) ->
                val dtd = pairs.firstOrNull { it.second === td }?.first ?: td
                issues.raise(mi.kind, locationMap?.get(dtd), mi.definition?.code, mi.message, mi.definition?.hint, mi.data)
            }
            return issues
        }

        /**
         * W17 (David 1 January 2027) and DP111a (14:26 CET): only a value type or a value interface has a value interface as a supertype,
         * a value interface has only value interfaces as supertypes (and Any), and a value type is never a supertype.
         */
        private fun checkValueKindSupertype(td: TypeDefinition, sd: TypeDefinition, stSig: String, loc: InputLocation?, issues: IssueHolder) {
            val tn = td.name.value
            val tdIsValueInterface = td is InterfaceType && td.isValue
            val sdIsValueInterface = sd is InterfaceType && sd.isValue
            when {
                sd is ValueType -> issues.error(
                    loc, TypesIssues.TYP_059_VALUE_TYPE_AS_SUPERTYPE,
                    "Type '$tn' has the value type '$stSig' as a supertype, but a value type is never a supertype"
                )

                sdIsValueInterface && td.isValueKind.not() -> issues.error(
                    loc, TypesIssues.TYP_058_VALUE_INTERFACE_SUPERTYPE,
                    "Type '$tn' has the value interface '$stSig' as a supertype, but only a value type or a value interface may have one"
                )

                tdIsValueInterface && sdIsValueInterface.not() && sd != StdLibDefault.AnyType.resolvedDefinitionOrNull -> issues.error(
                    loc, TypesIssues.TYP_058_VALUE_INTERFACE_SUPERTYPE,
                    "Value interface '$tn' has the supertype '$stSig', but the supertypes of a value interface are value interfaces only"
                )
            }
        }

        fun checkStdSupertypes(definition: TypesDomain, locationMap: LocationMap?, complete: TypesDomain? = null): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            val notExtendable = setOf(StdLibDefault.Reference.qualifiedName, StdLibDefault.Type.qualifiedName, StdLibDefault.Pair.qualifiedName)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.forEach { dtd ->
                    // the supertypes are resolved in the complete domain (with std and the grammar namespaces) when there is one
                    val td = complete?.findTypeByQualifiedNameOrNull(dtd.qualifiedName) ?: dtd
                    // Q26 (David 2 January 2027, Part II 'Which constructor'): a creation chooses its constructor by the names of its arguments,
                    // so two constructors with the same set of parameter names can never be told apart
                    val constructors = when (dtd) {
                        is DataType -> dtd.constructors
                        is ValueType -> dtd.constructors
                        else -> emptyList()
                    }
                    constructors.groupBy { c -> c.parameters.map { it.name.value }.toSet() }.filter { it.value.size > 1 }.forEach { (names, same) ->
                        issues.error(
                            locationMap?.get(dtd), TypesIssues.TYP_060_SAME_CONSTRUCTOR_NAMES,
                            "Type '${dtd.name.value}' has ${same.size} constructors with the same parameter names (${names.joinToString()}), so a creation cannot choose between them"
                        )
                    }
                    td.supertypes.forEach { st ->
                        val sd = st.resolvedDefinitionOrNull ?: return@forEach
                        val isStd = sd.namespace.qualifiedName == StdLibDefault.qualifiedName
                        val bad = when {
                            isStd.not() -> false
                            sd.qualifiedName in notExtendable -> true
                            sd == StdLibDefault.AnyType.resolvedDefinitionOrNull -> false
                            td is CollectionType -> sd !is CollectionType
                            else -> true
                        }
                        if (bad) {
                            issues.error(
                                locationMap?.get(dtd), TypesIssues.TYP_023_STD_SUPERTYPE,
                                "Type '${td.name.value}' has the std supertype '${st.signature(ns, 0)}', which a type of its kind can't have"
                            )
                        }
                        checkValueKindSupertype(td, sd, st.signature(ns, 0), locationMap?.get(dtd), issues)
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
                            // TE8, W9: a derived 'idn' needs a derivation (checked by TypesDefiningExpressionsCheck, TYP-050) or a Kotlin implementation
                            p.isDerived && null == td.implementation && null == TypesDefiningExpressions.derivationOf(p) -> "a derived 'idn' property needs a derivation ('drv idn ${p.name.value}: T = e') or a Kotlin implementation"
                            // W9 (a): an initialised 'val' counts as set by the constructor (issue #84, W15)
                            p.isStored && p.isConstructor.not() && null == TypesDefiningExpressions.initialiserOf(p) -> "a stored 'idn' property must be set by the constructor or by an initialiser"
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

        /**
         * W14 (DP32.5c, David 29 Dec 2026): a value type's property type holds only values: a primitive, an enum, a value type, or a collection,
         * tuple, Pair or union built only from those, with '?' allowed. No 'cmp' or 'ref' mark, no Reference type, no marked tuple field,
         * and no data, interface or singleton type, Any or type parameter, at any depth: an ERROR. A type that does not resolve yet is not checked.
         * W17: the same for the properties of a value interface, and a value interface counts as a value.
         */
        fun checkValueTypeProperties(definition: TypesDomain, locationMap: LocationMap?): IssueHolder {
            val issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            definition.namespace.filter { it !is StdLibDefault }.forEach { ns ->
                ns.ownedTypes.filter { it.isValueKind }.forEach { td ->
                    // a lookup property (W14) finds an object, it holds nothing: its type is checked by TYP-057
                    td.property.filter { ValueLookup.isLookupProperty(it).not() }.forEach { p ->
                        val ti = p.typeInstance
                        val sig = ti.signature(ns, 0)
                        val why = when {
                            p.isComposite || p.isReference -> "it is marked '${if (p.isComposite) "cmp" else "ref"}'"
                            isFullyResolved(ti).not() -> null
                            else -> notOnlyValuesOrNull(ti, mutableSetOf())?.let { "its type '$sig' $it" }
                        }
                        if (null != why) issues.error(
                            locationMap?.get(p) ?: locationMap?.get(td), TypesIssues.TYP_037_VALUE_TYPE_HOLDS_OBJECT,
                            "Property '${p.name.value}' of ${if (td is ValueType) "value type" else "value interface"} '${td.name.value}' must hold only values, but $why"
                        )
                    }
                }
            }
            return issues
        }

        /** why [ti] can hold something that is not a value (W14), null if it holds only values */
        private fun notOnlyValuesOrNull(ti: TypeInstance, visited: MutableSet<TypeDefinition>): String? {
            val def = ti.resolvedDefinitionOrNull ?: return "holds a type parameter"
            fun args() = ti.typeArguments.firstNotNullOfOrNull { notOnlyValuesOrNull(it.type, visited) }
            return when (def) {
                is PrimitiveType, is EnumType -> null
                StdLibDefault.Reference -> "holds a Reference"
                is ValueType -> args()
                // W17: every object of a value interface is a value
                is InterfaceType -> if (def.isValue) args() else "holds the type '${def.name.value}', whose objects have identity"
                StdLibDefault.Pair -> args()
                is CollectionType -> args()
                is TupleType -> (ti as? TupleTypeInstance)?.typeArguments?.firstNotNullOfOrNull { ta ->
                    when {
                        ta.characteristics.any { it == PropertyCharacteristic.COMPOSITE || it == PropertyCharacteristic.REFERENCE } -> "has the marked tuple field '${ta.name.value}'"
                        else -> notOnlyValuesOrNull(ta.type, visited)
                    }
                }
                is UnionType -> if (visited.add(def)) def.alternatives.firstNotNullOfOrNull { notOnlyValuesOrNull(it, visited) } else null
                is SpecialType -> when {
                    ti.isNothing || ti.bottomKind != BottomKind.NONE -> null
                    else -> "can hold any object"
                }
                is SingletonType -> "holds the singleton type '${def.name.value}'"
                else -> "holds the type '${def.name.value}', whose objects have identity"
            }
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
                        // DP4a: one inherited declaration 'cmp' and another 'ref' is an error
                        val cr = inherited.mapNotNull { cmpRefOf(it.second) }.toSet()
                        if (cr.size > 1) {
                            issues.error(
                                locationMap?.get(dtd), TypesIssues.TYP_021_CMP_REF_CHANGED,
                                "Property '${n.value}' of '${td.name.value}' is inherited both 'cmp' and 'ref': ${inherited.joinToString { (st, p) -> "'${cmpRefOf(p) ?: "-"}' from '${st.signature(ns, 0)}'" }}"
                            )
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
        _issues.addAllFrom(checkExpansiveSupertypes(asm, locationMap))
        _issues.addAllFrom(checkStdSupertypes(asm, locationMap))
        _issues.addAllFrom(checkCompositeReference(compositeReferenceIn(asm), locationMap))
        _issues.addAllFrom(checkIdnProperties(asm, locationMap))
        _issues.addAllFrom(checkReferencesInKeys(asm, locationMap))
        asm.reportDuplicateDefinitionName(_issues, locationMap, "type", TypesIssues.TYP_014_DUPLICATE_TYPE)
        return SemanticAnalysisResultDefault(_resolvedReferences, _issues)
    }

}