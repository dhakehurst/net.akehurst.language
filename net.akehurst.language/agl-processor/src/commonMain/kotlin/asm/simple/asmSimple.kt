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

package net.akehurst.language.asm.simple

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.kotlinx.utils.referenceEquals
import net.akehurst.kotlinx.utils.referenceHashCode
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.asm.simple.AnyExt.equalToDeep
import net.akehurst.language.base.api.Formatable
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.asm.StdLibDefault

val PropertyName.asValueName get() = PropertyValueName(this.value)

class AsmPathSimple(
    override val value: String
) : AsmPath {

    companion object {
        const val SEPARATOR = "/"

        //val EXTERNAL = AsmPathSimple("§external")
        val ROOT = AsmPathSimple(SEPARATOR)
    }

    override val segments: List<String> get() = this.value.split(SEPARATOR)

    override val parent: AsmPath?
        get() = when {
            ROOT == this -> null
            else -> AsmPathSimple(this.value.substringBeforeLast("/"))
        }

    //override val isExternal: Boolean get() = EXTERNAL.value == this.value

    override operator fun plus(segment: String) = if (this == ROOT) AsmPathSimple("/$segment") else AsmPathSimple("$value/$segment")

    override fun hashCode(): Int = this.value.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is AsmPath -> false
        this.value != other.value -> false
        else -> true
    }

    override fun toString(): String = this.value
}

open class AsmSimple(
    /**
     * used to create structures. null for an Asm that is only read, e.g. one deserialised after being
     * sent from a worker (the object graph is not serialised), such an Asm cannot create structures.
     */
    val objectGraph: ObjectGraphAccessorMutator? = null,
) : Asm {

    companion object {
        fun traverseDepthFirst(roots: List<Any>, walker: AsmTreeWalker) {
            fun traverse(owningProperty: AsmStructureProperty?, value: Any?) {
                when (value) {
                    null -> walker.onNothing(owningProperty, Unit)
                    is Collection<*> -> {
                        walker.beforeList(owningProperty, value)
                        value.forEach { el ->
                            traverse(owningProperty, el)
                        }
                        walker.afterList(owningProperty, value)
                    }

                    is AsmNothing -> walker.onNothing(owningProperty, Unit)
                    is AsmPrimitive -> walker.onPrimitive(owningProperty, value)
                    is AsmStructure -> {
                        walker.beforeStructure(owningProperty, value)
                        for (prop in value.propertyOrdered) {
                            walker.onProperty(value, prop)
                            val pv = prop.value
                            traverse(prop, pv)
                        }
                        walker.afterStructure(owningProperty, value)
                    }

                    // a Map's values are contained, as the elements of a collection are (keys are names or values, not structures)
                    is Map<*, *> -> {
                        val values = value.values.toList()
                        walker.beforeList(owningProperty, values)
                        values.forEach { el -> traverse(owningProperty, el) }
                        walker.afterList(owningProperty, values)
                    }

                    // AsmList, AsmListSeparated, AsmSet
                    is AsmCollection -> {
                        walker.beforeList(owningProperty, value.elements)
                        value.elements.forEach { el -> traverse(owningProperty, el) }
                        walker.afterList(owningProperty, value.elements)
                    }

                    else -> Unit
                }
            }
            roots.forEach {
                walker.beforeRoot(it)
                traverse(null, it)
                walker.afterRoot(it)
            }
        }
    }

    override val root: List<Any> = mutableListOf()
    override val elementIndex = mutableMapOf<AsmPath, AsmStructure>()

    fun addRoot(root: Any) = (this.root as MutableList).add(root)
    fun removeRoot(root: Any) = (this.root as MutableList).remove(root)

    fun createStructure(parsePath: String, typeName: QualifiedName): AsmStructureSimple {
        val og = objectGraph ?: error("This AsmSimple has no objectGraph (e.g. it was deserialised), so it cannot create structures")
        val obj = og.createStructureValue(typeName, emptyMap())
        val el = obj.self as AsmStructureSimple
        el.parsePath = parsePath
        //this.elementIndex[asmPath] = el
        return el
    }

    override fun addToIndex(value: AsmStructure) {
        this.elementIndex[AsmPathSimple(value.parsePath.toString())] = value //FIXME: should use asmPath !
    }

    override fun traverseDepthFirst(walker: AsmTreeWalker) = traverseDepthFirst(this.root, walker)

    override fun asString(indent: Indent): String = this.root.joinToString(separator = "\n") {
        it.asString(indent)
    }

}

