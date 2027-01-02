/**
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.runtime.structure

/** a line of a preference rule: the index of the preference rule in [RuntimeRuleSet.precedenceRules], and of the line in it */
data class PreferenceLineRef(val block: Int, val line: Int)

/**
 * A build-time finding about the preference rules of a rule set (formal definition, Def prefrule and Def prefblocks).
 * [at] is the line where it is reported, [related] the other lines involved.
 */
data class PreferenceRuleIssue(val kind: Kind, val at: PreferenceLineRef, val related: List<PreferenceLineRef>) {
    enum class Kind {
        /** ERROR: a rule (with option) is named with other lines (operator sets) in another block */
        INCONSISTENT_LINES,

        /** ERROR: a rule that has a line with a two-element spine has another line, or a spine with another parent */
        SPINE_WITH_OTHER_LINE,

        /** ERROR: a line has another associativity in another block */
        INCONSISTENT_ASSOCIATIVITY,

        /** ERROR: the orders of the blocks, for the pairs of lines that fit, form a cycle */
        ORDER_CYCLE,

        /** WARNING: the line is never part of a pair, nor makes an alternative win by "later line wins", so it has no effect */
        NO_EFFECT,

        /** WARNING: no node of the rule that the line names can read any of the line's operators (Def prefrule, C2-3), so the line never ranks a node */
        OPERATORS_NOT_READ
    }
}
