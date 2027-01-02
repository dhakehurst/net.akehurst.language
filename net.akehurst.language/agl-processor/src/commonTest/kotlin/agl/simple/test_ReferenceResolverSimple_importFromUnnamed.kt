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
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 'import members-of' an unnamed (composite) element: the members visible in its anonymous scope are imported.
 * Here a FilteredImport owns an unnamed Filter, and the Filter imports the members of a Package.
 * (Like a KerML filtered import 'import P::*[...]', which owns an unnamed Package that imports the members of P.)
 */
class test_ReferenceResolverSimple_importFromUnnamed {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = element* ;
                element = package | def | use | filteredImport ;
                package = 'package' ID '{' element* '}' ;
                def = 'def' ID ;
                use = 'use' ID typing ;
                typing = ':' qname ;
                filteredImport = 'import' filter ;
                filter = '[' qname ']' ;
                qname = [ID / '::']+ ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Package by id
                    identify Def by id
                    identify Use by id

                    scope Package {
                        import forall element of-type FilteredImport members-of filter
                    }
                    scope Filter {
                        import members-of qname
                    }

                    in Typing { property qname refers-to Def }
                    in Filter { property qname refers-to Package }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun test(sentence: String, expectedErrors: List<String>) {
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            assertEquals(expectedErrors, result.allIssues.errors.map { it.message })
        }
    }

    @Test
    fun import_members_of_unnamed_element__found() {
        test("package A { def X } package B { import [A] use u : X }", emptyList())
    }

    @Test
    fun import_members_of_unnamed_element__not_a_member() {
        test(
            "package A { def X } package B { import [A] use u : Y }",
            listOf("Reference 'Y' not resolved, to type(s) [Def] in scope '/B'")
        )
    }

    @Test
    fun no_import__not_found() {
        test(
            "package A { def X } package B { use u : X }",
            listOf("Reference 'X' not resolved, to type(s) [Def] in scope '/B'")
        )
    }
}
