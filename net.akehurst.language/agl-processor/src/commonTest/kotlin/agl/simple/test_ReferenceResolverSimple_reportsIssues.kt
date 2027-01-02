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
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * EC5 (David 22 Dec 2026): reference resolution reports a referring property it cannot reach as an issue
 * and leaves the reference out; it does not throw. This test covers the path through an unset value,
 * which is skipped before the referring property is looked for (no issue, no exception).
 */
class test_ReferenceResolverSimple_reportsIssues {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = statement* ;
                statement = def | use ;
                def = 'def' ID ;
                use = 'use' rref? ;
                rref = ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace test.Test
              import std
              data Def { val id: String }
              data Rref { ref val to: Def }
              data Use { cmp val target: Rref? }
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            #override-default-transform
            namespace test
            asm-transform Test {
                import-types test.Test
                def: Def() { id := child[1] as String }
                use: Use() { target := child[1] as Rref? }
                rref: Rref() { &to := ${'$'}matchedText as String }
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    in Use { property target.to refers-to Def }
                }
            """.trimIndent()
        )
    }

    @Test
    fun referring_path_through_nothing_does_not_throw() {
        val pr = Agl.processorFromStringSimple(grammarStr, typeStr = typesStr, transformStr = transformStr, referenceStr = referenceStr)
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val result = pr.processor!!.process("def A use A use")
        assertNotNull(result.asm, result.allIssues.toString())
        // 'use' without a target: there is nothing to refer from; no exception, and the first 'use' still resolves
        assertTrue(result.allIssues.errors.none { it.message.startsWith("Reference 'A' not resolved") }, result.allIssues.toString())
    }
}
