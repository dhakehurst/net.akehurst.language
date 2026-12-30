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
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Q5 (David 26 Dec 2026): a type parameter is covariant, unless the type of a 'var' property uses it, then it is invariant.
 * DP42d (David 29 Dec 2026, replacing the 26 Dec rule that method parameters do not count): a method parameter type that uses it makes it invariant,
 * also through a supertype; the std collections keep their covariant parameters.
 */
class test_ConformsTo_variance {

    private val domain = typesDomain("test", true) {
        namespace("ns", imports = listOf("std")) {
            data("Shape") {}
            data("Circle") { supertype("Shape") }
            data("Box") {
                typeParameters("T")
                propertyOf(setOf(PropertyCharacteristic.READ_ONLY), "content", "T")
            }
            data("Cell") {
                typeParameters("T")
                propertyOf(setOf(PropertyCharacteristic.READ_WRITE), "content", "T")
            }
            data("Cells") {
                typeParameters("T")
                propertyOf(setOf(PropertyCharacteristic.READ_WRITE), "content", "List") { typeArgument("T") }
            }
            data("MyCell") {
                typeParameters("U")
                supertype("Cell") { ref("U") }
            }
            data("Finder") {
                typeParameters("T")
                propertyOf(setOf(PropertyCharacteristic.READ_ONLY), "content", "T")
                methodPrimitive("contains", "Boolean") { parameter("element", "T") }
            }
            data("ListFinder") {
                typeParameters("T")
                methodPrimitive("containsAll", "Boolean") { parameter("elements", "List") { typeArgument("T") } }
            }
            data("MyFinder") {
                typeParameters("U")
                supertype("Finder") { ref("U") }
            }
        }
    }
    private val ns = domain.findNamespaceOrNull(QualifiedName("ns"))!!
    private fun t(n: String): TypeInstance = ns.findOwnedTypeOrNull(SimpleName(n))!!.type()
    private fun g(n: String, arg: TypeInstance): TypeInstance = ns.findOwnedTypeOrNull(SimpleName(n))!!.type(listOf(arg.asTypeArgument))

    @Test
    fun val_property__covariant() {
        assertTrue(g("Box", t("Circle")).conformsTo(g("Box", t("Shape"))), "Box<Circle> <: Box<Shape>")
        assertFalse(g("Box", t("Shape")).conformsTo(g("Box", t("Circle"))), "Box<Shape> <: Box<Circle>")
    }

    @Test
    fun var_property__invariant() {
        assertFalse(g("Cell", t("Circle")).conformsTo(g("Cell", t("Shape"))), "Cell<Circle> <: Cell<Shape>")
        assertTrue(g("Cell", t("Shape")).conformsTo(g("Cell", t("Shape"))), "Cell<Shape> <: Cell<Shape>")
    }

    @Test
    fun var_property_using_T_in_a_type_argument__invariant() {
        assertFalse(g("Cells", t("Circle")).conformsTo(g("Cells", t("Shape"))), "Cells<Circle> <: Cells<Shape>")
    }

    @Test
    fun inherited_var_property__invariant() {
        assertFalse(g("MyCell", t("Circle")).conformsTo(g("MyCell", t("Shape"))), "MyCell<Circle> <: MyCell<Shape>")
        assertFalse(g("MyCell", t("Circle")).conformsTo(g("Cell", t("Shape"))), "MyCell<Circle> <: Cell<Shape>")
        assertTrue(g("MyCell", t("Shape")).conformsTo(g("Cell", t("Shape"))), "MyCell<Shape> <: Cell<Shape>")
    }

    @Test
    fun method_parameter__invariant() {
        assertFalse(g("Finder", t("Circle")).conformsTo(g("Finder", t("Shape"))), "Finder<Circle> <: Finder<Shape>")
        assertTrue(g("Finder", t("Shape")).conformsTo(g("Finder", t("Shape"))), "Finder<Shape> <: Finder<Shape>")
    }

    @Test
    fun method_parameter_using_T_in_a_type_argument__invariant() {
        assertFalse(g("ListFinder", t("Circle")).conformsTo(g("ListFinder", t("Shape"))), "ListFinder<Circle> <: ListFinder<Shape>")
    }

    @Test
    fun inherited_method_parameter__invariant() {
        assertFalse(g("MyFinder", t("Circle")).conformsTo(g("MyFinder", t("Shape"))), "MyFinder<Circle> <: MyFinder<Shape>")
        assertFalse(g("MyFinder", t("Circle")).conformsTo(g("Finder", t("Shape"))), "MyFinder<Circle> <: Finder<Shape>")
    }

    @Test
    fun std_collections__covariant() {
        assertTrue(StdLibDefault.List.type(listOf(t("Circle").asTypeArgument)).conformsTo(StdLibDefault.List.type(listOf(t("Shape").asTypeArgument))), "List<Circle> <: List<Shape>")
        assertTrue(StdLibDefault.Set.type(listOf(t("Circle").asTypeArgument)).conformsTo(StdLibDefault.Collection.type(listOf(t("Shape").asTypeArgument))), "Set<Circle> <: Collection<Shape>")
    }
}
