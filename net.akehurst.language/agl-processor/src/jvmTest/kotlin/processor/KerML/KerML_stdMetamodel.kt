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
 * The KerML 'std-metamodel' language (standard grammar, asm-transform onto the metamodel types, references), registered so that the
 * SysML 'std-metamodel' references can extend its references 'KerML.Root.Namespaces' and share its types (the SysML metaclasses included).
 *
 * Each KerML version is registered in a registry of its own: the KerML versions define references of one qualified name
 * ('KerML.Root.Namespaces') and grammars of the names of the 'agl' variant, so they cannot be in one registry.
 */
object KerML_stdMetamodel {

    class Registered(val registry: LanguageRegistryDefault, val processor: LanguageProcessor<Asm, SentenceContext>)

    private val registered = mutableMapOf<String, Registered>()

    /** the KerML [version] (e.g. "v1.1_2026-09") 'std-metamodel' language, registered once in a registry of its own */
    fun registered(version: String): Registered = registered.getOrPut(version) {
        val dir = File("../language-repository/languages/KerML/$version/languages/std-metamodel")
        val registry = LanguageRegistryDefault()
        val def = registry.register(
            LanguageIdentity("net.akehurst.language.kerML.std_metamodel"),
            Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(registry)) } }, false,
            Agl.configuration(Agl.configurationSimple()) {
                grammarString(GrammarString(File(dir, "grammar.agl-grm").readText()))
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

    /** the KerML version that the SysML [sysmlVersion] is built on */
    fun kermlVersionOf(sysmlVersion: String): String = when (sysmlVersion) {
        "v2.0_2026-04" -> "v1.0_2026-04"
        "v2.1_2026-09" -> "v1.1_2026-09"
        else -> error("no KerML version known for SysML '$sysmlVersion'")
    }

    /**
     * a processor for the SysML [sysmlVersion] 'std-metamodel' variant: its references extend those of the KerML [kermlVersion] 'std-metamodel'
     * language, from which its types come
     */
    fun sysmlProcessor(sysmlVersion: String, kermlVersion: String = kermlVersionOf(sysmlVersion)): LanguageProcessorResult<Asm, SentenceContext> {
        val reg = registered(kermlVersion).registry
        val dir = File("../language-repository/languages/SysML/$sysmlVersion/languages/std-metamodel")
        val refStr = CrossReferenceString(File(dir, "references.agl-ref").readText())
        return Agl.processorFromString(
            File(dir, "grammar.agl-grm").readText(),
            Agl.configuration(Agl.configurationSimple()) {
                transformString(AsmTransformString(File(dir, "transform.agl-trf").readText()))
                crossReferenceString(refStr)
                styleString(StyleString(File(dir, "style.agl-sty").readText()))
                crossReferenceExtendedResolver { _ -> extendedCrossReferencesFromRegistry(reg, refStr, null) }
            }
        )
    }

}
