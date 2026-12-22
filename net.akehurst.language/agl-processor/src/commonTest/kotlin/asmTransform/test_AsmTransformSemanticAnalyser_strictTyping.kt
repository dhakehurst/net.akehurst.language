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
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP68: every rule expression is also typed strictly, the issues found are WARNINGs (to become ERRORs later)
 */
class test_AsmTransformSemanticAnalyser_strictTyping {

    private companion object {
        val GRAMMAR = """
            namespace example
            grammar Shapes {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = circle | square ;
                circle = 'circle' ID ;
                square = 'square' ID ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()

        fun transformIssues(transform: String): Pair<List<String>, List<String>> {
            val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR)).processor!!
            val res = AsmTransformDomainDefault.fromString(
                contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
                AsmTransformString(transform.trimIndent())
            )
            return Pair(res.allIssues.errors.map { it.message }, res.allIssues.warnings.map { it.message })
        }
    }

    @Test
    fun unknown_property_on_child__error() {
        val (errors, warnings) = transformIssues(
            """
            #create-missing-types
            #override-default-transform
            namespace example
            asm-transform Shapes {
                circle: tuple { n := child[1].unknown }
            }
            """
        )
        // EP54 (David 22 Dec 2026): an ERROR (was a warning)
        assertEquals(listOf("Type 'String' has no property 'unknown' (in the transformation rule for 'circle')"), errors)
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun well_typed_rules__no_warning() {
        val (errors, warnings) = transformIssues(
            """
            #create-missing-types
            #override-default-transform
            namespace example
            asm-transform Shapes {
                unit: tuple { items := children }
                circle: tuple { n := child[1].size }
            }
            """
        )
        assertEquals(emptyList(), errors)
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun type_only_rule__no_warning() {
        val (errors, warnings) = transformIssues(
            """
            #override-default-transform
            namespace example
            asm-transform Shapes {
                item: Thing
            }
            """
        )
        assertEquals(emptyList(), errors)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }
}
