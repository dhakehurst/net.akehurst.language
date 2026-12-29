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
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.asm.FunctionDefinitionFloatingDefault
import net.akehurst.language.expressions.asm.FunctionParameterDefault
import net.akehurst.language.expressions.asm.typeReferenceFromStringOrNull
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import net.akehurst.language.types.api.PropertyCharacteristic as PC
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The expression typing fixes that follow from the proofs of the formal definition (DP decisions, David 28 December 2026):
 * DP1a (index, operators and calls on union receivers), DP15 B3 (arguments against every alternative), DP16a (ref reads before resolution),
 * DP19a (no \$self in file-level functions).
 */
class test_Expressions_proofFixes {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("Item") {
                propertyPrimitiveType("flag", "Boolean", false)
            }
            data("A") {
                propertyListTypeOf("li", "Integer", false)
                propertyListTypeOf("ls", "String", false)
                propertyPrimitiveType("i", "Integer", false)
                propertyPrimitiveType("r", "Real", false)
                propertyPrimitiveType("name", "String", false)
                propertyOf(setOf(REF, VAR, STR), "target", "Item")
                propertyOf(setOf(REF, VAR, STR), "items", "List") { typeArgument("Item") }
            }
        }
    }
    private val ns = tm.findNamespaceOrNull(QualifiedName("test"))!!
    private val dt = tm.findFirstDefinitionOrNull(SimpleName("A"))!!

    private fun type(expression: String, refReadsBeforeResolution: Boolean = false): Pair<TypeInstance, List<String>> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val t = ExpressionTypeResolver(tm, ns, issues, strict = true, refReadsBeforeResolution = refReadsBeforeResolution).typeOfExpressionStr(expression, dt)
        return Pair(t, issues.errors.map { "${it.code?.value}: ${it.message}" })
    }

    private fun t(name: String, vararg args: TypeInstance) = tm.findFirstDefinitionOrNull(SimpleName(name))!!.type(args.map { it.asTypeArgument })
    private fun list(e: TypeInstance) = StdLibDefault.List.type(listOf(e.asTypeArgument))
    private fun set(e: TypeInstance) = StdLibDefault.Set.type(listOf(e.asTypeArgument))
    private fun union(vararg ts: TypeInstance) = UnionTypes.unionOf(ns, ts.toList())

    // --- DP1a: union receivers ---

    @Test
    fun DP1a_index_on_union_receiver() {
        val (t, errs) = type("(when { true -> li else -> ls })[0]")
        assertEquals(union(StdLibDefault.Integer, StdLibDefault.String), t)
        assertTrue(errs.isEmpty(), errs.toString())
    }

    @Test
    fun DP1a_method_call_on_union_receiver() {
        val (t, errs) = type("(when { true -> li else -> ls }).toSet()")
        assertTrue(errs.isEmpty(), errs.toString())
        assertEquals(union(set(StdLibDefault.Integer), set(StdLibDefault.String)), t)
    }

    @Test
    fun DP1a_operator_on_union_operand() {
        val (t, errs) = type("(when { true -> i else -> r }) + 1")
        assertTrue(errs.isEmpty(), errs.toString())
        assertEquals(union(StdLibDefault.Integer, StdLibDefault.Real), t)
    }

    @Test
    fun DP1a_operator_not_defined_for_one_alternative__error() {
        val (_, errs) = type("(when { true -> i else -> name }) * 2")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-022"), errs[0])
    }

    @Test
    fun DP1a_lambda_on_union_receiver() {
        val (t, errs) = type("(when { true -> li else -> ls }).filter({ e -> e == e })")
        assertTrue(errs.isEmpty(), errs.toString())
        assertEquals(union(list(StdLibDefault.Integer), list(StdLibDefault.String)), t)
    }

    @Test
    fun DP1a_lambda_on_union_receiver_gets_join_of_element_types() {
        // 'e' is 'Integer | String', and '<' is not defined for 'String' and 'Integer'
        val (_, errs) = type("(when { true -> li else -> ls }).filter({ e -> e < 3 })")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-022"), errs[0])
    }

    // --- DP15 B3: arguments are checked against every alternative ---

    @Test
    fun DP15B3_argument_checked_against_every_alternative() {
        val (_, errs) = type("(when { true -> li else -> ls }).contains(1)")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-026"), errs[0])
    }

    // --- DP7a, DP21: 'resolved' ---

    @Test
    fun DP7a_resolved_on_references_gives_targets() {
        val (t, errs) = type("&items.resolved()")
        assertTrue(errs.isEmpty(), errs.toString())
        assertEquals(list(t("Item")), t)
    }

    @Test
    fun DP7a_resolved_on_other_elements__error() {
        val (_, errs) = type("li.resolved()")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-009"), errs[0])
    }

    // --- DP16a: ref reads before resolution are nullable at each referred position ---

    @Test
    fun DP16a_ref_read_before_resolution_is_nullable() {
        val (t, errs) = type("target", refReadsBeforeResolution = true)
        assertTrue(errs.isEmpty(), errs.toString())
        assertEquals(t("Item").nullable(), t)
    }

    @Test
    fun DP16a_ref_list_read_before_resolution_has_nullable_elements() {
        val (t, errs) = type("items", refReadsBeforeResolution = true)
        assertTrue(errs.isEmpty(), errs.toString())
        assertEquals(list(t("Item").nullable()), t)
    }

    @Test
    fun DP16a_ref_read_after_resolution_keeps_declared_type() {
        val (t, _) = type("target")
        assertEquals(t("Item"), t)
    }

    @Test
    fun DP16a_boolean_through_ref_as_condition__error() {
        val (_, errs) = type("target.flag ? 1 : 2", refReadsBeforeResolution = true)
        assertTrue(errs.isNotEmpty(), "a Boolean? condition is an ERROR")
    }

    // --- DP19a: no $self in a file-level function ---

    private fun parse(e: String): Expression = Agl.registry.agl.expressions.processor!!.process(e).asm!!

    private fun checkFunction(params: List<Triple<String, String, String?>>, body: String, returnType: String? = null): List<String> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val fn = FunctionDefinitionFloatingDefault(
            SimpleName("f"),
            params.map { (n, t, d) -> FunctionParameterDefault(n, typeReferenceFromStringOrNull(t)!!, d?.let { parse(it) }) },
            returnType?.let { typeReferenceFromStringOrNull(it) },
            parse(body)
        )
        ExpressionTypeResolver(tm, ns, issues, strict = true, typeLookup = { n -> tm.findFirstDefinitionByPossiblyQualifiedNameOrNull(n) }).checkFunctionDefinition(fn)
        return issues.errors.map { "${it.code?.value}: ${it.message}" }
    }

    @Test
    fun DP19a_self_in_function_body__error() {
        val errs = checkFunction(listOf(Triple("x", "Integer", null)), "\$self.i + x")
        assertEquals(listOf("EXP-036"), errs.map { it.substringBefore(':') }, errs.toString())
    }

    @Test
    fun DP19a_bare_property_name_in_function_body__error() {
        val errs = checkFunction(listOf(Triple("x", "Integer", null)), "i + x")
        assertEquals(listOf("EXP-036"), errs.map { it.substringBefore(':') }, errs.toString())
    }

    @Test
    fun DP19a_parameters_only_ok() {
        val errs = checkFunction(listOf(Triple("a", "A", null), Triple("x", "Integer", null)), "a.i + x", "Integer")
        assertEquals(emptyList(), errs)
    }

    @Test
    fun DP19a_self_in_parameter_default__error() {
        val errs = checkFunction(listOf(Triple("x", "Integer", "\$self.i")), "x")
        assertEquals(listOf("EXP-036"), errs.map { it.substringBefore(':') }, errs.toString())
    }

    // --- DP28 T4: names for a 'ref' property of a union with collection alternatives ---
    private var unionRefCount = 0
    private fun unionRefErrors(propType: TypeInstance, expression: String): List<String> {
        val b = ns.createOwnedDataTypeNamed(SimpleName("U${++unionRefCount}"))
        b.appendPropertyStored(net.akehurst.language.types.api.PropertyName("p"), propType, setOf(PC.REFERENCE, PC.READ_WRITE, PC.STORED), null, null)
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        ExpressionTypeResolver(tm, ns, issues, strict = true).typeOfExpressionStr(expression.replace("U()", "${b.name.value}()"), dt)
        return issues.errors.map { it.message }
    }

    @Test
    fun DP28T4_names_for_two_list_alternatives__error() {
        val e = unionRefErrors(union(list(t("Item")), list(t("A"))), "U() { &p := List('x', 'y') }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("fits more than one of its collection alternatives"), e[0])
    }

    @Test
    fun DP28T4_list_of_names_for_object_or_list__error() {
        val e = unionRefErrors(union(t("Item"), list(t("Item"))), "U() { &p := List('x', 'y') }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("one qualified name or a name for each element"), e[0])
    }

    @Test
    fun DP28T4_one_name_for_object_or_list__ok() =
        assertEquals(emptyList(), unionRefErrors(union(t("Item"), list(t("Item"))), "U() { &p := 'x' }"))

    @Test
    fun DP28T4_names_for_list_or_set__ok() =
        assertEquals(emptyList(), unionRefErrors(union(list(t("Item")), set(t("A"))), "U() { &p := List('x', 'y') }"))

    @Test
    fun DP18a_references_for_object_or_list__ok() {
        assertEquals(emptyList(), unionRefErrors(union(t("Item"), list(t("Item"))), "U() { &p := List(&{ 'x' : Item }, &{ 'y' : Item }) }"))
        assertEquals(emptyList(), unionRefErrors(union(t("Item"), list(t("Item"))), "U() { &p := &{ 'x' : Item } }"))
    }

    @Test
    fun DP18a_object_alternatives_in_one_reference__ok() =
        assertEquals(emptyList(), unionRefErrors(union(t("Item"), t("A")), "U() { &p := &{ 'x' : A } }"))

    // --- DP33a (David 29 Dec 2026): tuple values keep their marks; t.a follows the reference, t.&a is the reference ---
    private fun field(name: String, type: TypeInstance, ref: Boolean = false) =
        net.akehurst.language.types.asm.TypeArgumentNamedSimple(net.akehurst.language.types.api.PropertyName(name), type, if (ref) setOf(PC.REFERENCE) else emptySet())

    private fun tuple(vararg fields: net.akehurst.language.types.api.TypeArgumentNamed) = StdLibDefault.TupleType.typeTuple(fields.toList())

    /** the marked tuple type '(ref a: Item, n: Integer)' */
    private fun markedTuple() = tuple(field("a", t("Item"), true), field("n", StdLibDefault.Integer))

    /** a new data type 'M<n>' with property 't' of type [propType]; [expression] is typed with self 'M<n>' if [onM], else 'A'; 'M()' in it is the new type */
    private fun tupleProperty(propType: TypeInstance, expression: String, refReadsBeforeResolution: Boolean = false, onM: Boolean = false): Pair<TypeInstance, List<String>> {
        val b = ns.createOwnedDataTypeNamed(SimpleName("M${++unionRefCount}"))
        b.appendPropertyStored(net.akehurst.language.types.api.PropertyName("t"), propType, setOf(PC.READ_WRITE, PC.STORED), null, null)
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val r = ExpressionTypeResolver(tm, ns, issues, strict = true, refReadsBeforeResolution = refReadsBeforeResolution)
            .typeOfExpressionStr(expression.replace("M()", "${b.name.value}()"), if (onM) b else dt)
        return Pair(r, issues.errors.map { "${it.code?.value}: ${it.message}" })
    }

    @Test
    fun DP33a_read_keeps_marks() {
        val (r, errs) = tupleProperty(markedTuple(), "t", onM = true)
        assertEquals(emptyList(), errs)
        assertTrue(r is net.akehurst.language.types.api.TupleTypeInstance, "$r")
        assertEquals(setOf(PC.REFERENCE), r.typeArguments.first { it.name.value == "a" }.characteristics, r.signature(null, 0))
        assertEquals(t("Item"), r.typeArguments.first { it.name.value == "a" }.type)
    }

    @Test
    fun DP33a_marked_field_reads_the_referred_object() {
        val (r, errs) = tupleProperty(markedTuple(), "t.a", onM = true)
        assertEquals(emptyList(), errs)
        assertEquals(t("Item"), r)
    }

    @Test
    fun DP28U1_marked_field_read_before_resolution_is_nullable() {
        val (r, errs) = tupleProperty(markedTuple(), "t.a", refReadsBeforeResolution = true, onM = true)
        assertEquals(emptyList(), errs)
        assertEquals(t("Item").nullable(), r)
    }

    @Test
    fun DP33a_amp_on_marked_field_is_the_reference() {
        val (r, errs) = tupleProperty(markedTuple(), "t.&a", onM = true)
        assertEquals(emptyList(), errs)
        assertEquals(StdLibDefault.Reference, r.resolvedDefinitionOrNull, r.signature(null, 0))
        assertEquals(t("Item"), r.typeArguments.first().type)
    }

    @Test
    fun DP33a_amp_on_unmarked_field__error() {
        val (_, errs) = tupleProperty(markedTuple(), "t.&n", onM = true)
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-005"), errs[0])
    }

    @Test
    fun DP33a_name_at_marked_field__ok() =
        assertEquals(emptyList(), tupleProperty(markedTuple(), "M() { t := tuple { &a := 'x' n := 1 } }").second)

    @Test
    fun DP33a_object_at_marked_field__ok() =
        assertEquals(emptyList(), tupleProperty(markedTuple(), "M() { t := tuple { a := target n := 1 } }").second)

    @Test
    fun DP33a_plain_name_at_marked_field__error() {
        val (_, errs) = tupleProperty(markedTuple(), "M() { t := tuple { a := 'x' n := 1 } }")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-039"), errs[0])
    }

    @Test
    fun DP33a_amp_with_object_at_marked_field__error() {
        val (_, errs) = tupleProperty(markedTuple(), "M() { t := tuple { &a := target n := 1 } }")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-039") && errs[0].contains("use 'a := ...'"), errs[0])
    }

    @Test
    fun DP33a_amp_at_unmarked_field__error() {
        val (_, errs) = tupleProperty(markedTuple(), "M() { t := tuple { a := target &n := 'x' } }")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-039") && errs[0].contains("not marked 'ref'"), errs[0])
    }

    @Test
    fun D8a_unmarked_tuple_where_marked_expected__error() {
        val (_, errs) = tupleProperty(markedTuple(), "{ x := tuple { a := target n := 1 } in M() { t := x } }")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-038"), errs[0])
    }

    @Test
    fun DP33a_union_with_one_accepting_alternative__ok() {
        val u = union(markedTuple(), tuple(field("a", t("Item")), field("n", StdLibDefault.Integer)))
        // only the marked alternative takes a name at 'a'
        assertEquals(emptyList(), tupleProperty(u, "M() { t := tuple { &a := 'x' n := 1 } }").second)
    }

    @Test
    fun DP33a_union_with_two_accepting_alternatives__error() {
        val u = union(markedTuple(), tuple(field("a", t("Item")), field("n", StdLibDefault.Integer)))
        // an object fits the marked and the unmarked field
        val (_, errs) = tupleProperty(u, "M() { t := tuple { a := target n := 1 } }")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-040"), errs[0])
    }

    // --- DP43a (David 29 Dec 2026): tuple types are written as in the types DSL ---
    @Test
    fun DP43a_declared_marked_variable__ok() =
        assertEquals(emptyList(), tupleProperty(markedTuple(), "{ x: TupleType<ref a: Item, n: Integer> := tuple { a := target n := 1 } in M() { t := x } }").second)

    @Test
    fun DP43a_declared_marked_variable_takes_a_name__ok() =
        assertEquals(emptyList(), tupleProperty(markedTuple(), "{ x: TupleType<ref a: Item, n: Integer> := tuple { &a := 'x' n := 1 } in M() { t := x } }").second)

    @Test
    fun DP43a_cast_to_written_tuple_type() {
        val (r, errs) = tupleProperty(markedTuple(), "t as TupleType<ref a: Item, n: Integer>", onM = true)
        assertEquals(emptyList(), errs)
        assertEquals(markedTuple(), r)
    }

    @Test
    fun DP43a_ref_field_of_primitive_type__error() {
        val (_, errs) = tupleProperty(markedTuple(), "t as TupleType<ref a: String, n: Integer>", onM = true)
        assertTrue(errs.any { it.startsWith("EXP-042") }, errs.toString())
    }

    @Test
    fun DP43a_named_type_argument_on_other_type__error() {
        val result = net.akehurst.language.agl.Agl.registry.agl.expressions.processor!!.process("x as List<a: Item>")
        assertTrue(result.allIssues.errors.any { it.code?.value == "EXP-041" }, result.allIssues.toString())
    }

    @Test
    fun DP43a_tuple_type_asString_round_trip() {
        val result = net.akehurst.language.agl.Agl.registry.agl.expressions.processor!!.process("x as TupleType<ref a: Item, n: Integer?>?")
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertEquals("x as TupleType<ref a: Item, n: Integer?>?", result.asm!!.asString())
    }

    // --- DP41a (David 29 Dec 2026): a name never resolves to a singleton ---
    @Test
    fun DP41a_name_at_singleton_ref_property__error() {
        val s = ns.findOwnedSingletonTypeOrCreate(SimpleName("S${++unionRefCount}"))
        val e = unionRefErrors(s.type(), "U() { &p := 'x' }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("assign the singleton itself"), e[0])
    }

    @Test
    fun DP41a_name_at_singleton_tuple_field__error() {
        val s = ns.findOwnedSingletonTypeOrCreate(SimpleName("S${++unionRefCount}"))
        val (_, errs) = tupleProperty(tuple(field("s", s.type(), true)), "M() { t := tuple { &s := 'x' } }")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("EXP-039") && errs[0].contains("singleton"), errs[0])
    }
}
