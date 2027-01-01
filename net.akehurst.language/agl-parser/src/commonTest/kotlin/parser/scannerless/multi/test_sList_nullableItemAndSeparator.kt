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

import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import net.akehurst.language.parser.leftcorner.test_LeftCornerParserAbstract
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.scanner.common.ScannerOnDemand
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A separated list whose item and separator can both be empty (P3).
 * FIRST of a list position steps item -> separator -> item ... over empty parts. It is a least fixed point,
 * so it must stop at positions already seen, for bounded and unbounded lists.
 * The tree chosen for the unbounded list is not checked here: which empty parts it may hold is the subject of C16.
 */
class test_sList_nullableItemAndSeparator : test_LeftCornerParserAbstract() {

    private companion object {
        // S = [A / B]0..2 ; A = 'a'? ; B = 'b'? ;
        fun rrsBounded() = runtimeRuleSet {
            sList("S", 0, 2, "A", "B")
            optional("A", "'a'")
            optional("B", "'b'")
            literal("'a'", "a")
            literal("'b'", "b")
        }

        // S = [A / B]* ; A = 'a'? ; B = 'b'? ;
        fun rrsUnbounded() = runtimeRuleSet {
            sList("S", 0, -1, "A", "B")
            optional("A", "'a'")
            optional("B", "'b'")
            literal("'a'", "a")
            literal("'b'", "b")
        }
        const val goal = "S"

        fun accepts(rrs: RuntimeRuleSet, sentence: String, build: Boolean) {
            val parser = LeftCornerParser(ScannerOnDemand(RegexEnginePlatform, rrs.terminals), rrs)
            if (build) parser.buildFor(goal)
            val result = parser.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
            assertNotNull(result.sppt)
        }
    }

    @Test
    fun bounded_ab() {
        super.test_pass(rrsBounded(), goal, "ab", 1, "S { A { 'a' } B { 'b' } A|1 { <EMPTY> } }")
    }

    @Test
    fun bounded_ab_prebuilt() {
        accepts(rrsBounded(), "ab", true)
    }

    @Test
    fun unbounded_accepts() {
        for (s in listOf("", "a", "b", "ab", "ba", "abab", "bbaa")) {
            accepts(rrsUnbounded(), s, false)
            accepts(rrsUnbounded(), s, true)
        }
    }
}
