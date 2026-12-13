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

package net.akehurst.language.regex.agl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_RegexPlatform_stackOverflow {

    // java.util.regex recurses once per repetition of this group, so a long string overflows the stack
    private val pattern = "\"(?:[^\"\\\\]|\\\\.)*\""

    private fun onSmallStack(block: () -> Unit) {
        var error: Throwable? = null
        val t = Thread(null, { try { block() } catch (e: Throwable) { error = e } }, "small-stack", 256L * 1024)
        t.start()
        t.join()
        error?.let { throw it }
    }

    @Test
    fun long_string_falls_back_to_agl_engine() {
        val text = "x=\"" + "ab\\\"".repeat(50_000) + "\";"
        val expected = text.substring(2, text.length - 1)
        val regex = RegexEnginePlatform.createFor(pattern)
        onSmallStack {
            assertEquals(expected, regex.matchAt(text, 2)?.matchedText)
            assertTrue(regex.matchesAt(text, 2))
            assertEquals(null, regex.matchAt(text, 0))
            assertEquals(false, regex.matchesAt(text, 0))
        }
    }

    @Test
    fun short_string_uses_platform_engine() {
        val regex = RegexEnginePlatform.createFor(pattern)
        assertEquals("\"a\\\"b\"", regex.matchAt("x=\"a\\\"b\";", 2)?.matchedText)
    }
}
