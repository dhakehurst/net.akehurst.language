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
 * Reference DSL: a rule of a containing element that navigates to a referring property of another element
 * (e.g. 'in Connect { property portRef.ref.id refers-to Port ... }') wins over the rule for that element's own type
 * (e.g. the generic 'in Ref { property id refers-to Def | Port | Part }'): the generic rule is not used for that property.
 * Where no specific rule applies, the generic rule is used.
 */
class test_ReferenceResolverSimple_specificRuleWins {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = statement* ;
                statement = def | port | part | connect | use ;
                def = 'def' ID ;
                port = 'port' ID 'of' owner ;
                part = 'part' ID ':' type 'in' owner ;
                connect = 'connect' partRef '.' portRef 'in' owner ;
                use = 'use' ref ;
                owner = ref ;
                type = ref ;
                partRef = ref ;
                portRef = ref ;
                ref = ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )

        fun referenceStr(generic: Boolean) = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    refer-to Port by id in-scope owner.ref.&id.reference
                    refer-to Part by id in-scope owner.ref.&id.reference

                    scope Def { }

                    ${if (generic) "in Ref { property id refers-to Def | Port | Part }" else ""}
                    in Connect {
                        property owner.ref.id refers-to Def
                        property partRef.ref.id refers-to Part from owner.ref.id
                        property portRef.ref.id refers-to Port from (partRef.ref.id as Part).type.ref.id
                    }
                }
            """.trimIndent()
        )

        fun processor(generic: Boolean) = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(generic)).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        val withGeneric by lazy { processor(true) }

        fun test(sentence: String): List<String> {
            val result = withGeneric.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            return result.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun specific_rule_resolves__generic_rule_not_used() = assertEquals(
        emptyList(),
        test("def Heater def Machine port power of Heater part h : Heater in Machine connect h . power in Machine")
    )

    @Test
    fun specific_rule_fails__generic_rule_not_used() = assertEquals(
        listOf("Reference 'water' not resolved, to type(s) [Port] in scope '/'"),
        test("def Heater def Machine port power of Heater part h : Heater in Machine connect h . water in Machine")
    )

    @Test
    fun no_specific_rule__generic_rule_used() = assertEquals(
        listOf("Reference 'nosuch' not resolved, to type(s) [Def, Port, Part] in scope '/'"),
        test("def Heater use Heater use nosuch")
    )

    @Test
    fun no_specific_rule__generic_rule_does_not_find_scoped_name() = assertEquals(
        listOf("Reference 'power' not resolved, to type(s) [Def, Port, Part] in scope '/'"),
        test("def Heater port power of Heater use power")
    )
}
