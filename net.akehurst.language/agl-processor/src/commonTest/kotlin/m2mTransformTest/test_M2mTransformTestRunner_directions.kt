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
 * the test runner checks only the directions that the expectations of a test case ask about,
 * and an error in a direction fails only the expectations that include that direction
 */
class test_M2mTransformTestRunner_directions {

    private companion object {
        val S_TYPES = """
            namespace s  import std  data A { val name: String }
        """.trimIndent()
        val D_TYPES = """
            namespace d  import std  data B { val label: String }
        """.trimIndent()
        val sTypes by lazy { TypesDomainSimple.fromString(SimpleName("S"), SentenceContextAny(), TypesString(S_TYPES)).asm!! }
        val dTypes by lazy { TypesDomainSimple.fromString(SimpleName("D"), SentenceContextAny(), TypesString(D_TYPES)).asm!! }
        val typeDomains by lazy { mapOf(DomainReference("s") to sTypes, DomainReference("d") to dTypes) }

        /** towards 's', 'n' has no value: it could only be found by inverting n + '!' */
        fun transform(whenExpr: String) = """
            namespace test
            transform T(s: S, d: D) {
                import-types s
                import-types d
                top relation R {
                    domain s a: A { name == n }
                    domain d b: B { label == n + '!' }
                    when { $whenExpr }
                }
            }
        """.trimIndent()

        fun run(whenExpr: String, testText: String): M2mTransformTestResult {
            val m2m = Agl.m2mTransformDomain(M2mTransformString(transform(whenExpr)), typeDomains).let {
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

        const val MSG_N = "Relation 'R' cannot be checked towards domain 's': its 'when' uses 'n', which has no value before domain 's' is matched."

        fun M2mTransformTestResult.case(name: String) = testCase.single { it.testCase.value == name }

        fun testText(expectations: String) = """
            namespace test
            transform-test TT for T {
                test-case OneDirection {
                    domain s := A() { name := 'x1' }
                    domain d := B() { label := 'x1!' }
                    $expectations
                }
            }
        """.trimIndent()
    }

    private fun assertOneDirectionPasses(whenExpr: String) {
        val res = run(whenExpr, testText("expect holds R direction d"))
        assertTrue(res.case("OneDirection").passed, res.asString())
        assertEquals(setOf(DomainReference("d")), res.case("OneDirection").checkResult!!.ruleCheck.map { it.direction }.toSet())
    }

    @Test
    fun when_method_call_on_variable() = assertOneDirectionPasses("n.hasInfix('x')")

    @Test
    fun when_method_call_on_property() = assertOneDirectionPasses("a.name.hasInfix('x')")

    @Test
    fun when_method_call_compared() = assertOneDirectionPasses("n.hasInfix('x') == true")

    @Test
    fun when_split_size() = assertOneDirectionPasses("n.split('x').size == 2")

    /** MT-Q35: towards 's' a comparison no longer gives false silently (the relation would hold unchecked), it is the same ERROR */
    @Test
    fun when_comparison_without_direction() {
        val res = run("n.hasInfix('x') == true", testText("expect holds R"))
        assertEquals(listOf("'expect holds R' failed:\n    Check error: $MSG_N"), res.case("OneDirection").failures, res.asString())
    }

    @Test
    fun expectation_without_direction_checks_every_direction() {
        val res = run("n.hasInfix('x')", testText("expect holds R"))
        val f = res.case("OneDirection")
        assertEquals(false, f.passed, res.asString())
        assertEquals(1, f.failures.size, res.asString())
        assertEquals("'expect holds R' failed:\n    Check error: $MSG_N", f.failures.single(), res.asString())
        assertEquals(setOf(DomainReference("s"), DomainReference("d")), f.checkResult!!.ruleCheck.map { it.direction }.toSet())
    }

    @Test
    fun two_expectations_in_different_directions() {
        val res = run(
            "n.hasInfix('x')", testText(
                """
                expect holds R direction d
                expect holds R direction s
                """.trimIndent()
            )
        )
        val f = res.case("OneDirection")
        assertEquals(false, f.passed, res.asString())
        // only the expectation towards 's', where the 'when' cannot be evaluated, fails
        assertEquals(1, f.failures.size, res.asString())
        assertEquals("'expect holds R direction s' failed:\n    Check error: $MSG_N", f.failures.single(), res.asString())
        assertTrue(f.checkResult!!.ruleCheckFor(SimpleName("R"), DomainReference("d")).single().holds, res.asString())
    }

}
