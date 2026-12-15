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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The value notation (5_Documentation/dsl/expressions.md, "Values"): a printed value is an expression that gives the same value.
 */
class test_asmSimple_valueNotation {

    private fun readBack(typesDomain: TypesDomain, self: AsmValue, printed: String): String {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(typesDomain, null, issues, LocationMapDefault()))
        val selfType = typesDomain.findByQualifiedNameOrNull(self.qualifiedTypeName)!!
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
        assertEquals("example.Shapes.Unit() { item := List(example.Shapes.Circle() {", asm.asString().lines()[0])
        assertEquals("Unit() { item := List(Circle() {", asm.asString(imports = listOf(Import("example.Shapes"))).lines()[0])
    }
}
