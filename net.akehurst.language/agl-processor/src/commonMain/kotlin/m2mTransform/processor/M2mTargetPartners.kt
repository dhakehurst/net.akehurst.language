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

import net.akehurst.language.agl.m2mTransform.processor.interpreter.PartnerAnswer
import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.agl.m2mTransform.processor.interpreter.TargetPartners
import net.akehurst.language.expressions.processor.AglValueEquality
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TargetIdentity
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeInstance

/**
 * #93 (Part III, "Updating existing targets", decisions Q9, R8a, D1a, Q10, F13, and the repaired steps of 29 December 2026):
 * the target model of one enforce execution, the objects given in the target domain ([existingRoots]) and those built during the run.
 *
 * The partner of an object template is found by
 * 1. its references identity, computed as if the object were at its place, compared by anchor and names with the identities of the objects of the model
 *    (the whole model: the anchor and names say the scope); one at the place is the partner, one elsewhere is an ERROR (choice (b)), several an ERROR;
 *    an object of a related type with that identity that does not fit the template is an ERROR (A6); an identity that is not known is an ERROR (A5);
 * 2. if its type has no such identity, the key of an 'idn' type: in the property being set for an owned object (R8a), else in the whole model (D1a);
 *    more than one candidate is an ERROR;
 * 3. then the relation's pivots, for the root object of a relation: the object of the template's type whose pivot properties have the pivot values.
 * Nothing found: the object is built. Objects of [existingRoots] that are never a partner are reported as unmatched (Q10, WARNING) by [unmatched].
 */
