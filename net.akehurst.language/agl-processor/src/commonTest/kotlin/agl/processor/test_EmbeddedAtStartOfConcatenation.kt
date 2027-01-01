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
import net.akehurst.language.api.processor.LanguageProcessor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A rule that is one embedded rule is converted to the embedded rule itself.
 * A concatenation that only starts with an embedded rule is not such a rule: its other items must be kept (P4).
 */
class test_EmbeddedAtStartOfConcatenation {

    private fun proc(grammarStr: String, build: Boolean): LanguageProcessor<Any, Any> = Agl.processorFromString<Any, Any>(grammarStr).let {
        assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
        val p = it.processor!!
        if (build) p.buildFor()
        p
    }

    private fun accepts(grammarStr: String, sentence: String, build: Boolean): Boolean = proc(grammarStr, build).parse(sentence).let {
        null != it.sppt && it.issues.errors.isEmpty()
    }

    private val startsWithEmbedded = """
        namespace test
        grammar I { S = 'b' ; }
        grammar O { S = I::S 'y' ; }
    """.trimIndent()

    private val onlyEmbedded = """
        namespace test
        grammar I { S = 'b' ; }
        grammar O { S = I::S ; }
    """.trimIndent()

    @Test
    fun concatenation_starting_with_embedded_keeps_its_other_items() {
        for (build in listOf(false, true)) {
            assertEquals(true, accepts(startsWithEmbedded, "by", build), "'by', build=$build")
            assertEquals(false, accepts(startsWithEmbedded, "b", build), "'b', build=$build")
        }
    }

    @Test
    fun rule_that_is_only_embedded() {
        for (build in listOf(false, true)) {
            assertEquals(true, accepts(onlyEmbedded, "b", build), "'b', build=$build")
            assertEquals(false, accepts(onlyEmbedded, "by", build), "'by', build=$build")
        }
    }
}
