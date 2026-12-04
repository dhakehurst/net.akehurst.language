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

package net.akehurst.language.processor.java8

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import org.junit.jupiter.api.Timeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The result of a parse must not depend on what the processor parsed before.
 * The 'skip required between tokens' check used the runtime lookahead, which grows as earlier parses merge
 * lookahead into the on-demand automaton: after the first two sentences, the inner '>' of `a.<List<String>>f()`
 * was taken to need a skip before the second '>' (as '>>' could follow it), and the parse failed.
 */
class test_Java8_parseOrder_aglModular {

    private companion object {
        const val grammarFile = "/Java/version_8/languages/aglModular/grammar.agl-grm"
        val grammarStr = test_Java8_parseOrder_aglModular::class.java.getResource(grammarFile)?.readText() ?: error("file not found '$grammarFile'")

        fun newProcessor(): LanguageProcessor<Asm, SentenceContext> = Agl.processorFromString<Asm, SentenceContext>(
            grammarDefinitionStr = grammarStr,
            aglOptions = Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromGrammarRegistry(Agl.registry))
                    option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false)
                }
            }
        ).processor!!

        fun assertParses(proc: LanguageProcessor<Asm, SentenceContext>, goal: String, sentence: String) {
            val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            assertTrue(result.issues.errors.isEmpty(), "'$sentence': ${result.issues}")
            assertEquals(1, result.sppt!!.maxNumHeads, "'$sentence'")
        }
    }

    @Test
    @Timeout(60)
    fun alone() {
        val proc = newProcessor()
        assertParses(proc, "Expression", "a.<List<String>>f()")
    }

    @Test
    @Timeout(60)
    fun after_other_sentences() {
        val proc = newProcessor()
        assertParses(proc, "Expression", "a + b instanceof C")
        assertParses(proc, "Expression", "new A< >()")
        assertParses(proc, "Expression", "a.<List<String>>f()")
    }
}
