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

package net.akehurst.language.expressions.processor.issuesperevaluation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.expressions.processor.reflection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class Source(val name: String) {
    val broken: String get() = error("broken for $name")
}

/**
 * Proposal "per-evaluation issues for object-graph reads", Part A (22 Dec 2026):
 * a front of an accessor-mutator (withIssues) reports to its own holder (A2), an evaluation can give its own issues (A3),
 * the cause of a failed read is the issue's data and messages have no ", using value \$nothing" (A4), IssueHolder keeps duplicates (A6).
 */
class test_IssuesPerEvaluation {

    private companion object {
        val types: TypesDomain = typesDomain("Test", true) {
            namespace("test") {
                data("Source", Source::class) {
                    propertyOf(setOf(VAL, STR), "name", "String")
                    propertyOfWithBinding<Source, String>(setOf(VAL, DER), "broken", "String", accessor = { s -> s.broken })
                }
            }
        }
    }

    private fun accessorMutator(issues: IssueHolder) =
        ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(types))

    private fun typeOfSource() = types.findTypeByQualifiedNameOrNull(net.akehurst.language.base.api.QualifiedName("test.Source"))!!.type()

    @Test
    fun front__failed_read_reports_to_the_front_only() {
        val baseIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val base = accessorMutator(baseIssues)
        val frontIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val front = base.withIssues(frontIssues)

        val a = front.toTypedObject(Source("A"), typeOfSource())
        assertSame(front, a.accessor)
        val v = a.getProperty("broken")

        assertTrue(v.isNothing)
        assertTrue(baseIssues.isEmpty(), baseIssues.toString())
        assertEquals(1, frontIssues.errors.size, frontIssues.toString())
        val issue = frontIssues.errors.first()
        assertEquals("Reading property 'broken' of 'Source' failed: IllegalStateException: broken for A.", issue.message)
        assertIs<IllegalStateException>(issue.data)
    }

    @Test
    fun front__shares_the_created_structures_and_types() {
        val base = accessorMutator(IssueHolder(LanguageProcessorPhase.INTERPRET))
        val front = base.withIssues(IssueHolder(LanguageProcessorPhase.INTERPRET))
        assertSame(base.typesDomain, front.typesDomain)
        assertSame(base.createdStructuresByType, front.createdStructuresByType)
        assertSame(base.locationMap, front.locationMap)
    }

    @Test
    fun evaluateStrWithIssues__gives_the_issues_of_the_call_only() {
        val baseIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val base = accessorMutator(baseIssues)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(base)
        val self = base.toTypedObject(Source("A"), typeOfSource())

        val ok = interpreter.evaluateStrWithIssues(EvaluationContext.ofSelf(self), "name")
        assertEquals("A", ok.value.self)
        assertTrue(ok.issues.isEmpty(), ok.issues.toString())

        val r = interpreter.evaluateStrWithIssues(EvaluationContext.ofSelf(self), "broken")
        assertTrue(r.value.isNothing)
        assertEquals(1, r.issues.errors.size, r.issues.toString())
        assertEquals("Reading property 'broken' of 'Source' failed: IllegalStateException: broken for A, in the expression 'broken'", r.issues.errors.first().message)
        assertIs<IllegalStateException>(r.issues.errors.first().data)
        // nothing is left in the long-lived holder
        assertTrue(baseIssues.isEmpty(), baseIssues.toString())
    }

    @Test
    fun evaluateExpressionWithIssuesSuspend__gives_the_issues_of_the_call_only() = runBlocking {
        val baseIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val base = accessorMutator(baseIssues)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(base)
        val self = base.toTypedObject(Source("B"), typeOfSource())

        val r = interpreter.evaluateStrWithIssuesSuspend(EvaluationContext.ofSelf(self), "broken")
        assertTrue(r.value.isNothing)
        assertEquals(1, r.issues.errors.size, r.issues.toString())
        assertTrue(r.issues.errors.first().message.contains("broken for B"), r.issues.toString())
        assertTrue(baseIssues.isEmpty(), baseIssues.toString())
    }

    @Test
    fun evaluateWithIssues__concurrent_calls_do_not_see_each_others_issues() = runBlocking {
        val base = accessorMutator(IssueHolder(LanguageProcessorPhase.INTERPRET))
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(base)
        val results = (1..200).map { i ->
            async(Dispatchers.Default) {
                val self = base.toTypedObject(Source("S$i"), typeOfSource())
                val expr = if (0 == i % 2) "broken" else "name"
                Pair(i, interpreter.evaluateStrWithIssuesSuspend(EvaluationContext.ofSelf(self), expr))
            }
        }.awaitAll()
        results.forEach { (i, r) ->
            when (i % 2) {
                0 -> {
                    assertEquals(1, r.issues.size, "$i: ${r.issues}")
                    assertTrue(r.issues.first().message.contains("broken for S$i,"), "$i: ${r.issues}")
                }

                else -> {
                    assertEquals("S$i", r.value.self)
                    assertTrue(r.issues.isEmpty(), "$i: ${r.issues}")
                }
            }
        }
    }

    @Test
    fun evaluateStr__issues_still_go_to_the_holder_of_the_accessor_mutator() {
        val baseIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val base = accessorMutator(baseIssues)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(base)
        val self = base.toTypedObject(Source("C"), typeOfSource())
        val v = interpreter.evaluateStr(EvaluationContext.ofSelf(self), "broken")
        assertTrue(v.isNothing)
        assertEquals(1, baseIssues.errors.size, baseIssues.toString())
    }

    @Test
    fun issueHolder__keeps_duplicates_in_order() {
        val h = IssueHolder(LanguageProcessorPhase.INTERPRET)
        h.error(null, "e")
        h.warn(null, "w")
        h.error(null, "e")
        assertEquals(3, h.size)
        assertEquals(listOf("e", "w", "e"), h.map { it.message })
        assertEquals(2, h.errors.size)
        // 'all' holds each issue once
        assertEquals(2, h.all.size)
        assertTrue(h.hasIssuesRaisedSince(LanguageIssueKind.ERROR, 2))
    }

    @Test
    fun issueHolder__concurrent_raises_are_all_kept() = runBlocking {
        val h = IssueHolder(LanguageProcessorPhase.INTERPRET)
        (1..8).map { t ->
            async(Dispatchers.Default) { repeat(1000) { h.error(null, "t$t") } }
        }.awaitAll()
        assertEquals(8000, h.size)
    }

    @Test
    fun std_values_typed_by_a_front_are_unchanged() {
        val front = accessorMutator(IssueHolder(LanguageProcessorPhase.INTERPRET)).withIssues(IssueHolder(LanguageProcessorPhase.INTERPRET))
        assertEquals(StdLibDefault.String, front.toTypedObject("x", StdLibDefault.AnyType).type)
    }
}
