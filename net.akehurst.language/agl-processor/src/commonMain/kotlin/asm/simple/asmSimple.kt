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

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.kotlinx.utils.referenceEquals
import net.akehurst.kotlinx.utils.referenceHashCode
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.asm.simple.AnyExt.asStringIn
import net.akehurst.language.asm.simple.AnyExt.callAsString
import net.akehurst.language.asm.simple.AnyExt.listSeparatedAsString
import net.akehurst.language.asm.simple.AnyExt.equalToDeep
import net.akehurst.language.base.api.Formatable
import net.akehurst.language.base.api.Import
import net.akehurst.kotlinx.collections.Bag
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.kotlinx.collections.toOrderedSet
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

    override fun asString(indent: Indent, imports: List<Import>): String = this.root.joinToString(separator = "\n") {
        it.asString(indent, imports)
    }

}

abstract class AsmValueAbstract() : AsmValue {
    override val typeName get() = qualifiedTypeName.last

    final override fun equalTo(other: AsmValue): Boolean = this == other
}

@Deprecated("Use Unit instead")
object AsmNothingSimple : AsmValueAbstract(), AsmNothing {
    override val qualifiedTypeName: QualifiedName get() = StdLibDefault.NothingType.qualifiedTypeName
    override fun asString(indent: Indent, imports: List<Import>): String = $$"$nothing"
    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = other is AsmNothing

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

