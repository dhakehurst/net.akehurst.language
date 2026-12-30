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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.asm.MethodDefinitionDerivedSimple
import net.akehurst.language.types.asm.PropertyDeclarationDerived
import net.akehurst.language.types.asm.PropertyDeclarationStored
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue #84 (TE1-TE9, David 29 Dec 2026): derived properties with an expression (`drv p: T = e`),
 * initialisers of stored properties (`val p: T = e`) and method bodies (`fun f(x: T): R = e`) in the types DSL.
 */
class test_TypesDomain_definingExpressions {

    private companion object {
        val TYPES = """
            namespace test
              import std
              data Rectangle {
                constructor(val width: Integer, val height: Integer)
                drv area: Integer = width * height
                fun scaled(f: Integer): Integer = width * height * f
              }
              data Item {
                constructor(x: Integer, val name: String)
                val a: Integer = x + 1
                val b: Integer = a * 2
                var label: String = name
                drv plain: String
                fun noBody(): Integer
              }
        """.trimIndent()

        fun parse(text: String) = TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(text))

        val td by lazy {
            parse(TYPES).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                it.asm!!
            }
        }

        fun data(name: String) = td.findFirstDefinitionOrNull(SimpleName(name)) as DataType
    }

    @Test
    fun parsed_derivation() {
        val p = data("Rectangle").findOwnedPropertyOrNull(PropertyName("area")) as PropertyDeclarationDerived
        assertEquals("width * height", p.expression)
    }

    @Test
    fun parsed_derived_without_expression() {
        val p = data("Item").findOwnedPropertyOrNull(PropertyName("plain")) as PropertyDeclarationDerived
        assertEquals("", p.expression)
    }

    @Test
    fun parsed_initialisers() {
        val item = data("Item")
        assertEquals(
            listOf("x + 1", "a * 2", "name"),
            listOf("a", "b", "label").map { (item.findOwnedPropertyOrNull(PropertyName(it)) as PropertyDeclarationStored).initialiser }
        )
    }

    @Test
    fun parsed_method_body() {
        val m = data("Rectangle").method.single()
        assertTrue(m is MethodDefinitionDerivedSimple)
        assertEquals("width * height * f", m.body)
        assertTrue(data("Item").method.single() !is MethodDefinitionDerivedSimple)
    }

    @Test
    fun asString_round_trip() {
        val str = td.asString()
        listOf("drv area: Integer = width * height", "val str a: Integer = x + 1", "var str label: String = name", "fun scaled(f: Integer): Integer = width * height * f")
            .forEach { assertTrue(str.contains(it), "missing '$it' in\n$str") }
        val again = parse(str)
        assertTrue(again.allIssues.errors.isEmpty(), again.allIssues.toString())
        assertEquals(str, again.asm!!.asString())
    }
}
