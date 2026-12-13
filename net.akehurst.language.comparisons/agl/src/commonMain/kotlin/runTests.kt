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

import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.agl.simple.ContextWithScope
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.comparisons.common.*
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import net.akehurst.language.parser.api.ParseOptions
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.measureTime

val maxFiles = 6000 //for testing tests with less files
val maxParseTimeBeforeBreak = 30 //seconds

fun maxD(d1: Duration, d2: Duration) = if (d1 > d2) d1 else d2

suspend fun output(msg: String) {
    //runTest {
        println(msg)
    //}
}

suspend fun javaFiles(numFiles: Int, skipPatterns: Set<Regex>): Collection<FileDataCommon> {
    val f = FilesCommon.javaFiles("nogit/javaTestFiles.txt", skipPatterns) { it.endsWith(".java") }
    val nf = min(min(numFiles, maxFiles), f.size)
    output("Number of files to test against: $nf of ${f.size}")
    return f.subList(0, nf)
}

suspend fun files(rootDirInfo: String, numFiles: Int, skipPatterns: Set<Regex>, filter: (path: String) -> Boolean): Collection<FileDataCommon> {
    val f = FilesCommon.filesRecursiveFromDir(rootDirInfo, skipPatterns, filter)
    val nf = min(min(numFiles, maxFiles), f.size)
    val sub = f.subList(0, nf)
    output("Number of files to test against: $nf of ${f.size}")
    return sub
}

suspend fun createAndBuildProcessor(aglFile: String): LanguageProcessor<Asm, ContextWithScope<Any, Any>> {
    val javaGrammarStr = readResource(aglFile)
    val res = Agl.processorFromString<Asm, ContextWithScope<Any, Any>>(
        grammarDefinitionStr = javaGrammarStr,
        aglOptions = Agl.options {
            semanticAnalysis {
                // switch off ambiguity analysis for performance
                option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false)
                context(contextFromGrammarRegistry(Agl.registry))
            }
        }
    )
    // no need to build because, sentence is parsed twice in the test
    return res.processor!!
}

// split to enable separate view on each parse by Profiler
fun parse1(aglProcessor: LanguageProcessor<Asm, ContextWithScope<Any, Any>>, opts: ParseOptions, input: String) = measureTime {
    aglProcessor.parse(input, opts)
}

fun parse2(aglProcessor: LanguageProcessor<Asm, ContextWithScope<Any, Any>>, opts: ParseOptions, input: String) = measureTime {
    aglProcessor.parse(input, opts)
}

fun parseTwiceAndMeasure(parserCode: String, aglProcessor: LanguageProcessor<Asm, ContextWithScope<Any, Any>>, goalRule: String, file: FileDataCommon, input: String): Duration {
    try {
        val opts = Agl.parseOptions {
            reportErrors(false) // don't need error reporting for speed tests
            goalRuleName(goalRule)
        }
        val tm1 = parse1(aglProcessor, opts, input)
        ResultsCommon.log(true, "${parserCode}-T1-$kotlinTarget", file, tm1)
        val tm2 = parse2(aglProcessor, opts, input)
        ResultsCommon.log(true, "${parserCode}-T2-$kotlinTarget", file, tm2)
        return maxD(tm1, tm2)
    } catch (e: Throwable) {
        println("Error: ${e.message}")
        ResultsCommon.logError("${parserCode}-T1-$kotlinTarget", file)
    }
    return Duration.ZERO
}

suspend fun parseJavaFiles(parserCode: String, numFiles: Int, grammarFile: String, goalRule: String) {
    output("----- $parserCode -----")
    ResultsCommon.reset()
    val aglProcessor = createAndBuildProcessor(grammarFile)
    // geting skip patterns like this only works because for the given test grammars, skip is all defined by terminals
    val skipPatterns = aglProcessor.targetGrammar!!.allResolvedSkipTerminal.map { Regex(it.unescapedValue.escapedForRegex) }.toSet()
    val files = javaFiles(numFiles, skipPatterns)
    val totalFiles = files.size
    for (file in files) {
        output("File: ${file.index} of $totalFiles ")
        val input = readResource(file.path.name)
        val md = parseTwiceAndMeasure(parserCode, aglProcessor, goalRule, file, input)
        if (md.inWholeSeconds >= maxParseTimeBeforeBreak) break
    }

    ResultsCommon.write("$parserCode-$kotlinTarget")
}

