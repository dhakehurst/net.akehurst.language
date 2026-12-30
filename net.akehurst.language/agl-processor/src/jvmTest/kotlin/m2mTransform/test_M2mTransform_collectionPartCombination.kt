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

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.CollectionCombinationKind
import net.akehurst.language.m2mTransform.api.CollectionTemplate
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformPatternRule
import net.akehurst.language.m2mTransform.api.ObjectTemplate
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestRunner
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Application report (26 Dec 2026): two lists related to one, as+bs <-> cs.
 * The parts of a collection template are combined by ',' (concatenation), '&' (partition/interleave), '|' (union),
 * precedence ',' over '&' over '|' (RL2-RL9, David 26 Dec 2026). A segment given by a 'where' call holds the elements
 * that the called rule's template for that domain matches.
 */
class test_M2mTransform_collectionPartCombination {

    private companion object {
        val TD = TypesDomainSimple.fromString(
            SimpleName("TD"), SentenceContextAny(), TypesString(
                """
                namespace st
                  import std
                  data S { constructor(cmp val as: List<A>, cmp val bs: List<B>) }
                  data A { constructor(val n: String) }
                  data B { constructor(val n: String) }
                  data T { constructor(cmp val cs: List<C>) }
                  data C { constructor(val n: String, val kind: String) }
                  data U { constructor(cmp val cs: Set<C>) }
                """.trimIndent()
            )
        ).asm!!

        fun transform(csTemplate: String, target: String = "T") = """
            namespace st
            transform ST(s: TD, t: TD) {
              top relation S2T {
                domain s x: S { as == as_  bs == bs_ }
                domain t y: $target { cs == $csTemplate }
                where {
                  relate all A2C { s := as_  t := ac }
                  relate all B2C { s := bs_  t := bc }
                }
              }
              relation A2C {
                domain s a: A { n == n }
                domain t c: C { n == n  kind == 'A' }
              }
              relation B2C {
                domain s b: B { n == n }
                domain t c: C { n == n  kind == 'B' }
              }
            }
        """.trimIndent()

        fun s(asN: List<String>, bsN: List<String>) =
            "S(as := List(${asN.joinToString { "A(n := '$it') { }" }}), bs := List(${bsN.joinToString { "B(n := '$it') { }" }})) { }"

        fun c(n: String, kind: String) = "C(n := '$n', kind := '$kind') { }"
        fun t(vararg cs: String, coll: String = "List", target: String = "T") = "$target(cs := $coll(${cs.joinToString()})) { }"

        val S_AB = s(listOf("a"), listOf("b"))
        val T_AB = t(c("a", "A"), c("b", "B"))
    }

    private fun process(transform: String) = Agl.m2mTransformDomain(M2mTransformString(transform), mapOf(DomainReference("s") to TD, DomainReference("t") to TD))

