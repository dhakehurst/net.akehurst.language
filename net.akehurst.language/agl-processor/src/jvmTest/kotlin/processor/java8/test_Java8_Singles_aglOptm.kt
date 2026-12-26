/**
 * Copyright (C) 2018 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.processor.java8

//import com.soywiz.korio.async.runBlockingNoSuspensions
//import com.soywiz.korio.file.std.resourcesVfs
import net.akehurst.language.parsermessages.ParserIssues
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import net.akehurst.language.processor.test.utils.notWidth
import net.akehurst.language.sentence.api.InputLocation
import org.junit.jupiter.api.Timeout
import kotlin.test.*

class test_Java8_Singles_aglOptm {

    companion object {
        val grammarFile = "/Java/version_8/languages/aglOptm/grammar.agl-grm"
        val grammarStr = this::class.java.getResource(grammarFile)?.readText() ?: error("file not found '$grammarFile'")
        val proc: LanguageProcessor<Asm, SentenceContext> = createJava8Processor(grammarFile, true)

        fun createJava8Processor(path: String, toUpper: Boolean = false): LanguageProcessor<Asm, SentenceContext> {
            val proc = Agl.processorFromString<Asm, SentenceContext>(
                grammarDefinitionStr = grammarStr,
                aglOptions = Agl.options {
                    semanticAnalysis {
                        sentenceContext(contextFromGrammarRegistry(Agl.registry))
                        // switch off ambiguity analysis for performance
                        option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false)
                    }
                }
            ).processor!!
            val forRule = if (toUpper) "CompilationUnit" else "compilationUnit"
            //proc.buildFor(forRule)//TODO: use build
            return proc
        }

    }

    @Test
    fun Literal__0() {
        val sentence = "0"
        val goal = "Literal"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    fun Expression__true() {
        val sentence = "true"
        val goal = "Expression"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        // expect WIDTH ambiguity as 'true' could be a type name
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity
    }

    @Test//(timeout = 5000)
    fun Types_Type__int() {
        val goal = "TypeReference"
        val p = Agl.processorFromString(
            grammarDefinitionStr = grammarStr,
            configuration = Agl.configuration() {
                targetGrammarName(("Types"))
                defaultGoalRuleName(goal)
            },
            aglOptions = Agl.options {
                parse {
                    reportGrammarAmbiguities(true)
                }
                semanticAnalysis {
                    // switch off ambiguity analysis for performance
                    //option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false)
                    sentenceContext(contextFromGrammarRegistry(Agl.registry))
                }
            }).let {
            check(it.issues.errors.isEmpty()) { it.issues.toString() }
            it.processor!!
        }

        val sentence = "int"
        val result = p.parse(sentence, Agl.parseOptions { goalRuleName(goal) })//TODO: use build
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity
    }

    @Test
    @Timeout(60)
    fun UType__int() {
        val grammarStr = """
            namespace test

            grammar Expressions {
                leaf ID = "[A-Za-z]"+ ;
                leaf UPT = 'int' ;

                UType = UTypeNonArray Dims? ;
                UTypeNonArray = UTypeReference | UPT ;
                UTypeReference = ID TypeArguments? ;
                TypeArguments = '<' ReferenceType '>' ;
                ReferenceType = Annotation* UTypeReference ;
                Annotation = ID TypeArguments?  ;
                Dims = Annotation '[' ']' ;
            }
        """.trimIndent()
        val goal = "UType"
        val p = Agl.processorFromString(grammarStr, Agl.configuration { defaultGoalRuleName(goal) }).processor!!

        val sentence = "int"
        val result = p.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(2, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun CompilationUnit__import_annotation_interface() {
        //val sentence = "import x; @An() interface An {  }"
        val sentence = "import x; @An() interface An {  }"
        val goal = "CompilationUnit"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun Expression_arrayIndex() {
        val sentence = "a[0]"
        val goal = "Expression"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun ArrayAccess__arrayIndex() {
        val sentence = "a[0]"
        val goal = "ArrayAccess"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun subgrammar__ArrayAccess__arrayIndex() {
        val grammarStr = """
            namespace test

grammar Expressions {

    leaf IDENTIFIER = "[A-Za-z]+" ;

    Expression = Primary Nav? ;
    Nav = '.' IDENTIFIER ;

    Primary
      = IDENTIFIER
      | MethodReference
      | ArrayAccess
      | ClassInstanceCreationExpression
      ;

    MethodReference
      = ArrayType '::' IDENTIFIER
      | Primary '::' IDENTIFIER
      ;

    ArrayType = QualifiedTypeReference '[' ']' ;
    QualifiedTypeReference = UnannTypeReference ;
    UnannTypeReference = IDENTIFIER TypeArguments? ;
    TypeArguments = '<'  '>' ;
    
    ClassInstanceCreationExpression  = Primary '.'  'new' ;

    ArrayAccess = Expression '[' Expression ']' ;
}
        """.trimIndent()
        val p = Agl.processorFromString<Any, Any>(grammarStr).processor!!

        val sentence = "a[b]"
        val goal = "ArrayAccess"
        val result = p.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun Expression__arrayIndex_navigationToField() {
        val sentence = "a[0].b"
        val goal = "Expression"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun FieldDeclaration__int_valid_eq_0b0() {
        val sentence = "int valid = 0b0;"
        val goal = "FieldDeclaration"
        //proc.parse(goal, sentence)
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity
    }

    @Test
    @Timeout(60)
    fun TypeDeclaration__class_fieldDeclaration() {
        val sentence = "class A { int valid = 0b0; }"
        val goal = "TypeDeclaration"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity
    }

    @Test
    @Timeout(60)
    fun ClassBody__fieldDeclaration() {
        val sentence = "{ int valid = 0b0; }"
        val goal = "ClassBody"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity
    }

    @Test
    @Timeout(60)
    fun CompilationUnit__fieldDeclaration() {
        val sentence = "class A { int valid = 0b0; }"
        val goal = "CompilationUnit"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity
    }

    @Test
    @Timeout(60)
    fun VariableInitializer__badBinaryLiteral() {
        val sentence = "0b012"
        val goal = "VariableInitializer"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertNull(result.sppt)
        assertEquals(
            listOf(
                LanguageIssue(
                    LanguageIssueKind.ERROR, LanguageProcessorPhase.PARSE, InputLocation(4, 5, 1, 1, null), ParserIssues.PRS_001_PARSE_FAILED.code,
                    "Failed to match {<GOAL>} at: 0b01^2",
                    data = setOf(
                        "<EOT>", "'.'", "'['", "'::'", "'++'", "'--'", "'>>>'", "'>>'", "'<<'", "'+'", "'-'", "'*'", "'/'", "'%'",
                        "'instanceof'", "'||'", "'&&'", "'|'", "'^'", "'&'", "'=='", "'!='", "'<='", "'>='", "'<'", "'>'", "'?'"
                    )
                )
            ), result.issues.errors
        )

    }

    @Test
    @Timeout(60)
    fun CompilationUnit__badLiterals() {
        val sentence = """
/*
 * @test /nodynamiccopyright/
 * @bug 6860965
 * @summary Project Coin: binary literals
 * @compile/fail/ref=BadBinaryLiterals.6.out -XDrawDiagnostics -source 6 -Xlint:-options BadBinaryLiterals.java
 * @compile/fail/ref=BadBinaryLiterals.7.out -XDrawDiagnostics BadBinaryLiterals.java
 */

