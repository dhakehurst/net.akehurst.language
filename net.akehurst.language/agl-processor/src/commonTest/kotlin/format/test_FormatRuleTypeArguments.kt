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

package net.akehurst.language.format.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP59 (David 2026-12-14): a format rule for a type with type parameters written without type arguments (e.g. 'Pair')
 * matches that type with any type arguments; a rule with type arguments (e.g. 'Pair<String, Decl>') is more specific.
 */
class test_FormatRuleTypeArguments {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                rule = NAME '{' decl* '}' ;
                decl = NAME ':' NAME ';' ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Rule {
                cmp var name: String
                cmp var declaration: Map<String, Decl>
              }
              data Decl {
                cmp var name: String
                cmp var value: String
              }
        """.trimIndent()
        val TRANSFORM = """
            namespace test
            asm-transform Test {
                import-types test.model
                rule: Rule() { name := child[0]  declaration := (with(child[2]) children as List<Decl>).map({ d -> Pair(d.name, d) }).asMap as Map<String, Decl> }
                decl: Decl() { name := child[0]  value := child[2] }
            }
        """.trimIndent()

        fun format(pairRules: String): String? {
            val fmt = """
                namespace test
                  import std
                  import test.model
                  format Test {
                    Rule -> "${'$'}name { ${'$'}[declaration sep ', ' via D] }"
                  }
                  format D {
                    $pairRules
                  }
            """.trimIndent()
            val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(TRANSFORM), formatterStr = FormatString(fmt))
            assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val p = pr.processor!!
            val r = p.process("r { a : x ; b : y ; }")
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            @Suppress("UNCHECKED_CAST")
            val fr = (p as LanguageProcessor<Any, Any>).formatAsm(r.asm!!)
            assertTrue(fr.issues.errors.isEmpty(), fr.issues.toString())
            return fr.sentence
        }
    }

    @Test
    fun rule_without_type_arguments_matches_any() {
        assertEquals("r { a, b }", format("Pair -> \"${'$'}first\""))
    }

    @Test
    fun rule_with_type_arguments_matches() {
        assertEquals("r { a=x, b=y }", format("Pair<String, Decl> -> \"${'$'}{second.name}=${'$'}{second.value}\""))
    }

    @Test
    fun rule_with_type_arguments_is_more_specific() {
        assertEquals(
            "r { a=x, b=y }",
            format("Pair -> \"${'$'}first\"\n    Pair<String, Decl> -> \"${'$'}{second.name}=${'$'}{second.value}\"")
        )
    }
}
