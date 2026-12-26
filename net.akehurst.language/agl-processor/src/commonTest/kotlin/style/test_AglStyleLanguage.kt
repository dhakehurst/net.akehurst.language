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

package net.akehurst.language.agl.grammar.style

import net.akehurst.language.agl.Agl
import net.akehurst.language.style.processor.AglStyleIssues
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.style.api.AglStyleMetaRule
import net.akehurst.language.style.api.AglStyleTerminalSelector
import net.akehurst.language.style.api.AglStyleTagRule
import net.akehurst.language.style.api.AglStyleValueLiteral
import net.akehurst.language.style.api.AglStyleValueToken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue


class test_AglStyleLanguage {

    private companion object {
        val aglProc = Agl.registry.agl.style.processor!!
        val testGrammar = Agl.registry.agl.grammar.processor?.process(
            """
            namespace test
            
            grammar Test {
                skip WS = "\s+" ;
            
                unit = declaration* ;
                declaration = datatype | primitive ;
                primitive = 'primitive' ID ;
                datatype = 'datatype' ID '{' property* '}' ;
                property = ID ':' typeReference ;
                typeReference = type typeArguments? ;
                typeArguments = '<' [typeReference / ',']+ '>' ;
            
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
                leaf type = ID;
            
                // not marked as leaf so can use to test patterns
                COMMENT = "\"(\\?.)*\"" ;
                INT = "[0-9]+" ;
            }
        """.trimIndent()
        )?.asm!!

        fun process(sentence: String) = aglProc.process(
            sentence,
            Agl.options {
                semanticAnalysis { sentenceContext(contextFromGrammar(testGrammar)) }
            })
    }

    @Test
    fun single_line_comment() {

        val text = """
            namespace test
            // single line comment
            styles Test {}
        """.trimIndent()

        val result = process(text)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm?.allDefinitions?.size) // 1 default nostyle rule

