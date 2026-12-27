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
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestRunner
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Application report (26 Dec 2026): a types domain has two namespaces with a type of the same simple name;
 * the simple name of a domain variable or constructor must mean the type of the namespace named with 'import-types'
 * (not the type of the namespace that comes first in the types domain). Two imported namespaces with it, or (no import has it)
 * two namespaces of the types domain with it, are an ERROR (M2M-048). Each case in both orders of the namespaces.
 */
class test_M2mTransform_importTypesTypeNames {

    private companion object {
        val DOC_A = """
            namespace a
              import std
              data Doc { val name: String }
        """.trimIndent()
        val DOC_B = """
            namespace b
              import std
              data Doc { val name: String  val subject: String }
        """.trimIndent()

        fun types(name: String, text: String) = TypesDomainSimple.fromString(SimpleName(name), SentenceContextAny(), TypesString(text)).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }

        /** namespaces of S in the order a, b or b, a */
        fun s(aFirst: Boolean): TypesDomain = types("S", if (aFirst) "$DOC_A\n$DOC_B" else "$DOC_B\n$DOC_A")
        val C = types(
            "C", """
            namespace c
              import std
              data Item { val id: String }
            """.trimIndent()
        )
        val ORDERS = listOf(true, false)

        fun orderText(aFirst: Boolean) = if (aFirst) "a, b" else "b, a"

        fun relationTransform(imports: List<String>, type: String, property: String) = """
            namespace test
            transform T(s: S, c: C) {
            ${imports.joinToString("\n") { "  import-types $it" }}
              import-types c
              top relation R { domain s d: $type { $property == n }  domain c i: Item { id == n } }
            }
        """.trimIndent()

