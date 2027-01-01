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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.LanguageProcessor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * FIRST of an embedded grammar is a least fixed point, as for the outer grammar (P5).
 * Here the embedded grammar starts with a left-recursive rule that can be empty, so one pass misses 'a'.
 */
class test_EmbeddedFirstFixedPoint {

    private val grammarStr = """
        namespace test
        grammar I {
            S = L ;
            L = N | L 'a' ;
            N = ;
        }
        grammar O { S = 'x' I::S 'y' ; }
    """.trimIndent()

    private fun proc(build: Boolean): LanguageProcessor<Any, Any> = Agl.processorFromString<Any, Any>(grammarStr).let {
        assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
        val p = it.processor!!
        if (build) p.buildFor()
        p
    }

    private fun accepts(p: LanguageProcessor<Any, Any>, sentence: String): Boolean = p.parse(sentence).let {
        null != it.sppt && it.issues.errors.isEmpty()
    }

    private val sentences = listOf("xy", "xay", "xaay")

    @Test
    fun fresh_parser_for_each_sentence() {
        for (build in listOf(false, true)) {
            for (s in sentences) {
                assertEquals(true, accepts(proc(build), s), "'$s', build=$build")
            }
            assertEquals(false, accepts(proc(build), "xa"), "'xa', build=$build")
        }
    }

    @Test
    fun one_parser_in_both_orders() {
        val p1 = proc(false)
        val p2 = proc(false)
        for (s in sentences) assertEquals(true, accepts(p1, s), "'$s' in order")
        for (s in sentences.reversed()) assertEquals(true, accepts(p2, s), "'$s' reversed")
    }
}
