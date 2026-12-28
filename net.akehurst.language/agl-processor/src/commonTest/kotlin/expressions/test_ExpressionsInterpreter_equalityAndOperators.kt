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

import kotlinx.coroutines.test.runTest
import net.akehurst.kotlinx.issues.api.IssueCode
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Expressions review (David 28 Dec 2026):
 * A6 'and'/'or' stop when the left operand decides; A7b '\$nothing as T' is a failed cast unless T is nullable;
 * A8, A19, C10a '==' on tuples, collections and Pairs by agl '==' on the elements, Integer and Real equal as numbers (exactly),
 * also for Set elements and Map keys; A23 '+' on collections gives the kind of the left operand.
 */
class test_ExpressionsInterpreter_equalityAndOperators {

    private companion object {
        val tm = typesDomain("test", true) { namespace("ns") { } }

        fun interpreter(issues: IssueHolder) =
            ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(tm, null, issues, LocationMapDefault()))

        fun eval(expression: String): Pair<TypedObject, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            return Pair(interpreter(issues).evaluateStr(EvaluationContext.of(emptyMap()), expression), issues)
        }

        suspend fun evalSuspend(expression: String): Pair<TypedObject, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            return Pair(interpreter(issues).evaluateStrSuspend(EvaluationContext.of(emptyMap()), expression), issues)
        }

        /** expression, expected value (Unit = \$nothing), the code of the expected ERROR (null = no issue) */
        val cases = listOf<Triple<String, Any?, IssueCode?>>(
            // A6: the right operand is not evaluated when the left decides
            Triple("false and (1 / 0 == 1)", false, null),
            Triple("true or (1 / 0 == 1)", true, null),
            Triple("true and (1 / 0 == 1)", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("false or (1 / 0 == 1)", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            // EP4: a \$nothing left operand does not decide, the right one is evaluated
            Triple("\$nothing and false", false, null),
            Triple("\$nothing or true", true, null),
            Triple("\$nothing and (1 / 0 == 1)", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("false and true and (1 / 0 == 1)", false, null),

            // A7b
            Triple("\$nothing as Integer", Unit, ExpressionsIssues.EXP_101_CAST_FAILED.code),
            Triple("\$nothing as Integer?", Unit, null),
            Triple("\$nothing as? Integer", Unit, null),
            Triple("{ x: Integer? := \$nothing as Integer in 'caught' }", "caught", ExpressionsIssues.EXP_101_CAST_FAILED.code),
            Triple("1 as Integer?", 1L, null),
            Triple("'a' as Integer?", Unit, ExpressionsIssues.EXP_101_CAST_FAILED.code),

            // C10a: Integer and Real as numbers, exactly
            Triple("1 == 1.0", true, null),
            Triple("1.0 == 1", true, null),
            Triple("1 != 1.0", false, null),
            Triple("1 == 1.5", false, null),
            Triple("0.0 == -0.0", true, null),
            Triple("9007199254740993 == 9007199254740992.0", false, null),
            Triple("9007199254740992 == 9007199254740992.0", true, null),
            Triple("\$nothing == \$nothing", true, null),
            Triple("1 == \$nothing", false, null),
            Triple("'1' == 1", false, null),

            // A19, C10a: collections element by element, whatever their static element types
            Triple("List(1.0) == List(1)", true, null),
            Triple("List(1, 'a').filter({ it == 1 }) == List(1)", true, null),
            Triple("List(1, 2) == List(2, 1)", false, null),
            Triple("Set(1, 2) == Set(2.0, 1)", true, null),
            Triple("OrderedSet(1, 2) == OrderedSet(2, 1)", false, null),
            Triple("Bag(1, 1, 2) == Bag(2, 1, 1.0)", true, null),
            Triple("Bag(1, 1, 2) == Bag(2, 2, 1)", false, null),
            Triple("List(1) == Set(1)", false, null),
            Triple("Pair(1, 'a') == Pair(1.0, 'a')", true, null),
            Triple("Map(Pair(1, 'a')) == Map(Pair(1.0, 'a'))", true, null),
            Triple("List(List(1), Set(2)) == List(List(1.0), Set(2.0))", true, null),

            // A8: tuples field by field
            Triple("tuple { a := 1 } == tuple { a := 1 }", true, null),
            Triple("tuple { a := 1 b := 'x' } == tuple { b := 'x' a := 1.0 }", true, null),
            Triple("tuple { a := 1 } == tuple { a := 2 }", false, null),
            Triple("tuple { a := 1 } == tuple { b := 1 }", false, null),
            Triple("List(tuple { a := 1 }).contains(tuple { a := 1 })", true, null),
            Triple("Set(tuple { a := 1 }, tuple { a := 1 }).size", 1L, null),

            // C10a: Set elements and Map keys by agl '=='
            Triple("Set(1, 1.0).size", 1L, null),
            Triple("List(1, 1.0, 2).toSet().size", 2L, null),
            Triple("List(1, 1.0, 2).toOrderedSet().size", 2L, null),
            Triple("List(1, 2).contains(1.0)", true, null),
            Triple("List(1, 2).contains(1.5)", false, null),
            Triple("Map(Pair(1, 'a'))[1.0]", "a", null),
            Triple("List(1, 2).groupBy({ e -> e % 2 == 0 ? 1.0 : 1 }).size", 1L, null),
            Triple("when (1.0) { 1 -> 'one' else -> 'other' }", "one", null),

            // A23: '+' on collections gives the kind of the left operand
            Triple("(OrderedSet(1, 2) + OrderedSet(2, 3)) == OrderedSet(1, 2, 3)", true, null),
            Triple("(Bag(1, 2) + Bag(2)) == Bag(1, 2, 2)", true, null),
            Triple("(Set(1) + List(1.0, 2)).size", 2L, null),
            Triple("(List(1) + Set(1)).size", 2L, null),
            Triple("(OrderedSet(1, 2) + OrderedSet(2, 3)).\$type.name", "OrderedSet", null),
            Triple("(Bag(1, 2) + Bag(2)).\$type.name", "Bag", null),
            Triple("OrderedSet(1, 2).plus(OrderedSet(2, 3)).size", 3L, null),
            Triple("Bag(1, 2).plus(Bag(2)).size", 3L, null),
        )

        fun check(expression: String, expected: Any?, errorCode: IssueCode?, actual: Pair<TypedObject, IssueHolder>) {
            val (value, issues) = actual
            assertEquals(expected, value.untyped, "for '$expression': $issues")
            when (errorCode) {
                null -> assertTrue(issues.errors.isEmpty(), "for '$expression': $issues")
                else -> {
                    assertEquals(1, issues.errors.size, "for '$expression': $issues")
                    assertEquals(errorCode, issues.errors.first().code, "for '$expression': $issues")
                }
            }
        }
    }

    @Test
    fun cases() {
        cases.forEach { (expr, expected, code) -> check(expr, expected, code, eval(expr)) }
    }

    @Test
    fun cases_suspend() = runTest {
        cases.forEach { (expr, expected, code) -> check(expr, expected, code, evalSuspend(expr)) }
    }
}
