/**
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.parser.leftcorner.preference

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Faults found in the second review of the parser against its formal definition (January 2027).
 * The tree order of the definition is a function of the set of trees, so the tree must not depend on the order in which
 * the parser meets the alternatives. That order follows hash codes that contain the number of the rule set, so each case is
 * parsed with many new rule sets, with the automaton built on demand and pre-built.
 * The expected trees are those of the definition.
 */
class test_treeChoice_faults {

    private companion object {
        const val PARSERS = 20
    }

    /** every new parser, on demand and pre-built, gives [expected] (null: the sentence is rejected) */
    private fun check(grammar: String, sentence: String, expected: String?) {
        val got = LinkedHashMap<String, Int>()
        for (preBuilt in listOf(false, true)) {
            repeat(PARSERS) {
                val t = GrammarNotation.parse(grammar, sentence, preBuilt)
                val k = "${if (preBuilt) "pre-built" else "on demand"}: $t"
                got[k] = (got[k] ?: 0) + 1
            }
        }
        val wrong = got.filterKeys { it.substringAfter(": ") != expected.toString() }
        assertTrue(wrong.isEmpty(), "'$sentence' expected $expected\n" + got.entries.joinToString("\n") { "  ${it.value} of $PARSERS ${it.key}" })
    }

    // ---- C2-9: a step limit rejects a valid sentence
    @Test
    fun stepLimit_rejects_valid_sentence() {
        val g = "S = E ; E = l0 | 'v' | lp1 | mo | bin ; l0 = [E/'*']{0,-1} ; lp1 = [E/'+']{1,-1} ; bin = E '*' E ; mo = E E ; PREF E { bin on '*' right , mo on 'v' right , l0 on '*' left }"
        val trees = (1..PARSERS).map { GrammarNotation.parse(g, "v*v*v*", it % 2 == 0) }.toSet()
        assertEquals(1, trees.size, "different results: $trees")
        assertTrue(null !in trees, "rejected")
    }

    // ---- C2-10: wrong, random or mode-dependent trees (one cause: choices read stored trees of children)
    @Test
    fun repeated_node_without_preference() = check(
        "S = L0 L2 | L4 ; L0 = [S/'a']{0,-1} ; L2 = 'b'{0,2} ; L4 = S{2,3}", "a",
        "S#0(L0(S#0(L0() L2()) 'a' S#0(L0() L2())) L2())"
    )

    @Test
    fun longest_keyword_wins() = check("S = 'a' | 'aa' | A ; A = <e> | S S", "aa", "S#1('aa')")

    @Test
    fun longest_keyword_wins_over_pattern() = check("S = \"[ab]\" | 'aa' | A ; A = <e> | S S", "aa", "S#1('aa')")

    @Test
    fun keyword_over_pattern_pair() = check("S = E ; E = \"[a-z]\" | 'if' | app | O ; app = E E ; O = E?", "if", "S(E#1('if'))")

    @Test
    fun shorter_first_child_prebuilt() {
        // no expected tree (the definition's set of trees is too large to list here): all parsers must agree
        val g = "S = [N4/'a']{2,2} ; N1 = S{0,1} ; N2 = <e> | N1 N4 S ; N4 = N2 N1"
        val trees = listOf(false, true).flatMap { pre -> (1..PARSERS).map { GrammarNotation.parse(g, "aaaaa", pre) } }.toSet()
        assertEquals(1, trees.size, "different trees:\n" + trees.joinToString("\n"))
    }

    @Test
    fun operand_grouping_random() = check(
        "S = E ; E = 'v' | q | p ; p = E N ; N = E | <e> ; q = E E ; PREF E { q on 'v' right }", "vvvv",
        "S(E#1(q(E#2(p(E#1(q(E#0('v') E#0('v'))) N#0(E#0('v')))) E#0('v'))))"
    )

    @Test
    fun repeated_node_with_preference() = check(
        "S = E ; E = 'v' | R | L ; R = '+' E ; L = E{1,2} ; PREF E { R on '+' left , L on '+' left }", "+v",
        "S(E#1(R('+' E#0('v'))))"
    )

    @Test
    fun later_line_wins() = check(
        "S = E ; E = 'v' | g | t | L ; g = '(' E ')' ; t = '(' E ')' ; L = [E/'+']{1,-1} ; PREF E { t on '(' left , g on '(' left }", "(v)",
        "S(E#1(g('(' E#0('v') ')')))"
    )

    @Test
    fun later_line_wins_inside_list() = check(
        "S = E ; E = 'v' | g | t | L ; g = '(' E ')' ; t = '(' E ')' ; L = [E/'+']{1,-1} ; PREF E { t on '(' left , g on '(' left }", "(v)+v",
        "S(E#3(L(E#1(g('(' E#0('v') ')')) '+' E#0('v'))))"
    )

