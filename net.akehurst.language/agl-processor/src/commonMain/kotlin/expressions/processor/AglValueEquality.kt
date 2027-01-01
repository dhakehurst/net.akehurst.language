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

package net.akehurst.language.expressions.processor

import net.akehurst.kotlinx.collections.Bag
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.language.asm.api.AsmList
import net.akehurst.language.asm.api.AsmNothing
import net.akehurst.language.asm.api.AsmPrimitive
import net.akehurst.language.asm.api.AsmSet
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.asm.api.AsmEnumLiteral
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutatorCommon
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.reference.asm.IdentityDefinition
import net.akehurst.language.reference.asm.IdentityTuple
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.reference.asm.QualifiedIdentity
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.api.SingletonType
import net.akehurst.language.agl.simple.TupleFieldCoverage
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.processor.TypesSemanticAnalyser
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.time.Instant

/**
 * The one equality of agl values, the expression '==' (Part II, decision B25-E 6b-f, David 28 Dec 2026; A8, A19, C10a),
 * on plain values or [TypedObject]s (or a mix). Objects are compared by their *runtime* type (never the static type after a cast):
 * - \$nothing equals only \$nothing;
 * - an Integer and a Real are equal when they are the same number, compared exactly (not after conversion to Real), so 1 == 1.0 and 0.0 == -0.0;
 * - Strings, Booleans, Timestamps, enum literals and type values by value;
 * - a Pair by its two components, a tuple field by field (the same field names);
 * - collections element by element, by their kind: List (also ListSeparated) in order, OrderedSet in order, Set as a set, Bag as a multiset,
 *   Map as a set of entries; collections of different kinds are not equal (a List and a ListSeparated are both Lists);
 *   the elements are compared with this equality, whatever their static types;
 * - an object of a `value` type: the same definition and all its stored properties equal;
 * - an object of a `data` type that declares or inherits `idn` properties: the same definition and all `idn` values equal;
 *   an `idn` value \$nothing makes the object equal only to itself;
 * - an object of a `singleton` type: the same definition;
 * - a reference (R5): two resolved references when their targets are equal; a failed or unresolved reference only to itself;
 *   a reference and a value that is not a reference are not equal;
 * - any other object (a `data` type without `idn`, an unknown type, an Exception, a lambda): only itself (===), also agl's own objects (R6).
 *   The objects' own Kotlin equals is not used (K3).
 *
 * The runtime type of an object is found by the accessor-mutator of a [TypedObject] operand (or of the TypedObject holding the collection
 * being compared); an object whose type cannot be found (no TypedObject around it) is compared as an object of an unknown type.
 *
 * [hash] is consistent with [equal], so that Set elements and Map keys can use it (1 and 1.0 are the same key), see [AglValueKey].
 */
internal object AglValueEquality {

    /** an enum literal held as its name (e.g. over AsmSimple), known as a literal only by the type of the TypedObject that holds it */
    private data class EnumLiteralKey(val enumType: QualifiedName, val literal: String)

    /** the plain value of [v]: the value of a TypedObject or an ASM primitive, \$nothing as Unit, Kotlin Int/Short/Byte as Long and Float as Double */
    fun plain(v: Any?): Any = when (v) {
        null -> Unit
        is TypedObject -> {
            val self = v.self
            val def = v.type.resolvedDefinitionOrNull
            when {
                self is String && def is EnumType -> EnumLiteralKey(def.qualifiedName, self)
                else -> plain(self)
            }
        }

        is AsmNothing -> Unit
        is AsmPrimitive -> plain(v.value)
        is AsmList -> v.elements
        is AsmSet -> v.elements
        is Int -> v.toLong()
        is Short -> v.toLong()
        is Byte -> v.toLong()
        is Float -> v.toDouble()
        else -> v
    }

    /** the accessor-mutator that knows the types of the objects in [a] or [b], else [outer] */
    private fun ctxOf(a: Any?, b: Any?, outer: ObjectGraphAccessorMutatorCommon?): ObjectGraphAccessorMutatorCommon? =
        (a as? TypedObject)?.accessor ?: (b as? TypedObject)?.accessor ?: outer

    fun equal(a: Any?, b: Any?): Boolean = eq(null, a, b)

    fun hash(v: Any?): Int = hs(null, v)