    private fun runTest(transform: String, test: String) {
        val m2m = process(transform).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
            test,
            Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val og = objectGraphSimpleAsm(TD, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val result = M2mTransformTestRunner.run(
            res.asm!!.allTransformTest.single(),
            mapOf(DomainReference("s") to TD, DomainReference("t") to TD),
            mapOf(SimpleName("TD") to og)
        )
        assertTrue(result.passed, result.asString())
    }

    private fun testCases(vararg cases: String) = """
        namespace st
        transform-test TT for ST {
          ${cases.joinToString("\n")}
        }
    """.trimIndent()

    private fun holds(name: String, s: String, t: String) = "test-case $name { domain s := $s  domain t := $t  expect holds }"
    private fun notHolds(name: String, s: String, t: String) = "test-case $name { domain s := $s  domain t := $t  expect not holds }"
    private fun save(name: String, s: String, t: String) = "test-case $name { domain s := $s  expect target t := $t }"
    private fun load(name: String, t: String, s: String) = "test-case $name { domain t := $t  expect target s := $s }"

    @Test
    fun parse_precedence_and_parentheses() {
        val m2m = process(
            """
            namespace st
            transform X(s: TD, t: TD) {
              top relation R {
                domain s x: S { as == [ p:..., q:... & r:... | u:... ] }
                domain t y: T { cs == [ (p2:..., q2:...) & r2:... ] }
              }
            }
            """.trimIndent()
        ).asm!!
        val rule = m2m.allTransformRuleSet.single().rule.single() as M2mTransformPatternRule
        val sAs = ((rule.findOwnedDomainTemplateOrNull(DomainReference("s"))!!.rhs as ObjectTemplate).propertyTemplate.single().rhs as CollectionTemplate)
        val top = assertNotNull(sAs.combination)
        // ((p, q) & r) | u
        assertEquals(CollectionCombinationKind.UNION, top.kind)
        val left = top.part[0] as net.akehurst.language.m2mTransform.api.CollectionPartCombination
        assertEquals(CollectionCombinationKind.INTERLEAVE, left.kind)
        assertEquals(CollectionCombinationKind.CONCATENATION, (left.part[0] as net.akehurst.language.m2mTransform.api.CollectionPartCombination).kind)
        assertEquals(listOf("p", "q", "r", "u"), sAs.gaps.map { it!!.name!!.value })
        val tCs = ((rule.findOwnedDomainTemplateOrNull(DomainReference("t"))!!.rhs as ObjectTemplate).propertyTemplate.single().rhs as CollectionTemplate)
        assertEquals(CollectionCombinationKind.INTERLEAVE, tCs.combination!!.kind)
    }

    @Test
    fun plain_templates_unchanged() {
        val m2m = process(
            """
            namespace st
            transform X(s: TD, t: TD) {
              top relation R {
                domain s x: S { as == [ A { n == 'x' }, a2:A { }  rest:... ] }
                domain t y: T { cs == [ ... C { n == 'y' kind == 'A' } ... ] }
              }
            }
            """.trimIndent()
        ).asm!!
        val rule = m2m.allTransformRuleSet.single().rule.single() as M2mTransformPatternRule
        val sAs = ((rule.findOwnedDomainTemplateOrNull(DomainReference("s"))!!.rhs as ObjectTemplate).propertyTemplate.single().rhs as CollectionTemplate)
        assertEquals(null, sAs.combination)
        assertEquals(2, sAs.elements.size)
        assertEquals(listOf(null, null, "rest"), sAs.gaps.map { it?.name?.value })
    }

    @Test
    fun partition_app_case() {
        runTest(
            transform("[ ac:... & bc:... ]"),
            testCases(
                holds("Holds", S_AB, T_AB),
                save("Save", S_AB, T_AB),
                load("Load", T_AB, S_AB)
            )
        )
    }

    @Test
    fun partition_interleaved_order() {
        val s2 = s(listOf("a1", "a2"), listOf("b1"))
        runTest(
            transform("[ ac:... & bc:... ]"),
            testCases(
                holds("Mixed", s2, t(c("a1", "A"), c("b1", "B"), c("a2", "A"))),
                holds("Blocks", s2, t(c("b1", "B"), c("a1", "A"), c("a2", "A"))),
                // the order within a part is kept
                notHolds("WrongOrder", s2, t(c("a2", "A"), c("b1", "B"), c("a1", "A"))),
                // an element no part matches
                notHolds("Extra", s2, t(c("a1", "A"), c("b1", "B"), c("a2", "A"), c("z", "Z"))),
                load("LoadMixed", t(c("a1", "A"), c("b1", "B"), c("a2", "A")), s2)
            )
        )
    }

    @Test
    fun partition_with_remainder() {
        val s2 = s(listOf("a1"), listOf("b1"))
        runTest(
            transform("[ ac:... & bc:... & ... ]"),
            testCases(
                holds("Extra", s2, t(c("a1", "A"), c("z", "Z"), c("b1", "B"))),
                notHolds("MissingB", s2, t(c("a1", "A"), c("z", "Z")))
            )
        )
    }

    @Test
    fun concatenation() {
        val s2 = s(listOf("a1", "a2"), listOf("b1"))
        runTest(
            transform("[ ac:..., bc:... ]"),
            testCases(
                holds("Blocks", s2, t(c("a1", "A"), c("a2", "A"), c("b1", "B"))),
                notHolds("Mixed", s2, t(c("a1", "A"), c("b1", "B"), c("a2", "A"))),
                notHolds("WrongBlockOrder", s2, t(c("b1", "B"), c("a1", "A"), c("a2", "A"))),
                save("Save", s2, t(c("a1", "A"), c("a2", "A"), c("b1", "B"))),
                load("Load", t(c("a1", "A"), c("a2", "A"), c("b1", "B")), s2)
            )
        )
    }

    @Test
    fun concatenation_with_member() {
        val s2 = s(listOf("a1"), listOf("b1"))
        runTest(
            transform("[ C { n == 'head'  kind == 'H' }, ac:..., bc:... ]"),
            testCases(
                holds("Holds", s2, t(c("head", "H"), c("a1", "A"), c("b1", "B"))),
                notHolds("NoHead", s2, t(c("a1", "A"), c("b1", "B"))),
                save("Save", s2, t(c("head", "H"), c("a1", "A"), c("b1", "B")))
            )
        )
    }

    @Test
    fun partition_on_a_set() {
        val s2 = s(listOf("a1"), listOf("b1"))
        runTest(
            transform("[ ac:... & bc:... ]", target = "U"),
            testCases(
                holds("Holds", s2, t(c("b1", "B"), c("a1", "A"), coll = "Set", target = "U")),
                load("Load", t(c("b1", "B"), c("a1", "A"), coll = "Set", target = "U"), s2)
            )
        )
    }

    @Test
    fun union() {
        val s2 = s(listOf("a1"), listOf("b1"))
        runTest(
            transform("[ ac:... | bc:... ]"),
            testCases(
                holds("Holds", s2, T_AB.replace("'b'", "'b1'").replace("'a'", "'a1'")),
                save("Save", s2, t(c("a1", "A"), c("b1", "B")))
            )
        )
    }

    @Test
    fun static_concatenation_on_set_is_error() {
        val res = process(transform("[ ac:..., bc:... ]", target = "U"))
        assertTrue(res.allIssues.errors.any { it.code?.value == "M2M-042" }, res.allIssues.toString())
    }

    @Test
    fun static_undetermined_split_is_error() {
        val res = process(transform("[ ac:... & bc:... | x:..., y:... ]"))
        assertTrue(res.allIssues.errors.any { it.code?.value == "M2M-043" }, res.allIssues.toString())
    }

    @Test
    fun static_several_remainders_is_error() {
        val res = process(transform("[ ac:... & bc:... & x:... & ... ]"))
        assertTrue(res.allIssues.errors.any { it.code?.value == "M2M-044" }, res.allIssues.toString())
    }

    @Test
    fun static_overlapping_parts_warning() {
        // DP60a: B2C (names starting 'p_') and A2C (kind 'A') can both match some elements, neither all the other matches
        val res = process(transform("[ ac:... & bc:... ]").replace("domain t c: C { n == n  kind == 'B' }", "domain t c: C { n == 'p_' + n }"))
        assertTrue(res.allIssues.warnings.any { it.code?.value == "M2M-045" }, res.allIssues.toString())
        assertTrue(res.allIssues.errors.none { it.code?.value == "M2M-127" }, res.allIssues.toString())
        val ok = process(transform("[ ac:... & bc:... ]"))
        assertTrue(ok.allIssues.none { it.code?.value == "M2M-045" }, ok.allIssues.toString())
    }

    @Test
    fun static_same_guards_is_error() {
        // DP60a, recheck6 F2: both rules accept every C of kind 'A': no split is possible
        val res = process(transform("[ ac:... & bc:... ]").replace("kind == 'B'", "kind == 'A'"))
        assertTrue(res.allIssues.errors.any { it.code?.value == "M2M-127" }, res.allIssues.toString())
        assertTrue(res.allIssues.none { it.code?.value == "M2M-045" }, res.allIssues.toString())
        // also in a ',' group
        val conc = process(transform("[ ac:..., bc:... ]").replace("kind == 'B'", "kind == 'A'"))
        assertTrue(conc.allIssues.errors.any { it.code?.value == "M2M-127" }, conc.allIssues.toString())
        // one accepts every element the other accepts (all C, and C of kind 'A')
        val wider = process(transform("[ ac:... & bc:... ]").replace("domain t c: C { n == n  kind == 'B' }", "domain t c: C { n == n }"))
        assertTrue(wider.allIssues.errors.any { it.code?.value == "M2M-127" }, wider.allIssues.toString())
    }

    @Test
    fun static_segment_given_by_several_calls_is_error() {
        val res = process(transform("[ ac:... & bc:... ]").replace("t := bc", "t := ac"))
        assertTrue(res.allIssues.errors.any { it.code?.value == "M2M-041" }, res.allIssues.toString())
    }

    @Test
    fun runtime_element_in_two_parts() {
        // both rules accept kind 'A' elements with the same name: the element of cs is matched by both parts
        val tr = transform("[ ac:... & bc:... ]").replace("kind == 'B'", "kind == 'A'")
        val m2m = process(tr).asm!!
        val og = objectGraphSimpleAsm(TD, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
            testCases(notHolds("Overlap", s(listOf("a"), listOf("a")), t(c("a", "A")))),
            Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
        val result = M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), mapOf(DomainReference("s") to TD, DomainReference("t") to TD), mapOf(SimpleName("TD") to og))
        // an element in more than one part of '&' is an error (M2M-107), not a relation that does not hold
        assertTrue(result.passed.not(), result.asString())
        assertTrue(result.asString().contains("is matched by more than one part of the template"), result.asString())
    }

