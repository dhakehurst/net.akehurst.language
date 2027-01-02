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

package net.akehurst.language.agl.simple

import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * An exception thrown by a std-lib method while an expression is evaluated is an ERROR (the exception is its data)
 * and the value is '$nothing', as for a failed property read (BT2); it does not escape (David 22 Dec 2026).
 */
class test_methodExceptionIsError {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = section* ;
                section = 'section' '{' requirement* '}' ;
                requirement = 'req' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Section by requirement[0].id
                }
            """.trimIndent()
        )
    }

    @Test
    fun list_index_out_of_range__error_not_exception() {
        val pr = Agl.processorFromStringSimple(grammarStr, referenceStr = referenceStr)
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val result = pr.processor!!.process("section { req a } section { }", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertNotNull(result.asm, result.allIssues.toString())
        val errors = result.allIssues.errors
        // the identifying expression is evaluated more than once by the semantic analysis; the issues are identical
        // (the exceptions in their data have the same class and message), so they are merged into one
        assertEquals(1, errors.size, result.allIssues.toString())
        errors.forEach {
            // Q6 (David 25 Dec 2026): the interpreter checks the index before the method is called, a partial operation outside its domain is an ERROR
            assertTrue(it.message.startsWith("Index 0 is out of range for a List of size 0, "), it.message)
            assertTrue(true == it.hint?.startsWith("Check the index against 'size' first"), it.toString())
            assertTrue(it.message.endsWith(", in the expression 'requirement[0].id'"), it.message)
            assertEquals(ExpressionsIssues.EXP_103_INDEX_OUT_OF_RANGE.code, it.code, it.toString())
        }
    }
}
