/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.typemodel

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.grammarTypemodel.builder.grammarTypeModel
import net.akehurst.language.grammarTypemodel.builder.grammarTypeNamespace
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_typemodelFromTransform {

    companion object {
        fun test(grammarStr: String, transformStr: String, expected: TypesDomain) {
            val res = Agl.processorFromStringSimple(
                grammarDefinitionStr = GrammarString(grammarStr),
                transformStr = AsmTransformString(transformStr),
                referenceStr = null
            )
            assertTrue(res.issues.isEmpty(), res.issues.toString())
            val actualTm = res.processor!!.typesDomain
            assertTrue(res.processor!!.allIssues.isEmpty(), res.processor!!.allIssues.toString())
            assertEquals(expected.asString(), actualTm.asString())
        }
    }

    @Test
    fun rule_creates_type_with_different_name_same_namespace() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a '1' ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val transformStr = """
            namespace test
            asm-transform Test {
                #override-default-transform
                S : S2
            }
        """.trimIndent()

        val expected = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S2") {
                    propertyPrimitiveType("a", "String", false)
                }
            }
        }
        test(grammarStr, transformStr, expected)
    }

    // TF6 (David 2026-12-24): 'S : S2' where S2 is an imported data type uses that type, no new type is made
    private fun testImported(typesStr: String, transformStr: String, sentence: String, expectedAsm: String) {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(
            grammarDefinitionStr = GrammarString(grammarStr),
            typeStr = TypesString(typesStr),
            transformStr = AsmTransformString(transformStr),
            referenceStr = null
        )
        assertTrue(res.issues.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        assertTrue(proc.allIssues.isEmpty(), proc.allIssues.toString())
        val grammarNs = proc.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))
        assertEquals(null, grammarNs?.findOwnedTypeOrNull(SimpleName("S2")), "no type S2 is made in the grammar's namespace")
        val result = proc.process(sentence)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertEquals(expectedAsm, result.asm!!.asString())
    }

    @Test
    fun rule_creates_type_from_imported_external_namespace() {
        val typesStr = """
            namespace types
              import std
              data S2 { val a: String }
        """.trimIndent()
        val transformStr = """
            namespace test
            asm-transform Test {
                #override-default-transform
                import-types types
                S : S2
            }
        """.trimIndent()
        testImported(typesStr, transformStr, "a", "types.S2() { a := 'a' }")
    }

    @Test
    fun rule_creates_type_from_imported_declared_namespace() {
        // the imported type has more properties than the default transform sets
        val typesStr = """
            namespace types
              import std
              data S2 { val a: String  val b: String? }
        """.trimIndent()
        val transformStr = """
            namespace test
            asm-transform Test {
                #override-default-transform
                import-types types
                S : S2
            }
        """.trimIndent()
        testImported(typesStr, transformStr, "a", "types.S2() { a := 'a' }")
    }

    @Test
    fun rule_type_from_imported_namespace_without_default_property__error() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(
            grammarDefinitionStr = GrammarString(grammarStr),
            typeStr = TypesString(
                """
                namespace types
                  import std
                  data S2 { val x: String }
                """.trimIndent()
            ),
            transformStr = AsmTransformString(
                """
                namespace test
                asm-transform Test {
                    #override-default-transform
                    import-types types
                    S : S2
                }
                """.trimIndent()
            ),
            referenceStr = null
        )
        // issues of the transform definition are given when the processor is used
        val errs = res.processor!!.process("a").allIssues.errors.map { it.message }
        assertEquals(
            listOf("In the transform definition of the language: Cannot change only the type of rule 'S' to 'types.S2': it has no property 'a'; use 'S2() { ... }'"),
            errs.filter { it.contains("Cannot change only the type") },
            errs.joinToString("\n")
        )
    }
}