public class BadBinaryLiterals {
    int valid = 0b0;            // valid literal, illegal in source 6
    int baddigit = 0b011;       // bad digit
                    //aaaabbbbccccddddeeeeffffgggghhhh
    int overflow1 = 0b111111111111111111111111111111111; // too long for int
                    //aaaabbbbccccddddeeeeffffgggghhhhiiiijjjjkkkkllllmmmmnnnnoooopppp
    int overflow2 = 0b11111111111111111111111111111111111111111111111111111111111111111L; // too long for long
    float badfloat1 = 0b01.01;  // no binary floats
    float badfloat2 = 0b01e01;  // no binary floats
}
            """.trimIndent()
        val goal = "CompilationUnit"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isNotEmpty())
        println(result.issues.toString())
        assertNull(result.sppt)
    }

    @Test
    @Timeout(60)
    fun BlockStatement__UnannQualifiedTypeReference1() {
        val sentence = "Map.Entry<Object,Object> x;"
        val goal = "BlockStatement"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun BlockStatement__UnannQualifiedTypeReference2() {
        val sentence = "Map.Entry<Object,Object> x;"
        val goal = "LocalVariableDeclarationStatement"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun Block__UnannQualifiedTypeReference() {
        val sentence = "{ Map.@An Entry<Object,Object> x; }"
        val goal = "Block"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun ClassDeclaration__enumDecl() {
        val sentence = "enum E { A, B, C }"
        val goal = "ClassDeclaration"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun CompilationUnit__interfaceDecl() {
        val sentence = "interface An { An[] value(); }"
        val goal = "CompilationUnit"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun CompilationUnit__class_with_constructor() {
        val sentence = "class B {  B() {  } }"
        val goal = "CompilationUnit"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun FormalParameterList__A_a() {
        val sentence = "A a"
        val goal = "FormalParameterList"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun FormalParameterList__A_this() {
        val sentence = "A this"
        val goal = "FormalParameterList"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun FormalParameterList__varargsParameter() {
        val sentence = "A... a" // aglModular tests "A... this", which is not JLS (VariableDeclaratorId is an Identifier)
        val goal = "FormalParameterList"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun FormalParameterList__2parameters() {
        val sentence = "A a, B b"
        val goal = "FormalParameterList"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun FormalParameterList__3parameters() {
        val sentence = "A a, B b, C c"
        val goal = "FormalParameterList"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun ConstructorDeclaration__head_body() {
        val sentence = "B() {  }"
        val goal = "ConstructorDeclaration"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun ConstructorDeclarator__head() {
        val sentence = "B()"
        val goal = "ConstructorDeclarator"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun ConstructorBody__body() {
        val sentence = "{  }"
        val goal = "ConstructorBody"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)//(timeout = 10000)
    fun Block__long_concatenation() {

        val sentence = """
          {
            concat =  "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e"
                    + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" + "a" + "b" + "c" + "d" + "e" ;
          }
        """.trimIndent()
        val goal = "Block"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun CompilationUnit__fromStdLib_CharBufferSpliterator() {

        val sentence = """
