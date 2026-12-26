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

package net.akehurst.language.expressions.processor

import net.akehurst.language.expressions.api.NamedTypeReference
import net.akehurst.language.base.api.key
import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.InfixExpression
import net.akehurst.language.expressions.api.MethodCall
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * EP45 (David 2026-12-08): 's.toEnum<E>()' converts a String to the literal of enum type E (type arguments on method calls).
 */
class test_Expressions_toEnum {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'k' kind ;
                leaf kind = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              enum Kind { alpha, beta }
              data Thing {
                var k: Kind?
              }
        """.trimIndent()

        fun transform(valueExpr: String) = """
            namespace test
            asm-transform Test {
                import-types test.model
                S: Thing() { k := $valueExpr }
                kind: ${'$'}matchedText as String
            }
        """.trimIndent()

        fun processor(valueExpr: String) =
            Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(transform(valueExpr)))
    }

    @Test
    fun parse__method_call_with_type_argument() {
        val r = Agl.registry.agl.expressions.processor!!.process("x.toEnum<a.B>()")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val nav = assertIs<NavigationExpression>(r.asm)
        val mc = assertIs<MethodCall>(nav.parts.single())
        assertEquals("toEnum", mc.methodName)
        assertEquals("a.B", (mc.typeArguments.single() as NamedTypeReference).typeDefinition.key.asString("."))
        assertEquals("x.toEnum<a.B>()", r.asm!!.asString())
    }

    @Test
    fun parse__comparison_is_not_a_method_call() {
        val r = Agl.registry.agl.expressions.processor!!.process("x.a < b")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertIs<InfixExpression>(r.asm)
    }

    @Test
    fun type__is_the_enum_type_nullable() {
        val tm = typesDomain("Test", true) {
            namespace("test") {
                enum("Kind", listOf("alpha", "beta"))
                data("Test") {
                    propertyPrimitiveType("s", "String", false)
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!
        val kind = tm.findFirstDefinitionOrNull(SimpleName("Kind"))!!
        for (strict in listOf(false, true)) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val actual = ExpressionTypeResolver(tm, dt.namespace, issues, strict = strict).typeOfExpressionStr("s.toEnum<Kind>()", dt)
            assertTrue(issues.errors.isEmpty(), issues.toString())
            assertEquals(kind.type(emptyList(), true), actual, "strict=$strict")
        }
    }

    @Test
    fun type__not_an_enum_type_is_an_error() {
        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyPrimitiveType("s", "String", false)
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!
        for (expr in listOf("s.toEnum<Test>()", "s.toEnum()", "s.toInteger<Test>()")) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            ExpressionTypeResolver(tm, dt.namespace, issues, strict = true).typeOfExpressionStr(expr, dt)
            assertTrue(issues.errors.isNotEmpty(), "expected an error for '$expr'")
        }
    }

    @Test
    fun transform__gives_the_literal() {
        val res = processor("child[1].toEnum<Kind>()")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("k beta")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val expected = """
            test.model.Thing() { k := test.model.Kind.beta }
        """.trimIndent()
        assertEquals(expected, r.asm!!.asString().trim())
    }

    @Test
    fun transform__unknown_literal_is_nothing_with_warning() {
        val res = processor("child[1].toEnum<Kind>()")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("k gamma")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertTrue(r.allIssues.any { it.kind == LanguageIssueKind.WARNING && it.message.contains("no literal 'gamma'") }, r.allIssues.toString())
        val expected = """
            test.model.Thing() { k := ${'$'}nothing }
        """.trimIndent()
        assertEquals(expected, r.asm!!.asString().trim())
    }
}
