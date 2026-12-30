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
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.CollectionTemplate
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestRunner
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Relations between a model and M2M CollectionTemplates (application report, 24 Dec 2026):
 * - '$nothing' in a template is a value (no value), not a variable;
 * - '$nothing' elements of a collection given to a Kotlin collection of nullable elements are given as null (CT1),
 *   a non-nullable element type is an ERROR;
 * - "no gaps" for any number of elements is written by the application as two mappings (CT3), the gaps computed by an expression.
 */
class test_M2mTransform_collectionTemplateNothing {

    private companion object {
        const val N = "\$nothing"
        val ED = TypesDomainSimple.fromString(
            SimpleName("Ed"), SentenceContextAny(), TypesString(
                """
                namespace ed
                  import std
                  data X { constructor(val name: String, cmp val children: List<Child>) }
                  data Child { constructor(val name: String) }
                """.trimIndent()
            )
        ).asm!!
        val M2M = M2mTransform.typesDomain
        val TYPE_DOMAINS = mapOf(DomainReference("ed") to ED, DomainReference("m") to M2M)

        fun ogM2m(issues: IssueHolder) =
            ObjectGraphAccessorMutatorByReflection(M2M, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(M2M), StdFunctionLib)

        /** a relation from X to a PropertyTemplate whose rhs is [rhs] */
        fun relationTransform(rhs: String) = """
            namespace test
            transform T(ed: Ed, m: M2mTransform) {
              top relation X2Template {
                domain ed x: X { name == n  children == cs }
                domain m o: PropertyTemplate { propertyName == SimpleName { value == n }  isReference == false  rhs == $rhs }
                where { relate all Child2Template { ed := cs  m := els } }
              }
              relation Child2Template {
                domain ed c: Child { name == cn }
                domain m e: PropertyTemplateExpression { expression == LiteralExpression { qualifiedTypeName == QualifiedName { value == 'std.String' }  value == cn } }
              }
            }
        """.trimIndent()

        /** list <-> CollectionTemplate written as two mappings, the n+1 gaps computed by an expression */
        val MAPPINGS_TRANSFORM = """
            namespace test
            transform T(ed: Ed, m: M2mTransform) {
              top mapping X2T {
                domain ed x: X { name == n  children == cs }
                domain m o: PropertyTemplate := PropertyTemplate(
                  propertyName := SimpleName(value := n) { },
                  isReference := false,
                  rhs := CollectionTemplate(elements := els, gaps := List($N) + els.map({ e -> $N })) { }
                ) { }
                where { map all Child2T { ed := cs  m := els } }
              }
              top mapping T2X {
                domain m o: PropertyTemplate { propertyName == SimpleName { value == n }  isReference == false  rhs == CollectionTemplate { elements == els  isSubset == false } }
                domain ed x: X := X(name := n, children := cs) { }
                where { map all T2Child { m := els  ed := cs } }
              }
              mapping Child2T {
                domain ed c: Child { name == cn }
                domain m e: PropertyTemplateExpression := PropertyTemplateExpression(expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := cn) { }) { }
              }
              mapping T2Child {
                domain m e: PropertyTemplateExpression { expression == LiteralExpression { qualifiedTypeName == QualifiedName { value == 'std.String' }  value == cn } }
                domain ed c: Child := Child(name := cn as String) { }
              }
            }
        """.trimIndent()

        /** list <-> CollectionTemplate as an abstract rule extended by one mapping per direction, called once from a relation with [keyword] */
        fun abstractRuleTransform(keyword: String) = """
            namespace test
            transform T(ed: Ed, m: M2mTransform) {
              top relation X2Template {
                domain ed x: X { name == n  children == cs }
                domain m o: PropertyTemplate { propertyName == SimpleName { value == n }  isReference == false  rhs == c }
                where { $keyword Children2Collection { ed := cs  m := c } }
              }
              abstract rule Children2Collection {
                domain ed cs: List<Child>
                domain m c: CollectionTemplate
              }
              mapping Children2CollectionSave : Children2Collection {
                domain ed cs: List<Child> { }
                domain m c: CollectionTemplate := CollectionTemplate(elements := els, gaps := List($N) + els.map({ e -> $N })) { }
                where { relate all Child2Template { ed := cs  m := els } }
              }
              mapping Children2CollectionLoad : Children2Collection {
                domain m c: CollectionTemplate { elements == els  isSubset == false }
                domain ed cs: List<Child> := xs
                where { relate all Child2Template { m := els  ed := xs } }
              }
              relation Child2Template {
                domain ed c: Child { name == cn }
                domain m e: PropertyTemplateExpression { expression == LiteralExpression { qualifiedTypeName == QualifiedName { value == 'std.String' }  value == cn } }
              }
            }
        """.trimIndent()

        /** 'relate all' of an abstract rule; towards m only children not named 'skip' are related (the 'when' of the mapping) */
        val ABSTRACT_FOR_ALL_TRANSFORM = """
            namespace test
            transform T(ed: Ed, m: M2mTransform) {
              top mapping X2T {
                domain ed x: X { name == n  children == cs }
                domain m o: PropertyTemplate := PropertyTemplate(
                  propertyName := SimpleName(value := n) { },
                  isReference := false,
                  rhs := CollectionTemplate(elements := els, gaps := List($N) + els.map({ e -> $N })) { }
                ) { }
                where { relate all Child2T { ed := cs  m := els } }
              }
              top mapping T2X {
                domain m o: PropertyTemplate { propertyName == SimpleName { value == n }  isReference == false  rhs == CollectionTemplate { elements == els  isSubset == false } }
                domain ed x: X := X(name := n, children := cs) { }
                where { relate all Child2T { m := els  ed := cs } }
              }
              abstract rule Child2T {
                domain ed c: Child
                domain m e: PropertyTemplateExpression
              }
              mapping Child2TSave : Child2T {
                domain ed c: Child { name == cn }
                domain m e: PropertyTemplateExpression := PropertyTemplateExpression(expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := cn) { }) { }
                when { cn != 'skip' }
              }
              mapping Child2TLoad : Child2T {
                domain m e: PropertyTemplateExpression { expression == LiteralExpression { qualifiedTypeName == QualifiedName { value == 'std.String' }  value == cn } }
                domain ed c: Child := Child(name := cn as String) { }
              }
            }
        """.trimIndent()

        fun lit(v: String) = "PropertyTemplateExpression(expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := '$v') { }) { }"
        fun ed(children: List<String>) = "X(name := 'p', children := List(${children.joinToString { "Child(name := '$it') { }" }})) { }"
        fun m(children: List<String>, gaps: String = "List(${List(children.size + 1) { N }.joinToString()})") =
            "PropertyTemplate(propertyName := SimpleName(value := 'p') { }, rhs := CollectionTemplate(elements := List(${children.joinToString { lit(it) }}) as List<PropertyTemplateRhs>, gaps := $gaps) { }, isReference := false) { }"

        fun holds(children: List<String>, gaps: String? = null) =
            "domain ed := ${ed(children)}  domain m := ${gaps?.let { m(children, it) } ?: m(children)}  expect holds"

        fun toM(children: List<String>, gaps: String? = null) = "domain ed := ${ed(children)}  expect target m := ${gaps?.let { m(children, it) } ?: m(children)}"
        fun toEd(children: List<String>, gaps: String? = null) = "domain m := ${gaps?.let { m(children, it) } ?: m(children)}  expect target ed := ${ed(children)}"

        /** runs one test case, with its own object graphs */
        fun assertTestCase(transform: String, testCase: String) {
            val tr = Agl.m2mTransformDomain(M2mTransformString(transform), TYPE_DOMAINS)
            assertTrue(tr.allIssues.errors.isEmpty(), tr.allIssues.toString())
            val test = "namespace test\ntransform-test TT for T {\n  test-case C { $testCase }\n}"
            val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
                test,
                Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(tr.asm!!)) } }
            )
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            val ogs = mapOf(
                SimpleName("Ed") to objectGraphSimpleAsm(ED, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()),
                SimpleName("M2mTransform") to ogM2m(IssueHolder(LanguageProcessorPhase.INTERPRET))
            )
            val result = M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), TYPE_DOMAINS, ogs)
            assertTrue(result.passed, result.asString())
        }
    }

    // --- $nothing in a template ---

    @Test
    fun nothing_in_template_collection() {
        val t = relationTransform("CollectionTemplate { elements == els  gaps == [ $N ] }")
        assertTestCase(t, holds(emptyList()))
        assertTestCase(t, toM(emptyList()))
        assertTestCase(t, toEd(emptyList()))
    }

    @Test
    fun nothing_in_template_property() {
        val t = relationTransform("CollectionTemplate { elements == els  gaps == [ CollectionTemplateGap { name == $N } ] }")
        val gaps = "List(CollectionTemplateGap(name := $N) { })"
        assertTestCase(t, holds(emptyList(), gaps))
        assertTestCase(t, toM(emptyList(), gaps))
        assertTestCase(t, toEd(emptyList(), gaps))
    }

    // --- $nothing elements given to Kotlin (CT1) ---

    @Test
    fun isSubset_false_matches_template_without_gaps() {
        val t = relationTransform("CollectionTemplate { elements == els  isSubset == false }")
        for (children in listOf(emptyList(), listOf("a", "b"))) {
            assertTestCase(t, holds(children))
            assertTestCase(t, toEd(children))
        }
    }

    @Test
    fun nothing_elements_are_null_for_nullable_element_type() {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ogM2m(issues)
        val r = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(
            EvaluationContext.of(emptyMap()),
            "CollectionTemplate(elements := List() as List<PropertyTemplateRhs>, gaps := List($N) + List().map({ e -> $N })) { }"
        )
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val ct = og.untyped(r) as CollectionTemplate
        assertEquals(listOf(null), ct.gaps)
        assertEquals(false, ct.isSubset)
    }

    @Test
    fun nothing_element_for_non_nullable_element_type_is_error() {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ogM2m(issues)
        ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(
            EvaluationContext.of(emptyMap()),
            "CollectionTemplate(elements := List(${lit("a")}, $N) as List<PropertyTemplateRhs>, gaps := List($N, $N, $N)) { }"
        )
        assertTrue(issues.errors.any { it.message.contains("elements") && it.message.contains("not nullable") }, issues.toString())
    }

    // --- "no gaps" for any number of elements: two mappings written by the application (CT3) ---

    @Test
    fun list_to_template_by_mappings() {
        for (children in listOf(emptyList(), listOf("a", "b"))) {
            assertTestCase(MAPPINGS_TRANSFORM, holds(children))
            assertTestCase(MAPPINGS_TRANSFORM, toM(children))
            assertTestCase(MAPPINGS_TRANSFORM, toEd(children))
        }
    }

    // --- a single call of an abstract rule whose rules are one mapping per direction (check mode) ---

    @Test
    fun abstract_rule_called_once_with_relate() {
        val t = abstractRuleTransform("relate")
        for (children in listOf(emptyList(), listOf("a", "b"))) {
            assertTestCase(t, holds(children))
            assertTestCase(t, toM(children))
            assertTestCase(t, toEd(children))
        }
    }

    @Test
    fun abstract_rule_called_once_with_map() {
        val t = abstractRuleTransform("map")
        for (children in listOf(emptyList(), listOf("a", "b"))) {
            assertTestCase(t, holds(children))
            assertTestCase(t, toM(children))
            assertTestCase(t, toEd(children))
        }
    }

    @Test
    fun abstract_rule_called_once_does_not_hold_for_different_elements() {
        val t = abstractRuleTransform("relate")
        val tc = "domain ed := ${ed(listOf("a", "b"))}  domain m := ${m(listOf("a", "c"))}  expect not holds"
        assertTestCase(t, tc)
    }

    @Test
    fun abstract_rule_called_for_all_skips_elements_no_rule_applies_to() {
        val t = ABSTRACT_FOR_ALL_TRANSFORM
        // enforcing towards m skips 'skip' (no rule that extends Child2T applies to it), so check mode does too
        assertTestCase(t, "domain ed := ${ed(listOf("a", "skip", "b"))}  expect target m := ${m(listOf("a", "b"))}")
        assertTestCase(t, "domain ed := ${ed(listOf("a", "skip", "b"))}  domain m := ${m(listOf("a", "b"))}  expect holds direction m")
        // a target element 'skip' with no source is an extra: allowed with the deletion switch off, the default of a transform test (David 30 Dec 2026)
        assertTestCase(t, "domain ed := ${ed(listOf("a", "skip", "b"))}  domain m := ${m(listOf("a", "skip", "b"))}  expect holds direction m")
        // every element related: both directions
        assertTestCase(t, holds(listOf("a", "b")))
        assertTestCase(t, toEd(listOf("a", "b")))
    }
}
