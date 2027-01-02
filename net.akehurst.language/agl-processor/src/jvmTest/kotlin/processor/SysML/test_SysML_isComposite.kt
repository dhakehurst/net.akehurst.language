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
import net.akehurst.language.asm.api.AsmStructure
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The SysML transforms set the stored Usage::isComposite (isReference = not isComposite is derived), BT4-BT7 (David 2026-12-11):
 * from the text ('ref', a direction, 'end') and the kind of usage, and by the owner (modify clauses) where the owner decides
 * (attributes, ports, packages, end features and parameters).
 */
class test_SysML_isComposite {

    private companion object {
        val TEXT = """
            package P {
                part top;
                part def A {
                    port p1;
                    ref port p2;
                    attribute a1;
                    part q;
                    ref part r;
                    in item i;
                    action act;
                    perform action pa;
                    part pq { port pp; }
                }
                port def PD {
                    port np;
                    ref port rp;
                    part pp;
                }
                attribute def AD {
                    part y;
                }
            }
        """.trimIndent()

        // declaredName -> isComposite
        val EXPECTED = mapOf(
            "top" to false,   // no featuring type (in a package)
            "p1" to false, "p2" to false, // a port outside a port definition / usage
            "a1" to false,    // an attribute
            "q" to true, "r" to false, "i" to false, "act" to true, "pa" to false, // composite unless 'ref', directed, or an event occurrence
            "pq" to true, "pp" to false, // pp: a port in a part usage ('pp' in PD: a part in a port definition, also false)
            "np" to true, "rp" to false,  // in a port definition: a port is composite unless 'ref', other usages are referential
            "y" to false,     // in an attribute definition
        )

        fun isCompositeByName(variant: String, version: String): Map<String, Any?> {
            val dir = File("../language-repository/languages/SysML/$version/languages/$variant")
            // a metamodel variant without types of its own ('std-metamodel', and 'agl-metamodel' of v2.0): they come with the KerML references that its references extend
            val res = when {
                File(dir, "types.agl-typ").exists().not() -> KerML_metamodel.sysmlProcessor(version, variant)
                else -> Agl.processorFromStringSimple(
                    GrammarString(File(dir, "grammar.agl-grm").readText()),
                    typeStr = TypesString(File(dir, "types.agl-typ").readText()),
                    transformStr = AsmTransformString(File(dir, "transform.agl-trf").readText()),
                )
            }
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val r = res.processor!!.process(TEXT, Agl.options { semanticAnalysis { enabled(false) } })
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            val found = mutableMapOf<String, Any?>()
            val seen = mutableSetOf<Any>()
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        if (!seen.add(v)) return
                        val name = v.property.entries.firstOrNull { it.key.value == "declaredName" }?.value?.value?.toString()?.removeSurrounding("'")
                        val ic = v.property.entries.firstOrNull { it.key.value == "isComposite" }
                        if (null != name && null != ic) found[name] = ic.value.value.toString().toBooleanStrictOrNull()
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
        val found = isCompositeByName(variant, version)
        assertEquals(EXPECTED, EXPECTED.keys.associateWith { found[it] }, "all: $found")
    }

    @Test
    fun v2_1_agl_metamodel() = check("agl-metamodel", "v2.1_2026-09")

    @Test
    fun v2_1_std_metamodel() = check("std-metamodel", "v2.1_2026-09")

    @Test
    fun v2_0_agl_metamodel() = check("agl-metamodel", "v2.0_2026-04")

    @Test
    fun v2_0_std_metamodel() = check("std-metamodel", "v2.0_2026-04")
}
