/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.sentence.common

import net.akehurst.language.sentence.api.InputLocation
import kotlin.test.Test
import kotlin.test.assertEquals

class test_SentenceDefault_locationFor {

    private companion object {
        // the line lookup as it was before the binary search, used as the expected result
        fun linearLocationFor(s: SentenceDefault, position: Int, length: Int): InputLocation {
            val eols = s.eolPositions
            return when {
                0 == position -> InputLocation(position, 1, 1, length, null)
                eols.isEmpty() -> InputLocation(position, position + 1, 1, length, null)
                else -> {
                    val line = eols.indexOfLast { it < position }
                    when (line) {
                        -1 -> InputLocation(position, position + 1, 1, length, null)
                        else -> s.locationInLine(line + 1, position, length)
                    }
                }
            }
        }

        fun checkAllPositions(text: String) {
            val s = SentenceDefault(text, null)
            for (position in -1..text.length + 1) {
                for (length in 0..2) {
                    assertEquals(linearLocationFor(s, position, length), s.locationFor(position, length), "text='${text.replace("\n", "\\n")}' position=$position length=$length")
                }
            }
        }
    }

    @Test
    fun empty_text() = checkAllPositions("")

    @Test
    fun no_eol() = checkAllPositions("abc")

    @Test
    fun only_eol() = checkAllPositions("\n")

    @Test
    fun only_eols() = checkAllPositions("\n\n\n")

    @Test
    fun leading_eol() = checkAllPositions("\nabc")

    @Test
    fun trailing_eol() = checkAllPositions("abc\n")

    @Test
    fun several_lines() = checkAllPositions("a\nbb\n\nccc\nd")

    @Test
    fun crlf() = checkAllPositions("a\r\nbb\r\n\r\nc")

    @Test
    fun many_lines() = checkAllPositions((1..200).joinToString("\n") { "x".repeat(it % 7) })

    @Test
    fun explicit_values() {
        val s = SentenceDefault("ab\ncd\n\nef", null)
        assertEquals(InputLocation(0, 1, 1, 1, null), s.locationFor(0, 1))
        assertEquals(InputLocation(2, 3, 1, 1, null), s.locationFor(2, 1))  // on the first eol
        assertEquals(InputLocation(3, 1, 2, 1, null), s.locationFor(3, 1))  // just after the first eol
        assertEquals(InputLocation(5, 3, 2, 1, null), s.locationFor(5, 1))  // on the second eol
        assertEquals(InputLocation(6, 1, 3, 1, null), s.locationFor(6, 1))  // empty line (on the third eol)
        assertEquals(InputLocation(7, 1, 4, 1, null), s.locationFor(7, 1))
        assertEquals(InputLocation(9, 3, 4, 0, null), s.locationFor(9, 0))  // end of text
    }

}
