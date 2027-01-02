/*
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

package net.akehurst.language.documentation

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.grammar.processor.AglGrammarIssues
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.api.LanguageIssueKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** the examples of 5_Documentation/issues/grammar.md: each raises its code */
class test_Doc_GrammarIssues {

    private companion object {
        fun issuesOf(rules: String): List<LanguageIssue> {
            val grammar = "namespace test\ngrammar Test {\n${rules.trimIndent()}\n}"
            return Agl.processorFromStringSimple(GrammarString(grammar)).issues.all.toList()
        }

        fun assertRaises(definition: LanguageIssueDefinition, rules: String) {
            val issues = issuesOf(rules)
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }

        fun tree(rules: String, sentence: String): String {
            val grammar = "namespace test\ngrammar Test {\n${rules.trimIndent()}\n}"
            val result = Agl.processorFromStringSimple(GrammarString(grammar)).processor!!.parse(sentence)
            assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
            return result.sppt!!.toStringAll.trim()
        }
    }

    @Test
    fun GRM_002() {
        val grammar = "namespace test\ngrammar Ext : Bse {\n    S = 'a' ;\n}"
        val issues = Agl.processorFromStringSimple(GrammarString(grammar)).issues.all
        assertTrue(issues.any { it.code == AglGrammarIssues.GRM_002_GRAMMAR_NOT_FOUND.code }, issues.joinToString("\n"))
    }

    @Test
    fun GRM_003() = assertRaises(AglGrammarIssues.GRM_003_SCANNER_OPTION, "#scanner: Fast\nS = 'a' ;")

    @Test
    fun GRM_004() = assertRaises(AglGrammarIssues.GRM_004_REGEX_ENGINE_OPTION, "#regexEngine: Fast\nS = 'a' ;")

    @Test
    fun GRM_005() {
        assertRaises(AglGrammarIssues.GRM_005_LEAF_CHOICE_FIRST_MATCH, """leaf NUM = "[0-9]+" | "[0-9]+\.[0-9]+" ;""")
    }

    @Test
    fun GRM_006() = assertRaises(AglGrammarIssues.GRM_006_LEAF_MATCHES_EMPTY, "S = 'a' E 'b' ;\nleaf E = 'x'? ;")

    @Test
    fun GRM_007() = assertRaises(AglGrammarIssues.GRM_007_PATTERN_MATCHES_EMPTY, "S = 'a' \"[0-9]*\" 'b' ;")

    @Test
    fun GRM_008() = assertRaises(AglGrammarIssues.GRM_008_UNREACHABLE_AFTER_LIST, "S = v* oa ;\noa = 'a'? ;\nleaf v = \"[a-z]\" ;")

