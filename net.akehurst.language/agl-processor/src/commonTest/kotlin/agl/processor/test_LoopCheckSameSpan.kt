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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The read-out never takes a tree that leads back to its node over the same span. The check follows only nodes of that span: the
 * stored node of the same rule and start can be a longer one (the node it is merged with), and following it found loops that are not
 * there, so a tree was dropped before the keyword keys and the tree order were compared (break-it B5, B7, B8). The tree is the same in
 * every mode.
 */
class test_LoopCheckSameSpan {

    private fun trees(rules: String, sentence: String, warm: List<String>): Set<String?> {
        val trees = mutableSetOf<String?>()
        fun run(build: Boolean, before: List<String>) {
            val r = Agl.processorFromString<Any, Any>("namespace test grammar G { $rules }")
            assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
            val p = r.processor!!
            if (build) p.buildFor()
            before.forEach { p.parse(it) }
            val res = p.parse(sentence)
            trees.add(if (res.issues.errors.isEmpty()) res.sppt?.toStringAll?.replace(Regex("\\s+"), " ")?.trim() else null)
        }
        repeat(4) { run(false, emptyList()) }
        run(true, emptyList())
        run(false, warm)
        run(true, warm)
        return trees
    }

    @Test
    fun keyword_ab_read_babaa() {
        // B5: the keyword key prefers the literal 'ab'
        val t = trees("S = N3 'a' | 'b' ; N1 = S | N3 'ab' ; N3 = N1+ ;", "babaa", listOf("baba", "babaab"))
        assertEquals(setOf<String?>("S { N3 { N1 { S { N3 { N1 { N3 { N1 { S { 'b' } } } 'ab' } } 'a' } } } 'a' }"), t)
    }

    @Test
    fun longer_first_child_abab() {
        // B7: the first child of the inner A is the longer S over aba
        val t = trees("S = A 'b' A | 'a' ; A = 'b' S | S A A | Z ; Z = ;", "abab", listOf("abbab", "ab"))
        val a = "A { Z { <EMPTY> } }"
        assertEquals(setOf<String?>("S { A { S { A { S { 'a' } $a $a } 'b' A { S { 'a' } $a $a } } $a $a } 'b' $a }"), t)
    }

    @Test
    fun fewer_empty_children_abb() {
        // B7: the first list ends with the item over the last b, not with an empty item
        val t = trees("S = N1 N2 | 'a' | Z ; N1 = [S/'b']+ ; N2 = [S/N1]* ; Z = ;", "abb", listOf("ab", "abbb"))
        val z = "S { Z { <EMPTY> } }"
        assertEquals(setOf<String?>("S { N1 { S { 'a' } 'b' S { N1 { $z } N2 { $z N1 { $z 'b' $z } $z } } } N2 { <EMPTY_LIST> } }"), t)
    }

    @Test
    fun ambiguous_choice_keeps_both_options_bcaa() {
        // B8: the node N1 over bca has a tree for each option
        val t = trees("S = 'c' | N1 'a' ; N1 = 'b' S || S ;", "bcaa", listOf("bca", "bcaaa"))
        assertEquals(setOf<String?>("S { N1|0 { 'b' S { N1 { S { 'c' } } 'a' } } N1|1 { S { N1 { 'b' S { 'c' } } 'a' } } 'a' }"), t)
    }

    @Test
    fun ambiguous_choice_same_options_in_every_mode_baa() {
        // B8: the pre-built automaton kept more options than on demand
        val t = trees("S = Z | N1 'a' ; N1 = 'b' S || Z || S ; Z = ;", "baa", listOf("ba", "baaa"))
        assertEquals(1, t.size, t.toString())
        assertTrue(null != t.first())
    }
}
