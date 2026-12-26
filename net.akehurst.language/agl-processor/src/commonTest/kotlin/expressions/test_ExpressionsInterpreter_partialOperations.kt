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
 * Q6 (David 25 Dec 2026): a partial operation used outside its domain (Integer x / 0 and x % 0, an index out of range,
 * 'first'/'last' of an empty List or OrderedSet) is an ERROR that fails the evaluation up to the nearest catch point, as a failed 'as' (Q4).
 * The types of these operations stay as written (not nullable).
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
        val cases = listOf<Triple<String, Any?, String?>>(
            Triple("7 / 2", 3L, null),
            Triple("7 / 0", Unit, ExpressionsInterpreterOverTypedObjectCombined.DIVISION_BY_ZERO),
            Triple("7 % 0", Unit, ExpressionsInterpreterOverTypedObjectCombined.DIVISION_BY_ZERO),
            Triple("(7 / 0) + 1", Unit, ExpressionsInterpreterOverTypedObjectCombined.DIVISION_BY_ZERO),
            Triple("{ x: Integer? := 7 / 0 in 'caught' }", "caught", ExpressionsInterpreterOverTypedObjectCombined.DIVISION_BY_ZERO),
            Triple("{ x := 7 / 0 in 'not caught' }", Unit, ExpressionsInterpreterOverTypedObjectCombined.DIVISION_BY_ZERO),
            Triple("List(1, 2)[1]", 2L, null),
            Triple("List(1, 2)[2]", Unit, ExpressionsInterpreterOverTypedObjectCombined.INDEX_OUT_OF_RANGE),
            Triple("List(1, 2)[-1]", Unit, ExpressionsInterpreterOverTypedObjectCombined.INDEX_OUT_OF_RANGE),
            Triple("List(1, 2).get(1)", 2L, null),
            Triple("List(1, 2).get(5)", Unit, ExpressionsInterpreterOverTypedObjectCombined.INDEX_OUT_OF_RANGE),
            Triple("List(1, 2).first", 1L, null),
            Triple("List(1, 2).last", 2L, null),
            Triple("List(1).filter({ x -> x == 2 }).first", Unit, ExpressionsInterpreterOverTypedObjectCombined.EMPTY_COLLECTION),
            Triple("List(1).filter({ x -> x == 2 }).last", Unit, ExpressionsInterpreterOverTypedObjectCombined.EMPTY_COLLECTION),
            Triple("{ x: Integer? := List(1).filter({ x -> x == 2 }).last in 'caught' }", "caught", ExpressionsInterpreterOverTypedObjectCombined.EMPTY_COLLECTION),
        )

        fun check(expression: String, expected: Any?, errorData: String?, actual: Pair<TypedObject, IssueHolder>) {
            val (value, issues) = actual
            assertEquals(expected, value.untyped, "for '$expression': $issues")
            when (errorData) {
                null -> assertTrue(issues.all.isEmpty(), "for '$expression': $issues")
                else -> {
                    assertEquals(1, issues.errors.size, "for '$expression': $issues")
                    assertEquals(errorData, issues.errors.first().data, "for '$expression': $issues")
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
