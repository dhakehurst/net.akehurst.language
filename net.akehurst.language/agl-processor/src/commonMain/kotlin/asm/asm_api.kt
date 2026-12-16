/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.asm.api

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.Formatable
import net.akehurst.language.base.api.PublicValueType
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.SimpleName
import net.akehurst.kotlinx.collections.ListSeparated

interface AsmPath {
    val value: String
    val segments: List<String>
    val parent: AsmPath?

    // val isExternal: Boolean

    operator fun plus(segment: String): AsmPath
}

interface Asm {
    val root: List<Any>
    val elementIndex: Map<AsmPath, AsmStructure>

    fun addToIndex(value: AsmStructure)
     fun traverseDepthFirst(callback: AsmTreeWalker)

    /** the root values in the agl value notation, type names simple if their namespace is std or one of [imports] (VN10) */
    fun asString(indent: Indent = Indent(), imports: List<Import> = emptyList()): String
}

interface AsmValue {

    val qualifiedTypeName: QualifiedName

    /**
     * last segment of the qualifiedTypeName
     */
    val typeName: SimpleName

    /**
     * the value in the agl value notation: an expression giving an equal value (e.g. T() { p := v }, List(a, b)),
     * type names simple if their namespace is std or one of [imports] (VN10)
     */
    fun asString(indent: Indent = Indent(), imports: List<Import> = emptyList()): String

    /**
     * the same as equals (and consistent with hashCode): for an AsmStructure its fixed identity.
     * See [equalToDeep] to compare values.
     */
    fun equalTo(other: AsmValue): Boolean

    /**
     * true if the values are equal, deeply: structures of the same type with the same property names and deeply equal property values,
     * lists element by element in order, sets element by element in any order, primitives by type and value,
     * references by their reference text only (the referred structure is not followed), nothing only to nothing.
     * The semantic identity (semanticQualifiedPath) is not used.
     */
    fun equalToDeep(other: AsmValue): Boolean
}

interface AsmNothing : AsmValue
interface AsmAny : AsmValue {
    val value: Any
}

interface AsmPrimitive : AsmValue {
    val value: Any
}

/**
 * EP61 (David 2026-12-14): a literal of an enum type that has no Kotlin enum class (e.g. made by 'Kind.A' or 'toEnum'),
 * it carries its enum type ([qualifiedTypeName]), so that it keeps that type wherever it is held (lists, properties typed Any, ...).
 */
interface AsmEnumLiteral : AsmValue {
    /** the name of the literal */
    val literal: String
}

/**
 * A reference in an ASM: the key is the parts of the name, the resolved object is the structure referred to.
 * It is a kotlinx [ResolvableReference], so it equals any other kotlinx Reference with the same key.
 */
// TODO #76 replace AsmReference with a kotlinx reference stored directly as the property value
interface AsmReference : ResolvableReference<List<String>, AsmStructure> {
    /** the parts of the reference name, e.g. ["A","B"] for a reference written 'A.B' or as the list ["A","B"] */
    override val reference: List<String>

    /** the structure referred to, null until resolved */
    override var resolved: AsmStructure?

    /** the same as [resolved] */
    val value: AsmStructure? get() = resolved

    /** the reference as it was written in the sentence (a String or a List<String>), before it was converted to a reference */
    val written: Any

    /** the reference as a single string, the parts joined with '.' */
    val referenceString: String get() = reference.joinToString(separator = ".")

    fun resolveAs(value: AsmStructure?)
}

// @JvmInline
// TODO: value classes don't work (fully) in js and wasm
data class PropertyValueName(override val value: String) : PublicValueType {
    override fun toString(): String = value
}

interface AsmStructure : AsmValue {
    /**
     * The fixed identity of this structure, used by equals and hashCode. It never changes once it has been used,
     * so a structure can be kept in maps and sets. The syntax analyser sets it (sentence identity, type and parse path);
     * otherwise it is given when the structure is created, or generated (unique, but different on each run).
     * The semantic identity (semanticQualifiedPath) is separate: it is set later, by semantic analysis.
     */
    val identity: Any

    /** '/' separated String representation of ParsePath */
    val parsePath: String
    var syntaxAnalyserPath: AsmPath? //TODO: not sure we still need this, maybe it is useful?
    /**
     * The semantic identity (global id) of this structure: the scope path deduced by semantic analysis ([semanticScopePath]),
     * or, if the type has a 'globally-identify T by e' in the references definition, the value of 'e' (set after the references are resolved).
     */
    var semanticQualifiedPath:List<String>?

    /**
     * Where this structure is an item in the scopes built by semantic analysis: the path of its scope and its (first) name.
     * Name lookup (reference resolution) uses it to find the element in the scopes; it is not the identity (see [semanticQualifiedPath]).
     */
    var semanticScopePath: List<String>?

    val property: Map<PropertyValueName, AsmStructureProperty>

