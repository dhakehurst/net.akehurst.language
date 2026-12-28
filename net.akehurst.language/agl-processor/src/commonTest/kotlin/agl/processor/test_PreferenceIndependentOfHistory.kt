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
 * The preference filter reads the state below the previous node; a node in a recording state records it
 * (formal definition C1, Def fpref), so the result does not depend on the automaton or on earlier parses (P2).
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

    private fun accepts(sentence: String, build: Boolean, before: List<String>, grammar: String = grammarStr): Boolean {
        val r = Agl.processorFromString<Any, Any>(grammar)
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val p = r.processor!!
        if (build) p.buildFor()
        before.forEach { p.parse(it) }
        val res = p.parse(sentence)
        return null != res.sppt && res.issues.errors.isEmpty()
    }

    @Test
    fun aamam_rejected_in_every_mode() {
        // the only tree needs E's HEIGHT into R1 below Y on 'm', which the preference removes (Y on 'm' left)
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("aapam", "aamampc"))) {
                assertEquals(false, accepts("aamam", build, before), "build=$build, before=$before")
            }
        }
    }

    @Test
    fun aapamz_rejected_in_every_mode() {
        // in the context K W the merged context of Z after 'a' 'p' has the member Y, whose completing graft is statically possible
        // on 'm' (its static lookahead reads RT as any token) and is selected by "Y on 'm' left", which removes E's HEIGHT into R1
        // under Z; in the context H, Z needs a final 'c'. So no tree remains (C1 for merged members, Def fpref)
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("aapaz", "aapamz", "aamamz", "aapa"), listOf("aapaz", "aapamzc"))) {
                assertEquals(false, accepts("aapamz", build, before, grammarMergedMemberStr), "build=$build, before=$before")
                assertEquals(false, accepts("aamamz", build, before, grammarMergedMemberStr), "build=$build, before=$before")
            }
        }
    }

    @Test
    fun aapamapace_rejected_in_every_mode() {
        // the head E over 'ama' in the context Y = 'a' O . E with next 'p': below K, 'p' can follow Y (W = Y 'p' 'b'), so "Y on 'p' left"
        // keeps only the graft completing Y and removes the HEIGHT into R1; below H only R1 matches and the HEIGHT is kept.
        // Both trees of 'aapamapace' go through K and neither is admissible, so it is rejected; 'aapamapacd' goes through H and is accepted.
        // The HEIGHT kept below H must not reach the context K through a shared previous set (formal definition Example 62, F1)
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("aapapacd", "aapamacd", "aapapapace"))) {
                assertEquals(false, accepts("aapamapace", build, before, grammarEx62Str), "build=$build, before=$before")
                assertEquals(true, accepts("aapamapacd", build, before, grammarEx62Str), "build=$build, before=$before")
            }
        }
    }

    @Test
    fun aapamapace_with_same_span_cycle_rejected_in_every_mode() {
        // with a filter a sentence is accepted only if the root has a repetition-free tree (formal definition F2)
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("aapapacd", "aapamacd", "aapapapace"))) {
                assertEquals(false, accepts("aapamapace", build, before, grammarEx62CycleStr), "build=$build, before=$before")
                assertEquals(true, accepts("aapamapacd", build, before, grammarEx62CycleStr), "build=$build, before=$before")
            }
        }
    }

    @Test
    fun aapamapace_with_same_span_cycle_rejected_when_embedded() {
        for (build in listOf(false, true)) {
            for (before in listOf(emptyList(), listOf("<aapapacd>", "<aapamacd>", "<aapapapace>"))) {
                assertEquals(false, accepts("<aapamapace>", build, before, grammarEx62CycleEmbeddedStr), "build=$build, before=$before")
                assertEquals(true, accepts("<aapamapacd>", build, before, grammarEx62CycleEmbeddedStr), "build=$build, before=$before")
            }
        }
    }
}
