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
 * Expressions review (David 28 Dec 2026), static typing (strict):
 * A18a 'sum' nullable exactly when the lambda is; A20 method arguments and indexes checked; A21 'List(1, \$nothing) : List<Integer?>';
 * A22 'with(e1) e2' nullable when e1 is; A24 a condition typed Nothing is an ERROR; A25 'is' with an unknown type is an ERROR;
 * A31 '\$nothing.\$type : Type?'; C11 'm[k] : V', 'getOrNothing', List 'get' removed.
 */
class test_ExpressionTypeResolver_reviewFixes {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("Test") {
                propertyPrimitiveType("i", "Integer", false)
                propertyPrimitiveType("oi", "Integer", true)
                propertyPrimitiveType("s", "String", false)
                propertyListType("l", false) { ref("Integer") }
                property("st", StdLibDefault.Set.type(listOf(StdLibDefault.Integer.asTypeArgument)))
                property("m", StdLibDefault.Map.type(listOf(StdLibDefault.String.asTypeArgument, StdLibDefault.Integer.asTypeArgument)))
                propertyDataTypeOf("other", "Test", true)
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

    private fun error(expression: String, code: IssueCode) {
        val (_, issues) = resolve(expression)
        assertEquals(1, issues.errors.size, "$expression: $issues")
        assertEquals(code, issues.errors.first().code, "$expression: $issues")
    }

    // A18a
    @Test
    fun sum_lambda_nothing_is_nullable() = check("l.sum({ e -> \$nothing })", StdLibDefault.Integer.nullable())

    @Test
    fun sum_lambda_nullable() = check("l.sum({ e -> oi })", StdLibDefault.Integer.nullable())

    @Test
    fun sum_lambda_not_nullable() = check("l.sum({ e -> e })", StdLibDefault.Integer)

    // A20
    @Test
    fun method_argument_type__error() = error("l.contains('a')", ExpressionsIssues.EXP_026_VALUE_TYPE.code)

    @Test
    fun method_argument_type_ok() = check("l.contains(1)", StdLibDefault.Boolean)

    @Test
    fun list_index_not_integer__error() = error("l['a']", ExpressionsIssues.EXP_033_LIST_INDEX_TYPE.code)

    @Test
    fun set_index__error() = error("st[0]", ExpressionsIssues.EXP_034_NOT_INDEXABLE.code)

    @Test
    fun object_index__error() = error("other[0]", ExpressionsIssues.EXP_034_NOT_INDEXABLE.code)

    @Test
    fun list_index() = check("l[0]", StdLibDefault.Integer)

    // A21
    @Test
    fun list_with_nothing() = check("List(1, \$nothing)", StdLibDefault.List.type(listOf(StdLibDefault.Integer.nullable().asTypeArgument)))

    @Test
    fun set_with_nothing() = check("Set(1, \$nothing)", StdLibDefault.Set.type(listOf(StdLibDefault.Integer.nullable().asTypeArgument)))

    @Test
    fun list_of_nothing() = check("List(\$nothing)", StdLibDefault.List.type(listOf(StdLibDefault.NothingType.asTypeArgument)))

    // A22
    @Test
    fun with_nullable_context() = check("with(other) i", StdLibDefault.Integer.nullable())

    @Test
    fun with_context() = check("with(\$self) i", StdLibDefault.Integer)

    // A24
    @Test
    fun ternary_condition_nothing__error() = error("\$nothing ? 1 : 2", ExpressionsIssues.EXP_019_CONDITION_NULLABLE_BOOLEAN.code)

    @Test
    fun when_condition_nothing__error() = error("when { \$nothing -> 1 else -> 2 }", ExpressionsIssues.EXP_019_CONDITION_NULLABLE_BOOLEAN.code)

    @Test
    fun filter_condition_nothing__error() = error("l.filter({ e -> \$nothing })", ExpressionsIssues.EXP_019_CONDITION_NULLABLE_BOOLEAN.code)

    @Test
    fun condition_unknown_property_reported_once() = error("zork ? 1 : 2", ExpressionsIssues.EXP_001_NO_PROPERTY.code)

    // A25
    @Test
    fun is_unknown_type__error() = error("i is Zork", ExpressionsIssues.EXP_004_TYPE_NOT_FOUND.code)

    @Test
    fun is_known_type() = check("i is Integer", StdLibDefault.Boolean)

    // A31
    @Test
    fun type_of_nothing() = check("\$nothing.\$type", StdLibDefault.Type.type().nullable())

    @Test
    fun type_of_value() = check("i.\$type", StdLibDefault.Type.type())

    // C11
    @Test
    fun map_index_not_nullable() = check("m['a']", StdLibDefault.Integer)

    @Test
    fun map_getOrNothing() = check("m.getOrNothing('a')", StdLibDefault.Integer.nullable())

    @Test
    fun list_getOrNothing() = check("l.getOrNothing(0)", StdLibDefault.Integer.nullable())

    @Test
    fun list_get_removed__error() = error("l.get(0)", ExpressionsIssues.EXP_009_NO_METHOD.code)

    // filter narrowing (David 30 Dec 2026): 'c.filter({ x -> b })' is List<N> when b narrows x itself to N, else List<E>
    private val listOfInteger = StdLibDefault.List.type(listOf(StdLibDefault.Integer.asTypeArgument))
    private val listOfNullableInteger = StdLibDefault.List.type(listOf(StdLibDefault.Integer.nullable().asTypeArgument))

    @Test
    fun filter_not_nothing_narrows() = check("List(1, ${'$'}nothing).filter({ x -> x != ${'$'}nothing })", listOfInteger)

    @Test
    fun filter_nothing_on_left_narrows() = check("List(1, ${'$'}nothing).filter({ x -> ${'$'}nothing != x })", listOfInteger)

    @Test
    fun filter_implicit_parameter_narrows() = check("List(1, ${'$'}nothing).filter({ it != ${'$'}nothing })", listOfInteger)

    @Test
    fun filter_is_narrows() = check("List(1, 'a').filter({ x -> x is String })", StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)))

    @Test
    fun filter_and_narrows() = check("List(1, 'a', ${'$'}nothing).filter({ x -> x != ${'$'}nothing and x is Integer })", listOfInteger)

    @Test
    fun filter_on_set_gives_list() = check("Set(1, ${'$'}nothing).filter({ x -> x != ${'$'}nothing })", listOfInteger)

    @Test
    fun filter_other_condition_keeps_element_type() = check("List(1, ${'$'}nothing).filter({ x -> true })", listOfNullableInteger)

    @Test
    fun filter_or_does_not_narrow() = check("List(1, ${'$'}nothing).filter({ x -> x != ${'$'}nothing or true })", listOfNullableInteger)

    @Test
    fun filter_narrowing_of_rebound_x_does_not_count() =
        check("List(1, ${'$'}nothing).filter({ x -> List(x).filter({ x -> x != ${'$'}nothing }).size == 1 })", listOfNullableInteger)

    @Test
    fun filter_on_union_is_join_of_alternatives() {
        val (actual, issues) = resolve("(when { i == 1 -> List(1, ${'$'}nothing) else -> Set('a', ${'$'}nothing) }).filter({ x -> x != ${'$'}nothing })")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(setOf("List<std.Integer>", "List<std.String>"), actual.signature(null, 0).split("|").map { it.trim() }.toSet(), actual.signature(null, 0))
    }
}
