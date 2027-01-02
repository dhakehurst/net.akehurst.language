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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 'property p refers-to T from E' where E ends at a reference property of an element the tree walk has not reached yet
 * (here a child of the element of the 'in'): that reference is resolved on demand, in the scope of its own element
 * (found by the SysML v2.1 std-metamodel references: 'entry assign counter.count := 0;' in a state def).
 */
class test_ReferenceResolverSimple_fromUnwalked {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = element* ;
                element = package | def | use ;
                package = 'package' ID '{' element* '}' ;
                def = 'def' ID '{' member* '}' ;
                member = 'm' ID ;
                use = 'use' typeRef '.' ID ;
                typeRef = ID ;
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
                    identify Member by id
                    scope Package {
                        identify Def by id
                    }
                    scope Def {
                        identify Member by id
                    }
                    in TypeRef { property id refers-to Def }
                    in Use { property id refers-to Member from typeRef.id }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun errorsOf(sentence: String): List<String> {
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            return result.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun from_reference_of_child_not_yet_walked() {
        assertEquals(emptyList(), errorsOf("def D { m x } use D.x"))
    }

    @Test
    fun from_reference_of_child_not_yet_walked__in_nested_scope() {
        assertEquals(emptyList(), errorsOf("package P { def D { m x } use D.x }"))
    }

    @Test
    fun from_reference_of_child_not_yet_walked__unknown_member() {
        val errors = errorsOf("def D { m x } use D.y")
        assertEquals(1, errors.size, errors.toString())
        assertTrue(errors[0].contains("'y'"), errors.toString())
    }

    @Test
    fun from_reference_of_child_not_yet_walked__unknown_def() {
        val errors = errorsOf("def D { m x } use E.x")
        assertTrue(errors.any { it.contains("'E'") }, errors.toString())
    }
}
