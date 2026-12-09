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

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2MTransformRelation
import net.akehurst.language.objectgraph.api.TypedObject

/**
 * one binding of a relation in a check: the matched object of each domain and the values of the matched variables
 * (including pivots). [reason] says, for a binding that does not hold, why.
 */
data class M2mCheckBinding(
    val objects: Map<DomainReference, TypedObject>,
    val variables: Map<String, TypedObject>,
    val reason: String? = null
)

/**
 * the check of one top relation in one direction: [direction] is the domain checked against the others,
 * every binding of the other domains must have a matching binding in it.
 * A binding whose 'when' does not hold is not applicable, it is neither held nor not held.
 */
data class M2mRelationCheck(
    val relation: M2MTransformRelation,
    val direction: DomainReference,
    val held: List<M2mCheckBinding>,
    val notHeld: List<M2mCheckBinding>,
    val notApplicable: List<M2mCheckBinding>
) {
    /** the number of bindings checked: held + not held (not applicable ones are not counted) */
    val checked: Int get() = held.size + notHeld.size
    val holds: Boolean get() = notHeld.isEmpty()
}

/**
 * the result of checking a transform (QVT 'checkonly'): nothing is created or changed
 */
data class M2mCheckResult(
    val issues: IssueHolder,
    val relationCheck: List<M2mRelationCheck>
) {
    /** true if every top relation holds in every direction checked, and there are no errors */
    val holds: Boolean get() = issues.errors.isEmpty() && relationCheck.all { it.holds }

    fun relationCheckFor(relation: SimpleName, direction: DomainReference? = null): List<M2mRelationCheck> =
        relationCheck.filter { it.relation.name == relation && (null == direction || it.direction == direction) }

    fun asString(indent: Indent = Indent()): String {
        val sb = StringBuilder()
        relationCheck.forEach { rc ->
            sb.appendLine("${indent}relation ${rc.relation.name.value} direction ${rc.direction.value}: checked ${rc.checked}, held ${rc.held.size}, not held ${rc.notHeld.size}, not applicable ${rc.notApplicable.size}")
            rc.notHeld.forEach { b -> sb.appendLine("${indent.inc}not held: ${b.reason}") }
        }
        return sb.toString()
    }
}
