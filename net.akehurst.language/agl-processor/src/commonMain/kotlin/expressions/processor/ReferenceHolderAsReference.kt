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

import net.akehurst.kotlinx.utils.MutableReference
import net.akehurst.kotlinx.utils.ReferenceHolder
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.kotlinx.utils.referenceEquals
import net.akehurst.kotlinx.utils.referenceHashCode

/**
 * A kotlinx [ReferenceHolder] that is set, as held by a single-valued 'ref' property of a Kotlin object (David 18 Dec 2026),
 * seen as a [ResolvableReference], so that agl reads it ('x.p', 'x.&p') and resolves it as any other kotlinx reference.
 * Its key and target are those of the holder; setting the target changes the holder, which must then be a [MutableReference].
 * An unset holder is not wrapped: it is an unset property (see [holderAsReference]).
 */
class ReferenceHolderAsReference(val holder: ReferenceHolder<*, *>) : ResolvableReference<Any, Any> {

    /** true if the holder can be changed (resolved) */
    val isMutable: Boolean get() = holder is MutableReference<*, *>

    @Suppress("UNCHECKED_CAST") // the holder's own type arguments are not known here, its target is checked by the holder itself
    private val mutable: MutableReference<Any, Any>
        get() = holder as? MutableReference<Any, Any>
            ?: throw IllegalStateException("The reference '${holder.referenceOrNull}' is held by a ${holder::class.simpleName}, which can't be changed")

    override val reference: Any get() = holder.reference

    override var resolved: Any?
        get() = holder.resolved
        set(value) {
            mutable.resolved = value
        }

    override val resolution: ResolutionState get() = holder.resolution

    /** as the holder accepts [value] (e.g. a ManagedReference checks its type); a holder that can't be changed accepts nothing */
    override fun accepts(value: Any): Boolean = (holder as? MutableReference<*, *>)?.accepts(value) ?: false

    /** as the holder resolves with [value] (kotlinx MutableReference.resolveWith); a holder that can't be changed (e.g. a ReferenceHolderComputed) takes nothing: false */
    override fun resolveWith(value: Any?): Boolean = (holder as? MutableReference<*, *>)?.resolveWith(value) ?: false

    /** a holder that can't be changed can't record the failure (setting its target has already been reported as an error) */
    override fun resolutionFailed() {
        (holder as? MutableReference<*, *>)?.resolutionFailed()
    }

    override fun resetResolution() {
        (holder as? MutableReference<*, *>)?.resetResolution()
    }

    override fun equals(other: Any?): Boolean = referenceEquals(other)
    override fun hashCode(): Int = referenceHashCode()
    override fun toString(): String = "ReferenceHolderAsReference($holder)"
}

/** [value] as agl reads a property value: a set [ReferenceHolder] as a [ReferenceHolderAsReference], an unset one as null, anything else as it is */
fun holderAsReference(value: Any?): Any? = when (value) {
    is ReferenceHolder<*, *> -> if (value.isSet) ReferenceHolderAsReference(value) else null
    else -> value
}
