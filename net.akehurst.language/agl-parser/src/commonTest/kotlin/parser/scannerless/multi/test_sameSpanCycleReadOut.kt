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
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import net.akehurst.language.parser.leftcorner.test_LeftCornerParserAbstract
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.scanner.common.ScannerOnDemand
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A node on a same-span cycle of the forest keeps all its trees; the choice is made when the tree is read out, along the path
 * from the root, over the repetition-free trees (formal definition Def treeorder, F4). The selected tree does not depend on the
 * automaton or on earlier parses.
 */
class test_sameSpanCycleReadOut : test_LeftCornerParserAbstract() {

    /** the tree of [sentence] after the parser has parsed [before] */
    private fun treeAfter(rrs: RuntimeRuleSet, goal: String, before: List<String>, sentence: String): String? {
        val parser = LeftCornerParser(ScannerOnDemand(RegexEnginePlatform, rrs.terminals), rrs)
        val options = ParseOptionsDefault(goalRuleName = goal)
        before.forEach { parser.parse(it, options) }
        return parser.parse(sentence, options).sppt?.toStringAllWithIndent("  ", true)?.trim()
    }

    /**
     * Def treeorder example: S = A ; A = A Y Z | 'a' ; Y = 'y' | E ; E = <empty> ; Z = <empty>. On ay the growing node of A over
     * 0-2 has the children (A[0,1), Y[1,2)) and (A[0,2), Y[2,2)); the order prefers the second (longer first child), but it
     * completes to A[0,2) with the child A[0,2), a repetition. Keeping only it left no tree.
     */
    private val f4 = runtimeRuleSet {
        concatenation("S") { ref("A") }
        choice("A", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            concatenation { ref("A"); ref("Y"); ref("Z") }
            concatenation { literal("a") }
        }
        choice("Y", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            concatenation { literal("y") }
            ref("E")
        }
        concatenation("E") { empty() }
        concatenation("Z") { empty() }
    }

    private val f4_ay = "S { A { A|1 { 'a' } Y { 'y' } Z { <EMPTY> } } }"

    @Test
    fun f4_ay() = super.test_pass(f4, "S", "ay", 1, f4_ay).let { }

    @Test
    fun f4_ay_after_other_sentences() {
        val expected = super.test_pass(f4, "S", "ay", 1, f4_ay)?.toStringAllWithIndent("  ", true)?.trim()
        assertEquals(expected, treeAfter(f4.clone(), "S", listOf("a", "ayy", "ay"), "ay"))
    }

    /**
     * W11: S = N1 L1 | N2 | N1 L1 'a' ; N1 = L1 'b' N3 | 'a' 'b' ; N2 = 'b' 'a' N2 | N1 | S L1 ; N3 = <empty> ; L1 = S*.
     * On b the root takes option 1 (N2), the higher option; N2 must take option 1 (N1), since option 2 (S L1) repeats S[0,1).
     * Before, N2 kept only option 2, so the root's option 1 was taken as a loop and passed over, depending on what was stored.
     */
    private val w11 = runtimeRuleSet {
        choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            concatenation { ref("N1"); ref("L1") }
            ref("N2")
            concatenation { ref("N1"); ref("L1"); literal("a") }
        }
        choice("N1", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            concatenation { ref("L1"); literal("b"); ref("N3") }
            concatenation { literal("a"); literal("b") }
        }
        choice("N2", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            concatenation { literal("b"); literal("a"); ref("N2") }
            ref("N1")
            concatenation { ref("S"); ref("L1") }
        }
        concatenation("N3") { empty() }
        multi("L1", 0, -1, "S")
    }

    private val w11_b = "S|1 { N2|1 { N1 { L1 { <EMPTY_LIST> } 'b' N3 { <EMPTY> } } } }"

    @Test
    fun w11_b() = super.test_pass(w11, "S", "b", 1, w11_b).let { }

    @Test
    fun w11_b_after_other_sentences() {
        val expected = super.test_pass(w11, "S", "b", 1, w11_b)?.toStringAllWithIndent("  ", true)?.trim()
        assertEquals(expected, treeAfter(w11.clone(), "S", listOf("ab", "bb", "abba", "b"), "b"))
    }
}
