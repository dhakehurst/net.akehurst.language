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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Issue #84: the static checks of derivations, initialisers and method bodies (TypesDefiningExpressionsCheck).
 */
class test_TypesDomain_definingExpressionChecks {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        fun issuesOf(types: String): List<LanguageIssue> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            return pr.issues.all.toList() + (pr.processor?.let { it.typesDomain; it.allIssues.all.toList() } ?: emptyList())
        }

        fun assertNoErrors(types: String) {
            val errors = issuesOf(types).filter { it.kind == net.akehurst.language.issues.api.LanguageIssueKind.ERROR }
            assertTrue(errors.isEmpty(), errors.joinToString("\n"))
        }

        fun assertRaises(definition: LanguageIssueDefinition, types: String, messagePart: String? = null) {
            val issues = issuesOf(types)
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            if (null != messagePart) assertTrue(found.any { it.message.contains(messagePart) }, found.joinToString("\n"))
        }

        fun assertRaisesCode(code: String, types: String) {
            val issues = issuesOf(types)
            if (issues.none { it.code?.value == code }) fail("expected an issue $code, got:\n${issues.joinToString("\n")}")
        }
    }

    @Test
    fun valid_definitions() = assertNoErrors(
        """
        data Rectangle {
          constructor(val width: Integer, val height: Integer)
          drv area: Integer = width * height
          drv double: Integer = area * 2
          fun scaled(f: Integer): Integer = area * f
        }
        data Item {
          constructor(x: Integer, val name: String)
          val a: Integer = x + 1
          val b: Integer = a * 2
          var label: String = name
          drv plain: String
          fun noBody(): Integer
        }
        """
    )

    @Test
    fun derivation_type_mismatch() = assertRaisesCode("EXP-026", "data A {\n  constructor(val n: Integer)\n  drv s: String = n\n}")

    @Test
    fun body_reads_parameter() = assertNoErrors("data A {\n  constructor(val n: Integer)\n  fun f(x: Integer): Integer = n + x\n}")

    @Test
    fun body_type_mismatch() = assertRaisesCode("EXP-026", "data A {\n  constructor(val n: Integer)\n  fun f(x: Integer): String = n + x\n}")

    @Test
    fun initialiser_type_mismatch() = assertRaisesCode("EXP-026", "data A {\n  constructor(n: Integer)\n  val s: String = n\n}")

    @Test
    fun derived_cycle() = assertRaises(TypesIssues.TYP_045_DERIVED_CYCLE, "data A {\n  drv x: Integer = y + 1\n  drv y: Integer = \$self.x\n}")

    @Test
    fun derived_self_read() = assertRaises(TypesIssues.TYP_045_DERIVED_CYCLE, "data A {\n  drv x: Integer = x\n}")

    @Test
    fun derived_cycle_through_parameterless_method() = assertRaises(TypesIssues.TYP_045_DERIVED_CYCLE, "data A {\n  drv x: Integer = \$self.f()\n  fun f(): Integer = x\n}")

    @Test
    fun method_with_parameter_may_recurse() = assertNoErrors(
        "data A {\n  fun depth(n: Integer): Integer = when { n == 0 -> 0 else -> \$self.depth(n - 1) + 1 }\n}"
    )

    @Test
    fun derived_cycle_inherited_redefinition() = assertRaises(
        TypesIssues.TYP_045_DERIVED_CYCLE, "interface Base {\n  drv x: Integer = 1\n  drv y: Integer = x\n}\ndata A : Base {\n  drv x: Integer = y\n}"
    )

    @Test
    fun initialiser_reads_later() = assertRaises(TypesIssues.TYP_046_INITIALISER_ORDER, "data A {\n  constructor(n: Integer)\n  val a: Integer = b\n  val b: Integer = n\n}", "initialised after")

    @Test
    fun initialiser_reads_itself() = assertRaises(TypesIssues.TYP_046_INITIALISER_ORDER, "data A {\n  constructor(n: Integer)\n  val a: Integer = a\n}", "reads itself")

    @Test
    fun initialiser_reads_uninitialised_property() = assertRaises(TypesIssues.TYP_046_INITIALISER_ORDER, "data A {\n  var v: Integer\n  val a: Integer = v\n}")

    @Test
    fun subtype_initialiser_reads_inherited() = assertNoErrors(
        "interface Base {\n  val a: Integer = 1\n}\ndata A : Base {\n  constructor()\n  val b: Integer = a + 1\n}"
    )

    @Test
    fun initialiser_parameter_missing_in_one_constructor() = assertRaises(
        TypesIssues.TYP_047_INITIALISER_PARAMETER_MISSING, "data A {\n  constructor(n: Integer)\n  constructor()\n  val a: Integer = n\n}"
    )

    @Test
    fun inherited_initialiser_parameter_missing() = assertRaises(
        TypesIssues.TYP_047_INITIALISER_PARAMETER_MISSING, "interface Base {\n  val a: Integer = n\n}\ndata A : Base {\n  constructor(m: Integer)\n}", "redefine 'a' in 'A'"
    )

    @Test
    fun inherited_initialiser_redefined() = assertNoErrors(
        "interface Base {\n  val a: Integer = n\n}\ndata A : Base {\n  constructor(m: Integer)\n  val a: Integer = m\n}"
    )

    @Test
    fun two_inherited_derivations() = assertRaises(
        TypesIssues.TYP_049_INHERITED_EXPRESSIONS_DIFFER, "interface X { drv d: Integer = 1 }\ninterface Y { drv d: Integer = 2 }\ndata Z : X, Y { }"
    )

    @Test
    fun inherited_derivation_redefined() = assertNoErrors(
        "interface X { drv d: Integer = 1 }\ninterface Y { drv d: Integer = 2 }\ndata Z : X, Y { drv d: Integer = 3 }"
    )

    @Test
    fun inherited_derivation_diamond() = assertNoErrors(
        "interface X { drv d: Integer = 1 }\ninterface Y : X { }\ninterface W : X { }\ndata Z : Y, W { }"
    )

    @Test
    fun inherited_derivation_one_redefines_other() = assertNoErrors(
        "interface X { drv d: Integer = 1 }\ninterface Y : X { drv d: Integer = 2 }\ndata Z : X, Y { }"
    )

    @Test
    fun derived_idn_valid() = assertNoErrors("data A {\n  constructor(val n: String, val m: String)\n  drv idn k: String = n + m\n}")

    @Test
    fun derived_idn_reads_var() = assertRaises(
        TypesIssues.TYP_050_DERIVED_IDN_READS, "data A {\n  constructor(val n: String)\n  var m: String\n  drv idn k: String = n + m\n}", "'var' property 'm'"
    )

    // Q33 (W9, David 2 January 2027): a derived 'idn' may call a method of its object whose agl body passes the same check
    @Test
    fun derived_idn_calls_method_whose_body_passes() = assertNoErrors(
        "data A {\n  constructor(val n: String)\n  drv idn k: String = \$self.label('x')\n  fun label(p: String): String = p + n\n}"
    )

    // Q34 (David 2 January 2027, 16:16 CET): a method without an agl body (Kotlin, or a binding) is not checked
    @Test
    fun derived_idn_calls_method_without_agl_body() = assertNoErrors(
        "data A {\n  constructor(val n: String)\n  drv idn k: String = \$self.label()\n  fun label(): String\n}"
    )

    // Q32 (David 2 January 2027, 15:01 CET): an identity creates objects of 'value' types only
    @Test
    fun derived_idn_creates_value_object() = assertNoErrors(
        "value P(val x: String)\ndata A {\n  constructor(val n: String)\n  drv idn k: P = P(x := n) { }\n}"
    )

    @Test
    fun derived_idn_creates_data_object() = assertRaises(
        TypesIssues.TYP_050_DERIVED_IDN_READS, "data D { constructor(val x: String) }\ndata A {\n  constructor(val n: String)\n  drv idn k: D = D(x := n) { }\n}",
        "it creates an object of 'D', which is not a 'value' type"
    )

    @Test
    fun derived_idn_calls_method_that_creates_data_object() = assertRaises(
        TypesIssues.TYP_050_DERIVED_IDN_READS, "data D { constructor(val x: String) }\ndata A {\n  constructor(val n: String)\n  drv idn k: D = \$self.mk()\n  fun mk(): D = D(x := n) { }\n}",
        "it calls method 'mk', and it creates an object of 'D'"
    )

    @Test
    fun derived_idn_calls_method_whose_body_reads_var() = assertRaises(
        TypesIssues.TYP_050_DERIVED_IDN_READS, "data A {\n  constructor(val n: String)\n  var m: String\n  drv idn k: String = \$self.label()\n  fun label(): String = n + m\n}",
        "it calls method 'label', and it reads 'var' property 'm'"
    )

    @Test
    fun derived_idn_calls_method_through_another_method() = assertRaises(
        TypesIssues.TYP_050_DERIVED_IDN_READS, "data A {\n  constructor(val n: String)\n  var m: String\n  drv idn k: String = \$self.f(1)\n  fun f(i: Integer): String = \$self.g(i)\n  fun g(j: Integer): String = m\n}",
        "it calls method 'f', and it calls method 'g', and it reads 'var' property 'm'"
    )

    @Test
    fun derived_idn_reads_identity() = assertRaises(
        TypesIssues.TYP_050_DERIVED_IDN_READS, "data A {\n  constructor(val n: String)\n  drv idn k: String = \$self.\$identity.toString()\n}"
    )

    @Test
    fun derived_idn_without_derivation() = assertRaises(TypesIssues.TYP_030_IDN_PROPERTY, "data A {\n  drv idn k: String\n}")

    @Test
    fun derived_without_derivation_no_issue() = assertNoErrors("data A {\n  drv k: String\n}")

    @Test
    fun initialiser_cycle() = assertRaises(TypesIssues.TYP_048_INITIALISER_CYCLE, "data Node {\n  constructor()\n  cmp val next: Node = Node() { }\n}")

    @Test
    fun initialiser_cycle_through_derivation() = assertRaises(
        TypesIssues.TYP_048_INITIALISER_CYCLE, "data M {\n  constructor()\n  drv fresh: N = N() { }\n}\ndata N {\n  constructor()\n  cmp val m: N = (M() { }).fresh\n}"
    )

    @Test
    fun initialiser_cycle_depending_on_parameter_allowed() = assertNoErrors(
        "data N {\n  constructor(d: Integer)\n  cmp val c: N? = when { d == 0 -> \$nothing else -> N(d := d - 1) { } }\n}"
    )

    @Test
    fun initialiser_cycle_through_default() = assertRaises(
        TypesIssues.TYP_048_INITIALISER_CYCLE, "data A {\n  constructor(cmp val b: B = B() { })\n}\ndata B {\n  constructor()\n  cmp val a: A = A() { }\n}"
    )

    @Test
    fun key_cycle_through_non_nullable_refs() = assertRaises(
        TypesIssues.TYP_051_KEY_CYCLE, "data Package {\n  constructor(val name: String, ref val parent: Package)\n  drv idn id: String? = parent.id + name\n}"
    )

    @Test
    fun key_through_nullable_ref_allowed() = assertNoErrors(
        "data Package {\n  constructor(val name: String, ref val parent: Package?)\n  drv idn id: String? = when { parent == \$nothing -> name else -> parent.id + name }\n}"
    )

    @Test
    fun initialised_val_set_in_creation_block() = assertRaisesCode(
        "EXP-154", "data A {\n  constructor(n: Integer)\n  val a: Integer = n\n}\ndata B {\n  constructor()\n  cmp val x: A = A(n := 1) { a := 2 }\n}"
    )

    @Test
    fun initialised_var_set_in_creation_block() = assertNoErrors(
        "data A {\n  constructor(n: Integer)\n  var a: Integer = n\n}\ndata B {\n  constructor()\n  cmp val x: A = A(n := 1) { a := 2 }\n}"
    )

    @Test
    fun plain_parameter_read_by_initialiser_is_used() {
        val issues = issuesOf("data A {\n  constructor(n: Integer)\n  val a: Integer = n\n}")
        assertTrue(issues.none { it.code?.value == "TYP-034" }, issues.joinToString("\n"))
    }

    @Test
    fun plain_parameter_read_by_inherited_initialiser_is_used() {
        val issues = issuesOf("interface Base {\n  val a: Integer = n\n}\ndata A : Base {\n  constructor(n: Integer)\n}")
        assertTrue(issues.none { it.code?.value == "TYP-034" }, issues.joinToString("\n"))
    }

    @Test
    fun generic_inherited_initialiser_typed_per_created_type() = assertNoErrors(
        "interface Box<T> {\n  val v: T = x\n}\ndata IntBox : Box<Integer> {\n  constructor(x: Integer)\n}"
    )

    @Test
    fun generic_inherited_initialiser_wrong_parameter_type() = assertRaisesCode(
        "EXP-026", "interface Box<T> {\n  val v: T = x\n}\ndata IntBox : Box<Integer> {\n  constructor(x: String)\n}"
    )

    @Test
    fun inherited_initialiser_parameter_type_per_constructor() = assertRaises(
        TypesIssues.TYP_047_INITIALISER_PARAMETER_MISSING, "interface Base {\n  val a: Integer = n\n}\ndata A : Base {\n  constructor(n: Integer)\n  constructor(m: Integer)\n}"
    )

    // Q25 (David 1 Jan 2027, Part II T-Op): an operand typed by a type parameter counts as nullable for the operator's result
    @Test
    fun operator_on_type_parameter_operand_is_nullable() = assertRaisesCode(
        "EXP-026", "data Box<T> {\n  constructor(val x: T)\n  drv s: String = 'v=' + x\n}"
    )

    @Test
    fun operator_on_type_parameter_operand_nullable_declared() = assertNoErrors(
        "data Box<T> {\n  constructor(val x: T)\n  drv s: String? = 'v=' + x\n}"
    )

    @Test
    fun operator_on_nullable_instantiation_of_type_parameter() = assertNoErrors(
        "data Box<T> {\n  constructor(val x: T)\n  drv s: String? = 'v=' + x\n}\ndata User {\n  constructor(cmp val b: Box<Integer?>)\n  drv t: String? = b.s\n}"
    )
}
