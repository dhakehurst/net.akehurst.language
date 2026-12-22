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
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * An object of a type with an implementation class whose constructor rejects the arguments
 * is reported as an issue and the value is '$nothing'; nothing is thrown (error policy, interpreters report and carry on).
 */
class test_ReflectionMapping_constructFailure {

    data class Node(val label: String)

    private val tm = typesDomain("test", true) {
        namespace("ns") {
            data("Node", Node::class) {
                constructor_ {
                    // declared as Any, so the interpreter's check of the arguments lets an Integer through, which the Kotlin constructor rejects
                    parameter(setOf(), "label", "Any")
                }
            }
        }
    }

    private suspend fun check(suspending: Boolean) {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ObjectGraphAccessorMutatorByReflection(tm, issues, LocationMapDefault())
        val evc = EvaluationContext.of(emptyMap())
        val interp = ExpressionsInterpreterOverTypedObjectCombined(og)
        val actual = when (suspending) {
            false -> interp.evaluateStr(evc, "Node(label := 1) {}")
            true -> interp.evaluateStrSuspend(evc, "Node(label := 1) {}")
        }
        assertTrue(og.isNothing(actual), actual.toString())
        assertTrue(issues.errors.any { it.message.contains("Unable to construct Node") }, issues.toString())
    }

    @Test
    fun argumentTypeMismatch_isAnIssue() = runTest { check(false) }

    @Test
    fun argumentTypeMismatch_isAnIssue_suspend() = runTest { check(true) }
}
