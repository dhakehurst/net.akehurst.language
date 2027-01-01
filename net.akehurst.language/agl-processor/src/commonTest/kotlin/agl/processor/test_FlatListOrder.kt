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
 * The order of list alternatives (formal definition Def treeorder, criterion 1, and Def minempty): the flattest list (fewest self-nested
 * items), then the fewest
 * empty children (items and separators), then the fewest empty items, then the most items, then the longer first child that differs.
 * The terminals are patterns with an infinite language, so they are no keywords (Def kwkey) and only the list order decides.
 * Each tree is the same in every automaton mode and after any parse history.
 */
class test_FlatListOrder {

    private val terminals = """AB = "ab(x)*" ; A = "a(x)*" ; B = "b(x)*" ; C = ",(x)*" ; AA = "aa(x)*" ; Z = ;"""

    private fun tree(rules: String, sentence: String, terminals: String = this.terminals): String {
        val trees = mutableSetOf<String>()
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf(sentence.drop(1), sentence + sentence))) {
                val r = Agl.processorFromString<Any, Any>("namespace test grammar G { $rules $terminals }")
                assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
                val p = r.processor!!
                if (build) p.buildFor()
                before.forEach { p.parse(it) }
                val res = p.parse(sentence)
                assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
                trees.add(res.sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim())
            }
        }
        assertEquals(1, trees.size, trees.joinToString("\n"))
        return trees.first()
    }

    private fun a(t: String) = "A { \"a(x)*\" : '$t' }"
    private fun c() = "C { \",(x)*\" : ',' }"
    private val z = "Z { <EMPTY> }"

    @Test
    fun separated_list_takes_one_longer_item_rather_than_an_empty_separator() {
        assertEquals("S { X { AB { \"ab(x)*\" : 'ab' } } }", tree("S = [X / s]* ; X = AB | A | B | Z ; s = C | Z ;", "ab"))
    }

    @Test
    fun separated_list_with_min_2_takes_the_empty_separator() {
        assertEquals(
            "S { X { ${a("a")} } s { $z } X { B { \"b(x)*\" : 'b' } } }",
            tree("S = [X / s]2+ ; X = AB | A | B | Z ; s = C | Z ;", "ab")
        )
    }

    @Test
    fun separated_list_item_rather_than_two_empty_items() {
        assertEquals("S { X { ${c()} } }", tree("S = [X / C]* ; X = C | Z ;", ","))
    }

    @Test
    fun separated_list_two_items_with_the_empty_separator() {
        assertEquals("S { X { ${c()} } s { $z } X { ${c()} } }", tree("S = [X / s]* ; X = C | Z ; s = C | Z ;", ",,"))
    }

    @Test
    fun separated_list_min_3_of_empty_items() {
        assertEquals(
            "S { X { $z } s { ${c()} } X { $z } s { ${c()} } X { $z } }",
            tree("S = [X / s]3+ ; X = A | Z ; s = C | Z ;", ",,")
        )
    }

    @Test
    fun plain_list_min_3_no_empty_item() {
        assertEquals("S { X { ${a("a")} } X { ${a("a")} } X { ${a("a")} } }", tree("S = X 3+ ; X = A | Z ;", "aaa"))
    }

    @Test
    fun optional_separator_prefers_fewer_longer_items() {
        val aa = "AA { \"aa(x)*\" : 'aa' }"
        assertEquals("S { X { $aa } s { $z } X { $aa } }", tree("S = [X / s]* ; X = A | AA ; s = C | Z ;", "aaaa"))
    }

    @Test
    fun plain_list_prefers_more_items() {
        assertEquals("S { X { ${a("a")} } X { ${a("a")} } X { ${a("a")} } X { ${a("a")} } }", tree("S = X* ; X = A | AA ;", "aaaa"))
    }

    @Test
    fun separated_list_with_empty_separator_no_empty_pair_beyond_min() {
        assertEquals("S { X { ${a("a")} } }", tree("S = [X / s]* ; X = A | Z ; s = Z ;", "a"))
        assertEquals("S { <EMPTY_LIST> }", tree("S = [X / s]* ; X = A | Z ; s = Z ;", ""))
        assertEquals("S { X { ${a("a")} } s { $z } X { $z } }", tree("S = [X / s]2+ ; X = A | Z ; s = Z ;", "a"))
    }

    // Literals are keyword leaves, and the keyword key (Def kwkey) comes before the list order: at the first leaf where two
    // trees differ, the longer literal wins, even where the list order alone would take another tree.
    private fun lit(t: String) = "'$t'"

    @Test
    fun literals_keyword_key_before_the_list_order_separated() {
        assertEquals(
            "S { X { ${lit("ab")} } s { $z } X { $z } }",
            tree("S = [X / s]2+ ; X = 'ab' | 'a' | 'b' | Z ; s = ',' | Z ;", "ab", "Z = ;")
        )
    }

    @Test
    fun literals_keyword_key_before_the_list_order_plain() {
        assertEquals(
            "S { X { ${lit("aa")} } X { ${lit("a")} } X { ${lit("a")} } }",
            tree("S = X* ; X = 'a' | 'aa' ;", "aaaa", "")
        )
    }

    // self-nested items (Def treeorder 1 (a)): an item that is the list again over its text
    private fun e(t: String) = "E { $t }"

    @Test
    fun flat_list_rather_than_a_self_nested_item_through_an_empty_sibling() {
        assertEquals(
            "S { L { ${e(a("a"))} ${c()} ${e(z)} ${c()} ${e(z)} } }",
            tree("S = L ; L = [E / C]2+ ; E = L N | A | Z ; N = Z ;", "a,,")
        )
    }

    @Test
    fun flat_list_rather_than_a_self_nested_item() {
        assertEquals("S { L { ${e(a("a"))} ${c()} ${e(z)} ${c()} ${e(z)} } }", tree("S = L ; L = [E / C]2+ ; E = L | A | Z ;", "a,,"))
    }

    @Test
    fun an_item_that_reads_text_is_not_self_nested() {
        assertEquals("S { L { ${e(a("a"))} ${c()} ${e(c())} } }", tree("S = L ; L = [E / C]2+ ; E = L | A | C | Z ;", "a,,"))
    }

    @Test
    fun bounded_list_nests_only_where_the_flat_list_does_not_fit() {
        assertEquals(
            "S { L { ${e("L { ${e(a("a"))} ${c()} ${e(a("a"))} }")} ${c()} ${e(a("a"))} } }",
            tree("S = L ; L = [E / C]0..2 ; E = L | A ;", "a,a,a")
        )
        assertEquals(
            "S { L { ${e(a("a"))} ${c()} ${e(a("a"))} ${c()} ${e(a("a"))} } }",
            tree("S = L ; L = [E / C]0..3 ; E = L | A ;", "a,a,a")
        )
        assertEquals("S { L { ${e(a("a"))} ${c()} ${e(z)} ${c()} ${e(z)} } }", tree("S = L ; L = [E / C]0..3 ; E = L | A | Z ;", "a,,"))
    }

    @Test
    fun list_as_a_choice_option() {
        assertEquals("S { §S§multi1 { S { ${a("a")} } S { ${a("a")} } S { ${a("a")} } } }", tree("S = A | Z | S 3+ ;", "aaa"))
    }

    @Test
    fun list_whose_item_is_the_list_itself() {
        // every item of L is a node of L, so each item is self-nested and the flattest list is the one with the most items (break-it B6)
        val e = "S { <EMPTY_LIST> }"
        assertEquals("S { $e ${c()} $e ${c()} $e }", tree("S = [S / C]* ;", ",,"))
    }

    @Test
    fun bounded_separated_list_ends_with_an_empty_item_after_a_separator() {
        assertEquals("S { X { ${a("a")} } s { ${c()} } X { $z } }", tree("S = [X / s]2..3 ; X = A | Z ; s = C | Z ;", "a,"))
    }
}
