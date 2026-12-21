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
 * EP71: commonSuperType is the least common supertype; collections are covariant in their type arguments
 */
class test_CommonSuperType {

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
    private fun collection(e: TypeInstance) = StdLibDefault.Collection.type(listOf(e.asTypeArgument))

    private fun assertCommon(expected: TypeInstance, a: TypeInstance, b: TypeInstance) {
        assertEquals(expected, a.commonSuperType(b), "$a ∨ $b")
        assertEquals(expected, b.commonSuperType(a), "$b ∨ $a")
        assertEquals(expected.isNullable, a.commonSuperType(b).isNullable, "nullable $a ∨ $b")
    }

    @Test
    fun same_type() = assertCommon(t("A"), t("A"), t("A"))

    @Test
    fun subtype_and_supertype() = assertCommon(t("C"), t("A1"), t("C"))

    @Test
    fun siblings__nearest_common_supertype() = assertCommon(t("C"), t("A"), t("B"))

    @Test
    fun different_depths__nearest_common_supertype() = assertCommon(t("C"), t("A1"), t("B"))

    @Test
    fun unrelated__Any() = assertCommon(StdLibDefault.AnyType, t("X"), t("Y"))

    @Test
    fun two_nearest_common_supertypes__Any() = assertCommon(StdLibDefault.AnyType, t("P"), t("Q"))

    @Test
    fun primitives__Any() = assertCommon(StdLibDefault.AnyType, StdLibDefault.String, StdLibDefault.Integer)

    @Test
    fun nullable_if_either_is() {
        assertCommon(t("C", true), t("A", true), t("B"))
        assertCommon(t("C", true), t("A1"), t("C", true))
    }

    @Test
    fun nothing__other_made_nullable() = assertCommon(t("A", true), StdLibDefault.NothingType, t("A"))

    @Test
    fun list_of_siblings__list_of_common_supertype() = assertCommon(list(t("C")), list(t("A")), list(t("B")))

    @Test
    fun list_of_unrelated__list_of_Any() = assertCommon(list(StdLibDefault.AnyType), list(t("X")), list(t("Y")))

    @Test
    fun list_and_set__collection() = assertCommon(collection(t("C")), list(t("A")), set(t("B")))

    @Test
    fun list_and_set_same_element__collection() = assertCommon(collection(t("A")), list(t("A")), set(t("A")))

    @Test
    fun nested_lists() = assertCommon(list(list(t("C"))), list(list(t("A"))), list(list(t("B"))))

    @Test
    fun result_is_an_upper_bound() {
        val r = list(t("A")).commonSuperType(set(t("B")))
        assertTrue(list(t("A")).conformsTo(r))
        assertTrue(set(t("B")).conformsTo(r))
    }
}