        assertEquals(0, result.allIssues.size, result.allIssues.joinToString("\n") { "$it" })
    }

    @Test
    fun multi_line_comment() {

        val text = """
            /* multi
               line
               comment
            */
            namespace test
            styles Test {}
        """.trimIndent()

        val result = process(text)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm?.allDefinitions?.size)
        assertEquals(0, result.allIssues.size, result.allIssues.joinToString("\n") { "$it" })
    }

    @Test
    fun emptyRule() {
        val text = """
            namespace test
            styles Test {
              declaration { }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(1, result.asm!!.allDefinitions[0].rules.size)
        val actual_0_0 = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals(0, actual_0_0.declaration.size)
    }

    @Test
    fun oneLeafRule() {

        val text = """
            namespace test
            styles Test {
                ID {
                    -fx-fill: green;
                    -fx-font-weight: bold;
                }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(1, result.asm!!.allDefinitions[0].rules.size)
        val actual_0_0 = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals("ID", actual_0_0.selector.first().asString())
        assertEquals(2, actual_0_0.declaration.size)
    }

    @Test
    fun multipleLeafRules() {
        val text = """
            namespace test
            styles Test {
                ID {
                    -fx-fill: green;
                    -fx-font-weight: bold;
                }
                "[0-9]+" {
                    -fx-fill: green;
                    -fx-font-weight: bold;
                }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(2, result.asm!!.allDefinitions[0].rules.size)
    }

    @Test
    fun regexWithQuotes() {
        val text = """
            namespace test
            styles Test {
                "\"(\\?.)*\"" {
                  font-family: 'Courier New';
                  color: darkblue;
                }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(1, result.asm!!.allDefinitions[0].rules.size)
        val actual_0_0 = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals(true, (actual_0_0.selector[0] as AglStyleTerminalSelector).isPattern)
    }

    @Test
    fun selectorAndComposition() {

        val text = """
            namespace test
            styles Test {
              property,typeReference,typeArguments { }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(1, result.asm!!.allDefinitions[0].rules.size)
        val actual_0_0 = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals(3, actual_0_0.selector.size)
    }
    //TODO more tests

    @Test
    fun selector_notFound() {

        val text = """
            namespace test
            styles Test {
              xxx { }
            }
        """.trimIndent()

        val result = process(text)

        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(1, result.asm!!.allDefinitions[0].rules.size)
        assertEquals(
            setOf(
                LanguageIssue(
                    LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                    InputLocation(31, 3, 3, 3, null), AglStyleIssues.STY_010_RULE_NOT_FOUND.code,
                    "Grammar Rule 'xxx' not found for style rule", AglStyleIssues.STY_010_RULE_NOT_FOUND.hint,
                    data = null
                )
            ), result.allIssues.all
        )
    }

    @Test
    fun oneSpecialRule() {

        val text = """
            namespace test
            styles Test {
                ${"$"}nostyle {
                    -fx-fill: green;
                    -fx-font-weight: bold;
                }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(1, result.asm!!.allDefinitions[0].rules.size)
        val actual_0_0 = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
    }

    @Test
    fun oneMetaRule() {

        val text = """
            namespace test
            styles Test {
                ${"$$"} "'([^']+)'" {
                    -fx-fill: green;
                    -fx-font-weight: bold;
                }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals(1, result.asm!!.allDefinitions[0].rules.size)
        val actual_0_0 = result.asm!!.allDefinitions[0].rules[0] as AglStyleMetaRule
    }

    @Test
    fun hexColourValues() {

        val text = """
            namespace test
            styles Test {
                ID {
                    foreground: #82AAFF;
                    background: '#102030';
                    font-weight: bold;
                }
            }
        """.trimIndent()

        val result = process(text)

        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
        val actual_0_0 = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals("#82AAFF", actual_0_0.findOwnedDeclarationOrNull("foreground")?.value?.unescaped)
        assertEquals("#102030", actual_0_0.findOwnedDeclarationOrNull("background")?.value?.unescaped)
        assertEquals("bold", actual_0_0.findOwnedDeclarationOrNull("font-weight")?.value?.unescaped)
    }

    // a value written as a STRING stays a literal and is written back as written, a STYLE_VALUE stays a token, so asString can be parsed again
    @Test
    fun asString_quotes_string_values() {
        val text = """
            namespace test
            styles Test {
                ID {
                    font-family: 'Courier New';
                    content: 'it\'s here';
                    foreground: #82AAFF;
                    background: '#102030';
                }
            }
        """.trimIndent()
        val result = process(text)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val rule = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals("Courier New", rule.findOwnedDeclarationOrNull("font-family")?.value?.unescaped)
        assertEquals("it's here", rule.findOwnedDeclarationOrNull("content")?.value?.unescaped)

        val str = result.asm!!.asString()
        assertTrue(str.contains("font-family: 'Courier New';"), str)
        assertTrue(str.contains("content: 'it\\'s here';"), str)
        assertTrue(str.contains("foreground: #82AAFF;"), str)
        assertTrue(str.contains("background: '#102030';"), str)
        val result2 = process(str)
        assertTrue(result2.allIssues.errors.isEmpty(), result2.allIssues.toString())
        assertEquals(str, result2.asm!!.asString())
        val rule2 = result2.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals(rule.declaration, rule2.declaration)
    }

    // EP65: a STRING value takes the escapes of all agl text
    @Test
    fun literal_value_escapes() {
        val text = """
            namespace test
            styles Test {
                ID {
                    content: 'a\nb\u0041\t';
                }
            }
        """.trimIndent()
        val result = process(text)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val rule = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals(AglStyleValueLiteral("'a\\nb\\u0041\\t'", "a\nbA\t"), rule.findOwnedDeclarationOrNull("content")?.value)
    }

    // a literal ('#102030') and a token (#102030) with the same text are different values with the same unescaped text
    @Test
    fun literal_and_token_values_differ() {
        val text = """
            namespace test
            styles Test {
                ID {
                    foreground: #102030;
                    background: '#102030';
                    content: 'a\\b\'c';
                }
            }
        """.trimIndent()
        val result = process(text)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val rule = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals(AglStyleValueToken("#102030"), rule.findOwnedDeclarationOrNull("foreground")?.value)
        assertEquals(AglStyleValueLiteral("'#102030'", "#102030"), rule.findOwnedDeclarationOrNull("background")?.value)
        assertEquals(AglStyleValueLiteral("'a\\\\b\\'c'", "a\\b'c"), rule.findOwnedDeclarationOrNull("content")?.value)
        assertEquals(rule.findOwnedDeclarationOrNull("foreground")?.value?.unescaped, rule.findOwnedDeclarationOrNull("background")?.value?.unescaped)
    }

    // a second style set with the same name in one namespace is an error, the first is kept
    @Test
    fun duplicate_styleSet__error() {
        val text = """
            namespace test
            styles Test {
                ID { foreground: red; }
            }
            styles Test {
                INT { foreground: blue; }
            }
        """.trimIndent()
        val result = process(text)
        assertEquals(
            listOf(
                LanguageIssue(
                    LanguageIssueKind.ERROR, LanguageProcessorPhase.SYNTAX_ANALYSIS, InputLocation(59, 1, 5, 45, null), AglStyleIssues.STY_001_DUPLICATE_STYLE_SET.code,
                    "namespace 'test' already contains a style set named 'Test'.", AglStyleIssues.STY_001_DUPLICATE_STYLE_SET.hint
                )
            ),
            result.allIssues.errors.toList()
        )
        assertEquals(1, result.asm!!.allDefinitions.size)
        assertEquals("ID", (result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule).selector[0].asString())
    }

    // SD2: a declaration repeated in one rule gives a warning, the last value is used
    @Test
    fun duplicate_declaration__warning() {
        val text = """
            namespace test
            styles Test {
                ID {
                    foreground: red;
                    foreground: blue;
                }
                $$ "'[a-z]+'" { font-weight: bold; font-weight: normal; }
            }
        """.trimIndent()
        val result = process(text)
        assertEquals(
            listOf(
                LanguageIssue(LanguageIssueKind.WARNING, LanguageProcessorPhase.SYNTAX_ANALYSIS, InputLocation(71, 9, 5, 17, null), AglStyleIssues.STY_002_DUPLICATE_DECLARATION.code, "Style 'foreground' is declared more than once in this rule, the last value is used", AglStyleIssues.STY_002_DUPLICATE_DECLARATION.hint),
                LanguageIssue(LanguageIssueKind.WARNING, LanguageProcessorPhase.SYNTAX_ANALYSIS, InputLocation(134, 40, 7, 20, null), AglStyleIssues.STY_002_DUPLICATE_DECLARATION.code, "Style 'font-weight' is declared more than once in this rule, the last value is used", AglStyleIssues.STY_002_DUPLICATE_DECLARATION.hint),
            ),
            result.allIssues.toList()
        )
        val rule = result.asm!!.allDefinitions[0].rules[0] as AglStyleTagRule
        assertEquals("blue", rule.findOwnedDeclarationOrNull("foreground")?.value?.unescaped)
        val meta = result.asm!!.allDefinitions[0].rules[1] as AglStyleMetaRule
        assertEquals("normal", meta.findOwnedDeclarationOrNull("font-weight")?.value?.unescaped)
    }

}
