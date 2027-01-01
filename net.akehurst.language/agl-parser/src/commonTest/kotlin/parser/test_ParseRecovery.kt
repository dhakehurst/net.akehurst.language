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

package net.akehurst.language.parser.leftcorner

import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.scanner.common.ScannerClassic
import net.akehurst.language.scanner.common.ScannerOnDemand
import net.akehurst.language.sppt.api.PathFunction
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.sppt.api.SpptDataNodeInfo
import net.akehurst.language.sppt.api.SpptWalker
import net.akehurst.language.sppt.api.TreeData
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Parser error recovery, errors only (issue #20 phase 2, formal proof Part III "Error recovery by repairing the input").
 */
class test_ParseRecovery {

    private companion object {
        // unit = decl* ; decl = def | use | block ; block = '{' decl* '}' ; def = 'def' ID ; use = 'use' ID
        val rrsDecls = runtimeRuleSet {
            pattern("WS", "\\s+", true)
            multi("unit", 0, -1, "decl")
            choice("decl", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                ref("def")
                ref("use")
                ref("block")
            }
            concatenation("block") { literal("{"); ref("decls"); literal("}") }
            multi("decls", 0, -1, "decl")
            concatenation("def") { literal("def"); ref("ID") }
            concatenation("use") { literal("use"); ref("ID") }
            pattern("ID", "[a-z]+")
        }

        // unit = decl* ; decl = 'def' ID ';'
        val rrsSemi = runtimeRuleSet {
            pattern("WS", "\\s+", true)
            multi("unit", 0, -1, "decl")
            concatenation("decl") { literal("def"); ref("ID"); literal(";") }
            pattern("ID", "[a-z]+")
        }

        fun onDemand(rrs: RuntimeRuleSet): Scanner = ScannerOnDemand(RegexEnginePlatform, rrs.terminals)
        fun classic(rrs: RuntimeRuleSet): Scanner = ScannerClassic(RegexEnginePlatform, rrs.terminals)

        fun parse(rrs: RuntimeRuleSet, sentence: String, maxRepairs: Int = 10, scanner: Scanner = onDemand(rrs), prebuilt: Boolean = false) =
            LeftCornerParser(scanner, rrs).let { p ->
                if (prebuilt) p.buildFor("unit")
                p.parse(sentence, ParseOptionsDefault(goalRuleName = "unit", errorRecoveryMaxRepairs = maxRepairs))
            }

        fun List<LanguageIssue>.summary() = map { "${it.location?.position}: ${it.message}" + (it.hint?.let { h -> ", $h" } ?: "") }

        /** the leaves of the tree (skip walked as a tree), as "tag[start,end)" with "!" for a repair */
        fun SharedPackedParseTree.leaves(): List<String> {
            val result = mutableListOf<String>()
            this.traverseTreeDepthFirst(object : SpptWalker {
                override fun beginTree() {}
                override fun endTree() {}
                override fun skip(skipData: TreeData) {}
                override fun leaf(nodeInfo: SpptDataNodeInfo) {
                    val n = nodeInfo.node
                    result.add("${n.rule.tag}[${n.startPosition},${n.nextInputNoSkip})${if (n.isRepair) "!" else ""}")
                }
                override fun beginBranch(nodeInfo: SpptDataNodeInfo) {}
                override fun endBranch(nodeInfo: SpptDataNodeInfo) {}
                override fun beginEmbedded(nodeInfo: SpptDataNodeInfo) {}
                override fun endEmbedded(nodeInfo: SpptDataNodeInfo) {}
                override fun treeError(msg: String, path: PathFunction) {}
            }, true)
            return result
        }
    }

    @Test
    fun valid_sentence_no_issues() {
        val r = parse(rrsDecls, "def a use a { def b }")
        assertEquals(emptyList(), r.issues.errors.summary())
    }

    @Test
    fun off_by_default_one_error() {
        val sentence = "def a usx a dfe b"
        val r = LeftCornerParser(onDemand(rrsDecls), rrsDecls).parse(sentence, ParseOptionsDefault(goalRuleName = "unit"))
        assertNull(r.sppt)
        assertEquals(1, r.issues.errors.size)
    }

    @Test
    fun two_unexpected_words_two_errors() {
        // the first candidate (in grammar order) that lets the parse read 3 more tokens is taken: 'def' comes before 'use'
        val sentence = "def a usx a def b def c dfe d def e def f"
        val r = parse(rrsDecls, sentence)
        println(r.issues.errors.summary().joinToString("\n"))
        val errs = r.issues.errors
        assertEquals(2, errs.size, errs.summary().joinToString("\n"))
        assertEquals(6, errs[0].location?.position)
        assertEquals("Possible fix: replace 'usx' with 'def'", errs[0].hint, errs[0].toString())
        assertEquals(24, errs[1].location?.position)
        assertEquals("Possible fix: replace 'dfe' with 'def'", errs[1].hint, errs[1].toString())
    }

    @Test
    fun missing_terminal_after_guarded_leaf() {
        // the leaf 'a' fails its guard check against the next token, the failure is after it (formal proof, example after Cor failpos)
        val sentence = "def a def b;"
        val r = parse(rrsSemi, sentence)
        println(r.issues.errors.summary().joinToString("\n"))
        val errs = r.issues.errors
        assertEquals(1, errs.size, errs.summary().joinToString("\n"))
        assertEquals(6, errs[0].location?.position)
        assertEquals("Possible fix: insert ';'", errs[0].hint, errs[0].toString())
        assertEquals(setOf("';'"), errs[0].data)
    }

    @Test
    fun missing_at_end_of_text() {
        val sentence = "def a; def b"
        val r = parse(rrsSemi, sentence)
        println(r.issues.errors.summary().joinToString("\n"))
        val errs = r.issues.errors
        assertEquals(1, errs.size, errs.summary().joinToString("\n"))
        assertEquals(sentence.length, errs[0].location?.position)
        assertEquals(true, errs[0].message.contains("at end of text"), errs[0].message)
        assertEquals("Possible fix: insert ';'", errs[0].hint, errs[0].toString())
    }

    @Test
    fun repair_limit() {
        val sentence = "x x x x x"
        val r = parse(rrsSemi, sentence, maxRepairs = 2)
        println(r.issues.errors.summary().joinToString("\n"))
        val errs = r.issues.errors
        assertEquals(3, errs.size, errs.summary().joinToString("\n"))
        assertEquals(true, errs[2].message.startsWith("Parse error recovery stopped after 2 repairs"), errs[2].message)
    }

    @Test
    fun same_repairs_prebuilt_ondemand_classic() {
        val sentence = "def a usx a } dfe b { use"
        val expected = parse(rrsDecls, sentence).issues.errors.summary()
        println(expected.joinToString("\n"))
        assertEquals(expected, parse(rrsDecls, sentence, prebuilt = true).issues.errors.summary())
        assertEquals(expected, parse(rrsDecls, sentence, scanner = classic(rrsDecls)).issues.errors.summary())
    }

    // --- the tree of the repaired sentence (RC8, RC9 A2, RC10 B1, RC11 C1) ---

    @Test
    fun tree_after_replace() {
        val sentence = "def a usx a def b def c dfe d def e def f"
        val r = parse(rrsDecls, sentence)
        val sppt = assertNotNull(r.sppt, r.issues.toString())
        println(sppt.toStringAllWithIndent("  ", true))
        assertEquals(sentence, sppt.asSentence)
        val leaves = sppt.leaves()
        println(leaves)
        // 'usx' removed (an <ERROR> leaf in the skip after 'a'), 'def' inserted as a zero-width leaf where it was
        assertEquals(true, leaves.containsAll(listOf("<ERROR>[6,9)", "'def'[9,9)!", "<ERROR>[24,27)", "'def'[27,27)!")), leaves.toString())
        assertEquals(2, leaves.count { it.endsWith("!") })
    }

    @Test
    fun tree_after_insert() {
        val sentence = "def a def b;"
        val r = parse(rrsSemi, sentence)
        val sppt = assertNotNull(r.sppt, r.issues.toString())
        println(sppt.toStringAllWithIndent("  ", true))
        assertEquals(sentence, sppt.asSentence)
        val leaves = sppt.leaves()
        assertEquals(listOf("'def'[0,3)", "WS[3,4)", "ID[4,5)", "WS[5,6)", "';'[6,6)!", "'def'[6,9)", "WS[9,10)", "ID[10,11)", "';'[11,12)"), leaves)
    }

    @Test
    fun tree_after_end_of_text_completion() {
        val sentence = "def a; def b"
        val r = parse(rrsSemi, sentence)
        val errs = r.issues.errors
        assertEquals(listOf("${sentence.length}: Failed to match {decl} at end of text: ...f a; def b^, Possible fix: insert ';'"), errs.summary())
        val sppt = assertNotNull(r.sppt)
        assertEquals(sentence, sppt.asSentence)
        assertEquals("';'[12,12)!", sppt.leaves().last())
    }

    @Test
    fun end_of_text_completion_shortest() {
        // two blocks and a def are open: the shortest completion is 'ID' then two '}' (u*, shortlex-least)
        val sentence = "{ { def"
        val r = parse(rrsDecls, sentence)
        println(r.issues.errors.summary().joinToString("\n"))
        val errs = r.issues.errors
        assertEquals(1, errs.size, errs.summary().joinToString("\n"))
        assertEquals("Possible fix: insert ID '}' '}'", errs[0].hint, errs[0].toString())
        val sppt = assertNotNull(r.sppt)
        assertEquals(sentence, sppt.asSentence)
        assertEquals(listOf("ID[7,7)!", "'}'[7,7)!", "'}'[7,7)!"), sppt.leaves().takeLast(3))
    }

    @Test
    fun end_of_text_completion_list_min() {
        // unit = decl+ (min 1) ; an empty sentence needs the shortest decl
        val rrs = runtimeRuleSet {
            pattern("WS", "\\s+", true)
            multi("unit", 1, -1, "decl")
            choice("decl", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                concatenation { literal("long"); literal("x"); literal("y") }
                concatenation { literal("b"); literal("c") }
            }
        }
        val r = parse(rrs, "")
        val errs = r.issues.errors
        assertEquals(1, errs.size, errs.summary().joinToString("\n"))
        assertEquals("Possible fix: insert 'b' 'c'", errs[0].hint, errs[0].toString())
        assertNotNull(r.sppt)
    }

    @Test
    fun no_tree_when_recovery_off() {
        val r = LeftCornerParser(onDemand(rrsDecls), rrsDecls).parse("def a usx a", ParseOptionsDefault(goalRuleName = "unit"))
        assertNull(r.sppt)
    }

    @Test
    fun same_tree_prebuilt_ondemand_classic() {
        val sentence = "def a usx a } dfe b { use c }"
        val expected = parse(rrsDecls, sentence).sppt?.toStringAllWithIndent("  ", true)
        println(expected)
        assertNotNull(expected)
        assertEquals(expected, parse(rrsDecls, sentence, prebuilt = true).sppt?.toStringAllWithIndent("  ", true))
        assertEquals(expected, parse(rrsDecls, sentence, scanner = classic(rrsDecls)).sppt?.toStringAllWithIndent("  ", true))
    }

    @Test
    fun end_of_text_completion_after_trailing_separator() {
        // after a separator an item is always needed, even when the list already has min items
        val rrs = runtimeRuleSet {
            pattern("WS", "\\s+", true)
            sList("unit", 1, -1, "'a'", "','")
            literal("'a'", "a")
            literal("','", ",")
        }
        val r = parse(rrs, "a ,")
        val errs = r.issues.errors
        assertEquals(1, errs.size, errs.summary().joinToString("\n"))
        assertEquals("Possible fix: insert 'a'", errs[0].hint, errs[0].toString())
        assertEquals("a ,", assertNotNull(r.sppt).asSentence)
    }

    @Test
    fun end_of_text_completion_tie_in_grammar_order() {
        // two completions of length 1: the terminal that comes first in the grammar is taken (R5)
        val rrs = runtimeRuleSet {
            pattern("WS", "\\s+", true)
            concatenation("unit") { literal("x"); ref("Y") }
            choice("Y", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                literal("q")
                literal("p")
            }
        }
        val r = parse(rrs, "x")
        val errs = r.issues.errors
        assertEquals(1, errs.size, errs.summary().joinToString("\n"))
        assertEquals("Possible fix: insert 'q'", errs[0].hint, errs[0].toString())
    }

    @Test
    fun end_of_text_completion_hidden_left_recursion() {
        // S = A ; A = E B 'x' ; B = E A 'y' | 'b' ; E = <empty> : left recursion behind an empty prefix (empty steps in the stacks)
        val rrs = runtimeRuleSet {
            pattern("WS", "\\s+", true)
            concatenation("S") { ref("A") }
            concatenation("A") { ref("E"); ref("B"); literal("x") }
            choice("B", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                concatenation { ref("E"); ref("A"); literal("y") }
                concatenation { literal("b") }
            }
            concatenation("E") { empty() }
        }
        fun fix(sentence: String) = LeftCornerParser(onDemand(rrs), rrs)
            .parse(sentence, ParseOptionsDefault(goalRuleName = "S", errorRecoveryMaxRepairs = 10))
            .issues.errors.map { it.hint?.removePrefix("Possible fix: ") ?: "" }
        assertEquals(listOf("insert 'b' 'x'"), fix(""))
        assertEquals(listOf("insert 'x'"), fix("b x y"))
    }

    @Test
    fun end_of_text_completion_reads_links_that_arrive_after_a_head_was_collected() {
        // S = A | 'a' ; A = 'a' 'b' A | [A]0..1 'b' | ['a' / B]0..2 B 'b' ; B = S 'a' | <empty> | <empty>
        // on 'aaaaa' the shortest completion is 'a' 'b'; it needs previous links that arrive after a head was collected (P8)
        val rrs = runtimeRuleSet {
            choice("S", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                ref("A")
                literal("a")
            }
            choice("A", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                concatenation { literal("a"); literal("b"); ref("A") }
                concatenation { ref("Aopt"); literal("b") }
                concatenation { ref("L"); ref("B"); literal("b") }
            }
            multi("Aopt", 0, 1, "A")
            sList("L", 0, 2, "'a'", "B")
            choice("B", RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                concatenation { ref("S"); literal("a") }
                concatenation { empty() }
                concatenation { empty() }
            }
            literal("'a'", "a")
        }
        for (prebuilt in listOf(false, true)) {
            val p = LeftCornerParser(onDemand(rrs), rrs)
            if (prebuilt) p.buildFor("S")
            val errs = p.parse("aaaaa", ParseOptionsDefault(goalRuleName = "S", errorRecoveryMaxRepairs = 1)).issues.errors
            assertEquals(listOf("Possible fix: insert 'a' 'b'"), errs.map { it.hint }, "prebuilt=$prebuilt " + errs.summary().joinToString("\n"))
        }
    }
}
