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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** EP54 (strong typing): the expressions of an m2m rule are typed statically, an untypable one is an ERROR (EP78, was a warning) */
class test_m2mTransform_expressionTypes {

    private companion object {
        val d1 = typesDomain("Domain1", true) {
            namespace("n1") {
                data("A") {
                    propertyOf(emptySet(), "name", "String")
                    propertyOf(emptySet(), "items", "List", false) { typeArgument("B") }
                }
                data("B") {
                    propertyOf(emptySet(), "name", "String")
                    propertyOf(emptySet(), "size", "Integer")
                }
                data("C") {
                    supertype("B")
                    propertyOf(emptySet(), "extra", "String")
                }
                data("P") {
                    propertyOf(emptySet(), "name", "String", true)
                }
                data("R") {
                    propertyOf(emptySet(), "name", "String")
                }
                data("Q") {
                    propertyOf(emptySet(), "chosen", "R", true)
                    propertyOf(emptySet(), "first", "R")
                    propertyOf(emptySet(), "label", "String")
                }
                // a type with the same simple name as one in Domain2
                data("Link") {
                    propertyOf(emptySet(), "target", "String")
                }
            }
        }
        val d2 = typesDomain("Domain2", true) {
            namespace("n2") {
                data("X") {
                    propertyOf(emptySet(), "label", "String")
                    propertyOf(emptySet(), "labels", "List", false) { typeArgument("String") }
                }
                data("Run") {
                    propertyOf(emptySet(), "text", "String")
                }
                data("Doc") {
                    propertyOf(emptySet(), "title", "String")
                    propertyOf(emptySet(), "run", "Run")
                }
                data("L") {
                    constructor_ {
                        parameter(setOf(PropertyCharacteristic.READ_ONLY), "to", "Any", true)
                    }
                }
                // a type with the same simple name as one in Domain1
                data("Link") {
                    constructor_ {
                        parameter(setOf(PropertyCharacteristic.READ_ONLY), "type", "String")
                        parameter(setOf(PropertyCharacteristic.READ_ONLY), "to", "Any", true)
                    }
                }
            }
        }

        fun errors(rules: String): List<String> {
            val context = SentenceContextAny()
            listOf(d1, d2).forEach { context.addToScope(null, listOf(it.name.value), QualifiedName("TypesDomain"), null, it) }
            val transform = $$"""
                namespace test
                transform Test(d1:Domain1, d2:Domain2) {
                  import-types n1
                  import-types n2
                  $$rules
                }
            """.trimIndent()
            val res = Agl.registry.agl.m2mTransform.processor!!.process(transform, options = Agl.options { semanticAnalysis { sentenceContext(context) } })
            assertTrue(res.allIssues.warnings.isEmpty(), res.allIssues.toString())
            return res.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun typed_expressions_no_error() {
        assertEquals(
            emptyList(),
            errors(
                """
                top mapping AX(prefix: String) {
                  domain d1 a:A { name == n  items == bs }
                  domain d2 l:String := prefix + n + a.name + bs.map({ b -> b.name }).first
                  when { a.items.size > 0 }
                }
                """
            )
        )
    }

    @Test
    fun unknown_property_of_signature_variable() {
        val e = errors("top mapping AX { domain d1 a:A {} domain d2 l:String := a.nme }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'nme'") && e[0].contains("rule 'AX'"), e[0])
    }

    @Test
    fun unknown_property_of_template_variable() {
        val e = errors("top mapping AX { domain d1 a:A { items == bs } domain d2 l:String := bs.nme }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'nme'"), e[0])
    }

