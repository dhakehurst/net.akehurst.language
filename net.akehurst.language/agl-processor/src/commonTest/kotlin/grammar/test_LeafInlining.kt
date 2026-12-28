/*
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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** a leaf inlines the rules it references into one regex, each part keeping its own meaning (DP14a, DP20) */
class test_LeafInlining {

    private companion object {
        fun accepts(rules: String, sentence: String): Boolean {
            val grammar = "namespace test\ngrammar Test {\n${rules.trimIndent()}\n}"
            val res = Agl.processorFromStringSimple(GrammarString(grammar))
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            return res.processor!!.parse(sentence).issues.errors.isEmpty()
        }
    }

    @Test
    fun back_reference_of_an_inlined_pattern() {
        // grammar.md 'References inside a leaf rule'
        val rules = "S = L ;\nleaf L = Q 'x' ;\nQ = \"(a)\\1\" ;"
        assertTrue(accepts(rules, "aax"))
        assertTrue(accepts(rules, "ax").not())
    }

    @Test
    fun back_reference_of_a_second_inlined_part() {
        val rules = "S = L ;\nleaf L = P Q ;\nP = \"(b)\" ;\nQ = \"(a)\\1\" ;"
        assertTrue(accepts(rules, "baa"))
        assertTrue(accepts(rules, "bab").not())
    }

    @Test
    fun renumbered_back_reference_followed_by_a_digit_gets_a_delimiter() {
        // DP28 (V4 (c)): '\\1' renumbered to '\\2' and followed by '0' is written '\\2(?:)0', so the digit is not part of the number
        val grammar = "namespace test\ngrammar Test {\nS = L ;\nleaf L = P Q ;\nP = \"(b)\" ;\nQ = \"(a)\\10\" ;\n}"
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val g = res.processor!!.targetGrammar!!
        val leaf = g.findAllGrammarRuleOrNull(net.akehurst.language.grammar.api.GrammarRuleName("L"))!!.compressedLeafFor(g)
        assertTrue(leaf.escapedValue.value.contains("\\2(?:)0"), leaf.escapedValue.value)
        assertTrue(res.processor!!.parse("baa0").issues.errors.isEmpty())
        assertTrue(res.processor!!.parse("bab0").issues.errors.isNotEmpty())
    }

    @Test
    fun back_reference_in_reordered_choice() {
        // fixed-length alternatives are ordered longest first
        val rules = "S = L ;\nleaf L = Q | R ;\nQ = \"(a)\\1\" ;\nR = \"(c)\\1c\" ;"
        assertTrue(accepts(rules, "aa"))
        assertTrue(accepts(rules, "ccc"))
    }

    @Test
    fun named_groups_that_clash() {
        val rules = "S = L ;\nleaf L = Q Q ;\nQ = \"(?<x>[a-z])\\k<x>\" ;"
        assertTrue(accepts(rules, "aabb"))
        assertTrue(accepts(rules, "aaba").not())
    }

    @Test
    fun separated_list_in_a_leaf() {
        assertTrue(accepts("S = L ;\nleaf L = [D / ',']+ ;\nD = \"[0-9]\" ;", "1,2,3"))
        assertTrue(accepts("S = L ;\nleaf L = 'x' [D / ',']* ;\nD = \"[0-9]\" ;", "x"))
        assertTrue(accepts("S = L ;\nleaf L = 'x' [D / ',']* ;\nD = \"[0-9]\" ;", "x1,2"))
        assertTrue(accepts("S = L ;\nleaf L = [D / ',']2..3 ;\nD = \"[0-9]\" ;", "1").not())
        assertTrue(accepts("S = L ;\nleaf L = [D / ',']2..3 ;\nD = \"[0-9]\" ;", "1,2,3"))
    }

    @Test
    fun empty_rule_in_a_leaf_matches_nothing() {
        val grammar = "namespace test\ngrammar Test {\nS = 'a' | L ;\nleaf L = E ;\nE = ;\n}"
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.processor!!.parse("a").issues.errors.isEmpty())
        assertEquals(false, res.processor!!.parse("").issues.errors.isEmpty())
    }
}
