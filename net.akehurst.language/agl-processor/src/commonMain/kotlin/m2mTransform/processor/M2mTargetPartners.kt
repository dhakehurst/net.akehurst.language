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
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.reference.asm.IdentityDefinition
import net.akehurst.language.reference.asm.IdentityDefinitionKind
import net.akehurst.language.reference.asm.ObjectIdentities
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.reference.asm.QualifiedIdentity
import net.akehurst.language.reference.asm.IdentityIndex
import net.akehurst.language.reference.asm.IdentityTuple
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.agl.simple.IdentityMap
import net.akehurst.language.agl.simple.IdentitySet
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeInstance

/**
 * #93 (Part III, "Updating existing targets", decisions Q9, Q10, F13, and the repaired steps of 29 December 2026):
 * the target model of one enforce execution, the objects given in the target domain ([existingRoots]) and those built during the run.
 *
 * The partner of an object template is found by (Part III "Partner by identity", identity design v5.1 rule 11, David 31 Dec 2026):
 * 1. if the template's type has an identity definition (a references 'identify' line or 'idn' properties, Part I Definition idf): the object with the
 *    same definition and a qualified identity equal to the one the object the template would build has at its place (so in the partner of its
 *    uniqueness parent, or in the whole target if it has none), objects built earlier in the run included (Q17), all judged on the target as it is now
 *    (DP102a). Two candidates are an ERROR (parts of a shared type count as one); a partner of another runtime type than the template's type or a
 *    subtype is an ERROR with the deletion switch off, and is replaced with it on (DP99a); an identity that reads a name not resolved yet, or a
 *    lookup property that searches the target (R14, DP106a), is DP97a:
 *    a candidate from before the run at the place that already matches, else the object is built;
 * 2. if the type has no identity definition, or the object would have no identity: the relation's pivots, for the root object of a relation: the object
 *    of the template's type whose pivot properties have the pivot values.
 * Nothing found: the object is built. Objects of [existingRoots] that are never a partner are reported as unmatched (Q10, WARNING) by [unmatched].
 */