    override fun asString(indent: Indent, imports: List<Import>): String = value.asString(indent, imports)

    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = when {
        other !is AsmAny -> false
        else -> this.value.equalToDeep(other.value, onDemand)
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

    override fun asString(indent: Indent, imports: List<Import>): String = value.asString(indent, imports)
    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = when {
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
    // value notation (VN1, VN10): written as in an expression, the enum type then the literal, e.g. test.model.Kind.ELEMENT
    override fun asString(indent: Indent, imports: List<Import>): String = "${qualifiedTypeName.asStringIn(imports)}.$literal"
    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = this == other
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
    /**
     * The value written in the agl value notation (VN1-VN10, David 2026-12-13/14): the text is an expression that gives an equal value, e.g.
     * 'a', 1, true, $nothing, List(..), Set(..), OrderedSet(..), Bag(..), ListSeparated(a, s, b), List(a, b).separatedBy(s),
     * Map(Pair(k, v), ..), Pair(a, b), tuple { a := 1 }, T() { p := v }, &{ 'scope:A/b' : T }.
     * A value with no or one element is written on one line, otherwise one element per line (VN8).
     * A type name is written simple if its namespace is std or one of [imports], otherwise qualified (VN10).
     */
    fun Any.asString(indent: Indent = Indent(), imports: List<Import> = emptyList()): String = when (this) {
        is Unit -> AsmNothingSimple.asString(indent, imports)
        is String -> stringLiteral(this)
        is AsmValue -> this.asString(indent, imports)
        is TypedObject -> this.self.asString(indent, imports)
        is Formatable -> this.asString(indent, imports)
        is Pair<*, *> -> "Pair(${(first ?: Unit).asString(indent, imports)}, ${(second ?: Unit).asString(indent, imports)})"
        // DP49: the readings of an ambiguous choice
        is net.akehurst.language.types.asm.Ambiguity<*> -> "Ambiguity(alternative := ${callAsString("List", this.alternative, indent, imports)}) { }"
        is ListSeparated<*, *, *> -> listSeparatedAsString(this, indent, imports)
        is OrderedSet<*> -> callAsString("OrderedSet", this.toList(), indent, imports)
        is Set<*> -> callAsString("Set", this.toList(), indent, imports)
        is Bag<*> -> callAsString("Bag", this.toList(), indent, imports)
        is Collection<*> -> callAsString("List", this.toList(), indent, imports)
        // the values are contained (shown in full, as list elements are)
        is Map<*, *> -> callAsString("Map", this.entries.map { (k, v) -> Pair(k, v) }, indent, imports)
        else -> this.toString()
    }

    /** a String literal, with the escapes \' and \\ (the expression STRING literal) */
    fun stringLiteral(value: String): String = "'${value.replace("\\", "\\\\").replace("'", "\\'")}'"

    /** VN10: the type name, simple if its namespace is std or one of [imports], otherwise qualified */
    fun QualifiedName.asStringIn(imports: List<Import>): String = when {
        this.isQualified.not() -> this.value
        StdLibDefault.qualifiedName.value == this.front.value -> this.last.value
        imports.any { it.value == this.front.value } -> this.last.value
        else -> this.value
    }

    /** VN2/VN8: a std construction function call, e.g. List(a, b); no or one argument on one line, otherwise one argument per line */
    fun callAsString(name: String, args: List<Any?>, indent: Indent, imports: List<Import>): String = when {
        args.isEmpty() -> "$name()"
        1 == args.size -> "$name(${(args[0] ?: Unit).asString(indent, imports)})"
        else -> {
            val ni = indent.inc
            "$name(\n${args.joinToString(separator = ",\n") { "$ni${(it ?: Unit).asString(ni, imports)}" }}\n$indent)"
        }
    }

    /** VN7: List(a, b, c).separatedBy(s) if every separator is the same, otherwise items and separators alternating: ListSeparated(a, s1, b, s2, c) */
    fun listSeparatedAsString(value: ListSeparated<*, *, *>, indent: Indent, imports: List<Import>): String {
        val separators = value.separators
        return when {
            separators.isNotEmpty() && separators.all { it == separators[0] } ->
                "${callAsString("List", value.items, indent, imports)}.separatedBy(${(separators[0] ?: Unit).asString(indent, imports)})"

            else -> callAsString("ListSeparated", value.elements, indent, imports)
        }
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
    fun Any?.equalToDeep(other: Any?, onDemand: ResolveOnDemand? = null): Boolean {
        val t = this.unwrappedForDeep()
        val o = other.unwrappedForDeep()
        return when {
            t is AsmValue && o is AsmValue -> t.equalToDeep(o, onDemand)
            t is AsmValue || o is AsmValue -> false
            t is ListSeparated<*, *, *> && o is ListSeparated<*, *, *> -> t.elements.size == o.elements.size && t.elements.indices.all { t.elements[it].equalToDeep(o.elements[it], onDemand) }
            t is ListSeparated<*, *, *> || o is ListSeparated<*, *, *> -> false
            t is List<*> && o is List<*> -> t.size == o.size && t.indices.all { t[it].equalToDeep(o[it], onDemand) }
            t is Set<*> && o is Set<*> -> t.size == o.size && t.all { tEl -> o.any { oEl -> tEl.equalToDeep(oEl, onDemand) } }
            t is Map<*, *> && o is Map<*, *> -> t.keys == o.keys && t.all { (k, v) -> v.equalToDeep(o[k], onDemand) }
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

/**
 * RQ10: the primary constructor takes the key, a [ReferenceKey], as the AglAsm komposite declares it,
 * so that a deserialiser can construct a reference from the properties that were written (reference, value, written).
 */
class AsmReferenceSimple(
    private var _reference: ReferenceKey,
    value: AsmStructure?,
    private var _written: Any = _reference.part
) : AsmValueAbstract(), AsmReference {

    /**
     * EP58, I5: the reference text is computed from the referred structure (see [toStructure]), by this function; null if the text is the given one.
     * The function gives null when the structure has no such path (yet), the text is then empty.
     * Not a constructor parameter (David 16 Dec 2026): it is behaviour, not data, so it is not serialised (AglAsm komposite);
     * a deserialised reference keeps the text it had when serialised.
     */
    var pathOfTarget: ((AsmStructure) -> List<String>?)? = null
        private set

    /** I12: for a reference whose text is computed from its target, its locator: the kind and the path of the target (always absolute); see [pathOfTarget] */
    var locatorOfTarget: ((AsmStructure) -> ReferenceLocator?)? = null
        private set

    /** a locator given explicitly (read back from the value notation), null if it is the one of the written name or of the target */
    private var _locator: ReferenceLocator? = null

    /**
     * the type T of the referred element as written in the value notation '&{ 'scope:a/b' : T }', printed while the reference is unresolved;
     * null if not known
     */
    var targetTypeName: QualifiedName? = null

    companion object {
        /**
         * I5 (David 15 Dec 2026): the text of a generated reference to an element found by its names, its absolute scope path
         * (where it is found by name), or its identity if it has no scope path
         */
        val SCOPE_PATH: (AsmStructure) -> List<String>? = { it.semanticScopePath ?: it.semanticQualifiedPath }

        /**
         * EP58: a reference to [target] made where [target] is known but has no semantic path yet (e.g. a back reference set by a transform):
         * resolved from the start; its text is computed from [target] by [pathOfTarget] (I5: the identifier of the reference property's kind,
         * by default the scope path), empty until [target] has one
         */
        fun toStructure(
            target: AsmStructure,
            pathOfTarget: (AsmStructure) -> List<String>? = SCOPE_PATH,
            locatorOfTarget: (AsmStructure) -> ReferenceLocator? = SCOPE_LOCATOR
        ): AsmReferenceSimple = AsmReferenceSimple(ReferenceKey(emptyList()), target, emptyList<String>()).also {
            it.pathOfTarget = pathOfTarget
            it.locatorOfTarget = locatorOfTarget
            // DP32.2a (David 29 Dec 2026): a reference made from an object records the object's own runtime type (a union has no order)
            it.targetTypeName = target.qualifiedTypeName
        }

        /** I12: the locator of a generated reference by names, the absolute scope path of the target (without a 'global-prefix', the '/' says it) */
        val SCOPE_LOCATOR: (AsmStructure) -> ReferenceLocator? = { t -> SCOPE_PATH(t)?.let { ReferenceLocator(ReferenceLocator.Kind.SCOPE, true, it) } }

        /** I12, N2: a reference read back from the value notation ('Reference<T>() { locator := 'scope:/a/b' }'), not resolved */
        fun fromLocator(locator: ReferenceLocator): AsmReferenceSimple = AsmReferenceSimple(ReferenceKey(locator.path), null, locator.path).also { it._locator = locator }
    }

    /** I12, N2: sets the locator (and the reference parts, its path), e.g. from 'Reference<T>() { locator := 'scope:/a/b' }' */
    fun setLocator(locator: ReferenceLocator) {
        check(null == pathOfTarget) { "The locator of a reference computed from its target cannot be set" }
        _locator = locator
        _reference = ReferenceKey(locator.path)
        _written = locator.path
    }

    override val locator: ReferenceLocator
        get() = _locator
            ?: locatorOfTarget?.let { f -> resolved?.let(f) }
            ?: ReferenceLocator(ReferenceLocator.Kind.SCOPE, null != pathOfTarget, reference.part)

    /** EP58: the reference text is computed from the referred structure (see [toStructure]) */
    val pathFromValue: Boolean get() = null != pathOfTarget

    override val reference: ReferenceKey
        get() = ReferenceKey(when (val f = pathOfTarget) {
            null -> _reference.part
            else -> resolved?.let(f) ?: emptyList()
        })

    override val written: Any get() = if (pathFromValue) reference.part else _written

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
    constructor(reference: String, value: AsmStructure?) : this(ReferenceKey(listOf(reference)), value, reference)

    override val qualifiedTypeName: QualifiedName
        get() = when (value) {
            null -> StdLibDefault.NothingType.qualifiedTypeName
            else -> value!!.qualifiedTypeName
        }

    override fun resolveAs(value: AsmStructure?) {
        this.resolved = value
    }

    /**
     * David 16 Dec 2026: the reference value notation '&{ 'scope:a/b' : T }' (replaces VN5/N2 'Reference<T>() { locator := 'scope:a/b' }'),
     * T is the type of the referred structure; std Any if unresolved
     */
    override fun asString(indent: Indent, imports: List<Import>): String {
        val t = (resolved?.qualifiedTypeName ?: targetTypeName ?: StdLibDefault.AnyType.qualifiedTypeName).asStringIn(imports)
        return "&{ ${AnyExt.stringLiteral(locator.asString())} : $t }"
    }

    /**
     * Two references are deeply equal (as two models are compared, e.g. expected and actual; point 6, David 15 Dec 2026):
     * never if either failed to resolve; if both are resolved, when their targets have the same semantic identity
     * (the same target, or equal [AsmStructure.semanticQualifiedPath]; by locator if neither target has one);
     * if neither has been resolved yet, by locator (kind and text).
     * One resolved and one not (mixed): the unresolved one is resolved on demand: an absolute locator against the other's target
     * ('scope:/..' its scope path, 'global:/..' its identity), a relative one by [onDemand] if given; otherwise not equal.
     * The referred structures are not compared deeply.
     */
    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = when {
        other !is AsmReference -> false
        ResolutionState.FAILED == this.resolution || ResolutionState.FAILED == other.resolution -> false
        ResolutionState.RESOLVED == this.resolution && ResolutionState.RESOLVED == other.resolution -> sameTarget(this.resolved!!, other.resolved!!, other)
        ResolutionState.NOT_ATTEMPTED == this.resolution && ResolutionState.NOT_ATTEMPTED == other.resolution -> other.locator == this.locator
        ResolutionState.RESOLVED == this.resolution -> resolvesTo(other, this.resolved!!, onDemand)
        else -> resolvesTo(this, other.resolved!!, onDemand)
    }

    private fun sameTarget(t1: AsmStructure, t2: AsmStructure, other: AsmReference): Boolean {
        val p1 = t1.semanticQualifiedPath
        val p2 = t2.semanticQualifiedPath
        return when {
            t1 === t2 -> true
            null == p1 && null == p2 -> other.locator == this.locator
            else -> p1 == p2
        }
    }

    /** true if the unresolved [ref] refers to [target] (point 6, mixed case) */
    private fun resolvesTo(ref: AsmReference, target: AsmStructure, onDemand: ResolveOnDemand?): Boolean {
        val loc = ref.locator
        return when {
            loc.isAbsolute && ReferenceLocator.Kind.GLOBAL == loc.kind -> loc.path == target.semanticQualifiedPath
            loc.isAbsolute -> loc.path == (target.semanticScopePath ?: target.semanticQualifiedPath)
            null == onDemand -> false
            else -> onDemand.invoke(ref)?.let { t -> t === target || (null != t.semanticQualifiedPath && t.semanticQualifiedPath == target.semanticQualifiedPath) } ?: false
        }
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

    /** the owned places that have held this object ((owner, property or end name)), so that 'owned at most once' can be tested by any accessor-mutator */
    internal var ownerPlaces: List<Pair<Any, String>> = emptyList()

    /** the step that built this object (0: built outside any step), and whether an end of step found it in a domain (Part I, places that count) */
    internal var builtInStep: Long = 0
    internal var inDomain: Boolean = false

    /** see AsmStructure.identity. If none was given, one is generated when it is first used. */
    override val identity: Any
        get() {
            val id = _identity ?: AsmStructureGeneratedIdentity().also { _identity = it }
            _identityUsed = true
            return id
        }

    override var typeArguments: List<net.akehurst.language.types.api.TypeInstance> = emptyList()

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

    /**
     * identity design v5.1 rules 2, 3 (Part I 'Keys'): the identity kept with this structure, computed once when it is built (for grammar-made
     * types at the start of semantic analysis) and again only at the end of a step (rule 10 (ii)); null while it has not been computed
     */
    var objectIdentity: net.akehurst.language.reference.asm.ObjectIdentity? = null

    override val property: Map<PropertyValueName, AsmStructureProperty> = _properties

    /**
     * DP33a, D9a (David 29 Dec 2026): for a tuple, the fields marked 'ref', which hold a reference (or a collection of them) and are followed
     * when read; a tuple value keeps its marks. Empty for other structures.
     */
    var markedFields: Set<PropertyValueName> = emptySet()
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

    /** the property [name] is no longer set (Part I, moving out of a temporary: a single place is left unset); reading it is then as for a property never set */
    fun unsetProperty(name: PropertyValueName) {
        _properties.remove(name)
    }

    fun addAllProperty(value: List<AsmStructureProperty>) {
        value.forEach { this._properties[it.name] = it }
    }

    /** VN4: the state of the structure, every property in the block, e.g. T() { p := v }; a tuple as tuple { a := v } */
    override fun asString(indent: Indent, imports: List<Import>): String {
        val head = when (qualifiedTypeName) {
            StdLibDefault.TupleType.qualifiedName -> "tuple"
            else -> "${qualifiedTypeName.asStringIn(imports)}()"
        }
        val props = this.property.values.toList()
        // a property holding a reference (or references) is set by '&p := ...' (David 2026-12-18)
        fun lhs(p: AsmStructureProperty): String = when {
            p.value is AsmReference -> "&${p.name}"
            (p.value as? AsmList)?.elements?.let { it.isNotEmpty() && it.all { e -> e is AsmReference } } == true -> "&${p.name}"
            else -> "${p.name}"
        }
        return when {
            props.isEmpty() -> "$head { }"
            1 == props.size -> "$head { ${lhs(props[0])} := ${props[0].value.asString(indent, imports)} }"
            else -> {
                val ni = indent.inc
                val propsStr = props.joinToString(separator = "\n") { "$ni${lhs(it)} := ${it.value.asString(ni, imports)}" }
                "$head {\n$propsStr\n$indent}"
            }
        }
    }

    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = when {
        this === other -> true
        other !is AsmStructure -> false
        this.qualifiedTypeName != other.qualifiedTypeName -> false
        this.property.keys != other.property.keys -> false
        else -> this.property.all { (k, v) -> v.equalToDeep(other.property[k]!!, onDemand) }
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
                val ref = AsmReferenceSimple(ReferenceKey(v as List<String>), referredValue, v)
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
                val ref = AsmReferenceSimple(ReferenceKey(parts), referredValue, parts)
                this.value = ref
            }

            else -> error("Cannot convert property '$this' a reference, it has value of type '${v::class.simpleName}'")
        }
    }

    override fun convertElementToReferenceTo(index: Int, referredValue: AsmStructure?) {
        val v = this.value
        val elements: List<Any?> = when (v) {
            is Collection<*> -> v.toList()
            is AsmList -> v.elements
            else -> error("Cannot convert an element of property '$this' to a reference, its value is not a collection")
        }
        if (index !in elements.indices) error("Cannot convert element $index of property '$this' to a reference, it has ${elements.size} elements")
        val e = elements[index]
        val ref: AsmReference = when {
            e is AsmReference -> e.also { it.resolveAs(referredValue) }
            e is String -> AsmReferenceSimple(e, referredValue)
            e is List<*> && e.all { it is String } -> {
                @Suppress("UNCHECKED_CAST")
                AsmReferenceSimple(ReferenceKey(e as List<String>), referredValue, e)
            }
            e is AsmPrimitive && e.value is String -> AsmReferenceSimple(e.value as String, referredValue)
            e is AsmList && e.elements.all { (it is AsmPrimitive) && it.isStdString } -> {
                val parts = e.elements.map { (it as AsmPrimitive).value as String }
                AsmReferenceSimple(ReferenceKey(parts), referredValue, parts)
            }
            else -> error("Cannot convert element $index of property '$this' to a reference, it has value of type '${e?.let { it::class.simpleName }}'")
        }
        if (e === ref) return
        val newElements = elements.toMutableList().also { it[index] = ref }
        // the collection keeps its kind
        this.value = when (v) {
            is OrderedSet<*> -> newElements.toOrderedSet()
            is Set<*> -> newElements.toCollection(LinkedHashSet())
            is AsmList -> AsmListSimple(newElements.map { it!! })
            else -> newElements
        }
    }

    override fun equalTo(other: AsmStructureProperty): Boolean = this == other

    override fun equalToDeep(other: AsmStructureProperty, onDemand: ResolveOnDemand?): Boolean = when {
        this.name != other.name -> false
        else -> this.value.equalToDeep(other.value, onDemand) // a reference is compared by its reference text (AsmReferenceSimple.equalToDeep)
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

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("Set", elements.toList(), indent, imports)

    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = when {
        other !is AsmSet -> false
        else -> this.elements.equalToDeep(other.elements, onDemand)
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

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("List", elements, indent, imports)

    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = when {
        other !is AsmList -> false
        else -> this.elements.equalToDeep(other.elements, onDemand)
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

    override fun asString(indent: Indent, imports: List<Import>): String = listSeparatedAsString(elements, indent, imports)

    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = when {
        other !is AsmListSeparated -> false
        else -> this.elements.equalToDeep(other.elements, onDemand)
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

    override fun equalToDeep(other: AsmValue, onDemand: ResolveOnDemand?): Boolean = this === other

    override fun asString(indent: Indent, imports: List<Import>): String {
        return "{ <lambda expression> }" //TODO
    }
}