    private fun eq(outer: ObjectGraphAccessorMutatorCommon?, a: Any?, b: Any?): Boolean {
        val ctx = ctxOf(a, b, outer)
        val x = plain(a)
        val y = plain(b)
        if (x === y) return true
        return when {
            x is Long && y is Long -> x == y
            x is Double && y is Double -> {
                val dx: Double = x
                val dy: Double = y
                dx == dy // IEEE: 0.0 == -0.0
            }

            x is Long && y is Double -> sameNumber(x, y)
            x is Double && y is Long -> sameNumber(y, x)
            x is Pair<*, *> && y is Pair<*, *> -> eq(ctx, x.first, y.first) && eq(ctx, x.second, y.second)
            isTuple(x) && isTuple(y) -> tupleEqual(ctx, x as AsmStructure, y as AsmStructure)
            x is Map<*, *> && y is Map<*, *> -> x.size == y.size && sameElements(ctx, x.entries.map { Pair(it.key, it.value) }, y.entries.map { Pair(it.key, it.value) })
            x is List<*> && y is List<*> -> x.size == y.size && inOrder(ctx, x, y)
            x is OrderedSet<*> && y is OrderedSet<*> -> x.size == y.size && inOrder(ctx, x, y)
            x is OrderedSet<*> || y is OrderedSet<*> -> false
            x is Set<*> && y is Set<*> -> x.size == y.size && sameElements(ctx, x, y)
            x is Bag<*> && y is Bag<*> -> x.size == y.size && sameMultiset(ctx, x, y)
            x is Collection<*> || y is Collection<*> || x is Map<*, *> || y is Map<*, *> -> false
            x is Number && y is Number -> false // other numbers are not agl values
            x is ByteArray && y is ByteArray -> x.contentEquals(y) // Binary by content
            x is Reference<*, *> || y is Reference<*, *> -> referenceEqual(ctx, x, y)
            // parts of an identity (rule 6): compared exactly, see QualifiedIdentity
            x is QualifiedIdentity || y is QualifiedIdentity || x is IdentityTuple || y is IdentityTuple -> x == y
            isPlainValue(x) || isPlainValue(y) -> x == y
            else -> objectEqual(ctx, x, y)
        }
    }

    private fun hs(outer: ObjectGraphAccessorMutatorCommon?, v: Any?): Int {
        val ctx = ctxOf(v, null, outer)
        return when (val x = plain(v)) {
            Unit -> 0
            is Long -> x.hashCode()
            is Double -> when {
                isIntegral(x) -> x.toLong().hashCode() // 1.0 hashes as 1, 0.0 and -0.0 as 0
                else -> x.hashCode()
            }

            is Pair<*, *> -> 31 * hs(ctx, x.first) + hs(ctx, x.second)
            is Map<*, *> -> x.entries.sumOf { hs(ctx, it.key) xor hs(ctx, it.value) }
            is List<*> -> x.fold(1) { acc, e -> 31 * acc + hs(ctx, e) }
            is OrderedSet<*> -> x.fold(7) { acc, e -> 31 * acc + hs(ctx, e) }
            is Collection<*> -> x.sumOf { hs(ctx, it) } // Set, Bag
            is Number -> x.hashCode()
            is ByteArray -> x.contentHashCode()
            is Reference<*, *> -> when (val t = resolvedTarget(x)) {
                null -> identityHashCodeOf(x)
                else -> hs(ctx, t)
            }

            is QualifiedIdentity -> x.hashCode()
            is IdentityTuple -> x.hashCode()
            else -> when {
                isTuple(x) -> (x as AsmStructure).property.values.sumOf { it.name.value.hashCode() xor hs(ctx, fieldAsRead(x, it.name, it.value)) }
                isPlainValue(x) -> x.hashCode()
                else -> objectHash(ctx, x)
            }
        }
    }

    /** a value compared by its own (Kotlin) equality: String, Boolean, Char, Timestamp, enum literal, type value */
    private fun isPlainValue(x: Any): Boolean = when (x) {
        is String, is Boolean, is Char, is Instant, is Enum<*>, is AsmEnumLiteral, is EnumLiteralKey, is TypeInstance, is TypeDefinition -> true
        else -> false
    }

    /** R5: the target of a resolved reference, null if it is not resolved (not yet, or failed) */
    private fun resolvedTarget(r: Reference<*, *>): Any? = when (r.resolution) {
        ResolutionState.RESOLVED -> r.resolved
        else -> null
    }

