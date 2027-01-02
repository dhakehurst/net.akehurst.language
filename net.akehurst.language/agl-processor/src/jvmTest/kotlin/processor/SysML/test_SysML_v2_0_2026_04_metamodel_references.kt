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
import net.akehurst.language.agl.processor.KerML.KerML_v1_0_2026_04_metamodel
import net.akehurst.language.agl.processor.KerML.KerML_v1_1_2026_09
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.StyleString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.agl.processor.KerML.KerML_stdMetamodel
import net.akehurst.language.asm.simple.AsmPrimitiveSimple
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmPrimitive
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests the references of a SysML 2026-04 metamodel variant ('std-metamodel', 'agl-metamodel'), backported from SysML v2.1_2026-09 (RK3).
 *
 * The SysML references use the KerML v1.0 references of the same variant, which hold the rules of the KerML part of SysML:
 * in 'std-metamodel' they extend them (the KerML language is registered, its types are shared), in 'agl-metamodel' they are merged.
 * The KerML model libraries (.kerml) are processed by the KerML processor of the variant, then the SysML model libraries.
 */
abstract class test_SysML_v2_0_2026_04_metamodel_references(
    private val variant: String,
    /** relative paths (from 'valid') of example files that are known to have reference errors */
    private val knownFailing: Set<String>
) {

    private companion object {
        val languageDir = File("../language-repository/languages/SysML/v2.0_2026-04")
    }

    private val dir = File(languageDir, "languages/$variant")

    // 'std-metamodel': the KerML language is registered, the SysML references extend its references and share its types
    private val kermlProcessor = when (variant) {
        "std-metamodel" -> KerML_stdMetamodel.registered("v1.0_2026-04").processor
        else -> KerML_v1_0_2026_04_metamodel.processorWithReferences(variant)
    }

    private val processor: LanguageProcessor<Asm, SentenceContext> by lazy {
        if ("std-metamodel" == variant) {
            val res = KerML_stdMetamodel.sysmlProcessor("v2.0_2026-04", "v1.0_2026-04")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            return@lazy res.processor!!
        }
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
        assertEquals(emptyList(), KerML_v1_0_2026_04_metamodel.processLibrary(kermlProcessor, ctx))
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

    /**
     * An OwningMembership is not an item of a scope (its memberName is derived from its owned member), also when its memberName is set,
     * as a Kotlin object computes it: the scope rules then never see the Membership in place of the member (e.g. 'inherit by-position' reading
     * 'direction'), and memberName is never read.
     */
    @Test
    fun owning_membership_with_member_name__not_an_item() {
        val text = "package T { action def A { in x; out y; } action def B :> A { in x2; out y2; } action a : A { in x; } }"
        val ctx = libraryContext().union(contextAsmSimple())
        val r = processor.process(text, Agl.options { semanticAnalysis { enabled(false) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val seen = mutableListOf<Any>()
        fun walk(v: Any?) {
            when (v) {
                is AsmStructure -> {
                    if (seen.any { it === v }) return
                    seen.add(v)
                    val owned = v.getPropertyOrNull(PropertyValueName("ownedRelatedElement"))
                    if (v.typeName.value.endsWith("Membership") && v.typeName.value != "Membership") {
                        // as omg's Kotlin objects: the derived memberName of an OwningMembership is the name of its owned member, or 'X'
                        val name = ((owned as? Iterable<*>)?.firstOrNull() as? AsmStructure)?.getPropertyOrNull(PropertyValueName("declaredName")) ?: AsmPrimitiveSimple.stdString("X")
                        v.setProperty(PropertyValueName("memberName"), name)
                    }
                    v.property.values.filter { it.isReference.not() }.forEach { walk(it.value) }
                }

                is AsmCollection -> v.elements.forEach { walk(it) }
                is Iterable<*> -> v.forEach { walk(it) }
                else -> Unit
            }
        }
        r.asm!!.root.forEach { walk(it) }
        val sa = processor.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(ctx) } })
        assertEquals(emptyList(), sa.issues.errors.map { it.message })
        assertEquals(emptyList(), sa.issues.map { it.message }.filter { it.contains("Membership") })
    }

    /**
     * KerML 8.2.3.5.1: the importedMembership of a MembershipImport is the Membership (the entry of the name), also for the MembershipImport
     * of the filter Package of a filtered import or expose (no library: only the names written here are resolved)
     */
    @Test
    fun filtered_import__importedMembership_is_the_owning_membership() {
        for (text in listOf(
            "package P { metadata def Safety; part vehicle { part a; } package Q { public import vehicle::**[@Safety]; } }",
            "package P { metadata def Safety; part vehicle { part a; } view v { expose vehicle::**[@Safety]; } }"
        )) {
            val result = processor.process(text, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertEquals(emptyList(), result.allIssues.errors.map { it.message }, text)
            val typeOf = { el: Any? -> (el as? AsmStructure)?.typeName?.value?.substringAfterLast('.') ?: el.toString() }
            val importTargets = (result.semanticAnalysis?.resolvedReferences ?: emptyList()).filter { typeOf(it.source) == "MembershipImport" }.map { typeOf(it.target) }
            assertEquals(listOf("OwningMembership"), importTargets, text)
        }
    }

    /**
     * KerML 8.3.4.5.2 (validateEndFeatureMembershipIsEnd): the owned member feature of an EndFeatureMembership is an end feature,
     * also when the transform makes it inline (e.g. the empty source end of a transition's succession) or nested in another element
     */
    @Test
    fun end_feature_membership__member_is_end() {
        for (text in listOf(
            "package P { part def D { part p; part q; connect p to q; } }",
            "package P { action def A { action a; action b; succession s first a then b; } }",
            "package P { state def S { state x; state y; transition t first x then y; } }",
            "package P { state def S { entry; then x; state x; } }"
        )) {
            val result = processor.process(text, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertEquals(emptyList(), result.allIssues.errors.filter { it.phase != LanguageProcessorPhase.SEMANTIC_ANALYSIS }.map { it.message }, text)
            val ends = mutableListOf<AsmStructure>()
            // a collection value is an AsmCollection, or a Kotlin collection (e.g. an OrderedSet)
            fun elementsOf(v: Any?): Collection<Any?> = when (v) {
                is AsmCollection -> v.elements
                is Collection<*> -> v
                else -> emptyList()
            }
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        if (v.typeName.value.substringAfterLast('.') == "EndFeatureMembership") {
                            elementsOf(v.property.values.firstOrNull { it.name.value == "ownedRelatedElement" }?.value).forEach { ends.add(it as AsmStructure) }
                        }
                        v.property.values.filter { it.isReference.not() }.forEach { walk(it.value) }
                    }
                    else -> elementsOf(v).forEach { walk(it) }
                }
            }
            result.asm!!.root.forEach { walk(it) }
            assertTrue(ends.size >= 2, "$text: ${ends.size} end features")
            for (e in ends) {
                val isEnd = e.property.values.firstOrNull { it.name.value == "isEnd" }?.value.let { (it as? AsmPrimitive)?.value ?: it }
                assertEquals(true, isEnd, "$text: ${e.typeName.value} is not an end feature")
            }
        }
    }

    /**
     * The ends of an interface usage are end features (isEnd, not composite), as the ends of a connection usage,
     * and the features their reference subsettings name are resolved (the related features of the interface)
     */
    @Test
    fun interface_usage__ends_are_end_features_and_resolved() {
        val defs = "port def PP; interface def PI { end a : PP; end b : ~PP; } part def X { port p : PP; } part def Y { port q : ~PP; }"
        for (connect in listOf("interface i : PI connect a ::> x.p to b ::> y.q;", "interface i : PI connect x.p to y.q;", "connection i connect x.p to y.q;")) {
            val text = "package P { $defs part def Z { part x : X; part y : Y; $connect } }"
            val result = processor.process(text, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertEquals(emptyList(), result.allIssues.errors.map { it.message }, text)
            val typeOf = { el: Any? -> (el as? AsmStructure)?.typeName?.value?.substringAfterLast('.') ?: el.toString() }
            fun valueOf(el: AsmStructure, name: String): Any? = el.property.values.firstOrNull { it.name.value == name }?.value.let { (it as? AsmPrimitive)?.value ?: it }
            fun elementsOf(v: Any?): Collection<Any?> = when (v) {
                is AsmCollection -> v.elements
                is Collection<*> -> v
                else -> emptyList()
            }
            val all = mutableListOf<AsmStructure>()
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        all.add(v)
                        v.property.values.filter { it.isReference.not() }.forEach { walk(it.value) }
                    }
                    else -> elementsOf(v).forEach { walk(it) }
                }
            }
            result.asm!!.root.forEach { walk(it) }
            val i = all.single { valueOf(it, "declaredName") == "i" }
            val ends = elementsOf(valueOf(i, "ownedRelationship")).filter { typeOf(it) == "EndFeatureMembership" }
                .flatMap { elementsOf(valueOf(it as AsmStructure, "ownedRelatedElement")) }.map { it as AsmStructure }
            assertEquals(2, ends.size, text)
            for (e in ends) {
                assertEquals(true, valueOf(e, "isEnd"), "$text: ${typeOf(e)} is not an end feature")
                assertEquals(false, valueOf(e, "isComposite"), "$text: ${typeOf(e)} is composite")
            }
            // the features the ends reference: x.p and y.q (the last feature of each chain)
            val endParts = ends.map { e -> mutableListOf<AsmStructure>().also { acc -> fun w(v: Any?) { when (v) { is AsmStructure -> { acc.add(v); v.property.values.filter { it.isReference.not() }.forEach { w(it.value) } } else -> elementsOf(v).forEach { w(it) } } }; w(e) }.toSet() }
            val resolved = result.semanticAnalysis!!.resolvedReferences
            val referenced = endParts.map { parts -> resolved.filter { r -> parts.any { it === r.source } }.map { r -> (r.target as? AsmStructure)?.let { valueOf(it, "declaredName") } } }
            assertEquals(listOf(listOf("x", "p"), listOf("y", "q")), referenced, text)
        }
    }

    /**
     * An unresolved conjugated port typing '~P' is reported once, also when 'general' of the ConjugatedPortTyping is the same slot as its
     * conjugatedPortDefinition (in the metamodel, conjugatedPortDefinition redefines FeatureTyping::type, which redefines general;
     * Kotlin objects made from the metamodel hold them in one slot)
     */
    @Test
    fun conjugated_port_typing__unresolved__reported_once() {
        val text = "package T { part def E { port p : ~P; } }"
        for (sameSlot in listOf(false, true)) {
            val r = processor.process(text, Agl.options { semanticAnalysis { enabled(false) } })
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            val seen = mutableListOf<Any>()
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        if (seen.any { it === v }) return
                        seen.add(v)
                        if (sameSlot && v.typeName.value.substringAfterLast('.') == "ConjugatedPortTyping") {
                            v.setProperty(PropertyValueName("general"), v.getProperty(PropertyValueName("conjugatedPortDefinition")))
                        }
                        v.property.values.filter { it.isReference.not() }.forEach { walk(it.value) }
                    }

                    is AsmCollection -> v.elements.forEach { walk(it) }
                    is Iterable<*> -> v.forEach { walk(it) }
                    else -> Unit
                }
            }
            r.asm!!.root.forEach { walk(it) }
            val sa = processor.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            val errors = sa.issues.errors.map { it.message }
            assertEquals(1, errors.size, "same slot: $sameSlot\n" + errors.joinToString("\n"))
        }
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

/** the same as for SysML v2.1_2026-09 std-metamodel (see the OPEN notes in the references) */
private val sysml_v2_0_knownFailing = setOf(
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

class test_SysML_v2_0_2026_04_std_metamodel_references : test_SysML_v2_0_2026_04_metamodel_references("std-metamodel", sysml_v2_0_knownFailing)

class test_SysML_v2_0_2026_04_agl_metamodel_references : test_SysML_v2_0_2026_04_metamodel_references("agl-metamodel", sysml_v2_0_knownFailing)
