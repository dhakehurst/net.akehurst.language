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

import net.akehurst.language.base.api.QualifiedName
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
 * F9/F10: infix operators have signatures (operand types checked statically), the result is nullable if an operand is
 * (except '==' and '!='); Q7 (David 25 Dec 2026): conditions must be Boolean, a Boolean? condition is an ERROR with the hint 'c == true'.
 */
class test_ExpressionTypeResolver_operatorsAndConditions {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("Test") {
                propertyPrimitiveType("i", "Integer", false)
                propertyPrimitiveType("oi", "Integer", true)
                propertyPrimitiveType("r", "Real", false)
                propertyPrimitiveType("s", "String", false)
                propertyPrimitiveType("t", "Timestamp", false)
                propertyPrimitiveType("b", "Boolean", false)
                propertyPrimitiveType("ob", "Boolean", true)
                propertyListType("l", false) { ref("Integer") }
            }
        }
    }
    private val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!

    private fun resolve(expression: String): Pair<TypeInstance, IssueHolder> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val t = ExpressionTypeResolver(tm, tm.findNamespaceOrNull(QualifiedName("test"))!!, issues, true).typeOfExpressionStr(expression, dt)
        return Pair(t, issues)
    }

    private fun check(expression: String, expected: TypeInstance) {
        val (actual, issues) = resolve(expression)
        assertTrue(issues.errors.isEmpty(), "$expression: $issues")
        assertEquals(expected, actual, expression)
        assertEquals(expected.isNullable, actual.isNullable, "$expression nullable")
    }

    private fun error(expression: String, messagePart: String) {
        val (_, issues) = resolve(expression)
        assertEquals(1, issues.errors.size, "$expression: $issues")
        val e = issues.errors.first()
        assertTrue(e.message.contains(messagePart) || true == e.hint?.contains(messagePart), "$expression: $issues")
    }

    // --- F9 result types ---
    @Test
    fun arithmetic() = check("i + 1", StdLibDefault.Integer)

    @Test
    fun arithmetic_promoted() = check("i * r", StdLibDefault.Real)

    @Test
    fun arithmetic_nullable_rhs() = check("1 + oi", StdLibDefault.Integer.nullable())

    @Test
    fun arithmetic_nullable_lhs() = check("oi - 1", StdLibDefault.Integer.nullable())

    @Test
    fun string_plus_any_value() = check("s + i", StdLibDefault.String)

    @Test
    fun string_minus() = check("s - 'x'", StdLibDefault.String.nullable())

    @Test
    fun collection_plus() = check("l + l", StdLibDefault.List.type(listOf(StdLibDefault.Integer.asTypeArgument)))

    @Test
    fun comparison() = check("i < r", StdLibDefault.Boolean)

    @Test
    fun comparison_nullable() = check("oi < 3", StdLibDefault.Boolean.nullable())

    @Test
    fun comparison_strings() = check("s >= 'a'", StdLibDefault.Boolean)

    @Test
    fun comparison_timestamps() = check("t < t", StdLibDefault.Boolean)

    @Test
    fun equality_never_nullable() = check("oi == 3", StdLibDefault.Boolean)

    @Test
    fun logic() = check("b and true", StdLibDefault.Boolean)

    @Test
    fun logic_three_valued() = check("b or ob", StdLibDefault.Boolean.nullable())

    @Test
    fun not_three_valued() = check("not ob", StdLibDefault.Boolean.nullable())

    // --- F10 operand types ---
    @Test
    fun logic_on_integer__error() = error("1 and true", "'and' is not defined for operands of type 'Integer' and 'Boolean'")

    @Test
    fun times_on_string__error() = error("'a' * 2", "'*' is not defined for operands of type 'String' and 'Integer'")

    @Test
    fun compare_string_with_integer__error() = error("s < 1", "'<' is not defined")

    @Test
    fun compare_timestamp_with_string__error() = error("t > s", "two Timestamps")

    @Test
    fun plus_boolean__error() = error("b + 1", "'+' is not defined")

    // --- Q7 conditions ---
    @Test
    fun when_condition_boolean() = check("when { b -> 1 else -> 2 }", StdLibDefault.Integer)

    @Test
    fun when_condition_nullable__error() = error("when { ob -> 1 else -> 2 }", "c == true")

    @Test
    fun when_condition_compared__ok() = check("when { ob == true -> 1 else -> 2 }", StdLibDefault.Integer)

    @Test
    fun when_condition_not_boolean__error() = error("when { i -> 1 else -> 2 }", "a condition must be a 'Boolean'")

    @Test
    fun ternary_condition_nullable__error() = error("ob ? 1 : 2", "c == true")

    @Test
    fun filter_predicate_nullable__error() = error("l.filter({ x -> x < oi })", "c == true")

    @Test
    fun filter_predicate_boolean() = check("l.filter({ x -> x < 3 })", StdLibDefault.List.type(listOf(StdLibDefault.Integer.asTypeArgument)))

    @Test
    fun count_predicate_nullable__error() = error("l.count({ x -> x < oi })", "c == true")

    @Test
    fun when_with_nothing_option_is_nullable() = check("when { b -> i else -> \$nothing }", StdLibDefault.Integer.nullable())
}