    private fun referenceEqual(ctx: ObjectGraphAccessorMutatorCommon?, x: Any, y: Any): Boolean = when {
        x is Reference<*, *> && y is Reference<*, *> -> {
            val tx = resolvedTarget(x)
            val ty = resolvedTarget(y)
            when {
                null == tx || null == ty -> false // x === y was checked by the caller
                else -> eq(ctx, tx, ty)
            }
        }

        else -> false
    }

    /** what decides the equality of an object, by its runtime type */
    private sealed class ObjectKind {
        object Same : ObjectKind()
        class Singleton(val def: TypeDefinition) : ObjectKind()
        class Value(val def: TypeDefinition, val props: List<Any?>) : ObjectKind()
        class Keyed(val def: TypeDefinition, val key: List<Any?>) : ObjectKind()

        /** identity design v5.1 rule 4: an object with an identity, compared by runtime type, definition (===) and identity */
        class Identified(val runtimeType: QualifiedName, val definition: IdentityDefinition, val identity: List<Any?>) : ObjectKind()
    }

    private fun kindOf(ctx: ObjectGraphAccessorMutatorCommon?, x: Any): ObjectKind {
        if (x is Throwable || x is Function<*>) return ObjectKind.Same // D3a: an Exception only to itself; lambdas only to themselves
        // identity design v5.1: the identity kept with an AsmStructure, whoever compares it
        when (val kept = (x as? AsmStructureSimple)?.objectIdentity) {
            null -> Unit
            is ObjectIdentity.Known -> return ObjectKind.Identified(x.qualifiedTypeName, kept.definition, kept.identity)
            else -> return ObjectKind.Same
        }
        val og = ctx as? ObjectGraphAccessorMutator ?: return ObjectKind.Same
        val type = og.typeFor(x, StdLibDefault.AnyType)
        val def = type.resolvedDefinitionOrNull ?: return ObjectKind.Same
        return when (def) {
            is SingletonType -> ObjectKind.Singleton(def)
            is ValueType -> {
                val tobj = og.toTypedObject(x, type)
                val props = og.allResolvedPropertyOf(type).filter { it.isStored }.sortedBy { it.name.value }.map { og.getProperty(tobj, it.name.value) }
                ObjectKind.Value(def, props)
            }

            is DataType, is InterfaceType -> when (val id = og.objectIdentityOf(x)) {
                is ObjectIdentity.Known -> ObjectKind.Identified(def.qualifiedName, id.definition, id.identity)
                null -> idnKindOf(og, x, type, def)
                else -> ObjectKind.Same // no identity (yet): only itself
            }

            else -> ObjectKind.Same
        }
    }

    /** an accessor-mutator that does not compute identities: the 'idn' properties, computed now (as before identity design v5.1) */
    private fun idnKindOf(og: ObjectGraphAccessorMutator, x: Any, type: TypeInstance, def: TypeDefinition): ObjectKind {
        return when {
            def !is DataType -> ObjectKind.Same
            else -> {
                val idn = og.allResolvedPropertyOf(type).filter { it.isIdentity }.sortedBy { it.name.value }
                when {
                    idn.isEmpty() -> ObjectKind.Same
                    // DP45b, D7d: a key set at resolution: before its references are resolved the object has no key, it equals only itself
                    // (a key that cannot be read then, e.g. a Kotlin getter that throws, is reported at resolution; '==' never fails)
                    idn.any { it.isDerived } && TypesSemanticAnalyser.keyIsSetAtResolution(type, og.typesDomain) -> {
                        val tobj = og.toTypedObject(x, type)
                        val key = when {
                            TupleFieldCoverage.unresolvedReferencesOf(og, tobj, type).isNotEmpty() -> null
                            else -> {
                                // read quietly: a failure was reported at resolution (REF-053)
                                val quiet = IssueHolder(LanguageProcessorPhase.ALL)
                                val qog = og.withIssues(quiet)
                                runCatching { idn.map { qog.getProperty(tobj, it.name.value) } }.getOrNull()?.takeIf { quiet.errors.isEmpty() }
                            }
                        }
                        when {
                            null == key || key.any { Unit == plain(it) } -> ObjectKind.Same
                            else -> ObjectKind.Keyed(def, key)
                        }
                    }

                    else -> {
                        val tobj = og.toTypedObject(x, type)
                        val key = idn.map { og.getProperty(tobj, it.name.value) }
                        when {
                            key.any { Unit == plain(it) } -> ObjectKind.Same // an idn value \$nothing: the object equals only itself
                            else -> ObjectKind.Keyed(def, key)
                        }
                    }
                }
            }
        }
    }

