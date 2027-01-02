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

import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * the constructor arguments of 'T(a := e)' are typed and checked, as the property assignments of 'T() { p := e }' are (EP44)
 */
class test_ExpressionTypeResolver_constructorArguments {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("Disc") {
                constructor_ { parameter(setOf(), "label", "String") }
                propertyPrimitiveType("label", "String", false)
            }
            data("Obj") {
                propertyPrimitiveType("name", "String", false)
                propertyPrimitiveType("count", "Integer", false)
            }
        }
    }
    private val obj = tm.findFirstDefinitionOrNull(SimpleName("Obj"))!!

    private fun errors(expression: String, strict: Boolean): List<String> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        ExpressionTypeResolver(tm, StdLibDefault, issues, strict).typeOfExpressionStr(expression, obj)
        return issues.errors.map { it.message }
    }

    @Test
    fun argument_conforms__no_error() {
        for (strict in listOf(true, false)) assertEquals(emptyList(), errors("Disc(label := name) { }", strict), "strict=$strict")
    }

    @Test
    fun unknown_property_in_argument__error() {
        val e = errors("Disc(label := nope) { }", true)
        assertTrue(e.any { it.contains("'nope'") }, e.toString())
    }

    @Test
    fun argument_of_wrong_type__error() {
        for (strict in listOf(true, false)) {
            val e = errors("Disc(label := count) { }", strict)
            assertEquals(listOf("Constructor argument 'label' of 'test.Disc' has type 'String' but the value has type 'Integer'"), e, "strict=$strict")
        }
    }

    @Test
    fun unknown_argument_name__error() {
        // Q26 (David 2 January 2027): no constructor has the name, reported once as EXP-123 naming the declared constructors
        val e = errors("Disc(nosuch := name) { }", false)
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("No constructor of 'Disc' takes the arguments (nosuch)"), e.toString())
    }
}