    @Test
    fun empty_operands() = check(
        "S = E ; E = 'v' | add | app | <e> ; add = E '+' E ; app = E E ; PREF E { add on '+' left , app on '+' left }", "vv+v",
        "S(E#2(app(E#2(app(E#2(app(E#0('v') E#0('v'))) E#1(add(E#3() '+' E#3())))) E#0('v'))))"
    )

    @Test
    fun empty_list_operand() = check(
        "S = E ; r2 = E F ; r3 = E{0,-1} ; E = F | 'v' | r2 ; F = r3 | 'w' ; PREF E { r3 on '+' right }", "vw",
        "S(E#2(r2(E#1('v') F#1('w'))))"
    )

    @Test
    fun flat_separated_list_of_empty_items() = check(
        "S = E ; r1 = [E/OP]{0,-1} ; E = '*' OP | r1 ; OP = '*' ; PREF E { r1 on '*' left }", "**",
        "S(E#1(r1(E#1(r1()) OP('*') E#1(r1()) OP('*') E#1(r1()))))"
    )

    @Test
    fun longer_first_child_with_empties() = check(
        "S = E '*' ; r2 = E C F ; r3 = [E/Q]{0,-1} ; E = F | r2 ; F = r3 | 'w' ; C = 'c' | <e> ; Q = '+'? ; PREF E { r3 on '+' right }", "wcw*",
        "S(E#1(r2(E#1(r2(E#1(r2(E#0(F#0(r3())) C#1() F#1('w'))) C#0('c') F#0(r3()))) C#1() F#1('w'))) '*')"
    )

    @Test
    fun later_option_with_empty_operands_1() = check(
        "S = E '*' ; r1 = E F ; r2 = E C F ; r3 = E{0,-1} ; E = F | 'v' | r2 | r1 ; F = r3 | 'w' ; C = 'c' | <e> ; PREF E { r2 on 'c' left }", "wc*",
        "S(E#2(r2(E#2(r2(E#0(F#0(r3())) C#1() F#1('w'))) C#0('c') F#0(r3()))) '*')"
    )

    @Test
    fun later_option_with_empty_operands_2() = check(
        "S = E '*' ; r1 = E F ; r2 = E C F ; r3 = E{0,-1} ; E = F | 'v' | r2 | r1 ; F = r3 | 'w' ; C = 'c' | <e> ; PREF E { r2 on 'c' left }", "vw*",
        "S(E#2(r2(E#1('v') C#1() F#1('w'))) '*')"
    )

    @Test
    fun later_line_repeats_node() = check(
        "S = E ; E = 'v' | R1 | R4 ; R1 = 'i' E ; R4 = E? ; PREF E { R1 on 'i' left , R4 on 'i' left }", "iv",
        "S(E#1(R1('i' E#0('v'))))"
    )

    @Test
    fun nodes_differing_only_in_marks() = check(
        "S = R1 ';' ; E = 'v' | R1 | R2 ; R1 = E? ; R2 = E E E ; PREF E { R1 on ';' right , R2 on 'v' right }", "vv;",
        "S(R1(E#2(R2(E#0('v') E#0('v') E#1(R1())))) ';')"
    )

    // ---- C2-15 (decided: only rules named in a line are left out of the drops): E is not named, so the drops still make `E E` nest on the left
    @Test
    fun drops_for_rules_not_named() = check(
        "S = E ; E = E E | 'v' | r2 | E '+' E ; r2 = '*' ; PREF E { r2 on '*' left }", "v+vv",
        "S(E#0(E#3(E#1('v') '+' E#1('v')) E#1('v')))"
    )

    // ---- C2-4: later line wins, with the line that ranks the node of each option's best alternative
    @Test
    fun later_line_per_option_1() = check(
        "S = E ; r3 = '+' E ; r4 = '+' E '-' ; E = 'v' | r3 | r4 ; PREF E { r4 on '+' left , r3 on '+' left , r4 on '-' left }", "++v-",
        "S(E#1(r3('+' E#2(r4('+' E#0('v') '-')))))"
    )

    @Test
    fun later_line_per_option_2() = check(
        "S = E ; E = 'v' | bin2 | bin1 ; bin1 = E OP1 E ; OP1 = '+' | '*' ; bin2 = E OP2 E ; OP2 = '+' | '-' ; PREF E { bin1 on '+' left , bin2 on '+' left , bin1 on '*' left }", "v+v",
        "S(E#1(bin2(E#0('v') OP2#0('+') E#0('v'))))"
    )

