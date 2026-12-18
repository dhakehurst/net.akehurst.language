/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.style.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.CompletionItem
import net.akehurst.language.api.processor.CompletionItemKind
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.style.asm.AglStyleDomainDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_CompletionProvider {

    private companion object {
        val aglProc = Agl.registry.agl.style.processor!!

        fun grammarFor(grammarStr: String): GrammarDomain {
            return Agl.registry.agl.grammar.processor?.process(grammarStr)?.asm!!
        }

        fun test(grammarStr: String, sentence: String, position: Int, expected: List<CompletionItem>) {
            val testGrammar = grammarFor(grammarStr)
            val context = contextFromGrammar(testGrammar)
            val actual = aglProc.expectedItemsAt(sentence, position, Agl.options {
                completionProvider {
                    sentenceContext(context)
                }
            })
            assertTrue(actual.issues.errors.isEmpty(), actual.issues.toString())
            assertEquals(expected.joinToString("\n"), actual.items.joinToString("\n"))
        }
    }

    @Test
    fun atStart() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = ""
        val expected = listOf(
            CompletionItem(kind = CompletionItemKind.SEGMENT, label = "namespace", text = "<namespace>"),
            CompletionItem(kind = CompletionItemKind.SEGMENT, label = "unit", text = "<namespace> <styleSet>"),
            CompletionItem(kind = CompletionItemKind.LITERAL, label = "'namespace'", text = "namespace")
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun before_Selector() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { "
        val expected = listOf(
            CompletionItem(kind=CompletionItemKind.REFERRED, label="GrammarRule", text="S"),
            CompletionItem(kind=CompletionItemKind.REFERRED, label="TerminalSymbol", text="'a'"),
            CompletionItem(kind=CompletionItemKind.SEGMENT, label="rule", text="<rule>"),
            CompletionItem(kind=CompletionItemKind.SEGMENT, label="typeImport", text="<typeImport>"),
            CompletionItem(kind=CompletionItemKind.LITERAL, label="'$$'", text="$$"),
            CompletionItem(kind=CompletionItemKind.LITERAL, label="'identify'", text="identify"),
            CompletionItem(kind=CompletionItemKind.LITERAL, label="'import-types'", text="import-types"),
            CompletionItem(kind=CompletionItemKind.LITERAL, label="'refers-to'", text="refers-to"),
            CompletionItem(kind=CompletionItemKind.LITERAL, label="'type'", text="type"),
            CompletionItem(kind=CompletionItemKind.LITERAL, label="'}'", text="}"),
            CompletionItem(CompletionItemKind.LITERAL, "SPECIAL_IDENTIFIER", "\$keyword"),
            CompletionItem(CompletionItemKind.LITERAL, "SPECIAL_IDENTIFIER", "\$nostyle"),
            CompletionItem(CompletionItemKind.PATTERN, "PATTERN", "<PATTERN>"),
            CompletionItem(kind=CompletionItemKind.PATTERN, label= "SPECIAL_IDENTIFIER", text="<SPECIAL_IDENTIFIER>"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_Selector() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S "
        val expected = listOf(
            CompletionItem(CompletionItemKind.SEGMENT, "rule", "{\n  <STYLE_ID>: <STYLE_VALUE>;\n}"),
            CompletionItem(CompletionItemKind.LITERAL, "rule", "{"),
            CompletionItem(CompletionItemKind.LITERAL, "selectorAndComposition", ","),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_SelectorAndComposition() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S, "
        val expected = listOf(
            CompletionItem(CompletionItemKind.REFERRED, "GrammarRule", "S"),
            CompletionItem(CompletionItemKind.REFERRED, "TerminalSymbol", "'a'"),
            CompletionItem(CompletionItemKind.SEGMENT, "selectorSingle", "<selectorSingle>"),
            CompletionItem(CompletionItemKind.LITERAL, "'identify'", "identify"),
            CompletionItem(CompletionItemKind.LITERAL, "'refers-to'", "refers-to"),
            CompletionItem(CompletionItemKind.LITERAL, "'type'", "type"),
            CompletionItem(CompletionItemKind.LITERAL, "SPECIAL_IDENTIFIER", "\$keyword"),
            CompletionItem(CompletionItemKind.LITERAL, "SPECIAL_IDENTIFIER", "\$nostyle"),
            CompletionItem(CompletionItemKind.PATTERN, "PATTERN", "<PATTERN>"),
            CompletionItem(CompletionItemKind.PATTERN, "SPECIAL_IDENTIFIER", "<SPECIAL_IDENTIFIER>"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_RuleStart() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S {"
        val expected = listOf(
            CompletionItem(CompletionItemKind.SEGMENT, "style", "<STYLE_ID>: <STYLE_VALUE>;"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "foreground"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "background"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "font-style"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "font-weight"),
            CompletionItem(CompletionItemKind.LITERAL, "rule", "}"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_STYLE_ID() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S { foreground"
        val expected = listOf(
            CompletionItem(CompletionItemKind.LITERAL, "style", ":"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_style_colon() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S { foreground:"
        val expected = listOf(
            // SD7: the values that fit 'foreground'
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "<colour>"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_style_colon_WS() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S { foreground: "
        val expected = listOf(
            // SD7: the values that fit 'foreground'
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "<colour>"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_STYLE_VALUE() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S { foreground: blue"
        val expected = listOf(
            CompletionItem(CompletionItemKind.LITERAL, "style", ";"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_style_end() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S { foreground: blue;"
        val expected = listOf(
            CompletionItem(CompletionItemKind.SEGMENT, "style", "<STYLE_ID>: <STYLE_VALUE>;"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "foreground"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "background"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "font-style"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_ID", "font-weight"),
            CompletionItem(CompletionItemKind.LITERAL, "rule", "}"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    @Test
    fun after_rule_end() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = "namespace test styles StyleSet { S { foreground: blue; }"
        val expected = listOf(
            CompletionItem(CompletionItemKind.REFERRED, "GrammarRule", "S"),
            CompletionItem(CompletionItemKind.REFERRED, "TerminalSymbol", "'a'"),
            CompletionItem(CompletionItemKind.SEGMENT, "rule", "<rule>"),
            CompletionItem(CompletionItemKind.LITERAL, "'$$'", "$$"),
            CompletionItem(CompletionItemKind.LITERAL, "'identify'", "identify"),
            CompletionItem(CompletionItemKind.LITERAL, "'refers-to'", "refers-to"),
            CompletionItem(CompletionItemKind.LITERAL, "'type'", "type"),
            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
            CompletionItem(CompletionItemKind.LITERAL, "SPECIAL_IDENTIFIER", "\$keyword"),
            CompletionItem(CompletionItemKind.LITERAL, "SPECIAL_IDENTIFIER", "\$nostyle"),
            CompletionItem(CompletionItemKind.PATTERN, "PATTERN", "<PATTERN>"),
            CompletionItem(CompletionItemKind.PATTERN, "SPECIAL_IDENTIFIER", "<SPECIAL_IDENTIFIER>"),
        )
        test(grammarStr, sentence, sentence.length, expected)
    }

    // SD6: after 'type', 'identify' or 'refers-to' the types of the context are offered
    private fun testWithTypes(sentence: String, expected: List<CompletionItem>) {
        val lp = Agl.processorFromStringSimple(GrammarString("namespace test grammar Test { S = A B ; A = 'a' ; B = 'b' ; }")).processor!!
        val context = contextFromGrammar(lp.grammarDomain!!).union(contextFromTypesDomain(lp.typesDomain))
        val actual = aglProc.expectedItemsAt(sentence, sentence.length, Agl.options { completionProvider { sentenceContext(context) } })
        assertTrue(actual.issues.errors.isEmpty(), actual.issues.toString())
        assertEquals(expected.joinToString("\n"), actual.items.joinToString("\n"))
        assertEquals(expected.map { it.description }, actual.items.map { it.description })
    }

    private fun typeItem(text: String, qualified: String) = CompletionItem(CompletionItemKind.REFERRED, "TypeDefinition", text).also { it.description = qualified }

    // 'type' alone can also be a selector for a grammar rule named 'type', so '{' and ',' are offered too
    private val afterTypeAlone = listOf(
        CompletionItem(CompletionItemKind.SEGMENT, "rule", "{\n  <STYLE_ID>: <STYLE_VALUE>;\n}"),
        CompletionItem(CompletionItemKind.LITERAL, "rule", "{"),
        CompletionItem(CompletionItemKind.LITERAL, "selectorAndComposition", ","),
    )

    @Test
    fun after_type__types_of_own_namespace_simple_names() = testWithTypes(
        "namespace test styles Test { type ",
        listOf(typeItem("S", "test.Test.S"), typeItem("A", "test.Test.A"), typeItem("B", "test.Test.B")) + afterTypeAlone
    )

    @Test
    fun after_refers_to__types() = testWithTypes(
        "namespace test styles Test { refers-to ",
        // EP48: no rule can be named 'refers-to' (identifiers have no '-'), so only types follow it
        listOf(typeItem("S", "test.Test.S"), typeItem("A", "test.Test.A"), typeItem("B", "test.Test.B"))
    )

    @Test
    fun after_type__types_of_other_namespace_qualified() = testWithTypes(
        "namespace test styles Other { type ",
        listOf(typeItem("test.Test.S", "test.Test.S"), typeItem("test.Test.A", "test.Test.A"), typeItem("test.Test.B", "test.Test.B")) + afterTypeAlone
    )

    @Test
    fun after_type__types_of_import_types_simple_names() = testWithTypes(
        "namespace test styles Other { import-types test.Test type ",
        listOf(typeItem("S", "test.Test.S"), typeItem("A", "test.Test.A"), typeItem("B", "test.Test.B")) + afterTypeAlone
    )

    // SD7: the values offered fit the name of the declaration
    private val grammarS = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """

    @Test
    fun after_font_style_colon() = test(
        grammarS, "namespace test styles StyleSet { S { font-style: ", 49,
        listOf(
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "italic"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "normal"),
        )
    )

    @Test
    fun after_font_weight_colon__second_declaration() = test(
        grammarS, "namespace test styles StyleSet { S { foreground: red; font-weight: ", 67,
        listOf(
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "bold"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "normal"),
        )
    )

    @Test
    fun after_unknown_name_colon() = test(
        grammarS, "namespace test styles StyleSet { S { text-decoration: ", 54,
        listOf(
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "<colour>"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "bold"),
            CompletionItem(CompletionItemKind.LITERAL, "STYLE_VALUE", "italic"),
        )
    )
}
