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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.InterfaceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Value interfaces (Part I W17, David 1 January 2027): `value interface N`. Only value types and value interfaces are below one,
 * its properties hold only values, a value type may hold one, and a value type is never a supertype (DP111a).
 */
class test_Types_valueInterface {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\\s+" ;
                sentence = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        fun languageErrors(types: String): List<String> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val proc = pr.processor ?: return pr.issues.errors.map { "${it.code?.value}: ${it.message}" }
            proc.typesDomain
            return (pr.issues.errors + proc.allIssues.errors).map { "${it.code?.value}: ${it.message}" }
        }

        fun codes(errors: List<String>) = errors.map { it.substringBefore(':') }.distinct()

        const val TYPE_REFERENCES = """
            value interface TypeReference {
                val isNullable: Boolean
            }
            value NamedTypeReference : TypeReference(val name: String, val typeArguments: List<TypeReference>, val isNullable: Boolean)
            value TupleTypeReference : TypeReference(val field: List<Pair<String, TypeReference>>, val isNullable: Boolean)
        """
    }

    @Test
    fun parses_and_prints() {
        val res = Agl.registry.agl.types.processor!!.process("namespace test\n  import std\n" + TYPE_REFERENCES.trimIndent().prependIndent("  "))
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val tr = res.asm!!.findTypeByQualifiedNameOrNull(QualifiedName("test.TypeReference"))
        assertTrue(tr is InterfaceType && tr.isValue, "TypeReference: $tr")
        val printed = res.asm!!.asString()
        assertTrue(printed.contains("value interface TypeReference"), printed)
        // printed text reads back to the same flag
        val res2 = Agl.registry.agl.types.processor!!.process(printed)
        assertTrue(res2.allIssues.errors.isEmpty(), res2.allIssues.toString())
        val tr2 = res2.asm!!.findTypeByQualifiedNameOrNull(QualifiedName("test.TypeReference"))
        assertTrue(tr2 is InterfaceType && tr2.isValue, "TypeReference read back: $tr2")
    }

    @Test
    fun value_type_may_hold_a_value_interface() {
        assertEquals(emptyList(), languageErrors(TYPE_REFERENCES))
    }

    @Test
    fun value_type_may_not_hold_a_plain_interface() {
        val errors = languageErrors(
            """
            interface TypeReference { }
            value NamedTypeReference(val name: String, val typeArguments: List<TypeReference>)
            """
        )
        assertEquals(listOf("TYP-037"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun data_type_below_a_value_interface_is_error() {
        val errors = languageErrors(
            """
            value interface Key { }
            data Thing : Key { }
            """
        )
        assertEquals(listOf("TYP-058"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun plain_interface_below_a_value_interface_is_error() {
        val errors = languageErrors(
            """
            value interface Key { }
            interface Other : Key { }
            """
        )
        assertEquals(listOf("TYP-058"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun value_interface_below_a_plain_interface_is_error() {
        val errors = languageErrors(
            """
            interface Other { }
            value interface Key : Other { }
            """
        )
        assertEquals(listOf("TYP-058"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun value_interface_below_a_value_interface_is_fine() {
        assertEquals(
            emptyList(), languageErrors(
                """
                value interface A { }
                value interface B : A { }
                value V : B(val n: String)
                """
            )
        )
    }

    @Test
    fun value_type_as_supertype_is_error() {
        val errors = languageErrors(
            """
            value K(val n: String)
            value L : K(val n: String)
            """
        )
        assertEquals(listOf("TYP-059"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun data_type_below_a_value_type_is_error() {
        val errors = languageErrors(
            """
            value K(val n: String)
            data D : K { }
            """
        )
        assertEquals(listOf("TYP-059"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun value_interface_property_holding_an_object_is_error() {
        val errors = languageErrors(
            """
            data Item { }
            value interface Key {
                val item: Item
            }
            """
        )
        assertEquals(listOf("TYP-037"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun value_interface_var_property_is_error() {
        val errors = languageErrors(
            """
            value interface Key {
                var n: String
            }
            """
        )
        assertEquals(listOf("TYP-056"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun value_interface_lookup_property_is_fine() {
        assertEquals(
            emptyList(), languageErrors(
                """
                data Item { }
                value interface Key {
                    val context: String
                    val name: String
                    drv item: Item? = lookup(context, name)
                }
                value K : Key(val context: String, val name: String)
                """
            )
        )
    }

    @Test
    fun value_interface_other_derived_property_is_error() {
        val errors = languageErrors(
            """
            value interface Key {
                val name: String
                drv upper: String = name
            }
            """
        )
        assertEquals(listOf("TYP-056"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun lookup_of_a_value_interface_is_error() {
        val errors = languageErrors(
            """
            value interface Other { }
            value K(val context: String, val name: String) {
                drv other: Other? = lookup(context, name)
            }
            """
        )
        assertEquals(listOf("TYP-057"), codes(errors), errors.joinToString("\n"))
    }

    @Test
    fun cmp_on_a_value_interface_property_of_a_data_type_is_error_ref_is_fine() {
        val errors = languageErrors(
            """
            value interface Key { }
            data A {
                cmp val k: Key
            }
            """
        )
        assertEquals(listOf("TYP-002"), codes(errors), errors.joinToString("\n"))
        assertEquals(
            emptyList(), languageErrors(
                """
                value interface Key { }
                data A {
                    ref val k: Key
                    val j: Key
                }
                """
            )
        )
    }
}
