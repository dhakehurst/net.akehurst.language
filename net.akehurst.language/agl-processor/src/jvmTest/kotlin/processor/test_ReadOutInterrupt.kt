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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.parser.api.ParseInterrupt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The keyword read-out at the end of a parse stops when the parse is asked to stop (break-it B14). The interrupt here answers only while
 * the read-out runs (seen from the call stack), so the parse itself is never stopped: the result shows whether the read-out looked.
 */
class test_ReadOutInterrupt {

    private class ReadOutOnlyInterrupt : ParseInterrupt {
        var askedInReadOut = 0
        override val message: String?
            get() = if (Throwable().stackTrace.any { it.methodName == "keywordReadOut" }) {
                askedInReadOut++
                "stop"
            } else null

        override fun interrupt(message: String) = Unit
    }

    @Test
    fun long_read_out_stops() {
        // many empty cycles: a long keyword read-out
        val grammar = "namespace test grammar G { S = Z | S 'a' A | L0 L1 ; A = L2 'b' | Z ; B = S | S L3 ; L0 = S* ; L1 = [B/A]+ ; L2 = [A/'b']2..3 ; L3 = [S/'a']0..2 ; Z = ; }"
        val r = Agl.processorFromString<Any, Any>(grammar)
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val p = r.processor!!
        val opts = p.parseOptionsDefault()
        val interrupt = ReadOutOnlyInterrupt()
        opts.interrupt = interrupt
        val res = p.parse("a".repeat(12), opts)
        assertTrue(interrupt.askedInReadOut > 0, "the read-out never asked")
        assertEquals(null, res.sppt)
        assertEquals(listOf("The Parser was terminated: stop"), res.issues.errors.map { it.message })
    }
}
