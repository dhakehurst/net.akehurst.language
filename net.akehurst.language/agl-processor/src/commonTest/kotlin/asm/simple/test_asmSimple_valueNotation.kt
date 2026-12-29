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

package net.akehurst.language.asm.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.asm.api.AsmValue
import net.akehurst.language.base.api.Import
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.SHAPES_GRAMMAR
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.SHAPES_SENTENCE
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.api.TypesDomain
import kotlin.test.Test
import net.akehurst.language.asm.api.ReferenceLocator
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The value notation (5_Documentation/dsl/expressions.md, "Values"): a printed value is an expression that gives the same value.
 */
class test_asmSimple_valueNotation {

    private fun readBack(typesDomain: TypesDomain, self: AsmValue, printed: String): String {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(typesDomain, null, issues, LocationMapDefault()))
        val selfType = typesDomain.findTypeByQualifiedNameOrNull(self.qualifiedTypeName)!!
        val evc = EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, selfType.type()))
        val r = interpreter.evaluateStr(evc, printed)
        assertTrue(issues.all.isEmpty(), issues.all.toString())
        return with(AnyExt) { r.self.asString() }
    }

    @Test
    fun object_with_lists_round_trips() {
        val proc = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR)).processor!!
        val asm = proc.process(SHAPES_SENTENCE).asm!!
        val root = asm.root[0] as AsmValue
        val printed = root.asString()
        assertEquals(printed, readBack(proc.typesDomain, root, printed))
    }

    @Test
    fun collections_round_trip() {
        val proc = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR)).processor!!
        val root = proc.process(SHAPES_SENTENCE).asm!!.root[0] as AsmValue
        for (e in listOf(
            "List()",
            "List(1, 2)",
            "Set('a', 'b')",
            "OrderedSet('a', 'b')",
            "Bag(1, 1)",
            "Map(Pair('a', 1), Pair('b', 2))",
            "Pair('a', 1)",
            "ListSeparated('a', '+', 'b', '-', 'c')",
            "List('a', 'b').separatedBy(',')",
        )) {
            val v = readBack(proc.typesDomain, root, e)
            assertEquals(v, readBack(proc.typesDomain, root, v), e)
        }
    }

    @Test
    fun imported_namespace_gives_simple_names() {
        val proc = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR)).processor!!
        val asm = proc.process("circle c").asm!!
        assertEquals("example.Shapes.Unit() { itemList := List(example.Shapes.Circle() {", asm.asString().lines()[0])
        assertEquals("Unit() { itemList := List(Circle() {", asm.asString(imports = listOf(Import("example.Shapes"))).lines()[0])
    }

    @Test
    fun locator_asString_and_parse() {
        // I12, N2 (David 16 Dec 2026)
        val cases = mapOf(
            "scope:/a/b" to ReferenceLocator(ReferenceLocator.Kind.SCOPE, true, listOf("a", "b")),
            "scope:a" to ReferenceLocator(ReferenceLocator.Kind.SCOPE, false, listOf("a")),
            "global:/x/y/z" to ReferenceLocator(ReferenceLocator.Kind.GLOBAL, true, listOf("x", "y", "z")),
            "global:/a\\/b/c\\\\d" to ReferenceLocator(ReferenceLocator.Kind.GLOBAL, true, listOf("a/b", "c\\d")),
        )
        cases.forEach { (text, loc) ->
            assertEquals(loc, ReferenceLocator.parse(text).getOrThrow(), text)
            assertEquals(text, loc.asString())
        }
        listOf("a/b", "other:/a", "global:a", "scope:/", "scope:a//b", "scope:a\\b").forEach { text ->
            assertTrue(ReferenceLocator.parse(text).isFailure, text)
        }
    }

    @Test
    fun reference_round_trips() {
        // David 16 Dec 2026: a reference prints as '&{ <locator> : T }' and reads back as an unresolved reference with that locator and T
        val proc = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR)).processor!!
        val root = proc.process(SHAPES_SENTENCE).asm!!.root[0] as AsmValue
        for (e in listOf(
            "&{ 'scope:a/b' : example.Shapes.Circle }",
            "&{ 'scope:/p/a\\\\/b' : example.Shapes.Circle }",
            "&{ 'global:/x/y' : example.Shapes.Circle }",
        )) {
            val v = readBack(proc.typesDomain, root, e)
            assertEquals(e, v, e)
            assertEquals(v, readBack(proc.typesDomain, root, v), e)
        }
        val ref = AsmReferenceSimple.fromLocator(ReferenceLocator.parse("scope:/p/a").getOrThrow())
        assertEquals("&{ 'scope:/p/a' : Any }", ref.asString())
    }

    @Test
    fun reference_constructed_as_an_object_reads_back() {
        // RF1: 'Reference<T>() { locator := .. }' is an ordinary construction of the std Reference, the same value as '&{ .. : T }'
        val proc = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR)).processor!!
        val root = proc.process(SHAPES_SENTENCE).asm!!.root[0] as AsmValue
        val v = readBack(proc.typesDomain, root, "Reference<example.Shapes.Circle>() { locator := 'scope:a/b' }")
        assertEquals("&{ 'scope:a/b' : example.Shapes.Circle }", v)
    }

    @Test
    fun reference_with_an_invalid_locator_is_an_error() {
        val proc = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR)).processor!!
        val root = proc.process(SHAPES_SENTENCE).asm!!.root[0] as AsmValue
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(proc.typesDomain, null, issues, LocationMapDefault()))
        val selfType = proc.typesDomain.findTypeByQualifiedNameOrNull(root.qualifiedTypeName)!!
        interpreter.evaluateStr(EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(root, selfType.type())), "&{ 'global:a' : example.Shapes.Circle }")
        assertTrue(issues.errors.any { it.message.contains("a 'global:' locator is always absolute") }, issues.toString())
    }
}
