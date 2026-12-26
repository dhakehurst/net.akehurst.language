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

package net.akehurst.language.agl.processor

import net.akehurst.language.parsermessages.ParserIssues
import net.akehurst.language.base.api.key
import net.akehurst.language.grammar.processor.AglGrammarIssues
import net.akehurst.language.agl.Agl
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.*
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.asm.GrammarDomainDefault
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.style.api.AglStyleDomain
import kotlin.test.*

class test_LanguageDefinitionDefault {

    lateinit var sut: LanguageDefinition<Asm, SentenceContext>

    val grammarStrObserverCalled = mutableListOf<Pair<GrammarString?, GrammarString?>>()
    val grammarStrObserver: (GrammarString?, GrammarString?) -> Unit = { old, new -> grammarStrObserverCalled.add(Pair(old, new)) }
    val grammarObserverCalled = mutableListOf<Pair<GrammarDomain?, GrammarDomain?>>()
    val grammarObserver: (GrammarDomain?, GrammarDomain?) -> Unit = { old, new -> grammarObserverCalled.add(Pair(old, new)) }

    val crossReferenceModelStrObserverCalled = mutableListOf<Pair<CrossReferenceString?, CrossReferenceString?>>()
    val crossReferenceModelStrObserver: (CrossReferenceString?, CrossReferenceString?) -> Unit = { old, new -> crossReferenceModelStrObserverCalled.add(Pair(old, new)) }
    val crossReferenceDomainCalled = mutableListOf<Pair<CrossReferenceDomain?, CrossReferenceDomain?>>()
    val crossReferenceModelObserver: (CrossReferenceDomain?, CrossReferenceDomain?) -> Unit = { old, new -> crossReferenceDomainCalled.add(Pair(old, new)) }

    val processorObserverCalled = mutableListOf<Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>>()
    val processorObserver: (LanguageProcessor<*, *>?, LanguageProcessor<*, *>?) -> Unit = { old, new -> processorObserverCalled.add(Pair(old, new)) }

    val styleStrObserverCalled = mutableListOf<Pair<StyleString?, StyleString?>>()
    val styleStrObserver: (StyleString?, StyleString?) -> Unit = { old, new -> styleStrObserverCalled.add(Pair(old, new)) }
    val styleObserverCalled = mutableListOf<Pair<AglStyleDomain?, AglStyleDomain?>>()
    val styleObserver: (AglStyleDomain?, AglStyleDomain?) -> Unit = { old, new -> styleObserverCalled.add(Pair(old, new)) }

    val formatterStrObserverCalled = mutableListOf<Pair<FormatString?, FormatString?>>()
    val formatterStrObserver: (FormatString?, FormatString?) -> Unit = { old, new -> formatterStrObserverCalled.add(Pair(old, new)) }
    val formatterObserverCalled = mutableListOf<Pair<AglFormatDomain?, AglFormatDomain?>>()
    val formatterObserver: (AglFormatDomain?, AglFormatDomain?) -> Unit = { old, new -> formatterObserverCalled.add(Pair(old, new)) }

