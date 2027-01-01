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
 * An ambiguous choice (`||`) keeps, after the keyword preference, exactly one tree per option, the greatest by the order within
 * that option (formal definition Def treeorder), whichever tree of the option is found first.
 */
class test_AmbiguousChoiceOnePerOption {

    // option 0 of S reaches S over 'aa' with three splits of X Y; option 1 with one tree
    private val grammarStr = """
        namespace test
        grammar G {
            S = X Y || Q ;
            X = 'a'* ;
            Y = 'a'* ;
            Q = 'a' 'a' ;
        }
    """.trimIndent()

    private fun parse(sentence: String, build: Boolean, before: List<String>, rules: String? = null): String? {
        val r = Agl.processorFromString<Any, Any>(rules?.let { "namespace test grammar G { $it }" } ?: grammarStr)
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val p = r.processor!!
        if (build) p.buildFor()
        before.forEach { p.parse(it) }
        val res = p.parse(sentence)
        return if (res.issues.errors.isEmpty()) res.sppt?.toStringAll?.replace(Regex("\\s+"), " ")?.trim() else null
    }

    @Test
    fun one_tree_per_option_independent_of_mode_and_history() {
        val trees = mutableSetOf<String?>()
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("a", "aaa"), listOf("aaa", "aa"))) {
                trees.add(parse("aa", build, before))
            }
        }
        // option 0: of the splits ('aa' , empty), ('a' , 'a'), (empty , 'aa') the first child longest; option 1 kept as well
        assertEquals(setOf<String?>("S|0 { X { 'a' 'a' } Y { <EMPTY_LIST> } } S|1 { Q { 'a' 'a' } }"), trees)
    }

    @Test
    fun one_tree_per_option_when_the_other_option_has_an_empty_last_child() {
        val trees = mutableSetOf<String?>()
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("aa", "a"))) {
                trees.add(parse("a", build, before, "S = X Y || Q ; X = 'a'* ; Y = 'a'* ; Q = 'a' ;"))
            }
        }
        assertEquals(setOf<String?>("S|0 { X { 'a' } Y { <EMPTY_LIST> } } S|1 { Q { 'a' } }"), trees)
    }
}
