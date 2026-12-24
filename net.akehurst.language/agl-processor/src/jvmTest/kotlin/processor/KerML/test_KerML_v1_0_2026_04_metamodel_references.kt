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
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.StyleString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.issues.api.LanguageIssue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The KerML 2026-04 metamodel variants ('std-metamodel', 'agl-metamodel') with the references backported from KerML v1.1_2026-09 (RK3).
 */
object KerML_v1_0_2026_04_metamodel {

    /** a new processor for the metamodel variant [variant] with its references */
    fun processorWithReferences(variant: String): LanguageProcessor<Asm, SentenceContext> {
        val dir = File(KerML_v1_0_2026_04.languageDir, "languages/$variant")
        val res = Agl.processorFromStringSimple(
            GrammarString(File(dir, "grammar.agl-grm").readText()),
            typeStr = TypesString(File(dir, "types.agl-typ").readText()),
            transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
            referenceStr = CrossReferenceString(File(dir, "references.agl-ref").readText()),
            styleStr = StyleString(File(dir, "style.agl-sty").readText()),
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        return res.processor!!
    }

    /** processes the KerML 2026-04 model libraries into 'context' (references are not checked), returns the errors */
    fun processLibrary(processor: LanguageProcessor<Asm, SentenceContext>, context: SentenceContext): List<LanguageIssue> =
        KerML_v1_1_2026_09.processFiles(processor, KerML_v1_0_2026_04.libraryFiles, context, false)
}

/**
 * Tests the references of a KerML 2026-04 metamodel variant: the example models are processed with references checked,
 * in a context holding the KerML model libraries and the files of the same folder that an example uses.
 */
abstract class test_KerML_v1_0_2026_04_metamodel_references(
    variant: String,
    /** relative paths (from 'valid') of example files that are known to have reference errors */
    private val knownFailing: Set<String>
) {

    private val processor = KerML_v1_0_2026_04_metamodel.processorWithReferences(variant)

    /** the references definition is checked when the processor first uses it; it must have no errors (they are also in every process result) */
    @Test
    fun references_definition_has_no_errors() {
        processor.crossReferenceDomain
        assertEquals(emptyList(), processor.allIssues.errors.map { it.message })
    }

    @Test
    fun process_library() {
        val ctx = contextAsmSimple()
        val errors = KerML_v1_0_2026_04_metamodel.processLibrary(processor, ctx)
        assertEquals(emptyList(), errors)
    }

    @Test
    fun references_examples() {
        val libCtx = contextAsmSimple()
        KerML_v1_0_2026_04_metamodel.processLibrary(processor, libCtx)
        val validDir = File(KerML_v1_0_2026_04.languageDir, "valid")
        val files = KerML_v1_1_2026_09.sentenceFiles(File(validDir, "examples"), "kerml")
        assertTrue(files.size > 50, "example files not found in '${validDir.absolutePath}'")
        val failed = KerML_v1_1_2026_09.filesWithReferenceErrors(processor, files, libCtx, validDir)
        val unexpectedFailures = failed - knownFailing
        val unexpectedPasses = knownFailing - failed
        assertTrue(unexpectedFailures.isEmpty(), "${unexpectedFailures.size} examples have reference errors:\n${unexpectedFailures.joinToString("\n") { "\"$it\"," }}")
        assertTrue(unexpectedPasses.isEmpty(), "examples now have no reference errors, remove them from 'knownFailing':\n${unexpectedPasses.joinToString("\n")}")
    }
}

/** the same as for KerML v1.1_2026-09 std-metamodel */
private val kerml_v1_0_knownFailing = setOf(
    // the SysML domain libraries (ISQ, SI, Time) are not in the KerML library
    "examples/Mass Roll-up Example/MassRollup_2.kerml",
    "examples/Mass Roll-up Example/Vehicles_1.kerml",
    "examples/Mass Roll-up Example/Vehicles_2.kerml",
    "examples/Mass Roll-up Example/Vehicles_3.kerml",
    "examples/Packet Example/Packets.kerml",
    "examples/Simple Tests/FeatureInheritance.kerml",
    // two imported memberships with the same name (the Pilot takes the first, SPEC_ISSUES 1)
    "examples/Simple Tests/Imports.kerml",
    // the implied specialization of SemanticMetadata (baseType) needs the metadata expression to be evaluated
    "examples/Simple Tests/MetadataTest.kerml",
)

class test_KerML_v1_0_2026_04_std_metamodel_references : test_KerML_v1_0_2026_04_metamodel_references("std-metamodel", kerml_v1_0_knownFailing)

class test_KerML_v1_0_2026_04_agl_metamodel_references : test_KerML_v1_0_2026_04_metamodel_references("agl-metamodel", kerml_v1_0_knownFailing)

/**
 * KerML 8.2.3.5.1: the importedMembership of a MembershipImport is the Membership itself (the entry of the name, 'refers-to entry Membership'),
 * not its member element; an alias Membership is its own entry. The imported name is visible in the importing Namespace.
 */
abstract class test_KerML_v1_0_2026_04_metamodel_importedMembership(variant: String) {

    private val processor = KerML_v1_0_2026_04_metamodel.processorWithReferences(variant)

    private fun process(text: String): List<ResolvedReference> {
        val result = processor.process(text, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertEquals(emptyList(), result.allIssues.errors.map { it.message }, text)
        return result.semanticAnalysis?.resolvedReferences ?: emptyList()
    }

    /** the simple type name of an element */
    private fun typeOf(el: Any?): String = (el as? AsmStructure)?.typeName?.value?.substringAfterLast('.') ?: el.toString()

    /** the type names of the targets of the references held by MembershipImports */
    private fun importTargets(refs: List<ResolvedReference>): List<String> =
        refs.filter { typeOf(it.source) == "MembershipImport" }.map { typeOf(it.target) }

    @Test
    fun importedMembership__the_owning_membership() {
        val refs = process("package P { classifier A; } package Q { public import P::A; classifier C specializes A; }")
        assertEquals(listOf("OwningMembership"), importTargets(refs))
        // the imported name is visible: 'A' in 'specializes A' resolves to the Classifier
        assertTrue(refs.any { typeOf(it.target) == "Classifier" && typeOf(it.source) == "Subclassification" }, refs.map { "${typeOf(it.source)} -> ${typeOf(it.target)}" }.toString())
    }

    @Test
    fun importedMembership__an_alias_is_the_alias_membership() {
        val refs = process("package P { classifier A; alias B for A; } package Q { public import P::B; classifier C specializes B; }")
        assertEquals(listOf("Membership"), importTargets(refs))
    }

    @Test
    fun importedMembership__recursive() {
        val refs = process("package P { package N { classifier A; } } package Q { public import P::N::**; classifier C specializes A; }")
        assertEquals(listOf("OwningMembership"), importTargets(refs))
    }
}

class test_KerML_v1_0_2026_04_std_metamodel_importedMembership : test_KerML_v1_0_2026_04_metamodel_importedMembership("std-metamodel")

class test_KerML_v1_0_2026_04_agl_metamodel_importedMembership : test_KerML_v1_0_2026_04_metamodel_importedMembership("agl-metamodel")