    // --- follow-up report (27 Dec 2026): parts told apart by an expression over a variable that the same template binds, and by subrules ---

    private fun transformExpr(sep: String, abstract: Boolean, literal: Boolean = false): String {
        val aName = if (literal) "'A'" else "'p_' + n"
        val bName = if (literal) "'B'" else "'r_' + n"
        val (callA, callB) = if (abstract) Pair("ARule", "BRule") else Pair("A2C", "B2C")
        val abstracts = if (abstract) """
              abstract rule ARule { domain s a: A  domain t c: C }
              abstract rule BRule { domain s b: B  domain t c: C }
        """ else ""
        val ext = if (abstract) Pair(" : ARule", " : BRule") else Pair("", "")
        return """
            namespace st
            transform ST(s: TD, t: TD) {
              top relation S2T {
                domain s x: S { as == as_  bs == bs_ }
                domain t y: T { cs == [ ac:... $sep bc:... ] }
                where {
                  relate all $callA { s := as_  t := ac }
                  relate all $callB { s := bs_  t := bc }
                }
              }
              $abstracts
              relation A2C${ext.first} {
                domain s a: A { n == n }
                domain t c: C { n == $aName  kind == n }
              }
              relation B2C${ext.second} {
                domain s b: B { n == n }
                domain t c: C { n == $bName  kind == n }
              }
            }
        """.trimIndent()
    }

