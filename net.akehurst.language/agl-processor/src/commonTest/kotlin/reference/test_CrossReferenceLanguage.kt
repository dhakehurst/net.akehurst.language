/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.language.reference

import net.akehurst.language.agl.Agl
import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.agl.grammarTypeModel.GrammarTypeModelTest
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.grammarTypemodel.builder.grammarTypeModel
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.types.api.PropertyCharacteristic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_CrossReferenceLanguage {

    private companion object {
        val aglProc = Agl.registry.agl.crossReference.processor!!

        fun test(grammarStr: String, sentence: String, expected: CrossReferenceDomain, typemodel: TypesDomain? = null, expIssues: Set<LanguageIssue> = emptySet()) {
            val grammarMdl = Agl.registry.agl.grammar.processor!!.process(grammarStr).asm!!
            val grmrTypeModel = TypesDomainSimple(grammarMdl.name)
            grmrTypeModel.addNamespace(StdLibDefault)
            AsmTransformDomainDefault.fromGrammarDomain(grammarMdl, grmrTypeModel)
            val tm = grmrTypeModel
            typemodel?.let { tm.addAllNamespaceAndResolveImports(it.namespace) }
            val ctx = contextFromTypesDomain(tm)
            val result = aglProc.process(
                sentence = sentence,
                Agl.options {
                    semanticAnalysis { sentenceContext(ctx) }
                }
            )

            assertEquals(expIssues, result.allIssues.all, result.allIssues.toString())
            val actual = result.asm!!
            println(actual.asString())
            assertEquals(expected.asString(), actual.asString())
            assertEquals(expected.namespace, result.asm?.namespace)
            assertEquals(expected.allDefinitions, result.asm?.allDefinitions)
            val expNs = expected.findDeclarationsForNamespaceByQualifiedNameOrNull(QualifiedName("test.Test"))!!
            val actNs = actual.findDeclarationsForNamespaceByQualifiedNameOrNull(QualifiedName("test.Test"))!!
            assertEquals(expNs.scopeDefinition, actNs.scopeDefinition)
            assertEquals(expNs.scopeDefinition.flatMap { it.identifiables }, actNs.scopeDefinition.flatMap { it.identifiables })
            assertEquals(expNs.references, actNs.references)
        }

    }

    @Test
    fun check_typeModel() {
        val actual = aglProc.typesDomain
        val expected = grammarTypeModel("net.akehurst.language.Base", "References") {
            // declarations = rootIdentifiables scopes references?
            dataFor("declarations", "Declarations") {
                propertyListTypeOf("rootIdentifiables", "Identifiable", false)
                propertyListTypeOf("scopes", "Scope", false)
                propertyListTypeOf("references", "ReferenceDefinition", true)
            }
            // rootIdentifiables = identifiable*
            dataFor("rootIdentifiables", "RootIdentifiables") {
                propertyListTypeOf("identifiables", "Identifiable", false)
            }
            // scopes = scope*
            dataFor("scopes", "Scopes") {
                propertyListTypeOf("scope", "Scope", false)
            }
            // scope = 'scope' typeReference '{' identifiables '}
            dataFor("scope", "Scope") {
                propertyDataTypeOf("typeReference", "TypeReference", false)
                propertyListTypeOf("identifiables", "Identifiable", false)
            }
            // identifiables = identifiable*
            dataFor("identifiables", "Identifiables") {
                propertyListTypeOf("identifiable", "Identifiable", false)
            }
            // identifiable = 'identify' typeReference 'by' propertyReferenceOrNothing
            dataFor("identifiable", "Identifiable") {
                propertyDataTypeOf("typeReference", "TypeReference", false)
                propertyPrimitiveType("propertyReferenceOrNothing", "String", false)
            }
            // references = 'references' '{' referenceDefinitions '}'
            dataFor("references", "References") {
                propertyListTypeOf("referenceDefinitions", "ReferenceDefinition", false)
            }
            // referenceDefinitions = referenceDefinition*
            dataFor("referenceDefinitions", "ReferenceDefinitions") {
                propertyListTypeOf("referenceDefinition", "ReferenceDefinition", false)
            }
            // referenceDefinition = 'in' typeReference 'property' propertyReference 'refers-to' typeReferences
            dataFor("referenceDefinition", "ReferenceDefinition") {
                propertyDataTypeOf("typeReference", "TypeReference", false)
                propertyDataTypeOf("propertyReference", "PropertyReference", false)
                propertyListTypeOf("typeReferences", "TypeReference", false)
            }
            // typeReferences = [typeReferences / '|']+
            dataFor("typeReferences", "TypeReferences") {
                propertyListSeparatedTypeOf("typeReference", "TypeReference", "String", false)
            }
            // propertyReferenceOrNothing = '§nothing' | propertyReference
            dataFor("propertyReferenceOrNothing", "PropertyReferenceOrNothing") {

            }
            // typeReference = IDENTIFIER     // same as grammar rule name
            dataFor("typeReference", "TypeReference") {
                propertyPrimitiveType("identifier", "String", false)
            }
            // propertyReference = IDENTIFIER // same as grammar rule name
            dataFor("propertyReference", "PropertyReference") {
                propertyPrimitiveType("identifier", "String", false)
            }
            // leaf IDENTIFIER = "[a-zA-Z_][a-zA-Z_0-9-]*"

        }

        GrammarTypeModelTest.tmAssertEquals(expected, actual)
    }

    @Test
    fun single_line_comment() {

        val sentence = """
            // single line comment
        """.trimIndent()

        val result = aglProc.process(sentence)

        val expected = CrossReferenceDomainDefault(SimpleName(""))

        assertEquals(expected.declarationsForNamespace, result.asm?.declarationsForNamespace)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
    }

    @Test
    fun multi_line_comment() {

        val text = """
            /* multi
               line
               comment
            */
        """.trimIndent()

        val result = aglProc.process(text)

        val expected = CrossReferenceDomainDefault(SimpleName(""))

        assertEquals(expected.declarationsForNamespace, result.asm?.declarationsForNamespace)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
    }

    @Test
    fun one_empty_scope() {
        val grammarStr = """
                namespace test
                grammar Test {
                    rule1 = 'a' ;
                }
            """.trimIndent()

        val sentence = """
            namespace test
                references Test {
                    scope Rule1 { }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                scope("Rule1") {
                }
            }
        }

        test(grammarStr, sentence, expected)
    }

    @Test
    fun one_empty_scope_wrong_scope_ruleName() {
        val grammarStr = """
                namespace test
                    grammar Test {
                        rule1 = 'a' ;
                    }
            """.trimIndent()

        val sentence = """
            namespace test
                references Test {
                    scope RuleX { }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                scope("RuleX") { }
            }
        }
        val expIssues = setOf(
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(51, 15, 3, 5, null), ReferencesIssues.REF_011_TYPE_NOT_FOUND.code,
                "Scope type 'RuleX' not found", ReferencesIssues.REF_011_TYPE_NOT_FOUND.hint
            )
        )

        test(grammarStr, sentence, expected, null, expIssues)
    }

    @Test
    fun scope_one_identifiable() {
        val grammarStr = """
                namespace test
                grammar Test {
                    rule1 = 'X' rule2 'Y' ;
                    rule2 = 'a' rule3 ;
                    leaf rule3 = "[a-z]" ;
                }
            """.trimIndent()

        val sentence = """
            namespace test
                references Test {
                    scope Rule1 {
                        identify Rule2 by rule3
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                scope("Rule1") {
                    identify("Rule2", "rule3")
                }
            }
        }

        test(grammarStr, sentence, expected)
    }

    @Test
    fun scope_one_identifiable_wrong_type_ruleName() {
        val grammarStr = """
                namespace test
                grammar Test {
                    rule1 = 'X' rule2 'Y' ;
                    rule2 = 'a' rule3 ;
                    rule3 = "[a-z]" ;
                }
            """.trimIndent()

        val sentence = """
            namespace test
                references Test {
                    scope Rule1 {
                        identify RuleX by rule3
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                scope("Rule1") {
                    identify("RuleX", "rule3")
                }
            }
        }
        val expIssues = setOf(
            LanguageIssue(
                LanguageIssueKind.ERROR,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(80, 22, 4, 5, null), ReferencesIssues.REF_011_TYPE_NOT_FOUND.code,
                "Type to identify 'RuleX' not found", ReferencesIssues.REF_011_TYPE_NOT_FOUND.hint
            )
        )

        test(grammarStr, sentence, expected, null, expIssues)

    }

    @Test
    fun scope_one_identifiable_wrong_property_ruleName() {
        val grammarStr = """
                namespace test
                grammar Test {
                    rule1 = 'X' rule2 'Y' ;
                    rule2 = 'a' rule3 ;
                    rule3 = "[a-z]" ;
                }
            """.trimIndent()


        val sentence = """
            namespace test
                references Test {
                    scope Rule1 {
                        identify Rule2 by ruleX
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                scope("Rule1") {
                    identify("Rule2", "ruleX")
                }
            }
        }
        val expIssues = setOf(
            LanguageIssue(
                LanguageIssueKind.ERROR,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(89, 31, 4, 5, null), ExpressionsIssues.EXP_001_NO_PROPERTY.code,
                "Type 'Rule2' has no property 'ruleX'"
            , ExpressionsIssues.EXP_001_NO_PROPERTY.hint),
            LanguageIssue(
                LanguageIssueKind.ERROR,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(89, 31, 4, 5, null), ReferencesIssues.REF_013_PROPERTY_NOT_FOUND.code,
                "In scope for type 'Rule1', 'ruleX' not found for identifying property of 'Rule2'", ReferencesIssues.REF_013_PROPERTY_NOT_FOUND.hint
            )
        )

        test(grammarStr, sentence, expected, null, expIssues)

    }

    @Test
    fun one_reference() {
        val grammarStr = """
            namespace test
            grammar Test {
                rule1 = 'X' rule2 'Y' ;
                rule2 = 'a' rule3 ;
                rule3 = "[a-z]" ;
            }
        """.trimIndent()

        val sentence = """
            namespace test
                references Test {
                    refer-to Rule1 by rule2.rule3
                    in Rule2 {
                        property rule3 refers-to Rule1
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                referTo("Rule1", "rule2.rule3")
                reference("Rule2") {
                    property("rule3", listOf("Rule1"), null)
                }
            }
        }

        test(grammarStr, sentence, expected)

    }

    @Test
    fun one_reference_unknown_rules() {
        val grammarStr = """
            namespace test
            grammar Test {
                rule1 = 'X' rule2 'Y' ;
                rule2 = 'a' rule3 ;
                rule3 = "[a-z]" ;
            }
        """.trimIndent()

        val sentence = """
            namespace test
                references Test {
                    in RuleX {
                        property ruleY refers-to RuleZ|RuleW
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                reference("RuleX") {
                    property("ruleY", listOf("RuleZ", "RuleW"), null)
                }
            }
        }
        val expIssues = setOf(
            LanguageIssue(
                LanguageIssueKind.ERROR,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(48, 12, 3, 5, null), ReferencesIssues.REF_011_TYPE_NOT_FOUND.code,
                "Referring type 'RuleX' not found", ReferencesIssues.REF_011_TYPE_NOT_FOUND.hint
            )
        )

        test(grammarStr, sentence, expected, null, expIssues)

    }

    @Test
    fun one_reference_to_three() {
        val grammarStr = """
                namespace test
                grammar Test {
                    rule1 = 'X' rule2 'Y' ;
                    rule2 = 'a' rule3 ;
                    rule3 = "[a-z]" ;
                }
            """.trimIndent()

        // rule 9 (REF-072): each referred type needs an identity or a 'refer-to' line; Rule1's only property is the reference itself
        val sentence = """
            namespace test
                references Test {
                    refer-to Rule1 by 'x'
                    refer-to Rule2 by rule3
                    refer-to Rule3 by 'y'
                    in Rule1 {
                        property rule2 refers-to Rule1|Rule2|Rule3
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                referTo("Rule1", "'x'")
                referTo("Rule2", "rule3")
                referTo("Rule3", "'y'")
                reference("Rule1") {
                    property("rule2", listOf("Rule1", "Rule2", "Rule3"), null)
                }
            }
        }

        test(grammarStr, sentence, expected)

    }

    @Test
    fun reference_to_external_type_fails() {
        val grammarStr = """
                namespace test
                grammar Test {
                    rule1 = 'X' rule2 'Y' ;
                    rule2 = 'a' rule3 ;
                    rule3 = "[a-z]" ;
                }
            """.trimIndent()

        val sentence = """
            namespace test
                references Test {
                    in Rule2 {
                        property rule3 refers-to AnExternalType1 | AnExternalType2
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                reference("Rule2") {
                    property("rule3", listOf("AnExternalType1", "AnExternalType2"), null)
                }
            }
        }
        val expIssues = setOf(
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(93, 38, 4, 15, null), ReferencesIssues.REF_011_TYPE_NOT_FOUND.code,
                "For references in 'Rule2', referred to type 'AnExternalType1' not found", ReferencesIssues.REF_011_TYPE_NOT_FOUND.hint
            ),
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(111, 56, 4, 15, null), ReferencesIssues.REF_011_TYPE_NOT_FOUND.code,
                "For references in 'Rule2', referred to type 'AnExternalType2' not found", ReferencesIssues.REF_011_TYPE_NOT_FOUND.hint
            )
        )

        test(grammarStr, sentence, expected, null, expIssues)
    }

    @Test
    fun reference_to_external_type() {
        val grammarStr = """
                namespace test
                grammar Test {
                    rule1 = 'X' rule2 'Y' ;
                    rule2 = 'a' rule3 ;
                    rule3 = "[a-z]" ;
                }
            """.trimIndent()

        val additionalTypeModel = typesDomain("externals", true) {
            namespace("external") {
                // rule 9 (REF-072): a referred type needs an identity or a 'refer-to' line
                data("AnExternalType1") { propertyOf(setOf(PropertyCharacteristic.READ_ONLY, PropertyCharacteristic.STORED), "name", "String", false) }
                data("AnExternalType2") { propertyOf(setOf(PropertyCharacteristic.READ_ONLY, PropertyCharacteristic.STORED), "name", "String", false) }
            }
        }

        val sentence = """
            namespace test
                import external
                references Test {
                    refer-to AnExternalType1 by name
                    refer-to AnExternalType2 by name
                    in Rule2 {
                        property rule3 refers-to AnExternalType1 | AnExternalType2
                    }
                }
        """.trimIndent()

        val expected = crossReferenceDomain("Test") {
            declarationsFor("test.Test") {
                import("external")
                referTo("AnExternalType1", "name")
                referTo("AnExternalType2", "name")
                reference("Rule2") {
                    property("rule3", listOf("AnExternalType1", "AnExternalType2"), null)
                }
            }
        }

        test(grammarStr, sentence, expected, additionalTypeModel)

    }

    //TODO more checks + check rules (types/properties) exist in context of grammar


}