        fun mappingTransform(imports: List<String>, type: String, property: String) = """
            namespace test
            transform T(s: S, c: C) {
            ${imports.joinToString("\n") { "  import-types $it" }}
              import-types c
              top mapping M { domain c i: Item { id == n }  domain s d: $type := $type() { name := n  $property := n } }
            }
        """.trimIndent()
    }

    private fun analyse(transform: String, s: TypesDomain): Pair<M2mTransformDomain?, List<LanguageIssue>> {
        val res = Agl.m2mTransformDomain(M2mTransformString(transform), mapOf(DomainReference("s") to s, DomainReference("c") to C))
        return Pair(res.asm, res.allIssues.errors.toList())
    }

    private fun domainVariableType(m2m: M2mTransformDomain?): String? =
        m2m?.allDefinitions?.single()?.rule?.single()?.domainSignature?.first { it.domainRef.value == "s" }?.variable?.type?.qualifiedTypeName?.value

    private fun assertAmbiguous(errors: List<LanguageIssue>, context: String) {
        assertTrue(
            errors.any { it.code == M2mTransformIssues.M2M_048_AMBIGUOUS_TYPE_NAME.code && it.message.contains("'a.Doc'") && it.message.contains("'b.Doc'") },
            "$context: $errors"
        )
    }

    private fun runTest(transform: String, test: String, s: TypesDomain, context: String) {
        val m2m = analyse(transform, s).let { (asm, errors) ->
            assertTrue(errors.isEmpty(), "$context: $errors")
            asm!!
        }
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
            test,
            Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
        assertTrue(res.allIssues.errors.isEmpty(), "$context: ${res.allIssues}")
        val typeDomains = mapOf(DomainReference("s") to s, DomainReference("c") to C)
        val ogs = mapOf(
            SimpleName("S") to objectGraphSimpleAsm(s, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()),
            SimpleName("C") to objectGraphSimpleAsm(C, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        )
        val result = M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), typeDomains, ogs)
        assertTrue(result.passed, "$context: ${result.asString()}")
    }

    private fun checkTest(property: String, value: String) = """
        namespace test
        transform-test TT for T {
          test-case Different {
            domain s := b.Doc() { $property := '$value' }
            domain c := Item() { id := 'y' }
            expect not holds R direction c
          }
          test-case Same {
            domain s := b.Doc() { $property := 'y' }
            domain c := Item() { id := 'y' }
            expect holds R direction c
          }
        }
    """.trimIndent()

    // ---- semantic analysis: the type of the domain variable ----

    @Test
    fun domain_variable_simple_name_is_type_of_imported_namespace() {
        for (aFirst in ORDERS) for (property in listOf("name", "subject")) {
            val (m2m, errors) = analyse(relationTransform(listOf("b"), "Doc", property), s(aFirst))
            assertTrue(errors.isEmpty(), "${orderText(aFirst)} $property: $errors")
            assertEquals("b.Doc", domainVariableType(m2m), "${orderText(aFirst)} $property")
        }
    }

    @Test
    fun domain_variable_simple_name_import_a_has_no_subject() {
        for (aFirst in ORDERS) {
            val (m2m, errors) = analyse(relationTransform(listOf("a"), "Doc", "subject"), s(aFirst))
            assertEquals("a.Doc", domainVariableType(m2m), orderText(aFirst))
            assertTrue(errors.any { it.code == M2mTransformIssues.M2M_007_TEMPLATE_NO_PROPERTY.code && it.message.contains("'subject'") }, "${orderText(aFirst)}: $errors")
        }
    }

    @Test
    fun domain_variable_qualified_name() {
        for (aFirst in ORDERS) for (property in listOf("name", "subject")) {
            val (m2m, errors) = analyse(relationTransform(listOf("b"), "b.Doc", property), s(aFirst))
            assertTrue(errors.isEmpty(), "${orderText(aFirst)} $property: $errors")
            assertEquals("b.Doc", domainVariableType(m2m), "${orderText(aFirst)} $property")
        }
    }

    @Test
    fun domain_variable_simple_name_in_two_imported_namespaces_is_ambiguous() {
        for (aFirst in ORDERS) for (property in listOf("name", "subject")) {
            val (m2m, errors) = analyse(relationTransform(listOf("a", "b"), "Doc", property), s(aFirst))
            assertAmbiguous(errors, "${orderText(aFirst)} $property")
            assertEquals(null, domainVariableType(m2m), "${orderText(aFirst)} $property")
        }
    }

    @Test
    fun domain_variable_simple_name_not_imported_in_two_namespaces_is_ambiguous() {
        for (aFirst in ORDERS) {
            val (_, errors) = analyse(relationTransform(emptyList(), "Doc", "name"), s(aFirst))
            assertAmbiguous(errors, orderText(aFirst))
        }
    }

    // ---- semantic analysis: constructor expressions ----

    @Test
    fun constructor_simple_name_is_type_of_imported_namespace() {
        for (aFirst in ORDERS) {
            val (_, errors) = analyse(mappingTransform(listOf("b"), "Doc", "subject"), s(aFirst))
            assertTrue(errors.isEmpty(), "${orderText(aFirst)}: $errors")
        }
    }

    @Test
    fun constructor_simple_name_import_a_has_no_subject() {
        for (aFirst in ORDERS) {
            val (_, errors) = analyse(mappingTransform(listOf("a"), "Doc", "subject"), s(aFirst))
            assertTrue(errors.any { it.code == M2mTransformIssues.M2M_011_ASSIGN_NO_PROPERTY.code && it.message.contains("'subject'") }, "${orderText(aFirst)}: $errors")
        }
    }

    @Test
    fun constructor_simple_name_in_two_imported_namespaces_is_ambiguous() {
        for (aFirst in ORDERS) {
            val (_, errors) = analyse(mappingTransform(listOf("a", "b"), "Doc", "name"), s(aFirst))
            assertAmbiguous(errors, orderText(aFirst))
        }
    }

    // ---- running: check ----

    @Test
    fun check_simple_name_is_type_of_imported_namespace() {
        for (aFirst in ORDERS) for (property in listOf("name", "subject")) {
            runTest(relationTransform(listOf("b"), "Doc", property), checkTest(property, "x"), s(aFirst), "${orderText(aFirst)} $property")
        }
    }

    @Test
    fun check_qualified_name() {
        for (aFirst in ORDERS) for (property in listOf("name", "subject")) {
            runTest(relationTransform(listOf("b"), "b.Doc", property), checkTest(property, "x"), s(aFirst), "${orderText(aFirst)} $property")
        }
    }

    @Test
    fun check_import_a_does_not_match_objects_of_b() {
        // only a.Doc objects match the relation; there is no a.Doc for the Item, so towards s it does not hold
        val test = """
            namespace test
            transform-test TT for T {
              test-case OnlyB {
                domain s := b.Doc() { name := 'y'  subject := 'y' }
                domain c := Item() { id := 'y' }
                expect not holds R direction s
              }
              test-case A {
                domain s := a.Doc() { name := 'y' }
                domain c := Item() { id := 'y' }
                expect holds R direction s
              }
            }
        """.trimIndent()
        for (aFirst in ORDERS) {
            runTest(relationTransform(listOf("a"), "Doc", "name"), test, s(aFirst), orderText(aFirst))
        }
    }

    // ---- transform-test objects (David 26 Dec 2026: they use the import-types of the transform) ----

    @Test
    fun test_object_simple_name_is_type_of_imported_namespace() {
        val test = """
            namespace test
            transform-test TT for T {
              test-case Different {
                domain s := Doc() { subject := 'x' }
                domain c := Item() { id := 'y' }
                expect not holds R direction c
              }
              test-case Same {
                domain s := Doc() { subject := 'y' }
                domain c := Item() { id := 'y' }
                expect holds R direction c
              }
              test-case ToS {
                domain c := Item() { id := 'y' }
                expect target s := Doc() { subject := 'y' }
              }
            }
        """.trimIndent()
        for (aFirst in ORDERS) {
            runTest(relationTransform(listOf("b"), "Doc", "subject"), test, s(aFirst), orderText(aFirst))
        }
    }

    @Test
    fun test_object_simple_name_in_two_namespaces_is_ambiguous() {
        val test = """
            namespace test
            transform-test TT for T {
              test-case Ambiguous {
                domain s := Doc() { name := 'y' }
                domain c := Item() { id := 'y' }
              }
            }
        """.trimIndent()
        for (aFirst in ORDERS) {
            // the transform names b.Doc qualified, so its 'import-types' do not include a or b
            val (m2m, errors) = analyse(relationTransform(emptyList(), "b.Doc", "name"), s(aFirst))
            assertTrue(errors.isEmpty(), "${orderText(aFirst)}: $errors")
            val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
                test,
                Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m!!)) } }
            )
            assertTrue(
                res.allIssues.errors.any { it.code == net.akehurst.language.m2mTransformTest.processor.M2mTransformTestIssues.MTT_016_AMBIGUOUS_TYPE_NAME.code },
                "${orderText(aFirst)}: ${res.allIssues}"
            )
        }
    }

    // ---- running: transform creating a Doc ----

    @Test
    fun transform_mapping_creates_type_of_imported_namespace() {
        val test = """
            namespace test
            transform-test TT for T {
              test-case ToS {
                domain c := Item() { id := 'y' }
                expect target s := b.Doc() { name := 'y'  subject := 'y' }
              }
            }
        """.trimIndent()
        for (aFirst in ORDERS) {
            runTest(mappingTransform(listOf("b"), "Doc", "subject"), test, s(aFirst), orderText(aFirst))
        }
    }

    @Test
    fun transform_relation_creates_type_of_imported_namespace() {
        val test = """
            namespace test
            transform-test TT for T {
              test-case ToS {
                domain c := Item() { id := 'y' }
                expect target s := b.Doc() { subject := 'y' }
              }
            }
        """.trimIndent()
        for (aFirst in ORDERS) {
            runTest(relationTransform(listOf("b"), "Doc", "subject"), test, s(aFirst), orderText(aFirst))
        }
    }
}
