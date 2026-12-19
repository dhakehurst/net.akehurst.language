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
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * In the agl-metamodel transforms a FeatureReference is a name or a feature chain; the rules that choose between a Membership (a name)
 * and an OwningMembership (a chain) decide by structure (the FeatureReference owns a chain Feature), not by reading '&general',
 * which is $nothing for an unresolved name of a Kotlin object. Unresolved names (semantic analysis off) never give
 * an OwningMembership or a FeatureValue that owns nothing.
 */
class test_SysML_agl_metamodel_featureReference {

    private companion object {
        val TEXTS = listOf(
            "package T { state def S { state a; state b; transition t first a then b; } }",
            "package T { state def S { state a; state b; transition t first a accept X then b; } }",
            "package T { calc def F { in x; } part def P { attribute a; attribute c = F(a); } }",
            "package T { part def Q { attribute x; } part def P { part q : Q; attribute b; constraint c { q.x >= b } } }",
            "package T { part def Q { attribute x; } part def P { part q : Q; attribute b; constraint c { q.x.y >= b } } }",
            "package T { state def S { state a; state b; transition t first a.b then b; } }",
        )
        val OWNS_ONE = setOf("OwningMembership", "FeatureValue")

        fun emptyOwners(variant: String, version: String, text: String): List<String> {
            val dir = File("../language-repository/languages/SysML/$version/languages/$variant")
            val res = Agl.processorFromStringSimple(
                GrammarString(File(dir, "grammar.agl-grm").readText()),
                typeStr = TypesString(File(dir, "types.agl-typ").readText()),
                transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
            )
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val r = res.processor!!.process(text, Agl.options { semanticAnalysis { enabled(false) } })
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            val found = mutableListOf<String>()
            val seen = mutableSetOf<Any>()
            fun walk(v: Any?, owner: String) {
                when (v) {
                    is AsmStructure -> {
                        if (!seen.add(v)) return
                        val tn = v.typeName.value
                        if (tn in OWNS_ONE) {
                            val ore = v.property.entries.firstOrNull { it.key.value == "ownedRelatedElement" }?.value?.value
                            val empty = when (ore) {
                                null -> true
                                is AsmCollection -> ore.elements.isEmpty()
                                else -> false
                            }
                            if (empty) found.add("$tn in $owner")
                        }
                        v.property.values.filter { it.isReference.not() }.forEach { walk(it.value, tn) }
                    }

                    is AsmCollection -> v.elements.forEach { walk(it, owner) }
                    is Iterable<*> -> v.forEach { walk(it, owner) }
                    else -> Unit
                }
            }
            r.asm!!.root.forEach { walk(it, "root") }
            return found
        }
    }

    private fun check(version: String) {
        val all = TEXTS.associateWith { emptyOwners("agl-metamodel", version, it) }.filterValues { it.isNotEmpty() }
        assertEquals(emptyMap(), all)
    }

    @Test
    fun v2_0() = check("v2.0_2026-04")

    @Test
    fun v2_1() = check("v2.1_2026-09")

    // ---- CN9 (David 18 Dec 2026): a specialization written as a feature chain has the chain Feature as its general ----

