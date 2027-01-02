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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CompletionItem
import net.akehurst.language.api.processor.CompletionItemKind
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_CompletionProviderSimple {

    private companion object {

        data class TestData(
            val grammarStr: String,
            val crossReferencesStr: String = "",
            val additionalTypesDomain: TypesDomain? = null,
            val context: SentenceContext? = contextAsmSimple(),
            val sentence: String,
            val position: Int,
            val depth: Int? = null,
            val expected: List<CompletionItem>
        )

        fun test(data: TestData) {
            val res = Agl.processorFromStringSimple(grammarDefinitionStr = GrammarString(data.grammarStr), referenceStr = CrossReferenceString(data.crossReferencesStr))
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val proc = res.processor!!
            data.additionalTypesDomain?.let {
                proc.transformDomain.typesDomain!!.addAllNamespaceAndResolveImports(it.namespace) // before the references definition is analysed (reading typesDomain analyses it)
            }
            proc.typesDomain
            proc.crossReferenceDomain
            assertTrue(proc.allIssues.errors.isEmpty(), proc.allIssues.toString())

            val actual = proc.expectedItemsAt(data.sentence, data.position, Agl.options {
                completionProvider {
                    sentenceContext(data.context)
                    data.depth?.let { depth(it) }
                }
            })
            assertTrue(actual.issues.errors.isEmpty(), actual.issues.toString())
            //assertEquals(data.expected.size, actual.items.size, actual.items.joinToString(separator = "\n"))
            assertEquals(data.expected.joinToString(separator = "\n"), actual.items.joinToString(separator = "\n"))
        }

    }

    @Test
    fun atStart_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val sentence = ""
        val expected = listOf(
            CompletionItem(CompletionItemKind.LITERAL, "'a'", "a")
        )
        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = sentence.length,
                expected = expected
            )
        )
    }

    @Test
    fun atStart_pattern() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = "[a-z]" ;
            }
        """
        val sentence = ""
        val expected = listOf(
            CompletionItem(CompletionItemKind.PATTERN, "[a-z]", "<[a-z]>")
        )
        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = sentence.length,
                expected = expected
            )
        )
    }

    @Test
    fun atStart_leaf_pattern() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = PAT;
                leaf PAT = "[a-z]" ;
            }
        """
        val sentence = ""
        val expected = listOf(
            CompletionItem(CompletionItemKind.PATTERN, "PAT", "<PAT>")
        )
        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = sentence.length,
                expected = expected
            )
        )
    }

    @Test
    fun embedded_atStart_leaf_pattern() {
        val grammarStr = """
            namespace test
            grammar Inner {
                S = A | B ;
                A = 'a' ;
                B = 'b' ;
            }
            grammar Test {
                S = Inner::S | C ;
                C = 'c' ;
            }
        """
        val sentence = ""
        val expected = listOf(
            CompletionItem(kind = CompletionItemKind.SEGMENT, label = "A", text = "<A>"),
            CompletionItem(kind = CompletionItemKind.SEGMENT, label = "B", text = "<B>"),
            CompletionItem(kind = CompletionItemKind.SEGMENT, label = "C", text = "<C>"),
            CompletionItem(kind = CompletionItemKind.SEGMENT, label = "S", text = "<Inner::S>"),
            CompletionItem(CompletionItemKind.LITERAL, "'a'", "a"),
            CompletionItem(CompletionItemKind.LITERAL, "'b'", "b"),
            CompletionItem(CompletionItemKind.LITERAL, "'c'", "c")
        )
        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = sentence.length,
                expected = expected
            )
        )
    }

    @Test
    fun embedded_expanded_with_depth() {
        val grammarStr = """
            namespace test
            grammar Inner {
                S = 'a' 'b' ;
            }
            grammar Test {
                S = 'x' Inner::S ;
            }
        """
        val sentence = ""
        // the embedded rule is expanded like any other rule (q41)
        val expected = listOf(
            CompletionItem(kind = CompletionItemKind.SEGMENT, label = "S", text = "x a b"),
            CompletionItem(CompletionItemKind.LITERAL, "'x'", "x")
        )
        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = sentence.length,
                depth = 2,
                expected = expected
            )
        )
    }

    @Test
    fun FailedParseReasonLookahead__varDef_no_scope() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = varDef ;
                varDef = 'var' NAME ':' typeRef ;
                typeRef = NAME ;
                leaf NAME = "[a-zA-Z]+" ;
            }
        """

        val sentence = "var x: "

        val expected = listOf(
            CompletionItem(CompletionItemKind.SEGMENT, "typeRef", "<typeRef>"),
            CompletionItem(CompletionItemKind.PATTERN, "NAME", "<NAME>")
        )

        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = sentence.length,
                expected = expected
            )
        )
    }

    @Test
    fun FailedParseReasonLookahead__external_from_scope() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = varDef ;
                varDef = 'var' NAME ':' typeRef ;
                typeRef = REF ;
                leaf REF = NAME ;
                leaf NAME = "[a-zA-Z]+" ;
            }
        """
        val externalNsName = "external"
        val crossReferencesStr = """
            namespace test
                import $externalNsName
                references Test {
                    identify VarDef by name
                    refer-to TypeDef by name
                    in TypeRef {
                        property ref refers-to TypeDef
                    }
                }
        """.trimIndent()


        val sentence = "var x: "
        val additionalTypeModel = typesDomain("External", true) {
            namespace(externalNsName) {
                // identity design rule 9 (REF-072): a referred type needs an identity or a 'refer-to' line, also when the application puts its objects in scope
                data("TypeDef") {
                    propertyOf(setOf(net.akehurst.language.types.api.PropertyCharacteristic.READ_ONLY, net.akehurst.language.types.api.PropertyCharacteristic.STORED), "name", "String", false)
                }
            }
        }

        val context = contextAsmSimple()
        context.newScopeForSentence(null).addToScope("int", QualifiedName("$externalNsName.TypeDef"), null, "int", false)


        val expected = listOf(
            CompletionItem(CompletionItemKind.REFERRED, "TypeDef", "int"),
            CompletionItem(CompletionItemKind.SEGMENT, "typeRef", "<typeRef>"),
            CompletionItem(CompletionItemKind.PATTERN, "REF", "<REF>"),
        )

        test(
            TestData(
                grammarStr = grammarStr,
                crossReferencesStr = crossReferencesStr,
                additionalTypesDomain = additionalTypeModel,
                context = context,
                sentence = sentence,
                position = sentence.length,
                expected = expected
            )
        )
    }

    @Test
    fun keyword_completion() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = ('This' | "That") 'is' 'a' 'sentence' '.' ;
            }
        """
        val sentence = "This is a sentence ."
        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = 0,
                expected = listOf(
                    // "That" is a pattern (double quotes)
                    CompletionItem(CompletionItemKind.SEGMENT, "S", "This is a sentence ."),
                    CompletionItem(CompletionItemKind.SEGMENT, "S", "<That> is a sentence ."),
                    CompletionItem(CompletionItemKind.LITERAL, "'This'", "This"),
                    CompletionItem(CompletionItemKind.PATTERN, "That", "<That>"),
                )
            )
        )
//        test(
//            TestData(
//                grammarStr = grammarStr,
//                sentence = sentence,
//                position = 1,
//                expected = listOf(
//                    CompletionItem(CompletionItemKind.SEGMENT, "S", "That is a sentence ."),
//                    CompletionItem(CompletionItemKind.SEGMENT, "S", "This is a sentence ."),
//                    CompletionItem(CompletionItemKind.LITERAL, "'That'", "That"),
//                    CompletionItem(CompletionItemKind.LITERAL, "'This'", "This"),
//                )
//            )
//        )
//        test(
//            TestData(
//                grammarStr = grammarStr,
//                sentence = sentence,
//                position = 2,
//                expected = listOf(
//                    CompletionItem(CompletionItemKind.SEGMENT, "S", "That is a sentence ."),
//                    CompletionItem(CompletionItemKind.SEGMENT, "S", "This is a sentence ."),
//                    CompletionItem(CompletionItemKind.LITERAL, "'That'", "That"),
//                    CompletionItem(CompletionItemKind.LITERAL, "'This'", "This"),
//                )
//            )
//        )
        test(
            TestData(
                grammarStr = grammarStr,
                sentence = sentence,
                position = 3,
                expected = listOf(
                    // word completion: only literals that extend the typed word are offered
                    CompletionItem(CompletionItemKind.LITERAL, "'This'", "This"),
                )
            )
        )
    }

}