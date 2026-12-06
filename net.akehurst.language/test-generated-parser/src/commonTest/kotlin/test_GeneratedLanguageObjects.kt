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

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageObject
import net.akehurst.language.grammar.api.GrammarDomain
import test.generated.Constructs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests of the LanguageObjects generated (by the generateLanguageObjects task) from src/commonTest/agl/<name>.agl-grm
 */
class test_GeneratedLanguageObjects {

    private fun parsedGrammarString(lo: LanguageObject<*, *>): GrammarDomain {
        val res = Agl.registry.agl.grammar.processor!!.process(
            lo.grammarString,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromRegistryGrammars(Agl.registry))
                }
            }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        return res.asm!!
    }

    @Test
    fun Constructs_grammarDomain_EQ_parsed_grammarString() {
        val expected = parsedGrammarString(Constructs)
        val actual = Constructs.grammarDomain
        assertEquals(expected.asString(), actual.asString())
    }

    @Test
    fun Constructs_grammarDomain_same_structure_as_parsed_grammarString() {
        val expected = parsedGrammarString(Constructs)
        val actual = Constructs.grammarDomain
        assertEquals(expected.structure(), actual.structure())
    }

    @Test
    fun Constructs_defaults() {
        assertEquals("test.constructs.Constructs", Constructs.defaultTargetGrammar.qualifiedName.value)
        assertEquals("unit", Constructs.defaultTargetGoalRule)
    }

    @Test
    fun Constructs_grammarDomain_parses_like_grammarString() {
        val sentence = """
            x = a + b - 1 ;
            g a b d e f
            g c d e
            l a b c d e f g q , h q
            amb m n
            emb < x >
            q a
            ' " \ ${'$'} " 1.
            nothing
        """.trimIndent()
        val fromString = Agl.processorFromStringSimple(GrammarString(Constructs.grammarString)).processor!!
        val fromObject = Agl.processorFromGrammar<Any, Any>(Constructs.grammarDomain)
        val expected = fromString.parse(sentence, Agl.parseOptions { goalRuleName("unit") })
        val actual = fromObject.parse(sentence, Agl.parseOptions { goalRuleName("unit") })
        assertTrue(expected.issues.errors.isEmpty(), expected.issues.toString())
        assertTrue(actual.issues.errors.isEmpty(), actual.issues.toString())
        assertNotNull(actual.sppt)
        assertEquals(expected.sppt!!.toStringAll, actual.sppt!!.toStringAll)
    }
}
