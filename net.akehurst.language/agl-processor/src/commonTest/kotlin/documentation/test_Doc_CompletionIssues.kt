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
import net.akehurst.language.api.processor.CompletionString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.completion.processor.AglCompletionIssues
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.SHAPES_GRAMMAR
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/completion.md: each raises its code, with its hint.
 * They are completion definitions for the Shapes language.
 */
class test_Doc_CompletionIssues {

    private companion object {
        fun issuesOf(completion: String): List<LanguageIssue> {
            val text = "namespace example\ncompletion Shapes {\n${completion.trimIndent()}\n}"
            val pr = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR), completionStr = CompletionString(text))
            return pr.issues.all.toList() + (pr.processor?.let { p -> p.completionDomain; p.allIssues.all.toList() } ?: emptyList())
        }

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }

        fun assertRaises(definition: LanguageIssueDefinition, completion: String) = assertIn(definition, issuesOf(completion))
    }

    @Test
    fun CMP_001() = assertRaises(AglCompletionIssues.CMP_001_KIND_NOT_LITERAL, "in circle NAME -> add [ CompletionItem() { text := 'c1' kind := 'LIT' + 'ERAL' } ]")

    @Test
    fun CMP_002() = assertRaises(AglCompletionIssues.CMP_002_UNKNOWN_KIND, "in circle NAME -> add [ CompletionItem() { text := 'c1' kind := 'NAME' } ]")

    @Test
    fun CMP_003() = assertRaises(AglCompletionIssues.CMP_003_ITEM_WITHOUT_TEXT, "in circle NAME -> add [ CompletionItem() { label := 'c1' } ]")

    @Test
    fun CMP_004() = assertRaises(AglCompletionIssues.CMP_004_NOT_AN_ITEM, "in circle NAME -> add [ 'c1' ]")

    @Test
    fun CMP_005() = assertRaises(AglCompletionIssues.CMP_005_UNKNOWN_PROPERTY, "in circle NAME -> add [ CompletionItem() { text := 'c1' help := 'a circle name' } ]")

    @Test
    fun CMP_006() = assertRaises(AglCompletionIssues.CMP_006_VALUE_NOT_STRING_LITERAL, "in circle NAME -> add [ CompletionItem() { text := 1 } ]")

    @Test
    fun CMP_007() = assertRaises(AglCompletionIssues.CMP_007_RULE_NOT_FOUND, "radios -> hide")

    @Test
    fun CMP_008() = assertRaises(AglCompletionIssues.CMP_008_LITERAL_NOT_FOUND, "'triangle' -> hide")

    @Test
    fun CMP_009() = assertRaises(AglCompletionIssues.CMP_009_VALUE_NOT_STRING, "'r' -> decorate { description := \$rules }")

    @Test
    fun CMP_010() {
        val text = "namespace example\ncompletion Shapes { item -> hide }\ncompletion Shapes { radius -> hide }"
        val pr = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR), completionStr = CompletionString(text))
        assertIn(AglCompletionIssues.CMP_010_DUPLICATE_DEFINITION, pr.issues.all.toList() + (pr.processor?.let { p -> p.completionDomain; p.allIssues.all.toList() } ?: emptyList()))
    }
}
