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
 * Keyword tree choice (default since 4.2.4.10): where two trees for the same text differ, the one that reads a keyword
 * there wins, before the last choice option rule. A keyword is a literal, or a leaf that matches a finite set of texts,
 * that is the longest token at its place in the text.
 */
class test_KeywordTreeChoice {

    private fun parse(grammarStr: String, sentence: String): String {
        val res = Agl.processorFromString<Any, Any>(grammarStr)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val result = res.processor!!.parse(sentence)
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        return result.sppt!!.toStringAll.trim()
    }

    private fun grammar(choice: String, leafB: String = "builtIn = 'int' | 'real' ;") = """
        namespace test
        grammar Test {
            T = $choice ;
            $leafB
            user = NAME ;
            leaf NAME = "[a-z]+" ;
        }
    """.trimIndent()

    @Test
    fun keyword_wins_when_last() = assertEquals("T { builtIn { 'int' } }", parse(grammar("user | builtIn"), "int"))

    @Test
    fun keyword_wins_when_first() = assertEquals("T { builtIn { 'int' } }", parse(grammar("builtIn | user"), "int"))

    @Test
    fun not_a_keyword_when_a_longer_token_matches() = assertEquals("T { user { NAME : 'intx' } }", parse(grammar("builtIn | user"), "intx"))

    @Test
    fun literal_choice_leaf_is_a_keyword() =
        assertEquals("T { builtIn { BI : 'real' } }", parse(grammar("builtIn | user", "builtIn = BI ; leaf BI = 'int' | 'real' ;"), "real"))

    // the keyword conditions use only the terminals of the leaf's own grammar: a wide terminal of an embedded grammar
    // ([^<]+ matches from the space before 'int') must not stop 'int' being a keyword in the outer grammar
    @Test
    fun embedded_grammar_terminals_do_not_count() {
        val grammarStr = """
            namespace test
            grammar Inner {
                S = TEXT ;
                leaf TEXT = "[^<]+" ;
            }
            grammar Outer {
                skip leaf WS = "\s+" ;
                S = 'a' T | '<' Inner::S '>' ;
                T = builtIn | user ;
                builtIn = 'int' | 'real' ;
                user = NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val res = Agl.processorFromString<Any, Any>(grammarStr)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val result = res.processor!!.parse("a int")
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertTrue(result.sppt!!.toStringAll.contains("builtIn { 'int' }"), result.sppt!!.toStringAll)
    }

    // the reading with keywords 'yes' and 'if' and the reading with one long name meet at the growing node of S;
    // the extra ambiguity (condLeave | condFree | condBecomes) makes the same children reach that node again,
    // which must not lose the alternatives kept there for the keyword read-out
    @Test
    fun alternatives_kept_when_same_children_reach_growing_node_again() {
        val grammarStr = """
            namespace test
            grammar Rep {
              skip leaf WS = "\s+" ;
              S = 'begin' expr clause? tail? ;
              tail = 'finally' expr ;
              expr = ref | lit ;
              lit = BOOL ;
              ref = NAME+ ;
              clause = 'if' [cond / 'or']+ ;
              cond = condAfter | condLeave | condFree | condBecomes ;
              condAfter = 'after' expr 'ends' 'if' cond ;
              condLeave = 'leaving' ref 'happens' ;
              condFree = 'leaving' NAME+ 'happens' ;
              condBecomes = 'leaving' expr 'happens' ;
              leaf BOOL = "yes|no" ;
              leaf NAME = "[a-z0-9]+" ;
            }
        """.trimIndent()
        val actual = parse(grammarStr, "begin yes if after x ends if leaving y happens")
        assertTrue(actual.contains("expr { lit {\n    BOOL : 'yes'") && actual.contains("condAfter"), actual)
    }
}