    /** each Specialization (of the given type names) that owns a chain Feature: whether its general refers to that same Feature */
    private fun chainGenerals(version: String, text: String, typeNames: Set<String>): List<Boolean> {
        val dir = File("../language-repository/languages/SysML/$version/languages/agl-metamodel")
        val res = Agl.processorFromStringSimple(
            GrammarString(File(dir, "grammar.agl-grm").readText()),
            typeStr = TypesString(File(dir, "types.agl-typ").readText()),
            transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process(text, Agl.options { semanticAnalysis { enabled(false) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val found = mutableListOf<Boolean>()
        val seen = mutableSetOf<Any>()
        fun walk(v: Any?) {
            when (v) {
                is AsmStructure -> {
                    if (!seen.add(v)) return
                    if (v.typeName.value in typeNames) {
                        val ore = v.property.entries.firstOrNull { it.key.value == "ownedRelatedElement" }?.value?.value
                        val owned = when (ore) {
                            is AsmCollection -> ore.elements.toList()
                            is Iterable<*> -> ore.toList()
                            else -> emptyList()
                        }
                        if (owned.isNotEmpty()) {
                            val g = v.property.entries.firstOrNull { it.key.value == "general" }?.value?.value
                            found.add(g is AsmReference && g.value === owned.first())
                        }
                    }
                    v.property.values.filter { it.isReference.not() }.forEach { walk(it.value) }
                }

                is AsmCollection -> v.elements.forEach { walk(it) }
                is Iterable<*> -> v.forEach { walk(it) }
                else -> Unit
            }
        }
        r.asm!!.root.forEach { walk(it) }
        return found
    }

    private val chainTexts = mapOf(
        // connection ends (ReferenceSubsetting, OwnedReferenceSubsetting)
        "package T { part def W { part a { part b; } part c { part d; } connect a.b to c.d; } }" to setOf("ReferenceSubsetting"),
        // flow ends (FlowEndSubsetting via the flow end rule, chain prefix 'a.b' of 'a.b.x')
        "package T { part def W { part a { part b { out x; } } part c { part d { in y; } } flow a.b.x to c.d.y; } }" to setOf("ReferenceSubsetting"),
        // subsetting, redefinition, typing by a chain
        "package T { part def W { part a { part b; } part c :> a.b; part e :>> a.b; } }" to setOf("Subsetting", "Redefinition"),
    )

    private fun checkChains(version: String) {
        chainTexts.forEach { (text, types) ->
            val found = chainGenerals(version, text, types)
            assertTrue(found.isNotEmpty(), "no chain found in: $text")
            assertTrue(found.all { it }, "general is not the owned chain Feature in: $text ($found)")
        }
    }

    // ---- CN11 (David 19 Dec 2026): the PortConjugation of a PortDefinition's ConjugatedPortDefinition has that PortDefinition as its originalPortDefinition ----

    private fun checkOriginalPortDefinition(version: String) {
        val dir = File("../language-repository/languages/SysML/$version/languages/agl-metamodel")
        val res = Agl.processorFromStringSimple(
            GrammarString(File(dir, "grammar.agl-grm").readText()),
            typeStr = TypesString(File(dir, "types.agl-typ").readText()),
            transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("package T { port def P { out item x; } port def Q; }", Agl.options { semanticAnalysis { enabled(false) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        fun AsmStructure.prop(name: String) = this.property.entries.firstOrNull { it.key.value == name }?.value?.value
        fun elementsOf(v: Any?): List<Any?> = when (v) {
            is AsmCollection -> v.elements.toList()
            is Iterable<*> -> v.toList()
            else -> emptyList()
        }
        val pkg = elementsOf((r.asm!!.root.single() as AsmStructure).prop("ownedRelationship")).flatMap { elementsOf((it as AsmStructure).prop("ownedRelatedElement")) }.single() as AsmStructure
        val portDefs = elementsOf(pkg.prop("ownedRelationship")).flatMap { elementsOf((it as AsmStructure).prop("ownedRelatedElement")) }.map { it as AsmStructure }
        assertEquals(2, portDefs.size)
        for (pd in portDefs) {
            val conjugated = elementsOf(pd.prop("ownedRelationship")).flatMap { elementsOf((it as AsmStructure).prop("ownedRelatedElement")) }
                .map { it as AsmStructure }.single { it.typeName.value == "ConjugatedPortDefinition" }
            val conjugation = elementsOf(conjugated.prop("ownedRelationship")).single() as AsmStructure
            val ref = conjugation.prop("originalPortDefinition")
            assertTrue(ref is AsmReference && ref.value === pd, "originalPortDefinition of the conjugation of ${pd.prop("declaredName")} is $ref")
        }
    }

    @Test
    fun original_port_definition_v2_0() = checkOriginalPortDefinition("v2.0_2026-04")

    @Test
    fun original_port_definition_v2_1() = checkOriginalPortDefinition("v2.1_2026-09")

    @Test
    fun chain_general_v2_0() = checkChains("v2.0_2026-04")

    @Test
    fun chain_general_v2_1() = checkChains("v2.1_2026-09")
}
