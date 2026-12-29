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

package net.akehurst.language.types.asm

import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Conformance (subtyping) with strict nullability (Q4, David 25 Dec 2026), tuples by label, unions with type arguments,
 * type parameters.
 */
class test_ConformsTo_strict {

    private val domain = typesDomain("test", true) {
        namespace("ns", imports = listOf("std")) {
            data("C") {}
            data("A") { supertype("C") }
            data("B") {}
            union("U") {
                typeRef("A")
                typeRef("B")
            }
            union("UL") {
                listType { ref("std.String") }
                typeRef("std.Integer")
            }
            data("Box") {
                typeParameters("T")
                propertyOf(setOf(net.akehurst.language.types.api.PropertyCharacteristic.READ_ONLY), "v", "T")
            }
        }
    }
    private val ns = domain.findNamespaceOrNull(QualifiedName("ns"))!!
    private fun t(n: String, nullable: Boolean = false): TypeInstance = ns.findOwnedTypeOrNull(SimpleName(n))!!.type(emptyList(), nullable)
    private fun list(e: TypeInstance, nullable: Boolean = false) = StdLibDefault.List.type(listOf(e.asTypeArgument), nullable)
    private fun tuple(vararg f: Pair<String, TypeInstance>) = StdLibDefault.TupleType.typeTuple(f.map { TypeArgumentNamedSimple(PropertyName(it.first), it.second) })

    // --- F1 nullability ---
    @Test
    fun nullable_does_not_conform_to_not_nullable() {
        assertFalse(t("A", true).conformsTo(t("A")), "A? <: A")
        assertFalse(t("A", true).conformsTo(t("C")), "A? <: C")
        assertFalse(StdLibDefault.String.nullable().conformsTo(StdLibDefault.String), "String? <: String")
    }

    @Test
    fun nullable_conforms_to_nullable() {
        assertTrue(t("A", true).conformsTo(t("C", true)), "A? <: C?")
        assertTrue(t("A").conformsTo(t("C", true)), "A <: C?")
        assertTrue(t("A").conformsTo(t("A", true)), "A <: A?")
    }

    @Test
    fun nullable_and_Any() {
        assertTrue(t("A", true).conformsTo(StdLibDefault.AnyType.nullable()), "A? <: Any?")
        assertFalse(t("A", true).conformsTo(StdLibDefault.AnyType), "A? <: Any")
        assertTrue(t("A").conformsTo(StdLibDefault.AnyType), "A <: Any")
    }

    @Test
    fun Nothing_only_nullable() {
        assertTrue(StdLibDefault.NothingType.conformsTo(t("A", true)))
        assertFalse(StdLibDefault.NothingType.conformsTo(t("A")))
    }

    @Test
    fun nullable_type_argument() {
        assertFalse(list(StdLibDefault.String.nullable()).conformsTo(list(StdLibDefault.String)), "List<String?> <: List<String>")
        assertTrue(list(StdLibDefault.String).conformsTo(list(StdLibDefault.String.nullable())), "List<String> <: List<String?>")
    }

    // --- F2 tuples ---
    @Test
    fun tuple_field_order_does_not_matter() {
        val ab = tuple("a" to StdLibDefault.Integer, "b" to StdLibDefault.String)
        val ba = tuple("b" to StdLibDefault.String, "a" to StdLibDefault.Integer)
        assertTrue(ab.conformsTo(ba))
        assertTrue(ba.conformsTo(ab))
    }

    @Test
    fun tuple_field_types_checked() {
        val a1 = tuple("a" to t("A"))
        val c1 = tuple("a" to t("C"))
        assertTrue(a1.conformsTo(c1))
        assertFalse(c1.conformsTo(a1))
    }

    @Test
    fun tuple_no_extra_fields() {
        val ab = tuple("a" to StdLibDefault.Integer, "b" to StdLibDefault.String)
        val a = tuple("a" to StdLibDefault.Integer)
        assertFalse(ab.conformsTo(a))
        assertFalse(a.conformsTo(ab))
    }

    // --- F3 unions ---
    @Test
    fun alternative_conforms_to_union() {
        assertTrue(t("A").conformsTo(t("U")))
        assertFalse(t("A", true).conformsTo(t("U")), "A? <: U")
        assertTrue(t("A", true).conformsTo(t("U", true)), "A? <: U?")
        assertFalse(t("C").conformsTo(t("U")))
    }

    @Test
    fun type_with_arguments_conforms_to_union() {
        assertTrue(list(StdLibDefault.String).conformsTo(t("UL")), "List<String> <: UL")
        assertFalse(list(StdLibDefault.Integer).conformsTo(t("UL")), "List<Integer> <: UL")
    }

    @Test
    fun union_conforms_when_all_alternatives_do() {
        assertTrue(t("U").conformsTo(StdLibDefault.AnyType))
        assertFalse(t("U", true).conformsTo(StdLibDefault.AnyType))
        assertFalse(t("U").conformsTo(t("A")))
    }

    // --- F4 type parameters ---
    @Test
    fun type_parameter_reference() {
        val box = ns.findOwnedTypeOrNull(SimpleName("Box"))!!
        val tp = TypeParameterReference(box, SimpleName("T"))
        assertTrue(tp.conformsTo(tp))
        assertTrue(tp.conformsTo(tp.nullable()))
        assertFalse(tp.nullable().conformsTo(tp))
        // DP2a: a type parameter is below Any? only
        assertFalse(tp.conformsTo(StdLibDefault.AnyType))
        assertTrue(tp.conformsTo(StdLibDefault.AnyType.nullable()))
        assertFalse(tp.conformsTo(t("A")))
    }
}
