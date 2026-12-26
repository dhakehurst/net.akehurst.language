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
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * MT-Q35 (David 26 Dec 2026): in a check, a relation whose 'when' uses a variable that has no value in the direction checked
 * (only the checked domain, or inverting an expression, could give it) is reported with one ERROR and skipped in that direction
 */
class test_m2mTransform_checkWhenDirection {

    private companion object {
        val SHAPES_TYPES = """
            namespace shapes
              import std
              data Circle { constructor(val name: String)  val size: String?  cmp val child: Circle? }
        """.trimIndent()
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc { constructor(val label: String)  val size: String?  cmp val child: Disc? }
        """.trimIndent()

        val shapes by lazy { TypesDomainSimple.fromString(SimpleName("Shapes"), SentenceContextAny(), TypesString(SHAPES_TYPES)).asm!! }
        val drawing by lazy { TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES)).asm!! }
        val typeDomains by lazy { mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing) }
        val S = DomainReference("s")
        val D = DomainReference("d")

        fun header(rules: String) = "namespace example\ntransform ShapesToDrawing(s:Shapes, d:Drawing) {\n  import-types shapes\n  import-types drawing\n$rules\n}"

        class Setup(rules: String) {
            val ogS: ObjectGraphAccessorMutator = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val ogD: ObjectGraphAccessorMutator = objectGraphSimpleAsm(drawing, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val m2m = Agl.m2mTransformDomain(M2mTransformString(header(rules)), typeDomains).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                assertNotNull(it.asm)
            }
            val ruleSet = m2m.allTransformRuleSet.first()
            val interpreter = M2mTransformInterpreterCombined(m2m, mapOf(shapes.name to ogS, drawing.name to ogD))

            fun objS(expression: String): TypedObject = ExpressionsInterpreterOverTypedObjectCombined(ogS).evaluateStr(EvaluationContext.of(emptyMap()), expression)
            fun objD(expression: String): TypedObject = ExpressionsInterpreterOverTypedObjectCombined(ogD).evaluateStr(EvaluationContext.of(emptyMap()), expression)

            fun graphs() = mapOf(S to listOf(objS("Circle(name := 'x1') {}")), D to listOf(objD("Disc(label := 'x1!') {}")))
        }

        /** towards 's', 'n' could only be found by inverting n + '!' */
        fun relation(whenExpr: String) = """
            top relation R {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n + '!' }
                when { $whenExpr }
            }
        """

        const val MSG_N = "Relation 'R' cannot be checked towards domain 's': its 'when' uses 'n', which has no value before domain 's' is matched."
    }

    private fun assertErrorTowardsSOnly(whenExpr: String, message: String) {
        val su = Setup(relation(whenExpr))
        val res = su.interpreter.check(su.ruleSet, su.graphs())
        val errors = res.issues.errors
        assertEquals(1, errors.size, res.issues.toString())
        assertEquals(message, errors.single().message)
        assertEquals(M2mTransformIssues.M2M_108_NOT_CHECKABLE.code, errors.single().code)
        // skipped towards 's', checked towards 'd'
        val towardsS = res.ruleCheckFor(SimpleName("R"), S).single()
        assertEquals(0, towardsS.checked + towardsS.notApplicable.size, res.asString())
        val towardsD = res.ruleCheckFor(SimpleName("R"), D).single()
        assertTrue(towardsD.holds, res.asString())
        assertEquals(1, towardsD.held.size, res.asString())
        assertFalse(res.holds)

        // only towards 'd': no issue
        val resD = su.interpreter.check(su.ruleSet, su.graphs(), directions = setOf(D))
        assertTrue(resD.issues.errors.isEmpty(), resD.issues.toString())
        assertTrue(resD.holds, resD.asString())
    }

    @Test
    fun method_call_on_variable() = assertErrorTowardsSOnly("n.hasInfix('x')", MSG_N)

    @Test
    fun comparison_of_variable() = assertErrorTowardsSOnly("n == 'x1'", MSG_N)

    @Test
    fun method_call_compared() = assertErrorTowardsSOnly("n.hasInfix('x') == true", MSG_N)

    @Test
    fun variable_of_the_checked_domain() = assertErrorTowardsSOnly(
        "c.name.hasInfix('x')",
        "Relation 'R' cannot be checked towards domain 's': its 'when' uses 'c', which has no value before domain 's' is matched."
    )

    @Test
    fun when_using_source_values_only_is_checked_both_ways() {
        val su = Setup(
            """
            top relation R {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
                when { n.hasInfix('x') }
            }
            """
        )
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'x1') {}")), D to listOf(su.objD("Disc(label := 'x1') {}"))))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.holds, res.asString())
        assertEquals(2, res.ruleCheck.sumOf { it.held.size })
    }

    @Test
    fun where_called_relation() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n  child == cc }
                domain d disc:Disc { label == n  child == dc }
                where { relate Inner { s := cc  d := dc } }
            }
            relation Inner {
                domain s c:Circle { name == m }
                domain d disc:Disc { label == m + '!' }
                when { m.hasInfix('x') }
            }
            """
        )
        val graphs = mapOf(
            S to listOf(su.objS("Circle(name := 'a') { child := Circle(name := 'x1') {} }")),
            D to listOf(su.objD("Disc(label := 'a') { child := Disc(label := 'x1!') {} }"))
        )
        val res = su.interpreter.check(su.ruleSet, graphs)
        assertEquals(
            listOf("Relation 'Inner' cannot be checked towards domain 's': its 'when' uses 'm', which has no value before domain 's' is matched."),
            res.issues.errors.map { it.message }, res.issues.toString()
        )
        assertFalse(res.ruleCheckFor(SimpleName("CircleDisc"), S).single().holds, res.asString())
        assertTrue(res.ruleCheckFor(SimpleName("CircleDisc"), D).single().holds, res.asString())
    }

    @Test
    fun suspend_check() = runTest {
        val su = Setup(relation("n.hasInfix('x')"))
        val res = su.interpreter.checkSuspend(su.ruleSet, su.graphs())
        assertEquals(listOf(MSG_N), res.issues.errors.map { it.message }, res.issues.toString())
        assertTrue(res.ruleCheckFor(SimpleName("R"), D).single().holds, res.asString())
    }
}
