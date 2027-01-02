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

package net.akehurst.language.documentation

import net.akehurst.language.agl.Agl
import net.akehurst.language.grammar.processor.AglGrammarIssues
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The examples in 5_Documentation/dsl/grammar.md.
 */
class test_Doc_Grammar {

    private companion object {
        fun processor(grammar: String) = Agl.processorFromStringSimple(GrammarString(grammar.trimIndent())).let {
            check(it.issues.errors.isEmpty()) { it.issues.toString() }
            it.processor!!
        }

        /** parse and return the parse tree as text */
        fun tree(grammar: String, sentence: String): String {
            val result = processor(grammar).parse(sentence)
            assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
            return result.sppt!!.toStringAll.trim()
        }

        fun parseError(grammar: String, sentence: String): String =
            processor(grammar).parse(sentence).issues.errors.first().message
    }

    @Test
    fun choice_longest_then_last() {
        // grammar.md: "Choice"
        val grammar = """
            namespace example
            grammar Choice {
                S = a | b ;
                a = 'x' ;
                b = 'x' ;
            }
        """
        assertEquals("S { b { 'x' } }", tree(grammar, "x"))
    }

    @Test
    fun choice_ambiguous() {
        // grammar.md: "Choice"
        val grammar = """
            namespace example
            grammar Choice {
                S = a || b ;
                a = 'x' ;
                b = 'x' ;
            }
        """
        val expected = """
            S|0 {
            a { 'x' } }
            S|1 {
            b { 'x' } }
        """.trimIndent()
        assertEquals(expected, tree(grammar, "x"))
    }

    @Test
    fun multiplicity() {
        // grammar.md: "Lists and multiplicity"
        val grammar = """
            namespace example
            grammar Lists {
                skip leaf WS = "\s+" ;
                S = 'a'2..3 'b'2+ [ 'c' / ',' ]* 'd'? ;
            }
        """
        val p = processor(grammar)
        for (s in listOf("a a b b", "a a a b b b c, c d")) {
            assertTrue(p.parse(s).issues.errors.isEmpty(), s)
        }
        assertTrue(p.parse("a b b").issues.errors.isNotEmpty())
    }

    @Test
    fun lists_greedy() {
        // grammar.md: "Lists are greedy"
        val grammar = """
            namespace example
            grammar Greedy {
                S = 'b' vs oa ;
                vs = v+ ;
                oa = 'a'? ;
                leaf v = "[a-z]" ;
            }
        """
        val expected = """
            S {
              'b'
              vs {
                v : 'a'
                v : 'a'
              }
              oa { <EMPTY> }
            }
        """.trimIndent()
        assertEquals(expected, tree(grammar, "baa"))
    }

    @Test
    fun skip_and_leaf() {
        // grammar.md: "skip and leaf"
        val grammar = """
            namespace example
            grammar Keywords {
                skip leaf WS = "\s+" ;
                S = 'if' ID ;
                leaf ID = "[a-z]+" ;
            }
        """
        assertEquals("Failed to match {<GOAL>} at: if^x", parseError(grammar, "ifx"))
        val expected = """
            S {
              'if'
              WS : ' '
              ID : 'x'
            }
        """.trimIndent()
        assertEquals(expected, tree(grammar, "if x"))
    }

    @Test
    fun references_inside_a_leaf_rule() {
        // grammar.md: "References inside a leaf rule"
        val grammar = """
            namespace example
            grammar LeafRefs {
                skip leaf WS = "\s+" ;
                S = X | T ;
                T = '(' r 'c' ')' ;
                leaf X = r 'c' ;
                r = 'a' 'b' ;
            }
        """
        assertEquals("S { X : 'abc' }", tree(grammar, "abc").replace(Regex("\\s+"), " "))
        assertEquals("Failed to match {<GOAL>} at: ^a b c", parseError(grammar, "a b c"))
        val expected = """
            S { T {
              '('
              WS : ' '
              r {
                'a'
                WS : ' '
                'b'
                WS : ' '
              }
              'c'
              WS : ' '
              ')'
            } }
        """.trimIndent()
        assertEquals(expected, tree(grammar, "( a b c )"))
    }

