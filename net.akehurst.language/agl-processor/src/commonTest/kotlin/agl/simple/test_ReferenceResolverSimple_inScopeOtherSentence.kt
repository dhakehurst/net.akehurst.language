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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A member put into the scope of an element with 'in-scope' from another sentence is in a scope of the same path in that sentence.
 * Scopes of the same path in the sentences of a context are one namespace, so the member is found wherever the element's scope is used:
 * in a 'from \$previous...' chain, after 'from E', and through a scope import ('import members-of ...').
 */
class test_ReferenceResolverSimple_inScopeOtherSentence {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = statement* ;
                statement = def | port | view | use ;
                def = 'def' ID ;
                port = 'port' ID 'of' ID ;
                view = 'view' ID 'of' rref ;
                use = 'use' qref ;
                qref = 'q' [rref / '.']+ ;
                rref = ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace test.Test
              import std
              interface Referable { id: String }
              data Def : Referable { }
              data Port : Referable { owner: String }
              data View : Referable { target: Rref }
              data Rref { ref to: Referable }
              data Qref { parts: List<Rref> }
              data Use { qref: Qref }
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            #override-default-transform
            namespace test
            asm-transform Test {
                import-types test.Test
                def: Def() { id := child[1] as String }
                port: Port() { id := child[1] as String  owner := child[3] as String }
                view: View() { id := child[1] as String  target := child[3] as Rref }
                use: Use() { qref := child[1] as Qref }
                qref: Qref() { parts := child[1].children.items as List<Rref> }
                rref: Rref() { to := ${'$'}matchedText as String }
            }
            """.trimIndent()
        )

        fun referenceStr(rule: String) = CrossReferenceString(
            """
            namespace test.Test
                identify Def by id
                identify Port by id in-scope owner
                identify View by id
                scope Def { }
                scope View {
                    import members-of target.to
                }
                references {
                    in View { property target.to refers-to Def }
                    $rule
                }
            """.trimIndent()
        )

        val chainRule = """
            in Qref {
                forall parts {
                    property to when {
                        ${'$'}previous == ${'$'}nothing -> refers-to Referable
                        else -> refers-to Referable from ${'$'}previous.to
                    }
                }
            }
        """.trimIndent()

        val fromRule = """
            in Qref {
                property parts[0].to refers-to Referable
                property parts[1].to refers-to Referable from parts[0].to
            }
        """.trimIndent()

        /** each sentence processed on its own, in order, in one context; the error messages and the targets of each */
        fun test(rule: String, vararg sentences: String): List<Pair<List<String>, List<String>>> {
            val pr = Agl.processorFromStringSimple(grammarStr, typeStr = typesStr, transformStr = transformStr, referenceStr = referenceStr(rule))
            assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val processor = pr.processor!!
            val context = contextAsmSimple()
            return sentences.mapIndexed { i, s ->
                val result = processor.process(s, Agl.options { parse { sentenceIdentity { "s$i" } }; semanticAnalysis { sentenceContext(context) } })
                // the value notation written on one line, so that multi-line values can be matched
                val flat = result.asm!!.asString().replace(Regex("\\(\\s+"), "(").replace(Regex("\\s+\\)"), ")").replace(Regex(",\\s+"), ", ")
                val targets = Regex("to := (Reference[^}]*})").findAll(flat).map { it.groupValues[1] }.toList()
                Pair(result.allIssues.errors.map { it.message }, targets)
            }
        }
    }

    @Test
    fun previous_chain__member_from_other_sentence() = assertEquals(
        Pair(emptyList<String>(), listOf("Reference<test.Test.Def>() { reference := List('A') }", "Reference<test.Test.Port>() { reference := List('p') }")),
        test(chainRule, "def A", "port p of A", "use q A.p").last()
    )

    @Test
    fun previous_chain__unknown_member__error() = assertEquals(
        Pair(listOf("Reference 'x' not resolved, to type(s) [Referable] in scope '/A'"), listOf("Reference<test.Test.Def>() { reference := List('A') }", "Reference() { reference := List('x') }")),
        test(chainRule, "def A", "port p of A", "use q A.x").last()
    )

    @Test
    fun from__member_from_other_sentence() = assertEquals(
        Pair(emptyList<String>(), listOf("Reference<test.Test.Def>() { reference := List('A') }", "Reference<test.Test.Port>() { reference := List('p') }")),
        test(fromRule, "def A", "port p of A", "use q A.p").last()
    )

    @Test
    fun scope_import__member_from_other_sentence() = assertEquals(
        Pair(emptyList<String>(), listOf("Reference<test.Test.View>() { reference := List('V') }", "Reference<test.Test.Port>() { reference := List('p') }")),
        test(chainRule, "def A", "port p of A", "view V of A", "use q V.p").last()
    )

    @Test
    fun owner_after_member__previous_chain() = assertEquals(
        Pair(emptyList<String>(), listOf("Reference<test.Test.Def>() { reference := List('A') }", "Reference<test.Test.Port>() { reference := List('p') }")),
        test(chainRule, "port p of A", "def A", "use q A.p").last()
    )
}