abstract class AsmValueAbstract() : AsmValue {
    override val typeName get() = qualifiedTypeName.last

    final override fun equalTo(other: AsmValue): Boolean = this == other
}

@Deprecated("Use Unit instead")
object AsmNothingSimple : AsmValueAbstract(), AsmNothing {
    override val qualifiedTypeName: QualifiedName get() = StdLibDefault.NothingType.qualifiedTypeName
    override fun asString(indent: Indent): String = $$"$nothing"
    override fun equalToDeep(other: AsmValue): Boolean = other is AsmNothing

    override fun hashCode(): Int = 0
    override fun equals(other: Any?): Boolean = when (other) {
        !is AsmNothing -> false
        else -> true
    }

    override fun toString(): String = $$"$nothing"
}

class AsmAnySimple(
    override val value: Any
) : AsmValueAbstract(), AsmAny {
    companion object {
     //   fun stdAny(value: Any) = AsmAnySimple(value)
    }

    override val qualifiedTypeName: QualifiedName get() = StdLibDefault.AnyType.qualifiedTypeName

    override fun asString(indent: Indent): String = value.asString(indent)

    override fun equalToDeep(other: AsmValue): Boolean = when {
        other !is AsmAny -> false
        else -> this.value.equalToDeep(other.value)
    }

    override fun hashCode(): Int = listOf(qualifiedTypeName, value).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is AsmAny -> false
        this.value != other.value -> false
        else -> true
    }

    override fun toString(): String = "$qualifiedTypeName($value)"
}

@Deprecated("Use normal kotlin primitive value instead")
class AsmPrimitiveSimple(
    override val qualifiedTypeName: QualifiedName,
    override val value: Any
) : AsmValueAbstract(), AsmPrimitive {

    companion object {
        fun stdString(value: String) = AsmPrimitiveSimple(StdLibDefault.String.qualifiedTypeName, value)
        fun stdBoolean(value: Boolean) = AsmPrimitiveSimple(StdLibDefault.Boolean.qualifiedTypeName, value)
        fun stdInteger(value: Long) = AsmPrimitiveSimple(StdLibDefault.Integer.qualifiedTypeName, value)
        fun stdReal(value: Double) = AsmPrimitiveSimple(StdLibDefault.Real.qualifiedTypeName, value)
    }

    override fun asString(indent: Indent): String = value.asString(indent)
    override fun equalToDeep(other: AsmValue): Boolean = when {
        other !is AsmPrimitive -> false
        this.qualifiedTypeName != other.qualifiedTypeName -> false
        else -> this.value == other.value
    }

    override fun hashCode(): Int = listOf(qualifiedTypeName, value).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is AsmPrimitive -> false
        this.qualifiedTypeName != other.qualifiedTypeName -> false
        this.value != other.value -> false
        else -> true
    }

    override fun toString(): String = "$qualifiedTypeName($value)"
}

/** EP61: a literal of an enum type without a Kotlin enum class, typed by the enum type it carries; equal to the same literal of the same type */
class AsmEnumLiteralSimple(
    override val qualifiedTypeName: QualifiedName,
    override val literal: String
) : AsmValueAbstract(), AsmEnumLiteral {
    // printed as the name of the literal, as before EP61 (the value notation is designed elsewhere)
    override fun asString(indent: Indent): String = "'$literal'"
    override fun equalToDeep(other: AsmValue): Boolean = this == other
    override fun hashCode(): Int = listOf(qualifiedTypeName, literal).hashCode()
    override fun equals(other: Any?): Boolean = other is AsmEnumLiteral && other.qualifiedTypeName == this.qualifiedTypeName && other.literal == this.literal
    override fun toString(): String = "$qualifiedTypeName.$literal"
}