    private fun objectEqual(ctx: ObjectGraphAccessorMutatorCommon?, x: Any, y: Any): Boolean {
        val kx = kindOf(ctx, x)
        val ky = kindOf(ctx, y)
        return when {
            kx is ObjectKind.Singleton && ky is ObjectKind.Singleton -> kx.def.qualifiedName == ky.def.qualifiedName
            kx is ObjectKind.Value && ky is ObjectKind.Value -> kx.def.qualifiedName == ky.def.qualifiedName && kx.props.size == ky.props.size &&
                    kx.props.indices.all { eq(ctx, kx.props[it], ky.props[it]) }

            kx is ObjectKind.Identified && ky is ObjectKind.Identified -> kx.runtimeType == ky.runtimeType && kx.definition.sameAs(ky.definition) &&
                    eq(ctx, kx.identity, ky.identity)

            kx is ObjectKind.Keyed && ky is ObjectKind.Keyed -> kx.def.qualifiedName == ky.def.qualifiedName && kx.key.size == ky.key.size &&
                    kx.key.indices.all { eq(ctx, kx.key[it], ky.key[it]) }

            else -> false // x === y was checked by the caller
        }
    }

    private fun objectHash(ctx: ObjectGraphAccessorMutatorCommon?, x: Any): Int = when (val k = kindOf(ctx, x)) {
        is ObjectKind.Singleton -> k.def.qualifiedName.hashCode()
        is ObjectKind.Value -> k.props.fold(k.def.qualifiedName.hashCode()) { acc, p -> 31 * acc + hs(ctx, p) }
        is ObjectKind.Identified -> 31 * k.runtimeType.hashCode() + hs(ctx, k.identity)
        is ObjectKind.Keyed -> k.key.fold(k.def.qualifiedName.hashCode()) { acc, p -> 31 * acc + hs(ctx, p) }
        ObjectKind.Same -> identityHashCodeOf(x)
    }

    /** true if [d] is a whole number in the range of an Integer (64 bits) */
    private fun isIntegral(d: Double): Boolean = d.isFinite() && d == kotlin.math.floor(d) && d >= -9.223372036854775807E18 && d < 9.223372036854775807E18

    /** C10a: an Integer and a Real are equal when they are exactly the same number */
    private fun sameNumber(l: Long, d: Double): Boolean = isIntegral(d) && d.toLong() == l

    private fun isTuple(x: Any): Boolean = x is AsmStructure && x.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName

    private fun tupleEqual(ctx: ObjectGraphAccessorMutatorCommon?, x: AsmStructure, y: AsmStructure): Boolean =
        x.property.size == y.property.size && x.property.all { (n, p) -> y.property[n]?.let { q -> eq(ctx, fieldAsRead(x, n, p.value), fieldAsRead(y, n, q.value)) } ?: false }

    /**
     * DP34a: a field marked 'ref' compares as it reads: a resolved reference as its target, an unresolved one as the reference itself,
     * a collection element by element. So a marked field can equal an unmarked one holding the same object.
     */
    private fun fieldAsRead(t: AsmStructure, n: PropertyValueName, v: Any?): Any? = when {
        n in ((t as? AsmStructureSimple)?.markedFields ?: emptySet()) -> asRead(v)
        else -> v
    }

    private fun asRead(v: Any?): Any? = when (v) {
        is Reference<*, *> -> resolvedTarget(v) ?: v
        is AsmList -> v.elements.map { asRead(it) }
        is AsmSet -> v.elements.mapTo(LinkedHashSet()) { asRead(it) }
        is Set<*> -> v.mapTo(LinkedHashSet()) { asRead(it) }
        is List<*> -> v.map { asRead(it) }
        else -> v
    }

