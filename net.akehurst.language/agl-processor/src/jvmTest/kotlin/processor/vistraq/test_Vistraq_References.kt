/**
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.processor.vistraq

import net.akehurst.language.agl.Agl
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.agl.semanticAnalyser.TestContextSimple
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.agl.simple.*
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.kotlinx.collections.lazyMutableMapNotNull
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.sentence.api.InputLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_Vistraq_References {

    companion object {
        private val grammarStr = GrammarString(this::class.java.getResource("/vistraq/version_/grammar.agl-grm")?.readText() ?: error("File not found"))
        private val scopeModelStr = CrossReferenceString(this::class.java.getResource("/vistraq/version_/references.agl-ref")?.readText() ?: error("File not found"))

        private val grammarList =
            Agl.registry.agl.grammar.processor!!.process(grammarStr.value, Agl.options { semanticAnalysis { sentenceContext(contextFromGrammarRegistry(Agl.registry)) } })
                .let {
                    check(it.allIssues.errors.isEmpty()) { it.allIssues.toString() }
                    it.asm!!
                }
        private val processors by lazyMutableMapNotNull<String, LanguageProcessor<Asm, SentenceContext>> { grmName ->
            val grm = grammarList
            val cfg = Agl.configuration {
                targetGrammarName(null) //use default
                defaultGoalRuleName(null) //use default
                //typeModelResolver { p -> ProcessResultDefault<TypeModel>(TypeModelFromGrammar.create(p.grammar!!), IssueHolder(LanguageProcessorPhase.ALL)) }
                crossReferenceResolver { p -> CrossReferenceDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), scopeModelStr) }
                syntaxAnalyserResolver { p ->
                    ProcessResultDefault(
                        SyntaxAnalyserSimple(p.typesDomain, p.transformDomain, p.targetGrammar!!.qualifiedName))
                }
                semanticAnalyserResolver { p -> ProcessResultDefault(SemanticAnalyserSimple(p.typesDomain, p.crossReferenceDomain)) }
                //styleResolver { p -> AglStyleModelDefault.fromString(ContextFromGrammar.createContextFrom(listOf(p.grammar!!)), "") }
                //formatterResolver { p -> AglFormatterModelFromAsm.fromString(ContextFromTypeModel(p.typeModel), FormatString("")) }
                //completionProvider { p ->
                //     ProcessResultDefault(
                //        CompletionProviderDefault(p.grammar!!, TypeModelFromGrammar.defaultConfiguration, p.typeModel, p.crossReferenceModel),
                //        IssueHolder(LanguageProcessorPhase.ALL)
                //    )
                //}
            }
            Agl.processorFromGrammar(grm, cfg)
        }

        fun test(
            grammar: String,
            goal: String,
            sentence: String,
            sentenceContext: SentenceContext,
            resolveReferences: Boolean,
            expectedContext: SentenceContext,
            expectedAsm: Asm? = null,
            expectedIssues: List<LanguageIssue> = emptyList()
        ) {
            val proc = processors[grammar]
            val result = proc.process(sentence, Agl.options {
                parse { goalRuleName(goal) }
                semanticAnalysis {
                    sentenceContext(sentenceContext)
                    resolveReferences(resolveReferences)
                }
            })
            println(sentenceContext.asString())
            println(result.asm?.asString())
            assertEquals(expectedIssues.joinToString("\n"), result.allIssues.errors.joinToString("\n"), result.allIssues.toString())
            assertEquals(expectedContext.asString(), sentenceContext.asString())
            expectedAsm?.let { assertEquals(expectedAsm.asString(), result.asm!!.asString()) }
            TestContextSimple.assertMatches(expectedContext, sentenceContext)
        }
    }

    @Test
    fun typeModel() {
        val typeModel = AsmTransformDomainDefault.fromGrammarDomain(grammarList).asm?.typesDomain!!
        println(typeModel.asString())
    }

    @Test
    fun crossReferenceModel() {
        val typeModel = AsmTransformDomainDefault.fromGrammarDomain(grammarList).asm?.typesDomain!!
        val result = Agl.registry.agl.crossReference.processor!!.process(
            scopeModelStr.value,
            Agl.options {
                semanticAnalysis { sentenceContext(contextFromTypesDomain(typeModel)) }
            }
        )
        // identity design rule 2: a link type without 'linkTypeId' has no identity (REF-071, a warning), nothing else
        assertEquals(listOf("REF-071"), result.allIssues.map { it.code?.value }, result.allIssues.toString())
    }

    @Test
    fun TIM_links_valid() {
        val grammar = "TIM"
        val goal = "model"
        val sentence = """
            typed-graph-model {
                node-type A {}
                node-type B {}
                link-type AB: A --- B
            }
        """.trimIndent()

        val expectedContext = contextAsmSimple {
            forSentence(null) {
                item("A", "vistraq.query.TIM.NodeType", null, "/A")
                item("B", "vistraq.query.TIM.NodeType", null, "/B")
                item("AB", "vistraq.query.TIM.LinkType", null, "/AB")
                scope("AB","??")
            }
        }

        test(grammar, goal, sentence, contextAsmSimpleWithAsmPath(), true, expectedContext)
    }

    @Test
    fun TIM_links_invalid() {
        val grammar = "TIM"
        val goal = "model"
        val sentence = """
            typed-graph-model {
                node-type A {}
                node-type B {}
                link-type CD: C --- D
            }
        """.trimIndent()

        val expectedContext = contextAsmSimple {
            forSentence(null) {
                item("A", "vistraq.query.TIM.NodeType", null, "/A")
                item("B", "vistraq.query.TIM.NodeType", null, "/B")
                item("CD", "vistraq.query.TIM.LinkType", null, "/CD")
                scope("CD","??")
            }
        }

        val expectedIssues = listOf(
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(62, 5, 4, 21, null), ReferencesIssues.REF_037_NOT_RESOLVED.code,
                "Reference 'C' not resolved, to type(s) [NodeType] in scope '/CD'", ReferencesIssues.REF_037_NOT_RESOLVED.hint, data = null
            ),
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(62, 5, 4, 21, null), ReferencesIssues.REF_037_NOT_RESOLVED.code,
                "Reference 'D' not resolved, to type(s) [NodeType] in scope '/CD'", ReferencesIssues.REF_037_NOT_RESOLVED.hint, data = null
            )
        )

        test(grammar, goal, sentence, contextAsmSimpleWithAsmPath(), true, expectedContext, null, expectedIssues)
    }

    @Test
    fun Unit_reference_to_NodeType_valid() {
        val grammar = "Unit"
        val goal = "unit"
        val sentence = """
            MATCH A
            
            typed-graph-model {
                node-type A {}
            }
        """.trimIndent()

        val expected = contextAsmSimple {
            forSentence(null) {
                item("A", "vistraq.query.TIM.NodeType", null, "/A")
            }
        }

        test(grammar, goal, sentence, contextAsmSimpleWithAsmPath(), true, expected)
    }

    @Test
    fun Unit_reference_to_NodeType_invalid() {
        val grammar = "Unit"
        val goal = "unit"
        val sentence = """
            MATCH B
            
            typed-graph-model {
                node-type A {}
            }
        """.trimIndent()

        val expectedContext = contextAsmSimple {
            forSentence(null) {
                item("A", "vistraq.query.TIM.NodeType", null, "/A")
            }
        }

        val expectedIssues = listOf(
            LanguageIssue(
                LanguageIssueKind.ERROR,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(6, 7, 1, 1, null), ReferencesIssues.REF_037_NOT_RESOLVED.code,
                "Reference 'B' not resolved, to type(s) [NodeType] in scope '/'", ReferencesIssues.REF_037_NOT_RESOLVED.hint,
                data = null
            )
        )

        test(grammar, goal, sentence, contextAsmSimpleWithAsmPath(), true, expectedContext, null, expectedIssues)
    }

    @Test
    fun Unit_reference_to_NodeType_2_invalid() {
        val grammar = "Unit"
        val goal = "unit"
        val sentence = """
            MATCH B JOIN MATCH A
            
            typed-graph-model {
                node-type A {}
            }
        """.trimIndent()

        val expectedContext = contextAsmSimple {
            forSentence(null) {
                item("A", "vistraq.query.TIM.NodeType", null, "/A")
            }
        }

        val expectedIssues = listOf(
            LanguageIssue(
                LanguageIssueKind.ERROR,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(6, 7, 1, 1, null), ReferencesIssues.REF_037_NOT_RESOLVED.code, // 'B' in "MATCH B ..." (was the location of 'A': both MATCH elements had the same embedded parse path)
                "Reference 'B' not resolved, to type(s) [NodeType] in scope '/'",
                ReferencesIssues.REF_037_NOT_RESOLVED.hint
            )
        )

        test(grammar, goal, sentence, contextAsmSimpleWithAsmPath(), true, expectedContext, null, expectedIssues)
    }


}
