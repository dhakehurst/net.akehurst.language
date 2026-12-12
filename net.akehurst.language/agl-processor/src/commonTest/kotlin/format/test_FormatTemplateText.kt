/**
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

package net.akehurst.language.format.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Template text handling: long runs of raw text, and lines whose only content is an expression that formats to "".
 */
class test_FormatTemplateText {

    data class Obj(
        val items: List<String> = listOf("a", "b"),
        val none: List<String> = emptyList(),
    )

    private fun test(format: String, self: Any, expected: String) {
        val types = typesDomain("Test", true) {
            namespace("test") {
                data("Obj") {
                    propertyOf(setOf(VAL, STR), "items", "List") { typeArgument("String") }
                    propertyOf(setOf(VAL, STR), "none", "List") { typeArgument("String") }
                }
            }
        }
        val res = Agl.formatByReflection(FormatString(format), types, self)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(expected, res.sentence)
    }

    @Test
    fun eol_in_template() {
        // '$EOL' in a template is the new line, as documented (was read as a property 'EOL')
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "a$EOL b"
                }
            """.trimIndent(),
            self = Obj(),
            expected = "a\n b"
        )
    }

    @Test
    fun long_raw_text() {
        // a long run of template text with no '$' must not overflow the regex engine's stack (was StackOverflowError on the JVM)
        val lines = (1..200).map { "import a.b.c.D$it" }
        val text = lines.joinToString(separator = "\n")
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "$$text"
                }
            """.trimIndent(),
            self = Obj(),
            expected = text
        )
    }

    @Test
    fun long_raw_text_with_escapes() {
        val text = (1..200).joinToString(separator = "") { "x\\\"y" }
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "$$text"
                }
            """.trimIndent(),
            self = Obj(),
            expected = (1..200).joinToString(separator = "") { "x\"y" }
        )
    }

    @Test
    fun empty_function_line_then_list() {
        test(
            format = $$"""
                namespace test
                fun emptyStr() = ''
                format Test {
                  Obj -> "
                    a {
                      ${emptyStr()}
                      $[items sep $EOL]
                    }
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = """
                a {
                  a
                  b
                }
            """.trimIndent()
        )
    }

    @Test
    fun empty_list_line_then_text() {
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "
                    a {
                      $[none sep $EOL]
                      b
                    }
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = """
                a {
                  b
                }
            """.trimIndent()
        )
    }

    @Test
    fun two_empty_lines_then_list() {
        test(
            format = $$"""
                namespace test
                fun emptyStr() = ''
                format Test {
                  Obj -> "
                    a {
                      $[none sep $EOL]
                      ${emptyStr()}
                      $[items sep $EOL]
                    }
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = """
                a {
                  a
                  b
                }
            """.trimIndent()
        )
    }

    @Test
    fun empty_line_with_different_indent() {
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "
                    a {
                          $[none sep $EOL]
                      b
                    }
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = """
                a {
                  b
                }
            """.trimIndent()
        )
    }

    @Test
    fun empty_last_line() {
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "
                    a
                    $[none sep $EOL]
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = "a"
        )
    }

    @Test
    fun empty_first_line() {
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "
                    $[none sep $EOL]
                    a
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = "a"
        )
    }

    @Test
    fun empty_line_keeps_following_blank_line() {
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "
                    a
                    $[none sep $EOL]

                    b
                    $[items sep $EOL]
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = "a\n\nb\na\nb"
        )
    }

    @Test
    fun empty_inline_expression() {
        test(
            format = $$"""
                namespace test
                format Test {
                  Obj -> "
                    a $[none sep ','] b
                    c
                  "
                }
            """.trimIndent(),
            self = Obj(),
            expected = "a  b\nc"
        )
    }

    @Test
    fun long_string_literal() {
        // a long single-quoted STRING (AglBase) must not overflow the regex engine's stack either
        val str = (1..300).joinToString(separator = "") { "abcd\\'" }
        test(
            format = $$"""
                namespace test
                fun s() = '$$str'
                format Test {
                  Obj -> "${s()}"
                }
            """.trimIndent(),
            self = Obj(),
            expected = (1..300).joinToString(separator = "") { "abcd'" }
        )
    }

}
