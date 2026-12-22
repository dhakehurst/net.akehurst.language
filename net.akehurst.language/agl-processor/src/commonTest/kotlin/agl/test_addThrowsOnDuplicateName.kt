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

package net.akehurst.language.agl

import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.m2mTransform.asm.M2MTransformTestDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformNamespaceDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformRuleSetDefault
import net.akehurst.language.types.api.MethodName
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeParameterSimple
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.grammar.builder.grammar
import net.akehurst.language.reference.builder.crossReferenceDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * EC1 (David 22 Dec 2026): add functions used from code throw on a duplicate name (std Kotlin way);
 * processors check before adding and report an issue, keeping the first.
 * EC2 (David 22 Dec 2026): builders used from code throw on a duplicate too.
 */
class test_addThrowsOnDuplicateName {

    private val m2mProc get() = Agl.registry.agl.m2mTransform.processor!!

    // --- add functions throw ---

    @Test
    fun addMethod_duplicate_throws() {
        val td = typesDomain("test", true) { namespace("ns") { data("A") {} } }.findFirstDefinitionOrNull(SimpleName("A"))!!
        td.appendMethodPrimitive(MethodName("f"), emptyList(), StdLibDefault.String, "")
        assertFailsWith<IllegalStateException> { td.appendMethodPrimitive(MethodName("f"), emptyList(), StdLibDefault.String, "") }
        assertEquals(1, td.method.size)
    }

    @Test
    fun addTypeParameter_duplicate_throws() {
        val td = typesDomain("test", true) { namespace("ns") { data("A") {} } }.findFirstDefinitionOrNull(SimpleName("A"))!!
        td.addTypeParameter(TypeParameterSimple(SimpleName("T")))
        assertFailsWith<IllegalStateException> { td.addTypeParameter(TypeParameterSimple(SimpleName("T"))) }
        assertEquals(1, td.typeParameters.size)
    }

    @Test
    fun m2m_addRule_duplicate_throws() {
        val res = m2mProc.process(
            """
            namespace test
            transform T(a:A, b:B) {
                relation R { domain a x:X { } domain b y:Y { } }
            }
            """.trimIndent()
        )
        val rs = res.asm!!.allTransformRuleSet.single() as M2mTransformRuleSetDefault
        val r = rs.rule.single()
        assertFailsWith<IllegalStateException> { rs.addRule(r) }
        assertEquals(1, rs.rule.size)
    }

    @Test
    fun m2m_addTestDefinition_duplicate_throws() {
        val ns = M2mTransformNamespaceDefault(QualifiedName("test"))
        M2MTransformTestDefault(ns, SimpleName("T"), emptyList())
        assertFailsWith<IllegalStateException> { M2MTransformTestDefault(ns, SimpleName("T"), emptyList()) }
        assertEquals(1, ns.testDefinition.size)
    }

    @Test
    fun addTestCase_duplicate_throws() {
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
            """
            namespace example.test
            transform-test T for example.X {
              test-case C {
                domain s := A() {}
                domain t := B() {}
              }
            }
            """.trimIndent()
        )
        val def = res.asm!!.namespace.single().definition.single() as net.akehurst.language.m2mTransformTest.asm.M2mTransformTestDefinitionDefault
        assertFailsWith<IllegalStateException> { def.addTestCase(def.testCase.single()) }
        assertEquals(1, def.testCase.size)
    }

    // --- processors report and carry on ---

    @Test
    fun types_duplicate_type_parameter_is_an_error() {
        val res = Agl.registry.agl.types.processor!!.process(
            """
            namespace test
              data A<T, T> { }
            """.trimIndent()
        )
        val messages = res.allIssues.errors.map { it.message }
        assertTrue(messages.any { it == "Type parameter 'T' of 'test.A' is already declared" }, messages.toString())
        assertEquals(1, res.asm!!.findFirstDefinitionOrNull(SimpleName("A"))!!.typeParameters.size)
    }

    @Test
    fun m2m_duplicate_transform_is_an_error() {
        val res = m2mProc.process(
            """
            namespace test
            transform T(a:A, b:B) { }
            transform T(a:A, b:B) { }
            """.trimIndent()
        )
        val messages = res.allIssues.errors.map { it.message }
        assertTrue(messages.any { it == "namespace 'test' already contains a transform named 'T'." }, messages.toString())
        assertEquals(1, res.asm!!.allTransformRuleSet.size)
    }

    @Test
    fun m2m_duplicate_rule_is_an_error_and_first_kept() {
        val res = m2mProc.process(
            """
            namespace test
            transform T(a:A, b:B) {
                relation R { domain a x:X { } domain b y:Y { } }
                relation R { domain a x:X { } domain b y:Y { } }
            }
            """.trimIndent()
        )
        val messages = res.allIssues.errors.map { it.message }
        assertEquals(listOf("Rule 'R' is defined more than once in transform 'T'."), messages.filter { it.startsWith("Rule 'R'") })
        assertEquals(1, res.asm!!.allTransformRuleSet.single().rule.size)
    }

    @Test
    fun m2m_duplicate_transform_test_is_an_error() {
        val res = m2mProc.process(
            """
            namespace test
            transform-test Test(d1:D1, d2:D2) { }
            transform-test Test(d1:D1, d2:D2) { }
            """.trimIndent(),
            Agl.options { parse { goalRuleName("testUnit") } }
        )
        val messages = res.allIssues.errors.map { it.message }
        assertTrue(messages.any { it == "namespace 'test' already contains a transform-test named 'Test'." }, messages.toString())
    }

    // --- builders throw (EC2) ---

    @Test
    fun grammar_builder_duplicate_rule_throws() {
        assertFailsWith<IllegalStateException> {
            grammar("test", "G") {
                concatenation("S") { lit("a") }
                concatenation("S") { lit("b") }
            }
        }
    }

    @Test
    fun reference_builder_duplicate_scope_throws() {
        assertFailsWith<IllegalStateException> {
            crossReferenceDomain("Test") {
                declarationsFor("test") {
                    scope("A") { }
                    scope("A") { }
                }
            }
        }
    }

    @Test
    fun asmTransform_builder_duplicate_rule_throws() {
        val types = typesDomain("test", true) { namespace("ns") { data("A") {} } }
        assertFailsWith<IllegalStateException> {
            asmTransform("test", types, false) {
                namespace("ns") {
                    ruleSet("T") {
                        leafStringRule("a")
                        leafStringRule("a")
                    }
                }
            }
        }
    }
}