val AsmValue.isStdString get() = this is AsmPrimitive && this.qualifiedTypeName == StdLibDefault.String.qualifiedTypeName
val AsmValue.isStdInteger get() = this is AsmPrimitive && this.qualifiedTypeName == StdLibDefault.Integer.qualifiedTypeName
val AsmValue.isNothing get() = this is AsmNothing

val Any.raw: Any
    get() = when (this) {
        is AsmNothing -> Unit
        is AsmAny -> this.value
        is AsmPrimitive -> this.value
        is AsmReference -> this.value ?: Unit
        is AsmListSeparated -> this.elements.map { it.raw }.toSeparatedList()
        is AsmListSimple -> this.elements.map { it.raw }
//        is AsmStructure -> this.property.values
//            .sortedBy { it.index }
//            .associate { pv -> Pair(pv.name.value, pv.value.raw) }
        is AsmStructure -> this
        is AsmLambda -> TODO()
        else -> this //error("Unknown subtype of AsmValue '${this::class.simpleName}'")
    }

object AnyExt {
    fun Any.asString(indent: Indent = Indent()): String = when (this) {
        is Unit -> AsmNothingSimple.asString(indent)
        is String -> "'$this'"
        is AsmValue -> this.asString(indent)
        is TypedObject -> this.self.asString(indent)
        is Formatable -> this.asString(indent)
        is Collection<*> -> when {
            isEmpty() -> "[]"
            1 == size -> "[ ${this.first()?.asString(indent)} ]"
            else -> {
                "[\n${this.joinToString(separator = "\n") { "${indent.inc}${it?.asString(indent.inc)}" }}\n$indent]"
            }
        }

        // the values are contained (shown in full, as list elements are), written as the std functions Map(Pair(k, v), ...)
        // (interim notation, a common value notation for literals and asString is still to be designed)
        is Map<*, *> -> when {
            isEmpty() -> "Map()"
            else -> "Map(\n${this.entries.joinToString(separator = ",\n") { (k, v) -> "${indent.inc}Pair(${k?.asString(indent.inc)}, ${v?.asString(indent.inc)})" }}\n$indent)"
        }

        else -> this.toString()
    }

    val Any.toAsmSimple: AsmValue
        get() = when (this) {
            Unit -> AsmNothingSimple
            is AsmValue -> this
            is String -> AsmPrimitiveSimple(StdLibDefault.String.qualifiedTypeName, this)
            is Boolean -> AsmPrimitiveSimple(StdLibDefault.Boolean.qualifiedTypeName, this)
            is Int -> AsmPrimitiveSimple(StdLibDefault.Integer.qualifiedTypeName, this.toLong())
            is Long -> AsmPrimitiveSimple(StdLibDefault.Integer.qualifiedTypeName, this)
            is Float -> AsmPrimitiveSimple(StdLibDefault.Real.qualifiedTypeName, this.toDouble())
            is Double -> AsmPrimitiveSimple(StdLibDefault.Real.qualifiedTypeName, this)
            is ListSeparated<*, *, *> -> AsmListSeparatedSimple(this.map { it?.toAsmSimple ?: Unit }.toSeparatedList())
            is List<*> -> AsmListSimple(this.map { it?.toAsmSimple ?: Unit })
            else -> error("Type cannot be converted to AsmValue '${this::class.simpleName}'")
        }

    /**
     * deep equality (see AsmValue.equalToDeep) of values that may be plain kotlin values (e.g. structure property values, list elements):
     * an AsmPrimitive (deprecated) equals the same unwrapped value, Unit and AsmNothing are both nothing,
     * an AsmList/AsmListSeparated/AsmSet compares as its elements.
     */
    fun Any?.equalToDeep(other: Any?): Boolean {
        val t = this.unwrappedForDeep()
        val o = other.unwrappedForDeep()
        return when {
            t is AsmValue && o is AsmValue -> t.equalToDeep(o)
            t is AsmValue || o is AsmValue -> false
            t is ListSeparated<*, *, *> && o is ListSeparated<*, *, *> -> t.elements.size == o.elements.size && t.elements.indices.all { t.elements[it].equalToDeep(o.elements[it]) }
            t is ListSeparated<*, *, *> || o is ListSeparated<*, *, *> -> false
            t is List<*> && o is List<*> -> t.size == o.size && t.indices.all { t[it].equalToDeep(o[it]) }
            t is Set<*> && o is Set<*> -> t.size == o.size && t.all { tEl -> o.any { oEl -> tEl.equalToDeep(oEl) } }
            t is Map<*, *> && o is Map<*, *> -> t.keys == o.keys && t.all { (k, v) -> v.equalToDeep(o[k]) }
            t is Collection<*> || o is Collection<*> || t is Map<*, *> || o is Map<*, *> -> false
            else -> t == o
        }
    }