internal class M2mTargetPartners(
    val og: ObjectGraphAccessorMutator,
    val existingRoots: List<TypedObject>,
    /** the deletion switch of the run (DP99a: a partner of another runtime type can only be replaced with it on) */
    val deleteUnmatched: Boolean = false
) : TargetPartners {

    private class Place(val container: Any?, val property: String?)

    /** the objects of the model (by sameness of the untyped object) and where each is contained; null container: top level */
    private val _objects = mutableListOf<TypedObject>()
    private val _place = mutableMapOf<Key, Place>()

    /** each object's position in [_objects] */
    private val _position = mutableMapOf<Key, Int>()
    private val _existing = mutableSetOf<Key>()
    private val _matched = mutableSetOf<Key>()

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
        val known = _place[k]
        if (null != known) {
            // an object built in this run without a container (not placed yet: an object template in a constructor argument is built before its owner)
            // that is found under a container now stands there: its identity, and those of the objects under it, change and are moved in the index
            if (null == known.container && null != container && k !in _existing) {
                _place[k] = Place(container, property)
                // it is no longer a top-level object of the target
                if (_builtTopKeys.remove(k)) {
                    _builtTop.removeAll { og.untyped(it) === k.obj }
                    _placedAfterTop.add(k)
                }
                identitiesMoved(obj)
            }
            return
        }
        _place[k] = Place(container, property)
        _position[k] = _objects.size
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
    private val _builtForTopKeys = mutableSetOf<Key>()
    private val _builtForTopAt = mutableMapOf<Key, Int>()

    /** speed only ([findTop]): the objects of [_builtForTop] that are not in [_byPlainIdentity] (yet), and the others by their definition's type */
    private val _builtNotPlain = LinkedHashSet<Key>()
    private val _builtByDefinition = LinkedHashMap<Pair<Any, TypeDefinition?>, MutableList<Key>>()

    /** the group of the built object [k] in [_builtByDefinition]: the type that declares its definition [d], and its runtime type */
    private fun builtGroup(k: Key, d: IdentityDefinition): Pair<Any, TypeDefinition?> =
        Pair(d.declaringType, _builtForTopAt[k]?.let { typeOf(_builtForTop[it].first).resolvedDefinitionOrNull })

    override fun builtForTop(obj: TypedObject, owner: TypedObject?, ownerProperty: String?) {
        val k = key(obj)
        if (_builtForTopKeys.add(k)) {
            _builtForTopAt[k] = _builtForTop.size
            _builtForTop.add(Triple(obj, owner?.let { og.untyped(it) }, ownerProperty))
            val plain = _qid[k]?.let { plainKeyOf(it) }
            when (plain) {
                null -> _builtNotPlain.add(k)
                else -> _builtByDefinition.getOrPut(builtGroup(k, plain.definition)) { mutableListOf() }.add(k)
            }
        }
    }

    /** DP58e Z4: the objects that joined the input list as partners of top bindings (they were not input objects), in binding order */
    private val _joined = mutableListOf<Triple<TypedObject, Any?, String?>>()

    // --- identity design v5.1 rule 11 (Part III "Partner by identity"): identities on the target as it is now, with the owners this run knows ---

    /** the object made only to compute the identity a template's object would have, and the owner it is given (see [wantedAt]) */
    private var _scratch: Any? = null
    private var _scratchOwner: Any? = null

    /** rules 2, 3, 6 with the owners of [_place] (the target as it is now, DP102a); null if the target's accessor-mutator computes no identities */
    private val _ids: ObjectIdentities? by lazy {
        og.identitiesWithOwners(ownerOf = { o: Any -> if (o === _scratch) _scratchOwner else _place[Key(o)]?.container })
    }

    /** what the search by identity looks for: the qualified identity of the object a template would build, at a place */
    private sealed class Wanted {
        /** the type has no identity definition: pivots, or the rules for targets without identity */
        object NoDefinition : Wanted()

        /** the object would have no identity (a value, or a part of it, is \$nothing): as [NoDefinition] (#93 step 3, DP97a) */
        object NoIdentity : Wanted()

        /**
         * the identity reads a name (or holds an object whose identity reads one) that is resolved only at the end of the run, or a lookup property
         * that searches the target (R14, DP106a): DP97a
         */
        object Waiting : Wanted()

        /** the identity cannot be computed without building the object (the target's objects are not AsmStructures) */
        class NotComputable(val reason: String) : Wanted()

        class Known(val definition: IdentityDefinition, val qualified: QualifiedIdentity) : Wanted()
    }

    private fun definitionFor(type: TypeInstance): IdentityDefinition? =
        type.resolvedDefinitionOrNull?.let { td -> _ids?.definitions?.definitionFor(td) }

    /**
     * the identity the object of [type] made with [constructorArgs] would have with owner [owner] (null: none): computed on an object made only for
     * this (an AsmStructure with the constructor arguments as its properties), which nothing refers to and which is not in the target
     */
    private fun wantedAt(type: TypeInstance, constructorArgs: Map<String, TypedObject>, owner: Any?): Wanted {
        val ids = _ids ?: return Wanted.NoDefinition
        val def = definitionFor(type) ?: return Wanted.NoDefinition
        val td = type.resolvedDefinitionOrNull ?: return Wanted.NoDefinition
        val scratch = AsmStructureSimple(td.qualifiedName)
        constructorArgs.forEach { (n, v) -> scratch.setProperty(PropertyValueName(n), og.untyped(v)) }
        // DP121a (David 2 Jan 2027): an identity that reads an initialised 'val' takes the template's value (given in [constructorArgs]), else the initialiser's
        (og as? net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection)?.initialiserValuesFor(td, constructorArgs)?.forEach { (n, v) ->
            if (n !in constructorArgs) scratch.setProperty(PropertyValueName(n), og.untyped(v))
        }
        if (og.typeFor(scratch, StdLibDefault.NothingType).resolvedDefinitionOrNull !== td) {
            return Wanted.NotComputable("objects of '${td.qualifiedName.value}' in the target are not AsmStructures, so the identity cannot be computed before the object is built")
        }
        _scratch = scratch
        _scratchOwner = owner
        val lookupsBefore = og.lookupReadCount
        return try {
            val id = ids.computeWith(scratch, def, ObjectIdentities.Moment.END_OF_STEP)
            when {
                // R14, DP106a (David 1 Jan 2027): an identity that reads a lookup property searching the target is treated as DP97a with DP103a
                og.lookupReadCount != lookupsBefore -> Wanted.Waiting
                else -> when (id) {
                    is ObjectIdentity.Known -> Wanted.Known(def, id.qualified)
                    ObjectIdentity.Waiting -> Wanted.Waiting
                    ObjectIdentity.None -> Wanted.NoIdentity
                }
            }
        } finally {
            _scratch = null
            _scratchOwner = null
        }
    }

    /**
     * the qualified identities of the objects of [_objects], computed once each: an object's identity reads only values fixed at its construction
     * (rule 3) and its owners, and an object's place in [_place] is recorded once, when it is added (a write that would move an owned object is the Z5
     * ERROR); an identity that waits (it reads a reference not resolved yet) is computed again at the next search
     */
    private val _qid = mutableMapOf<Key, QualifiedIdentity?>()

    /** the identity index (Part D, over the kotlinx ReferenceStore) of the target's objects with a known identity; each object is its own entry set */
    private val _byQid = IdentityIndex()

    /**
     * speed only: the same objects under their identity without the uniqueness parent (definition and identity), for identities made only of
     * names, numbers, booleans and tuples or lists of these: such an identity is the same at every place, so an object that has, at its own place,
     * the identity a template's object would have there has this key too ([findTop])
     */
    private val _byPlainIdentity = IdentityIndex()
    private var _indexed = 0
    private val _waitingIdentity = mutableListOf<TypedObject>()

    /** the objects whose identity holds another object (by its qualified identity): it changes when that object's identity changes */
    private val _holdingIdentity = mutableSetOf<Key>()

    private fun isPlain(v: Any?): Boolean = when (v) {
        is String, is Boolean, is Char, is Number -> true
        is List<*> -> v.all { isPlain(it) }
        is IdentityTuple -> v.fields.values.all { isPlain(it) }
        else -> false
    }

    private fun plainKeyOf(q: QualifiedIdentity): QualifiedIdentity? = if (isPlain(q.identity)) QualifiedIdentity(null, q.definition, q.identity) else null

    private fun indexOne(ids: ObjectIdentities, o: TypedObject) {
        val k = key(o)
        val lookupsBefore = og.lookupReadCount
        val computed = ids.compute(k.obj, ObjectIdentities.Moment.END_OF_STEP)
        // R14, DP106a: an identity that reads a lookup of the target is known only at DP94a: it waits, as one that reads an unresolved name
        when (val id = if (og.lookupReadCount != lookupsBefore) ObjectIdentity.Waiting else computed) {
            is ObjectIdentity.Known -> {
                _qid[k] = id.qualified
                _byQid.setSentence(k, listOf(Pair(o, id.qualified)))
                when (val plain = plainKeyOf(id.qualified)) {
                    null -> {
                        _byPlainIdentity.clearSentence(k)
                        _holdingIdentity.add(k)
                        if (k in _builtForTopKeys) _builtNotPlain.add(k)
                    }

                    else -> {
                        _byPlainIdentity.setSentence(k, listOf(Pair(o, plain)))
                        _holdingIdentity.remove(k)
                        if (k in _builtForTopKeys && _builtNotPlain.remove(k)) _builtByDefinition.getOrPut(builtGroup(k, plain.definition)) { mutableListOf() }.add(k)
                    }
                }
            }

            ObjectIdentity.Waiting -> {
                forgetIdentity(k)
                _waitingIdentity.add(o)
            }

            ObjectIdentity.None -> {
                forgetIdentity(k)
                _qid[k] = null
            }
        }
    }

    private fun forgetIdentity(k: Key) {
        _qid[k]?.let { q -> if (k in _builtForTopKeys) _builtByDefinition[builtGroup(k, q.definition)]?.remove(k) }
        if (k in _builtForTopKeys) _builtNotPlain.add(k)
        _qid.remove(k)
        _byQid.clearSentence(k)
        _byPlainIdentity.clearSentence(k)
        _holdingIdentity.remove(k)
    }

    /**
     * [obj] was placed: the identities of it and of the objects under it (their uniqueness parents are at or under it), and of the objects whose identity
     * holds another object, are computed again at the next search (an object keeps its place in the order of the index)
     */
    private fun identitiesMoved(obj: TypedObject) {
        val again = mutableListOf<TypedObject>()
        val seen = mutableSetOf<Key>()
        fun under(o: TypedObject) {
            if (og.isNothing(o)) return
            val k = key(o)
            if (seen.add(k).not() || k !in _position) return
            again.add(o)
            val type = typeOf(o)
            if (type.resolvedDefinitionOrNull !is StructuredType) return
            AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
                val v = quietGet(o, p.name.value)
                when {
                    og.isNothing(v) -> Unit
                    v.type.isCollection -> og.forEachIndexed(v) { _, el -> under(el) }
                    else -> under(v)
                }
            }
        }
        under(obj)
        _holdingIdentity.toList().forEach { k -> _position[k]?.let { again.add(_objects[it]) } }
        // only those indexed already; the others are indexed at the next search anyway
        again.filter { o -> _position[key(o)]!! < _indexed }.distinctBy { key(it) }.forEach { o ->
            val k = key(o)
            forgetIdentity(k)
            if (_waitingIdentity.none { key(it) == k }) _waitingIdentity.add(o)
        }
    }

    private fun syncIdentities() {
        val ids = _ids ?: return
        fun indexOne(o: TypedObject) = indexOne(ids, o)
        while (_indexed < _objects.size) indexOne(_objects[_indexed++])
        if (_waitingIdentity.isNotEmpty()) {
            val l = _waitingIdentity.toList()
            _waitingIdentity.clear()
            l.forEach { indexOne(it) }
        }
    }

    /** the qualified identity of the target object [obj] now, null if it has none (or it is not known yet) */
    private fun qualifiedIdentityOf(obj: TypedObject): QualifiedIdentity? {
        syncIdentities()
        val k = key(obj)
        return when {
            _qid.containsKey(k) -> _qid[k]
            else -> (_ids?.compute(k.obj, ObjectIdentities.Moment.END_OF_STEP) as? ObjectIdentity.Known)?.qualified
        }
    }

    private fun hasDefinition(obj: TypedObject, def: IdentityDefinition): Boolean =
        _ids?.definitionOf(og.untyped(obj))?.let { it.sameAs(def) } == true

    /** rule 8 (recheck B10): parts of one shared object (same runtime type, shared) count as one: a part that [prefer]s first, else the first part */
    private fun sharedPartsAsOne(found: List<TypedObject>, prefer: ((TypedObject) -> Boolean)?): List<TypedObject> {
        val defs = _ids?.definitions ?: return found
        val result = mutableListOf<TypedObject>()
        val groups = found.groupBy { typeOf(it).resolvedDefinitionOrNull?.takeIf { t -> defs.isShared(t) } ?: Key(og.untyped(it)) }
        found.forEach { o ->
            val t = typeOf(o).resolvedDefinitionOrNull?.takeIf { defs.isShared(it) }
            when {
                null == t -> result.add(o)
                result.any { typeOf(it).resolvedDefinitionOrNull === t } -> Unit
                else -> {
                    val parts = groups[t] ?: listOf(o)
                    result.add(prefer?.let { p -> parts.firstOrNull { p(it) } } ?: parts.first())
                }
            }
        }
        return result
    }

    /**
     * DP99a (David 31 Dec 2026): the answer when the only partner by identity [found] is not of the template's type or a subtype of it. Switch off: an
     * ERROR. Switch on: it is replaced, unless it stands where it could not be taken out as an extra is (a 'val' or non-nullable single property of its
     * owner, or an association end that unlinking would change): then an ERROR, found here, before anything is built.
     */
    private fun otherRuntimeType(found: TypedObject, type: TypeInstance, typeText: String, wanted: Wanted.Known): PartnerAnswer {
        val what = "The object of type '${typeOf(found).typeName.value}' with the identity '${wanted.qualified}' is the partner of the '$typeText' to enforce, but its type is not '$typeText' or a subtype of it"
        if (deleteUnmatched.not()) return PartnerAnswer.Failed(M2mTransformIssues.M2M_116_PARTNER_DOES_NOT_FIT, "$what, and the deletion switch is off, so it cannot be replaced.")
        fixedHoldOf(found)?.let { k ->
            val other = k.other?.let { "the '${typeOf(it).typeName.value}'" } ?: "another object"
            val where = when (k.reason) {
                M2mUnmatchedTargets.KeptReason.LINK_NOT_REMOVABLE -> "$other is linked to it at an association end that cannot be changed"
                else -> "$other holds it in a 'val' or non-nullable single-valued property"
            }
            return PartnerAnswer.Failed(M2mTransformIssues.M2M_140_PARTNER_NOT_REPLACEABLE, "$what, and it cannot be replaced: $where.")
        }
        // DP114 review A3: the place of the old object must admit the new object's type (the new object is to stand there)
        _place[key(found)]?.let { pl ->
            val ownerU = pl.container ?: return@let
            val property = pl.property ?: return@let
            val ownerType = og.typeFor(ownerU, StdLibDefault.AnyType)
            val decl = AssociationEnds.allProperty(ownerType).firstOrNull { it.name.value == property } ?: return@let
            val placeType = if (decl.typeInstance.isCollection) decl.typeInstance.typeArguments.firstOrNull()?.type ?: return@let else decl.typeInstance
            if (type.conformsTo(placeType.notNullable()).not()) return PartnerAnswer.Failed(
                M2mTransformIssues.M2M_140_PARTNER_NOT_REPLACEABLE,
                "$what, and it cannot be replaced: it stands in '$property' of the '${ownerType.typeName.value}', whose type '${placeType.typeName.value}' does not admit a '$typeText'."
            )
        }
        return PartnerAnswer.Replace(found)
    }

    /**
     * DP99a: as [M2mUnmatchedTargets.fixedHold] on the target now, found from [obj] alone (speed only: that builds the model of the whole target, once
     * per replacement): held by its owner in a 'val' or 'idn' property or a single-valued property that is not nullable, or linked to an object whose
     * opposite end unlinking would change (a 'val' end, an end read by a key, a non-nullable single end; a link held by a written name is not fixed)
     */
    private fun fixedHoldOf(obj: TypedObject): M2mUnmatchedTargets.Kept? {
        _place[key(obj)]?.let { pl ->
            val ownerU = pl.container ?: return@let
            val property = pl.property ?: return@let
            val owner = typedOf(ownerU) ?: return@let
            val decl = AssociationEnds.allProperty(typeOf(owner)).firstOrNull { it.name.value == property } ?: return@let
            val v = quietGet(owner, property)
            val collection = og.isNothing(v).not() && v.type.isCollection
            if (decl.isReadOnly || decl.isIdentity || (collection.not() && decl.typeInstance.isNullable.not())) {
                return M2mUnmatchedTargets.Kept(obj, M2mUnmatchedTargets.KeptReason.HELD_BY_VAL_OR_NOT_NULLABLE, owner)
            }
        }
        val br = og as? net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection ?: return null
        val type = typeOf(obj)
        if (type.resolvedDefinitionOrNull !is StructuredType) return null
        AssociationEnds.allProperty(type).filter { it.isStored && it.isPrimitive.not() }.forEach { q ->
            val opp = AssociationEnds.oppositeOf(type, q.name.value) ?: return@forEach
            val links = br.linksAt(obj, q.name.value) ?: return@forEach
            links.forEach { (y, _) ->
                val yT = og.toTypedObject(y, StdLibDefault.AnyType)
                val yDecl = AssociationEnds.allProperty(typeOf(yT)).firstOrNull { it.name.value == opp } ?: return@forEach
                if (yDecl.isComposite || yDecl.isStored.not()) return@forEach
                val written = br.linksAt(yT, opp)?.firstOrNull { it.first === og.untyped(obj) }?.second ?: return@forEach
                val single = yDecl.typeInstance.isCollection.not()
                val fixed = yDecl.isReadOnly || br.isEndReadByKey(yT, opp) || (single && yDecl.typeInstance.isNullable.not())
                if (written.not() && fixed) return M2mUnmatchedTargets.Kept(obj, M2mUnmatchedTargets.KeptReason.LINK_NOT_REMOVABLE, yT)
            }
        }
        return null
    }

    // --- DP99a (Part III "Partner by identity", David 31 Dec 2026): a partner of another runtime type is replaced (deletion switch on) ---

    /** old object -> the object that replaces it, in the order of replacement */
    private val _replaced = mutableMapOf<Key, Pair<TypedObject, TypedObject>>()

    /** whether [obj] was replaced (it is not there for owners, parents, identities, partner searches, duplicates and matching) */
    fun isReplaced(obj: TypedObject): Boolean = key(obj) in _replaced

    override fun replaced(old: TypedObject, new: TypedObject) {
        _replaced[key(old)] = Pair(old, new)
        // the place the old object counts at: for an object that replaced another (a chain, A4), the place of that one
        val earlier = _replacementOrder.lastOrNull { og.untyped(it.new) === og.untyped(old) }
        val pl = _place[key(old)]
        val container = if (null != earlier) earlier.container else pl?.container
        val property = if (null != earlier) earlier.property else pl?.property
        val index = earlier?.index ?: indexAt(container, property, old)
        _replacementOrder.add(Replacement(old, new, container, property, index, linksUnder(old)))
        // DP115a, A9: while replaced, neither it nor anything under it is found or given another owned place
        og.markReplaced(old, true)
        subtreeOf(old).forEach { _hidden.add(key(it)) }
    }

    /** the replaced objects with the objects that replace them (at the end of a chain, A4) */
    fun replacements(): List<Pair<TypedObject, TypedObject>> = _replaced.values.map { (o, n) -> Pair(o, finalOf(n)) }

    /** [obj], or the object that replaces it, at the end of a chain of replacements */
    private fun finalOf(obj: TypedObject): TypedObject {
        var o = obj
        var n = 0
        while (n++ < 1000) o = _replaced[key(o)]?.second ?: return o
        return o
    }

    /** the top-level objects of the target now: the given ones (a replaced one by the object that replaces it) and those built without a container */
    fun currentRoots(): List<TypedObject> = (existingRoots.map { o -> finalOf(o) } + _builtTop).distinctBy { key(it) }

    private fun typedOf(u: Any): TypedObject? = _objects.firstOrNull { og.untyped(it) === u }

    // --- DP114a, DP115a, DP116a (David 1 January 2027; Part III "Partner by identity", DP114 review A3-A9, W1-W4, sentence check S1-S6, T1) ---

    /** a link of an object under a replaced object when it was marked (DP116a): end [property] of [holder] holds [element] (its stored form) at [index], linking [target], which holds [holder] at its single opposite end [opposite] */
    private class MarkedLink(val holder: TypedObject, val property: String, val target: Any, val element: Any, val index: Int, val opposite: String)

    /**
     * a replacement (DP99a), in the order made: the place the old object counts at when it is marked (owner and property, null owner: a root), its
     * position there (-1 if not in a collection), and the links under it that a write for the new object could take (DP116a)
     */
    private class Replacement(val old: TypedObject, val new: TypedObject, val container: Any?, val property: String?, val index: Int, val links: List<MarkedLink>)

    private val _replacementOrder = mutableListOf<Replacement>()

    /** A9: the replaced objects and everything under them when they were marked */
    private val _hidden = mutableSetOf<Key>()

    /** the objects built in this run without a container that were placed later (Part III: "a root before it was put there", A5) */
    private val _placedAfterTop = mutableSetOf<Key>()

    /** A9: whether [obj] is replaced, or was under a replaced object when it was marked: no partner search finds it */
    fun isHidden(obj: TypedObject): Boolean = _hidden.isNotEmpty() && key(obj) in _hidden

    /** [obj] and the objects under it, by the owning properties and owning ends it holds now */
    private fun subtreeOf(obj: TypedObject): List<TypedObject> {
        val result = mutableListOf<TypedObject>()
        val seen = IdentitySet<Any>()
        fun visit(o: TypedObject) {
            if (og.isNothing(o) || seen.add(og.untyped(o)).not()) return
            result.add(o)
            val type = typeOf(o)
            if (type.resolvedDefinitionOrNull !is StructuredType) return
            AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
                val v = quietGet(o, p.name.value)
                when {
                    og.isNothing(v) -> Unit
                    v.type.isCollection -> og.forEachIndexed(v) { _, el -> visit(el) }
                    else -> visit(v)
                }
            }
        }
        visit(obj)
        return result
    }

    /** the position of [obj] in the collection at [property] of [container], -1 if it is not in one */
    private fun indexAt(container: Any?, property: String?, obj: TypedObject): Int {
        val owner = container?.let { typedOf(it) } ?: return -1
        val v = quietGet(owner, property ?: return -1)
        if (og.isNothing(v) || v.type.isCollection.not()) return -1
        var at = -1
        og.forEachIndexed(v) { i, el -> if (at < 0 && og.untyped(el) === og.untyped(obj)) at = i }
        return at
    }

    /** DP116a: the links of [old] and of the objects under it whose opposite end is single-valued (a write at the opposite end can take them) */
    private fun linksUnder(old: TypedObject): List<MarkedLink> {
        val br = og as? net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection ?: return emptyList()
        val result = mutableListOf<MarkedLink>()
        subtreeOf(old).forEach { x ->
            val type = typeOf(x)
            if (type.resolvedDefinitionOrNull !is StructuredType) return@forEach
            AssociationEnds.allProperty(type).filter { it.isStored && it.isPrimitive.not() }.forEach { p ->
                val name = p.name.value
                val opposite = AssociationEnds.oppositeOf(type, name) ?: return@forEach
                val els = br.endElementsAt(x, name) ?: return@forEach
                els.forEachIndexed { i, el ->
                    val target = net.akehurst.language.expressions.processor.AssociationTwoWay.targetOf(el) ?: return@forEachIndexed
                    val targetT = og.toTypedObject(target, StdLibDefault.AnyType)
                    if (br.isSingleEnd(targetT, opposite) == true) result.add(MarkedLink(x, name, target, el!!, i, opposite))
                }
            }
        }
        return result
    }

    /**
     * DP99a: the object that replaces each replaced object stands at its place: in its owner's property (in an ordered collection at its position,
     * the replacing object taken from where the binding put it in the same collection); a replaced top-level object is swapped in the result by the
     * caller ([currentRoots]). In a chain (A4) each replacement is placed where the previous one put its object.
     */
    fun placeReplacements() {
        _replacementOrder.forEach { r ->
            val ownerU = r.container ?: return@forEach
            val property = r.property ?: return@forEach
            val owner = typedOf(ownerU) ?: return@forEach
            val (gone, comes) = Pair(r.old, r.new)
            val v = quietGet(owner, property)
            when {
                og.isNothing(v) -> Unit
                v.type.isCollection -> {
                    val els = mutableListOf<TypedObject>()
                    og.forEachIndexed(v) { _, el -> els.add(el) }
                    val iGone = els.indexOfFirst { og.untyped(it) === og.untyped(gone) }
                    if (iGone < 0) return@forEach
                    val iComes = els.indexOfFirst { og.untyped(it) === og.untyped(comes) }
                    els[iGone] = comes
                    if (iComes >= 0) els.removeAt(iComes)
                    og.setProperty(owner, property, og.createCollection(v.type, els))
                }

                og.untyped(v) === og.untyped(gone) -> og.setProperty(owner, property, comes)
                else -> Unit
            }
        }
    }

    /**
     * DP114a (David 1 January 2027, 19:24 CET), with DP116a and DP114 review A4-A8, sentence check S1-S6, T1: every replacement of the run is undone
     * (the replaced object is not deleted: the run has an ERROR, the test of the replacement failed, or the end re-check reported something); all or
     * nothing (W4), in the reverse of the order made (A4), each completely before the next, in four steps:
     * (1) the old object takes its place again, whatever stands there (in an ordered collection at the new object's position, else at its old one,
     *     at most the end; a root is a root again); another object displaced from a single place is named in the ERROR;
     * (2) the objects under the new one that the run did not build, or that were roots before they were put there, are taken out (with what is under
     *     them) and stay in the result as before (A5); the new object and the rest under it leave the result;
     * (3) the holdings of what leaves the result by objects of the result are released ([releaseHoldingsOf]);
     * (4) DP116a: each link of the old object, or of an object under it now, that a write for the new object (or something under it) took away is
     *     given back, with its stored form and positions; not where that end has since been given another object or a test of the write fails: those
     *     are named in the ERROR, except a link of or to an object that leaves the result in a later undo of the chain (T1).
     * [report] gets the ERROR's text, if there is one. Returns what left the result (for the trace entries, A7, and rule 10 again).
     */
    fun undoReplacements(report: (message: String) -> Unit): List<TypedObject> {
        val order = _replacementOrder.toList()
        _replacementOrder.clear()
        if (order.isEmpty()) {
            _replaced.clear()
            return emptyList()
        }
        val br = og as? net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
        val problems = mutableListOf<String>()
        val allGone = mutableListOf<TypedObject>()
        val goneKeys = mutableSetOf<Key>()
        // T1: for each object under a new object now, the last replacement (in the order made) that brings it; it leaves in that undo or earlier
        val leavesIn = mutableMapOf<Key, Int>()
        order.forEachIndexed { j, r -> subtreeOf(r.new).forEach { leavesIn[key(it)] = j } }
        for (i in order.indices.reversed()) {
            val r = order[i]
            og.markReplaced(r.old, false)
            val newKeys = subtreeOf(r.new).map { key(it) }.toSet()
            val oldNow = subtreeOf(r.old).map { key(it) }.toSet()
            fun oppositeObjects(l: MarkedLink): List<Any> = br?.endElementsAt(og.toTypedObject(l.target, StdLibDefault.AnyType), l.opposite)
                ?.mapNotNull { net.akehurst.language.expressions.processor.AssociationTwoWay.targetOf(it) } ?: emptyList()
            // DP116a: the links that a write for the new object took away, found before anything changes
            val taken = r.links.filter { l ->
                key(l.holder) in oldNow && oppositeObjects(l).let { objs -> objs.none { it === og.untyped(l.holder) } && objs.any { Key(it) in newKeys } }
            }
            // (1)
            placeBack(r)?.let { problems.add(it) }
            _replaced.remove(key(r.old))
            // the objects that leave the result in a later undo of the chain (T1)
            fun leavesLater(k: Key) = leavesIn[k]?.let { it < i } == true
            // (2)
            takeOutKept(r.new)
            val gone = subtreeOf(r.new)
            _withdrawn.add(r.new)
            // (3) (speed only: the release is made once, after the last undo; until then an end that holds an object that leaves the result counts as
            // released, so (4) gives the link back over it, and the two-way write unlinks that object, as the release would)
            allGone.addAll(gone)
            gone.forEach { goneKeys.add(key(it)) }
            // (4)
            taken.forEach { l ->
                val exempt = leavesLater(key(l.holder)) || leavesLater(Key(l.target))
                val holderText = "'${typeOf(l.holder).typeName.value}'"
                val targetText = "'${typeNameOfU(l.target)}'"
                val objs = oppositeObjects(l).filter { Key(it) !in goneKeys }
                val other = objs.firstOrNull { it !== og.untyped(l.holder) }
                when {
                    objs.any { it === og.untyped(l.holder) } -> Unit
                    null != other -> if (exempt.not()) problems.add(
                        "the link at '${l.property}' of the $holderText to the $targetText is not given back: the $targetText has since been given the '${typeNameOfU(other)}' at '${l.opposite}'"
                    )

                    null == br -> Unit
                    else -> {
                        val ok = quietly { br.giveLinkBack(l.holder, l.property, l.element, l.target, l.index, 0) }
                        if (ok.not() && exempt.not()) problems.add("the link at '${l.property}' of the $holderText to the $targetText is not given back: giving it back fails a test of the write")
                    }
                }
            }
        }
        releaseHoldingsOf(allGone)
        _replaced.clear()
        _hidden.clear()
        if (problems.isNotEmpty()) report("The replacement is undone, but not completely: ${problems.joinToString("; ")}.")
        return allGone
    }

    private fun typeNameOfU(u: Any): String = og.typeFor(u, StdLibDefault.AnyType).typeName.value

    /** runs [body] as a look only: the issues it raises are dropped */
    private inline fun <T> quietly(body: () -> T): T {
        val before = og.issues.all.toSet()
        try {
            return body()
        } finally {
            LanguageIssueKind.entries.forEach { k -> og.issues.dropIssuesRaisedSince(k, before) }
        }
    }

    /** DP114a step (1) for [r]: the old object at its place again; the text naming an object other than the new one that is displaced, or null */
    private fun placeBack(r: Replacement): String? {
        val ownerU = r.container ?: return null
        val property = r.property ?: return null
        val owner = typedOf(ownerU) ?: return null
        val old = r.old
        val v = quietGet(owner, property)
        return when {
            og.isNothing(v) -> {
                og.setProperty(owner, property, old)
                null
            }

            v.type.isCollection -> {
                val els = mutableListOf<TypedObject>()
                og.forEachIndexed(v) { _, el -> els.add(el) }
                if (els.any { og.untyped(it) === og.untyped(old) }) return null
                val iNew = els.indexOfFirst { og.untyped(it) === og.untyped(r.new) }
                when {
                    iNew >= 0 -> els[iNew] = old
                    else -> els.add(r.index.coerceIn(0, els.size), old)
                }
                og.setProperty(owner, property, og.createCollection(v.type, els))
                null
            }

            og.untyped(v) === og.untyped(old) -> null
            og.untyped(v) === og.untyped(r.new) -> {
                og.setProperty(owner, property, old)
                null
            }

            else -> {
                og.setProperty(owner, property, old)
                "the '${typeOf(v).typeName.value}' that stood in '$property' of the '${typeOf(owner).typeName.value}' is displaced by the '${typeOf(old).typeName.value}' that takes its place again"
            }
        }
    }

    /**
     * DP114a step (2), A5: the objects under [new] that the run did not build, or that were roots before they were put there, are taken out of their
     * places (with what is under them); they stay in the result as before
     */
    private fun takeOutKept(new: TypedObject) {
        fun visit(o: TypedObject) {
            val type = typeOf(o)
            if (type.resolvedDefinitionOrNull !is StructuredType) return
            AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
                val name = p.name.value
                val v = quietGet(o, name)
                when {
                    og.isNothing(v) -> Unit
                    v.type.isCollection -> {
                        val els = mutableListOf<TypedObject>()
                        og.forEachIndexed(v) { _, el -> els.add(el) }
                        val (out, stay) = els.partition { isKeptUnder(it) }
                        stay.forEach { visit(it) }
                        if (out.isNotEmpty()) og.setProperty(o, name, og.createCollection(v.type, stay))
                    }

                    isKeptUnder(v) -> if (p.typeInstance.isNullable) og.setProperty(o, name, og.nothing())
                    else -> visit(v)
                }
            }
        }
        visit(new)
    }

    private fun isKeptUnder(o: TypedObject): Boolean = key(o).let { k -> k in _existing || k in _placedAfterTop }

    /**
     * DP114a (David 1 Jan 2027, Part III after DP99a): the objects [gone] built to replace others, with everything under them, are held by no object
     * of the result; every holding of them by an object of the result is released as in Part I's release of old objects: a name that found one is
     * made unresolved again; a holding with no text is removed: unlinked at an association end, taken out of a collection, \$nothing in a nullable
     * single property, a failed reference in a non-nullable one (recheck K9, K13)
     */
    private fun releaseHoldingsOf(gone: List<TypedObject>) {
        val goneSet = IdentitySet<Any>()
        fun close(o: TypedObject) {
            if (og.isNothing(o) || goneSet.add(og.untyped(o)).not()) return
            val type = typeOf(o)
            if (type.resolvedDefinitionOrNull !is StructuredType) return
            AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
                val v = quietGet(o, p.name.value)
                when {
                    og.isNothing(v) -> Unit
                    v.type.isCollection -> og.forEachIndexed(v) { _, el -> close(el) }
                    else -> close(v)
                }
            }
        }
        gone.forEach { close(it) }
        if (gone.isEmpty()) return
        fun isGone(x: Any?): Boolean = null != x && goneSet.contains(x)
        val byReflection = og as? net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
        val visited = IdentitySet<Any>()
        fun visit(o: TypedObject) {
            if (og.isNothing(o) || isGone(og.untyped(o)) || visited.add(og.untyped(o)).not()) return
            val type = typeOf(o)
            if (type.resolvedDefinitionOrNull !is StructuredType) return
            AssociationEnds.allProperty(type).filter { it.isStored }.forEach { p ->
                val name = p.name.value
                if (p.isComposite) {
                    val v = quietGet(o, name)
                    when {
                        og.isNothing(v) -> Unit
                        v.type.isCollection -> og.forEachIndexed(v) { _, el -> visit(el) }
                        else -> visit(v)
                    }
                    return@forEach
                }
                if (p.isPrimitive) return@forEach
                byReflection?.linksAt(o, name)?.let { links ->
                    links.filter { isGone(it.first) }.forEach { (target, _) -> byReflection.unlink(o, name, target) }
                    return@forEach
                }
                val u = og.untyped(o)
                val raw = (u as? net.akehurst.language.asm.api.AsmStructure)?.getPropertyOrNull(PropertyValueName(name))
                fun released(el: Any?): Boolean = when (el) {
                    is net.akehurst.language.asm.api.AsmReference -> {
                        if (isGone(el.value)) el.resetResolution()
                        false
                    }
                    else -> isGone(el)
                }
                when {
                    null != raw && raw is List<*> -> {
                        val kept = raw.filterNot { released(it) }
                        if (kept.size != raw.size) og.setProperty(o, name, og.createCollection(quietGet(o, name).type, kept.map { og.toTypedObject(it!!, StdLibDefault.AnyType) }))
                    }
                    null != raw -> if (released(raw)) when {
                        p.typeInstance.isNullable -> og.setProperty(o, name, og.nothing())
                        else -> (u as? AsmStructureSimple)?.setProperty(PropertyValueName(name), net.akehurst.language.asm.simple.AsmReferenceSimple("", null).also { it.resolutionFailed() })
                    }
                    else -> {
                        val v = quietGet(o, name)
                        when {
                            og.isNothing(v) -> Unit
                            v.type.isCollection -> {
                                val els = mutableListOf<TypedObject>()
                                var changed = false
                                og.forEachIndexed(v) { _, el -> if (isGone(og.untyped(el))) changed = true else els.add(el) }
                                if (changed) og.setProperty(o, name, og.createCollection(v.type, els))
                            }
                            isGone(og.untyped(v)) && p.typeInstance.isNullable -> og.setProperty(o, name, og.nothing())
                            else -> Unit
                        }
                    }
                }
            }
        }
        currentRoots().filterNot { isGone(og.untyped(it)) }.forEach { visit(it) }
    }

    private val _withdrawn = mutableListOf<TypedObject>()

    /** DP99a: the objects built to replace others whose replacement failed: they are not in the model */
    fun withdrawn(): List<TypedObject> = _withdrawn.toList()

    /**
     * DP99a, after all units: the condition for each replaced object: no other binding relates to it, and nothing kept refers to it or contains a
     * partner inside it (E4, V5, with what it contains, judged on the target with the replacing objects at their places). [report] gets the ERROR of
     * each replacement whose condition fails; the outcome deletes the replaced objects when they all hold ([M2mUnmatchedTargets.apply]), null if any fails.
     */
    fun testReplacements(report: (message: String) -> Unit): Pair<M2mUnmatchedTargets, M2mUnmatchedTargets.Outcome>? {
        if (_replaced.isEmpty()) return null
        val olds = _replaced.values.map { it.first }
        val model = M2mUnmatchedTargets(og, currentRoots() + olds) { o -> isReplaced(o).not() && isMatchedOrBuilt(o) }
        val outcome = model.outcome(olds.map { M2mUnmatchedTargets.Candidate(it, null, null, -1) })
        var ok = true
        _replaced.values.forEach { (old, new) ->
            val what = "The '${typeOf(old).typeName.value}' replaced by the new '${typeOf(new).typeName.value}' (its partner by identity is of another type)"
            val kept = outcome.kept.firstOrNull { og.untyped(it.obj) === og.untyped(old) }
            val why = when {
                key(old) in _matched -> "another binding relates to it; let the special rule extend the general one"
                null == kept -> null
                else -> {
                    val other = kept.other?.let { "the '${typeOf(it).typeName.value}'" } ?: "another object"
                    when (kept.reason) {
                        M2mUnmatchedTargets.KeptReason.CONTAINS_PARTNER -> "it contains $other, which another binding relates to"
                        M2mUnmatchedTargets.KeptReason.LINK_NOT_REMOVABLE -> "$other is linked to it at an association end that cannot be changed"
                        else -> "$other, which is kept, refers to it"
                    }
                }
            }
            if (null != why) {
                ok = false
                report("$what cannot be deleted: $why. Nothing is deleted and it stays at its place.")
            }
        }
        return if (ok) Pair(model, outcome) else null
    }

    /** the candidates with [wanted]'s definition and qualified identity, among [among] (the target as it is now, objects built in this run included, Q17) */
    private fun withIdentity(wanted: Wanted.Known, among: List<TypedObject>): List<TypedObject> = when {
        among === _objects -> {
            syncIdentities()
            _byQid.objectsFor(wanted.qualified).map { it as TypedObject }.filter { o -> isHidden(o).not() && hasDefinition(o, wanted.definition) }
        }

        else -> among.filter { o -> isHidden(o).not() && hasDefinition(o, wanted.definition) && qualifiedIdentityOf(o) == wanted.qualified }
    }

    override fun findTop(
        type: TypeInstance, constructorArgs: Map<String, TypedObject>, owner: TypedObject?, ownerProperty: String?, pivotValues: Map<String, TypedObject>,
        matchesBefore: (TypedObject) -> Boolean, matchesNow: (TypedObject) -> Boolean, whereHoldsBefore: ((TypedObject) -> Boolean)?
    ): PartnerAnswer {
        val typeText = type.typeName.value
        val ownerU = owner?.let { og.untyped(it) }
        fun samePlace(o: Any?, p: String?) = o === ownerU && (null == ownerU || null == p || null == ownerProperty || p == ownerProperty)
        val def = definitionFor(type)
        val wanted = wantedAt(type, constructorArgs, ownerU)
        // a 'globally-identify' identity does not depend on the place (Part III, Candidates)
        val global = IdentityDefinitionKind.GLOBAL == def?.kind
        val keyed = null != def || pivotValues.isNotEmpty()
        // Z3: the input objects as the list was before the run, as they were then; if the template gives the owner, only those in it
        val before = existingRoots.filter { o -> isHidden(o).not() && typeOf(o).conformsTo(type) && (null == ownerU || containerBefore(o) === ownerU) }
        // Z3: objects built in this run (or joined by Z4) only for the same own place, and never for a type without identity or pivots;
        // for a type with an identity definition rule 11 decides (identity at each candidate's own place)
        val beforeKeys = before.mapTo(mutableSetOf()) { key(it) }
        fun isBuiltCandidate(o: TypedObject, ow: Any?, p: String?) = (null != def || samePlace(ow, p)) && typeOf(o).conformsTo(type) && key(o) !in beforeKeys
        val built by lazy { if (keyed.not()) emptyList() else (_builtForTop + _joined).filter { (o, ow, p) -> isBuiltCandidate(o, ow, p) }.map { it.first } }
        // speed only: the entries of [built] whose object is one of [objs], in the same order (a built object that also joined is there twice, as in [built])
        fun builtAmong(objs: Collection<Key>): List<TypedObject> {
            val at = mutableListOf<Pair<Int, TypedObject>>()
            objs.forEach { k -> _builtForTopAt[k]?.let { i -> _builtForTop[i].let { (o, ow, p) -> if (isBuiltCandidate(o, ow, p)) at.add(Pair(i, o)) } } }
            _joined.forEachIndexed { i, (o, ow, p) -> if (key(o) in objs && isBuiltCandidate(o, ow, p)) at.add(Pair(_builtForTop.size + i, o)) }
            return at.sortedBy { it.first }.map { it.second }
        }
        // speed only: an identity made only of plain values (names, numbers, booleans, tuples and lists of these) is the same at every place, so the
        // objects that have, at their own place, the identity the new object would have there are among those with it in [_byPlainIdentity]
        val plain = if (null == def) null else (wanted as? Wanted.Known)?.let { plainKeyOf(it.qualified) }
        val plainHits: List<TypedObject> by lazy {
            syncIdentities()
            _byPlainIdentity.objectsFor(plain!!).map { it as TypedObject }
        }
        // Z2 (1): a candidate that already matches the whole template; several (DP57a): one whose 'where' calls already hold, judged before
        // the run, else the first in the order of the input list
        // speed only: a built object that matches the whole template has the template's constructor values, so those that differ in a primitive
        // constructor value are not matched (their template match would read every value of the template again, lookups included)
        val primitiveArgs = constructorArgs.filterValues { v -> og.untyped(v).let { it is net.akehurst.language.asm.api.AsmPrimitive || it is String || it is Number || it is Boolean } }
        fun argsAgree(o: TypedObject) = primitiveArgs.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) }
        // speed only: where the identity reads only properties of the object that are constructor values of the template (rule 3), a built object with
        // the same definition that matches the whole template has these values, so its plain identity; those not in [_byPlainIdentity] and those with
        // another definition are tried as they are
        val byValues = null != plain && def!!.readProperties.all { constructorArgs.containsKey(it) }
        val td = type.resolvedDefinitionOrNull
        val builtToMatch: () -> List<TypedObject> = when {
            byValues -> {
                {
                    val ks = LinkedHashSet<Key>()
                    plainHits.forEach { ks.add(key(it)) }
                    ks.addAll(_builtNotPlain)
                    _builtByDefinition.forEach { (t, l) ->
                        val (declaring, runtime) = t
                        if (declaring !== def.declaringType && (null == runtime || null == td || runtime.conformsTo(td))) ks.addAll(l)
                    }
                    _joined.forEach { ks.add(key(it.first)) }
                    builtAmong(ks)
                }
            }

            else -> { { built } }
        }
        val matching = before.filter { matchesBefore(it) }.ifEmpty { builtToMatch().filter { argsAgree(it) && matchesNow(it) } }
        val chosen = when {
            matching.size > 1 && null != whereHoldsBefore -> matching.firstOrNull { whereHoldsBefore(it) } ?: matching.first()
            else -> matching.firstOrNull()
        }
        chosen?.let { return PartnerAnswer.Found(it) }
        when (wanted) {
            is Wanted.NotComputable -> return PartnerAnswer.Failed(M2mTransformIssues.M2M_115_PARTNER_IDENTITY_NOT_KNOWN, "The identity of the '$typeText' to enforce is not known (${wanted.reason}), so its existing partner cannot be found.")
            // DP97a, DP103a: no candidate from before the run matches the whole template, so the object is built (a duplicate is reported at the end)
            Wanted.Waiting -> return PartnerAnswer.None(false)
            else -> Unit
        }
        // Z2 (2): by identity, a candidate whose qualified identity the new object would have at that candidate's own place (rule 11); objects of
        // other types with the same definition are candidates too (DP99a); then pivots
        val candidates by lazy { before + built }
        var anyIdentity = wanted is Wanted.Known
        fun isOther(o: TypedObject) = isHidden(o).not() && typeOf(o).conformsTo(type).not() && hasDefinition(o, def!!) && (null == ownerU || containerBefore(o) === ownerU)
        // the identity the new object would have at a place, once per place
        val wantedByPlace = mutableMapOf<Key?, Wanted>()
        // speed only ([plain]): the objects with the plain identity, in the order of the candidates, then of the others (as the target's objects)
        val pool: List<TypedObject> = when {
            null == def -> emptyList()
            null != plain -> {
                val hitKeys = plainHits.mapTo(LinkedHashSet()) { key(it) }
                val fromCandidates = before.filter { key(it) in hitKeys } + builtAmong(hitKeys)
                val inCandidates = fromCandidates.mapTo(mutableSetOf()) { key(it) }
                val fromOthers = plainHits.filter { h -> key(h) !in inCandidates && isOther(h) }.sortedBy { _position[key(it)] ?: Int.MAX_VALUE }
                fromCandidates + fromOthers
            }

            else -> candidates + _objects.filter { isOther(it) }
        }
        val byId = pool.filter { c ->
            val at = _place[key(c)]?.container
            val idAt = if (global || at === ownerU) wanted else wantedByPlace.getOrPut(at?.let { Key(it) }) { wantedAt(type, constructorArgs, at) }
            if (idAt is Wanted.Known) anyIdentity = true
            idAt is Wanted.Known && hasDefinition(c, idAt.definition) && qualifiedIdentityOf(c) == idAt.qualified
        }.let { sharedPartsAsOne(it, matchesNow) }
        val found = byId.ifEmpty {
            when {
                anyIdentity -> emptyList()
                pivotValues.isNotEmpty() -> candidates.filter { o -> pivotValues.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) } }
                else -> emptyList()
            }
        }
        return when {
            // several with one identity at one place, or several by pivots (DP53b's ERROR stays): ambiguous as for any partner
            found.size > 1 && (byId.isEmpty() || found.map { _place[key(it)]?.container }.let { l -> l.all { it === l[0] } }) ->
                PartnerAnswer.Failed(M2mTransformIssues.M2M_113_PARTNER_AMBIGUOUS, "${found.size} objects have the ${if (byId.isEmpty()) "pivot values" else "identity '${(wanted as? Wanted.Known)?.qualified}'"} of the '$typeText' to enforce, so its partner is ambiguous.")

            found.size > 1 -> PartnerAnswer.Failed(M2mTransformIssues.M2M_133_TOP_PARTNER_AMBIGUOUS, "${found.size} input objects could be the partner of the '$typeText' to enforce (each by its identity at its own place), so its partner is ambiguous.")
            found.size == 1 && byId.isNotEmpty() && typeOf(found[0]).conformsTo(type).not() -> otherRuntimeType(found[0], type, typeText, wanted as? Wanted.Known ?: Wanted.Known(def!!, qualifiedIdentityOf(found[0])!!))
            found.size == 1 -> PartnerAnswer.Found(found[0])
            // Z4: an object at the owner the template gives, or found by a 'globally-identify' identity, that is not an input object is the partner
            null != owner || global -> find(type, constructorArgs, owner, ownerProperty, pivotValues, matchesNow).also { a ->
                if (a is PartnerAnswer.Found && existingRoots.none { og.untyped(it) === og.untyped(a.partner) } && _joined.none { og.untyped(it.first) === og.untyped(a.partner) }) {
                    _joined.add(Triple(a.partner, ownerU, ownerProperty))
                }
            }

            else -> PartnerAnswer.None(keyed || anyIdentity)
        }
    }

    /**
     * DP55a, DP66a (David 31 Dec 2026): false only when the existing [o] cannot be the partner of a top binding whose root template has [type] and gives
     * [constructorArgs] and [pivotValues] (values that follow from the binding): as [findTop], by a match of the template's values ([matches]), by identity
     * at [o]'s own place (rule 11), by pivots; without any of these a top binding finds only an object that matches
     */
    fun couldBeTopPartner(o: TypedObject, type: TypeInstance, constructorArgs: Map<String, TypedObject>, pivotValues: Map<String, TypedObject>, matches: (TypedObject) -> Boolean): Boolean {
        if (typeOf(o).conformsTo(type).not()) return false
        if (matches(o)) return true
        val at = _place[key(o)]?.container
        return when (val idAt = wantedAt(type, constructorArgs, at)) {
            is Wanted.NotComputable, Wanted.Waiting -> true
            is Wanted.Known -> hasDefinition(o, idAt.definition) && qualifiedIdentityOf(o) == idAt.qualified
            Wanted.NoDefinition, Wanted.NoIdentity -> when {
                pivotValues.isNotEmpty() -> pivotValues.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) }
                else -> false
            }
        }
    }

    override fun matched(obj: TypedObject) {
        _matched.add(key(obj))
    }

    /** told about each object built (DP56a: it comes out of the application that runs) */
    var onBuilt: ((TypedObject) -> Unit)? = null

    override fun built(obj: TypedObject, container: TypedObject?) {
        if (null == container && _builtTopKeys.add(key(obj))) _builtTop.add(obj)
        // Part III, finding the partner: the search covers the objects built in this run; one built for a place has its identity there before the
        // collection that holds it is set (two source elements of one 'relate all' that share a partner find the one built for the first)
        if (null != container && og.isNothing(container).not()) og.containedIn(obj, container)
        walk(obj, container?.let { og.untyped(it) }, null, existing = false)
        onBuilt?.invoke(obj)
    }

    private val _builtTop = mutableListOf<TypedObject>()
    private val _builtTopKeys = mutableSetOf<Key>()

    /** the objects built in this run without a container (top-level objects of the target model, or not placed yet) */
    fun builtTop(): List<TypedObject> = _builtTop.toList()

    /** DP105a, DP109a: the objects built top-level so far, as the list that grows (see [M2mLiveRoots]) */
    val builtTopLive: List<TypedObject> get() = _builtTop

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
    fun unmatched(): List<TypedObject> = _objects.filter { key(it).let { k -> k in _existing && k !in _matched && k !in _replaced } }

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

    /** reads a property that may validly be unset: an error raised for reading it is dropped when the value is \$nothing (as harvesting does) */
    private fun quietGet(obj: TypedObject, name: String): TypedObject {
        val before = og.issues.all.toSet()
        val v = og.getProperty(obj, name)
        if (og.isNothing(v)) og.issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
        return v
    }

    private fun typeOf(obj: TypedObject): TypeInstance = og.typeFor(og.untyped(obj), obj.type)

    private fun isAt(obj: TypedObject, container: TypedObject?, property: String?): Boolean {
        val p = _place[key(obj)] ?: return false
        return when (container) {
            null -> null == p.container
            else -> p.container === og.untyped(container) && (null == property || null == p.property || p.property == property)
        }
    }

    override fun find(type: TypeInstance, constructorArgs: Map<String, TypedObject>, container: TypedObject?, property: String?, pivotValues: Map<String, TypedObject>, fullMatch: ((TypedObject) -> Boolean)?): PartnerAnswer {
        val typeText = type.typeName.value
        return when (val wanted = wantedAt(type, constructorArgs, container?.let { og.untyped(it) })) {
            is Wanted.NotComputable -> PartnerAnswer.Failed(M2mTransformIssues.M2M_115_PARTNER_IDENTITY_NOT_KNOWN, "The identity of the '$typeText' to enforce is not known (${wanted.reason}), so its existing partner cannot be found.")
            is Wanted.Known -> byIdentity(type, typeText, wanted, container, property, fullMatch)
            Wanted.Waiting -> byFullMatchBefore(type, typeText, container, property, fullMatch)
            Wanted.NoDefinition, Wanted.NoIdentity -> byPivots(type, typeText, pivotValues, fullMatch) ?: PartnerAnswer.None(pivotValues.isNotEmpty())
        }
    }

    /**
     * rule 11: the object with the definition and qualified identity of the object the template would build at its place (so in the partner of its
     * uniqueness parent, or in the whole target if it has none), whatever its runtime type; two candidates are an ERROR (shared parts count as one)
     */
    private fun byIdentity(type: TypeInstance, typeText: String, wanted: Wanted.Known, container: TypedObject?, property: String?, fullMatch: ((TypedObject) -> Boolean)?): PartnerAnswer {
        val same = sharedPartsAsOne(withIdentity(wanted, _objects), fullMatch)
        return when {
            same.size > 1 -> PartnerAnswer.Failed(M2mTransformIssues.M2M_113_PARTNER_AMBIGUOUS, "${same.size} objects have the identity '${wanted.qualified}' of the '$typeText' to enforce, so its partner is ambiguous.")
            same.isEmpty() -> PartnerAnswer.None(true)
            typeOf(same[0]).conformsTo(type).not() -> otherRuntimeType(same[0], type, typeText, wanted)
            null == container || isAt(same[0], container, property) -> PartnerAnswer.Found(same[0])
            // the partner stands elsewhere under its uniqueness parent's partner: an m2m run never moves an owned object (Z5, choice (b), David 29 Dec 2026)
            else -> PartnerAnswer.Failed(M2mTransformIssues.M2M_114_PARTNER_ELSEWHERE, "The object with the identity '${wanted.qualified}' of the '$typeText' to enforce exists, but in another place; it is not moved and no second one is added.")
        }
    }

    /**
     * DP97a, DP103a (David 31 Dec 2026): the identity reads a name the run wrote (known only at the end of the run): a candidate from before the run, at
     * the place, that already matches the whole template is the partner; none: the object is built (a duplicate is reported at the end of the run).
     * Without [fullMatch] (an object inside a template) the element of the place that matches is found by the caller, as for a type without identity.
     */
    private fun byFullMatchBefore(type: TypeInstance, typeText: String, container: TypedObject?, property: String?, fullMatch: ((TypedObject) -> Boolean)?): PartnerAnswer {
        if (null == fullMatch) return PartnerAnswer.None(false)
        val matching = _objects.filter { o -> key(o) in _existing && isHidden(o).not() && typeOf(o).conformsTo(type) && (null == container || isAt(o, container, property)) && fullMatch(o) }
        return when {
            matching.size > 1 -> PartnerAnswer.Failed(M2mTransformIssues.M2M_113_PARTNER_AMBIGUOUS, "${matching.size} objects from before the run match the whole template of the '$typeText' to enforce, whose identity is known only at the end of the run, so its partner is ambiguous.")
            matching.size == 1 -> PartnerAnswer.Found(matching[0])
            else -> PartnerAnswer.None(false)
        }
    }

    private fun byPivots(type: TypeInstance, typeText: String, pivotValues: Map<String, TypedObject>, fullMatch: ((TypedObject) -> Boolean)?): PartnerAnswer? {
        if (pivotValues.isEmpty()) return null
        val candidates = _objects.filter { o ->
            isHidden(o).not() && typeOf(o).conformsTo(type) && pivotValues.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietGet(o, n)), og.untyped(v)) }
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

    /**
     * identity design v5.1 Part D and rule 10 (ii), (iii) for the target domain at the end of the run (before deletion, DP94a; so a duplicate is an
     * ERROR of the run and nothing is deleted): the identity of every object of the target reached from [roots] through owning properties is computed
     * again with the owners it now has, and kept (so '==' after the run compares the identities the objects have in the target, rule 4); the target's
     * identity index is filled with them; two different objects with equal qualified identities are duplicates (rule 7, REF-077, only the outermost
     * pair, parts of one shared object are not); identities in a circle give REF-048. Returns the index.
     */
    fun identitiesAtEndOfRun(roots: List<TypedObject>, report: (code: net.akehurst.language.issues.api.LanguageIssueDefinition, message: String) -> Unit): IdentityIndex? =
        identitiesAndDuplicates(og, roots, keep = true, skip = { isReplaced(it) }, report = report)

    private fun typeNameOf(o: Any): String = og.typeFor(o, StdLibDefault.AnyType).typeName.value

    companion object {
        /**
         * the identities of the objects reached from [roots] through owning properties, computed with the owners they have there ([keep]: kept with
         * the objects, rule 10 (ii)), their identity index, and the duplicates (rule 7, REF-077, only the outermost pair; parts of one shared object are
         * not duplicates) and identity circles (REF-048) given to [report]; objects for which [skip] is true are left out (with what they contain)
         */
        fun identitiesAndDuplicates(
            og: ObjectGraphAccessorMutator, roots: List<TypedObject>, keep: Boolean, skip: (TypedObject) -> Boolean,
            report: (code: net.akehurst.language.issues.api.LanguageIssueDefinition, message: String) -> Unit
        ): IdentityIndex? {
            fun typeNameOf(o: Any): String = og.typeFor(o, StdLibDefault.AnyType).typeName.value
            fun quietGet(obj: TypedObject, name: String): TypedObject {
                val before = og.issues.all.toSet()
                val v = og.getProperty(obj, name)
                if (og.isNothing(v)) og.issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
                return v
            }
            val owner = IdentityMap<Any, Any>()
            val elements = mutableListOf<Any>()
            val visited = IdentitySet<Any>()
            fun visit(obj: TypedObject, ownerU: Any?) {
                // DP99a: a replaced object is not in the target for duplicates
                if (og.isNothing(obj) || skip(obj)) return
                val u = og.untyped(obj)
                if (visited.add(u).not()) return
                if (null != ownerU) owner[u] = ownerU
                elements.add(u)
                val type = og.typeFor(u, obj.type)
                if (type.resolvedDefinitionOrNull !is StructuredType) return
                AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
                    val v = quietGet(obj, p.name.value)
                    when {
                        og.isNothing(v) -> Unit
                        v.type.isCollection -> og.forEachIndexed(v) { _, el -> visit(el, u) }
                        else -> visit(v, u)
                    }
                }
            }
            roots.forEach { visit(it, null) }
            val ids = og.identitiesWithOwners({ owner[it] }, keep = keep) ?: return null
            // kept: all made pending first, so no identity computed now reads one computed before the objects had their owners
            if (keep) elements.forEach { (it as? AsmStructureSimple)?.objectIdentity = null }
            val known = elements.mapNotNull { e -> (ids.identityOf(e, ObjectIdentities.Moment.END_OF_STEP) as? ObjectIdentity.Known)?.let { Pair(e, it.qualified) } }
            ids.objectsInCircles.forEach { o ->
                report(ReferencesIssues.REF_048_IDENTITY_CYCLE, "The identity of the '${typeNameOf(o)}' built or updated by the transform holds, through other identities, the object itself, so it has no identity.")
            }
            val index = IdentityIndex()
            index.setSentence(RUN_SENTENCE, known)
            val defs = ids.definitions
            val duplicated = index.keysWithSeveralObjects.mapNotNull { (key, objects) ->
                val distinct = mutableListOf<Any>()
                for (o in objects) {
                    val t = og.typeFor(o, StdLibDefault.AnyType).resolvedDefinitionOrNull
                    val partOfEarlier = null != t && defs.isShared(t) && distinct.any { og.typeFor(it, StdLibDefault.AnyType).resolvedDefinitionOrNull === t }
                    if (partOfEarlier.not()) distinct.add(o)
                }
                if (distinct.size > 1) Pair(key, distinct) else null
            }
            val duplicateKeys = duplicated.map { it.first }.toSet()
            duplicated.forEach { (key, objects) ->
                var p = key.parent
                while (p is QualifiedIdentity) {
                    if (p in duplicateKeys) return@forEach
                    p = p.parent
                }
                report(
                    ReferencesIssues.REF_077_DUPLICATE_IDENTITY,
                    "${objects.size} objects of the target have the identity '${key.path { typeNameOf(it) }.joinToString("::")}' (${objects.joinToString { "'${typeNameOf(it)}'" }}): duplicates."
                )
            }
            return index
        }

        /** the key of the target's entries in its identity index: the whole target of the run is one part of the domain */
        private val RUN_SENTENCE = object {
            override fun toString(): String = "<m2m run target>"
        }
    }
}

/**
 * DP105a, DP109a: the target domain of an m2m run as a lookup searches it: the given roots and the objects built top-level so far ([built]), untyped,
 * read as they are at each lookup (not copied)
 */
internal class M2mLiveRoots(private val og: ObjectGraphAccessorMutator, private val given: List<TypedObject>) : AbstractList<Any>(), net.akehurst.language.objectgraph.api.UntypedDomainRoots {
    var built: List<TypedObject> = emptyList()
    override val size: Int get() = given.size + built.size
    override fun get(index: Int): Any = og.untyped(if (index < given.size) given[index] else built[index - given.size])
}
