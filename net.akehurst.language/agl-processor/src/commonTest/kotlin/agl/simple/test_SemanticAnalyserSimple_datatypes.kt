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
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.sentence.api.InputLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class test_SemanticAnalyserSimple_datatypes {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            
            grammar Test {
                skip leaf WS = "\s+" ;
                skip leaf COMMENT = "//[^\n]*(\n)" ;
            
                unit = declaration* ;
                declaration = datatype | primitive | collection ;
                primitive = 'primitive' ID ;
                collection = 'collection' ID typeParameters? ;
                typeParameters = '<' typeParameterList '>' ;
                typeParameterList = [ID / ',']+ ;
                datatype = 'datatype' ID '{' property* '}' ;
                property = ID ':' typeReference ;
                typeReference = type typeArguments? ;
                typeArguments = '<' typeArgumentList '>' ;
                typeArgumentList = [typeReference / ',']+ ;
            
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
                leaf type = ID;
            }
        """.trimIndent()
        )
        val crossReferenceModelStr = CrossReferenceString(
            """
            namespace test.Test
                identify Primitive by id
                identify Datatype by id
                identify Collection by id

                scope Datatype {
                    identify Property by id
                }
                scope Property {}

                references {
                    in TypeReference {
                      property type refers-to Primitive|Datatype|Collection
                    }
                }
        """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(
            grammarDefinitionStr = grammarStr,
            referenceStr = crossReferenceModelStr
        ).processor!!
        val typeModel = processor.typesDomain
        val crossReferenceModel = processor.crossReferenceDomain

    }

    @Test
    fun check_scopeModel() {
        val context = contextFromTypesDomain(processor.typesDomain)
        val res = CrossReferenceDomainDefault.fromString(context, crossReferenceModelStr)
        assertTrue(res.allIssues.isEmpty(), res.allIssues.toString())
    }

    @Test
    fun datatype_with_no_properties() {
        val sentence = """
            datatype A { }
        """.trimIndent()

        val result = processor.process(sentence, Agl.options {
            semanticAnalysis {
                sentenceContext(contextAsmSimple())
            }
        })
        assertTrue(result.allIssues.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)

        val expected = asmSimple(typesDomain = processor.typesDomain) {
            element("Unit") {
                propertyListOfElement("declaration") {
                    element("Datatype") {
                        propertyString("id", "A")
                        propertyListOfElement("property") {}
                    }
                }
            }
        }

        assertEquals(expected.asString(), result.asm!!.asString())
    }

    @Test
    fun two_datatypes_with_no_properties() {
        val sentence = """
            datatype A { }
            datatype B { }
        """.trimIndent()

        val result = processor.process(sentence, Agl.options {
            semanticAnalysis {
                sentenceContext(contextAsmSimple())
            }
        })
        assertNotNull(result.asm)
        assertTrue(result.allIssues.isEmpty(), result.allIssues.toString())

        val expected = asmSimple(typesDomain = processor.typesDomain) {
            element("Unit") {
                propertyListOfElement("declaration") {
                    element("Datatype") {
                        propertyString("id", "A")
                        propertyListOfElement("property") {}
                    }
                    element("Datatype") {
                        propertyString("id", "B")
                        propertyListOfElement("property") {}
                    }
                }
            }
        }

        assertEquals(expected.asString(), result.asm!!.asString())
    }

    @Test
    fun datatype_with_property_whos_type_is_undefined() {
        val sentence = """
            datatype A {
                a : String
            }
        """.trimIndent()

        val result = processor.process(
            sentence = sentence,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextAsmSimpleWithAsmPath())
                }
            }
        )
        assertNotNull(result.asm)

        val expected = asmSimple(typesDomain = processor.typesDomain) {
            element("Unit") {
                propertyListOfElement("declaration") {
                    element("Datatype") {
                        propertyString("id", "A")
                        propertyListOfElement("property") {
                            element("Property") {
                                propertyString("id", "a")
                                propertyElementExplicitType("typeReference", "TypeReference") {
                                    reference("type", "String")
                                    propertyString("typeArguments", null)
                                }
                            }
                        }
                    }
                }
            }
        }
        val expItems = listOf(
            LanguageIssue(
                LanguageIssueKind.ERROR,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(21, 9, 2, 6, null), ReferencesIssues.REF_037_NOT_RESOLVED.code,
                "Reference 'String' not resolved, to type(s) [Primitive, Datatype, Collection] in scope '/A/a'", ReferencesIssues.REF_037_NOT_RESOLVED.hint
            )
        )
        println(result.asm!!.asString())
        assertEquals(expected.asString(), result.asm!!.asString())
        assertEquals(expItems, result.allIssues.errors)
    }

    @Test
    fun datatype_with_property_whos_type_is_defined() {
        val sentence = """
            primitive String
            datatype A {
                a : String
            }
        """.trimIndent()

        val result = processor.process(
            sentence = sentence,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextAsmSimple())
                }
            }
        )
        assertNotNull(result.asm)
        assertTrue(result.allIssues.isEmpty(), result.allIssues.toString())

        val expectedResolvedList = mutableListOf<ResolvedReference>()
        val expected = asmSimple(typesDomain = typeModel, crossReferenceDomain = crossReferenceModel, sentenceContext = contextAsmSimple(), resolvedReferences = expectedResolvedList) {
            element("Unit") {
                propertyListOfElement("declaration") {
                    element("Primitive") {
                        propertyString("id", "String")
                    }
                    element("Datatype") {
                        propertyString("id", "A")
                        propertyListOfElement("property") {
                            element("Property") {
                                propertyString("id", "a")
                                propertyElementExplicitType("typeReference", "TypeReference") {
                                    reference("type", "String")
                                    propertyString("typeArguments", null)
                                }
                            }
                        }
                    }
                }
            }
        }

        assertEquals(expected.asString(), result.asm!!.asString())
        val expectedResolved = listOf(
            ResolvedReference(
                source = expectedResolvedList[0].source,
                sourceLocation = InputLocation(38,9,3,6,null),
                target = expectedResolvedList[0].target,
                targetLocation = InputLocation(0,1,1,16,null),
                referringLocation = InputLocation(38,9,3,6,null)
            )
        )
        // the expected source and target are objects of the expected asm, not the same objects as the actual ones: compare their text
        fun ResolvedReference.asComparable() = listOf(source.toString(), sourceLocation, target.toString(), targetLocation, referringLocation)
        assertEquals(expectedResolved.map { it.asComparable() }, result.semanticAnalysis?.resolvedReferences?.map { it.asComparable() })
    }

    @Test
    fun reprocess_with_same_context_same_def_same_sentence__pass() {
        val sentence = "primitive String"
        val context = contextAsmSimple(
            createScopedItem = {ref, item, loc -> Pair(item, loc?.sentenceIdentity) }
        )

        // process once to fill context
        val result1 = processor.process(sentence = sentence, Agl.options {
            parse { sentenceIdentity { 1 } }
            semanticAnalysis { sentenceContext(context) }
        })

        assertTrue(result1.allIssues.isEmpty(), result1.allIssues.toString())
        assertNotNull(result1.asm)

        // process again, should not have semantic error because same definition is found, but in same location
        val result2 = processor.process(sentence = sentence, Agl.options {
            parse { sentenceIdentity { 1 } }
            semanticAnalysis { sentenceContext(context) }
        })
        assertTrue(result2.allIssues.isEmpty(), result2.allIssues.toString())
        assertNotNull(result2.asm)

    }

    @Test
    fun reprocess_with_same_context_same_def_diff_sentence__fail() {
        val sentence = "primitive String"
        val context = contextAsmSimple()

        // process once to fill context
        val result1 = processor.process(sentence = sentence, Agl.options {
            parse { sentenceIdentity { 1 } }
            semanticAnalysis { sentenceContext(context) }
        })

        assertTrue(result1.allIssues.isEmpty(), result1.allIssues.toString())
        assertNotNull(result1.asm)

        // process again, should have semantic error because same definition is found in different location
        val result2 = processor.process(sentence = sentence, Agl.options {
            parse { sentenceIdentity { 2 } }
            semanticAnalysis { sentenceContext(context) }
        })

        val expected = setOf(
            LanguageIssue(LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS, InputLocation(0, 1, 1, 16, 2), ReferencesIssues.REF_032_ALREADY_IN_SCOPE.code,"'String' with type 'test.Test.Primitive' already exists in scope /", ReferencesIssues.REF_032_ALREADY_IN_SCOPE.hint),
        )

        assertEquals(expected, result2.allIssues.all)

    }

    private fun errorsFor(sentence: String, sentenceIdentity: Any? = null, context: net.akehurst.language.api.semanticAnalyser.SentenceContext = contextAsmSimple()) =
        processor.process(sentence = sentence, Agl.options {
            if (null != sentenceIdentity) parse { sentenceIdentity { sentenceIdentity } }
            semanticAnalysis { sentenceContext(context) }
        }).allIssues.errors

    @Test
    fun duplicate_in_one_sentence__fail() {
        val sentence = "primitive String\nprimitive String"
        val expected = listOf(
            LanguageIssue(LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS, InputLocation(17, 1, 2, 16, null), ReferencesIssues.REF_032_ALREADY_IN_SCOPE.code, "'String' with type 'test.Test.Primitive' already exists in scope /", ReferencesIssues.REF_032_ALREADY_IN_SCOPE.hint),
        )
        assertEquals(expected, errorsFor(sentence))
        // same with a sentence identity
        assertEquals(listOf(InputLocation(17, 1, 2, 16, 1)), errorsFor(sentence, 1).map { it.location })
    }

    @Test
    fun duplicate_in_nested_scope__fail() {
        val sentence = "primitive String datatype A { x : String x : String }"
        val errors = errorsFor(sentence)
        assertEquals(1, errors.size, errors.toString())
        assertTrue(errors[0].message.startsWith("'x' with type 'test.Test.Property' already exists in scope"), errors.toString())
        assertEquals(41, errors[0].location?.position)
    }

    @Test
    fun same_name_in_different_scopes() {
        val sentence = "primitive String datatype A { x : String } datatype B { x : String }"
        assertEquals(emptyList(), errorsFor(sentence))
    }

    @Test
    fun reprocess_same_sentence_with_duplicate__fail_each_time() {
        val sentence = "primitive String\nprimitive String"
        val context = contextAsmSimple()
        assertEquals(1, errorsFor(sentence, 1, context).size)
        assertEquals(1, errorsFor(sentence, 1, context).size)
    }

    @Test
    fun reprocess_same_sentence_changed() {
        val context = contextAsmSimple()
        assertEquals(emptyList(), errorsFor("primitive String", 1, context))
        // the sentence is edited: String moves, Int is added; not a duplicate of the earlier processing
        assertEquals(emptyList(), errorsFor("primitive Int\nprimitive String", 1, context))
    }
}
