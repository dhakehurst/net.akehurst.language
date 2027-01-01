/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The versions of the nodes on the path from a list item to the list (formal definition, self-nested items and versions) keep every
 * tree of the node: those of every completion, those that arrive later and those through a repetition (break-it B1). The choice is
 * made when the tree is read out, so it is the same for every new parser, for the pre-built automaton and after earlier parses.
 * When two trees differ only in the version of a child, the children's own selected trees decide (break-it A4, Def treeorder).
 */
class test_VersionNodesKeepAlternatives {

    private fun trees(grammarStr: String, sentence: String): Set<String?> {
        val trees = mutableSetOf<String?>()
        fun run(build: Boolean, before: List<String>) {
            val r = Agl.processorFromString<Any, Any>(grammarStr)
            assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
            val p = r.processor!!
            if (build) p.buildFor()
            before.forEach { p.parse(it) }
            val res = p.parse(sentence)
            trees.add(if (res.issues.errors.isEmpty()) res.sppt?.toStringAll?.replace(Regex("\\s+"), " ")?.trim() else null)
        }
        // several new parsers: the result must not depend on the order of a hash set
        repeat(6) { run(false, emptyList()) }
        run(true, emptyList())
        run(false, listOf(sentence + sentence))
        run(true, listOf(sentence.drop(1), sentence + sentence))
        return trees
    }

    private fun g(rules: String) = "namespace test\ngrammar G { $rules Z = ; }"

    @Test
    fun empty_item_holds_the_empty_list_plus() {
        // the first item has a tree only as the empty R2 (as R1 it is R1 again over the same span)
        val t = trees(g("S = E ; E = R2 | R1 ; R1 = E+ ; R2 = [E/'+']* ;"), "+")
        assertEquals(setOf<String?>("S { E { R2 { E { R2 { <EMPTY_LIST> } } '+' E { R2 { <EMPTY_LIST> } } } } }"), t)
    }

    @Test
    fun preference_with_self_nesting_lists() {
        val t = trees(g("S = E 'x' '+' ; E = R1 | R2 ; R1 = [E/'*']* ; R2 = [E/O]+ ; O = '+' | '*' ; preference E { R2 ITEM on '+' left }"), "*++x+")
        assertEquals(
            setOf<String?>(
                // the inner R2 has one non-empty child, so it is not open and no pair refuses it: both trees are admissible and the
                // tree order takes the longer first child
                "S { E { R2 { E { R1 { E { R1 { <EMPTY_LIST> } } '*' E { R2 { E { R1 { <EMPTY_LIST> } } O { '+' } E { R1 { <EMPTY_LIST> } } } } } } O { '+' } E { R1 { <EMPTY_LIST> } } } } 'x' '+' }"
            ), t
        )
    }

    @Test
    fun both_items_take_the_text_bb() {
        val t = trees(g("S = N2* ; N2 = N3 N4 S ; N3 = 'b' | Z ; N4 = 'b' | Z ;"), "bb")
        assertEquals(
            setOf<String?>("S { N2 { N3 { 'b' } N4 { Z { <EMPTY> } } S { <EMPTY_LIST> } } N2 { N3 { 'b' } N4 { Z { <EMPTY> } } S { <EMPTY_LIST> } } }"), t
        )
    }

    @Test
    fun first_child_takes_the_text_bb() {
        val t = trees(g("S = N2* ; N2 = N3 N3 Q ; N3 = 'b' | Z ; Q = S? ;"), "bb")
        assertEquals(
            setOf<String?>("S { N2 { N3 { 'b' } N3 { Z { <EMPTY> } } Q { <EMPTY> } } N2 { N3 { 'b' } N3 { Z { <EMPTY> } } Q { <EMPTY> } } }"), t
        )
    }

    @Test
    fun non_empty_child_first_b() {
        val t = trees(g("S = N3 ; N1 = Z | N3 'b' ; N2 = N3 | N1 N1 N3 ; N3 = N2* ;"), "b")
        assertEquals(setOf<String?>("S { N3 { N2 { N1 { N3 { <EMPTY_LIST> } 'b' } N1 { Z { <EMPTY> } } N3 { <EMPTY_LIST> } } } }"), t)
    }

    @Test
    fun text_in_the_first_child_b() {
        val t = trees(g("S = N2* ; N2 = N3 S N3 S ; N3 = 'b' | Z ;"), "b")
        assertEquals(setOf<String?>("S { N2 { N3 { 'b' } S { <EMPTY_LIST> } N3 { Z { <EMPTY> } } S { <EMPTY_LIST> } } }"), t)
    }

    @Test
    fun inner_list_takes_the_text_first_ab() {
        val t = trees(g("S = N2 N2 ; N2 = 'b' | N3 N3 ; N3 = [S/'a']* ;"), "ab")
        // the inner S after 'a': its first N2 takes the text
        assertEquals(setOf<String?>("S { N2 { N3 { S { N2 { N3 { <EMPTY_LIST> } N3 { <EMPTY_LIST> } } N2 { N3 { <EMPTY_LIST> } N3 { <EMPTY_LIST> } } } 'a' S { N2 { 'b' } N2 { N3 { <EMPTY_LIST> } N3 { <EMPTY_LIST> } } } } N3 { <EMPTY_LIST> } } N2 { N3 { <EMPTY_LIST> } N3 { <EMPTY_LIST> } } }"), t)
    }

    @Test
    fun higher_option_of_the_item_b() {
        val t = trees(g("S = L1 ; A = B | \"b+\" L2 ; B = S | \"b+\" | L4 ; L1 = B 2+ ; L2 = Z ; L4 = A? ;"), "b")
        assertEquals(setOf<String?>("S { L1 { B { L4 { A { \"b+\" : 'b' L2 { Z { <EMPTY> } } } } } B { L4 { <EMPTY> } } } }"), t)
    }

    @Test
    fun children_differ_only_in_version_A4() {
        // the two trees of X differ only in the version of the empty M: M's own choice decides, its higher option L
        val t = trees(g("S = L ; L = [X/',']* ; X = L M | 'a' ; M = Z | L ;"), ",")
        assertEquals(setOf<String?>("S { L { X { L { <EMPTY_LIST> } M { L { <EMPTY_LIST> } } } ',' X { L { <EMPTY_LIST> } M { L { <EMPTY_LIST> } } } } }"), t)
    }
}
