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

package net.akehurst.language.agl.language.reference

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.reference.asm.IdentityDefinitionKind
import net.akehurst.language.reference.processor.ReferencesIssues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * identity design v5.1 (decided 31 December 2026), rule 1: at most one identity definition per data type, declared or inherited,
 * from 'identify', 'globally-identify' or 'idn'; the static problems of Part C for rule 1.
 */
class test_IdentityDefinitions {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'a' NAME thing* ;
                thing = 'thing' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        val types = """
            interface Named { val name: String }
            interface Coded { val code: String }
            data Class : Named { constructor(val name: String) }
            data Interface : Named { constructor(val name: String) }
            data Special : Class { constructor(val name: String) }
            data Both : Named, Coded { constructor(val name: String, val code: String) }
            data Keyed { constructor(val idn a: String, val idn b: String) }
            data SubKeyed : Keyed { constructor(val a: String, val b: String, val idn c: String) }
            data Pkg { constructor(val name: String) cmp var member: List<Class> }
            value Point(val x: Integer)
            data Mutable { constructor() var label: String }
            data Derived { constructor(val first: String, val second: String) drv full: String = first + second }
            data DerivedVar { constructor() var part: String drv full: String = part }
            data Part { constructor(val name: String) }
            data Box { constructor(val name: String) cmp val part: Part }
            data Link { constructor(val label: String) ref val target: Class }
            data CircA { constructor(val name: String) ref val other: CircB }
            data CircB { constructor(val name: String) ref val other: CircA }
            data Opt { constructor(val name: String?) }
            data Calls {
              constructor(val first: String)
              var note: String
              fun label(p: String): String = p + first
              fun bad(): String = note
              fun viaBad(i: Integer): String = ${'$'}self.bad()
              fun idt(): Any? = ${'$'}self.${'$'}identity
              fun inKotlin(): String
              fun mk(): Part = Part(name := first) { }
            }
            data Holder { constructor(val name: String) ref val calls: Calls }
        """.trimIndent()

        class Result(val issues: List<LanguageIssue>, val lookup: net.akehurst.language.reference.asm.CrossReferenceLookup?)

