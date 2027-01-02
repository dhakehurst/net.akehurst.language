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
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ProcessOptions
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.sentence.api.InputLocation
import kotlin.test.*

class test_SemanticAnalyserSimple {

    private companion object {

        fun test(grammarStr: String, crossReferenceModelStr: String, sentence: String, options: ProcessOptions<Asm, SentenceContext>, expected: SentenceContext) {
            val processor = Agl.processorFromStringSimple(
                grammarDefinitionStr = GrammarString(grammarStr),
                referenceStr = CrossReferenceString(crossReferenceModelStr)
            ).let {
                it.processor!!.crossReferenceDomain
                check(it.issues.isEmpty()) { it.issues.toString() }
                it.processor!!
            }
            assertEquals(processor.targetGrammar!!.qualifiedName, processor.crossReferenceDomain.declarationsForNamespace.first().qualifiedName)
            val result = processor.process(sentence, options)
            assertTrue(result.allIssues.isEmpty(), result.allIssues.toString())
            assertNotNull(result.asm)
            assertEquals(expected.asString(), options.semanticAnalysis.sentenceContext!!.asString())
        }

        fun test_issues(grammarStr: String, crossReferenceModelStr: String, sentence: String, options: ProcessOptions<Asm, SentenceContext
                >, expected: List<LanguageIssue>) {
            val processor = Agl.processorFromStringSimple(
                grammarDefinitionStr = GrammarString(grammarStr),
                referenceStr = CrossReferenceString(crossReferenceModelStr)
            ).processor!!
            val result = processor.process(sentence, options)

            assertEquals(expected, result.allIssues.all.toList())
        }
    }