    @BeforeTest
    fun before() {
        this.sut = Agl.languageDefinitionFromStringSimple(
            identity = LanguageIdentity("ns.test"),
            grammarDefinitionStr = null,
            typesStr = null,
            asmTransformStr = null,
            referenceStr =  null,
            styleStr = null,
            formatterStr = null,
            configurationBase = Agl.configurationSimple(),
            grammarAglOptions =  Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(Agl.registry)) } },
        )
        sut.grammarStrObservers.add(grammarStrObserver)
        sut.grammarObservers.add(grammarObserver)

        sut.crossReferenceStrObservers.add(crossReferenceModelStrObserver)
        //sut.crossReferenceModelObservers.add(crossReferenceModelObserver)

        sut.processorObservers.add(processorObserver)

        sut.styleStrObservers.add(styleStrObserver)
        //sut.styleObservers.add(styleObserver)

        sut.formatterStrObservers.add(formatterStrObserver)
        //sut.formatterObservers.add(formatterObserver)

        assertTrue(sut.issues.errors.isEmpty(), sut.issues.toString())
    }

    private fun reset() {
        this.grammarStrObserverCalled.clear()
        this.grammarObserverCalled.clear()

        this.crossReferenceModelStrObserverCalled.clear()
        this.crossReferenceDomainCalled.clear()

        this.processorObserverCalled.clear()

        this.styleStrObserverCalled.clear()
        this.styleObserverCalled.clear()

        this.formatterStrObserverCalled.clear()
        this.formatterObserverCalled.clear()
    }

    @Test
    fun languageDefinitionFromStringSimple__empty() {
        val def =Agl.languageDefinitionFromStringSimple(
            identity = LanguageIdentity("ns.Test1"),
            grammarDefinitionStr = null,
            typesStr = null,
            asmTransformStr = null,
            referenceStr =  null,
            styleStr = null,
            formatterStr = null,
            configurationBase = Agl.configurationSimple(),
            grammarAglOptions =  Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(Agl.registry)) } },
        )
        assertNull(def.grammarString)
        assertNull(def.targetGrammar)
        assertNull(def.processor)
        assertNull(def.typesDomain)
        assertNull(def.transformDomain)
        assertNull(def.crossReferenceDomain)
        assertNull(def.styleDomain)
        assertNull(def.formatter)
        assertTrue(sut.issues.isEmpty())
    }

    @Test
    fun languageDefinitionFromStringSimple__grammar_only() {
        val g = GrammarString("namespace ns grammar Test1 { S = 'b'; }")
        val def =Agl.languageDefinitionFromStringSimple(
            identity = LanguageIdentity("ns.Test1"),
            grammarDefinitionStr = g,
            typesStr = null,
            asmTransformStr = null,
            referenceStr =  null,
            styleStr = null,
            formatterStr = null,
            configurationBase = Agl.configurationSimple(),
            grammarAglOptions =  Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(Agl.registry)) } },
        )
        println("assert")
        assertEquals(g, def.grammarString)
        assertNotNull(def.targetGrammar)
        assertNotNull(def.processor)
        assertNotNull(def.typesDomain)
        assertNotNull(def.transformDomain)
        assertNotNull(def.crossReferenceDomain)
        assertNull(def.styleDomain)
        assertNotNull(def.formatter)
        assertTrue(sut.issues.isEmpty())
    }

    @Test
    fun languageDefinitionFromStringSimple__all() {
        val grammarStr = GrammarString("namespace ns grammar Test1 { S = 'b'; }")
        val transformStr = AsmTransformString("")
        val referenceStr = CrossReferenceString("")
        val styleStr = StyleString("namespace test styles Test {}")
        val def  = Agl.languageDefinitionFromStringSimple(
            identity = LanguageIdentity("test"),
            grammarDefinitionStr = grammarStr,
            //typeStr = SimpleArch.typeStr,
            asmTransformStr = transformStr,
            referenceStr = referenceStr,
            styleStr = styleStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                targetGrammarName("Patterns")
                defaultGoalRuleName("statement")
            },
            grammarAglOptions = Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromRegistryGrammars(Agl.registry))
                    option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false)
                }
            },
        )
        println("assert")
        assertEquals(grammarStr, def.grammarString)
        assertNotNull(def.targetGrammar)
        assertNotNull(def.processor)
        assertNotNull(def.typesDomain)
        assertNotNull(def.transformDomain)
        assertNotNull(def.crossReferenceDomain)
        assertNotNull(def.styleDomain)
        assertTrue(def.styleDomain!!.isEmpty.not())
        assertNotNull(def.formatter)
        assertTrue(sut.issues.isEmpty())
    }


    @Test
    fun modifyObservers() {
        sut.grammarStrObservers.add { s1: GrammarString?, s2: GrammarString? ->
            println("Grammar changed: $s1, $s2")
        }

        sut.update( GrammarString("something new"))
    }

    @Test
    fun grammarStr_change_null_to_null() {
        sut.update(grammarString =  null)
        assertNull(sut.grammarString)
        assertNull(sut.targetGrammar)
        assertNull(sut.processor)
        assertTrue(sut.issues.isEmpty())
        assertTrue(grammarStrObserverCalled.isEmpty())
        assertTrue(grammarObserverCalled.isEmpty())
        assertTrue(crossReferenceModelStrObserverCalled.isEmpty())
        assertTrue(crossReferenceDomainCalled.isEmpty())
        assertTrue(processorObserverCalled.isEmpty())
        assertTrue(styleStrObserverCalled.isEmpty())
        assertTrue(styleObserverCalled.isEmpty())
        assertTrue(formatterStrObserverCalled.isEmpty())
        assertTrue(formatterObserverCalled.isEmpty())
    }

    @Test
    fun grammarStr_change_null_to_value_invalid_parse() {
        val g = GrammarString("xxxxx")
        sut. update(grammarString = g)
        assertEquals(g, sut.grammarString)
        assertNull(sut.targetGrammar)
        assertNull(sut.processor)
        assertEquals(
            setOf(
                LanguageIssue(LanguageIssueKind.ERROR, LanguageProcessorPhase.PARSE, InputLocation(0, 1, 1, 1, null), ParserIssues.PRS_001_PARSE_FAILED.code, "Failed to match {<GOAL>} at: ^xxxxx", data = setOf("'#'","<EOT>","'namespace'"))
            ), sut.issues.all
        )
        assertEquals(listOf(Pair<GrammarString?, GrammarString?>(null, g)), grammarStrObserverCalled)
        val exp1: List<Pair<GrammarDomain?, GrammarDomain?>> = listOf(Pair(GrammarDomainDefault(SimpleName("test")), GrammarDomainDefault(SimpleName("Error"))))
        assertEquals(exp1, grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(emptyList(), processorObserverCalled)
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun grammarStr_change_null_to_value_invalid_syn() {
        val g = GrammarString("namespace ns grammar Test : XX { S = 'b'; }")
        sut.update(grammarString = g)
        assertEquals(g, sut.grammarString)
        assertNull(sut.targetGrammar) // should be a grammar...though it is invalid
        assertNull(sut.processor)
        assertEquals(
            setOf(
                LanguageIssue(
                    LanguageIssueKind.ERROR,
                    LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                    InputLocation(26, 27, 1, 4, null), AglGrammarIssues.GRM_002_GRAMMAR_NOT_FOUND.code,
                    "Grammar 'XX' not found", AglGrammarIssues.GRM_002_GRAMMAR_NOT_FOUND.hint,
                    data = null
                )
            ), sut.issues.all
        )

        assertEquals(listOf(Pair<GrammarString?, GrammarString?>(null, g)), grammarStrObserverCalled)
        val exp1: List<Pair<GrammarDomain?, GrammarDomain?>> = listOf(Pair(GrammarDomainDefault(SimpleName("test")), GrammarDomainDefault(SimpleName("Error"))))
        assertEquals(exp1, grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(emptyList(), processorObserverCalled)
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun grammarStr_change_null_to_value_invalid_sem() {
        val g = GrammarString("namespace ns grammar Test { S = b; }")
        sut.update(grammarString = g)
        assertEquals(g, sut.grammarString)
        assertNull(sut.targetGrammar)
        assertNull(sut.processor)
        assertEquals(
            setOf(
                LanguageIssue(
                    LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                    InputLocation(32, 33, 1, 1, null), AglGrammarIssues.GRM_017_RULE_NOT_FOUND.code, "GrammarRule 'b' not found in grammar 'Test'", AglGrammarIssues.GRM_017_RULE_NOT_FOUND.hint,
                    data = null
                )
            ), sut.issues.all
        )
        assertEquals(listOf(Pair<GrammarString?, GrammarString?>(null, g)), grammarStrObserverCalled)
        val exp1: List<Pair<GrammarDomain?, GrammarDomain?>> = listOf(Pair(GrammarDomainDefault(SimpleName("test")), GrammarDomainDefault(SimpleName("Error"))))
        assertEquals(exp1, grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(emptyList(), processorObserverCalled)
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun grammarStr_change_null_to_value() {
        val g = GrammarString("namespace ns grammar Test { S = 'b'; }")
        sut.update(grammarString = g)

        assertEquals(g, sut.grammarString)
        assertNotNull(sut.targetGrammar)
        assertNotNull(sut.processor)
        assertTrue(sut.issues.isEmpty(), sut.issues.toString())

        assertEquals(listOf(Pair<GrammarString?, GrammarString?>(null, g)), grammarStrObserverCalled)
        assertEquals(
            listOf(Pair<GrammarDomain?, GrammarDomain?>(GrammarDomainDefault(SimpleName("test")), sut.grammarDomain)),
            grammarObserverCalled
        )
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(listOf(Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(null, sut.processor)), processorObserverCalled)
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun grammarStr_change_value_to_null() {
        // a null argument to update means 'unchanged' (TF1), so the grammar is kept and no observer is notified
        val g = GrammarString("namespace ns grammar Test { S = 'b'; }")
        sut.update(grammarString = g)
        val oldGrammar = sut.grammarDomain
        val oldProc = sut.processor
        this.reset()
        sut.update(grammarString = null)

        assertEquals(g, sut.grammarString)
        assertSame(oldGrammar, sut.grammarDomain)
        assertNotNull(sut.targetGrammar)
        assertSame(oldProc, sut.processor)
        assertTrue(sut.issues.isEmpty())

        assertEquals(emptyList(), grammarStrObserverCalled)
        assertEquals(emptyList(), grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(emptyList(), processorObserverCalled)
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun grammarStr_change_value_to_same_value() {
        val g1 = GrammarString("namespace ns grammar Test { S = 'b'; }")
        sut.update(grammarString = g1)
        val oldGrammar = sut.targetGrammar
        val oldProc = sut.processor
        this.reset()
        val g2 = GrammarString("namespace ns grammar Test { S = 'b'; }")
        sut.update(grammarString = g2)

        assertEquals(g2, sut.grammarString)
        assertNotNull(sut.targetGrammar)
        assertNotNull(sut.processor)
        assertTrue(sut.issues.isEmpty())

        assertEquals(emptyList(), grammarStrObserverCalled)
        assertEquals(emptyList(), grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(emptyList(), processorObserverCalled)
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun grammarStr_change_value_to_diff_value() {
        val g1 = GrammarString("namespace ns grammar Test { S = 'b'; }")
        sut.update(grammarString = g1)
        val oldGrammar = sut.grammarDomain
        val oldProc = sut.processor
        this.reset()
        val g2 = GrammarString("namespace ns grammar Test { S = 'c'; }")
        sut.update(grammarString = g2)

        assertEquals(g2, sut.grammarString)
        assertNotNull(sut.targetGrammar)
        assertNotNull(sut.processor)
        assertTrue(sut.issues.isEmpty())

        assertEquals(listOf(Pair<GrammarString?, GrammarString?>(g1, g2)), grammarStrObserverCalled)
        assertEquals(listOf(Pair(oldGrammar, sut.grammarDomain)), grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(
            listOf(
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(oldProc, null),
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(null, sut.processor)
            ), processorObserverCalled
        )
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun update_grammarStr_change_empty_to_diff_value_and_set_defaultGoalRule() {
        val g1 = GrammarString("")
        sut.update(grammarString = g1)
        val oldGrammar = sut.grammarDomain
        val oldProc = sut.processor
        this.reset()
        val g2 = GrammarString("namespace ns grammar Test { S = 'c'; }")
        sut.update(g2, null, null,null,null)
//        sut.defaultGoalRule = GrammarRuleName("statement")

        assertEquals(g2, sut.grammarString)
        assertNotNull(sut.targetGrammar)
        assertNotNull(sut.processor)
        assertTrue(sut.issues.isEmpty())

        assertEquals(listOf(Pair<GrammarString?, GrammarString?>(g1, g2)), grammarStrObserverCalled)
        assertEquals(listOf(Pair(oldGrammar, sut.grammarDomain)), grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(
            listOf(
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(oldProc, null),
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(null, sut.processor)
            ), processorObserverCalled
        )
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun update_grammarStr_change_value_to_diff_value() {
        val g1 = GrammarString("namespace ns grammar Test { S = 'b'; }")
        sut.update(grammarString = g1)
        val oldGrammar = sut.grammarDomain
        val oldProc = sut.processor
        this.reset()
        val g2 = GrammarString("namespace ns grammar Test { S = 'c'; }")
        sut.update(g2, null, null,null,null)

        assertEquals(g2, sut.grammarString)
        assertNotNull(sut.targetGrammar)
        assertNotNull(sut.processor)
        assertTrue(sut.issues.isEmpty())

        assertEquals(listOf(Pair<GrammarString?, GrammarString?>(g1, g2)), grammarStrObserverCalled)
        assertEquals(listOf(Pair(oldGrammar, sut.grammarDomain)), grammarObserverCalled)
        assertEquals(emptyList(), crossReferenceModelStrObserverCalled)
        assertEquals(emptyList(), crossReferenceDomainCalled)
        assertEquals(
            listOf(
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(oldProc, null),
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(null, sut.processor)
            ), processorObserverCalled
        )
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun crossReferenceModelStr_change_value_to_diff_value() {
        assertNull(sut.grammarString)
        assertNull(sut.crossReferenceString)
        assertNull(sut.styleString)

        val g1 = GrammarString(
            """
            namespace ns
            grammar Test {
                S = I* ;
                I = D | R ;
                D = 'def' N ;
                R = 'ref' N ;
                N = "[a-z]+" ;
            }
        """
        )
        sut.update(grammarString = g1)
        assertEquals(g1, sut.grammarString)
        val cm1 = CrossReferenceString(
            """
            namespace ns.Test
                identify R by n
        """
        )
        sut.update(crossReferenceString = cm1)
        assertEquals(cm1, sut.crossReferenceString)
        assertEquals("R", sut.crossReferenceDomain!!.allDefinitions.get(0).scopeDefinition.first().identifiables.get(0).typeDefinition.key.asString("."))
        assertTrue(sut.crossReferenceDomain!!.allDefinitions.get(0).references.isEmpty())
        val oldCrossReferenceModel = sut.crossReferenceDomain
        val oldProc = sut.processor
        this.reset()

        val cm2 = CrossReferenceString(
            """
            namespace ns.Test
                identify D by n
                references {
                  in R {
                    property n refers-to D
                  }
                }
        """
        )
        sut.update(crossReferenceString = cm2)
        assertEquals(cm2, sut.crossReferenceString)
        assertEquals("D", sut.crossReferenceDomain!!.allDefinitions.get(0).scopeDefinition.first().identifiables.get(0).typeDefinition.key.asString("."))
        assertTrue(1 == sut.crossReferenceDomain!!.allDefinitions.get(0).references.size)

        assertEquals(cm2, sut.crossReferenceString)
        assertNotNull(sut.crossReferenceDomain)
        assertNotNull(sut.processor)
        assertTrue(sut.issues.isEmpty())

        assertEquals(listOf(Pair(cm1, cm2)), crossReferenceModelStrObserverCalled.toList())
//        assertEquals(listOf(Pair(oldCrossReferenceModel, sut.crossReferenceModel)), crossReferenceModelCalled.toList())
        assertEquals(
            listOf(
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(oldProc, null),
                Pair<LanguageProcessor<*, *>?, LanguageProcessor<*, *>?>(null, sut.processor)
            ), processorObserverCalled
        )
        assertEquals(emptyList(), styleStrObserverCalled)
        assertEquals(emptyList(), styleObserverCalled)
        assertEquals(emptyList(), formatterStrObserverCalled)
        assertEquals(emptyList(), formatterObserverCalled)
    }

    @Test
    fun update_crossReferenceModelStr_change_empty_to_diff_value() {
        assertNull(sut.grammarString)
        assertNull(sut.crossReferenceString)
        assertNull(sut.styleString)

        val g1 = GrammarString(
            """
            namespace ns
            grammar Test {
                S = I* ;
                I = D | R ;
                D = 'def' N ;
                R = 'ref' N ;
                N = "[a-z]+" ;
            }
        """
        )
        sut.update(grammarString = g1)
        assertEquals(g1, sut.grammarString)

        val cm1 = CrossReferenceString(
            """
            namespace ns.Test
                identify R by n
        """
        )
        sut.update(g1,null,null, cm1, null)
        assertEquals(cm1, sut.crossReferenceString)
        assertEquals("R", sut.crossReferenceDomain!!.allDefinitions.get(0).scopeDefinition.first().identifiables.get(0).typeDefinition.key.asString("."))
        assertTrue(sut.crossReferenceDomain!!.allDefinitions.get(0).references.isEmpty())
    }

    @Ignore
    @Test
    fun targetGrammar_change_null_to_value() {
        sut.update(grammarString = null)
        TODO()
    }

    @Ignore
    @Test
    fun defaultGoalRule_change_null_to_value() {
        sut.update(grammarString = null)
        TODO()
    }

    @Ignore
    @Test
    fun style_change_null_to_value() {
        sut.update(grammarString = null)
        TODO()
    }

    @Ignore
    @Test
    fun format_change_null_to_value() {
        sut.update(grammarString = null)
        TODO()
    }

    @Ignore
    @Test
    fun syntaxAnalyserResolver_change_null_to_value() {
        sut.update(grammarString = null)
        TODO()
    }

    @Ignore
    @Test
    fun semanticAnalyserResolver_change_null_to_value() {
        sut.update(grammarString = null)
        TODO()
    }

    @Ignore
    @Test
    fun aglOptions_change_null_to_value() {
        sut.update(grammarString = null)
        TODO()
    }

    @Test
    fun checkReferencesWork() {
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
        """
        )
        val scopeStr = CrossReferenceString(
            """
            namespace test.Test
                identify Primitive by id
                identify Datatype by id
                identify Collection by id
                references {
                    in TypeReference {
                        property type refers-to Primitive|Datatype|Collection
                    }
                }
            """
        )
        val sentence = """
            primitive String
            datatype A {
                a : String
            }
        """.trimIndent()

        sut.update(grammarString = grammarStr, crossReferenceString = scopeStr)
        val typeModel = sut.typesDomain
        val crossReferenceModel = sut.crossReferenceDomain
        assertTrue(sut.issues.errors.isEmpty(), sut.issues.toString())

        val result = sut.processor!!.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })

        val expected = asmSimple(typesDomain = typeModel!!, crossReferenceDomain = crossReferenceModel!!, sentenceContext = contextAsmSimple()) {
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
                                    propertyNothing("typeArguments")
                                }
                            }
                        }
                    }
                }
            }
        }

        assertNotNull(result.asm)
        assertTrue(result.allIssues.isEmpty(), result.allIssues.toString())
        assertEquals(expected.asString(), result.asm!!.asString())
    }
}