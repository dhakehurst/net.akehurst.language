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
package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.ValueType

/**
 * The deletion switch on (#93 Q10, J2, J3, references (c), DP68a, recheck3 E4, recheck4 A6, recheck6 H1-H3; David 30 Dec 2026), the same for check and enforce:
 * of the extras (objects at the top level or elements of related collections that match a rule's target pattern and are in no pair),
 * which objects are deleted ([Outcome.deleted], the largest set D that nothing outside it refers into, with what they contain),
 * which entries of related 'ref' collections are removed ([Outcome.removedEntry], E), and which stay with a WARNING ([Outcome.kept]).
 *
 * @param roots the top-level objects of the target model
 * @param notExtra objects that a binding matches (partners, nested templates, members, kept 'ref' values): never extras
 */
internal class M2mUnmatchedTargets(
    private val og: ObjectGraphAccessorMutator,
    roots: List<TypedObject>,
    private val notExtra: (TypedObject) -> Boolean
) {

    /** an extra: at the top level ([owner] null), or element [position] of collection property [property] of [owner] */
    class Candidate(val obj: TypedObject, val owner: TypedObject?, val property: String?, val position: Int)

    enum class KeptReason { CONTAINS_PARTNER, REFERRED_TO, HELD_BY_VAL_OR_NOT_NULLABLE, ENTRY_NOT_REMOVABLE }

    class Kept(val obj: TypedObject, val reason: KeptReason, val other: TypedObject?)

    class Outcome(val deleted: List<Candidate>, val removedEntry: List<Candidate>, val kept: List<Kept>) {
        val isEmpty: Boolean get() = deleted.isEmpty() && removedEntry.isEmpty()
    }

    private class Key(val obj: Any) {
        override fun equals(other: Any?): Boolean = other is Key && other.obj === obj
        override fun hashCode(): Int = identityHashCodeOf(obj)
    }

    private class Place(val owner: TypedObject?, val property: String?, val readOnly: Boolean, val nullable: Boolean, val collection: Boolean)

    private val _objects = mutableListOf<TypedObject>()
    private val _place = mutableMapOf<Key, Place>()
    private val _children = mutableMapOf<Key, MutableList<TypedObject>>()

    /** non-composite (reference) edges: referred object -> (referring object, property) */
    private val _referrers = mutableMapOf<Key, MutableList<Pair<TypedObject, String>>>()

    private fun key(o: TypedObject) = Key(og.untyped(o))

    init {
        roots.forEach { walk(it, Place(null, null, false, true, true)) }
        _objects.toList().forEach { references(it) }
    }

    private fun quietGet(obj: TypedObject, name: String): TypedObject {
        val before = og.issues.all.toSet()
        val v = og.getProperty(obj, name)
        if (og.isNothing(v)) og.issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
        return v
    }

    private fun isObject(o: TypedObject): Boolean {
        if (og.isNothing(o)) return false
        val d = og.typeFor(og.untyped(o), o.type).resolvedDefinitionOrNull
        return d is StructuredType && d !is ValueType && o.type.isCollection.not()
    }

    private fun walk(obj: TypedObject, place: Place) {
        if (isObject(obj).not()) return
        val k = key(obj)
        if (_place.containsKey(k)) return
        _place[k] = place
        _objects.add(obj)
        val type = og.typeFor(og.untyped(obj), obj.type)
        AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
            val v = quietGet(obj, p.name.value)
            val coll = og.isNothing(v).not() && v.type.isCollection
            val pl = Place(obj, p.name.value, p.isReadOnly || p.isIdentity, p.typeInstance.isNullable, coll)
            fun visit(el: TypedObject) {
                if (isObject(el)) _children.getOrPut(k) { mutableListOf() }.add(el)
                walk(el, pl)
            }
            when {
                og.isNothing(v) -> Unit
                coll -> og.forEachIndexed(v) { _, el -> visit(el) }
                else -> visit(v)
            }
        }
    }

    private fun references(obj: TypedObject) {
        val type = og.typeFor(og.untyped(obj), obj.type)
        AssociationEnds.allProperty(type).filter { it.isComposite.not() && it.isStored && it.isPrimitive.not() }.forEach { p ->
            val v = quietGet(obj, p.name.value)
            fun visit(el: TypedObject) {
                if (isObject(el)) _referrers.getOrPut(key(el)) { mutableListOf() }.add(Pair(obj, p.name.value))
            }
            when {
                og.isNothing(v) -> Unit
                v.type.isCollection -> og.forEachIndexed(v) { _, el -> visit(el) }
                else -> visit(v)
            }
        }
    }

    /** the object and property whose value is the collection [collection] (by sameness), if any */
    fun ownerOf(collection: TypedObject): Pair<TypedObject, String>? {
        val c = og.untyped(collection)
        fun elements(v: TypedObject): List<Any> = mutableListOf<Any>().also { l -> og.forEachIndexed(v) { _, el -> l.add(og.untyped(el)) } }
        val wanted by lazy { elements(collection) }
        var byElements: Pair<TypedObject, String>? = null
        for (o in _objects) {
            val type = og.typeFor(og.untyped(o), o.type)
            for (p in AssociationEnds.allProperty(type)) {
                if (p.isStored.not()) continue
                val v = quietGet(o, p.name.value)
                if (og.isNothing(v) || v.type.isCollection.not()) continue
                if (og.untyped(v) === c) return Pair(o, p.name.value)
                // a collection read again may be another collection object with the same elements
                if (null == byElements) {
                    val els = elements(v)
                    if (els.size == wanted.size && els.indices.all { els[it] === wanted[it] } && wanted.isNotEmpty()) byElements = Pair(o, p.name.value)
                }
            }
        }
        return byElements
    }

    /** [obj] and everything it contains */
    private fun closure(obj: TypedObject, into: MutableSet<Key>) {
        if (into.add(key(obj)).not()) return
        _children[key(obj)]?.forEach { closure(it, into) }
    }

    /** the composite place of [c] is the collection it is listed in (an object extra), else it is an entry of a 'ref' collection */
    private fun isEntry(c: Candidate): Boolean {
        if (null == c.owner) return false
        val pl = _place[key(c.obj)] ?: return true
        return !(pl.owner?.let { og.untyped(it) === og.untyped(c.owner) } == true && pl.property == c.property)
    }

    fun outcome(candidates: List<Candidate>): Outcome {
        val kept = mutableListOf<Kept>()
        // E: extra entries of related 'ref' collections (DP68a, H2, H3); one that cannot be removed stays and its reference counts
        val entries = candidates.filter { isEntry(it) }
        val removedEntry = mutableListOf<Candidate>()
        entries.forEach { e ->
            val owner = e.owner!!
            val ownerType = og.typeFor(og.untyped(owner), owner.type)
            val p = AssociationEnds.allProperty(ownerType).firstOrNull { it.name.value == e.property }
            val removable = ownerType.resolvedDefinitionOrNull !is ValueType && null != p && p.isReadOnly.not() && p.isIdentity.not()
            if (removable) removedEntry.add(e) else kept.add(Kept(e.obj, KeptReason.ENTRY_NOT_REMOVABLE, owner))
        }
        // object extras, by object (one object can be an extra at its place only once)
        val objectCandidates = candidates.filter { isEntry(it).not() && notExtra(it.obj).not() }.distinctBy { key(it.obj) }
        val candidateKeys = objectCandidates.map { key(it.obj) }.toSet()
        // J3 (a), recheck3 E4: an object that contains something that is not an extra is not an extra
        fun containsKept(o: TypedObject, seen: MutableSet<Key> = mutableSetOf()): TypedObject? {
            for (ch in _children[key(o)] ?: emptyList()) {
                if (seen.add(key(ch)).not()) continue
                if (notExtra(ch)) return ch
                containsKept(ch, seen)?.let { return it }
            }
            return null
        }

        var d = objectCandidates.filter { c ->
            val held = containsKept(c.obj)
            if (null != held) kept.add(Kept(c.obj, KeptReason.CONTAINS_PARTNER, held))
            null == held
        }
        // recheck4 A6: held by a kept object in a single-valued property that is not nullable, or in a 'val' property
        fun heldByValOrNotNullable(c: Candidate): TypedObject? {
            val pl = _place[key(c.obj)] ?: return null
            val owner = pl.owner ?: return null
            if (key(owner) in candidateKeys) return null
            return if (pl.readOnly || (pl.collection.not() && pl.nullable.not())) owner else null
        }
        d = d.filter { c ->
            val owner = heldByValOrNotNullable(c)
            if (null != owner) kept.add(Kept(c.obj, KeptReason.HELD_BY_VAL_OR_NOT_NULLABLE, owner))
            null == owner
        }
        // the largest set D such that nothing outside D (with contents) refers into it (references (c), D5); entries in E do not count
        val removedRefs = removedEntry.map { Pair(key(it.owner!!), it.property) to key(it.obj) }.toSet()
        while (true) {
            val inD = mutableSetOf<Key>()
            d.forEach { closure(it.obj, inD) }
            var referrer: Pair<Candidate, TypedObject>? = null
            for (c in d) {
                val own = mutableSetOf<Key>()
                closure(c.obj, own)
                val r = own.firstNotNullOfOrNull { k ->
                    _referrers[k]?.firstOrNull { (from, prop) -> key(from) !in inD && (Pair(key(from), prop) to k) !in removedRefs }?.first
                }
                if (null != r) {
                    referrer = Pair(c, r)
                    break
                }
            }
            if (null == referrer) break
            kept.add(Kept(referrer.first.obj, KeptReason.REFERRED_TO, referrer.second))
            d = d.filter { it !== referrer.first }
        }
        return Outcome(d, removedEntry, kept)
    }

    /** removes the entries and deletes the objects of [outcome] from the model (top-level ones are dropped from [roots] by the caller) */
    fun apply(outcome: Outcome, undo: MutableList<Triple<TypedObject, String, TypedObject>>? = null) {
        // an input object that is also contained in another object (Part III, Model) is taken out of its container too
        val containedInputs = outcome.deleted.filter { null == it.owner }.mapNotNull { c ->
            _place[key(c.obj)]?.takeIf { null != it.owner && null != it.property }?.let { pl -> Candidate(c.obj, pl.owner, pl.property, -1) }
        }
        val byCollection = (outcome.removedEntry + outcome.deleted.filter { null != it.owner } + containedInputs)
            .groupBy { Pair(key(it.owner!!), it.property!!) }
        byCollection.forEach { (_, cs) ->
            val owner = cs.first().owner!!
            val property = cs.first().property!!
            val v = quietGet(owner, property)
            undo?.add(Triple(owner, property, v))
            when {
                og.isNothing(v) -> Unit
                v.type.isCollection -> {
                    val positions = cs.map { it.position }.toSet()
                    val anyPosition = cs.filter { it.position < 0 }.map { og.untyped(it.obj) }
                    val removedObjects = cs.map { og.untyped(it.obj) }
                    val els = mutableListOf<TypedObject>()
                    og.forEachIndexed(v) { i, el ->
                        val u = og.untyped(el)
                        if (anyPosition.none { it === u } && (i !in positions || removedObjects.none { it === u })) els.add(el)
                    }
                    og.setProperty(owner, property, og.createCollection(v.type, els))
                }

                else -> og.setProperty(owner, property, og.nothing())
            }
        }
    }
}
