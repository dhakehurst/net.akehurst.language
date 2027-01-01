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
package net.akehurst.language.agl.simple

import net.akehurst.language.expressions.processor.ReferenceToObject

import net.akehurst.kotlinx.utils.Reference
import net.akehurst.language.api.semanticAnalyser.ElementScopePaths
import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.AsmValue
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.CollectionType
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.api.PrimitiveType
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.asm.StdLibDefault

/** a walk over the elements of a sentence (see [SemanticElements.traverseDepthFirst]) */
internal interface ElementWalker {
    fun beforeRoot(root: Any)
    fun afterRoot(root: Any)
    fun beforeElement(element: Any)
    fun afterElement(element: Any)
}

/**
 * The elements of a sentence, for scope creation and reference resolution (RK1, David 16 Dec 2026):
 * an element is an AsmStructure, or any other object whose type (as [accessor] gives it) is a structured type,
 * e.g. a Kotlin object made with ObjectMappingPolicy.reflection.
 * An AsmStructure is used as before: its type is its qualifiedTypeName, it holds its own scope path and its properties are walked in order.
 * For any other element the types model says what it is: its type comes from [accessor], what it contains are the values of
 * its composite ('cmp') stored properties that can hold an element, read through [accessor], and its scope path is held by [scopePaths], by identity.
 */
