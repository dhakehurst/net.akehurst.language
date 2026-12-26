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
import net.akehurst.language.expressions.api.NamedTypeReference
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestRunner
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Application report (23 Dec 2026): an object whose constructor takes a 'ref' parameter ('TypeReference(typeDefinition, ...)')
 * could not be created. RQ2-RQ5 of 2_architecture/references-and-keys.md (David 23 Dec 2026).
 */
class test_M2mTransform_refConstructorParameter {

    private companion object {
        val ED = TypesDomainSimple.fromString(
            SimpleName("Ed"), SentenceContextAny(), TypesString(
                """
                namespace ed
                  import std
                  data Text { constructor(val value: String) }
                  data Paragraph { }
                """.trimIndent()
            )
        ).asm!!
        val M2M = M2mTransform.typesDomain
    }

    private fun ogM2m(issues: IssueHolder) =
        ObjectGraphAccessorMutatorByReflection(M2M, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(M2M), StdFunctionLib)

    private fun create(expression: String): NamedTypeReference {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ogM2m(issues)
        val interp = ExpressionsInterpreterOverTypedObjectCombined(og)
        val r = interp.evaluateStr(EvaluationContext.of(emptyMap()), expression)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        return og.untyped(r) as NamedTypeReference
    }

    private fun staticErrors(expression: String): List<String> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        ExpressionTypeResolver(M2M, M2M.findNamespaceOrNull(net.akehurst.language.base.api.QualifiedName("net.akehurst.language.expressions.api"))!!, issues, true).typeOfExpressionStr(expression, StdLibDefault.AnyType.resolvedDefinition)
        return issues.errors.map { it.message }
    }

    @Test
    fun TypeReference_from_type_definition() {
        val expr = $$"NamedTypeReference(typeDefinition := String.$self.definition, typeArguments := List() as List<TypeReference>, isNullable := false) { }"
        assertEquals(emptyList(), staticErrors(expr))
        val tr = create(expr)
        assertEquals(StdLibDefault.String.resolvedDefinition, tr.typeDefinition.resolved)
        assertEquals("std.String", tr.typeName.value)
        assertEquals(emptyList(), tr.resolveTypes(M2M))
    }

    @Test
    fun TypeReference_from_typeNamed() {
        val tr = create("NamedTypeReference(typeDefinition := typeNamed('std.String').definition as TypeDefinition, typeArguments := List(), isNullable := false) { }")
        assertEquals(StdLibDefault.String.resolvedDefinition, tr.typeDefinition.resolved)
    }

    @Test
    fun TypeReference_from_name_with_ampersand() {
        // RQ3: '&' on a constructor argument sets the reference by name
        val expr = "NamedTypeReference(&typeDefinition := 'std.String', typeArguments := List() as List<TypeReference>, isNullable := false) { }"
        assertEquals(emptyList(), staticErrors(expr))
        val tr = create(expr)
        assertEquals("std.String", tr.typeName.value)
        assertEquals(emptyList(), tr.resolveTypes(M2M))
        assertEquals(StdLibDefault.String.resolvedDefinition, tr.type?.resolvedDefinitionOrNull)
    }

    @Test
    fun TypeReference_from_name_without_ampersand__static_error() {
        val e = staticErrors("NamedTypeReference(typeDefinition := 'std.String', typeArguments := List() as List<TypeReference>, isNullable := false) { }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("&typeDefinition"), e[0])
    }

    @Test
    fun agl_mtt_target_template_with_ref_constructor_parameter() {
        val transform = $$"""
            namespace test
            transform EdToM2m(ed: Ed, m: M2mTransform) {
              top relation TextToNamed {
                domain ed x: Text { value == 'byName' }
                domain m o: NamedTypeReference { &typeDefinition == 'Paragraph'  typeArguments == [ ]  isNullable == false }
              }
            }
        """.trimIndent()
        val test = $$"""
            namespace test
            transform-test T for EdToM2m {
              test-case ByName {
                domain ed := Text(value := 'byName') {}
                expect target m := NamedTypeReference(&typeDefinition := 'Paragraph', typeArguments := List(), isNullable := false) { }
              }
            }
        """.trimIndent()
        val typeDomains = mapOf(DomainReference("ed") to ED, DomainReference("m") to M2M)
        val m2m = Agl.m2mTransformDomain(M2mTransformString(transform), typeDomains).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(test, Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } })
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val ogs = mapOf(
            SimpleName("Ed") to objectGraphSimpleAsm(ED, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()),
            SimpleName("M2mTransform") to ogM2m(IssueHolder(LanguageProcessorPhase.INTERPRET))
        )
        val result = M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), typeDomains, ogs)
        assertTrue(result.passed, result.asString())
    }
}
