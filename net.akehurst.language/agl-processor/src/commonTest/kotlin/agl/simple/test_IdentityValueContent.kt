/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.reference.asm.ObjectIdentity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * W9 Q32 (Part I): an identity expression may build objects of 'value' types, and a value object held in an identity counts by its content.
 * Each computation builds a new value object, so two objects whose identities build equal values have equal identities (a duplicate, rule 7).
 */
class test_IdentityValueContent {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = thing* ;
                thing = 'thing' ID ;
                leaf ID = "[a-z]+" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace test.model
              import std
              data Unit { cmp var thing: List<Thing> }
              data Thing { constructor(val name: String) }
              value P(val x: String)
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { thing := children }
                thing: Thing(name := child[1]) { }
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
              references model {
                identify Thing by P(x := name) { }
              }
            """.trimIndent()
        )

        val processor = Agl.processorFromStringSimple(grammarStr, typeStr = typesStr, transformStr = transformStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun process(sentence: String) = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })

        fun things(asm: net.akehurst.language.asm.api.Asm?) =
            ((asm!!.root.first() as AsmStructure).getProperty(net.akehurst.language.asm.api.PropertyValueName("thing")) as Collection<*>).map { it as AsmStructureSimple }
    }

    @Test
    fun different_content__different_identities__no_duplicate() {
        val r = process("thing a thing b")
        assertEquals(emptyList(), r.allIssues.errors.toList(), r.allIssues.toString())
        val (a, b) = things(r.asm)
        val ia = assertIs<ObjectIdentity.Known>(a.objectIdentity)
        val ib = assertIs<ObjectIdentity.Known>(b.objectIdentity)
        assertTrue(ia.qualified != ib.qualified)
    }

    @Test
    fun equal_content_built_twice__equal_identities__duplicate() {
        val r = process("thing a thing a")
        assertEquals(listOf("REF-077"), r.allIssues.errors.map { it.code?.value }.distinct(), r.allIssues.toString())
        val (a1, a2) = things(r.asm)
        assertEquals(assertIs<ObjectIdentity.Known>(a1.objectIdentity).qualified, assertIs<ObjectIdentity.Known>(a2.objectIdentity).qualified)
    }
}
