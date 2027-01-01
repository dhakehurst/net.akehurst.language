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
 * A drop of a height (self-nesting, (N1)/(N2)) is decided for each rule position of a merged previous on its own. The height is made if it
 * is kept for at least one of them, and it then continues only those rule positions (formal definition: drops in a merged context;
 * C5). An extra alternative of the previous must not change the tree.
 */
class test_DropPerMember {

    private fun trees(grammarStr: String, sentence: String, warm: List<String>): Set<String?> {
        val trees = mutableSetOf<String?>()
        fun run(build: Boolean, before: List<String>) {
            val r = Agl.processorFromString<Any, Any>(grammarStr)
            assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
            val p = r.processor!!
            if (build) p.buildFor()
            before.forEach { p.parse(it) }
            val res = p.parse(sentence)
            trees.add(if (res.issues.errors.isEmpty()) res.sppt?.toStringAll?.replace(Regex("\\s+"), " ")?.trim() else null)
        }
        repeat(4) { run(false, emptyList()) }
        run(true, emptyList())
        run(false, warm)
        run(true, warm)
        return trees
    }

    @Test
    fun bca_without_extra_alternative() {
        val t = trees("namespace test\ngrammar G { S = A ; A = 'c' | A 'a' | 'b' A ; }", "bca", listOf("bc", "bcaa"))
        assertEquals(setOf<String?>("S { A { A { 'b' A { 'c' } } 'a' } }"), t)
    }

    @Test
    fun bca_with_extra_alternative() {
        val t = trees("namespace test\ngrammar G { S = A ; A = 'c' | A 'a' | 'b' A | 'b' B ; B = A 'd' ; }", "bca", listOf("bcad", "bc", "bcaa"))
        assertEquals(setOf<String?>("S { A { A { 'b' A { 'c' } } 'a' } }"), t)
    }

    @Test
    fun bcad_uses_extra_alternative() {
        val t = trees("namespace test\ngrammar G { S = A ; A = 'c' | A 'a' | 'b' A | 'b' B ; B = A 'd' ; }", "bcad", listOf("bca", "bc"))
        assertEquals(setOf<String?>("S { A { 'b' B { A { A { 'c' } 'a' } 'd' } } }"), t)
    }
}
