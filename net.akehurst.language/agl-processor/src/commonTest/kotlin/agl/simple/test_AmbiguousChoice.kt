/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.types.asm.Ambiguity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * An ambiguous choice 'a || b' gives all its readings (Q13, Q14, DP49): the value is a std Ambiguity<T> holding one reading per alternative
 * that has a reading, in alternative order. A subtree shared by two readings is transformed once per reading (DP50a).
 */
class test_AmbiguousChoice {

    private fun processor(rules: String, transform: String? = null): LanguageProcessor<Asm, SentenceContext> {
        val grammarStr = "namespace test\ngrammar Test {\n  skip leaf WS = \"\\s+\" ;\n$rules\n}"
        val res = Agl.processorFromStringSimple(GrammarString(grammarStr), transformStr = transform?.let { AsmTransformString(it) })
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        return res.processor!!
    }

    private fun ambiguityOf(proc: LanguageProcessor<Asm, SentenceContext>, sentence: String, property: String): Ambiguity<*> {
        val res = proc.process(sentence)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val root = res.asm!!.root.single() as AsmStructure
        return root.getProperty(PropertyValueName(property)) as Ambiguity<*>
    }

    private fun AsmStructure.prop(name: String) = this.getProperty(PropertyValueName(name))

    @Test
    fun generated_type_and_rule() {
        val proc = processor("S = E ; E = X || Y ; X = 'a' ; Y = 'a' ;")
        val types = proc.typesDomain.asString().lines().dropWhile { !it.contains("namespace test.Test") }.joinToString("\n") { it.trimEnd() }
        assertTrue(types.contains("cmp var str e: Ambiguity<E>"), types)
        // Part IV: the readings' type is the join of the alternatives' types, a supertype as for '|'
        assertTrue(types.contains("data X : E"), types)
        assertTrue(types.contains("data Y : E"), types)
        val expectedRule = """
            E: Ambiguity(alternative := List(when {
              ${'$'}ambiguity[0] != ${'$'}nothing -> tuple { v := ${'$'}ambiguity[0][0] }
              else -> ${'$'}nothing
            }, when {
              ${'$'}ambiguity[1] != ${'$'}nothing -> tuple { v := ${'$'}ambiguity[1][0] }
              else -> ${'$'}nothing
            }).filter({ x -> x != ${'$'}nothing }).map({ x -> x.v })) { }
        """.trimIndent()
        val transform = proc.transformDomain.asString()
        assertTrue(transform.contains(expectedRule.lines().first()), transform)
        assertTrue(transform.replace(Regex("\\s+"), " ").contains(expectedRule.replace(Regex("\\s+"), " ")), transform)
    }

    @Test
    fun reading_whose_value_is_nothing_is_kept() {
        // Part IV (5): the filter tests the place, not the value: both readings of the empty text are kept, their values are ${'$'}nothing
        val proc = processor("S = E 'z' ; E = X? || Y? ; X = 'a' ; Y = 'a' ;")
        val amb = ambiguityOf(proc, "z", "e")
        assertEquals(listOf<Any?>(null, null), amb.alternative.map { if (it is net.akehurst.language.asm.api.AsmNothing) null else it })
        val ambA = ambiguityOf(proc, "a z", "e")
        assertEquals(listOf("X", "Y"), ambA.alternative.map { (it as AsmStructure).typeName.value })
    }

    @Test
    fun all_readings_in_alternative_order() {
        val proc = processor("S = E ; E = X || Y ; X = 'a' ; Y = 'a' ;")
        val amb = ambiguityOf(proc, "a", "e")
        assertEquals(listOf("X", "Y"), amb.alternative.map { (it as AsmStructure).typeName.value })
    }

