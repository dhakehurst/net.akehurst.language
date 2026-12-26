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
        val expected = typesDomain("FromGrammarParsedGrammarUnit", true) {
            // the non-leaf rules WS, CHARDATA, NAME, DOUBLE_QUOTE_STRING, SINGLE_QUOTE_STRING (no 'leaf') give data types without properties
            grammarTypeNamespace("net.akehurst.language.example.dot.Xml") {
                // attribute = NAME WS? '=' WS? string WS? ;
                dataFor("attribute", "Attribute") {
                    propertyDataTypeOf("name", "NAME", false)
                    propertyDataTypeOf("ws", "WS", true)
                    propertyDataTypeOf("ws2", "WS", true)
                    propertyDataTypeOf("string", "String", false)
                    propertyDataTypeOf("ws3", "WS", true)
                }
                // CHARDATA = "[^<]+" ;
                dataFor("CHARDATA", "CHARDATA")
                // content = (CHARDATA | element)* ;
                dataFor("content", "Content") {
                    propertyListTypeOf("\$choiceList", "Content\$1", false)
                }
                // DOUBLE_QUOTE_STRING = "\"(\.|[^\"\\])*\"" ;
                dataFor("DOUBLE_QUOTE_STRING", "DOUBLE_QUOTE_STRING") {
                    supertypes("String")
                }
                // element = elementEmpty | elementContent ;
                dataFor("element", "Element") {
                    subtypes("ElementContent", "ElementEmpty")
                }
                // elementContent = startTag content endTag ;
                dataFor("elementContent", "ElementContent") {
                    supertypes("Element")
                    propertyDataTypeOf("startTag", "StartTag", false)
                    propertyListTypeOf("content", "Content\$1", false)
                    propertyDataTypeOf("endTag", "EndTag", false)
                }
                // elementEmpty = '<' WS? NAME WS? attribute* '/>' ;
                dataFor("elementEmpty", "ElementEmpty") {
                    supertypes("Element")
                    propertyDataTypeOf("ws", "WS", true)
                    propertyDataTypeOf("name", "NAME", false)
                    propertyDataTypeOf("ws2", "WS", true)
                    propertyListTypeOf("attribute", "Attribute", false)
                }
                // endTag = '</' WS? NAME WS? '>' ;
                dataFor("endTag", "EndTag") {
                    propertyDataTypeOf("ws", "WS", true)
                    propertyDataTypeOf("name", "NAME", false)
                    propertyDataTypeOf("ws2", "WS", true)
                }
                // file = element? ;
                dataFor("file", "File") {
                    propertyDataTypeOf("element", "Element", true)
                }
                // NAME = "[a-zA-Z][a-zA-Z0-9]*" ;
                dataFor("NAME", "NAME")
                // SINGLE_QUOTE_STRING = "'[^']*'" ;
                dataFor("SINGLE_QUOTE_STRING", "SINGLE_QUOTE_STRING") {
                    supertypes("String")
                }
                // startTag = '<' WS? NAME WS? attribute* '>' ;
                dataFor("startTag", "StartTag") {
                    propertyDataTypeOf("ws", "WS", true)
                    propertyDataTypeOf("name", "NAME", false)
                    propertyDataTypeOf("ws2", "WS", true)
                    propertyListTypeOf("attribute", "Attribute", false)
                }
                // string = DOUBLE_QUOTE_STRING | SINGLE_QUOTE_STRING ;
                dataFor("string", "String") {
                    subtypes("DOUBLE_QUOTE_STRING", "SINGLE_QUOTE_STRING")
                }
                // WS = "\s+" ;
                dataFor("WS", "WS")
                // (CHARDATA | element)
                unionFor("", "Content\$1") {
                    typeRef("CHARDATA")
                    typeRef("Element")
                }
            }
            grammarTypeNamespace("net.akehurst.language.example.dot.Dot", listOf("std", "net.akehurst.language.example.dot.Xml")) {
                // a_list_sep = (';' | ',')? ;
                dataFor("a_list_sep", "A_list_sep")
                // assign = ID '=' ID ;
                dataFor("assign", "Assign") {
                    supertypes("Stmt")
                    propertyUnionTypeOf("id", "ID", false)
                    propertyUnionTypeOf("id2", "ID", false)
                }
                // attr = ID '=' ID ;
                dataFor("attr", "Attr") {
                    propertyUnionTypeOf("id", "ID", false)
                    propertyUnionTypeOf("id2", "ID", false)
                }
                // attr_list = '[' attr_list_content ']' ;
                dataFor("attr_list", "Attr_list") {
                    propertyListSeparatedTypeOf("attr_list_content", "Attr", "A_list_sep", false)
                }
                // attr_list_content = [ attr / a_list_sep ]* ;
                dataFor("attr_list_content", "Attr_list_content") {
                    propertyListSeparatedTypeOf("attr", "Attr", "A_list_sep", false)
                }
                // attr_lists = attr_list+ ;
                dataFor("attr_lists", "Attr_lists") {
                    propertyListTypeOf("attr_list", "Attr_list", false)
                }
                // attr_stmt = attr_type attr_lists ;
                dataFor("attr_stmt", "Attr_stmt") {
                    supertypes("Stmt")
                    propertyPrimitiveType("attr_type", "std.String", false)
                    propertyListTypeOf("attr_lists", "Attr_list", false)
                }
                // edge_end = node_id | subgraph ;
                dataFor("edge_end", "Edge_end") {
                    subtypes("Node_id", "Subgraph")
                }
                // edge_list = [edge_end / EDGEOP ]2+ ;
                dataFor("edge_list", "Edge_list") {
                    propertyListSeparatedType("edge_end", false) { union("Edge_end", "std.String"); ref("Edge_end"); ref("std.String") }
                }
                // edge_stmt =	edge_list attr_lists? ;
                dataFor("edge_stmt", "Edge_stmt") {
                    supertypes("Stmt")
                    propertyListSeparatedType("edge_list", false) { union("Edge_end", "std.String"); ref("Edge_end"); ref("std.String") }
                    propertyDataTypeOf("attr_lists", "Attr_lists", true)
                }
                // graph = STRICT? type ID? '{' stmt_list '}' ;
                dataFor("graph", "Graph") {
                    propertyPrimitiveType("strict", "std.String", true)
                    propertyPrimitiveType("type", "std.String", false)
                    propertyUnionTypeOf("id", "ID", true)
                    propertyListTypeOf("stmt_list", "Stmt1", false)
                }
                // HTML = '<' Xml::elementContent '>' ;
                dataFor("HTML", "HTML") {
                    // a type of the imported Xml namespace, referred to by name
                    propertyOf(setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.READ_WRITE), "elementContent", "ElementContent", false)
                }
                // node_id = ID port? ;
                dataFor("node_id", "Node_id") {
                    supertypes("Edge_end")
                    propertyUnionTypeOf("id", "ID", false)
                    propertyUnionTypeOf("port", "Port", true)
                }
                // node_stmt = node_id attr_lists? ;
                dataFor("node_stmt", "Node_stmt") {
                    supertypes("Stmt")
                    propertyDataTypeOf("node_id", "Node_id", false)
                    propertyDataTypeOf("attr_lists", "Attr_lists", true)
                }
                // stmt = node_stmt | edge_stmt | attr_stmt | assign | subgraph ;
                dataFor("stmt", "Stmt") {
                    subtypes("Node_stmt", "Edge_stmt", "Attr_stmt", "Assign", "Subgraph")
                }
                // stmt1 = stmt  ';'? ;
                dataFor("stmt1", "Stmt1") {
                    propertyDataTypeOf("stmt", "Stmt", false)
                }
                // stmt_list = stmt1 * ;
                dataFor("stmt_list", "Stmt_list") {
                    propertyListTypeOf("stmt1", "Stmt1", false)
                }
                // subgraph = subgraph_id? '{' stmt_list '}' ;
                dataFor("subgraph", "Subgraph") {
                    supertypes("Edge_end", "Stmt")
                    propertyDataTypeOf("subgraph_id", "Subgraph_id", true)
                    propertyListTypeOf("stmt_list", "Stmt1", false)
                }
                // subgraph_id = SUBGRAPH ID? ;
                dataFor("subgraph_id", "Subgraph_id") {
                    propertyPrimitiveType("subgraph", "std.String", false)
                    propertyUnionTypeOf("id", "ID", true)
                }
                // ID = ALPHABETIC_ID | NUMERAL | DOUBLE_QUOTE_STRING | HTML ;
                // the three leaves are all String, the members of the union are distinct
                unionFor("ID", "ID") {
                    typeRef("std.String") // std, not Xml.String
                    typeRef("HTML")
                }
                // port = ':' ID (':' compass_pt)? | ':' compass_pt ;
                unionFor("port", "Port") {
                    tupleType {
                        typeRef("id", "ID", false, setOf(PropertyCharacteristic.COMPOSITE))
                        tupleType("\$group", true) {
                            typeRef("compass_pt", "std.String", false)
                        }
                    }
                    tupleType {
                        typeRef("compass_pt", "std.String", false)
                    }
                }
            }
        }
        assertEquals(expected.asString(), actual.asString())
        TypesDomainTest.tmAssertEquals(expected, actual)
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