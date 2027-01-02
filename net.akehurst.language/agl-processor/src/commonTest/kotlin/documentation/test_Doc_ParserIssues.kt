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
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.parser.api.ParseOptions
import net.akehurst.language.parser.api.ParseStreamListener
import net.akehurst.language.parser.leftcorner.ParseInterruptDefault
import net.akehurst.language.parsermessages.ParserIssues
import net.akehurst.language.sppt.api.SpptDataNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/parser.md: each raises its code, with its hint.
 */
class test_Doc_ParserIssues {

    private companion object {
        const val HINT_GLUED = "Add a space after '!' (line 1, column 4): it can start a longer token, so it is taken on its own " +
                "only before a space, and the preference rules may leave no other reading."

        val DECLS = """
            namespace example
            grammar Decls {
                skip leaf WS = "\s+" ;
                unit = decl* ;
                decl = 'def' ID ';' ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()

        fun processor(grammar: String): LanguageProcessor<*, *> {
            val pr = Agl.processorFromStringSimple(GrammarString(grammar))
            return pr.processor ?: fail("grammar has errors: ${pr.issues}")
        }

        fun issuesOf(grammar: String, sentence: String, init: net.akehurst.language.agl.processor.ParseOptionsBuilder.() -> Unit = {}): List<LanguageIssue> {
            val p = processor(grammar)
            val options: ParseOptions = Agl.parseOptions(p.parseOptionsDefault(), init)
            return p.parse(sentence, options).issues.all.toList()
        }

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>, hint: String? = definition.hint): List<LanguageIssue> {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(hint, it.hint, it.toString()) }
            return found
        }

        object Ignore : ParseStreamListener {
            override fun leaf(node: SpptDataNode) {}
            override fun skip(startPosition: Int, nextInputPosition: Int) {}
            override fun branch(node: SpptDataNode, numChildren: Int) {}
            override fun finished(issues: IssueCollection<LanguageIssue>) {}
            override fun failed(issues: IssueCollection<LanguageIssue>, committedUpTo: Int) {}
        }
    }

    @Test
    fun PRS_001() {
        val found = assertIn(ParserIssues.PRS_001_PARSE_FAILED, issuesOf(DECLS, "def a def b;"))
        assertEquals("Failed to match {decl} at: def a ^def b;", found[0].message)
    }

    @Test
    fun PRS_001_with_recovery() {
        val issues = issuesOf(DECLS, "def a def b;") { errorRecoveryMaxRepairs(10) }
        assertIn(ParserIssues.PRS_001_PARSE_FAILED, issues, "Possible fix: insert ';'")
    }

    @Test
    fun PRS_001_glued_token() {
        // parser.md, PRS-001 "A token that can start a longer one"
        val grammar = """
            namespace example
            grammar Glue {
                skip leaf WS = "\s+" ;
                S = E '=' v ;
                E = v | neg | post | cmp ;
                neg = '-' E ;
                post = E '!' ;
                cmp = '-' E '!=' v ;
                leaf v = "[a-z]+" ;
                preference E {
                    neg on '-' left
                    post on '!' left
                }
            }
        """.trimIndent()
        val found = assertIn(ParserIssues.PRS_001_PARSE_FAILED, issuesOf(grammar, "-v!=v"), HINT_GLUED)
        assertEquals(1, found.size)
        // with error recovery, the hint follows the repair found
        val rec = issuesOf(grammar, "-v!=v") { errorRecoveryMaxRepairs(10) }.filter { it.code == ParserIssues.PRS_001_PARSE_FAILED.code }
        assertTrue(rec.isNotEmpty() && rec.all { it.hint?.endsWith(HINT_GLUED) == true }, rec.joinToString("\n"))
        assertTrue(issuesOf(grammar, "-v! =v").none { it.kind == LanguageIssueKind.ERROR })
        // without the preference block the text is accepted
        assertTrue(issuesOf(grammar.substringBefore("preference") + "}", "-v!=v").none { it.kind == LanguageIssueKind.ERROR })
    }

    @Test
    fun PRS_002() {
        assertIn(ParserIssues.PRS_002_RECOVERY_STOPPED, issuesOf(DECLS, "x x x x x") { errorRecoveryMaxRepairs(2) })
    }

    @Test
    fun PRS_003() {
        assertIn(ParserIssues.PRS_003_GOAL_RULE_NOT_FOUND, issuesOf(DECLS, "def a;") { goalRuleName("units") })
    }

    @Test
    fun PRS_005() {
        val interrupt = ParseInterruptDefault().also { it.interrupt("stopped by the user") }
        assertIn(ParserIssues.PRS_005_TERMINATED, issuesOf(DECLS, "def a;") { interrupt(interrupt) })
    }

    @Test
    fun PRS_006() {
        val grammar = """
            namespace example
            grammar Ambiguous {
                S = A | B ;
                A = 'a' 'x'* ;
                B = 'a' 'y'* ;
            }
        """.trimIndent()
        assertIn(ParserIssues.PRS_006_AMBIGUITY, issuesOf(grammar, "a") { reportGrammarAmbiguities(true) })
    }

    @Test
    fun PRS_007() {
        val grammar = """
            namespace example
            grammar Lookahead {
                S = A 'x' | B 'y' ;
                A = 'a'* ;
                B = 'a'* ;
            }
        """.trimIndent()
        val sentence = "a".repeat(20) + "y"
        assertIn(ParserIssues.PRS_007_STREAM_HELD_BACK, issuesOf(grammar, sentence) { streamListener(Ignore); streamLagWarningLimit(5) })
    }

    @Test
    fun PRS_008() {
        val grammar = """
            namespace example
            grammar Ambiguous {
                S = S S || 'a' ;
            }
        """.trimIndent()
        assertIn(ParserIssues.PRS_008_STREAM_AMBIGUITY, issuesOf(grammar, "aaa") { streamListener(Ignore) })
    }
}
