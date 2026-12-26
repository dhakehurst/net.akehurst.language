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
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * std Collection aggregates: groupBy, count, sum, average, min, max, sortedBy, sortedByDescending.
 * Values (interpreter, sync and suspend, objects by reflection) and static types (strict type resolver).
 */
class test_ExpressionsInterpreter_aggregates {

    companion object {
        data class Item(val name: String, val category: String, val amount: Long, val price: Double, val opt: Long?, val date: Instant, val flag: Boolean)
        data class Owner(val items: List<Item>, val empty: List<Item>, val reals: List<Double>, val ints: List<Long>)

        val domain = typesDomain("test", true) {
            namespace("ns") {
                data("Item", Item::class) {
                    propertyOfWithBinding<Item, String>(setOf(VAL, STR), "name", "String", false, accessor = Item::name)
                    propertyOfWithBinding<Item, String>(setOf(VAL, STR), "category", "String", false, accessor = Item::category)
                    propertyOfWithBinding<Item, Long>(setOf(VAL, STR), "amount", "Integer", false, accessor = Item::amount)
                    propertyOfWithBinding<Item, Double>(setOf(VAL, STR), "price", "Real", false, accessor = Item::price)
                    propertyOfWithBinding<Item, Long?>(setOf(VAL, STR), "opt", "Integer", true, accessor = Item::opt)
                    propertyOfWithBinding<Item, Instant>(setOf(VAL, STR), "date", "Timestamp", false, accessor = Item::date)
                    propertyOfWithBinding<Item, Boolean>(setOf(VAL, STR), "flag", "Boolean", false, accessor = Item::flag)
                }
                data("Owner", Owner::class) {
                    propertyOfWithBinding<Owner, List<Item>>(setOf(VAL, CMP, STR), "items", "List", false, accessor = Owner::items) { typeArgument("Item") }
                    propertyOfWithBinding<Owner, List<Item>>(setOf(VAL, CMP, STR), "empty", "List", false, accessor = Owner::empty) { typeArgument("Item") }
                    propertyOfWithBinding<Owner, List<Double>>(setOf(VAL, CMP, STR), "reals", "List", false, accessor = Owner::reals) { typeArgument("Real") }
                    propertyOfWithBinding<Owner, List<Long>>(setOf(VAL, CMP, STR), "ints", "List", false, accessor = Owner::ints) { typeArgument("Integer") }
                }
            }
        }

        val d1 = Instant.parse("2026-01-01T00:00:00Z")
        val d2 = Instant.parse("2026-06-01T00:00:00Z")
        val d3 = Instant.parse("2025-06-01T00:00:00Z")
        val a1 = Item("a1", "A", 3, 1.5, null, d1, true)
        val b1 = Item("b1", "B", 5, 2.0, 7, d2, false)
        val a2 = Item("a2", "A", 4, 0.5, 2, d3, false)
        val c1 = Item("c1", "C", 1, 4.0, null, d1, true)
        val owner = Owner(listOf(a1, b1, a2, c1), emptyList(), listOf(1.5, 2.5), listOf(3, 1, 2))

        fun accessor(issues: IssueHolder): ObjectGraphAccessorMutator = ObjectGraphAccessorMutatorByReflection(domain, issues, LocationMapDefault())
        val ownerType get() = domain.findTypeByQualifiedNameOrNull("ns.Owner".asQualifiedName)!!

        fun selfOf(og: ObjectGraphAccessorMutator): TypedObject = og.typedAs(owner, ownerType.type())

        fun check(og: ObjectGraphAccessorMutator, expression: String, expected: Any?, actual: TypedObject, issues: IssueHolder) {
            assertTrue(issues.all.isEmpty(), "for '$expression': $issues")
            val value = og.untyped(actual).let { if (Unit == it) null else it }
            assertEquals(expected, value, "for '$expression'")
        }

        fun test(expression: String, expected: Any?) {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = accessor(issues)
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
            check(og, expression, expected, interpreter.evaluateStr(EvaluationContext.ofSelf(selfOf(og)), expression), issues)
        }

        suspend fun testSuspend(expression: String, expected: Any?) {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = accessor(issues)
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
            check(og, expression, expected, interpreter.evaluateStrSuspend(EvaluationContext.ofSelf(selfOf(og)), expression), issues)
        }

        val cases = listOf<Pair<String, Any?>>(
            // groupBy: first-seen key order, elements in order
            "items.groupBy({ e -> e.category })" to linkedMapOf("A" to listOf(a1, a2), "B" to listOf(b1), "C" to listOf(c1)),
            "items.groupBy({ e -> e.category }).keys" to setOf("A", "B", "C"),
            "items.groupBy({ e -> e.category }).keys.toList()" to listOf("A", "B", "C"),
            "items.groupBy({ e -> e.flag })" to linkedMapOf(true to listOf(a1, c1), false to listOf(b1, a2)),
            "items.groupBy({ e -> e.opt })" to linkedMapOf(null to listOf(a1, c1), 7L to listOf(b1), 2L to listOf(a2)).mapKeys { it.key ?: Unit },
            "items.groupBy({ e -> e.category }).values.map({ l -> l.size })" to listOf(2L, 1L, 1L),
            "empty.groupBy({ e -> e.category })" to emptyMap<Any, Any>(),
            // a Map is a Collection of Pairs (AG1, David 2026-12-09)
            "items.groupBy({ e -> e.category }).map({ p -> p.first })" to listOf("A", "B", "C"),
            "items.groupBy({ e -> e.category }).map({ p -> p.second.size })" to listOf(2L, 1L, 1L),
            "items.groupBy({ e -> e.category }).map({ p -> p.second.sum({ e -> e.amount }) })" to listOf(7L, 5L, 1L),
            // count
            "items.count()" to 4L,
            "items.count({ e -> e.flag })" to 2L,
            "items.count({ e -> e.amount > 3 })" to 2L,
            "items.count({ e -> e.opt == 7 })" to 1L,
            "empty.count()" to 0L,
            "empty.count({ e -> e.flag })" to 0L,
            // sum: Integer, Real, mixed, $nothing values, empty
            "items.sum({ e -> e.amount })" to 13L,
            "items.sum({ e -> e.price })" to 8.0,
            "items.sum({ e -> e.opt })" to null, // AG2 (b): a \$nothing value makes the result \$nothing
            "items.sum({ e -> when { e.flag -> e.amount else -> e.price } })" to 6.5,
            "ints.sum({ e -> e })" to 6L,
            "reals.sum({ e -> e })" to 4.0,
            "empty.sum({ e -> e.amount })" to 0L,
            "items.filter({ e -> e.opt != \$nothing }).sum({ e -> e.opt })" to 9L,
            // average
            "items.average({ e -> e.amount })" to 3.25,
            "items.average({ e -> e.price })" to 2.0,
            "items.average({ e -> e.opt })" to null,
            "items.filter({ e -> e.opt != \$nothing }).average({ e -> e.opt })" to 4.5,
            "empty.average({ e -> e.amount })" to null,
            // min / max: numbers, Strings, Timestamps, $nothing values, empty
            "items.min({ e -> e.amount })" to 1L,
            "items.max({ e -> e.amount })" to 5L,
            "items.min({ e -> e.price })" to 0.5,
            "items.max({ e -> e.price })" to 4.0,
            "items.min({ e -> e.opt })" to null,
            "items.filter({ e -> e.opt != \$nothing }).min({ e -> e.opt })" to 2L,
            "items.filter({ e -> e.opt != \$nothing }).max({ e -> e.opt })" to 7L,
            "items.max({ e -> e.name })" to "c1",
            "items.min({ e -> e.category })" to "A",
            "items.min({ e -> e.date })" to d3,
            "items.max({ e -> e.date })" to d2,
            // Timestamp comparisons: earlier is less
            "items.filter({ e -> e.date >= items.first.date }).map({ e -> e.name })" to listOf("a1", "b1", "c1"),
            "items.filter({ e -> e.date < items.first.date }).map({ e -> e.name })" to listOf("a2"),
            "items.count({ e -> e.date > e.date })" to 0L,
            "items.count({ e -> e.date <= e.date })" to 4L,
            "items.max({ e -> when { e.flag -> e.amount else -> e.price } })" to 3L,
            "empty.min({ e -> e.amount })" to null,
            "empty.max({ e -> e.name })" to null,
            // sortedBy / sortedByDescending: stable, $nothing first / last
            "items.sortedBy({ e -> e.amount })" to listOf(c1, a1, a2, b1),
            "items.sortedByDescending({ e -> e.amount })" to listOf(b1, a2, a1, c1),
            "items.sortedBy({ e -> e.category })" to listOf(a1, a2, b1, c1),
            "items.sortedByDescending({ e -> e.category })" to listOf(c1, b1, a1, a2),
            "items.sortedBy({ e -> e.date })" to listOf(a2, a1, c1, b1),
            "items.sortedBy({ e -> e.opt })" to listOf(a1, c1, a2, b1),
            "items.sortedByDescending({ e -> e.opt })" to listOf(b1, a2, a1, c1),
            "items.sortedBy({ e -> e.price }).map({ e -> e.name })" to listOf("a2", "a1", "b1", "c1"),
            "empty.sortedBy({ e -> e.amount })" to emptyList<Any>(),
        )
    }

