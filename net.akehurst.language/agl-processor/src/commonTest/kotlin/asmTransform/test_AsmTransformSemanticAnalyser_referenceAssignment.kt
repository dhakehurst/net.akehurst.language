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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.issues.api.LanguageIssueKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * David 2026-12-18 (TP14 a): for 'ref p: P', 'p := e' sets the value, so e must be a P (an object);
 * '&p := e' sets the reference, e is a name (String or List<String>) or a reference (a collection of them for a collection property).
 */
class test_AsmTransformSemanticAnalyser_referenceAssignment {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = 'item' NAME ':' NAME part ;
                part = 'part' NAME ;
                leaf NAME = "[A-Z][a-z]*" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Unit {
                cmp var item: OrderedSet<Item>
              }
              data Item {
                cmp var name: String
                ref var general: Item?
                ref var others: OrderedSet<Item>
                cmp var part: Part?
              }
              data Part {
                cmp var name: String
              }
        """.trimIndent()

        fun errors(itemBody: String, partBody: String = "name := child[1]"): List<String> {
            val transform = """
                namespace test
                asm-transform Test {
                    import-types test.model
                    unit: Unit() { item := (children as List<Item>).toOrderedSet() }
                    item: Item() { $itemBody }
                    part: Part() { $partBody }
                }
            """.trimIndent()
            val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
            val res = AsmTransformDomainDefault.fromString(
                contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
                AsmTransformString(transform)
            )
            return res.allIssues.filter { it.kind == LanguageIssueKind.ERROR }.map { it.message }
        }
    }

    @Test
    fun name_with_ampersand__no_error() {
        assertEquals(emptyList(), errors("name := child[1]  &general := child[3]"))
    }

    @Test
    fun name_without_ampersand__error() {
        val e = errors("name := child[1]  general := child[3]")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("Property 'general' of 'Item' is a 'ref' property of type 'test.model.Item?', 'general := ...' needs a value of that type (an object), use '&general := ...'"), e[0])
    }

    @Test
    fun object_without_ampersand__no_error() {
        // the value of 'general' is an Item
        assertEquals(emptyList(), errors("name := child[1]  general := Item() { name := child[3] }"))
    }

    @Test
    fun object_with_ampersand__error() {
        val e = errors("name := child[1]  &general := Item() { name := child[3] }")
        assertEquals(1, e.size, e.toString())
        // DP32.7: an object is given with 'general := ...'
        assertTrue(e[0].startsWith("'&general := ...' sets the reference of property 'general' of 'Item' from a name or a reference, but the value is an object"), e[0])
        assertTrue(e[0].contains("use 'general := ...'"), e[0])
    }

    @Test
    fun reference_with_ampersand__no_error() {
        assertEquals(emptyList(), errors("name := child[1]  &general := (child[4] as Item).&general"))
    }

    @Test
    fun names_to_collection_with_ampersand__no_error() {
        assertEquals(emptyList(), errors("name := child[1]  &others := List(child[3] as String).toOrderedSet()"))
    }

    @Test
    fun ampersand_on_property_that_is_not_ref__error() {
        val e = errors("&name := child[1]")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("'&name := ...': property 'name' of 'Item' is not declared 'ref'"), e[0])
    }

    @Test
    fun nothing_either_way__no_error() {
        assertEquals(emptyList(), errors("name := child[1]  general := \$nothing"))
        assertEquals(emptyList(), errors("name := child[1]  &general := \$nothing"))
    }

    @Test
    fun asString_keeps_ampersand() {
        val transform = """
            namespace test
            asm-transform Test {
                import-types test.model
                item: Item() { &general := child[3] }
            }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
        val res = AsmTransformDomainDefault.fromString(contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain), AsmTransformString(transform))
        val s = res.asm!!.asString()
        assertTrue(s.contains("&general := child[3]"), s)
    }
}
