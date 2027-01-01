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

import net.akehurst.kotlinx.issues.api.IssueCode
import net.akehurst.language.expressions.processor.ExpressionsIssues
import kotlinx.coroutines.test.runTest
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
 * Q6 (David 25 Dec 2026): a partial operation used outside its domain (x / 0 and x % 0, a Real result that is not finite, an index out of range,
 * 'first'/'last' of an empty List or OrderedSet) is an ERROR that fails the evaluation up to the nearest catch point, as a failed 'as' (Q4).
 * The types of these operations stay as written (not nullable).
 * C9a (David 28 Dec 2026): Integer overflow is one of them; C11: a missing Map key in 'm[k]' too.
 */
class test_ExpressionsInterpreter_partialOperations {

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

        /** expression, expected value (Unit = $nothing), the data of the expected ERROR (null = no issue) */
        val cases = listOf<Triple<String, Any?, IssueCode?>>(
            Triple("7 / 2", 3L, null),
            Triple("7 / 0", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("7 % 0", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("(7 / 0) + 1", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("{ x: Integer? := 7 / 0 in 'caught' }", "caught", ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("{ x := 7 / 0 in 'not caught' }", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            // a Real is always finite (David 26 Dec 2026)
            Triple("7.0 / 2", 3.5, null),
            Triple("7.0 / 0", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("7 / 0.0", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("0.0 / 0.0", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("7.5 % 0", Unit, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("{ x: Real? := 7.0 / 0 in 'caught' }", "caught", ExpressionsIssues.EXP_102_DIVISION_BY_ZERO.code),
            Triple("'1.0E308'.toReal() * 10", Unit, ExpressionsIssues.EXP_124_REAL_NOT_FINITE.code),
            Triple("'1.0E308'.toReal() + '1.0E308'.toReal()", Unit, ExpressionsIssues.EXP_124_REAL_NOT_FINITE.code),
            Triple("0 - '1.0E308'.toReal() - '1.0E308'.toReal()", Unit, ExpressionsIssues.EXP_124_REAL_NOT_FINITE.code),
            Triple("'1.0E308'.toReal() / 0.1", Unit, ExpressionsIssues.EXP_124_REAL_NOT_FINITE.code),
            Triple("'NaN'.toReal()", Unit, null),
            Triple("'Infinity'.toReal()", Unit, null),
            Triple("'1.0E400'.toReal()", Unit, null),
            Triple("'2.5'.toReal()", 2.5, null),
            Triple("List(1, 2)[1]", 2L, null),
            Triple("List(1, 2)[2]", Unit, ExpressionsIssues.EXP_103_INDEX_OUT_OF_RANGE.code),
            Triple("List(1, 2)[-1]", Unit, ExpressionsIssues.EXP_103_INDEX_OUT_OF_RANGE.code),
            // C11 (David 28 Dec 2026): 'get' is replaced by 'getOrNothing', which gives \$nothing out of range
            Triple("List(1, 2).getOrNothing(1)", 2L, null),
            Triple("List(1, 2).getOrNothing(5)", Unit, null),
            Triple("List(1, 2).getOrNothing(-1)", Unit, null),
            // filter narrowing (David 30 Dec 2026): the elements that are not \$nothing
            Triple("List(1, \$nothing, 2).filter({ x -> x != \$nothing })", listOf(1L, 2L), null),
            Triple("Set(\$nothing).filter({ x -> x != \$nothing }).size", 0L, null),
            // C11: 'm[k]' fails for a missing key, 'm.getOrNothing(k)' gives \$nothing; keys are found by agl value equality (C10a)
            Triple("Map(Pair('a', 1))['a']", 1L, null),
            Triple("Map(Pair('a', 1))['b']", Unit, ExpressionsIssues.EXP_126_MAP_KEY_MISSING.code),
            Triple("{ x: Integer? := Map(Pair('a', 1))['b'] in 'caught' }", "caught", ExpressionsIssues.EXP_126_MAP_KEY_MISSING.code),
            Triple("Map(Pair('a', 1)).getOrNothing('a')", 1L, null),
            Triple("Map(Pair('a', 1)).getOrNothing('b')", Unit, null),
            Triple("Map(Pair(1, 'one')).getOrNothing(1.0)", "one", null),
            Triple("Map(Pair(1, 'one')).getOrNothing(1.5)", Unit, null),
            // C9a (David 28 Dec 2026): Integer (64-bit) overflow is an error, as Real overflow
            Triple("9223372036854775807 + 0", 9223372036854775807L, null),
            Triple("9223372036854775807 + 1", Unit, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("(0 - 9223372036854775807) - 2", Unit, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("4611686018427387904 * 2", Unit, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("4611686018427387904 * -2", Long.MIN_VALUE, null),
            Triple("-((0 - 9223372036854775807) - 1)", Unit, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("((0 - 9223372036854775807) - 1) / -1", Unit, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("((0 - 9223372036854775807) - 1) % -1", 0L, null),
            Triple("{ x: Integer? := 9223372036854775807 + 1 in 'caught' }", "caught", ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("List(9223372036854775807, 1).sum({ e -> e })", Unit, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("{ x: Integer? := List(9223372036854775807, 1).sum({ e -> e }) in 'caught' }", "caught", ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code),
            Triple("List('1.0E308'.toReal(), '1.0E308'.toReal()).sum({ e -> e })", Unit, ExpressionsIssues.EXP_124_REAL_NOT_FINITE.code),
            Triple("List(1, 2).first", 1L, null),
            Triple("List(1, 2).last", 2L, null),
            Triple("List(1).filter({ x -> x == 2 }).first", Unit, ExpressionsIssues.EXP_104_EMPTY_COLLECTION.code),
            Triple("List(1).filter({ x -> x == 2 }).last", Unit, ExpressionsIssues.EXP_104_EMPTY_COLLECTION.code),
            Triple("{ x: Integer? := List(1).filter({ x -> x == 2 }).last in 'caught' }", "caught", ExpressionsIssues.EXP_104_EMPTY_COLLECTION.code),
        )

        fun check(expression: String, expected: Any?, errorData: IssueCode?, actual: Pair<TypedObject, IssueHolder>) {
            val (value, issues) = actual
            assertEquals(expected, value.untyped, "for '$expression': $issues")
            when (errorData) {
                null -> assertTrue(issues.all.isEmpty(), "for '$expression': $issues")
                else -> {
                    assertEquals(1, issues.errors.size, "for '$expression': $issues")
                    assertEquals(errorData, issues.errors.first().code, "for '$expression': $issues")
                    assertTrue(issues.warnings.isEmpty(), "for '$expression': $issues")
                }
            }
        }
    }

    @Test
    fun cases() {
        cases.forEach { (expr, expected, data) -> check(expr, expected, data, eval(expr)) }
    }

    @Test
    fun cases_suspend() = runTest {
        cases.forEach { (expr, expected, data) -> check(expr, expected, data, evalSuspend(expr)) }
    }
}
