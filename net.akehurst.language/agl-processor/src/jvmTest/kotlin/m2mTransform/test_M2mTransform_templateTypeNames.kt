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
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformPatternRule
import net.akehurst.language.m2mTransform.api.ObjectTemplate
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Application report (25 Dec 2026): a simple type name in a template that two namespaces of the domain have.
 * David 25 Dec 2026: the name is looked up as seen from the namespace of the domain variable's type (own types, then imports);
 * if more than one imported namespace has it, it is an ERROR.
 */
class test_M2mTransform_templateTypeNames {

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

        // 'X' is in namespaces a and b, both imported by c
        val AMB = TypesDomainSimple.fromString(
            SimpleName("Amb"), SentenceContextAny(), TypesString(
                """
                namespace a
                  import std
                  data X { constructor(val name: String) }
                namespace b
                  import std
                  data X { constructor(val name: String) }
                namespace c
                  import std
                  import a
                  import b
                  data C { cmp var x: X? }
                """.trimIndent()
            )
        ).asm!!
    }

    @Test
    fun simple_name_resolves_in_namespace_of_domain_variable_type() {
        // VariableDefinition is in net.akehurst.language.expressions.api and in net.akehurst.language.m2mTransform.api
        val transform = """
            namespace test
            transform EdToM2m(ed: Ed, m: M2mTransform) {
              top relation TextToSignature {
                domain ed t: Text { value == v }
                domain m s: DomainSignature {
                  domainRef == DomainReference { value == v }
                  variable == VariableDefinition {
                    name == SimpleName { value == 'g' }
                    typeRef == NamedTypeReference { &typeDefinition == 'String'  typeArguments == [ ]  isNullable == false }
                  }
                }
              }
            }
        """.trimIndent()
        val res = Agl.m2mTransformDomain(M2mTransformString(transform), mapOf(DomainReference("ed") to ED, DomainReference("m") to M2M))
        val vdTypes = res.asm?.allDefinitions?.flatMap { it.rule }?.filterIsInstance<M2mTransformPatternRule>()
            ?.flatMap { r -> r.domainTemplate.mapNotNull { it.rhs as? ObjectTemplate } }
            ?.flatMap { it.propertyTemplate }?.filter { it.propertyName.value == "variable" }
            ?.map { (it.rhs as ObjectTemplate).type?.qualifiedTypeName?.value }
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertEquals(listOf("net.akehurst.language.m2mTransform.api.VariableDefinition"), vdTypes)
    }

    @Test
    fun simple_name_in_two_imported_namespaces_is_an_error() {
        val transform = """
            namespace test
            transform EdToAmb(ed: Ed, d: Amb) {
              top relation TextToC {
                domain ed t: Text { value == v }
                domain d o: C { x == X { name == v } }
              }
            }
        """.trimIndent()
        val res = Agl.m2mTransformDomain(M2mTransformString(transform), mapOf(DomainReference("ed") to ED, DomainReference("d") to AMB))
        val errors = res.allIssues.errors.map { it.message }
        assertTrue(errors.any { it.contains("Type name 'X' is ambiguous") && it.contains("'a.X'") && it.contains("'b.X'") }, errors.toString())
    }

    @Test
    fun qualified_name_is_not_ambiguous() {
        val transform = """
            namespace test
            transform EdToAmb(ed: Ed, d: Amb) {
              top relation TextToC {
                domain ed t: Text { value == v }
                domain d o: C { x == b.X { name == v } }
              }
            }
        """.trimIndent()
        val res = Agl.m2mTransformDomain(M2mTransformString(transform), mapOf(DomainReference("ed") to ED, DomainReference("d") to AMB))
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
    }
}
