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

package net.akehurst.language.parser.leftcorner

import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.scanner.common.ScannerOnDemand
import net.akehurst.language.sentence.api.InputLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A rule that derives no string of terminals (it can never match any text) is removed, with the options that use it,
 * before the parser is built (formal definition, Section 1, W17b). It changes neither the language nor the trees,
 * but nothing it could start is expected: not in the expected terminals, not in a parse error.
 */
class test_nonProductiveRules : test_LeftCornerParserAbstract() {

    private fun expectedTerminals(rrs: RuntimeRuleSet, sentence: String, position: Int, prebuilt: Boolean): Set<String> {
        val parser = LeftCornerParser(ScannerOnDemand(RegexEnginePlatform, rrs.terminals), rrs)
        if (prebuilt) parser.buildFor("S")
        return parser.expectedTerminalsAt(sentence, position, ParseOptionsDefault(goalRuleName = "S")).map { it.tag }.toSet()
    }

    private fun assertExpected(rrs: RuntimeRuleSet, sentence: String, position: Int, expected: Set<String>) {
        assertEquals(expected, expectedTerminals(rrs, sentence, position, false), "automaton built on demand")
        assertEquals(expected, expectedTerminals(rrs, sentence, position, true), "pre-built automaton")
    }

    // S = 'a' B | 'a' 'c' ; B = 'b' B ;
    private val rrsChoiceOption = runtimeRuleSet {
        choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
            concatenation { literal("a"); ref("B") }
            concatenation { literal("a"); literal("c") }
        }
        concatenation("B") { literal("b"); ref("B") }
    }

    @Test
    fun choiceOption_pass() {
        test_pass(rrsChoiceOption, "S", "ac", 1, "S|1 { 'a' 'c' }")
    }

    @Test
    fun choiceOption_expectedTerminals() {
        assertExpected(rrsChoiceOption, "", 0, setOf("'a'"))
        // 'a' is offered as well because the text before the position may be the start of a longer token; 'b' is not offered
        assertExpected(rrsChoiceOption, "a", 1, setOf("'a'", "'c'"))
    }

    @Test
    fun choiceOption_errorAtFirstTerminalOfNonProductiveRule() {
        val sentence = "ab"
        val (sppt, issues) = super.testFail(rrsChoiceOption, "S", sentence, expectedNumGSSHeads = 1)
        assertNull(sppt)
        assertEquals(
            listOf(parseError(InputLocation(1, 2, 1, 1, null), sentence, setOf("<GOAL>"), setOf("'c'"))),
            issues.errors
        )
    }

    // S = X 'c' | 'd' ; X = 'x' X ;
    @Test
    fun choiceOption_atStart_expectedTerminals() {
        val rrs = runtimeRuleSet {
            choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                concatenation { ref("X"); literal("c") }
                concatenation { literal("d") }
            }
            concatenation("X") { literal("x"); ref("X") }
        }
        assertExpected(rrs, "", 0, setOf("'d'"))
    }

    // S = A* 'e' ; A = 'a' A ;
    @Test
    fun listItem_expectedTerminals() {
        val rrs = runtimeRuleSet {
            concatenation("S") { ref("As"); literal("e") }
            multi("As", 0, -1, "A")
            concatenation("A") { literal("a"); ref("A") }
        }
        assertExpected(rrs, "", 0, setOf("'e'"))
        test_pass(rrs, "S", "e", 1, "S { As { <EMPTY_LIST> } 'e' }")
    }

    // S = A? 'e' ; A = 'a' A ;
    @Test
    fun optionalItem_expectedTerminals() {
        val rrs = runtimeRuleSet {
            concatenation("S") { ref("oA"); literal("e") }
            optional("oA", "A")
            concatenation("A") { literal("a"); ref("A") }
        }
        assertExpected(rrs, "", 0, setOf("'e'"))
    }

    // S = [A / B]* 'e' ; A = 'a' ; B = 'b' B ;  (the separator can never match: at most one item)
    @Test
    fun separatedListSeparator_expectedTerminals() {
        val rrs = runtimeRuleSet {
            concatenation("S") { ref("As"); literal("e") }
            sList("As", 0, -1, "A", "B")
            concatenation("A") { literal("a") }
            concatenation("B") { literal("b"); ref("B") }
        }
        // 'a' is offered as well because the text before the position may be the start of a longer token; 'b' is not offered
        assertExpected(rrs, "a", 1, setOf("'a'", "'e'"))
        test_pass(rrs, "S", "ae", 1, "S { As { A { 'a' } } 'e' }")
    }
}
