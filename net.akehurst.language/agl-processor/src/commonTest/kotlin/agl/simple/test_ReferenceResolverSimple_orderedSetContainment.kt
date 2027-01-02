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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Elements held in an OrderedSet (or Set) property, e.g. given by 'children.toOrderedSet()' in an asm-transform,
 * are contained elements like those in a List: they are identified in scopes, have a '\$container'/'\$owner'
 * and their references are resolved (found by the SysML v2.1 std-metamodel transforms).
 */
class test_ReferenceResolverSimple_orderedSetContainment {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = element* ;
                element = def | use | ref ;
                ref = 'ref' ID ;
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
                    identify Def by id
                    scope Def {
                        identify Member by id
                    }
                    in TypeRef { property id refers-to Def }
                    in Use { property id refers-to Member from typeRef.id }
                    in Ref { property id refers-to Def from ${'$'}container }
                }
            """.trimIndent()
        )

        fun errorsOf(collection: String, sentence: String): List<String> {
            val transformStr = AsmTransformString(
                """
                #override-default-transform
                #create-missing-types
                namespace test
                asm-transform Test {
                    unit: Unit() { element := children.$collection }
                }
                """.trimIndent()
            )
            val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, transformStr = transformStr, referenceStr = referenceStr).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            return result.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun elements_in_list() {
        assertEquals(emptyList(), errorsOf("toList()", "def D { m x } use D.x"))
    }

    @Test
    fun elements_in_orderedSet() {
        assertEquals(emptyList(), errorsOf("toOrderedSet()", "def D { m x } use D.x"))
    }

    @Test
    fun elements_in_set() {
        assertEquals(emptyList(), errorsOf("toSet()", "def D { m x } use D.x"))
    }

    @Test
    fun container_of_element_in_orderedSet() {
        assertEquals(emptyList(), errorsOf("toOrderedSet()", "def D { m x } ref D"))
    }

    @Test
    fun container_of_element_in_set() {
        assertEquals(emptyList(), errorsOf("toSet()", "def D { m x } ref D"))
    }

    @Test
    fun elements_in_orderedSet__unknown_member() {
        val errors = errorsOf("toOrderedSet()", "def D { m x } use D.y")
        assertEquals(1, errors.size, errors.toString())
        assertTrue(errors[0].contains("'y'"), errors.toString())
    }
}
