/**
 * Copyright (C) 2018 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CompletionItem
import net.akehurst.language.api.processor.CompletionItemKind
import kotlin.test.Test
import kotlin.test.assertEquals

class test_AglGrammar_expectedItemsAt {

    @Test
    fun empty_0() {

        val sentence = ""
        val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, 0)

        val expected = listOf<CompletionItem>(
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "<namespace>"),
            CompletionItem(CompletionItemKind.SEGMENT, "option", "<option>"),
            CompletionItem(CompletionItemKind.SEGMENT, "unit", "<option> <namespace>"),
            CompletionItem(CompletionItemKind.LITERAL, "'#'", "#"),
            CompletionItem(CompletionItemKind.LITERAL, "'namespace'", "namespace"),
        )
        assertEquals(0, result.offset)
        assertEquals(expected.joinToString("\n"), result.items.joinToString("\n"))
    }

    @Test
    fun WS_0() {

        val sentence = " "
        val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, 0)

        val expected = listOf<CompletionItem>(
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "<namespace>"),
            CompletionItem(CompletionItemKind.SEGMENT, "option", "<option>"),
            CompletionItem(CompletionItemKind.SEGMENT, "unit", "<option> <namespace>"),
            CompletionItem(CompletionItemKind.LITERAL, "'#'", "#"),
            CompletionItem(CompletionItemKind.LITERAL, "'namespace'", "namespace"),
        )

        assertEquals(0, result.offset)
        assertEquals(expected, result.items)
    }

    @Test
    fun WS_1() {

        val sentence = " "
        val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, 1)

        val expected = listOf<CompletionItem>(
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "<namespace>"),
            CompletionItem(CompletionItemKind.SEGMENT, "option", "<option>"),
            CompletionItem(CompletionItemKind.SEGMENT, "unit", "<option> <namespace>"),
            CompletionItem(CompletionItemKind.LITERAL, "'#'", "#"),
            CompletionItem(CompletionItemKind.LITERAL, "'namespace'", "namespace"),
        )

        assertEquals(0, result.offset)
        assertEquals(expected, result.items)
    }

    @Test
    fun namespace_1_to_8() {

        val sentence = "namespace"
        for (pos in 1..8) {
            println("complete '$sentence' at position $pos")
            val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, pos)

            val expected = listOf<CompletionItem>(
                CompletionItem(CompletionItemKind.LITERAL, "'namespace'", "namespace"),
            )

            assertEquals(pos, result.offset)
            assertEquals(expected, result.items)
        }
    }

    @Test
    fun namespace_9() {

        val sentence = "namespace"
        val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, 9)

        // the word is complete (no literal starts with it, other than itself), so what comes next is expected (q38)
        val expected = listOf<CompletionItem>(
            CompletionItem(CompletionItemKind.SEGMENT, "possiblyQualifiedName", "<possiblyQualifiedName>"),
            CompletionItem(CompletionItemKind.PATTERN, "IDENTIFIER", "<IDENTIFIER>")
        )

        assertEquals(0, result.offset)
        assertEquals(expected, result.items)
    }

    @Test
    fun namespace_WS() {

        val sentence = "namespace "
        val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, sentence.length)

        val expected = listOf<CompletionItem>(
            CompletionItem(CompletionItemKind.SEGMENT, "possiblyQualifiedName", "<possiblyQualifiedName>"),
            CompletionItem(CompletionItemKind.PATTERN, "IDENTIFIER", "<IDENTIFIER>")
        )

        assertEquals(0, result.offset)
        assertEquals(expected, result.items)
    }

    @Test
    fun namespace_WS_n_WS() {

        val sentence = "namespace n "
        val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, sentence.length, options = Agl.options { completionProvider { depth(1) } })

        val expected = listOf<CompletionItem>(
            // B32a: a grammar may have no rules of its own ('rule*')
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> <extends> { }"),
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> <extends> { <rule> }"),
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> <extends> { <option> }"),
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> <extends> { <option> <rule> }"),
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> { }"),
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> { <rule> }"),
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> { <option> }"),
            CompletionItem(CompletionItemKind.SEGMENT, "grammar", "grammar <IDENTIFIER> { <option> <rule> }"),
            CompletionItem(CompletionItemKind.SEGMENT, "import", "import <possiblyQualifiedName>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName> <grammar>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName> <import>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName> <import> <grammar>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName> <option>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName> <option> <grammar>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName> <option> <import>"),
            CompletionItem(CompletionItemKind.SEGMENT, "namespace", "namespace <possiblyQualifiedName> <option> <import> <grammar>"),
            CompletionItem(CompletionItemKind.SEGMENT, "option", "# <OPTION_NAME> : <optionValue>"),
            CompletionItem(CompletionItemKind.SEGMENT, "option", "# <OPTION_NAME>"),
            CompletionItem(CompletionItemKind.LITERAL, "'#'", "#"),
            CompletionItem(CompletionItemKind.LITERAL, "'.'", "."),
            CompletionItem(CompletionItemKind.LITERAL, "'grammar'", "grammar"),
            CompletionItem(CompletionItemKind.LITERAL, "'import'", "import"),
            CompletionItem(CompletionItemKind.LITERAL, "'namespace'", "namespace"),
        )

        assertEquals(0, result.offset)
        assertEquals(expected.size, result.items.size, result.items.joinToString("\n"))
        assertEquals(expected.joinToString("\n"), result.items.joinToString("\n"))
    }

    @Test
    fun namespace_WS_n_grammar_WS() {

        val sentence = "namespace n grammar "
        val result = Agl.registry.agl.grammar.processor!!.expectedItemsAt(sentence, sentence.length)

        val expected = listOf<CompletionItem>(
            CompletionItem(CompletionItemKind.PATTERN, "IDENTIFIER", "<IDENTIFIER>")
        )

        assertEquals(0, result.offset)
        assertEquals(expected, result.items)
    }
}
