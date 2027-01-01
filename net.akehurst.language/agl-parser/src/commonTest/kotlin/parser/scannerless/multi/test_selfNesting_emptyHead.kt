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
 * The self-nesting drop (N3) is not applied when the head is empty (W8).
 * S = 'b' 'b' 'a' | [S / 'a']* : the only tree of 'a' has an empty S as the first item of the list.
 */
class test_selfNesting_emptyHead : test_LeftCornerParserAbstract() {

    private companion object {
        val rrs = runtimeRuleSet {
            choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                concatenation { literal("b"); literal("b"); literal("a") }
                ref("R")
            }
            sList("R", 0, -1, "S", "'a'")
        }
        const val goal = "S"
    }

    @Test
    fun a() {
        super.test_pass(rrs, goal, "a", 1, "S|1 { R { S|1 { R { <EMPTY_LIST> } } 'a' S|1 { R { <EMPTY_LIST> } } } }")
    }

    @Test
    fun bba() {
        super.test_pass(rrs, goal, "bba", 1, "S { 'b' 'b' 'a' }")
    }
}
