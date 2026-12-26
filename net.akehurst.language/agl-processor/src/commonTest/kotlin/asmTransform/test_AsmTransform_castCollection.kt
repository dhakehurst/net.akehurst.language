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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * NC6 (a): at run time a list may be typed List<Any>, 'c as List<T>' is defined when every element is a T.
 */
class test_AsmTransform_castCollection {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                qref = [reference / '::']+ ;
                reference = NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        fun process(partsExpression: String, sentence: String = "a :: b") = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR),
            transformStr = AsmTransformString(
                """
                #create-missing-types
                #override-default-transform
                namespace test
                asm-transform Test {
                    qref: QualifiedReference() { parts := $partsExpression }
                    reference: Reference() { to := child[0] as String }
                }
                """.trimIndent()
            )
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!.process(sentence)
    }

    @Test
    fun all_elements_conform__cast_succeeds() {
        val res = process("children.items as List<Reference>")
        assertTrue(res.allIssues.errors.isEmpty() && res.allIssues.warnings.isEmpty(), res.allIssues.toString())
        val expected = """
            test.Test.QualifiedReference() { parts := List(
              test.Test.Reference() { to := 'a' },
              test.Test.Reference() { to := 'b' }
            ) }
        """.trimIndent()
        assertEquals(expected, res.asm!!.asString().trim())
    }

    @Test
    fun supertype_collection__cast_succeeds() {
        val res = process("children.items as Collection<Reference>")
        assertTrue(res.allIssues.errors.isEmpty() && res.allIssues.warnings.isEmpty(), res.allIssues.toString())
    }

    @Test
    fun an_element_does_not_conform__error_and_nothing() {
        // Q4 (David 25 Dec 2026): a failed 'as' is an ERROR; no catch point, so the evaluation of the value fails, it is \$nothing
        val res = process("children.items as List<String>")
        val errors = res.allIssues.errors.map { it.message }
        assertEquals(1, errors.size, res.allIssues.toString())
        assertTrue(errors[0].startsWith("Cannot cast a value of type 'std.List<std.Any>' to 'std.List<std.String>'"), errors[0])
        // 'parts' is not nullable, so there is no catch point: the whole object of the rule is \$nothing
        assertEquals("\$nothing", res.asm!!.asString().trim())
    }

    @Test
    fun nested_collection_elements_conform__cast_succeeds() {
        // the elements are themselves lists typed List<Any> at run time: NC6 (a) applies to them too
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                qrefs = [qref / ',']+ ;
                qref = [NAME / '::']+ ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(
            GrammarString(grammar),
            transformStr = AsmTransformString(
                """
                #create-missing-types
                #override-default-transform
                namespace test
                asm-transform Test {
                    qrefs: Names() { names := (children.items as List<List<String>>).toOrderedSet() }
                    qref: children.items.map({ n -> n as String }) as List<Any>
                }
                """.trimIndent()
            )
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!.process("a :: b, c")
        assertTrue(res.allIssues.errors.isEmpty() && res.allIssues.warnings.isEmpty(), res.allIssues.toString())
        val expected = """
            test.Test.Names() { names := OrderedSet(
              List(
                'a',
                'b'
              ),
              List('c')
            ) }
        """.trimIndent()
        assertEquals(expected, res.asm!!.asString().trim())
    }
}