internal class SemanticElements(
    val typesDomain: TypesDomain,
    val accessor: ObjectGraphAccessorMutator,
    val scopePaths: ElementScopePaths
) {

    /** the composite stored properties of each type (the containment of objects other than AsmStructures) */
    private val _compositeProperties = mutableMapOf<TypeDefinition, List<String>>()

    /** true if [value] is an element (see the class comment); a TypedObject is not an element, its value may be */
    fun isElement(value: Any?): Boolean = when (value) {
        null, Unit -> false
        is AsmStructure -> true
        is AsmValue, is TypedObject, is Reference<*, *>, is Collection<*>, is Map<*, *>, is Array<*> -> false
        is String, is Number, is Boolean, is Char, is Enum<*> -> false
        else -> isElementType(accessor.typeFor(value, StdLibDefault.AnyType).resolvedDefinitionOrNull)
    }

    private fun isElementType(td: TypeDefinition?): Boolean = td is StructuredType && td !is CollectionType && td !is ValueType

    /** [value] as an element: the value itself, or the value of a TypedObject, if that is an element; else null */
    fun elementOrNull(value: Any?): Any? = when (value) {
        is TypedObject -> value.self.takeIf { isElement(it) }
        else -> value.takeIf { isElement(it) }
    }

    /** the type of element [element]: for an AsmStructure, the type its qualifiedTypeName names (Any if not found) */
    fun typeOf(element: Any): TypeInstance = when (element) {
        is AsmStructure -> typesDomain.findTypeByQualifiedNameOrNull(element.qualifiedTypeName)?.type() ?: StdLibDefault.AnyType
        else -> accessor.typeFor(element, StdLibDefault.AnyType)
    }

    /** the qualified name of the type of element [element] */
    fun typeNameOf(element: Any): QualifiedName = when (element) {
        is AsmStructure -> element.qualifiedTypeName
        else -> typeOf(element).resolvedDefinition.qualifiedName
    }

    /** the scope path of [element] (see ElementScopePaths), null if it has none */
    fun scopePathOf(element: Any): List<String>? = when (element) {
        is AsmStructure -> element.semanticScopePath
        else -> scopePaths.scopePathOf(element)
    }

    /**
     * [element] of sentence [sentenceIdentity] has scope path [path].
     * An AsmStructure also gets it as its deduced identity (semanticQualifiedPath), replaced after resolution if its type has a 'globally identify';
     * any other object stores no identity (ID2).
     */
    fun setScopePath(sentenceIdentity: Any?, element: Any, path: List<String>) {
        when (element) {
            is AsmStructure -> {
                element.semanticScopePath = path
                element.semanticQualifiedPath = path
            }

            else -> scopePaths.setScopePath(sentenceIdentity, element, path)
        }
    }

    /**
     * the values that [element] contains (from which its contained elements are found):
     * of an AsmStructure, the values of its properties that are not references; of any other element, the values of its composite stored properties
     */
    fun containedValuesOf(element: Any): List<Any?> = when (element) {
        is AsmStructure -> element.property.values.filter { it.isReference.not() }.map { it.value }
        else -> compositeValuesOf(element)
    }

    /** the elements contained in [element] (directly), in the order of its properties */
    fun containedElementsOf(element: Any): List<Any> = containedValuesOf(element).flatMap { elementsIn(it) }

    /**
     * the elements in [value]: the value itself if it is an element, the elements of a collection (any Collection, an AsmCollection) or the values of a Map,
     * the value of a TypedObject; a reference gives none (what it refers to is not contained)
     */
    fun elementsIn(value: Any?): List<Any> = when (value) {
        null, Unit -> emptyList()
        is AsmStructure -> listOf(value)
        is TypedObject -> elementsIn(value.self)
        is Collection<*> -> value.flatMap { elementsIn(it) }
        is Map<*, *> -> value.values.flatMap { elementsIn(it) }
        is AsmCollection -> value.elements.flatMap { elementsIn(it) }
        else -> if (isElement(value)) listOf(value) else emptyList()
    }

    /** the stored 'ref' properties of each type */
    private val _referenceProperties = mutableMapOf<TypeDefinition, List<String>>()

    /**
     * CN4 (David 17 Dec 2026): each reference that [element] (not an AsmStructure) holds to an object given to it (a [ReferenceToObject])
     * gets its key worked out from its target when read: the declared global identity of the target, else its absolute scope path
     */
    fun keyReferencesToObjectsIn(element: Any) {
        if (element is AsmStructure) return
        val type = typeOf(element)
        val td = type.resolvedDefinitionOrNull ?: return
        val props = _referenceProperties.getOrPut(td) {
            accessor.allResolvedPropertyOf(type).filter { it.isReference && it.isDerived.not() }.map { it.name.value }
        }
        if (props.isEmpty()) return
        val typed = accessor.typedAs(element, type)
        fun key(v: Any?) {
            when (v) {
                is ReferenceToObject -> if (null == v.keyOf) v.keyOf = ::keyOfTarget
                is TypedObject -> key(v.self)
                is Collection<*> -> v.forEach { key(it) }
                else -> Unit
            }
        }
        props.forEach { pn -> key(accessor.getPropertyAsReference(typed, pn).self) }
    }

    /** the key of a reference to [target]: its declared global identity, else its absolute scope path; null if it has neither */
    private fun keyOfTarget(target: Any): List<String>? =
        accessor.globalIdentityOf(accessor.typedAs(target, typeOf(target)))
            ?: scopePathOf(target)

    /**
     * false if a value of type [type] can never be or contain an element: a primitive, enum or value type, or a collection of those.
     * A property of such a type is not read when looking for contained elements (omg 21 Dec 2026: an implementation may derive it,
     * e.g. OwningMembership.memberName, and reading it may fail while what it is derived from is not set).
     * A type that is not known (or Any, a union, a tuple, a type parameter) can hold one.
     */
    private fun canHoldElement(type: TypeInstance): Boolean = when (type.resolvedDefinitionOrNull) {
        null -> true
        is PrimitiveType, is EnumType, is ValueType -> false
        // W17: a value interface types only values
        is net.akehurst.language.types.api.InterfaceType -> (type.resolvedDefinitionOrNull as net.akehurst.language.types.api.InterfaceType).isValue.not()
        is CollectionType -> type.typeArguments.isEmpty() || type.typeArguments.any { canHoldElement(it.type) }
        else -> true
    }

    private fun compositeValuesOf(element: Any): List<Any?> {
        val type = typeOf(element)
        val td = type.resolvedDefinitionOrNull ?: return emptyList()
        val props = _compositeProperties.getOrPut(td) {
            accessor.allResolvedPropertyOf(type).filter { it.isComposite && it.isDerived.not() && canHoldElement(it.typeInstance) }.map { it.name.value }
        }
        if (props.isEmpty()) return emptyList()
        val typed = accessor.typedAs(element, type)
        return props.map { pn -> accessor.getPropertyAsReference(typed, pn).self }
    }

    /**
     * walks the elements reached from [roots], depth first.
     * An AsmStructure is walked as AsmSimple.traverseDepthFirst walks it (every property, in order);
     * any other element by the values of its composite stored properties (each element once, so a cycle is not followed)
     */
    fun traverseDepthFirst(roots: List<Any>, walker: ElementWalker) {
        val visited = IdentitySet<Any>()
        fun visit(value: Any?) {
            when (value) {
                null, Unit -> Unit
                is AsmStructure -> {
                    walker.beforeElement(value)
                    for (prop in value.propertyOrdered) visit(prop.value)
                    walker.afterElement(value)
                }

                is Collection<*> -> value.forEach { visit(it) }
                // a Map's values are contained, as the elements of a collection are (keys are names or values, not structures)
                is Map<*, *> -> value.values.forEach { visit(it) }
                // AsmList, AsmListSeparated, AsmSet
                is AsmCollection -> value.elements.forEach { visit(it) }
                // a typed value: walked if it is not an AsmValue (as before, a typed AsmStructure in an ASM is not walked)
                is TypedObject -> if (value.self !is AsmValue) visit(value.self)
                is AsmValue, is Reference<*, *> -> Unit
                else -> if (isElement(value) && visited.add(value)) {
                    walker.beforeElement(value)
                    for (v in compositeValuesOf(value)) visit(v)
                    walker.afterElement(value)
                }
            }
        }
        roots.forEach {
            walker.beforeRoot(it)
            visit(it)
            walker.afterRoot(it)
        }
    }
}