    @Test
    fun sync() {
        val failed = cases.mapNotNull { (expr, expected) -> runCatching { test(expr, expected) }.exceptionOrNull()?.let { "$expr: $it" } }
        assertTrue(failed.isEmpty(), failed.joinToString("\n"))
    }

    @Test
    fun suspend() = runTest {
        val failed = cases.mapNotNull { (expr, expected) ->
            try {
                testSuspend(expr, expected); null
            } catch (t: Throwable) {
                "$expr: $t"
            }
        }
        assertTrue(failed.isEmpty(), failed.joinToString("\n"))
    }

    // --- static types (strict) ---

    private fun typeOf(expression: String): Pair<TypeInstance, List<String>> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = domain.findNamespaceOrNull(QualifiedName("ns"))!!
        val t = ExpressionTypeResolver(domain, ns, issues, strict = true).typeOfExpressionStr(expression, ownerType)
        return Pair(t, issues.errors.map { it.message })
    }

    /** [expected] as the type's signature in namespace 'ns' */
    private val typeFailures = mutableListOf<String>()
    private fun assertType(expected: String, expression: String) {
        val (t, errors) = typeOf(expression)
        val actual = t.signature(domain.findNamespaceOrNull(QualifiedName("ns")), 0)
        if (errors.isNotEmpty() || expected != actual) typeFailures.add("'$expression': expected '$expected' got '$actual' $errors")
    }

    private fun assertTypeError(expression: String) {
        val (t, errors) = typeOf(expression)
        assertTrue(errors.isNotEmpty(), "expected an error for '$expression', type was '${t.signature(null, 0)}'")
        assertEquals(StdLibDefault.NothingType, t, "type of '$expression'")
    }

    @Test
    fun types() {
        assertType("Map<String, List<Item>>", "items.groupBy({ e -> e.category })")
        assertType("Map<Integer?, List<Item>>", "items.groupBy({ e -> e.opt })")
        assertType("Integer", "items.groupBy({ e -> e.category }).size")
        assertType("List<String>", "items.groupBy({ e -> e.category }).map({ p -> p.first })")
        assertType("List<Integer>", "items.groupBy({ e -> e.category }).map({ p -> p.second.size })")
        assertType("List<Integer>", "items.groupBy({ e -> e.category }).map({ p -> p.second.sum({ e -> e.amount }) })")
        assertType("Set<String>", "items.groupBy({ e -> e.category }).keys")
        assertType("Integer", "items.count()")
        assertType("Integer", "items.count({ e -> e.flag })")
        assertType("Integer", "items.sum({ e -> e.amount })")
        assertType("Integer?", "items.sum({ e -> e.opt })")
        assertType("Real", "items.sum({ e -> e.price })")
        assertType("Real", "items.sum({ e -> e.price + e.amount })")
        assertType("Real?", "items.average({ e -> e.amount })")
        assertType("Integer?", "items.min({ e -> e.amount })")
        assertType("Real?", "items.max({ e -> e.price })")
        assertType("String?", "items.max({ e -> e.name })")
        assertType("Timestamp?", "items.min({ e -> e.date })")
        assertType("Boolean", "items.first.date < items.last.date")
        assertType("List<Item>", "items.sortedBy({ e -> e.amount })")
        assertType("List<Item>", "items.sortedByDescending({ e -> e.name })")
        assertTrue(typeFailures.isEmpty(), typeFailures.joinToString("\n"))
    }

    @Test
    fun type_errors() {
        assertTypeError("items.count({ e -> e.amount })")
        assertTypeError("items.sum({ e -> e.name })")
        assertTypeError("items.sum({ e -> e })")
        assertTypeError("items.average({ e -> e.flag })")
        assertTypeError("items.min({ e -> e })")
        assertTypeError("items.max({ e -> e.flag })")
        assertTypeError("items.sortedBy({ e -> e })")
        assertTypeError("items.sum()")
        assertTypeError("items.groupBy()")
        assertTypeError("items.count(1)")
    }
}