    @Test
    fun unknown_property_in_when() {
        val e = errors("top mapping AX { domain d1 a:A { name == n } domain d2 l:String := n  when { a.flag } }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'flag'"), e[0])
    }

    @Test
    fun variable_typed_by_called_rule() {
        val rules = """
            top mapping AX {
              domain d1 a:A { name == n }
              domain d2 x:X := X() { label := y.label }
              where { map AY { d1 := a  d2 := y } }
            }
            mapping AY {
              domain d1 a:A {}
              domain d2 y:X := X() { label := a.name }
            }
        """
        assertEquals(emptyList(), errors(rules))
        assertEquals(1, errors(rules.replace("y.label", "y.nme")).size)
    }

    @Test
    fun variable_given_to_map_all_is_a_list() {
        val rules = """
            top mapping AX {
              domain d1 a:A { items == bs }
              domain d2 x:X := X() { label := a.name  labels := ys.map({ y -> y.label }) }
              where { map all BY { d1 := bs  d2 := ys } }
            }
            mapping BY {
              domain d1 b:B {}
              domain d2 y:X := X() { label := b.name }
            }
        """
        assertEquals(emptyList(), errors(rules))
    }

    /** IS1 (David 24 Dec 2026): 'v is T' narrows v to T in the 'when' option it is the condition of, and after 'and' */
    @Test
    fun is_narrows_variable_in_when_option() {
        assertEquals(emptyList(), errors("top mapping BX { domain d1 b:B {} domain d2 l:String := when { b is C -> b.extra else -> b.name } }"))
        assertEquals(emptyList(), errors("top mapping BX { domain d1 b:B {} domain d2 l:String := b.name  when { b is C and b.extra == 'x' } }"))
        assertEquals(emptyList(), errors("top mapping AX { domain d1 a:A {} domain d2 l:String := a.items.map({ b -> when { b is C -> b.extra else -> b.name } }).first }"))
        val e = errors("top mapping BX { domain d1 b:B {} domain d2 l:String := when { b is C -> b.name else -> b.extra } }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'extra'"), e[0])
    }

    /** a variable declared by a pivot has the declared type, also when templates bind it to properties of other (e.g. nullable) types */
    @Test
    fun pivot_has_declared_type() {
        // P.name is a nullable String, the pivot is declared String
        assertEquals(emptyList(), errors("top relation PD { pivot n: String  domain d1 p:P { name == n }  domain d2 d:Doc { title == n  run == Run() { text := n } } }"))
        assertEquals(emptyList(), errors("top relation PD { pivot n: String  domain d1 p:P { name == n }  domain d2 d:Doc { title == n + '!' } }"))
    }

    /** every type conforms to 'Any?', as to 'Any', also a type with type arguments */
    @Test
    fun list_conforms_to_nullable_Any() {
        assertEquals(emptyList(), errors("top mapping AL { domain d1 a:A {} domain d2 l:L := L(to := a.items.map({ b -> b.name })) {} }"))
        assertEquals(emptyList(), errors("top mapping AL { domain d1 a:A {} domain d2 l:L := L(to := a.name) {} }"))
    }

    /** a variable bound twice has the more specific type of the two (not nullable unless both are), Any only if neither conforms to the other */
    @Test
    fun variable_bound_twice_has_most_specific_type() {
        assertEquals(emptyList(), errors("top relation QD { domain d1 q:Q { chosen == r  first == r }  domain d2 d:Doc { title == 'About ' + r.name } }"))
        assertEquals(emptyList(), errors("top relation QD { domain d1 q:Q { first == r  chosen == r }  domain d2 d:Doc { title == 'About ' + r.name } }"))
        val e = errors("top relation QD { domain d1 q:Q { first == r  label == r }  domain d2 d:Doc { title == 'About ' + r.name } }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'name'") && e[0].contains("'Any'"), e[0])
    }

    /** a type name in an expression of a domain is looked up in the types of that domain first, as when the transform runs */
    @Test
    fun type_name_in_expression_of_domain_found_in_that_domain_first() {
        assertEquals(emptyList(), errors("top mapping ML { domain d1 s:Link {}  domain d2 k:Link := Link(type := 'uses', to := s.target) {} }"))
    }

    @Test
    fun union_type_in_expression__no_error() {
        // union types design (David 26 Dec 2026): 'A | B' in an expression type, a property of every alternative can be read
        assertEquals(
            emptyList(),
            errors(
                """
                top mapping AX {
                  domain d1 a:A { name == n }
                  domain d2 l:String := (a as A | P).name
                }
                """
            )
        )
    }

    @Test
    fun union_type_object_template__error() {
        val errs = errors(
            """
            top mapping AX {
              domain d1 q:Q { chosen == r:R | P { } }
              domain d2 l:String := q.label
            }
            """
        )
        assertTrue(errs.any { it.contains("has a union type, an object template must name one type") }, errs.toString())
    }
}
