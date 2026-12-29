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
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The join used by all agl DSLs is the normalised union (union types design, David 26 Dec 2026);
 * for two collections of the same kind it is the collection of the joins of the type arguments.
 */
class test_Join {

    private val domain = typesDomain("test", true) {
        namespace("ns", imports = listOf("std")) {
            data("Top") {}
            data("C") { supertype("Top") }
            data("A") { supertype("C") }
            data("B") { supertype("C") }
            data("A1") { supertype("A") }
            data("X") {}
            data("Y") {}
            data("I") {}
            data("J") {}
            data("P") { supertype("I"); supertype("J") }
            data("Q") { supertype("I"); supertype("J") }
        }
    }
    private val ns = domain.findNamespaceOrNull(QualifiedName("ns"))!!
    private fun t(n: String, nullable: Boolean = false): TypeInstance = ns.findOwnedTypeOrNull(SimpleName(n))!!.type(emptyList(), nullable)
    private fun list(e: TypeInstance) = StdLibDefault.List.type(listOf(e.asTypeArgument))
    private fun set(e: TypeInstance) = StdLibDefault.Set.type(listOf(e.asTypeArgument))
    private fun union(vararg ts: TypeInstance, nullable: Boolean = false): TypeInstance = UnionTypeInstance(ns, ts.toList(), nullable)

    private fun assertJoin(expected: TypeInstance, a: TypeInstance, b: TypeInstance) {
        assertEquals(expected, a.join(b), "$a ∨ $b")
        assertEquals(expected, b.join(a), "$b ∨ $a")
        assertEquals(expected.isNullable, a.join(b).isNullable, "nullable $a ∨ $b")
        assertTrue(a.conformsTo(a.join(b)), "$a ≤ $a ∨ $b")
        assertTrue(b.conformsTo(a.join(b)), "$b ≤ $a ∨ $b")
    }

    @Test
    fun same_type() = assertJoin(t("A"), t("A"), t("A"))

    @Test
    fun subtype_and_supertype() = assertJoin(t("C"), t("A1"), t("C"))

    @Test
    fun siblings__union() = assertJoin(union(t("A"), t("B")), t("A"), t("B"))

    @Test
    fun unrelated__union() = assertJoin(union(t("X"), t("Y")), t("X"), t("Y"))

    @Test
    fun two_nearest_common_supertypes__union() = assertJoin(union(t("P"), t("Q")), t("P"), t("Q"))

    @Test
    fun primitives__union() = assertJoin(union(StdLibDefault.String, StdLibDefault.Integer), StdLibDefault.String, StdLibDefault.Integer)

    @Test
    fun nullable_if_either_is() {
        assertJoin(union(t("A"), t("B"), nullable = true), t("A", true), t("B"))
        assertJoin(t("C", true), t("A1"), t("C", true))
        assertJoin(t("C", true), t("A1", true), t("C"))
    }

    @Test
    fun nothing__other_made_nullable() = assertJoin(t("A", true), StdLibDefault.NothingType, t("A"))

    @Test
    fun any_absorbs() = assertJoin(StdLibDefault.AnyType, t("A"), StdLibDefault.AnyType)

    @Test
    // DP1a: collections are not merged
    fun list_of_siblings__union_of_lists() = assertJoin(union(list(t("A")), list(t("B"))), list(t("A")), list(t("B")))

    @Test
    fun list_of_subtype__list_of_supertype() = assertJoin(list(t("C")), list(t("A")), list(t("C")))

    @Test
    fun list_and_set__union() = assertJoin(union(list(t("A")), set(t("B"))), list(t("A")), set(t("B")))

    @Test
    fun nested_lists() = assertJoin(union(list(list(t("A"))), list(list(t("B")))), list(list(t("A"))), list(list(t("B"))))

    @Test
    fun union_and_alternative() = assertJoin(union(t("A"), t("B")), union(t("A"), t("B")), t("A"))

    @Test
    fun union_and_other() = assertJoin(union(t("A"), t("B"), t("X")), union(t("A"), t("B")), t("X"))

    @Test
    fun union_and_supertype_of_alternatives() = assertJoin(t("C"), union(t("A"), t("B")), t("C"))
}

/**
 * Normalisation of union types (UN3, David 26 Dec 2026)
 */
class test_UnionNormalisation {

    private val domain = typesDomain("test", true) {
        namespace("ns", imports = listOf("std")) {
            data("C") {}
            data("A") { supertype("C") }
            data("B") { supertype("C") }
            data("X") {}
            union("N") { typeRef("A"); typeRef("B") }
            union("M") { typeRef("B"); typeRef("A") }
        }
    }
    private val ns = domain.findNamespaceOrNull(QualifiedName("ns"))!!
    private fun t(n: String, nullable: Boolean = false): TypeInstance = ns.findOwnedTypeOrNull(SimpleName(n))!!.type(emptyList(), nullable)
    private fun list(e: TypeInstance) = StdLibDefault.List.type(listOf(e.asTypeArgument))
    private fun union(vararg ts: TypeInstance, nullable: Boolean = false): TypeInstance = UnionTypes.unionOf(ns, ts.toList()).let { if (nullable) it.nullable() else it }

    @Test
    fun flatten_nested() = assertEquals(union(t("A"), t("B"), t("X")), union(t("A"), union(t("B"), t("X"))))

    @Test
    fun flatten_named() = assertEquals(union(t("A"), t("B"), t("X")), union(t("N"), t("X")))

    @Test
    fun nullable_alternative__nullable_union() {
        val u = union(t("A"), t("X", true))
        assertTrue(u.isNullable)
        assertEquals(union(t("A"), t("X"), nullable = true), u)
        assertEquals("(A | X)?", u.signature(ns, 0))
    }

    @Test
    fun nothing_alternative__nullable() = assertEquals(t("A", true), union(t("A"), StdLibDefault.NothingType))

    @Test
    fun conforming_alternative_dropped() = assertEquals(t("C"), union(t("A"), t("C")))

    @Test
    fun duplicate_dropped() = assertEquals(t("A"), union(t("A"), t("A")))

    @Test
    fun single_alternative__that_type() = assertEquals(t("A", true), union(t("A"), t("A", true)))

    @Test
    fun any_absorbs() = assertEquals(StdLibDefault.AnyType, union(t("A"), StdLibDefault.AnyType))

    @Test
    fun lists_not_merged() {
        val u = union(list(t("A")), list(t("B")))
        assertTrue(u is UnionTypeInstance)
        assertEquals(2, (u as UnionTypeInstance).alternatives.size)
    }

    @Test
    fun order_free() {
        assertEquals(union(t("A"), t("X")), union(t("X"), t("A")))
        assertEquals("A | X", union(t("X"), t("A")).signature(ns, 0))
    }

    @Test
    fun named_union_is_its_union_type() {
        val ab = union(t("A"), t("B"))
        assertTrue(ab.conformsTo(t("N")))
        assertTrue(t("N").conformsTo(ab))
        assertTrue(t("N").conformsTo(t("M")))
        assertTrue(t("M").conformsTo(t("N")))
    }

    @Test
    fun no_choice_supertype_rule() {
        // A and B are exactly the subtypes of C, A | B still is a union (UN2)
        val ab = union(t("A"), t("B"))
        assertTrue(ab is UnionTypeInstance)
        assertTrue(ab.conformsTo(t("C")))
    }
}
