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

package net.akehurst.language.agl.syntaxAnalyser

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The parse paths of the nodes of an embedded tree (e.g. 'Struct::stmt') continue the path of the embedding node,
 * so elements from different embedded trees have different parse paths and identities
 * (they all started at the embedded root, so e.g. every 'use' had the identity '.../0/use' and only the first one's references were resolved).
 */
class test_SyntaxAnalyser_embeddedParsePaths {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Struct {
                skip leaf WS = "\s+" ;
                unit = stmt* ;
                stmt = ent | use ;
                ent = 'entity' NAME ';' ;
                use = 'use' NAME ';' ;
                leaf NAME = "[A-Za-z]+" ;
            }
            grammar All {
                skip leaf WS = "\s+" ;
                unit = s* ;
                s = Struct::stmt ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test.Struct
                identify Ent by name
                references {
                    in Use { property name refers-to Ent }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(grammarStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
        const val SENTENCE = "entity E ; use E ; use E ; use X ;"

        fun uses(asm: net.akehurst.language.asm.api.Asm) =
            (asm.root[0] as AsmStructure).getProperty(PropertyValueName("s")).let { (it as List<*>).drop(1).map { it as AsmStructure } }
    }

    @Test
    fun embedded_elements__have_different_identities() {
        val result = processor.process(SENTENCE)
        assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
        val uses = uses(result.asm!!)
        assertEquals(3, uses.size)
        assertEquals(3, uses.map { it.parsePath }.distinct().size, uses.map { it.parsePath }.toString())
        assertNotEquals(uses[0], uses[1])
        assertNotEquals(uses[1], uses[2])
    }

    @Test
    fun embedded_elements__streaming_same_identities_as_tree() {
        val pt = processor.process(SENTENCE)
        val ps = processor.process(SENTENCE, processor.optionsDefault().also { it.syntaxAnalysis.streaming = true })
        assertEquals(uses(pt.asm!!).map { it.parsePath }, uses(ps.asm!!).map { it.parsePath })
        assertEquals(pt.asm!!.root, ps.asm!!.root)
    }

    @Test
    fun embedded_elements__references_of_every_element_resolved() {
        val result = processor.process(SENTENCE, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertEquals(listOf("Reference 'X' not resolved, to type(s) [Ent] in scope '/'"), result.allIssues.errors.map { it.message })
    }
}
