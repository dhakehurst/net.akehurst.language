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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * identity design v5.1 rule 9: the lookup of a reference, first match: 'property p refers-to T by e'; a 'refer-to T by e1 | e2' line;
 * the identity of T if it is exactly one String. With the static checks of Part C (REF-072 to REF-075).
 */
class test_ReferenceResolverSimple_refersToBy {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = element* ;
                element = state | trans | use ;
                state = 'state' ID SHORT ;
                trans = 'trans' ID '->' TARGET ;
                use = 'use' TARGET ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
                leaf SHORT = "#[a-z]+" ;
                leaf TARGET = "#?[A-Za-z0-9_]+" ;
            }
            """.trimIndent()
        )

        fun referenceStr(body: String) = CrossReferenceString("namespace test.Test\n$body")

        const val BY_SHORT = "identify State by id\nreferences { in Trans { property target refers-to State by short } }"

        fun process(sentence: String, body: String = BY_SHORT): ProcessResult<Asm> {
            val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(body)).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            return result
        }

        fun definitionIssues(body: String): Pair<List<String>, List<String>> {
            val p = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr).processor!!
            val res = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), referenceStr(body))
            return Pair(res.allIssues.errors.map { it.message }, res.allIssues.warnings.map { it.message })
        }

        fun elementsOfType(result: ProcessResult<Asm>, typeName: String): List<AsmStructure> =
            result.asm!!.root.flatMap { r -> (r as List<*>) }
                .flatMap { v -> if (v is Collection<*>) v.filterIsInstance<AsmStructure>() else listOfNotNull(v as? AsmStructure) }
                .filter { it.qualifiedTypeName.last.value == typeName }

        fun targetOf(el: AsmStructure): AsmReference = el.getProperty(PropertyValueName("target")) as AsmReference

        fun idOf(el: AsmStructure?): Any? = el?.getPropertyOrNull(PropertyValueName("id"))?.let { (it as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: it }
    }

    @Test
    fun by_e__found_by_the_value_of_e() {
        val result = process("state A #a state B #b trans t -> #b")
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals("B", idOf(targetOf(elementsOfType(result, "Trans").single()).value))
    }

    @Test
    fun by_e__the_name_is_not_used() {
        val result = process("state A #a state B #b trans t -> B")
        val e = result.allIssues.errors.map { it.message }
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("Reference 'B' not resolved"), e.toString())
        assertNull(targetOf(elementsOfType(result, "Trans").single()).value)
    }

    @Test
    fun by_e__several_matches__error() {
        val result = process("state A #a state B #a trans t -> #a")
        val e = result.allIssues.errors.map { it.message }
        assertTrue(e.any { it.startsWith("Multiple target of type(s) [State] found for referring value '#a'") }, e.toString())
    }

    @Test
    fun by_e__comes_before_a_refer_to_line() {
        val body = "refer-to State by id\nreferences { in Trans { property target refers-to State by short } }"
        val result = process("state A #a state B #b trans t -> #a", body)
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals("A", idOf(targetOf(elementsOfType(result, "Trans").single()).value))
    }

    @Test
    fun without_by__found_by_the_identity() {
        val body = "identify State by id\nreferences { in Use { property target refers-to State } }"
        val result = process("state A #a state B #b use B", body)
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals("B", idOf(targetOf(elementsOfType(result, "Use").single()).value))
    }

    @Test
    fun without_by__a_refer_to_line_comes_before_the_identity() {
        val body = "identify State by id\nrefer-to State by short\nreferences { in Use { property target refers-to State } }"
        val result = process("state A #a state B #b use #b", body)
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals("B", idOf(targetOf(elementsOfType(result, "Use").single()).value))
    }

    @Test
    fun asString_round_trip() {
        val res = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(BY_SHORT))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val text = res.processor!!.crossReferenceDomain.asString()
        assertTrue(text.contains("property target refers-to State by short"), text)
    }

    @Test
    fun REF_075__by_e_not_a_String() {
        val (e, _) = definitionIssues("identify State by id\nreferences { in Trans { property target refers-to State by List(short) } }")
        assertTrue(e.any { it.contains("a reference text is matched against a String") }, e.toString())
    }

    @Test
    fun REF_072__neither_type_nor_subtype_has_an_identity_or_refer_to_line() {
        val (e, _) = definitionIssues("identify State by id\nreferences { in Trans { property target refers-to Use } }")
        assertTrue(e.any { it.contains("nothing can be found by 'refers-to Use', neither 'Use' nor a subtype of it has an identity or a 'refer-to' line") }, e.toString())
    }

    @Test
    fun REF_072__a_subtype_with_an_identity_is_enough() {
        val (e, w) = definitionIssues("identify State by id\nreferences { in Use { property target refers-to Element } }")
        assertEquals(emptyList(), e)
        assertEquals(emptyList(), w)
    }

    @Test
    fun REF_073__identity_not_exactly_one_String() {
        val (e, _) = definitionIssues("identify State by List(id, short)\nreferences { in Use { property target refers-to State } }")
        assertTrue(e.any { it.contains("finds a 'State' by its identity, but 'State' is identified by 'List(id, short)', which is not exactly one String") }, e.toString())
    }

    @Test
    fun REF_073__not_with_a_refer_to_line_or_by() {
        val (e1, _) = definitionIssues("identify State by List(id, short)\nrefer-to State by id\nreferences { in Use { property target refers-to State } }")
        assertEquals(emptyList(), e1)
        val (e2, _) = definitionIssues("identify State by List(id, short)\nreferences { in Use { property target refers-to State by id } }")
        assertEquals(emptyList(), e2)
    }

    @Test
    fun REF_073__identity_reads_a_reference() {
        val body = """
            identify State by id
            identify Trans by target.id
            references {
                in Trans { property target refers-to State by short }
                in Use { property target refers-to Trans }
            }
        """.trimIndent()
        val (e, _) = definitionIssues(body)
        assertTrue(e.any { it.contains("'Trans' is identified by 'target.id', which reads the reference 'target'") }, e.toString())
    }

    @Test
    fun REF_074__subtype_identity_not_exactly_one_String__warning() {
        val (e, w) = definitionIssues("identify State by List(id, short)\nreferences { in Use { property target refers-to Element } }")
        assertEquals(emptyList(), e)
        assertTrue(w.any { it.contains("'State' is identified by 'List(id, short)', which is not exactly one String") }, w.toString())
    }

    @Test
    fun REF_073__subtype_identity_reads_a_reference() {
        val body = """
            identify State by id
            identify Trans by target.id
            references {
                in Trans { property target refers-to State by short }
                in Use { property target refers-to Element }
            }
        """.trimIndent()
        val (e, _) = definitionIssues(body)
        assertTrue(e.any { it.contains("'Trans' is identified by 'target.id', which reads the reference 'target'") }, e.toString())
    }
}
