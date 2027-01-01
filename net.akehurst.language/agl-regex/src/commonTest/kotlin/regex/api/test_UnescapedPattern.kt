/**
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.regex.api

import net.akehurst.language.regex.agl.platformRegex
import kotlin.test.Test
import kotlin.test.assertEquals


// toRegex() gives the pattern as the platform's Regex is to read it (on JS, printed in JavaScript syntax), as platformRegex does
class test_UnescapedPattern {

    @Test
    fun toRegex_backslash() {
        val up = UnescapedPattern("""
            \\
        """.trimIndent())
        val actual = up.toRegex()
        val expected = platformRegex("\\\\")
        assertEquals(expected.pattern, actual.pattern)
    }

    @Test
    fun toRegex_singleQuoteString() {
        val up = UnescapedPattern(
            """
            '(\\\\|\\'|[^'\\])+'
            """.trimIndent()
        )

        val actual = up.toRegex()
        val expected = platformRegex(CommonRegexPatterns.LITERAL.escapedForRegex)
        assertEquals(expected.pattern, actual.pattern)
    }

    @Test
    fun toRegex_doubleQuoteString() {
        val up = UnescapedPattern(
            """
            "(\\"|[^"])+"
            """.trimIndent()
        )

        val actual = up.toRegex()
        val expected = platformRegex(CommonRegexPatterns.PATTERN.escapedForRegex)
        assertEquals(expected.pattern, actual.pattern)
    }

    @Test
    fun toRegex_Whitespace() {
        val up = UnescapedPattern(
            """
            "\s+"
            """.trimIndent()
        )

        val actual = up.toRegex()
        val expected = platformRegex("\"\\s+\"")
        assertEquals(expected.pattern, actual.pattern)
    }

}