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
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * DP49.3 (David 29 Dec 2026): 'X != $nothing' and '$nothing != X' narrow X to its non-nullable type, where 'X is T' narrows
 * (the expression of a 'when' option whose condition it is, the right operand of 'and' after it), for the same X, and also for a
 * navigation with literal indexes. Nothing for 'or', '==', 'not', other options or the else option.
 */
class test_ExpressionTypeResolver_nothingTestNarrowing {

    private companion object {
        val CMP = PropertyCharacteristic.COMPOSITE
        val VAR = PropertyCharacteristic.READ_WRITE

        val tm = typesDomain("Test", true) {
            namespace("t") {
                data("Holder") {
                    propertyPrimitiveType("name", "String", false)
                    propertyPrimitiveType("n", "String", true)
                    propertyOf(setOf(CMP, VAR), "h", "Holder", true)
                    propertyOf(setOf(CMP, VAR), "hs", "List", false) { typeArgument("Holder", true) }
                }
            }
        }
        val holder = tm.findFirstDefinitionOrNull(SimpleName("Holder"))!!
        val STRING = StdLibDefault.String
        val STRING_N = StdLibDefault.String.nullable()

        fun test(expression: String, expected: TypeInstance) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val actual = ExpressionTypeResolver(tm, holder.namespace, issues, strict = true).typeOfExpressionStr(expression, holder)
            assertTrue(issues.errors.isEmpty(), "'$expression': $issues")
            assertEquals(expected, actual, expression)
        }
    }

    @Test
    fun without_narrowing_nullable() = test("when { name == 'a' -> n else -> 'x' }", STRING_N)

    @Test
    fun when_option_narrows_bare_name() = test("when { n != \$nothing -> n else -> 'x' }", STRING)

    @Test
    fun nothing_on_the_left() = test("when { \$nothing != n -> n else -> 'x' }", STRING)

    @Test
    fun when_option_narrows_navigation() = test("when { \$self.n != \$nothing -> \$self.n else -> 'x' }", STRING)

    @Test
    fun when_option_narrows_object_then_its_property_is_read() = test("when { h != \$nothing -> h.name else -> 'x' }", STRING)

    @Test
    fun when_option_narrows_indexed_navigation() = test("when { hs[0] != \$nothing -> hs[0].name else -> 'x' }", STRING)

    @Test
    fun and_in_when_condition_narrows_option() = test("when { name == 'a' and n != \$nothing -> n else -> 'x' }", STRING)

    @Test
    fun and_narrows_right_operand() = test("when { n != \$nothing and n == 'b' -> 'y' else -> 'x' }", STRING)

    @Test
    fun or_does_not_narrow() = test("when { n != \$nothing or name == 'a' -> n else -> 'x' }", STRING_N)

    @Test
    fun equals_nothing_does_not_narrow() = test("when { n == \$nothing -> n else -> 'x' }", STRING_N)

    @Test
    fun else_option_is_not_narrowed() = test("when { n != \$nothing -> 'x' else -> n }", STRING_N)

    @Test
    fun lambda_parameter_of_same_name_is_not_narrowed() =
        test("when { h != \$nothing -> hs.map({ h -> h }) else -> hs }", StdLibDefault.List.type(listOf(holder.type(emptyList(), true).asTypeArgument)))
}
