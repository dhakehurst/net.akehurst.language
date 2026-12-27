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

import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.parser.leftcorner.test_LeftCornerParserAbstract
import kotlin.test.Test

/**
 * Lists whose item can be empty (formal definition Def minempty, C16): an item is empty only where min needs it,
 * and the tree order prefers more items, then more non-empty items.
 */
class test_list_nullableItem : test_LeftCornerParserAbstract() {

    private companion object {
        // A = 'x'?
        fun rrs(min: Int, max: Int) = runtimeRuleSet {
            multi("S", min, max, "A")
            optional("A", "'x'")
            literal("'x'", "x")
        }
        const val goal = "S"
    }

    @Test
    fun star_empty() = super.test_pass(rrs(0, -1), goal, "", 1, "S { <EMPTY_LIST> }").let { }

    @Test
    fun star_x() = super.test_pass(rrs(0, -1), goal, "x", 1, "S { A { 'x' } }").let { }

    @Test
    fun star_xx() = super.test_pass(rrs(0, -1), goal, "xx", 1, "S { A { 'x' } A { 'x' } }").let { }

    @Test
    fun plus_empty() = super.test_pass(rrs(1, -1), goal, "", 1, "S { A|1 { <EMPTY> } }").let { }

    @Test
    fun plus_x() = super.test_pass(rrs(1, -1), goal, "x", 1, "S { A { 'x' } }").let { }

    @Test
    fun min2_empty() = super.test_pass(rrs(2, -1), goal, "", 1, "S { A|1 { <EMPTY> } A|1 { <EMPTY> } }").let { }

    @Test
    fun min2_x() = super.test_pass(rrs(2, -1), goal, "x", 1, "S { A { 'x' } A|1 { <EMPTY> } }").let { }

    @Test
    fun min2_xxx() = super.test_pass(rrs(2, -1), goal, "xxx", 1, "S { A { 'x' } A { 'x' } A { 'x' } }").let { }

    @Test
    fun bounded_0_3_empty() = super.test_pass(rrs(0, 3), goal, "", 1, "S { <EMPTY_LIST> }").let { }

    @Test
    fun bounded_0_3_xx() = super.test_pass(rrs(0, 3), goal, "xx", 1, "S { A { 'x' } A { 'x' } }").let { }

    @Test
    fun bounded_3_3_x() = super.test_pass(rrs(3, 3), goal, "x", 1, "S { A { 'x' } A|1 { <EMPTY> } A|1 { <EMPTY> } }").let { }
}
