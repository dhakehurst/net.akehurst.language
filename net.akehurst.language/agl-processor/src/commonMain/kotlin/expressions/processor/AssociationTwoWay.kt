/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.expressions.processor

import net.akehurst.kotlinx.collections.toOrderedSet
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.language.asm.api.AsmList
import net.akehurst.language.asm.api.AsmNothing
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.types.api.AssociationEnd
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesAssociation
import net.akehurst.language.types.api.TypesDomain

/**
 * One end of a binary association, seen from an object that has the property for it: reading [name] on that object gives the objects at [end],
 * and reading [oppositeName] on each of them gives that object back (the two-way invariant, DP69a, DP70).
 */
internal class EndOfAssociation(val association: TypesAssociation, val end: AssociationEnd, val opposite: AssociationEnd) {
    val name: String get() = end.endName.value
    val oppositeName: String get() = opposite.endName.value
    val isMany: Boolean get() = null != end.collectionTypeName
    val isOwnedByAssociation: Boolean get() = end.ownedByAssociation
    val isComposite: Boolean get() = PropertyCharacteristic.COMPOSITE in end.characteristics

    /** a single-valued end that is not nullable: it must hold an object at the end of a step (DP78a) */
    val isRequiredSingle: Boolean get() = isMany.not() && end.isNullable.not()

    /** the end seen from the objects at this end */
    val oppositeEnd: EndOfAssociation get() = EndOfAssociation(association, opposite, end)

    override fun equals(other: Any?): Boolean = other is EndOfAssociation && other.association === association && other.end === end
    override fun hashCode(): Int = end.hashCode()
    override fun toString(): String = "end '$name'"

    companion object {
        /**
         * the end that property [propertyName] of [type] is for, or null if it is not an association end. Found by qualified names, because the
         * domain of a language holds copies of the types of its definition.
         */
        fun findOrNull(domain: TypesDomain, type: TypeDefinition, propertyName: String): EndOfAssociation? {
            val names = (listOf(type) + type.allSuperTypes.mapNotNull { it.resolvedDefinitionOrNull }).map { it.qualifiedName }.toSet()
            for (ns in domain.namespace) {
                for (assoc in ns.association) {
                    if (2 != assoc.end.size) continue
                    for (i in 0..1) {
                        val e = assoc.end[i]
                        val other = assoc.end[1 - i]
                        if (e.endName.value == propertyName && other.endType.qualifiedName in names) return EndOfAssociation(assoc, e, other)
                    }
                }
            }
            return null
        }
    }
}

/** how the two-way write reads and writes the value an end holds on an object, in its stored form (names that are not resolved are kept) */
internal interface AssociationEndStore {
    fun read(holder: Any, end: EndOfAssociation): Any?
    fun write(holder: Any, end: EndOfAssociation, value: Any?)
}

/** one write that a two-way write is made of */
internal class EndWrite(val holder: Any, val end: EndOfAssociation, val value: Any?)

/**
 * The two-way write of an association end (Part I, Def. Associations, DP69a, DP70, DP74a, DP77a, G7, G9):
 * setting an end of one object also sets the opposite end of every object it gains or loses, and unlinks an object it gains from its previous
 * object where the opposite holds one object. Objects are told apart by identity (DP74a). A name that is not resolved links nothing.
 */
internal object AssociationTwoWay {

    /** the object an element of an end refers to: itself, or the target of a resolved reference; null for \$nothing or a reference not resolved */
    fun targetOf(element: Any?): Any? = when (element) {
        null, Unit, is AsmNothing -> null
        is AsmReference -> element.value
        is Reference<*, *> -> element.resolved
        else -> element
    }

    fun elementsOf(stored: Any?): List<Any?> = when (stored) {
        null, Unit, is AsmNothing -> emptyList()
        is AsmList -> stored.elements
        is Collection<*> -> stored.toList()
        else -> listOf(stored)
    }

    /** the objects an end holds, in order, by identity, an object held twice (a class-owned 'ref' List, DP74a) given each time */
    fun objectsIn(stored: Any?): List<Any> = elementsOf(stored).mapNotNull { targetOf(it) }

    private fun List<Any>.containsSame(o: Any) = this.any { it === o }

    private fun List<Any>.distinctBySame(): List<Any> {
        val result = mutableListOf<Any>()
        this.forEach { if (result.containsSame(it).not()) result.add(it) }
        return result
    }

    /** [elements] as a collection of the kind of [end]: a Set or OrderedSet end keeps that kind (its elements are distinct objects) */
    fun ofKind(end: EndOfAssociation, elements: List<Any?>): Any = when (end.end.collectionTypeName?.simpleName?.value) {
        "Set" -> elements.toCollection(LinkedHashSet())
        "OrderedSet" -> elements.toOrderedSet()
        else -> elements
    }

    /** [stored] of [end] without every element that refers to [obj] */
    fun without(stored: Any?, obj: Any, end: EndOfAssociation): Any? = when {
        end.isMany -> ofKind(end, elementsOf(stored).filter { targetOf(it) !== obj })
        targetOf(stored) === obj -> null
        else -> stored
    }

