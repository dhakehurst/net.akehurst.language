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
import net.akehurst.language.api.processor.LanguageProcessor
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A terminal is identified by its kind and its text: the literal '.' and the pattern "." are different terminals,
 * so each must become its own runtime rule. A leaf rule name is not a terminal, so a literal with the same text
 * as a leaf rule name (e.g. 'ID' and leaf ID) is a different terminal too.
 */
class test_TerminalIdentity {

    private fun processor(grammar: String): LanguageProcessor<*, *> {
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        return res.processor ?: error(res.issues.toString())
    }

    private fun parses(proc: LanguageProcessor<*, *>, sentence: String) {
        val p = proc.parse(sentence)
        assertTrue(p.issues.errors.isEmpty(), "'$sentence' should parse: ${p.issues}")
    }

    private fun fails(proc: LanguageProcessor<*, *>, sentence: String) {
        val p = proc.parse(sentence)
        assertTrue(p.issues.errors.isNotEmpty(), "'$sentence' should not parse: ${p.sppt?.toStringAll}")
    }

    @Test
    fun literal_then_pattern_with_same_text() {
        val proc = processor(
            """
            namespace t
            grammar T {
                S = '.' "." ;
            }
            """.trimIndent()
        )
        parses(proc, "..")
        parses(proc, ".a")
        fails(proc, "a.")
    }

    @Test
    fun pattern_then_literal_with_same_text() {
        val proc = processor(
            """
            namespace t
            grammar T {
                S = "." '.' ;
            }
            """.trimIndent()
        )
        parses(proc, "..")
        parses(proc, "a.")
        fails(proc, ".a")
    }

    @Test
    fun leaf_pattern_and_literal_with_same_text() {
        val proc = processor(
            """
            namespace t
            grammar T {
                S = ANY '.' ;
                leaf ANY = "." ;
            }
            """.trimIndent()
        )
        parses(proc, "..")
        parses(proc, "a.")
        fails(proc, ".a")
    }

    @Test
    fun literal_with_same_text_as_leaf_rule_name() {
        val proc = processor(
            """
            namespace t
            grammar T {
                skip leaf WS = "\s+" ;
                S = ID 'ID' ;
                leaf ID = "[a-z]+" ;
            }
            """.trimIndent()
        )
        parses(proc, "x ID")
        fails(proc, "x y")
    }

    @Test
    fun preference_on_pattern_when_only_literal_used() {
        val res = Agl.processorFromStringSimple(
            GrammarString(
                """
                namespace t
                grammar T {
                    skip leaf WS = "\s+" ;
                    E = v | sub ;
                    sub = E '-' E ;
                    leaf v = "[a-z]+" ;

                    preference E {
                        sub on "-" left
                    }
                }
                """.trimIndent()
            )
        )
        assertTrue(res.issues.errors.any { it.message.contains("the terminal \"-\" after 'on' is not used") }, res.issues.toString())
    }

    @Test
    fun preference_on_literal() {
        val proc = processor(
            """
            namespace t
            grammar T {
                skip leaf WS = "\s+" ;
                E = v | add ;
                add = E '+' E ;
                leaf v = "[a-z]+" ;

                preference E {
                    add on '+' left
                }
            }
            """.trimIndent()
        )
        parses(proc, "a + b + c")
    }
}
