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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The values of a Map built by a transform (e.g. `.map({ d -> Pair(d.name, d) }).asMap`) are contained, as the elements of a List are:
 * they are shown in full by asString, are children of their owner, and are found by the references DSL.
 */
class test_AsmTransform_mapValues {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                rule = NAME '{' decl* '}' use? ;
                decl = NAME ':' NAME ';' ;
                use = 'use' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Rule {
                var name: String
                cmp var declaration: Map<String, Decl>
                ref var used: Decl?
              }
              data Decl {
                var name: String
                var value: String
              }
        """.trimIndent()
        val TRANSFORM = """
            namespace test
            asm-transform Test {
                import-types test.model
                rule: Rule() {
                    name := child[0]
                    declaration := (with(child[2]) children as List<Decl>).map({ d -> Pair(d.name, d) }).asMap as Map<String, Decl>
                    &used := with(child[4]) child[0]
                }
                decl: Decl() { name := child[0]  value := child[2] }
                use: child[1] as String
            }
        """.trimIndent()
        val REFERENCES = """
            namespace test
              references model {
                refer-to Decl by name
                in Rule {
                  property used refers-to Decl
                }
              }
        """.trimIndent()

        val processor = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR),
            typeStr = TypesString(TYPES),
            transformStr = AsmTransformString(TRANSFORM),
            referenceStr = CrossReferenceString(REFERENCES)
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
    }

    @Test
    fun asString_shows_map_values_in_full() {
        val res = processor.process("r { a : x ; b : y ; }")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val expected = """
            test.model.Rule() {
              name := 'r'
              declaration := Map(
                Pair('a', test.model.Decl() {
                  name := 'a'
                  value := 'x'
                }),
                Pair('b', test.model.Decl() {
                  name := 'b'
                  value := 'y'
                })
              )
              used := ${'$'}nothing
            }
        """.trimIndent()
        assertEquals(expected, res.asm!!.asString().trim())
    }

    @Test
    fun map_values_are_children() {
        val res = processor.process("r { a : x ; b : y ; }")
        val rule = res.asm!!.root.first() as AsmStructure
        assertEquals(listOf("a", "b"), rule.children.map { (it as AsmStructure).getProperty(PropertyValueName("name")) })
    }

    @Test
    fun reference_to_a_map_value_resolves() {
        val res = processor.process("r { a : x ; b : y ; } use b", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val rule = res.asm!!.root.first() as AsmStructure
        val ref = rule.getProperty(PropertyValueName("used")) as AsmReference
        assertNotNull(ref.value, res.asm!!.asString())
        assertEquals("b", ref.value!!.getProperty(PropertyValueName("name")))
    }


    @Test
    fun map_getOrNothing_by_key() {
        // EP63, C11 (David 28 Dec 2026): m.getOrNothing(k) gives the value for the key, $nothing when absent (m[k] fails for a missing key)
        // ('used' stays 'ref': the Decl is owned by the Map in 'declaration', a 'cmp' 'used' would own it twice, EXP-158/EXP-159)
        val proc = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR),
            typeStr = TypesString(TYPES),
            transformStr = AsmTransformString(
                """
                namespace test
                asm-transform Test {
                    import-types test.model
                    rule: Rule() {
                        name := child[0]
                        declaration := (with(child[2]) children as List<Decl>).map({ d -> Pair(d.name, d) }).asMap as Map<String, Decl>
                        used := ((with(child[2]) children as List<Decl>).map({ d -> Pair(d.name, d) }).asMap as Map<String, Decl>).getOrNothing(child[0])
                    }
                    decl: Decl() { name := child[0]  value := child[2] }
                    use: child[1] as String
                }
                """.trimIndent()
            )
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res1 = proc.process("b { a : x ; b : y ; }")
        assertTrue(res1.allIssues.errors.isEmpty(), res1.allIssues.toString())
        val usedValue = (res1.asm!!.root.first() as AsmStructure).getProperty(PropertyValueName("used"))
        val used = ((usedValue as? AsmReference)?.value ?: usedValue) as AsmStructure
        assertEquals("y", used.getProperty(PropertyValueName("value")))
        val res2 = proc.process("c { a : x ; }")
        assertTrue(res2.allIssues.errors.isEmpty(), res2.allIssues.toString())
        assertTrue(res2.asm!!.asString().contains("used := ${'$'}nothing"), res2.asm!!.asString())
    }

    @Test
    fun map_get_method_is_static_error() {
        // EP63: a Map is indexed by key, 'm[k]'; it has no method 'get'
        val tr = TRANSFORM.replace("&used := with(child[4]) child[0]", "used := ((with(child[2]) children as List<Decl>).map({ d -> Pair(d.name, d) }).asMap as Map<String, Decl>).get('a')")
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
        val res = AsmTransformDomainDefault.fromString(contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain), AsmTransformString(tr))
        assertTrue(res.allIssues.errors.any { it.message.contains("Type 'Map' has no method 'get'") }, res.allIssues.toString())
    }
}
