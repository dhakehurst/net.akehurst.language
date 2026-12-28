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

/** skip rules and the default goal (DP20) */
class test_SkipOnlyGrammar {

    private companion object {
        fun processor(grammars: String) = Agl.processorFromStringSimple(GrammarString("namespace test\n${grammars.trimIndent()}")).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
    }

    @Test
    fun grammar_with_only_skip_rules_takes_the_default_goal_of_its_base() {
        val proc = processor(
            """
            grammar A { S = 'a' 'b' ; }
            grammar B : A { skip leaf WS = "\s+" ; }
            """
        )
        val res = proc.parse("a b")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals("S", res.sppt!!.treeData.userRoot.rule.tag)
    }

    @Test
    fun rules_reached_only_from_a_skip_rule_are_included() {
        val proc = processor(
            """
            grammar A {
                S = 'a' 'b' ;
                skip WS = SP | comment ;
                comment = '/*' TEXT '*/' ;
                leaf SP = "\s+" ;
                leaf TEXT = "[^*]*" ;
            }
            """
        )
        val res = proc.parse("a /*x*/ b")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
    }
}
