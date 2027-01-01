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
 * The drops are filters, so the nodes that a drop decides differently in two contexts are tagged with their context even when the grammar
 * has no preference rule and no self-nesting list (formal definition Prop partialtags, break-it B2: (N2) alone). The tree is then the same
 * for every new parser, for the pre-built automaton and after earlier parses.
 */
class test_ContextTagsForDrops {

    private fun trees(grammarStr: String, sentence: String, warm: List<String>): Set<String?> {
        val trees = mutableSetOf<String?>()
        fun run(build: Boolean, before: List<String>) {
            val r = Agl.processorFromString<Any, Any>(grammarStr)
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

    private fun g(rules: String) = "namespace test\ngrammar G { $rules Z = ; }"

    @Test
    fun n2_needs_tags_xapa() {
        val t = trees(g("S = E ; E = 'a' | 'a' '+' 'a' | E '+' E | 'x' E | X E D ; X = 'x' ; D = 'd' ;"), "xa+a", listOf("xa+ad"))
        assertEquals(setOf<String?>("S { E { 'x' E { 'a' '+' 'a' } } }"), t)
    }

    @Test
    fun n2_left_nested_bb() {
        val t = trees(g("S = Z | S 'b' | Z S S ;"), "bb", listOf("b", "bbb"))
        assertEquals(setOf<String?>("S { S { S { Z { <EMPTY> } } 'b' } 'b' }"), t)
    }

    @Test
    fun same_in_every_mode_aba() {
        val t = trees(g("S = N3 | 'ab' ; N2 = P? ; N3 = S | N2 N3 N2 | Z ; P = \"[ab]\" ;"), "aba", listOf("ab", "abab"))
        assertEquals(setOf<String?>("S { N3 { N2 { <EMPTY> } N3 { S { 'ab' } } N2 { P { \"[ab]\" : 'a' } } } }"), t)
    }

    @Test
    fun ambiguous_choice_same_in_every_mode_abaa() {
        val t = trees(g("S = S 'a' || S 'b' S || A 'a' ; A = 'a' | A S 'b' | Z ;"), "abaa", listOf("aba", "abaaa"))
        assertEquals(1, t.size, t.toString())
        assertTrue(null != t.first())
    }

    @Test
    fun empty_text_same_in_every_mode() {
        val t = trees(g("S = P Q ; P = Z | Q ; Q = Z | P ;"), "", listOf("a"))
        assertEquals(setOf<String?>("S { P { Q { Z { <EMPTY> } } } Q { P { Z { <EMPTY> } } } }"), t)
    }
}
