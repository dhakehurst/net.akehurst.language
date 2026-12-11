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
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * BT4 (David 2026-12-11): a transformation must not set a derived ('drv') property, it sets the stored properties it is derived from.
 */
class test_AsmTransformSemanticAnalyser_derivedProperty {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'ref'? ID ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Usage {
                cmp var str name: String?
                cmp var str isComposite: Boolean?
                drv isReference: Boolean?
              }
              data Holder {
                cmp var str usage: Usage?
              }
        """.trimIndent()

        fun errors(transform: String): List<String> {
            val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
            val res = AsmTransformDomainDefault.fromString(
                contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
                AsmTransformString(transform.trimIndent())
            )
            return res.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun rule_sets_derived_property__error() {
        val errs = errors(
            """
            namespace test
            asm-transform Test {
                import-types test.model
                S: Usage() { name := child[1]  isReference := child[0] != ${'$'}nothing }
            }
            """
        )
        assertTrue(errs.any { it.startsWith("Property 'Usage.isReference' is derived, it cannot be set (in the transformation rule for 'S')") }, errs.toString())
    }

    @Test
    fun nested_created_object_sets_derived_property__error() {
        val errs = errors(
            """
            namespace test
            asm-transform Test {
                import-types test.model
                S: Holder() { usage := Usage() { isReference := true } }
            }
            """
        )
        assertTrue(errs.any { it.startsWith("Property 'Usage.isReference' is derived, it cannot be set") }, errs.toString())
    }

    @Test
    fun stored_property__no_error() {
        val errs = errors(
            """
            namespace test
            asm-transform Test {
                import-types test.model
                S: Usage() { name := child[1]  isComposite := child[0] == ${'$'}nothing }
            }
            """
        )
        assertEquals(emptyList(), errs)
    }
}
