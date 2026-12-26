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
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.SHAPES_GRAMMAR
import net.akehurst.language.format.processor.AglFormatIssues
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/format.md: each raises its code, with its hint.
 * They are format definitions for the Shapes language.
 */
class test_Doc_FormatIssues {

    private companion object {
        fun issuesOf(format: String, types: String? = null): List<LanguageIssue> {
            val pr = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR), typeStr = types?.let { TypesString(it.trimIndent()) }, formatterStr = FormatString(format.trimIndent()))
            val proc = pr.processor
            return pr.issues.all.toList() + (proc?.let { p -> p.formatDomain; p.allIssues.all.toList() + p.format("circle c").issues.all.toList() } ?: emptyList())
        }

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }

        fun assertRaises(definition: LanguageIssueDefinition, format: String, types: String? = null) = assertIn(definition, issuesOf(format, types))
    }

    @Test
    fun FMT_001() {
        val res = Agl.registry.agl.format.processor!!.process("namespace example\nformat Shapes { Circle -> \"circle\" }")
        assertIn(AglFormatIssues.FMT_001_NO_CONTEXT, res.allIssues.all.toList())
    }

    @Test
    fun FMT_002() = assertRaises(
        AglFormatIssues.FMT_002_DUPLICATE_PARAMETER, $$"""
        namespace example
        format Shapes(INDENT: String, INDENT: String) { Circle -> "${INDENT}circle $name" }
        """
    )

    @Test
    fun FMT_003() = assertRaises(
        AglFormatIssues.FMT_003_PARAMETER_DEFAULT_VALUE, $$"""
        namespace example
        format Shapes(INDENT: String = '  ') { Circle -> "${INDENT}circle $name" }
        """
    )

    @Test
    fun FMT_004() = assertRaises(
        AglFormatIssues.FMT_004_PARAMETER_TYPE_NOT_FOUND, $$"""
        namespace example
        format Shapes(INDENT: Strng) { Circle -> "circle $name" }
        """
    )

    @Test
    fun FMT_005() = assertRaises(
        AglFormatIssues.FMT_005_NEEDED_PARAMETER_MISSING, $$"""
        namespace example
        format Base(INDENT: String) { Circle -> "${INDENT}circle $name" }
        format Shapes : Base { }
        """
    )

    @Test
    fun FMT_006() = assertRaises(
        AglFormatIssues.FMT_006_NEEDED_PARAMETER_TYPE, $$"""
        namespace example
        format Base(INDENT: String) { Circle -> "${INDENT}circle $name" }
        format Shapes(INDENT: Integer) : Base { }
        """
    )

    @Test
    fun FMT_007() = assertRaises(
        AglFormatIssues.FMT_007_RULE_TYPE_NOT_FOUND, $$"""
        namespace example
        format Shapes { Circl -> "circle $name" }
        """
    )

    @Test
    fun FMT_008() = assertRaises(
        AglFormatIssues.FMT_008_AMBIGUOUS_RULES, $$"""
        namespace example
        format Shapes {
            Named -> "$name"
            Sized -> "size"
        }
        """,
        """
        namespace example.Shapes
          import std
          interface Named { name: String }
          interface Sized { }
          data Box : Named, Sized { name: String }
        """
    )

    @Test
    fun FMT_009() = assertRaises(
        AglFormatIssues.FMT_009_FORMAT_SET_NOT_FOUND, $$"""
        namespace example
        format Shapes : Bse { Circle -> "circle $name" }
        """
    )

    @Test
    fun FMT_010() = assertRaises(
        AglFormatIssues.FMT_010_EXTENDS_ITSELF, $$"""
        namespace example
        format Base : Shapes { }
        format Shapes : Base { Circle -> "circle $name" }
        """
    )

    @Test
    fun FMT_011() = assertRaises(
        AglFormatIssues.FMT_011_DUPLICATE_FORMAT_SET, $$"""
        namespace example
        format Shapes { Circle -> "circle $name" }
        format Shapes { Square -> "square $name" }
        """
    )

    @Test
    fun FMT_012() = assertRaises(
        AglFormatIssues.FMT_012_DEFINITION_HAS_ERRORS, $$"""
        namespace example
        format Shapes { Circl -> "circle $name" }
        """
    )
}
