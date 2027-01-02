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

import net.akehurst.language.expressions.api.NamedTypeReference
import net.akehurst.language.base.api.key
import kotlinx.coroutines.test.runTest
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.groupedByPrecedence
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Systematic tests of the expression language, its type resolver and its interpreter (sync and suspend),
 * one feature at a time. Only behaviour that is documented (5_Documentation/dsl/expressions.md) or otherwise agreed is asserted.
 */
class test_Expressions_systematic {

    private val tm = typesDomain("test", true) {
        namespace("ns") {
            data("Test") {
                propertyPrimitiveType("num", "Integer", false)
                propertyPrimitiveType("real", "Real", false)
                propertyPrimitiveType("str", "String", false)
                propertyPrimitiveType("flag", "Boolean", false)
                propertyPrimitiveType("opt", "String", true)
                propertyListTypeOf("aList", "A", false)
                propertyListTypeOf("empty", "A", false)
                propertyDataTypeOf("one", "A", false)
            }
            data("A") {
                propertyPrimitiveType("prop1", "String", false)
            }
            data("B") {
                supertype("A")
                propertyPrimitiveType("prop2", "Integer", false)
            }
        }
    }
    private val self = asmSimple(typesDomain = tm) {
        element("Test") {
            propertyInteger("num", 3L)
            propertyReal("real", 2.5)
            propertyString("str", "abc")
            propertyBoolean("flag", true)
            propertyNothing("opt")
            propertyListOfElement("aList") {
                element("A") { propertyString("prop1", "a1") }
                element("B") { propertyString("prop1", "b1"); propertyInteger("prop2", 7L) }
            }
            propertyListOfElement("empty") { }
            propertyElementExplicitType("one", "A") { propertyString("prop1", "o1") }
        }
    }.root[0]
    private val selfType = tm.findFirstDefinitionByPossiblyQualifiedNameOrNull("ns.Test".asPossiblyQualifiedName)!!

    private class Result(val value: Any?, val type: String, val issues: List<Pair<LanguageIssueKind, String>>)

