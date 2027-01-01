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

/**
 * The keyword read-out of a long ambiguous run of keywords does not recurse along the run, so it needs no deep stack (break-it B12):
 * these overflowed the stack at 5,000 characters.
 */
class test_LongKeywordRuns {

    private fun accepts(rules: String, n: Int) {
        val r = Agl.processorFromString<Any, Any>("namespace test grammar G { $rules }")
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        val res = r.processor!!.parse("a".repeat(n))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(null != res.sppt)
    }

    @Test
    fun list_of_short_and_long_keywords() = accepts("S = X* ; X = 'a' | 'aa' ;", 5000)

    @Test
    fun left_recursive_short_and_long_steps() = accepts("S = S 'a' | 'a' | S 'a' 'a' ;", 5000)
}
