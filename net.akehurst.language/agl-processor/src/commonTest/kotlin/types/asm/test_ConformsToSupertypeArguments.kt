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

import net.akehurst.language.types.api.TypeArgument
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * a type instance of a subtype with its own type parameters conforms to a supertype instance
 * when the type arguments, seen through the supertype, conform (e.g. ListSeparated<E, I, S> : List<E>)
 */
class test_ConformsToSupertypeArguments {

    private val any = StdLibDefault.AnyType.asTypeArgument
    private val string = StdLibDefault.String.asTypeArgument
    private val integer = StdLibDefault.Integer.asTypeArgument

    private fun listSeparated(e: TypeArgument) = StdLibDefault.ListSeparated.type(listOf(e, string, string))

    @Test
    fun listSeparated_conforms_to_list_of_its_element_type() {
        assertTrue(listSeparated(any).conformsTo(StdLibDefault.List.type(listOf(any))))
        assertTrue(listSeparated(string).conformsTo(StdLibDefault.List.type(listOf(string))))
        assertTrue(listSeparated(string).conformsTo(StdLibDefault.List.type(listOf(any))))
        assertTrue(listSeparated(string).conformsTo(StdLibDefault.Collection.type(listOf(string))))
    }

    @Test
    fun listSeparated_does_not_conform_to_list_of_other_element_type() {
        assertFalse(listSeparated(any).conformsTo(StdLibDefault.List.type(listOf(string))))
        assertFalse(listSeparated(string).conformsTo(StdLibDefault.List.type(listOf(integer))))
    }

    @Test
    fun list_conforms_to_collection() {
        assertTrue(StdLibDefault.List.type(listOf(string)).conformsTo(StdLibDefault.Collection.type(listOf(any))))
        assertFalse(StdLibDefault.List.type(listOf(any)).conformsTo(StdLibDefault.Collection.type(listOf(string))))
    }
}
