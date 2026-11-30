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
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Parse error recovery (issue #20, RC8): parse() gives the tree of the repaired sentence,
 * process() does not analyse it yet (it stops after the parse errors, as without recovery).
 */
class test_ProcessWithParseRecovery {

    private val processor = Agl.processorFromStringSimple(
        GrammarString(
            """
            namespace t
            grammar T {
                skip leaf WS = "\s+" ;
                unit = decl* ;
                decl = 'def' ID ';' ;
                leaf ID = "[a-z]+" ;
            }
            """.trimIndent()
        )
    ).processor!!

    private val withRecovery = Agl.options<Asm, SentenceContext> { parse { errorRecoveryMaxRepairs(10) } }

    @Test
    fun parse_gives_repaired_tree() {
        val sentence = "def a def b;"
        val r = processor.parse(sentence, withRecovery.parse)
        assertEquals(1, r.issues.errors.size, r.issues.toString())
        val sppt = assertNotNull(r.sppt)
        assertEquals(sentence, sppt.asSentence)
    }

    @Test
    fun process_stops_after_parse_errors() {
        val r = processor.process("def a def b;", withRecovery)
        assertEquals(1, r.allIssues.errors.size, r.allIssues.toString())
        assertNull(r.asm)
        assertNotNull(r.parse?.sppt)
    }

    @Test
    fun process_without_errors_unchanged() {
        val r = processor.process("def a; def b;", withRecovery)
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertNotNull(r.asm)
    }
}
