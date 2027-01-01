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
 * The preference rules are decided on finished subtrees and never read the next token or the parser's context,
 * so the result does not depend on the automaton or on earlier parses (P2).
 */
class test_PreferenceIndependentOfHistory {

    private val grammarStr = """
        namespace test
        grammar G {
            S = H Y 'c' | K W ;
            H = 'a' ;
            K = 'a' ;
            W = Y | Y 'p' 'c' ;
            Y = 'a' O E ;
            O = 'p' | 'm' ;
            E = R1 | 'a' ;
            R1 = E 'm' ;
            preference E {
                Y on 'm' left
                R1 on 'p' left
            }
        }
    """.trimIndent()

    // Y and Z are prefix-merged members (same consumed 'a' O) in the context K W, but not in the context H
    private val grammarMergedMemberStr = """
        namespace test
        grammar G {
            S = H Z 'c' | K W ;
            H = 'a' ;
            K = 'a' ;
            W = Y | Y 'p' 'c' | Z ;
            Z = 'a' O E 'z' ;
            Y = 'a' O E ;
            O = 'p' | 'm' ;
            E = R1 | 'a' ;
            R1 = E 'm' ;
            preference E {
                Y on 'm' left
                R1 on 'p' left
            }
        }
    """.trimIndent()

    // Example 62 of the formal definition: after 'a', the contexts H and K give the same state for Y; the shared previous sets
    // must be split by the state a recording node records (F1), else the E of the context K takes the filter outcome of the context H
    private val grammarEx62Str = """
        namespace test
        grammar G {
            S = H Y 'c' 'd' | K W 'c' 'e' ;
            H = 'a' ;
            K = 'a' ;
            W = Y | Y 'p' 'b' ;
            Y = 'a' O E ;
            E = R1 | 'a' ;
            R1 = E O E ;
            O = 'p' | 'm' ;
            preference E {
                R1 on 'p' left
                Y on 'p' left
            }
        }
    """.trimIndent()

    // F2: Example 62 with one more option for E that derives E again over the same text (P = Z E, Z empty): a tree through it
    // repeats E over the same span, so it is not repetition-free and cannot be used to get round the preference
    private val grammarEx62CycleStr = """
        namespace test
        grammar G {
            S = H Y 'c' 'd' | K W 'c' 'e' ;
            H = 'a' ;
            K = 'a' ;
            W = Y | Y 'p' 'b' ;
            Y = 'a' O E ;
            E = R1 | 'a' | P ;
            P = Z E ;
            Z = ;
            R1 = E O E ;
            O = 'p' | 'm' ;
            preference E {
                R1 on 'p' left
                Y on 'p' left
            }
        }
    """.trimIndent()

    // the same grammar embedded: the inner result is the inner core's result, so the same check applies inside (Theorem exact (b))
    private val grammarEx62CycleEmbeddedStr = """
        namespace test
        grammar I {
            S = H Y 'c' 'd' | K W 'c' 'e' ;
            H = 'a' ;
            K = 'a' ;
            W = Y | Y 'p' 'b' ;
            Y = 'a' O E ;
            E = R1 | 'a' | P ;
            P = Z E ;
            Z = ;
            R1 = E O E ;
            O = 'p' | 'm' ;
            preference E {
                R1 on 'p' left
                Y on 'p' left
            }
        }
        grammar G {
            T = '<' I::S '>' ;
        }
    """.trimIndent()

    private fun treeOf(sentence: String, build: Boolean, before: List<String>, grammar: String): String? {
        val r = Agl.processorFromString<Any, Any>(grammar)
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val p = r.processor!!
        if (build) p.buildFor()
        before.forEach { p.parse(it) }
        val res = p.parse(sentence)
        return if (null != res.sppt && res.issues.errors.isEmpty()) res.sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim() else null
    }

    /** the one tree of [sentence], the same in every mode (new parser or pre-built automaton, with and without earlier parses) */
    private fun sameTreeInEveryMode(sentence: String, befores: List<List<String>>, grammar: String = grammarStr): String {
        val trees = mutableSetOf<String?>()
        for (build in listOf(false, true)) for (before in befores) trees.add(treeOf(sentence, build, before, grammar))
        assertEquals(1, trees.size, trees.joinToString("\n"))
        return trees.first() ?: error("$sentence is rejected")
    }

    // A preference never makes a sentence fail (formal definition, Theorem prefsafe): sentences that the earlier next-token filter
    // rejected are accepted, with the same tree in every mode.

    @Test
    fun aamam_accepted_in_every_mode() {
        sameTreeInEveryMode("aamam", listOf(emptyList(), listOf("aapam", "aamampc")))
    }

    @Test
    fun aapamz_accepted_in_every_mode() {
        val befores = listOf(emptyList(), listOf("aapaz", "aapamz", "aamamz", "aapa"), listOf("aapaz", "aapamzc"))
        sameTreeInEveryMode("aapamz", befores, grammarMergedMemberStr)
        sameTreeInEveryMode("aamamz", befores, grammarMergedMemberStr)
    }

    @Test
    fun aapamapace_accepted_in_every_mode() {
        // the line "Y on 'p' left" has no effect (Y is never an operand of R1), so the tree is R1(R1(a m a) p a)
        val befores = listOf(emptyList(), listOf("aapapacd", "aapamacd", "aapapapace"))
        val t = sameTreeInEveryMode("aapamapace", befores, grammarEx62Str)
        assertTrue(t.contains("E { R1 { E { R1 { E { 'a' } O { 'm' } E { 'a' } } } O { 'p' } E { 'a' } } }"), t)
        sameTreeInEveryMode("aapamapacd", befores, grammarEx62Str)
    }

    @Test
    fun aapamapace_with_same_span_cycle_accepted_in_every_mode() {
        val befores = listOf(emptyList(), listOf("aapapacd", "aapamacd", "aapapapace"))
        sameTreeInEveryMode("aapamapace", befores, grammarEx62CycleStr)
        sameTreeInEveryMode("aapamapacd", befores, grammarEx62CycleStr)
    }

    @Test
    fun aapamapace_with_same_span_cycle_accepted_when_embedded() {
        val befores = listOf(emptyList(), listOf("<aapapacd>", "<aapamacd>", "<aapapapace>"))
        sameTreeInEveryMode("<aapamapace>", befores, grammarEx62CycleEmbeddedStr)
        sameTreeInEveryMode("<aapamapacd>", befores, grammarEx62CycleEmbeddedStr)
    }
}
