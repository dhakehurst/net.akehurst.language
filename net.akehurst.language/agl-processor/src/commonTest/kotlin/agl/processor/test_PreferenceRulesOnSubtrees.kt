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
 * The preference rules on finished subtrees (formal definition, Def refused): each sentence gives the preferred tree, and never fails
 * because of a preference. The tree is the same for a new parser, for the pre-built automaton and after other parses.
 */
class test_PreferenceRulesOnSubtrees {

    private fun g(rules: String, lines: String) = "namespace test\ngrammar G { $rules preference E { $lines } }"

    private fun tree(grammarStr: String, sentence: String): String {
        val trees = mutableSetOf<String>()
        val warm = listOf("v", "v+v", "ivtv")
        for (build in listOf(false, true)) for (before in listOf(emptyList(), warm)) {
            val r = Agl.processorFromString<Any, Any>(grammarStr)
            assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
            val p = r.processor!!
            if (build) p.buildFor()
            before.forEach { p.parse(it) }
            val res = p.parse(sentence)
            assertTrue(res.issues.errors.isEmpty(), "$sentence: ${res.issues}")
            trees.add(res.sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim())
        }
        assertEquals(1, trees.size, trees.joinToString("\n"))
        return trees.first()
    }

    @Test
    fun precedence_and_associativity() {
        val g = g("S = E ; E = 'v' | add | mul ; add = E '+' E ; mul = E '*' E ;", "add on '+' left mul on '*' left")
        assertEquals("S { E { add { E { 'v' } '+' E { mul { E { 'v' } '*' E { 'v' } } } } } }", tree(g, "v+v*v"))
        assertEquals("S { E { add { E { mul { E { 'v' } '*' E { 'v' } } } '+' E { 'v' } } } }", tree(g, "v*v+v"))
        assertEquals("S { E { add { E { add { E { 'v' } '+' E { 'v' } } } '+' E { 'v' } } } }", tree(g, "v+v+v"))
        assertEquals("S { E { mul { E { mul { E { 'v' } '*' E { 'v' } } } '*' E { 'v' } } } }", tree(g, "v*v*v"))
    }

    @Test
    fun operator_inside_longer_alternative() {
        val g = g("S = E ; E = 'v' | neg | low | high ; neg = '-' E ; low = E '+' E 'x' ; high = E '+' E 'y' ;", "low on '+' left neg on '-' left high on '+' left")
        assertEquals("S { E { low { E { neg { '-' E { 'v' } } } '+' E { 'v' } 'x' } } }", tree(g, "-v+vx"))
        assertEquals("S { E { neg { '-' E { high { E { 'v' } '+' E { 'v' } 'y' } } } } }", tree(g, "-v+vy"))
    }

    @Test
    fun postfix_inside_longer_alternative() {
        val g = g("S = E ; E = 'v' | low | post | high ; low = E '+' E ; post = E '!' ; high = E '+' E '!' 'y' ;", "low on '+' left post on '!' left high on '+' left")
        assertEquals("S { E { low { E { 'v' } '+' E { post { E { 'v' } '!' } } } } }", tree(g, "v+v!"))
        assertEquals("S { E { high { E { 'v' } '+' E { 'v' } '!' 'y' } } }", tree(g, "v+v!y"))
    }

    @Test
    fun closed_operand_is_not_compared() {
        val g = g("S = E ; E = 'v' | add | idx ; add = E '+' E ; idx = E '[' E ']' ;", "add on '+' left idx on '[' left")
        assertEquals("S { E { idx { E { 'v' } '[' E { add { E { 'v' } '+' E { 'v' } } } ']' } } }", tree(g, "v[v+v]"))
        assertEquals("S { E { add { E { 'v' } '+' E { idx { E { 'v' } '[' E { 'v' } ']' } } } } }", tree(g, "v+v[v]"))
    }

    @Test
    fun named_alternative_used_directly() {
        val g = g("S = mul ';' ; E = 'v' | add | mul ; add = E '+' E ; mul = E '*' E ;", "add on '+' left mul on '*' left")
        assertEquals("S { mul { E { add { E { 'v' } '+' E { 'v' } } } '*' E { 'v' } } ';' }", tree(g, "v+v*v;"))
        assertEquals("S { mul { E { add { E { mul { E { 'v' } '*' E { 'v' } } } '+' E { 'v' } } } '*' E { 'v' } } ';' }", tree(g, "v*v+v*v;"))
    }

    @Test
    fun optional_end() {
        val g = g("S = E ; E = 'v' | add | mul ; add = E '+' E ; mul = E '*' E C ; C = 'c'? ;", "add on '+' left mul on '*' left")
        assertEquals("S { E { mul { E { 'v' } '*' E { add { E { 'v' } '+' E { 'v' } } } C { 'c' } } } }", tree(g, "v*v+vc"))
        assertEquals("S { E { add { E { mul { E { 'v' } '*' E { 'v' } C { <EMPTY> } } } '+' E { 'v' } } } }", tree(g, "v*v+v"))
        assertEquals("S { E { add { E { 'v' } '+' E { mul { E { 'v' } '*' E { 'v' } C { <EMPTY> } } } } } }", tree(g, "v+v*v"))
    }

