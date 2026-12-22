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

package net.akehurst.language.agl.grammar.style

import net.akehurst.language.agl.Agl
import net.akehurst.language.style.api.AglStyleSelector
import net.akehurst.language.style.api.AglStyleTagRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * semantic selectors: 'type T', 'identify T', 'refers-to T'.
 * 'type', 'identify' and 'refers-to' alone are still rule names.
 */
class test_AglStyle_semanticSelectors {

    /** each selector as '<class>(<as written>)' */
    private fun selectorsOf(rule: String): List<String> {
        val res = Agl.registry.agl.style.processor!!.process("namespace n\nstyles X {\n  $rule\n}")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        return (res.asm!!.allDefinitions.single().rules.single() as AglStyleTagRule).selector.map { desc(it) }
    }

    private fun desc(sel: AglStyleSelector) = "${sel::class.simpleName}(${sel.asString()})"

    private fun roundTrip(rule: String) {
        val res = Agl.registry.agl.style.processor!!.process("namespace n\nstyles X {\n  $rule\n}")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val again = Agl.registry.agl.style.processor!!.process(res.asm!!.asString())
        assertTrue(again.allIssues.errors.isEmpty(), again.allIssues.toString())
        assertEquals(res.asm!!.asString(), again.asm!!.asString())
    }

    @Test
    fun type() = assertEquals(listOf("AglStyleSemanticSelector(type Definition)"), selectorsOf("type Definition { foreground: blue; }"))

    @Test
    fun identify_qualified() = assertEquals(listOf("AglStyleSemanticSelector(identify a.b.PartDefinition)"), selectorsOf("identify a.b.PartDefinition { font-weight: bold; }"))

    @Test
    fun refers_to() = assertEquals(listOf("AglStyleSemanticSelector(refers-to Definition)"), selectorsOf("refers-to Definition { foreground: green; }"))

    @Test
    fun keywords_alone_are_rule_names() = assertEquals(
        listOf(
            "AglStyleRuleSelector(type)",
            "AglStyleRuleSelector(identify)"
        ),
        // EP48: 'refers-to' alone is not a rule name (identifiers have no '-')
        selectorsOf("type, identify { foreground: red; }")
    )

    @Test
    fun type_named_like_a_keyword() = assertEquals(listOf("AglStyleSemanticSelector(type type)"), selectorsOf("type type { foreground: red; }"))

    @Test
    fun mixed_list() = assertEquals(
        listOf(
            "AglStyleSemanticSelector(refers-to Def)",
            "AglStyleRuleSelector(type)",
            "AglStyleRuleSelector(NAME)",
            "AglStyleTerminalSelector('if')"
        ),
        selectorsOf("refers-to Def, type, NAME, 'if' { foreground: red; }")
    )

    @Test
    fun asString_round_trip() = roundTrip("type Def, identify a.Def, refers-to Def { foreground: red; }")
}