    private fun Any?.unwrappedForDeep(): Any? = when (this) {
        null, Unit, is AsmNothing -> Unit
        is AsmPrimitive -> this.value
        is AsmListSeparated -> this.elements
        is AsmList -> this.elements
        is AsmSet -> this.elements
        else -> this
    }
}

class AsmReferenceSimple(
    private val _reference: List<String>,
    value: AsmStructure?,
    private val _written: Any = _reference,
    /** EP58: the reference text is the semantic path of the referred structure (see [toStructure]) */
    val pathFromValue: Boolean = false
) : AsmValueAbstract(), AsmReference {

    companion object {
        /**
         * EP58: a reference to [target] made where [target] is known but has no semantic path yet (e.g. a back reference set by a transform):
         * resolved from the start; its text is the semanticQualifiedPath of [target] once semantic analysis has given it one, empty until then
         */
        fun toStructure(target: AsmStructure): AsmReferenceSimple = AsmReferenceSimple(emptyList(), target, emptyList<String>(), true)
    }

    override val reference: List<String>
        get() = when {
            pathFromValue -> resolved?.semanticQualifiedPath ?: emptyList()
            else -> _reference
        }

    override val written: Any get() = if (pathFromValue) reference else _written

    override var resolved: AsmStructure? = value
        set(v) {
            field = v
            resolution = if (null != v) ResolutionState.RESOLVED else ResolutionState.NOT_ATTEMPTED
        }

    override var resolution: ResolutionState = if (null != value) ResolutionState.RESOLVED else ResolutionState.NOT_ATTEMPTED
        private set

    override fun resolutionFailed() {
        resolved = null
        resolution = ResolutionState.FAILED
    }

    override fun resetResolution() {
        resolved = null
    }

    /** the same as [resolved]; settable, because the ASM komposite definition (AglAsm) declares 'value' as a var */
    override var value: AsmStructure?
        get() = resolved
        set(v) {
            resolved = v
        }

    /** a reference written as one string, the whole string is one name (it is not split on '.', issue #63), a qualified name is a List<String> */
    constructor(reference: String, value: AsmStructure?) : this(listOf(reference), value, reference)

    override val qualifiedTypeName: QualifiedName
        get() = when (value) {
            null -> StdLibDefault.NothingType.qualifiedTypeName
            else -> value!!.qualifiedTypeName
        }

    override fun resolveAs(value: AsmStructure?) {
        this.resolved = value
    }

    override fun asString(indent: Indent): String = when (value) {
        null -> "<unresolved> &$referenceString"
        else -> "&{'${value!!.parsePath.toString()}' : ${value!!.typeName}}"
    }

    /**
     * Two references are deeply equal (as two models are compared, e.g. expected and actual):
     * never if either failed to resolve; if both are resolved, when their targets have the same semantic identity
     * (the same target, or equal [AsmStructure.semanticQualifiedPath]; by reference text if neither target has one);
     * if neither has been resolved yet, by reference text; one resolved and one not: not equal.
     * The referred structures are not compared deeply.
     */
    override fun equalToDeep(other: AsmValue): Boolean = when {
        other !is AsmReference -> false
        ResolutionState.FAILED == this.resolution || ResolutionState.FAILED == other.resolution -> false
        ResolutionState.RESOLVED == this.resolution && ResolutionState.RESOLVED == other.resolution -> {
            val t1 = this.resolved!!
            val t2 = other.resolved!!
            val p1 = t1.semanticQualifiedPath
            val p2 = t2.semanticQualifiedPath
            when {
                t1 === t2 -> true
                null == p1 && null == p2 -> other.reference == this.reference
                else -> p1 == p2
            }
        }
        ResolutionState.NOT_ATTEMPTED == this.resolution && ResolutionState.NOT_ATTEMPTED == other.resolution -> other.reference == this.reference
        else -> false
    }

    /** by key, as kotlinx requires: equal to any kotlinx Reference with the same key */
    override fun hashCode(): Int = referenceHashCode()
    override fun equals(other: Any?): Boolean = referenceEquals(other)

    override fun toString(): String = when (value) {
        null -> "<unresolved> &$referenceString"
        else -> "&{'${value!!.qualifiedName(".") ?: value!!.syntaxAnalyserPath?.value ?: value!!.parsePath}' : ${value!!.typeName}}"
    }
}

