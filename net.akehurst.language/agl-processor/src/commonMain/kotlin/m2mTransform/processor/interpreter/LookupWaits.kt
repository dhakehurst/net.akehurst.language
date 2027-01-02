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

package net.akehurst.language.agl.m2mTransform.processor.interpreter

import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypeInstance

/**
 * Value lookups (DP109a, DP110a, Part III DP66a paragraph): what the evaluation of a target value read that may not be final yet:
 * the types of the lookup properties of the target it read ([types]), and whether it read a property whose value itself waits for a lookup ([readPending]).
 */
data class LookupReads(val types: List<TypeInstance>, val readPending: Boolean) {
    companion object {
        val NONE = LookupReads(emptyList(), false)
    }

    val any: Boolean get() = types.isNotEmpty() || readPending
}

/**
 * Value lookups (DP109a, DP110a): how the pattern executor hands a value that reads a lookup of the target to the run.
 */
interface LookupWaits {
    /**
     * a value for property [property] (not a constructor value) of [parent], read with [reads]: true if the run takes it, either because the value waits
     * (the property is set by [apply] when its own wait ends, with the value [evaluate] gives then) or because the property already waits and this is a
     * second binding's wish for it; false: the executor sets it now
     */
    fun propertyValue(parent: TypedObject, property: String, reads: LookupReads, evaluate: () -> Pair<TypedObject, LookupReads>, apply: (TypedObject) -> Unit, bindingText: String): Boolean

    /**
     * a constructor value read with [reads]: true if it waits. For the root object of a top unit's own template ([root]) the whole unit waits (nothing is
     * built for it now, it is applied later); for another object, that object and what is built from it wait (see [deferSteps])
     */
    fun constructorValueWaits(reads: LookupReads, root: Boolean): Boolean

    /**
     * DP109a: steps of the binding skipped because a constructor value waits (the object and what is built from it): [rerun] runs them again once the
     * wait has ended and gives true when none of them waits any longer, with what the values read
     */
    fun deferSteps(reads: LookupReads, rerun: () -> Pair<Boolean, LookupReads>)

    /**
     * S9, S10: a partner search for an object template of [type] would match against [properties], one of which waits for a lookup on an object that could be
     * the partner (one with the template's primitive [constructorValues]): true if the object waits (for the root object of a top unit's own template ([root]) the whole unit waits)
     */
    fun matchWaits(type: TypeInstance, properties: Set<String>, constructorValues: Map<String, TypedObject>, root: Boolean): Boolean

    /** DP109a: after a step ran: what it read if it waits (a 'where' call whose arguments read a lookup that may still change, not run yet), else null */
    fun takeStepWait(): LookupReads?
}
