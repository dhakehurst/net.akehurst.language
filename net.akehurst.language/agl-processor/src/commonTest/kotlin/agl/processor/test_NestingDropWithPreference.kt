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
 * (N3) drops a head that nests a list at its start only when the head has no preference rule (formal definition (N3), break-it B3):
 * a preference rule decides those heads. The result is the same for every new parser, for the pre-built automaton and after earlier parses.
 */
class test_NestingDropWithPreference {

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

    private fun g(rules: String) = "namespace test\ngrammar G { $rules }"

    @Test
    fun list_with_preference_accepted_xmxpx() {
        val t = trees(g("S = E ; E = 'x' | L ; L = [E/O]+ ; O = '*' | '+' ; preference E { L ITEM on '*' left }"), "x*x+x", listOf("x*x", "x+x*x"))
        // one line for the list: the list stays flat (formal definition, Def refused, list items)
        assertEquals(setOf<String?>("S { E { L { E { 'x' } O { '*' } E { 'x' } O { '+' } E { 'x' } } } }"), t)
    }

    @Test
    fun list_options_accepted_xp() {
        val rules = "S = E ; E = R1 | R2 | 'x' ; R1 = [E/'*']* ; R2 = [E/O]+ ; O = '+' ; preference E {\n R2 ITEM on '+' left\n R1 ITEM on '+' left\n }"
        val t = trees(g(rules), "x+", listOf("x+x", "x"))
        // a preference never makes a sentence fail
        assertEquals(setOf<String?>("S { E { R2 { E { 'x' } O { '+' } E { R1 { <EMPTY_LIST> } } } } }"), t)
    }

    @Test
    fun list_option_for_inner_item_mxpm() {
        val rules = "S = '*' E ; E = 'x' | R1 | R2 ; R1 = E E ; R2 = [E/O]* ; O = '*' | '+' ; preference E {\n R1 on '+' right\n R2 ITEM on '+' left\n }"
        val t = trees(g(rules), "*x+*", listOf("*x+", "*x+*x"))
        assertEquals(setOf<String?>("S { '*' E { R2 { E { 'x' } O { '+' } E { R2 { <EMPTY_LIST> } } O { '*' } E { R2 { <EMPTY_LIST> } } } } }"), t)
    }
}
