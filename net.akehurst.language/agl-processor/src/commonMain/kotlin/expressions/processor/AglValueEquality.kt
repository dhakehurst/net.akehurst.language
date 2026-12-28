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
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault

/**
 * The equality of agl values, as the expression '==' (A8, A19, C10a, David 28 Dec 2026), on plain values or [TypedObject]s (or a mix):
 * - \$nothing equals only \$nothing;
 * - an Integer and a Real are equal when they are the same number, compared exactly (not after conversion to Real), so 1 == 1.0 and 0.0 == -0.0;
 * - a Pair by its two components, a tuple field by field (the same field names);
 * - collections element by element, by their kind: List (also ListSeparated) in order, OrderedSet in order, Set as a set, Bag as a multiset,
 *   Map as a set of entries; collections of different kinds are not equal (a List and a ListSeparated are both Lists);
 *   the elements are compared with this equality, whatever their static types;
 * - any other value (Strings, Booleans, enum literals, objects) by its own (Kotlin) equality, as before.
 *   (How data objects compare is not decided yet, it is left as it was.)
 *
 * [hash] is consistent with [equal], so that Set elements and Map keys can use it (1 and 1.0 are the same key), see [AglValueKey].
 */
internal object AglValueEquality {

    /** the plain value of [v]: the value of a TypedObject or an ASM primitive, \$nothing as Unit, Kotlin Int/Short/Byte as Long and Float as Double */
    fun plain(v: Any?): Any = when (v) {
        null -> Unit
        is TypedObject -> plain(v.self)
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

    fun equal(a: Any?, b: Any?): Boolean {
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
            x is Pair<*, *> && y is Pair<*, *> -> equal(x.first, y.first) && equal(x.second, y.second)
            isTuple(x) && isTuple(y) -> tupleEqual(x as AsmStructure, y as AsmStructure)
            x is Map<*, *> && y is Map<*, *> -> x.size == y.size && sameElements(x.entries.map { Pair(it.key, it.value) }, y.entries.map { Pair(it.key, it.value) })
            x is List<*> && y is List<*> -> x.size == y.size && inOrder(x, y)
            x is OrderedSet<*> && y is OrderedSet<*> -> x.size == y.size && inOrder(x, y)
            x is OrderedSet<*> || y is OrderedSet<*> -> false
            x is Set<*> && y is Set<*> -> x.size == y.size && sameElements(x, y)
            x is Bag<*> && y is Bag<*> -> x.size == y.size && sameMultiset(x, y)
            x is Collection<*> || y is Collection<*> || x is Map<*, *> || y is Map<*, *> -> false
            x is Number && y is Number -> false // other numbers are not agl values
            else -> x == y
        }
    }

    fun hash(v: Any?): Int = when (val x = plain(v)) {
        Unit -> 0
        is Long -> x.hashCode()
        is Double -> when {
            isIntegral(x) -> x.toLong().hashCode() // 1.0 hashes as 1, 0.0 and -0.0 as 0
            else -> x.hashCode()
        }

        is Pair<*, *> -> 31 * hash(x.first) + hash(x.second)
        is AsmStructure -> when {
            isTuple(x) -> x.property.values.sumOf { it.name.value.hashCode() xor hash(it.value) }
            else -> x.hashCode()
        }

        is Map<*, *> -> x.entries.sumOf { hash(it.key) xor hash(it.value) }
        is List<*> -> x.fold(1) { acc, e -> 31 * acc + hash(e) }
        is OrderedSet<*> -> x.fold(7) { acc, e -> 31 * acc + hash(e) }
        is Collection<*> -> x.sumOf { hash(it) } // Set, Bag
        else -> x.hashCode()
    }

    /** true if [d] is a whole number in the range of an Integer (64 bits) */
    private fun isIntegral(d: Double): Boolean = d.isFinite() && d == kotlin.math.floor(d) && d >= -9.223372036854775807E18 && d < 9.223372036854775807E18

    /** C10a: an Integer and a Real are equal when they are exactly the same number */
    private fun sameNumber(l: Long, d: Double): Boolean = isIntegral(d) && d.toLong() == l

    private fun isTuple(x: Any): Boolean = x is AsmStructure && x.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName

    private fun tupleEqual(x: AsmStructure, y: AsmStructure): Boolean =
        x.property.size == y.property.size && x.property.all { (n, p) -> y.property[n]?.let { q -> equal(p.value, q.value) } ?: false }

    private fun inOrder(x: Iterable<*>, y: Iterable<*>): Boolean {
        val i1 = x.iterator()
        val i2 = y.iterator()
        while (i1.hasNext() && i2.hasNext()) {
            if (equal(i1.next(), i2.next()).not()) return false
        }
        return i1.hasNext() == i2.hasNext()
    }

    /** the same distinct elements (as sets, the sizes are compared by the caller) */
    private fun sameElements(x: Collection<*>, y: Collection<*>): Boolean {
        val ys = y.mapTo(HashSet()) { AglValueKey(it) }
        return x.all { AglValueKey(it) in ys }
    }

    private fun sameMultiset(x: Collection<*>, y: Collection<*>): Boolean {
        val counts = HashMap<AglValueKey, Int>()
        x.forEach { val k = AglValueKey(it); counts[k] = (counts[k] ?: 0) + 1 }
        y.forEach { e ->
            val k = AglValueKey(e)
            val c = counts[k] ?: return false
            if (1 == c) counts.remove(k) else counts[k] = c - 1
        }
        return counts.isEmpty()
    }
}

/** a value as a key of a Kotlin Set or Map with the agl value equality ([AglValueEquality]), e.g. 1 and 1.0 are the same key */
internal class AglValueKey(val value: Any?) {
    private val _hash by lazy { AglValueEquality.hash(value) }
    override fun hashCode(): Int = _hash
    override fun equals(other: Any?): Boolean = other is AglValueKey && AglValueEquality.equal(this.value, other.value)
    override fun toString(): String = "$value"
}

/** the elements of this, without later elements that equal (by agl value equality) an earlier one; the first one is kept */
internal fun <T> Iterable<T>.aglDistinct(): List<T> {
    val seen = HashSet<AglValueKey>()
    return this.filter { seen.add(AglValueKey(it)) }
}

/** true if this contains an element equal (by agl value equality) to [element] */
internal fun Iterable<*>.aglContains(element: Any?): Boolean = this.any { AglValueEquality.equal(it, element) }

/**
 * the entry of [map] whose key equals [key] by agl value equality (C10a, e.g. the key 1.0 finds the entry for 1), null if there is none.
 * The keys of the map may be plain values or TypedObjects.
 */
internal fun aglMapEntryOrNull(map: Map<*, *>, key: Any?): Map.Entry<*, *>? {
    // fast paths: the key as it is, then its plain value (Kotlin equality implies agl equality)
    if (map.containsKey(key)) return AglMapEntry(key, map[key])
    val plain = AglValueEquality.plain(key)
    if (map.containsKey(plain)) return AglMapEntry(plain, map[plain])
    // Kotlin equality may differ from agl equality only for numbers, collections, Pairs and tuples
    return when (plain) {
        is Long, is Double, is Collection<*>, is Map<*, *>, is Pair<*, *>, is AsmStructure -> map.entries.firstOrNull { AglValueEquality.equal(it.key, key) }
        else -> null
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
