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

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** End of a step (DP85a, DP87a): an object held by a reference made from the object itself must have an owner in the sentence */
class test_SemanticAnalyserSimple_heldOutsideDomain {

    private fun processorFor(rule: String) = Agl.processorFromStringSimple(
        GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                s = NAME ;
                leaf NAME = "[a-z]+" ;
            }
            """.trimIndent()
        ),
        typeStr = TypesString(
            """
            namespace test.model
              import std
              data S { ref var other: T?  cmp var own: T? }
              data T { var name: String }
            """.trimIndent()
        ),
        transformStr = AsmTransformString(
            """
            namespace test
            asm-transform Test {
                import-types test.model
                $rule
            }
            """.trimIndent()
        )
    ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!

    @Test
    fun object_only_referred_to__REF_057() {
        val proc = processorFor("s: S() { other := T() { name := child[0] } }")
        val res = proc.process("a")
        assertEquals(listOf("REF-057"), res.allIssues.errors.map { it.code?.value }, res.allIssues.toString())
    }

    @Test
    fun object_owned_and_referred_to_is_fine() {
        val proc = processorFor("s: S() { own := T() { name := child[0] } } modify (\$result) { x: S -> other := x.own }")
        val res = proc.process("a")
        assertEquals(emptyList(), res.allIssues.errors.map { it.code?.value }, res.allIssues.toString())
    }
}