    private fun inOrder(ctx: ObjectGraphAccessorMutatorCommon?, x: Iterable<*>, y: Iterable<*>): Boolean {
        val i1 = x.iterator()
        val i2 = y.iterator()
        while (i1.hasNext() && i2.hasNext()) {
            if (eq(ctx, i1.next(), i2.next()).not()) return false
        }
        return i1.hasNext() == i2.hasNext()
    }

    /** the same distinct elements (as sets, the sizes are compared by the caller) */
    private fun sameElements(ctx: ObjectGraphAccessorMutatorCommon?, x: Collection<*>, y: Collection<*>): Boolean {
        val ys = y.mapTo(HashSet()) { AglValueKey(it, ctx) }
        return x.all { AglValueKey(it, ctx) in ys }
    }

    private fun sameMultiset(ctx: ObjectGraphAccessorMutatorCommon?, x: Collection<*>, y: Collection<*>): Boolean {
        val counts = HashMap<AglValueKey, Int>()
        x.forEach { val k = AglValueKey(it, ctx); counts[k] = (counts[k] ?: 0) + 1 }
        y.forEach { e ->
            val k = AglValueKey(e, ctx)
            val c = counts[k] ?: return false
            if (1 == c) counts.remove(k) else counts[k] = c - 1
        }
        return counts.isEmpty()
    }

    internal fun equalIn(ctx: ObjectGraphAccessorMutatorCommon?, a: Any?, b: Any?): Boolean = eq(ctx, a, b)

    /**
     * identity design v5.1 rule 5 (Part I 'No silent loss'): two values that are '==' *clash* when they differ at some object position: comparing them
     * with objects taken by sameness, not by identity, they differ (two different '==' objects, or tuples, Pairs or collections that hold such objects
     * at the same position; a resolved reference counts as its target). Values '==' without a clash (1 and 1.0, two value objects with equal content) do not.
     * [a] and [b] must be '=='.
     */
    internal fun clashIn(ctx: ObjectGraphAccessorMutatorCommon?, a: Any?, b: Any?): Boolean = cl(ctx, a, b)

    private fun cl(outer: ObjectGraphAccessorMutatorCommon?, a: Any?, b: Any?): Boolean {
        val ctx = ctxOf(a, b, outer)
        var x: Any = plain(a)
        var y: Any = plain(b)
        if (x is Reference<*, *>) x = resolvedTarget(x) ?: x
        if (y is Reference<*, *>) y = resolvedTarget(y) ?: y
        if (x === y) return false
        return when {
            x is Pair<*, *> && y is Pair<*, *> -> cl(ctx, x.first, y.first) || cl(ctx, x.second, y.second)
            isTuple(x) && isTuple(y) -> (x as AsmStructure).property.any { (n, p) ->
                (y as AsmStructure).property[n]?.let { q -> cl(ctx, fieldAsRead(x, n, p.value), fieldAsRead(y, n, q.value)) } ?: false
            }

            x is List<*> && y is List<*> -> x.indices.any { i -> i < y.size && cl(ctx, x[i], y[i]) }
            x is OrderedSet<*> && y is OrderedSet<*> -> x.toList().let { xl -> y.toList().let { yl -> xl.indices.any { i -> i < yl.size && cl(ctx, xl[i], yl[i]) } } }
            x is Map<*, *> && y is Map<*, *> -> x.entries.any { ex ->
                y.entries.firstOrNull { eq(ctx, ex.key, it.key) }?.let { ey -> cl(ctx, ex.key, ey.key) || cl(ctx, ex.value, ey.value) } ?: false
            }

            x is Collection<*> && y is Collection<*> -> x.any { ex -> y.firstOrNull { eq(ctx, ex, it) }?.let { ey -> cl(ctx, ex, ey) } ?: false }
            x is Reference<*, *> || y is Reference<*, *> -> false // an unresolved reference equals only itself
            x is QualifiedIdentity || y is QualifiedIdentity || x is IdentityTuple || y is IdentityTuple -> false
            x is Number || x is ByteArray || isPlainValue(x) -> false
            else -> when (kindOf(ctx, x)) {
                // two different objects that are '==' by their identity (or 'idn' key)
                is ObjectKind.Identified, is ObjectKind.Keyed -> true
                else -> false // a value object holds only values; a singleton is one object
            }
        }
    }
    internal fun hashIn(ctx: ObjectGraphAccessorMutatorCommon?, v: Any?): Int = hs(ctx, v)
}

