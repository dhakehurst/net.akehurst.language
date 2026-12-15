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

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Enum literals 'Kind.literal' (David 2026-12-10): a navigation whose start names an enum type, the next part is a literal.
 * A variable or a property of 'self' with the root name wins over the type (as in Kotlin); a qualified type name may be used.
 */
class test_Expressions_enumLiteral {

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
              enum Kind { alpha, beta, when, in, out }
              data Thing {
                cmp var k: Kind?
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
    fun parse__keyword_and_in_out_literals() {
        for (expr in listOf("Kind.when", "Kind.in", "Kind.out", "a.b.Kind.alpha")) {
            val r = Agl.registry.agl.expressions.processor!!.process(expr)
            assertTrue(r.allIssues.errors.isEmpty(), "$expr: ${r.allIssues}")
            assertIs<NavigationExpression>(r.asm)
            assertEquals(expr, r.asm!!.asString())
        }
    }

    @Test
    fun transform__fixed_literal() {
        for (lit in listOf("beta", "when", "in", "out")) {
            val res = processor("Kind.$lit")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val r = res.processor!!.process("k x")
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            assertEquals("test.model.Thing() { k := test.model.Kind.$lit }", r.asm!!.asString().trim())
        }
    }

    @Test
    fun transform__qualified_type_name() {
        val res = processor("test.model.Kind.alpha")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("k x")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertEquals("test.model.Thing() { k := test.model.Kind.alpha }", r.asm!!.asString().trim())
    }

    @Test
    fun transform__unknown_literal_is_a_static_error() {
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
        val res = AsmTransformDomainDefault.fromString(
            contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
            AsmTransformString(transform("Kind.gamma"))
        )
        val errors = res.allIssues.errors.map { it.message }
        assertTrue(errors.contains("Enum type 'test.model.Kind' has no literal 'gamma'"), errors.toString())
        // a known literal: no issue
        val ok = AsmTransformDomainDefault.fromString(
            contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
            AsmTransformString(transform("Kind.beta"))
        )
        assertTrue(ok.allIssues.errors.isEmpty() && ok.allIssues.warnings.isEmpty(), ok.allIssues.toString())
    }

    @Test
    fun type__literal_and_unknown_literal() {
        val tm = typesDomain("Test", true) {
            namespace("test") {
                enum("Kind", listOf("alpha", "beta"))
                data("Test") {
                    propertyPrimitiveType("s", "String", false)
                }
            }
        }
        val dt = tm.findFirstDefinitionByNameOrNull(SimpleName("Test"))!!
        val kind = tm.findFirstDefinitionByNameOrNull(SimpleName("Kind"))!!
        for (strict in listOf(false, true)) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            assertEquals(kind.type(), ExpressionTypeResolver(tm, dt.namespace, issues, strict = strict).typeOfExpressionStr("Kind.alpha", dt))
            assertEquals(kind.type(), ExpressionTypeResolver(tm, dt.namespace, issues, strict = strict).typeOfExpressionStr("test.Kind.beta", dt))
            assertTrue(issues.errors.isEmpty(), issues.toString())
            ExpressionTypeResolver(tm, dt.namespace, issues, strict = strict).typeOfExpressionStr("Kind.gamma", dt)
            assertEquals(listOf("Enum type 'test.Kind' has no literal 'gamma'"), issues.errors.map { it.message }, "strict=$strict")
        }
    }

    @Test
    fun type__variable_or_property_wins_over_enum_type() {
        val tm = typesDomain("Test", true) {
            namespace("test") {
                enum("Kind", listOf("alpha", "beta"))
                data("Holder") {
                    propertyPrimitiveType("alpha", "Integer", false)
                }
                data("Test") {
                    propertyDataTypeOf("Kind", "Holder", false)
                }
            }
        }
        val dt = tm.findFirstDefinitionByNameOrNull(SimpleName("Test"))!!
        val kind = tm.findFirstDefinitionByNameOrNull(SimpleName("Kind"))!!
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        // property 'Kind' of Test wins: Holder.alpha is an Integer
        val t1 = ExpressionTypeResolver(tm, dt.namespace, issues, strict = true).typeOfExpressionStr("Kind.alpha", dt)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals("Integer", t1.typeName.value)
        // on another type, Kind is the enum type
        val holder = tm.findFirstDefinitionByNameOrNull(SimpleName("Holder"))!!
        val t2 = ExpressionTypeResolver(tm, holder.namespace, issues, strict = true).typeOfExpressionStr("Kind.beta", holder)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(kind.type(), t2)
    }
}