    /** the properties in the order they were first set (RI-Q2 a) */
    val propertyOrdered: List<AsmStructureProperty>

    /**
     * The value of the properties that are not references
     */
    val children: List<Any>

    /*
        this will return null if the semanticQualifiedPath has not been set
     */
    fun qualifiedName(separator:String): String?

    /**
     * true if the value has the named property
     */
    fun hasProperty(name: PropertyValueName): Boolean

    /**
     * the value of the named property, (throws) error if no property with that name
     */
    fun getProperty(name: PropertyValueName): Any

    /**
     * the value of the named property, AsmNothing if no property with that name
     */
    fun getPropertyOrNothing(name: PropertyValueName): Any

    /**
     * the value of the named property, null if no property with that name
     */
    fun getPropertyOrNull(name: PropertyValueName): Any?

    /** sets the value of the named property, a property set again keeps its place in [propertyOrdered] */
    fun setProperty(name: PropertyValueName, value: Any)

    /**
     * get the property as an AsmPrimitive, or null if the property does not exist
     */
//    fun getPropertyAsAsmPrimitiveOrNull(name: String): AsmPrimitive? = getPropertyOrNull(PropertyValueName(name)) as AsmPrimitive

    /**
     * get the property as an AsmPrimitive, return its value.toString or null if the property does not exist
     */
//    fun getPropertyAsStringOrNull(name: String): String? = getPropertyAsAsmPrimitiveOrNull(name)?.value?.toString()

    /**
     * get the property as an AsmStructure, or null if the property does not exist
     */
//    fun getPropertyAsAsmStructureOrNull(name: String): AsmStructure? = getPropertyOrNull(PropertyValueName(name)) as AsmStructure?

    /**
     * get the property as an AsmList, or null if the property does not exist
     */
    fun getPropertyAsAsmListOrNull(name: String): AsmList? = getPropertyOrNull(PropertyValueName(name)) as AsmList?

    fun getPropertyAsListOfAsmPrimitiveOrNull(name: String): List<AsmPrimitive>? = getPropertyAsAsmListOrNull(name)?.elements as? List<AsmPrimitive>
//    fun getPropertyAsListOfAnyOrNull(name: String): List<Any>? = getPropertyAsListOfAsmPrimitiveOrNull(name)?.map { it.value }
//    fun getPropertyAsListOfStringOrNull(name: String): List<String>? = getPropertyAsListOfAsmPrimitiveOrNull(name)?.map { it.toString() }
//    fun getPropertyAsListOfAsmStructureOrNull(name: String): List<AsmStructure>? = getPropertyAsAsmListOrNull(name)?.elements as? List<AsmStructure>

    /**
     * get the property as an AsmListSeparated, or null if the property does not exist
     */
//    fun getPropertyAsAsmListSeparatedOrNull(name: String): AsmListSeparated? = getPropertyOrNull(PropertyValueName(name)) as AsmListSeparated?
}

interface AsmStructureProperty {
    val name: PropertyValueName
    val value: Any

    val isReference: Boolean

    fun convertToReferenceTo(referredValue: AsmStructure?)

    /**
     * for a property whose value is a collection of names (RK2: a collection-valued reference property),
     * the element at [index] (a name, or a reference) becomes a reference to [referredValue] (null: unresolved)
     */
    fun convertElementToReferenceTo(index: Int, referredValue: AsmStructure?)

    /** the same as equals (and consistent with hashCode). See [equalToDeep] to compare values. */
    fun equalTo(other: AsmStructureProperty): Boolean

    /** true if both have the same name and their values are deeply equal (see [AsmValue.equalToDeep]) */
    fun equalToDeep(other: AsmStructureProperty): Boolean
}

interface AsmCollection : AsmValue {
    val elements: Collection<Any>
}

interface AsmSet : AsmCollection {
    override val elements: Set<Any>

    val isEmpty: Boolean
    val isNotEmpty: Boolean
}

interface AsmList : AsmCollection {
    override val elements: List<Any>

    val isEmpty: Boolean
    val isNotEmpty: Boolean
}

interface AsmListSeparated : AsmList {
    override val elements: ListSeparated<Any, Any, Any>
}

interface AsmLambda : AsmValue {
     fun invoke(args: Map<String, Any>): Any
}

interface AsmTreeWalker {
     fun beforeRoot(root: Any)
     fun afterRoot(root: Any)
     fun onNothing(owningProperty: AsmStructureProperty?, value: Unit)
     fun onPrimitive(owningProperty: AsmStructureProperty?, value: Any)
     fun beforeStructure(owningProperty: AsmStructureProperty?, value: AsmStructure)
     fun onProperty(owner: AsmStructure, property: AsmStructureProperty)
     fun afterStructure(owningProperty: AsmStructureProperty?, value: AsmStructure)
     fun beforeList(owningProperty: AsmStructureProperty?, value: Collection<Any?>)
     fun afterList(owningProperty: AsmStructureProperty?, value: Collection<Any?>)
}
