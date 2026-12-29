/**
 * Copyright (C) 2020 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
package net.akehurst.language.processor.dot


import net.akehurst.language.agl.Agl
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.grammarTypemodel.builder.grammarTypeNamespace
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.test.TypesDomainTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class test_Dot_SyntaxAnalyser {

    companion object {
        private val grammarStr = this::class.java.getResource("/dot/version_9.0.0/grammar.agl-grm").readText()
        var processor: LanguageProcessor<Asm, SentenceContext> = Agl.processorFromStringSimple(GrammarString(grammarStr)).processor!!
    }

    @Test
    fun dotTypeModel() {
        val actual = processor.typesDomain
        // A33: list rules are Lists (no data type of their own), inline choices of literals give a String, choices that mix data types and lists are unions
        val expected = """
            namespace net.akehurst.language.example.dot.Dot
              import std
              import net.akehurst.language.example.dot.Xml
              data A_list_sep {
                var str ${'$'}choice: std.String?
              }
              data Assign : Stmt {
                cmp var str id: ID
                cmp var str id2: ID
              }
              data Attr {
                cmp var str id: ID
                cmp var str id2: ID
              }
              data Attr_list {
                cmp var str attr_list_content: ListSeparated<A_list_sep | Attr, Attr, A_list_sep>
              }
              data Attr_stmt : Stmt {
                var str attr_type: std.String
                cmp var str attr_lists: List<Attr_list>
              }
              data Edge_end {
                
              }
              data Edge_stmt : Stmt {
                cmp var str edge_list: ListSeparated<Edge_end | std.String, Edge_end, std.String>
                cmp var str attr_lists: List<Attr_list>?
              }
              data Graph {
                var str strict: std.String?
                var str type: std.String
                cmp var str id: ID?
                cmp var str stmt_list: List<Stmt1>
              }
              data HTML {
                cmp var str elementContent: ElementContent
              }
              data Node_id : Edge_end {
                cmp var str id: ID
                var str port: Port?
              }
              data Node_stmt : Stmt {
                cmp var str node_id: Node_id
                cmp var str attr_lists: List<Attr_list>?
              }
              data Stmt {
                
              }
              data Stmt1 {
                cmp var str stmt: Stmt
              }
              data Subgraph : Edge_end, Stmt {
                cmp var str subgraph_id: Subgraph_id?
                cmp var str stmt_list: List<Stmt1>
              }
              data Subgraph_id {
                var str subgraph: std.String
                cmp var str id: ID?
              }
              union ID = std.String | HTML
              union Port =
                TupleType<cmp id:ID, ${'$'}group:TupleType<compass_pt:std.String>?>
                | TupleType<compass_pt:std.String>
            namespace net.akehurst.language.example.dot.Xml
              import std
              data Attribute {
                cmp var str name: NAME
                cmp var str ws: WS?
                cmp var str ws2: WS?
                cmp var str string: String
                cmp var str ws3: WS?
              }
              data CHARDATA {
                
              }
              data DOUBLE_QUOTE_STRING : String {
                
              }
              data Element {
                
              }
              data ElementContent : Element {
                cmp var str startTag: StartTag
                cmp var str content: List<Content${'$'}1>
                cmp var str endTag: EndTag
              }
              data ElementEmpty : Element {
                cmp var str ws: WS?
                cmp var str name: NAME
                cmp var str ws2: WS?
                cmp var str attribute: List<Attribute>
              }
              data EndTag {
                cmp var str ws: WS?
                cmp var str name: NAME
                cmp var str ws2: WS?
              }
              data File {
                cmp var str element: Element?
              }
              data NAME {
                
              }
              data SINGLE_QUOTE_STRING : String {
                
              }
              data StartTag {
                cmp var str ws: WS?
                cmp var str name: NAME
                cmp var str ws2: WS?
                cmp var str attribute: List<Attribute>
              }
              data String {
                
              }
              data WS {
                
              }
              union Content${'$'}1 = CHARDATA | Element
        """.trimIndent()
        assertEquals(expected, actual.asString())
    }

    @Test
    fun one_node() {

        val sentence = """
            graph {
               a
            }
        """.trimIndent()

        val result = processor.process(sentence, Agl.options {
            semanticAnalysis { sentenceContext(contextAsmSimple()) }
        })
        val actual = result.asm?.root?.firstOrNull()
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(actual)

        val expected = asmSimple(typesDomain = processor.typesDomain) {
            element("Graph") {
                propertyString("strict", null)
                propertyString("type", "graph")
                propertyString("id", null)
                propertyListOfElement("stmt_list") {
                    element("Stmt1") {
                        propertyElementExplicitType("stmt", "Node_stmt") {
                            propertyElementExplicitType("node_id", "Node_id") {
                                propertyString("id", "a")
                                propertyString("port", null)
                            }
                            propertyString("attr_lists", null)
                        }
                    }
                }
            }
        }
        assertEquals(expected.asString(), result.asm?.asString())
    }

    @Test
    fun one_edge() {

        val sentence = """
            graph {
               a -- b
            }
        """.trimIndent()

        val result = processor.process(sentence, Agl.options {
            semanticAnalysis { sentenceContext(contextAsmSimple()) }
        })
        val actual = result.asm?.root?.firstOrNull()
        assertNotNull(actual)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
    }

    @Test
    fun one_node_html() {
        val sentence = """
graph {
  < <table></table> >
}
        """.trimIndent()
        val result = processor.process(sentence)
        val actual = result.asm?.root?.firstOrNull()
        assertNotNull(actual)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
    }

    @Test
    fun ID_html() {
        val sentence = "<<x></x>>"
        val result = processor.process(sentence, Agl.options { parse { goalRuleName("ID") } })
        val actual = result.asm?.root?.firstOrNull()
        assertNotNull(actual)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
    }

}