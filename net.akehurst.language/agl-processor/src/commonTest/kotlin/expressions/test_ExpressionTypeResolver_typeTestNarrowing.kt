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
 * IS1 (David 24 Dec 2026): 'X is T' narrows X (a root name or a navigation of properties) to T
 * in the expression of a 'when' option whose condition it is, and in the right operand of 'and' after it.
 * Nothing for 'or', 'not' or the else option. A type of X that already conforms to T is kept.
 */
class test_ExpressionTypeResolver_typeTestNarrowing {

    private companion object {
        val CMP = PropertyCharacteristic.COMPOSITE
        val VAR = PropertyCharacteristic.READ_WRITE

        val tm = typesDomain("Test", true) {
            namespace("t") {
                data("Relationship") {
                    propertyPrimitiveType("name", "String", false)
                }
                data("Subclassification") {
                    supertype("Relationship")
                    propertyPrimitiveType("superclassifier", "String", false)
                }
                data("Holder") {
                    propertyOf(setOf(CMP, VAR), "r", "Relationship", false)
                    propertyOf(setOf(CMP, VAR), "h", "Holder", true)
                    propertyOf(setOf(CMP, VAR), "rs", "List", false) { typeArgument("Relationship") }
                }
            }
        }
        val holder = tm.findFirstDefinitionOrNull(SimpleName("Holder"))!!
        val sub = tm.findFirstDefinitionOrNull(SimpleName("Subclassification"))!!

        fun test(expression: String, expected: TypeInstance?) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val actual = ExpressionTypeResolver(tm, holder.namespace, issues, strict = true).typeOfExpressionStr(expression, holder)
            if (null == expected) {
                assertTrue(issues.errors.isNotEmpty(), "expected an error for '$expression', type was $actual")
            } else {
                assertTrue(issues.errors.isEmpty(), "'$expression': $issues")
                assertEquals(expected, actual, expression)
            }
        }
    }

    @Test
    fun without_narrowing_is_an_error() = test("r.superclassifier", null)

    @Test
    fun when_option_narrows_root_name() =
        test("when { r is Subclassification -> r.superclassifier else -> 'x' }", StdLibDefault.String)

    @Test
    fun when_option_narrows_bare_root_name() =
        test("when { r is Subclassification -> r else -> \$nothing }", sub.type(emptyList(), true)) // Q4: the $nothing option makes it nullable

    @Test
    fun when_option_narrows_navigation() =
        test("when { h.r is Subclassification -> h.r.superclassifier else -> 'x' }", StdLibDefault.String)

    @Test
    fun when_option_narrows_self() =
        test("when { \$self.r is Subclassification -> \$self.r.superclassifier else -> 'x' }", StdLibDefault.String)

    @Test
    fun and_narrows_right_operand() =
        test("r is Subclassification and r.superclassifier == 'x'", StdLibDefault.Boolean)

    @Test
    fun and_in_when_condition_narrows_option() =
        test("when { r.name == 'a' and r is Subclassification -> r.superclassifier else -> 'x' }", StdLibDefault.String)

    @Test
    fun or_does_not_narrow() = test("r is Subclassification or r.superclassifier == 'x'", null)

    @Test
    fun else_option_is_not_narrowed() =
        test("when { r is Subclassification -> 'x' else -> r.superclassifier }", null)

    @Test
    fun other_option_is_not_narrowed() =
        test("when { r is Subclassification -> 'x' r.name == 'a' -> r.superclassifier else -> 'y' }", null)

    @Test
    fun narrowing_does_not_reach_lambda_parameter_of_same_name() =
        test("when { r is Subclassification -> rs.map({ r -> r.superclassifier }) else -> rs }", null)

    @Test
    fun lambda_parameter_narrowed_inside_lambda() =
        test("rs.map({ r -> when { r is Subclassification -> r.superclassifier else -> r.name } })", StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)))

    @Test
    fun more_specific_type_is_kept() =
        test("when { r is Subclassification -> when { r is Relationship -> r.superclassifier else -> 'y' } else -> 'x' }", StdLibDefault.String)
}