    /** [stored] of [end] with [obj] added at the end (DP77a), unless it already holds it; a single-valued end holds only [obj] */
    fun with(stored: Any?, obj: Any, end: EndOfAssociation): Any? = when {
        end.isMany.not() -> obj
        objectsIn(stored).containsSame(obj) -> ofKind(end, elementsOf(stored))
        else -> ofKind(end, elementsOf(stored) + obj)
    }

    /**
     * The writes that setting [end] of [holder] to [value] (stored form) is made of; the first is the write of the end itself.
     * An association-owned end holds objects only, each once, at its first position (G7, R7).
     * [old] is what the end of [holder] held before; null means: read it from the [store] (a new object passes the empty list).
     */
    fun plan(store: AssociationEndStore, holder: Any, end: EndOfAssociation, value: Any?, old: List<Any>? = null): List<EndWrite> {
        val writes = mutableListOf<EndWrite>()
        fun current(h: Any, e: EndOfAssociation): Any? = writes.lastOrNull { it.holder === h && it.end == e }?.value ?: if (writes.any { it.holder === h && it.end == e }) null else store.read(h, e)
        val newObjects = objectsIn(value)
        val ownValue = when {
            end.isOwnedByAssociation -> if (end.isMany) ofKind(end, newObjects.distinctBySame()) else newObjects.lastOrNull()
            else -> value
        }
        val oldObjects = old ?: objectsIn(store.read(holder, end))
        writes.add(EndWrite(holder, end, ownValue))
        val opposite = end.oppositeEnd
        val removed = oldObjects.filter { newObjects.containsSame(it).not() }.distinctBySame()
        val added = newObjects.filter { oldObjects.containsSame(it).not() }.distinctBySame()
        removed.forEach { r -> writes.add(EndWrite(r, opposite, without(current(r, opposite), holder, opposite))) }
        added.forEach { a ->
            if (opposite.isMany.not()) {
                val previous = objectsIn(current(a, opposite)).firstOrNull()
                if (null != previous && previous !== holder) writes.add(EndWrite(previous, end, without(current(previous, end), a, end)))
            }
            writes.add(EndWrite(a, opposite, with(current(a, opposite), holder, opposite)))
        }
        return writes
    }

    /** true if [stored] holds the same objects as [planned], in the same order */
    fun sameObjects(stored: Any?, planned: Any?): Boolean {
        val a = objectsIn(stored)
        val b = objectsIn(planned)
        return a.size == b.size && a.indices.all { a[it] === b[it] } && elementsOf(stored).size == elementsOf(planned).size
    }

    /**
     * makes the [writes]; the first always, each other one only where the end does not hold its planned objects already
     * (a bound Kotlin class updates the opposite end itself, assumption A7)
     */
    fun apply(store: AssociationEndStore, writes: List<EndWrite>, journal: EndWriteJournal? = null) {
        writes.forEachIndexed { i, w ->
            val before = store.read(w.holder, w.end)
            if (0 == i || sameObjects(before, w.value).not()) {
                journal?.record(w.holder, w.end, before)
                store.write(w.holder, w.end, w.value)
            }
        }
    }

    /** the value of an empty [end]: an empty collection of its kind, or null for a single-valued end */
    fun emptyOf(end: EndOfAssociation): Any? = if (end.isMany) ofKind(end, emptyList()) else null
}

/**
 * DP81a: the two-way writes of association ends made during the parts of an evaluation that are being recorded, so that an ERROR
 * can undo those made since the nearest catch point. Each entry holds an end's value before a write; undoing writes them back, latest first.
 */
internal class EndWriteJournal {
    private class Entry(val holder: Any, val end: EndOfAssociation, val before: Any?)

    private val _entries = mutableListOf<Entry>()
    private var _depth = 0

    fun begin(): Int {
        _depth++
        return _entries.size
    }

    fun record(holder: Any, end: EndOfAssociation, before: Any?) {
        if (0 < _depth) _entries.add(Entry(holder, end, before))
    }

    /**
     * DP81a with Q28 (David 2 January 2027): undoing, latest first, gives an object that existed before ([isNew] false) its end as it was; an object
     * built since the mark loses from its end, entry by entry, only the objects that existed before, so links between two new objects stay
     * ('Owner(pets := List(p, Pet()))' with p old: p leaves x.pets, and x.pets = [q], q.owner = x stay)
     */
    fun end(mark: Int, undo: Boolean, store: AssociationEndStore, isNew: (Any) -> Boolean = { false }) {
        if (undo) {
            while (_entries.size > mark) {
                val e = _entries.removeAt(_entries.lastIndex)
                when {
                    isNew(e.holder) -> {
                        val current = store.read(e.holder, e.end)
                        var v = current
                        AssociationTwoWay.objectsIn(current).filterNot { isNew(it) }.forEach { o -> v = AssociationTwoWay.without(v, o, e.end) }
                        if (v !== current) store.write(e.holder, e.end, v)
                    }
                    else -> store.write(e.holder, e.end, e.before)
                }
            }
        }
        _depth--
        if (0 == _depth) _entries.clear()
    }
}
