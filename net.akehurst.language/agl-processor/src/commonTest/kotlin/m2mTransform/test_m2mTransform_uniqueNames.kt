/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformPatternRule
import net.akehurst.language.m2mTransform.api.ObjectTemplate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The M2M ASM keeps rules, domains, property templates and arguments in lists, found by name (MA1, David 19 Dec 2026).
 * Names must be unique; the semantic analyser reports duplicates, so an ASM made other than by parsing is checked too.
 */
class test_m2mTransform_uniqueNames {

    private fun errors(text: String): List<String> {
        val res = Agl.registry.agl.m2mTransform.processor!!.process(text)
        return res.allIssues.errors.map { it.message }
    }

    @Test
    fun lists_keep_written_order_and_find_by_name() {
        val res = Agl.registry.agl.m2mTransform.processor!!.process(
            """
            namespace test
            transform T(a:A, b:B) {
                relation R2 { domain a x:X { q == 1  p == 2 } domain b y:Y { } }
                relation R1 { domain a x:X { } domain b y:Y { } }
            }
            """.trimIndent()
        )
        val rs = res.asm!!.allTransformRuleSet.single()
        assertEquals(listOf("a", "b"), rs.domainParameter.map { it.name.value })
        assertEquals(listOf("R2", "R1"), rs.rule.map { it.name.value })
        val r2 = rs.findOwnedRuleOrNull(SimpleName("R2")) as M2mTransformPatternRule
        assertNotNull(rs.findAllRuleOrNull(SimpleName("R1")))
        assertEquals(listOf("a", "b"), r2.domainTemplate.map { it.domainRef.value })
        val tpl = r2.findOwnedDomainTemplateOrNull(DomainReference("a"))!!.rhs as ObjectTemplate
        assertEquals(listOf("q", "p"), tpl.propertyTemplate.map { it.propertyName.value })
        assertNotNull(tpl.findOwnedPropertyTemplateOrNull(SimpleName("p")))
    }

    @Test
    fun duplicate_rule() {
        val errs = errors(
            """
            namespace test
            transform T(a:A, b:B) {
                relation R { domain a x:X { } domain b y:Y { } }
                relation R { domain a x:X { } domain b y:Y { } }
            }
            """.trimIndent()
        )
        assertTrue(errs.any { it == "Rule 'R' is defined more than once in transform 'T'." }, errs.joinToString("\n"))
    }

    @Test
    fun duplicate_domain_parameter_and_domain_and_property_template() {
        val errs = errors(
            """
            namespace test
            transform T(a:A, a:B) {
                relation R { domain a x:X { p == 1  p == 2 } domain a y:Y { } }
            }
            """.trimIndent()
        )
        assertTrue(errs.any { it == "Domain 'a' is a parameter of transform 'T' more than once." }, errs.joinToString("\n"))
        assertTrue(errs.any { it == "In rule 'R' of transform 'T', domain 'a' is given more than once." }, errs.joinToString("\n"))
        assertTrue(errs.any { it.startsWith("In rule 'R' of transform 'T', property 'p' has more than one template") }, errs.joinToString("\n"))
    }

    @Test
    fun duplicate_pivot_and_call_arguments() {
        val errs = errors(
            """
            namespace test
            transform T(a:A, b:B) {
                relation R(n:String) {
                    pivot k:String
                    pivot k:String
                    domain a x:X { } domain b y:Y { }
                    where { relate S(n := 'a', n := 'b') { a := x  a := x  b := y } }
                }
                relation S(n:String) { domain a x:X { } domain b y:Y { } }
            }
            """.trimIndent()
        )
        assertTrue(errs.any { it == "In rule 'R' of transform 'T', pivot 'k' is declared more than once." }, errs.joinToString("\n"))
        assertTrue(errs.any { it == "In rule 'R' of transform 'T', the call of rule 'S' gives parameter 'n' more than once." }, errs.joinToString("\n"))
        assertTrue(errs.any { it == "In rule 'R' of transform 'T', the call of rule 'S' gives domain 'a' more than once." }, errs.joinToString("\n"))
    }
}