/*
 * Copyright (c) 2013, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

package java.nio;

import java.util.Comparator;
import java.util.Spliterator;
import java.util.function.IntConsumer;

/**
 * A Spliterator.OfInt for sources that traverse and split elements
 * maintained in a CharBuffer.
 *
 * @implNote
 * The implementation is based on the code for the Array-based spliterators.
 */
class CharBufferSpliterator implements Spliterator.OfInt {
    private final CharBuffer buffer;
    private int index;   // current index, modified on advance/split
    private final int limit;

    CharBufferSpliterator(CharBuffer buffer) {
        this(buffer, buffer.position(), buffer.limit());
    }

    CharBufferSpliterator(CharBuffer buffer, int origin, int limit) {
        assert origin <= limit;
        this.buffer = buffer;
        this.index = (origin <= limit) ? origin : limit;
        this.limit = limit;
    }

    @Override
    public OfInt trySplit() {
        int lo = index, mid = (lo + limit) >>> 1;
        return (lo >= mid)
               ? null
               : new CharBufferSpliterator(buffer, lo, index = mid);
    }

    @Override
    public void forEachRemaining(IntConsumer action) {
        if (action == null)
            throw new NullPointerException();
        CharBuffer cb = buffer;
        int i = index;
        int hi = limit;
        index = hi;
        while (i < hi) {
            action.accept(cb.getUnchecked(i++));
        }
    }

    @Override
    public boolean tryAdvance(IntConsumer action) {
        if (action == null)
            throw new NullPointerException();
        if (index >= 0 && index < limit) {
            action.accept(buffer.getUnchecked(index++));
            return true;
        }
        return false;
    }

    @Override
    public long estimateSize() {
        return (long)(limit - index);
    }

    @Override
    public int characteristics() {
        return Buffer.SPLITERATOR_CHARACTERISTICS;
    }
}
        """.trimIndent()
        val goal = "CompilationUnit"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun Statement__ifthenelse() {

        val sentence = """
        if (action == null)
            throw new NullPointerException();
        """.trimIndent()
        val goal = "Statement"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun CompilationUnit__fromStdLib_CharBufferSpliterator_part() {

        val sentence = """
