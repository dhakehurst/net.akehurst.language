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
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * CN10 (David 18 Dec 2026): a conjugated port typing '~P' refers to the ConjugatedPortDefinition owned by P (SysML 8.2.2.12 Note 2),
 * whose name is '~' followed by the name of P (Note 1); the transform writes '~P' as P::'~P'.
 * A usage typed by '~P' has the members of P (here 'fuel', redefined by ':>> fuel').
 */
object SysML_conjugatedPortTyping {

    const val TEXT = """
        package T {
            port def FuelPort { out item fuel; }
            part def E {
                port fuelInPort : ~FuelPort { :>> fuel; }
                port fuelOutPort : FuelPort;
            }
            part def F { port p : ~T::FuelPort; }
        }
    """

    fun check(processor: LanguageProcessor<Asm, SentenceContext>, libraryContext: SentenceContext) {
        val ctx = libraryContext.union(contextAsmSimple())
        val r = processor.process(TEXT, Agl.options { semanticAnalysis { sentenceContext(ctx) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val structures = mutableListOf<AsmStructure>()
        fun walk(v: Any?) {
            when (v) {
                is AsmStructure -> {
                    if (structures.any { it === v }) return
                    structures.add(v)
                    v.property.values.filter { it.isReference.not() }.forEach { walk(it.value) }
                }

                is AsmCollection -> v.elements.forEach { walk(it) }
                is Iterable<*> -> v.forEach { walk(it) }
                else -> Unit
            }
        }
        r.asm!!.root.forEach { walk(it) }
        fun AsmStructure.prop(name: String) = this.property.entries.firstOrNull { it.key.value == name }?.value?.value
        val fuelPort = structures.single { it.typeName.value == "PortDefinition" && it.prop("declaredName") == "FuelPort" }
        val conjugated = structures.single { it.typeName.value == "ConjugatedPortDefinition" }
        // the ConjugatedPortDefinition is owned (via its OwningMembership) by FuelPort
        fun elementsOf(v: Any?): List<Any?> = when (v) {
            is AsmCollection -> v.elements.toList()
            is Iterable<*> -> v.toList()
            else -> emptyList()
        }
        val owned = elementsOf(fuelPort.prop("ownedRelationship")).flatMap { elementsOf((it as AsmStructure).prop("ownedRelatedElement")) }
        assertTrue(owned.any { it === conjugated })
        // CN11 (David 19 Dec 2026): the PortConjugation of the ConjugatedPortDefinition has FuelPort as its originalPortDefinition
        val conjugation = elementsOf(conjugated.prop("ownedRelationship")).single() as AsmStructure
        assertEquals("PortConjugation", conjugation.typeName.value)
        assertSame(fuelPort, assertIs<AsmReference>(conjugation.prop("originalPortDefinition")).value)
        val typings = structures.filter { it.typeName.value == "ConjugatedPortTyping" }
        assertEquals(2, typings.size)
        for (t in typings) {
            val ref = assertIs<AsmReference>(t.prop("conjugatedPortDefinition"))
            assertSame(conjugated, ref.value, "'~FuelPort' refers to ${ref.value}")
        }
    }
}