    @Test
    fun line_that_acts_by_lowering_a_rank() = check(
        "S = E ; r3 = '+' E ; r4 = '+' E '-' ; mul = E '*' E ; E = 'v' | r3 | r4 | mul ; PREF E { r4 on '+' left , r3 on '+' left , r4 on '-' left , mul on '*' left }", "++v-*v",
        "S(E#3(mul(E#2(r4('+' E#1(r3('+' E#0('v'))) '-')) '*' E#0('v'))))"
    )

    // ---- C2-3: operators and operands
    @Test
    fun operator_rule_with_pattern() = check(
        "S = E ; E = 'v' | bin ; bin = E OP E ; OP = '+' | '*' | \"[a-z][a-z]+\" ; PREF E { bin on '+' left , bin on '*' left }", "v+v*v",
        "S(E#1(bin(E#0('v') OP#0('+') E#1(bin(E#0('v') OP#1('*') E#0('v'))))))"
    )

    @Test
    fun operand_with_pattern() = check(
        "S = E ; E = \"[a-z]+\" | pre | bin ; pre = '~' E ; bin = E OP U ; OP = '*' | '-' ; U = \"[a-z]+\" | '-' \"[a-z]+\" ; PREF E { pre on '~' left , bin on '-' left , bin on '*' left }", "~aa*-bb",
        "S(E#1(pre('~' E#2(bin(E#0(\"[a-z]+\") OP#0('*') U#1('-' \"[a-z]+\"))))))"
    )

    // ---- C2-13: the pairs of a list are between its items, never at a separator: the tree with the list at the top is not refused,
    // and of the two trees the option ranked by the later line wins (criterion 2)
    @Test
    fun separator_is_not_an_operand_1() = check(
        "S = E ; E = 'v' | add | H ; add = E '+' E ; H = [X/E]{2,-1} ; X = 'x' | <e> ; PREF E { add on '+' left , H on 'x' left }", "v+vx",
        "S(E#2(H(X#1() E#1(add(E#0('v') '+' E#0('v'))) X#0('x'))))"
    )

    @Test
    fun separator_is_not_an_operand_2() = check(
        "S = E ; E = 'v' | neg | r ; neg = '-' E ; r = [N/E]{2,2} ; N = 'n' | <e> ; PREF E { neg on '-' left , r on 'n' right }", "-vn",
        "S(E#2(r(N#1() E#1(neg('-' E#0('v'))) N#0('n'))))"
    )

    // ---- C2-2: an ambiguous choice shows every option that the preference allows (the rest of the reference tree fixed)
    @Test
    fun ambiguous_choice_shows_options_with_other_marks() = check(
        "S = E ; E = 'v' || neg || add ; neg = '-' E ; add = E '+' E ; PREF E { add on '+' left }", "-v+v",
        "S(E#1(neg('-' E#2(add(E#0('v') '+' E#0('v'))))) E#2(add(E#1(neg('-' E#0('v'))) '+' E#0('v'))))"
    )

    @Test
    fun ambiguous_choice_without_preference() = check(
        "S = E ; E = 'v' || neg || add ; neg = '-' E ; add = E '+' E", "-v+v",
        "S(E#1(neg('-' E#2(add(E#0('v') '+' E#0('v'))))) E#2(add(E#1(neg('-' E#0('v'))) '+' E#0('v'))))"
    )

    // hand-made from the definition (selected forest): at a node of an ambiguous choice, the best tree of each option that the
    // preference allows there, with the rest of the reference tree fixed
    @Test
    fun ambiguous_choice_preference_refuses_one_option_1() = check(
        // add binds tighter: (-v)+v has neg below add at add's first operand, refused; -(v+v) is shown alone
        "S = E ; E = 'v' || neg || add ; neg = '-' E ; add = E '+' E ; PREF E { neg on '-' left , add on '+' left }", "-v+v",
        "S(E#1(neg('-' E#2(add(E#0('v') '+' E#0('v'))))))"
    )

    @Test
    fun ambiguous_choice_preference_refuses_one_option_2() = check(
        // neg binds tighter: -(v+v) has add below neg at neg's operand, refused; (-v)+v is shown alone
        "S = E ; E = 'v' || neg || add ; neg = '-' E ; add = E '+' E ; PREF E { add on '+' left , neg on '-' left }", "-v+v",
        "S(E#2(add(E#1(neg('-' E#0('v'))) '+' E#0('v'))))"
    )

    @Test
    fun ambiguous_choice_two_options_at_the_root() = check(
        "S = E ; E = 'v' || neg || add ; neg = '-' E ; add = E '+' E", "-v+-v",
        "S(E#1(neg('-' E#2(add(E#0('v') '+' E#1(neg('-' E#0('v'))))))) E#2(add(E#1(neg('-' E#0('v'))) '+' E#1(neg('-' E#0('v'))))))"
    )