    @Test
    fun references_inside_a_leaf_rule_cycle() {
        // grammar.md: "References inside a leaf rule"
        val grammar = """
            namespace example
            grammar LeafCycle {
                S = X ;
                leaf X = 'a' y ;
                y = X? 'b' ;
            }
        """
        val errors = Agl.processorFromStringSimple(GrammarString(grammar.trimIndent())).issues.errors
        assertEquals(1, errors.size, errors.toString())
        assertEquals(AglGrammarIssues.GRM_024_LEAF_REFERENCE_CYCLE.code, errors.first().code, errors.toString())
    }

    @Test
    fun skip_not_required() {
        // grammar.md: "Options"
        val grammar = """
            namespace example
            grammar Keywords {
                #skipRequiredBetweenTokens: false
                skip leaf WS = "\s+" ;
                S = 'if' ID ;
                leaf ID = "[a-z]+" ;
            }
        """
        val expected = """
            S {
              'if'
              ID : 'x'
            }
        """.trimIndent()
        assertEquals(expected, tree(grammar, "ifx"))
    }

    @Test
    fun preference() {
        // grammar.md: "Preference rules"
        val grammar = """
            namespace example
            grammar Expr {
                skip leaf WS = "\s+" ;
                E = v | add | div ;
                add = E '+' E ;
                div = E '/' E ;
                leaf v = "[a-z]+" ;

                preference E {
                    add on '+' left
                    div on '/' left
                }
            }
        """
        val expected = """
            E { add {
              E { v : 'a' }
              '+'
              E { div {
                E { v : 'b' }
                '/'
                E { v : 'c' }
              } }
            } }
        """.trimIndent()
        assertEquals(expected, tree(grammar, "a+b/c"))
    }

    private fun flat(grammar: String, sentence: String) = tree(grammar, sentence).replace(Regex("\\s+"), " ")

    @Test
    fun preference_nesting() {
        // grammar.md: "Preference rules", a/b+c and a+b+c
        val grammar = """
            namespace example
            grammar Expr {
                E = v | add | div ;
                add = E '+' E ;
                div = E '/' E ;
                leaf v = "[a-z]+" ;

                preference E {
                    add on '+' left
                    div on '/' left
                }
            }
        """
        assertEquals("E { add { E { div { E { v : 'a' } '/' E { v : 'b' } } } '+' E { v : 'c' } } }", flat(grammar, "a/b+c"))
        assertEquals("E { add { E { add { E { v : 'a' } '+' E { v : 'b' } } } '+' E { v : 'c' } } }", flat(grammar, "a+b+c"))
    }

    @Test
    fun preference_right() {
        // grammar.md: "Preference rules", `right` nests on the right
        val grammar = """
            namespace example
            grammar Expr {
                E = v | pow ;
                pow = E '^' E ;
                leaf v = "[a-z]+" ;

                preference E {
                    pow on '^' right
                }
            }
        """
        assertEquals("E { pow { E { v : 'a' } '^' E { pow { E { v : 'b' } '^' E { v : 'c' } } } } }", flat(grammar, "a^b^c"))
    }

    @Test
    fun preference_none() {
        // grammar.md: "Preference rules", `none` prefers neither nesting: both trees stay and the tree order chooses one
        val grammar = """
            namespace example
            grammar Expr {
                E = v | less ;
                less = E '<' E ;
                leaf v = "[a-z]+" ;

                preference E {
                    less on '<' none
                }
            }
        """
        assertEquals("E { less { E { less { E { v : 'a' } '<' E { v : 'b' } } } '<' E { v : 'c' } } }", flat(grammar, "a<b<c"))
    }

    @Test
    fun preference_list() {
        // grammar.md: "Preference rules", a list alternative stays flat
        val grammar = """
            namespace example
            grammar Expr {
                E = v | add | mul ;
                add = [E / '+']2+ ;
                mul = [E / '*']2+ ;
                leaf v = "[a-z]+" ;

                preference E {
                    add ITEM on '+' left
                    mul ITEM on '*' left
                }
            }
        """
        assertEquals("E { add { E { v : 'a' } '+' E { v : 'b' } '+' E { v : 'c' } } }", flat(grammar, "a+b+c"))
        assertEquals("E { add { E { v : 'a' } '+' E { mul { E { v : 'b' } '*' E { v : 'c' } } } '+' E { v : 'd' } } }", flat(grammar, "a+b*c+d"))
    }

