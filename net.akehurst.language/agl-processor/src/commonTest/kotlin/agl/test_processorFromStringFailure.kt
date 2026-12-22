/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.agl

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * EC4 (David 22 Dec 2026): when the processor cannot be built, processorFromString returns a result
 * with no processor and an error issue; it does not throw.
 */
class test_processorFromStringFailure {

    @Test
    fun grammar_processor_fails() {
        // an unknown goal rule for the grammar of the grammar DSL makes the grammar processor throw
        val res = Agl.processorFromString<Any, Any>(
            """
            namespace test
            grammar G {
              S = 'a' ;
            }
            """.trimIndent(),
            aglOptions = Agl.options { parse { goalRuleName("NoSuchRule") } }
        )
        assertNull(res.processor, res.issues.toString())
        assertTrue(res.issues.errors.any { it.message.startsWith("Unable to create a processor from the grammar definition") }, res.issues.toString())
    }
}
