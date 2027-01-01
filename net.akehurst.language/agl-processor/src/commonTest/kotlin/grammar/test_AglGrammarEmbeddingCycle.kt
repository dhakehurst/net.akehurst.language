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
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An embedded rule that leads back to the embedding rule at the same position is an error (GRM-027, W17c, DP32.14):
 * the parser cannot build it. A skip rule of the embedded grammar can close the cycle, and the condition holds for every grammar reached
 * by embedding.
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

    @Test
    fun skip_rule_of_the_embedded_grammar_closes_the_cycle() {
        val g = "namespace t\ngrammar H { skip C = G::S ; X = 'x' ; }\ngrammar G { S = H::X | 'b' ; }"
        val errs = cycleErrors(g)
        assertTrue(errs.any { it.message.contains("In rule 'S'") }, errs.toString())
    }

    @Test
    fun skip_rule_that_reads_text_first_is_no_cycle() {
        val g = "namespace t\ngrammar H { skip C = '#' G::S ; X = 'x' ; }\ngrammar G { S = H::X | 'b' ; }"
        assertEquals(0, cycleErrors(g).size)
    }

    @Test
    fun skip_rule_of_the_embedding_grammar_alone_is_no_cycle() {
        // G's own skip rule is not part of the embedded parse of H
        val g = "namespace t\ngrammar H { X = 'x' ; }\ngrammar G { skip C = H::X ; S = H::X | 'b' ; }"
        assertEquals(0, cycleErrors(g).size)
    }

    @Test
    fun cycle_in_an_embedded_grammar_defined_elsewhere() {
        val h = Agl.registry.agl.grammar.processor!!.process(
            "namespace u\ngrammar H { S = H::S 'x' | 'h' ; }",
            Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(Agl.registry)) } }
        )
        val hg = h.asm!!.allDefinitions.first()
        assertTrue(h.allIssues.errors.any { it.code == AglGrammarIssues.GRM_027_EMBEDDING_CYCLE.code }, h.allIssues.toString())
        // a context that holds only H, as a grammar registry would after H was built by its own processor
        val context = SentenceContextAny().also { it.addToScope(null, hg.qualifiedName.parts.map { p -> p.value }, QualifiedName("Grammar"), null, hg) }
        val g = Agl.registry.agl.grammar.processor!!.process(
            "namespace t\ngrammar G { S = 'a' u.H::S | 'b' ; }",
            Agl.options { semanticAnalysis { sentenceContext(context) } }
        )
        val errs = g.allIssues.errors.filter { it.code == AglGrammarIssues.GRM_027_EMBEDDING_CYCLE.code }
        assertEquals(1, errs.size, g.allIssues.toString())
        assertTrue(errs[0].message.contains("H::S -> H::S"), errs.toString())
    }
}
