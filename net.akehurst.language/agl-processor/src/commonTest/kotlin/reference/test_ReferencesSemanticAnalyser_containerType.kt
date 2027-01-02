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
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP29 (David 2026-12-03): '$container' has the static type of the types that can contain the element
 * (have a composite property that can hold it): that type, or a union of them. A property of '$container' is allowed
 * when all of them have it (EP20); otherwise a cast is needed.
 */
class test_ReferencesSemanticAnalyser_containerType {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = member* ;
                member = pkgMember | other ;
                pkgMember = vis? item ;
                other = 'other' ID item ;
                item = 'item' ID ;
                thing = 'thing' ID ;
                holder = vis? thing ;
                holder2 = vis? thing ;
                vis = 'private' | 'public' ;
                leaf ID = "[a-z]+" ;
            }
            """.trimIndent()
        )

        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun errorsFor(references: String): List<String> {
            val res = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(processor.typesDomain), CrossReferenceString(references))
            return res.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun all_containers_have_the_property__no_cast_needed() {
        // a Thing is contained only by a Holder or a Holder2, both have 'vis'
        val errors = errorsFor(
            """
            namespace test
                references Test {
                    refer-to Thing by id visibility ${'$'}container.vis
                }
            """.trimIndent()
        )
        assertEquals(emptyList(), errors)
    }

    @Test
    fun one_container__its_type() {
        // an Item is contained by a PkgMember or an Other; only PkgMember has 'vis'
        val errors = errorsFor(
            """
            namespace test
                references Test {
                    refer-to Item by id visibility ${'$'}container.vis
                }
            """.trimIndent()
        )
        assertEquals(1, errors.size, errors.toString())
    }

    @Test
    fun not_all_containers_have_the_property__cast() {
        val errors = errorsFor(
            """
            namespace test
                references Test {
                    refer-to Item by id visibility (${'$'}container as? PkgMember).vis
                }
            """.trimIndent()
        )
        assertEquals(emptyList(), errors)
    }
}
