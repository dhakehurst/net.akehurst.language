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
 * The parse-time loop check (a tree that leads back to its own node over the same span is not taken) applies only against a node of
 * the same span. A new node of another span is made even if the tree stored for its child at that moment leads back to it: the child
 * can still get a tree that does not, and the read-out passes over only trees in no repetition-free tree (formal definition: Def
 * treeorder, selected tree). Before, the alternative was lost depending on the order the trees arrived, so the pre-built automaton
 * and warm parsers gave another tree than a fresh on-demand parser.
 */
class test_LoopCheckOtherSpan {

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

    private val grammarStr = "namespace test\ngrammar G { S = N2 N1 L2 ; N1 = 'a' N1 | E | N2 ; N2 = N3 | N1 ; N3 = N1 N2 ; L2 = [N2 / N3] 0..3 ; E = ; }"
    private val warm = listOf("a", "aa", "aaa", "aaaa", "aaaaa")

    @Test
    fun aaa() {
        val t = trees(grammarStr, "aaa", warm)
        assertEquals(setOf<String?>("S { N2 { N1 { 'a' N1 { N2 { N3 { N1 { 'a' N1 { E { <EMPTY> } } } N2 { N1 { 'a' N1 { E { <EMPTY> } } } } } } } } } N1 { E { <EMPTY> } } L2 { <EMPTY_LIST> } }"), t)
    }

    @Test
    fun aaaa() {
        val t = trees(grammarStr, "aaaa", warm)
        assertEquals(setOf<String?>("S { N2 { N1 { 'a' N1 { N2 { N3 { N1 { N2 { N3 { N1 { 'a' N1 { E { <EMPTY> } } } N2 { N1 { 'a' N1 { E { <EMPTY> } } } } } } } N2 { N1 { 'a' N1 { E { <EMPTY> } } } } } } } } } N1 { E { <EMPTY> } } L2 { <EMPTY_LIST> } }"), t)
    }

    @Test
    fun aaaaa() {
        val t = trees(grammarStr, "aaaaa", warm)
        assertEquals(setOf<String?>("S { N2 { N1 { 'a' N1 { N2 { N3 { N1 { N2 { N3 { N1 { N2 { N3 { N1 { 'a' N1 { E { <EMPTY> } } } N2 { N1 { 'a' N1 { E { <EMPTY> } } } } } } } N2 { N1 { 'a' N1 { E { <EMPTY> } } } } } } } N2 { N1 { 'a' N1 { E { <EMPTY> } } } } } } } } } N1 { E { <EMPTY> } } L2 { <EMPTY_LIST> } }"), t)
    }
}
