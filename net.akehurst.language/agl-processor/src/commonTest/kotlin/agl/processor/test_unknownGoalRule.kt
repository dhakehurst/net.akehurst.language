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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * EC7 (David 22 Dec 2026): a goal rule that the grammar does not have is an error issue of the parse, not an exception.
 */
class test_unknownGoalRule {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                S = 'a' ;
            }
            """.trimIndent()
        )
        const val MSG = "Goal rule 'NoSuchRule' not found in grammar 'test.Test'"
    }

    @Test
    fun parse() {
        val proc = Agl.processorFromStringSimple(grammarStr).processor!!
        val result = proc.parse("a", Agl.parseOptions { goalRuleName("NoSuchRule") })
        assertNull(result.sppt)
        assertEquals(listOf(MSG), result.issues.errors.map { it.message }, result.issues.toString())
    }

    @Test
    fun process() {
        val proc = Agl.processorFromStringSimple(grammarStr).processor!!
        val result = proc.process("a", Agl.options { parse { goalRuleName("NoSuchRule") } })
        assertNull(result.asm)
        assertEquals(listOf(MSG), result.allIssues.errors.map { it.message }, result.allIssues.toString())
    }

    @Test
    fun process_streaming() {
        val proc = Agl.processorFromStringSimple(grammarStr).processor!!
        val result = proc.process("a", Agl.options { parse { goalRuleName("NoSuchRule") }; syntaxAnalysis { streaming(true) } })
        assertNull(result.asm)
        assertEquals(listOf(MSG), result.allIssues.errors.map { it.message }, result.allIssues.toString())
    }

    @Test
    fun known_goal_still_parses() {
        val proc = Agl.processorFromStringSimple(grammarStr).processor!!
        val result = proc.parse("a", Agl.parseOptions { goalRuleName("S") })
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
    }
}
