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
package net.akehurst.language.agl.syntaxAnalyser

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The values made by the syntax analyser have the types generated for them (thread "Make generated values match generated types", 30 Dec 2026):
 * - a union of tuple types of a recursive rule keeps every alternative (the tuples are compared only once their fields are known),
 * - a tuple value read back from a list has the type of its fields (Part I, V-Tuple), not the bare 'TupleType',
 * - a grammar rule whose right-hand side is one embedded item runs its own transform rule (Part IV: a non-terminal gives the value of the transform's rule for it).
 */
class test_SyntaxAnalyser_valuesMatchTypes {

    @Test
    fun union_of_tuples_of_a_recursive_rule__keeps_every_alternative() {
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                s = d ;
                d = ID | f ;
                f = d '(' ID ')' | d '[' ID? ']' ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        val f = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.F"))
        assertTrue(f is UnionType, "F: $f")
        assertEquals(2, f.alternatives.size, f.alternatives.toString())
        for (sentence in listOf("a(b)", "a[]", "a[b](c)")) {
            val r = proc.process(sentence)
            assertTrue(r.allIssues.errors.isEmpty(), "$sentence: ${r.allIssues}")
        }
    }

    private fun okOf(grammar: String, okExpression: String, sentence: String): String {
        val transform = """
            #override-default-transform
            #create-missing-types
            namespace test
            asm-transform Test {
                u: U() { ok := $okExpression }
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammar), transformStr = AsmTransformString(transform))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process(sentence)
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        return r.asm!!.asString()
    }

    @Test
    fun tuple_value_read_back_from_a_list__has_the_type_of_its_fields() {
        // 's' is a List of tuples (default rule); its elements, read back, were typed 'TupleType<>'
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                u = s ;
                s = [ (ID ':' ID) / ',' ]+ ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        val asm = okOf(grammar, "child[0][0] is TupleType<id: String, id2: String>", "a : b, c : d")
        assertTrue(asm.contains("ok := true"), asm)
    }

    @Test
    fun tuple_value_is_typed_by_its_fields_values() {
        // V-Tuple: field 'id' holds a list recorded as List<Any> whose elements are Strings
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                u = s ;
                s = ID* ':' ID | '#' ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        val asm = okOf(grammar, "child[0] is TupleType<id: List<String>, id2: String>", "a b : c")
        assertTrue(asm.contains("ok := true"), asm)
    }

    private val embeddingGrammar = """
        namespace test
        grammar Struct {
            skip leaf WS = "\s+" ;
            stmt = ent | use ;
            ent = 'entity' NAME ';' ;
            use = 'use' NAME ';' ;
            leaf NAME = "[A-Za-z]+" ;
        }
        grammar All {
            skip leaf WS = "\s+" ;
            unit = s* ;
            s = Struct::stmt ;
        }
    """.trimIndent()

    @Test
    fun rule_of_one_embedded_item__runs_its_generated_transform_rule() {
        val proc = Agl.processorFromStringSimple(GrammarString(embeddingGrammar)).processor!!
        val s = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.All.S"))
        assertTrue(null != s, "type S")
        for (streaming in listOf(false, true)) {
            val r = proc.process("entity E ; use E ;", proc.optionsDefault().also { it.syntaxAnalysis.streaming = streaming })
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            val expected = """
                List(
                  test.All.S() { stmt := test.Struct.Ent() { name := 'E' } },
                  test.All.S() { stmt := test.Struct.Use() { name := 'E' } }
                )
            """.trimIndent()
            assertEquals(expected, r.asm!!.asString().trim(), "streaming=$streaming")
        }
    }

    @Test
    fun rule_of_one_embedded_item__runs_its_written_transform_rule() {
        val transform = """
            #override-default-transform
            #create-missing-types
            namespace test
            asm-transform Struct { }
            asm-transform All {
                s: Wrap() { inner := child[0] }
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(embeddingGrammar), transformStr = AsmTransformString(transform))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("entity E ;")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertEquals("List(test.All.Wrap() { inner := test.Struct.Ent() { name := 'E' } })", r.asm!!.asString().trim())
    }
}