    @Test
    fun ambiguous_choice_line_for_one_option_only() = check(
        // neg is not named, so no pair involves it: both options stay
        "S = E ; E = 'v' || neg || add ; neg = '-' E ; add = E '+' E ; PREF E { add on '+' left }", "-v+-v",
        "S(E#1(neg('-' E#2(add(E#0('v') '+' E#1(neg('-' E#0('v'))))))) E#2(add(E#1(neg('-' E#0('v'))) '+' E#1(neg('-' E#0('v'))))))"
    )

    @Test
    fun ambiguous_choice_two_options_one_refused() = check(
        // (-v)+(-v) has the first neg below add at add's first operand, refused; in -(v+-v) the inner neg is add's last operand,
        // but neg is not open on the left (its first child is '-'), so no pair
        "S = E ; E = 'v' || neg || add ; neg = '-' E ; add = E '+' E ; PREF E { neg on '-' left , add on '+' left }", "-v+-v",
        "S(E#1(neg('-' E#2(add(E#0('v') '+' E#1(neg('-' E#0('v'))))))))"
    )

    @Test
    fun ambiguous_choice_same_option_twice_shows_one() {
        // v+v+v: both trees begin with the option add, so only the best one of that option is shown, the tree of the priority choice
        val amb = GrammarNotation.parse("S = E ; E = 'v' || add ; add = E '+' E", "v+v+v", false)
        val pri = GrammarNotation.parse("S = E ; E = 'v' | add ; add = E '+' E", "v+v+v", false)
        assertEquals(pri, amb)
        check("S = E ; E = 'v' || add ; add = E '+' E", "v+v+v", pri)
    }

    // ---- must stay as they are (a too wide early drop of nested lists changes them)
    @Test
    fun nested_list_inside_postfix_with_spine_line() = check(
        "S = E ; E = 'v' | L | post | q ; L = [E/'+']{2,-1} ; post = E '!' ; q = E '?' ; PREF E { post<-q on '?' left , L on '+' left }", "v+v+v?!+v",
        "S(E#1(L(E#0('v') '+' E#2(post(E#1(L(E#0('v') '+' E#3(q(E#0('v') '?')))) '!')) '+' E#0('v'))))"
    )

    @Test
    fun nested_list_inside_postfix() = check(
        "S = E ; E = 'v' | L | post ; L = [E/'+']{2,-1} ; post = E '!' ; PREF E { L on '+' left }", "v+v+v!+v",
        "S(E#1(L(E#0('v') '+' E#0('v') '+' E#2(post(E#0('v') '!')) '+' E#0('v'))))"
    )

    // ---- C2-8: the drop (N1) for lists with minimum 2 under condition (M2); the trees stay those of the definition
    @Test
    fun min2_list_drop_keeps_tree() = check(
        "S = E ; E = 'v' | M | post ; post = E 'b' ; M = E{2,-1}", "vvbvbvv",
        "S(E#1(M(E#0('v') E#2(post(E#0('v') 'b')) E#2(post(E#0('v') 'b')) E#0('v') E#0('v'))))"
    )

    @Test
    fun min2_separated_list_drop_keeps_tree() = check(
        "S = E ; E = 'v' | M | g ; g = '(' M ')' ; M = [E/';']{2,-1}", "v;(v;v);v",
        "S(E#1(M(E#0('v') ';' E#2(g('(' M(E#0('v') ';' E#0('v')) ')')) ';' E#0('v'))))"
    )

    @Test
    fun min2_list_with_separator_that_can_be_empty_gets_no_drop() = check(
        // (M2)(i) fails: with the drop the tree would be M(a ; a <e> post(a b)) (example of the definition)
        "S = E ; E = 'a' | post | M ; post = E 'b' ; M = [E/s]{2,-1} ; s = ';' | <e>", "a;aab",
        "S(E#2(M(E#0('a') s#0(';') E#1(post(E#2(M(E#0('a') s#1() E#0('a'))) 'b')))))"
    )

    // ---- C2-14: associativity 'none' selects neither nesting, both trees stay and the tree order chooses one
    @Test
    fun associativity_none() = check(
        "S = E ; E = 'v' | less | add ; less = E '<' E ; add = E '+' E ; PREF E { less on '<' none , add on '+' left }", "v<v+v<v",
        "S(E#1(less(E#1(less(E#0('v') '<' E#2(add(E#0('v') '+' E#0('v'))))) '<' E#0('v'))))"
    )
}

