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
import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP72: 'foldRight(initial, { e, acc -> body })' has the type R, the least type with R = join(initial, body with acc: R),
 * the join being the normalised union (union types design, David 26 Dec 2026)
 */
class test_ExpressionTypeResolver_foldRight {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("C") {}
            data("A") { supertype("C") }
            data("B") { supertype("C") }
            data("Test") {
                propertyListType("names", false) { ref("String") }
                propertyListType("as", false) { ref("A") }
                propertyPrimitiveType("b", "B", false)
                propertyPrimitiveType("count", "Integer", false)
            }
        }
    }
    private val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!
    private fun t(n: String) = tm.findFirstDefinitionOrNull(SimpleName(n))!!.type()
    private fun list(e: TypeInstance) = StdLibDefault.List.type(listOf(e.asTypeArgument))
    private fun union(vararg n: String) = UnionTypes.unionOf(tm.findNamespaceOrNull(QualifiedName("test"))!!, n.map { t(it) })

    private fun check(expression: String, expected: TypeInstance) {
        for (strict in listOf(true, false)) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val actual = ExpressionTypeResolver(tm, StdLibDefault, issues, strict).typeOfExpressionStr(expression, dt)
            assertEquals(expected, actual, "$expression (strict=$strict)")
            assertTrue(issues.errors.isEmpty(), "$expression (strict=$strict): $issues")
        }
    }

    @Test
    fun result_is_type_of_initial_when_body_conforms() = check("names.foldRight(count, { x, acc -> acc + 1 })", StdLibDefault.Integer)

    @Test
    fun acc_is_typed_with_the_result_type() = check("names.foldRight('', { x, acc -> acc.uppercase })", StdLibDefault.String)

    @Test
    fun result_is_join_of_initial_and_body() = check("as.foldRight(b, { x, acc -> x })", union("A", "B"))

    @Test
    fun list_accumulator_from_typed_list() = check("as.foldRight(List(b), { x, acc -> acc + List(x) })", list(union("A", "B")))

    @Test
    fun list_accumulator_from_empty_list() {
        // 'List()' is List<Bottom> (C7e), so the accumulator is the join of List<Bottom> and List<A>: List<A>
        check("as.foldRight(List(), { x, acc -> acc + List(x) })", list(t("A")))
    }

    @Test
    fun nested_foldRight_on_result() =
        check("as.foldRight(List(b), { x, acc -> acc + List(x) }).foldRight(b, { x, acc -> x })", union("A", "B"))

    @Test
    fun issues_of_the_last_pass_only() {
        // with acc: Integer the body has no issue; an unknown method on acc is reported once
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        ExpressionTypeResolver(tm, StdLibDefault, issues, true).typeOfExpressionStr("names.foldRight(count, { x, acc -> acc.unknown() })", dt)
        assertEquals(1, issues.errors.size, issues.toString())
    }
}
