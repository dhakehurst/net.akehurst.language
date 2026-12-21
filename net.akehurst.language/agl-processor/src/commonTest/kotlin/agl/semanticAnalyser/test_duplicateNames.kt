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

package net.akehurst.language.agl.semanticAnalyser

import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * A name given twice in a keyed list is reported by the semantic analyser, not the syntax analyser,
 * and both elements are kept; find functions give the first (2_architecture/keyed-collections.md KL7).
 */
class test_duplicateNames {

    private fun errorsOf(issues: Iterable<net.akehurst.language.issues.api.LanguageIssue>) =
        issues.filter { it.kind == net.akehurst.language.issues.api.LanguageIssueKind.ERROR }.map { Pair(it.phase, it.message) }

    @Test
    fun base_definition_twice() {
        val res = Agl.registry.agl.base.processor!!.process(
            """
            namespace test
              definition A
              definition A
            """.trimIndent()
        )
        assertEquals(
            listOf(Pair(LanguageProcessorPhase.SEMANTIC_ANALYSIS, "Namespace 'test' already contains a definition named 'A'")),
            errorsOf(res.allIssues)
        )
        val dom = res.asm as Domain<*, *>
        assertEquals(2, dom.namespace[0].definition.size)
    }

    @Test
    fun types_type_twice() {
        val res = Agl.registry.agl.types.processor!!.process(
            """
            namespace test
              data A {
                a: String
              }
              data A {
                b: String
              }
            """.trimIndent()
        )
        assertEquals(
            listOf(Pair(LanguageProcessorPhase.SEMANTIC_ANALYSIS, "Namespace 'test' already contains a type named 'A'")),
            errorsOf(res.allIssues)
        )
        val dom = assertNotNull(res.asm as TypesDomain?)
        val ns = dom.findNamespaceOrNull(QualifiedName("test"))!!
        val defs = ns.definition.filter { it.name == SimpleName("A") }
        assertEquals(2, defs.size)
        assertSame(defs[0], ns.findOwnedDefinitionOrNull(SimpleName("A")))
    }

    @Test
    fun types_property_twice__first_is_found() {
        val res = Agl.registry.agl.types.processor!!.process(
            """
            namespace test
              data A {
                a: String
                a: Integer
              }
            """.trimIndent()
        )
        assertEquals(
            listOf(Pair(LanguageProcessorPhase.SEMANTIC_ANALYSIS, "Property 'a' of 'test.A' is already declared by a property")),
            errorsOf(res.allIssues)
        )
        val a = assertNotNull(res.asm).findFirstDefinitionByPossiblyQualifiedNameOrNull(QualifiedName("test.A")) as StructuredType
        assertEquals(2, a.property.size)
        assertEquals("String", a.findOwnedPropertyOrNull(net.akehurst.language.types.api.PropertyName("a"))!!.typeInstance.typeName.value)
        assertEquals("String", a.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName("a"))!!.typeInstance.typeName.value)
    }

    @Test
    fun grammar_twice_in_a_namespace() {
        val res = Agl.registry.agl.grammar.processor!!.process(
            """
            namespace test
            grammar G {
                a = 'a' ;
            }
            grammar G {
                b = 'b' ;
            }
            """.trimIndent()
        )
        assertEquals(
            listOf(Pair(LanguageProcessorPhase.SEMANTIC_ANALYSIS, "Namespace 'test' already contains a grammar named 'G'")),
            errorsOf(res.allIssues).filter { it.second.contains("already contains") }
        )
    }

}