/** the identity the syntax analyser gives a structure: the identity of the sentence, the structure's type, and the path of the parse node that created it */
data class AsmStructureParseIdentity(
    val sentenceIdentity: Any?,
    val qualifiedTypeName: QualifiedName,
    val parsePath: String
) {
    override fun toString(): String = "${sentenceIdentity ?: ""}:${qualifiedTypeName.value}@$parsePath"
}

/** an identity generated for a structure that was given none: equal only to itself */
class AsmStructureGeneratedIdentity {
    override fun toString(): String = "generated#${hashCode()}"
}

class AsmStructureSimple(
    override val qualifiedTypeName: QualifiedName,
    identity: Any? = null
) : AsmValueAbstract(), AsmStructure {

    private var _identity: Any? = identity
    private var _identityUsed = false

    /** see AsmStructure.identity. If none was given, one is generated when it is first used. */
    override val identity: Any
        get() {
            val id = _identity ?: AsmStructureGeneratedIdentity().also { _identity = it }
            _identityUsed = true
            return id
        }

    /** true if an identity was given (by the constructor or setIdentity), or generated */
    val hasIdentity: Boolean get() = null != _identity

    /**
     * Sets the identity. Fails if a different identity has already been used (e.g. by equals or hashCode, so the
     * structure may be in a map or set), because changing it then would lose the structure in that map or set.
     */
    fun setIdentity(value: Any) {
        check(_identityUsed.not() || _identity == value) { "The identity of $this has already been used, it cannot be changed to '$value'" }
        _identity = value
    }

    private var _properties = mutableMapOf<PropertyValueName, AsmStructureProperty>()

    override var parsePath: String = "??"
    override var syntaxAnalyserPath: AsmPath? = null //TODO: not sure if still need this
    override var semanticQualifiedPath: List<String>? = null
    override var semanticScopePath: List<String>? = null

    override val property: Map<PropertyValueName, AsmStructureProperty> = _properties
    // the order the properties were first set ('_properties' is a LinkedHashMap)
    override val propertyOrdered: List<AsmStructureProperty>
        get() = property.values.toList()

    /**
     * 'contained' elements's. i.e.
     * value of non reference, AsmElementSimple type, properties
     */
    override val children: List<AsmStructureSimple>
        get() = this.property.values
            .filterNot { it.isReference }
            .flatMap {
                when (val v = it.value) {
                    is Collection<*> -> v.toList()
                    is Map<*, *> -> v.values.toList() // a Map's values are contained
                    else -> listOf(v)
                }
            }
            .filterIsInstance<AsmStructureSimple>()


    override fun qualifiedName(separator: String): String? =
        semanticQualifiedPath?.joinToString(separator)


    override fun hasProperty(name: PropertyValueName): Boolean = property.containsKey(name)

    fun getPropertyAsReferenceOrNull(name: PropertyValueName): AsmReferenceSimple? = property[name]?.value as AsmReferenceSimple?
    fun getPropertyAsListOrNull(name: PropertyValueName): List<Any>? = property[name]?.value as List<Any>?

    override fun getProperty(name: PropertyValueName): Any = property[name]?.value ?: error("Cannot find property '$name' in element type '$typeName' with path '$parsePath' ")
    override fun getPropertyOrNothing(name: PropertyValueName): Any = property[name]?.value ?: Unit
    override fun getPropertyOrNull(name: PropertyValueName): Any? = property[name]?.value

    fun getPropertyAsReference(name: PropertyValueName): AsmReferenceSimple = getProperty(name) as AsmReferenceSimple
    fun getPropertyAsList(name: PropertyValueName): List<Any> = getProperty(name) as List<Any>
    fun getPropertyAsListOfElement(name: PropertyValueName): List<AsmStructureSimple> = getProperty(name) as List<AsmStructureSimple>

    override fun setProperty(name: PropertyValueName, value: Any) {
        _properties[name] = AsmStructurePropertySimple(name, value)
    }

    fun addAllProperty(value: List<AsmStructureProperty>) {
        value.forEach { this._properties[it.name] = it }
    }

    override fun asString(indent: Indent): String {
        return when {
            this.property.isEmpty() -> ":$typeName { }"
            else -> {
                val propsStr = this.property.values.joinToString(separator = "\n") {
                    if (it.isReference) {
                        val ref = it.value as AsmReferenceSimple
                        "${indent.inc}${it.name} = $ref"
                    } else {
                        "${indent.inc}${it.name} = ${it.value.asString(indent.inc)}"
                    }
                }
                ":$typeName {\n$propsStr\n$indent}"
            }
        }
    }

    override fun equalToDeep(other: AsmValue): Boolean = when {
        this === other -> true
        other !is AsmStructure -> false
        this.qualifiedTypeName != other.qualifiedTypeName -> false
        this.property.keys != other.property.keys -> false
        else -> this.property.all { (k, v) -> v.equalToDeep(other.property[k]!!) }
    }

    override fun hashCode(): Int = identity.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        is AsmStructureSimple -> this.identity == other.identity
        else -> false
    }

    override fun toString(): String = ":$typeName[${qualifiedName(".") ?: syntaxAnalyserPath?.value ?: parsePath}]"

}

