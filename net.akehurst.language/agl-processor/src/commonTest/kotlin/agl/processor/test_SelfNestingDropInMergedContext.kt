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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The HEIGHT that only nests a rule in itself is dropped (formal definition (N1), (N2)) without reading a guard (G2),
 * and in a prefix-merged context only if it is dropped for every member it is a candidate through (G4).
 */
class test_SelfNestingDropInMergedContext {

    // after 'a' the merged context holds R = 'a' . R and A = 'a' . C ; the head R('x') has the GRAFT completing R and the HEIGHT to R = R . 'b'
    private val grammarStr = """
        namespace test
        grammar G {
            S = R | A ;
            R = 'a' R | R 'b' | 'x' ;
            A = 'a' C ;
            C = R 'c' ;
        }
    """.trimIndent()

    private fun parse(sentence: String, build: Boolean, before: List<String>): String? {
        val r = Agl.processorFromString<Any, Any>(grammarStr)
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val p = r.processor!!
        if (build) p.buildFor()
        before.forEach { p.parse(it) }
        val res = p.parse(sentence)
        return if (res.issues.errors.isEmpty()) res.sppt?.toStringAll?.replace(Regex("\\s+"), " ")?.trim() else null
    }

    @Test
    fun axbc_accepted_in_every_mode() {
        // the only tree needs the HEIGHT of R('x') for the member A = 'a' . C, so it is kept, although the member R = 'a' . R drops it
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("axb", "axbc", "ax"))) {
                assertEquals(
                    "S { A { 'a' C { R { R { 'x' } 'b' } 'c' } } }",
                    parse("axbc", build, before),
                    "build=$build, before=$before"
                )
            }
        }
    }

    @Test
    fun axb_tree_independent_of_mode_and_history() {
        // the HEIGHT kept for the member A is made on the shared node and is also grafted into the member R
        // ("nest-free" is relative to the merged contexts); the result is the same in every mode and history
        val trees = mutableSetOf<String?>()
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("axbc", "ax"))) {
                trees.add(parse("axb", build, before))
            }
        }
        assertEquals(1, trees.size, trees.toString())
        assertTrue(null != trees.first(), "axb must be accepted")
    }
}
