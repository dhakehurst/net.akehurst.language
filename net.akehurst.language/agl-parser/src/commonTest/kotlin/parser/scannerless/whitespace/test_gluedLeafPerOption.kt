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

package net.akehurst.language.parser.leftcorner.whitespace

import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import net.akehurst.language.parser.leftcorner.test_LeftCornerParserAbstract
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.scanner.common.ScannerOnDemand
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Whether a leaf is glued (formal proof Def glued: no skip after it, and a terminal that can follow it matches longer at its start)
 * is decided per option. Here 'a' is glued only in the second option ('ab' can follow it and matches longer at its start);
 * in the first option only 'b' follows, so 'xab' is a sentence of the first option (P10).
 */
class test_gluedLeafPerOption : test_LeftCornerParserAbstract() {

    private companion object {
        // S = 'x' 'a' 'b' | 'x' 'a' 'ab' ; skip WS = "\s+" ;
        fun rrs(firstOptionFirst: Boolean) = runtimeRuleSet {
            concatenation("WS", true) { pattern("\\s+") }
            choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                if (firstOptionFirst) {
                    concatenation { literal("x"); literal("a"); literal("b") }
                    concatenation { literal("x"); literal("a"); literal("ab") }
                } else {
                    concatenation { literal("x"); literal("a"); literal("ab") }
                    concatenation { literal("x"); literal("a"); literal("b") }
                }
            }
        }

        const val goal = "S"

        fun accepts(rrs: RuntimeRuleSet, sentence: String, build: Boolean): Boolean {
            val parser = LeftCornerParser(ScannerOnDemand(RegexEnginePlatform, rrs.terminals), rrs)
            if (build) parser.buildFor(goal)
            val result = parser.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            return null != result.sppt && result.issues.errors.isEmpty()
        }
    }

    @Test
    fun xab() {
        super.test_pass(rrs(true), goal, "xab", 1, "S { 'x' 'a' 'b' }")
    }

    @Test
    fun xab_other_option_order() {
        super.test_pass(rrs(false), goal, "xab", 1, "S|1 { 'x' 'a' 'b' }")
    }

    @Test
    fun xa_ab() {
        super.test_pass(rrs(true), goal, "xa ab", 1, "S|1 { 'x' 'a' WS { \"\\s+\" : ' ' } 'ab' }")
    }

    @Test
    fun both_modes_and_orders() {
        for (order in listOf(true, false)) {
            for (build in listOf(false, true)) {
                for (s in listOf("xab", "xa b", "xa ab", "xaab")) assertEquals(true, accepts(rrs(order), s, build), "'$s' order=$order build=$build")
            }
        }
    }
}
