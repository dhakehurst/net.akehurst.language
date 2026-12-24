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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TupleTypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 'cmp' and 'ref' say whether objects with identity (instances of data and interface types) are owned or referred to.
 * A property, or tuple field, whose type cannot hold such an object (a primitive, enum, value, singleton or tuple type,
 * or a collection of only those) holds a value: it must not say 'cmp' or 'ref' (TP4, an ERROR);
 * each tuple field says 'cmp' or 'ref' itself (TP5 b). (David 18 Dec 2026)
 * A type that can hold anything (Any, a type parameter) cannot be checked: 'cmp'/'ref' on it is an ERROR, it is left unmarked
 * and treated as 'cmp' (TP20 d); every other property or tuple field that can hold an object must say 'cmp' or 'ref' (TP21 a). (David 23 Dec 2026)
 */
class test_Types_compositeReference {

    private companion object {
        fun process(body: String) = Agl.registry.agl.types.processor!!.process(
            """
            #include-std
            namespace test
              import std
            $body
            """.trimIndent()
        )

        fun errorsOf(body: String): List<String> = process(body).allIssues.errors.map { it.message }

        fun assertNoErrors(body: String) {
            val res = process(body)
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        }

        fun assertOneError(body: String, startOfMessage: String) {
            val errors = errorsOf(body)
            assertEquals(1, errors.size, errors.toString())
            assertTrue(errors[0].startsWith(startOfMessage), errors[0])
        }
    }

    // --- values: no 'cmp'/'ref' ---

    @Test
    fun value_property_without_cmp_ref__no_error() = assertNoErrors(
        """
          enum E { X, Y }
          data A {
            val s: String
            var i: Integer?
            var e: E
            var l: List<String>
            var m: Map<String, Integer>
          }
        """
    )

    @Test
    fun ref_on_primitive__error() = assertOneError(
        "  data A { ref val s: String }",
        "Property 's' of 'A' is marked 'ref', but its type 'String' cannot hold an object with identity"
    )

    @Test
    fun cmp_on_primitive__error() = assertOneError(
        "  data A { cmp var b: Boolean }",
        "Property 'b' of 'A' is marked 'cmp'"
    )

    @Test
    fun ref_on_enum__error() = assertOneError(
        """
          enum E { X, Y }
          data A { ref var e: E }
        """,
        "Property 'e' of 'A' is marked 'ref'"
    )

    @Test
    fun cmp_on_value_type__error() = assertOneError(
        """
          value V(val v: String)
          data A { cmp var v: V }
        """,
        "Property 'v' of 'A' is marked 'cmp'"
    )

    @Test
    fun cmp_on_list_of_primitive__error() = assertOneError(
        "  data A { cmp var l: List<String> }",
        "Property 'l' of 'A' is marked 'cmp'"
    )

    @Test
    fun ref_on_map_of_values__error() = assertOneError(
        "  data A { ref var m: Map<String, Integer> }",
        "Property 'm' of 'A' is marked 'ref'"
    )

    @Test
    fun cmp_on_tuple__error() = assertOneError(
        """
          data B { }
          data A { cmp var t: TupleType<cmp b: B> }
        """,
        "Property 't' of 'A' is marked 'cmp'"
    )

    @Test
    fun constructor_property_ref_on_primitive__error() = assertOneError(
        """
          data A {
            constructor(ref val s: String)
          }
        """,
        "Property 's' of 'A' is marked 'ref'"
    )

    // --- objects with identity: 'cmp'/'ref' allowed ---

    @Test
    fun cmp_ref_on_data_interface_collection_union_any__no_error() = assertNoErrors(
        """
          interface I { }
          data B : I { }
          union U { String | B }
          data A {
            cmp var b: B
            ref var i: I?
            cmp var l: List<B>
            ref var m: Map<String, B>
            cmp var u: U
          }
        """
    )

    // --- Any and type parameters: unmarked, treated as 'cmp' (TP20 d, David 23 Dec 2026) ---

    @Test
    fun cmp_on_any__error() = assertOneError(
        "  data A { cmp var a: Any }",
        "Property 'a' of 'A' is marked 'cmp', but its type 'Any' can hold any value or object"
    )

