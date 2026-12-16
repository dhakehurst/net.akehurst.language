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

/**
 * a hash code of [obj] for identity maps: the identity hash code where the platform has one,
 * else the object's own hash code (which must then not change while the object is a key)
 */
internal expect fun identityHashCodeOf(obj: Any): Int

/** a key that is equal only to a key of the same object (===) */
internal class IdentityKey<K : Any>(val obj: K) {
    private val hash = identityHashCodeOf(obj)
    override fun equals(other: Any?): Boolean = other is IdentityKey<*> && other.obj === obj
    override fun hashCode(): Int = hash
    override fun toString(): String = "IdentityKey($obj)"
}

/**
 * a map whose keys are compared by identity (===), not by equals:
 * semantic analysis keeps data about objects that may define their own equality (e.g. Kotlin objects equal by an id, or references equal by their key)
 */
internal class IdentityMap<K : Any, V> {
    private val map = LinkedHashMap<IdentityKey<K>, V>()

    val size: Int get() = map.size
    val keys: List<K> get() = map.keys.map { it.obj }
    val values: Collection<V> get() = map.values
    val entries: List<Pair<K, V>> get() = map.entries.map { Pair(it.key.obj, it.value) }

    operator fun get(key: K): V? = map[IdentityKey(key)]
    operator fun set(key: K, value: V) {
        map[IdentityKey(key)] = value
    }

    fun containsKey(key: K): Boolean = map.containsKey(IdentityKey(key))
    fun remove(key: K): V? = map.remove(IdentityKey(key))
    fun clear() = map.clear()
    fun getOrPut(key: K, defaultValue: () -> V): V {
        val k = IdentityKey(key)
        return when {
            map.containsKey(k) -> @Suppress("UNCHECKED_CAST") (map[k] as V)
            else -> defaultValue().also { map[k] = it }
        }
    }
}

/** a set whose elements are compared by identity (===), not by equals */
internal class IdentitySet<E : Any> {
    private val set = LinkedHashSet<IdentityKey<E>>()

    val size: Int get() = set.size
    fun contains(element: E): Boolean = set.contains(IdentityKey(element))

    /** true if [element] was not in the set */
    fun add(element: E): Boolean = set.add(IdentityKey(element))
    fun remove(element: E): Boolean = set.remove(IdentityKey(element))
    fun clear() = set.clear()
}
