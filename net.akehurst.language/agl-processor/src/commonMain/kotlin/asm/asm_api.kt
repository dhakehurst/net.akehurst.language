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

import net.akehurst.kotlinx.utils.ReferenceKey
import kotlin.jvm.JvmExposeBoxed
import kotlin.jvm.JvmInline

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.Formatable
import net.akehurst.kotlinx.utils.PublicValueType
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.SimpleName
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.language.types.api.TypeInstance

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
     * references by the identity of their targets, or their locators (the referred structure is not followed, see AsmReferenceSimple.equalToDeep), nothing only to nothing.
     * The semantic identity (semanticQualifiedPath) is not used.
     */
    fun equalToDeep(other: AsmValue): Boolean = equalToDeep(other, null)

    /**
     * as [equalToDeep], [onDemand] resolves an unresolved reference that is compared with a resolved one
     * (point 6, mixed case), null if there is no resolver: such a relative reference is then not equal
     */
    fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean
}

/** point 6: resolves [AsmReference] on demand, the structure it refers to, or null if it can't be resolved */
typealias ResolveOnDemand = (reference: AsmReference) -> AsmStructure?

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
interface AsmReference : ResolvableReference<ReferenceKey, AsmStructure> {
    /** RQ10 (David 23 Dec 2026): the key, the parts of the reference name, e.g. ["A","B"] for a reference written as the list ["A","B"] */
    override val reference: ReferenceKey

    /** the structure referred to, null until resolved */
    override var resolved: AsmStructure?

    /** the same as [resolved] */
    val value: AsmStructure? get() = resolved

    /** the reference as it was written in the sentence (a String or a List<String>), before it was converted to a reference */
    val written: Any

    /** the reference as a single string, the parts joined with '.' */
    val referenceString: String get() = reference.asString(".")

    /**
     * I12 (David 15 Dec 2026), N2 (David 16 Dec 2026): how the referred element is found, its kind and path, e.g. 'scope:a/b' for a name
     * as written (relative), 'scope:/p/a' (absolute) or 'global:/x/y' for a generated reference. It is what the value notation prints.
     */
    val locator: ReferenceLocator get() = ReferenceLocator(ReferenceLocator.Kind.SCOPE, false, reference.part)

    fun resolveAs(value: AsmStructure?)
}

/**
 * I12 (David 15 Dec 2026), N2 (David 16 Dec 2026): how a reference finds the element it refers to.
 * [kind] SCOPE: by the names in [path], looked up in the scopes: from the root scope if [isAbsolute], otherwise outwards from where the reference is.
 * [kind] GLOBAL: by the declared global identity [path] ('globally-identify'), always absolute.
 * As text (see [asString] and [parse]): 'scope:/a/b', 'scope:a/b', 'global:/x/y'; in a part, '/' is written '\/' and '\' is written '\\'.
 * It is not a URI: the escapes are backslashes, not percent-encoding, and a part may contain any character.
 */
data class ReferenceLocator(
    val kind: Kind,
    val isAbsolute: Boolean,
    val path: List<String>
) {
    enum class Kind(val scheme: String) { SCOPE("scope"), GLOBAL("global") }

    companion object {
        /** the locator written as [text], or a failure whose message says what is wrong with it */
        fun parse(text: String): Result<ReferenceLocator> = runCatching {
            val colon = text.indexOf(':')
            require(colon > 0) { "Reference locator '$text' has no kind, it must start with 'scope:' or 'global:'" }
            val scheme = text.substring(0, colon)
            val kind = Kind.entries.firstOrNull { it.scheme == scheme }
                ?: throw IllegalArgumentException("Reference locator '$text' has an unknown kind '$scheme', it must be 'scope' or 'global'")
            var rest = text.substring(colon + 1)
            val absolute = rest.startsWith("/")
            if (absolute) rest = rest.substring(1)
            require(Kind.GLOBAL != kind || absolute) { "Reference locator '$text': a 'global:' locator is always absolute, it must start with 'global:/'" }
            val parts = mutableListOf<String>()
            val sb = StringBuilder()
            var i = 0
            while (i < rest.length) {
                val c = rest[i]
                when (c) {
                    '\\' -> {
                        require(i + 1 < rest.length && (rest[i + 1] == '/' || rest[i + 1] == '\\')) { "Reference locator '$text' has a '\\' that is not followed by '/' or '\\'" }
                        sb.append(rest[i + 1])
                        i += 2
                    }

                    '/' -> {
                        parts.add(sb.toString())
                        sb.clear()
                        i++
                    }

                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            parts.add(sb.toString())
            require(parts.none { it.isEmpty() }) { "Reference locator '$text' has an empty part" }
            ReferenceLocator(kind, absolute, parts)
        }
    }

    /** e.g. 'scope:/a/b', 'scope:a/b', 'global:/x/y' (see [parse]) */
    fun asString(): String = "${kind.scheme}:${if (isAbsolute) "/" else ""}${path.joinToString("/") { it.replace("\\", "\\\\").replace("/", "\\/") }}"

    override fun toString(): String = asString()
}

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class PropertyValueName @JvmExposeBoxed constructor(override val value: String) : PublicValueType {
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

    /**
     * the type arguments of the creation that made this structure ('Box<Integer>() { }' gives Integer), so its run-time type is 'Box<Integer>'
     * (Part II E-New, David 30 Dec 2026); empty if its type has no type parameters or none were given
     */
    val typeArguments: List<TypeInstance>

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
    fun equalToDeep(other: AsmStructureProperty): Boolean = equalToDeep(other, null)

    /** as [equalToDeep], see [AsmValue.equalToDeep] for [onDemand] */
    fun equalToDeep(other: AsmStructureProperty, onDemand: ResolveOnDemand?): Boolean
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
