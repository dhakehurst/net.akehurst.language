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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP49 (David 2026-12-09): a type name in an asm-transform rule ('T()', 'as T', 'is T') is looked up the same way when the rules are
 * checked and when they are evaluated: the grammar's own types, extended/embedded grammars, 'import-types', std.
 * A qualified name names the type directly. A name that is not found is a static ERROR.
 */
class test_AsmTransformSemanticAnalyser_typeNames {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = 'item' NAME part ;
                part = 'part' NAME ;
                leaf NAME = "[A-Z][a-z]*" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Item {
                var name: String
                cmp var other: Item?
                cmp var p: Part?
              }
              data Part {
                var name: String
              }
        """.trimIndent()

        fun transform(itemBody: String, partRule: String) = """
            namespace test
            asm-transform Test {
                #override-default-transform
                import-types test.model
                unit: children as List<Item>
                item: Item() { $itemBody }
                $partRule
            }
        """.trimIndent()

        const val PART_RULE = "part: Part() { name := child[1] }"

        fun staticIssues(itemBody: String, partRule: String = PART_RULE): List<LanguageIssue> {
            val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
            val res = AsmTransformDomainDefault.fromString(
                contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
                AsmTransformString(transform(itemBody, partRule))
            )
            return res.allIssues.toList()
        }

        fun process(itemBody: String, partRule: String = PART_RULE, staticErrorsExpected: Boolean = false): Pair<List<LanguageIssue>, String?> {
            val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(transform(itemBody, partRule)))
            if (staticErrorsExpected.not()) assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val r = pr.processor!!.process("item Abc part Xyz")
            return Pair(r.allIssues.filter { it.message.contains("No context provided").not() }, r.asm?.asString())
        }
    }

    @Test
    fun cast_to_imported_type__typed_statically() {
        // before EP49 'as Item' did not see 'import-types', the value was not checked
        val w = staticIssues("name := child[2] as Item").filter { it.kind == LanguageIssueKind.ERROR }
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].message.contains("'test.model.Item'"), w.toString())
    }

    @Test
    fun cast_to_qualified_imported_type__typed_statically() {
        val w = staticIssues("name := child[2] as test.model.Item").filter { it.kind == LanguageIssueKind.ERROR }
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].message.contains("'test.model.Item'"), w.toString())
    }

    @Test
    fun grammar_type_before_imported__static_and_evaluation_agree() {
        // rule 'part' keeps its default type test.Test.Part (a grammar type), which comes before the imported test.model.Part
        val w = staticIssues("name := child[1] p := child[2] as Part", "").filter { it.kind == LanguageIssueKind.ERROR }
        assertEquals(1, w.size, w.toString())
        assertTrue(w[0].message.contains("'test.Test.Part'"), w.toString())
        // before EP49 the evaluation cast to test.model.Part and gave $nothing
        // (the static EP45 error above does not stop the evaluation)
        val (issues, asm) = process("name := child[1] p := child[2] as Part", "", staticErrorsExpected = true)
        assertTrue(issues.none { it.message.contains("Cannot cast") }, issues.toString())
        // F7 (store check, Part I Q5): the test.Test.Part the cast gives does not fit 'p: test.model.Part', so it is not stored
        assertTrue(issues.any { it.code == net.akehurst.language.expressions.processor.ExpressionsIssues.EXP_150_STORE_CHECK.code && it.message.contains("'test.Test.Part'") }, issues.toString())
        assertTrue(asm!!.contains("p := ").not(), asm)
    }

    @Test
    fun created_imported_type() {
        val (issues, asm) = process("name := child[1] other := Item() { name := 'x' }")
        assertTrue(issues.isEmpty(), issues.toString())
        assertTrue(asm!!.contains("other := test.model.Item()"), asm)
    }

    @Test
    fun is_imported_type() {
        val (issues, asm) = process("name := when { child[2] is Part -> 'yes' else -> 'no' }")
        assertTrue(issues.isEmpty(), issues.toString())
        assertTrue(asm!!.contains("name := 'yes'"), asm)
    }

    @Test
    fun cast_to_unknown_type__error() {
        val e = staticIssues("name := child[1] as Foo").filter { it.kind == LanguageIssueKind.ERROR }
        assertEquals(listOf("Type 'Foo' not found (in the transformation rule for 'item')"), e.map { it.message })
    }

    @Test
    fun is_unknown_type__error() {
        val e = staticIssues("name := when { child[2] is Foo -> 'yes' else -> 'no' }").filter { it.kind == LanguageIssueKind.ERROR }
        assertEquals(listOf("Type 'Foo' not found (in the transformation rule for 'item')"), e.map { it.message })
    }

    @Test
    fun create_unknown_type__error() {
        val e = staticIssues("name := child[1] other := Foo() { }").filter { it.kind == LanguageIssueKind.ERROR }
        assertEquals(listOf("Type 'Foo' not found (in the transformation rule for 'item')"), e.map { it.message })
    }

    @Test
    fun unknown_type_argument__error() {
        val e = staticIssues("name := child[1] other := (children as List<Foo>).first").filter { it.kind == LanguageIssueKind.ERROR }
        assertEquals(listOf("Type 'Foo' not found (in the transformation rule for 'item')"), e.map { it.message })
    }
}
