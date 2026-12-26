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
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Q4 (David 25 Dec 2026): a non-nullable property never holds $nothing, so a Kotlin accessor that gives null for one
 * is an ERROR that fails the evaluation (as a failed 'as'); for a nullable property it is $nothing with no issue.
 */
class test_ExpressionsInterpreter_nonNullablePropertyNoValue {

    private companion object {
        class Holder(val name: String?, val other: String?)

        val domain = typesDomain("test", true) {
            namespace("ns") {
                data("Holder", Holder::class) {
                    // 'name' is declared not nullable, but the Kotlin property may be null
                    propertyOfWithBinding<Holder, String?>(setOf(VAL, STR), "name", "String", false, accessor = Holder::name)
                    propertyOfWithBinding<Holder, String?>(setOf(VAL, STR), "other", "String", true, accessor = Holder::other)
                }
            }
        }

        fun eval(holder: Holder, expression: String): Pair<Any?, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = ObjectGraphAccessorMutatorByReflection(domain, issues, LocationMapDefault())
            val self = og.typedAs(holder, domain.findTypeByQualifiedNameOrNull("ns.Holder".asQualifiedName)!!.type())
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.ofSelf(self), expression)
            return Pair(og.untyped(res), issues)
        }
    }

    @Test
    fun non_nullable_property__null__error() {
        val (v, issues) = eval(Holder(null, null), "name")
        assertEquals(Unit, v)
        assertEquals(1, issues.errors.size, issues.toString())
        assertEquals(ExpressionsIssues.EXP_106_NO_VALUE.code, issues.errors.first().code, issues.toString())
        assertTrue(issues.errors.first().message.startsWith("Property 'name' of 'ns.Holder' has no value, and its type 'std.String' is not nullable"), issues.toString())
    }

    @Test
    fun non_nullable_property__null__caught_by_nullable_block_variable() {
        val (v, issues) = eval(Holder(null, null), "{ n: String? := name in 'caught' }")
        assertEquals("caught", v)
        assertEquals(1, issues.errors.size, issues.toString())
    }

    @Test
    fun nullable_property__null__nothing_no_issue() {
        val (v, issues) = eval(Holder(null, null), "other")
        assertEquals(Unit, v)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    @Test
    fun non_nullable_property__set__value() {
        val (v, issues) = eval(Holder("n", null), "name")
        assertEquals("n", v)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }
}
