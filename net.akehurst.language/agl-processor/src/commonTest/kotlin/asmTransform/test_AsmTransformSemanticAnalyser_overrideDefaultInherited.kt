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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An inherited grammar rule that reaches an overridden rule is re-derived in the extending grammar (EP31 b),
 * so the default transform of the extending grammar has a rule for it.
 * With '#override-default-transform', a rule written for it in an extended rule set is used, not that default.
 */
class test_AsmTransformSemanticAnalyser_overrideDefaultInherited {

    private companion object {
        val GRAMMAR = """
            namespace example
            grammar Base {
                skip leaf WS = "\s+" ;
                unit = q ;
                q = 'q' p ;
                p = a | b ;
                a = 'a' ;
                b = 'b' ;
            }
            grammar Derived : Base {
                override p = a | b | d ;
                d = 'd' ;
            }
        """.trimIndent()
    }

    @Test
    fun rule_written_in_extended_rule_set__is_used_for_re_derived_inherited_rule() {
        val transform = """
            #override-default-transform
            namespace example
            asm-transform Base {
                import-types example.model
                q: Quote() { part := child[1] }
            }
            asm-transform Derived : Base {
            }
        """.trimIndent()
        val types = """
            namespace example.model
              import std
              data Quote {
                cmp var part: Any
              }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(transform))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("q d", Agl.options { parse { goalRuleName("unit") } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val expected = """
            :Unit {
              q = :Quote {
                part = :D { }
              }
            }
        """.trimIndent()
        assertEquals(expected, r.asm!!.asString().trim())
    }
}