    @Test
    fun one_reading_is_still_an_ambiguity() {
        val proc = processor("S = E ; E = N A || N I ; A = '(' ')' ; I = '[' ']' ; leaf N = 'n' ;")
        val amb0 = ambiguityOf(proc, "n()", "e")
        assertEquals(1, amb0.alternative.size)
        assertEquals("n", (amb0.alternative[0] as AsmStructure).prop("n").toString())
        assertTrue((amb0.alternative[0] as AsmStructure).hasProperty(PropertyValueName("a")))
        val amb1 = ambiguityOf(proc, "n[]", "e")
        assertEquals(1, amb1.alternative.size)
        assertTrue((amb1.alternative[0] as AsmStructure).hasProperty(PropertyValueName("i")))
    }

    @Test
    fun shared_subtree_has_its_own_objects_in_each_reading() {
        // DP50a: X is one subtree of the parse tree in both readings
        val proc = processor("S = E ; E = X A || X I ; X = N ; A = 'a' ; I = 'a' ; leaf N = 'n' ;")
        val amb = ambiguityOf(proc, "n a", "e")
        assertEquals(2, amb.alternative.size)
        val x0 = (amb.alternative[0] as AsmStructure).prop("x") as AsmStructure
        val x1 = (amb.alternative[1] as AsmStructure).prop("x") as AsmStructure
        assertNotSame(x0, x1)
        assertNotEquals(x0.parsePath, x1.parsePath)
        assertEquals("n", x0.prop("n").toString())
        assertEquals("n", x1.prop("n").toString())
    }

    @Test
    fun inline_ambiguous_choice() {
        val proc = processor("S = 'x' (X || Y) ; X = 'a' ; Y = 'a' ;")
        val types = proc.typesDomain.asString()
        assertTrue(types.contains("Ambiguity<S\$1>"), types)
        val amb = ambiguityOf(proc, "x a", "\$choice")
        assertEquals(listOf("X", "Y"), amb.alternative.map { (it as AsmStructure).typeName.value })
    }

    @Test
    fun literal_only_alternatives_are_empty_tuples() {
        val proc = processor("S = E ; E = 'a' 'b' || 'a' 'b' ;")
        val types = proc.typesDomain.asString()
        assertTrue(types.contains("Ambiguity<TupleType<>>"), types)
        assertEquals(2, ambiguityOf(proc, "a b", "e").alternative.size)
    }

    @Test
    fun written_rule_reads_the_places() {
        val transform = """
            #override-default-transform
            namespace test
            asm-transform Test {
                E: tuple {
                    first := ${'$'}ambiguity[0] != ${'$'}nothing
                    x := ${'$'}ambiguity[0][0]
                    y := ${'$'}ambiguity[1][0]
                }
            }
        """.trimIndent()
        val proc = processor("S = E ; E = X || Y ; X = 'a' ; Y = 'a' ;", transform)
        assertTrue(proc.allIssues.errors.isEmpty(), proc.allIssues.toString())
        // Part IV: '\$ambiguity[k][i]' has the type of item i of alternative k, nullable; S.e has the written rule's type (N1)
        val types = proc.typesDomain.asString()
        assertTrue(types.contains("e: TupleType<first:Boolean, cmp x:X?, cmp y:Y?>"), types)
        val res = proc.process("a")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val e = (res.asm!!.root.single() as AsmStructure).prop("e") as AsmStructure
        assertEquals("true", e.prop("first").toString())
        assertEquals("X", (e.prop("x") as AsmStructure).typeName.value)
        assertEquals("Y", (e.prop("y") as AsmStructure).typeName.value)
    }

    @Test
    fun issue_in_shared_subtree_reported_once() {
        // third recheck N11: the copies of one subtree raise the same issue, it is reported once
        val transform = """
            #override-default-transform
            namespace test
            asm-transform Test {
                X: tuple { v := Map(Pair('a', 1))[child[0]] }
            }
        """.trimIndent()
        val proc = processor("S = E ; E = X A || X I ; X = N ; A = 'a' ; I = 'a' ; leaf N = 'n' ;", transform)
        val res = proc.process("n a")
        val missing = res.allIssues.errors.filter { it.code?.value == "EXP-126" }
        assertEquals(1, missing.size, res.allIssues.toString())
    }
}
