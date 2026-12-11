/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The selected tree must not depend on how the automaton was built (on demand, pre-built, or by earlier parses):
 * formal proof C2, one order independent choice per node.
 */
class test_Agl_selectedTreeIndependentOfAutomatonBuild {

    private companion object {
        // switch block of Java 8 (aglOptm): the item list of the block is ambiguous, `case a: case b: x;` is
        // one group with two labels or two groups (the first with no statements). Lists produce flat lists: more children wins.
        val grammarStr = """
            namespace test
            grammar Test {
              S = '{' G* '}' ;
              G = Ls B ;
              Ls = L+ ;
              L = 'case' CE ':' | 'case' EN ':' | 'default' ':' ;
              CE = ID ;
              EN = ID ;
              B = St* ;
              St = 'x' ';' ;
              skip leaf WS = "\s+" ;
              leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        const val sentence = "{ case a: case b: x; default: x; }"
        const val earlier = "{ case a: x; }"
    }

    private fun numberOfGroups(tree: String) = Regex("""\bG \{""").findAll(tree).count()

    @Test
    fun list_items_on_demand_prebuilt_and_after_another_sentence() {
        val onDemand = Agl.processorFromStringSimple(GrammarString(grammarStr)).processor!!
        val prebuilt = Agl.processorFromStringSimple(GrammarString(grammarStr)).processor!!
        prebuilt.buildFor()
        val warm = Agl.processorFromStringSimple(GrammarString(grammarStr)).processor!!
        warm.parse(earlier)

        val trees = listOf(onDemand, prebuilt, warm).map { p ->
            val res = p.parse(sentence)
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            res.sppt!!.toStringAll
        }
        assertEquals(3, numberOfGroups(trees[0]), trees[0])
        assertEquals(trees[0], trees[1])
        assertEquals(trees[0], trees[2])
    }
}