    @Test
    fun no_context_provided() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val referenceModelStr = """
            namespace test
              references Test { }
        """
        val sentence = "a"
        val context: SentenceContext? = null
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                sentenceContext(context)
            }
        }

        val expected = listOf(
            LanguageIssue(
                LanguageIssueKind.INFORMATION,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                null, ReferencesIssues.REF_026_NO_CONTEXT.code,
                "No context provided, references not built, checked or resolved, switch off semanticAnalysis or provide a context.", ReferencesIssues.REF_026_NO_CONTEXT.hint
            )
        )
        test_issues(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun context_provided() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val referenceModelStr = """
            namespace test
              references Test { }
        """
        val sentence = "a"
        val context = contextAsmSimple {  }
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null)
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun checkReferences_off() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val referenceModelStr = """
            namespace test
              references Test { }
        """
        val sentence = "a"
        val context = contextAsmSimple()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(false)
                sentenceContext(context)
            }
        }

        val expected = listOf(
            LanguageIssue(
                LanguageIssueKind.INFORMATION,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                null, ReferencesIssues.REF_027_STEP_SWITCHED_OFF.code,
                "Semantic Analysis option 'checkReferences' is off, references not checked.", ReferencesIssues.REF_027_STEP_SWITCHED_OFF.hint
            )
        )
        test_issues(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun checkReferences_on() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val referenceModelStr = """
            namespace test
              references Test { }
        """
        val sentence = "a"
        val context = contextAsmSimple()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null)
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun crossReferenceModel_empty() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val referenceModelStr = """
        """
        val sentence = "a"
        val context = contextAsmSimple()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = listOf(
            LanguageIssue(
                LanguageIssueKind.INFORMATION,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                null, ReferencesIssues.REF_028_NO_REFERENCES_DEFINITION.code,
                "The language has no references definition (CrossReferenceDomain is empty), so no references are checked or resolved.", ReferencesIssues.REF_028_NO_REFERENCES_DEFINITION.hint
            )
        )
        test_issues(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun crossReferenceModel_notEmpty() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """
        val referenceModelStr = """
            namespace test
              references Test { }
        """
        val sentence = "a"
        val context = contextAsmSimple()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null)
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun identifyingExpression_no_identifyingExpression_defined() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A B? C?;
                leaf A = 'a' ;
                leaf B = 'b' ;
                C = A ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    identify C by a
                }
        """
        val sentence = "a"
        val context = contextAsmSimple()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null)
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun identifyingExpression_by_value_Nothing() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A B? ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    identify S by b
                }
        """
        val sentence = "a"
        val context = contextAsmSimple()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null) {
                // 'b' is absent: the identifying expression gives \$nothing, so S is unnamed and not an item of the scope (q23-q25)
            }
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun identifyingExpression_string() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A B? ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    identify S by a
                }
        """
        val sentence = "a"
        val context = contextAsmSimpleWithAsmPath()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null) {
                item("a", "test.Test.S", null, "/a")
            }
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Ignore
    @Test
    fun identifyingExpression_integer() {
        TODO()
    }

    @Test
    fun identifyingExpression_listOfString_no_scope() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = As B? ;
                As = [A/'.']+ ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    identify S by as
                }
        """
        val sentence = "a.a.a"
        val context = contextAsmSimpleWithAsmPath()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = listOf(
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(0, 1, 1, 5, null), ReferencesIssues.REF_031_CANNOT_CREATE_SCOPE.code,
                "Cannot create a local reference in '/' for item with type 'test.Test.S' because there is no scope defined for the type, although its identifying expression evaluates to a List<String>", ReferencesIssues.REF_031_CANNOT_CREATE_SCOPE.hint
            )
        )
        test_issues(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun identifyingExpression_listOfString_with_scope_top_level_identify_applies_in_scope() {
        // a top-level identify applies in every scope (R4c), so S is identified in its own scope too (TF7, David 2026-12-24)
        val grammarStr = """
            namespace test
            grammar Test {
                S = As B? ;
                As = [A/'.']+ ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    identify S by as
                    scope S {
                
                    }
                }
        """
        val sentence = "a.a.a"
        val context = contextAsmSimpleWithAsmPath()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null) {
                scopedItem("a", "test.Test.S", null, "/a") {
                    scopedItem("a", "test.Test.S", null, "/a/a") {
                        scopedItem("a", "test.Test.S", null, "/a/a/a") {
                        }
                    }
                }
            }
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun identifyingExpression_listOfString_with_scope_but_not_identified_in_scope() {
        // S is identified (by a List<String>) only in the scope of R, not in its own scope
        val grammarStr = """
            namespace test
            grammar Test {
                R = 'r' S ;
                S = As B? ;
                As = [A/'.']+ ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    identify R by 'r'
                    scope R {
                        identify S by as
                    }
                    scope S {
                
                    }
                }
        """
        val sentence = "ra.a.a"
        val context = contextAsmSimpleWithAsmPath()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }
        val expected = listOf(
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(1, 2, 1, 5, null), ReferencesIssues.REF_031_CANNOT_CREATE_SCOPE.code,
                "Cannot create a local reference in '/r' for item with type 'test.Test.S' because the type has no identifying expression in the scope (which should evaluate to a List<String>)", ReferencesIssues.REF_031_CANNOT_CREATE_SCOPE.hint
            )
        )
        test_issues(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun identifyingExpression_listOfString_with_scope_but_identified_different_in_scope() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = As B? ;
                As = [A/'.']+ ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    refer-to S by as
                    scope S {
                        refer-to S by b
                    }
                }
        """
        val sentence = "a.a.a"
        val context = contextAsmSimpleWithAsmPath()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = listOf(
            LanguageIssue(
                LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                InputLocation(0, 1, 1, 5, null), ReferencesIssues.REF_031_CANNOT_CREATE_SCOPE.code,
                "Cannot create a local reference in '/' for item with type 'test.Test.S' because the identifying expression is different in the scope and the parent scope", ReferencesIssues.REF_031_CANNOT_CREATE_SCOPE.hint
            )
        )
        test_issues(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Test
    fun identifyingExpression_listOfString_with_scope_and_identified_in_scope() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = As B? ;
                As = [A/'.']+ ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val referenceModelStr = """
            namespace test
                references Test {
                    identify S by as
                    scope S {
                        identify S by as
                    }
                }
        """
        val sentence = "a.a.a"
        val context = contextAsmSimpleWithAsmPath()
        val options = Agl.options<Asm, SentenceContext> {
            semanticAnalysis {
                checkReferences(true)
                sentenceContext(context)
            }
        }

        val expected = contextAsmSimple {
            forSentence(null) {
                scopedItem("a", "test.Test.S", null, "/a") {
                    scopedItem("a", "test.Test.S", null, "/a/a") {
                        scopedItem("a", "test.Test.S", null, "/a/a/a") {
                        }
                    }
                }
            }
        }
        test(grammarStr, referenceModelStr, sentence, options, expected)
    }

    @Ignore
    @Test
    fun identifyingExpression_structure() {
        TODO()
    }

    @Ignore
    @Test
    fun resolveReferences_off() {
        TODO()
    }

    @Ignore
    @Test
    fun resolveReferences_on() {
        TODO()
    }

    @Ignore
    @Test
    fun listOfItems() {
        val grammarStr = """
            namespace test
            grammar test {
                S = L;
                L = I* ;
                I = 'a' | 'b' ;
            }
        """.trimIndent()
        val scopeModelStr = """
        """.trimIndent()
        val sentence = """
            aabba
        """.trimIndent()
        TODO()
        /*        val expected = scope {
                    element("S") {
                        propertyListOfString("l", listOf("a", "a", "b", "b", "a"))
                    }
                }

                test(grammarStr, scopeModelStr, sentence, expected)*/
    }

    @Ignore
    @Test
    fun listOfEmpty() {
        val grammarStr = """
            namespace test
            grammar test {
                S = L;
                L = I* ;
                I =  ;
            }
        """.trimIndent()
        val sentence = ""

        val expected = asmSimple {
            element("S") {
                propertyListOfString("l", listOf())
            }
        }
        TODO()
//        test(grammarStr, sentence, expected)
    }

}