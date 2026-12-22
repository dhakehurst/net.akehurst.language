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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.LiteralExpression
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.PropertyTemplateExpression
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestRunner
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Expression objects of the M2M ASM are created by reflection (application report, 22 Dec 2026):
 * the Expressions types are named after the Kotlin interfaces (e.g. LiteralExpression) and give the class that implements each.
 */
class test_M2mTransform_createExpressionObjects {

    private companion object {
        val ED = TypesDomainSimple.fromString(
            SimpleName("Ed"), SentenceContextAny(), TypesString(
                """
                namespace ed
                  import std
                  data Text { constructor(val value: String) }
                """.trimIndent()
            )
        ).asm!!
        val M2M = M2mTransform.typesDomain

        val TRANSFORM = """
            namespace test
            transform EdToM2m(ed: Ed, m: M2mTransform) {
              top relation TextToLiteral {
                domain ed x: Text { value == t }
                domain m e: PropertyTemplateExpressionDefault {
                  expression == LiteralExpression {
                    qualifiedTypeName == QualifiedName { value == 'std.String' }
                    value == t
                  }
                }
              }
            }
        """.trimIndent()

        val TEST = """
            namespace test
            transform-test T for EdToM2m {
              test-case Holds {
                domain ed := Text(value := 'Hello') {}
                domain m := PropertyTemplateExpressionDefault(
                    expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := 'Hello') { }
                ) { }
                expect holds
              }
              test-case ToM2m {
                domain ed := Text(value := 'Hello') {}
                expect target m := PropertyTemplateExpressionDefault(
                    expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := 'Hello') { }
                ) { }
              }
              test-case ToEd {
                domain m := PropertyTemplateExpressionDefault(
                    expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := 'Hello') { }
                ) { }
                expect target ed := Text(value := 'Hello') {}
              }
            }
        """.trimIndent()
    }

    private fun ogM2m(issues: IssueHolder) =
        ObjectGraphAccessorMutatorByReflection(M2M, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(M2M), StdFunctionLib)

    @Test
    fun create_literal_in_property_template_expression() {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ogM2m(issues)
        val interp = net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined(og)
        val r = interp.evaluateStr(
            net.akehurst.language.objectgraph.api.EvaluationContext.of(emptyMap()),
            "PropertyTemplateExpressionDefault(expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := 'Hello') { }) { }"
        )
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val pte = og.untyped(r) as PropertyTemplateExpression
        val lit = pte.expression as LiteralExpression
        assertEquals("Hello", lit.value)
        assertEquals("net.akehurst.language.expressions.api.LiteralExpression", og.typeFor(lit, net.akehurst.language.types.asm.StdLibDefault.AnyType).qualifiedTypeName.value)
    }

    @Test
    fun agl_mtt_test_case_creates_expression_objects() {
        val typeDomains = mapOf(DomainReference("ed") to ED, DomainReference("m") to M2M)
        val m2m = Agl.m2mTransformDomain(M2mTransformString(TRANSFORM), typeDomains).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
            TEST,
            Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val ogs = mapOf(
            SimpleName("Ed") to objectGraphSimpleAsm(ED, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()),
            SimpleName("M2mTransform") to ogM2m(IssueHolder(LanguageProcessorPhase.INTERPRET))
        )
        val result = M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), typeDomains, ogs)
        assertTrue(result.passed, result.asString())
    }
}
