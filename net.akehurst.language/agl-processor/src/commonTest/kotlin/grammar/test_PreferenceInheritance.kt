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

/** preference blocks are inherited like rules, keyed by the rule they are for (DP24a) */
class test_PreferenceInheritance {

    private companion object {
        const val BASE = """
            grammar A {
                S = E ;
                E = v | add ;
                add = E '+' E ;
                leaf v = "[a-z]+" ;
                preference E { add on '+' left }
            }
        """
        const val LEFT = "S { E { add { E { add { E { v : 'a' } '+' E { v : 'b' } } } '+' E { v : 'c' } } } }"
        const val RIGHT = "S { E { add { E { v : 'a' } '+' E { add { E { v : 'b' } '+' E { v : 'c' } } } } } }"

        fun tree(grammars: String, sentence: String): String {
            val proc = Agl.processorFromStringSimple(GrammarString("namespace test\n${grammars.trimIndent()}")).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }
            val res = proc.parse(sentence)
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            return res.sppt!!.toStringAll.trim()
        }

        fun expected(grammars: String, sppt: String): String {
            val proc = Agl.processorFromStringSimple(GrammarString("namespace test\n${grammars.trimIndent()}")).processor!!
            return proc.spptParser.parse(sppt).toStringAll.trim()
        }
    }

    @Test
    fun inherited_block_applies() {
        val g = BASE + "grammar B : A { }"
        assertEquals(expected(g, LEFT), tree(g, "a+b+c"))
    }

    @Test
    fun own_block_replaces_inherited_block() {
        val g = BASE + "grammar B : A { preference E { add on '+' right } }"
        assertEquals(expected(g, RIGHT), tree(g, "a+b+c"))
    }

    @Test
    fun same_block_through_two_bases_counts_once() {
        val g = BASE + "grammar B1 : A { }\ngrammar B2 : A { }\ngrammar C : B1, B2 { }"
        assertEquals(expected(g, LEFT), tree(g, "a+b+c"))
    }
}
