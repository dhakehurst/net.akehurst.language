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

package net.akehurst.language.expressions.processor.valcollection

import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ReflectionMapping
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Holder {
    val item: List<String> = mutableListOf("old")
    val entry: Map<String, Int> = mutableMapOf("old" to 0)
    val fixed: List<String> = listOf("fixed")
    var name: String = ""
}

/**
 * Point 3 of the M2M-ASM-as-m2m-domain request (19 Dec 2026): a property that cannot be set by reflection
 * ('val x = mutableListOf()') but holds a mutable collection or map gets the value by replacing its content.
 */
class test_ReflectionMapping_valCollection {

    private val issues = IssueHolder(LanguageProcessorPhase.ALL)
    private val mapping = ReflectionMapping(typesDomain("Test", true) {}, issues)

    @Test
    fun val_mutable_list_gets_content() {
        val h = Holder()
        mapping.setProperty(h, null, null, "item", false, listOf("a", "b"))
        assertEquals(listOf("a", "b"), h.item)
        assertTrue(issues.isEmpty(), issues.toString())
    }

    @Test
    fun val_mutable_map_gets_entries_of_a_map() {
        val h = Holder()
        mapping.setProperty(h, null, null, "entry", false, mapOf("a" to 1))
        assertEquals(mapOf("a" to 1), h.entry)
        assertTrue(issues.isEmpty(), issues.toString())
    }

    @Test
    fun val_mutable_map_gets_pairs_of_a_collection() {
        val h = Holder()
        mapping.setProperty(h, null, null, "entry", false, listOf(Pair("a", 1), Pair("b", 2)))
        assertEquals(mapOf("a" to 1, "b" to 2), h.entry)
        assertTrue(issues.isEmpty(), issues.toString())
    }

    @Test
    fun var_is_set() {
        val h = Holder()
        mapping.setProperty(h, null, null, "name", false, "n")
        assertEquals("n", h.name)
        assertTrue(issues.isEmpty(), issues.toString())
    }

    @Test
    fun val_immutable_list_is_an_error() {
        val h = Holder()
        mapping.setProperty(h, null, null, "fixed", false, listOf("a"))
        assertEquals(listOf("fixed"), h.fixed)
        assertTrue(issues.errors.any { it.message == "Could not set property fixed to [a]" }, issues.toString())
    }
}
