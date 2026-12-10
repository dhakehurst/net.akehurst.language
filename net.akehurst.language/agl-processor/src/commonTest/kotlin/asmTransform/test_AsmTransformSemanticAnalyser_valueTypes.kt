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
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP45 (David 2026-12-08/09): in 'T() { p := e }' the type of 'e' must conform to the type of 'p';
 * 'child[i]' and 'children' are typed from the items of the grammar rule. Reported as a WARNING for now.
 */
class test_AsmTransformSemanticAnalyser_valueTypes {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = 'item' NAME kind part ;
                part = 'part' NAME ;
                leaf kind = 'a' | 'b' ;
                leaf NAME = "[A-Z][a-z]*" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              enum Kind { a, b }
              data Unit {
                cmp var item: OrderedSet<Item>
              }
              data Item {
                cmp var name: String
                cmp var kind: Kind?
                cmp var part: Part?
                cmp var other: Item?
                ref var others: OrderedSet<Item>
              }
              data Part {
                cmp var name: String
                ref var item: Item?
              }
        """.trimIndent()

        fun warnings(unitValue: String, itemBody: String): List<String> {
            val transform = """
                namespace test
                asm-transform Test {
                    import-types test.model
                    unit: Unit() { item := $unitValue }
                    item: Item() { $itemBody }
                    part: Part() { name := child[1] }
                }
            """.trimIndent()
            val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
            val res = AsmTransformDomainDefault.fromString(
                contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
                AsmTransformString(transform)
            )
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            return res.allIssues.filter { it.kind == LanguageIssueKind.WARNING }.map { it.message }
        }

        val GOOD_ITEM = "name := child[1]  kind := child[2].toEnum<Kind>()  part := child[3]"
    }

    @Test
    fun conforming_values__no_warning() {
        assertEquals(emptyList(), warnings("children.toOrderedSet()", GOOD_ITEM))
    }

    @Test
    fun list_given_to_orderedSet__warning() {
        val w = warnings("children", GOOD_ITEM)
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].contains("'item'") && w[0].contains("OrderedSet"), w.toString())
    }

    @Test
    fun string_given_to_enum__warning() {
        val w = warnings("children.toOrderedSet()", "name := child[1]  kind := child[2]  part := child[3]")
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].contains("'kind'"), w.toString())
    }

    @Test
    fun child_of_other_rule_type__warning() {
        // child[3] is a Part, not an Item
        val w = warnings("children.toOrderedSet()", "$GOOD_ITEM  other := child[3]")
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].contains("'other'") && w[0].contains("Part"), w.toString())
    }

    @Test
    fun names_given_to_ref_collection__no_warning() {
        // a collection of written names is stored as references (as a single name, EP27)
        assertEquals(emptyList(), warnings("children.toOrderedSet()", "$GOOD_ITEM  others := (children as List<String>).toOrderedSet()"))
        assertEquals(emptyList(), warnings("children.toOrderedSet()", "$GOOD_ITEM  others := (children as List<List<String>>).toOrderedSet()"))
    }

    @Test
    fun references_given_to_ref_collection__no_warning() {
        // '.&others' is a List<Reference<Item>>
        assertEquals(emptyList(), warnings("children.toOrderedSet()", "$GOOD_ITEM  others := ((child[3] as Item).&others).toOrderedSet()"))
    }

    @Test
    fun untyped_elements_given_to_ref_collection__warning() {
        val w = warnings("children.toOrderedSet()", "$GOOD_ITEM  others := children.toOrderedSet()")
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].contains("'others'") && w[0].contains("OrderedSet<std.Any>"), w.toString())
    }

    @Test
    fun lambda_result_typed__no_warning() {
        // the result of 'map' is typed from its lambda (before: List<Any>, a warning)
        assertEquals(emptyList(), warnings("(children as List<Item>).map({ it }).toOrderedSet()", GOOD_ITEM))
        assertEquals(emptyList(), warnings("(children as List<Item>).map({ i -> i }).toOrderedSet()", GOOD_ITEM))
    }

    @Test
    fun reference_given_to_string__warning() {
        // '.&item' on a single ref property is a Reference<Item>
        val w = warnings("children.toOrderedSet()", "$GOOD_ITEM  name := (child[3] as Part).&item")
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].contains("'name'") && w[0].contains("Reference<test.model.Item"), w.toString())
    }
}
