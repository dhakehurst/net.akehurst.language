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

package net.akehurst.language.automaton.leftcorner

import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.ruleSet
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.scanner.common.ScannerOnDemand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The goal rules of a rule set share automaton states (Lemma 'Locality of the automaton').
 * A goal built in advance gives its transitions the follow of its own contexts, e.g. the WIDTH over 'd' in context `A = 'a' . C`
 * is guarded by ';' when built for S, where goal A needs the end of text.
 * So a goal parsed on demand must not use the transitions of a goal built in advance.
 */
class test_goalsSharingCore {

    /*
     S = A ';' ;
     A = 'a' C ;
     C = 'c' 'd' ;
     */
    private fun rrs() = ruleSet("Test") {
        concatenation("S") { ref("A"); literal(";") }
        concatenation("A") { literal("a"); ref("C") }
        concatenation("C") { literal("c"); literal("d") }
    } as RuntimeRuleSet

    private fun parse(rrs: RuntimeRuleSet, goal: String, sentence: String) {
        val parser = LeftCornerParser(ScannerOnDemand(RegexEnginePlatform, rrs.nonSkipTerminals), rrs)
        val result = parser.parseForGoal(goal, sentence)
        assertTrue(result.issues.errors.isEmpty(), "$goal '$sentence': ${result.issues}")
        assertNotNull(result.sppt)
    }

    @Test
    fun onDemand_goals_share_core() {
        val rrs = rrs()
        parse(rrs, "S", "acd;")
        parse(rrs, "A", "acd")
        parse(rrs, "C", "cd")
        val ssS = rrs.fetchStateSetFor("S", AutomatonKind.LOOKAHEAD_1)
        val ssA = rrs.fetchStateSetFor("A", AutomatonKind.LOOKAHEAD_1)
        assertSame(ssS.core, ssA.core)
    }

    @Test
    fun buildFor_S_then_A_onDemand() {
        val rrs = rrs()
        rrs.buildFor("S", AutomatonKind.LOOKAHEAD_1)
        parse(rrs, "A", "acd")
        parse(rrs, "S", "acd;")
        val ssS = rrs.fetchStateSetFor("S", AutomatonKind.LOOKAHEAD_1)
        val ssA = rrs.fetchStateSetFor("A", AutomatonKind.LOOKAHEAD_1)
        assertNotSame(ssS.core, ssA.core)
    }

    @Test
    fun onDemand_A_then_buildFor_S() {
        val rrs = rrs()
        parse(rrs, "A", "acd")
        rrs.buildFor("S", AutomatonKind.LOOKAHEAD_1)
        parse(rrs, "A", "acd")
        parse(rrs, "S", "acd;")
    }

    @Test
    fun onDemand_S_then_buildFor_S_and_A() {
        val rrs = rrs()
        parse(rrs, "S", "acd;")
        rrs.buildFor("S", AutomatonKind.LOOKAHEAD_1)
        parse(rrs, "A", "acd")
        rrs.buildFor("A", AutomatonKind.LOOKAHEAD_1)
        parse(rrs, "A", "acd")
        parse(rrs, "S", "acd;")
        // goals built in advance share a core
        val ssS = rrs.fetchStateSetFor("S", AutomatonKind.LOOKAHEAD_1)
        val ssA = rrs.fetchStateSetFor("A", AutomatonKind.LOOKAHEAD_1)
        assertSame(ssS.core, ssA.core)
        assertTrue(ssS.preBuilt && ssA.preBuilt)
        assertEquals(true, ssS.core.preBuilt)
    }

    @Test
    fun buildFor_A_then_S() {
        // the second build takes the union of the guards of both goals (Corollary 'Build history' (a'))
        val rrs = rrs()
        rrs.buildFor("A", AutomatonKind.LOOKAHEAD_1)
        rrs.buildFor("S", AutomatonKind.LOOKAHEAD_1)
        parse(rrs, "S", "acd;")
        parse(rrs, "A", "acd")
        assertSame(rrs.fetchStateSetFor("S", AutomatonKind.LOOKAHEAD_1).core, rrs.fetchStateSetFor("A", AutomatonKind.LOOKAHEAD_1).core)
    }
}
