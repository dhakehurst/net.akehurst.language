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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 'property p refers-to T by global-identifier' (N1, I5, I10, David 16 Dec 2026): the value of 'p' is the declared global identity
 * ('globally-identify') of the target, which is found by that identity, not in the scopes.
 */
class test_ReferenceResolverSimple_byGlobalIdentifier {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = element* ;
                element = def | use | link ;
                def = 'def' ID 'key' KEY ;
                use = 'use' ID '->' TARGET ;
                link = 'link' ID '->' TARGET ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
                leaf KEY = "#[0-9]+" ;
                leaf TARGET = "#?[A-Za-z0-9_]+" ;
            }
            """.trimIndent()
        )

        fun referenceStr(body: String) = CrossReferenceString(
            """
            namespace test.Test
                globally-identify Def by List(key)
                refer-to Def by id
                refer-to Use by id
                refer-to Link by id
                $body
            """.trimIndent()
        )

        const val USE_BY_GLOBAL = "references { in Use { property target refers-to Def by global-identifier } }"

        fun process(sentence: String, body: String = USE_BY_GLOBAL): ProcessResult<Asm> {
            val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(body)).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            return result
        }

        fun definitionErrors(body: String): List<String> {
            val p = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr).processor!!
            val res = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), referenceStr(body))
            return res.allIssues.errors.map { it.message }
        }

        fun elementsOfType(result: ProcessResult<Asm>, typeName: String): List<AsmStructure> =
            result.asm!!.root.flatMap { r -> (r as List<*>) } // the goal rule 'unit = element*' is a List (A33)
                .flatMap { v -> if (v is Collection<*>) v.filterIsInstance<AsmStructure>() else listOfNotNull(v as? AsmStructure) }
                .filter { it.qualifiedTypeName.last.value == typeName }

        fun targetOf(use: AsmStructure): AsmReference = use.getProperty(PropertyValueName("target")) as AsmReference

        fun idOf(el: AsmStructure?): Any? = el?.getPropertyOrNull(PropertyValueName("id"))?.let { (it as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: it }
    }

    @Test
    fun resolves_by_global_identity() {
        val result = process("def a key #1 def b key #2 use u -> #2")
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        val ref = targetOf(elementsOfType(result, "Use").single())
        assertNotNull(ref.value)
        assertEquals("b", idOf(ref.value))
        assertEquals(listOf("#2"), ref.reference.part)
    }

    @Test
    fun the_global_identity_can_be_given_before_the_target() {
        val result = process("use u -> #1 def a key #1")
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals("a", idOf(targetOf(elementsOfType(result, "Use").single()).value))
    }

    @Test
    fun not_found__error() {
        val result = process("def a key #1 use u -> #9")
        val e = result.allIssues.errors.map { it.message }
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("Reference '#9' not resolved, no element of type(s)"), e.toString())
        val ref = targetOf(elementsOfType(result, "Use").single())
        assertNull(ref.value)
        assertEquals(net.akehurst.kotlinx.utils.ResolutionState.FAILED, ref.resolution, "a reference that is not found is FAILED")
    }

    @Test
    fun found_more_than_once__error() {
        val result = process("def a key #1 def b key #1 use u -> #1")
        val e = result.allIssues.errors.map { it.message }
        assertTrue(e.any { it.startsWith("Reference '#1' is ambiguous, 2 elements of type(s)") }, e.toString())
        assertNull(targetOf(elementsOfType(result, "Use").single()).value)
    }

    @Test
    fun the_scopes_are_not_used() {
        // 'a' is the name of the Def (in the scopes), not its global identity
        val result = process("def a key #1 use u -> a")
        val e = result.allIssues.errors.map { it.message }
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("Reference 'a' not resolved, no element of type(s)"), e.toString())
    }

    @Test
    fun target_type_without_globally_identify__static_error() {
        val e = definitionErrors("references { in Link { property target refers-to Use by global-identifier } }")
        assertTrue(e.any { it.contains("'by global-identifier' needs a global identity for 'Use', but there is no 'globally-identify' for it or a supertype") }, e.toString())
    }

    @Test
    fun with_from__static_error() {
        val e = definitionErrors("references { in Use { property target refers-to Def by global-identifier from id } }")
        assertTrue(e.any { it.contains("'from' can't be used with it") }, e.toString())
    }

    @Test
    fun global_identity_used_for_lookup_reads_a_reference__static_error() {
        // I10: the identity of Use reads its reference 'target' (to a Def), but it is used to look up 'Link.target'
        val e = definitionErrors(
            """
            globally-identify Use by List(target.key)
            references {
                in Use { property target refers-to Def by global-identifier }
                in Link { property target refers-to Use by global-identifier }
            }
            """.trimIndent()
        )
        assertTrue(e.any { it.contains("which reads the reference 'target'") }, e.toString())
    }

    @Test
    fun global_identity_reads_the_written_name__static_error() {
        // identity design rule 3: an identity never reads '&p', not even the written name of a reference
        val e = definitionErrors(
            """
            globally-identify Use by &target.reference
            references {
                in Use { property target refers-to Def by global-identifier }
                in Link { property target refers-to Use by global-identifier }
            }
            """.trimIndent()
        )
        assertTrue(e.any { it.contains("reads the reference '&target' itself") }, e.toString())
    }

    @Test
    fun global_identity_not_used_for_lookup_may_read_a_reference() {
        // GI4: an identity that is not used to look up a reference is evaluated after the references are resolved, it may read them
        val e = definitionErrors(
            """
            globally-identify Use by List(target.key)
            references {
                in Use { property target refers-to Def by global-identifier }
            }
            """.trimIndent()
        )
        assertEquals(emptyList(), e)
    }

    @Test
    fun asString_round_trip() {
        val res = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(USE_BY_GLOBAL))
        val text = res.processor!!.crossReferenceDomain.asString()
        assertTrue(text.contains("property target refers-to Def by global-identifier"), text)
        assertTrue(text.contains("globally-identify Def by List(key)"), text)
    }
}
