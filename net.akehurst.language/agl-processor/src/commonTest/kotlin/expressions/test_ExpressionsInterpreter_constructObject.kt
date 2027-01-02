/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Constructor arguments are matched to the declared constructor by name only (Q26).
 * Runs the old sync interpreter and both modes of the combined one.
 */
class test_ExpressionsInterpreter_constructObject {

    private companion object {
        data class Node(val label: String, val key: String, val labels: List<Any>)

        val tm = typesDomain("test", true) {
            namespace("ns") {
                data("Node") {
                    constructor_ {
                        parameter(setOf(), "label", "String")
                        parameter(setOf(), "key", "String")
                        parameter(setOf(), "labels", "List") { typeArgument("Any") }
                        execution { args -> Node(args[0] as String, args[1] as String, args[2] as List<Any>) }
                    }
                }
            }
        }
    }

    private enum class Mode { OLD, SYNC, SUSPEND }

    private suspend fun eval(mode: Mode, expression: String): Any {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ObjectGraphAccessorMutatorByReflection(tm, issues, LocationMapDefault())
        val evc = EvaluationContext.of(emptyMap())
        val actual = when (mode) {
            Mode.OLD -> ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(evc, expression)
            Mode.SYNC -> ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(evc, expression)
            Mode.SUSPEND -> ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStrSuspend(evc, expression)
        }
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val node = og.untyped(actual) as Node
        // constructor arguments are plain values (E8), so the elements of 'labels' are not TypedObjects
        assertTrue(node.labels.none { it is TypedObject }, node.labels.toString())
        return node
    }

    private val expected = Node("l", "k", listOf("a"))

    private suspend fun byName_sameTypesReordered(mode: Mode) =
        assertEquals(expected, eval(mode, "Node(key := 'k', label := 'l', labels := List('a')) {}"))

    private suspend fun byName_differentTypesReordered(mode: Mode) =
        assertEquals(expected, eval(mode, "Node(labels := List('a'), key := 'k', label := 'l') {}"))

    // Q26 (David 2 January 2027): the constructor is chosen by the argument names only, never by position: names that no constructor
    // takes are an error (EXP-123), and the value is '$nothing'
    private suspend fun byPosition_namesDoNotMatch(mode: Mode) {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ObjectGraphAccessorMutatorByReflection(tm, issues, LocationMapDefault())
        val evc = EvaluationContext.of(emptyMap())
        val expression = "Node(x := 'l', y := 'k', z := List('a')) {}"
        val actual = when (mode) {
            Mode.OLD, Mode.SYNC -> ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(evc, expression)
            Mode.SUSPEND -> ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStrSuspend(evc, expression)
        }
        assertTrue(og.isNothing(actual), actual.toString())
        assertTrue(issues.errors.any { it.code?.value == "EXP-123" }, issues.toString())
    }

    // EC3 (David 22 Dec 2026): an issue, not an exception; the value is '$nothing'
    private suspend fun noArguments_noZeroParameterConstructor(mode: Mode) {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = ObjectGraphAccessorMutatorByReflection(tm, issues, LocationMapDefault())
        val evc = EvaluationContext.of(emptyMap())
        val actual = when (mode) {
            Mode.OLD, Mode.SYNC -> ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(evc, "Node() { label := 'l' }")
            Mode.SUSPEND -> ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStrSuspend(evc, "Node() { label := 'l' }")
        }
        assertTrue(og.isNothing(actual), actual.toString())
        assertTrue(issues.errors.any { it.code?.value == "EXP-123" && it.message.contains("Constructor not found for") }, issues.toString())
    }

    @Test
    fun byName_sameTypesReordered_old() = runTest { byName_sameTypesReordered(Mode.OLD) }

    @Test
    fun byName_sameTypesReordered_combined() = runTest { byName_sameTypesReordered(Mode.SYNC) }

    @Test
    fun byName_sameTypesReordered_combinedSuspend() = runTest { byName_sameTypesReordered(Mode.SUSPEND) }

    @Test
    fun byName_differentTypesReordered_old() = runTest { byName_differentTypesReordered(Mode.OLD) }

    @Test
    fun byName_differentTypesReordered_combined() = runTest { byName_differentTypesReordered(Mode.SYNC) }

    @Test
    fun byName_differentTypesReordered_combinedSuspend() = runTest { byName_differentTypesReordered(Mode.SUSPEND) }

    @Test
    fun byPosition_namesDoNotMatch_old() = runTest { byPosition_namesDoNotMatch(Mode.OLD) }

    @Test
    fun byPosition_namesDoNotMatch_combined() = runTest { byPosition_namesDoNotMatch(Mode.SYNC) }

    @Test
    fun byPosition_namesDoNotMatch_combinedSuspend() = runTest { byPosition_namesDoNotMatch(Mode.SUSPEND) }

    @Test
    fun noArguments_noZeroParameterConstructor_old() = runTest { noArguments_noZeroParameterConstructor(Mode.OLD) }

    @Test
    fun noArguments_noZeroParameterConstructor_combined() = runTest { noArguments_noZeroParameterConstructor(Mode.SYNC) }

    @Test
    fun noArguments_noZeroParameterConstructor_combinedSuspend() = runTest { noArguments_noZeroParameterConstructor(Mode.SUSPEND) }
}
