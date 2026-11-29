/*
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

/**
 * A rule that cannot derive any finite text (not productive) can never match: warn about it.
 * Parser error recovery also relies on every rule being productive (issue #20).
 */
class test_UnproductiveRules {

    private fun warnings(grammar: String): List<String> {
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        return res.issues.warnings.map { it.message }.filter { it.contains("can never match any text") }
    }

    private fun msg(rule: String) =
        "Rule '$rule' can never match any text: every way to match it needs a rule that can never finish (e.g. recursion without an option that ends it)."

    @Test
    fun direct_recursion_without_end() {
        val w = warnings(
            """
            namespace t
            grammar T {
                S = 'b' | A ;
                A = 'x' A ;
            }
            """.trimIndent()
        )
        assertEquals(listOf(msg("A")), w)
    }

    @Test
    fun mutual_recursion_without_end() {
        val w = warnings(
            """
            namespace t
            grammar T {
                S = 'c' | A ;
                A = B 'x' ;
                B = A 'y' ;
            }
            """.trimIndent()
        )
        assertEquals(listOf(msg("A"), msg("B")), w)
    }

    @Test
    fun recursion_with_end_no_warning() {
        val w = warnings(
            """
            namespace t
            grammar T {
                S = A ;
                A = 'x' A | 'x' ;
                B = 'b' B? ;
                C = C* ;
                D = [D / ',']* ;
            }
            """.trimIndent()
        )
        assertEquals(emptyList(), w)
    }
}
