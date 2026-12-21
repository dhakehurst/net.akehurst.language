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

package net.akehurst.language.m2mTransformTest.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.api.M2mTransformTestExpectHolds
import net.akehurst.language.m2mTransform.api.M2mTransformTestExpectTarget
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.api.processor.CompletionItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_M2mTransformTestLanguage {

    private companion object {
        val m2m: M2mTransformDomain by lazy {
            // parsed only (no semantic analysis), the tests only need the transform names and domains
            val res = Agl.registry.agl.m2mTransform.processor!!.process(
                """
                namespace example
                transform ShapesToDrawing(s:Shapes, d:Drawing) {
                  top relation CircleDisc {
                    domain s c:Circle { name == n }
                    domain d disc:Disc { label == n }
                  }
                  relation Inner {
                    domain s c:Circle { name == n }
                    domain d disc:Disc { label == n }
                  }
                  top mapping CircleToDisc {
                    domain s c:Circle { name == n }
                    domain d disc:Disc := Disc() { label := n }
                  }
                }
                """.trimIndent(),
                Agl.options { semanticAnalysis { enabled(false) } }
            )
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }

        fun process(text: String) = Agl.registry.agl.m2mTransformTest.processor!!.process(
            text,
            Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
    }

    @Test
    fun identity() {
        assertEquals("net.akehurst.language.M2mTransformTest", M2mTransformTest.identity.value)
    }

    @Test
    fun process_grammarString_EQ_grammarModel() {
        val res = Agl.registry.agl.grammar.processor!!.process(
            AglBase.grammarString + "\n" + AglExpressions.grammarString + "\n" + M2mTransformTest.grammarString,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromRegistryGrammars(Agl.registry))
                }
            }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val actual = res.asm!!.findDefinitionByQualifiedNameOrNull(M2mTransformTest.defaultTargetGrammar.qualifiedName)!!.asString()
        val expected = M2mTransformTest.defaultTargetGrammar.asString()
        assertEquals(expected, actual)
    }

    @Test
    fun transform_resolved_qualified() {
        val res = process(
            """
            namespace example.test
            transform-test ShapesToDrawingTest for example.ShapesToDrawing {
              test-case OneCircle {
                domain s := Circle() { name := 'c' }
                domain d := Disc() { label := 'c' }
              }
            }
            """.trimIndent()
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val test = res.asm!!.allTransformTest.single()
        assertEquals("example.test.ShapesToDrawingTest", test.qualifiedName.value)
        assertEquals("example.ShapesToDrawing", test.transform.resolved?.qualifiedName?.value)
        assertEquals(setOf(DomainReference("s"), DomainReference("d")), test.domainParameter.map { it.name }.toSet())
        assertEquals(setOf(DomainReference("s"), DomainReference("d")), test.findOwnedTestCaseOrNull(SimpleName("OneCircle"))!!.domain.map { it.domainRef }.toSet())
    }

    @Test
    fun transform_resolved_simple_name_by_import() {
        val res = process(
            """
            namespace example.test
              import example
            transform-test ShapesToDrawingTest for ShapesToDrawing {
            }
            """.trimIndent()
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertEquals("example.ShapesToDrawing", res.asm!!.allTransformTest.single().transform.resolved?.qualifiedName?.value)
    }

    @Test
    fun transform_not_found() {
        val res = process(
            """
            namespace example.test
            transform-test T for Unknown {
            }
            """.trimIndent()
        )
        assertEquals(listOf("Transform 'Unknown' not found for transform-test 'T'."), res.allIssues.errors.map { it.message })
    }

    @Test
    fun domain_not_of_transform() {
        val res = process(
            """
            namespace example.test
            transform-test T for example.ShapesToDrawing {
              test-case C {
                domain s := 'a'
                domain x := 'b'
              }
            }
            """.trimIndent()
        )
        assertEquals(
            listOf("In test-case 'C' of transform-test 'T', 'x' is not a domain of transform 'example.ShapesToDrawing'."),
            res.allIssues.errors.map { it.message }
        )
    }

    @Test
    fun duplicates() {
        val res = process(
            """
            namespace example.test
            transform-test T for example.ShapesToDrawing {
              test-case C {
                domain s := 'a'
                domain s := 'b'
              }
              test-case C {
                domain s := 'a'
                domain d := 'b'
              }
            }
            transform-test T for example.ShapesToDrawing {
            }
            """.trimIndent()
        )
        assertEquals(
            setOf(
                "test-case 'C' gives domain 's' more than once.",
                "transform-test 'T' already contains a test-case named 'C'.",
                "namespace 'example.test' already contains a transform-test named 'T'.",
                // the second 'domain s' is not kept, so test-case 'C' gives only one domain
                "In test-case 'C' of transform-test 'T', at least two domains must be given (or one domain and an 'expect target')."
            ),
            res.allIssues.errors.map { it.message }.toSet()
        )
    }

    @Test
    fun asString() {
        val text = """
            transform-test T for example.ShapesToDrawing {
              test-case C {
                domain s := 'a'
                domain d := 'b'
              }
            }
        """.trimIndent()
        val res = process("namespace example.test\n" + text)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertEquals(text, res.asm!!.allTransformTest.single().asString())
    }

    @Test
    fun expectations_parsed_and_asString() {
        val text = """
            transform-test T for example.ShapesToDrawing {
              test-case C1 {
                domain s := 'a'
                domain d := 'b'
                expect holds
              }
              test-case C2 {
                domain s := 'a'
                domain d := 'b'
                expect not holds CircleDisc direction d
                expect holds direction s
              }
              test-case C3 {
                domain s := 'a'
                expect target d := 'b'
              }
              test-case C4 {
                domain s := 'a'
                domain d := 'b'
              }
            }
        """.trimIndent()
        val res = process("namespace example.test\n" + text)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val test = res.asm!!.allTransformTest.single()
        assertEquals(text, test.asString())
        val c2 = test.findOwnedTestCaseOrNull(SimpleName("C2"))!!.expectation
        val e0 = c2[0] as M2mTransformTestExpectHolds
        assertEquals(false, e0.holds)
        assertEquals(SimpleName("CircleDisc"), e0.relation)
        assertEquals(DomainReference("d"), e0.direction)
        val e1 = c2[1] as M2mTransformTestExpectHolds
        assertEquals(true, e1.holds)
        assertEquals(null, e1.relation)
        assertEquals(DomainReference("s"), e1.direction)
        val c3 = test.findOwnedTestCaseOrNull(SimpleName("C3"))!!.expectation.single() as M2mTransformTestExpectTarget
        assertEquals(DomainReference("d"), c3.domain)
        assertTrue(test.findOwnedTestCaseOrNull(SimpleName("C4"))!!.expectation.isEmpty())
    }

    @Test
    fun expectations_semantic_errors() {
        val res = process(
            """
            namespace example.test
            transform-test T for example.ShapesToDrawing {
              test-case C1 {
                domain s := 'a'
                domain d := 'b'
                expect not holds Unknown
                expect not holds Inner
                expect not holds CircleToDisc
                expect holds direction x
              }
              test-case C2 {
                domain s := 'a'
                domain d := 'b'
                expect target d := 'b'
                expect target x := 'b'
              }
              test-case C3 {
                domain s := 'a'
                expect target d := 'b'
                expect target d := 'c'
                expect holds
              }
              test-case C4 {
                domain s := 'a'
              }
            }
            """.trimIndent()
        )
        assertEquals(
            setOf(
                "In test-case 'C1' of transform-test 'T', transform 'example.ShapesToDrawing' has no relation named 'Unknown'.",
                "In test-case 'C1' of transform-test 'T', relation 'Inner' of transform 'example.ShapesToDrawing' is not a top relation.",
                "In test-case 'C1' of transform-test 'T', rule 'CircleToDisc' of transform 'example.ShapesToDrawing' is not a relation.",
                "In test-case 'C1' of transform-test 'T', direction 'x' is not a domain of transform 'example.ShapesToDrawing'.",
                "In test-case 'C2' of transform-test 'T', domain 'd' is given and also expected as target.",
                "In test-case 'C2' of transform-test 'T', target 'x' is not a domain of transform 'example.ShapesToDrawing'.",
                "In test-case 'C3' of transform-test 'T', target 'd' is expected more than once.",
                "In test-case 'C3' of transform-test 'T', 'expect target' cannot be combined with 'expect holds' or 'expect not holds'.",
                "In test-case 'C4' of transform-test 'T', at least two domains must be given (or one domain and an 'expect target').",
            ),
            res.allIssues.errors.map { it.message }.toSet()
        )
    }

    private fun referredAt(sentence: String): List<Pair<String, String>> {
        val res = Agl.registry.agl.m2mTransformTest.processor!!.expectedItemsAt(
            sentence, sentence.length,
            Agl.options { completionProvider { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        return res.items.filter { it.kind == CompletionItemKind.REFERRED }.map { Pair(it.label, it.text) }
    }

    private val tcStart = "namespace example.test\ntransform-test T for example.ShapesToDrawing {\n  test-case C {\n    domain s := 'a'\n"

    @Test
    fun completion_relation_names() {
        assertEquals(listOf(Pair("relation", "CircleDisc")), referredAt(tcStart + "    expect holds "))
        assertEquals(listOf(Pair("relation", "CircleDisc")), referredAt(tcStart + "    expect not holds "))
    }

    @Test
    fun completion_domain_names() {
        val domains = listOf(Pair("domain", "d"), Pair("domain", "s"))
        assertEquals(domains, referredAt(tcStart + "    domain ").sortedBy { it.second })
        assertEquals(domains, referredAt(tcStart + "    expect holds CircleDisc direction ").sortedBy { it.second })
        assertEquals(domains, referredAt(tcStart + "    expect target ").sortedBy { it.second })
    }
}
