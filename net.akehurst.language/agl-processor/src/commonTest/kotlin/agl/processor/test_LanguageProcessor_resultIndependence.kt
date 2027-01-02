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
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.asm.api.Asm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The result of a process call belongs to that call: a later call of the same processor must not change it.
 * (The analysers are shared by all calls of a processor and are cleared at the start of each call.)
 */
class test_LanguageProcessor_resultIndependence {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = elementList ;
                elementList = element* ;
                element = def | use ;
                def = 'def' ID ;
                use = 'use' ID ':' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    identify Use by id
                    in Use { property id2 refers-to Def }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun process(sentence: String) = processor.process(sentence, Agl.options {
            semanticAnalysis { sentenceContext(contextAsmSimple()) }
        })
    }

    @Test
    fun first_result_unchanged_by_second_process() {
        val r1 = process("use u : X")
        val errors1 = r1.allIssues.errors.map { it.message }
        val refs1 = r1.semanticAnalysis!!.resolvedReferences.size
        val root1 = (r1.asm as Asm).root.first()
        assertNotNull(r1.syntaxAnalysis!!.locationMap[root1])
        assertEquals(1, errors1.size, r1.allIssues.toString())

        val r2 = process("def X def Y use u : X use v : Y")
        assertEquals(emptyList(), r2.allIssues.errors.map { it.message })

        assertEquals(errors1, r1.allIssues.errors.map { it.message })
        assertEquals(refs1, r1.semanticAnalysis!!.resolvedReferences.size)
        assertNotNull(r1.syntaxAnalysis!!.locationMap[root1])
    }
}
