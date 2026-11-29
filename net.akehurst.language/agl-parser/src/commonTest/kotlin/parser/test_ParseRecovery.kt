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
import kotlin.test.Test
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

        fun List<LanguageIssue>.summary() = map { "${it.location?.position}: ${it.message}" }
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
        assertNull(r.sppt)
        val errs = r.issues.errors
        assertEquals(2, errs.size, errs.summary().joinToString("\n"))
        assertEquals(6, errs[0].location?.position)
        assertEquals(true, errs[0].message.endsWith("possible fix: replace 'usx' with 'def'"), errs[0].message)
        assertEquals(24, errs[1].location?.position)
        assertEquals(true, errs[1].message.endsWith("possible fix: replace 'dfe' with 'def'"), errs[1].message)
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
        assertEquals(true, errs[0].message.endsWith("possible fix: insert ';'"), errs[0].message)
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
}
