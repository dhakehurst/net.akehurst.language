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
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestRunner
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Application report (25 Dec 2026): a source template whose property is compared with an expression
 * over a variable that a sibling template binds ('name == 'rows_' + i', with 'i' bound by the 'id' property template).
 * The comparison waits until the variable is bound, in every direction.
 */
class test_M2mTransform_siblingBoundVariable {

    private companion object {
        val ED = TypesDomainSimple.fromString(
            SimpleName("Ed"), SentenceContextAny(), TypesString(
                """
                namespace ed
                  import std
                  data Block { constructor(val id: String) }
                """.trimIndent()
            )
        ).asm!!
        val M2M = M2mTransform.typesDomain

        val TRANSFORM = """
            namespace test
            transform EdToM2m(ed: Ed, m: M2mTransform) {
              top relation Block2Template {
                domain ed b: Block { id == i }
                domain m o: ObjectTemplate {
                  typeRef == NamedTypeReference { &typeDefinition == 'TableBlock'  typeArguments == [ ]  isNullable == false }
                  propertyTemplate == [
                    PropertyTemplate { propertyName == SimpleName { value == 'id' }  isReference == false
                      rhs == PropertyTemplateExpression { expression == LiteralExpression { qualifiedTypeName == QualifiedName { value == 'std.String' }  value == i } } },
                    PropertyTemplate { propertyName == SimpleName { value == 'row' }  isReference == false
                      rhs == PropertyTemplateExpression { expression == RootExpression { name == 'rows_' + i  asReference == false } } }
                  ]
                }
              }
            }
        """.trimIndent()

        val BLOCK = "Block(id := 'reqs') { }"
        val TEMPLATE = "ObjectTemplate(" +
                "typeRef := NamedTypeReference(&typeDefinition := 'TableBlock', typeArguments := List(), isNullable := false) { }, " +
                "propertyTemplate := List(" +
                "PropertyTemplate(propertyName := SimpleName(value := 'id') { }, rhs := PropertyTemplateExpression(expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := 'reqs') { }) { }, isReference := false) { }, " +
                "PropertyTemplate(propertyName := SimpleName(value := 'row') { }, rhs := PropertyTemplateExpression(expression := RootExpression(name := 'rows_reqs', asReference := false) { }) { }, isReference := false) { }" +
                ")) { }"

        val TEST = """
            namespace test
            transform-test T for EdToM2m {
              test-case Holds {
                domain ed := $BLOCK
                domain m := $TEMPLATE
                expect holds
              }
              test-case ToM {
                domain ed := $BLOCK
                expect target m := $TEMPLATE
              }
              test-case ToEd {
                domain m := $TEMPLATE
                expect target ed := $BLOCK
              }
            }
        """.trimIndent()
    }

    private fun ogReflection(td: TypesDomain, issues: IssueHolder) =
        ObjectGraphAccessorMutatorByReflection(td, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(td), StdFunctionLib)

    @Test
    fun expression_over_variable_bound_by_sibling_template() {
        val typeDomains = mapOf(DomainReference("ed") to ED, DomainReference("m") to M2M)
        val ogs = mapOf(
            SimpleName("Ed") to objectGraphSimpleAsm(ED, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()),
            SimpleName("M2mTransform") to ogReflection(M2M, IssueHolder(LanguageProcessorPhase.INTERPRET))
        )
        val m2m = Agl.m2mTransformDomain(M2mTransformString(TRANSFORM), typeDomains).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
            TEST,
            Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val result = M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), typeDomains, ogs)
        assertTrue(result.passed, result.asString())
    }
}
