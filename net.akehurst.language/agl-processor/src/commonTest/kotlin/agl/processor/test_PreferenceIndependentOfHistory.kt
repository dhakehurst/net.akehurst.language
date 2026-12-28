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

    private fun accepts(sentence: String, build: Boolean, before: List<String>): Boolean {
        val r = Agl.processorFromString<Any, Any>(grammarStr)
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
}
