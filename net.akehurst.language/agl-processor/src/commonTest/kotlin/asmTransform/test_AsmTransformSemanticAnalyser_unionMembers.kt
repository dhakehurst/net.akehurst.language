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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The members of a union made for a choice rule are distinct (e.g. three leaf options are one member 'String'),
 * the transformation rule of the choice rule maps each option to its member.
 */
class test_AsmTransformSemanticAnalyser_unionMembers {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                statement = 'x' value ;
                value = NAME | NUM | STR | group | pair ;
                group = '[' value ']' ;
                pair = '(' NAME ',' NAME ')' ;
                leaf NAME = "[a-z]+" ;
                leaf NUM = "[0-9]+" ;
                leaf STR = "'[^']*'" ;
            }
        """.trimIndent()
    }

    @Test
    fun generated_union_has_distinct_members_and_rule_maps_options() {
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!

        val value = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.Value"))
        assertTrue(value is UnionType, "Value: $value")
        assertEquals(listOf("String", "Group", "Pair"), value.alternatives.map { it.typeName.value })
        val trr = proc.targetTransformRuleSet.findAllRuleForGrammarRuleOrNull(GrammarRuleName("value"))!!
        assertEquals(listOf(0, 0, 0, 1, 2), trr.unionMemberIndexByOption)

        listOf("x a", "x 1", "x 'a'", "x [a]", "x (a, b)").forEach { sentence ->
            val res = proc.process(sentence)
            assertTrue(res.allIssues.errors.isEmpty(), "$sentence: ${res.allIssues}")
        }
    }

    @Test
    fun written_union_rule_maps_options() {
        val types = """
            #override-default-types
            namespace test.Test
              import std
              union V = String | Group | Pair
        """.trimIndent()
        val transform = """
            #override-default-transform
            namespace test
            asm-transform Test {
                value: child[0] as V
            }
        """.trimIndent()
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(transform))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        val trr = proc.targetTransformRuleSet.findAllRuleForGrammarRuleOrNull(GrammarRuleName("value"))!!
        assertEquals(listOf(0, 0, 0, 1, 2), trr.unionMemberIndexByOption)
        listOf("x a", "x 1", "x 'a'", "x [a]", "x (a, b)").forEach { sentence ->
            val res = proc.process(sentence)
            assertTrue(res.allIssues.errors.isEmpty(), "$sentence: ${res.allIssues}")
        }
    }

    @Test
    fun written_union_rule_option_not_a_member_is_error() {
        val types = """
            #override-default-types
            namespace test.Test
              import std
              union V = String | Pair
        """.trimIndent()
        val transform = """
            #override-default-transform
            namespace test
            asm-transform Test {
                value: child[0] as V
            }
        """.trimIndent()
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(transform))
        // the transform definition is analysed when the processor first uses it, its issues are in the result
        val res = pr.processor!!.process("x a")
        val errors = res.allIssues.errors.map { it.message }
        assertTrue(
            errors.any { it.contains("Option 3 of rule 'value' has type 'test.Test.Group', which is not a member of union 'test.Test.V'") },
            res.allIssues.toString()
        )
    }

    @Test
    fun written_union_rule_option_conforming_to_the_union_is_not_an_error() {
        // option 3 has the union GP of some members, option 4 has the union V itself: both give values of V
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                statement = 'x' value ;
                value = NAME | NUM | STR | compound | nested ;
                compound = group | pair ;
                nested = '<' value '>' ;
                group = '[' value ']' ;
                pair = '(' NAME ',' NAME ')' ;
                leaf NAME = "[a-z]+" ;
                leaf NUM = "[0-9]+" ;
                leaf STR = "'[^']*'" ;
            }
        """.trimIndent()
        val types = """
            #override-default-types
            namespace test.Test
              import std
              union V = String | Group | Pair
              union GP = Group | Pair
        """.trimIndent()
        val transform = """
            #override-default-transform
            namespace test
            asm-transform Test {
                value: child[0] as V
                compound: child[0] as GP
                nested: child[1] as V
            }
        """.trimIndent()
        val pr = Agl.processorFromStringSimple(GrammarString(grammar), typeStr = TypesString(types), transformStr = AsmTransformString(transform))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        listOf("x a", "x 1", "x [a]", "x (a, b)", "x <a>", "x <(a, b)>").forEach { sentence ->
            val res = proc.process(sentence)
            assertTrue(res.allIssues.errors.isEmpty(), "$sentence: ${res.allIssues}")
        }
    }
}
