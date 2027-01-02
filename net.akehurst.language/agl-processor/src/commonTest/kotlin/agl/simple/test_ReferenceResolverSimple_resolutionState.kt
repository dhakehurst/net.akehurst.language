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

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The resolution state of a reference (NOT_ATTEMPTED, RESOLVED, FAILED) and the deep equality of references
 * (David 15 Dec 2026, requirements I12 point 6): a failed reference is never deeply equal; resolved references compare their targets' identity;
 * references not yet resolved compare their text; one resolved and one not are not equal.
 */
class test_ReferenceResolverSimple_resolutionState {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = elementList ;
                elementList = element* ;
                element = def | use ;
                def = 'def' ID ;
                use = 'use' ID ':' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )

        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    identify Use by id
                    in Use { property id2 refers-to Def }
                }
            """.trimIndent()
        )

        fun process(sentence: String): ProcessResult<Asm> {
            val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }
            return processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        }

        fun refOfUse(result: ProcessResult<Asm>): AsmReference {
            val use = result.asm!!.root.filterIsInstance<AsmStructure>().flatMap { r -> listOf(r) + r.children.filterIsInstance<AsmStructure>() }
                .first { it.qualifiedTypeName.last.value == "Use" }
            return use.getProperty(PropertyValueName("id2")) as AsmReference
        }

        fun target(path: List<String>?): AsmStructureSimple =
            AsmStructureSimple(QualifiedName("test.Def"), null).also { it.semanticQualifiedPath = path }
    }

    @Test
    fun resolved_reference_is_RESOLVED() {
        val result = process("def d use u : d")
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals(ResolutionState.RESOLVED, refOfUse(result).resolution)
    }

    @Test
    fun unresolved_reference_is_FAILED() {
        val result = process("def d use u : x")
        assertEquals(1, result.allIssues.errors.size, result.allIssues.toString())
        val ref = refOfUse(result)
        assertEquals(ResolutionState.FAILED, ref.resolution)
        assertEquals(null, ref.resolved)
    }

    @Test
    fun new_reference_state_follows_its_value() {
        assertEquals(ResolutionState.NOT_ATTEMPTED, AsmReferenceSimple("a", null).resolution)
        val r = AsmReferenceSimple("a", target(listOf("a")))
        assertEquals(ResolutionState.RESOLVED, r.resolution)
        r.resolutionFailed()
        assertEquals(ResolutionState.FAILED, r.resolution)
        r.resolveAs(target(listOf("a")))
        assertEquals(ResolutionState.RESOLVED, r.resolution)
        r.resolveAs(null)
        assertEquals(ResolutionState.NOT_ATTEMPTED, r.resolution)
    }

    @Test
    fun equalToDeep_failed_is_never_equal() {
        val a = AsmReferenceSimple("a", null).also { it.resolutionFailed() }
        val b = AsmReferenceSimple("a", null).also { it.resolutionFailed() }
        assertFalse(a.equalToDeep(b))
        assertFalse(a.equalToDeep(a))
        assertFalse(AsmReferenceSimple("a", null).equalToDeep(a))
    }

    @Test
    fun equalToDeep_resolved_compares_target_identity() {
        // different texts, targets with the same identity: equal
        assertTrue(AsmReferenceSimple("a", target(listOf("P", "a"))).equalToDeep(AsmReferenceSimple(ReferenceKey(listOf("P", "a")), target(listOf("P", "a")))))
        // same text, targets with different identities: not equal
        assertFalse(AsmReferenceSimple("a", target(listOf("P", "a"))).equalToDeep(AsmReferenceSimple("a", target(listOf("Q", "a")))))
        // targets without identity: by text
        assertTrue(AsmReferenceSimple("a", target(null)).equalToDeep(AsmReferenceSimple("a", target(null))))
    }

    @Test
    fun equalToDeep_not_attempted_compares_text() {
        assertTrue(AsmReferenceSimple("a", null).equalToDeep(AsmReferenceSimple("a", null)))
        assertFalse(AsmReferenceSimple("a", null).equalToDeep(AsmReferenceSimple("b", null)))
    }

    @Test
    fun equalToDeep_resolved_and_not_attempted_are_not_equal() {
        assertFalse(AsmReferenceSimple("a", target(listOf("a"))).equalToDeep(AsmReferenceSimple("a", null)))
    }
}
