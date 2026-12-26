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
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * running transform tests: M2mTransformTestRunner
 */
class test_M2mTransformTestRunner {

    private companion object {
        val SHAPES_TYPES = """
            namespace shapes
              import std
              data Circle { constructor(val name: String)  val size: String? }
        """.trimIndent()
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc { constructor(val label: String)  val size: String? }
        """.trimIndent()
        val shapes by lazy { TypesDomainSimple.fromString(SimpleName("Shapes"), SentenceContextAny(), TypesString(SHAPES_TYPES)).asm!! }
        val drawing by lazy { TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES)).asm!! }
        val typeDomains by lazy { mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing) }

        val TRANSFORM = """
            namespace example
            transform ShapesToDrawing(s:Shapes, d:Drawing) {
              import-types shapes
              import-types drawing
              top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
              }
            }
        """.trimIndent()

        fun run(testText: String): M2mTransformTestResult {
            val m2m = Agl.m2mTransformDomain(M2mTransformString(TRANSFORM), typeDomains).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                it.asm!!
            }
            val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
                testText,
                Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
            )
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            return M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), typeDomains)
        }

        fun M2mTransformTestResult.case(name: String) = testCase.single { it.testCase.value == name }
    }

    @Test
    fun expect_holds_and_default() {
        val res = run(
            """
            namespace example
            transform-test T for ShapesToDrawing {
              test-case Default {
                domain s := Circle(name := 'c') {}
                domain d := Disc(label := 'c') {}
              }
              test-case Holds {
                domain s := Circle(name := 'c') {}
                domain d := Disc(label := 'c') {}
                expect holds
              }
              test-case HoldsFails {
                domain s := Circle(name := 'c') {}
                domain d := Disc(label := 'x') {}
                expect holds CircleDisc
              }
            }
            """.trimIndent()
        )
        assertTrue(res.case("Default").passed, res.asString())
        assertTrue(res.case("Holds").passed, res.asString())
        val f = res.case("HoldsFails")
        assertEquals(false, f.passed)
        assertTrue(f.failures.single().contains("no object in domain"), res.asString())
    }

    @Test
    fun expect_not_holds() {
        val res = run(
            """
            namespace example
            transform-test T for ShapesToDrawing {
              test-case WrongLabel {
                domain s := Circle(name := 'c') {}
                domain d := Disc(label := 'x') {}
                expect not holds CircleDisc
              }
              test-case WrongLabelDirection {
                domain s := Circle(name := 'c') {}
                domain d := Disc(label := 'x') {}
                expect not holds CircleDisc direction d
              }
              test-case NotHoldsFails {
                domain s := Circle(name := 'c') {}
                domain d := Disc(label := 'c') {}
                expect not holds
              }
            }
            """.trimIndent()
        )
        assertTrue(res.case("WrongLabel").passed, res.asString())
        assertTrue(res.case("WrongLabelDirection").passed, res.asString())
        val f = res.case("NotHoldsFails")
        assertEquals(listOf("'expect not holds' failed: it holds (2 bindings held)"), f.failures)
    }

    @Test
    fun expect_target() {
        val res = run(
            """
            namespace example
            transform-test T for ShapesToDrawing {
              test-case ToDisc {
                domain s := Circle(name := 'c') {}
                expect target d := Disc(label := 'c') {}
              }
              test-case ToDiscWrong {
                domain s := Circle(name := 'c') {}
                expect target d := Disc(label := 'x') {}
              }
              test-case ToCircle {
                domain d := Disc(label := 'c') {}
                expect target s := Circle(name := 'c') {}
              }
            }
            """.trimIndent()
        )
        assertTrue(res.case("ToDisc").passed, res.asString())
        assertTrue(res.case("ToCircle").passed, res.asString())
        val f = res.case("ToDiscWrong")
        assertEquals(1, f.failures.size, res.asString())
        assertTrue(f.failures.single().contains("label: expected 'x' but was 'c'"), res.asString())
    }

    @Test
    fun list_value_of_a_domain_gives_its_elements() {
        val res = run(
            """
            namespace example
            transform-test T for ShapesToDrawing {
              test-case Both {
                domain s := List(Circle(name := 'a') {}, Circle(name := 'b') {})
                domain d := List(Disc(label := 'b') {}, Disc(label := 'a') {})
              }
              test-case Missing {
                domain s := List(Circle(name := 'a') {}, Circle(name := 'b') {})
                domain d := List(Disc(label := 'a') {})
                expect not holds CircleDisc direction d
                expect holds CircleDisc direction s
              }
              test-case Targets {
                domain s := List(Circle(name := 'a') {}, Circle(name := 'b') {})
                expect target d := List(Disc(label := 'a') {}, Disc(label := 'b') {})
              }
            }
            """.trimIndent()
        )
        assertTrue(res.case("Both").passed, res.asString())
        assertTrue(res.case("Missing").passed, res.asString())
        assertTrue(res.case("Targets").passed, res.asString())
        assertEquals(2, res.case("Both").checkResult!!.ruleCheck.first().checked, res.asString())
    }

}
