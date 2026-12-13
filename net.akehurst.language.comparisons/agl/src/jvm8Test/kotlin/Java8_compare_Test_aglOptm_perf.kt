/**
 * Copyright (C) 2018 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package net.akehurst.language.comparisons.agl

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.ContextWithScope
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.comparisons.common.FileData
import net.akehurst.language.comparisons.common.Java8TestFiles
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import net.akehurst.language.sppt.api.SharedPackedParseTree
import org.junit.Assert
import org.junit.Before
import org.junit.Ignore
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.IOException
import java.nio.file.Files
import kotlin.time.ExperimentalTime
import kotlin.time.TimeSource
import kotlin.time.TimedValue
import kotlin.time.measureTimedValue

@RunWith(Parameterized::class)
class Java8_compare_Test_aglOptm_perf(val file: FileData) {

    companion object {
        val javaTestFiles = "../javaTestFiles/javac"

        @JvmStatic
        @Parameterized.Parameters(name = "{index}: {0}")
        fun files(): Collection<FileData> {
            val f = Java8TestFiles.files
            println("Number of files to test against: ${f.size}")
            return f
        }

        fun createAndBuildProcessor(aglFile: String): LanguageProcessor<Asm,ContextWithScope<Any,Any>> {
            val bytes = Resources::class.java.getResourceAsStream(aglFile)?.readBytes() ?: error("Cannot find resource: $aglFile")
            val javaGrammarStr = String(bytes)
            val res = Agl.processorFromString<Asm, ContextWithScope<Any,Any>>(
                grammarDefinitionStr = javaGrammarStr,
                aglOptions = Agl.options {
                    semanticAnalysis {
                        // switch off ambiguity analysis for performance
                        option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false)
                    }
                }
            )
            //proc.buildFor("CompilationUnit")
            return res.processor!!
        }

        val agl1 = createAndBuildProcessor("/Java/version_8/languages/aglSpec/grammar.agl-grm")
        val agl2 = createAndBuildProcessor("/agl/Java8AglOptm1.agl")

        var input: String? = null

        @ExperimentalTime
        fun parse(file: FileData, proc:LanguageProcessor<Asm,ContextWithScope<Any,Any>>): TimedValue<SharedPackedParseTree> {
            val tree = proc.parse( input!!,Agl.parseOptions { goalRuleName("CompilationUnit") })
            return TimeSource.Monotonic.measureTimedValue {
                val res = proc.parse( input!!,Agl.parseOptions { goalRuleName("CompilationUnit") })
                res.sppt!!
            }
        }
/*
        @BeforeClass
        @JvmStatic
        fun init() {
            Results.reset()
        }

        @AfterClass
        @JvmStatic
        fun end() {
            Results.write()
        }
 */
    }

    @Before
    fun setUp() {
        try {
            input = String(Files.readAllBytes(file.path))
        } catch (e: IOException) {
            e.printStackTrace()
            Assert.fail(e.message)
        }
    }

    @Ignore
    @ExperimentalTime
    //@Test
    fun agl_compilationUnit() {
        val t1 = parse(file, agl1)
        val t2 = parse(file, agl2)
        Assert.assertTrue("${t1.value.maxNumHeads} >= ${t2.value.maxNumHeads}", t1.value.maxNumHeads >= t2.value.maxNumHeads)
        //Assert.assertTrue("${t1.duration} >= ${t2.duration} ?", t1.duration >= t2.duration)
    }


}