/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.asm.simple

import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.asQualifiedName
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * equalTo is the same as equals (identity for a structure); equalToDeep compares values (David 2026-11-27).
 */
class test_asmSimple_equalTo {

    private fun point(x: Long, y: Long) = AsmStructureSimple("test.Point".asQualifiedName).also {
        it.setProperty(PropertyValueName("x"), x)
        it.setProperty(PropertyValueName("y"), y)
    }

    private fun square(name: String, vararg points: AsmStructureSimple) = AsmStructureSimple("test.Square".asQualifiedName).also {
        it.setProperty(PropertyValueName("name"), name)
        it.setProperty(PropertyValueName("point"), points.toList())
    }

    @Test
    fun equalTo_is_identity_for_structures() {
        val a = point(1, 2)
        val b = point(1, 2)
        assertTrue(a.equalTo(a))
        assertFalse(a.equalTo(b))
        assertTrue(a.equalToDeep(b))
    }

    @Test
    fun equalToDeep_follows_lists_of_structures() {
        assertTrue(square("s", point(1, 2), point(3, 4)).equalToDeep(square("s", point(1, 2), point(3, 4))))
        assertFalse(square("s", point(1, 2), point(3, 4)).equalToDeep(square("s", point(1, 2), point(3, 5))))
        assertFalse(square("s", point(1, 2), point(3, 4)).equalToDeep(square("s", point(3, 4), point(1, 2))))
        assertFalse(square("s", point(1, 2)).equalToDeep(square("s", point(1, 2), point(3, 4))))
    }

    @Test
    fun equalToDeep_needs_same_type_and_property_names() {
        val p = point(1, 2)
        val q = AsmStructureSimple("test.Other".asQualifiedName).also {
            it.setProperty(PropertyValueName("x"), 1L)
            it.setProperty(PropertyValueName("y"), 2L)
        }
        val r = AsmStructureSimple("test.Point".asQualifiedName).also {
            it.setProperty(PropertyValueName("x"), 1L)
        }
        assertFalse(p.equalToDeep(q))
        assertFalse(p.equalToDeep(r))
    }

    @Test
    fun equalToDeep_ignores_semantic_identity() {
        val a = point(1, 2).also { it.semanticQualifiedPath = listOf("a") }
        val b = point(3, 4).also { it.semanticQualifiedPath = listOf("a") }
        val c = point(1, 2).also { it.semanticQualifiedPath = listOf("c") }
        assertFalse(a.equalToDeep(b))
        assertTrue(a.equalToDeep(c))
    }

    @Test
    fun equalToDeep_compares_resolved_references_by_target_identity() {
        // requirements point 6 (David 15 Dec 2026): resolved references compare their targets' identity, the targets are not compared deeply
        val t1 = point(1, 2)
        val t2 = point(9, 9)
        // targets without a semantic identity: by text
        assertTrue(AsmReferenceSimple("x", t1).equalToDeep(AsmReferenceSimple("x", t2)))
        // the same target: equal, whatever the text
        assertTrue(AsmReferenceSimple("x", t1).equalToDeep(AsmReferenceSimple("y", t1)))
        // different targets without a semantic identity, different text: not equal
        assertFalse(AsmReferenceSimple("x", t1).equalToDeep(AsmReferenceSimple("y", t2)))
    }

    @Test
    fun equalToDeep_wrapped_primitive_equals_unwrapped_value() {
        val a = point(1, 2)
        val b = AsmStructureSimple("test.Point".asQualifiedName).also {
            it.setProperty(PropertyValueName("x"), AsmPrimitiveSimple.stdInteger(1))
            it.setProperty(PropertyValueName("y"), 2L)
        }
        assertTrue(a.equalToDeep(b))
    }

    @Test
    fun asmSet_equals_asmSet() {
        assertTrue(AsmSetSimple(setOf(AsmPrimitiveSimple.stdString("a"))) == AsmSetSimple(setOf(AsmPrimitiveSimple.stdString("a"))))
    }

    private fun located(text: String) = AsmReferenceSimple.fromLocator(net.akehurst.language.asm.api.ReferenceLocator.parse(text).getOrThrow())

    @Test
    fun equalToDeep_unresolved_references_by_locator() {
        // point 6: neither resolved yet: kind and text
        assertTrue(located("scope:/a/b").equalToDeep(located("scope:/a/b")))
        assertFalse(located("scope:/a/b").equalToDeep(located("scope:a/b")))
        assertFalse(located("scope:/a/b").equalToDeep(located("global:/a/b")))
    }

    @Test
    fun equalToDeep_mixed_absolute_locator_against_the_target() {
        // point 6, mixed case: an absolute locator is resolved against the other side's target
        val t = point(1, 2).also { it.semanticScopePath = listOf("p", "t"); it.semanticQualifiedPath = listOf("x", "y") }
        val resolved = AsmReferenceSimple("t", t)
        assertTrue(located("scope:/p/t").equalToDeep(resolved))
        assertTrue(resolved.equalToDeep(located("scope:/p/t")))
        assertTrue(located("global:/x/y").equalToDeep(resolved))
        assertFalse(located("scope:/x/y").equalToDeep(resolved))
        assertFalse(located("global:/p/t").equalToDeep(resolved))
    }

    @Test
    fun equalToDeep_mixed_relative_locator_needs_an_on_demand_resolver() {
        val t = point(1, 2).also { it.semanticScopePath = listOf("p", "t"); it.semanticQualifiedPath = listOf("p", "t") }
        val resolved = AsmReferenceSimple("t", t)
        // no resolver: not equal
        assertFalse(located("scope:t").equalToDeep(resolved))
        // a resolver that finds the target: equal; one that finds another or nothing: not equal
        assertTrue(located("scope:t").equalToDeep(resolved) { t })
        assertFalse(located("scope:t").equalToDeep(resolved) { point(5, 5) })
        assertFalse(located("scope:t").equalToDeep(resolved) { null })
    }
}
