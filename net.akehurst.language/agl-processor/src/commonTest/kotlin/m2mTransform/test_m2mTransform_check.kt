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
              data Circle { constructor(val name: String)  val size: String?  cmp val child: Circle? }
              data Group { constructor(val name: String)  cmp val list: List<Circle>  cmp val set: Set<Circle> }
        """.trimIndent()
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc { constructor(val label: String)  val size: String?  cmp val child: Disc? }
              data Stack { constructor(val label: String)  cmp val list: List<Disc>  cmp val set: Set<Disc> }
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
        assertEquals(setOf(S, D), res.ruleCheck.map { it.direction }.toSet())
        res.ruleCheck.forEach {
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
        val towardsD = res.ruleCheckFor(SimpleName("CircleDisc"), D).single()
        assertTrue(towardsD.holds, res.asString())
        assertEquals(1, towardsD.held.size)
        val towardsS = res.ruleCheckFor(SimpleName("CircleDisc"), S).single()
        assertEquals(2, towardsS.checked)
        assertEquals(1, towardsS.held.size)
        val notHeld = towardsS.notHeld.single()
        assertEquals(discs[1], notHeld.objects[D])
        assertEquals("no object in domain 's' matches: c:Circle { name == n }", notHeld.reason)
        // nothing is created
        assertEquals(2, discs.size)
    }

    @Test
    fun one_direction_only() {
        val su = Setup(CIRCLE_DISC)
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'x') {}"))), directions = setOf(D))
        assertEquals(listOf(D), res.ruleCheck.map { it.direction })
        assertEquals(1, res.ruleCheck.single().notHeld.size)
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
        val rc = res.ruleCheck.single()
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
        assertEquals("no object in domain 'd' matches: disc:Disc { label == n size == z }", res.ruleCheck.single().notHeld.single().reason)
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
        val reason = res.ruleCheck.single().notHeld.single().reason!!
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
        val rc = res.ruleCheck.single()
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
        val rc = notOk.ruleCheck.single()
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
        val cd = res.ruleCheckFor(SimpleName("CircleDisc")).single()
        assertEquals(1, cd.held.size, res.asString())
        assertEquals(1, cd.notHeld.size, res.asString())
        val cds = res.ruleCheckFor(SimpleName("CircleDiscSize")).single()
        assertEquals(1, cds.held.size, res.asString())
        assertEquals(1, cds.notApplicable.size, res.asString())
        assertEquals(1, discs.size)
    }

    // item 11 (David 28 Dec 2026): 'related'/'mapped' calls are expressions, combined with others by 'and', 'or', 'not' and parentheses
    @Test
    fun boolean_when_call_and_expression() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
            }
            top relation CircleDiscSize {
                domain s c:Circle { size == z }
                domain d disc:Disc { size == z }
                when { related CircleDisc { s := c  d := disc } and z != '0' }
            }
            """
        )
        val discs = listOf(su.objD("Disc(label := 'c') { size := '3' }"), su.objD("Disc(label := 'z') { size := '0' }"))
        val circles = listOf(su.objS("Circle(name := 'c') { size := '3' }"), su.objS("Circle(name := 'z') { size := '0' }"))
        val res = su.interpreter.check(su.ruleSet, mapOf(S to circles, D to discs), directions = setOf(D))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val cds = res.ruleCheckFor(SimpleName("CircleDiscSize")).single()
        assertEquals(1, cds.held.size, res.asString())
        assertEquals(1, cds.notApplicable.size, res.asString())
    }

    @Test
    fun boolean_when_or_and_parentheses() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
            }
            top relation CircleDiscSize {
                domain s c:Circle { size == z }
                domain d disc:Disc { size == z }
                when { (z == '0' or related CircleDisc { s := c  d := disc }) and not (z == '9') }
            }
            """
        )
        val discs = listOf(su.objD("Disc(label := 'c') { size := '3' }"), su.objD("Disc(label := 'q') { size := '0' }"))
        val circles = listOf(su.objS("Circle(name := 'c') { size := '3' }"), su.objS("Circle(name := 'z') { size := '0' }"), su.objS("Circle(name := 'n') { size := '9' }"))
        val res = su.interpreter.check(su.ruleSet, mapOf(S to circles, D to discs), directions = setOf(D))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val cds = res.ruleCheckFor(SimpleName("CircleDiscSize")).single()
        // 'c' (related) and 'z' (size 0, a disc of size 0 exists) hold, 'n' is not applicable (size 9)
        assertEquals(2, cds.held.size, res.asString())
        assertEquals(1, cds.notApplicable.size, res.asString())
    }

    // A6: a call only as operand of 'and', 'or', 'not' and parentheses
    @Test
    fun boolean_when_call_under_equality_is_an_error() {
        val res = Agl.m2mTransformDomain(
            M2mTransformString(
                header(
                    """
                    top relation CircleDisc {
                        domain s c:Circle { name == n }
                        domain d disc:Disc { label == n }
                    }
                    top relation CircleDiscSize {
                        domain s c:Circle { size == z }
                        domain d disc:Disc { size == z }
                        when { (related CircleDisc { s := c  d := disc }) == true }
                    }
                    """
                )
            ), typeDomains
        )
        assertEquals(listOf("M2M-054"), res.allIssues.errors.map { it.code?.value }, res.allIssues.toString())
    }

    // A2: a call under 'or' binds nothing, so its target variable is unbound where it is used elsewhere
    @Test
    fun boolean_when_call_under_or_binds_nothing() {
        val res = Agl.m2mTransformDomain(
            M2mTransformString(
                header(
                    """
                    top relation CircleDisc {
                        domain s c:Circle { name == n }
                        domain d disc:Disc { label == n }
                    }
                    top relation CircleDiscSize {
                        domain s c:Circle { name == n  size == z }
                        domain d disc:Disc { size == z }
                        when { (related CircleDisc { s := c  d := x } or z == '1') and x.label == n }
                    }
                    """
                )
            ), typeDomains
        )
        assertTrue(res.allIssues.errors.any { it.code?.value == "M2M-012" && it.message.contains("'x'") }, res.allIssues.toString())
    }

    // A3/B4: a cycle through 'not' is a WARNING, not an ERROR (alternate levels of a tree are legal)
    @Test
    fun boolean_when_cycle_through_not_is_a_warning() {
        val res = Agl.m2mTransformDomain(
            M2mTransformString(
                header(
                    """
                    top relation Black {
                        domain s c:Circle { name == n  child == p }
                        domain d disc:Disc { label == n  size == 'black' }
                        when { not related Black { s := p  d := ${'$'}something } }
                    }
                    """
                )
            ), typeDomains
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertEquals(listOf("M2M-055"), res.allIssues.warnings.map { it.code?.value }, res.allIssues.toString())
    }

    // DP61 (David 30 Dec 2026, replaces A9): '$something' for a domain asks whether some partner exists; it can be checked only in a
    // direction in which that domain is not a source (towards 's' the target domain 'd' is a source: M2M-108, the relation is skipped there)
    @Test
    fun something_call_only_where_its_domain_is_not_a_source() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
            }
            top relation CircleDiscSize {
                domain s c:Circle { name == n  size == z }
                domain d disc:Disc { label == n  size == z }
                when { related CircleDisc { s := c  d := ${'$'}something } and z != '0' }
            }
            """
        )
        val graphs = mapOf(S to listOf(su.objS("Circle(name := 'c') { size := '3' }")), D to listOf(su.objD("Disc(label := 'c') { size := '3' }")))
        val resD = su.interpreter.check(su.ruleSet, graphs, directions = setOf(D))
        assertTrue(resD.issues.errors.isEmpty(), resD.issues.toString())
        assertTrue(resD.holds, resD.asString())
        resD.ruleCheckFor(SimpleName("CircleDiscSize")).forEach { assertEquals(1, it.held.size, resD.asString()) }
        val res = su.interpreter.check(su.ruleSet, graphs)
        assertEquals(listOf("M2M-108"), res.issues.errors.map { it.code?.value }, res.issues.toString())
        assertTrue(res.issues.errors.single().message.contains("'${'$'}something' for domain 'd' of the call of rule 'CircleDisc'"), res.issues.toString())
    }

    @Test
    fun check_suspend() = runTest {
        val su = Setup(CIRCLE_DISC)
        val res = su.interpreter.checkSuspend(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'x') {}"))))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertFalse(res.holds)
        assertEquals(2, res.ruleCheck.sumOf { it.notHeld.size })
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
        val reason = notOk.ruleCheck.single().notHeld.single().reason!!
        assertTrue(reason.startsWith("where 'map ChildMap") && reason.endsWith("does not hold: property size differs: '1' vs '2'"), reason)

        val wrongLabel = su.interpreter.check(su.ruleSet, mapOf(S to circles(), D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'x') { size := '1' } }"))), directions = setOf(D))
        val reason2 = wrongLabel.ruleCheck.single().notHeld.single().reason!!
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
        assertEquals(2, res.ruleCheck.size)
        val notFound = Agl.checkDomain(su.m2m, mapOf(shapes.name to su.ogS, drawing.name to su.ogD), emptyMap(), transformName = SimpleName("Nope"))
        assertEquals(listOf("Transform 'Nope' not found."), notFound.issues.errors.map { it.message })
    }

    @Test
    fun mapped_in_when_is_checked_not_created() {
        val su = Setup(
            """
            top mapping CircleToDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc := Disc(label := n) {}
            }
            top relation CircleDiscSize {
                domain s c:Circle { size == z }
                domain d disc:Disc { size == z }
                when { mapped CircleToDisc { s := c  d := disc } }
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
        val ctd = res.ruleCheckFor(SimpleName("CircleToDisc")).single()
        assertEquals(1, ctd.held.size, res.asString())
        assertEquals(1, ctd.notHeld.size, res.asString())
        val cds = res.ruleCheckFor(SimpleName("CircleDiscSize")).single()
        assertEquals(1, cds.held.size, res.asString())
        assertEquals(1, cds.notApplicable.size, res.asString())
        assertEquals(1, discs.size)
    }

    @Test
    fun top_mapping_is_checked_in_its_own_direction_only() {
        val su = Setup(
            """
            top mapping CircleToDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc := Disc(label := n) {}
            }
            """
        )
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'c') {}"), su.objD("Disc(label := 'x') {}"))))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf(D), res.ruleCheck.map { it.direction })
        assertTrue(res.holds, res.asString())

        val notOk = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("Circle(name := 'c') {}")), D to listOf(su.objD("Disc(label := 'x') {}"))))
        assertFalse(notOk.holds)
        assertEquals(1, notOk.ruleCheck.single().notHeld.size, notOk.asString())
    }

    @Test
    fun where_calling_a_table_is_checked() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n  size == z }
                domain d disc:Disc { label == n  size == zz }
                where { map SizeName { s := z  d := zz } }
            }
            table SizeName {
                domain s :String   domain d :String
                values '1' to 'small'
                values '2' to 'big'
            }
            """
        )
        val circles = { listOf(su.objS("Circle(name := 'c') { size := '1' }")) }
        val ok = su.interpreter.check(su.ruleSet, mapOf(S to circles(), D to listOf(su.objD("Disc(label := 'c') { size := 'small' }"))), directions = setOf(D))
        assertTrue(ok.issues.errors.isEmpty(), ok.issues.toString())
        assertTrue(ok.holds, ok.asString())

        val notOk = su.interpreter.check(su.ruleSet, mapOf(S to circles(), D to listOf(su.objD("Disc(label := 'c') { size := 'big' }"))), directions = setOf(D))
        assertTrue(notOk.issues.errors.isEmpty(), notOk.issues.toString())
        val rcs = notOk.ruleCheckFor(SimpleName("CircleDisc")).single()
        assertEquals(1, rcs.notHeld.size, notOk.asString())
        assertTrue(rcs.notHeld.single().reason!!.contains("SizeName"), notOk.asString())
    }

    @Test
    fun top_table_is_checked_in_both_directions() {
        val su = Setup(
            """
            top table SizeName {
                domain s :String   domain d :String
                values '1' to 'small'
                values '2' to 'big'
            }
            """
        )
        val ok = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("'1'"), su.objS("'2'")), D to listOf(su.objD("'small'"), su.objD("'big'"))))
        assertTrue(ok.issues.errors.isEmpty(), ok.issues.toString())
        assertTrue(ok.holds, ok.asString())
        assertEquals(setOf(S, D), ok.ruleCheck.map { it.direction }.toSet())

        val notOk = su.interpreter.check(su.ruleSet, mapOf(S to listOf(su.objS("'1'"), su.objS("'2'")), D to listOf(su.objD("'small'"))))
        assertFalse(notOk.holds)
        val towardsD = notOk.ruleCheckFor(SimpleName("SizeName"), D).single()
        assertEquals(1, towardsD.held.size, notOk.asString())
        assertEquals(1, towardsD.notHeld.size, notOk.asString())
        assertTrue(notOk.ruleCheckFor(SimpleName("SizeName"), S).single().holds, notOk.asString())
    }

    private val GROUP_STACK = """
            top relation GroupStack {
                domain s g:Group { name == n  list == cl  set == cs }
                domain d st:Stack { label == n  list == dl  set == ds }
                where {
                  relate all CircleDisc { s := cl  d := dl }
                  relate all CircleDisc { s := cs  d := ds }
                }
            }
            relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
            }
            """

    private fun checkGroupStack(stackList: String, stackSet: String): M2mCheckResult {
        val su = Setup(GROUP_STACK)
        val group = su.objS("Group(name := 'g') { list := List(Circle(name := 'a') {}, Circle(name := 'b') {})  set := Set(Circle(name := 'a') {}, Circle(name := 'b') {}) }")
        val stack = su.objD("Stack(label := 'g') { list := $stackList  set := $stackSet }")
        return su.interpreter.check(su.ruleSet, mapOf(S to listOf(group), D to listOf(stack)), directions = setOf(D))
    }

    @Test
    fun relate_all_by_collection_type_holds() {
        val res = checkGroupStack(
            "List(Disc(label := 'a') {}, Disc(label := 'b') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})"
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.holds, res.asString())
    }

    @Test
    fun relate_all_list_is_matched_by_index() {
        val res = checkGroupStack(
            "List(Disc(label := 'b') {}, Disc(label := 'a') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})"
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val reason = res.ruleCheckFor(SimpleName("GroupStack")).single().notHeld.single().reason!!
        // the partners must be in source order (David 30 Dec 2026: a subsequence, extras anywhere)
        assertTrue(reason.contains("relate all CircleDisc") && reason.contains("cannot be related (in source order)"), reason)
    }

    @Test
    fun relate_all_set_is_matched_one_to_one_in_any_order() {
        val res = checkGroupStack(
            "List(Disc(label := 'a') {}, Disc(label := 'b') {})",
            "Set(Disc(label := 'a') {}, Disc(label := 'x') {})"
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val reason = res.ruleCheckFor(SimpleName("GroupStack")).single().notHeld.single().reason!!
        assertTrue(reason.contains("relate all CircleDisc") && reason.contains("cannot be related"), reason)
    }

    @Test
    fun relate_all_different_sizes_does_not_hold() {
        val res = checkGroupStack(
            "List(Disc(label := 'a') {})",
            "Set(Disc(label := 'a') {}, Disc(label := 'b') {})"
        )
        assertFalse(res.holds, res.asString())
    }


    @Test
    fun related_all_in_when_is_checked_not_created() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
            }
            top relation GroupStack {
                domain s g:Group { name == n  list == cl }
                domain d st:Stack { label == n  list == dl }
                when { related all CircleDisc { s := cl  d := dl } }
            }
            """
        )
        val a = su.objS("Circle(name := 'a') {}")
        val b = su.objS("Circle(name := 'b') {}")
        val da = su.objD("Disc(label := 'a') {}")
        val db = su.objD("Disc(label := 'b') {}")
        val group = su.objS("Group(name := 'g') { list := List(Circle(name := 'a') {}, Circle(name := 'b') {}) }")
        val stack = su.objD("Stack(label := 'g') { list := List(Disc(label := 'a') {}, Disc(label := 'b') {}) }")
        val ok = su.interpreter.check(su.ruleSet, mapOf(S to listOf(a, b, group), D to listOf(da, db, stack)), directions = setOf(D))
        assertTrue(ok.issues.errors.isEmpty(), ok.issues.toString())
        val gs = ok.ruleCheckFor(SimpleName("GroupStack")).single()
        assertEquals(1, gs.held.size, ok.asString())
        assertEquals(0, gs.notApplicable.size, ok.asString())

        // a circle of the group has no disc: the when does not hold, so GroupStack is not applicable (nothing is created)
        val stackA = su.objD("Stack(label := 'g') { list := List(Disc(label := 'a') {}) }")
        val notApplicable = su.interpreter.check(su.ruleSet, mapOf(S to listOf(a, b, group), D to listOf(da, stackA)), directions = setOf(D))
        assertTrue(notApplicable.issues.errors.isEmpty(), notApplicable.issues.toString())
        val gs2 = notApplicable.ruleCheckFor(SimpleName("GroupStack")).single()
        assertEquals(0, gs2.held.size, notApplicable.asString())
        assertEquals(1, gs2.notApplicable.size, notApplicable.asString())
    }


    // MT-Q34 (David 19 Dec 2026): as QVT, a relation called from a 'where' whose 'when' does not hold for the source values holds trivially;
    // 'relate all' / 'map all' skip such elements, as enforcing (transform) does
    private val GROUP_STACK_WHEN = """
            top relation GroupStack {
                domain s g:Group { name == n  list == cl  set == cs }
                domain d st:Stack { label == n  list == dl  set == ds }
                where {
                  relate all CircleDisc { s := cl  d := dl }
                  relate all CircleDisc { s := cs  d := ds }
                }
            }
            relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
                when { n != 'x' }
            }
            """

    private fun checkGroupStackWhen(stackList: String, stackSet: String, directions: Set<DomainReference>, deleteUnmatched: Boolean = false): M2mCheckResult {
        val su = Setup(GROUP_STACK_WHEN)
        val group = su.objS("Group(name := 'g') { list := List(Circle(name := 'a') {}, Circle(name := 'x') {}, Circle(name := 'b') {})  set := Set(Circle(name := 'x') {}, Circle(name := 'a') {}, Circle(name := 'b') {}) }")
        val stack = su.objD("Stack(label := 'g') { list := $stackList  set := $stackSet }")
        return su.interpreter.check(su.ruleSet, mapOf(S to listOf(group), D to listOf(stack)), directions = directions, deleteUnmatched = deleteUnmatched)
    }

    @Test
    fun relate_all_skips_elements_whose_when_does_not_hold() {
        val res = checkGroupStackWhen(
            "List(Disc(label := 'a') {}, Disc(label := 'b') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})",
            setOf(D)
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.holds, res.asString())
    }

    @Test
    fun relate_all_skipped_elements_keep_the_order_of_the_rest() {
        val res = checkGroupStackWhen(
            "List(Disc(label := 'b') {}, Disc(label := 'a') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})",
            setOf(D)
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val reason = res.ruleCheckFor(SimpleName("GroupStack")).single().notHeld.single().reason!!
        assertTrue(reason.contains("relate all CircleDisc") && reason.contains("cannot be related (in source order)"), reason)
    }

    @Test
    fun relate_all_skipped_element_must_not_be_in_the_target() {
        // towards d the circle 'x' is skipped, so a disc 'x' has no partner: with the deletion switch off (default) it is an extra, allowed;
        // with it on, check is two-directional and the extra makes it fail (David 30 Dec 2026)
        val off = checkGroupStackWhen(
            "List(Disc(label := 'a') {}, Disc(label := 'x') {}, Disc(label := 'b') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})",
            setOf(D)
        )
        assertTrue(off.issues.errors.isEmpty(), off.issues.toString())
        assertTrue(off.holds, off.asString())
        val on = checkGroupStackWhen(
            "List(Disc(label := 'a') {}, Disc(label := 'x') {}, Disc(label := 'b') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})",
            setOf(D), deleteUnmatched = true
        )
        // here 'list' is a 'val' property, so the extra cannot be deleted: it stays, with a warning (recheck4 A6)
        assertTrue(on.holds, on.asString())
        assertTrue(on.issues.warnings.any { it.code?.value == "M2M-130" }, on.issues.toString())
    }

    @Test
    fun relate_all_skipping_depends_on_the_direction() {
        // towards s the discs are the source: none is skipped, and circle 'x' has no source disc: allowed with the switch off, not with it on
        val off = checkGroupStackWhen(
            "List(Disc(label := 'a') {}, Disc(label := 'b') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})",
            setOf(S)
        )
        assertTrue(off.issues.errors.isEmpty(), off.issues.toString())
        assertTrue(off.holds, off.asString())
        val on = checkGroupStackWhen(
            "List(Disc(label := 'a') {}, Disc(label := 'b') {})",
            "Set(Disc(label := 'b') {}, Disc(label := 'a') {})",
            setOf(S), deleteUnmatched = true
        )
        // 'list' is a 'val' property: the extra stays, with a warning (recheck4 A6)
        assertTrue(on.holds, on.asString())
        assertTrue(on.issues.warnings.any { it.code?.value == "M2M-130" }, on.issues.toString())
    }

    @Test
    fun enforce_then_check_relate_all_with_when() {
        val su = Setup(GROUP_STACK_WHEN)
        val group = su.objS("Group(name := 'g') { list := List(Circle(name := 'a') {}, Circle(name := 'x') {}, Circle(name := 'b') {})  set := Set(Circle(name := 'x') {}, Circle(name := 'a') {}, Circle(name := 'b') {}) }")
        val tr = su.interpreter.transform(su.ruleSet, D, emptyMap(), mapOf(S to listOf(group)))
        assertTrue(tr.issues.errors.isEmpty(), tr.issues.toString())
        val stack = tr.targets.single()
        assertEquals(2, su.ogD.getProperty(stack, "list").let { l -> var c = 0; su.ogD.forEachIndexed(l) { _, _ -> c++ }; c })
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(group), D to listOf(stack)), directions = setOf(D))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.holds, res.asString())
    }

    @Test
    fun relate_with_when_not_holding_holds_trivially() {
        val su = Setup(
            """
            top relation CircleDisc {
                domain s c:Circle { name == n  child == cc }
                domain d disc:Disc { label == n  child == dc }
                where { relate Inner { s := cc  d := dc } }
            }
            relation Inner {
                domain s c:Circle { name == m  size == z }
                domain d disc:Disc { label == m  size == z }
                when { m != 'skip' }
            }
            """
        )
        val skipped = su.interpreter.check(
            su.ruleSet,
            mapOf(
                S to listOf(su.objS("Circle(name := 'c') { child := Circle(name := 'skip') { size := '1' } }")),
                D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'other') { size := '2' } }"))
            ),
            directions = setOf(D)
        )
        assertTrue(skipped.issues.errors.isEmpty(), skipped.issues.toString())
        assertTrue(skipped.holds, skipped.asString())

        val notOk = su.interpreter.check(
            su.ruleSet,
            mapOf(
                S to listOf(su.objS("Circle(name := 'c') { child := Circle(name := 'b') { size := '1' } }")),
                D to listOf(su.objD("Disc(label := 'c') { child := Disc(label := 'b') { size := '2' } }"))
            ),
            directions = setOf(D)
        )
        assertTrue(notOk.issues.errors.isEmpty(), notOk.issues.toString())
        assertFalse(notOk.holds, notOk.asString())
    }

    @Test
    fun map_all_skips_elements_whose_when_does_not_hold() {
        val su = Setup(
            """
            top relation GroupStack {
                domain s g:Group { name == n  list == cl }
                domain d st:Stack { label == n  list == dl }
                where { map all CircleDiscMap { s := cl  d := dl } }
            }
            mapping CircleDiscMap {
                domain s c:Circle { name == m }
                domain d disc:Disc := Disc(label := m) {}
                when { m != 'x' }
            }
            """
        )
        val group = su.objS("Group(name := 'g') { list := List(Circle(name := 'a') {}, Circle(name := 'x') {}, Circle(name := 'b') {}) }")
        val stack = su.objD("Stack(label := 'g') { list := List(Disc(label := 'a') {}, Disc(label := 'b') {}) }")
        val res = su.interpreter.check(su.ruleSet, mapOf(S to listOf(group), D to listOf(stack)), directions = setOf(D))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.holds, res.asString())
    }

    // --- TX1 b (David 2026-12-24): a property template whose expression uses a variable that another domain binds ---

    private class CadDb(rules: String) {
        companion object {
            val CAD = TypesDomainSimple.fromString(SimpleName("Cad"), SentenceContextAny(), TypesString("namespace cad\n  import std\n  data Product { val partNumber: String  val mass: String? }")).asm!!
            val DB = TypesDomainSimple.fromString(SimpleName("Db"), SentenceContextAny(), TypesString("namespace db\n  import std\n  data Unit { UNIT_ID: String  MASS_KG: Real? }")).asm!!
            val C = DomainReference("c")
            val D = DomainReference("d")
        }

        val ogC: ObjectGraphAccessorMutator = objectGraphSimpleAsm(CAD, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val ogD: ObjectGraphAccessorMutator = objectGraphSimpleAsm(DB, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val m2m = Agl.m2mTransformDomain(
            M2mTransformString("namespace example\ntransform CadToDb(c:Cad, d:Db) {\n  import-types cad\n  import-types db\n$rules\n}"),
            mapOf(C to CAD, D to DB)
        ).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            assertNotNull(it.asm)
        }
        val interpreter = M2mTransformInterpreterCombined(m2m, mapOf(CAD.name to ogC, DB.name to ogD))

        fun product(partNumber: String, mass: String) =
            ExpressionsInterpreterOverTypedObjectCombined(ogC).evaluateStr(EvaluationContext.of(emptyMap()), "Product() { partNumber := '$partNumber'  mass := '$mass' }")

        fun unit(id: String, massKg: String) =
            ExpressionsInterpreterOverTypedObjectCombined(ogD).evaluateStr(EvaluationContext.of(emptyMap()), "Unit() { UNIT_ID := '$id'  MASS_KG := $massKg }")

        fun check(products: List<TypedObject>, units: List<TypedObject>, direction: DomainReference): M2mCheckResult {
            val res = interpreter.check(m2m.allTransformRuleSet.first(), mapOf(C to products, D to units), directions = setOf(direction))
            assertTrue(res.issues.all.isEmpty(), res.issues.toString())
            return res
        }
    }

    private fun assertSame(rules: String, direction: DomainReference) {
        val su = CadDb(rules)
        val res = su.check(listOf(su.product("A", "12.8 kg")), listOf(su.unit("A", "12.8")), direction)
        assertTrue(res.holds, res.asString())
    }

    @Test
    fun target_template_plain_variable() = assertSame(
        """
        top relation M { pivot id: String
          domain c p: Product { partNumber == id }
          domain d u: Unit { UNIT_ID == id }
        }
        """, CadDb.D
    )

    @Test
    fun target_template_literal() = assertSame(
        """
        top relation M { pivot id: String
          domain c p: Product { partNumber == id }
          domain d u: Unit { UNIT_ID == id  MASS_KG == 12.8 }
        }
        """, CadDb.D
    )

    @Test
    fun target_template_expression_over_source_variable__towards_d() = assertSame(
        """
        top relation M { pivot id: String
          domain c p: Product { partNumber == id }
          domain d u: Unit { UNIT_ID == id + '' }
        }
        """, CadDb.D
    )

    @Test
    fun target_template_expression_over_source_variable__towards_c() = assertSame(
        """
        top relation M { pivot id: String
          domain c p: Product { partNumber == id + '' }
          domain d u: Unit { UNIT_ID == id }
        }
        """, CadDb.C
    )

    @Test
    fun source_template_expression_over_target_variable() = assertSame(
        """
        top relation M { pivot id: String
          domain c p: Product { partNumber == id }
          domain d u: Unit { UNIT_ID == id + '' }
        }
        """, CadDb.C
    )

    private val MASS_TOP = """
        top relation M { pivot id: String
          domain c p: Product { partNumber == id  mass == mt }
          domain d u: Unit { UNIT_ID == id  MASS_KG == mt.removeSuffix(' kg').toReal() }
        }
    """

    @Test
    fun target_template_mass_in_different_forms__holds() {
        assertSame(MASS_TOP, CadDb.D)
        assertSame(MASS_TOP, CadDb.C)
    }

    @Test
    fun target_template_mass_in_different_forms__differs() {
        val su = CadDb(MASS_TOP)
        for (dir in listOf(CadDb.C, CadDb.D)) {
            val res = su.check(listOf(su.product("A", "12.8 kg")), listOf(su.unit("A", "12.5")), dir)
            assertFalse(res.holds, res.asString())
            assertEquals(1, res.ruleCheck.single().notHeld.size, res.asString())
        }
    }

    @Test
    fun source_template_expression__object_without_partner() {
        // towards c, each Unit needs a Product: the expression on the Unit side cannot find 'id' itself, the Product binds it
        val su = CadDb(
            """
            top relation M {
              domain c p: Product { partNumber == id }
              domain d u: Unit { UNIT_ID == id + '' }
            }
            """
        )
        val res = su.check(listOf(su.product("A", "1 kg")), listOf(su.unit("A", "1.0"), su.unit("B", "1.0")), CadDb.C)
        assertFalse(res.holds, res.asString())
        val rc = res.ruleCheck.single()
        assertEquals(2, rc.checked, res.asString())
        assertEquals(1, rc.held.size, res.asString())
        assertEquals("no object in domain 'c' matches: p:Product { partNumber == id }", rc.notHeld.single().reason)
    }

    private val MASS_WHERE = """
        top relation Top { pivot id: String
          domain c p: Product { partNumber == id }
          domain d u: Unit { UNIT_ID == id }
          where { relate M { c := p  d := u } }
        }
        relation M {
          domain c p: Product { partNumber == id  mass == mt }
          domain d u: Unit { UNIT_ID == id + ''  MASS_KG == mt.removeSuffix(' kg').toReal() }
        }
    """

    @Test
    fun where_relation_expression_over_other_domain_variable__holds() {
        assertSame(MASS_WHERE, CadDb.D)
        assertSame(MASS_WHERE, CadDb.C)
    }

    @Test
    fun where_relation_expression_over_other_domain_variable__differs() {
        val su = CadDb(MASS_WHERE)
        for (dir in listOf(CadDb.C, CadDb.D)) {
            val res = su.check(listOf(su.product("A", "12.8 kg")), listOf(su.unit("A", "12.5")), dir)
            assertFalse(res.holds, res.asString())
            val reason = res.ruleCheck.single().notHeld.single().reason ?: ""
            assertTrue(reason.startsWith("partner found by pivot id = 'A' but where 'relate M"), reason)
        }
    }

}
