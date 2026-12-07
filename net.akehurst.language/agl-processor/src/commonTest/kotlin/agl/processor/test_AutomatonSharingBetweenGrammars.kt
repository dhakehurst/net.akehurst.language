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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.sppt.api.PathFunction
import net.akehurst.language.sppt.api.SpptDataNodeInfo
import net.akehurst.language.sppt.api.SpptWalker
import net.akehurst.language.sppt.api.TreeData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Grammars of one processor with equal rules share one automaton (Lemma 'Locality of the automaton'),
 * but the trees keep the rules of the grammar parsed (SX3).
 */
class test_AutomatonSharingBetweenGrammars {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Base {
                skip leaf WS = "\s+" ;
                Expr = [Primary / '+']+ ;
                Primary = NUM | '(' Expr ')' ;
                leaf NUM = "[0-9]+" ;
            }
            grammar G1 : Base {
                override Primary = NUM | '(' Expr ')' | ID ;
                leaf ID = "[a-z]+" ;
                Stmt1 = 'one' Expr ;
            }
            grammar G2 : Base {
                override Primary = NUM | '(' Expr ')' | ID ;
                leaf ID = "[a-z]+" ;
                Stmt2 = 'two' Expr ;
            }
            grammar Top {
                skip leaf WS = "\s+" ;
                S = AB+ ;
                AB = A | B ;
                A = One ';' ;
                B = Two ';' ;
                One = G1::Stmt1 ;
                Two = G2::Stmt2 ;
            }
        """.trimIndent()

        fun processor(): LanguageProcessor<*, *> {
            val res = Agl.processorFromStringSimple(GrammarString(grammarStr))
            return res.processor ?: error(res.issues.toString())
        }

        fun ruleSet(p: LanguageProcessor<*, *>, name: String) = p.ruleSets["test.$name"] as RuntimeRuleSet

        /** the rule set number of the rule of every node, with the name of the grammar whose tree it is in */
        class RuleSetsWalker : SpptWalker {
            val ruleSetsSeen = mutableListOf<Pair<String, Int>>()
            override fun beginTree() {}
            override fun endTree() {}
            override fun skip(skipData: TreeData) {}
            override fun leaf(nodeInfo: SpptDataNodeInfo) = add(nodeInfo)
            override fun beginBranch(nodeInfo: SpptDataNodeInfo) = add(nodeInfo)
            override fun endBranch(nodeInfo: SpptDataNodeInfo) {}
            override fun beginEmbedded(nodeInfo: SpptDataNodeInfo) = add(nodeInfo)
            override fun endEmbedded(nodeInfo: SpptDataNodeInfo) {}
            override fun treeError(msg: String, path: PathFunction) = error(msg)
            private fun add(nodeInfo: SpptDataNodeInfo) {
                val r = nodeInfo.node.rule as RuntimeRule
                ruleSetsSeen.add(Pair(r.tag, r.ruleSetNumber))
            }
        }
    }

    @Test
    fun extending_grammars_with_equal_rules_share_a_canonical_rule_set() {
        val p = processor()
        val g1 = ruleSet(p, "G1")
        val g2 = ruleSet(p, "G2")
        assertNotNull(g1.family)
        assertNotNull(g2.family)
        assertSame(g1.family!!.canonical, g2.family!!.canonical)
        // Base has another Primary, so nothing above the terminals is equal; Top has no rule equal to another grammar's
        assertNull(ruleSet(p, "Base").family)
        assertNull(ruleSet(p, "Top").family)
    }

    @Test
    fun trees_have_the_rules_of_the_grammar_parsed() {
        val p = processor()
        val res = p.parse("one 1+a; two (b+2);")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val canonical = ruleSet(p, "G1").family!!.canonical
        val sppt = res.sppt!!
        val w = RuleSetsWalker()
        sppt.traverseTreeDepthFirst(w, false)
        assertTrue(w.ruleSetsSeen.none { it.second == canonical.number }, "canonical rules in the tree: ${w.ruleSetsSeen.filter { it.second == canonical.number }}")
        val g1 = ruleSet(p, "G1").number
        val g2 = ruleSet(p, "G2").number
        assertEquals(setOf(g1), w.ruleSetsSeen.filter { it.first == "Stmt1" }.map { it.second }.toSet())
        assertEquals(setOf(g2), w.ruleSetsSeen.filter { it.first == "Stmt2" }.map { it.second }.toSet())
        // the shared rules are in the tree of each grammar with that grammar's rule
        assertEquals(setOf(g1, g2), w.ruleSetsSeen.filter { it.first == "Primary" }.map { it.second }.toSet())
        assertEquals(setOf(g1, g2), w.ruleSetsSeen.filter { it.first == "ID" }.map { it.second }.toSet())
    }

    @Test
    fun the_shared_rules_of_two_embedded_grammars_have_one_set_of_states() {
        val p = processor()
        p.parse("one 1+a; two (b+2);")
        val g1 = ruleSet(p, "G1")
        val g2 = ruleSet(p, "G2")
        val ss1 = g1.fetchStateSetFor(g1.findRuntimeRule("Stmt1"), AutomatonKind.LOOKAHEAD_1)
        val ss2 = g2.fetchStateSetFor(g2.findRuntimeRule("Stmt2"), AutomatonKind.LOOKAHEAD_1)
        assertSame(ss1.core, ss2.core)
    }

    @Test
    fun expected_terminals_after_shared_rules() {
        val p = processor()
        val res = p.parse("one 1 + ")
        assertTrue(res.issues.errors.isNotEmpty())
        val exp = res.issues.errors.first().data as Set<*>
        assertEquals(setOf("NUM", "'('", "ID"), exp.map { it.toString() }.toSet())
    }

    @Test
    fun expected_terminals_are_ordered_by_the_rules_of_the_grammar_parsed() {
        // H2 has the same rules as H1, but numbered in another order (leaves declared first);
        // the expected terminals of a parse error are in the order of H2's own rules, as without sharing
        val grammars = """
            namespace test
            grammar H1 {
                skip leaf WS = "\s+" ;
                S = Primary+ ;
                Primary = NUM | '(' S ')' | ID ;
                leaf NUM = "[0-9]+" ;
                leaf ID = "[a-z]+" ;
            }
            grammar H2 {
                leaf ID = "[a-z]+" ;
                leaf NUM = "[0-9]+" ;
                skip leaf WS = "\s+" ;
                S = Primary+ ;
                Primary = NUM | '(' S ')' | ID ;
            }
            grammar Top {
                skip leaf WS = "\s+" ;
                T = 'h1' H1::S ';' 'h2' H2::S ';' ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammars))
        val p = res.processor ?: error(res.issues.toString())
        val h2 = ruleSet(p, "H2")
        assertNotNull(h2.family)
        val pr = p.parse("h1 1 (a) ; h2 2 ( ;")
        assertTrue(pr.issues.errors.isNotEmpty())
        val exp = (pr.issues.errors.first().data as Set<*>).map { it.toString() }
        assertEquals(exp.sortedBy { tag -> h2.runtimeRules.first { it.tag == tag }.number }, exp)
    }

    @Test
    fun error_in_an_embedded_grammar_that_shares_rules_with_the_embedding_grammar() {
        // E and the embedding grammar O have equal rules (one family); the error inside the embedded S is reported
        // on the spine of O (rule T, which E does not have) with the expected terminals of E
        val grammars = """
            namespace test
            grammar E {
                skip leaf WS = "\s+" ;
                S = Primary+ ;
                Primary = NUM | '(' S ')' ;
                leaf NUM = "[0-9]+" ;
            }
            grammar O {
                skip leaf WS = "\s+" ;
                T = 'h' E::S ';' S ;
                S = Primary+ ;
                Primary = NUM | '(' S ')' ;
                leaf NUM = "[0-9]+" ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammars))
        val p = res.processor ?: error(res.issues.toString())
        assertNotNull(ruleSet(p, "E").family)
        assertSame(ruleSet(p, "E").family!!.canonical, ruleSet(p, "O").family!!.canonical)
        val pr = p.parse("h 1 ( ; 2", Agl.parseOptions { goalRuleName("T") })
        assertTrue(pr.issues.errors.isNotEmpty(), pr.issues.toString())
        val exp = (pr.issues.errors.first().data as Set<*>).map { it.toString() }
        assertEquals(setOf("NUM", "'('"), exp.toSet())
    }

    @Test
    fun expectedAt_spines_have_the_rules_of_the_grammar_parsed() {
        val p = processor()
        val canonical = ruleSet(p, "G1").family!!.canonical
        val res = p.parser!!.expectedAt("one 1 + ", 8, Agl.parseOptions { goalRuleName("S") })
        assertTrue(res.spines.isNotEmpty())
        val rules = res.spines.flatMap { sp -> sp.elements.map { it.rule as RuntimeRule } + sp.expectedNextTerminals.map { it as RuntimeRule } }
        assertTrue(rules.none { it.ruleSetNumber == canonical.number }, "canonical rules in the spines: ${rules.filter { it.ruleSetNumber == canonical.number }}")
        assertEquals(setOf("NUM", "'('", "ID"), res.spines.flatMap { it.expectedNextTerminals }.map { it.tag }.toSet())
    }
}
