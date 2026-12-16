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
}
