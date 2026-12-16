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

import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Lambda parameters, infix operator precedence, comparison operators and String.length,
 * for the sync and suspending interpreters.
 */
class test_Expressions_docsBugs {

    private val tm = typesDomain("test", true) {
        namespace("ns") {
            data("Test") {
                propertyPrimitiveType("num", "Integer", false)
                propertyListTypeOf("aList", "A", false)
            }
            data("A") {
                propertyPrimitiveType("prop1", "String", false)
            }
        }
    }
    private val self = asmSimple(typesDomain = tm) {
        element("Test") {
            propertyInteger("num", 3L)
            propertyListOfElement("aList") {
                element("A") { propertyString("prop1", "a1") }
                element("A") { propertyString("prop1", "a2") }
            }
        }
    }.root[0]

    private fun eval(expression: String): Any? {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(tm, null, issues, LocationMapDefault()))
        val st = tm.findFirstDefinitionByPossiblyQualifiedNameOrNull("ns.Test".asPossiblyQualifiedName)!!.type()
        val actual = interpreter.evaluateStr(EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, st)), expression)
        assertEquals(emptyList(), issues.all.toList(), expression)
        return actual.untyped
    }

    private suspend fun evalCombined(expression: String, suspending: Boolean): Any? {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(tm, null, issues, LocationMapDefault()))
        val st = tm.findFirstDefinitionByPossiblyQualifiedNameOrNull("ns.Test".asPossiblyQualifiedName)!!.type()
        val evc = EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, st))
        val actual = when {
            suspending -> interpreter.evaluateStrSuspend(evc, expression)
            else -> interpreter.evaluateStr(evc, expression)
        }
        assertEquals(emptyList(), issues.all.toList(), expression)
        return actual.untyped
    }

    private val cases = listOf(
        // lambda parameter
        "aList.map({ p -> p.prop1 })" to listOf("a1", "a2"),
        "aList.map({ it -> it.prop1 })" to listOf("a1", "a2"),
        // precedence and associativity
        "1 + 2 * 3" to 7L,
        "2 * 3 + 1" to 7L,
        "10 - 2 - 3" to 5L,
        "12 / 2 / 3" to 2L,
        "1 + 2 == 3" to true,
        "num > 2 and true" to true,
        "true or false and false" to true,
        "false and true or true" to true,
        "(1 + 2) * 3" to 9L,
        // comparison
        "1 < 2" to true,
        "2 <= 2" to true,
        "1 > 2" to false,
        "num >= 3" to true,
        "1 < 2.5" to true,
        "1 < 2 and 3 < 4" to true,
        "'abc' < 'abd'" to true,
        "'b' <= 'a'" to false,
        "aList[1].prop1 > aList[0].prop1" to true,
        "'abc' >= 'abc'" to true,
        // ternary with a comparison condition
        "num > 2 ? 'many' : 'few'" to "many",
        "(num > 5) ? 'many' : 'few'" to "few",
        // the result of a when-option is a whole expression
        "when { true -> num != 2 else -> false }" to true,
        "when { true -> num > 2 ? 'many' : 'few' else -> 'none' }" to "many",
        // String.length
        "'abc'.length" to 3L,
        "aList[0].prop1.length" to 2L,
        // EP64 String operations (a String is a sequence of characters; arguments are plain text)
        "'abc'.size" to 3L,
        "''.isEmpty" to true,
        "'abc'.isEmpty" to false,
        "'aBc'.lowercase" to "abc",
        "'aBc'.uppercase" to "ABC",
        "'abc'.hasPrefix('ab')" to true,
        "'abc'.hasPrefix('bc')" to false,
        "'abc'.hasSuffix('bc')" to true,
        "'abc'.hasInfix('b')" to true,
        "'abc'.hasInfix('x')" to false,
        "'abcb'.indexOf('b')" to 1L,
        "'abc'.indexOf('x')" to Unit,
        "'abcd'.sub(1, 3)" to "bc",
        "'abcd'.sub(0, 4)" to "abcd",
        "'abcd'.sub(3, 1)" to Unit,
        "'abcd'.sub(0, 5)" to Unit,
        "'abc'.removePrefix('a')" to "bc",
        "'abc'.removeSuffix('c')" to "ab",
        "'abc'.removeSuffix('x')" to "abc",
        "'a.*b.*'.replace('.*', '+')" to "a+b+",
        "'a,b,,c'.split(',')" to listOf("a", "b", "", "c"),
        // EP65: one escape set for all agl text (as Format template text)
        "'a\\tb\\nc'" to "a\tb\nc",
        "'\\r\\b'" to "\r\b",
        "'it\\'s'" to "it's",
        "'say \\\"x\\\"'" to "say \"x\"",
        "'back\\\\slash'" to "back\\slash",
        "'\\$'" to "$",
        "'\\u0041\\u00e9'" to "A\u00e9",
        "'\\q'" to "q",
        "'a\\nb'.split('\\n')" to listOf("a", "b"),
        // EP66: s.unescape() does the EP65 unescape on a String's characters; s.escape(chars) is its inverse
        "'a\\\\tb\\\\\\\\c\\\\u0041\\\\q'.unescape()" to "a\tb\\cAq",
        "'a\\tb\\\\c'.escape()" to "a\\tb\\\\c",
        "'it\\'s'.escape('\\'')" to "it\\'s",
        "'x\\u0001y'.escape()" to "x\\u0001y",
        "'ten'.escape('tn')" to "\\u0074e\\u006e",
        "'a\\tb\\\\c\\'d\\nu0041'.escape('\\'tu').unescape()" to "a\tb\\c'd\nu0041",
    )

    @Test
    fun sync() {
        for ((e, expected) in cases) assertEquals(expected, eval(e), e)
    }

    @Test
    fun combined_sync() = runTest {
        for ((e, expected) in cases) assertEquals(expected, evalCombined(e, false), e)
    }

    @Test
    fun combined_suspend() = runTest {
        for ((e, expected) in cases) assertEquals(expected, evalCombined(e, true), e)
    }

    @Test
    fun unknown_property_on_String_is_nothing_with_error() {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(tm, null, issues, LocationMapDefault()))
        val actual = interpreter.evaluateStr(EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, StdLibDefault.AnyType)), "'abc'.foo")
        assertEquals(Unit, actual.untyped)
        // EP14: an unknown property is a type error
        assertEquals(1, issues.errors.size, issues.toString())
    }
}
