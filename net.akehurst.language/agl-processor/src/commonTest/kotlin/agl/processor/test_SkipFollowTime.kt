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
import kotlin.test.assertTrue
import kotlin.time.measureTime

/**
 * The follow read for a leaf that needs skip text after it is the least solution of one set per (node, rule), so a cycle of previous links
 * is walked once (break-it B11). Walking every path through the cycle took exponential time: 5 characters took more than 9 s.
 */
class test_SkipFollowTime {

    @Test
    fun cycle_of_previous_links_is_walked_once() {
        val r = Agl.processorFromString<Any, Any>("namespace test grammar G { skip WS = \"\\s+\" ; S = [N2/'b']* ; N2 = N1 S N1 | Z ; N1 = N2? ; Z = ; }")
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val p = r.processor!!
        p.parse("b")
        val sentence = "b".repeat(8)
        var errors = 0
        val t = measureTime { errors = p.parse(sentence).issues.errors.size }
        assertTrue(0 == errors)
        // without the fix 8 characters take hours; with it well under a second, so the bound has a large margin
        assertTrue(t.inWholeSeconds < 20, "parse took $t")
    }
}