    private fun exprCases(literal: Boolean = false): String {
        val sx = s(listOf("a"), listOf("x"))
        val tx = if (literal) t(c("A", "a"), c("B", "x")) else t(c("p_a", "a"), c("r_x", "x"))
        return testCases(holds("Holds", sx, tx), save("Save", sx, tx), load("Load", tx, sx))
    }

    @Test
    fun parts_told_apart_by_expression_partition() = runTest(transformExpr("&", abstract = false), exprCases())

    @Test
    fun parts_told_apart_by_expression_concatenation() = runTest(transformExpr(",", abstract = false), exprCases())

    @Test
    fun parts_told_apart_by_subrules_literal() = runTest(transformExpr("&", abstract = true, literal = true), exprCases(literal = true))

    @Test
    fun parts_told_apart_by_subrules_expression_partition() = runTest(transformExpr("&", abstract = true), exprCases())

    @Test
    fun parts_told_apart_by_subrules_expression_concatenation() = runTest(transformExpr(",", abstract = true), exprCases())

    @Test
    fun no_overlap_warning_when_parts_told_apart_by_prefix_or_subrules() {
        listOf(
            transformExpr("&", abstract = false), transformExpr("&", abstract = true), transformExpr("&", abstract = true, literal = true)
        ).forEach { tr ->
            val res = process(tr)
            assertTrue(res.allIssues.none { it.code?.value == "M2M-045" }, res.allIssues.toString())
        }
        // the same prefix in both: they may overlap
        val same = process(transformExpr("&", abstract = true).replace("'r_' + n", "'p_' + n"))
        assertTrue(same.allIssues.warnings.any { it.code?.value == "M2M-045" }, same.allIssues.toString())
    }

