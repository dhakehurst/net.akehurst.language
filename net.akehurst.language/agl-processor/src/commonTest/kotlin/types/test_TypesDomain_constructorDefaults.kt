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

import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmNothing
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A constructor parameter may have a default value (an agl expression), used when an object is created without that argument (MA5, David 2026-12-21).
 */
class test_TypesDomain_constructorDefaults {

    private companion object {
        val TYPES = """
            namespace test
              import std
              data Opts { constructor(val level: Integer = 1, val tags: List<String> = List()) }
              data Thing { constructor(val name: String, val label: String = 'none', cmp val opts: Opts = Opts() { }) }
              data Fails { constructor(val x: Integer = List().last) }
              data FailsNullable { constructor(val x: Integer? = List().last) }
              data HoldsFails { constructor(cmp val f: Fails? = Fails() { }) }
              data Gen<T> { constructor(val v: T? = 1 as T?) }
              data GenFails<T> { constructor(val v: T = List().last) }
              data Box<T> { constructor(val v: T? = ${'$'}nothing) }
              data HoldsBox<T> { constructor(cmp val box: Box<T> = Box<T>() { }) }
              data Two {
                constructor(val a: Integer, val b: String = 'b')
                constructor(val a: Integer, val c: Integer, val d: String = 'd')
              }
        """.trimIndent()

        val td by lazy {
            TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(TYPES)).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                it.asm!!
            }
        }

        fun eval(expression: String): AsmStructure {
            val (res, issues) = evalWithIssues(expression)
            assertTrue(issues.errors.isEmpty(), issues.toString())
            return res.self as AsmStructure
        }

        fun evalWithIssues(expression: String): Pair<TypedObject, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.of(emptyMap()), expression)
            return Pair(res, issues)
        }

        fun AsmStructure.isNothing(name: String) = property[PropertyValueName(name)]?.value.let { null == it || it is AsmNothing || it == Unit }

        fun AsmStructure.str(name: String) = getProperty(PropertyValueName(name)).asString()
    }

    @Test
    fun parsed_default_values() {
        val thing = td.findFirstDefinitionOrNull(SimpleName("Thing")) as DataType
        assertEquals(listOf(null, "'none'", "Opts() { }"), thing.constructors.single().parameters.map { it.defaultValue })
    }

    @Test
    fun asString_round_trip() {
        val str = td.asString()
        assertTrue(str.contains("label: String = 'none'"), str)
        val again = TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(str))
        assertTrue(again.allIssues.errors.isEmpty(), again.allIssues.toString())
        assertEquals(str, again.asm!!.asString())
    }

    @Test
    fun create_with_all_defaults() {
        val opts = eval("Opts() { }")
        assertEquals("1", opts.str("level"))
        assertEquals("List()", opts.str("tags"))
    }

    @Test
    fun create_by_name_with_some_defaults() {
        val thing = eval("Thing(name := 'a') { }")
        assertEquals("'a'", thing.str("name"))
        assertEquals("'none'", thing.str("label"))
        assertEquals("1", (thing.getProperty(PropertyValueName("opts")) as AsmStructure).str("level"))
    }

    @Test
    fun create_by_name_given_later_parameter() {
        val thing = eval("Thing(name := 'a', opts := Opts(level := 3) { }) { }")
        assertEquals("'none'", thing.str("label"))
        assertEquals("3", (thing.getProperty(PropertyValueName("opts")) as AsmStructure).str("level"))
    }

    // E-New 'Defaults' (David 30 Dec 2026): agl evaluates left-out defaults at creation, in the creation's evaluation

    @Test
    fun failing_default_for_nullable_parameter_is_a_catch_point() {
        val (res, issues) = evalWithIssues("FailsNullable() { }")
        val obj = res.self as AsmStructure
        assertTrue(obj.isNothing("x"), obj.asString())
        assertEquals(listOf(ExpressionsIssues.EXP_104_EMPTY_COLLECTION.code), issues.errors.map { it.code })
    }

    @Test
    fun failing_default_for_non_nullable_parameter_goes_on_to_the_next_catch_point() {
        // the failure of Fails' default is not caught by Fails' creation, the list's evaluation fails as a whole
        val (res, issues) = evalWithIssues("List(Fails() { }, 1)")
        assertTrue(res.isNothing, res.toString())
        assertEquals(listOf(ExpressionsIssues.EXP_104_EMPTY_COLLECTION.code), issues.errors.map { it.code })
        // the nullable parameter of HoldsFails is the catch point of the failure inside its own default
        val (res2, issues2) = evalWithIssues("HoldsFails() { }")
        assertTrue((res2.self as AsmStructure).isNothing("f"))
        assertEquals(listOf(ExpressionsIssues.EXP_104_EMPTY_COLLECTION.code), issues2.errors.map { it.code })
    }

    @Test
    fun default_under_the_type_arguments_of_the_creation() {
        // U3: T in the default is the type argument of the creation
        assertEquals("1", eval("Gen<Integer>() { }").str("v"))
        val (res, issues) = evalWithIssues("Gen<String>() { }")
        assertTrue((res.self as AsmStructure).isNothing("v"))
        assertEquals(1, issues.errors.size, issues.toString())
    }

    @Test
    fun catch_point_decided_after_the_type_arguments_are_put_in() {
        // DP32.8: 'T' with T = Integer? is nullable, so the parameter is a catch point
        val (res, issues) = evalWithIssues("GenFails<Integer?>() { }")
        assertTrue((res.self as AsmStructure).isNothing("v"))
        assertEquals(listOf(ExpressionsIssues.EXP_104_EMPTY_COLLECTION.code), issues.errors.map { it.code })
        val (res2, _) = evalWithIssues("List(GenFails<Integer>() { }, 1)")
        assertTrue(res2.isNothing, res2.toString())
    }

    @Test
    fun defaults_of_the_constructor_chosen() {
        val two = eval("Two(a := 1, c := 2) { }")
        assertEquals("'d'", two.str("d"))
        assertTrue(two.property.containsKey(PropertyValueName("b")).not(), two.asString())
        assertEquals("'b'", eval("Two(a := 1) { }").str("b"))
    }

    // David 30 Dec 2026: an agl object keeps the type arguments of its creation

    @Test
    fun created_object_keeps_its_type_arguments() {
        val (res, issues) = evalWithIssues("Box<Integer>() { }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(listOf("Integer"), res.type.typeArguments.map { it.type.typeName.value })
        assertEquals(true, evalWithIssues("Box<Integer>() { } is Box<Integer>").first.self)
        assertEquals(false, evalWithIssues("Box<Integer>() { } is Box<String>").first.self)
    }

    @Test
    fun default_creates_with_the_type_arguments_of_the_creation() {
        val (res, issues) = evalWithIssues("(HoldsBox<Integer>() { }).box is Box<Integer>")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(true, res.self)
    }
}
