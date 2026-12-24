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
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * EP27 (David 2026-12-01): '&p := e' sets the reference of a reference property ('ref', David 2026-12-18):
 * an assigned name (String or List<String>) gives an unresolved reference with its parts,
 * an assigned reference ('a.&b') is copied. 'p := a.b' gives the referred element (\$nothing until resolved).
 */
class test_AsmTransform_referenceAssignment {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = def* ;
                def = 'def' ID spec ;
                spec = ':' qname ;
                qname = [ID / '.']+ ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace test.model
              import std
              data Unit {
                cmp var def: List<Def>
              }
              data Def {
                var name: String
                ref var general: Def?
              }
              data Spec {
                ref var general: Def?
              }
            """.trimIndent()
        )

        fun transformStr(copy: String) = AsmTransformString(
            """
            namespace test
              asm-transform Test {
                import-types test.model
                unit: Unit() { def := children }
                def: Def() { name := child[1]  $copy }
                spec: Spec() { &general := child[1] }
                qname: children.filter({ x -> x != '.' }) as List<String>
              }
            """.trimIndent()
        )

        fun defs(copy: String, sentence: String): List<AsmStructure> {
            val res = Agl.processorFromStringSimple(grammarStr, typeStr = typesStr, transformStr = transformStr(copy))
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val r = res.processor!!.process(sentence, Agl.options { semanticAnalysis { enabled(false) } })
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            val unit = r.asm!!.root.first() as AsmStructure
            return when (val d = unit.getProperty(PropertyValueName("def"))) {
                is List<*> -> d.map { it as AsmStructure }
                is net.akehurst.language.asm.api.AsmList -> d.elements.map { it as AsmStructure }
                else -> error("not a list: $d")
            }
        }
    }

    @Test
    fun assigned_name__unresolved_reference() {
        // 'spec: Spec() { &general := child[1] }' assigns the name parts of 'qname'
        val d = defs("&general := child[2].&general", "def a : P.A").first()
        val general = d.getProperty(PropertyValueName("general"))
        assertTrue(general is AsmReference, general.toString())
        assertEquals(listOf("P", "A"), general.reference.part)
        assertNull(general.value)
    }

    @Test
    fun copy_with_ampersand__copies_the_reference() {
        val d = defs("&general := child[2].&general", "def a : P.A def b : A").last()
        val general = d.getProperty(PropertyValueName("general"))
        assertTrue(general is AsmReference, general.toString())
        assertEquals(listOf("A"), general.reference.part)
    }

    @Test
    fun copy_without_ampersand__unresolved_is_nothing() {
        // without '&' the value of 'general' is the referred element, \$nothing until resolved, so nothing is referred to
        val d = defs("general := child[2].general", "def a : P.A").first()
        assertEquals(false, d.getProperty(PropertyValueName("general")) is AsmReference)
    }
}
