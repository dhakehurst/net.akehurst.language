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

package net.akehurst.language.expressions.processor.enumtest

import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExternalGetterByReflection
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@Suppress("EnumEntryName")
enum class Direction { in_, out }

/**
 * BT1 (David 11 Dec 2026): an enum type bound to a Kotlin enum class maps a literal to the constant of the same name,
 * or to the constant given in its literal implementation map when the names differ (e.g. 'in' -> 'in_').
 */
class test_EnumLiteralImplementation {

    private fun domain() = typesDomain("Test", true) {
        namespace("test") {
            enum("Direction", listOf("in", "out"), Direction::class, mapOf("in" to "in_"))
        }
    }

    @Test
    fun createEnumValue__mapped_and_same_name_literals() {
        val td = domain()
        val et = td.findFirstDefinitionByNameOrNull(SimpleName("Direction")) as EnumType
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val og = ObjectGraphAccessorMutatorByReflection(td, issues, LocationMapDefault(), ExternalGetterByReflection(td, issues, emptyList()))
        assertEquals(Direction.in_, og.createEnumValue(et, "in").self)
        assertEquals(Direction.out, og.createEnumValue(et, "out").self)
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun literalOf__the_constant_gives_its_literal() {
        val et = domain().findFirstDefinitionByNameOrNull(SimpleName("Direction")) as EnumType
        assertEquals("in", et.literalOfImplementationName(Direction.in_.name))
        assertEquals("out", et.literalOfImplementationName(Direction.out.name))
        assertEquals("in_", et.implementationNameOf("in"))
        assertEquals("out", et.implementationNameOf("out"))
    }

    @Test
    fun bind__literal_without_constant_is_an_error() {
        val e = assertFailsWith<IllegalStateException> {
            typesDomain("Test", true) {
                namespace("test") { enum("Direction", listOf("in", "out"), Direction::class) }
            }
        }
        assertTrue(e.message!!.contains("'in' (in)"), e.message)
    }

    @Test
    fun bind__map_key_not_a_literal_is_an_error() {
        assertFailsWith<IllegalStateException> {
            typesDomain("Test", true) {
                namespace("test") { enum("Direction", listOf("in", "out"), Direction::class, mapOf("in" to "in_", "up" to "out")) }
            }
        }
    }
}
