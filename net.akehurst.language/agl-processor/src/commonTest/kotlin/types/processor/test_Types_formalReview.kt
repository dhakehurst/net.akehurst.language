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
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeParameterReference
import net.akehurst.language.types.asm.UnionTypeInstance
import net.akehurst.language.types.asm.UnionTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The types code fixes agreed in the review of the formal definition of the types and values (David, 27/28 December 2026):
 * A2, A3, A4, A5 (W1, W3), A32, C4a, C6a (W8), C7e, and the type generator on choice cycles (F18).
 */
class test_Types_formalReview {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        /** the types definition [types] (in namespace test.Test, importing std) on its own */
        fun domainOf(types: String): Pair<TypesDomain, net.akehurst.language.issues.api.IssueCollection<net.akehurst.language.issues.api.LanguageIssue>> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val res = Agl.registry.agl.types.processor!!.process(typesStr)
            val td = res.asm!!
            td.addNamespace(StdLibDefault)
            td.resolveImports()
            return Pair(td, res.allIssues)
        }

        /** the issues of [types] as the types definition of a language */
        fun languageErrors(types: String): List<String> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val proc = pr.processor ?: return pr.issues.errors.map { it.message }
            proc.typesDomain
            return (pr.issues.errors + proc.allIssues.errors).map { "${it.code?.value}: ${it.message}" }
        }

        fun TypesDomain.t(name: String, vararg args: TypeInstance, nullable: Boolean = false): TypeInstance =
            (findFirstDefinitionByPossiblyQualifiedNameOrNull(name.asPossiblyQualifiedName)
                ?: error("type $name not found")).type(args.map { it.asTypeArgument }, nullable)

        fun TypesDomain.typeOf(expression: String, selfType: TypeInstance): Pair<TypeInstance, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val t = ExpressionTypeResolver(this, this.findNamespaceOrNull(QualifiedName("test.Test"))!!, issues, true).typeOfExpressionStr(expression, selfType.resolvedDefinition)
            return Pair(t, issues)
        }
    }

    // --- A2: assumptions of a failed comparison are dropped ---

    @Test
    fun A2_failed_alternative_leaves_no_assumption() {
        val (td, _) = domainOf(
            """
            data A { }
            data B : A { }
            data Square { }
            """
        )
        val a = td.t("A")
        val b = td.t("B")
        val sq = td.t("Square")
        // Pair<A, Square> conforms to neither Pair<B, B> nor Pair<B, Square> (A is not below B)
        val lhs = StdLibDefault.Pair.type(listOf(a.asTypeArgument, sq.asTypeArgument))
        val u = UnionTypeInstance(
            td.findNamespaceOrNull(QualifiedName("test.Test"))!!,
            listOf(StdLibDefault.Pair.type(listOf(b.asTypeArgument, b.asTypeArgument)), StdLibDefault.Pair.type(listOf(b.asTypeArgument, sq.asTypeArgument))),
            false
        )
        assertFalse(lhs.conformsTo(u), "$lhs <: $u")
    }

    // --- A3: type parameters of a written types definition ---

    @Test
    fun A3_type_parameter_written_in_types_dsl_is_a_type_parameter_reference() {
        val (td, issues) = domainOf("data Box<T> { var v: T }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val p = td.t("Box", StdLibDefault.String).resolvedDefinition.findOwnedPropertyOrNull(PropertyName("v"))!!
        assertTrue(p.typeInstance is TypeParameterReference, "${p.typeInstance::class.simpleName}")
    }

    @Test
    fun A3_property_of_generic_instance_is_substituted() {
        val (td, _) = domainOf(
            """
            data Circle { val radius: Integer }
            data Box<T> { var v: T  val l: List<T> }
            data Test { cmp val bc: Box<Circle> }
            """
        )
        val bc = td.t("Box", td.t("Circle"))
        assertEquals(td.t("Circle"), bc.findAllResolvedPropertyOrNull(PropertyName("v"))!!.typeInstance)
        assertEquals(StdLibDefault.List.type(listOf(td.t("Circle").asTypeArgument)), bc.findAllResolvedPropertyOrNull(PropertyName("l"))!!.typeInstance)
        val (t, issues) = td.typeOf("bc.v.radius", td.t("Test"))
        assertEquals(StdLibDefault.Integer, t, issues.toString())
    }

    @Test
    fun A3_var_makes_written_type_parameter_invariant() {
        val (td, _) = domainOf(
            """
            data A { }
            data Circle : A { }
            data Box<T> { var v: T }
            """
        )
        assertFalse(td.t("Box", td.t("Circle")).conformsTo(td.t("Box", td.t("A"))), "Box<Circle> <: Box<A>")
        assertTrue(td.t("Box", td.t("Circle")).conformsTo(td.t("Box", td.t("Circle"))))
    }

    @Test
    fun A3_redefinition_through_generic_supertype_is_checked() {
        val errs = languageErrors(
            """
            data X<T> { val p: T }
            data Y : X<String> { val p: Integer }
            """
        )
        assertTrue(errs.any { it.contains("Property 'p' of 'Y' redefines property 'p'") }, errs.joinToString("\n"))
    }

    // --- A4: nested variance ---

    @Test
    fun A4_val_using_parameter_in_invariant_position_makes_it_invariant() {
        val (td, _) = domainOf(
            """
            data A { }
            data Circle : A { }
            data Cell<T> { var content: T }
            data Holder<T> { cmp val cell: Cell<T> }
            data Lister<T> { val items: List<T> }
            """
        )
        assertFalse(td.t("Holder", td.t("Circle")).conformsTo(td.t("Holder", td.t("A"))), "Holder<Circle> <: Holder<A>")
        // a List is a value, so its parameter is covariant, and so is Lister's
        assertTrue(td.t("Lister", td.t("Circle")).conformsTo(td.t("Lister", td.t("A"))), "Lister<Circle> <: Lister<A>")
    }

    @Test
    fun A4_recursive_types_least_solution() {
        val (td, _) = domainOf(
            """
            data A { }
            data Circle : A { }
            data Node<T> { val value: T  cmp val next: Node<T>? }
            """
        )
        assertTrue(td.t("Node", td.t("Circle")).conformsTo(td.t("Node", td.t("A"))), "Node<Circle> <: Node<A>")
    }

    // --- A5: W1 supertype cycle, W3 unguarded union cycle ---

    @Test
    fun A5_W1_supertype_cycle_is_an_error_not_a_stack_overflow() {
        val (td, issues) = domainOf(
            """
            data A : B { val a: String }
            data B : A { val b: String }
            """
        )
        assertTrue(issues.errors.any { it.code == TypesIssues.TYP_016_SUPERTYPE_CYCLE.code }, issues.toString())
        // reading the properties does not overflow the stack
        td.t("A").allResolvedProperty
        assertFalse(td.t("A").conformsTo(StdLibDefault.String))
    }

    @Test
    fun A5_W3_unguarded_union_cycle_is_an_error() {
        val (_, issues) = domainOf("union U = U | String")
        assertTrue(issues.errors.any { it.code == TypesIssues.TYP_017_UNGUARDED_UNION_CYCLE.code }, issues.toString())
        val (_, issues2) = domainOf("union U = V | Integer\nunion V = U | String")
        assertEquals(2, issues2.errors.count { it.code == TypesIssues.TYP_017_UNGUARDED_UNION_CYCLE.code }, issues2.toString())
    }

    @Test
    fun A5_W3_guarded_union_recursion_is_allowed() {
        val (td, issues) = domainOf("union Json = String | List<Json>")
        assertTrue(issues.errors.none { it.code == TypesIssues.TYP_017_UNGUARDED_UNION_CYCLE.code }, issues.toString())
        val json = td.t("Json")
        assertTrue(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)).conformsTo(json))
        assertTrue(StdLibDefault.List.type(listOf(json.asTypeArgument)).conformsTo(json))
        assertFalse(StdLibDefault.Integer.conformsTo(json))
    }

    // --- A32: all supertype paths; a type parameter conforms to a union containing it ---

    @Test
    fun A32_second_path_to_generic_supertype_is_tried() {
        val (td, _) = domainOf(
            """
            data A { }
            data B { }
            interface G<T> { val g: T }
            interface P : G<A> { }
            interface Q : G<B> { }
            data D : P, Q { val g: A }
            """
        )
        assertTrue(td.t("D").conformsTo(td.t("G", td.t("A"))), "D <: G<A>")
        assertTrue(td.t("D").conformsTo(td.t("G", td.t("B"))), "D <: G<B>")
    }

    @Test
    fun A32_type_parameter_conforms_to_union_containing_it() {
        val (td, _) = domainOf("data Box<T> { val v: T }")
        val box = td.findFirstDefinitionByPossiblyQualifiedNameOrNull(SimpleName("Box"))!!
        val tp = TypeParameterReference(box, SimpleName("T"))
        val u = UnionTypeInstance(box.namespace, listOf(tp, StdLibDefault.String), false)
        assertTrue(tp.conformsTo(u), "T <: T | String")
        assertFalse(tp.conformsTo(StdLibDefault.String), "T <: String")
    }

    // --- C4a: n-ary, order-free join ---

    @Test
    fun C4a_join_does_not_depend_on_the_order() {
        val ns = StdLibDefault
        val li = StdLibDefault.List.type(listOf(StdLibDefault.Integer.asTypeArgument))
        val ls = StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument))
        val s = StdLibDefault.String
        val expected = UnionTypes.unionOf(ns, listOf(StdLibDefault.List.type(listOf(UnionTypes.unionOf(ns, listOf(StdLibDefault.Integer, s)).asTypeArgument)), s))
        val orders = listOf(listOf(li, ls, s), listOf(li, s, ls), listOf(s, li, ls), listOf(s, ls, li), listOf(ls, s, li), listOf(ls, li, s))
        orders.forEach { o -> assertEquals(expected, UnionTypes.joinOf(ns, o), "join of $o") }
    }

    @Test
    fun C4a_join_of_nothing_is_bottom() {
        assertEquals(StdLibDefault.BottomType, UnionTypes.joinOf(StdLibDefault, emptyList()))
    }

    // --- C6a: W8, the same property from several supertypes ---

    @Test
    fun C6a_W8_lowest_inherited_type_is_taken_in_either_order() {
        val (td, _) = domainOf(
            """
            data A { }
            data B : A { }
            interface PB { val p: A }
            interface PC { val p: B }
            data D1 : PB, PC { }
            data D2 : PC, PB { }
            """
        )
        assertEquals(td.t("B"), td.t("D1").findAllResolvedPropertyOrNull(PropertyName("p"))!!.typeInstance)
        assertEquals(td.t("B"), td.t("D2").findAllResolvedPropertyOrNull(PropertyName("p"))!!.typeInstance)
        val errs = languageErrors(
            """
            data A { }
            data B : A { }
            interface PB { val p: A }
            interface PC { val p: B }
            data D1 : PB, PC { }
            """
        )
        assertTrue(errs.none { it.startsWith(TypesIssues.TYP_018_INHERITED_PROPERTY_CONFLICT.code.value) }, errs.joinToString("\n"))
    }

    @Test
    fun C6a_W8_conflict_is_an_error() {
        val errs = languageErrors(
            """
            interface X { var p: String }
            interface Y { var p: Integer }
            data Z : X, Y { }
            """
        )
        assertTrue(errs.any { it.startsWith(TypesIssues.TYP_018_INHERITED_PROPERTY_CONFLICT.code.value) && it.contains("Property 'p' of 'Z'") }, errs.joinToString("\n"))
    }

    @Test
    fun C6a_W8_var_needs_the_same_type() {
        val errs = languageErrors(
            """
            data A { }
            data B : A { }
            interface PB { var p: A }
            interface PC { val p: B }
            data D : PB, PC { }
            """
        )
        assertTrue(errs.any { it.startsWith(TypesIssues.TYP_018_INHERITED_PROPERTY_CONFLICT.code.value) }, errs.joinToString("\n"))
    }

    @Test
    fun C6a_W8_redefined_in_the_subtype_is_no_conflict() {
        val errs = languageErrors(
            """
            interface X { val p: String }
            interface Y { val p: Integer }
            data Z : X, Y { val p: String }
            """
        )
        assertTrue(errs.none { it.startsWith(TypesIssues.TYP_018_INHERITED_PROPERTY_CONFLICT.code.value) }, errs.joinToString("\n"))
    }

    // --- C7e: Bottom, Nothing = Bottom?, empty collections ---

    @Test
    fun C7e_bottom_below_every_type() {
        val bottom = StdLibDefault.BottomType
        assertTrue(bottom.conformsTo(StdLibDefault.String))
        assertTrue(bottom.conformsTo(StdLibDefault.String.nullable()))
        assertTrue(bottom.conformsTo(StdLibDefault.NothingType))
        assertFalse(StdLibDefault.String.conformsTo(bottom))
        // Nothing (= Bottom?) only below nullable types
        assertTrue(StdLibDefault.NothingType.conformsTo(StdLibDefault.String.nullable()))
        assertFalse(StdLibDefault.NothingType.conformsTo(StdLibDefault.String))
        assertFalse(StdLibDefault.NothingType.conformsTo(bottom))
        assertTrue(StdLibDefault.NothingType.conformsTo(bottom.nullable()))
        assertTrue(bottom.nullable().conformsTo(StdLibDefault.NothingType))
    }

    @Test
    fun C7e_bottom_is_identity_of_the_join() {
        assertEquals(StdLibDefault.String, UnionTypes.joinOf(StdLibDefault, listOf(StdLibDefault.BottomType, StdLibDefault.String)))
        assertEquals(StdLibDefault.String.nullable(), UnionTypes.joinOf(StdLibDefault, listOf(StdLibDefault.NothingType, StdLibDefault.String)))
    }

    @Test
    fun C7e_empty_collection_literal_conforms_to_every_collection_type() {
        val (td, _) = domainOf("data Test { val n: Integer }")
        val (t, issues) = td.typeOf("List()", td.t("Test"))
        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.BottomType.asTypeArgument)), t, issues.toString())
        val (_, issues2) = td.typeOf("{ x: List<Integer> := List() in x }", td.t("Test"))
        assertTrue(issues2.errors.isEmpty(), issues2.toString())
        val (m, _) = td.typeOf("Map()", td.t("Test"))
        assertEquals(StdLibDefault.Map.type(listOf(StdLibDefault.BottomType.asTypeArgument, StdLibDefault.BottomType.asTypeArgument)), m)
    }

    // --- C8b: declared tuple field types ---

    @Test
    fun C8b_declared_tuple_field_type() {
        val (td, _) = domainOf("data Test { val n: Integer }")
        val (t, issues) = td.typeOf("tuple { x: Integer? := n }", td.t("Test"))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(StdLibDefault.Integer.nullable(), (t as net.akehurst.language.types.api.TupleTypeInstance).typeArguments.first { it.name.value == "x" }.type)
        val (_, issues2) = td.typeOf("tuple { x: String := n }", td.t("Test"))
        assertTrue(issues2.errors.any { it.message.startsWith("Tuple field 'x' is declared 'String'") }, issues2.toString())
    }

    @Test
    fun C8b_declared_tuple_field_type_round_trips() {
        val expr = Agl.registry.agl.expressions.processor!!.process("tuple { x: Integer? := n }").asm!!
        assertEquals("tuple {\n  x: Integer? := n\n}", expr.asString().trim())
    }

    // --- F18: the type generator on choice cycles ---

    private fun generatedTypes(grammar: String): String {
        val pr = Agl.processorFromStringSimple(GrammarString(grammar))
        val proc = assertNotNull(pr.processor, pr.issues.toString())
        return proc.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!.asString()
    }

    @Test
    fun F18_self_choice_drops_the_self_reference() {
        val ts = generatedTypes(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                A = A | 'a' ;
            }
            """.trimIndent()
        )
        assertFalse(ts.contains("union A"), ts)
    }

    @Test
    fun F18_choice_cycle_of_literals_is_string() {
        val g = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                A = B | 'a' ;
                B = C | 'b' ;
                C = A | 'c' ;
            }
        """.trimIndent()
        val ts = generatedTypes(g)
        assertFalse(ts.contains("union"), ts)
        val proc = Agl.processorFromStringSimple(GrammarString(g)).processor!!
        val r = proc.process("b")
        assertEquals("b", r.asm?.root?.firstOrNull()?.let { (it as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: it.toString() }, r.allIssues.toString())
    }

    @Test
    fun F18_choice_cycle_of_data_types() {
        val ts = generatedTypes(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                A = B | C ;
                B = A | C ;
                C = 'c' NAME ;
                leaf NAME = "[a-z]+" ;
            }
            """.trimIndent()
        )
        // no supertype cycle between A and B
        assertFalse(Regex("data A\\s*:\\s*[^{]*\\bB\\b").containsMatchIn(ts) && Regex("data B\\s*:\\s*[^{]*\\bA\\b").containsMatchIn(ts), ts)
    }
}
