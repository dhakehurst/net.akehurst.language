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
 * A reference does not resolve to an element whose name is computed from that same reference.
 * Whether the name is computed from the reference is decided by the property reads of the evaluation of the identifying expression,
 * so only the list element the expression actually reads ('first', 'last', 'getOrNothing(i)', '[i]', inside a lambda, ...) counts.
 * ('perform x x': the Perform is named by its first reference only, so the second reference resolves to it.)
 */
class test_ReferenceResolverSimple_namedByReferenceEvaluated {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = element* ;
                element = def | perform ;
                def = 'def' ID body? ;
                body = '{' element* '}' ;
                perform = 'perform' ref+ ;
                ref = ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )

        fun processorFor(identifyPerform: String) = Agl.processorFromStringSimple(
            grammarDefinitionStr = grammarStr,
            referenceStr = CrossReferenceString(
                """
                namespace test
                    references Test {
                        refer-to Def by id
                        refer-to Perform by $identifyPerform
                        scope Def { }
                        in Ref { property id refers-to Def|Perform }
                    }
                """.trimIndent()
            )
        ).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun test(identifyPerform: String, sentence: String, expectedErrors: List<String>) {
            val result = processorFor(identifyPerform).process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            assertEquals(expectedErrors, result.allIssues.errors.map { it.message })
        }

        const val NOT_RESOLVED_X = "Reference 'x' not resolved, to type(s) [Def, Perform] in scope '/p'"
    }

    @Test
    fun named_by_first__second_resolves_to_it() = test("ref.first.&id.reference.part.last", "def p { perform x x }", listOf(NOT_RESOLVED_X))

    @Test
    fun named_by_getOrNothing_0__second_resolves_to_it() = test("ref.getOrNothing(0).&id.reference.part.last", "def p { perform x x }", listOf(NOT_RESOLVED_X))

    @Test
    fun named_by_index_0__second_resolves_to_it() = test("ref[0].&id.reference.part.last", "def p { perform x x }", listOf(NOT_RESOLVED_X))

    @Test
    fun named_by_last__first_resolves_to_it() = test("ref.last.&id.reference.part.last", "def p { perform x x }", listOf(NOT_RESOLVED_X))

    @Test
    fun named_by_map_over_all__neither_resolves_to_it() = test("ref.map({ it -> it.&id.reference.part.last }).first", "def p { perform x x }", listOf(NOT_RESOLVED_X, NOT_RESOLVED_X))

    // EP40 (David 2026-12-06): the written name of a reference ('&id.reference') is a List<String>, and like any List<String> identifying value
    // it is a qualified path through nested scopes; Perform has no scope, so it cannot be named by it ('.last' gives the simple name)
    @Test
    fun named_by_written_name_list__is_a_qualified_path() = test(
        "ref.first.&id.reference", "def p { perform x x }", listOf(
            "Cannot create a local reference in '/p' for item with type 'test.Test.Perform' because there is no scope defined for the type, although its identifying expression evaluates to a List<String>",
            NOT_RESOLVED_X, NOT_RESOLVED_X
        )
    )
}
