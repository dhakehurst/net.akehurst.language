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
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * L7 (D6b, David 29 Dec 2026): Set elements may hold references; elements that become equal at resolution merge, the first is kept.
 */
class test_ReferenceResolverSimple_setMerge {

    private companion object {
        val processor = Agl.processorFromStringSimple(
            GrammarString(
                """
                namespace test
                grammar Test {
                    skip leaf WS = "\s+" ;
                    rule = NAME '{' decl* '}' 'use' NAME NAME ;
                    decl = NAME ':' NAME ';' ;
                    leaf NAME = "[a-z]+" ;
                }
                """.trimIndent()
            ),
            typeStr = TypesString(
                """
                namespace test.model
                  import std
                  data Rule {
                    var name: String
                    cmp var declaration: List<Decl>
                    ref var used: Set<Decl>
                  }
                  data Decl {
                    var name: String
                    var value: String
                  }
                """.trimIndent()
            ),
            transformStr = AsmTransformString(
                """
                namespace test
                asm-transform Test {
                    import-types test.model
                    rule: Rule() {
                        name := child[0]
                        declaration := with(child[2]) children as List<Decl>
                        &used := Set(List(child[5] as String), List(child[6] as String))
                    }
                    decl: Decl() { name := child[0]  value := child[2] }
                }
                """.trimIndent()
            ),
            // a Decl is found by its name and by its value
            referenceStr = CrossReferenceString(
                """
                namespace test.model
                  identify Decl by name | value
                  references {
                    in Rule { property used refers-to Decl }
                  }
                """.trimIndent()
            )
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
    }

    private fun usedOf(sentence: String): List<Any?> {
        val res = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val rule = res.asm!!.root.first() as AsmStructure
        val used = rule.getProperty(PropertyValueName("used"))
        return (used as Collection<*>).toList()
    }

    @Test
    fun references_to_the_same_object_merge() {
        // 'a' and 'x' both name the Decl 'a : x'
        val used = usedOf("r { a : x ; b : y ; } use a x")
        assertEquals(1, used.size, used.toString())
        assertEquals("a", ((used.first() as AsmReference).value as AsmStructure).getProperty(PropertyValueName("name")))
    }

    @Test
    fun references_to_different_objects_stay() {
        val used = usedOf("r { a : x ; b : y ; } use a b")
        assertEquals(2, used.size, used.toString())
    }
}