    @Test
    fun GRM_009_withdrawn() {
        val g = "S = [A / C]* ;\nA = 'a'? ;\nC = ','? ;"
        val issues = issuesOf(g)
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_009_SEPARATED_LIST_INFINITE_TREES.code }, issues.joinToString("\n"))
        assertEquals("S { <EMPTY_LIST> }", tree(g, "").replace(Regex("\\s+"), " "))
    }

    @Test
    fun GRM_010_withdrawn() {
        val issues = issuesOf("S = A* ;\nA = 'a'? ;")
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_010_LIST_INFINITE_TREES.code }, issues.joinToString("\n"))
        assertEquals("S { <EMPTY_LIST> }", tree("S = A* ;\nA = 'a'? ;", "").replace(Regex("\\s+"), " "))
    }

    @Test
    fun GRM_011() = assertRaises(AglGrammarIssues.GRM_011_UNIT_CYCLE, "A = B | 'a' ;\nB = A ;")

    @Test
    fun GRM_012() = assertRaises(AglGrammarIssues.GRM_012_RULE_NEVER_MATCHES, "S = L ;\nL = '(' L ')' ;")

    @Test
    fun GRM_013() = assertRaises(AglGrammarIssues.GRM_013_RULE_NOT_USED, "S = 'a' ;\nX = 'x' ;")

    @Test
    fun GRM_015() = assertRaises(AglGrammarIssues.GRM_015_DUPLICATE_RULE, "S = 'a' ;\nS = 'b' ;")

    @Test
    fun GRM_016() = assertRaises(AglGrammarIssues.GRM_016_LIST_MAX_ZERO, "S = 'b' 'a'0 ;")

    @Test
    fun GRM_017() = assertRaises(AglGrammarIssues.GRM_017_RULE_NOT_FOUND, "S = X ;")

    @Test
    fun GRM_018() = assertRaises(AglGrammarIssues.GRM_018_INVALID_PATTERN, "leaf X = \"a(b\" ;")

    @Test
    fun GRM_014() = assertRaises(AglGrammarIssues.GRM_014_OVERRIDE_NOTHING, "S = 'a' ;\noverride X = 'x' ;")

    @Test
    fun GRM_019() = assertRaises(AglGrammarIssues.GRM_019_PREFERENCE_TERMINAL_NOT_USED, "E = v | add ;\nadd = E '+' E ;\nleaf v = \"[a-z]+\" ;\npreference E {\n    add on '*' left\n}")

    @Test
    fun GRM_020() = assertRaises(AglGrammarIssues.GRM_020_PREFERENCE_ON_RULE, "E = v | add ;\nadd = E '+' E ;\nleaf v = \"[a-z]+\" ;\npreference E {\n    add on PLUS left\n}")

    @Test
    fun GRM_021() = assertRaises(AglGrammarIssues.GRM_021_PREFERENCE_RULE_NOT_FOUND, "E = v | add ;\nadd = E '+' E ;\nleaf v = \"[a-z]+\" ;\npreference E {\n    addd on '+' left\n}")

    @Test
    fun GRM_022() = assertRaises(AglGrammarIssues.GRM_022_PREFERENCE_OPTION_INDICATOR, "E = v | add ;\nadd = [E / '+']2+ ;\nleaf v = \"[a-z]+\" ;\npreference E {\n    add on '+' left\n}")

    @Test
    fun GRM_026() = assertRaises(
        AglGrammarIssues.GRM_026_PREFERENCE_SPINE_TOO_LONG,
        "E = v | infix | prefix | grp ;\ninfix = E '+' E ;\nprefix = '-' E ;\ngrp = '(' E ')' ;\nleaf v = \"[a-z]+\" ;\npreference E {\n    grp <- infix <- prefix on '-' right\n}"
    )

    private val prefCodes = listOf(
        AglGrammarIssues.GRM_042_PREFERENCE_LINES_DIFFER, AglGrammarIssues.GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE, AglGrammarIssues.GRM_044_PREFERENCE_ASSOCIATIVITY_DIFFERS,
        AglGrammarIssues.GRM_045_PREFERENCE_ORDER_CYCLE, AglGrammarIssues.GRM_046_PREFERENCE_LINE_NO_EFFECT
    ).map { it.code }

    @Test
    fun GRM_042() = assertRaises(
        AglGrammarIssues.GRM_042_PREFERENCE_LINES_DIFFER,
        "S = E ;\nE = T ;\nT = v | bin ;\nbin = E OP T ;\nOP = '+' | '^' ;\nleaf v = \"[a-z]+\" ;\n" +
                "preference E {\n    bin on '+' left\n    bin on '^' right\n}\npreference T {\n    bin on '+', '^' left\n}"
    )

    @Test
    fun GRM_043() = assertRaises(
        AglGrammarIssues.GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE,
        "E = v | post | neg ;\npost = E '!' ;\nneg = '-' E ;\nleaf v = \"[a-z]+\" ;\n" +
                "preference E {\n    post <- neg on '-' left\n    post on '!' left\n    neg on '-' left\n}"
    )

    @Test
    fun GRM_043_same_parent_is_fine() {
        val issues = issuesOf(
            "E = v | post | neg | inv ;\npost = E '!' ;\nneg = '-' E ;\ninv = '~' E ;\nleaf v = \"[a-z]+\" ;\n" +
                    "preference E {\n    post <- neg on '-' left\n    post <- inv on '~' left\n    post on '!' left\n}"
        )
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE.code }, issues.joinToString("\n"))
    }

    @Test
    fun GRM_043_same_line_without_spine_in_another_block_is_fine() {
        // the same rule and operators without the spine in another block is the same line (Def prefrule)
        val base = "S = E ;\nE = T ;\nT = v | post | neg ;\npost = E '!' ;\nneg = '-' T ;\nleaf v = \"[a-z]+\" ;\n"
        val issues = issuesOf(
            base + "preference T {\n    post <- neg on '-' left\n    post on '!' left\n}\npreference E {\n    neg on '-' left\n    post on '!' left\n}"
        )
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE.code }, issues.joinToString("\n"))
        // but not in the block of the spine line, nor with other operators in another block
        assertRaises(
            AglGrammarIssues.GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE,
            base + "preference T {\n    post <- neg on '-' left\n    neg on '-' left\n    post on '!' left\n}"
        )
        assertRaises(
            AglGrammarIssues.GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE,
            base + "preference T {\n    post <- neg on '-' left\n    post on '!' left\n}\npreference E {\n    neg on '!' left\n    post on '!' left\n}"
        )
    }

    @Test
    fun GRM_044() = assertRaises(
        AglGrammarIssues.GRM_044_PREFERENCE_ASSOCIATIVITY_DIFFERS,
        "S = E ;\nE = T ;\nT = v | add ;\nadd = E '+' T ;\nleaf v = \"[a-z]+\" ;\n" +
                "preference E {\n    add on '+' left\n}\npreference T {\n    add on '+' right\n}"
    )

    @Test
    fun GRM_045() = assertRaises(
        AglGrammarIssues.GRM_045_PREFERENCE_ORDER_CYCLE,
        "S = E ;\nE = T ;\nT = v | add | mul ;\nadd = E '+' T ;\nmul = T '*' T ;\nleaf v = \"[a-z]+\" ;\n" +
                "preference E {\n    mul on '*' left\n    add on '+' left\n}\npreference T {\n    add on '+' left\n    mul on '*' left\n}"
    )

    @Test
    fun GRM_046() {
        val issues = issuesOf(
            // grp is not an alternative of E and is closed on both sides: it is never in a pair and never wins over another alternative of E
            "S = E | grp ;\ngrp = '[' E ']' ;\nE = v | add ;\nadd = E '+' E ;\nleaf v = \"[a-z]+\" ;\n" +
                    "preference E {\n    grp on '[' left\n    add on '+' left\n}"
        )
        val found = issues.filter { it.code == AglGrammarIssues.GRM_046_PREFERENCE_LINE_NO_EFFECT.code }
        assertEquals(1, found.size, issues.joinToString("\n"))
        assertTrue(found[0].message.contains("grp"), found[0].message)
        assertEquals(AglGrammarIssues.GRM_046_PREFERENCE_LINE_NO_EFFECT.hint, found[0].hint)
    }

    @Test
    fun GRM_046_not_for_dangling_else() {
        val issues = issuesOf(
            "S = v | ifThen | ifThenElse ;\nifThen = 'if' S 'then' S ;\nifThenElse = 'if' S 'then' S 'else' S ;\nleaf v = \"[a-z]+\" ;\n" +
                    "preference S {\n    ifThen on 'then' right\n    ifThenElse on 'else' right\n}"
        )
        assertTrue(issues.none { it.code in prefCodes }, issues.joinToString("\n"))
    }

    @Test
    fun GRM_046_not_for_later_line_wins() {
        // the tuple line decides that (a) is a tuple, so it has an effect; the group line ranks the alternative group, which may read
        // the same text as tuple, so it gets no warning either (formal definition, Def prefblocks: the check is by first characters
        // and does not compare the ranks; without the group line (a) is still a tuple, so the warning errs towards silence here)
        val issues = issuesOf(
            "E = v | group | tuple ;\ngroup = '(' E ')' ;\ntuple = '(' [E / ',']* ')' ;\nleaf v = \"[a-z]+\" ;\n" +
                    "preference E {\n    group on '(' left\n    tuple on '(' left\n}"
        )
        assertTrue(issues.none { it.code in prefCodes }, issues.joinToString("\n"))
        // without the group line, nothing is reported
        val issues2 = issuesOf(
            "E = v | group | tuple ;\ngroup = '(' E ')' ;\ntuple = '(' [E / ',']* ')' ;\nleaf v = \"[a-z]+\" ;\n" +
                    "preference E {\n    tuple on '(' left\n}"
        )
        assertTrue(issues2.none { it.code in prefCodes }, issues2.joinToString("\n"))
    }

    @Test
    fun GRM_027() = assertRaises(AglGrammarIssues.GRM_027_EMBEDDING_CYCLE, "S = Test::S 'x' | 'b' ;")

    @Test
    fun GRM_024() {
        assertRaises(AglGrammarIssues.GRM_024_LEAF_REFERENCE_CYCLE, "S = X ;\nleaf X = 'a' X? ;")
        assertRaises(AglGrammarIssues.GRM_024_LEAF_REFERENCE_CYCLE, "S = X ;\nleaf X = 'a' y ;\ny = X? 'b' ;")
    }

    @Test
    fun GRM_025() {
        val grammar = "namespace test\ngrammar G { S = 'a' ; }\ngrammar G { S = 'b' ; }"
        val issues = Agl.processorFromStringSimple(GrammarString(grammar)).issues.all
        val found = issues.filter { it.code == AglGrammarIssues.GRM_025_DUPLICATE_GRAMMAR.code }
        assertTrue(found.isNotEmpty(), issues.joinToString("\n"))
        found.forEach { assertEquals(AglGrammarIssues.GRM_025_DUPLICATE_GRAMMAR.hint, it.hint) }
    }

    @Test
    fun GRM_005_first_match() {
        // grammar.md GRM-005: the first alternative that matches is taken
        assertEquals("S { NUM : '1' }", tree("S = NUM ;\nleaf NUM = \"[0-9]+\" | \"[0-9]+\\.[0-9]+\" ;", "1"))
        assertEquals("S { NUM : '1.5' }", tree("S = NUM ;\nleaf NUM = \"[0-9]+\\.[0-9]+\" | \"[0-9]+\" ;", "1.5"))
    }

    @Test
    fun GRM_005_literals_longest() {
        // grammar.md GRM-005: for literals the longest wins whatever the order
        assertEquals("S { OP : '<=' }", tree("S = OP ;\nleaf OP = '<' | '<=' ;", "<="))
    }

    @Test
    fun GRM_006_empty_never_matched() {
        // grammar.md GRM-006: "ab" does not parse
        val grammar = "namespace test\ngrammar Test {\nS = 'a' E 'b' ;\nleaf E = 'x'? ;\n}"
        val result = Agl.processorFromStringSimple(GrammarString(grammar)).processor!!.parse("ab")
        assertTrue(result.issues.errors.isNotEmpty())
        assertEquals("S {\n  'a'\n  E : 'x'\n  'b'\n}", tree("S = 'a' E 'b' ;\nleaf E = 'x'? ;", "axb"))
    }

    private fun issuesOfGrammars(grammars: String): List<LanguageIssue> =
        Agl.processorFromStringSimple(GrammarString("namespace test\n${grammars.trimIndent()}")).issues.all.toList()

    private fun assertRaisesInGrammars(definition: LanguageIssueDefinition, grammars: String) {
        val issues = issuesOfGrammars(grammars)
        val found = issues.filter { it.code == definition.code }
        if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
        found.forEach { assertEquals(definition.hint, it.hint) }
    }

    @Test
    fun GRM_028() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_028_APPEND_TO_CONFLICT,
        "grammar A { S = R ; R = 'a' ; }\ngrammar B { S2 = R ; R = 'b' ; }\ngrammar C : A, B { override R +=| 'c' ; }"
    )

    @Test
    fun GRM_029() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_029_OVERRIDE_CHANGES_MARKERS,
        "grammar A { skip WS = \"\\s+\" ; S = 'a' 'b' ; }\ngrammar B : A { override WS = \"[ \\t]+\" ; }"
    )

    @Test
    fun GRM_029_markers_kept() {
        val issues = issuesOfGrammars("grammar A { skip WS = \"\\s+\" ; S = 'a' 'b' ; }\ngrammar B : A { override skip WS = \"[ \\t]+\" ; }")
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_029_OVERRIDE_CHANGES_MARKERS.code }, issues.joinToString("\n"))
    }

    @Test
    fun GRM_030() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_030_OVERRIDE_MARKER_DIFFERS,
        "grammar A { S = 'a' R ; R = 'b' ; }\ngrammar B : A { override leaf R +=| 'c' ; }"
    )

    @Test
    fun GRM_031() = assertRaisesInGrammars(AglGrammarIssues.GRM_031_EMPTY_GRAMMAR, "grammar A { }")

    @Test
    fun GRM_031_extends_allowed() {
        val issues = issuesOfGrammars("grammar A { S = 'a' ; }\ngrammar B : A { }")
        assertTrue(issues.none { it.kind == LanguageIssueKind.ERROR }, issues.joinToString("\n"))
    }

    @Test
    fun GRM_032() {
        val grammars = "grammar A { S = 'a' ; }\ngrammar B { T = 'b' ; }\ngrammar C : A, B { }"
        val result = Agl.processorFromStringSimple(GrammarString("namespace test\n$grammars")).processor!!.parse("a")
        val found = result.issues.errors.filter { it.code == AglGrammarIssues.GRM_032_NO_GOAL_RULE.code }
        assertTrue(found.isNotEmpty(), result.issues.toString())
        found.forEach { assertEquals(AglGrammarIssues.GRM_032_NO_GOAL_RULE.hint, it.hint) }
    }

    @Test
    fun GRM_032_default_goal_given() {
        val grammars = "grammar A { S = 'a' ; }\ngrammar B { T = 'b' ; }\ngrammar C : A, B { #defaultGoalRule: S }"
        val result = Agl.processorFromStringSimple(GrammarString("namespace test\n$grammars")).processor!!.parse("a")
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
    }

    @Test
    fun GRM_033() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_033_EMBEDDED_IN_LEAF,
        "grammar Inner { S = 'a' ; }\ngrammar Outer { S = X ; leaf X = 'x' Inner::S ; }"
    )

    @Test
    fun GRM_034() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_034_DUPLICATE_PREFERENCE,
        """
        grammar G {
            E = v | add | div ; add = E '+' E ; div = E '/' E ; leaf v = "[a-z]+" ;
            preference E { add on '+' left }
            preference E { div on '/' left }
        }
        """
    )

    @Test
    fun GRM_035() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_035_INHERITED_PREFERENCE_CONFLICT,
        """
        grammar A { E = v | add ; add = E '+' E ; leaf v = "[a-z]+" ; preference E { add on '+' left } }
        grammar B : A { preference E { add on '+' right } }
        grammar C : A, B { }
        """
    )

    @Test
    fun GRM_035_own_block_replaces() {
        val issues = issuesOfGrammars(
            """
            grammar A { E = v | add ; add = E '+' E ; leaf v = "[a-z]+" ; preference E { add on '+' left } }
            grammar B : A { preference E { add on '+' right } }
            grammar C : A, B { preference E { add on '+' left } }
            """
        )
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_035_INHERITED_PREFERENCE_CONFLICT.code || it.code == AglGrammarIssues.GRM_034_DUPLICATE_PREFERENCE.code }, issues.toString())
    }

    @Test
    fun GRM_035_substitution_takes_the_block_of_that_base() {
        val grammars = """
            grammar A { E = v | add ; add = E '+' E ; leaf v = "[a-z]+" ; preference E { add on '+' left } }
            grammar B : A { preference E { add on '+' right } }
            grammar C : A, B { override E == B.E ; }
            """
        val issues = issuesOfGrammars(grammars)
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_035_INHERITED_PREFERENCE_CONFLICT.code }, issues.toString())
        // B's block applies: '+' is right associative, a+(b+c)
        val result = Agl.processorFromStringSimple(GrammarString("namespace test\n${grammars.trimIndent()}")).processor!!
            .parse("a+b+c", Agl.parseOptions { goalRuleName("E") })
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val add = result.sppt!!.toStringAll.replace(Regex("\\s+"), " ")
        assertTrue(add.startsWith("E { add { E { v : 'a' } '+' E { add {"), add)
    }

    @Test
    fun GRM_005_choice_followed() {
        assertRaises(AglGrammarIssues.GRM_005_LEAF_CHOICE_FIRST_MATCH, """leaf L = ('ab' | 'a') ('bcd' | 'c') ;""")
        assertEquals("S { L : 'abc' 'd' }", tree("S = L 'd' ; leaf L = ('ab' | 'a') ('bcd' | 'c') ;", "abcd").replace(Regex("\\s+"), " "))
    }

    @Test
    fun GRM_005_choice_same_length_followed_is_no_issue() {
        val issues = issuesOf("""S = L ; leaf L = ('a' | 'b') 'c' ;""")
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_005_LEAF_CHOICE_FIRST_MATCH.code }, issues.toString())
    }

    @Test
    fun GRM_036() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_036_DEFAULT_GOAL_NOT_FOUND,
        """
        grammar G {
            #defaultGoalRule: Unit
            unit = 'a' ;
        }
        """
    )

    @Test
    fun GRM_037() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_037_DEFAULT_GOAL_IS_SKIP,
        """
        grammar G {
            #defaultGoalRule: WS
            skip leaf WS = "\\s+" ;
            S = 'a' ;
        }
        """
    )

    @Test
    fun GRM_037_override_makes_goal_skip() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_037_DEFAULT_GOAL_IS_SKIP,
        """
        grammar A { S = 'a' ; }
        grammar B : A { override skip S = 'b' ; }
        """
    )

    @Test
    fun GRM_035_empty_own_block_replaces() {
        val issues = issuesOfGrammars(
            """
            grammar A { E = v | add ; add = E '+' E ; leaf v = "[a-z]+" ; preference E { add on '+' left } }
            grammar B : A { preference E { add on '+' right } }
            grammar C : A, B { preference E { } }
            """
        )
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_035_INHERITED_PREFERENCE_CONFLICT.code || it.code == AglGrammarIssues.GRM_034_DUPLICATE_PREFERENCE.code }, issues.toString())
    }

    @Test
    fun GRM_038() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_038_INHERITED_SPINE_TO_APPENDED_RULE,
        """
        grammar Base {
            S = E ;
            E = v | add | X ;
            X = '(' add ')' ;
            add = E '+' E ;
            leaf v = "[a-z]+" ;
            preference E { X <- add on '+' left }
        }
        grammar Ext : Base {
            override add +=| E 'plus' E ;
        }
        """
    )

    @Test
    fun GRM_038_own_block_is_no_issue() {
        val issues = issuesOfGrammars(
            """
            grammar Base { S = E ; E = v | add | X ; X = '(' add ')' ; add = E '+' E ; leaf v = "[a-z]+" ; preference E { X <- add on '+' left } }
            grammar Ext : Base { override add +=| E 'plus' E ; preference E { add 0 on '+' left } }
            """
        )
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_038_INHERITED_SPINE_TO_APPENDED_RULE.code }, issues.toString())
    }

    @Test
    fun GRM_039() = assertRaisesInGrammars(
        AglGrammarIssues.GRM_039_APPEND_OTHER_CHOICE_KIND,
        """
        grammar A { S = R ; R = 'a' | 'b' ; }
        grammar B : A { override R +=| 'c' || 'd' ; }
        """
    )

    @Test
    fun GRM_039_group_is_no_issue() {
        val issues = issuesOfGrammars(
            """
            grammar A { S = R ; R = 'a' | 'b' ; }
            grammar C : A { override R +=| ('c' || 'd') ; }
            """
        )
        assertTrue(issues.none { it.code == AglGrammarIssues.GRM_039_APPEND_OTHER_CHOICE_KIND.code }, issues.toString())
        // one new alternative, also for a bracketed choice of the same kind
        for (appended in listOf("('c' || 'd')", "('c' | 'd')")) {
            val p = Agl.processorFromStringSimple(GrammarString("namespace test\ngrammar A { S = R ; R = 'a' | 'b' ; }\ngrammar C : A { override R +=| $appended ; }")).processor!!
            val r = p.targetGrammar!!.findAllGrammarRuleOrNull(net.akehurst.language.grammar.api.GrammarRuleName("R"))!!
            assertEquals(3, (r.rhs as net.akehurst.language.grammar.api.Choice).alternative.size, appended)
            assertTrue(p.parse("d").issues.errors.isEmpty(), appended)
        }
    }

    @Test
    fun GRM_040() {
        assertRaises(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE, """leaf Twice = "(a)\1" ;""")
        assertRaises(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE, """leaf Greek = "\p{IsGreek}+" ;""")
        assertRaises(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE, """leaf A = "a*+" ;""")
        assertRaises(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE, """leaf A = "(?>a|ab)c" ;""")
        assertRaises(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE, """leaf A = "(?u)a" ;""")
        assertRaises(AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE, """leaf A = "(?<=a)b" ;""")
    }

    @Test
    fun GRM_041() {
        assertRaises(AglGrammarIssues.GRM_041_LIST_MIN_ABOVE_MAX, """S = 'a'{3..2} ;""")
        assertRaises(AglGrammarIssues.GRM_041_LIST_MIN_ABOVE_MAX, """S = [ 'a' / ',' ]{3..2} ;""")
        assertTrue(issuesOf("""S = 'a'{2..3} ;""").none { it.code == AglGrammarIssues.GRM_041_LIST_MIN_ABOVE_MAX.code })
    }
}

