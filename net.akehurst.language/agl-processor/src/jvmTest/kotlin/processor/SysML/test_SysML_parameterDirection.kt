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
import net.akehurst.language.agl.processor.KerML.KerML_metamodel
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmEnumLiteral
import net.akehurst.language.asm.api.AsmStructure
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The SysML / KerML transforms set the direction of the owned parameter of a ParameterMembership
 * (KerML validateParameterMembershipParameterDirection: ownedMemberParameter.direction = parameterDirection(),
 * 'in', and 'out' for a ReturnParameterMembership), which the BNF does not assign.
 * Without it the feature is not a directed feature, so not a parameter (e.g. AcceptActionUsage::payloadParameter is empty).
 * Also: the succession of an entry transition ('entry; then a;') is a SuccessionAsUsage.
 */
class test_SysML_parameterDirection {

    private companion object {
        val TEXT = """
            package S {
                attribute def Go;
                state def M {
                    entry; then a;
                    state a;
                    state b;
                    transition a_to_b first a accept Go then b;
                }
                calc def C { return r; }
                part p {
                    attribute v = C(1);
                    attribute w = v.x.y;
                }
            }
        """.trimIndent()

        val PARAMETER_MEMBERSHIPS = setOf("ParameterMembership", "ActorMembership", "SubjectMembership", "StakeholderMembership", "ReturnParameterMembership")

        /** (membership type, type of its owned element, direction of that element) of each parameter membership and feature membership */
        fun parameterDirections(language: String, variant: String, version: String, text: String): List<Triple<String, String, String?>> {
            val dir = File("../language-repository/languages/$language/$version/languages/$variant")
            // a SysML metamodel variant without types of its own ('std-metamodel', and 'agl-metamodel' of v2.0): they come with the KerML references that its references extend
            val res = when {
                "SysML" == language && File(dir, "types.agl-typ").exists().not() -> KerML_metamodel.sysmlProcessor(version, variant)
                else -> Agl.processorFromStringSimple(
                    GrammarString(File(dir, "grammar.agl-grm").readText()),
                    typeStr = TypesString(File(dir, "types.agl-typ").readText()),
                    transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
                )
            }
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val r = res.processor!!.process(text, Agl.options { semanticAnalysis { enabled(false) } })
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            val found = mutableListOf<Triple<String, String, String?>>()
            val seen = mutableSetOf<Any>()
            fun prop(s: AsmStructure, name: String) = s.property.entries.firstOrNull { it.key.value == name }?.value
            fun elements(v: Any?): List<Any?> = when (v) {
                is AsmCollection -> v.elements.toList()
                is Iterable<*> -> v.toList()
                else -> emptyList()
            }
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        if (!seen.add(v)) return
                        if (v.typeName.value in PARAMETER_MEMBERSHIPS || v.typeName.value == "FeatureMembership") {
                            elements(prop(v, "ownedRelatedElement")?.value).filterIsInstance<AsmStructure>().forEach { p ->
                                val d = prop(p, "direction")?.value
                                found.add(Triple(v.typeName.value, p.typeName.value, (d as? AsmEnumLiteral)?.literal))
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
    }

    private fun check(variant: String, version: String) {
        val all = parameterDirections("SysML", variant, version, TEXT)
        // 'entry; then a;' is a SuccessionAsUsage (SysML 8.2.2.18.1 TargetSuccession, SPEC_ISSUES), owned by a FeatureMembership of the state definition
        val entrySuccessions = all.filter { it.first == "FeatureMembership" && it.second.startsWith("Succession") }
        assertEquals(listOf("SuccessionAsUsage"), entrySuccessions.map { it.second }, "all: $all")
        val found = all.filter { it.first in PARAMETER_MEMBERSHIPS }
        // the payload parameter of 'accept Go'
        assertTrue(found.any { it.first == "ParameterMembership" && it.second == "ReferenceUsage" }, "all: $found")
        // the return parameter of C
        assertTrue(found.any { it.first == "ReturnParameterMembership" }, "all: $found")
        // the arguments of 'C(1)' and of the feature chain 'v.x.y'
        assertTrue(found.count { it.first == "ParameterMembership" && it.second == "Feature" } >= 3, "all: $found")
        val wrong = found.filter { it.third != if (it.first == "ReturnParameterMembership") "out" else "in" }
        assertEquals(emptyList(), wrong, "all: $found")
    }

    @Test
    fun v2_0_agl_metamodel() = check("agl-metamodel", "v2.0_2026-04")

    @Test
    fun v2_0_std_metamodel() = check("std-metamodel", "v2.0_2026-04")

    @Test
    fun v2_1_agl_metamodel() = check("agl-metamodel", "v2.1_2026-09")

    @Test
    fun v2_1_std_metamodel() = check("std-metamodel", "v2.1_2026-09")
}
