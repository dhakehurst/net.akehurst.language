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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An embedded rule that leads back to the embedding rule at the same position is an error (GRM-027, W17c):
 * the formal definition does not cover it, and the parser cannot build it.
 */
class test_AglGrammarEmbeddingCycle {

    private fun cycleErrors(grammarStr: String) = Agl.processorFromString<Any, Any>(grammarStr).issues.errors
        .filter { it.code == AglGrammarIssues.GRM_027_EMBEDDING_CYCLE.code }

    private fun accepts(grammarStr: String, sentence: String): Boolean {
        val r = Agl.processorFromString<Any, Any>(grammarStr)
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val res = r.processor!!.parse(sentence)
        return null != res.sppt && res.issues.errors.isEmpty()
    }

    @Test
    fun self_embedding_at_start() {
        val errs = cycleErrors("namespace t\ngrammar G { S = G::S 'x' | 'b' ; }")
        assertEquals(1, errs.size, errs.toString())
    }

    @Test
    fun self_embedding_through_a_rule() {
        val errs = cycleErrors("namespace t\ngrammar G { S = T | 'b' ; T = G::S 'x' ; }")
        assertEquals(1, errs.size, errs.toString())
    }

    @Test
    fun self_embedding_after_nullable_prefix() {
        val errs = cycleErrors("namespace t\ngrammar G { S = 'a'? G::S 'x' | 'b' ; }")
        assertEquals(1, errs.size, errs.toString())
    }

    @Test
    fun two_grammars() {
        val errs = cycleErrors("namespace t\ngrammar I { S = O::S | 'i' ; }\ngrammar O { S = I::S 'o' | 'p' ; }")
        assertTrue(errs.isNotEmpty(), errs.toString())
    }

    @Test
    fun embedding_after_text_is_no_cycle() {
        val g = "namespace t\ngrammar G { S = '(' G::S ')' | 'b' ; }"
        assertEquals(0, cycleErrors(g).size)
        assertEquals(true, accepts(g, "((b))"))
    }

    @Test
    fun left_recursion_without_embedding_is_no_cycle() {
        val g = "namespace t\ngrammar I { S = 'i' ; }\ngrammar O { S = S 'o' | I::S ; }"
        assertEquals(0, cycleErrors(g).size)
        assertEquals(true, accepts(g, "ioo"))
    }
}
