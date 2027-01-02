/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.reference.asm

import net.akehurst.kotlinx.utils.ObjectType
import net.akehurst.kotlinx.utils.ReferenceStore
import net.akehurst.kotlinx.utils.ReferenceStoreByHashMap
import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.types.api.TypeDefinition

/**
 * The type under which the index keeps an object: the type that declares the object's identity definition (Part D).
 * Two are equal when they are for the same type definition (===), as kotlinx [ObjectType] requires.
 */
class DeclaringObjectType(
    val type: TypeDefinition,
    private val isInstanceFn: (Any) -> Boolean
) : ObjectType<Any> {
    override val name: String get() = type.qualifiedName.value
    override fun isInstance(value: Any): Boolean = isInstanceFn.invoke(value)
    override fun hashCode(): Int = identityHashCodeOf(type)
    override fun equals(other: Any?): Boolean = other is DeclaringObjectType && other.type === this.type
    override fun toString(): String = name
}

/**
 * Identity design v5.1 Part D: the identity index of one domain (the sentences of one sentence context).
 * A kotlinx [ReferenceStore] keyed by [QualifiedIdentity] keeps, under the type that declares the definition, the first object for each key
 * (the first part of a shared object, rule 8: sentences in the order they were added, then the order in the sentence).
 * Following the kotlinx usage points, the index keeps every object for a key itself (duplicates, further parts of a shared object),
 * so that the store always holds the first of them; a sentence's entries are replaced as a whole (all old removed, then all new added).
 * It serves 'globally-identify' lookup (rule 9), duplicates (rule 7) and the m2m partner search, not reference text.
 */
class IdentityIndex {

    private class Entry(val sentence: Any, val obj: Any, val key: QualifiedIdentity)

    private val _store: ReferenceStore<QualifiedIdentity> = ReferenceStoreByHashMap()

    /** every object for a key, in sentence order, then in the order in the sentence */
    private val _all = LinkedHashMap<QualifiedIdentity, MutableList<Entry>>()

    /** sentence -> its entries; the order of the keys is the order in which the sentences were first added (kept when a sentence is replaced) */
    private val _bySentence = LinkedHashMap<Any, List<Entry>>()

    private val _types = LinkedHashMap<DeclaringObjectType, DeclaringObjectType>()

    /** each sentence's place in the order of sentences (the order in which they were first added), so that it is found without a search */
    private val _rank = HashMap<Any, Int>()
    private var _nextRank = 0

    private fun objectTypeFor(definition: IdentityDefinition): DeclaringObjectType {
        val t = DeclaringObjectType(definition.declaringType) { false }
        return _types.getOrPut(t) { t }
    }

    /** the sentences that have entries recorded (possibly none), in the order they were first added */
    val sentences: Set<Any> get() = _bySentence.keys

    fun hasSentence(sentence: Any): Boolean = _bySentence.containsKey(sentence)

    /** the (object, key) entries of [sentence], in the order given */
    fun entriesOf(sentence: Any): List<Pair<Any, QualifiedIdentity>> = _bySentence[sentence]?.map { Pair(it.obj, it.key) } ?: emptyList()

    /** the keys that have more than one object, with the objects in sentence order */
    val keysWithSeveralObjects: List<Pair<QualifiedIdentity, List<Any>>>
        get() = _all.entries.filter { it.value.size > 1 }.map { Pair(it.key, it.value.map { e -> e.obj }) }

    /** every object of the domain for [key], in sentence order; the first is the one the store holds */
    fun objectsFor(key: QualifiedIdentity): List<Any> = _all[key]?.map { it.obj } ?: emptyList()

    /** the object the store keeps for [key] (the first), null if none */
    fun firstFor(key: QualifiedIdentity): Any? = _store.getByType(objectTypeFor(key.definition), key)

    /**
     * Part D lookup: by the declaring type of [key]'s definition, then by instance: the object found, or [FOUND_WRONG_TYPE]
     * when there is one that is not an instance ("found, but the wrong type"), or null when there is none
     */
    fun lookup(key: QualifiedIdentity, isInstance: (Any) -> Boolean): Any? {
        val found = firstFor(key) ?: return null
        return if (isInstance.invoke(found)) found else FOUND_WRONG_TYPE
    }

    /** replaces the entries of [sentence] by [entries] (object, key): all old entries removed first, then all new added (usage point 3) */
    fun setSentence(sentence: Any, entries: List<Pair<Any, QualifiedIdentity>>) {
        val changed = LinkedHashSet<QualifiedIdentity>()
        removeEntriesOf(sentence, changed)
        if (!_rank.containsKey(sentence)) _rank[sentence] = _nextRank++
        val rank = rankOf(sentence)
        val newEntries = entries.map { (o, k) -> Entry(sentence, o, k) }
        _bySentence[sentence] = newEntries
        for (e in newEntries) {
            val l = _all.getOrPut(e.key) { mutableListOf() }
            // after every entry of a sentence added before (or of this one), before the entries of later sentences
            val at = l.indexOfFirst { rankOf(it.sentence) > rank }.let { if (it < 0) l.size else it }
            l.add(at, e)
            changed.add(e.key)
        }
        changed.forEach { syncStore(it) }
    }

    /** removes every entry of [sentence] (it is parsed again or dropped), keeping its place in the order of sentences */
    fun clearSentence(sentence: Any) {
        val changed = LinkedHashSet<QualifiedIdentity>()
        removeEntriesOf(sentence, changed)
        if (_bySentence.containsKey(sentence)) _bySentence[sentence] = emptyList()
        changed.forEach { syncStore(it) }
    }

    /** removes [sentence] and its entries altogether */
    fun removeSentence(sentence: Any) {
        clearSentence(sentence)
        _bySentence.remove(sentence)
        _rank.remove(sentence)
    }

    fun clear() {
        _bySentence.keys.toList().forEach { removeSentence(it) }
    }

    /** adds the entries of [other] for the sentences this index has no entries for */
    fun addAll(other: IdentityIndex) {
        other._bySentence.forEach { (s, l) -> if (!this.hasSentence(s)) setSentence(s, l.map { Pair(it.obj, it.key) }) }
    }

    private fun rankOf(sentence: Any): Int = _rank[sentence] ?: _nextRank

    private fun removeEntriesOf(sentence: Any, changed: MutableSet<QualifiedIdentity>) {
        val old = _bySentence[sentence] ?: return
        for (e in old) {
            val l = _all[e.key] ?: continue
            l.removeAll { it === e }
            if (l.isEmpty()) _all.remove(e.key)
            changed.add(e.key)
        }
    }

    /**
     * the store holds the first object for [key] (usage points 1-3: the entry is removed only if it is that object, and the next one takes
     * its place with setIfAbsent)
     */
    private fun syncStore(key: QualifiedIdentity) {
        val type = objectTypeFor(key.definition)
        val first = _all[key]?.firstOrNull()?.obj
        val stored = _store.getByType(type, key)
        if (stored === first) return
        if (null != stored) _store.removeByType(type, key)
        if (null != first) _store.setIfAbsentByType(type, key, first)
    }

    override fun toString(): String = "IdentityIndex(${_all.size} keys, ${_bySentence.size} sentences)"

    companion object {
        /** [lookup]'s answer when an object is stored for the key but it is not an instance of the type looked for */
        val FOUND_WRONG_TYPE: Any = object {
            override fun toString(): String = "found, but the wrong type"
        }
    }
}
