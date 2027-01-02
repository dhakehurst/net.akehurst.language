/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Part II decisions of 2 January 2027 (found by the Isabelle check of Part II):
 * Q26 (a) the constructor is chosen statically by the argument names;
 * Q29 (a) an operand typed Nothing selects only the signatures that the other operand fixes completely;
 * Q30 (b) collection '+' builds the run-time kind of the left value, the type unchanged;
 * Q31 (a) an absent Real? operand gives $nothing unless an operator is documented otherwise.
 */
class test_PartII_Q26_Q31 {

    private companion object {
        val TYPES = """
            namespace test
              import std
              data Two {
                constructor(val a: Integer, val b: Integer)
                constructor(val c: String)
              }
              data Defaults {
                constructor(val a: Integer, val b: Integer = 2)
                constructor(val a2: Integer, val c: String = 'x')
              }
              data Same {
                constructor(val a: Integer, val b: Integer)
                constructor(val b: Integer, val a: Integer)
              }
              data Holder {
                var n: Integer?
                var r: Real?
                var xs: List<Integer>
                var cs: Collection<Integer>
              }
        """.trimIndent()

        val td by lazy {
            TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(TYPES)).let {
                it.asm!!
            }
        }
        val typesIssues by lazy { TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(TYPES)).allIssues }

        val holder by lazy { td.findFirstDefinitionOrNull(SimpleName("Holder"))!! }

        fun typeOf(expression: String): Pair<TypeInstance, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val t = ExpressionTypeResolver(td, td.findNamespaceOrNull(QualifiedName("test"))!!, issues, true).typeOfExpressionStr(expression, holder)
            return Pair(t, issues)
        }

        /** the names of the alternatives of a union type (or of the type itself) */
        fun alternativeNames(t: TypeInstance): Set<String> =
            t.signature(null, 0).removeSuffix("?").trim('(', ')').split("|").map { it.trim().removeSuffix("?").substringAfterLast('.') }.toSet()

        fun eval(expression: String): Pair<String, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.of(emptyMap()), expression)
            return Pair(res.self.asString(), issues)
        }
    }

    // ---- Q26 (a): which constructor ----

    @Test
    fun q26_two_constructors_with_the_same_parameter_names_is_a_static_error() {
        assertTrue(typesIssues.errors.isNotEmpty(), "expected an ERROR for 'Same', got: $typesIssues")
    }

    @Test
    fun q26_the_constructor_is_chosen_by_the_names_written() {
        val (t, issues) = typeOf("Two(c := 'x') { }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals("Two", t.resolvedDefinition.name.value)
    }

    @Test
    fun q26_no_constructor_fits__static_error() {
        // 'a' alone: Two's first constructor also needs 'b'
        val (_, issues) = typeOf("Two(a := 1) { }")
        assertTrue(issues.errors.isNotEmpty(), "expected an ERROR, no constructor has all its required parameters given")
    }

    @Test
    fun q26_mixing_constructors__static_error() {
        val (_, issues) = typeOf("Two(a := 1, b := 2, c := 'x') { }")
        assertTrue(issues.errors.isNotEmpty(), "expected an ERROR, no constructor has all three names")
    }

    @Test
    fun q26_a_default_can_be_left_out() {
        val (_, issues) = typeOf("Defaults(a := 1) { }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun q26_the_chosen_constructor_is_used_at_run_time() {
        val (v, issues) = eval("(Defaults(a2 := 1) { }).c")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals("'x'", v)
    }

    // ---- Q29 (a): an operand typed Nothing ----

    @Test
    fun q29_nothing_plus_list_is_nullable_string() {
        val (t, issues) = typeOf("\$nothing + xs")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(StdLibDefault.String.nullable(), t)
    }

    @Test
    fun q29_list_plus_nothing_is_a_static_error() {
        val (_, issues) = typeOf("xs + \$nothing")
        assertTrue(issues.errors.any { it.code?.value == "EXP-022" }, "expected EXP-022, got: $issues")
    }

    @Test
    fun q29_string_plus_nothing_is_nullable_string() {
        val (t, issues) = typeOf("'a' + \$nothing")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(StdLibDefault.String.nullable(), t)
    }

    @Test
    fun b18_nothing_plus_integer_is_the_join_of_the_selected_results() {
        val (t, issues) = typeOf("\$nothing + 1")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertTrue(t.isNullable, t.toString())
        assertEquals(setOf("Integer", "Real", "String"), alternativeNames(t))
    }

    @Test
    fun b18_integer_plus_nothing_is_integer_or_real() {
        val (t, issues) = typeOf("1 + \$nothing")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertTrue(t.isNullable, t.toString())
        assertEquals(setOf("Integer", "Real"), alternativeNames(t))
    }

    @Test
    fun b18_nothing_less_than_integer_is_nullable_boolean() {
        val (t, issues) = typeOf("\$nothing < 1")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(StdLibDefault.Boolean.nullable(), t)
    }

    @Test
    fun q29_nothing_plus_nothing_is_nothing() {
        val (t, _) = typeOf("\$nothing + \$nothing")
        assertEquals(StdLibDefault.NothingType, t)
    }

    // ---- Q30 (b): run-time kind of collection '+' ----

    @Test
    fun q30_left_set_held_as_collection_gives_a_set() {
        val (v, issues) = eval("(Holder() { cs := Set(1, 2) }).cs + List(2, 3)")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals("Set(1,2,3)", v.replace(Regex("\\s+"), ""))
    }

    // ---- Q31 (a): absent Real? operand; A30 with the operand's static type (the expression is typed first, as a processor does) ----

    /** [expression] typed on 'Holder', then evaluated on a Holder with nothing set */
    private fun evalTypedOnHolder(expression: String): String {
        val parsed = net.akehurst.language.agl.Agl.registry.agl.expressions.processor!!.process(expression).asm!!
        val typeIssues = IssueHolder(LanguageProcessorPhase.ALL)
        with(ExpressionTypeResolver(td, td.findNamespaceOrNull(QualifiedName("test"))!!, typeIssues, true)) { parsed.typeOfExpressionFor(holder.type()) }
        assertTrue(typeIssues.errors.isEmpty(), typeIssues.toString())
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
        val h = og.createStructureValue("test.Holder".asPossiblyQualifiedName, emptyMap())
        val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateExpression(EvaluationContext.ofSelf(h), parsed)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        return res.self.asString()
    }

    @Test
    fun q31_absent_real_times_zero_is_nothing() = assertEquals("\$nothing", evalTypedOnHolder("r * 0"))

    @Test
    fun a30_absent_integer_times_zero_is_zero() = assertEquals("0", evalTypedOnHolder("n * 0"))

    @Test
    fun a30_zero_times_absent_integer_is_zero() = assertEquals("0", evalTypedOnHolder("0 * n"))

    @Test
    fun q31_absent_integer_times_real_zero_is_nothing() = assertEquals("\$nothing", evalTypedOnHolder("n * 0.0"))

    @Test
    fun a30_absent_integer_mod_one_is_zero() = assertEquals("0", evalTypedOnHolder("n % 1"))

    @Test
    fun q31_absent_real_mod_one_is_nothing() = assertEquals("\$nothing", evalTypedOnHolder("r % 1"))
}
