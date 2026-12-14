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
              data Item { cmp var name: String  cmp var kind: Kind? }
        """.trimIndent()

        fun transform(kindRule: String) = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { item := children as List<Item> }
                item: Item() { name := child[2]  kind := child[1] as Kind? }
                kind: $kindRule
            }
        """.trimIndent()

        fun test(kindRule: String) {
            val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(transform(kindRule)))
            assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val res = pr.processor!!.process("item element A item members-of B")
            val problems = res.allIssues.filter { it.kind == LanguageIssueKind.ERROR || it.kind == LanguageIssueKind.WARNING }
            assertTrue(problems.isEmpty(), problems.toString())
            val expected = """
                :Unit {
                  item = [
                    :Item {
                      name = 'A'
                      kind = 'ELEMENT'
                    }
                    :Item {
                      name = 'B'
                      kind = 'MEMBERS'
                    }
                  ]
                }
            """.trimIndent()
            assertEquals(expected, res.asm!!.asString().trim())
        }
    }

    @Test
    fun enum_from_toEnum_in_child_rule() = test("(when { child[0] == 'element' -> 'ELEMENT' else -> 'MEMBERS' }).toEnum<Kind>() as Kind")

    @Test
    fun enum_literal_in_child_rule() = test("when { child[0] == 'element' -> Kind.ELEMENT else -> Kind.MEMBERS } as Kind")
}
