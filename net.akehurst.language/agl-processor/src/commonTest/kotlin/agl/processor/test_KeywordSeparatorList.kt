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
 * A bounded list whose separator is a keyword terminal (break-it B9): the keyword key first, so the a is read as a separator and the
 * list nests; of the two nested trees with the same key, criterion 1 (f) takes the longer first item (formal definition Def treeorder).
 */
class test_KeywordSeparatorList {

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

    private val sep = "\"[ab]\""

    @Test
    fun longer_first_item_with_pattern_option() {
        val t = trees("namespace test grammar G { S = \"a+\" | L0 ; L0 = [S/$sep]0..2 ; }", "ab", listOf("a", "abb"))
        assertEquals(setOf<String?>("S { L0 { S { L0 { S { L0 { <EMPTY_LIST> } } $sep : 'a' S { L0 { <EMPTY_LIST> } } } } $sep : 'b' S { L0 { <EMPTY_LIST> } } } }"), t)
    }

    @Test
    fun longer_first_item_without_pattern_option() {
        val t = trees("namespace test grammar G { S = L0 ; L0 = [S/$sep]0..2 ; }", "ab", listOf("a", "abb"))
        assertEquals(setOf<String?>("S { L0 { S { L0 { S { L0 { <EMPTY_LIST> } } $sep : 'a' S { L0 { <EMPTY_LIST> } } } } $sep : 'b' S { L0 { <EMPTY_LIST> } } } }"), t)
    }
}
