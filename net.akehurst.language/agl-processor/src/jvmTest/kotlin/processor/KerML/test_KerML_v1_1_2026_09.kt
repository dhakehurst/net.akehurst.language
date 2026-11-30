/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
package net.akehurst.language.agl.processor.KerML

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.StyleString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.regex.api.RegexEngineKind
import net.akehurst.language.scanner.api.ScannerKind
import java.io.File
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests the KerML 2026-09 grammars with the example models and the KerML model libraries of the SysML v2 Release (in 'valid')
 * and with some invalid sentences (in 'invalid').
 */
abstract class test_KerML_v1_1_2026_09(
    grammarName: String,
    /** relative paths (from 'valid') of example files that are known not to parse */
    private val knownFailing: Set<String>,
    /** null: the scanner given by the grammar option '#scanner' (Classic) */
    private val scannerKind: ScannerKind? = null
) {

    private val languageDir = File("../language-repository/languages/KerML/v1.1_2026-09")
    private val grammarDir = File(languageDir, "languages/$grammarName")
    private val grammarStr by lazy { File(grammarDir, "grammar.agl-grm").readText() }
    private val styleStr by lazy { File(grammarDir, "style.agl-sty").readText() }

    private val processor: LanguageProcessor<Asm, SentenceContext> by lazy {
        val res = Agl.processorFromStringSimple(
            GrammarString(grammarStr),
            styleStr = StyleString(styleStr),
            configurationBase = when (scannerKind) {
                null -> Agl.configurationSimple()
                else -> Agl.configuration(Agl.configurationSimple()) { scanner(scannerKind, RegexEngineKind.PLATFORM) }
            }
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        res.processor!!
    }

    private fun sentenceFiles(kind: String) = File(languageDir, kind).walkTopDown()
        .filter { it.isFile && it.name.endsWith(".kerml") }
        .sortedBy { it.path }
        .toList()

    private fun parses(text: String): Boolean = processor.parse(text).let { it.issues.errors.isEmpty() && null != it.sppt }
    private fun parses(file: File): Boolean = parses(file.readText())

    /** sentences that fail only when keywords are reserved, i.e. with the Classic scanner */
    protected fun assertKeywordsReserved() {
        val keywordAsName = listOf(
            "package P {\n    feature null;\n}\n",
            "package P {\n    classifier feature;\n}\n",
            "package P {\n    feature class : C;\n}\n",
        )
        assertEquals(emptyList(), keywordAsName.filter { parses(it) }, "keywords used as names that parse")
        // an unrestricted name may be a keyword
        assertTrue(parses("package P {\n    feature 'feature';\n    classifier 'import';\n}\n"))
    }

    @Test
    fun parse_grammar() {
        val res = Agl.registry.agl.grammar.processor!!.parse(grammarStr)
        assertTrue(res.issues.isEmpty(), res.issues.toString())
    }

    @Test
    fun process_grammar() {
        val res = Agl.registry.agl.grammar.processor!!.process(grammarStr, Agl.options { semanticAnalysis { sentenceContext(contextFromGrammarRegistry(Agl.registry)) } })
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
    }

    @Test
    fun processor_with_style() {
        assertTrue(processor.typesDomain.allDefinitions.isNotEmpty())
        assertEquals(scannerKind ?: ScannerKind.Classic, processor.scanner!!.kind)
    }

    @Test
    fun parse_valid() {
        val files = sentenceFiles("valid")
        assertTrue(files.size > 90, "example files not found in '${languageDir.absolutePath}'")
        val failed = files.filterNot { parses(it) }.map { it.relativeTo(File(languageDir, "valid")).invariantSeparatorsPath }.toSet()
        val unexpectedFailures = failed - knownFailing
        val unexpectedPasses = knownFailing - failed
        assertTrue(unexpectedFailures.isEmpty(), "${unexpectedFailures.size} examples do not parse:\n${unexpectedFailures.joinToString("\n")}")
        assertTrue(unexpectedPasses.isEmpty(), "examples now parse, remove them from 'knownFailing':\n${unexpectedPasses.joinToString("\n")}")
    }

    @Test
    fun parse_invalid() {
        val files = sentenceFiles("invalid")
        assertTrue(files.isNotEmpty())
        val parsed = files.filter { parses(it) }.map { it.name }
        assertEquals(emptyList(), parsed, "invalid sentences that parse")
    }

    @Test
    fun process_valid_single() {
        val sentence = """
            package 'Classifier Example' {
                private import ScalarValues::*;
                classifier Vehicle {
                    feature mass : Real;
                    composite feature eng : Engine;
                    feature driver : Person;
                }
                class Engine;
                class Person;
            }
        """.trimIndent()
        val res = processor.process(sentence)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertTrue(null != res.asm)
    }
}

// the grammars set '#scanner: Classic', because KerML reserves its keywords (KerML 8.2.2.6):
// with the Classic scanner a literal beats a name of the same length
class test_KerML_v1_1_2026_09_standard : test_KerML_v1_1_2026_09("standard", emptySet()) {
    @Test
    fun keywords_reserved() = assertKeywordsReserved()
}

class test_KerML_v1_1_2026_09_agl : test_KerML_v1_1_2026_09("agl", emptySet()) {
    @Test
    fun keywords_reserved() = assertKeywordsReserved()
}

// the grammars also work with the OnDemand scanner, but then keywords can be used as names
class test_KerML_v1_1_2026_09_standard_OnDemand : test_KerML_v1_1_2026_09("standard", emptySet(), ScannerKind.OnDemand)

class test_KerML_v1_1_2026_09_agl_OnDemand : test_KerML_v1_1_2026_09("agl", emptySet(), ScannerKind.OnDemand)

/**
 * Tests the references of the 'agl' grammar: the example models are processed with references checked,
 * in a context holding the KerML model libraries and the files of the same folder that an example uses.
 */
class test_KerML_v1_1_2026_09_agl_references {

    private companion object {
        /** relative paths (from 'valid') of example files that are known to have reference errors (mostly implicit specializations, not supported yet) */
        val knownFailing = setOf(
            "examples/Association Examples/ProductSelection_N_ary.kerml",
            "examples/Behavior Examples/TakePicture.kerml",
            "examples/Mass Roll-up Example/MassRollup_2.kerml",
            "examples/Mass Roll-up Example/Vehicles_1.kerml",
            "examples/Mass Roll-up Example/Vehicles_2.kerml",
            "examples/Mass Roll-up Example/Vehicles_3.kerml",
            "examples/Packet Example/Packets.kerml",
            "examples/Simple Tests/Behaviors.kerml",
            "examples/Simple Tests/Comments.kerml",
            "examples/Simple Tests/Conjugation.kerml",
            "examples/Simple Tests/Expressions.kerml",
            "examples/Simple Tests/FeatureChains.kerml",
            "examples/Simple Tests/FeatureInheritance.kerml",
            "examples/Simple Tests/Filtering.kerml",
            "examples/Simple Tests/Imports.kerml",
            "examples/Simple Tests/MetadataTest.kerml",
            "examples/Simple Tests/Scoping.kerml",
        )
    }

    private val processor = KerML_v1_1_2026_09.processorWithReferences()

    /** the references definition is checked when the processor first uses it; it must have no errors (they are also in every process result) */
    @Ignore // TODO(SysML/KerML thread): references.agl-ref of the agl variant does not meet strict typing yet (EP20, 2026-11-29): navigation through a grammar choice to a property of only some alternatives needs 'as'
    @Test
    fun references_definition_has_no_errors() {
        processor.crossReferenceDomain
        assertEquals(emptyList(), processor.allIssues.errors.map { it.message })
    }

    @Ignore // TODO(SysML/KerML thread): references.agl-ref of the agl variant does not meet strict typing yet (EP20, 2026-11-29): navigation through a grammar choice to a property of only some alternatives needs 'as'

    @Test
    fun process_library() {
        val ctx = net.akehurst.language.agl.simple.contextAsmSimple()
        val errors = KerML_v1_1_2026_09.processLibrary(processor, ctx)
        assertEquals(emptyList(), errors)
    }

    @Ignore // TODO(SysML/KerML thread): references.agl-ref of the agl variant does not meet strict typing yet (EP20, 2026-11-29): navigation through a grammar choice to a property of only some alternatives needs 'as'

    @Test
    fun references_examples() {
        val libCtx = net.akehurst.language.agl.simple.contextAsmSimple()
        KerML_v1_1_2026_09.processLibrary(processor, libCtx)
        val validDir = File(KerML_v1_1_2026_09.languageDir, "valid")
        val files = KerML_v1_1_2026_09.sentenceFiles(File(validDir, "examples"), "kerml")
        assertTrue(files.size > 50, "example files not found in '${validDir.absolutePath}'")
        val failed = KerML_v1_1_2026_09.filesWithReferenceErrors(processor, files, libCtx, validDir)
        val unexpectedFailures = failed - knownFailing
        val unexpectedPasses = knownFailing - failed
        assertTrue(unexpectedFailures.isEmpty(), "${unexpectedFailures.size} examples have reference errors:\n${unexpectedFailures.joinToString("\n") { "\"$it\"," }}")
        assertTrue(unexpectedPasses.isEmpty(), "examples now have no reference errors, remove them from 'knownFailing':\n${unexpectedPasses.joinToString("\n")}")
    }
}

