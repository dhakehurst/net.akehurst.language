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

package net.akehurst.language.asm.simple

import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.types.api.DataType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * The AglAsm komposite constructor of AsmReferenceSimple matches its primary constructor (reference, value, written),
 * so a serialiser that constructs by reflection can rebuild it. The functions of a reference whose text is computed from
 * its target are not constructor parameters (David 16 Dec 2026), a rebuilt reference keeps the text.
 */
class test_AsmReferenceSimple_komposite {

    @Test
    fun komposite_constructor_is_reference_value_written() {
        val dt = AglAsm.typesDomain.findTypeByQualifiedNameOrNull("net.akehurst.language.asm.simple.AsmReferenceSimple".asQualifiedName) as DataType
        assertEquals(1, dt.constructors.size)
        assertEquals(listOf("reference", "value", "written"), dt.constructors[0].parameters.map { it.name.value })
    }

    @Test
    fun rebuilt_from_constructor_parameters_keeps_text_computed_from_target() {
        val target = AsmStructureSimple("test.Elem".asQualifiedName).also { it.semanticScopePath = listOf("a", "b") }
        val ref = AsmReferenceSimple.toStructure(target)
        assertEquals(listOf("a", "b"), ref.reference.part)

        // as a deserialiser does: read the constructor properties, call the primary constructor
        val rebuilt = AsmReferenceSimple(ref.reference.part, ref.value, ref.written)
        assertEquals(listOf("a", "b"), rebuilt.reference.part)
        assertEquals(listOf("a", "b"), rebuilt.written)
        assertSame(target, rebuilt.value)
        assertNull(rebuilt.pathOfTarget)
        assertFalse(rebuilt.pathFromValue)
    }
}