/** a value as a key of a Kotlin Set or Map with the agl value equality ([AglValueEquality]), e.g. 1 and 1.0 are the same key */
internal class AglValueKey(val value: Any?, private val ctx: ObjectGraphAccessorMutatorCommon? = null) {
    private val _hash by lazy { AglValueEquality.hashIn(ctx, value) }
    override fun hashCode(): Int = _hash
    override fun equals(other: Any?): Boolean = other is AglValueKey && AglValueEquality.equalIn(this.ctx ?: other.ctx, this.value, other.value)
    override fun toString(): String = "$value"
}

/**
 * identity design v5.1 rule 5: building a Set, OrderedSet, Map key set, groupBy or distinct met two values that are '==' but clash
 * (see [AglValueEquality.clashIn]); agl would have to drop one, so it is an ERROR (EXP-161)
 */
internal class AglValueClashException(message: String) : RuntimeException(message)

/**
 * the elements of this, without later elements that equal (by agl value equality) an earlier one; the first one is kept.
 * Two elements that are equal but clash (rule 5: two different '==' objects) throw [AglValueClashException].
 */
internal fun <T> Iterable<T>.aglDistinct(): List<T> = aglDistinctIn(null)

/** as [aglDistinct], with the runtime types of the objects known to [ctx] */
internal fun <T> Iterable<T>.aglDistinctIn(ctx: ObjectGraphAccessorMutatorCommon?): List<T> {
    val seen = HashMap<AglValueKey, T>()
    return this.filter { e ->
        val k = AglValueKey(e, ctx)
        val first = seen[k]
        when {
            null == first && seen.containsKey(k).not() -> {
                seen[k] = e
                true
            }

            else -> {
                if (AglValueEquality.clashIn(ctx, first, e)) throw AglValueClashException(
                    "Two different objects that are '==' ($first and $e) would be merged into one element or key"
                )
                false
            }
        }
    }
}

/** true if this contains an element equal (by agl value equality) to [element] */
internal fun Iterable<*>.aglContains(element: Any?): Boolean = this.any { AglValueEquality.equal(it, element) }

/**
 * the entry of [map] whose key equals [key] by agl value equality (C10a, e.g. the key 1.0 finds the entry for 1), null if there is none.
 * The keys of the map may be plain values or TypedObjects.
 */
internal fun aglMapEntryOrNull(map: Map<*, *>, key: Any?): Map.Entry<*, *>? {
    val plain = AglValueEquality.plain(key)
    return when (plain) {
        // fast paths for values whose Kotlin equality is the agl equality: the key as it is, then its plain value
        is String, is Boolean, is Char -> when {
            map.containsKey(key) -> AglMapEntry(key, map[key])
            map.containsKey(plain) -> AglMapEntry(plain, map[plain])
            else -> null
        }
        // otherwise (numbers, collections, Pairs, tuples, objects, references) Kotlin equality may differ from agl equality
        else -> map.entries.firstOrNull { AglValueEquality.equal(it.key, key) }?.let { AglMapEntry(it.key, it.value) }
    }
}

private class AglMapEntry(override val key: Any?, override val value: Any?) : Map.Entry<Any?, Any?>

/**
 * C9a (David 28 Dec 2026): exact Integer (64-bit) arithmetic; null when the result is outside the range of an Integer.
 * (Kotlin common code has no Math.addExact etc., which are JVM only.)
 */
internal object AglIntegerArithmetic {
    fun add(a: Long, b: Long): Long? {
        val r = a + b
        return if (((a xor r) and (b xor r)) < 0L) null else r
    }

    fun subtract(a: Long, b: Long): Long? {
        val r = a - b
        return if (((a xor b) and (a xor r)) < 0L) null else r
    }

    fun multiply(a: Long, b: Long): Long? {
        if (0L == a || 0L == b) return 0L
        if ((-1L == a && Long.MIN_VALUE == b) || (-1L == b && Long.MIN_VALUE == a)) return null
        val r = a * b
        return if (r / b != a) null else r
    }

    fun negate(a: Long): Long? = if (Long.MIN_VALUE == a) null else -a

    /** integer division ([b] is not 0): only Long.MIN_VALUE / -1 is out of range */
    fun divide(a: Long, b: Long): Long? = if (Long.MIN_VALUE == a && -1L == b) null else a / b
}
