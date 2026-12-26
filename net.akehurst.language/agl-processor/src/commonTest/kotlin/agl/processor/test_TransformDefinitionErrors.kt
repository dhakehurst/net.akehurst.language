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
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A transform definition with errors is not replaced by the default transform from the grammar (NC1 a):
 * every process call reports the definition errors and there is no syntax analysis.
 */
class test_TransformDefinitionErrors {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = Definition ;
                Definition = A | B ;
                A = 'a' NAME ;
                B = 'b' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        // 'Definition' is an interface, the default transform would want it to be a data type
        val typesStr = """
            #override-default-types
            namespace test.Test
              import std
              interface Definition { val name: String }
              data A : Definition { }
              data B : Definition { }
        """.trimIndent()

        fun transformStr(assignA: String) = """
            #override-default-transform
            namespace test
            asm-transform Test {
                S: child[0] as Definition
                Definition: child[0] as Definition
                A: A() { $assignA }
                B: B() { name := child[1] as String }
            }
        """.trimIndent()
    }

    @Test
    fun valid_transform__processes() {
        val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr), transformStr = AsmTransformString(transformStr("name := child[1] as String")))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val res = pr.processor!!.process("a x")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertNotNull(res.asm)
    }

    @Test
    fun transform_with_parse_error__reported_no_exception() {
        // the removed rule index '$1' no longer parses
        val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr), transformStr = AsmTransformString(transformStr("name \$1 := child[1] as String")))
        val proc = pr.processor!!
        val res = proc.process("a x")
        assertNull(res.asm)
        assertNotNull(res.parse?.sppt) // the sentence is parsed
        val errs = res.allIssues.errors.map { it.message }
        assertEquals(1, errs.size, errs.joinToString("\n"))
        assertTrue(errs[0].startsWith("In the transform definition of the language: "), errs[0])
        // a second process call reports the same
        val res2 = proc.process("b y")
        assertNull(res2.asm)
        assertEquals(errs, res2.allIssues.errors.map { it.message })
    }
}
