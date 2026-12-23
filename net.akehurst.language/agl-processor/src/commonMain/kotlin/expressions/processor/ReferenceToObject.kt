/**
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

import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.agl.simple.identityHashCodeOf

/**
 * The kotlinx reference agl stores when an object (not a name) is given to a 'ref' property of a Kotlin object (CN4 option A, David 17 Dec 2026):
 * resolved from the start to [target]; its key (the name of the target) is worked out when it is read, by [keyOf],
 * which semantic analysis sets once the scopes are built (the target's declared global identity, else its absolute scope path).
 * Until then, or if the target has neither, the key is the empty list (no name known; David 18 Dec 2026: kotlinx keys are never null).
 * Two such references are equal when they refer to the same object.
 */
class ReferenceToObject(target: Any) : ResolvableReference<ReferenceKey, Any> {

    /** works out the key of the reference from its target; null until semantic analysis sets it */
    var keyOf: ((Any) -> List<String>?)? = null

    /** RQ10: a ReferenceKey, with no parts while the name is not known */
    override val reference: ReferenceKey get() = ReferenceKey(resolved?.let { t -> keyOf?.invoke(t) } ?: emptyList())

    override var resolved: Any? = target
        set(value) {
            field = value
            resolution = if (null != value) ResolutionState.RESOLVED else ResolutionState.NOT_ATTEMPTED
        }

    override var resolution: ResolutionState = ResolutionState.RESOLVED
        private set

    override fun resolutionFailed() {
        resolved = null
        resolution = ResolutionState.FAILED
    }

    override fun resetResolution() {
        resolved = null
    }

    override fun equals(other: Any?): Boolean = when {
        other !is Reference<*, *> -> false
        null != resolved && null != other.resolved -> resolved === other.resolved
        else -> reference.part.isNotEmpty() && reference == other.reference
    }

    override fun hashCode(): Int = resolved?.let { identityHashCodeOf(it) } ?: 0

    override fun toString(): String = "ReferenceToObject(${reference.part.ifEmpty { "<key not known>" }})"
}

/**
 * CN5 (David 17 Dec 2026): a reference object with no key, no target and not failed (e.g. a Kotlin model's always-present reference
 * of an unset property) is read as an unset property: '&p' is \$nothing and the resolver has nothing to resolve
 */
internal fun Reference<*, *>.isEmptyReference(): Boolean =
    null == reference && null == resolved && ResolutionState.FAILED != resolution