suspend fun parseFiles(parserCode: String, numFiles: Int, grammarFile: String, goalRule: String, rootDirInfo: String, ext: String, lineAsStatement: Boolean) {
    output("----- $parserCode -----")
    ResultsCommon.reset()
    val aglProcessor = createAndBuildProcessor(grammarFile)
    // geting skip patterns like this only works because for the given test grammars, skip is all defined by terminals
    val skipPatterns = aglProcessor.targetGrammar!!.allResolvedSkipTerminal.map { Regex(it.unescapedValue.escapedForRegex) }.toSet()
    val files = files(rootDirInfo, numFiles, skipPatterns) { it.endsWith(".$ext") }
    val totalFiles = files.size
    when (lineAsStatement) {
        true -> {
            val data = mutableListOf<Pair<FileDataCommon, String>>()
            var index = 0
            for (file in files) {
                val content = readResource(file.path.name)
                val lines = content.lines()
                lines.forEachIndexed { idx, line ->
                    when {
                        line.isBlank() -> Unit
                        line.startsWith('#') -> Unit
                        line.startsWith("//") -> Unit
                        line.length < 10 -> println("Skipped too short line $idx'$line' of file ${file.path}")
                        else -> {
                            val (chrs
                            , chrsNoSkip)
                            = FilesCommon.countChars(line, skipPatterns)
                            val fd = FileDataCommon(
                            index = index,
                            path = file.path,
                            lineNumber = idx,
                            chars = chrs,
                            charsNoComments = chrsNoSkip,
                            isError = false // TODO: ??
                        )

                        data += Pair(fd, line)
                                index ++
                    }
                    }
                }
            }
            output("Number of Statements: ${data.size} ")
            for ((file, line) in data) {
                val md = parseTwiceAndMeasure(parserCode, aglProcessor, goalRule, file, line)
                if (md.inWholeSeconds >= maxParseTimeBeforeBreak) break
            }
        }

        false -> {
            for (file in files) {
                output("File: ${file.index} of $totalFiles ")
                val input = readResource(file.path.name)
                val md = parseTwiceAndMeasure(parserCode, aglProcessor, goalRule, file, input)
                if (md.inWholeSeconds >= maxParseTimeBeforeBreak) break
            }
        }
    }
    ResultsCommon.write(parserCode)
}

suspend fun runTests() {
    output(SystemFileSystem.list(Path(".")).joinToString("\n"))

    parseFiles("stchrt", 500, "Statecharts/version_/grammar.agl-grm", "statechart", "nogit/statechartTestFiles.txt", "sctxt",false)
    parseFiles("dot", 500, "dot/version_9.0.0/grammar.agl-grm", "graph", "nogit/dotTestFiles.txt", "dot",false)

    parseFiles("nlp", 500, "nogit/nlp_grammar.agl", "pattern", "nogit/nlpTestFiles.txt", "txt", true)

    parseJavaFiles("ant_optm", 4800, "Java/version_8/languages/antlrOptm/grammar.agl-grm", "compilationUnit")
    parseJavaFiles("agl_optm", 5300, "Java/version_8/languages/aglOptm/grammar.agl-grm", "CompilationUnit")
    parseJavaFiles("agl_spec", 5240, "Java/version_8/languages/aglSpec/grammar.agl-grm", "CompilationUnit")
    parseJavaFiles("ant_spec", 3500, "Java/version_8/languages/antlrSpec/grammar.agl-grm", "compilationUnit")
}


expect suspend fun main()