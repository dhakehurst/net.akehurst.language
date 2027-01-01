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
 * The selected tree does not depend on the automaton (built on demand or in advance) or the order of the parse
 * (formal definition Def treeorder, Corollary history). Each test also checks the tree with a pre-built automaton.
 */
class test_treeChoiceIndependentOfHistory : test_LeftCornerParserAbstract() {

    /**
     * W15: S = 'b' S | E | 'b'+ A S ; A = S | A 'b'2+ 'b'+ ; E = <empty>.
     * On bbbb the selected tree has the longest first list. With a pre-built automaton a better chain of children reached
     * a growing node after the node had been extended, and the tree chosen during the parse was kept.
     */
    private val w15 = runtimeRuleSet {
        choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            concatenation { literal("b"); ref("S") }
            ref("E")
            concatenation { ref("bs"); ref("A"); ref("S") }
        }
        choice("A", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            ref("S")
            concatenation { ref("A"); ref("b2"); ref("bs2") }
        }
        multi("bs", 1, -1, "'b'")
        multi("b2", 2, -1, "'b'")
        multi("bs2", 1, -1, "'b'")
        concatenation("E") { empty() }
        literal("'b'", "b")
    }

    @Test
    fun w15_bbbb() = super.test_pass(w15, "S", "bbbb", 1, "S|2 { bs { 'b' 'b' 'b' 'b' } A { S|1 { E { <EMPTY> } } } S|1 { E { <EMPTY> } } }").let { }

    @Test
    fun w15_bb() = super.test_pass(w15, "S", "bb", 1, "S|2 { bs { 'b' 'b' } A { S|1 { E { <EMPTY> } } } S|1 { E { <EMPTY> } } }").let { }

    /** W12: S = B* | S+ ; A = N | S 2+ ; B = S | N ; N = <empty>. The empty text has the tree with 0 items (empty list first). */
    private val w12 = runtimeRuleSet {
        choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            ref("Bs")
            ref("Ss")
        }
        choice("A", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            ref("N")
            ref("S2")
        }
        choice("B", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            ref("S")
            ref("N")
        }
        multi("Bs", 0, -1, "B")
        multi("Ss", 1, -1, "S")
        multi("S2", 2, -1, "S")
        concatenation("N") { empty() }
    }

    @Test
    fun w12_empty() = super.test_pass(w12, "S", "", 1, "S { Bs { <EMPTY_LIST> } }").let { }
}
