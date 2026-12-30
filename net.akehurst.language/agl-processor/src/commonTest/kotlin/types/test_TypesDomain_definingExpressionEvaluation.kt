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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue #84: derivations, initialisers and method bodies evaluated on objects created by agl (AsmStructures).
 */
class test_TypesDomain_definingExpressionEvaluation {

    private companion object {
        val TYPES = """
            namespace test
              import std
              data Rectangle {
                constructor(val width: Integer, val height: Integer)
                drv area: Integer = width * height
                drv double: Integer = area * 2
                fun scaled(f: Integer): Integer = area * f
                fun perimeter(): Integer = 2 * (width + height)
              }
              data Item {
                constructor(x: Integer, val name: String)
                val a: Integer = x + 1
                val b: Integer = a * 2
                var label: String = name + '!'
                drv plain: String
                fun noBody(): Integer
              }
              interface Base {
                val base: Integer = n * 10
              }
              data Sub : Base {
                constructor(n: Integer)
                val more: Integer = base + 1
              }
              data Redef : Base {
                constructor(n: Integer)
                val base: Integer = n
              }
              data Loop {
                constructor(cmp val other: Loop?)
                drv x: Integer = other.x
              }
              data K {
                constructor(val a: String, val b: String)
                drv idn k: String = a + b
              }
              data Counter {
                fun down(n: Integer): Integer = when { n == 0 -> 0 else -> ${'$'}self.down(n - 1) + 1 }
              }
        """.trimIndent()

        val td by lazy {
            TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(TYPES)).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                it.asm!!
            }
        }

        fun eval(expression: String): Pair<String, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.of(emptyMap()), expression)
            return Pair(res.self.asString(), issues)
        }

        fun evalOk(expression: String): String {
            val (v, issues) = eval(expression)
            assertTrue(issues.errors.isEmpty(), issues.toString())
            return v
        }
    }

    @Test
    fun derivation() = assertEquals("12", evalOk("(Rectangle(width := 3, height := 4) { }).area"))

    @Test
    fun derivation_reads_derivation() = assertEquals("24", evalOk("(Rectangle(width := 3, height := 4) { }).double"))

    @Test
    fun method_body_with_parameter() = assertEquals("36", evalOk("(Rectangle(width := 3, height := 4) { }).scaled(3)"))

    @Test
    fun method_body_without_parameter() = assertEquals("14", evalOk("(Rectangle(width := 3, height := 4) { }).perimeter()"))

    @Test
    fun method_recursion_with_parameter() = assertEquals("5", evalOk("(Counter() { }).down(5)"))

    @Test
    fun initialisers_in_order() {
        assertEquals("6", evalOk("(Item(x := 2, name := 'n') { }).b"))
        assertEquals("'n!'", evalOk("(Item(x := 2, name := 'n') { }).label"))
    }

    @Test
    fun initialised_var_set_in_block() = assertEquals("'other'", evalOk("(Item(x := 2, name := 'n') { label := 'other' }).label"))

    @Test
    fun inherited_initialiser_runs_first() = assertEquals("31", evalOk("(Sub(n := 3) { }).more"))

    @Test
    fun redefined_initialiser_runs_once() = assertEquals("3", evalOk("(Redef(n := 3) { }).base"))

    @Test
    fun derived_without_derivation_is_error() {
        val (_, issues) = eval("(Item(x := 2, name := 'n') { }).plain")
        assertTrue(issues.errors.any { it.code?.value == "EXP-152" }, issues.toString())
    }

    @Test
    fun method_without_body_is_error() {
        val (_, issues) = eval("(Item(x := 2, name := 'n') { }).noBody()")
        assertTrue(issues.errors.any { it.code?.value == "EXP-151" }, issues.toString())
    }

    @Test
    fun recursion_through_other_objects() = assertEquals("\$nothing", eval("(Loop(other := \$nothing) { }).x").first.let { if (it == "null") "\$nothing" else it })

    @Test
    fun key_from_derivation() {
        assertEquals("true", evalOk("K(a := 'x', b := 'y') { } == K(a := 'xy', b := '') { }"))
        assertEquals("false", evalOk("K(a := 'x', b := 'y') { } == K(a := 'x', b := 'z') { }"))
    }
}