/**
 * Tests the references of the 'std-metamodel' variant (the ASM is made of the KerML 1.1 / SysML 2.1 metamodel types and the
 * references are written against the metaclasses): the example models are processed with references checked,
 * in a context holding the KerML model libraries and the files of the same folder that an example uses.
 */
class test_KerML_v1_1_2026_09_std_metamodel_references {

    private companion object {
        /** relative paths (from 'valid') of example files that are known to have reference errors */
        val knownFailing = setOf(
            // the SysML domain libraries (ISQ, SI, Time) are not in the KerML library
            "examples/Mass Roll-up Example/MassRollup_2.kerml",
            "examples/Mass Roll-up Example/Vehicles_1.kerml",
            "examples/Mass Roll-up Example/Vehicles_2.kerml",
            "examples/Mass Roll-up Example/Vehicles_3.kerml",
            "examples/Packet Example/Packets.kerml",
            "examples/Simple Tests/FeatureInheritance.kerml",
            // two imported memberships with the same name (the Pilot takes the first, SPEC_ISSUES 1)
            "examples/Simple Tests/Imports.kerml",
            // TODO(KerML v1.1 thread): 'general.last' / 'chainingFeature.last' navigate a resolved reference (a Feature) where a list is expected,
            // an error since unknown properties are errors (EP14, 2026-11-29); before it was a warning
            "examples/Named Collection Members Example/VehicleTanks.kerml",
            "examples/Variable Feature Examples/TimeVaryingCarDriver.kerml",
            "examples/Variable Feature Examples/TimeVaryingFeatures.kerml",
            // others, not analysed yet
            "examples/Association Examples/ProductSelection_N_ary.kerml",
            "examples/Behavior Examples/TakePicture.kerml",
            "examples/Simple Tests/ArgumentResolution.kerml",
            "examples/Simple Tests/Behaviors.kerml",
            "examples/Simple Tests/Expressions.kerml",
            "examples/Simple Tests/Filtering.kerml",
            "examples/Simple Tests/MetadataTest.kerml",
        )
    }

