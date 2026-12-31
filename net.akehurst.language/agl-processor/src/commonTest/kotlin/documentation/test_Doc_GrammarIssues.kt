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
            "E = v | add | grp ;\nadd = E '+' E ;\ngrp = '(' E ')' ;\nleaf v = \"[a-z]+\" ;\n" +
                    "preference E {\n    grp on '(' left\n    add on '+' left\n}"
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
}
