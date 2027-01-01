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

package net.akehurst.language.agl.syntaxAnalyser

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.issues.api.LanguageProcessorPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * EC6 (David 22 Dec 2026): an asm-transform without a rule set for an embedded grammar is an issue of the sentence,
 * not an exception; the embedded part is '$nothing'.
 */
class test_embeddedWithoutAsmTransformRuleSet {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Inner {
                S = TEXT ;
                leaf TEXT = "[a-z]+" ;
            }
            grammar Outer {
                skip leaf WS = "\s+" ;
                S = '<' Inner::S '>' ;
            }
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            namespace test
            asm-transform Outer {
                S: child[1] as Any?
            }
            """.trimIndent()
        )
    }

    private fun test(streaming: Boolean) {
        val pr = Agl.processorFromStringSimple(grammarStr, transformStr = transformStr)
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val result = pr.processor!!.process("< abc >", Agl.options { syntaxAnalysis { streaming(streaming) } })
        assertNotNull(result.asm, result.allIssues.toString())
        assertEquals(
            listOf("No asm-transform rule set for the embedded grammar 'test.Inner', the embedded part is '\$nothing'"),
            result.allIssues.errors.filter { it.phase == LanguageProcessorPhase.SYNTAX_ANALYSIS }.map { it.message },
            result.allIssues.toString()
        )
    }

    @Test
    fun process__issue_not_exception() = test(false)

    @Test
    fun process_streaming__issue_not_exception() = test(true)
}
