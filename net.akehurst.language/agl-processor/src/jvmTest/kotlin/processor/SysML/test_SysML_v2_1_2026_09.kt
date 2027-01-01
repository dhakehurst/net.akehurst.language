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
package net.akehurst.language.agl.processor.SysML

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.KerML.KerML_v1_1_2026_09
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.StyleString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.regex.api.RegexEngineKind
import net.akehurst.language.scanner.api.ScannerKind
import java.io.File
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests the SysML v2 2026-09 grammars with the example models of the SysML v2 Release (in 'valid')
 * and with some invalid sentences (in 'invalid').
 */
abstract class test_SysML_v2_1_2026_09(
    grammarName: String,
    /** relative paths (from 'valid') of example files that are known not to parse */
    private val knownFailing: Set<String>,
    /** null: the scanner given by the grammar option '#scanner' (Classic) */
    private val scannerKind: ScannerKind? = null
) {

    private val languageDir = File("../language-repository/languages/SysML/v2.1_2026-09")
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
        .filter { it.isFile && it.name.endsWith(".sysml") }
        .sortedBy { it.path }
        .toList()

    private fun parses(text: String): Boolean = processor.parse(text).let { it.issues.errors.isEmpty() && null != it.sppt }
    private fun parses(file: File): Boolean = parses(file.readText())

    /** sentences that fail only when keywords are reserved, i.e. with the Classic scanner */
    protected fun assertKeywordsReserved() {
        val keywordAsName = listOf(
            "package P {\n    import ;\n}\n",
            "package P {\n    part null;\n}\n",
            "package P {\n    part def part;\n}\n",
        )
        assertEquals(emptyList(), keywordAsName.filter { parses(it) }, "keywords used as names that parse")
        // an unrestricted name may be a keyword
        assertTrue(parses("package P {\n    part 'part';\n    part def 'import';\n}\n"))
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
        assertTrue(files.size > 200, "example files not found in '${languageDir.absolutePath}'")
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
            package 'Part Definition Example' {
                private import ScalarValues::*;
                part def Vehicle {
                    attribute mass : Real;
                    part eng : Engine;
                    ref part driver : Person;
                }
                part def Engine;
                part def Person;
            }
        """.trimIndent()
        val res = processor.process(sentence)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertTrue(null != res.asm)
    }
}

// the grammars set '#scanner: Classic', because SysML reserves its keywords (KerML 8.2.2.6):
// with the Classic scanner a literal beats a name of the same length
class test_SysML_v2_1_2026_09_standard : test_SysML_v2_1_2026_09("standard", emptySet()) {
    @Test
    fun keywords_reserved() = assertKeywordsReserved()
}

class test_SysML_v2_1_2026_09_agl : test_SysML_v2_1_2026_09("agl", emptySet()) {
    @Test
    fun keywords_reserved() = assertKeywordsReserved()
}

// the grammars also work with the OnDemand scanner, but then keywords can be used as names
class test_SysML_v2_1_2026_09_standard_OnDemand : test_SysML_v2_1_2026_09("standard", emptySet(), ScannerKind.OnDemand)

class test_SysML_v2_1_2026_09_agl_OnDemand : test_SysML_v2_1_2026_09("agl", emptySet(), ScannerKind.OnDemand)

/**
 * Tests the references of the 'agl' grammar.
 *
 * SysML is built on KerML: the SysML processor uses the types domain of the KerML processor (KerML/v1.1_2026-09, grammar 'agl') as its base types,
 * and its references are merged with the KerML references, so that the KerML model libraries (.kerml), processed by the KerML processor,
 * are found from SysML.
 *
 * TODO(David): (q29b) an agl feature for a language definition to import the types and references of another language, instead of this configuration code.
 */
class test_SysML_v2_1_2026_09_agl_references {

    private companion object {
        val languageDir = File("../language-repository/languages/SysML/v2.1_2026-09")
        val grammarDir = File(languageDir, "languages/agl")

        /** relative paths (from 'valid') of example files that are known to have reference errors (mostly implicit specializations, not supported yet) */
        val knownFailing = setOf(
            "examples/Analysis Examples/Vehicle Analysis Demo.sysml",
            "examples/Arrowhead Framework Example/AHFCoreLib.sysml",
            "examples/Arrowhead Framework Example/AHFNorwayTopics.sysml",
            "examples/Comment Examples/Comments.sysml",
            "examples/Geometry Examples/VehicleGeometryAndCoordinateFrames.sysml",
            "examples/Import Tests/PrivateImportTest.sysml",
            "examples/Interaction Sequencing Examples/ServerSequenceOutsideRealization-3.sysml",
            "examples/Interaction Sequencing Examples/ServerSequenceRealization-3.sysml",
            "examples/Metadata Examples/IssueMetadataExample.sysml",
            "examples/Requirements Examples/RequirementDerivationExample.sysml",
            "examples/Simple Tests/AssignmentTest.sysml",
            "examples/Simple Tests/CommentTest.sysml",
            "examples/Simple Tests/FeaturePathTest.sysml",
            "examples/Simple Tests/InterfaceTest.sysml",
            "examples/Simple Tests/ParameterTest.sysml",
            "examples/Simple Tests/ViewTest.sysml",
            "examples/Vehicle Example/SysML v2 Spec Annex A SimpleVehicleModel.sysml",
            "examples/Vehicle Example/VehicleIndividuals.sysml",
            "training/17. Control/Control Structures Example.sysml",
            "training/27. Occurrences/Interaction Realization-2.sysml",
            "training/32. Requirements/Requirement Satisfaction.sysml",
            "training/34. Verification/Verification Case Definition Example.sysml",
            "training/34. Verification/Verification Case Usage Example.sysml",
            "training/41. Language Extension/User Keyword Example.sysml",
            "validation/08-Requirements/8-Requirements.sysml",
            "validation/09-Verification/9-Verification-simplified.sysml",
            "validation/11-View and Viewpoint/11a-View-Viewpoint.sysml",
            "validation/13-Model Containment/13a-Model Containment.sysml",
            "validation/14-Language Extensions/14c-Language Extensions.sysml",
        )
    }

    private val kermlProcessor = KerML_v1_1_2026_09.processorWithReferences()

    private val processor: LanguageProcessor<Asm, SentenceContext> by lazy {
        val referenceStr = CrossReferenceString(File(grammarDir, "references.agl-ref").readText())
        kermlProcessor.crossReferenceDomain // created before the SysML types are added to the KerML types domain (the KerML processor processes the library)
        // the KerML references ('refer-to' lines of the KerML types) are part of the SysML references definition: it is checked and used as one
        // (identity rule 9, REF-072: a 'refers-to' of a KerML type needs the KerML 'refer-to' lines), SysML's namespace first
        val kermlReferenceStr = File(KerML_v1_1_2026_09.grammarDir, "references.agl-ref").readText()
        val res = Agl.processorFromStringSimple(
            GrammarString(File(grammarDir, "grammar.agl-grm").readText()),
            styleStr = StyleString(File(grammarDir, "style.agl-sty").readText()),
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                typesResolver { ProcessResultDefault(kermlProcessor.typesDomain) }
                crossReferenceResolver { p ->
                    val res = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), CrossReferenceString(referenceStr.value + "\n" + kermlReferenceStr))
                    res
                }
            }
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        res.processor!!
    }

    /** the KerML model libraries processed by the KerML processor, then the SysML model libraries ('valid/library') */
    private fun libraryContext(): SentenceContext {
        val ctx = contextAsmSimple()
        assertEquals(emptyList(), KerML_v1_1_2026_09.processLibrary(kermlProcessor, ctx))
        val sysmlLib = KerML_v1_1_2026_09.sentenceFiles(File(languageDir, "valid/library"), "sysml")
        assertTrue(sysmlLib.isNotEmpty(), "library files not found in '${languageDir.absolutePath}'")
        assertEquals(emptyList(), KerML_v1_1_2026_09.processFiles(processor, sysmlLib, ctx, false))
        return ctx
    }


    @Test
    fun process_library() {
        libraryContext()
    }

    /** the references definition is checked when the processor first uses it; it must have no errors (they are also in every process result) */
    @Test
    fun references_definition_has_no_errors() {
        processor.crossReferenceDomain
        assertEquals(emptyList(), processor.allIssues.errors.map { it.message })
    }


    @Test
    fun references_examples() {
        val libCtx = libraryContext()
        val validDir = File(languageDir, "valid")
        val files = listOf("examples", "training", "validation").flatMap { KerML_v1_1_2026_09.sentenceFiles(File(validDir, it), "sysml") }
        assertTrue(files.size > 200, "example files not found in '${validDir.absolutePath}'")
        val failed = KerML_v1_1_2026_09.filesWithReferenceErrors(processor, files, libCtx, validDir)
        val unexpectedFailures = failed - knownFailing
        val unexpectedPasses = knownFailing - failed
        assertTrue(unexpectedFailures.isEmpty(), "${unexpectedFailures.size} examples have reference errors:\n${unexpectedFailures.joinToString("\n") { "\"$it\"," }}")
        assertTrue(unexpectedPasses.isEmpty(), "examples now have no reference errors, remove them from 'knownFailing':\n${unexpectedPasses.joinToString("\n")}")
    }
}

/**
 * Tests the references of the 'std-metamodel' variant (the standard grammar onto the metamodel types).
 *
 * The SysML references (languages/std-metamodel/references.agl-ref) are merged with the KerML v1.1 std-metamodel references,
 * which hold the rules of the KerML part of SysML. The types domain is the same for both (the SysML metamodel types include KerML's),
 * so the KerML model libraries (.kerml) are processed by the KerML std-metamodel processor, then the SysML model libraries.
 */
class test_SysML_v2_1_2026_09_std_metamodel_references {

    private companion object {
        val languageDir = File("../language-repository/languages/SysML/v2.1_2026-09")
        val dir = File(languageDir, "languages/std-metamodel")

        /** relative paths (from 'valid') of example files that are known to have reference errors (see the OPEN notes in the references) */
        val knownFailing = setOf(
            "examples/Arrowhead Framework Example/AHFCoreLib.sysml",
            "examples/Arrowhead Framework Example/AHFNorwayTopics.sysml",
            "examples/Geometry Examples/VehicleGeometryAndCoordinateFrames.sysml",
            "examples/Import Tests/PrivateImportTest.sysml",
            "examples/Interaction Sequencing Examples/ServerSequenceOutsideRealization-2.sysml",
            "examples/Interaction Sequencing Examples/ServerSequenceRealization-2.sysml",
            "examples/Simple Tests/AssignmentTest.sysml",
            "examples/Simple Tests/CalculationTest.sysml",
            "examples/Simple Tests/StateTest.sysml",
            "examples/Simple Tests/ViewTest.sysml",
            "examples/Vehicle Example/SysML v2 Spec Annex A SimpleVehicleModel.sysml",
            "training/40. Filtering/Filtering Example-1.sysml",
            "training/40. Filtering/Filtering Example-2.sysml",
            "training/41. Language Extension/User Keyword Example.sysml",
            "validation/09-Verification/9-Verification-simplified.sysml",
            "validation/10-Analysis and Trades/10a-Analysis.sysml",
            "validation/11-View and Viewpoint/11b-Safety and Security Feature Views.sysml",
            "validation/13-Model Containment/13a-Model Containment.sysml",
            "validation/13-Model Containment/13b-Safety and Security Features Element Group-1.sysml",
            "validation/13-Model Containment/13b-Safety and Security Features Element Group-2.sysml",
            "validation/14-Language Extensions/14c-Language Extensions.sysml",
        )
    }

    private val kermlProcessor = KerML_v1_1_2026_09.processorStdMetamodelWithReferences()

    private val processor: LanguageProcessor<Asm, SentenceContext> by lazy {
        val referenceStr = CrossReferenceString(File(dir, "references.agl-ref").readText())
        val kermlCrossReferenceDomain = kermlProcessor.crossReferenceDomain
        val res = Agl.processorFromStringSimple(
            GrammarString(File(dir, "grammar.agl-grm").readText()),
            typeStr = TypesString(File(dir, "types.agl-typ").readText()),
            transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
            styleStr = StyleString(File(dir, "style.agl-sty").readText()),
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                crossReferenceResolver { p ->
                    val res = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), referenceStr)
                    res.asm?.merge(kermlCrossReferenceDomain)
                    res
                }
            }
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        res.processor!!
    }

    /** the KerML model libraries processed by the KerML processor, then the SysML model libraries ('valid/library') */
    private fun libraryContext(): SentenceContext {
        val ctx = contextAsmSimple()
        assertEquals(emptyList(), KerML_v1_1_2026_09.processLibrary(kermlProcessor, ctx))
        val sysmlLib = KerML_v1_1_2026_09.sentenceFiles(File(languageDir, "valid/library"), "sysml")
        assertTrue(sysmlLib.isNotEmpty(), "library files not found in '${languageDir.absolutePath}'")
        assertEquals(emptyList(), KerML_v1_1_2026_09.processFiles(processor, sysmlLib, ctx, false))
        return ctx
    }

    /** the references definition is checked when the processor first uses it; it must have no errors (they are also in every process result) */
    @Test
    fun references_definition_has_no_errors() {
        processor.crossReferenceDomain
        assertEquals(emptyList(), processor.allIssues.errors.map { it.message })
    }

    @Test
    fun process_library() {
        libraryContext()
    }

    @Test
    fun conjugated_port_typing__refers_to_the_conjugated_port_definition() = SysML_conjugatedPortTyping.check(processor, libraryContext())

    @Test
    fun references_examples() {
        val libCtx = libraryContext()
        val validDir = File(languageDir, "valid")
        val files = listOf("examples", "training", "validation").flatMap { KerML_v1_1_2026_09.sentenceFiles(File(validDir, it), "sysml") }
        assertTrue(files.size > 200, "example files not found in '${validDir.absolutePath}'")
        val failed = KerML_v1_1_2026_09.filesWithReferenceErrors(processor, files, libCtx, validDir)
        val unexpectedFailures = failed - knownFailing
        val unexpectedPasses = knownFailing - failed
        assertTrue(unexpectedFailures.isEmpty(), "${unexpectedFailures.size} examples have reference errors:\n${unexpectedFailures.joinToString("\n") { "\"$it\"," }}")
        assertTrue(unexpectedPasses.isEmpty(), "examples now have no reference errors, remove them from 'knownFailing':\n${unexpectedPasses.joinToString("\n")}")
    }
}