    // --- follow-up report 2 (27 Dec 2026): a part filled by a mapping that constructs this side (one way only).
    // Only a template claims an element (David 27 Dec 2026): the constructing mapping claims none, a rule the other way may. ---

    private fun transformOneWay(withReverse: Boolean): String {
        val reverse = if (withReverse) """
              mapping C2ALoad : A2CRule {
                domain t c: C { n == m }
                domain s a: A := A(n := m.removePrefix('A2Row_')) { }
                when { m.hasPrefix('A2Row_') }
              }
        """ else ""
        return """
            namespace st
            transform ST(s: TD, t: TD) {
              top relation S2T {
                domain s x: S { as == as_  bs == bs_ }
                domain t y: T { cs == [ ac:... & bc:... ] }
                where {
                  map all A2CRule { s := as_  t := ac }
                  relate all BRule { s := bs_  t := bc }
                }
              }
              abstract rule A2CRule { domain s a: A  domain t c: C }
              mapping A2CSave : A2CRule {
                domain s a: A { n == n }
                domain t c: C := C(n := 'A2Row_' + n, kind := 'A') { }
              }
              $reverse
              abstract rule BRule { domain s b: B  domain t c: C }
              relation B2C : BRule {
                domain s b: B { n == n }
                domain t c: C { n == 'r_' + n  kind == n }
              }
            }
        """.trimIndent()
    }

    @Test
    fun one_way_part_claimed_by_reverse_template_and_when() {
        val sx = s(listOf("a"), listOf("x"))
        val tx = t(c("A2Row_a", "A"), c("r_x", "x"))
        runTest(transformOneWay(withReverse = true), testCases(holds("Holds", sx, tx), save("Save", sx, tx), load("Load", tx, sx)))
    }

    @Test
    fun one_way_part_claimed_by_construction_guard() {
        val sx = s(listOf("a"), listOf("x"))
        val tx = t(c("A2Row_a", "A"), c("r_x", "x"))
        // DP60a (David 30 Dec 2026): the constructing side accepts every C whose kind is the literal 'A' (n is not a literal and accepts),
        // so checking finds the element the mapping made in its part, and the relation holds
        runTest(transformOneWay(withReverse = false), testCases(save("Save", sx, tx), holds("Holds", sx, tx)))
        // an element of kind 'A' whose name starts 'r_' would be accepted by both: not decidable from literals, so a warning; M2M-049 is gone
        val res = process(transformOneWay(withReverse = false))
        assertTrue(res.allIssues.warnings.any { it.code?.value == "M2M-045" }, res.allIssues.toString())
        assertTrue(res.allIssues.none { it.code?.value == "M2M-049" || it.code?.value == "M2M-127" }, res.allIssues.toString())
    }

    @Test
    fun construction_guard_type_and_literals() {
        // a constructing side whose literal differs from the other part's literal is exclusive (no warning) and is split by it
        val tr = transformOneWay(withReverse = false).replace("domain t c: C { n == 'r_' + n  kind == n }", "domain t c: C { n == n  kind == 'B' }")
        val res = process(tr)
        assertTrue(res.allIssues.none { it.code?.value == "M2M-045" || it.code?.value == "M2M-127" }, res.allIssues.toString())
        val sx = s(listOf("a"), listOf("x"))
        val tx = t(c("A2Row_a", "A"), c("x", "B"))
        runTest(tr, testCases(save("Save", sx, tx), holds("Holds", sx, tx), notHolds("NotHolds", sx, t(c("A2Row_a", "C"), c("x", "B")))))
        // a construction without literals accepts every C: it accepts all the other part accepts
        val all = process(tr.replace("C(n := 'A2Row_' + n, kind := 'A')", "C(n := 'A2Row_' + n, kind := n)"))
        assertTrue(all.allIssues.errors.any { it.code?.value == "M2M-127" }, all.allIssues.toString())
    }
}
