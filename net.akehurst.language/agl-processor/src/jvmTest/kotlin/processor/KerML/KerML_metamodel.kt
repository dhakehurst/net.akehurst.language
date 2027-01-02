/**
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.agl.processor.LanguageRegistryDefault
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.agl.processor.extendedCrossReferencesFromRegistry
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.agl.processor.LanguageProcessorResult
import net.akehurst.language.api.processor.StyleString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import java.io.File
import kotlin.test.assertTrue

/**
 * A KerML metamodel language ('std-metamodel' or 'agl-metamodel': a grammar, an asm-transform onto the metamodel types, references), registered
 * so that the SysML references of the same variant can extend its references 'KerML.Root.Namespaces' and share its types (the SysML metaclasses included).
 *
 * Each KerML version and variant is registered in a registry of its own: they define references of one qualified name
 * ('KerML.Root.Namespaces') and grammars of the names of the 'agl' variant, so they cannot be in one registry.
 */
object KerML_metamodel {

    class Registered(val registry: LanguageRegistryDefault, val processor: LanguageProcessor<Asm, SentenceContext>)

    private val registered = mutableMapOf<String, Registered>()

    /** the KerML [version] (e.g. "v1.1_2026-09") [variant] language, registered once in a registry of its own */
    fun registered(version: String, variant: String = "std-metamodel"): Registered = registered.getOrPut("$version/$variant") {
        val dir = File("../language-repository/languages/KerML/$version/languages/$variant")
        val registry = LanguageRegistryDefault()
        val def = registry.register(
            LanguageIdentity("net.akehurst.language.kerML.${variant.replace('-', '_')}"),
            Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(registry)) } }, false,
            Agl.configuration(Agl.configurationSimple()) {
                grammarString(GrammarString(File(dir, "grammar.agl-grm").readText()))
                targetGrammarName(targetGrammarOf(dir))
                typesString(TypesString(File(dir, "types.agl-typ").readText()))
                transformString(AsmTransformString(File(dir, "transform.agl-trf").readText()))
                crossReferenceString(CrossReferenceString(File(dir, "references.agl-ref").readText()))
                styleString(StyleString(File(dir, "style.agl-sty").readText()))
                crossReferenceExtendedResolver(null)
            }
        )
        val proc = def.processor
        assertTrue(null != proc && def.issues.errors.isEmpty(), def.issues.toString())
        proc!!.crossReferenceDomain
        assertTrue(proc.allIssues.errors.isEmpty(), proc.allIssues.toString())
        Registered(registry, proc)
    }

    /**
     * a processor for the SysML [sysmlVersion] [variant] with its types and transform: from its own types file where it has one (no references),
     * otherwise with the references that bring the types (see [sysmlProcessor])
     */
    fun sysmlTypedProcessor(sysmlVersion: String, variant: String, targetGrammar: String? = null): LanguageProcessorResult<Asm, SentenceContext> {
        val dir = File("../language-repository/languages/SysML/$sysmlVersion/languages/$variant")
        val typesFile = File(dir, "types.agl-typ")
        return when {
            typesFile.exists().not() -> sysmlProcessor(sysmlVersion, variant, targetGrammar = targetGrammar)
            else -> Agl.processorFromStringSimple(
                GrammarString(File(dir, "grammar.agl-grm").readText()),
                typeStr = TypesString(typesFile.readText()),
                transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
                styleStr = StyleString(File(dir, "style.agl-sty").readText()),
                configurationBase = Agl.configuration(Agl.configurationSimple()) { targetGrammarName(targetGrammar) }
            )
        }
    }

    /** the target grammar named in the folder's language.agl-opt ('grammar: ...'), or null */
    private fun targetGrammarOf(dir: File): String? = File(dir, "language.agl-opt").takeIf { it.exists() }?.readLines()
        ?.map { it.substringBefore("//").trim() }?.firstOrNull { it.startsWith("grammar:") }?.substringAfter("grammar:")?.trim()

    /** the KerML version that the SysML [sysmlVersion] is built on */
    fun kermlVersionOf(sysmlVersion: String): String = when (sysmlVersion) {
        "v2.0_2026-04" -> "v1.0_2026-04"
        "v2.1_2026-09" -> "v1.1_2026-09"
        else -> error("no KerML version known for SysML '$sysmlVersion'")
    }

    /**
     * a processor for the SysML [sysmlVersion] [variant]: its references extend those of the KerML [variant] language of [kermlVersion],
     * from which its types come
     */
    fun sysmlProcessor(
        sysmlVersion: String, variant: String = "std-metamodel", kermlVersion: String = kermlVersionOf(sysmlVersion), targetGrammar: String? = null
    ): LanguageProcessorResult<Asm, SentenceContext> {
        val reg = registered(kermlVersion, variant).registry
        val dir = File("../language-repository/languages/SysML/$sysmlVersion/languages/$variant")
        val refStr = CrossReferenceString(File(dir, "references.agl-ref").readText())
        return Agl.processorFromString(
            File(dir, "grammar.agl-grm").readText(),
            Agl.configuration(Agl.configurationSimple()) {
                targetGrammarName(targetGrammar ?: targetGrammarOf(dir))
                transformString(AsmTransformString(File(dir, "transform.agl-trf").readText()))
                crossReferenceString(refStr)
                styleString(StyleString(File(dir, "style.agl-sty").readText()))
                crossReferenceExtendedResolver { _ -> extendedCrossReferencesFromRegistry(reg, refStr, null) }
            }
        )
    }

}
