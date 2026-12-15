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
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.issues.api.LanguageIssueKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A rule's value keeps its type when it is used by the parent rule (child[i]), also when the type is not in the value itself,
 * as for an enum literal over AsmSimple (the name of the literal, a String).
 */
class test_AsmTransform_enumChildValue {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = 'item' kind NAME ;
                kind = 'members-of' | 'element' ;
                leaf NAME = "[A-Z][a-z]*" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              enum Kind { MEMBERS, ELEMENT }
              data Unit { cmp var item: List<Item> }
              data Item { cmp var name: String  cmp var kind: Kind?  cmp var kl: List<Kind>?  cmp var ks: Set<Kind>? }
        """.trimIndent()

        val EXPECTED = """
            test.model.Unit() { item := List(
              test.model.Item() {
                name := 'A'
                kind := test.model.Kind.ELEMENT
              },
              test.model.Item() {
                name := 'B'
                kind := test.model.Kind.MEMBERS
              }
            ) }
        """.trimIndent()

        fun transform(kindRule: String, itemExtra: String = "") = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { item := children as List<Item> }
                item: Item() { name := child[2]  kind := child[1] as Kind?  $itemExtra }
                kind: $kindRule
            }
        """.trimIndent()

        fun test(kindRule: String, itemExtra: String = "", expected: String = EXPECTED) {
            val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(transform(kindRule, itemExtra)))
            assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val res = pr.processor!!.process("item element A item members-of B")
            val problems = res.allIssues.filter { it.kind == LanguageIssueKind.ERROR || it.kind == LanguageIssueKind.WARNING }
            assertTrue(problems.isEmpty(), problems.toString())
            assertEquals(expected, res.asm!!.asString().trim())
        }
    }

    @Test
    fun enum_from_toEnum_in_child_rule() = test("(when { child[0] == 'element' -> 'ELEMENT' else -> 'MEMBERS' }).toEnum<Kind>() as Kind")

    // EP61: an enum value held in a collection keeps its type, so a cast to a collection of the enum succeeds
    @Test
    fun enum_values_in_collections_cast() = test(
        "(when { child[0] == 'element' -> 'ELEMENT' else -> 'MEMBERS' }).toEnum<Kind>() as Kind",
        "kl := List(child[1], Kind.ELEMENT) as List<Kind>  ks := (List(child[1]) + List(Kind.MEMBERS)).toSet() as Set<Kind>",
        """
            test.model.Unit() { item := List(
              test.model.Item() {
                name := 'A'
                kind := test.model.Kind.ELEMENT
                kl := List(
                  test.model.Kind.ELEMENT,
                  test.model.Kind.ELEMENT
                )
                ks := Set(
                  test.model.Kind.ELEMENT,
                  test.model.Kind.MEMBERS
                )
              },
              test.model.Item() {
                name := 'B'
                kind := test.model.Kind.MEMBERS
                kl := List(
                  test.model.Kind.MEMBERS,
                  test.model.Kind.ELEMENT
                )
                ks := Set(test.model.Kind.MEMBERS)
              }
            ) }
        """.trimIndent()
    )

    @Test
    fun enum_literal_in_child_rule() = test("when { child[0] == 'element' -> Kind.ELEMENT else -> Kind.MEMBERS } as Kind")

    // toEnum is a method of String: calling it on a value that is already the enum is a static ERROR
    @Test
    fun toEnum_on_enum_is_static_error() {
        val tr = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { item := children as List<Item> }
                item: Item() { name := child[2]  kind := child[1].toEnum<Kind>() }
                kind: (when { child[0] == 'element' -> 'ELEMENT' else -> 'MEMBERS' }).toEnum<Kind>() as Kind
            }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
        val res = AsmTransformDomainDefault.fromString(contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain), AsmTransformString(tr))
        assertTrue(res.allIssues.errors.any { it.message.contains("'toEnum' is a method of String, not of 'Kind") }, res.allIssues.toString())
    }
}
