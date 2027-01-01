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
 * The drop (N1) of a HEIGHT that nests a list in itself applies only when the GRAFT takes the head as an item of the list
 * (formal definition, break-it A1): where the head is grafted as the separator, the nested list may be the only tree.
 */
class test_SelfNestingDropOnlyForItems {

    private fun trees(grammarStr: String, sentence: String): Set<String?> {
        val trees = mutableSetOf<String?>()
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf(sentence.drop(1), sentence + sentence))) {
                val r = Agl.processorFromString<Any, Any>(grammarStr)
                assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
                val p = r.processor!!
                if (build) p.buildFor()
                before.forEach { p.parse(it) }
                val res = p.parse(sentence)
                trees.add(if (res.issues.errors.isEmpty()) res.sppt?.toStringAll?.replace(Regex("\\s+"), " ")?.trim() else null)
            }
        }
        return trees
    }

    @Test
    fun separator_is_the_item_symbol_aaba() {
        val t = trees("namespace test\ngrammar G { S = 'a' | L 'b' | L ; L = [S / S]+ ; }", "aaba")
        // the separator S = L 'b' starts with a nested L; the only tree
        assertEquals(setOf<String?>("S { L { S { 'a' } S { L { S { 'a' } } 'b' } S { 'a' } } }"), t)
    }

    @Test
    fun n2_when_rule_and_head_derive_each_other_by_unit_steps_apaoa() {
        // (N2) (formal definition, break-it C4 (b)): E and R derive each other by unit steps (R = ... | E, E = R | ...), so the HEIGHT that
        // nests R in itself at its start is dropped, and the GRAFT gives the left nested tree
        val t = trees("namespace test\ngrammar G { S = R ; R = E 'o' E | E 'p' E | E ; E = R | 'a' ; }", "apaoa")
        assertEquals(setOf<String?>("S { R { E { R { E { 'a' } 'p' E { 'a' } } } 'o' E { 'a' } } }"), t)
    }
}
