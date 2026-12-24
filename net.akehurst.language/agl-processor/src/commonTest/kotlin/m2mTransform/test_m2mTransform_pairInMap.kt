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
import net.akehurst.language.types.api.PropertyCharacteristic.*
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A target object made with a constructor that has a parameter of type Map,
 * whose argument is made in the expression with 'Map(Pair(..))'.
 * A Pair made by the expression interpreter must not give a warning
 * "ExternalGetterByReflection cannot get type for TypedObjectAny" (bug from a client project, 10 December 2026).
 */
class test_m2mTransform_pairInMap {

    private companion object {
        data class Page(val title: String)
        data class Item(val name: String, val props: Map<String, Any>)

        val srcTypes = typesDomain("Source", true) {
            namespace("mock.src") {
                data("Page") {
                    propertyOf(setOf(VAL, STR), "title", "String")
                }
            }
        }

        val tgtTypes = typesDomain("Target", true) {
            namespace("mock.tgt") {
                data("Item") {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "props", "Map") { typeArgument("String"); typeArgument("Any") }
                        execution { args -> Item(args[0] as String, args[1] as Map<String, Any>) }
                    }
                }
            }
        }

        fun compile(transform: String) = run {
            val context = SentenceContextAny()
            listOf(srcTypes, tgtTypes).forEach { v -> context.addToScope(null, listOf(v.name.value), QualifiedName("TypesDomain"), null, v) }
            val res = Agl.registry.agl.m2mTransform.processor!!.process(transform, options = Agl.options { semanticAnalysis { sentenceContext(context) } })
            check(res.allIssues.errors.isEmpty()) { res.allIssues.toString() }
            res.asm!!
        }

        fun transformFor(itemExpression: String) = $$"""
            namespace test
            transform T(src:Source, tgt:Target) {
                top mapping P2I {
                    domain src p:Page {}
                    domain tgt i:Item := $$itemExpression
                }
            }
        """
    }

    private enum class Mode { SYNC, SUSPEND }

    private class Run(val result: M2MTransformResult, val issues: List<IssueHolder>, val tgt: ObjectGraphAccessorMutator) {
        val items get() = result.targets.map { tgt.untyped(it) as Item }
        val allIssues get() = issues.flatMap { it.all } + result.issues.all
    }

    private suspend fun run(mode: Mode, itemExpression: String): Run {
        val m2m = compile(transformFor(itemExpression))
        val srcIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val tgtIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val srcOg = ObjectGraphAccessorMutatorByReflection(srcTypes, srcIssues, LocationMapDefault())
        val tgtOg = ObjectGraphAccessorMutatorByReflection(tgtTypes, tgtIssues, LocationMapDefault())
        val ogs = mapOf<SimpleName, ObjectGraphAccessorMutator>(srcTypes.name to srcOg, tgtTypes.name to tgtOg)
        val interp = M2mTransformInterpreterCombined(m2m, ogs, IssueHolder(LanguageProcessorPhase.INTERPRET))
        val source = mapOf(DomainReference("src") to listOf(srcOg.toTypedObject(Page("T1"), srcTypes.findTypeByQualifiedNameOrNull(QualifiedName("mock.src.Page"))!!.type())))
        val rs = m2m.allTransformRuleSet.first()
        val res = when (mode) {
            Mode.SYNC -> interp.transform(rs, DomainReference("tgt"), emptyMap(), source)
            Mode.SUSPEND -> interp.transformSuspend(rs, DomainReference("tgt"), emptyMap(), source)
        }
        return Run(res, listOf(srcIssues, tgtIssues), tgtOg)
    }

    private fun assertNoIssues(r: Run) = assertTrue(r.allIssues.isEmpty(), r.allIssues.joinToString("\n"))

    private suspend fun mapOfLiteralPair(mode: Mode) {
        val r = run(mode, "Item(name := 'n', props := Map(Pair('t', 'x'))) {}")
        assertNoIssues(r)
        assertEquals(listOf(Item("n", mapOf("t" to "x"))), r.items)
    }

    private suspend fun mapOfPairWithSourceValue(mode: Mode) {
        val r = run(mode, "Item(name := 'n', props := Map(Pair('t', p.title))) {}")
        assertNoIssues(r)
        assertEquals(listOf(Item("n", mapOf("t" to "T1"))), r.items)
    }

    // the entries of a Map are Pairs of the typed key and value (AG1): the runtime type of an entry
    private suspend fun runtimeTypeOfMapEntry(mode: Mode) {
        val r = run(mode, $$"Item(name := Map(Pair('t', 'x')).map({ e -> e.$type.name }).join, props := Map() as Map<String, Any>) {}")
        assertNoIssues(r)
        assertEquals(listOf(Item("Pair", emptyMap())), r.items)
    }

    @Test
    fun runtimeTypeOfMapEntry_combined() = runTest { runtimeTypeOfMapEntry(Mode.SYNC) }

    @Test
    fun runtimeTypeOfMapEntry_combinedSuspend() = runTest { runtimeTypeOfMapEntry(Mode.SUSPEND) }

    @Test
    fun mapOfLiteralPair_combined() = runTest { mapOfLiteralPair(Mode.SYNC) }

    @Test
    fun mapOfLiteralPair_combinedSuspend() = runTest { mapOfLiteralPair(Mode.SUSPEND) }

    @Test
    fun mapOfPairWithSourceValue_combined() = runTest { mapOfPairWithSourceValue(Mode.SYNC) }

    @Test
    fun mapOfPairWithSourceValue_combinedSuspend() = runTest { mapOfPairWithSourceValue(Mode.SUSPEND) }
}