    @Test
    fun ref_on_any__error() = assertOneError(
        "  data A { ref var a: Any? }",
        "Property 'a' of 'A' is marked 'ref'"
    )

    @Test
    fun cmp_on_map_of_any__error() = assertOneError(
        "  data A { cmp var m: Map<String, Any> }",
        "Property 'm' of 'A' is marked 'cmp'"
    )

    @Test
    fun ref_on_type_parameter__error() = assertOneError(
        "  data A<T> { ref var t: T }",
        "Property 't' of 'A' is marked 'ref'"
    )

    @Test
    fun unmarked_any_type_parameter__no_error_and_composite() {
        val res = process(
            """
              data A<T> {
                var a: Any
                var t: T
                var l: List<Any>
              }
            """
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val a = res.asm!!.findFirstDefinitionOrNull(SimpleName("A")) as StructuredType
        listOf("a", "t", "l").forEach { pn ->
            val p = assertNotNull(a.findOwnedPropertyOrNull(PropertyName(pn)))
            assertTrue(p.isComposite, "$pn: ${p.characteristics}")
            assertFalse(p.characteristics.contains(PropertyCharacteristic.COMPOSITE), "$pn: ${p.characteristics}")
        }
    }

    @Test
    fun tuple_field_cmp_on_any__error() = assertOneError(
        "  data A { var t: TupleType<cmp a: Any> }",
        "Tuple field 'a' (in the type of property 't' of 'A') is marked 'cmp'"
    )

    // --- objects: 'cmp' or 'ref' must be said (TP21 a, David 23 Dec 2026) ---

    @Test
    fun unmarked_data_property__error() = assertOneError(
        """
          data B { }
          data A { var b: B }
        """,
        "Property 'b' of 'A' must be marked 'cmp' or 'ref'"
    )

    @Test
    fun unmarked_collection_of_data__error() = assertOneError(
        """
          data B { }
          data A { var l: List<B> }
        """,
        "Property 'l' of 'A' must be marked 'cmp' or 'ref'"
    )

    @Test
    fun unmarked_mixed_union__error() = assertOneError(
        """
          data B { }
          union U { String | B }
          data A { var u: U }
        """,
        "Property 'u' of 'A' must be marked 'cmp' or 'ref'"
    )

    @Test
    fun unmarked_tuple_field_of_data__error() = assertOneError(
        """
          data B { }
          data A { var t: TupleType<b: B> }
        """,
        "Tuple field 'b' (in the type of property 't' of 'A') must be marked 'cmp' or 'ref'"
    )

    @Test
    fun derived_data_property_unmarked__no_error() = assertNoErrors(
        """
          data B { }
          data A {
            cmp var b: B
            val drv c: B
          }
        """
    )

    // EP79 (David 24 Dec 2026): 'ref' only on types that hold only objects
    @Test
    fun ref_on_mixed_union__error() = assertOneError(
        """
          data B { }
          union U { String | B }
          data A { ref var u: U }
        """,
        "Property 'u' of 'A' is marked 'ref', but its type 'U' can hold values as well as objects"
    )

    @Test
    fun ref_on_collection_of_mixed_union__error() = assertOneError(
        """
          data B { }
          union U { String | B }
          data A { ref var l: List<U> }
        """,
        "Property 'l' of 'A' is marked 'ref', but its type 'List<U>' can hold values as well as objects"
    )

    @Test
    fun ref_on_union_of_objects__no_error() = assertNoErrors(
        """
          data B { }
          data C { }
          union U { B | C }
          data A { ref var u: U  ref var l: List<U> }
        """
    )

    @Test
    fun cmp_on_union_of_values__error() = assertOneError(
        """
          enum E { X, Y }
          union U { String | E }
          data A { cmp var u: U }
        """,
        "Property 'u' of 'A' is marked 'cmp'"
    )

    // --- tuple fields ---

    @Test
    fun tuple_fields_cmp_ref__parsed() {
        val res = process(
            """
              data B { }
              data A { var t: TupleType<cmp b: B, ref r: B, n: String> }
            """
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val a = res.asm!!.findFirstDefinitionOrNull(SimpleName("A")) as StructuredType
        val t = assertNotNull(a.findOwnedPropertyOrNull(PropertyName("t"))).typeInstance as TupleTypeInstance
        assertEquals(listOf(true, false, false), t.typeArguments.map { it.isComposite })
        assertEquals(listOf(false, true, false), t.typeArguments.map { it.isReference })
        assertEquals(emptySet(), t.typeArguments[2].characteristics)
    }

    @Test
    fun tuple_field_ref_on_primitive__error() = assertOneError(
        "  data A { var t: TupleType<ref n: String> }",
        "Tuple field 'n' (in the type of property 't' of 'A') is marked 'ref'"
    )

    @Test
    fun tuple_field_cmp__asString_round_trip() {
        val text = """
              data B { }
              data A { var t: TupleType<cmp b: B, ref r: B, n: String> }
            """
        val res = process(text)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val str = res.asm!!.findNamespaceOrNull(QualifiedName("test"))!!.asString()
        assertTrue(str.contains("cmp b:B, ref r:B, n:String") || str.contains("cmp b: B, ref r: B, n: String"), str)
        val res2 = Agl.registry.agl.types.processor!!.process("#include-std\n$str")
        assertTrue(res2.allIssues.errors.isEmpty(), res2.allIssues.toString())
        assertEquals(str, res2.asm!!.findNamespaceOrNull(QualifiedName("test"))!!.asString())
    }

    // --- canHoldObject ---

    @Test
    fun canHoldObject_std() {
        assertFalse(StdLibDefault.String.canHoldObject)
        assertFalse(StdLibDefault.Integer.canHoldObject)
        assertFalse(StdLibDefault.NothingType.canHoldObject)
        assertTrue(StdLibDefault.AnyType.canHoldObject)
        assertFalse(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)).canHoldObject)
        assertTrue(StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument)).canHoldObject)
    }

    @Test
    fun canHoldAnything_std() {
        assertTrue(StdLibDefault.AnyType.canHoldAnything)
        assertTrue(StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument)).canHoldAnything)
        assertFalse(StdLibDefault.String.canHoldAnything)
        assertFalse(StdLibDefault.NothingType.canHoldAnything)
        assertFalse(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)).canHoldAnything)
    }

    @Test
    fun cmp_on_data_is_kept() {
        val res = Agl.registry.agl.types.processor!!.process(
            """
            #include-std
            namespace test
              import std
              data A { cmp var b: B }
              data B { }
            """.trimIndent()
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val b = res.asm!!.findFirstDefinitionOrNull(SimpleName("A")) as StructuredType
        assertEquals(setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.READ_WRITE, PropertyCharacteristic.STORED), b.findOwnedPropertyOrNull(PropertyName("b"))!!.characteristics)
    }

    // --- with a grammar: std and the grammar's types are only known once the types domain is complete ---

    private val grammarStr = """
        namespace test
        grammar Test {
            skip leaf WS = "\s+" ;
            S = 'a' NAME B? ;
            B = 'b' NAME ;
            leaf NAME = "[a-z]+" ;
        }
    """.trimIndent()

    @Test
    fun language_types_definition_ref_on_primitive__error() {
        val pr = Agl.processorFromStringSimple(
            GrammarString(grammarStr), typeStr = TypesString(
                """
                namespace test.Test
                  import std
                  data X { ref n: String }
                """.trimIndent()
            )
        )
        val proc = pr.processor!!
        proc.typesDomain // builds the types (and transform) domain
        val errs = proc.allIssues.errors.map { it.message }
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("Property 'n' of 'X' is marked 'ref'"), errs[0])
    }

    @Test
    fun grammar_default_types__value_properties_not_cmp() {
        val pr = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val s = pr.processor!!.typesDomain.findFirstDefinitionOrNull(SimpleName("S")) as StructuredType
        val name = assertNotNull(s.findOwnedPropertyOrNull(PropertyName("name")))
        assertFalse(name.isComposite, name.characteristics.toString())
        assertFalse(name.isReference, name.characteristics.toString())
        val b = assertNotNull(s.findOwnedPropertyOrNull(PropertyName("b")))
        assertTrue(b.isComposite, b.characteristics.toString())
    }
}
