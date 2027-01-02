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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * EP58 (David 2026-12-13): a transform can set a 'ref' property to an object it has (e.g. a back reference to the owner, in a modify clause):
 * the reference refers to the object from the start, its text is the object's semantic path once semantic analysis has given it one.
 */
class test_AsmTransform_backReference {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                owner = 'owner' NAME '{' item* '}' ;
                item = 'item' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Owner {
                var name: String
                cmp var item: List<Item>
              }
              data Item {
                var name: String
                ref var owner: Owner?
              }
        """.trimIndent()
        val TRANSFORM = $$"""
            namespace test
            asm-transform Test {
                import-types test.model
                owner: Owner() { name := child[1]  item := with(child[3]) children as List<Item> }
                    modify ($result.item) { i: Item -> owner := $result }
                item: Item() { name := child[1] }
            }
        """.trimIndent()
        val REFERENCES = """
            namespace test
              references model {
                refer-to Owner by name
                refer-to Item by name
              }
        """.trimIndent()

        fun processor(withReferences: Boolean) = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR),
            typeStr = TypesString(TYPES),
            transformStr = AsmTransformString(TRANSFORM),
            referenceStr = if (withReferences) CrossReferenceString(REFERENCES) else null
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!

        fun items(root: Any?): List<AsmStructure> =
            ((root as AsmStructure).getProperty(PropertyValueName("item")) as List<*>).map { it as AsmStructure }
    }

    @Test
    fun back_reference_refers_to_owner() {
        val res = processor(false).process("owner o { item a item b }")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val owner = res.asm!!.root.first()
        items(owner).forEach { item ->
            val ref = item.getProperty(PropertyValueName("owner")) as AsmReference
            assertSame<Any?>(owner, ref.value)
            assertEquals(emptyList(), ref.reference.part) // no semantic path without semantic analysis
        }
    }

    @Test
    fun back_reference_text_is_semantic_path_after_semantic_analysis() {
        val res = processor(true).process("owner o { item a item b }", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val owner = res.asm!!.root.first()
        items(owner).forEach { item ->
            val ref = item.getProperty(PropertyValueName("owner")) as AsmReference
            assertSame<Any?>(owner, ref.value)
            assertEquals(listOf("o"), ref.reference.part)
        }
    }

    @Test
    fun asString_does_not_loop() {
        val res = processor(false).process("owner o { item a }")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val str = res.asm!!.asString()
        assertTrue(Regex("owner := &\\{ '[^']*' : test.model.Owner }").containsMatchIn(str), str)
    }

}
