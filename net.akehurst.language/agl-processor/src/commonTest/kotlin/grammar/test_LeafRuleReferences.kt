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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.issues.api.LanguageIssueKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A leaf rule may reference other rules, leaf or not. The referenced rule is inlined into the leaf as text:
 * no skip between its parts and no node for it in the tree. The same rule used from a normal rule keeps its own meaning.
 */
class test_LeafRuleReferences {

    @Test
    fun leaf_references_non_leaf_rule_is_inlined_as_text() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = X | T ;
                T = '(' r 'c' ')' ;
                leaf X = r 'c' ;
                r = 'a' 'b' ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr, Agl.configuration { defaultGoalRuleName("S") })
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!

        val r1 = proc.parse("abc")
        assertTrue(r1.issues.errors.isEmpty(), r1.issues.toString())
        assertEquals(proc.spptParser.parse("S { X : 'abc' }").toStringAll, r1.sppt?.toStringAll)

        // inside the leaf there is no skip
        val r2 = proc.parse("a b c")
        assertTrue(r2.issues.errors.isNotEmpty(), "'a b c' should not parse as X")

        // used from a normal rule, r keeps its node and skip is allowed
        val r3 = proc.parse("( a b c )")
        assertTrue(r3.issues.errors.isEmpty(), r3.issues.toString())
        assertEquals(proc.spptParser.parse("S { T { '(' WS : ' ' r { 'a' WS : ' ' 'b' WS : ' ' } 'c' WS : ' ' ')' } }").toStringAll, r3.sppt?.toStringAll)
    }

    @Test
    fun rule_used_only_inside_leaves_is_text_only() {
        // DP30a: D (and E, used only by D) is used only inside the leaf L: no parser rule and no generated type, still checked
        val grammarStr = """
            namespace test
            grammar Test {
                S = L ;
                leaf L = D '.' D ;
                D = E ;
                E = "[0-9]+" ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr)
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        assertEquals(setOf("D", "E"), proc.targetGrammar!!.allResolvedTextOnlyRuleName.map { it.value }.toSet())
        assertEquals(proc.spptParser.parse("S { L : '1.2' }").toStringAll, proc.parse("1.2").sppt?.toStringAll)
        assertTrue(proc.parse("1", Agl.parseOptions { goalRuleName("D") }).issues.errors.isNotEmpty(), "D has no parser rule")
        assertEquals(null, proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.D")))
        assertEquals(null, proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.E")))
        assertNotNull(proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.S")))
    }

    @Test
    fun rule_used_inside_a_leaf_and_elsewhere_is_a_rule() {
        // DP30a: D is also used by S, so it keeps its parser rule and its type
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = L D ;
                leaf L = D '.' D ;
                D = "[0-9]+" ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr)
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        assertEquals(emptySet(), proc.targetGrammar!!.allResolvedTextOnlyRuleName)
        assertTrue(proc.parse("1.2 3").issues.errors.isEmpty())
        assertNotNull(proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.D")))
    }

    @Test
    fun rule_used_only_inside_leaves_is_still_checked() {
        // DP30a: a text-only rule is still checked, e.g. a reference to a missing rule
        val grammarStr = """
            namespace test
            grammar Test {
                S = L ;
                leaf L = D '.' D ;
                D = Missing ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr)
        assertTrue(pr.issues.errors.isNotEmpty(), "a reference to a missing rule inside a text-only rule is an error")
    }

    @Test
    fun leaf_referencing_itself_is_an_error() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = X ;
                leaf X = 'a' X? ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr, Agl.configuration { defaultGoalRuleName("S") })
        val errors = pr.issues.errors
        assertEquals(1, errors.size, pr.issues.toString())
        assertEquals(LanguageIssueKind.ERROR, errors.first().kind)
        assertTrue(errors.first().message.startsWith("Leaf rule 'X' references itself"), errors.first().message)
    }

    @Test
    fun leaf_referencing_itself_through_a_non_leaf_rule_is_an_error() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = X ;
                leaf X = 'a' y ;
                y = X? 'b' ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr, Agl.configuration { defaultGoalRuleName("S") })
        val errors = pr.issues.errors
        assertEquals(1, errors.size, pr.issues.toString())
        assertTrue(errors.first().message.startsWith("Leaf rule 'X' references itself (X -> y -> X)"), errors.first().message)
    }

    @Test
    fun leaf_uses_overridden_version_of_referenced_rule() {
        val grammarStr = """
            namespace test
            grammar Base {
                S = X ;
                leaf X = r 'c' ;
                r = 'a' ;
            }
            grammar Extended : Base {
                override r = 'b' ;
            }
        """.trimIndent()
        val pr1 = Agl.processorFromString<Any, Any>(grammarStr, Agl.configuration { targetGrammarName("Base"); defaultGoalRuleName("S") })
        assertTrue(pr1.issues.errors.isEmpty(), pr1.issues.toString())
        assertTrue(pr1.processor!!.parse("ac").issues.errors.isEmpty())
        assertTrue(pr1.processor!!.parse("bc").issues.errors.isNotEmpty())

        val pr2 = Agl.processorFromString<Any, Any>(grammarStr, Agl.configuration { targetGrammarName("Extended"); defaultGoalRuleName("S") })
        assertTrue(pr2.issues.errors.isEmpty(), pr2.issues.toString())
        assertNotNull(pr2.processor)
        val r = pr2.processor!!.parse("bc")
        assertTrue(r.issues.errors.isEmpty(), r.issues.toString())
        assertTrue(pr2.processor!!.parse("ac").issues.errors.isNotEmpty())
    }

    @Test
    fun leaf_referencing_a_rule_that_references_itself_is_an_error() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = X ;
                leaf X = 'a' y ;
                y = 'b' z? ;
                z = y ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr, Agl.configuration { defaultGoalRuleName("S") })
        val errors = pr.issues.errors
        assertEquals(1, errors.size, pr.issues.toString())
        assertTrue(errors.first().message.startsWith("Leaf rule 'X' references rule 'y', which references itself (X -> y -> z -> y)"), errors.first().message)
    }

    @Test
    fun override_closing_a_cycle_through_an_inherited_leaf_is_an_error_in_the_extending_grammar() {
        val grammarStr = """
            namespace test
            grammar Base {
                S = X ;
                leaf X = 'a' r ;
                r = 'b' ;
            }
            grammar Extended : Base {
                override r = X? 'c' ;
            }
        """.trimIndent()
        val pr = Agl.processorFromString<Any, Any>(grammarStr, Agl.configuration { targetGrammarName("Extended"); defaultGoalRuleName("S") })
        val errors = pr.issues.errors
        assertEquals(1, errors.size, pr.issues.toString())
        assertEquals(8, errors.first().location?.line, pr.issues.toString())
        assertTrue(errors.first().message.startsWith("Leaf rule 'X' references itself (X -> r -> X)"), errors.first().message)
    }
}
