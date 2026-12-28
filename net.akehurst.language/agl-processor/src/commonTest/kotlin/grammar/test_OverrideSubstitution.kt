/*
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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.grammar.api.GrammarRuleName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 'override r == B.r' is the rule B.r itself, so equal substitutions reached through two bases are no conflict (DP28, V3) */
class test_OverrideSubstitution {

    private companion object {
        const val AB = "grammar A { S = R ; R = 'a' ; }\ngrammar B : A { override R = 'b' ; }\n"
    }

    @Test
    fun two_equal_substitutions_in_a_diamond() {
        val g = AB + """
            grammar X : A, B { #defaultGoalRule: S override R == B.R ; }
            grammar Y : A, B { #defaultGoalRule: S override R == B.R ; }
            grammar Z : X, Y { #defaultGoalRule: S }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString("namespace t\n$g"))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        assertTrue(proc.parse("b").issues.errors.isEmpty())
        assertTrue(proc.parse("a").issues.errors.isNotEmpty())
        // '==' keeps the type of the rule it takes
        assertEquals("t.B.R", proc.transformDomain.findTypeForGrammarRuleOrNull(QualifiedName("t.Z"), GrammarRuleName("R"))!!.resolvedDefinition.qualifiedName.value)
    }

    @Test
    fun substitution_and_the_rule_it_takes() {
        val g = AB + """
            grammar X : A, B { #defaultGoalRule: S override R == B.R ; }
            grammar Z : X, B { #defaultGoalRule: S }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString("namespace t\n$g"))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.processor!!.parse("b").issues.errors.isEmpty())
    }

    @Test
    fun different_substitutions_conflict() {
        val g = AB + """
            grammar X : A, B { #defaultGoalRule: S override R == A.R ; }
            grammar Y : A, B { #defaultGoalRule: S override R == B.R ; }
            grammar Z : X, Y { #defaultGoalRule: S }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString("namespace t\n$g"))
        assertTrue(res.issues.errors.any { it.code == AglGrammarIssues.GRM_015_DUPLICATE_RULE.code }, res.issues.toString())
    }
}