class A {
    public void tryAdvance() {
        if (index >= 0 && index < limit) {
        }
    }
}
        """.trimIndent()
        val goal = "CompilationUnit"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.errors.isEmpty(), result.issues.errors.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun BlockStatements__ifthenelse() {

        val sentence = """
            {
        if (action == null)
            throw new NullPointerException();
        CharBuffer cb = buffer;
        int i = index;
        int hi = limit;
            }
        """.trimIndent()
        val goal = "Statement"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads) // aglOptm: keywords are reserved, so no keyword/identifier ambiguity

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun Navigations__fromStdLib_CharBufferSpliterator_1() {

        val sentence = """
            action.accept(cb.getUnchecked(i++))
        """.trimIndent()
        val goal = "Expression"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun MethodInvocation__fromStdLib_CharBufferSpliterator_2() {

        val sentence = """
            accept(cb.getUnchecked(i++))
        """.trimIndent()
        val goal = "MethodInvocation"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun Navigations__fromStdLib_CharBufferSpliterator_3() {

        val sentence = """
            cb.getUnchecked(i++)
        """.trimIndent()
        val goal = "Expression"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun Navigations__fromStdLib_CharBufferSpliterator_3b() {

        val sentence = """
            cb.getUnchecked(i)
        """.trimIndent()
        val goal = "Expression"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun NavigableExpression__fromStdLib_CharBufferSpliterator_4() {

        val sentence = """
            getUnchecked(i++)
        """.trimIndent()
        val goal = "MethodInvocation"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun NavigableExpression__fromStdLib_CharBufferSpliterator_4b() {

        val sentence = """
            getUnchecked(i)
        """.trimIndent()
        val goal = "MethodInvocation"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    @Timeout(60)
    fun GenericMethodInvocation__fromStdLib_CharBufferSpliterator_5() {

        val sentence = """
            getUnchecked(i++)
        """.trimIndent()
        val goal = "MethodInvocation"

        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)

        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

    @Test
    fun withNoWhitespace() {
        // JLS 3.2 longest match: 'classclass' is one identifier, so this is not a class declaration.
        val sentence = "classclass{voidvoid(){}}"
        val result = proc.parse(sentence)
        assertNull(result.sppt)
        assertEquals(1, result.issues.errors.size, result.issues.toString())
        assertEquals(0, result.issues.errors.first().location?.position) // Classic scanner: 'classclass' is one IDENTIFIER token
    }

    @Test
    fun Type() {
        val sentences = listOf(
            "int", "int[]", "int@An[]", "int@An[]@An[]@An[]",
            "A", "A.B.C", "A", "A.@An B.@An C",
            "A<?>", "A<? extends B>"
        )
        val goal = "TypeReference"
        for (sentence in sentences) {
            println("sentence = '$sentence'")
            val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            assertTrue(result.issues.notWidth.isEmpty(), result.issues.toString())
            assertNotNull(result.sppt)
            assertTrue(2 >= result.sppt!!.maxNumHeads)
        }
    }

    @Test
    @Timeout(60)
    fun Expression__InfixAdditive() {
        val sentence = "1+2+3+4"
        val goal = "Expression"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
    }

    @Test
    @Timeout(60)
    fun Expression__InfixMultiplicative() {
        val sentences = listOf("1/2", "1/2/3/4", "1*2*3*4", "1/2*3/4*5", "1%2/3*4")
        val goal = "Expression"
        for (sentence in sentences) {
            println("sentence = '$sentence'")
            val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            assertTrue(result.issues.isEmpty(), result.issues.toString())
            assertNotNull(result.sppt)
            assertTrue(1 >= result.sppt!!.maxNumHeads, "number of heads = ${result.sppt!!.maxNumHeads}")
        }
    }

    @Test
    @Timeout(60)
    fun Expression__precedence() {
        val sentences = listOf("a*b+c")
        val goal = "Expression"
        for (sentence in sentences) {
            println("sentence = '$sentence'")
            val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            assertTrue(result.issues.isEmpty(), result.issues.toString())
            assertNotNull(result.sppt)
            println(result.sppt!!.toStringAll)
            assertTrue(1 >= result.sppt!!.maxNumHeads, "number of heads = ${result.sppt!!.maxNumHeads}")
        }
    }

    @Test
    @Timeout(60)
    fun Expression__Prefix() {
        val sentences = listOf("+1", "-1", "++1", "--1")
        val goal = "Expression"
        for (sentence in sentences) {
            val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            assertTrue(result.issues.isEmpty(), result.issues.toString())
            assertNotNull(result.sppt)
            assertEquals(1, result.sppt!!.maxNumHeads)
        }
    }

    @Test
    fun Expression__Primary() {
        val sentences = listOf("(A)", "A.class", "A", "a", "1", "this", "(1)") // 'int' and 'super' are not expressions in JLS; aglOptm rejects them
        val goal = "Expression"
        for (sentence in sentences) {
            println("sentence = '$sentence'")
            val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
            assertNotNull(result.sppt)
            println(result.sppt!!.toStringAll)
            assertTrue(result.issues.notWidth.isEmpty(), result.issues.toString())
            assertTrue(2 >= result.sppt!!.maxNumHeads, "number of heads = ${result.sppt!!.maxNumHeads}")
        }
    }

    @Test
    @Timeout(60)
    fun CompilationUnit__constructor() {
        val sentence = """
package com.test;

public class Test${"$"}Test {

    public Test${"$"}Test(double value) {
    }

}
        """
        val goal = "CompilationUnit"
        val result = proc.parse(sentence, ParseOptionsDefault(goalRuleName = goal))
        assertTrue(result.issues.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
        assertEquals(1, result.sppt!!.maxNumHeads)
        val resultStr = result.sppt!!.asSentence
        assertEquals(sentence, resultStr)
    }

}