    @Test
    fun preference_dangling_else() {
        // grammar.md: "Preference rules", dangling else
        val grammar = """
            namespace example
            grammar If {
                skip leaf WS = "\s+" ;
                S = v | ifThen | ifThenElse ;
                ifThen = 'if' S 'then' S ;
                ifThenElse = 'if' S 'then' S 'else' S ;
                leaf v = "[a-z]" ;

                preference S {
                    ifThen on 'then' right
                    ifThenElse on 'else' right
                }
            }
        """
        assertEquals(
            "S { ifThen { 'if' WS : ' ' S { v : 'a' WS : ' ' } 'then' WS : ' ' S { ifThenElse { 'if' WS : ' ' S { v : 'b' WS : ' ' } 'then' WS : ' ' S { v : 'c' WS : ' ' } 'else' WS : ' ' S { v : 'd' } } } } }",
            flat(grammar, "if a then if b then c else d")
        )
    }

    @Test
    fun preference_later_line_wins() {
        // grammar.md: "Preference rules", same text: the later line wins
        val grammar = """
            namespace example
            grammar Expr {
                E = v | group | tuple ;
                group = '(' E ')' ;
                tuple = '(' [E / ',']* ')' ;
                leaf v = "[a-z]+" ;

                preference E {
                    group on '(' left
                    tuple on '(' left
                }
            }
        """
        assertEquals("E { tuple { '(' §tuple§sepList1 { E { v : 'a' } } ')' } }", flat(grammar, "(a)"))
    }

    @Test
    fun embedded() {
        // grammar.md: "Embedded grammars"
        val grammar = """
            namespace example
            grammar Numbers {
                skip leaf WS = "\s+" ;
                list = [NUM / ',']+ ;
                leaf NUM = "[0-9]+" ;
            }
            grammar Doc {
                skip leaf WS = "\s+" ;
                doc = 'nums' Numbers::list ';' ;
            }
        """
        val result = processor(grammar).process("nums 1, 2 ;")
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val expected = """
            example.Doc.Doc() { list := List(
              '1',
              '2'
            ) }
        """.trimIndent()
        assertEquals(expected, result.asm!!.asString().trim())
    }

    @Test
    fun extends_and_override() {
        // grammar.md: "Extending a grammar"
        val grammar = """
            namespace example
            grammar Base {
                skip leaf WS = "\s+" ;
                S = item+ ;
                item = 'a' ;
            }
            grammar Ext : Base {
                #defaultGoalRule: S
                override item +=| 'b' ;
            }
        """
        val p = processor(grammar)
        assertTrue(p.parse("a b a").issues.errors.isEmpty())

        val grammar2 = """
            namespace example
            grammar Base {
                skip leaf WS = "\s+" ;
                S = item+ ;
                item = 'a' ;
            }
            grammar Ext : Base {
                #defaultGoalRule: S
                override item = 'b' ;
            }
        """
        val p2 = processor(grammar2)
        assertTrue(p2.parse("b b").issues.errors.isEmpty())
        assertTrue(p2.parse("a").issues.errors.isNotEmpty())
    }

    @Test
    fun rule_used_only_inside_leaves() {
        // grammar.md: "References inside a leaf rule" - a rule used only inside leaves is only text (DP30a)
        val p1 = processor("namespace example\ngrammar G { S = L ; leaf L = D '.' D ; D = \"[0-9]+\" ; }")
        assertEquals(setOf("D"), p1.targetGrammar!!.allResolvedTextOnlyRuleName.map { it.value }.toSet())
        assertTrue(p1.parse("1", Agl.parseOptions { goalRuleName("D") }).issues.errors.isNotEmpty())
        val p2 = processor("namespace example\ngrammar G { S = L D ; leaf L = D '.' D ; D = \"[0-9]+\" ; }")
        assertEquals(emptySet(), p2.targetGrammar!!.allResolvedTextOnlyRuleName)
    }

