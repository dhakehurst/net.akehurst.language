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
import net.akehurst.language.types.api.TypesDomain
import testFixture.data.doTest
import testFixture.data.executeTestSuit
import testFixture.data.testSuit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_CompletionProviderDefault_datatypes {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                skip leaf COMMENT_SINGLE_LINE = "//[^\r\n]*" ;
                skip leaf COMMENT_MULTI_LINE = "/\*[^*]*\*+([^*/][^*]*\*+)*/" ;
            
                unit = declaration* ;
                declaration = datatype | primitive | collection ;
                primitive = 'primitive' ID ;
                collection = 'collection' ID typeParameters? ;
                typeParameters = '<' typeParameterList '>' ;
                typeParameterList = [ID / ',']+ ;
                datatype = 'class' ID '{' property* '}' ;
                property = ID ':' typeReference ;
                typeReference = TYPE typeArguments? ;
                typeArguments = '<' typeArgumentList '>' ;
                typeArgumentList = [typeReference / ',']+ ;
            
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
                leaf TYPE = ID;
            }
        """
        val CROSS_REFERENCE = """
            namespace test
                references Test {
                    identify Primitive by id
                    identify Datatype by id
                    identify Collection by id
            
                    in TypeReference {
                        property type refers-to Primitive|Datatype|Collection
                    }
                }
        """.trimIndent()

        data class TestData(
            val additionalTypesDomain: TypesDomain? = null,
            val context: SentenceContext? = contextAsmSimple(),
            val sentence: String,
            val expected: List<CompletionItem>
        )

        fun test(data: TestData) {
            val res = Agl.processorFromStringSimple(grammarDefinitionStr = GrammarString(GRAMMAR), referenceStr = CrossReferenceString(CROSS_REFERENCE))

            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val proc = res.processor!!
            data.additionalTypesDomain?.let {
                proc.transformDomain.typesDomain!!.addAllNamespaceAndResolveImports(it.namespace) // before the references definition is analysed (reading typesDomain analyses it)
            }
            proc.typesDomain
            proc.crossReferenceDomain
            assertTrue(proc.allIssues.errors.isEmpty(), proc.allIssues.toString())

            val actual = proc.expectedItemsAt(data.sentence, data.sentence.length, Agl.options {
                completionProvider {
                    sentenceContext(data.context)
                }
            })
            assertTrue(actual.issues.errors.isEmpty(), actual.issues.toString())
            assertEquals(data.expected.size, actual.items.size, actual.items.joinToString(separator = "\n"))
            assertEquals(data.expected.toSet(), actual.items.toSet())
        }

        val testSuit = testSuit {
            testData("no reference model, depth==0") {
                grammarStr(GRAMMAR)
                processOptions(Agl.options { completionProvider { depth(0) } })
                sentencePass("") {
                    context(contextAsmSimple { })
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "declaration", "<declaration>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'class'", "class"),
                            CompletionItem(CompletionItemKind.LITERAL, "'collection'", "collection"),
                            CompletionItem(CompletionItemKind.LITERAL, "'primitive'", "primitive"),
                        )
                    )
                }
                sentencePass("class") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>")
                        )
                    )
                }
                sentencePass("class A") {
                    expectedCompletionItems(
                        listOf(
                            // 'A' can be continued as an ID (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'{'", "{"),
                        )
                    )
                }
                sentencePass("class A ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.LITERAL, "'{'", "{")
                        )
                    )
                }
                sentencePass("class A {") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<property>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<property>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop") {
                    expectedCompletionItems(
                        listOf(
                            // the typed word can be continued (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                            CompletionItem(CompletionItemKind.LITERAL, "':'", ":"),
                        )
                    )
                }
                sentencePass("class A { prop ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.LITERAL, "':'", ":"),
                        )
                    )
                }
                sentencePass("class A { prop :") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<typeReference>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop : ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<typeReference>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop : B") {
                    expectedCompletionItems(
                        listOf(
                            // the typed word can be continued (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<property>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "<typeArguments>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<property>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "<typeArguments>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArgumentList", "<typeArgumentList>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C") {
                    expectedCompletionItems(
                        listOf(
                            // the typed word can be continued (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "<typeArguments>"),
                            CompletionItem(CompletionItemKind.LITERAL, "','", ","),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'>'", ">"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C>") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<property>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<typeReference>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D") {
                    expectedCompletionItems(
                        listOf(
                            // the typed word can be continued (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "<typeArguments>"),
                            CompletionItem(CompletionItemKind.LITERAL, "','", ","),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'>'", ">"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D>") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<property>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D> ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<property>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D> }") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "declaration", "<declaration>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'class'", "class"),
                            CompletionItem(CompletionItemKind.LITERAL, "'collection'", "collection"),
                            CompletionItem(CompletionItemKind.LITERAL, "'primitive'", "primitive"),
                        )
                    )
                }
            }
            testData("no reference model, depth==2") {
                grammarStr(GRAMMAR)
                processOptions(Agl.options { completionProvider { depth(2) } })
                sentencePass("") {
                    context(contextAsmSimple { })
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "collection", "collection <ID> <typeParameters>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "collection", "collection <ID>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "datatype", "class <ID> { }"),
                            CompletionItem(CompletionItemKind.SEGMENT, "datatype", "class <ID> { <property> }"),
                            CompletionItem(CompletionItemKind.SEGMENT, "primitive", "primitive <ID>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'class'", "class"),
                            CompletionItem(CompletionItemKind.LITERAL, "'collection'", "collection"),
                            CompletionItem(CompletionItemKind.LITERAL, "'primitive'", "primitive"),
                        )
                    )
                }
                sentencePass("class A {") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop :") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> < <typeArgumentList> >"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop : B") {
                    expectedCompletionItems(
                        listOf(
                            // the typed word can be continued (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "< <typeReference> >"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "< <typeReference> , <typeReference> >"),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArgumentList", "<TYPE> <typeArguments> , <TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArgumentList", "<TYPE> <typeArguments> , <TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArgumentList", "<TYPE> , <TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArgumentList", "<TYPE> , <TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C") {
                    expectedCompletionItems(
                        listOf(
                            // the typed word can be continued (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "< <typeReference> >"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "< <typeReference> , <typeReference> >"),
                            CompletionItem(CompletionItemKind.LITERAL, "','", ","),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'>'", ">"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C>") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> < <typeArgumentList> >"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D") {
                    expectedCompletionItems(
                        listOf(
                            // the typed word can be continued (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "< <typeReference> >"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "< <typeReference> , <typeReference> >"),
                            CompletionItem(CompletionItemKind.LITERAL, "','", ","),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'>'", ">"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D>") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D> ") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <TYPE>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
                sentencePass("class A { prop : B<C,D> }") {
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "collection", "collection <ID> <typeParameters>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "collection", "collection <ID>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "datatype", "class <ID> { }"),
                            CompletionItem(CompletionItemKind.SEGMENT, "datatype", "class <ID> { <property> }"),
                            CompletionItem(CompletionItemKind.SEGMENT, "primitive", "primitive <ID>"),
                            CompletionItem(CompletionItemKind.LITERAL, "'class'", "class"),
                            CompletionItem(CompletionItemKind.LITERAL, "'collection'", "collection"),
                            CompletionItem(CompletionItemKind.LITERAL, "'primitive'", "primitive"),
                        )
                    )
                }
            }
            testData("with reference model") {
                grammarStr(GRAMMAR)
                referenceStr(CROSS_REFERENCE)
                processOptions(Agl.options { completionProvider { depth(1) } })
                sentencePass("class A { prop :", "Nothing in the given context") {
                    context(contextAsmSimple { })
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.REFERRED, "Datatype", "A"), // defined in the sentence itself (q22)
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("class A { prop :", "external item in scope") {
                    context(contextAsmSimple {
                        forSentence(null) {
                            item("ExternalType", "test.Test.Primitive", null, "itemInScope?")
                        }
                    })
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.REFERRED, "Datatype", "A"), // defined in the sentence itself (q22)
                            CompletionItem(CompletionItemKind.REFERRED, "Primitive", "ExternalType"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("primitive InternalType class A { prop :", "local item in scope") {
                    context(contextAsmSimple { })
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.REFERRED, "Datatype", "A"), // defined in the sentence itself (q22)
                            CompletionItem(CompletionItemKind.REFERRED, "Primitive", "InternalType"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
                sentencePass("primitive InternalType class A { prop : Int", "typed word completed by a local item") {
                    context(contextAsmSimple { })
                    expectedCompletionItems(
                        listOf(
                            // completes the typed word 'Int', from its start
                            CompletionItem(CompletionItemKind.REFERRED, "Primitive", "InternalType"),
                            // 'Int' can be continued as a TYPE (issue #57, IC1)
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            // 'Int' is complete, what can come next (no references, a property name 'ID' refers to nothing)
                            CompletionItem(CompletionItemKind.SEGMENT, "property", "<ID> : <typeReference>"),
                            CompletionItem(CompletionItemKind.SEGMENT, "typeArguments", "< <typeArgumentList> >"),
                            CompletionItem(CompletionItemKind.LITERAL, "'<'", "<"),
                            CompletionItem(CompletionItemKind.LITERAL, "'}'", "}"),
                            CompletionItem(CompletionItemKind.PATTERN, "ID", "<ID>"),
                        )
                    )
                }
            }
            // the property a leaf gives a value to is found from the child the rhs of a user transform rule reads (RI-Q1 a)
            for ((name, rule) in listOf(
                "child[i]" to "typeReference: TypeReference() { &type := child[0] typeArguments := child[1].child[0] }",
                "assignments in another order" to "typeReference: TypeReference() { typeArguments := child[1].child[0] &type := child[0] }",
                "cast" to "typeReference: TypeReference() { &type := child[0] as String typeArguments := child[1].child[0] }",
                "with" to "typeReference: TypeReference() { &type := with(child[0]) ${'$'}self typeArguments := child[1].child[0] }",
            )) {
                testData("with reference model, user transform rule, $name") {
                    grammarStr(GRAMMAR)
                    transformStr(
                        """
                        #override-default-transform
                        namespace test
                        asm-transform Test {
                            $rule
                        }
                        """.trimIndent()
                    )
                    referenceStr(CROSS_REFERENCE)
                    processOptions(Agl.options { completionProvider { depth(1) } })
                    sentencePass("primitive InternalType class A { prop :", "local item in scope") {
                        context(contextAsmSimple { })
                        expectedCompletionItems(
                            listOf(
                                CompletionItem(CompletionItemKind.REFERRED, "Datatype", "A"),
                                CompletionItem(CompletionItemKind.REFERRED, "Primitive", "InternalType"),
                                CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> <typeArguments>"),
                                CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                            )
                        )
                    }
                }
            }
            // a rhs made from no one child gives no property, so no referred items
            testData("with reference model, user transform rule, rhs reads no child") {
                grammarStr(GRAMMAR)
                transformStr(
                    """
                    #override-default-transform
                    namespace test
                    asm-transform Test {
                        typeReference: TypeReference() { &type := 'X' typeArguments := child[1].child[0] }
                    }
                    """.trimIndent()
                )
                referenceStr(CROSS_REFERENCE)
                processOptions(Agl.options { completionProvider { depth(1) } })
                sentencePass("primitive InternalType class A { prop :", "local item in scope") {
                    context(contextAsmSimple { })
                    expectedCompletionItems(
                        listOf(
                            CompletionItem(CompletionItemKind.SEGMENT, "typeReference", "<TYPE> <typeArguments>"),
                            CompletionItem(CompletionItemKind.PATTERN, "TYPE", "<TYPE>"),
                        )
                    )
                }
            }
        }

        val tests = listOf(
            TestData( //error in sentence before requested position gives nothing...TODO handle errors and keep parsing!
                sentence = "class A % prop", expected = listOf<CompletionItem>(

                )
            ),
        )
    }

    @Test
    fun testAll() = executeTestSuit(testSuit)

    @Test
    fun single() = doTest(testSuit["with reference model"], 1)

}