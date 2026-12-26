/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.grammar.processor.AglGrammarIssues
import net.akehurst.language.agl.grammarTypeModel.GrammarTypeModelTest
import net.akehurst.language.agl.processor.LanguageProcessorAbstract
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSetTest.matches
import net.akehurst.language.agl.runtime.structure.ruleSet
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.builder.AsmTransformRuleSetBuilder
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.asmTransform.test.AsmTransformDomainTest
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.grammarTypemodel.builder.grammarTypeNamespace
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.parser.api.RuleSet
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_AllDefault {

    private companion object {
        /**
         * TrModel.name = qualifiedName.last
         * TrNamespace.name = qualifiedName.front
         * TrRuleSet.name = qualifiedName.last
         */
        fun asmGrammarTransform(domainName: String, namespaceName: String, typesDomain: TypesDomain, createTypes: Boolean, init: AsmTransformRuleSetBuilder.() -> Unit): AsmTransformDomain {
            val qn = QualifiedName(namespaceName)
            return asmTransform(domainName, typesDomain, createTypes) {
                namespace(qn.front.value) {
                    this.ruleSet(qn.last.value) {
                        importTypes(namespaceName)
                        this.init()
                    }
                }
            }
        }

        class TestDataForGeneratedParser(
            val grammarStr: String,
            val expectedRrs: RuleSet,
            val expectedTm: TypesDomain,
            val expectedTr: AsmTransformDomain,
            val expectedProcessorIssues: Set<LanguageIssue> = emptySet()
        ) {
            val sentenceData = mutableListOf<TestDataForSentenceParse>()

            fun define(sentence: String, sppt: String, expected: () -> Asm) {
                sentenceData.add(TestDataForSentenceParse(sentence, sppt, expected()))
            }
        }

        class TestDataForSentenceParse(
            val sentence: String,
            val expectedSppt: String,
            val expected: Asm
        )

        fun processor(grammarStr: String) = Agl.processorFromStringSimple(
            grammarDefinitionStr = GrammarString(grammarStr),
            grammarAglOptions = Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromRegistryGrammars())//contextFromGrammarRegistry(Agl.registry))
//TODO:                    option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, true)
                }
            }
        )

        fun testSentence(proc: LanguageProcessor<Asm, SentenceContext>, sd: TestDataForSentenceParse) {
            println("'${sd.sentence}'")
            val spptRes = proc.parse(sd.sentence)
            assertTrue(spptRes.issues.errors.isEmpty(), spptRes.issues.toString())
            val sppt = spptRes.sppt!!
            val expSppt = proc.spptParser.parse(sd.expectedSppt)
            assertEquals(expSppt.toStringAll, sppt.toStringAll, "Different SPPT")

            val asmRes = proc.process(sd.sentence)
            assertTrue(asmRes.allIssues.errors.isEmpty(), asmRes.allIssues.toString())
            val actual = asmRes.asm!!
            assertEquals(sd.expected.asString(), actual.asString(), "Different ASM")

        }

        fun test1(testData: TestDataForGeneratedParser, sentenceIndex: Int? = null) {
            val procRes = processor(testData.grammarStr)
            assertEquals(testData.expectedProcessorIssues, procRes.issues.all, "Different processor issues")
            val proc = procRes.processor!!

            val rrs = (proc as LanguageProcessorAbstract).targetRuleSet as RuntimeRuleSet
            assertEquals(testData.expectedRrs.toString(), rrs.toString(), "Different RRS by string")
            assertTrue(testData.expectedRrs.matches(rrs), "Different RRS by match")

            assertEquals(testData.expectedTm.asString(), proc.typesDomain.asString(), "Different TypeModel by string")
            GrammarTypeModelTest.tmAssertEquals(testData.expectedTm, proc.typesDomain)

            assertEquals(testData.expectedTr.asString(), proc.transformDomain.asString(), "Different AsmTransform by string")
            AsmTransformDomainTest.trAssertEquals(testData.expectedTr, proc.transformDomain)

            if (null == sentenceIndex) {
                for (sd in testData.sentenceData) {
                    testSentence(proc, sd)
                }
            } else {
                val sd = testData.sentenceData[sentenceIndex]
                testSentence(proc, sd)
            }
        }

        fun test(
            grammarStr: String,
            expectedRrs: RuleSet,
            expectedTm: TypesDomain,
            expectedTr: AsmTransformDomain,
            expectedProcessorIssues: Set<LanguageIssue> = emptySet(),
            sentenceIndex: Int? = null,
            sentenceData: TestDataForGeneratedParser.() -> Unit
        ) {
            val td = TestDataForGeneratedParser(
                grammarStr = grammarStr,
                expectedRrs = expectedRrs,
                expectedTm = expectedTm,
                expectedTr = expectedTr,
                expectedProcessorIssues = expectedProcessorIssues
            )
            td.sentenceData()
            test1(td, sentenceIndex)
        }
    }

    // --- Empty ---
    @Test // S =  ;
    fun _00_empty() {
        val grammarStr = """
                namespace test
                grammar Test {
                    S =  ;
                }
            """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { empty() }
        }
        /*
          namespace test.Test
          S -> datatype S
         */
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
            }
        }
        /*
          namespace test
          grammar-transform Test {
             S: S
          }
         */
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { <EMPTY> }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("test.Test.S") {
                    }
                }
            }
        }

    }

    // --- Literal ---
    @Test // S = 'a' ;
    fun _11_terminal_nonleaf_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { literal("a") }
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { 'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
        }
    }

    @Test // S = a ; leaf a = 'a' ;
    fun _12_terminal_leaf_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a") }
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                stringTypeFor("a")
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("a")
            createObject("S", "S") {
                assignment("a", "child[0]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { a:'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                    }
                }
            }
        }
    }

    // --- Pattern ---
    @Test //  S = "[a-z]" ;
    fun _13_terminal_nonLeaf_pattern() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = "[a-z]" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { pattern("[a-z]") }
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { \"[a-z]\":'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
        }
    }

    @Test // S = v ; leaf v = "[a-z]" ;
    fun _14_terminal_leaf_pattern() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = v ;
                leaf v = "[a-z]" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("v") }
            pattern("v", "[a-z]")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                stringTypeFor("v")
                dataFor("S", "S") {
                    propertyPrimitiveType("v", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("v")
            createObject("S", "S") {
                assignment("v", "child[0]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { v:'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("v", "a")
                    }
                }
            }
        }
    }

    // --- Concatenation ---
    @Test // S = A B C ;
    fun _21_concat_nonTerm_x3_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A B C ;
                A = 'a' ;
                B = 'b' ;
                C = 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("A"); ref("B"); ref("C"); }
            concatenation("A") { literal("a") }
            concatenation("B") { literal("b") }
            concatenation("C") { literal("c") }
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("a", "A", false)
                    propertyDataTypeOf("b", "B", false)
                    propertyDataTypeOf("c", "C", false)
                }
                dataFor("A", "A") {}
                dataFor("B", "B") {}
                dataFor("C", "C") {}
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("b", "child[1]")
                assignment("c", "child[2]")
            }
            createObject("A", "A")
            createObject("B", "B")
            createObject("C", "C")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abc", sppt = "S { A {'a'} B{'b'} C{'c'} }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("a", "A") {}
                        propertyElementExplicitType("b", "B") {}
                        propertyElementExplicitType("c", "C") {}
                    }
                }
            }
        }
    }

    @Test // S = A ',' B ',' C ;
    fun _22_concat_nonTerm_x3_literal_with_separator() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A ',' B ',' C ;
                A = 'a' ;
                B = 'b' ;
                C = 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("A"); literal(","); ref("B"); literal(","); ref("C"); }
            concatenation("A") { literal("a") }
            concatenation("B") { literal("b") }
            concatenation("C") { literal("c") }
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("a", "A", false)
                    propertyDataTypeOf("b", "B", false)
                    propertyDataTypeOf("c", "C", false)
                }
                dataFor("A", "A") {}
                dataFor("B", "B") {}
                dataFor("C", "C") {}
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("b", "child[2]")
                assignment("c", "child[4]")
            }
            createObject("A", "A")
            createObject("B", "B")
            createObject("C", "C")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a,b,c", sppt = "S { A { 'a' } ',' B { 'b' } ',' C { 'c' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("a", "A") {}
                        propertyElementExplicitType("b", "B") {}
                        propertyElementExplicitType("c", "C") {}
                    }
                }
            }
        }
    }

    // --- Choice ---
    @Test // S = 'a' | 'b' | 'c' ;
    fun _31_choice_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a' | 'b' | 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                literal("a")
                literal("b")
                literal("c")
            }
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                stringTypeFor("S")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            transRule("S", "String", "child[0]")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { 'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("a")
                }
            }
        }
    }

    @Test // S = A | B | C ; A = a x; B = b x; C = c x;
    fun _32_choice_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A | B | C ;
                A = a x;
                B = b x;
                C = c x;
                leaf a = 'a';
                leaf b = 'b';
                leaf c = 'c';
                leaf x = 'x';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                ref("A")
                ref("B")
                ref("C")
            }
            concatenation("A") { ref("a"); ref("x") }
            concatenation("B") { ref("b"); ref("x") }
            concatenation("C") { ref("c"); ref("x") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("x", "x")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    subtypes("A", "B", "C")
                    propertyPrimitiveType("x", "String", false) // EP22: the property all alternatives have
                }
                dataFor("A", "A") {
                    supertypes("S")
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("x", "String", false)
                }
                dataFor("B", "B") {
                    supertypes("S")
                    propertyPrimitiveType("b", "String", false)
                    propertyPrimitiveType("x", "String", false)
                }
                dataFor("C", "C") {
                    supertypes("S")
                    propertyPrimitiveType("c", "String", false)
                    propertyPrimitiveType("x", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("x")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            subtypeRule("S", "S")
            createObject("A", "A") {
                assignment("a", "child[0]")
                assignment("x", "child[1]")
            }
            createObject("B", "B") {
                assignment("b", "child[0]")
                assignment("x", "child[1]")
            }
            createObject("C", "C") {
                assignment("c", "child[0]")
                assignment("x", "child[1]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("x")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ax", sppt = "S{A{a:'a' x:'x'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("A") {
                        propertyString("a", "a")
                        propertyString("x", "x")
                    }
                }
            }
            define(sentence = "bx", sppt = "S{B{b:'b' x:'x'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("B") {
                        propertyString("b", "b")
                        propertyString("x", "x")
                    }
                }
            }
            define(sentence = "cx", sppt = "S{C{c:'c' x:'x'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("C") {
                        propertyString("c", "c")
                        propertyString("x", "x")
                    }
                }
            }
        }
    }

    @Test // S = A B | C D ;
    fun _33_choice_concat_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A B | C D ;
                A = a;
                B = b;
                C = c;
                D = d;
                leaf a = 'a';
                leaf b = 'b';
                leaf c = 'c';
                leaf d = 'd';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                concatenation { ref("A"); ref("B") }
                concatenation { ref("C"); ref("D") }
            }
            concatenation("A") { ref("a") }
            concatenation("B") { ref("b") }
            concatenation("C") { ref("c") }
            concatenation("D") { ref("d") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S","S") {
                    tupleType {
                        typeRef("a", "A", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                        typeRef("b", "B", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                    }
                    tupleType {
                        typeRef("c", "C", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                        typeRef("d", "D", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                    }
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
                dataFor("B", "B") {
                    propertyPrimitiveType("b", "String", false)
                }
                dataFor("C", "C") {
                    propertyPrimitiveType("c", "String", false)
                }
                dataFor("D", "D") {
                    propertyPrimitiveType("d", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S","S", $$"""
                when {
                  0==$alternative -> tuple { a:=child[0] b:=child[1] }
                  1==$alternative -> tuple { c:=child[0] d:=child[1] }
                  else -> $nothing
                }
            """
            ) {
                tupleType {
                    typeRef("a", "A", false)
                    typeRef("b", "B", false)
                }
                tupleType {
                    typeRef("c", "C", false)
                    typeRef("d", "D", false)
                }
            }
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            createObject("B", "B") {
                assignment("b", "child[0]")
            }
            createObject("C", "C") {
                assignment("c", "child[0]")
            }
            createObject("D", "D") {
                assignment("d", "child[0]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ab", sppt = "S{ A{a:'a'} B{b:'b'} }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    tuple {
                        propertyElementExplicitType("a", "A") {
                            propertyString("a", "a")
                        }
                        propertyElementExplicitType("b", "B") {
                            propertyString("b", "b")
                        }
                    }
                }
            }
            define(sentence = "cd", sppt = "S{ C{c:'c'} D{d:'d'} }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    tuple {
                        propertyElementExplicitType("c", "C") {
                            propertyString("c", "c")
                        }
                        propertyElementExplicitType("d", "D") {
                            propertyString("d", "d")
                        }
                    }
                }
            }
        }
    }

    @Test // S = L | M ; L = 'a' | 'b' | 'c' ; M = 'x' | 'y' ;
    fun _34_choice_of_choice_all_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = L | M ;
                L = 'a' | 'b' | 'c' ;
                M = 'x' | 'y' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                ref("L")
                ref("M")
            }
            choiceLongest("L") {
                literal("a")
                literal("b")
                literal("c")
            }
            choiceLongest("M") {
                literal("x")
                literal("y")
            }
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                stringTypeFor("S")
                stringTypeFor("L")
                stringTypeFor("M")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            child0StringRule("S")
            child0StringRule("L")
            child0StringRule("M")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S{L{'a'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("a")
                }
            }
            define(sentence = "b", sppt = "S{L{'b'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("b")
                }
            }
            define(sentence = "c", sppt = "S{L{'c'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("c")
                }
            }
            define(sentence = "x", sppt = "S{M{'x'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("x")
                }
            }
            define(sentence = "y", sppt = "S{M{'y'}}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("y")
                }
            }
        }
    }

    @Test // S = L | M ; L = a | b | c ;  M = x | y ;
    fun _35_choice_of_choice_all_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = L | M ;
                L = a | b | c ;
                M = x | y ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf x = 'x' ;
                leaf y = 'y' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                ref("L")
                ref("M")
            }
            choiceLongest("L") {
                ref("a")
                ref("b")
                ref("c")
            }
            choiceLongest("M") {
                ref("x")
                ref("y")
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("x", "x")
            literal("y", "y")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                stringTypeFor("S")
                stringTypeFor("L")
                stringTypeFor("M")
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("x")
                stringTypeFor("y")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            child0StringRule("S")
            child0StringRule("L")
            child0StringRule("M")
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("x")
            leafStringRule("y")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { L{ a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("a")
                }
            }
            define(sentence = "b", sppt = "S { L{ b:'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("b")
                }
            }
            define(sentence = "c", sppt = "S { L{ c:'c' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("c")
                }
            }
            define(sentence = "x", sppt = "S { M{ x:'x' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("x")
                }
            }
            define(sentence = "y", sppt = "S { M{ y:'y' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("y")
                }
            }
        }
    }

    @Test // S = A | B | C ; A = a x ; B = C | D ; C = c x; D = d x ;
    fun _36_choice_of_choice_all_concats() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A | B | C ;
                A = a x ;
                B = C | D ;
                C = c x ;
                D = d x ;
                leaf a = 'a' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf x = 'x' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                ref("A")
                ref("B")
                ref("C")
            }
            concatenation("A") { ref("a"); ref("x") }
            choiceLongest("B") {
                ref("C")
                ref("D")
            }
            concatenation("C") { ref("c"); ref("x") }
            concatenation("D") { ref("d"); ref("x") }
            literal("a", "a")
            literal("c", "c")
            literal("d", "d")
            literal("x", "x")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    subtypes("A", "B", "C")
                    propertyPrimitiveType("x", "String", false) // EP22: the property all alternatives have
                }
                dataFor("A", "A") {
                    supertypes("S")
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("x", "String", false)
                }
                dataFor("B", "B") {
                    supertypes("S")
                    subtypes("C", "D")
                    propertyPrimitiveType("x", "String", false) // EP22
                }
                dataFor("C", "C") {
                    supertypes("S", "B")
                    propertyPrimitiveType("c", "String", false)
                    propertyPrimitiveType("x", "String", false)
                }
                dataFor("D", "D") {
                    supertypes("B")
                    propertyPrimitiveType("d", "String", false)
                    propertyPrimitiveType("x", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("x")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            subtypeRule("S", "S")
            createObject("A", "A") {
                assignment("a", "child[0]")
                assignment("x", "child[1]")
            }
            subtypeRule("B", "B")
            createObject("C", "C") {
                assignment("c", "child[0]")
                assignment("x", "child[1]")
            }
            createObject("D", "D") {
                assignment("d", "child[0]")
                assignment("x", "child[1]")
            }
            leafStringRule("a")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("x")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ax", sppt = "S { A { a:'a' x:'x' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("A") {
                        propertyString("a", "a")
                        propertyString("x", "x")
                    }
                }
            }
            define(sentence = "cx", sppt = "S { C { c:'c' x:'x' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("C") {
                        propertyString("c", "c")
                        propertyString("x", "x")
                    }
                }
            }
            define(sentence = "dx", sppt = "S { B { D { d:'d' x:'x' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("D") {
                        propertyString("d", "d")
                        propertyString("x", "x")
                    }
                }
            }
        }
    }

    @Test // S = A | B | C ; A = a x ; B = c | D ; C = c ; D = d ;
    fun _37_choice_of_choice_mixed_literal_and_concats() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A | B | C ;
                A = a x ;
                B = c | D ;
                C = c ;
                D = d ;
                leaf a = 'a';
                leaf c = 'c';
                leaf d = 'd';
                leaf x = 'x';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") { ref("A"); ref("B"); ref("C") }
            concatenation("A") { ref("a"); ref("x") }
            choiceLongest("B") { ref("c"); ref("D") }
            concatenation("C") { ref("c") }
            concatenation("D") { ref("d") }
            literal("a", "a")
            literal("c", "c")
            literal("d", "d")
            literal("x", "x")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("B", "B"){
                    typeRef("String",false)
                    typeRef("D")
                }
                unionFor("S", "S") {
                    typeRef("A",false)
                    typeRef("B",false)
                    typeRef("C",false)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("x", "String", false)
                }
                dataFor("C", "C") {
                    propertyPrimitiveType("c", "String", false)
                }
                dataFor("D", "D") {
                    propertyPrimitiveType("d", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("x")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("A", "A") {
                assignment("a", "child[0]")
                assignment("x", "child[1]")
            }
            createObject("C", "C") {
                assignment("c", "child[0]")
            }
            createObject("D", "D") {
                assignment("d", "child[0]")
            }
            leafStringRule("a")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("x")
            unionRule(
                "B", "B", $$"""
                when {
                  0 == $alternative -> with(child[0]) $self
                  1 == $alternative -> with(child[0]) $self
                  else -> $nothing
                }"""
            ) {
                typeRef("String")
                typeRef("D")
            }
            unionRule(
                "S", "S", $$"""
                when {
                  0 == $alternative -> with(child[0]) $self
                  1 == $alternative -> with(child[0]) $self
                  2 == $alternative -> with(child[0]) $self
                  else -> $nothing
                }"""
            ) {
                typeRef("A")
                typeRef("B")
                typeRef("C")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ax", sppt = "S { A { a:'a' x:'x' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("A") {
                        propertyString("a", "a")
                        propertyString("x", "x")
                    }
                }
            }
            define("c", sppt = "S { C { c:'c' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("C") {
                        propertyString("c", "c")
                    }
                }
            }
            define("d", sppt = "S { B { D { d:'d' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("D") {
                        propertyString("d", "d")
                    }
                }
            }
        }
    }

    @Test // S = BC | d+ ;
    fun _38_choice_concat_term_list() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = BC | d+ ;
                BC = b c ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                concatenation { ref("BC") }
                concatenation { ref("§S§multi1") }
            }
            concatenation("BC") { ref("b"); ref("c") }
            multi("§S§multi1", 1, -1, "d", isPseudo = true)
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("BC", "BC") {
                    propertyPrimitiveType("b", "String", false)
                    propertyPrimitiveType("c", "String", false)
                }
                unionFor("S","S") {
                    typeRef("BC")
                    listType(false) {
                        ref("String")
                    }
                }
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S", "S",$$"""
                when {
                  0 == $alternative -> with(child[0]) $self
                  1 == $alternative -> with(child[0]) children
                  else -> $nothing
                }"""
            ) {
                typeRef("BC")
                listType(false) {
                    ref("String")
                }
            }
            createObject("BC", "BC") {
                assignment("b", "child[0]")
                assignment("c", "child[1]")
            }
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "bc", sppt = "S { BC { b:'b' c:'c' } }") {
                asmSimple(typesDomain = expectedTm)  {
                    element("BC") {
                        propertyString("b", "b")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "d", sppt = "S { §S§multi1 { d : 'd' } }") {
                asmSimple(typesDomain = expectedTm) {
                    listOfString("d")
                }
            }
            define(sentence = "dd", sppt = "S { §S§multi1 { d:'d' d:'d' } }") {
                asmSimple(typesDomain = expectedTm) {
                    listOfString("d", "d")
                }
            }
            define(sentence = "ddd", sppt = "S { §S§multi1 { d:'d' d:'d' d:'d' } }") {
                asmSimple(typesDomain = expectedTm) {
                    listOfString("d", "d", "d")
                }
            }
        }
    }

    @Test // S = BC | D* ;
    fun _39_choice_concat_nonTerm_list() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = (BC | D*) ;
                BC = b c ;
                D = d ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                concatenation { ref("BC") }
                concatenation { ref("§S§multi1") }
            }
            concatenation("BC") { ref("b"); ref("c") }
            multi("§S§multi1", 0, -1, "D", isPseudo = true)
            concatenation("D") { ref("d") }
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S","S") {
                    typeRef("BC")
                    listType(false) {
                        ref("D")
                    }
                }
                dataFor("BC", "BC") {
                    propertyPrimitiveType("b", "String", false)
                    propertyPrimitiveType("c", "String", false)
                }
                dataFor("D", "D") {
                    propertyPrimitiveType("d", "String", false)
                }
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S", "S",$$"""
                when {
                  0 == $alternative -> with(child[0]) $self
                  1 == $alternative -> with(child[0]) children
                  else -> $nothing
                }"""
            ) {
                typeRef("BC")
                listType(false) {
                    ref("D")
                }
            }
            createObject("BC", "BC") {
                assignment("b", "child[0]")
                assignment("c", "child[1]")
            }
            createObject("D", "D") {
                assignment("d", "child[0]")
            }
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "bc", sppt = "S { BC { b:'b' c:'c' } }") {
                asmSimple(typesDomain = expectedTm) {
                    element("BC") {
                        propertyString("b", "b")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "", sppt = "S { §S§multi1 { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm) {
                    listOfString()
                }
            }
            define(sentence = "d", sppt = "S { §S§multi1 { D { d : 'd' } } }") {
                asmSimple(typesDomain = expectedTm) {
                    list {
                        element("D") {
                            propertyString("d", "d")
                        }
                    }
                }
            }
            define(sentence = "dd", sppt = "S { §S§multi1 { D { d:'d' } D { d:'d' } } }") {
                asmSimple(typesDomain = expectedTm) {
                    list {
                        element("D") {
                            propertyString("d", "d")
                        }
                        element("D") {
                            propertyString("d", "d")
                        }
                    }
                }
            }
            define(sentence = "ddd", sppt = "S { §S§multi1 { D { d:'d' } D { d:'d' } D { d:'d' } } }") {
                asmSimple(typesDomain = expectedTm) {
                    list {
                        element("D") {
                            propertyString("d", "d")
                        }
                        element("D") {
                            propertyString("d", "d")
                        }
                        element("D") {
                            propertyString("d", "d")
                        }
                    }
                }
            }
        }
    }

    @Test // S = a | S1 ; S1 = S a
    fun _390_choice_recursive() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a | S1 ;
                S1 = S a ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                concatenation { ref("a") }
                concatenation { ref("S1") }
            }
            concatenation("S1") { ref("S"); ref("a") }
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S","S") {
                    typeRef("String")
                    typeRef("S1")
                }
                dataFor("S1", "S1") {
                    propertyDataTypeOf("s", "S",false)
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S","S", $$"""
                when {
                  0 == $alternative -> with(child[0]) $self
                  1 == $alternative -> with(child[0]) $self
                  else -> $nothing
                }"""
            ) {
                typeRef("String")
                typeRef("S1")
            }
            createObject("S1", "S1") {
                assignment("s", "child[0]")
                assignment("a", "child[1]")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { a:'a' }") {
                asmSimple(typesDomain = expectedTm) {
                    string("a")
                }
            }
            define(sentence = "aa", sppt = "S { S1{ S { a:'a' } a:'a' } }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S1") {
                        propertyString("s", "a")
                        propertyString("a", "a")
                    }
                }
            }
            define(sentence = "aaa", sppt = "S { S1{ S { S1{ S { a:'a' } a:'a' } } a:'a' } }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S1") {
                        propertyElementExplicitType("s", "S1") {
                            propertyString("s", "a")
                            propertyString("a", "a")
                        }
                        propertyString("a", "a")
                    }
                }
            }
            define(sentence = "aaaa", sppt = "S { S1{ S { S1{ S { S1{ S { a:'a' } a:'a' } } a:'a' } } a:'a' } }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S1") {
                        propertyElementExplicitType("s", "S1") {
                            propertyElementExplicitType("s", "S1") {
                                propertyString("s", "a")
                                propertyString("a", "a")
                            }
                            propertyString("a", "a")
                        }
                        propertyString("a", "a")
                    }
                }
            }
        }
    }

    // --- Optional ---
    @Test // S = 'a'? ;
    fun _41_optional_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a'? ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            optional("S", "'a'")
            literal("a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { <EMPTY> }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") { }
                }
            }
            define(sentence = "a", sppt = "S { 'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") { }
                }
            }
        }
    }

    @Test //S = a? ;
    fun _42_optional_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a? ;
                leaf a = 'a';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            optional("S", "a")
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", true)
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { <EMPTY> }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyNothing("a")
                    }
                }
            }
            define(sentence = "a", sppt = "S { a:'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                    }
                }
            }
        }
    }

    @Test // S = a 'b'? c ;
    fun _43_concat_optional_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a 'b'? c ;
                leaf a = 'a' ;
                leaf c = 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§opt1"); ref("c") }
            optional("§S§opt1", "'b'", isPseudo = true)
            literal("a", "a")
            literal("b")
            literal("c", "c")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("c", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("c")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("c", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("c")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ac", sppt = "S { a:'a' §S§opt1 {<EMPTY>} c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abc", sppt = "S { a:'a' §S§opt1 {'b'} c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
        }
    }

    @Test // S = a b? c ;
    fun _44_concat_optional_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a b? c ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§opt1"); ref("c") }
            optional("§S§opt1", "b", isPseudo = true)
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("b", "String", true)
                    propertyPrimitiveType("c", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("b", "with(child[1]) with(child[0]) \$self")
                assignment("c", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            /* define(sentence = "ac", sppt = "S { a:'a' §S§opt1 {<EMPTY>} c:'c' }") {
                 asmSimple(typeModel = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                     element("S") {
                         propertyString("a", "a")
                         propertyString("b", null)
                         propertyString("c", "c")
                     }
                 }
             }*/
            define(sentence = "abc", sppt = "S { a:'a' §S§opt1 {b:'b'} c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("b", "b")
                        propertyString("c", "c")
                    }
                }
            }
        }
    }

    @Test // S = A?; A = a; leaf a = 'a';
    fun _45_optional_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A? ;
                A = a ;
                leaf a = 'a';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            optional("S", "A")
            concatenation("A") { ref("a") }
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("a", "A", true)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
            }
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { <EMPTY> }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyNothing("a")
                    }
                }
            }
            define(sentence = "a", sppt = "S { A { a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("a", "A") {
                            propertyString("a", "a")
                        }
                    }
                }
            }
        }
    }

    @Test // S = b A?; A = a; leaf a = 'a';
    fun _46_concat_optional_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = b A? ;
                A = a ;
                leaf a = 'a';
                leaf b = 'b';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("b"); ref("§S§opt1") }
            optional("§S§opt1", "A", isPseudo = true)
            concatenation("A") { ref("a") }
            literal("a", "a")
            literal("b", "b")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("b", "String", false)
                    propertyDataTypeOf("a", "A", true)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("b", "child[0]")
                assignment("a", "with(child[1]) with(child[0]) \$self")
            }
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            leafStringRule("a")
            leafStringRule("b")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "b", sppt = "S { b:'b' §S§opt1 { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("b", "b")
                        propertyNothing("a")
                    }
                }
            }
            define(sentence = "ba", sppt = "S { b:'b' §S§opt1 { A { a:'a' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("b", "b")
                        propertyElementExplicitType("a", "A") {
                            propertyString("a", "a")
                        }
                    }
                }
            }
        }
    }

    @Test // S = oA; oA=A?; A = a; leaf a = 'a';
    fun _47_nonTerm_optional_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = oA ;
                oA = A? ;
                A = a ;
                leaf a = 'a';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("oA") }
            optional("oA", "A")
            concatenation("A") { ref("a") }
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("oA", "OA", false)
                }
                dataFor("oA", "OA") {
                    propertyDataTypeOf("a", "A", true)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("oA", "child[0]")
            }
            createObject("oA", "OA") {
                assignment("a", "child[0]")
            }
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { oA { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("oA", "OA") {
                            propertyNothing("a")
                        }
                    }
                }
            }
            define(sentence = "a", sppt = "S { oA { A { a:'a' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("oA", "OA") {
                            propertyElementExplicitType("a", "A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
        }
    }

    // --- ListSimple ---
    @Test //  S = 'a'* ;
    fun _501_list_literal_nonLeaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'a'* ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            multi("S", 0, -1, "'a'")
            literal("a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { <EMPTY_LIST> }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {}
                }
            }
            define(sentence = "a", sppt = "S { 'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {}
                }
            }
            define(sentence = "aa", sppt = "S { 'a' 'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {}
                }
            }
            define(sentence = "aaa", sppt = "S { 'a' 'a' 'a'}") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {}
                }
            }
        }
    }

    @Test // S = a 'b'* c ;
    fun _502_concat_list_literal_nonLeaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a 'b'* c ;
                leaf a = 'a' ;
                leaf c = 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§multi1"); ref("c") }
            multi("§S§multi1", 0, -1, "'b'", isPseudo = true)
            literal("a", "a")
            literal("b")
            literal("c", "c")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("c", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("c")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("c", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("c")
        }

        // list of 'b' is ignored for ASM because they are all non-leaf literals
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ac", sppt = "S { a:'a' §S§multi1 { <EMPTY_LIST> } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abc", sppt = "S { a:'a' §S§multi1 { 'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abbc", sppt = "S { a:'a' §S§multi1 { 'b' 'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abbbc", sppt = "S { a:'a' §S§multi1 { 'b' 'b' 'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
        }
    }

    @Test //  S = a* ;
    fun _503_list_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a* ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            multi("S", 0, -1, "a")
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListType("a", false) { ref("String") }
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "children")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { <EMPTY_LIST> }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("a", listOf())
                    }
                }
            }
            define(sentence = "a", sppt = "S { a:'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("a", listOf("a"))
                    }
                }
            }
            define(sentence = "aa", sppt = "S { a:'a' a:'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("a", listOf("a", "a"))
                    }
                }
            }
            define(sentence = "aaa", sppt = "S { a:'a' a:'a' a:'a' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("a", listOf("a", "a", "a"))
                    }
                }
            }
        }
    }

    @Test // S = a b* c ;
    fun _504_concat_list_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a b* c ;
                leaf a = 'a';
                leaf b = 'b';
                leaf c = 'c';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§multi1"); ref("c") }
            multi("§S§multi1", 0, -1, "b", isPseudo = true)
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyListType("b", false) { ref("String") }
                    propertyPrimitiveType("c", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("b", "with(child[1]) children")
                assignment("c", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ac", sppt = "S { a:'a' §S§multi1 { <EMPTY_LIST> } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("b", emptyList())
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abc", sppt = "S { a:'a' §S§multi1 { b:'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("b", listOf("b"))
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abbc", sppt = "S { a:'a' §S§multi1 { b:'b' b:'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("b", listOf("b", "b"))
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abbbc", sppt = "S { a:'a' §S§multi1 { b:'b' b:'b' b:'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("b", listOf("b", "b", "b"))
                        propertyString("c", "c")
                    }
                }
            }
        }
    }

    @Test // S = A*; A = a; leaf a = 'a';
    fun _505_list_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A* ;
                A = a ;
                leaf a = 'a';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            multi("S", 0, -1, "A")
            concatenation("A") { ref("a") }
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListTypeOf("a", "A", false)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "children")
            }
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { <EMPTY_LIST> }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("a") {}
                    }
                }
            }
            define(sentence = "a", sppt = "S { A{ a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("a") {
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "aa", sppt = "S { A{ a:'a' } A{ a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("a") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test // S = b A* c; A = a; leaf a = 'a';
    fun _506_concat_list_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = b A* c;
                A = a ;
                leaf a = 'a';
                leaf b = 'b';
                leaf c = 'c';
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("b"); ref("§S§multi1"); ref("c") }
            multi("§S§multi1", 0, -1, "A", isPseudo = true)
            concatenation("A") { ref("a") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("b", "String", false)
                    propertyListTypeOf("a", "A", false)
                    propertyPrimitiveType("c", "String", false)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("b", "child[0]")
                assignment("a", "with(child[1]) children")
                assignment("c", "child[2]")
            }
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define("bc", sppt = "S { b:'b' §S§multi1 { <EMPTY_LIST> } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("b", "b")
                        propertyListOfElement("a") {}
                        propertyString("c", "c")
                    }
                }
            }
            define("bac", sppt = "S { b:'b' §S§multi1 { A { a:'a' } } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("b", "b")
                        propertyListOfElement("a") {
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                        propertyString("c", "c")
                    }
                }
            }
            define("baac", sppt = "S { b:'b' §S§multi1 { A { a:'a' } A { a:'a' } } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("b", "b")
                        propertyListOfElement("a") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                        propertyString("c", "c")
                    }
                }
            }
        }
    }

    @Test //S = as ; as = 'a'* ;
    fun _507_nonTerm_list_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = as ;
                as = 'a'* ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("as") }
            multi("as", 0, -1, "'a'")
            literal("a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
                dataFor("as", "As") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
            }
            createObject("as", "As") {
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { as { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
            define(sentence = "a", sppt = "S { as { 'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
            define(sentence = "aa", sppt = "S { as { 'a' 'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
            define(sentence = "aaa", sppt = "S { as { 'a' 'a' 'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
        }
    }

    @Test //S = as ; as = a* ;
    fun _508_nonTerm_list_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = as ;
                as = a* ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("as") }
            multi("as", 0, -1, "a")
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListType("as", false) { ref("String") }
                }
                //listTypeFor("as", StringType)
                dataFor("as", "As") {
                    propertyListType("a", false) { ref("String") }
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("as", "child[0].a")
            }
            createObject("as", "As") {
                assignment("a", "children")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { as { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf())
                    }
                }
            }
            define(sentence = "a", sppt = "S { as { a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a"))
                    }
                }
            }
            define(sentence = "aa", sppt = "S { as { a:'a' a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a"))
                    }
                }
            }
            define(sentence = "aaa", sppt = "S { as { a:'a' a:'a' a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a", "a"))
                    }
                }
            }
        }
    }

    // TODO: the parser adds extra empty 'ao' items for this list of optionals (see agl-parser test_ListOfOptionals); David 2026-12-25: ignore until the parser picks these trees
    @Ignore
    @Test //S = as ; as = ao* ; ao= a? ;
    fun _509_nonTerm_list_literal_leaf() {
        //TODO: use test-data ListOfOptionals when testFixtures work
        val grammarStr = """
            namespace test
            grammar Test {
                S = as ;
                as = ao* ;
                ao = a? ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("as") }
            multi("as", 0, -1, "ao")
            optional("ao", "a")
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListTypeOf("as", "Ao", false)
                }
                dataFor("as", "As") {
                    propertyListTypeOf("ao", "Ao", false)
                }
                dataFor("ao", "Ao") {
                    propertyPrimitiveType("a", "String", true)
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("as", "child[0].ao")
            }
            createObject("as", "As") {
                assignment("ao", "children")
            }
            createObject("ao", "Ao") {
                assignment("a", "child[0]")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr,
            expectedProcessorIssues = setOf(
                LanguageIssue(
                    LanguageIssueKind.WARNING, LanguageProcessorPhase.SEMANTIC_ANALYSIS, InputLocation(52, 10, 4, 3, null), AglGrammarIssues.GRM_010_LIST_INFINITE_TREES.code,
                    "In rule 'as', the list of 'ao' has no maximum and its item can be empty: a sentence has infinitely many trees.", AglGrammarIssues.GRM_010_LIST_INFINITE_TREES.hint
                )
            )
        ) {
            define(sentence = "", sppt = "S { as { ao { <EMPTY> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("as") {
                            element("Ao") {
                                propertyNothing("a")
                            }
                        }
                    }
                }
            }
            define(sentence = "a", sppt = "S { as { ao { a:'a' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("as") {
                            element("Ao") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "aa", sppt = "S { as { ao { a:'a' } ao { a:'a' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("as") {
                            element("Ao") {
                                propertyString("a", "a")
                            }
                            element("Ao") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "aaa", sppt = "S { as { ao { a:'a' } ao { a:'a' } ao { a:'a' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("as") {
                            element("Ao") {
                                propertyString("a", "a")
                            }
                            element("Ao") {
                                propertyString("a", "a")
                            }
                            element("Ao") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test //S = abs; abs = ab*; ab = A | B;
    fun _510_list_of_supertype() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = abs ;
                abs = AB* ;
                AB = A | B ;
                A = a ;
                B = b ;
                leaf a = 'a' ;
                leaf b = 'b' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("abs") }
            multi("abs", 0, -1, "AB")
            choiceLongest("AB") {
                ref("A")
                ref("B")
            }
            concatenation("A") { ref("a") }
            concatenation("B") { ref("b") }
            literal("a", "a")
            literal("b", "b")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListTypeOf("abs", "AB", false)
                }
                dataFor("abs", "Abs") {
                    propertyListTypeOf("ab", "AB", false)
                }
                dataFor("A", "A") {
                    supertypes("AB")
                    propertyPrimitiveType("a", "String", false)
                }
                dataFor("B", "B") {
                    supertypes("AB")
                    propertyPrimitiveType("b", "String", false)
                }
                dataFor("AB", "AB") {
                    subtypes("A", "B")
                }
                stringTypeFor("a")
                stringTypeFor("b")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("abs", "child[0].ab")
            }
            createObject("abs", "Abs") {
                assignment("ab", "children")
            }
            subtypeRule("AB", "AB")
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            createObject("B", "B") {
                assignment("b", "child[0]")
            }
            leafStringRule("a")
            leafStringRule("b")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { abs { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {

                        }
                    }
                }
            }
            define(sentence = "a", sppt = "S { abs { AB{ A { a:'a' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "b", sppt = "S { abs { AB{ B { b:'b' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
            define(sentence = "aa", sppt = "S { abs { AB{ A { a:'a' } } AB{ A { a:'a' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "bb", sppt = "S { abs { AB{ B { b:'b' } } AB{ B { b:'b' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("B") {
                                propertyString("b", "b")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
            define(sentence = "ab", sppt = "S { abs { AB{ A { a:'a' } } AB{ B { b:'b' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
            define(sentence = "ababab", sppt = "S{ abs{ AB{ A{ a:'a' } } AB{ B{ b:'b' } } AB{ A{ a:'a' } } AB{ B{ b:'b' } } AB{ A{ a:'a' } } AB{ B{ b:'b' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test // S = E; E = V | A ; A = E{2+} ; V = NAME ;
    fun _511_supertype_of_list() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = E ;
                E = V | A ;
                A = E{2+} ;
                V = N ;
                leaf N = "[a-zA-Z]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            pattern("WS", "\\s+", true)
            concatenation("S") { ref("E") }
            choiceLongest("E") {
                ref("V")
                ref("A")
            }
            multi("A", 2, -1, "E")
            concatenation("V") { ref("N") }
            pattern("N", "[a-zA-Z]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("e", "E", false)
                }
                dataFor("E", "E") {
                    subtypes("V", "A")
                }
                dataFor("A", "A") {
                    supertypes("E")
                    propertyListTypeOf("e", "E", false)
                }
                dataFor("V", "V") {
                    supertypes("E")
                    propertyPrimitiveType("n", "String", false)
                }
                stringTypeFor("N")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("e", "child[0]")
            }
            subtypeRule("E", "E")
            createObject("A", "A") {
                assignment("e", "children")
            }
            createObject("V", "V") {
                assignment("n", "child[0]")
            }
            leafStringRule("N")
        }
        test(grammarStr = grammarStr, expectedRrs = expectedRrs, expectedTm = expectedTm, expectedTr = expectedTr) {
            define(sentence = "v", sppt = "S{ E{ V{ N:'v' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("e", "V") {
                            propertyString("n", "v")
                        }
                    }
                }
            }
            define(sentence = "v w", sppt = "S{ E{ A{ E{V{N:'v' WS:' '}} E{V{N:'w'}} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("e", "A") {
                            propertyListOfElement("e") {
                                element("V") {
                                    propertyString("n", "v")
                                }
                                element("V") {
                                    propertyString("n", "w")
                                }
                            }
                        }
                    }
                }
            }
            define(sentence = "v w x y z", sppt = "S{ E{ A{ E{V{N:'v' WS:' '}} E{V{N:'w' WS:' '}} E{V{N:'x' WS:' '}} E{V{N:'y' WS:' '}} E{V{N:'z'}} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("e", "A") {
                            propertyListOfElement("e") {
                                element("V") {
                                    propertyString("n", "v")
                                }
                                element("V") {
                                    propertyString("n", "w")
                                }
                                element("V") {
                                    propertyString("n", "x")
                                }
                                element("V") {
                                    propertyString("n", "y")
                                }
                                element("V") {
                                    propertyString("n", "z")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // --- ListSeparated ---
    @Test // S = as ; as = ['a' / ',']* ;
    fun _61_nonTerm_sepList_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = as ;
                as = ['a' / ',']* ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("as") }
            sList("as", 0, -1, "'a'", "','")
            literal("a")
            literal(",")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
                dataFor("as", "As") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S")
            createObject("as", "As")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { as { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
            define(sentence = "a", sppt = "S { as { 'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
            define(sentence = "a,a", sppt = "S { as { 'a' ',' 'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
            define(sentence = "a,a,a", sppt = "S { as { 'a' ',' 'a' ',' 'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
            define(sentence = "a,a,a,a", sppt = "S { as { 'a' ',' 'a' ',' 'a' ',' 'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
        }
    }

    @Test // S = a bs c ; bs = ['b' / ',']* ;
    fun _62_concat_nonTerm_sepList_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a bs c;
                bs = ['b' / ',']* ;
                leaf a = 'a' ;
                leaf c = 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("bs"); ref("c") }
            sList("bs", 0, -1, "'b'", "','")
            literal("a", "a")
            literal("b")
            literal(",")
            literal("c", "c")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("c", "String", false)
                }
                dataFor("bs", "Bs") {

                }
                stringTypeFor("a")
                stringTypeFor("c")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("c", "child[2]")
            }
            createObject("bs", "Bs")
            leafStringRule("a")
            leafStringRule("c")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ac", sppt = "S { a:'a' bs { <EMPTY_LIST> } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "abc", sppt = "S { a:'a' bs { 'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "ab,bc", sppt = "S { a:'a' bs { 'b' ',' 'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "ab,b,bc", sppt = "S { a:'a' bs { 'b' ',' 'b' ',' 'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
            define(sentence = "ab,b,b,bc", sppt = "S { a:'a' bs { 'b' ',' 'b' ',' 'b' ',' 'b' } c:'c' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("c", "c")
                    }
                }
            }
        }
    }

    @Test // S = as ; as = [a / ',']* ;
    fun _63_nonTerm_sepList_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = as ;
                as = [a / ',']* ;
                leaf a = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("as") }
            sList("as", 0, -1, "a", "','")
            literal(",")
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListTypeOf("as", "String", false) // of String
                }
                dataFor("as", "As") {
                    propertyListTypeOf("a", "String", false) // of String
                }
                stringTypeFor("a")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("as", "child[0].a")
            }
            createObject("as", "As") {
                assignment("a", "children.items")
            }
            leafStringRule("a")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { as { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf())
                    }
                }
            }
            define(sentence = "a", sppt = "S { as { a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a"))
                    }
                }
            }
            define(sentence = "a,a", sppt = "S { as { a:'a' ',' a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a"))
                    }
                }
            }
            define(sentence = "a,a,a", sppt = "S { as { a:'a' ',' a:'a' ',' a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a", "a"))
                    }
                }
            }
            define(sentence = "a,a,a,a", sppt = "S { as { a:'a' ',' a:'a' ',' a:'a' ',' a:'a' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a", "a", "a"))
                    }
                }
            }
        }
    }

    @Test //S = abs; abs = [ab / ',']*; ab = A | B;
    fun _64_sepList_of_supertype() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = abs ;
                abs = [AB / ',']* ;
                AB = A | B ;
                A = a ;
                B = b ;
                leaf a = 'a' ;
                leaf b = 'b' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("abs") }
            sList("abs", 0, -1, "AB", "','")
            choiceLongest("AB") {
                ref("A")
                ref("B")
            }
            concatenation("A") { ref("a") }
            concatenation("B") { ref("b") }
            literal(",")
            literal("a", "a")
            literal("b", "b")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListTypeOf("abs", "AB", false)
                }
                dataFor("abs", "Abs") {
                    propertyListTypeOf("ab", "AB", false)
                }
                dataFor("A", "A") {
                    supertypes("AB")
                    propertyPrimitiveType("a", "String", false)
                }
                dataFor("B", "B") {
                    supertypes("AB")
                    propertyPrimitiveType("b", "String", false)
                }
                dataFor("AB", "AB") {
                    subtypes("A", "B")
                }
                stringTypeFor("a")
                stringTypeFor("b")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("abs", "child[0].ab")
            }
            createObject("abs", "Abs") {
                assignment("ab", "children.items")
            }
            createObject("A", "A") {
                assignment("a", "child[0]")
            }
            createObject("B", "B") {
                assignment("b", "child[0]")
            }
            subtypeRule("AB", "AB")
            leafStringRule("a")
            leafStringRule("b")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S{ abs{ <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {

                        }
                    }
                }
            }
            define(sentence = "a", sppt = "S{ abs{ AB{ A{a:'a'} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "b", sppt = "S{ abs{ AB{ B{b:'b'} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
            define(sentence = "a,a", sppt = "S{ abs{ AB{ A{a:'a'} } ',' AB{ A{a:'a'} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "b,b", sppt = "S{ abs{ AB{ B{b:'b'} } ',' AB{ B{b:'b'} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("B") {
                                propertyString("b", "b")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
            define(sentence = "a,b", sppt = "S{ abs{ AB{ A{a:'a'} } ',' AB{ B{b:'b'} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
            define(sentence = "a,b,a,b,a,b", sppt = "S{ abs{ AB{ A{a:'a'} } ',' AB{ B{b:'b'} } ',' AB { A{a:'a'} } ',' AB{ B{b:'b'} } ',' AB { A{a:'a'} } ',' AB{ B{b:'b'} } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("abs") {
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                            element("A") {
                                propertyString("a", "a")
                            }
                            element("B") {
                                propertyString("b", "b")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test //S = A B? ; A = ['a'/'.']+ ; B = 'b' ;
    fun _65_sepList_followed_by_empty() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = A B? ;
                A = ['a'/'.']+ ;
                B = 'b' ;
            }
        """
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("A"); ref("§S§opt1") }
            optional("§S§opt1", "B", isPseudo = true)
            sList("A", 1, -1, "'a'", "'.'")
            concatenation("B") { literal("b") }
            literal("a")
            literal(".")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    // no property 'a' because it is list of non-leaf literals
                    propertyDataTypeOf("b", "B", true)
                }
                dataFor("A", "A") {
                    // no properties because rule list contains only literals
                }
                dataFor("B", "B") {
                    // no properties because rule contains only literals
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("b", "with(child[1]) with(child[0]) \$self")
            }
            createObject("A", "A") {}
            createObject("B", "B") {}
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { A { 'a' } §S§opt1 { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyNothing("b")
                    }
                }
            }
            define(sentence = "a.a", sppt = "S { A { 'a' '.' 'a' } §S§opt1 { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyNothing("b")
                    }
                }
            }
            define(sentence = "a.a.a", sppt = "S { A { 'a' '.' 'a' '.' 'a' } §S§opt1 { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyNothing("b")
                    }
                }
            }
            define(sentence = "ab", sppt = "S { A { 'a' } §S§opt1 { B{'b'} } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("b", "B") {}
                    }
                }
            }
            define(sentence = "a.ab", sppt = "S { A { 'a' '.' 'a' } §S§opt1 { B{'b'} } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("b", "B") {}
                    }
                }
            }
            define(sentence = "a.a.ab", sppt = "S { A { 'a' '.' 'a' '.' 'a' } §S§opt1 { B{'b'} } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("b", "B") {}
                    }
                }
            }
        }
    }

    @Test //S = As B? ; As = [A/'.']+ ; leaf A = 'a' ; leaf B = 'b' ;
    fun _66_sepList_followed_by_empty_leafs() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = As B? ;
                As = [A/'.']+ ;
                leaf A = 'a' ;
                leaf B = 'b' ;
            }
        """
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("As"); ref("§S§opt1") }
            optional("§S§opt1", "B", isPseudo = true)
            sList("As", 1, -1, "A", "'.'")
            literal(".")
            literal("A", "a")
            literal("B", "b")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListType("as", false) { ref("String") }
                    propertyPrimitiveType("b", "String", true)
                }
                dataFor("As", "As") {
                    propertyListType("a", false) { ref("String") }
                }
                stringTypeFor("A")
                stringTypeFor("B")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("as", "child[0].a")
                assignment("b", "with(child[1]) with(child[0]) \$self")
            }
            createObject("As", "As") {
                assignment("a", "children.items")
            }
            leafStringRule("A")
            leafStringRule("B")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { As { A:'a' } §S§opt1 { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a"))
                        propertyNothing("b")
                    }
                }
            }
            define(sentence = "a.a", sppt = "S { As { A:'a' '.' A:'a' } §S§opt1 { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a"))
                        propertyNothing("b")
                    }
                }
            }
            define(sentence = "a.a.a", sppt = "S { As { A:'a' '.' A:'a' '.' A:'a' } §S§opt1 { <EMPTY> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a", "a"))
                        propertyNothing("b")
                    }
                }
            }
            define(sentence = "ab", sppt = "S { As { A:'a' } §S§opt1 { B:'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a"))
                        propertyString("b", "b")
                    }
                }
            }
            define(sentence = "a.ab", sppt = "S { As { A:'a' '.' A:'a' } §S§opt1 { B:'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a"))
                        propertyString("b", "b")
                    }
                }
            }
            define(sentence = "a.a.ab", sppt = "S { As { A:'a' '.' A:'a' '.' A:'a' } §S§opt1 { B:'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfString("as", listOf("a", "a", "a"))
                        propertyString("b", "b")
                    }
                }
            }
        }
    }

    @Test // S = ass ; ass = [as / ',']* ; as = a* ;
    fun _67_sepList_multi_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = ass ;
                ass = [as / ',']* ;
                as = a* ;
                a = 'a' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("ass") }
            sList("ass", 0, -1, "as", "','")
            multi("as", 0, -1, "a")
            concatenation("a") { literal("a") }
            literal(",")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyListTypeOf("ass", "As", false) // of String
                }
                dataFor("ass", "Ass") {
                    propertyListTypeOf("as", "As", false)
                }
                dataFor("as", "As") {
                    propertyListTypeOf("a", "A", false)
                }
                dataFor("a", "A") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("ass", "child[0].as")
            }
            createObject("ass", "Ass") {
                assignment("as", "children.items")
            }
            createObject("as", "As") {
                assignment("a", "children")
            }
            createObject("a", "A")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { ass { as { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("ass") {
                            element("As") {
                                propertyListOfElement("a") {} // 'a*' matched nothing: an empty list
                            }
                        }
                    }
                }
            }
            define(sentence = "a", sppt = "S { ass { as { a { 'a' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("ass") {
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                }
                            }
                        }
                    }
                }
            }
            define(sentence = "aa", sppt = "S { ass { as { a { 'a' } a { 'a' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("ass") {
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                    element("A") {}
                                }
                            }
                        }
                    }
                }
            }
            define(sentence = "a,a", sppt = "S{ ass{ as{ a{ 'a' } } ',' as{ a{ 'a' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("ass") {
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                }
                            }
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                }
                            }
                        }
                    }
                }
            }
            define(sentence = "aa,aa", sppt = "S{ ass{ as{ a{ 'a' } a{ 'a' } } ',' as{ a{ 'a' } a{ 'a' } } }  }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("ass") {
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                    element("A") {}
                                }
                            }
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                    element("A") {}
                                }
                            }
                        }
                    }
                }
            }
            define(sentence = "a,a,a", sppt = "S{ ass{ as{ a{ 'a' } } ',' as{ a{ 'a' } } ',' as{ a{ 'a' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("ass") {
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                }
                            }
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                }
                            }
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                }
                            }
                        }
                    }
                }
            }
            define(sentence = "aaa,a,aa", sppt = "S{ ass{ as{ a{ 'a' } a{ 'a' } a{ 'a' } } ',' as{ a{ 'a' } } ',' as{ a{ 'a' } a{ 'a' } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyListOfElement("ass") {
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                    element("A") {}
                                    element("A") {}
                                }
                            }
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                }
                            }
                            element("As") {
                                propertyListOfElement("a") {
                                    element("A") {}
                                    element("A") {}
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // --- Group ---
    @Test // S = ('b' 'c' 'd') ;
    fun _700_group_concat_literal_nonLeaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = ('b' 'c' 'd') ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("§S§group1") }
            concatenation("§S§group1", isPseudo = true) { literal("b"); literal("c"); literal("d") }
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "bcd", sppt = "S{ §S§group1 { 'b' 'c' 'd' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                    }
                }
            }
        }
    }

    @Test // S = (b c d) ;
    fun _701_group_concat_literal_nonLeaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = (b c d);
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("§S§group1") }
            concatenation("§S§group1", isPseudo = true) { ref("b"); ref("c"); ref("d") }
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyTupleType("\$group", false) {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                    }
                }
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("\$group", "with(child[0]) tuple{ b:=child[0] c:=child[1] d:=child[2] }")
            }
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "bcd", sppt = "S{ §S§group1 { b:'b' c:'c' d:'d' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyTuple("\$group", 0) {
                            propertyString("b", "b")
                            propertyString("c", "c")
                            propertyString("d", "d")
                        }
                    }
                }
            }
        }
    }

    @Test // S = a ('b' 'c' 'd') e ;
    fun _711_concat_group_concat_literal_nonLeaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a ('b' 'c' 'd') e ;
                leaf a = 'a' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group1"); ref("e") }
            concatenation("§S§group1", isPseudo = true) { literal("b"); literal("c"); literal("d") }
            literal("a", "a")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("e", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("e", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abcde", sppt = "S{ a:'a' §S§group1 { 'b' 'c' 'd' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (b c d) e ;
    fun _712_concat_group_concat_literal_leaf() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b c d) e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group1"); ref("e") }
            concatenation("§S§group1", isPseudo = true) { ref("b"); ref("c"); ref("d") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyTupleType("\$group", false) {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                    }
                    propertyPrimitiveType("e", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$group", "with(child[1]) tuple { b:=child[0] c:=child[1] d:=child[2] }")
                assignment("e", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abcde", sppt = "S { a:'a' §S§group1 {b:'b' c:'c' d:'d'} e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                            propertyString("d", "d")
                        }
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (b c d) (b a c) e ;
    fun _713_concat_group_concat_leaf_literal_2() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b c d) (b a c) e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group1"); ref("§S§group2"); ref("e") }
            concatenation("§S§group1", isPseudo = true) { ref("b"); ref("c"); ref("d") }
            concatenation("§S§group2", isPseudo = true) { ref("b"); ref("a"); ref("c") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyTupleType("\$group", false) {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                    }
                    propertyTupleType("\$group2", false) {
                        typeRef("b", "String", false)
                        typeRef("a", "String", false)
                        typeRef("c", "String", false)
                    }
                    propertyPrimitiveType("e", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$group", "with(child[1]) tuple { b:=child[0] c:=child[1] d:=child[2] }")
                assignment("\$group2", "with(child[2]) tuple { b:=child[0] a:=child[1] c:=child[2] }")
                assignment("e", "child[3]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abcdbace", sppt = "S { a:'a' §S§group1 {b:'b' c:'c' d:'d'} §S§group2 {b:'b' a:'a' c:'c'} e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                            propertyString("d", "d")
                        }
                        propertyTuple("\$group2") {
                            propertyString("b", "b")
                            propertyString("a", "a")
                            propertyString("c", "c")
                        }
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (b) e ;
    fun _714_concat_group_1_leaf_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b) e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group1"); ref("e") }
            concatenation("§S§group1", isPseudo = true) { ref("b") }
            literal("a", "a")
            literal("b", "b")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyTupleType("\$group", false) {
                        typeRef("b", "String", false)
                    }
                    propertyPrimitiveType("e", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$group", "with(child[1]) tuple{ b:=child[0] }")
                assignment("e", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abe", sppt = "S { a:'a' §S§group1 { b:'b' }  e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", "b")
                        }
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (b (c) d) e ;
    fun _715_group_concat_group_group_leaf_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b (c) d) e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group2"); ref("e") }
            concatenation("§S§group2", isPseudo = true) { ref("b"); ref("§S§group1"); ref("d") }
            concatenation("§S§group1", isPseudo = true) { ref("c") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyTupleType("\$group", false) {
                        typeRef("b", "String", false)
                        tupleType("\$group", false) {
                            typeRef("c", "String", false)
                        }
                        typeRef("d", "String", false)
                    }
                    propertyPrimitiveType("e", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$group", """
                    with(child[1])
                      tuple {
                        b:=child[0]
                        ${'$'}group:=with(child[1]) tuple { c:=child[0] }
                        d:=child[2]
                      }
                    
                """.trimMargin()
                )
                assignment("e", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abcde", sppt = "S { a:'a' §S§group2{ b:'b' §S§group1{c:'c'} d:'d' }  e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", "b")
                            propertyTuple("\$group") {
                                propertyString("c", "c")
                            }
                            propertyString("d", "d")
                        }
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (b | c | d) e ;
    fun _721_concat_group_choice_leaf_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b | c | d) e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§choice1"); ref("e") }
            choiceLongest("§S§choice1", isPseudo = true) {
                ref("b")
                ref("c")
                ref("d")
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyPrimitiveType("\$choice", "String", false)
                    propertyPrimitiveType("e", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$choice", "with(child[1]) child[0]")
                assignment("e", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abe", sppt = "S { a:'a' §S§choice1 { b:'b' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("\$choice", "b")
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "ace", sppt = "S { a:'a' §S§choice1 { c:'c' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("\$choice", "c")
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "ade", sppt = "S { a:'a' §S§choice1 { d:'d' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("\$choice", "d")
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (b c | d) e ;
    fun _722_concat_group_choice_concat_leaf_literal() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b c | d) e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§choice1"); ref("e") }
            choiceLongest("§S§choice1", isPseudo = true) {
                concatenation { ref("b"); ref("c") }
                ref("d")
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyUnionTypeOf("\$choice", "S\$1",false)
                    propertyPrimitiveType("e", "String", false)
                }
                union("S$1") {
                    tupleType {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                    }
                    typeRef("String")
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$choice", $$"""
                    with(child[1]) when {
                       0==$alternative -> tuple { b:=child[0] c:=child[1] }
                       1==$alternative -> with(child[0]) $self
                       else -> $nothing
                    }
                """
                )
                assignment("e", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abce", sppt = "S { a:'a' §S§choice1 { b:'b' c:'c' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$choice") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                        }
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "ade", sppt = "S { a:'a' §S§choice1 { d:'d' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("\$choice", "d")
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (b c | d e) f ;
    fun _723_concat_group_choice_concat_leaf_literal_2() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b c | d e) f ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
                leaf f = 'f' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§choice1"); ref("f") }
            choiceLongest("§S§choice1", isPseudo = true) {
                concatenation { ref("b"); ref("c") }
                concatenation { ref("d"); ref("e") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
            literal("f", "f")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyUnionTypeOf("\$choice", "S$1", false)
                    propertyPrimitiveType("f", "String", false)
                }
                union("S$1") {
                    tupleType {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                    }
                    tupleType {
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
                stringTypeFor("f")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$choice", $$"""
                        with(child[1]) when {
                          0==$alternative -> tuple { b:=child[0] c:=child[1] }
                          1==$alternative -> tuple { d:=child[0] e:=child[1] }
                          else -> $nothing
                        }
                    """
                )
                assignment("f", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
            leafStringRule("f")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abcf", sppt = "S { a:'a' §S§choice1 { b:'b' c:'c' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$choice") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                        }
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "adef", sppt = "S { a:'a' §S§choice1 { d:'d' e:'e' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$choice") {
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                        propertyString("f", "f")
                    }
                }
            }
        }
    }

    @Test // S = a ( ('x' | 'y') b c | d e) f ;
    fun _724_concat_group_choice_concat_leaf_literal_3() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a ( ('x'|'y') b c | d e) f ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
                leaf f = 'f' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§choice2"); ref("f") }
            choiceLongest("§S§choice2", isPseudo = true) {
                concatenation { ref("§S§choice1"); ref("b"); ref("c") }
                concatenation { ref("d"); ref("e") }
            }
            choiceLongest("§S§choice1", isPseudo = true) {
                literal("x")
                literal("y")
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
            literal("f", "f")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyUnionTypeOf("\$choice", "S$1",false)
                    propertyPrimitiveType("f", "String", false)
                }
                union("S$1") {
                    tupleType {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                    }
                    tupleType {
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
                stringTypeFor("f")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$choice", $$"""
                    with(child[1]) when {
                      0==$alternative -> tuple { b:=child[1] c:=child[2] }
                      1==$alternative -> tuple { d:=child[0] e:=child[1] }
                      else -> $nothing
                    }
                """.trimMargin().replace("§", "$")
                )
                assignment("f", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
            leafStringRule("f")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "axbcf", sppt = "S { a:'a' §S§choice2 { §S§choice1 { 'x' } b:'b' c:'c' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$choice") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                        }
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "adef", sppt = "S { a:'a' §S§choice2 { d:'d' e:'e' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$choice") {
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                        propertyString("f", "f")
                    }
                }
            }
        }
    }

    @Test // S = a (b c | d e)? f ;
    fun _725_concat_group_choice_concat_leaf_literal_4() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b c | d e)? f ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
                leaf f = 'f' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§opt1"); ref("f") }
            optional("§S§opt1", "§S§choice1", isPseudo = true)
            choiceLongest("§S§choice1", isPseudo = true) {
                concatenation { ref("b"); ref("c") }
                concatenation { ref("d"); ref("e") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
            literal("f", "f")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyUnionTypeOf("\$choice", "S$1",true)
                    propertyPrimitiveType("f", "String", false)
                }
                union("S$1") {
                    tupleType {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                    }
                    tupleType {
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
                stringTypeFor("f")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$choice", $$"""
                    with(child[1]) with(child[0]) when {
                       0==$alternative -> tuple { b:=child[0] c:=child[1] }
                       1==$alternative -> tuple { d:=child[0] e:=child[1] }
                       else -> $nothing
                    }
                """.trimIndent().replace("§", "$")
                )
                assignment("f", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
            leafStringRule("f")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "af", sppt = "S { a:'a' §S§opt1 { <EMPTY> } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyNothing("\$choice")
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "abcf", sppt = "S { a:'a' §S§opt1 { §S§choice1 { b:'b' c:'c' } } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$choice") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                        }
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "adef", sppt = "S { a:'a' §S§opt1 { §S§choice1 { d:'d' e:'e' } } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$choice") {
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                        propertyString("f", "f")
                    }
                }
            }
        }
    }

    @Test //  S = a (b? c) e ;
    fun _726_concat_group_concat_optional() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b? c) e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group1"); ref("e") }
            concatenation("§S§group1", isPseudo = true) { ref("§S§opt1"); ref("c") }
            optional("§S§opt1", isPseudo = true, itemRef = "b")
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyTupleType("\$group", false) {
                        typeRef("b", "String", true)
                        typeRef("c", "String", false)
                    }
                    propertyPrimitiveType("e", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$group", """
                    with(child[1]) tuple {
                      b:=with(child[0]) with(child[0]) §self
                      c:=child[1]
                    }
                """.trimMargin().replace("§", "$")
                )
                assignment("e", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abce", sppt = "S { a:'a' §S§group1 { §S§opt1 { b:'b' } c:'c' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                        }
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "ace", sppt = "S { a:'a' §S§group1 { §S§opt1 { <EMPTY> } c:'c' } e:'e' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", null)
                            propertyString("c", "c")
                        }
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a ( (b | c) (d?) e ) f ;
    fun _727_concat_group_choice_group_concat_optional() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a ( (b | c) (d?) e ) f ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
                leaf f = 'f' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group2"); ref("f") }
            concatenation("§S§group2", isPseudo = true) { ref("§S§choice1"); ref("§S§group1"); ref("e") }
            choiceLongest("§S§choice1", isPseudo = true) {
                ref("b")
                ref("c")
            }
            optional("§S§group1", isPseudo = true, itemRef = "d")
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
            literal("f", "f")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyTupleType("\$group", false) {
                        typeRef("\$choice", "String", false)
                        tupleType("\$group", false) {
                            typeRef("d", "String", true)
                        }
                        typeRef("e", "String", false)
                    }
                    propertyPrimitiveType("f", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
                stringTypeFor("f")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$group", """
                    with(child[1]) tuple {
                       §choice := with(child[0]) child[0]
                       §group := with(child[1]) tuple { d := child[0] }
                       e := child[2]
                    }
                """.trimMargin().replace("§", "$")
                )
                assignment("f", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
            leafStringRule("f")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abef", sppt = "S { a:'a' §S§group2 { §S§choice1 { b:'b' } §S§group1 { <EMPTY> } e:'e' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("\$choice", "b")
                            propertyTuple("\$group") {
                                propertyNothing("d")
                            }
                            propertyString("e", "e")
                        }
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "acef", sppt = "S { a:'a' §S§group2 { §S§choice1 { c:'c' } §S§group1 { <EMPTY> } e:'e' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("\$choice", "c")
                            propertyTuple("\$group") {
                                propertyNothing("d")
                            }
                            propertyString("e", "e")
                        }
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "abdef", sppt = "S { a:'a' §S§group2 { §S§choice1 { b:'b' } §S§group1 { d:'d' } e:'e' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("\$choice", "b")
                            propertyTuple("\$group") {
                                propertyString("d", "d")
                            }
                            propertyString("e", "e")
                        }
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "acdef", sppt = "S { a:'a' §S§group2 { §S§choice1 { c:'c' } §S§group1 { d:'d' } e:'e' } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("\$choice", "c")
                            propertyTuple("\$group") {
                                propertyString("d", "d")
                            }
                            propertyString("e", "e")
                        }
                        propertyString("f", "f")
                    }
                }
            }
        }
    }

    @Test // S = a (BC | d+) e ;
    fun _728_concat_group_choice_concat_nonTerm_list() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (BC | d+) e ;
                BC = b c ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§choice1"); ref("e") }
            choiceLongest("§S§choice1", isPseudo = true) {
                ref("BC")
                ref("§S§multi1")
            }
            concatenation("BC") { ref("b"); ref("c") }
            multi("§S§multi1", 1, -1, "d", isPseudo = true)
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyUnionTypeOf("\$choice", "S$1",false)
                    propertyPrimitiveType("e", "String", false)
                }
                union("S$1") {
                    typeRef("BC")
                    listType { ref("String") }
                }
                dataFor("BC", "BC") {
                    propertyPrimitiveType("b", "String", false)
                    propertyPrimitiveType("c", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$choice", $$"""
                    with(child[1]) when {
                       0 == $alternative -> with(child[0]) $self
                       1 == $alternative -> with(child[0]) children
                       else -> $nothing
                    }
                """.trimMargin()
                )
                assignment("e", "child[2]")
            }
            createObject("BC", "BC") {
                assignment("b", "child[0]")
                assignment("c", "child[1]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abce", sppt = "S { a:'a' §S§choice1 { BC { b:'b' c:'c' } } e:'e' }") {
                asmSimple (typesDomain = expectedTm){
                    element("S") {
                        propertyString("a", "a")
                        propertyElementExplicitType("\$choice", "BC") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                        }
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "ade", sppt = "S { a:'a' §S§choice1 { §S§multi1 { d:'d' } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("\$choice", listOf("d"))
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "adde", sppt = "S { a:'a' §S§choice1 { §S§multi1 { d:'d' d:'d' } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("\$choice", listOf("d", "d"))
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "addde", sppt = "S { a:'a' §S§choice1 { §S§multi1 { d:'d' d:'d' d:'d' } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("\$choice", listOf("d", "d", "d"))
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a (BC | d+)? e ;
    fun _729_concat_group_choice_concat_nonTerm_list_2() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (BC | d+)? e ;
                BC = b c ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§opt1"); ref("e") }
            optional("§S§opt1", "§S§choice1", isPseudo = true)
            choiceLongest("§S§choice1", isPseudo = true) {
                ref("BC")
                ref("§S§multi1")
            }
            concatenation("BC") { ref("b"); ref("c") }
            multi("§S§multi1", 1, -1, "d", isPseudo = true)
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyUnionTypeOf("\$choice", "S$1",true)
                    propertyPrimitiveType("e", "String", false)
                }
                union("S$1") {
                    typeRef("BC")
                    listType { ref("String") }
                }
                dataFor("BC", "BC") {
                    propertyPrimitiveType("b", "String", false)
                    propertyPrimitiveType("c", "String", false)
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$choice", $$"""
                    with(child[1]) with(child[0]) when {
                       0 == $alternative -> with(child[0]) $self
                       1 == $alternative -> with(child[0]) children
                       else -> $nothing
                    }
                """.trimMargin()
                )
                assignment("e", "child[2]")
            }
            createObject("BC", "BC") {
                assignment("b", "child[0]")
                assignment("c", "child[1]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ae", sppt = "S { a:'a' §S§opt1 { <EMPTY> } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyNothing("\$choice")
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "abce", sppt = "S { a:'a' §S§opt1 { §S§choice1 { BC { b:'b' c:'c' } } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyElementExplicitType("\$choice", "BC") {
                            propertyString("b", "b")
                            propertyString("c", "c")
                        }
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "ade", sppt = "S { a:'a' §S§opt1 { §S§choice1 { §S§multi1 { d:'d' } } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("\$choice", listOf("d"))
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "adde", sppt = "S { a:'a' §S§opt1 { §S§choice1 { §S§multi1 { d:'d' d:'d' } } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("\$choice", listOf("d", "d"))
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "addde", sppt = "S { a:'a' §S§opt1 { §S§choice1 { §S§multi1 { d:'d' d:'d' d:'d' } } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyListOfString("\$choice", listOf("d", "d", "d"))
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = a b | c d e ;
    fun _740_choice_concat_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a b | c d e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                concatenation { ref("a"); ref("b") }
                concatenation { ref("c"); ref("d"); ref("e") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S","S") {
                    tupleType {
                        typeRef("a", "String", false)
                        typeRef("b", "String", false)
                    }
                    tupleType {
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S", "S",$$"""
                    when {
                        0 == $alternative -> tuple { a := child[0] b:= child[1] }
                        1 == $alternative -> tuple { c := child[0] d:= child[1] e := child[2] }
                        else -> $nothing
                    }
                """.trimIndent()
            ) {
                tupleType {
                    typeRef("a", "String", false)
                    typeRef("b", "String", false)
                }
                tupleType {
                    typeRef("c", "String", false)
                    typeRef("d", "String", false)
                    typeRef("e", "String", false)
                }
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ab", sppt = "S { a:'a' b:'b' }") {
                asmSimple {
                    tuple {
                        propertyString("a", "a")
                        propertyString("b", "b")
                    }
                }
            }
            define(sentence = "cde", sppt = "S { c:'c' d:'d' e:'e' }") {
                asmSimple {
                    tuple {
                        propertyString("c", "c")
                        propertyString("d", "d")
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    @Test // S = (a b) | (c d e) ;
    fun _741_choice_concat_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = (a b) | (c d e) ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                concatenation { ref("§S§group1") }
                concatenation { ref("§S§group2") }
            }
            concatenation("§S§group1", isPseudo = true) { ref("a"); ref("b") }
            concatenation("§S§group2", isPseudo = true) { ref("c"); ref("d"); ref("e") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S","S") {
                    tupleType {
                        tupleType("\$group", false) {
                            typeRef("a", "String", false)
                            typeRef("b", "String", false)
                        }
                    }
                    tupleType {
                        tupleType("\$group", false) {
                            typeRef("c", "String", false)
                            typeRef("d", "String", false)
                            typeRef("e", "String", false)
                        }
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S", "S",$$"""
                    when {
                        0 == $alternative -> tuple { $group := with(child[0]) tuple { a := child[0] b:= child[1] } }
                        1 == $alternative -> tuple { $group := with(child[0]) tuple { c := child[0] d:= child[1] e := child[2] } }
                        else -> $nothing
                    }
                """.trimIndent().replace("§", "\$")
            ) {
                tupleType {
                    tupleType("\$group", false) {
                        typeRef("a", "String", false)
                        typeRef("b", "String", false)
                    }
                }
                tupleType {
                    tupleType("\$group", false) {
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ab", sppt = "S { §S§group1 { a:'a' b:'b' } }") {
                asmSimple {
                    tuple {
                        propertyTuple("\$group") {
                            propertyString("a", "a")
                            propertyString("b", "b")
                        }
                    }
                }
            }
            define(sentence = "cde", sppt = "S { §S§group2 { c:'c' d:'d' e:'e' } }") {
                asmSimple {
                    tuple {
                        propertyTuple("\$group") {
                            propertyString("c", "c")
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                    }
                }
            }
        }
    }

    @Test // S = ((a b) | (c d e)) ;
    // should be same as S = (a b) | (c d e) ;
    fun _743_choice_concat_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = ((a b) | (c d e)) ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                concatenation { ref("§S§group1") }
                concatenation { ref("§S§group2") }
            }
            concatenation("§S§group1", isPseudo = true) { ref("a"); ref("b") }
            concatenation("§S§group2", isPseudo = true) { ref("c"); ref("d"); ref("e") }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S","S") {
                    tupleType {
                        tupleType("\$group", false) {
                            typeRef("a", "String", false)
                            typeRef("b", "String", false)
                        }
                    }
                    tupleType {
                        tupleType("\$group", false) {
                            typeRef("c", "String", false)
                            typeRef("d", "String", false)
                            typeRef("e", "String", false)
                        }
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S", "S",$$"""
                    when {
                        0 == $alternative -> tuple { $group := with(child[0]) tuple { a := child[0] b:= child[1] } }
                        1 == $alternative -> tuple { $group := with(child[0]) tuple { c := child[0] d:= child[1] e := child[2] } }
                        else -> $nothing
                    }
                """.trimIndent()
            ) {
                tupleType {
                    tupleType("\$group", false) {
                        typeRef("a", "String", false)
                        typeRef("b", "String", false)
                    }
                }
                tupleType {
                    tupleType("\$group", false) {
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ab", sppt = "S { §S§group1 { a:'a' b:'b' } }") {
                asmSimple {
                    tuple {
                        propertyTuple("\$group") {
                            propertyString("a", "a")
                            propertyString("b", "b")
                        }
                    }
                }
            }
            define(sentence = "cde", sppt = "S { §S§group2 { c:'c' d:'d' e:'e' } }") {
                asmSimple {
                    tuple {
                        propertyTuple("\$group") {
                            propertyString("c", "c")
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                    }
                }
            }
        }
    }

    @Test // S = x (a b | c d e) y ;
    fun _744_choice_concat_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = x (a b | c d e) y ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
                leaf x = 'x' ;
                leaf y = 'y' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("x"); ref("§S§choice1"); ref("y") }
            choiceLongest("§S§choice1", isPseudo = true) {
                concatenation { ref("a"); ref("b") }
                concatenation { ref("c"); ref("d"); ref("e") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
            literal("x", "x")
            literal("y", "y")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("x", "String", false)
                    propertyUnionTypeOf("\$choice", "S$1",false)
                    propertyPrimitiveType("y", "String", false)
                }
                union("S$1") {
                    tupleType {
                        typeRef("a", "String", false)
                        typeRef("b", "String", false)
                    }
                    tupleType {
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
                stringTypeFor("x")
                stringTypeFor("y")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("x", "child[0]")
                assignment("\$choice", $$"""
                    with(child[1]) when {
                      0 == $alternative -> tuple { a := child[0] b:= child[1] }
                      1 == $alternative -> tuple { c := child[0] d:= child[1] e:= child[2] }
                      else -> $nothing
                    }
                    """.trimIndent().replace("§", "\$")
                )
                assignment("y", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
            leafStringRule("x")
            leafStringRule("y")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "xaby", sppt = "S { x:'x' §S§choice1 { a:'a' b:'b' } y:'y' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("x", "x")
                        propertyTuple("\$choice") {
                            propertyString("a", "a")
                            propertyString("b", "b")
                        }
                        propertyString("y", "y")
                    }
                }
            }
            define(sentence = "xcdey", sppt = "S { x:'x' §S§choice1 { c:'c' d:'d' e:'e' } y:'y' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("x", "x")
                        propertyTuple("\$choice") {
                            propertyString("c", "c")
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                        propertyString("y", "y")
                    }
                }
            }
        }
    }

    @Test // S = CH; CH = a b | c d e ;
    fun _745_rhs_choice_concat_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = CH ;
                CH = a b | c d e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("CH") }
            choiceLongest("CH") {
                concatenation { ref("a"); ref("b") }
                concatenation { ref("c"); ref("d"); ref("e") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyUnionTypeOf("ch", "CH", false)
                }
                unionFor("CH","CH") {
                    tupleType {
                        typeRef("a", "String", false)
                        typeRef("b", "String", false)
                    }
                    tupleType {
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("ch", "child[0]")
            }
            unionRule(
                "CH", "CH",$$"""
                when {
                  0 == $alternative -> tuple {
                      a := child[0]
                      b := child[1]
                  }
                  1 == $alternative -> tuple {
                      c := child[0]
                      d := child[1]
                      e := child[2]
                  }
                  else -> $nothing
                }
            """.trimIndent()
            ) {
                tupleType {
                    typeRef("a", "String", false)
                    typeRef("b", "String", false)
                }
                tupleType {
                    typeRef("c", "String", false)
                    typeRef("d", "String", false)
                    typeRef("e", "String", false)
                }
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ab", sppt = "S { CH { a:'a' b:'b' } }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyTuple("ch") {
                            propertyString("a", "a")
                            propertyString("b", "b")
                        }
                    }
                }
            }
            define(sentence = "cde", sppt = "S { CH { c:'c' d:'d' e:'e' } }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyTuple("ch") {
                            propertyString("c", "c")
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                    }
                }
            }
        }
    }

    @Test // S = x CH y ; CH = a b | c d e
    fun _747_rhs_choice_concat_nonTerm() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = x CH y ;
                CH = a b | c d e ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
                leaf x = 'x' ;
                leaf y = 'y' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("x"); ref("CH"); ref("y") }
            choiceLongest("CH") {
                concatenation { ref("a"); ref("b") }
                concatenation { ref("c"); ref("d"); ref("e") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
            literal("x", "x")
            literal("y", "y")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("x", "String", false)
                    propertyUnionTypeOf("ch", "CH",false)
                    propertyPrimitiveType("y", "String", false)
                }
                unionFor("CH","CH") {
                    tupleType {
                        typeRef("a", "String", false)
                        typeRef("b", "String", false)
                    }
                    tupleType {
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
                stringTypeFor("x")
                stringTypeFor("y")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("x", "child[0]")
                assignment("ch", "child[1]")
                assignment("y", "child[2]")
            }
            unionRule(
                "CH", "CH",$$"""
                when {
                  0 == $alternative -> tuple {
                      a := child[0]
                      b := child[1]
                  }
                  1 == $alternative -> tuple {
                      c := child[0]
                      d := child[1]
                      e := child[2]
                  }
                  else -> $nothing
                }
            """.trimIndent()
            ) {
                tupleType {
                    typeRef("a", "String", false)
                    typeRef("b", "String", false)
                }
                tupleType {
                    typeRef("c", "String", false)
                    typeRef("d", "String", false)
                    typeRef("e", "String", false)
                }
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
            leafStringRule("x")
            leafStringRule("y")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "xaby", sppt = "S { x:'x' CH { a:'a' b:'b' } y:'y' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("x", "x")
                        propertyTuple("ch") {
                            propertyString("a", "a")
                            propertyString("b", "b")
                        }
                        propertyString("y", "y")
                    }
                }
            }
            define(sentence = "xcdey", sppt = "S { x:'x' CH { c:'c' d:'d' e:'e' } y:'y' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("x", "x")
                        propertyTuple("ch") {
                            propertyString("c", "c")
                            propertyString("d", "d")
                            propertyString("e", "e")
                        }
                        propertyString("y", "y")
                    }
                }
            }
        }
    }

    @Test // S = a | b c ;
    fun _760_where_root_is_UnnamedSuperType() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a | b c ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                ref("a")
                concatenation { ref("b"); ref("c") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S", "S") {
                    typeRef("String")
                    tupleType {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S", "S", $$"""
                    when {
                        0 == $alternative -> with(child[0]) $self
                        1 == $alternative -> tuple { b := child[0] c := child[1] }
                        else -> $nothing
                    }
                """.trimIndent()
            ) {
                typeRef("String")
                tupleType {
                    typeRef("b", "String", false)
                    typeRef("c", "String", false)
                }
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { a:'a' }") {
                asmSimple {
                    string("a")
                }
            }
            define(sentence = "bc", sppt = "S { b:'b' c:'c' }") {
                asmSimple {
                    tuple {
                        propertyString("b", "b")
                        propertyString("c", "c")
                    }
                }
            }
        }
    }

    @Test // S = a (b (c | d e)) f ;
    fun _761_group_where_tuple_property_is_UnnamedSuperType() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a (b (c | d e)) f ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
                leaf f = 'f' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§group1"); ref("f") }
            concatenation("§S§group1", isPseudo = true) { ref("b"); ref("§S§choice1") }
            choiceLongest("§S§choice1", isPseudo = true) {
                ref("c")
                concatenation { ref("d"); ref("e") }
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
            literal("f", "f")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyTupleType("\$group", false) {
                        typeRef("b", "String", false)
                        typeRef("\$choice", "S\$1", false)
                    }
                    propertyPrimitiveType("f", "String", false)
                }
                union("S$1") {
                    typeRef("String")
                    tupleType {
                        typeRef("d", "String", false)
                        typeRef("e", "String", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
                stringTypeFor("f")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("\$group", $$"""
                    with(child[1]) tuple {
                        b := child[0]
                        $choice := with(child[1]) when {
                            0 == $alternative -> with(child[0]) $self
                            1 == $alternative -> tuple { d := child[0] e := child[1] }
                            else -> $nothing
                        }
                    }
                """
                )
                assignment("f", "child[2]")
            }
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
            leafStringRule("f")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "abcf", sppt = "S { a:'a' §S§group1 { b:'b' §S§choice1 { c:'c' } } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", "b")
                            propertyString("\$choice", "c")
                        }
                        propertyString("f", "f")
                    }
                }
            }
            define(sentence = "abdef", sppt = "S { a:'a' §S§group1 { b:'b' §S§choice1 { d:'d' e:'e' } } f:'f' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("\$group") {
                            propertyString("b", "b")
                            propertyTuple("\$choice") {
                                propertyString("d", "d")
                                propertyString("e", "e")
                            }
                        }
                        propertyString("f", "f")
                    }
                }
            }
        }
    }

    @Test
    fun _762_UnnamedSuperType_of_UnnamedSuperType() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = a X? e ;
                X = R | D ;
                R = ( b c ) | (c d) ;
                D = 'x' | 'y' ;
                leaf a = 'a' ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
                leaf e = 'e' ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("a"); ref("§S§opt1"); ref("e") }
            optional("§S§opt1", "X", isPseudo = true)
            choiceLongest("X") {
                ref("R")
                ref("D")
            }
            choiceLongest("R") {
                ref("§R§group1")
                ref("§R§group2")
            }
            concatenation("§R§group1", isPseudo = true) { ref("b"); ref("c") }
            concatenation("§R§group2", isPseudo = true) { ref("c"); ref("d") }
            choiceLongest("D") {
                literal("x")
                literal("y")
            }
            literal("a", "a")
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            literal("e", "e")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("a", "String", false)
                    propertyUnionTypeOf("x",  "X",true)
                    propertyPrimitiveType("e", "String", false)
                }
                unionFor("R", "R") {
                    tupleType {
                        tupleType("\$group", false) {
                            typeRef("b", "String", false)
                            typeRef("c", "String", false)
                        }
                    }
                    tupleType {
                        tupleType("\$group", false) {
                            typeRef("c", "String", false)
                            typeRef("d", "String", false)
                        }
                    }
                }
                unionFor("X", "X") {
                    typeRef("R", false)
                    typeRef("String", false)
                }
                stringTypeFor("D")
                stringTypeFor("a")
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
                stringTypeFor("e")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("a", "child[0]")
                assignment("x", "with(child[1]) with(child[0]) \$self")
                assignment("e", "child[2]")
            }
            unionRule(
                "R", "R",$$"""
                when {
                  0 == $alternative -> tuple {
                      $group := with(child[0]) tuple {
                          b := child[0]
                          c := child[1]
                      }
                  }
                  1 == $alternative -> tuple {
                      $group := with(child[0]) tuple {
                          c := child[0]
                          d := child[1]
                      }
                  }
                  else -> $nothing
                } 
                """.trimIndent()
            ) {
                tupleType {
                    tupleType("\$group", false) {
                        typeRef("b", "String", false)
                        typeRef("c", "String", false)
                    }
                }
                tupleType {
                    tupleType("\$group", false) {
                        typeRef("c", "String", false)
                        typeRef("d", "String", false)
                    }
                }
            }
            unionRule(
                "X", "X",$$"""
                when {
                    0 == $alternative -> with(child[0]) $self
                    1 == $alternative -> with(child[0]) $self
                    else -> $nothing
                }"""
            ) {
                typeRef("R", false)
                typeRef("String", false)
            }
            transRule("D", "String", "child[0]")
            leafStringRule("a")
            leafStringRule("b")
            leafStringRule("c")
            leafStringRule("d")
            leafStringRule("e")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "ae", sppt = "S { a:'a' §S§opt1 { <EMPTY> } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyNothing("x")
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "abce", sppt = "S { a:'a' §S§opt1 { X { R { §R§group1 { b:'b' c:'c' } } } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyTuple("x") {
                            propertyTuple("\$group") {
                                propertyString("b", "b")
                                propertyString("c", "c")
                            }
                        }
                        propertyString("e", "e")
                    }
                }
            }
            define(sentence = "axe", sppt = "S { a:'a' §S§opt1 { X { D { 'x' } } } e:'e' }") {
                asmSimple(typesDomain = expectedTm) {
                    element("S") {
                        propertyString("a", "a")
                        propertyString("x", "x")
                        propertyString("e", "e")
                    }
                }
            }
        }
    }

    // Embedded
    @Test
    fun _800_e() {
        //  S = <e> | S a
        // S = d | B S
        // B = b I::S b | c I::S c
        val grammarStr = """
            namespace test
            grammar Inner {
                S = a | S1 ;
                S1 = S a ;
                leaf a = 'a' ;
            }
            grammar Outer {
                S = d | S1 ;
                S1 = B S ;
                B = b Inner::S b | c Inner::S c ;
                leaf b = 'b' ;
                leaf c = 'c' ;
                leaf d = 'd' ;
            }
        """.trimIndent()
        val Inner = ruleSet("test.Inner") {
            choiceLongest("S") {
                concatenation { ref("a") }
                concatenation { ref("S1") }
            }
            concatenation("S1") { ref("S"); ref("a") }
            literal("a", "a")
        }
        val expectedRrs = ruleSet("test.Outer") {
            choiceLongest("S") {
                concatenation { ref("d") }
                concatenation { ref("S1") }
            }
            concatenation("S1") { ref("B"); ref("S") }
            choiceLongest("B") {
                concatenation { ref("b"); ref("§Inner§S§embedded1"); ref("b"); }
                concatenation { ref("c"); ref("§Inner§S§embedded1"); ref("c") }
            }
            literal("b", "b")
            literal("c", "c")
            literal("d", "d")
            embedded("§Inner§S§embedded1", Inner, "S", isPseudo = true)
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Inner") {
                unionFor("S","S") {
                    typeRef("String")
                    typeRef("S1")
                }
                dataFor("S1", "S1") {
                    propertyUnionTypeOf("s", "S",false)
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
            grammarTypeNamespace("test.Outer") {
                imports("test.Inner")
                unionFor("S","S") {
                    typeRef("String")
                    typeRef("S1")
                }
                dataFor("S1", "S1") {
                    propertyUnionTypeOf("b", "B",false)
                    propertyUnionTypeOf("s", "S",false)
                }
                unionFor("B","B") {
                    tupleType {
                        typeRef("b", "String", false)
                        typeRef("s", "test.Inner.S", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                        typeRef("b2", "String", false)
                    }
                    tupleType {
                        typeRef("c", "String", false)
                        typeRef("s", "test.Inner.S", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                        typeRef("c2", "String", false)
                    }
                }
                stringTypeFor("b")
                stringTypeFor("c")
                stringTypeFor("d")
            }
        }
        val expectedTr = asmTransform(
            "Outer",
            typesDomain("FromGrammarParsedGrammarUnit", true) {
                namespace("test.Outer") {} //default adds 'std' namespace
                namespace("test.Inner") {} //default adds 'std' namespace
            },
            true
        ) {
            namespace("test") {
                this.ruleSet("Inner") {
                    importTypes("test.Inner")
                    unionRule(
                        "S", "S",$$"""
                                   when {
                                      0 == $alternative -> with(child[0]) $self
                                      1 == $alternative -> with(child[0]) $self
                                      else -> $nothing
                                   }
                                """.trimIndent()
                    ) {
                        typeRef("String")
                        typeRef("S1")
                    }
                    createObject("S1", "S1") {
                        assignment("s", "child[0]")
                        assignment("a", "child[1]")
                    }
                    leafStringRule("a")
                }
                this.ruleSet("Outer") {
                    importTypes("test.Outer")
                    unionRule(
                        "S", "S",$$"""
                                   when {
                                      0 == $alternative -> with(child[0]) $self
                                      1 == $alternative -> with(child[0]) $self
                                      else -> $nothing
                                   }
                                """.trimIndent()
                    ) {
                        typeRef("String")
                        typeRef("S1")
                    }
                    createObject("S1", "S1") {
                        assignment("b", "child[0]")
                        assignment("s", "child[1]")
                    }
                    unionRule(
                        "B", "B",$$"""
                                   when {
                                      0 == $alternative -> tuple {
                                          b := child[0]
                                          s := with(child[1]) $self
                                          b2 := child[2]
                                      }
                                      1 == $alternative -> tuple {
                                          c := child[0]
                                          s := with(child[1]) $self
                                          c2 := child[2]
                                      }
                                      else -> $nothing
                                   }
                                """
                    ) {
                        tupleType {
                            typeRef("b", "String", false)
                            typeRef("s", "?", false)
                            typeRef("b2", "String", false)
                        }
                        tupleType {
                            typeRef("c", "String", false)
                            typeRef("s", "?", false)
                            typeRef("c2", "String", false)
                        }
                    }
                    leafStringRule("b")
                    leafStringRule("c")
                    leafStringRule("d")
                }
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "d", sppt = "S { d:'d' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Outer")) {
                    string("d")
                }
            }
            define(sentence = "babd", sppt = "S { S1 { B{ b:'b' §Inner§S§embedded1:Inner::S { a : 'a' }  b:'b' } S { d:'d' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Outer")) {
                    element("test.Outer.S1") {
                        propertyTuple("b") {
                            propertyString("b", "b")
                            propertyString("s", "a")
                            propertyString("b2", "b")
                        }
                        propertyString("s", "d")
                    }
                }
            }
            define(sentence = "cacd", sppt = "S { S1 { B{ c:'c' §Inner§S§embedded1:Inner::S { a : 'a' }  c:'c' } S { d:'d' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Outer")) {
                    element("test.Outer.S1") {
                        propertyTuple("b") {
                            propertyString("c", "c")
                            propertyString("s", "a")
                            propertyString("c2", "c")
                        }
                        propertyString("s", "d")
                    }
                }
            }
        }
    }

    @Test
    fun _800_e_2() {
        val grammarStr = """
            namespace test
            grammar I {
                S = A | SA ;
                SA = S A ;
                A = a ;
                leaf a = 'a' ;
            }
            grammar O {
               S = B | SBC ;
               SBC = S BC ;
               BC = B | C ;
               B = 'b' I::S 'b' ;
               C = 'c' I::S 'c' ;
            }
        """.trimIndent()
        val Inner = ruleSet("test.I") {
            choiceLongest("S") {
                ref("A")
                ref("SA")
            }
            concatenation("SA") { ref("S"); ref("A") }
            concatenation("A") { ref("a") }
            literal("a", "a")
        }
        val expectedRrs = ruleSet("test.O") {
            choiceLongest("S") {
                ref("B")
                ref("SBC")
            }
            concatenation("SBC") { ref("S"); ref("BC") }
            choiceLongest("BC") {
                ref("B")
                ref("C")
            }
            concatenation("B") { literal("b"); ref("§I§S§embedded1"); literal("b") }
            concatenation("C") { literal("c"); ref("§I§S§embedded1"); literal("c") }
            embedded("§I§S§embedded1", Inner, "S", isPseudo = true)
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.I") {
                dataFor("S", "S") {
                    subtypes("A", "SA")
                }
                dataFor("SA", "SA") {
                    supertypes("S")
                    propertyDataTypeOf("s", "S", false)
                    propertyDataTypeOf("a", "A", false)
                }
                dataFor("A", "A") {
                    supertypes("S")
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
            grammarTypeNamespace("test.O", imports = listOf("std", "test.I"), resolveImports = true) {
                dataFor("S", "S") {
                    subtypes("B", "BC")
                }
                dataFor("SBC", "SBC") {
                    supertypes("S")
                    propertyDataTypeOf("s", "S", false)
                    propertyDataTypeOf("bc", "BC", false)
                }
                dataFor("BC", "BC") {
                    subtypes("B", "C")
                    propertyDataTypeOf("s", "test.I.S", false) // common to all alternatives (EP22)
                }
                dataFor("B", "B") {
                    supertypes("S", "BC")
                    propertyDataTypeOf("s", "test.I.S", false)
                }
                dataFor("C", "C") {
                    supertypes("BC")
                    propertyDataTypeOf("s", "test.I.S", false)
                }
            }
        }
        val expectedTr = asmTransform(
            "O",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                namespace("test.O") {}
                namespace("test.I") {}
            },
            true
        ) {
            namespace("test") {
                this.ruleSet("I") {
                    importTypes("test.I")
                    subtypeRule("S", "S")
                    createObject("SA", "SA") {
                        assignment("s", "child[0]")
                        assignment("a", "child[1]")
                    }
                    createObject("A", "A") {
                        assignment("a", "child[0]")
                    }
                    leafStringRule("a")
                }
                this.ruleSet("O") {
                    importTypes("test.O")
                    subtypeRule("S", "S")
                    createObject("SBC", "SBC") {
                        assignment("s", "child[0]")
                        assignment("bc", "child[1]")
                    }
                    subtypeRule("BC", "BC")
                    createObject("B", "B") {
                        assignment("s", "with(child[1]) \$self")
                    }
                    createObject("C", "C") {
                        assignment("s", "with(child[1]) \$self")
                    }
                }
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "bab", sppt = "S { B { 'b' §I§S§embedded1:I::S { A { a:'a' } } 'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.O")) {
                    element("B") {
                        propertyElementExplicitType("s", "test.I.A") {
                            propertyString("a", "a")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _800_e_3() {
        // S = 'a' | S 'a' ;
        // S = B | S B;
        // B = 'b' Inner::S 'b' | 'c' Inner::S 'c' ;
        val grammarStr = """
            namespace test
            grammar I {
                S = 'a' | S 'a' ;
            }
            grammar O {
               S = B | S B;
               B = 'b' I::S 'b' | 'c' I::S 'c' ;
            }
        """.trimIndent()
        val Inner = ruleSet("test.I") {
            choiceLongest("S") {
                literal("a")
                concatenation { ref("S"); literal("a") }
            }
        }
        val expectedRrs = ruleSet("test.O") {
            choiceLongest("S") {
                ref("B")
                concatenation { ref("S"); ref("B") }
            }
            // both alternatives embed I::S, they share one rule
            choiceLongest("B") {
                concatenation { literal("b"); ref("§I§S§embedded1"); literal("b") }
                concatenation { literal("c"); ref("§I§S§embedded1"); literal("c") }
            }
            embedded("§I§S§embedded1", Inner, "S", isPseudo = true)
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.I") {
                unionFor("S", "S") {
                    typeRef("String")
                    tupleType {
                        typeRef("s", "S", false)
                    }
                }
            }
            grammarTypeNamespace("test.O", imports = listOf("std", "test.I"), resolveImports = true) {
                // both alternatives of B give the same tuple type, so B's type is that tuple (TF2), no type named B
                unionFor("S", "S") {
                    tupleType {
                        typeRef("s", "test.I.S", false)
                    }
                    tupleType {
                        typeRef("s", "test.O.S", false)
                        tupleType("b", false) {
                            typeRef("s", "test.I.S", false)
                        }
                    }
                }
            }
        }
        val expectedTr = asmTransform(
            "O",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                namespace("test.O") {}
                namespace("test.I") {}
            },
            true
        ) {
            namespace("test") {
                this.ruleSet("I") {
                    importTypes("test.I")
                    unionRule(
                        "S", "S", $$"""
                        when {
                          0 == $alternative -> with(child[0]) $self
                          1 == $alternative -> tuple { s := child[0] }
                          else -> $nothing
                        }
                    """
                    ) {
                        typeRef("String")
                        tupleType {
                            typeRef("s", "S", false)
                        }
                    }
                }
                this.ruleSet("O") {
                    importTypes("test.O")
                    // one when option per alternative, each alternative can take s from a different child (TF2)
                    tupleRule(
                        "B", $$"""
                        when {
                          0 == $alternative -> tuple { s := with(child[1]) $self }
                          1 == $alternative -> tuple { s := with(child[1]) $self }
                          else -> $nothing
                        }
                    """
                    ) {
                        typeRef("s", "test.I.S", false)
                    }
                    unionRule(
                        "S", "S", $$"""
                        when {
                          0 == $alternative -> with(child[0]) $self
                          1 == $alternative -> tuple { s := child[0] b := child[1] }
                          else -> $nothing
                        }
                    """
                    ) {
                        tupleType {
                            typeRef("s", "test.I.S", false)
                        }
                        tupleType {
                            typeRef("s", "S", false)
                            tupleType("b", false) {
                                typeRef("s", "test.I.S", false)
                            }
                        }
                    }
                }
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "bab", sppt = "S { B { 'b' §I§S§embedded1:I::S { 'a' } 'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.O")) {
                    tuple {
                        propertyString("s", "a")
                    }
                }
            }
            define(sentence = "babcac", sppt = "S { S { B { 'b' §I§S§embedded1:I::S { 'a' } 'b' } } B { 'c' §I§S§embedded1:I::S { 'a' } 'c' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.O")) {
                    tuple {
                        propertyTuple("s") {
                            propertyString("s", "a")
                        }
                        propertyTuple("b") {
                            propertyString("s", "a")
                        }
                    }
                }
            }
            define(sentence = "baaab", sppt = "S { B { 'b' §I§S§embedded1:I::S { S { S { 'a' } 'a' } 'a' } 'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.O")) {
                    tuple {
                        propertyTuple("s") {
                            propertyTuple("s") {
                                propertyString("s", "a")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _800_e_4() {
        val grammarStr = """
            namespace test
            grammar I {
                S = A | SA ;
                SA = S A ;
                A = a ;
                leaf a = 'a' ;
            }
            grammar O {
               S = B | S BC ;
               BC = B | C ;
               B = 'b' I::S 'b' ;
               C = 'c' I::S 'c' ;
            }
        """.trimIndent()
        val Inner = ruleSet("test.I") {
            choiceLongest("S") {
                ref("A")
                ref("SA")
            }
            concatenation("SA") { ref("S"); ref("A") }
            concatenation("A") { ref("a") }
            literal("a", "a")
        }
        val expectedRrs = ruleSet("test.O") {
            choiceLongest("S") {
                ref("B")
                concatenation { ref("S"); ref("BC") }
            }
            choiceLongest("BC") {
                ref("B")
                ref("C")
            }
            // B and C both embed I::S, they share one rule
            concatenation("B") { literal("b"); ref("§I§S§embedded1"); literal("b") }
            concatenation("C") { literal("c"); ref("§I§S§embedded1"); literal("c") }
            embedded("§I§S§embedded1", Inner, "S", isPseudo = true)
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.I") {
                dataFor("S", "S") {
                    subtypes("A", "SA")
                }
                dataFor("SA", "SA") {
                    supertypes("S")
                    propertyDataTypeOf("s", "S", false)
                    propertyDataTypeOf("a", "A", false)
                }
                dataFor("A", "A") {
                    supertypes("S")
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
            grammarTypeNamespace("test.O", imports = listOf("std", "test.I"), resolveImports = true) {
                unionFor("S", "S") {
                    typeRef("B")
                    tupleType {
                        typeRef("s", "test.O.S", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                        typeRef("bc", "test.O.BC", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                    }
                }
                dataFor("BC", "BC") {
                    subtypes("B", "C")
                    propertyDataTypeOf("s", "test.I.S", false) // common to all alternatives (EP22)
                }
                dataFor("B", "B") {
                    supertypes("BC")
                    propertyDataTypeOf("s", "test.I.S", false)
                }
                dataFor("C", "C") {
                    supertypes("BC")
                    propertyDataTypeOf("s", "test.I.S", false)
                }
            }
        }
        val expectedTr = asmTransform(
            "O",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                namespace("test.O") {}
                namespace("test.I") {}
            },
            true
        ) {
            namespace("test") {
                this.ruleSet("I") {
                    importTypes("test.I")
                    createObject("A", "A") {
                        assignment("a", "child[0]")
                    }
                    subtypeRule("S", "S")
                    createObject("SA", "SA") {
                        assignment("s", "child[0]")
                        assignment("a", "child[1]")
                    }
                    leafStringRule("a")
                }
                this.ruleSet("O") {
                    importTypes("test.O")
                    createObject("B", "B") {
                        assignment("s", "with(child[1]) \$self")
                    }
                    subtypeRule("BC", "BC")
                    createObject("C", "C") {
                        assignment("s", "with(child[1]) \$self")
                    }
                    unionRule(
                        "S", "S", $$"""
                        when {
                          0 == $alternative -> with(child[0]) $self
                          1 == $alternative -> tuple { s := child[0] bc := child[1] }
                          else -> $nothing
                        }
                    """
                    ) {
                        typeRef("B")
                        tupleType {
                            typeRef("s", "S", false)
                            typeRef("bc", "BC", false)
                        }
                    }
                }
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "bab", sppt = "S { B { 'b' §I§S§embedded1:I::S { A { a:'a' } } 'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.O")) {
                    element("test.O.B") {
                        propertyElementExplicitType("s", "test.I.A") {
                            propertyString("a", "a")
                        }
                    }
                }
            }
            define(sentence = "babcac", sppt = "S { S { B { 'b' §I§S§embedded1:I::S { A { a:'a' } } 'b' } } BC { C { 'c' §I§S§embedded1:I::S { A { a:'a' } } 'c' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.O")) {
                    tuple {
                        propertyElementExplicitType("s", "test.O.B") {
                            propertyElementExplicitType("s", "test.I.A") {
                                propertyString("a", "a")
                            }
                        }
                        propertyElementExplicitType("bc", "test.O.C") {
                            propertyElementExplicitType("s", "test.I.A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
            define(sentence = "baaab", sppt = "S { B { 'b' §I§S§embedded1:I::S { SA { S { SA { S { A { a:'a' } } A { a:'a' } } } A { a:'a' } } } 'b' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.O")) {
                    element("test.O.B") {
                        propertyElementExplicitType("s", "test.I.SA") {
                            propertyElementExplicitType("s", "test.I.SA") {
                                propertyElementExplicitType("s", "test.I.A") {
                                    propertyString("a", "a")
                                }
                                propertyElementExplicitType("a", "test.I.A") {
                                    propertyString("a", "a")
                                }
                            }
                            propertyElementExplicitType("a", "test.I.A") {
                                propertyString("a", "a")
                            }
                        }
                    }
                }
            }
        }
    }

    // --- Misc ---
    @Test
    fun _900_nesting() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = type ;
                type = NAME typeArgs? ;
                typeArgs = '<' typeArgList '>' ;
                typeArgList = [type / ',']+ ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]*" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            pattern("WS", "\\s+", isSkip = true)
            concatenation("S") { ref("type") }
            concatenation("type") { ref("NAME"); ref("§type§opt1") }
            optional("§type§opt1", "typeArgs", isPseudo = true)
            concatenation("typeArgs") { literal("<"); ref("typeArgList"); literal(">") }
            sList("typeArgList", 1, -1, "type", "','")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]*")
            literal(",")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                // S = type ;
                dataFor("S", "S") {
                    propertyDataTypeOf("type", "Type", false)
                }
                // type = NAME typeArgs? ;
                dataFor("type", "Type") {
                    propertyPrimitiveType("name", "String", false)
                    propertyDataTypeOf("typeArgs", "TypeArgs", true)
                }
                // typeArgs = '<' typeArgList '>' ;
                dataFor("typeArgs", "TypeArgs") {
                    propertyListTypeOf("typeArgList", "Type", false)
                }
                // typeArgList = [type / ',']+ ;
                dataFor("typeArgList", "TypeArgList") {
                    propertyListTypeOf("type", "Type", false)
                }
                // leaf NAME = "[a-zA-Z][a-zA-Z0-9]*" ;
                stringTypeFor("NAME")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("type", "child[0]")
            }
            createObject("type", "Type") {
                assignment("name", "child[0]")
                assignment("typeArgs", "with(child[1]) with(child[0]) \$self")
            }
            createObject("typeArgList", "TypeArgList") {
                assignment("type", "children.items")
            }
            createObject("typeArgs", "TypeArgs") {
                assignment("typeArgList", "child[1].type")
            }
            leafStringRule("NAME")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "A", sppt = "S { type { NAME:'A' §type§opt1  { <EMPTY> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("type", "Type") {
                            propertyString("name", "A")
                            propertyNothing("typeArgs")
                        }
                    }
                }
            }
            define(
                sentence = "A<B>",
                sppt = """
                    S { type {
                      NAME : 'A'
                      §type§opt1 { typeArgs {
                        '<'
                        typeArgList { type {
                          NAME : 'B'
                          §type§opt1 { <EMPTY> }
                        } }
                        '>'
                      } }
                   } } 
                """
            ) {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("type", "Type") {
                            propertyString("name", "A")
                            propertyElementExplicitType("typeArgs","TypeArgs") {
                                propertyListOfElement("typeArgList") {
                                    element("Type") {
                                        propertyString("name", "B")
                                        propertyNothing("typeArgs")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _901_patternChoice() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID ':' type ;
                type = 'int' | 'bool' | "[A-Z][a-z]*" ;
                leaf ID = "[a-z]" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("ID"); literal(":"); ref("type") }
            choiceLongest("type") {
                literal("int")
                literal("bool")
                pattern("[A-Z][a-z]*")
            }
            pattern("ID", "[a-z]")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyPrimitiveType("type", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("type", "child[2]")
            }
            child0StringRule("type")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a : int", sppt = "S { ID:'a' WS{\"\\s+\":' '} ':' WS{\"\\s+\":' '} type { 'int' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyString("type", "int")
                    }
                }
            }
            define(sentence = "b : bool", sppt = "S { ID:'b' WS{\"\\s+\":' '} ':' WS{\"\\s+\":' '} type { 'bool' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "b")
                        propertyString("type", "bool")
                    }
                }
            }
            define(sentence = "c : Thing", sppt = "S { ID:'c' WS{\"\\s+\":' '} ':' WS{\"\\s+\":' '} type { \"[A-Z][a-z]*\":'Thing' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "c")
                        propertyString("type", "Thing")
                    }
                }
            }
        }
    }

    @Test
    fun _902_concatenation() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID NUMBER NAME ;
                leaf ID = "[a-z]" ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("ID"); ref("NUMBER"); ref("NAME") }
            pattern("ID", "[a-z]")
            pattern("NUMBER", "[0-9]+")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyPrimitiveType("number", "String", false)
                    propertyPrimitiveType("name", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            leafStringRule("NAME")
            leafStringRule("NUMBER")
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("number", "child[1]")
                assignment("name", "child[2]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a 1 Bob", sppt = "S { ID:'a' WS{\"\\s+\":' '} NUMBER:'1' WS{\"\\s+\":' '} NAME:'Bob' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyString("number", "1")
                        propertyString("name", "Bob")
                    }
                }
            }
        }
    }

    @Test
    fun _903_choice() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID item ;
                item = A | B | C ;
                A = NUMBER ;
                B = NAME ;
                C = NAME NUMBER ;
                leaf ID = "[a-z]" ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("ID"); ref("item") }
            choiceLongest("item") {
                ref("A")
                ref("B")
                ref("C")
            }
            concatenation("A") { ref("NUMBER") }
            concatenation("B") { ref("NAME") }
            concatenation("C") { ref("NAME"); ref("NUMBER") }
            pattern("ID", "[a-z]")
            pattern("NUMBER", "[0-9]+")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyDataTypeOf("item", "Item", false)
                }
                // no property is common to A, B and C, so Item has none
                dataFor("item", "Item") {
                    subtypes("A", "B", "C")
                }
                dataFor("A", "A") {
                    supertypes("Item")
                    propertyPrimitiveType("number", "String", false)
                }
                dataFor("B", "B") {
                    supertypes("Item")
                    propertyPrimitiveType("name", "String", false)
                }
                dataFor("C", "C") {
                    supertypes("Item")
                    propertyPrimitiveType("name", "String", false)
                    propertyPrimitiveType("number", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("A", "A") {
                assignment("number", "child[0]")
            }
            createObject("B", "B") {
                assignment("name", "child[0]")
            }
            createObject("C", "C") {
                assignment("name", "child[0]")
                assignment("number", "child[1]")
            }
            leafStringRule("ID")
            leafStringRule("NAME")
            leafStringRule("NUMBER")
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("item", "child[1]")
            }
            subtypeRule("item", "Item")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a 1", sppt = "S { ID:'a' WS{\"\\s+\":' '} item { A { NUMBER:'1' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyElementExplicitType("item", "A") {
                            propertyString("number", "1")
                        }
                    }
                }
            }
            define(sentence = "a Bob", sppt = "S { ID:'a' WS{\"\\s+\":' '} item { B { NAME:'Bob' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyElementExplicitType("item", "B") {
                            propertyString("name", "Bob")
                        }
                    }
                }
            }
            // C is the longest match
            define(sentence = "a Bob 1", sppt = "S { ID:'a' WS{\"\\s+\":' '} item { C { NAME:'Bob' WS{\"\\s+\":' '} NUMBER:'1' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyElementExplicitType("item", "C") {
                            propertyString("name", "Bob")
                            propertyString("number", "1")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _904_optional_full() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID NUMBER? NAME ;
                leaf ID = "[a-z]" ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("ID"); ref("§S§opt1"); ref("NAME") }
            optional("§S§opt1", "NUMBER", isPseudo = true)
            pattern("ID", "[a-z]")
            pattern("NUMBER", "[0-9]+")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyPrimitiveType("number", "String", true)
                    propertyPrimitiveType("name", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            leafStringRule("NAME")
            leafStringRule("NUMBER")
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("number", "with(child[1]) with(child[0]) \$self")
                assignment("name", "child[2]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a 1 Bob", sppt = "S { ID:'a' WS{\"\\s+\":' '} §S§opt1 { NUMBER:'1' WS{\"\\s+\":' '} } NAME:'Bob' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyString("number", "1")
                        propertyString("name", "Bob")
                    }
                }
            }
        }
    }

    @Test
    fun _905_optional_empty() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID NUMBER? NAME ;
                leaf ID = "[a-z]" ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("ID"); ref("§S§opt1"); ref("NAME") }
            optional("§S§opt1", "NUMBER", isPseudo = true)
            pattern("ID", "[a-z]")
            pattern("NUMBER", "[0-9]+")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyPrimitiveType("number", "String", true)
                    propertyPrimitiveType("name", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            leafStringRule("NAME")
            leafStringRule("NUMBER")
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("number", "with(child[1]) with(child[0]) \$self")
                assignment("name", "child[2]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a Bob", sppt = "S { ID:'a' WS{\"\\s+\":' '} §S§opt1 { <EMPTY> } NAME:'Bob' }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyNothing("number")
                        propertyString("name", "Bob")
                    }
                }
            }
        }
    }

    @Test
    fun _906_list_empty() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID NAME* ;
                leaf ID = "[a-z]" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("ID"); ref("§S§multi1") }
            multi("§S§multi1", 0, -1, "NAME", isPseudo = true)
            pattern("ID", "[a-z]")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyListType("name", false) { ref("String") }
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            leafStringRule("NAME")
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("name", "with(child[1]) children")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { ID:'a' §S§multi1 { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyListOfString("name", emptyList())
                    }
                }
            }
        }
    }

    @Test
    fun _907_list() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID NAME* ;
                leaf ID = "[a-z]" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("ID"); ref("§S§multi1") }
            multi("§S§multi1", 0, -1, "NAME", isPseudo = true)
            pattern("ID", "[a-z]")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyListType("name", false) { ref("String") }
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            leafStringRule("NAME")
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("name", "with(child[1]) children")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a Bob", sppt = "S { ID:'a' WS{\"\\s+\":' '} §S§multi1 { NAME:'Bob' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyListOfString("name", listOf("Bob"))
                    }
                }
            }
            define(sentence = "a Bob Sue", sppt = "S { ID:'a' WS{\"\\s+\":' '} §S§multi1 { NAME:'Bob' WS{\"\\s+\":' '} NAME:'Sue' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyListOfString("name", listOf("Bob", "Sue"))
                    }
                }
            }
        }
    }

    @Test
    fun _908_list_of_group() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = ID (NAME | NUMBER)* ;
                leaf ID = "[a-z]" ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            pattern("WS", "\\s+", isSkip = true)
            concatenation("S") { ref("ID"); ref("§S§multi1") }
            multi("§S§multi1", 0, -1, "§S§choice1", isPseudo = true)
            choiceLongest("§S§choice1", isPseudo = true) {
                ref("NAME")
                ref("NUMBER")
            }
            pattern("ID", "[a-z]")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
            pattern("NUMBER", "[0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyListType("\$choiceList", false) { ref("String") }
                }
                stringTypeFor("ID")
                stringTypeFor("NAME")
                stringTypeFor("NUMBER")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            createObject("S", "S") {
                assignment("id", "child[0]")
                assignment("\$choiceList", "with(child[1]) children.map({ it -> with(it) child[0] })")
            }
            leafStringRule("ID")
            leafStringRule("NAME")
            leafStringRule("NUMBER")
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { ID:'a' §S§multi1 { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyListOfString("\$choiceList", emptyList())
                    }
                }
            }
            define(sentence = "a bb 12", sppt = "S { ID:'a' WS:' ' §S§multi1 { §S§choice1 { NAME:'bb' WS:' ' } §S§choice1 { NUMBER:'12' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyListOfString("\$choiceList", listOf("bb", "12"))
                    }
                }
            }
            define(
                sentence = "a bb 12 cc 45 dd 98",
                sppt = """
                  S {
                     ID:'a' WS:' '
                     §S§multi1 {
                        §S§choice1 { NAME:'bb' WS:' ' }
                        §S§choice1 { NUMBER:'12' WS:' ' }
                        §S§choice1 { NAME:'cc' WS:' ' }
                        §S§choice1 { NUMBER:'45' WS:' ' }
                        §S§choice1 { NAME:'dd' WS:' ' }
                        §S§choice1 { NUMBER:'98' }
                     }
                  }
                """.trimIndent()
            ) {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyString("id", "a")
                        propertyListOfString("\$choiceList", listOf("bb", "12", "cc", "45", "dd", "98"))
                    }
                }
            }
        }
    }

    @Test
    fun _909_sepList() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                addressBook = ID contacts;
                contacts = [person / ',']* ;
                person = NAME NAME NUMBER ;
                leaf ID = "[a-zA-Z0-9]+" ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("addressBook") { ref("ID"); ref("contacts") }
            sList("contacts", 0, -1, "person", "','")
            concatenation("person") { ref("NAME"); ref("NAME"); ref("NUMBER") }
            pattern("ID", "[a-zA-Z0-9]+")
            pattern("NUMBER", "[0-9]+")
            pattern("NAME", "[a-zA-Z][a-zA-Z0-9]+")
            literal(",")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("addressBook", "AddressBook") {
                    propertyPrimitiveType("id", "String", false)
                    propertyListTypeOf("contacts", "Person", false)
                }
                dataFor("contacts", "Contacts") {
                    propertyListTypeOf("person", "Person", false)
                }
                dataFor("person", "Person") {
                    propertyPrimitiveType("name", "String", false)
                    propertyPrimitiveType("name2", "String", false)
                    propertyPrimitiveType("number", "String", false)
                }
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            leafStringRule("NAME")
            leafStringRule("NUMBER")
            createObject("addressBook", "AddressBook") {
                assignment("id", "child[0]")
                assignment("contacts", "child[1].person")
            }
            createObject("contacts", "Contacts") {
                assignment("person", "children.items")
            }
            createObject("person", "Person") {
                assignment("name", "child[0]")
                assignment("name2", "child[1]")
                assignment("number", "child[2]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "book", sppt = "addressBook { ID:'book' contacts { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("AddressBook") {
                        propertyString("id", "book")
                        propertyListOfElement("contacts") {}
                    }
                }
            }
            define(sentence = "book Bob Smith 123", sppt = "addressBook { ID:'book' WS{\"\\s+\":' '} contacts { person { NAME:'Bob' WS{\"\\s+\":' '} NAME:'Smith' WS{\"\\s+\":' '} NUMBER:'123' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("AddressBook") {
                        propertyString("id", "book")
                        propertyListOfElement("contacts") {
                            element("Person") {
                                propertyString("name", "Bob")
                                propertyString("name2", "Smith")
                                propertyString("number", "123")
                            }
                        }
                    }
                }
            }
            define(
                sentence = "book Bob Smith 123, Sue Jones 456",
                sppt = "addressBook { ID:'book' WS{\"\\s+\":' '} contacts { person { NAME:'Bob' WS{\"\\s+\":' '} NAME:'Smith' WS{\"\\s+\":' '} NUMBER:'123' } ',' WS{\"\\s+\":' '} person { NAME:'Sue' WS{\"\\s+\":' '} NAME:'Jones' WS{\"\\s+\":' '} NUMBER:'456' } } }"
            ) {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("AddressBook") {
                        propertyString("id", "book")
                        propertyListOfElement("contacts") {
                            element("Person") {
                                propertyString("name", "Bob")
                                propertyString("name2", "Smith")
                                propertyString("number", "123")
                            }
                            element("Person") {
                                propertyString("name", "Sue")
                                propertyString("name2", "Jones")
                                propertyString("number", "456")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _910_sepList2() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WHITESPACE = "\s+" ;
                attr_stmt = attr_type attr_lists ;
                attr_type = 'graph' | 'node' | 'edge' ;
                attr_lists = attr_list+ ;
                attr_list = '[' attr_list_content ']' ;
                attr_list_content = [ attr / sep ]* ;
                sep = a_list_sep? ; // optional separator: the use of the leaf is optional, the leaf itself is not (TF3)
                attr = ID '=' ID ;
                leaf a_list_sep = ';' | ',' ;
                leaf ID = "[a-zA-Z_][a-zA-Z_0-9]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            pattern("WHITESPACE", "\\s+", isSkip = true)
            concatenation("attr_stmt") { ref("attr_type"); ref("attr_lists") }
            choiceLongest("attr_type") {
                literal("graph")
                literal("node")
                literal("edge")
            }
            multi("attr_lists", 1, -1, "attr_list")
            concatenation("attr_list") { literal("["); ref("attr_list_content"); literal("]") }
            sList("attr_list_content", 0, -1, "attr", "sep")
            optional("sep", "a_list_sep")
            concatenation("attr") { ref("ID"); literal("="); ref("ID") }
            pattern("a_list_sep", "(\\Q;\\E)|(\\Q,\\E)")
            pattern("ID", "[a-zA-Z_][a-zA-Z_0-9]+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("attr_stmt", "Attr_stmt") {
                    propertyPrimitiveType("attr_type", "String", false)
                    propertyListTypeOf("attr_lists", "Attr_list", false)
                }
                dataFor("attr_lists", "Attr_lists") {
                    propertyListTypeOf("attr_list", "Attr_list", false)
                }
                dataFor("attr_list", "Attr_list") {
                    propertyListSeparatedType("attr_list_content", false) { union("Attr", "Sep"); ref("Attr"); ref("Sep") }
                }
                // the separator is a rule (not a literal), so the separators are kept
                dataFor("attr_list_content", "Attr_list_content") {
                    propertyListSeparatedType("attr", false) { union("Attr", "Sep"); ref("Attr"); ref("Sep") }
                }
                dataFor("sep", "Sep") {
                    propertyPrimitiveType("a_list_sep", "String", true)
                }
                dataFor("attr", "Attr") {
                    propertyPrimitiveType("id", "String", false)
                    propertyPrimitiveType("id2", "String", false)
                }
                stringTypeFor("a_list_sep")
                stringTypeFor("ID")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("ID")
            leafStringRule("a_list_sep")
            createObject("attr", "Attr") {
                assignment("id", "child[0]")
                assignment("id2", "child[2]")
            }
            createObject("attr_list", "Attr_list") {
                assignment("attr_list_content", "child[1].attr")
            }
            createObject("attr_list_content", "Attr_list_content") {
                assignment("attr", "children")
            }
            createObject("attr_lists", "Attr_lists") {
                assignment("attr_list", "children")
            }
            createObject("attr_stmt", "Attr_stmt") {
                assignment("attr_type", "child[0]")
                assignment("attr_lists", "child[1].attr_list")
            }
            child0StringRule("attr_type")
            createObject("sep", "Sep") {
                assignment("a_list_sep", "child[0]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "graph []", sppt = "attr_stmt { attr_type { 'graph' WHITESPACE:' ' } attr_lists { attr_list { '[' attr_list_content { <EMPTY_LIST> } ']' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("Attr_stmt") {
                        propertyString("attr_type", "graph")
                        propertyListOfElement("attr_lists") {
                            element("Attr_list") {
                                propertyListSeparatedOfElement("attr_list_content") {}
                            }
                        }
                    }
                }
            }
            define(sentence = "node [a1=b1]", sppt = "attr_stmt { attr_type { 'node' WHITESPACE:' ' } attr_lists { attr_list { '[' attr_list_content { attr { ID:'a1' '=' ID:'b1' } } ']' } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("Attr_stmt") {
                        propertyString("attr_type", "node")
                        propertyListOfElement("attr_lists") {
                            element("Attr_list") {
                                propertyListSeparatedOfElement("attr_list_content") {
                                    element("Attr") {
                                        propertyString("id", "a1")
                                        propertyString("id2", "b1")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            define(
                sentence = "edge [a1=b1, c1=d1; e1=f1][x1=y1]",
                sppt = "attr_stmt { attr_type { 'edge' WHITESPACE:' ' } attr_lists { attr_list { '[' attr_list_content { attr { ID:'a1' '=' ID:'b1' } sep { a_list_sep:',' WHITESPACE:' ' } attr { ID:'c1' '=' ID:'d1' } sep { a_list_sep:';' WHITESPACE:' ' } attr { ID:'e1' '=' ID:'f1' } } ']' } attr_list { '[' attr_list_content { attr { ID:'x1' '=' ID:'y1' } } ']' } } }"
            ) {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("Attr_stmt") {
                        propertyString("attr_type", "edge")
                        propertyListOfElement("attr_lists") {
                            element("Attr_list") {
                                propertyListSeparatedOfElement("attr_list_content") {
                                    element("Attr") {
                                        propertyString("id", "a1")
                                        propertyString("id2", "b1")
                                    }
                                    element("Sep") { propertyString("a_list_sep", ",") }
                                    element("Attr") {
                                        propertyString("id", "c1")
                                        propertyString("id2", "d1")
                                    }
                                    element("Sep") { propertyString("a_list_sep", ";") }
                                    element("Attr") {
                                        propertyString("id", "e1")
                                        propertyString("id2", "f1")
                                    }
                                }
                            }
                            element("Attr_list") {
                                propertyListSeparatedOfElement("attr_list_content") {
                                    element("Attr") {
                                        propertyString("id", "x1")
                                        propertyString("id2", "y1")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            define(
                sentence = "node [a1=b1 c1=d1]",
                sppt = "attr_stmt { attr_type { 'node' WHITESPACE:' ' } attr_lists { attr_list { '[' attr_list_content { attr { ID:'a1' '=' ID:'b1' WHITESPACE:' ' } sep { <EMPTY> } attr { ID:'c1' '=' ID:'d1' } } ']' } } }"
            ) {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("Attr_stmt") {
                        propertyString("attr_type", "node")
                        propertyListOfElement("attr_lists") {
                            element("Attr_list") {
                                propertyListSeparatedOfElement("attr_list_content") {
                                    element("Attr") {
                                        propertyString("id", "a1")
                                        propertyString("id2", "b1")
                                    }
                                    element("Sep") { propertyNothing("a_list_sep") }
                                    element("Attr") {
                                        propertyString("id", "c1")
                                        propertyString("id2", "d1")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            define(
                sentence = "edge [a1=b1 c1=d1, e1=f1]",
                sppt = "attr_stmt { attr_type { 'edge' WHITESPACE:' ' } attr_lists { attr_list { '[' attr_list_content { attr { ID:'a1' '=' ID:'b1' WHITESPACE:' ' } sep { <EMPTY> } attr { ID:'c1' '=' ID:'d1' } sep { a_list_sep:',' WHITESPACE:' ' } attr { ID:'e1' '=' ID:'f1' } } ']' } } }"
            ) {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("Attr_stmt") {
                        propertyString("attr_type", "edge")
                        propertyListOfElement("attr_lists") {
                            element("Attr_list") {
                                propertyListSeparatedOfElement("attr_list_content") {
                                    element("Attr") {
                                        propertyString("id", "a1")
                                        propertyString("id2", "b1")
                                    }
                                    element("Sep") { propertyNothing("a_list_sep") }
                                    element("Attr") {
                                        propertyString("id", "c1")
                                        propertyString("id2", "d1")
                                    }
                                    element("Sep") { propertyString("a_list_sep", ",") }
                                    element("Attr") {
                                        propertyString("id", "e1")
                                        propertyString("id2", "f1")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _911_expressions_infix() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = exprList ;
                exprList = expr (';' expr)* ;
                expr = root | mul | add ;
                root = var | literal ;
                mul = expr '*' expr ;
                add = expr '+' expr ;
                var = NAME ;
                literal = NUMBER ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("exprList") }
            concatenation("exprList") { ref("expr"); ref("§exprList§multi1") }
            multi("§exprList§multi1", 0, -1, "§exprList§group1", isPseudo = true)
            concatenation("§exprList§group1", isPseudo = true) { literal(";"); ref("expr") }
            choiceLongest("expr") {
                ref("root")
                ref("mul")
                ref("add")
            }
            choiceLongest("root") {
                ref("var")
                ref("literal")
            }
            concatenation("mul") { ref("expr"); literal("*"); ref("expr") }
            concatenation("add") { ref("expr"); literal("+"); ref("expr") }
            concatenation("var") { ref("NAME") }
            concatenation("literal") { ref("NUMBER") }
            pattern("NUMBER", "[0-9]+")
            pattern("NAME", "[a-zA-Z]+")
            literal("*")
            literal("+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("exprList", "ExprList", false)
                }
                dataFor("exprList", "ExprList") {
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyListOfTupleType("\$list", false) {
                        typeRef("expr", "Expr", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                    }
                }
                // no property is common to root, mul and add
                dataFor("expr", "Expr") {
                    subtypes("Root", "Mul", "Add")
                }
                dataFor("root", "Root") {
                    supertypes("Expr")
                    subtypes("Var", "Literal")
                }
                dataFor("mul", "Mul") {
                    supertypes("Expr")
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyDataTypeOf("expr2", "Expr", false)
                }
                dataFor("add", "Add") {
                    supertypes("Expr")
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyDataTypeOf("expr2", "Expr", false)
                }
                dataFor("var", "Var") {
                    supertypes("Root")
                    propertyPrimitiveType("name", "String", false)
                }
                dataFor("literal", "Literal") {
                    supertypes("Root")
                    propertyPrimitiveType("number", "String", false)
                }
                stringTypeFor("NUMBER")
                stringTypeFor("NAME")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("NAME")
            leafStringRule("NUMBER")
            createObject("S", "S") {
                assignment("exprList", "child[0]")
            }
            createObject("add", "Add") {
                assignment("expr", "child[0]")
                assignment("expr2", "child[2]")
            }
            subtypeRule("expr", "Expr")
            createObject("exprList", "ExprList") {
                assignment("expr", "child[0]")
                assignment("\$list", "with(child[1]) children.map({ it -> with(it) tuple { expr := child[1] } })")
            }
            createObject("literal", "Literal") {
                assignment("number", "child[0]")
            }
            createObject("mul", "Mul") {
                assignment("expr", "child[0]")
                assignment("expr2", "child[2]")
            }
            subtypeRule("root", "Root")
            createObject("var", "Var") {
                assignment("name", "child[0]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { exprList { expr { root { var { NAME:'a' } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Var") { propertyString("name", "a") }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "1", sppt = "S { exprList { expr { root { literal { NUMBER:'1' } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Literal") { propertyString("number", "1") }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "a+b*c", sppt = "S { exprList { expr { add { expr { root { var { NAME:'a' } } } '+' expr { mul { expr { root { var { NAME:'b' } } } '*' expr { root { var { NAME:'c' } } } } } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Add") {
                                propertyElementExplicitType("expr", "Var") { propertyString("name", "a") }
                                propertyElementExplicitType("expr2", "Mul") {
                                    propertyElementExplicitType("expr", "Var") { propertyString("name", "b") }
                                    propertyElementExplicitType("expr2", "Var") { propertyString("name", "c") }
                                }
                            }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "a*b+c", sppt = "S { exprList { expr { add { expr { mul { expr { root { var { NAME:'a' } } } '*' expr { root { var { NAME:'b' } } } } } '+' expr { root { var { NAME:'c' } } } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Add") {
                                propertyElementExplicitType("expr", "Mul") {
                                    propertyElementExplicitType("expr", "Var") { propertyString("name", "a") }
                                    propertyElementExplicitType("expr2", "Var") { propertyString("name", "b") }
                                }
                                propertyElementExplicitType("expr2", "Var") { propertyString("name", "c") }
                            }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "a ; b+1", sppt = "S { exprList { expr { root { var { NAME:'a' WS{\"\\s+\":' '} } } } §exprList§multi1 { §exprList§group1 { ';' WS{\"\\s+\":' '} expr { add { expr { root { var { NAME:'b' } } } '+' expr { root { literal { NUMBER:'1' } } } } } } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Var") { propertyString("name", "a") }
                            propertyListOfElement("\$list") {
                                tuple {
                                    propertyElementExplicitType("expr", "Add") {
                                        propertyElementExplicitType("expr", "Var") { propertyString("name", "b") }
                                        propertyElementExplicitType("expr2", "Literal") { propertyString("number", "1") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _912_expressions_sepList() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = exprList ;
                exprList = expr (';' expr)* ;
                expr = root | mul | add ;
                root = var | literal ;
                mul = [expr / '*']2+ ;
                add = [expr / '+']2+ ;
                var = NAME ;
                literal = NUMBER ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z]+" ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("WS", isSkip = true) { pattern("\\s+") }
            concatenation("S") { ref("exprList") }
            concatenation("exprList") { ref("expr"); ref("§exprList§multi1") }
            multi("§exprList§multi1", 0, -1, "§exprList§group1", isPseudo = true)
            concatenation("§exprList§group1", isPseudo = true) { literal(";"); ref("expr") }
            choiceLongest("expr") {
                ref("root")
                ref("mul")
                ref("add")
            }
            choiceLongest("root") {
                ref("var")
                ref("literal")
            }
            sList("mul", 2, -1, "expr", "'*'")
            sList("add", 2, -1, "expr", "'+'")
            concatenation("var") { ref("NAME") }
            concatenation("literal") { ref("NUMBER") }
            pattern("NUMBER", "[0-9]+")
            pattern("NAME", "[a-zA-Z]+")
            literal("*")
            literal("+")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("exprList", "ExprList", false)
                }
                dataFor("exprList", "ExprList") {
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyListOfTupleType("\$list", false) {
                        typeRef("expr", "Expr", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                    }
                }
                // no property is common to root, mul and add
                dataFor("expr", "Expr") {
                    subtypes("Root", "Mul", "Add")
                }
                dataFor("root", "Root") {
                    supertypes("Expr")
                    subtypes("Var", "Literal")
                }
                dataFor("mul", "Mul") {
                    supertypes("Expr")
                    propertyListTypeOf("expr", "Expr", false)
                }
                dataFor("add", "Add") {
                    supertypes("Expr")
                    propertyListTypeOf("expr", "Expr", false)
                }
                dataFor("var", "Var") {
                    supertypes("Root")
                    propertyPrimitiveType("name", "String", false)
                }
                dataFor("literal", "Literal") {
                    supertypes("Root")
                    propertyPrimitiveType("number", "String", false)
                }
                stringTypeFor("NUMBER")
                stringTypeFor("NAME")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            leafStringRule("NAME")
            leafStringRule("NUMBER")
            createObject("S", "S") {
                assignment("exprList", "child[0]")
            }
            createObject("add", "Add") {
                assignment("expr", "children.items")
            }
            subtypeRule("expr", "Expr")
            createObject("exprList", "ExprList") {
                assignment("expr", "child[0]")
                assignment("\$list", "with(child[1]) children.map({ it -> with(it) tuple { expr := child[1] } })")
            }
            createObject("literal", "Literal") {
                assignment("number", "child[0]")
            }
            createObject("mul", "Mul") {
                assignment("expr", "children.items")
            }
            subtypeRule("root", "Root")
            createObject("var", "Var") {
                assignment("name", "child[0]")
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { exprList { expr { root { var { NAME:'a' } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Var") { propertyString("name", "a") }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "1", sppt = "S { exprList { expr { root { literal { NUMBER:'1' } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Literal") { propertyString("number", "1") }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "a+b*c", sppt = "S { exprList { expr { add { expr { root { var { NAME:'a' } } } '+' expr { mul { expr { root { var { NAME:'b' } } } '*' expr { root { var { NAME:'c' } } } } } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Add") {
                                propertyListOfElement("expr") {
                                    element("Var") { propertyString("name", "a") }
                                    element("Mul") {
                                        propertyListOfElement("expr") {
                                            element("Var") { propertyString("name", "b") }
                                            element("Var") { propertyString("name", "c") }
                                        }
                                    }
                                }
                            }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "a*b+c", sppt = "S { exprList { expr { add { expr { mul { expr { root { var { NAME:'a' } } } '*' expr { root { var { NAME:'b' } } } } } '+' expr { root { var { NAME:'c' } } } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Add") {
                                propertyListOfElement("expr") {
                                    element("Mul") {
                                        propertyListOfElement("expr") {
                                            element("Var") { propertyString("name", "a") }
                                            element("Var") { propertyString("name", "b") }
                                        }
                                    }
                                    element("Var") { propertyString("name", "c") }
                                }
                            }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "a*b*c", sppt = "S { exprList { expr { mul { expr { root { var { NAME:'a' } } } '*' expr { root { var { NAME:'b' } } } '*' expr { root { var { NAME:'c' } } } } } §exprList§multi1 { <EMPTY_LIST> } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Mul") {
                                propertyListOfElement("expr") {
                                    element("Var") { propertyString("name", "a") }
                                    element("Var") { propertyString("name", "b") }
                                    element("Var") { propertyString("name", "c") }
                                }
                            }
                            propertyListOfElement("\$list") {}
                        }
                    }
                }
            }
            define(sentence = "a ; b+1", sppt = "S { exprList { expr { root { var { NAME:'a' WS{\"\\s+\":' '} } } } §exprList§multi1 { §exprList§group1 { ';' WS{\"\\s+\":' '} expr { add { expr { root { var { NAME:'b' } } } '+' expr { root { literal { NUMBER:'1' } } } } } } } } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("exprList", "ExprList") {
                            propertyElementExplicitType("expr", "Var") { propertyString("name", "a") }
                            propertyListOfElement("\$list") {
                                tuple {
                                    propertyElementExplicitType("expr", "Add") {
                                        propertyListOfElement("expr") {
                                            element("Var") { propertyString("name", "b") }
                                            element("Literal") { propertyString("number", "1") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun _914_choice_same_tuple_from_different_children() {
        // both alternatives give tuple { x }, so B's type is that tuple (TF2),
        // but x is child[1] in the first alternative and child[2] in the second
        val grammarStr = """
            namespace test
            grammar Test {
                B = 'b' x 'b' | 'c' 'd' x 'c' ;
                leaf x = "[x-z]" ;
            }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(grammarStr)).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
        assertEquals(null, proc.typesDomain.findFirstDefinitionOrNull(SimpleName("B")), "no type named B, B's type is a tuple")
        for ((sentence, expected) in listOf("bxb" to "x", "cdzc" to "z")) {
            val result = proc.process(sentence)
            assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
            val expectedAsm = asmSimple {
                tuple {
                    propertyString("x", expected)
                }
            }
            assertEquals(expectedAsm.asString(), result.asm!!.asString(), sentence)
        }
    }

    @Test
    fun _915_sepList_group_item_and_separator() {
        // the group items and the group separators of a separated list are each transformed by their own transform (TF5)
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = '[' [ (ID '=' ID) / (sep?) ]* ']' ;
                leaf sep = ';' | ',' ;
                leaf ID = "[a-z][a-z0-9]*" ;
            }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(grammarStr)).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
        val expectedTypes = """
            namespace test.Test
              import std
              data S {
                var str ${'$'}list: ListSeparated<TupleType<id:String, id2:String> | TupleType<sep:String?>, TupleType<id:String, id2:String>, TupleType<sep:String?>>
              }
        """.trimIndent()
        assertEquals(expectedTypes, proc.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!.asString())
        val expected = listOf(
            "[]" to "test.Test.S() { ${'$'}list := ListSeparated() }",
            "[a=b]" to "test.Test.S() { ${'$'}list := ListSeparated(tuple {\n  id := 'a'\n  id2 := 'b'\n}) }",
            "[a=b, c=d e=f]" to """
                test.Test.S() { ${'$'}list := ListSeparated(
                  tuple {
                    id := 'a'
                    id2 := 'b'
                  },
                  tuple { sep := ',' },
                  tuple {
                    id := 'c'
                    id2 := 'd'
                  },
                  tuple { sep := ${'$'}nothing },
                  tuple {
                    id := 'e'
                    id2 := 'f'
                  }
                ) }
            """.trimIndent()
        )
        for ((sentence, expectedAsm) in expected) {
            val result = proc.process(sentence)
            assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
            assertEquals(expectedAsm, result.asm!!.asString(), sentence)
        }
    }

    @Test
    fun _916_sepList_group_item_literal_separator() {
        // the group items of a separated list are transformed by their own transform (TF5), literal separators give no value
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = '[' [ (ID '=' ID) / ',' ]* ']' ;
                leaf ID = "[a-z][a-z0-9]*" ;
            }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(grammarStr)).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
        val expectedTypes = """
            namespace test.Test
              import std
              data S {
                var str ${'$'}list: List<TupleType<id:String, id2:String>>
              }
        """.trimIndent()
        assertEquals(expectedTypes, proc.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!.asString())
        val result = proc.process("[a=b, c=d]")
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val expectedAsm = """
            test.Test.S() { ${'$'}list := List(
              tuple {
                id := 'a'
                id2 := 'b'
              },
              tuple {
                id := 'c'
                id2 := 'd'
              }
            ) }
        """.trimIndent()
        assertEquals(expectedAsm, result.asm!!.asString())
    }

    @Test
    fun _913_recursion() {
        val grammarStr = """
                namespace test
                grammar Test {
                    S = as | bs | cs ;
                    as = a* ;
                    bs = [b/',']+ ;
                    cs = 'c' | cs 'c' ;
                    leaf a = 'a' 'a' ;
                    leaf b = 'b' 'b' ;
                }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            choiceLongest("S") {
                ref("as")
                ref("bs")
                ref("cs")
            }
            multi("as", 0, -1, "a")
            sList("bs", 1, -1, "b", "','")
            choiceLongest("cs") {
                concatenation { literal("c") }
                concatenation { ref("cs"); literal("c") }
            }
            pattern("a", "(\\Qa\\E)(\\Qa\\E)") //TODO: better conversion should be done
            pattern("b", "(\\Qb\\E)(\\Qb\\E)")
            literal(",")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                unionFor("S", "S") {
                    typeRef("As")
                    typeRef("Bs")
                    typeRef("Cs")
                }
                dataFor("as", "As") {
                    propertyListType("a", false) { ref("String") }
                }
                dataFor("bs", "Bs") {
                    propertyListType("b", false) { ref("String") }
                }
                // cs = 'c' | cs 'c' : the literal is not kept, the nesting depth gives the number of 'c'
                unionFor("cs", "Cs") {
                    typeRef("String")
                    tupleType {
                        typeRef("cs", "Cs", false)
                    }
                }
                stringTypeFor("a")
                stringTypeFor("b")
            }
        }
        val expectedTr = asmGrammarTransform(
            "Test",
            "test.Test",
            typesDomain = typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            unionRule(
                "S", "S", $$"""
                when {
                  0 == $alternative -> with(child[0]) $self
                  1 == $alternative -> with(child[0]) $self
                  2 == $alternative -> with(child[0]) $self
                  else -> $nothing
                }
            """
            ) {
                typeRef("As")
                typeRef("Bs")
                typeRef("Cs")
            }
            leafStringRule("a")
            createObject("as", "As") {
                assignment("a", "children")
            }
            leafStringRule("b")
            createObject("bs", "Bs") {
                assignment("b", "children.items")
            }
            unionRule(
                "cs", "Cs", $$"""
                when {
                  0 == $alternative -> with(child[0]) $self
                  1 == $alternative -> tuple { cs := child[0] }
                  else -> $nothing
                }
            """
            ) {
                typeRef("String")
                tupleType {
                    typeRef("cs", "Cs", false)
                }
            }
        }
        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "", sppt = "S { as { <EMPTY_LIST> } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("As") {
                        propertyListOfString("a", emptyList())
                    }
                }
            }
            define(sentence = "aaaa", sppt = "S { as { a:'aa' a:'aa' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("As") {
                        propertyListOfString("a", listOf("aa", "aa"))
                    }
                }
            }
            define(sentence = "bb", sppt = "S { bs { b:'bb' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("Bs") {
                        propertyListOfString("b", listOf("bb"))
                    }
                }
            }
            define(sentence = "bb,bb", sppt = "S { bs { b:'bb' ',' b:'bb' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("Bs") {
                        propertyListOfString("b", listOf("bb", "bb"))
                    }
                }
            }
            define(sentence = "c", sppt = "S { cs { 'c' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    string("c")
                }
            }
            define(sentence = "ccc", sppt = "S { cs { cs { cs { 'c' } 'c' } 'c' } }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    tuple {
                        propertyTuple("cs") {
                            propertyString("cs", "c")
                        }
                    }
                }
            }
        }
    }

    @Test // Base { a = 'a' } Test : Base { S = A }
    fun _930_extends_leaf_in_base() {
        val grammarStr = """
            namespace test
            grammar Base {
                leaf a = 'a' ;
            }
            grammar Test : Base {
                S = A ;
                A = a ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("A") }
            concatenation("A") { ref("a") }
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Base") {
                stringTypeFor("a")
            }
            grammarTypeNamespace("test.Test", imports = listOf(StdLibDefault.qualifiedName.value, "test.Base")) {
                dataFor("S", "S") {
                    propertyDataTypeOf("a", "A", false)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
            }
        }
        val expectedTr = asmTransform(
            "Test",
            typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Base") {}
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            namespace("test") {
                this.ruleSet("Base") {
                    importTypes("test.Base")
                    leafStringRule("a")
                }
                this.ruleSet("Test") {
                    extends("Base")
                    importTypes("test.Base","test.Test")
                    createObject("S","S") {
                        assignment("a", "child[0]")
                    }
                    createObject("A","A") {
                        assignment("a", "child[0]")
                    }
                }
            }
        }

        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { A { a:'a'} }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("a", "A") {
                            propertyString("a","a")
                        }
                    }
                }
            }
        }
    }

    @Test // Base { A = a; a = 'a' } Test : Base { S = A }
    fun _931_extends_nonTerm_in_base() {
        val grammarStr = """
            namespace test
            grammar Base {
                A = a ;
                leaf a = 'a' ;
            }
            grammar Test : Base {
                S = A ;
            }
        """.trimIndent()
        val expectedRrs = ruleSet("test.Test") {
            concatenation("S") { ref("A") }
            concatenation("A") { ref("a") }
            literal("a", "a")
        }
        val expectedTm = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Base") {
                dataFor("A", "A") {
                    propertyPrimitiveType("a", "String", false)
                }
                stringTypeFor("a")
            }
            grammarTypeNamespace("test.Test", imports = listOf(StdLibDefault.qualifiedName.value, "test.Base"), true) {
                dataFor("S", "S") {
                    propertyDataTypeOf("a", "A", false)
                }
            }
        }
        val expectedTr = asmTransform(
            "Test",
            typesDomain("FromGrammarParsedGrammarUnit", true) {
                grammarTypeNamespace("test.Base") {}
                grammarTypeNamespace("test.Test") {}
            }.also { it.resolveImports() },
            true
        ) {
            namespace("test") {
                this.ruleSet("Base") {
                    importTypes("test.Base")
                    createObject("A","A") {
                        assignment("a", "child[0]")
                    }
                    leafStringRule("a")
                }
                this.ruleSet("Test") {
                    extends("Base")
                    importTypes("test.Base", "test.Test")
                    createObject("S","S") {
                        assignment("a", "child[0]")
                    }
                }
            }
        }

        test(
            grammarStr = grammarStr,
            expectedRrs = expectedRrs,
            expectedTm = expectedTm,
            expectedTr = expectedTr
        ) {
            define(sentence = "a", sppt = "S { A { a:'a'} }") {
                asmSimple(typesDomain = expectedTm, defaultNamespace = QualifiedName("test.Test")) {
                    element("S") {
                        propertyElementExplicitType("a", "A") {
                            propertyString("a","a")
                        }
                    }
                }
            }
        }
    }

}