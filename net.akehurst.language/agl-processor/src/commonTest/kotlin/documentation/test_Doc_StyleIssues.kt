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
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.SHAPES_GRAMMAR
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.style.processor.AglStyleIssues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/style.md: each raises its code, with its hint.
 * They are style definitions for the Shapes language.
 */
class test_Doc_StyleIssues {

    private companion object {
        val definition = Agl.languageDefinitionFromStringSimple(LanguageIdentity("example.ShapesStyleIssues"), GrammarString(SHAPES_GRAMMAR))

        fun issuesOf(style: String): List<LanguageIssue> {
            val context = contextFromGrammar(definition.grammarDomain!!).union(contextFromTypesDomain(definition.typesDomain!!))
            val res = Agl.registry.agl.style.processor!!.process(style.trimIndent(), Agl.options { semanticAnalysis { sentenceContext(context) } })
            return res.allIssues.all.toList()
        }

        fun assertRaises(definition: LanguageIssueDefinition, style: String) {
            val issues = issuesOf(style)
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }
    }

    @Test
    fun STY_001() = assertRaises(
        AglStyleIssues.STY_001_DUPLICATE_STYLE_SET, """
        namespace example
        styles Shapes { NAME { foreground: blue; } }
        styles Shapes { NUMBER { foreground: red; } }
        """
    )

    @Test
    fun STY_002() = assertRaises(
        AglStyleIssues.STY_002_DUPLICATE_DECLARATION, """
        namespace example
        styles Shapes {
            NAME {
                foreground: blue;
                foreground: red;
            }
        }
        """
    )

    @Test
    fun STY_003() = assertRaises(
        AglStyleIssues.STY_003_NOT_NAMED_AFTER_GRAMMAR, """
        namespace example
        styles Shape { NAME { foreground: blue; } }
        """
    )

    @Test
    fun STY_004() = assertRaises(
        AglStyleIssues.STY_004_EXTENDS_ITSELF, """
        namespace example
        styles Base : Shapes { }
        styles Shapes : Base { NAME { foreground: blue; } }
        """
    )

    @Test
    fun STY_005() = assertRaises(
        AglStyleIssues.STY_005_STYLE_SET_NOT_FOUND, """
        namespace example
        styles Shapes : Bse { NAME { foreground: blue; } }
        """
    )

    @Test
    fun STY_006() = assertRaises(
        AglStyleIssues.STY_006_INVALID_META_PATTERN, $$"""
        namespace example
        styles Shapes { $$ "'[a-z" { foreground: blue; } }
        """
    )

    @Test
    fun STY_007() = assertRaises(
        AglStyleIssues.STY_007_META_PATTERN_MATCHES_NOTHING, $$"""
        namespace example
        styles Shapes { $$ "'[0-9]+'" { foreground: blue; } }
        """
    )

    @Test
    fun STY_008() = assertRaises(
        AglStyleIssues.STY_008_TYPE_NOT_FOUND, """
        namespace example
        styles Shapes { type Circl { foreground: blue; } }
        """
    )

    @Test
    fun STY_009() = assertRaises(
        AglStyleIssues.STY_009_TERMINAL_NOT_FOUND, """
        namespace example
        styles Shapes { 'triangle' { foreground: blue; } }
        """
    )

    @Test
    fun STY_010() = assertRaises(
        AglStyleIssues.STY_010_RULE_NOT_FOUND, """
        namespace example
        styles Shapes { NAMES { foreground: blue; } }
        """
    )
}
