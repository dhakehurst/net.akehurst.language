/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.expressions.processor

import kotlinx.coroutines.test.runTest
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP56: at run time a Map, Pair, ListSeparated or collection may not say what its type arguments are (e.g. Map<Any, Any>),
 * 'e as T' and 'e is T' then look into the value: keys/values, first/second, items/separators/elements, elements.
 */
class test_ExpressionsInterpreter_castTypeArguments {

    companion object {
        data class Item(val name: String)
        data class Holder(val m: Any, val p: Any, val lp: Any, val ls: Any, val l: Any)

        val i1 = Item("i1")
        val i2 = Item("i2")
        val holder = Holder(
            m = linkedMapOf("a" to i1, "b" to i2),
            p = Pair("a", i1),
            lp = listOf(Pair("a", i1), Pair("b", i2)),
            ls = listOf<Any>(i1, ",", i2).toSeparatedList<Any, Item, String>(),
            l = listOf(i1, i2)
        )

        val domain = typesDomain("test", true) {
            namespace("ns") {
                data("Item", Item::class) {
                    propertyOfWithBinding<Item, String>(setOf(VAL, STR), "name", "String", false, accessor = Item::name)
                }
                data("Holder", Holder::class) {
                    propertyOfWithBinding<Holder, Any>(setOf(VAL, CMP, STR), "m", "Any", false, accessor = Holder::m)
                    propertyOfWithBinding<Holder, Any>(setOf(VAL, CMP, STR), "p", "Any", false, accessor = Holder::p)
                    propertyOfWithBinding<Holder, Any>(setOf(VAL, CMP, STR), "lp", "Any", false, accessor = Holder::lp)
                    propertyOfWithBinding<Holder, Any>(setOf(VAL, CMP, STR), "ls", "Any", false, accessor = Holder::ls)
                    propertyOfWithBinding<Holder, Any>(setOf(VAL, CMP, STR), "l", "Any", false, accessor = Holder::l)
                }
            }
        }

        fun accessor(issues: IssueHolder): ObjectGraphAccessorMutator = ObjectGraphAccessorMutatorByReflection(domain, issues, LocationMapDefault())
        fun selfOf(og: ObjectGraphAccessorMutator): TypedObject = og.typedAs(holder, domain.findTypeByQualifiedNameOrNull("ns.Holder".asQualifiedName)!!.type())

        /** the value of [expression] and the error messages (Q4: a failed 'as' is an ERROR) */
        fun eval(expression: String): Pair<Any?, List<String>> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = accessor(issues)
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.ofSelf(selfOf(og)), expression)
            assertTrue(issues.warnings.isEmpty(), "for '$expression': $issues")
            return Pair(og.untyped(res).let { if (Unit == it) null else it }, issues.errors.map { it.message })
        }

        suspend fun evalSuspend(expression: String): Pair<Any?, List<String>> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = accessor(issues)
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStrSuspend(EvaluationContext.ofSelf(selfOf(og)), expression)
            assertTrue(issues.warnings.isEmpty(), "for '$expression': $issues")
            return Pair(og.untyped(res).let { if (Unit == it) null else it }, issues.errors.map { it.message })
        }

        // expression to the expected value (null = $nothing) and whether an error (a failed 'as', Q4) is expected
        val cases = listOf<Triple<String, Any?, Boolean>>(
            Triple("m as Map<String, Item>", holder.m, false),
            Triple("m as Map<String, String>", null, true),
            Triple("m as Map<Integer, Item>", null, true),
            Triple("(m as Map<String, Item>).values.map({ i -> i.name })", listOf("i1", "i2"), false),
            Triple("(p as Pair<String, Item>).first", "a", false),
            Triple("p as Pair<String, String>", null, true),
            Triple("(p as Pair<String, Item>).second.name", "i1", false),
            Triple("(lp as List<Pair<String, Item>>).map({ x -> x.second.name })", listOf("i1", "i2"), false),
            Triple("lp as List<Pair<String, String>>", null, true),
            Triple("ls as ListSeparated<Any, Item, String>", holder.ls, false),
            Triple("ls as ListSeparated<Any, String, String>", null, true),
            Triple("ls as ListSeparated<Any, Item, Item>", null, true),
            Triple("(ls as ListSeparated<Any, Item, String>).items.map({ i -> i.name })", listOf("i1", "i2"), false),
            Triple("l as List<Item>", holder.l, false),
            Triple("m as? Map<String, String>", null, false),
            // 'is' uses the same check as 'as'
            Triple("m is Map<String, Item>", true, false),
            Triple("m is Map<String, String>", false, false),
            Triple("p is Pair<String, Item>", true, false),
            Triple("p is Pair<Item, Item>", false, false),
            Triple("lp is List<Pair<String, Item>>", true, false),
            Triple("ls is ListSeparated<Any, Item, String>", true, false),
            Triple("l is List<Item>", true, false),
            Triple("l is List<String>", false, false),
            Triple("l is Map<String, Item>", false, false),
        )

        fun check(expression: String, expected: Any?, error: Boolean, actual: Pair<Any?, List<String>>) {
            assertEquals(expected, actual.first, "for '$expression'")
            assertEquals(error, actual.second.isNotEmpty(), "for '$expression': ${actual.second}")
        }
    }

    @Test
    fun cases() {
        cases.forEach { (expr, expected, error) -> check(expr, expected, error, eval(expr)) }
    }

    @Test
    fun cases_suspend() = runTest {
        cases.forEach { (expr, expected, error) -> check(expr, expected, error, evalSuspend(expr)) }
    }

    @Test
    fun error_names_the_types() {
        val (_, w) = eval("m as Map<String, String>")
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].startsWith("Cannot cast a value of type 'std.Map<") && w[0].contains("to 'std.Map<std.String, std.String>'"), w[0])
    }

}