        fun process(references: String, withTypes: Boolean = true): Result {
            val typesStr = "namespace test.Test\n  import std\n" + types.prependIndent("  ")
            val refStr = "namespace test\n  references Test {\n" + references.trimIndent().prependIndent("    ") + "\n  }"
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = if (withTypes) TypesString(typesStr) else null, referenceStr = CrossReferenceString(refStr))
            val proc = pr.processor
            val issues = pr.issues.all.toList() + (proc?.let { it.crossReferenceDomain; it.allIssues.all.toList() } ?: emptyList())
            val lookup = proc?.let { p -> (p.crossReferenceDomain as? CrossReferenceDomainDefault)?.lookupFor(p.typesDomain) }
            return Result(issues, lookup)
        }

        fun assertNoErrors(r: Result) {
            val errors = r.issues.filter { it.kind == LanguageIssueKind.ERROR }
            assertTrue(errors.isEmpty(), errors.joinToString("\n"))
        }

        fun assertRaises(code: String, r: Result, messagePart: String? = null) {
            val found = r.issues.filter { it.code?.value == code }
            if (found.isEmpty()) fail("expected an issue $code, got:\n${r.issues.joinToString("\n")}")
            if (null != messagePart) assertTrue(found.any { it.message.contains(messagePart) }, found.joinToString("\n"))
        }

        fun Result.definitionOf(typeName: String) = lookup!!.identityDefinitions.definitionFor(lookup.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.$typeName"))!!)
    }

    @Test
    fun no_line_no_idn__no_definition() {
        val r = process("identify Class by name")
        assertNoErrors(r)
        assertNull(r.definitionOf("Interface"))
        assertNull(r.definitionOf("Pkg"))
    }

    @Test
    fun line__definition_declared_on_the_type_and_inherited_by_subtypes() {
        val r = process("identify Class by name")
        assertNoErrors(r)
        val d = assertNotNull(r.definitionOf("Class"))
        assertEquals(IdentityDefinitionKind.SCOPED, d.kind)
        assertEquals("test.Test.Class", d.declaringType.qualifiedName.value)
        assertSame(d, r.definitionOf("Special"))
    }

    @Test
    fun two_lines_with_one_text__two_definitions() {
        // told apart by declaration, not by text
        val r = process("identify Class by name\nidentify Interface by name")
        assertNoErrors(r)
        assertTrue(r.definitionOf("Class") !== r.definitionOf("Interface"))
    }

    @Test
    fun line_on_interface__inherited() {
        val r = process("identify Named by name")
        assertNoErrors(r)
        assertSame(r.definitionOf("Named"), r.definitionOf("Class"))
        assertSame(r.definitionOf("Named"), r.definitionOf("Interface"))
    }

    @Test
    fun subtype_declares_its_own__new_definition() {
        val r = process("identify Class by name\nidentify Special by name")
        assertNoErrors(r)
        assertTrue(r.definitionOf("Class") !== r.definitionOf("Special"))
    }

    @Test
    fun globally_identify__global_kind() {
        val r = process("globally-identify Class by List(name)")
        assertNoErrors(r)
        assertEquals(IdentityDefinitionKind.GLOBAL, r.definitionOf("Class")?.kind)
    }

    @Test
    fun one_type_in_several_scope_blocks_with_one_expression__one_definition() {
        val r = process(
            """
            scope Pkg { identify Class by name }
            scope Named { identify Class by name }
            """
        )
        assertNoErrors(r)
        val d = assertNotNull(r.definitionOf("Class"))
        assertEquals(2, d.scopeFor.size)
    }

    @Test
    fun one_type_in_several_scope_blocks_with_different_expressions__error() {
        val r = process(
            """
            scope Pkg { identify Class by name }
            scope Named { identify Class by name + 'x' }
            """
        )
        assertRaises(ReferencesIssues.REF_063_DIFFERENT_IDENTITY_EXPRESSIONS.code.value, r, "one expression per type")
    }

    @Test
    fun identify_and_globally_identify__error() {
        val r = process("identify Class by name\nglobally-identify Class by List(name)")
        assertRaises(ReferencesIssues.REF_063_DIFFERENT_IDENTITY_EXPRESSIONS.code.value, r)
    }

    @Test
    fun idn_only__definition_without_a_references_line() {
        val r = process("identify Class by name")
        assertNoErrors(r)
        val d = assertNotNull(r.definitionOf("Keyed"))
        assertNull(d.expression)
        assertEquals(listOf("a", "b"), d.idnProperties.map { it.name.value })
    }

    @Test
    fun idn_added_in_subtype__new_definition_supertypes_first() {
        val r = process("identify Class by name")
        assertNoErrors(r)
        val d = assertNotNull(r.definitionOf("SubKeyed"))
        assertTrue(d !== r.definitionOf("Keyed"))
        assertEquals(listOf("a", "b", "c"), d.idnProperties.map { it.name.value })
    }

    @Test
    fun idn_and_line_that_is_exactly_the_idn__ok() {
        val r = process("identify Keyed by List(a, b)\nidentify SubKeyed by List(a, b, c)")
        assertNoErrors(r)
        assertNotNull(r.definitionOf("Keyed"))
        assertNotNull(r.definitionOf("SubKeyed"))
    }

    @Test
    fun idn_added_in_subtype_of_a_type_with_a_line__line_not_repeated__error() {
        // rule 1: a subtype may add an 'idn' property, with the line then repeated
        val r = process("identify Keyed by List(a, b)")
        assertRaises(ReferencesIssues.REF_061_IDN_AND_LINE_DIFFER.code.value, r, "'SubKeyed'")
    }

    @Test
    fun idn_and_line_that_differs__error() {
        val r = process("identify Keyed by a")
        assertRaises(ReferencesIssues.REF_061_IDN_AND_LINE_DIFFER.code.value, r, "write one of them")
    }

    @Test
    fun two_supertypes_with_different_definitions__error() {
        val r = process("identify Named by name\nidentify Coded by code")
        assertRaises(ReferencesIssues.REF_062_TWO_SUPERTYPE_IDENTITIES.code.value, r, "'Both'")
        assertNull(r.definitionOf("Both"))
    }

    @Test
    fun two_supertypes_with_different_definitions__type_declares_one__ok() {
        val r = process("identify Named by name\nidentify Coded by code\nidentify Both by name")
        assertNoErrors(r)
        assertNotNull(r.definitionOf("Both"))
    }

    @Test
    fun identity_on_value_type__error() {
        val r = process("identify Point by x")
        assertRaises(ReferencesIssues.REF_060_IDENTITY_ON_VALUE_TYPE.code.value, r, "'value' type")
    }

    // --- rule 3: what an identity may read ---

    @Test
    fun reads_var_of_supplied_type__error() {
        val r = process("identify Mutable by label")
        assertRaises(ReferencesIssues.REF_066_IDENTITY_READS_VAR.code.value, r, "'label'")
    }

    @Test
    fun reads_vals_through_derived_property__ok() {
        assertNoErrors(process("identify Derived by full"))
    }

    @Test
    fun reads_var_through_derived_property__error() {
        val r = process("identify DerivedVar by full")
        assertRaises(ReferencesIssues.REF_066_IDENTITY_READS_VAR.code.value, r, "'part'")
    }

    @Test
    fun reads_owner__error() {
        val r = process("identify Class by \$owner")
        assertRaises(ReferencesIssues.REF_064_IDENTITY_READS_FORBIDDEN.code.value, r, "'\$owner'")
    }

    @Test
    fun reads_qualified_identity__error() {
        val r = process("identify Class by \$self.\$qualifiedIdentity")
        assertRaises(ReferencesIssues.REF_064_IDENTITY_READS_FORBIDDEN.code.value, r)
    }

    // --- Q33 (W9, David 2 January 2027): agl methods called by an identity are checked through their bodies ---

    @Test
    fun calls_method_whose_body_passes__ok() {
        assertNoErrors(process("identify Calls by \$self.label('x')"))
    }

    @Test
    fun calls_method_whose_body_reads_var__error_names_the_method() {
        val r = process("identify Calls by \$self.bad()")
        assertRaises(ReferencesIssues.REF_066_IDENTITY_READS_VAR.code.value, r, "calls method 'Calls.bad', which reads 'note'")
    }

    @Test
    fun calls_method_that_calls_a_failing_method__error_names_both() {
        val r = process("identify Calls by \$self.viaBad(1)")
        assertRaises(ReferencesIssues.REF_066_IDENTITY_READS_VAR.code.value, r, "calls method 'Calls.viaBad', which calls method 'Calls.bad', which reads 'note'")
    }

    @Test
    fun calls_method_whose_body_reads_identity__error() {
        val r = process("identify Calls by \$self.idt()")
        assertRaises(ReferencesIssues.REF_064_IDENTITY_READS_FORBIDDEN.code.value, r, "calls method 'Calls.idt'")
    }

    @Test
    fun calls_method_without_agl_body__not_checked() {
        // Q34: its Kotlin writer promises W9
        assertNoErrors(process("identify Calls by \$self.inKotlin()"))
    }

    // --- Q32 (W9, David 2 January 2027): an identity creates objects of 'value' types only ---

    @Test
    fun creates_value_object__ok() {
        assertNoErrors(process("identify Calls by Point(x := 1) { }"))
    }

    @Test
    fun creates_data_object__error() {
        val r = process("identify Calls by Part(name := first) { }")
        assertRaises(ReferencesIssues.REF_079_IDENTITY_CREATES_DATA_OBJECT.code.value, r, "creates an object of 'Part', which is not a 'value' type")
    }

    @Test
    fun calls_method_that_creates_data_object__error_names_the_method() {
        val r = process("identify Calls by \$self.mk()")
        assertRaises(ReferencesIssues.REF_079_IDENTITY_CREATES_DATA_OBJECT.code.value, r, "calls method 'Calls.mk', which creates an object of 'Part'")
    }

    @Test
    fun calls_method_of_another_object__checked_on_that_object() {
        val r = process("identify Holder by calls.bad()")
        assertRaises(ReferencesIssues.REF_066_IDENTITY_READS_VAR.code.value, r, "calls method 'Calls.bad', which reads 'note'")
    }

    @Test
    fun grammar_made_property_read_by_identity__becomes_val() {
        val r = process("identify Thing by name", withTypes = false)
        assertNoErrors(r)
        val t = r.lookup!!.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.Thing")) as net.akehurst.language.types.api.StructuredType
        val p = t.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName("name"))!!
        assertTrue(p.isReadOnly, "expected 'val': ${p}")
    }

    @Test
    fun holds_contained_object__error() {
        assertRaises("REF-068", process("identify Box by part"))
        assertRaises("REF-068", process("identify Part by name\nidentify Box by List(name, part)"))
    }

    @Test
    fun reads_a_value_of_contained_object__ok() {
        val r = process("identify Box by part.name")
        assertNoErrors(r)
        assertTrue(r.issues.none { it.code?.value == "REF-068" }, r.issues.joinToString("\n"))
    }

    @Test
    fun holds_object_with_identity__warning() {
        val r = process("identify Class by name\nidentify Link by List(label, target)")
        assertNoErrors(r)
        assertRaises("REF-070", r, "'target' holds a 'Class'")
        assertEquals(LanguageIssueKind.WARNING, r.issues.first { it.code?.value == "REF-070" }.kind)
    }

    @Test
    fun identities_hold_each_other_in_a_circle__error() {
        assertRaises("REF-048", process("identify CircA by other\nidentify CircB by other"))
    }

    @Test
    fun one_way_hold__no_circle() {
        val r = process("identify CircA by name\nidentify CircB by other")
        assertNoErrors(r)
    }

    @Test
    fun nullable_part__warning() {
        val r = process("identify Opt by name")
        assertNoErrors(r)
        assertRaises("REF-071", r)
        assertEquals(LanguageIssueKind.WARNING, r.issues.first { it.code?.value == "REF-071" }.kind)
    }

    @Test
    fun nullable_part_of_global_identity__error() {
        assertRaises("REF-069", process("globally-identify Opt by List(name)"))
    }
}