    @Test
    fun dangling_else_with_rule_for_then() {
        val g = g("S = E ; E = 'v' | I | J ; I = 'i' E T E ; T = 't' ; J = 'i' E 't' E 'e' E ;", "I on 't' left J on 't', 'e' left")
        assertEquals("S { E { I { 'i' E { 'v' } T { 't' } E { 'v' } } } }", tree(g, "ivtv"))
        assertEquals("S { E { J { 'i' E { 'v' } 't' E { I { 'i' E { 'v' } T { 't' } E { 'v' } } } 'e' E { 'v' } } } }", tree(g, "ivtivtvev"))
    }

    @Test
    fun dangling_else() {
        val g = g("S = E ; E = 'v' | I | J ; I = 'i' E 't' E ; J = 'i' E 't' E 'e' E ;", "I on 't' left J on 't', 'e' left")
        assertEquals("S { E { I { 'i' E { 'v' } 't' E { 'v' } } } }", tree(g, "ivtv"))
        assertEquals("S { E { I { 'i' E { 'v' } 't' E { J { 'i' E { 'v' } 't' E { 'v' } 'e' E { 'v' } } } } } }", tree(g, "ivtivtvev"))
        assertEquals("S { E { J { 'i' E { 'v' } 't' E { 'v' } 'e' E { 'v' } } } }", tree(g, "ivtvev"))
    }

    @Test
    fun dangling_else_with_inner_symbol() {
        val g = g("S = E ; E = 'v' | I | J ; I = 'i' E 't' T ; J = 'i' E 't' T 'e' E ; T = 'v' | I ;", "I on 't' left J on 't', 'e' left")
        assertEquals("S { E { J { 'i' E { 'v' } 't' T { I { 'i' E { 'v' } 't' T { 'v' } } } 'e' E { 'v' } } } }", tree(g, "ivtivtvev"))
        assertEquals("S { E { I { 'i' E { 'v' } 't' T { 'v' } } } }", tree(g, "ivtv"))
    }

    @Test
    fun prefix_keyword_alternative() {
        val g = g("S = E ; E = 'v' | add | ite ; add = E '+' E ; ite = 'i' E 't' E ;", "ite on 'i' left add on '+' left")
        assertEquals("S { E { add { E { 'v' } '+' E { ite { 'i' E { 'v' } 't' E { add { E { 'v' } '+' E { 'v' } } } } } } } }", tree(g, "v+ivtv+v"))
        assertEquals("S { E { ite { 'i' E { 'v' } 't' E { add { E { 'v' } '+' E { 'v' } } } } } }", tree(g, "ivtv+v"))
    }

    @Test
    fun one_alternative_in_two_lines() {
        val g = g("S = E ; E = 'v' | bin ; bin = E OP E ; OP = '+' | '*' ;", "bin on '+' left bin on '*' left")
        assertEquals("S { E { bin { E { 'v' } OP { '+' } E { bin { E { 'v' } OP { '*' } E { 'v' } } } } } }", tree(g, "v+v*v"))
        assertEquals("S { E { bin { E { bin { E { 'v' } OP { '*' } E { 'v' } } } OP { '+' } E { 'v' } } } }", tree(g, "v*v+v"))
    }

    @Test
    fun optional_end_below() {
        val g = g("S = E ; E = 'v' | add | mul ; add = E '+' E ; mul = E '*' E C ; C = 'c'? ;", "add on '+' left mul on '*' left")
        assertEquals("S { E { add { E { mul { E { 'v' } '*' E { 'v' } C { <EMPTY> } } } '+' E { 'v' } } } }", tree(g, "v*v+v"))
    }

    @Test
    fun never_rejects_a_sentence() {
        val g = g("S = H Y 'c' 'd' | K W 'c' 'e' ; H = 'a' ; K = 'a' ; W = Y | Y 'p' 'b' ; Y = 'a' O E C ; C = 'q'? ; E = R1 | 'a' ; R1 = E O E ; O = 'p' | 'm' ;", "R1 on 'p' left Y on 'p' left")
        assertEquals("S { H { 'a' } Y { 'a' O { 'p' } E { R1 { E { R1 { E { 'a' } O { 'm' } E { 'a' } } } O { 'p' } E { 'a' } } } C { <EMPTY> } } 'c' 'd' }", tree(g, "aapamapacd"))
        assertEquals("S { H { 'a' } Y { 'a' O { 'p' } E { R1 { E { 'a' } O { 'p' } E { 'a' } } } C { <EMPTY> } } 'c' 'd' }", tree(g, "aapapacd"))
    }

    @Test
    fun prefix_operator() {
        val g = g("S = E ; E = 'v' | neg | mul ; neg = '-' E ; mul = E '*' E ;", "neg on '-' left mul on '*' left")
        assertEquals("S { E { mul { E { 'v' } '*' E { neg { '-' E { 'v' } } } } } }", tree(g, "v*-v"))
        assertEquals("S { E { neg { '-' E { mul { E { 'v' } '*' E { 'v' } } } } } }", tree(g, "-v*v"))
        assertEquals("S { E { mul { E { 'v' } '*' E { neg { '-' E { mul { E { 'v' } '*' E { 'v' } } } } } } } }", tree(g, "v*-v*v"))
    }
}
