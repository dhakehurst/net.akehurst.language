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

package net.akehurst.language.agl.language.reference

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.expressions.api.CastExpression
import net.akehurst.language.expressions.api.TypeTestExpression
import net.akehurst.language.expressions.api.UnionTypeReference
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Union types in the references DSL: in 'identify T by e1 | e2', a '|' after 'as' or 'is' is part of a union type,
 * so two identifying expressions are written '(e as A) | b' (see 'Union types' in the expressions documentation).
 */
class test_References_unionTypes {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = member* ;
                member = def | other ;
                def = 'def' ID ;
                other = 'other' ID ;
                leaf ID = "[a-z]+" ;
            }
            """.trimIndent()
        )

        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun identifyingExpressions(references: String) =
            CrossReferenceDomainDefault.fromString(contextFromTypesDomain(processor.typesDomain), CrossReferenceString(references)).let { res ->
                assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
                res.asm!!.declarationsForNamespace.first().scopeDefinition.first().identifiables.first().identifiedByAlternatives
            }
    }

    @Test
    fun bar_after_as__is_part_of_the_union_type() {
        val exprs = identifyingExpressions(
            """
            namespace test
                references Test {
                    refer-to Def by id as String | Other
                }
            """.trimIndent()
        )
        assertEquals(1, exprs.size)
        val cast = assertIs<CastExpression>(exprs[0])
        assertIs<UnionTypeReference>(cast.targetType)
    }

    @Test
    fun grouped_cast__then_bar_separates_expressions() {
        val exprs = identifyingExpressions(
            """
            namespace test
                references Test {
                    refer-to Def by (id as String) | id
                }
            """.trimIndent()
        )
        assertEquals(2, exprs.size)
    }

    @Test
    fun bar_after_is__is_part_of_the_union_type() {
        val exprs = identifyingExpressions(
            """
            namespace test
                references Test {
                    refer-to Def by id is String | Other
                }
            """.trimIndent()
        )
        assertEquals(1, exprs.size)
        val tt = assertIs<TypeTestExpression>(exprs[0])
        assertEquals(2, assertIs<UnionTypeReference>(tt.targetType).alternatives.size)
    }

    @Test
    fun three_alternatives() {
        val exprs = identifyingExpressions(
            """
            namespace test
                references Test {
                    refer-to Def by id as String | Other | Def
                }
            """.trimIndent()
        )
        assertEquals(1, exprs.size)
        val cast = assertIs<CastExpression>(exprs[0])
        assertEquals(3, assertIs<UnionTypeReference>(cast.targetType).alternatives.size)
    }

    @Test
    fun name_that_is_not_a_type__error_with_hint() {
        val res = CrossReferenceDomainDefault.fromString(
            contextFromTypesDomain(processor.typesDomain), CrossReferenceString(
                """
                namespace test
                    references Test {
                        refer-to Def by id as String | id
                    }
                """.trimIndent()
            )
        )
        val errs = res.allIssues.errors
        assertTrue(errs.any { it.hint == "To separate identifying expressions, write (e as A) | b." }, errs.toString())
    }
}
