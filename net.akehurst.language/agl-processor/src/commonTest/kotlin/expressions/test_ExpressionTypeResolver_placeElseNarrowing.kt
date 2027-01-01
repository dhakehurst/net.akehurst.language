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

import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * DP49 (Part IV, rule for an '||' rule): the 'else' of a 'when' whose options' conditions are exactly '$ambiguity[k] != $nothing'
 * for all places k but one narrows that last place to non-nullable. Nothing for an 'and', another condition, or two places left.
 */
class test_ExpressionTypeResolver_placeElseNarrowing {

    private companion object {
        val tm = typesDomain("Test", true) {
            namespace("t") {
                data("Holder") {
                    propertyPrimitiveType("name", "String", false)
                }
            }
        }
        val holder = tm.findFirstDefinitionOrNull(SimpleName("Holder"))!!
        val STRING = StdLibDefault.String
        val STRING_N = StdLibDefault.String.nullable()
        const val A = "\$ambiguity"
        const val N = "\$nothing"

        fun test(places: Int, expression: String, expected: TypeInstance) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val resolver = ExpressionTypeResolver(tm, holder.namespace, issues, strict = true)
            resolver.indexedRootTypes = mapOf(A to { k: Int -> if (k in 0 until places) STRING_N else null })
            val actual = resolver.typeOfExpressionStr(expression, holder)
            assertTrue(issues.errors.isEmpty(), "'$expression': $issues")
            assertEquals(expected, actual, expression)
        }
    }

    @Test
    fun place_without_test_is_nullable() = test(2, "$A[1]", STRING_N)

    @Test
    fun else_after_all_but_one_narrows_last() = test(2, "when { $A[0] != $N -> 'x' else -> $A[1] }", STRING)

    @Test
    fun nothing_on_the_left() = test(2, "when { $N != $A[0] -> 'x' else -> $A[1] }", STRING)

    @Test
    fun three_places() = test(3, "when { $A[0] != $N -> 'x' $A[2] != $N -> 'y' else -> $A[1] }", STRING)

    @Test
    fun two_places_left_no_narrowing() = test(3, "when { $A[0] != $N -> 'x' else -> $A[1] }", STRING_N)

    @Test
    fun and_no_narrowing() = test(2, "when { $A[0] != $N and name == 'a' -> 'x' else -> $A[1] }", STRING_N)

    @Test
    fun other_condition_no_narrowing() = test(2, "when { $A[0] != $N -> 'x' name == 'a' -> 'y' else -> $A[1] }", STRING_N)

    @Test
    fun all_places_tested_no_narrowing_of_tested() = test(2, "when { $A[0] != $N -> 'x' $A[1] != $N -> 'y' else -> $A[0] }", STRING_N)
}
