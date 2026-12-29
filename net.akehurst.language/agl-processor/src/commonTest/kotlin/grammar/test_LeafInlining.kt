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

/** a leaf inlines the rules it references into one regex, each part keeping its own meaning (DP32.15, DP20) */
class test_LeafInlining {

    private companion object {
        fun accepts(rules: String, sentence: String): Boolean {
            val grammar = "namespace test\ngrammar Test {\n${rules.trimIndent()}\n}"
            val res = Agl.processorFromStringSimple(GrammarString(grammar))
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            return res.processor!!.parse(sentence).issues.errors.isEmpty()
        }
    }

    private fun issueCodes(rules: String): List<Any?> {
        val grammar = "namespace test\ngrammar Test {\n${rules.trimIndent()}\n}"
        return Agl.processorFromStringSimple(GrammarString(grammar)).issues.errors.map { it.code }
    }

    @Test
    fun back_reference_is_an_error() {
        // DP32.15: patterns are in the agl regex language, which has no back references
        assertTrue(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE.code in issueCodes("S = L ;\nleaf L = Q 'x' ;\nQ = \"(a)\\1\" ;"))
        assertTrue(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE.code in issueCodes("S = L ;\nleaf L = Q Q ;\nQ = \"(?<x>[a-z])\\k<x>\" ;"))
    }

    @Test
    fun quoted_part_ends_with_the_part() {
        // grammar.md 'References inside a leaf rule' (DP32.15)
        val rules = "S = A ;\nleaf A = B 'z' ;\nB = \"\\Qa.b\" ;"
        assertTrue(accepts(rules, "a.bz"))
        assertTrue(accepts(rules, "axbz").not())
    }

    @Test
    fun comment_of_a_part_does_not_swallow_what_follows() {
        val rules = "S = C ;\nleaf C = D 'z' ;\nD = \"(?x)a # note\" ;"
        assertTrue(accepts(rules, "az"))
    }

    @Test
    fun flag_of_a_part_applies_to_that_part_only() {
        val rules = "S = L ;\nleaf L = I 'b' ;\nI = \"(?i)a\" ;"
        assertTrue(accepts(rules, "Ab"))
        assertTrue(accepts(rules, "AB").not())
    }

    @Test
    fun parts_match_together() {
        assertTrue(accepts("S = L ;\nleaf L = A 'x' ;\nA = \"a|ab\" ;", "abx"))
    }

    @Test
    fun groups_of_parts_are_not_capturing() {
        val grammar = "namespace test\ngrammar Test {\nS = L ;\nleaf L = P Q ;\nP = \"(b)\" ;\nQ = \"(?<n>a)+\" ;\n}"
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val g = res.processor!!.targetGrammar!!
        val leaf = g.findAllGrammarRuleOrNull(net.akehurst.language.grammar.api.GrammarRuleName("L"))!!.compressedLeafFor(g)
        assertEquals("(?:(?:b))(?:(?:a)+)", leaf.unescapedValue.value)
        assertTrue(res.processor!!.parse("baa").issues.errors.isEmpty())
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
