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
 * check mode (QVT 'checkonly') of relations: M2mTransformInterpreterCombined.check / checkSuspend
 */
class test_m2mTransform_check {

    private companion object {
        val SHAPES_TYPES = """
            namespace shapes
              import std
              data Circle { constructor(val name: String)  size: String?  cmp child: Circle? }
        """.trimIndent()
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc { constructor(val label: String)  size: String?  cmp child: Disc? }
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
        }

        const val CIRCLE_DISC = """
            top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
            }
        """
    }

    @Test
    fun holds_in_both_directions() {
        val su = Setup(CIRCLE_DISC)
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'c') {}"))))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.holds, res.asString())
        assertEquals(setOf(S, D), res.relationCheck.map { it.direction }.toSet())
        res.relationCheck.forEach {
            assertEquals(1, it.checked)
            assertEquals(1, it.held.size)
            assertEquals(setOf(S, D), it.held.single().objects.keys)
        }
    }

    @Test
    fun holds_one_way_only() {
        val su = Setup(CIRCLE_DISC)
        val discs = listOf(su.objD("Disc(label := 'c') {}"), su.objD("Disc(label := 'x') {}"))
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to discs))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertFalse(res.holds)
        val towardsD = res.relationCheckFor(SimpleName("CircleDisc"), D).single()
        assertTrue(towardsD.holds, res.asString())
        assertEquals(1, towardsD.held.size)
        val towardsS = res.relationCheckFor(SimpleName("CircleDisc"), S).single()
        assertEquals(2, towardsS.checked)
        assertEquals(1, towardsS.held.size)
        val notHeld = towardsS.notHeld.single()
        assertEquals(discs[1], notHeld.objects[D])
        assertEquals("no object in domain 's' matches: c:Circle { name==n }", notHeld.reason)
        // nothing is created
        assertEquals(2, discs.size)
    }

    @Test
    fun one_direction_only() {
        val su = Setup(CIRCLE_DISC)
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'x') {}"))), directions = setOf(D))
        assertEquals(listOf(D), res.relationCheck.map { it.direction })
        assertEquals(1, res.relationCheck.single().notHeld.size)
    }

    @Test
    fun property_mismatch_with_pivot() {
        val su = Setup(
            """
            top relation CircleDisc {
                pivot n:String
                domain s c:Circle { name == n  size == z }
                domain d disc:Disc { label == n  size == z }
            }
            """
        )
        val res = su.interpreter.check(
            su.ruleSet,
            mapOf(S to listOf(su.objS("Circle(name := 'c') { size := '3' }")), D to listOf(su.objD("Disc(label := 'c') { size := '4' }"))),
            directions = setOf(D)
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val rc = res.relationCheck.single()
        assertEquals(1, rc.notHeld.size, res.asString())
        assertEquals(0, rc.held.size)
        assertEquals("partner found by pivot n = 'c' but property size differs: '3' vs '4'", rc.notHeld.single().reason)
    }

    @Test
    fun pivot_without_partner() {
        val su = Setup(
            """
            top relation CircleDisc {
                pivot n:String
                domain s c:Circle { name == n  size == z }
                domain d disc:Disc { label == n  size == z }
            }
            """
        )
        val res = su.interpreter.check(
            su.ruleSet,
            mapOf(S to listOf(su.objS("Circle(name := 'c') { size := '3' }")), D to listOf(su.objD("Disc(label := 'x') { size := '3' }"))),
            directions = setOf(D)
        )
        assertEquals("no object in domain 'd' matches: disc:Disc { label==n size==z }", res.relationCheck.single().notHeld.single().reason)
    }

    @Test
    fun pivot_partner_where_not_holding() {
        val su = Setup(
            """
            top relation CircleDisc {
                pivot n:String
                domain s c:Circle { name == n  child == cc }
                domain d disc:Disc { label == n  child == dc }
                where { relate Inner { s := cc  d := dc } }
            }
            relation Inner {
                domain s c:Circle { size == z }
                domain d disc:Disc { size == z }
            }
            """
        )
        val res = su.interpreter.check(
            su.ruleSet,
            mapOf(
                S to listOf(su.objS("Circle(name := 'c') { child := Circle(name := 'b') { size := '1' } }")),
                D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'b') { size := '2' } }"))
            ),
            directions = setOf(D)
        )
        val reason = res.relationCheck.single().notHeld.single().reason!!
        assertTrue(reason.startsWith("partner found by pivot n = 'c' but where 'relate Inner"), reason)
    }

    @Test
    fun when_false_is_not_applicable() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
                when { n == 'c' }
            }
            """
        )
        val res = su.interpreter.check(
            su.ruleSet,
            mapOf(S to listOf(su.objS("Circle(name := 'c') {}"), su.objS("Circle(name := 'x') {}")), D to listOf(su.objD("Disc(label := 'c') {}"))),
            directions = setOf(D)
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val rc = res.relationCheck.single()
        assertTrue(rc.holds, res.asString())
        assertEquals(1, rc.held.size)
        assertEquals(1, rc.notApplicable.size)
        assertEquals(1, rc.checked)
    }

    @Test
    fun nested_where_relation_not_holding() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n  child == cc }
                domain d disc:Disc { label == n  child == dc }
                where { relate Inner { s := cc  d := dc } }
            }
            relation Inner {
                domain s c:Circle { size == z }
                domain d disc:Disc { size == z }
            }
            """
        )
        val ok = su.interpreter.check(
            su.ruleSet,
            mapOf(
                S to listOf(su.objS("Circle(name := 'c') { child := Circle(name := 'b') { size := '1' } }")),
                D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'b') { size := '1' } }"))
            )
        )
        assertTrue(ok.issues.errors.isEmpty(), ok.issues.toString())
        assertTrue(ok.holds, ok.asString())

        val notOk = su.interpreter.check(
            su.ruleSet,
            mapOf(
                S to listOf(su.objS("Circle(name := 'c') { child := Circle(name := 'b') { size := '1' } }")),
                D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'b') { size := '2' } }"))
            ),
            directions = setOf(D)
        )
        assertTrue(notOk.issues.errors.isEmpty(), notOk.issues.toString())
        val rc = notOk.relationCheck.single()
        assertEquals(1, rc.notHeld.size, notOk.asString())
        assertTrue(rc.notHeld.single().reason!!.contains("Inner"), notOk.asString())
    }

    @Test
    fun related_in_when_is_checked_not_created() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
            }
            top relation CircleDiscSize {
                domain s c:Circle { size == z }
                domain d disc:Disc { size == z }
                when { related CircleDisc { s := c  d := disc } }
            }
            """
        )
        val discs = listOf(su.objD("Disc(label := 'c') { size := '3' }"))
        val res = su.interpreter.check(
            su.ruleSet,
            mapOf(S to listOf(su.objS("Circle(name := 'c') { size := '3' }"), su.objS("Circle(name := 'y') { size := '5' }")), D to discs),
            directions = setOf(D)
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val cd = res.relationCheckFor(SimpleName("CircleDisc")).single()
        assertEquals(1, cd.held.size, res.asString())
        assertEquals(1, cd.notHeld.size, res.asString())
        val cds = res.relationCheckFor(SimpleName("CircleDiscSize")).single()
        assertEquals(1, cds.held.size, res.asString())
        assertEquals(1, cds.notApplicable.size, res.asString())
        assertEquals(1, discs.size)
    }

    @Test
    fun check_suspend() = runTest {
        val su = Setup(CIRCLE_DISC)
        val res = su.interpreter.checkSuspend(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'x') {}"))))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertFalse(res.holds)
        assertEquals(2, res.relationCheck.sumOf { it.notHeld.size })
    }

    @Test
    fun where_calling_a_mapping_is_checked_like_a_relation() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n  child == cc }
                domain d disc:Disc { label == n  child == dc }
                where { map ChildMap { s := cc  d := dc } }
            }
            mapping ChildMap {
                domain s c:Circle { name == m  size == z }
                domain d disc:Disc := Disc(label := m) { size := z }
            }
            """
        )
        val circles = { listOf(su.objS("Circle(name := 'c') { child := Circle(name := 'b') { size := '1' } }")) }
        val ok = su.interpreter.check(su.ruleSet, mapOf(S to circles(), D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'b') { size := '1' } }"))), directions = setOf(D))
        assertTrue(ok.issues.errors.isEmpty(), ok.issues.toString())
        assertTrue(ok.holds, ok.asString())

        val notOk = su.interpreter.check(su.ruleSet, mapOf(S to circles(), D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'b') { size := '2' } }"))), directions = setOf(D))
        assertTrue(notOk.issues.errors.isEmpty(), notOk.issues.toString())
        val reason = notOk.relationCheck.single().notHeld.single().reason!!
        assertTrue(reason.startsWith("where 'map ChildMap") && reason.endsWith("does not hold: property size differs: '1' vs '2'"), reason)

        val wrongLabel = su.interpreter.check(su.ruleSet, mapOf(S to circles(), D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'x') { size := '1' } }"))), directions = setOf(D))
        val reason2 = wrongLabel.relationCheck.single().notHeld.single().reason!!
        assertTrue(reason2.endsWith("does not hold: property label differs: 'b' vs 'x'"), reason2)
    }

    @Test
    fun agl_checkDomain() {
        val su = Setup(CIRCLE_DISC)
        val res = Agl.checkDomain(
            su.m2m,
            accessorMutators = mapOf(shapes.name to su.ogS, drawing.name to su.ogD),
            domains = mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'c') {}"))),
            directions = null
        )
        assertTrue(res.holds, res.asString())
        assertEquals(2, res.relationCheck.size)
        val notFound = Agl.checkDomain(su.m2m, mapOf(shapes.name to su.ogS, drawing.name to su.ogD), emptyMap(), transformName = SimpleName("Nope"))
        assertEquals(listOf("Transform 'Nope' not found."), notFound.issues.errors.map { it.message })
    }
}
