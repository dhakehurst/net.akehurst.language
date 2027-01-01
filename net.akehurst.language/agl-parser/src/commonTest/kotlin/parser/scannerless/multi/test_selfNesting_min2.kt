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

package net.akehurst.language.parser.leftcorner.multi

import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.parser.leftcorner.test_LeftCornerParserAbstract
import kotlin.test.Test

/**
 * A list with minimum 2 that is an item of itself through a unit step (M = E 2+ ; E = ... | M).
 * The self-nesting drop (N1) of the formal definition is only for lists with minimum at most 1:
 * here the nested M is needed, the outer list can not take its items instead.
 */
class test_selfNesting_min2 : test_LeftCornerParserAbstract() {

    private companion object {
        // S = E ; E = 'a' | M 'b' | M ; M = E 2+
        val rrs = runtimeRuleSet {
            concatenation("S") { ref("E") }
            choice("E", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                literal("a")
                concatenation { ref("M"); literal("b") }
                ref("M")
            }
            multi("M", 2, -1, "E")
            literal("'b'", "b")
        }
        const val goal = "S"
    }

    @Test
    fun aa() {
        super.test_pass(rrs, goal, "aa", 1, "S { E|2 { M { E { 'a' } E { 'a' } } } }")
    }

    @Test
    fun aab() {
        super.test_pass(rrs, goal, "aab", 1, "S { E|1 { M { E { 'a' } E { 'a' } } 'b' } }")
    }

    @Test
    fun aaabb() {
        super.test_pass(rrs, goal, "aaabb", 1, "S { E|1 { M { E { 'a' } E|1 { M { E { 'a' } E { 'a' } } 'b' } } 'b' } }")
    }
}
