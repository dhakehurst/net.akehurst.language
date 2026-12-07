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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where an embedded text (or a skip region) can end at several places, the parser takes the longest end
 * after which the outer grammar can continue, and the result does not depend on what was parsed before.
 */
class test_EmbeddedEnd {

    private val grammarStr = """
        namespace test
        grammar Words {
            skip leaf WS = "\s+" ;
            T = WORD+ ;
            leaf WORD = "[a-z]+" ;
        }
        grammar Outer {
            skip leaf WS = "\s+" ;
            S = A | B ;
            A = 'a' Words::T 'end' ;
            B = 'b' Words::T 'end' 'stop' ;
        }
    """.trimIndent()

    private fun proc() = Agl.processorFromString<Any, Any>(grammarStr).let {
        assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
        it.processor!!
    }

    private fun parse(p: net.akehurst.language.api.processor.LanguageProcessor<Any, Any>, sentence: String): String {
        val result = p.parse(sentence)
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        return result.sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim()
    }

    @Test
    fun longest_end_the_outer_grammar_can_continue_from() {
        // 'end' is also a WORD: the embedded text could end after 'y' or after 'end'; only after 'y' can S continue
        val actual = parse(proc(), "a x y end")
        assertTrue(actual.contains("T { WORD : 'x' WS : ' ' WORD : 'y' WS : ' ' } 'end'"), actual)
    }

    @Test
    fun the_same_tree_whatever_was_parsed_before() {
        val fresh = parse(proc(), "a x end end")
        val p = proc()
        parse(p, "b x end end stop")
        parse(p, "b x end stop")
        val after = parse(p, "a x end end")
        assertEquals(fresh, after)
    }
}