    private val processor = KerML_v1_1_2026_09.processorStdMetamodelWithReferences()

    /** the references definition is checked when the processor first uses it; it must have no errors (they are also in every process result) */
    @Ignore // TODO(KerML v1.1 thread): references.agl-ref of the std-metamodel variant does not meet strict typing yet (EP20/EP24, 2026-11-30): '$container' is Any, a 'when { $container is X -> ... }' or a 'filter({ r -> r is X })' does not narrow the type, an explicit 'as' is needed
    @Test
    fun references_definition_has_no_errors() {
        processor.crossReferenceDomain
        assertEquals(emptyList(), processor.allIssues.errors.map { it.message })
    }

    @Ignore // TODO(KerML v1.1 thread): references.agl-ref of the std-metamodel variant does not meet strict typing yet (EP20/EP24, 2026-11-30): '$container' is Any, a 'when { $container is X -> ... }' or a 'filter({ r -> r is X })' does not narrow the type, an explicit 'as' is needed
    @Test
    fun process_library() {
        val ctx = net.akehurst.language.agl.simple.contextAsmSimple()
        val errors = KerML_v1_1_2026_09.processLibrary(processor, ctx)
        assertEquals(emptyList(), errors)
    }

    @Ignore // TODO(KerML v1.1 thread): references.agl-ref of the std-metamodel variant does not meet strict typing yet (EP20/EP24, 2026-11-30): '$container' is Any, a 'when { $container is X -> ... }' or a 'filter({ r -> r is X })' does not narrow the type, an explicit 'as' is needed
    @Test
    fun references_examples() {
        val libCtx = net.akehurst.language.agl.simple.contextAsmSimple()
        KerML_v1_1_2026_09.processLibrary(processor, libCtx)
        val validDir = File(KerML_v1_1_2026_09.languageDir, "valid")
        val files = KerML_v1_1_2026_09.sentenceFiles(File(validDir, "examples"), "kerml")
        assertTrue(files.size > 50, "example files not found in '${validDir.absolutePath}'")
        val failed = KerML_v1_1_2026_09.filesWithReferenceErrors(processor, files, libCtx, validDir)
        val unexpectedFailures = failed - knownFailing
        val unexpectedPasses = knownFailing - failed
        assertTrue(unexpectedFailures.isEmpty(), "${unexpectedFailures.size} examples have reference errors:\n${unexpectedFailures.joinToString("\n") { "\"$it\"," }}")
        assertTrue(unexpectedPasses.isEmpty(), "examples now have no reference errors, remove them from 'knownFailing':\n${unexpectedPasses.joinToString("\n")}")
    }
}
