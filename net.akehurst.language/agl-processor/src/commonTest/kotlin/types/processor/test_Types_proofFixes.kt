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
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.PropertyCharacteristic as PC
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeParameterReference
import net.akehurst.language.types.asm.UnionTypeInstance
import net.akehurst.language.types.asm.UnionTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The types code fixes that follow from the proofs of the formal definition of the types and values (DP decisions, David 28 December 2026).
 */
class test_Types_proofFixes {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                // not named like a type of the tests: a given data type 'S' would be the type of rule 'S' (M6)
                sentence = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        fun domainOf(types: String): TypesDomain {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val res = Agl.registry.agl.types.processor!!.process(typesStr)
            val td = res.asm!!
            td.addNamespace(StdLibDefault)
            td.resolveImports()
            return td
        }

        /** the errors of [types] as the types definition of a language, each as 'code: message' */
        fun languageErrors(types: String): List<String> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val proc = pr.processor ?: return pr.issues.errors.map { "${it.code?.value}: ${it.message}" }
            proc.typesDomain
            return (pr.issues.errors + proc.allIssues.errors).map { "${it.code?.value}: ${it.message}" }
        }

        /** the warnings of [types] as the types definition of a language, each as 'code: message' */
        fun languageWarnings(types: String): List<String> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val proc = pr.processor ?: return emptyList()
            proc.typesDomain
            return (pr.issues.warnings + proc.allIssues.warnings).map { "${it.code?.value}: ${it.message}" }
        }

        fun codes(errors: List<String>) = errors.map { it.substringBefore(':') }

        fun TypesDomain.t(name: String, vararg args: TypeInstance, nullable: Boolean = false): TypeInstance =
            (findFirstDefinitionByPossiblyQualifiedNameOrNull(name.asPossiblyQualifiedName)
                ?: error("type $name not found")).type(args.map { it.asTypeArgument }, nullable)
    }

    // --- DP1a: the join is the normalised union, collections are not merged ---

    @Test
    fun DP1a_join_does_not_merge_collections() {
        val li = StdLibDefault.List.type(listOf(StdLibDefault.Integer.asTypeArgument))
        val ls = StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument))
        val j = UnionTypes.joinOf(StdLibDefault, listOf(li, ls))
        assertEquals(UnionTypes.unionOf(StdLibDefault, listOf(li, ls)), j)
        assertTrue(j is UnionTypeInstance && 2 == j.alternatives.size, "$j")
    }

    @Test
    fun DP1a_join_of_recursive_unions_ends() {
        val d = domainOf(
            """
            union P = List<P> | Integer
            union Q = List<Q> | String
            """
        )
        val j = UnionTypes.joinOf(StdLibDefault, listOf(d.t("P"), d.t("Q")))
        assertTrue(j.conformsTo(j))
        assertTrue(d.t("P").conformsTo(j) && d.t("Q").conformsTo(j), "$j")
    }

    // --- DP2a: a type parameter conforms to Any? only ---

    @Test
    fun DP2a_type_parameter_below_nullable_Any_only() {
        val d = domainOf("data Box<T> { val v: T }")
        val tp = TypeParameterReference(d.findFirstDefinitionByPossiblyQualifiedNameOrNull("Box".asPossiblyQualifiedName)!!, net.akehurst.language.base.api.SimpleName("T"))
        assertFalse(tp.conformsTo(StdLibDefault.AnyType), "T <: Any")
        assertTrue(tp.conformsTo(StdLibDefault.AnyType.nullable()), "T <: Any?")
        val u = UnionTypes.unionOf(StdLibDefault, listOf(tp, StdLibDefault.String))
        assertFalse(u.conformsTo(StdLibDefault.AnyType), "T | String <: Any")
        assertTrue(u.conformsTo(StdLibDefault.AnyType.nullable()), "T | String <: Any?")
    }

    @Test
    fun DP2a_type_parameter_redefining_Any__error() {
        val errs = languageErrors(
            """
            data Super { val p: Any }
            data Sub<T> : Super { val p: T }
            """
        )
        assertEquals(listOf("TYP-019"), codes(errs), errs.toString())
    }

    // --- DP9: normalise at the nullability of the union ---

    @Test
    fun DP9_T_or_Any_nullable_is_Any_nullable() {
        val d = domainOf("data Box<T> { val v: T }")
        val tp = TypeParameterReference(d.findFirstDefinitionByPossiblyQualifiedNameOrNull("Box".asPossiblyQualifiedName)!!, net.akehurst.language.base.api.SimpleName("T"))
        assertEquals(StdLibDefault.AnyType.nullable(), UnionTypes.unionOf(StdLibDefault, listOf(tp, StdLibDefault.AnyType.nullable())))
        val u = UnionTypes.unionOf(StdLibDefault, listOf(tp, StdLibDefault.AnyType))
        assertTrue(u is UnionTypeInstance && 2 == u.alternatives.size, "T | Any stays as it is: $u")
    }

    // --- DP3a: W11 no expansive supertypes ---

    @Test
    fun DP3a_expansive_supertype__error() {
        val errs = languageErrors(
            """
            data Box<T> { val v: T }
            data C<T> : Box<C<C<T>>> { }
            """
        )
        assertEquals(listOf("TYP-022"), codes(errs), errs.toString())
    }

    @Test
    fun DP3a_non_expansive_supertypes_ok() {
        val errs = languageErrors(
            """
            data Node<T> { val v: T? }
            data Tree<T> : Node<Tree<T>> { }
            """
        )
        assertEquals(emptyList(), errs)
    }

    // --- DP4a / DP8a: W6 against every inherited declaration, var, cmp/ref ---

    @Test
    fun DP4a_val_redefining_var__error() {
        val errs = languageErrors(
            """
            data E { var p: String }
            data S : E { val p: String }
            """
        )
        assertEquals(listOf("TYP-020"), codes(errs), errs.toString())
    }

    @Test
    fun DP4a_checked_against_hidden_inherited_declaration() {
        val errs = languageErrors(
            """
            data A { }
            data B : A { }
            data E { cmp var p: A }
            data S : E { cmp var p: A }
            data D : S { cmp var p: B }
            """
        )
        // D.p redefines S.p and the hidden E.p, both 'var': each needs the same type
        assertEquals(listOf("TYP-019", "TYP-019"), codes(errs), errs.toString())
    }

    @Test
    fun DP8a_cmp_redefining_ref__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { ref val p: Item }
            data B : A { cmp val p: Item }
            """
        )
        assertEquals(listOf("TYP-021"), codes(errs), errs.toString())
    }

    @Test
    fun DP4a_cmp_and_ref_inherited__error() {
        val errs = languageErrors(
            """
            data Item { }
            interface X { ref val p: Item }
            interface Y { cmp val p: Item }
            data Z : X, Y { }
            """
        )
        assertEquals(listOf("TYP-021"), codes(errs), errs.toString())
    }

    @Test
    fun DP4a_inherited_val_and_var_gives_var() {
        val d = domainOf(
            """
            interface X { val p: String }
            interface Y { var p: String }
            data Z : X, Y { }
            """
        )
        val p = d.t("Z").findAllResolvedPropertyOrNull(net.akehurst.language.types.api.PropertyName("p"))!!
        assertTrue(p.isReadWrite, "Z.p is var")
    }

    // --- DP6b: W12 redefined methods ---

    @Test
    fun DP6b_redefined_method_with_wider_result__error() {
        val errs = languageErrors(
            """
            interface A { fun f(x: Integer): String }
            data B : A { fun f(x: Integer): Any }
            """
        )
        assertEquals(listOf("TYP-024"), codes(errs), errs.toString())
    }

    @Test
    fun DP6b_redefined_method_with_wider_parameter_ok() {
        val errs = languageErrors(
            """
            interface A { fun f(x: Integer): Any }
            data B : A { fun f(x: Any): String }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP6b_method_from_two_supertypes_conflict__error() {
        val errs = languageErrors(
            """
            interface A { fun f(x: Integer): String }
            interface B { fun f(x: String): String }
            data C : A, B { }
            """
        )
        assertEquals(listOf("TYP-025"), codes(errs), errs.toString())
    }

    // --- DP15 C1: a method result counts for variance ---

    @Test
    fun DP15C1_method_result_makes_type_parameter_invariant() {
        val d = domainOf(
            """
            data Shape { }
            data Circle : Shape { }
            data Cell<T> { var v: T }
            data Holder<T> { fun cell(): Cell<T> }
            """
        )
        assertFalse(d.t("Holder", d.t("Circle")).conformsTo(d.t("Holder", d.t("Shape"))))
    }

    // --- DP17a: W13 std supertypes ---

    @Test
    fun DP17a_data_type_extending_List__error() {
        val errs = languageErrors(
            """
            data Tree<T> : List<Tree<T>> { }
            """
        )
        assertEquals(listOf("TYP-023"), codes(errs), errs.toString())
    }

    // --- DP15 C3 / DP13a: no ref on a Pair or a ListSeparated ---

    @Test
    fun DP15C3_ref_on_Pair__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { ref val p: Pair<String, Item> }
            """
        )
        // DP40a (David 29 Dec 2026): a Pair holding objects is an error whatever its mark (TYP-040 replaces TYP-027)
        assertEquals(listOf("TYP-040"), codes(errs), errs.toString())
    }

    @Test
    fun DP13a_ref_on_ListSeparated__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { ref val p: ListSeparated<Item, Item, Item> }
            """
        )
        assertTrue(codes(errs).contains("TYP-028"), errs.toString())
    }

    // --- DP19a: no $self in a parameter default ---

    @Test
    fun DP19a_self_in_constructor_default__error() {
        val errs = languageErrors(
            """
            data A {
              constructor(val n: String = ${'$'}self.m)
              val m: String
            }
            """
        )
        assertEquals(listOf("EXP-036"), codes(errs), errs.toString())
    }

    // --- DP32.5c, DP35a, DP36a: ref on value and singleton types; cmp on singletons; value types hold only values ---

    @Test
    fun DP32_5c_ref_on_supertype_of_value_type__no_error() {
        val errs = languageErrors(
            """
            interface I { }
            value V : I(val s: String)
            data A { ref val p: I }
            """
        )
        assertEquals(emptyList(), codes(errs), errs.toString())
    }

    @Test
    fun DP32_5c_ref_on_value_type__no_error() {
        val errs = languageErrors(
            """
            value V(val s: String)
            data A { ref val p: V }
            """
        )
        assertEquals(emptyList(), codes(errs), errs.toString())
    }

    @Test
    fun DP32_5c_cmp_on_value_type__error() {
        val errs = languageErrors(
            """
            value V(val s: String)
            data A { cmp val p: V }
            """
        )
        assertEquals(listOf("TYP-002"), codes(errs), errs.toString())
    }

    @Test
    fun DP32_5c_value_type_holding_data_object__error() {
        val errs = languageErrors(
            """
            data Person { }
            value Owner(val p: Person)
            """
        )
        assertEquals(listOf("TYP-037"), codes(errs), errs.toString())
    }

    @Test
    fun DP32_5c_value_type_holding_values__no_error() {
        val errs = languageErrors(
            """
            enum Colour { RED, GREEN }
            value Inner(val n: Integer)
            value K1(val part: List<String>)
            value K2(val c: Colour?)
            value K3(val i: Map<String, Inner>)
            value K4(val p: Pair<String, Integer>)
            value K5(val t: TupleType<a: Integer, b: Inner>)
            """
        )
        assertEquals(emptyList(), codes(errs), errs.toString())
    }

    @Test
    fun DP32_5c_value_type_holding_marked_tuple_field_or_Any__error() {
        val errs = languageErrors(
            """
            data Item { }
            value K1(val t: TupleType<ref a: Item>)
            value K2(val a: Any)
            value K3(val l: List<Item>)
            """
        )
        assertEquals(listOf("TYP-037", "TYP-037", "TYP-037"), codes(errs).filter { it == "TYP-037" }, errs.toString())
    }

    @Test
    fun DP36a_singleton_only_property_unmarked_or_ref__no_error() {
        val errs = languageErrors(
            """
            singleton Hide
            data A {
              val k: Hide
              ref val r: Hide
              val l: List<Hide>
            }
            """
        )
        assertEquals(emptyList(), codes(errs), errs.toString())
    }

    @Test
    fun DP36a_cmp_on_singleton_only_property__error() {
        val errs = languageErrors(
            """
            singleton Hide
            data A { cmp val k: Hide }
            """
        )
        assertEquals(listOf("TYP-036"), codes(errs), errs.toString())
    }

    @Test
    fun DP36a_cmp_on_union_with_singleton__no_error() {
        val errs = languageErrors(
            """
            singleton Hide
            data Show { }
            union Action = Hide | Show
            data A { cmp val a: Action }
            """
        )
        assertEquals(emptyList(), codes(errs), errs.toString())
    }

    @Test
    fun DP23a_default_creating_own_type__error() {
        val errs = languageErrors(
            """
            data A { constructor(cmp val x: A? = A() { }) }
            """
        )
        assertEquals(listOf("TYP-032"), codes(errs), errs.toString())
    }

    @Test
    fun DP23a_default_cycle_through_other_type__error_once() {
        val errs = languageErrors(
            """
            data A { constructor(cmp val b: B? = B() { }) }
            data B { constructor(cmp val a: A? = A() { }) }
            """
        )
        assertEquals(listOf("TYP-032"), codes(errs), errs.toString())
    }

    @Test
    fun DP23a_default_creating_other_type_ok() {
        val errs = languageErrors(
            """
            data A { constructor(cmp val b: B = B() { }) }
            data B { constructor(val n: Integer = 1) }
            """
        )
        assertEquals(emptyList(), errs)
    }

    // --- DP32.9: the cycle check is over parameters, not types ---

    @Test
    fun DP32_9_default_giving_the_argument_ok() {
        val errs = languageErrors(
            """
            data Node { constructor(val depth: Integer = 0, cmp val child: Node? = Node(child := ${'$'}nothing) { }) }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP32_9_default_through_method_default__error() {
        val errs = languageErrors(
            """
            data A {
              constructor(val n: Integer = 0)
              fun m(k: Integer = (A(n := 1) { }).m()): Integer
            }
            """
        )
        // A(n := 1) leaves out nothing, but m()'s call leaves out k: k -> k
        assertEquals(listOf("TYP-032"), codes(errs), errs.toString())
        assertTrue(errs[0].contains("A.m(k) -> A.m(k)"), errs[0])
    }

    @Test
    fun DP32_9_default_through_inherited_method_default__error() {
        val errs = languageErrors(
            """
            interface Base { fun m(k: Integer = 1): Integer }
            data A : Base {
              constructor(val n: Integer = (A(n := 2) { }).m())
              fun m(k: Integer): Integer
            }
            data B { constructor(val n: Integer = (B() { }).n) }
            """
        )
        // the call A(n := 2).m() leaves out k, whose default is Base.m's (no edge back to A(n)); B() leaves out n: n -> n
        assertEquals(listOf("TYP-032"), codes(errs), errs.toString())
        assertTrue(errs[0].contains("B(n) -> B(n)"), errs[0])
    }

    // --- DP40a: 'cmp' on a tuple-typed property; a Pair holding objects ---

    @Test
    fun DP40a_cmp_on_tuple_property__shorthand_ok() {
        val errs = languageErrors(
            """
            data Item { }
            data A {
              cmp val t: TupleType<a: Item, n: Integer>
              cmp val l: List<TupleType<a: Item, n: Integer>>
            }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP40a_cmp_shorthand_reaches_nested_tuples() {
        val errs = languageErrors(
            """
            data Item { }
            data A { cmp val t: TupleType<a: TupleType<b: Item>, n: Integer> }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP40a_cmp_on_property_and_nested_field__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { cmp val t: TupleType<a: TupleType<ref b: Item>, n: Integer> }
            """
        )
        assertEquals(listOf("TYP-041"), codes(errs), errs.toString())
    }

    @Test
    fun DP40a_cmp_shorthand_reaches_written_union() {
        val errs = languageErrors(
            """
            data Item { }
            data A { cmp val t: TupleType<ref b: Item> | Integer }
            """
        )
        assertEquals(listOf("TYP-041"), codes(errs), errs.toString())
    }

    @Test
    fun DP40a_cmp_shorthand_does_not_reach_into_named_union() {
        // the tuples of a named union are written in its own declaration and keep their own marks
        val errs = languageErrors(
            """
            data Item { }
            union U = TupleType<cmp b: Item> | Item
            data A { cmp val u: U }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP40a_named_union_tuple_field_unmarked__error() {
        // the shorthand does not reach a named union, so its tuple fields must be marked in the union declaration (W4)
        val errs = languageErrors(
            """
            data Item { }
            union U = TupleType<a: Item> | Item
            data A { cmp val u: U }
            """
        )
        assertEquals(listOf("TYP-005"), codes(errs), errs.toString())
    }

    @Test
    fun DP40a_ref_on_tuple_property__shorthand_gives_the_marked_type() {
        val typesStr = "namespace test.Test\n  import std\n  data Item { }\n  data A { ref val t: TupleType<a: Item, n: Integer> }"
        val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
        val td = pr.processor!!.typesDomain
        assertEquals(emptyList(), (pr.issues.errors + pr.processor!!.allIssues.errors).map { it.message })
        val p = td.findFirstDefinitionByPossiblyQualifiedNameOrNull("A".asPossiblyQualifiedName)!!.findOwnedPropertyOrNull(PropertyName("t"))!!
        assertFalse(p.isReference)
        val tt = p.typeInstance as net.akehurst.language.types.api.TupleTypeInstance
        assertEquals(setOf(PC.REFERENCE), tt.typeArguments.first { it.name.value == "a" }.characteristics)
        assertEquals(emptySet(), tt.typeArguments.first { it.name.value == "n" }.characteristics)
    }

    @Test
    fun DP40a_ref_on_property_and_field__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { ref val t: TupleType<ref a: Item, n: Integer> }
            """
        )
        assertEquals(listOf("TYP-041"), codes(errs), errs.toString())
    }

    @Test
    fun DP40a_ref_shorthand_on_mixed_field__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { ref val t: TupleType<a: Item | String> }
            """
        )
        assertEquals(listOf("TYP-004"), codes(errs), errs.toString())
    }

    @Test
    fun D5a_ref_field_on_primitive_or_mixed_union__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A {
              val t: TupleType<ref n: Integer>
              val u: TupleType<ref a: Item | String>
            }
            """
        )
        assertEquals(listOf("TYP-002", "TYP-004"), codes(errs), errs.toString())
    }

    @Test
    fun D5a_ref_field_in_plain_constructor_parameter__error() {
        val errs = languageErrors(
            """
            data A { constructor(val x: String, t: TupleType<ref n: Integer>) }
            """
        )
        assertEquals(listOf("TYP-002"), codes(errs), errs.toString())
    }

    @Test
    fun D6b_ref_field_in_map_key__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A {
              val m: Map<TupleType<ref a: Item>, Integer>
              ref val n: Map<TupleType<a: Item>, Integer>
              val s: Set<TupleType<ref a: Item>>
            }
            """
        )
        assertEquals(listOf("TYP-042", "TYP-042"), codes(errs), errs.toString())
    }

    @Test
    fun D7d_ref_field_in_idn_property__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { constructor(val idn t: TupleType<ref a: Item>) }
            """
        )
        assertEquals(listOf("TYP-043"), codes(errs), errs.toString())
    }

    @Test
    fun DP40a_cmp_on_property_and_field__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A { cmp val t: TupleType<cmp a: Item, n: Integer> }
            """
        )
        assertEquals(listOf("TYP-041"), codes(errs), errs.toString())
    }

    @Test
    fun DP40a_cmp_on_tuple_without_object_field__error() {
        val errs = languageErrors(
            """
            data A { cmp val t: TupleType<s: String, n: Integer> }
            """
        )
        assertEquals(listOf("TYP-002"), codes(errs), errs.toString())
    }

    @Test
    fun DP40a_pair_holding_object__error() {
        val errs = languageErrors(
            """
            data Item { }
            data A {
              cmp val p: Pair<String, Item>
              val q: List<Pair<Item, Integer>>
              val ok: Pair<String, Integer>
            }
            """
        )
        assertEquals(listOf("TYP-040", "TYP-040"), codes(errs), errs.toString())
    }

    // --- DP32.10a: method defaults ---

    @Test
    fun DP32_10a_redefinition_without_default_ok() {
        val errs = languageErrors(
            """
            interface Base { fun f(x: Integer = 0): Integer }
            data A : Base { fun f(x: Integer): Integer }
            data B : A { }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP32_10a_diamond_ok() {
        val errs = languageErrors(
            """
            interface Base { fun f(x: Integer = 0): Integer }
            interface L : Base { }
            interface R : Base { }
            data D : L, R { }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP32_10a_same_declaration_different_type_arguments__error() {
        val errs = languageErrors(
            """
            interface Gen<T> { fun f(x: Integer = 1): Integer }
            interface L : Gen<Integer> { }
            interface R : Gen<String> { }
            data D : L, R { }
            """
        )
        assertTrue(codes(errs).contains("TYP-039"), errs.toString())
    }

    @Test
    fun DP28U3_default_over_type_parameter_ok() {
        val errs = languageErrors(
            """
            data Box<T> { constructor(val v: T? = ${'$'}nothing) }
            data B<T> { constructor(cmp val x: Box<T> = Box<T>() { }) }
            """
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP22a_marks_of_recursive_union_through_tuple_field_end() {
        val d = domainOf(
            """
            union J = String | List<TupleType<x: J>>
            """
        )
        val j = d.t("J")
        assertFalse(net.akehurst.language.types.asm.TupleMarks.hasMarks(j))
        assertEquals(j, net.akehurst.language.types.asm.TupleMarks.erase(j))
        assertEquals(emptyList(), languageErrors("union J = String | List<TupleType<x: J>>"))
    }

    @Test
    fun DP12_plain_constructor_parameter_of_agl_implemented_type__warning() {
        val ws = languageWarnings(
            """
            data A { constructor(val name: String, extra: String) }
            """
        )
        assertEquals(listOf("TYP-034"), codes(ws).filter { it == "TYP-034" }, ws.toString())
        assertTrue(ws.first { it.startsWith("TYP-034") }.contains("'extra'"), ws.toString())
    }

    @Test
    fun DP12_marked_constructor_parameters__no_warning() {
        val ws = languageWarnings(
            """
            data A { constructor(val name: String, var extra: String) }
            """
        )
        assertEquals(emptyList(), codes(ws).filter { it == "TYP-034" }, ws.toString())
    }
}
