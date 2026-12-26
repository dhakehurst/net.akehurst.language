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

package net.akehurst.language.format.processor

import net.akehurst.language.expressions.api.NamedTypeReference
import net.akehurst.language.base.api.key
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.FormatOptionsDefault
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.formatter.api.FormatSet
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** EP57: `format F(p: T, ...)` - the values a format set needs from the caller (FormatOptions.environment) */
class test_FormatSetParameters {

    data class Item(val name: String = "n1")

    private val types = typesDomain("Test", true) {
        namespace("test") {
            data("Item") {
                propertyOf(setOf(VAL, STR), "name", "String")
            }
        }
    }

    private fun process(str: String) = Agl.formatDomain(FormatString(str), types)

    private fun format(str: String, env: Map<String, Any>) =
        Agl.formatByReflection(FormatString(str), types, Item(), FormatOptionsDefault(environment = env))

    @Test
    fun parameters_parsed() {
        val res = process(
            """
            namespace test
            format F(PKG: String, EXCLUDE: List<String>) {
              Item -> "x"
            }
            """
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val fs = res.asm!!.findDefinitionByQualifiedNameOrNull(QualifiedName("test.F")) as FormatSet
        assertEquals(listOf("PKG", "EXCLUDE"), fs.parameters.map { it.name })
        assertEquals("List", (fs.parameters[1].typeRef as NamedTypeReference).typeDefinition.key.asString("."))
        // TP6 (a): the type reference refers to the type definition, resolved by semantic analysis
        assertEquals("List", (fs.parameters[1].typeRef as NamedTypeReference).typeDefinition.resolved?.name?.value)
        assertEquals("Item", fs.rules.single().forTypeName.typeDefinition.resolved?.name?.value)
    }

    @Test
    fun parameter_typed_in_rules_no_warning() {
        val res = process(
            $$"""
            namespace test
            format F(PKG: String) {
              Item -> "package ${PKG} $PKG ${PKG.size} $name"
            }
            """
        )
        assertTrue(res.allIssues.isEmpty(), res.allIssues.toString())
    }

    @Test
    fun undeclared_value_is_error() {
        val res = process(
            $$"""
            namespace test
            format F {
              Item -> "package ${PKG}"
            }
            """
        )
        assertEquals(1, res.allIssues.errors.size, res.allIssues.toString())
        assertTrue(res.allIssues.errors.first().message.contains("'PKG'"), res.allIssues.toString())
    }

    @Test
    fun parameter_type_is_checked() {
        val res = process(
            $$"""
            namespace test
            format F(PKG: String) {
              Item -> "${PKG.nope}"
            }
            """
        )
        assertEquals(1, res.allIssues.errors.size, res.allIssues.toString())
        assertTrue(res.allIssues.errors.first().message.contains("'nope'"), res.allIssues.toString())
    }

    @Test
    fun unknown_parameter_type_is_error() {
        val res = process(
            """
            namespace test
            format F(PKG: Strin) {
              Item -> "x"
            }
            """
        )
        assertEquals(1, res.allIssues.errors.size, res.allIssues.toString())
        assertTrue(res.allIssues.errors.first().message.contains("'Strin'"), res.allIssues.toString())
    }

    @Test
    fun duplicate_parameter_is_error() {
        val res = process(
            """
            namespace test
            format F(PKG: String, PKG: String) {
              Item -> "x"
            }
            """
        )
        assertEquals(1, res.allIssues.errors.size, res.allIssues.toString())
        assertTrue(res.allIssues.errors.first().message.contains("more than once"), res.allIssues.toString())
    }

    @Test
    fun default_value_is_error() {
        val res = process(
            """
            namespace test
            format F(PKG: String = 'a') {
              Item -> "x"
            }
            """
        )
        assertEquals(1, res.allIssues.errors.size, res.allIssues.toString())
        assertTrue(res.allIssues.errors.first().message.contains("default value"), res.allIssues.toString())
    }

    @Test
    fun extends_needs_parameters_of_extended_set() {
        val ok = process(
            """
            namespace test
            format A(PKG: String) {
              Item -> "x"
            }
            format B(PKG: String, OTHER: String) : A {
            }
            """
        )
        assertTrue(ok.allIssues.errors.isEmpty(), ok.allIssues.toString())
        val missing = process(
            """
            namespace test
            format A(PKG: String) {
              Item -> "x"
            }
            format B : A {
            }
            """
        )
        assertEquals(1, missing.allIssues.errors.size, missing.allIssues.toString())
        assertTrue(missing.allIssues.errors.first().message.contains("'PKG"), missing.allIssues.toString())
    }

    @Test
    fun extends_parameter_type_must_conform() {
        val res = process(
            """
            namespace test
            format A(PKG: String) {
              Item -> "x"
            }
            format B(PKG: Integer) : A {
            }
            """
        )
        assertEquals(1, res.allIssues.errors.size, res.allIssues.toString())
        assertTrue(res.allIssues.errors.first().message.contains("has type"), res.allIssues.toString())
    }

    @Test
    fun via_needs_parameters_of_used_set() {
        val ok = process(
            $$"""
            namespace test
            format A(PKG: String) {
              Item -> "$PKG"
            }
            format B(PKG: String) {
              Item -> "${$self via A}"
            }
            """
        )
        assertTrue(ok.allIssues.errors.isEmpty(), ok.allIssues.toString())
        val missing = process(
            $$"""
            namespace test
            format A(PKG: String) {
              Item -> "$PKG"
            }
            format B {
              Item -> "${$self via A}"
            }
            """
        )
        assertEquals(1, missing.allIssues.errors.size, missing.allIssues.toString())
        assertTrue(missing.allIssues.errors.first().message.contains("via"), missing.allIssues.toString())
    }

    @Test
    fun format_with_value() {
        val res = format(
            $$"""
            namespace test
            format F(PKG: String) {
              Item -> "package ${PKG}.$name"
            }
            """, mapOf("PKG" to "a.b")
        )
        assertTrue(res.issues.isEmpty(), res.issues.toString())
        assertEquals("package a.b.n1", res.sentence)
    }

    @Test
    fun format_missing_value_is_error() {
        val res = format(
            $$"""
            namespace test
            format F(PKG: String) {
              Item -> "package ${PKG}"
            }
            """, emptyMap()
        )
        assertTrue(res.issues.errors.any { it.message.contains("No value for parameter 'PKG'") }, res.issues.toString())
    }

    @Test
    fun format_value_of_wrong_type_is_warning() {
        val res = format(
            $$"""
            namespace test
            format F(PKG: String) {
              Item -> "package ${PKG}"
            }
            """, mapOf("PKG" to 3)
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.issues.warnings.any { it.message.contains("parameter 'PKG'") }, res.issues.toString())
    }

}