    @Test
    fun append_to_a_rule_that_is_not_a_choice() {
        // grammar.md: "Extending a grammar" - the inherited rule is one alternative, R$base, with the inherited type (DP27);
        // C has no 'id', so R is the union A.R | B.C (DP29a)
        val grammar = """
            namespace example
            grammar A { skip leaf WS = "\s+" ; S = R ; R = 'a' ID ; leaf ID = "[a-z]+" ; }
            grammar B : A { #defaultGoalRule: S override R +=| C ; C = 'c' ; }
        """
        val p = processor(grammar)
        assertEquals("R\$base | C", p.targetGrammar!!.allResolvedGrammarRule.first { it.name.value == "R" }.rhs.toString())
        assertEquals("S { R { R\$base { 'a' WS : ' ' ID : 'x' } } }", p.parse("a x").sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim())
        val type = p.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("example.B.R")) as UnionType
        assertEquals(listOf("example.A.R", "example.B.C"), type.alternatives.map { it.resolvedDefinition.qualifiedName.value })
    }

    @Test
    fun default_goal_with_only_overrides() {
        // grammar.md: "Extending a grammar" - an override is not the default goal (DP25a), the goal of the base binds to the overriding rules
        val grammar = """
            namespace example
            grammar Base { S = item ; item = 'a' ; }
            grammar Ext : Base {
                override item +=| 'b' ;      // the default goal is still S (Ext's S uses Ext's item)
            }
        """
        val p = processor(grammar)
        assertEquals("S", p.targetGrammar!!.defaultGoalRule!!.name.value)
        assertTrue(p.parse("b").issues.errors.isEmpty(), p.parse("b").issues.toString())
        assertTrue(p.parse("a").issues.errors.isEmpty(), p.parse("a").issues.toString())
    }

    private fun defaultGoalOf(grammars: String): String? =
        processor("namespace example\n" + grammars.trimIndent()).targetGrammar!!.defaultGoalRule?.name?.value

    @Test
    fun default_goal_from_bases__a_base_with_no_goal_does_not_count() {
        // grammar.md: "Extending a grammar" (DP32.16)
        assertEquals("S", defaultGoalOf("""
            grammar A { S = 'a' ; }
            grammar N { skip WS = "[ ]+" ; }
            grammar C : A, N { }
        """))
    }

    @Test
    fun default_goal_from_bases__the_option_of_a_base_is_inherited() {
        assertEquals("T", defaultGoalOf("""
            grammar A { #defaultGoalRule: T S = 'a' ; T = 'b' ; }
            grammar C : A { }
        """))
    }

    @Test
    fun default_goal_from_bases__same_name_agrees() {
        assertEquals("S", defaultGoalOf("""
            grammar A { S = 'a' ; }
            grammar B { S = 'b' ; }
            grammar C : A, B { override S == A.S ; }
        """))
    }

    @Test
    fun default_goal_from_bases__a_base_that_disagrees_inside_is_a_disagreement() {
        assertEquals(null, defaultGoalOf("""
            grammar A { S = 'a' ; }
            grammar B { T = 'b' ; }
            grammar AB : A, B { }
            grammar D : A { }
            grammar C : AB, D { }
        """))
    }

    @Test
    fun default_goal_is_not_an_override() {
        // grammar.md: "Extending a grammar" - the first own rule that is not an override is the default goal (DP25a)
        val grammar = """
            namespace example
            grammar Base { S = item ; item = 'a' ; }
            grammar Ext : Base {
                override item = 'b' | other ;
                other = 'c' ;
            }
        """
        val p = processor(grammar)
        assertEquals("other", p.targetGrammar!!.defaultGoalRule!!.name.value)
        assertTrue(p.parse("c").issues.errors.isEmpty(), p.parse("c").issues.toString())
    }

    @Test
    fun override_substitution() {
        // grammar.md: "Extending a grammar" - '==' picks the rule of one base when inherited via two paths
        val grammar = """
            namespace example
            grammar Base {
                skip leaf WS = "\s+" ;
                S = item+ ;
                item = 'a' ;
            }
            grammar X : Base { override item = 'x' ; }
            grammar Y : Base { override item = 'y' ; }
            grammar Both : X, Y {
                #defaultGoalRule: S
                override item == Y.item ;
            }
        """
        val p = processor(grammar)
        assertTrue(p.parse("y y").issues.errors.isEmpty(), p.parse("y y").issues.toString())
        assertTrue(p.parse("x").issues.errors.isNotEmpty())
    }

    @Test
    fun goal_rule() {
        // grammar.md: "Options"
        val grammar = """
            namespace example
            grammar Goals {
                #defaultGoalRule: two
                one = 'a' ;
                two = 'b' ;
            }
        """
        val p = processor(grammar)
        assertTrue(p.parse("b").issues.errors.isEmpty())
        // any rule can be the goal for one parse
        assertTrue(p.parse("a", Agl.parseOptions { goalRuleName("one") }).issues.errors.isEmpty())
    }
}