class AsmStructurePropertySimple(
    override val name: PropertyValueName,
    value: Any
) : AsmStructureProperty {

    companion object {
        const val TO_STRING_MAX_LEN = 30
    }

    override var value: Any = value; private set

    override val isReference: Boolean get() = this.value is AsmReferenceSimple

    override fun convertToReferenceTo(referredValue: AsmStructure?) {
        val v = this.value
        when {
            Unit == v -> error("Cannot convert property '$this' a reference, it has value $AsmNothingSimple")
            v is String -> {
                val ref = AsmReferenceSimple(v, referredValue)
                this.value = ref
            }

            v is List<*> && v.all { it is String } -> {
                @Suppress("UNCHECKED_CAST")
                val ref = AsmReferenceSimple(v as List<String>, referredValue, v)
                this.value = ref
            }

            // Deprecated
            v is AsmNothing -> error("Cannot convert property '$this' a reference, it has value $AsmNothingSimple")
            v is AsmReference -> v.resolveAs(referredValue)
            v is AsmPrimitive && v.value is String -> {
                val ref = AsmReferenceSimple(v.value as String, referredValue)
                this.value = ref
            }

            v is AsmList && v.elements.all { (it is AsmPrimitive) && it.isStdString } -> {
                val parts = v.elements.map { (it as AsmPrimitive).value as String }
                val ref = AsmReferenceSimple(parts, referredValue, parts)
                this.value = ref
            }

            else -> error("Cannot convert property '$this' a reference, it has value of type '${v::class.simpleName}'")
        }
    }

    override fun equalTo(other: AsmStructureProperty): Boolean = this == other

    override fun equalToDeep(other: AsmStructureProperty): Boolean = when {
        this.name != other.name -> false
        else -> this.value.equalToDeep(other.value) // a reference is compared by its reference text (AsmReferenceSimple.equalToDeep)
    }

    override fun toString(): String {
        val v = this.value
        return when (v) {
            is AsmStructureSimple -> "$name = :${v.typeName}"
            is AsmList -> {
                val elems = v.elements.joinToString()
                val elemsStr = when {
                    elems.length > TO_STRING_MAX_LEN -> elems.substring(0, TO_STRING_MAX_LEN) + "..."
                    else -> elems
                }
                "$name = [$elemsStr]"
            }

            is AsmPrimitive -> if (isReference) "$name = &${v}" else "$name = ${v}"
            else -> "$name = ${v}"
        }
    }
}