internal class M2mTargetPartners(
    val og: ObjectGraphAccessorMutator,
    val existingRoots: List<TypedObject>
) : TargetPartners {

    private class Place(val container: Any?, val property: String?)

    /** the objects of the model (by sameness of the untyped object) and where each is contained; null container: top level */
    private val _objects = mutableListOf<TypedObject>()
    private val _place = mutableMapOf<Key, Place>()
    private val _existing = mutableSetOf<Key>()
    private val _matched = mutableSetOf<Key>()
    private val _identityOfExisting = mutableMapOf<Key, TargetIdentity>()

    /** F13: (object, property) -> the value set and the binding that set it */
    private val _set = mutableMapOf<Pair<Key, String>, Pair<TypedObject, String>>()

    /** compares untyped objects by sameness */
    private class Key(val obj: Any) {
        override fun equals(other: Any?): Boolean = other is Key && other.obj === obj
        override fun hashCode(): Int = identityHashCodeOf(obj)
    }

    init {
        og.existingGraph(existingRoots)
        existingRoots.forEach { walk(it, null, null, existing = true) }
    }

    private fun key(obj: TypedObject) = Key(og.untyped(obj))

    /** adds [obj] and, by their composite properties, the objects it contains */
    private fun walk(obj: TypedObject, container: Any?, property: String?, existing: Boolean) {
        if (og.isNothing(obj)) return
        val k = key(obj)
        if (_place.containsKey(k)) return
        _place[k] = Place(container, property)
        _objects.add(obj)
        if (existing) _existing.add(k)
        val type = og.typeFor(og.untyped(obj), obj.type)
        if (type.resolvedDefinitionOrNull !is StructuredType) return
        // composite properties, and composite association ends the type owns (#93, David 30 Dec 2026)
        val ownProperty = type.allResolvedProperty.map { it.name }.toSet()
        AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
            val v = quietGet(obj, p.name.value)
            // an object held through an association end is not one of the object's children: the identities are told its owner
            val isLink = p.name !in ownProperty
            fun visit(el: TypedObject) {
                if (isLink && og.isNothing(el).not()) og.containedIn(el, obj)
                walk(el, k.obj, p.name.value, existing)
            }
            when {
                og.isNothing(v) -> Unit
                v.type.isCollection -> og.forEachIndexed(v) { _, el -> visit(el) }
                else -> visit(v)
            }
        }
    }

    /** DP52a: for each object, the properties set or added to and the bindings that did it, in order */
    private val _touched = mutableMapOf<Key, MutableList<Pair<String, String>>>()

    override fun touched(obj: TypedObject, property: String, binding: String, value: TypedObject?) {
        saveBefore(obj, property)
        // an association end: setting it changes the opposite end of the objects it held and of those it is given (Z6)
        AssociationEnds.oppositeOf(typeOf(obj), property)?.let { opp ->
            fun saveOpposite(v: TypedObject?) {
                when {
                    null == v || og.isNothing(v) -> Unit
                    v.type.isCollection -> og.forEachIndexed(v) { _, el -> saveBefore(el, opp) }
                    else -> saveBefore(v, opp)
                }
            }
            saveOpposite(quietGet(obj, property))
            saveOpposite(value)
            // Z6: setting an owner through an opposite end adds to the owner's property: a change of that property by this binding (DP52a)
            fun touchOpposite(v: TypedObject?) {
                when {
                    null == v || og.isNothing(v) -> Unit
                    v.type.isCollection -> og.forEachIndexed(v) { _, el -> addTouched(el, opp, binding) }
                    else -> addTouched(v, opp, binding)
                }
            }
            touchOpposite(value)
        }
        addTouched(obj, property, binding)
    }

    private fun addTouched(obj: TypedObject, property: String, binding: String) {
        val l = _touched.getOrPut(key(obj)) { mutableListOf() }
        val e = Pair(property, binding)
        if (e !in l) l.add(e)
    }

    private val _deferred = mutableSetOf<Pair<Key, String>>()

    override fun deferred(obj: TypedObject, property: String) {
        _deferred.add(Pair(key(obj), property))
    }

    override fun isDeferred(obj: TypedObject, property: String): Boolean = Pair(key(obj), property) in _deferred

    private val _aborted = mutableSetOf<String>()

    override fun aborted(binding: String) {
        _aborted.add(binding)
    }

    fun isAborted(binding: String): Boolean = binding in _aborted

    /** DP52a: the properties of [obj] set or added to during the run, with the bindings that did it */
    fun touchedBy(obj: TypedObject): List<Pair<String, String>> = _touched[key(obj)] ?: emptyList()

    override fun isExisting(obj: TypedObject): Boolean = key(obj) in _existing

    /**
     * DP58e X4, Z3, DP57a, D4, D5 (David 30 Dec 2026): the target as it was before the run. The value a property of an existing object had
     * before its first change in the run is kept (copy on write; a collection is copied), with the value read as a reference ('&p').
     */
    private val _before = mutableMapOf<Pair<Key, String>, Pair<TypedObject, TypedObject>>()

    private fun saveBefore(obj: TypedObject, property: String) {
        if (og.isNothing(obj)) return
        val k = Pair(key(obj), property)
        if (k.first !in _existing || _before.containsKey(k)) return
        fun copied(v: TypedObject): TypedObject = when {
            og.isNothing(v) || v.type.isCollection.not() -> v
            else -> og.createCollection(v.type, mutableListOf<TypedObject>().also { l -> og.forEachIndexed(v) { _, el -> l.add(el) } })
        }
        val v = copied(quietGet(obj, property))
        val r = copied(quietRead { og.getPropertyAsReference(obj, property) })
        _before[k] = Pair(v, r)
    }

    /** the value of [property] of [obj] before the run, if the run changed it; null if it did not (the value now is the value before) */
    fun valueBefore(obj: TypedObject, property: String, asReference: Boolean): TypedObject? =
        _before[Pair(key(obj), property)]?.let { if (asReference) it.second else it.first }

    /** whether [obj] was contained in [container] (null: top level) before the run, in property [property] if given */
    fun wasAt(obj: TypedObject, container: TypedObject?, property: String?): Boolean = key(obj) in _existing && isAt(obj, container, property)

    /** the container of the existing [obj] before the run (null: top level, or not an existing object) */
    fun containerBefore(obj: TypedObject): Any? = _place[key(obj)]?.takeIf { key(obj) in _existing }?.container

    private inline fun quietRead(read: () -> TypedObject): TypedObject {
        val before = og.issues.all.toSet()
        val v = read()
        if (og.isNothing(v)) og.issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
        return v
    }

    /** the objects of the target model so far: those given in the target domain, those they contain, and those built */
    fun allObjects(): List<TypedObject> = _objects.toList()

    /**
     * DP58e Z2, Z3 (David 30 Dec 2026): the candidates for the partner of a top binding without an owner: the input objects as the list was before the run.
     * Objects built in this run at the top level are not candidates yet: whether two top bindings with equal templates share one object (Z3 with DP54a) is open.
     */
    override fun topCandidates(): List<TypedObject> = existingRoots

    /** DP58e Z3: the objects built by top bindings, with their own place (owner, property; null owner: none), in binding order */
    private val _builtForTop = mutableListOf<Triple<TypedObject, Any?, String?>>()

    override fun builtForTop(obj: TypedObject, owner: TypedObject?, ownerProperty: String?) {
        if (_builtForTop.none { og.untyped(it.first) === og.untyped(obj) }) _builtForTop.add(Triple(obj, owner?.let { og.untyped(it) }, ownerProperty))
    }

    /** DP58e Z4: the objects that joined the input list as partners of top bindings (they were not input objects), in binding order */
    private val _joined = mutableListOf<Triple<TypedObject, Any?, String?>>()

    override fun findTop(
        type: TypeInstance, constructorArgs: Map<String, TypedObject>, owner: TypedObject?, ownerProperty: String?, pivotValues: Map<String, TypedObject>,
        matchesBefore: (TypedObject) -> Boolean, matchesNow: (TypedObject) -> Boolean, whereHoldsBefore: ((TypedObject) -> Boolean)?
    ): PartnerAnswer {
        val typeText = type.typeName.value
        val ownerU = owner?.let { og.untyped(it) }
        fun samePlace(o: Any?, p: String?) = o === ownerU && (null == ownerU || null == p || null == ownerProperty || p == ownerProperty)
        val id = og.identityAsIfAt(type, constructorArgs, owner)
        val declared = id is TargetIdentity.Known && id.declared
        val idn = idnValues(type, constructorArgs)
        val keyed = id is TargetIdentity.Known || null != idn || pivotValues.isNotEmpty()
        // Z3: the input objects as the list was before the run, as they were then; if the template gives the owner, only those in it
        val before = existingRoots.filter { o -> typeOf(o).conformsTo(type) && (null == ownerU || containerBefore(o) === ownerU) }
        // Z3: objects built in this run (or joined by Z4) only for the same own place, and never for a type without identity, key or pivots;
        // a declared identity or an 'idn' key does not depend on the place
        val built = (_builtForTop + _joined).filter { (o, ow, p) -> typeOf(o).conformsTo(type) && keyed && (declared || null != idn || samePlace(ow, p)) }.map { it.first }
            .filter { b -> before.none { og.untyped(it) === og.untyped(b) } }
        // Z2 (1): a candidate that already matches the whole template; several (DP57a): one whose 'where' calls already hold, judged before
        // the run, else the first in the order of the input list
        val matching = before.filter { matchesBefore(it) }.ifEmpty { built.filter { matchesNow(it) } }
        val chosen = when {
            matching.size > 1 && null != whereHoldsBefore -> matching.firstOrNull { whereHoldsBefore(it) } ?: matching.first()
            else -> matching.firstOrNull()
        }
        chosen?.let { return PartnerAnswer.Found(it) }
        // Z2 (2): by identity, a candidate whose identity the new object would have at that candidate's own place; then 'idn' key, pivots
        val candidates = before + built
        // the identity is computed at each candidate's own place (it may have none at the top level, e.g. a Table identified in its Schema)
        var anyIdentity = id is TargetIdentity.Known
        val byId = candidates.filter { c ->
            val at = _place[key(c)]?.container?.let { og.toTypedObject(it, StdLibDefault.AnyType) }
            val cid = identityOf(c)
            val idAt = if (null == at) id else og.identityAsIfAt(type, constructorArgs, at)
            if (idAt is TargetIdentity.Known) anyIdentity = true
            cid is TargetIdentity.Known && (idAt as? TargetIdentity.Known)?.let { cid.sameAs(it) } == true
        }
        val found = byId.ifEmpty {
            when {
                anyIdentity -> emptyList()
                null != idn -> candidates.filter { o -> idn.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) } }
                pivotValues.isNotEmpty() -> candidates.filter { o -> pivotValues.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) } }
                else -> emptyList()
            }
        }
        return when {
            // several with one identity at one place, or several by 'idn' key or pivots (DP53b's ERROR stays): ambiguous as for any partner
            found.size > 1 && (byId.isEmpty() || found.map { _place[key(it)]?.container }.let { l -> l.all { it === l[0] } }) ->
                PartnerAnswer.Failed(M2mTransformIssues.M2M_113_PARTNER_AMBIGUOUS, "${found.size} objects have the ${if (byId.isEmpty()) (if (null != idn) "'idn' key" else "pivot values") else "identity $id"} of the '$typeText' to enforce, so its partner is ambiguous.")

            found.size > 1 -> PartnerAnswer.Failed(M2mTransformIssues.M2M_133_TOP_PARTNER_AMBIGUOUS, "${found.size} input objects could be the partner of the '$typeText' to enforce (each by its identity at its own place), so its partner is ambiguous.")
            found.size == 1 -> PartnerAnswer.Found(found[0])
            // Z4: an object at the owner the template gives, or found by a declared identity, that is not an input object is the partner
            null != owner || declared -> find(type, constructorArgs, owner, ownerProperty, pivotValues, matchesNow).also { a ->
                if (a is PartnerAnswer.Found && existingRoots.none { og.untyped(it) === og.untyped(a.partner) } && _joined.none { og.untyped(it.first) === og.untyped(a.partner) }) {
                    _joined.add(Triple(a.partner, ownerU, ownerProperty))
                }
            }

            id is TargetIdentity.NotKnown -> PartnerAnswer.Failed(M2mTransformIssues.M2M_115_PARTNER_IDENTITY_NOT_KNOWN, "The identity of the '$typeText' to enforce is not known (${id.reason}), so its existing partner cannot be found.")
            else -> PartnerAnswer.None(keyed || anyIdentity)
        }
    }

    /**
     * DP55a, DP66a (David 31 Dec 2026): false only when the existing [o] cannot be the partner of a top binding whose root template has [type] and gives
     * [constructorArgs] and [pivotValues] (values that follow from the binding): as [findTop], by a match of the template's values ([matches]), by identity
     * at [o]'s own place, by 'idn' key, by pivots; without any of these a top binding finds only an object that matches
     */
    fun couldBeTopPartner(o: TypedObject, type: TypeInstance, constructorArgs: Map<String, TypedObject>, pivotValues: Map<String, TypedObject>, matches: (TypedObject) -> Boolean): Boolean {
        if (typeOf(o).conformsTo(type).not()) return false
        if (matches(o)) return true
        val at = _place[key(o)]?.container?.let { og.toTypedObject(it, StdLibDefault.AnyType) }
        val idAt = og.identityAsIfAt(type, constructorArgs, at)
        val oid = identityOf(o)
        if (idAt is TargetIdentity.NotKnown || oid is TargetIdentity.NotKnown) return true
        if (idAt is TargetIdentity.Known) return oid is TargetIdentity.Known && oid.sameAs(idAt)
        val idn = idnValues(type, constructorArgs)
        return when {
            null != idn -> idn.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) }
            pivotValues.isNotEmpty() -> pivotValues.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) }
            else -> false
        }
    }

    override fun matched(obj: TypedObject) {
        _matched.add(key(obj))
    }

    /** told about each object built (DP56a: it comes out of the application that runs) */
    var onBuilt: ((TypedObject) -> Unit)? = null

    override fun built(obj: TypedObject, container: TypedObject?) {
        if (null == container && _builtTop.none { og.untyped(it) === og.untyped(obj) }) _builtTop.add(obj)
        // Part III, finding the partner: the search covers the objects built in this run; one built for a place has its identity there before the
        // collection that holds it is set (two source elements of one 'relate all' that share a partner find the one built for the first)
        if (null != container && og.isNothing(container).not()) og.containedIn(obj, container)
        walk(obj, container?.let { og.untyped(it) }, null, existing = false)
        onBuilt?.invoke(obj)
    }

    private val _builtTop = mutableListOf<TypedObject>()

    /** the objects built in this run without a container (top-level objects of the target model, or not placed yet) */
    fun builtTop(): List<TypedObject> = _builtTop.toList()

    /** the deletion switch: an object that a binding matched (partner of an object template), or that was built in this run, is never an extra */
    fun isMatchedOrBuilt(obj: TypedObject): Boolean = key(obj).let { k -> k in _matched || k !in _existing }

    /** the deletion switch (#93 Q10): the extras of related collections, as told by the bindings that wrote them */
    class RelatedExtra(val owner: TypedObject, val property: String, val calledRule: Any, val position: Int, val element: TypedObject)

    private val _relatedExtras = mutableListOf<RelatedExtra>()

    fun relatedExtrasList(): List<RelatedExtra> = _relatedExtras.toList()

    override fun relatedExtras(owner: TypedObject, property: String, calledRule: Any, extras: List<Pair<Int, TypedObject>>) {
        // a later write of the same property replaces what an earlier one told
        _relatedExtras.removeAll { og.untyped(it.owner) === og.untyped(owner) && it.property == property }
        extras.forEach { (pos, el) -> _relatedExtras.add(RelatedExtra(owner, property, calledRule, pos, el)) }
    }

    /** the existing objects that were never the partner of an object template (Q10) */
    fun unmatched(): List<TypedObject> = _objects.filter { key(it).let { k -> k in _existing && k !in _matched } }

    override fun conflictingSet(obj: TypedObject, property: String, value: TypedObject, binding: String): String? {
        val k = Pair(key(obj), property)
        val earlier = _set[k]
        return when {
            null == earlier -> {
                _set[k] = Pair(value, binding); null
            }

            earlier.second == binding -> {
                _set[k] = Pair(value, binding); null
            }

            AglValueEquality.equalIn(og, og.untyped(earlier.first), og.untyped(value)) -> null
            else -> earlier.second
        }
    }

    private fun identityOf(obj: TypedObject): TargetIdentity {
        val k = key(obj)
        return when {
            k in _existing -> _identityOfExisting.getOrPut(k) { og.identityOf(obj) }
            else -> og.identityOf(obj)
        }
    }

    /** reads a property that may validly be unset: an error raised for reading it is dropped when the value is \$nothing (as harvesting does) */
    private fun quietGet(obj: TypedObject, name: String): TypedObject {
        val before = og.issues.all.toSet()
        val v = og.getProperty(obj, name)
        if (og.isNothing(v)) og.issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
        return v
    }

    private fun typeOf(obj: TypedObject): TypeInstance = og.typeFor(og.untyped(obj), obj.type)

    private fun related(a: TypeInstance, b: TypeInstance) = a.conformsTo(b) || b.conformsTo(a)

    private fun isAt(obj: TypedObject, container: TypedObject?, property: String?): Boolean {
        val p = _place[key(obj)] ?: return false
        return when (container) {
            null -> null == p.container
            else -> p.container === og.untyped(container) && (null == property || null == p.property || p.property == property)
        }
    }

    override fun find(type: TypeInstance, constructorArgs: Map<String, TypedObject>, container: TypedObject?, property: String?, pivotValues: Map<String, TypedObject>, fullMatch: ((TypedObject) -> Boolean)?): PartnerAnswer {
        val typeText = type.typeName.value
        return when (val id = og.identityAsIfAt(type, constructorArgs, container)) {
            is TargetIdentity.NotKnown -> PartnerAnswer.Failed(M2mTransformIssues.M2M_115_PARTNER_IDENTITY_NOT_KNOWN, "The identity of the '$typeText' to enforce is not known (${id.reason}), so its existing partner cannot be found.")
            is TargetIdentity.Known -> byIdentity(type, typeText, id, constructorArgs, container, property)
            TargetIdentity.None -> byIdnKey(type, typeText, constructorArgs, container, property) ?: byPivots(type, typeText, pivotValues, fullMatch)
                ?: PartnerAnswer.None(null != idnValues(type, constructorArgs) || pivotValues.isNotEmpty())
        }
    }

    private fun byIdentity(type: TypeInstance, typeText: String, id: TargetIdentity.Known, constructorArgs: Map<String, TypedObject>, container: TypedObject?, property: String?): PartnerAnswer {
        val same = mutableListOf<TypedObject>()
        val notKnown = mutableListOf<TypedObject>()
        _objects.forEach { o ->
            val ot = typeOf(o)
            // a declared identity is unique in the whole model, so objects of every type count; a deduced one only for related types (A6)
            if (id.declared || related(ot, type)) {
                when (val oid = identityOf(o)) {
                    is TargetIdentity.Known -> if (oid.sameAs(id)) same.add(o)
                    is TargetIdentity.NotKnown -> if (ot.conformsTo(type)) notKnown.add(o)
                    TargetIdentity.None -> Unit
                }
            }
        }
        val misfit = same.firstOrNull { typeOf(it).conformsTo(type).not() }
        return when {
            null != misfit -> PartnerAnswer.Failed(M2mTransformIssues.M2M_116_PARTNER_DOES_NOT_FIT, "An object of type '${typeOf(misfit).typeName.value}' already has the identity $id of the '$typeText' to enforce, but it does not fit the template.")
            same.size > 1 -> PartnerAnswer.Failed(M2mTransformIssues.M2M_113_PARTNER_AMBIGUOUS, "${same.size} objects have the identity $id of the '$typeText' to enforce, so its partner is ambiguous.")
            same.size == 1 -> when {
                isAt(same[0], container, property) -> PartnerAnswer.Found(same[0])
                // choice (b), David 29 Dec 2026: never add a second one, and do not move it
                else -> PartnerAnswer.Failed(M2mTransformIssues.M2M_114_PARTNER_ELSEWHERE, "An object with the identity $id of the '$typeText' to enforce exists, but in another place; it is not moved and no second one is added.")
            }

            notKnown.isNotEmpty() -> PartnerAnswer.Failed(M2mTransformIssues.M2M_115_PARTNER_IDENTITY_NOT_KNOWN, "The identity of ${notKnown.size} existing '$typeText' is not known, so whether the '$typeText' with identity $id exists cannot be decided.")
            else -> {
                // check A6 of Part III: no object with an equal 'idn' key has another identity
                val keyed = idnCandidates(type, constructorArgs, null, null)
                when {
                    keyed.isNotEmpty() -> PartnerAnswer.Failed(M2mTransformIssues.M2M_116_PARTNER_DOES_NOT_FIT, "An object '${typeOf(keyed[0]).typeName.value}' has the same 'idn' key as the '$typeText' to enforce, but another identity than $id.")
                    else -> PartnerAnswer.None(true)
                }
            }
        }
    }

    /** the 'idn' properties of [type] with the values the template gives them, null if the type has none or a value is not given */
    private fun idnValues(type: TypeInstance, constructorArgs: Map<String, TypedObject>): Map<String, TypedObject>? {
        val idn = type.allResolvedProperty.filter { it.isIdentity }
        if (idn.isEmpty()) return null
        return idn.associate { p -> Pair(p.name.value, constructorArgs[p.name.value] ?: return null) }
    }

    /** the objects of a related type equal by 'idn' key: in property [property] of [container] if given (R8a), else in the whole model (D1a) */
    private fun idnCandidates(type: TypeInstance, constructorArgs: Map<String, TypedObject>, container: TypedObject?, property: String?): List<TypedObject> {
        val values = idnValues(type, constructorArgs) ?: return emptyList()
        return _objects.filter { o ->
            related(typeOf(o), type) &&
                    (null == container || isAt(o, container, property)) &&
                    values.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) }
        }
    }

    private fun byIdnKey(type: TypeInstance, typeText: String, constructorArgs: Map<String, TypedObject>, container: TypedObject?, property: String?): PartnerAnswer? {
        if (null == idnValues(type, constructorArgs)) return null
        // R8a: an owned object is looked for in the property being set; D1a: a top-level object in the whole model
        val candidates = idnCandidates(type, constructorArgs, container, property)
        return when {
            candidates.size > 1 -> PartnerAnswer.Failed(M2mTransformIssues.M2M_113_PARTNER_AMBIGUOUS, "${candidates.size} objects have the 'idn' key of the '$typeText' to enforce, so its partner is ambiguous.")
            candidates.size == 1 -> when {
                typeOf(candidates[0]).conformsTo(type) -> PartnerAnswer.Found(candidates[0])
                else -> PartnerAnswer.Failed(M2mTransformIssues.M2M_116_PARTNER_DOES_NOT_FIT, "An object of type '${typeOf(candidates[0]).typeName.value}' has the 'idn' key of the '$typeText' to enforce, but it does not fit the template.")
            }

            else -> null
        }
    }

    private fun byPivots(type: TypeInstance, typeText: String, pivotValues: Map<String, TypedObject>, fullMatch: ((TypedObject) -> Boolean)?): PartnerAnswer? {
        if (pivotValues.isEmpty()) return null
        val candidates = _objects.filter { o ->
            typeOf(o).conformsTo(type) && pivotValues.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) }
        }
        // DP53b (David 30 Dec 2026): of several pivot matches, the one that already matches the whole template is the partner (nothing changes)
        val full = if (candidates.size > 1 && null != fullMatch) candidates.filter { fullMatch(it) } else emptyList()
        return when {
            full.size == 1 -> PartnerAnswer.Found(full[0])
            candidates.size > 1 -> PartnerAnswer.Failed(
                M2mTransformIssues.M2M_113_PARTNER_AMBIGUOUS,
                "${candidates.size} objects have the pivot values of the '$typeText' to enforce, and ${if (full.isEmpty()) "none" else "${full.size}"} of them already match the whole template, so its partner is ambiguous."
            )
            candidates.size == 1 -> PartnerAnswer.Found(candidates[0])
            else -> null
        }
    }
}
