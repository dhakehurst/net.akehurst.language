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

package net.akehurst.language.expressions.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * David 2026-12-18 (TP14 a): in 'T() { ... }', for 'ref p: P', 'p := e' needs a P, '&p := e' sets the reference (a name or a reference)
 */
class test_ExpressionTypeResolver_referenceAssignment {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("Item") {
                propertyPrimitiveType("name", "String", false)
                propertyOf(setOf(net.akehurst.language.types.api.PropertyCharacteristic.READ_WRITE, net.akehurst.language.types.api.PropertyCharacteristic.REFERENCE, net.akehurst.language.types.api.PropertyCharacteristic.STORED), "general", "Item", true)
            }
        }
    }
    private val item = tm.findFirstDefinitionOrNull(SimpleName("Item"))!!

    private fun errors(expression: String): List<String> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        ExpressionTypeResolver(tm, StdLibDefault, issues, true).typeOfExpressionStr(expression, item)
        return issues.errors.map { it.message }
    }

    @Test
    fun name_with_ampersand__no_error() = assertEquals(emptyList(), errors("Item() { &general := 'A' }"))

    @Test
    fun object_without_ampersand__no_error() = assertEquals(emptyList(), errors("Item() { general := Item() { name := 'A' } }"))

    @Test
    fun name_without_ampersand__error() {
        val e = errors("Item() { general := 'A' }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("use '&general := ...'"), e[0])
    }

    @Test
    fun DP32_7_object_with_ampersand__error() {
        val e = errors("Item() { &general := Item() { name := 'A' } }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("use 'general := ...'"), e[0])
    }

    @Test
    fun ampersand_on_non_ref_property__error() {
        val e = errors("Item() { &name := 'A' }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("'&name := ...': property 'name' of 'test.Item' is not declared 'ref'"), e[0])
    }

    @Test
    fun asString_keeps_ampersand() {
        val proc = Agl.registry.agl.expressions.processor!!
        val text = "Item() { &general := 'A' }"
        val pr = proc.parse(text, Agl.parseOptions { goalRuleName("expression") })
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val sa = proc.syntaxAnalysis(pr.sppt!!)
        assertTrue(sa.issues.errors.isEmpty(), sa.issues.toString())
        assertEquals("Item() {\n  &general := 'A'\n}", (sa.asm as net.akehurst.language.expressions.api.Expression).asString(net.akehurst.kotlinx.utils.Indent(), emptyList()))
    }
}
