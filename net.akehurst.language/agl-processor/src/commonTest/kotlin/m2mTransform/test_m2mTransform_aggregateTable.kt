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

package net.akehurst.language.m2mTransform.processor

import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.PropertyCharacteristic.*
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A summary table made by a transform with the std Collection aggregates: one row per category (groupBy, first-seen order)
 * with the category, the number of items, the sum of their (Integer) amounts and of their (Real) prices, and the largest amount.
 * The Map made by groupBy is used as a Collection of Pairs (AG1). Runs both modes of the combined interpreter.
 */
class test_m2mTransform_aggregateTable {

    private companion object {
        // source domain
        data class Item(val category: String, val amount: Long, val price: Double)
        data class Shop(val items: List<Item>)

        // target domain
        data class Row(val cell: List<Any?>)
        data class Table(val row: List<Row>)

        val srcTypes = typesDomain("Source", true) {
            namespace("mock.src") {
                data("Shop") {
                    propertyOf(setOf(VAL, CMP, STR), "items", "List") { typeArgument("Item") }
                }
                data("Item") {
                    propertyOf(setOf(VAL, CMP, STR), "category", "String")
                    propertyOf(setOf(VAL, CMP, STR), "amount", "Integer")
                    propertyOf(setOf(VAL, CMP, STR), "price", "Real")
                }
            }
        }

        fun untyped(v: Any?): Any? = (v as? TypedObject)?.untyped ?: v

        val tblTypes = typesDomain("Tables", true) {
            namespace("mock.tbl") {
                data("Table") {
                    constructor_ {
                        parameter(setOf(), "row", "List") // no type arguments, as List made in expressions are List<Any>
                        execution { args -> Table((args[0] as List<Any>).map { untyped(it) as Row }) }
                    }
                }
                data("Row") {
                    constructor_ {
                        parameter(setOf(), "cell", "List")
                        execution { args -> Row((args[0] as List<Any?>).map { untyped(it) }) }
                    }
                }
            }
        }

        val typeDomains = mapOf(DomainReference("src") to srcTypes, DomainReference("tbl") to tblTypes)

        fun compile(transform: String) = run {
            val context = SentenceContextAny()
            typeDomains.forEach { (_, v) -> context.addToScope(null, listOf(v.name.value), QualifiedName("TypesDomain"), null, v) }
            val res = Agl.registry.agl.m2mTransform.processor!!.process(transform, options = Agl.options { semanticAnalysis { sentenceContext(context) } })
            check(res.allIssues.errors.isEmpty()) { res.allIssues.toString() }
            res.asm!!
        }

        val transform = """
            namespace test
            transform T(src:Source, tbl:Tables) {
                top mapping S2T {
                    domain src s:Shop {}
                    domain tbl t:Table := Table(row := s.items.groupBy({ e -> e.category }).map({ p ->
                        Row(cell := List(p.first, p.second.size, p.second.sum({ e -> e.amount }), p.second.sum({ e -> e.price }), p.second.max({ e -> e.amount }))) {}
                    })) {}
                }
            }
        """

        val shop = Shop(
            listOf(
                Item("fruit", 3, 1.5),
                Item("veg", 5, 2.0),
                Item("fruit", 4, 0.25),
                Item("bread", 1, 3.0),
                Item("veg", 2, 1.0),
            )
        )
    }

    private enum class Mode { SYNC, SUSPEND }

    private suspend fun run(mode: Mode, source: Shop): Pair<List<Table>, List<String>> {
        val m2m = compile(transform)
        val srcIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val tblIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val srcOg = ObjectGraphAccessorMutatorByReflection(srcTypes, srcIssues, LocationMapDefault())
        val tblOg = ObjectGraphAccessorMutatorByReflection(tblTypes, tblIssues, LocationMapDefault())
        val ogs = mapOf<SimpleName, ObjectGraphAccessorMutator>(srcTypes.name to srcOg, tblTypes.name to tblOg)
        val interp = M2mTransformInterpreterCombined(m2m, ogs, IssueHolder(LanguageProcessorPhase.INTERPRET))
        val src = mapOf(DomainReference("src") to listOf(srcOg.toTypedObject(source, srcTypes.findTypeByQualifiedNameOrNull(QualifiedName("mock.src.Shop"))!!.type())))
        val rs = m2m.allTransformRuleSet.first()
        val res = when (mode) {
            Mode.SYNC -> interp.transform(rs, DomainReference("tbl"), emptyMap(), src)
            Mode.SUSPEND -> interp.transformSuspend(rs, DomainReference("tbl"), emptyMap(), src)
        }
        val issues = (srcIssues.all + tblIssues.all + res.issues.all).map { it.toString() }
        return Pair(res.targets.map { tblOg.untyped(it) as Table }, issues)
    }

    private suspend fun rowPerGroup(mode: Mode) {
        val (tables, issues) = run(mode, shop)
        assertTrue(issues.isEmpty(), issues.joinToString("\n"))
        val expected = Table(
            listOf(
                Row(listOf("fruit", 2L, 7L, 1.75, 4L)),
                Row(listOf("veg", 2L, 7L, 3.0, 5L)),
                Row(listOf("bread", 1L, 1L, 3.0, 1L)),
            )
        )
        assertEquals(listOf(expected), tables)
    }

    private suspend fun noItemsNoRows(mode: Mode) {
        val (tables, issues) = run(mode, Shop(emptyList()))
        assertTrue(issues.isEmpty(), issues.joinToString("\n"))
        assertEquals(listOf(Table(emptyList())), tables)
    }

    @Test
    fun rowPerGroup_sync() = runTest { rowPerGroup(Mode.SYNC) }

    @Test
    fun rowPerGroup_suspend() = runTest { rowPerGroup(Mode.SUSPEND) }

    @Test
    fun noItemsNoRows_sync() = runTest { noItemsNoRows(Mode.SYNC) }

    @Test
    fun noItemsNoRows_suspend() = runTest { noItemsNoRows(Mode.SUSPEND) }
}
