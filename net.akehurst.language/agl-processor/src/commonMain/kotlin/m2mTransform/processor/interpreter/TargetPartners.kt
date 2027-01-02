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

package net.akehurst.language.agl.m2mTransform.processor.interpreter

import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypeInstance

/** the answer of [TargetPartners.find] */
sealed interface PartnerAnswer {
    /** [partner] is the existing object (or one built earlier in the run) that corresponds to the template */
    data class Found(val partner: TypedObject) : PartnerAnswer

    /**
     * no object corresponds by identity, 'idn' key or pivots: the template's object is built; [identified] if its type has such an identity
     * (then an object already at its place that has another identity is not its partner either)
     */
    data class None(val identified: Boolean) : PartnerAnswer

    /**
     * DP99a (David 31 Dec 2026), deletion switch on: [old], the partner by identity, is not of the template's type or a subtype of it; the template's
     * object is built at once and stands at [old]'s place, [old] is replaced ([TargetPartners.replaced]); whether [old] is deleted is decided at the end
     */
    data class Replace(val old: TypedObject) : PartnerAnswer

    /** an ERROR for the binding: nothing is applied for it */
    data class Failed(val code: LanguageIssueDefinition, val message: String) : PartnerAnswer
}

/**
 * #93 (Part III, "Updating existing targets"): what an enforce execution knows about the target model, used by [M2mPatternExecutorCombined]
 * to find the existing partner of an object template instead of building a new object, and to check what it changes.
 */
interface TargetPartners {

    /**
     * the partner of an object of type [type], made with [constructorArgs], to be placed in property [property] of [container]
     * ([container] null: a top-level object, in the root scope); [pivotValues] are the values the template gives to properties by pivot variables
     * (used only for the root object of a relation); [fullMatch], if given, says whether an object already matches the whole template
     * (DP53b: among several pivot matches, the one that does is the partner)
     */
    fun find(type: TypeInstance, constructorArgs: Map<String, TypedObject>, container: TypedObject?, property: String?, pivotValues: Map<String, TypedObject>, fullMatch: ((TypedObject) -> Boolean)? = null): PartnerAnswer

    /** true if [obj] was in the target model before the run (its properties are updated, not initialised) */
    fun isExisting(obj: TypedObject): Boolean

    /** [obj] is the partner of an object template of the current binding (it is not unmatched, Q10) */
    fun matched(obj: TypedObject)

    /** [obj] was built by the current binding, contained in [container] (null: top level) */
    fun built(obj: TypedObject, container: TypedObject?)

    /** DP99a: [new], built by the current binding after a [PartnerAnswer.Replace], replaces [old] */
    fun replaced(old: TypedObject, new: TypedObject) {}

    /**
     * F13: property [property] of [obj] is set to [value] by the current binding, described by [binding];
     * the description of another binding of the run that set it to a different value, else null
     */
    fun conflictingSet(obj: TypedObject, property: String, value: TypedObject, binding: String): String?

    /**
     * DP52a (David 30 Dec 2026): property [property] of [obj] is set, or added to, by the binding described by [binding], to [value] if known;
     * called before the change (the value before the run is kept, X4, Z3, DP57a)
     */
    fun touched(obj: TypedObject, property: String, binding: String, value: TypedObject? = null)

    /** DP58e Z2, Z3: the candidates for the partner of a top binding without an owner (the input objects as the list was before the run) */
    fun topCandidates(): List<TypedObject>

    /**
     * DP58e Z2-Z4 (David 30 Dec 2026): the partner of the object of a binding applied as top, of type [type] made with [constructorArgs],
     * whose own template gives the owner [owner] and property [ownerProperty] (null: none). [matchesBefore] says whether an input object, as it was
     * before the run, matches the whole target template; [matchesNow] the same for an object built in this run; [whereHoldsBefore] whether the
     * binding's 'where' calls already hold for a candidate (DP57a: of several matches, such a one is taken).
     */
    fun findTop(
        type: TypeInstance, constructorArgs: Map<String, TypedObject>, owner: TypedObject?, ownerProperty: String?, pivotValues: Map<String, TypedObject>,
        matchesBefore: (TypedObject) -> Boolean, matchesNow: (TypedObject) -> Boolean, whereHoldsBefore: ((TypedObject) -> Boolean)? = null
    ): PartnerAnswer = find(type, constructorArgs, owner, ownerProperty, pivotValues, matchesNow)

    /** DP58e Z3: [obj] was built by a binding applied as top whose own place is [owner], [ownerProperty] (null: none) */
    fun builtForTop(obj: TypedObject, owner: TypedObject?, ownerProperty: String?) {}

    /** the binding described by [binding] reported an ERROR and was not applied (it is not matched again at the end, DP52a) */
    fun aborted(binding: String)

    /**
     * the deletion switch (#93 Q10): the elements of property [property] of the existing [owner] that no source element of a 'relate all'/'map all'
     * call of [calledRule] relates to (each with its position after the write); they are kept, with the switch on judged at the end
     */
    /** DP58e X4: the setting of [property] of [obj] by a call for a 'ref' property waits until the end of the run */
    fun deferred(obj: TypedObject, property: String) {}

    /** DP58e X4: whether the setting of [property] of [obj] by a call for a 'ref' property waits until the end of the run */
    fun isDeferred(obj: TypedObject, property: String): Boolean = false

    fun relatedExtras(owner: TypedObject, property: String, calledRule: Any, extras: List<Pair<Int, TypedObject>>) {}
}
