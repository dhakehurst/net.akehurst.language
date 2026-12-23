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
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.StructuredType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A String given to a 'ref' property is a name to resolve only if the property's type cannot hold a String;
 * in a mixed union (e.g. String | B) it is a value (TP20 d, David 23 Dec 2026).
 */
class test_refValueKind {

    private val domain = Agl.registry.agl.types.processor!!.process(
        """
        #include-std
        namespace test
          import std
          data B { }
          data C { }
          union Objects { B | C }
          union Mixed { String | B }
          data A {
            ref var b: B
            ref var o: Objects
            ref var m: Mixed
            ref var l: List<Mixed>
          }
        """.trimIndent()
    ).let {
        assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
        it.asm!!
    }

    private fun kindOf(propertyName: String): RefValueKind {
        val a = domain.findFirstDefinitionOrNull(SimpleName("A")) as StructuredType
        return refValueKind(a.findOwnedPropertyOrNull(PropertyName(propertyName))!!.typeInstance)
    }

    @Test
    fun data_type__target() = assertEquals(RefValueKind.TARGET, kindOf("b"))

    @Test
    fun union_of_objects__target() = assertEquals(RefValueKind.TARGET, kindOf("o"))

    @Test
    fun mixed_union__not_a_name() = assertEquals(RefValueKind.UNKNOWN, kindOf("m"))

    @Test
    fun list_of_mixed_union__not_a_name() = assertEquals(RefValueKind.UNKNOWN, kindOf("l"))

    @Test
    fun string_in_mixed_union_stays_a_value() {
        val a = domain.findFirstDefinitionOrNull(SimpleName("A")) as StructuredType
        val m = a.findOwnedPropertyOrNull(PropertyName("m"))!!
        assertEquals("x", refBoundValue(m.typeInstance, true, false, "x"))
    }
}
