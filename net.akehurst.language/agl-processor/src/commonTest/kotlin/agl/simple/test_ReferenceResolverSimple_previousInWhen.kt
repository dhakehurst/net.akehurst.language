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
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reference DSL: '\$previous' in the 'when' conditions inside a 'forall' (EP34, David 2026-12-05).
 * It is '\$nothing' for the first element, so the first name of a chain can be looked up from a computed element
 * (e.g. KerML: the first feature of a connector end chain is resolved from the Connector's owning namespace).
 */
class test_ReferenceResolverSimple_previousInWhen {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = def* ;
                def = 'def' ID '{' member* '}' ;
                member = def | feat | link ;
                feat = 'feat' ID typing? ;
                typing = ':' qualifiedName ;
                link = 'link' chain ;
                chain = [qualifiedName / '.']+ ;
                qualifiedName = ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )

        fun referenceStr(firstFrom: String) = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    identify Feat by id

                    scope Def { }
                    scope Feat {
                        inherit forall typing.qualifiedName members-of id
                    }

                    in QualifiedName { property id refers-to Def }
                    in Link {
                        forall chain {
                            property id when {
                                ${'$'}previous == ${'$'}nothing -> refers-to Feat$firstFrom
                                else -> refers-to Feat from ${'$'}previous.id
                            }
                        }
                    }
                }
            """.trimIndent()
        )

        fun processor(firstFrom: String) = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(firstFrom)).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        val sentence = """
            def D { feat h }
            def E { feat h }
            def O {
              feat a : D
              def C {
                feat a : E
                link a.h
              }
            }
        """.trimIndent()

        /** the targets of the references of the 'link' chain, in order */
        fun linkTargets(firstFrom: String): List<String> {
            val p = processor(firstFrom)
            assertEquals(emptyList(), p.crossReferenceDomain.let { p.allIssues.errors.map { it.message } })
            val result = p.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
            val refs = result.semanticAnalysis!!.resolvedReferences
            // the last two references resolved are 'a' and 'h' of the link
            return refs.takeLast(2).map { it.target.toString() }
        }
    }

    @Test
    fun first_element_normal_lookup() {
        // no 'from' for the first element: 'a' is found in C (the innermost scope), so 'h' is a member of E
        val t = linkTargets("")
        assertEquals(listOf(":Feat[O.C.a]", ":Feat[E.h]"), t)
    }

    @Test
    fun first_element_from_computed_element() {
        // the first element is looked up from the owner of the scope that the link is in (C), i.e. outwards from O: 'a' is O's, 'h' a member of D
        val t = linkTargets(" from ${'$'}owner.${'$'}owner")
        assertEquals(listOf(":Feat[O.a]", ":Feat[D.h]"), t)
    }
}
