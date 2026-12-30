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
package net.akehurst.language.expressions.processor.keptvalues

import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** a derived property whose value changes from one read to the next: the first read gives [first], every later one [later] */
class Clock(val first: Any?, val later: Any?) {
    var reads = 0
    val s: Any? get() = if (0 == reads++) first else later
}

/**
 * Kept values (Part II, round-4 recheck K4, M5, N6; DP49.3, David 29 Dec 2026): a condition that narrows a navigation
 * ('X is T', 'X != $nothing') keeps the value it tested, and in the scope it narrows (the option, the right operand of 'and',
 * lambdas made there) X reads that value instead of being evaluated again. An entry ends where its root name is bound again.
 */
class test_Interpreter_keptValues {

    private companion object {
        val types: TypesDomain = typesDomain("Test", true) {
            namespace("test") {
                data("Clock", Clock::class) {
                    propertyOfWithBinding<Clock, Any?>(setOf(VAL, DER), "s", "Any", true, accessor = { c -> c.s })
                }
            }
        }
        val clockType = types.findTypeByQualifiedNameOrNull(QualifiedName("test.Clock"))!!.type()

        fun evaluate(clock: Clock, expression: String): Any? {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(types))
            val o = og.toTypedObject(clock, clockType)
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.of(mapOf("o" to o)), expression)
            assertTrue(issues.errors.isEmpty(), issues.toString())
            return og.untyped(res)
        }
    }

    @Test
    fun is_test__option_reads_the_tested_value() {
        val c = Clock("a", 1)
        assertEquals("a", evaluate(c, "when { o.s is String -> o.s else -> 'not a String' }"))
        assertEquals(1, c.reads)
    }

    @Test
    fun nothing_test__option_reads_the_tested_value() {
        val c = Clock("a", null)
        assertEquals("a", evaluate(c, "when { o.s != \$nothing -> o.s else -> 'none' }"))
        assertEquals(1, c.reads)
    }

    @Test
    fun nothing_on_the_left() {
        val c = Clock("a", null)
        assertEquals("a", evaluate(c, "when { \$nothing != o.s -> o.s else -> 'none' }"))
    }

    @Test
    fun and__right_operand_reads_the_tested_value() {
        val c = Clock("a", 1)
        assertEquals(true, evaluate(c, "o.s is String and o.s == 'a'"))
        assertEquals(1, c.reads)
    }

    @Test
    fun and_in_condition__option_reads_values_of_both_operands() {
        val c = Clock("a", 1)
        assertEquals("a!", evaluate(c, "when { true and o.s is String -> o.s + '!' else -> 'no' }"))
        assertEquals(1, c.reads)
    }

    @Test
    fun false_test_keeps_nothing() {
        val c = Clock(1, "b")
        assertEquals("b", evaluate(c, "when { o.s is String -> 'first was a String' else -> o.s }"))
        assertEquals(2, c.reads)
    }

    @Test
    fun lambda_made_in_the_option_reads_the_tested_value() {
        val c = Clock("a", 1)
        assertEquals(listOf("a", "a"), evaluate(c, "when { o.s is String -> List(1, 2).map({ x -> o.s }) else -> List() }"))
        assertEquals(1, c.reads)
    }

    @Test
    fun root_bound_again_reads_anew() {
        val c = Clock("a", 1)
        assertEquals(1, evaluate(c, "when { o.s is String -> { o := o in o.s } else -> 0 }").toString().toInt())
        assertEquals(2, c.reads)
    }
}