    private suspend fun eval(expression: String, suspending: Boolean): Result {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(tm, null, issues, LocationMapDefault()))
        val evc = EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, selfType.type()))
        val r = when {
            suspending -> interpreter.evaluateStrSuspend(evc, expression)
            else -> interpreter.evaluateStr(evc, expression)
        }
        return Result(r.untyped, r.type.qualifiedTypeName.value, issues.all.map { Pair(it.kind, it.message) })
    }

    /** evaluates sync and suspend, checks both give 'expected' with no issues */
    private suspend fun assertValue(expected: Any?, expression: String) {
        for (s in listOf(false, true)) {
            val r = eval(expression, s)
            assertEquals(emptyList(), r.issues, "issues of '$expression' (suspend=$s)")
            assertEquals(expected, r.value, "value of '$expression' (suspend=$s)")
        }
    }

    /** evaluates sync and suspend, checks both give $nothing and an issue of 'kind' */
    private suspend fun assertNothingWithIssue(kind: LanguageIssueKind, expression: String) {
        for (s in listOf(false, true)) {
            val r = eval(expression, s)
            assertEquals(StdLibDefault.NothingType.qualifiedTypeName.value, r.type, "type of '$expression' (suspend=$s)")
            assertTrue(r.issues.any { it.first == kind }, "expected a $kind for '$expression' (suspend=$s), got ${r.issues}")
        }
    }

    /** the simple names of the alternatives of a union type */
    private fun alternativeNamesOf(t: TypeInstance): Set<String> =
        t.signature(null, 0).removeSuffix("?").trim('(', ')').split("|").map { it.trim().removeSuffix("?").substringAfterLast('.') }.toSet()

    private fun typeOf(expression: String): TypeInstance {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        return ExpressionTypeResolver(tm, ns, issues).typeOfExpressionStr(expression, selfType)
    }

    /** the messages of the errors the type resolver gives for 'expression' */
    private fun typeErrorsOf(expression: String): List<String> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        ExpressionTypeResolver(tm, ns, issues).typeOfExpressionStr(expression, selfType)
        return issues.errors.map { it.message }
    }

    private fun parse(expression: String): Expression {
        val result = Agl.registry.agl.expressions.processor!!.process(expression)
        assertEquals(emptyList(), result.allIssues.errors.toList(), expression)
        return result.asm!!
    }

    // ---------------- language ----------------

    @Test
    fun language_asm_kind_per_construct() {
        val cases: List<Pair<String, KClass<*>>> = listOf(
            "\$self" to RootExpression::class,
            "prop" to RootExpression::class,
            "\$nothing" to RootExpression::class,
            "1" to LiteralExpression::class,
            "-1" to PrefixExpression::class, // EP47: literals are unsigned
            "not a" to PrefixExpression::class,
            "1.5" to LiteralExpression::class,
            "'x'" to LiteralExpression::class,
            "true" to LiteralExpression::class,
            "a.b" to NavigationExpression::class,
            "a.m(1)" to NavigationExpression::class,
            "a[1]" to NavigationExpression::class,
            "f(1)" to FunctionCall::class,
            "a ? b : c" to TernaryConditionExpression::class,
            "a + b" to InfixExpression::class,
            "tuple { a := 1 }" to CreateTupleExpression::class,
            "A() { a := 1 }" to CreateObjectExpression::class,
            "with(a) b" to WithExpression::class,
            "when { a -> 1 else -> 2 }" to WhenExpression::class,
            "a as B" to CastExpression::class,
            "a is B" to TypeTestExpression::class,
            "{ x -> x }" to LambdaExpression::class,
            "(a)" to GroupExpression::class,
            "{ x := 1 in x }" to StatementBlockExpression::class,
        )
        for ((s, k) in cases) {
            val asm = parse(s)
            assertTrue(k.isInstance(asm), "'$s' gives ${asm::class.simpleName}, expected ${k.simpleName}")
        }
    }

    @Test
    fun language_asString_round_trip() {
        // single-line constructs are written exactly as given
        listOf(
            "\$self", "a.b.c", "a.m(1, 'x')", "a[1].b", "f(a, b)", "a ? b : c", "a + b * c", "(a + b) * c",
            "with(a) b", "a as B", "a is B", "a.&b", "a.\$type.name",
            "a as B?", "a as? B?", "a is B?", "a as List<B?>?", "&{ 'x' : B? }",
        ).forEach { s ->
            assertEquals(s, parse(s).asString(Indent(), emptyList()), s)
        }
        // multi-line constructs: asString parses back to the same asString
        listOf(
            "when { a -> 1 b -> 2 else -> 3 }", "tuple { a := 1 b := 'x' }", "A() { a := 1 }", "{ x := 1 y := x in x + y }",
        ).forEach { s ->
            val s1 = parse(s).asString(Indent(), emptyList())
            val s2 = parse(s1).asString(Indent(), emptyList())
            assertEquals(s1, s2, s)
        }
    }

    @Test
    fun language_invalid_sentences_rejected() {
        val processor = Agl.registry.agl.expressions.processor!!
        listOf(
            "1 +", "a.", "a[", "a[1", "(a", "a)", "a ? b", "a ? b :", "when { }", "when { a -> 1 }",
            "tuple {", "A() {", "a as", "a is", "{ x -> }", "f(", "'abc", "a b",
        ).filter { s ->
            processor.parse(s, Agl.parseOptions { goalRuleName("expression") }).issues.errors.isEmpty()
        }.let { parsed -> assertEquals(emptyList(), parsed, "should not parse") }
    }

    // ---------------- type resolver ----------------

    @Test
    fun type_per_construct() {
        val cases = listOf(
            "1" to StdLibDefault.Integer,
            "1.5" to StdLibDefault.Real,
            "'x'" to StdLibDefault.String,
            "true" to StdLibDefault.Boolean,
            "\$nothing" to StdLibDefault.NothingType,
            "num" to StdLibDefault.Integer,
            "\$self.str" to StdLibDefault.String,
            "one.prop1" to StdLibDefault.String,
            "aList.size" to StdLibDefault.Integer,
            "str.size" to StdLibDefault.Integer,
            "str.isEmpty" to StdLibDefault.Boolean,
            "str.lowercase" to StdLibDefault.String,
            "str.hasPrefix('a')" to StdLibDefault.Boolean,
            "str.indexOf('a')" to StdLibDefault.Integer.nullable(),
            "str.sub(0, 1)" to StdLibDefault.String.nullable(),
            "str.replace('a', 'b')" to StdLibDefault.String,
            "str.split(',')" to StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)),
            "1 + 2" to StdLibDefault.Integer,
            "'a' + 'b'" to StdLibDefault.String,
            "1 < 2" to StdLibDefault.Boolean,
            "true and false" to StdLibDefault.Boolean,
            "true xor false" to StdLibDefault.Boolean,
            "flag ? 1 : 2" to StdLibDefault.Integer,
            "when { flag -> 1 else -> 2 }" to StdLibDefault.Integer,
            "with(one) prop1" to StdLibDefault.String,
            "(num)" to StdLibDefault.Integer,
            "num.\$type.name" to StdLibDefault.String,
        )
        for ((e, expected) in cases) assertEquals(expected, typeOf(e), e)
    }

    @Test
    fun type_of_navigation_into_list() {
        assertEquals("ns.A", typeOf("aList[0]").qualifiedTypeName.value)
        assertEquals("ns.A", typeOf("aList.getOrNothing(0)").qualifiedTypeName.value) // C11
        assertEquals(StdLibDefault.String, typeOf("aList[0].prop1"))
    }

    // ---------------- interpreter ----------------

    @Test
    fun eval_literals_and_root() = runTest {
        assertValue(1L, "1")
        assertValue(-1L, "-1")
        assertValue(1.5, "1.5")
        assertValue("x", "'x'")
        assertValue(true, "true")
        assertValue(false, "false")
        assertValue(Unit, "\$nothing")
        assertValue(3L, "num")
        assertValue(3L, "\$self.num")
    }

    @Test
    fun eval_unset_nullable_property_is_nothing() = runTest {
        assertValue(Unit, "opt")
        assertValue(true, "opt == \$nothing")
    }

    @Test
    fun eval_unknown_property_is_nothing_with_error() = runTest {
        // EP14: a type error
        assertNothingWithIssue(LanguageIssueKind.ERROR, "nonExist")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "str.unknown")
    }

    @Test
    fun eval_arithmetic_integer() = runTest {
        assertValue(3L, "1 + 2")
        assertValue(-1L, "1 - 2")
        assertValue(6L, "2 * 3")
        assertValue(3L, "7 / 2")
        assertValue(1L, "7 % 3")
        assertValue(2L, "1 - -1")
        assertValue(9L, "num * num")
    }

    @Test
    fun eval_arithmetic_real() = runTest {
        assertValue(4.0, "1.5 + 2.5")
        assertValue(-1.0, "1.5 - 2.5")
        assertValue(3.75, "1.5 * 2.5")
        assertValue(5.0, "real * 2.0")
    }

    @Test
    fun eval_string_concatenation() = runTest {
        assertValue("ab", "'a' + 'b'")
        assertValue("abcd", "str + 'd'")
        assertValue("a1", "'a' + 1")
    }

    @Test
    fun eval_unsupported_operand_types_is_nothing_with_error() = runTest {
        assertNothingWithIssue(LanguageIssueKind.ERROR, "1 + 'a'")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "1 < 'a'")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "true < false")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "1 and true")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "true and 1")
    }

    @Test
    fun eval_comparison() = runTest {
        assertValue(true, "1 == 1")
        assertValue(false, "1 != 1")
        assertValue(true, "1 < 2")
        assertValue(true, "2 <= 2")
        assertValue(false, "1 > 2")
        assertValue(true, "2 >= 2")
        assertValue(true, "1.5 < 2.5")
        assertValue(true, "'a' == 'a'")
        assertValue(true, "'abc' < 'abd'")
        assertValue(true, "\$nothing == \$nothing")
        assertValue(true, "aList[0] == aList[0]")
        assertValue(false, "aList[0] == aList[1]")
    }

    @Test
    fun eval_logic() = runTest {
        for ((a, b) in listOf(true to true, true to false, false to true, false to false)) {
            assertValue(a && b, "$a and $b")
            assertValue(a || b, "$a or $b")
            assertValue(a xor b, "$a xor $b")
        }
    }

    @Test
    fun eval_precedence_and_associativity() = runTest {
        assertValue(7L, "1 + 2 * 3")
        assertValue(7L, "2 * 3 + 1")
        assertValue(5L, "1 + 2 * 3 - 4 / 2")
        assertValue(5L, "10 - 2 - 3")
        assertValue(2L, "8 / 2 / 2")
        assertValue(1L, "7 % 4 % 2")
        assertValue(9L, "(1 + 2) * 3")
        assertValue(13L, "2 * (3 + 4) - 1")
        assertValue(true, "1 + 2 == 3")
        assertValue(true, "1 < 2 == true")
        assertValue(true, "true or false and false")
        assertValue(true, "false and true or true")
        assertValue(true, "true xor false or false")
        assertValue(false, "true xor true and true")
    }

    // EP53 (David 2026-12-12): 'as', 'as?' and 'is' are operators of the infix chain, Kotlin precedence:
    // 'as' binds tighter than '* / %', 'is' binds between '+ -' and the comparisons
    @Test
    fun as_is_in_infix_chain__structure() {
        fun shape(e: Expression): String = when (e) {
            is InfixExpression -> e.groupedByPrecedence.let { g ->
                if (g === e) "(${shape(e.expressions[0])} ${e.operators[0]} ${shape(e.expressions[1])})" else shape(g)
            }
            is CastExpression -> "(${shape(e.expression)} ${if (e.isSafe) "as?" else "as"} ${(e.targetType as NamedTypeReference).typeDefinition.key.asString(".")})"
            is TypeTestExpression -> "(${shape(e.expression)} is ${(e.targetType as NamedTypeReference).typeDefinition.key.asString(".")})"
            is PrefixExpression -> "(${e.operator} ${shape(e.expression)})"
            is GroupExpression -> shape(e.expression)
            is TernaryConditionExpression -> "(${shape(e.condition)} ? ${shape(e.trueExpression)} : ${shape(e.falseExpression)})"
            else -> e.asString(Indent(), emptyList())
        }
        val cases = listOf(
            "a is T or b is U" to "((a is T) or (b is U))",
            "a or b is T" to "(a or (b is T))",
            "a is T and b" to "((a is T) and b)",
            "a as T + b" to "((a as T) + b)",
            "a + b as T" to "(a + (b as T))",
            "a * b as T" to "(a * (b as T))",
            "a + b is T" to "((a + b) is T)",
            "a * b is T" to "((a * b) is T)",
            "a == b is T" to "(a == (b is T))",
            "a < b is T" to "(a < (b is T))",
            "a is T == b" to "((a is T) == b)",
            "x as T + y as U * z" to "((x as T) + ((y as U) * z))",
            "not a is T or b" to "(((not a) is T) or b)",
            "-a as T" to "((- a) as T)",
            "(a + b) as T" to "((a + b) as T)",
            "a as T as U" to "((a as T) as U)",
            "a as? T is U" to "((a as? T) is U)",
            "a ? b : c as T" to "(a ? b : (c as T))",
            "a ? b : c is T" to "(a ? b : (c is T))",
            "a is T ? x : y" to "((a is T) ? x : y)",
        )
        for ((s, expected) in cases) {
            val e = parse(s)
            assertEquals(expected, shape(e), s)
            assertEquals(s, e.asString(Indent(), emptyList()), s)
        }
        // a chain of only 'as'/'is' is a cast / type test, a mixed chain is kept as written
        assertTrue(parse("a as T") is CastExpression)
        assertTrue(parse("a as T is U") is TypeTestExpression)
        val mixed = parse("a or b is T") as InfixExpression
        assertEquals(listOf("or", "is"), mixed.operators)
        assertTrue(mixed.expressions[2] is TypeReferenceExpression, mixed.expressions.toString())
    }

    @Test
    fun as_is_in_infix_chain__eval() = runTest {
        assertValue(true, "num is Integer or str is Integer")
        assertValue(false, "num is String or str is Integer")
        assertValue(true, "num is Integer and str is String")
        assertValue(true, "num + 1 is Integer")
        assertValue(true, "1 + 2 is Integer == true")
        assertValue(2L, "num as Integer + 2 - num")
        assertValue(6L, "2 * 3 as Integer")
        assertValue(true, "aList[0] is A and aList[1] is B")
    }

    @Test
    fun as_is_in_infix_chain__type() {
        assertEquals(StdLibDefault.Boolean, typeOf("num is Integer or str is Integer"))
        assertEquals(StdLibDefault.Boolean, typeOf("num + 1 is Integer"))
        assertEquals(StdLibDefault.Integer, typeOf("2 * num as Integer"))
        assertEquals(emptyList(), typeErrorsOf("num is Integer or str is String"))
    }

    @Test
    fun eval_ternary() = runTest {
        assertValue(1L, "flag ? 1 : 2")
        assertValue(2L, "flag == false ? 1 : 2")
        assertValue("many", "num > 2 ? 'many' : 'few'")
        assertValue("x", "true ? 'x' : 1")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "1 ? 1 : 2")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "\$nothing ? 1 : 2")
    }

    @Test
    fun eval_when() = runTest {
        assertValue(2L, "when { false -> 1 else -> 2 }")
        assertValue(1L, "when { true -> 1 else -> 2 }")
        // first true condition wins
        assertValue(2L, "when { false -> 1 num == 3 -> 2 num > 0 -> 3 else -> 4 }")
        assertValue("three", "when { num == 3 -> 'three' else -> 'other' }")
    }

    @Test
    fun eval_with() = runTest {
        assertValue("o1", "with(one) prop1")
        assertValue("b1", "with(aList[1]) prop1")
        assertValue(Unit, "with(\$nothing) prop1")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "with(one) num") // EP14
    }

    @Test
    fun eval_type_test() = runTest {
        assertValue(true, "aList[0] is A")
        assertValue(false, "aList[0] is B")
        assertValue(true, "aList[1] is A")
        assertValue(true, "aList[1] is B")
        assertValue(false, "\$nothing is A")
        assertValue(true, "num is Integer")
        assertValue(false, "num is String")
    }

    @Test
    fun eval_cast_to_actual_type() = runTest {
        assertValue(7L, "(aList[1] as B).prop2")
        assertValue("b1", "(aList[1] as A).prop1")
    }

    @Test
    fun eval_navigation() = runTest {
        assertValue("o1", "one.prop1")
        assertValue(2L, "aList.size")
        assertValue(0L, "empty.size")
        assertValue(true, "empty.isEmpty")
        assertValue(false, "aList.isEmpty")
        assertValue("a1", "aList[0].prop1")
        assertValue("b1", "aList.getOrNothing(1).prop1") // C11
        assertValue("a1", "aList.first.prop1")
        assertValue("b1", "aList.last.prop1")
        assertValue(3L, "str.size")
    }

    @Test
    fun eval_index_out_of_range_is_nothing_with_error() = runTest {
        // Q6 (David 25 Dec 2026): a partial operation outside its domain is an ERROR that fails the evaluation
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList[2]")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList[-1]")
    }

    @Test
    fun eval_lambdas() = runTest {
        assertValue(listOf("a1", "b1"), "aList.map({ x -> x.prop1 })")
        assertValue(listOf("a1", "b1"), "aList.map({ it -> it.prop1 })")
        assertValue(1L, "aList.filter({ x -> x is B }).size")
        assertValue(0L, "empty.map({ x -> x.prop1 }).size")
        assertValue("a1b1", "aList.foldRight('', { x, acc -> x.prop1 + acc })")
    }

    // EP50 (David 2026-12-09): '{ e }' given to a method is a lambda with the implicit parameter 'it'
    @Test
    fun implicit_it__parse_and_asString() {
        val e = parse("aList.map({ it.prop1 })") as NavigationExpression
        val arg = (e.parts[0] as MethodCall).arguments[0]
        assertTrue(arg is LambdaExpression && arg.variables.isEmpty(), arg.toString())
        assertEquals("aList.map({ it.prop1 })", e.asString(Indent(), emptyList()))
        // a block with assignments stays a block
        val b = parse("aList.map({ v := 1 in v })") as NavigationExpression
        assertTrue((b.parts[0] as MethodCall).arguments[0] is StatementBlockExpression)
    }

    @Test
    fun implicit_it__eval() = runTest {
        assertValue(listOf("a1", "b1"), "aList.map({ it.prop1 })")
        assertValue(1L, "aList.filter({ it is B }).size")
        assertValue(listOf("a1", "b1"), "aList.map({ it }).map({ it.prop1 })")
    }

    @Test
    fun implicit_it__type() {
        // lambdas are typed by the strict resolver
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        val actual = ExpressionTypeResolver(tm, ns, issues, strict = true).typeOfExpressionStr("aList.map({ it.prop1 })", selfType)
        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)), actual)
        assertEquals(emptyList(), issues.errors.map { it.message })
    }

    @Test
    fun method_arguments__typed_on_self_not_receiver() = runTest {
        // arguments and lambda bodies are evaluated where the navigation is: 'str' and 'num' are properties of self, not of the list
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        val res = ExpressionTypeResolver(tm, ns, issues, strict = true)
        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)), res.typeOfExpressionStr("aList.map({ x -> str })", selfType))
        assertEquals("ns.A", res.typeOfExpressionStr("aList.getOrNothing(num)", selfType).qualifiedTypeName.value)
        assertEquals(emptyList(), issues.errors.map { it.message })
        assertValue(listOf("abc", "abc"), "aList.map({ x -> str })")
    }

    @Test
    fun tuple_property__type() {
        // the properties of a tuple are its named type arguments
        assertEquals(StdLibDefault.Integer, typeOf("(tuple { a := 1 b := 'x' }).a"))
        assertEquals(StdLibDefault.String, typeOf("(tuple { a := 1 b := 'x' }).b"))
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        val res = ExpressionTypeResolver(tm, ns, issues, strict = true)
        assertEquals(StdLibDefault.Integer, res.typeOfExpressionStr("(tuple { a := num }).a", selfType))
        assertEquals(emptyList(), issues.errors.map { it.message })
        res.typeOfExpressionStr("(tuple { a := num }).c", selfType)
        assertEquals(1, issues.errors.size, issues.toString())
    }

    @Test
    fun when_subject__parse_and_asString() {
        val e = parse("when (num) { 1 -> 'a'  -1 -> 'b'  else -> 'c' }")
        assertTrue(e is WhenExpression && null != e.subject && 2 == e.options.size, e.toString())
        assertEquals("when (num) {\n  1 -> 'a'\n  -1 -> 'b'\n  else -> 'c'\n}", e.asString())
        // 'when(a)' is still a function call, 'when(p := 1) { q := 2 }' an object
        assertTrue(parse("when(a)") is FunctionCall)
        assertTrue(parse("when(p := 1) { q := 2 }") is CreateObjectExpression)
    }

    @Test
    fun when_subject__eval() = runTest {
        assertValue("three", "when (num) { 1 -> 'one'  3 -> 'three'  else -> 'other' }")
        assertValue("other", "when (num) { 1 -> 'one'  2 -> 'two'  else -> 'other' }")
        assertValue("abc", "when (str) { 'x' -> 'ex'  str -> str  else -> 'none' }")
        assertValue("neg", "when (0 - 1) { 1 -> 'pos'  (-1) -> 'neg'  else -> 'zero' }")
        assertValue("neg", "when (0 - 1) { 1 -> 'pos'  -1 -> 'neg'  else -> 'zero' }")
        // a Real subject
        assertValue("yes", "when (real) { 2.5 -> 'yes'  else -> 'no' }")
        // a \$nothing subject matches no option
        assertValue("none", "when (opt) { 'x' -> 'ex'  else -> 'none' }")
        // the subject is evaluated once
        assertValue(2L, "{ v := when (aList.size) { 2 -> 2  else -> 0 }  in v }")
    }

    @Test
    fun when_subject__type() {
        assertEquals(StdLibDefault.String, typeOf("when (num) { 1 -> 'a'  else -> 'b' }"))
    }

    @Test
    fun when_subject__free_variables() {
        with(net.akehurst.language.expressions.asm.ExpressionExt) {
            assertEquals(setOf("x", "y", "z"), parse("when (x) { y -> z  else -> 1 }").freeVariables.toSet())
        }
    }

    @Test
    fun lambda__type_not_strict() {
        val listOfString = StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument))
        assertEquals(listOfString, typeOf("aList.map({ x -> x.prop1 })"))
        assertEquals(listOfString, typeOf("aList.map({ it.prop1 })"))
        // a body that cannot be typed is not known: Any
        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument)), typeOf("aList.map({ x -> x.unknown })"))
    }

    @Test
    fun implicit_it__free_variables() {
        with(net.akehurst.language.expressions.asm.ExpressionExt) {
            assertEquals(emptyList(), parse("aList.map({ it.prop1 })").freeVariables.filter { it == "it" })
        }
    }

    // keywords as names (David 2026-12-10): the left corner parser with on-demand scanning chooses the meaning from the context
    @Test
    fun keywords_as_names() {
        val keywords = listOf("and", "as", "else", "fun", "is", "not", "or", "tuple", "when", "with", "xor", "true", "false")
        for (kw in keywords) {
            assertTrue(parse("a.$kw.b") is NavigationExpression, "a.$kw.b")
            assertTrue(parse("T() { $kw := 1 }") is CreateObjectExpression, "T() { $kw := 1 }")
            assertTrue(parse("{ $kw -> $kw }") is LambdaExpression, "{ $kw -> $kw }")
        }
        for (kw in keywords - listOf("true", "false")) {
            assertTrue(parse("$kw.a") is NavigationExpression, "$kw.a")
        }
        // the keyword meanings stay
        assertTrue(parse("true") is LiteralExpression)
        assertTrue(parse("\$self.true") is NavigationExpression)
        assertTrue(parse("as as B") is CastExpression)
        assertTrue(parse("is is B") is TypeTestExpression)
        assertTrue(parse("a and and") is InfixExpression)
        assertTrue(parse("not a") is PrefixExpression)
        assertTrue(parse("when { a -> b else -> c }") is WhenExpression)
        assertTrue(parse("tuple { a := 1 }") is CreateTupleExpression)
    }

    @Test
    fun parse_referenceLiteral() {
        // David 16 Dec 2026: '&{ <locator> : T }' is a reference value; '&p' stays a property read as a reference
        val e = parse("&{ 'scope:/a\\\\/b' : x.Part<A> }")
        assertTrue(e is ReferenceLiteralExpression, e.toString())
        assertEquals("scope:/a\\/b", e.locator)
        assertEquals("x.Part<A>", e.targetType.asString(Indent(), emptyList()))
        assertEquals("&{ 'scope:/a\\\\/b' : x.Part<A> }", e.asString())
        assertTrue(parse("&p") is RootExpression)
        assertTrue(parse("List(&{ 'scope:a' : T }, &{ 'global:/b' : T })") is FunctionCall)
    }

    @Test
    fun eval_tuple() = runTest {
        assertValue(1L, "(tuple { a := 1 b := 'x' }).a")
        assertValue("x", "(tuple { a := 1 b := 'x' }).b")
        assertValue(3L, "(tuple { a := num }).a")
    }

    @Test
    fun eval_create_object() = runTest {
        assertValue("n", "(A() { prop1 := 'n' }).prop1")
        assertValue(4L, "(B() { prop1 := 'n' prop2 := 4 }).prop2")
        assertValue(true, "(B() { prop1 := 'n' prop2 := 4 }) is A")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "Unknown() { }")
    }

    @Test
    fun eval_block() = runTest {
        assertValue(6L, "{ x := 2 in x * 3 }")
        assertValue(3L, "{ x := 2 y := x + 1 in y }")
        assertValue(2L, "{ x := 2 in { y := x in y } }")
    }

    @Test
    fun eval_unknown_function_is_nothing_with_error() = runTest {
        assertNothingWithIssue(LanguageIssueKind.ERROR, "unknownFunc()")
    }

    @Test
    fun eval_reflection_type() = runTest {
        assertValue("Integer", "num.\$type.name")
        assertValue("B", "aList[1].\$type.name")
        assertValue("B", "(aList[1] as A).\$type.name")
    }

    // ---------------- EP3: errors give an issue and $nothing, not an exception ----------------

    @Test
    fun ep3_A1_real_division() = runTest {
        assertValue(2.5, "5.0 / 2.0")
    }

    @Test
    fun ep3_A2_integer_division_by_zero() = runTest {
        // Q6 (David 25 Dec 2026): an ERROR that fails the evaluation
        assertNothingWithIssue(LanguageIssueKind.ERROR, "num / 0")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "num % 0")
    }

    @Test
    fun ep3_A3_when_condition_not_boolean() = runTest {
        assertNothingWithIssue(LanguageIssueKind.ERROR, "when { 1 -> 1 else -> 2 }")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "when { \$nothing -> 1 else -> 2 }")
    }

    @Test
    fun ep3_A4_unknown_type_in_is_and_as() = runTest {
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList[0] is Unknown")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList[0] as Unknown")
    }

    @Test
    fun ep3_A5_unknown_method() = runTest {
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList.unknownMethod()") // EP14
    }

    @Test
    fun ep3_A6_method_argument_not_a_lambda() = runTest {
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList.map(1)")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList.filter('x')")
    }

    @Test
    fun ep3_B_type_resolver() {
        assertEquals(StdLibDefault.Boolean, typeOf("aList[0] is B"))
        assertEquals(StdLibDefault.Integer, typeOf("{ x := 2 in x * 3 }"))
        assertEquals(StdLibDefault.Integer, typeOf("{ x := 2 y := x + 1 in y }"))
        assertEquals(StdLibDefault.Integer, typeOf("{ x := 2 in { y := x in y } }"))
        assertEquals(StdLibDefault.String, typeOf("{ x := 'a' in x }"))
        assertEquals("ns.B", typeOf("aList[1] as B").qualifiedTypeName.value)
        assertEquals(StdLibDefault.Integer, typeOf("(aList[1] as B).prop2"))
    }

    // ---------------- EP41: a block variable's value must conform to its declared type ----------------

    @Test
    fun ep41_block_variable_declared_type() {
        assertEquals(emptyList(), typeErrorsOf("{ x: Integer := 2 in x }"))
        assertEquals(emptyList(), typeErrorsOf("{ x: A := aList[1] as B in x }"))  // a subtype conforms
        assertEquals(emptyList(), typeErrorsOf("{ x: Any := 'a' in x }"))
        assertEquals(emptyList(), typeErrorsOf("{ x: String? := opt in x }"))
        assertEquals("ns.B", typeOf("{ x: B := aList[1] as B in x }").qualifiedTypeName.value)
        assertEquals(
            listOf("Variable 'x' is declared 'String' but its value has type 'Integer'"),
            typeErrorsOf("{ x: String := 2 in x }")
        )
        // no implied cast: a supertype value needs 'as'
        assertEquals(
            listOf("Variable 'x' is declared 'B' but its value has type 'A'"),
            typeErrorsOf("{ x: B := aList[1] in x }")
        )
    }

    // ---------------- EP42: a block never modifies self, each assignment defines a variable ----------------

    @Test
    fun ep42_block_variable_shadows_self_property() = runTest {
        assertValue(5L, "{ num := 5 in num }")
        assertValue(3L, "{ num := 5 in \$self.num }")
        assertValue(3L, "{ x := { num := 5 in num } in num }") // self is not modified
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        assertEquals(StdLibDefault.String, ExpressionTypeResolver(tm, ns, issues).typeOfExpressionStr("{ num := 'a' in num }", selfType))
        assertEquals(
            listOf("Variable 'num' shadows property 'num' of 'Test' in the block"),
            issues.warnings.map { it.message }
        )
        assertEquals(emptyList(), issues.errors.toList())
    }

    // ---------------- EP44: the property assignments of object creation are type checked ----------------

    @Test
    fun ep44_create_object_property_assignments() {
        assertEquals(emptyList(), typeErrorsOf("A() { prop1 := 'n' }"))
        assertEquals(emptyList(), typeErrorsOf("B() { prop1 := str  prop2 := num }")) // values typed where the object is created (self)
        assertEquals(emptyList(), typeErrorsOf("A() { prop1 := opt as String }"))
        assertEquals(listOf("Type 'A' has no property 'nosuch'"), typeErrorsOf("A() { nosuch := 1 }"))
        assertEquals(listOf("Type 'A' has no property 'prop2'"), typeErrorsOf("A() { prop2 := 1 }")) // only the subtype B has it
        assertEquals(
            listOf("Property 'prop1' of 'A' has type 'String' but the value has type 'Integer'"),
            typeErrorsOf("A() { prop1 := 5 }")
        )
    }

    // ---------------- EP4: and/or/xor are three-valued, $nothing is unknown ----------------

    @Test
    fun ep4_logic_with_nothing() = runTest {
        val n = "\$nothing"
        assertValue(false, "false and $n")
        assertValue(false, "$n and false")
        assertValue(Unit, "true and $n")
        assertValue(Unit, "$n and true")
        assertValue(Unit, "$n and $n")
        assertValue(true, "true or $n")
        assertValue(true, "$n or true")
        assertValue(Unit, "false or $n")
        assertValue(Unit, "$n or false")
        assertValue(Unit, "$n or $n")
        assertValue(Unit, "true xor $n")
        assertValue(Unit, "$n xor false")
        assertValue(Unit, "$n xor $n")
    }

    // ---------------- EP6: an Integer is promoted to Real ----------------

    @Test
    fun ep6_integer_promoted_to_real() = runTest {
        assertValue(3.5, "1 + 2.5")
        assertValue(3.5, "2.5 + 1")
        assertValue(-1.5, "1 - 2.5")
        assertValue(7.5, "num * real")
        assertValue(3.5, "7.0 / 2")
        assertValue(3.5, "7 / 2.0")
        assertValue(1.5, "7.5 % 2")
        assertValue(true, "1 < 2.5")
        assertValue(true, "3 >= 2.5")
        assertValue(true, "1 == 1.0")
        assertValue(false, "1 != 1.0")
        assertValue(false, "1 == 1.5")
        assertValue(true, "1 != 1.5")
        // Integer op Integer stays Integer
        assertValue(3L, "7 / 2")
    }

    @Test
    fun ep6_type_of_mixed_arithmetic() {
        assertEquals(StdLibDefault.Real, typeOf("1 + 2.5"))
        assertEquals(StdLibDefault.Real, typeOf("real * num"))
        assertEquals(StdLibDefault.Integer, typeOf("num * 2"))
    }

    // ---------------- EP7: an absent operand gives a result only if it is the same for every value the operand could have ----------------

    @Test
    fun ep7_arithmetic_with_nothing() = runTest {
        val n = "\$nothing"
        assertValue(Unit, "1 + $n")
        assertValue(Unit, "$n + 1")
        assertValue(Unit, "$n + $n")
        assertValue(Unit, "1 - $n")
        assertValue(Unit, "$n / 2")
        assertValue(Unit, "2 * $n")
        // A30 (David 28 Dec 2026): 'could have had' is read at the static type of the absent operand; a literal \$nothing (typed Nothing),
        // or an expression that was not typed, could have had any value, so these are \$nothing (see ep7_arithmetic_with_typed_nothing)
        assertValue(Unit, "0 * $n")
        assertValue(Unit, "$n * 0")
        assertValue(Unit, "0.0 * $n")
        assertValue(Unit, "$n % 1")
        assertValue(Unit, "$n % -1")
        assertValue(Unit, "$n % 2")
        // EP9: String + is strict too
        assertValue(Unit, "'a' + $n")
        assertValue(Unit, "$n + 'a'")
        assertValue(Unit, "str + opt")
    }

    /** types 'expression' (strict) and then evaluates the same expression object, sync and suspend; checks the value, and no issues */
    private suspend fun assertTypedValue(expected: Any?, expectedType: String, expression: String) {
        val asm = parse(expression)
        val typeIssues = IssueHolder(LanguageProcessorPhase.ALL)
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        with(ExpressionTypeResolver(tm, ns, typeIssues, true)) { asm.typeOfExpressionFor(selfType.type()) }
        assertEquals(emptyList(), typeIssues.all.map { it.message }, "typing issues of '$expression'")
        for (s in listOf(false, true)) {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(tm, null, issues, LocationMapDefault()))
            val evc = EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, selfType.type()))
            val r = if (s) interpreter.evaluateExpressionSuspend(evc, asm) else interpreter.evaluateExpression(evc, asm)
            assertEquals(emptyList(), issues.all.map { it.message }, "issues of '$expression' (suspend=$s)")
            assertEquals(expected, r.untyped, "value of '$expression' (suspend=$s)")
            assertEquals(expectedType, r.type.qualifiedTypeName.value, "type of the value of '$expression' (suspend=$s)")
        }
    }

    @Test
    fun ep7_arithmetic_with_typed_nothing() = runTest {
        // A30 (David 28 Dec 2026): the result for an absent operand is read at the operand's static type, recorded by the type check
        val int = "std.Integer"
        val real = "std.Real"
        val nothing = StdLibDefault.NothingType.qualifiedTypeName.value
        // x % 1 and x % -1 are 0 for every Integer x, not for every Real x (2.5 % 1 is 0.5)
        assertTypedValue(0L, int, "{ x: Integer? := \$nothing in x % 1 }")
        assertTypedValue(0L, int, "{ x: Integer? := \$nothing in x % -1 }")
        // Q31 (David 2 January 2027): 'the same' means the same value, and -3 % 1.0 is -0.0, so this is \$nothing
        assertTypedValue(Unit, nothing, "{ x: Integer? := \$nothing in x % 1.0 }")
        assertTypedValue(Unit, nothing, "{ x: Real? := \$nothing in x % 1 }")
        assertTypedValue(Unit, nothing, "{ x: Integer? := \$nothing in x % 2 }")
        // 0 * x is 0 for every Integer x; an absent Real? operand gives \$nothing (Q31: 0.0 and -0.0 differ as values)
        assertTypedValue(0L, int, "{ x: Integer? := \$nothing in x * 0 }")
        assertTypedValue(0L, int, "{ x: Integer? := \$nothing in 0 * x }")
        assertTypedValue(Unit, nothing, "{ x: Real? := \$nothing in x * 0 }")
        assertTypedValue(Unit, nothing, "{ x: Integer? := \$nothing in x * 0.0 }")
        assertTypedValue(Unit, nothing, "{ x: Integer? := \$nothing in x * 2 }")
        // a literal \$nothing is typed Nothing: it could have had any value
        assertTypedValue(Unit, nothing, "\$nothing % 1")
        assertTypedValue(Unit, nothing, "\$nothing * 0")
    }

    @Test
    fun ep7_ordering_with_nothing() = runTest {
        val n = "\$nothing"
        assertValue(Unit, "1 < $n")
        assertValue(Unit, "$n >= 1")
        assertValue(Unit, "'a' < $n")
    }

    @Test
    fun ep7_equality_tests_absence() = runTest {
        val n = "\$nothing"
        assertValue(true, "$n == $n")
        assertValue(false, "$n != $n")
        assertValue(false, "1 == $n")
        assertValue(true, "1 != $n")
        assertValue(true, "opt == $n")
    }

    @Test
    fun ep7_type_with_nothing() {
        // Q4 (David 25 Dec 2026): an operand that can be \$nothing makes the result nullable (the type does not look at the value 0)
        // Q29, B18 (David 2 January 2027): a Nothing operand selects the signatures the other operand fixes, the result is their join
        assertEquals(StdLibDefault.Integer.nullable(), typeOf("{ x: Integer? := \$nothing in 0 * x }"))
        assertEquals(setOf("Integer", "Real"), typeOf("0 * \$nothing").let { t -> assertTrue(t.isNullable, t.toString()); alternativeNamesOf(t) })
        assertEquals(setOf("Integer", "Real"), typeOf("\$nothing * 0").let { t -> assertTrue(t.isNullable, t.toString()); alternativeNamesOf(t) })
    }

    // ---------------- EP10: String a - b is the x with x + b == a ----------------

    @Test
    fun ep10_string_minus() = runTest {
        assertValue("hello", "'hello.txt' - '.txt'")
        assertValue("abc", "'abc' - ''")
        assertValue("", "'abc' - 'abc'")
        assertValue("ab", "str - 'c'")
        assertNothingWithIssue(LanguageIssueKind.WARNING, "'abc' - 'x'")
        assertNothingWithIssue(LanguageIssueKind.WARNING, "'abc' - 'a'")
        assertNothingWithIssue(LanguageIssueKind.WARNING, "'' - 'a'")
        assertValue(Unit, "'abc' - \$nothing")
        // the exact inverse of +
        assertValue(true, "('ab' + 'cd') - 'cd' == 'ab'")
        assertValue(true, "('abcd' - 'cd') + 'cd' == 'abcd'")
    }

    @Test
    fun ep10_type_of_string_minus() {
        // Q6 (David 25 Dec 2026): documented to give \$nothing when 'c' is not a suffix, so String?
        assertEquals(StdLibDefault.String.nullable(), typeOf("str - 'c'"))
    }

    // ---------------- EP12: type errors give an error, out-of-domain values a warning, both $nothing ----------------

    @Test
    fun ep12_cast_checks_the_type() = runTest {
        assertValue("b1", "(aList[1] as B).prop1")
        assertValue("a1", "(aList[0] as A).prop1")
        // A7b: '$nothing as T' is a failed cast unless T is nullable
        assertNothingWithIssue(LanguageIssueKind.ERROR, "\$nothing as A")
        assertValue(Unit, "\$nothing as A?")
        // Q4 (David 25 Dec 2026): a failed 'as' is an ERROR that fails the evaluation
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList[0] as B")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "num as String")
    }

    // ---------------- safe cast 'as?' (David 2026-11-30): as 'as', but a failed cast gives $nothing with no warning ----------------

    @Test
    fun safe_cast() = runTest {
        assertValue("b1", "(aList[1] as? B).prop1")
        assertValue(Unit, "aList[0] as? B")
        assertValue(Unit, "num as? String")
        assertValue(Unit, "\$nothing as? A")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "aList[0] as? Unknown")
    }

    // ---------------- EP25 (David 2026-11-30): navigation on $nothing gives $nothing with no issue ----------------

    @Test
    fun ep25_navigation_on_nothing_no_issue() = runTest {
        assertValue(Unit, "\$nothing.prop1")
        assertValue(Unit, "\$nothing.size()")
        assertValue(Unit, "\$nothing[0]")
        assertValue(Unit, "\$nothing.\$type")
        assertValue(Unit, "(aList[0] as? B).prop2")
    }

    @Test
    fun ep25_failed_cast_then_navigation__one_error() = runTest {
        for (s in listOf(false, true)) {
            val r = eval("(aList[0] as B).prop2", s)
            assertEquals(1, r.issues.size, r.issues.toString())
            assertEquals(LanguageIssueKind.ERROR, r.issues[0].first)
        }
    }

    // ---------------- EP46: prefix operators 'not' and '-'; EP47: unsigned number literals ----------------

    private fun prefixShape(e: Expression): String = when (e) {
        is PrefixExpression -> "(${e.operator} ${prefixShape(e.expression)})"
        is InfixExpression -> e.expressions.mapIndexed { i, x -> if (i == 0) prefixShape(x) else " ${e.operators[i - 1]} ${prefixShape(x)}" }.joinToString("", "[", "]")
        is CastExpression -> "(${prefixShape(e.expression)} as ${(e.targetType as NamedTypeReference).typeDefinition.key.asString(".")})"
        is TypeTestExpression -> "(${prefixShape(e.expression)} is ${(e.targetType as NamedTypeReference).typeDefinition.key.asString(".")})"
        is TernaryConditionExpression -> "(${prefixShape(e.condition)} ? ${prefixShape(e.trueExpression)} : ${prefixShape(e.falseExpression)})"
        else -> e.asString(Indent(), emptyList())
    }

    @Test
    fun ep46_prefix_binding() {
        val cases = listOf(
            "-a" to "(- a)",
            "-3" to "(- 3)",
            "-1.5" to "(- 1.5)",
            "not a" to "(not a)",
            "-a.b" to "(- a.b)",               // navigation binds tighter
            "-a.m(1)[0]" to "(- a.m(1)[0])",
            "-a + b" to "[(- a) + b]",
            "a + -b" to "[a + (- b)]",
            "a + -b * c" to "[a + (- b) * c]",
            "-a * b + c" to "[(- a) * b + c]",
            "a - 1" to "[a - 1]",
            "a -1" to "[a - 1]",
            "1 - -1" to "[1 - (- 1)]",
            "- -a" to "(- (- a))",
            "not not a" to "(not (not a))",
            "not a and b" to "[(not a) and b]",
            "a and not b or c" to "[a and (not b) or c]",
            "-a as Integer" to "((- a) as Integer)",
            "not a is Boolean" to "((not a) is Boolean)",
            "not a ? b : c" to "((not a) ? b : c)",
            "-(a + b)" to "(- (a + b))",
        )
        val wrong = cases.mapNotNull { (s, exp) -> prefixShape(parse(s)).let { if (it == exp) null else "'$s' gives $it, expected $exp" } }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun ep46_prefix_asString_round_trip() {
        listOf("-a", "not a", "-a.b", "-a + b", "a + -b", "- -a", "not not a", "-(a + b)", "-3", "-1.5").forEach { s ->
            assertEquals(s, parse(s).asString(Indent(), emptyList()), s)
        }
    }

    @Test
    fun ep46_prefix_eval() = runTest {
        assertValue(-3L, "-3")
        assertValue(-1.5, "-1.5")
        assertValue(-3L, "-num")
        assertValue(3L, "- -num")
        assertValue(-2.5, "-real")
        assertValue(-5L, "-num - 2")
        assertValue(1L, "-num + 4")
        assertValue(-6L, "-num * 2")
        assertValue(-12L, "-(num * 4)")
        assertValue(2L, "1 - -1")
        assertValue(2L, "num - 1")
        assertValue(false, "not flag")
        assertValue(true, "not not flag")
        assertValue(true, "not false and true")   // (not false) and true
        assertValue(false, "not (false or true)")
        assertValue(true, "not flag or true")
        assertValue(true, "-num < 0")
        assertValue(true, "-num is Integer")
        // EP4/EP7: \$nothing stays \$nothing
        assertValue(Unit, "not \$nothing")
        assertValue(Unit, "-\$nothing")
        assertValue(Unit, "-opt")
        // a wrong operand type is \$nothing with an ERROR
        assertNothingWithIssue(LanguageIssueKind.ERROR, "-str")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "-flag")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "not num")
        assertNothingWithIssue(LanguageIssueKind.ERROR, "not 'a'")
    }

    @Test
    fun ep46_prefix_types() {
        assertEquals(StdLibDefault.Integer, typeOf("-num"))
        assertEquals(StdLibDefault.Integer, typeOf("-3"))
        assertEquals(StdLibDefault.Real, typeOf("-real"))
        assertEquals(StdLibDefault.Real, typeOf("-1.5"))
        assertEquals(StdLibDefault.Boolean, typeOf("not flag"))
        assertEquals(StdLibDefault.Boolean.nullable(), typeOf("not \$nothing")) // Q7: unknown, Boolean?
        assertEquals(StdLibDefault.Integer, typeOf("-num + 1"))
        assertEquals(emptyList(), typeErrorsOf("-num"))
        assertEquals(emptyList(), typeErrorsOf("not flag"))
        assertEquals(listOf("'-' not supported for type 'String'"), typeErrorsOf("-str"))
        assertEquals(listOf("'not' not supported for type 'Integer'"), typeErrorsOf("not num"))
        assertEquals(listOf("'-' not supported for type 'Boolean'"), typeErrorsOf("-flag"))
    }

    @Test
    fun safe_cast_language() {
        val asm = parse("a as? B")
        assertTrue(asm is CastExpression && asm.isSafe, "'a as? B' gives a safe cast")
        assertTrue((parse("a as B") as CastExpression).isSafe.not(), "'a as B' is not a safe cast")
        assertEquals("a as? B", asm.asString(Indent(), emptyList()))
        assertEquals("ns.B", typeOf("aList[1] as? B").qualifiedTypeName.value)
    }

    @Test
    fun method_argument_count() {
        // EP66: the number of arguments must fit the method's parameters; a parameter with a default value may be left out
        assertEquals(emptyList(), typeErrorsOf("str.escape()"))
        assertEquals(emptyList(), typeErrorsOf("str.escape('x')"))
        assertEquals(emptyList(), typeErrorsOf("str.unescape()"))
        assertEquals(listOf("Method 'replace' takes 2 argument(s), 1 given"), typeErrorsOf("str.replace('a')"))
        assertEquals(listOf("Method 'escape' takes 0 to 1 argument(s), 2 given"), typeErrorsOf("str.escape('a', 'b')"))
        assertEquals(listOf("Method 'unescape' takes 0 argument(s), 1 given"), typeErrorsOf("str.unescape('a')"))
    }

    @Test
    fun t16_cast_to_generic_type_followed_by_next_line() = runTest {
        // T16: a cast to a type with type arguments ends at '>', what follows on the next line is not read as '<' '>' comparisons
        assertValue(2L, "{ x: List<A> := aList as List<A>\n in x.size }")
        assertValue(2L, "{ x: List<A> := aList as List<A>\n y: List<A> := x as List<A>\n in y.size }")
        assertValue("a1", "({ x := aList as List<A>\n in A() { prop1 := x.first.prop1 } }).prop1")
        assertValue(2L, "(tuple { a := aList as List<A>\n b := 1 }).a.size")
        assertValue(2L, "(when { flag -> aList as List<A>\n else -> empty }).size")
        assertEquals("ns.A", typeOf("{ x: List<A> := aList as List<A>\n in x.first }").qualifiedTypeName.value)
    }

    @Test
    fun cast_to_nullable_type() {
        // a nullable target type is kept in asString and in the type
        assertTrue(typeOf("aList[1] as B?").isNullable)
        assertTrue(typeOf("aList[1] as B").isNullable.not())
    }

    @Test
    fun ep67_string_has_size_not_length() {
        val ns = tm.findNamespaceOrNull(QualifiedName("ns"))!!
        fun strictErrorsOf(e: String) = IssueHolder(LanguageProcessorPhase.ALL).also { ExpressionTypeResolver(tm, ns, it, strict = true).typeOfExpressionStr(e, selfType) }.errors.map { it.message }
        assertEquals(emptyList(), strictErrorsOf("str.size"))
        assertEquals(listOf("Type 'String' has no property 'length'"), strictErrorsOf("str.length"))
    }

    @Test
    fun map_has_the_members_of_collection() = runTest {
        // a Map is a Collection of Pairs, so the members it inherits from Collection work on a Map value too
        assertValue(2L, "Map(Pair('a', 1), Pair('b', 2)).size")
        assertValue(false, "Map(Pair('a', 1)).isEmpty")
        assertValue(true, "Map(Pair('a', 1)).isNotEmpty")
        assertValue(true, "Map().isEmpty")
        assertValue(true, "Map(Pair('a', 1)).contains(Pair('a', 1))")
    }
}