@Deprecated("use kotlin Set")
class AsmSetSimple(
    override val elements: Set<AsmValue>
) : AsmValueAbstract(), AsmSet {
    override val qualifiedTypeName get() = StdLibDefault.List.qualifiedName

    override val isEmpty: Boolean get() = elements.isEmpty()
    override val isNotEmpty: Boolean get() = elements.isNotEmpty()

    override fun asString(indent: Indent): String = when {
        elements.isEmpty() -> "[]"
        1 == elements.size -> "[ ${elements.first().asString(indent)} ]"
        else -> "[\n${this.elements.joinToString(separator = "\n") { "${indent.inc}${it.asString(indent.inc)}" }}\n$indent]"
    }

    override fun equalToDeep(other: AsmValue): Boolean = when {
        other !is AsmSet -> false
        else -> this.elements.equalToDeep(other.elements)
    }

    override fun hashCode(): Int = elements.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is AsmSet -> false
        else -> this.elements == other.elements
    }

    override fun toString(): String = "Set(${elements.joinToString()})"
}

@Deprecated("use kotlin List")
class AsmListSimple(
    override val elements: List<Any>
) : AsmValueAbstract(), AsmList {
    override val qualifiedTypeName get() = StdLibDefault.List.qualifiedName

    override val isEmpty: Boolean get() = elements.isEmpty()
    override val isNotEmpty: Boolean get() = elements.isNotEmpty()

    override fun asString(indent: Indent): String = when {
        elements.isEmpty() -> "[]"
        1 == elements.size -> "[ ${elements[0].asString(indent)} ]"
        else -> "[\n${this.elements.joinToString(separator = "\n") { "${indent.inc}${it.asString(indent.inc)}" }}\n$indent]"
    }

    override fun equalToDeep(other: AsmValue): Boolean = when {
        other !is AsmList -> false
        else -> this.elements.equalToDeep(other.elements)
    }

    override fun hashCode(): Int = elements.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is AsmList -> false
        else -> this.elements == other.elements
    }

    override fun toString(): String = "List(${elements.joinToString()})"
}

@Deprecated("use nak ListSeparated")
class AsmListSeparatedSimple(
    override val elements: ListSeparated<Any, Any, Any>
) : AsmValueAbstract(), AsmListSeparated {
    override val qualifiedTypeName get() = StdLibDefault.ListSeparated.qualifiedName

    override val isEmpty: Boolean get() = elements.isEmpty()
    override val isNotEmpty: Boolean get() = elements.isNotEmpty()

    override fun asString(indent: Indent): String = when {
        elements.isEmpty() -> "[]"
        1 == elements.size -> "[ ${elements[0].asString(indent)} ]"
        else -> "[\n${this.elements.joinToString(separator = "\n") { "${indent.inc}${it.asString(indent.inc)}" }}\n$indent]"
    }

    override fun equalToDeep(other: AsmValue): Boolean = when {
        other !is AsmListSeparated -> false
        else -> this.elements.equalToDeep(other.elements)
    }

    override fun hashCode(): Int = elements.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is AsmListSeparated -> false
        else -> this.elements == other.elements
    }

    override fun toString(): String = elements.toString()
}

@Deprecated("use kotlin lambda")
class AsmLambdaSimple(
    val lambda: (it: Any) -> Any
) : AsmValueAbstract(), AsmLambda {

    override val qualifiedTypeName = StdLibDefault.Lambda.qualifiedTypeName

    override fun invoke(args: Map<String, Any>): Any {
        val it = args["it"]!!
        return this.lambda.invoke(it)
    }

    override fun equalToDeep(other: AsmValue): Boolean = this === other

    override fun asString(indent: Indent): String {
        return "{ <lambda expression> }" //TODO
    }
}
