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

package net.akehurst.language.expressions.processor

import net.akehurst.language.expressions.processor.ExpressionsIssues
import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Q4 (strict nullability): a failed 'e as T' is an ERROR at the cast; the evaluation fails up to the nearest position whose
 * static expected type is nullable (a catch point), where the value is $nothing; with no catch point the whole evaluation fails
 * (its value is $nothing, the ERROR is reported). 'e as? T' gives $nothing with no issue.
 */
class test_ExpressionsInterpreter_failedCast {

    private companion object {
        val tm = typesDomain("test", true) {
            namespace("ns") {
                data("Item") {
                    propertyPrimitiveType("name", "String", false)
                }
                data("Other") {
                    propertyPrimitiveType("name", "String", false)
                }
                data("Box") {
                    propertyDataTypeOf("item", "Item", false)
                    propertyDataTypeOf("maybe", "Item", true)
                }
                data("Holder") {
                    propertyDataTypeOf("item", "Item", false)
                    propertyTupleType("t", true) { typeRef("x", "Item", true) }
                    propertyTupleType("u", true) { typeRef("x", "Item", false) }
                }
                // DP32.8: a parameter whose type is a type parameter
                data("BoxT") {
                    typeParameters("T")
                    constructor_ {
                        parameter(setOf(VAL), "x", "T", false)
                    }
                }
                data("Pack") {
                    constructor_ {
                        parameter(setOf(VAL), "item", "Item", false)
                        parameter(setOf(VAL), "maybe", "Item", true)
                    }
                }
            }
        }
        val asm = asmSimple(typesDomain = tm) {
            element("Item") { propertyString("name", "i1") }
        }
        val self = asm.root[0]

        class Result(val value: TypedObject, val issues: IssueHolder) {
            val untyped get() = value.untyped
            val errors: List<LanguageIssue> get() = issues.errors.toList()
        }

        fun interpreter(issues: IssueHolder) =
            ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(tm, null, issues, LocationMapDefault()))

        fun evc(i: ExpressionsInterpreterOverTypedObjectCombined) =
            EvaluationContext.ofSelf(i.objectGraph.typedAs(self, tm.findFirstDefinitionByPossiblyQualifiedNameOrNull("ns.Item".asPossiblyQualifiedName)!!.type()))

        fun eval(expression: String): Result {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val i = interpreter(issues)
            return Result(i.evaluateStr(evc(i), expression), issues)
        }

        suspend fun evalSuspend(expression: String): Result {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val i = interpreter(issues)
            return Result(i.evaluateStrSuspend(evc(i), expression), issues)
        }

        fun assertOneCastError(r: Result, expression: String) {
            assertEquals(1, r.errors.size, "for '$expression': ${r.issues}")
            val e = r.errors[0]
            assertTrue(e.message.startsWith("Cannot cast a value of type 'ns.Item' to 'ns.Other'"), e.message)
            assertTrue(true == e.hint?.startsWith("Use 'as?'"), e.toString())
            assertEquals(ExpressionsIssues.EXP_101_CAST_FAILED.code, e.code)
        }

        /** expression, whether the value is $nothing, whether one cast ERROR is expected */
        val cases = listOf(
            // no catch point: the evaluation fails
            Triple("\$self as Other", true, true),
            Triple("(\$self as Other).name", true, true),
            Triple("List(\$self).map({ x -> x as Other })", true, true),
            Triple("when { true -> \$self as Other else -> \$self }", true, true),
            // 'as?' gives \$nothing with no issue
            Triple("\$self as? Other", true, false),
            Triple("List(\$self).map({ x -> x as? Other }).size", false, false),
            // a block variable of a nullable type is a catch point, one of a non-nullable type is not
            Triple("{ x: Other? := \$self as Other in 'caught' }", false, true),
            Triple("{ x: Other := \$self as Other in 'not caught' }", true, true),
            Triple("{ x := \$self as Other in 'not caught' }", true, true),
            // a nullable property is a catch point, a non-nullable one is not
            Triple("Box() { item := \$self  maybe := \$self as Other }", false, true),
            Triple("Box() { item := \$self as Other }", true, true),
            // a constructor argument for a nullable parameter is a catch point, one for a non-nullable parameter is not
            Triple("Pack(item := \$self, maybe := \$self as Other) {}", false, true),
            Triple("Pack(item := \$self as Other, maybe := \$self) {}", true, true),
            // DP32.8 (David 28 Dec 2026): the parameter type after the creation's type arguments are put in decides
            Triple("BoxT<Item?>(x := \$self as Other) {}", false, true),
            Triple("BoxT<Item>(x := \$self as Other) {}", true, true),
            Triple("BoxT(x := \$self as Other) {}", true, true),
            // C8b (David 28 Dec 2026): a tuple field declared with a nullable type is a catch point, one of a non-nullable or no declared type is not
            Triple("{ t := tuple { x: Other? := \$self as Other } in 'caught' }", false, true),
            Triple("{ t := tuple { x: Other := \$self as Other } in 'not caught' }", true, true),
            Triple("{ t := tuple { x := \$self as Other } in 'not caught' }", true, true),
            // C8c: a tuple field whose expected type (from the tuple type of the property it is assigned to) is nullable is a catch point
            Triple("(Holder() { item := \$self  t := tuple { x := \$self as Other } }).t", false, true),
            Triple("(Holder() { item := \$self  u := tuple { x := \$self as Other } }).u", true, true),
            // a successful cast
            Triple("(\$self as Item).name", false, false),
        )

        fun check(expression: String, isNothing: Boolean, castError: Boolean, r: Result) {
            assertEquals(isNothing, Unit == r.untyped, "for '$expression': ${r.value} ${r.issues}")
            when {
                castError -> assertOneCastError(r, expression)
                else -> assertTrue(r.errors.isEmpty(), "for '$expression': ${r.issues}")
            }
            assertTrue(r.issues.warnings.isEmpty(), "for '$expression': ${r.issues}")
        }
    }

    @Test
    fun cases() {
        cases.forEach { (expr, isNothing, castError) -> check(expr, isNothing, castError, eval(expr)) }
    }

    @Test
    fun cases_suspend() = runTest {
        cases.forEach { (expr, isNothing, castError) -> check(expr, isNothing, castError, evalSuspend(expr)) }
    }

    @Test
    fun caught_in_nullable_property__value_is_nothing_and_rest_is_set() {
        val item = eval("(Box() { item := \$self  maybe := \$self as Other }).item.name")
        assertEquals("i1", item.untyped)
        assertOneCastError(item, "item")
        val maybe = eval("(Box() { item := \$self  maybe := \$self as Other }).maybe")
        assertEquals(Unit, maybe.untyped)
    }

    @Test
    fun caught_in_nullable_block_variable__variable_is_nothing() {
        val r = eval("{ x: Other? := \$self as Other in x }")
        assertEquals(Unit, r.untyped)
        assertOneCastError(r, "x")
    }

    @Test
    fun second_evaluation_after_a_failed_one_is_not_affected() {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val i = interpreter(issues)
        i.evaluateStr(evc(i), "\$self as Other")
        val second = i.evaluateStr(evc(i), "\$self.name")
        assertEquals("i1", second.untyped)
    }
}
