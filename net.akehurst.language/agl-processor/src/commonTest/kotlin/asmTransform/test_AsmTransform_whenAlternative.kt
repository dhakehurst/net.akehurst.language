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
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.issues.api.LanguageIssueKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP52 (David 2026-12-10): 'when (X.$alternative) { k -> e }' types 'X.child[i]' in 'e' from alternative k of the choice X
 * ('when ($alternative)' for the choice of the rule itself). A 'k' that is not an alternative is an ERROR.
 * EP69 (David 2026-12-18): so does a condition 'X.$alternative == k', also as an operand of 'and': 'when { X.$alternative == k -> e }'.
 */
class test_AsmTransform_whenAlternative {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = 'item' NAME ( named | 'unnamed' ) ;
                decl = named | unnamed ;
                named = 'named' NAME ;
                unnamed = 'unnamed' ;
                leaf NAME = "[A-Z][a-z]*" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Unit {
                cmp var item: List<Item>
              }
              data Item {
                cmp var name: String
                cmp var label: String?
                cmp var flag: Boolean?
              }
              data Named {
                cmp var name: String
              }
              data Unnamed {
              }
        """.trimIndent()

        fun transform(itemBody: String, declBody: String = "label := \$nothing") = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { item := children }
                item: Item() { name := child[1]  $itemBody }
                decl: Item() { name := 'decl'  $declBody }
                named: Named() { name := child[1] }
                unnamed: Unnamed() { }
            }
        """.trimIndent()

        fun issues(itemBody: String, declBody: String = "label := \$nothing"): List<Pair<LanguageIssueKind, String>> {
            val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
            val res = AsmTransformDomainDefault.fromString(
                contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
                AsmTransformString(transform(itemBody, declBody))
            )
            return res.allIssues.map { Pair(it.kind, it.message) }
        }
    }

    @Test
    fun narrowed_child__typed_from_alternative() {
        // alternative 0 is 'named': child[2].child[0] is a Named, its 'name' is a String, given to the Boolean 'flag' (EP45 error)
        val iss = issues("flag := when (child[2].\$alternative) { 0 -> child[2].child[0].name  else -> \$nothing }")
        assertEquals(1, iss.size, iss.toString())
        assertTrue(iss[0].first == LanguageIssueKind.ERROR && iss[0].second.contains("'flag'") && iss[0].second.contains("std.String"), iss.toString())
    }

    @Test
    fun narrowed_child__conforming__no_issue() {
        assertEquals(emptyList(), issues("label := when (child[2].\$alternative) { 0 -> child[2].child[0].name  else -> \$nothing }"))
    }

    @Test
    fun condition__narrowed() {
        // EP69 (David 2026-12-18): a condition 'X.$alternative == k' narrows X in its option as the subject form does
        val iss = issues("flag := when { child[2].\$alternative == 0 -> child[2].child[0].name  else -> \$nothing }")
        assertEquals(1, iss.size, iss.toString())
        assertTrue(iss[0].first == LanguageIssueKind.ERROR && iss[0].second.contains("'flag'") && iss[0].second.contains("std.String"), iss.toString())
    }

    @Test
    fun condition__conforming__no_issue() {
        assertEquals(emptyList(), issues("label := when { child[2].\$alternative == 0 -> child[2].child[0].name  else -> \$nothing }"))
    }

    @Test
    fun condition__literal_first__narrowed() {
        val iss = issues("flag := when { 0 == child[2].\$alternative -> child[2].child[0].name  else -> \$nothing }")
        assertEquals(1, iss.size, iss.toString())
        assertTrue(iss[0].first == LanguageIssueKind.ERROR && iss[0].second.contains("'flag'"), iss.toString())
    }

    @Test
    fun condition__operand_of_and__narrowed() {
        val iss = issues("flag := when { child[1] != \$nothing and child[2].\$alternative == 0 -> child[2].child[0].name  else -> \$nothing }")
        assertEquals(1, iss.size, iss.toString())
        assertTrue(iss[0].first == LanguageIssueKind.ERROR && iss[0].second.contains("'flag'"), iss.toString())
    }

    @Test
    fun condition__or__not_narrowed() {
        // 'or' does not say which alternative: child[2].child[0] is one of the alternatives (no common type), nothing to check
        assertEquals(emptyList(), issues("flag := when { child[2].\$alternative == 0 or child[1] == 'A' -> child[2].child[0].name  else -> \$nothing }"))
    }

    @Test
    fun condition__other_alternative() {
        // alternative 1 is 'unnamed' (a leaf): no 'name'
        assertEquals(emptyList(), issues("label := when { child[2].\$alternative == 0 -> child[2].child[0].name  child[2].\$alternative == 1 -> 'u'  else -> \$nothing }"))
    }

    @Test
    fun condition__rule_choice__narrowed_by_own_alternative() {
        val iss = issues("label := \$nothing", "flag := when { \$alternative == 0 -> child[0].name  else -> \$nothing }")
        assertEquals(1, iss.size, iss.toString())
        assertTrue(iss[0].first == LanguageIssueKind.ERROR && iss[0].second.contains("'flag'") && iss[0].second.contains("std.String"), iss.toString())
    }

    @Test
    fun condition__not_an_alternative__error() {
        val iss = issues("label := when { child[2].\$alternative == 2 -> 'x'  else -> \$nothing }")
        assertTrue(iss.any { it.first == LanguageIssueKind.ERROR && it.second.contains("'2' is not an alternative") && it.second.contains("2 alternatives (0..1)") }, iss.toString())
    }

    @Test
    fun condition__evaluation() {
        val proc = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR), typeStr = TypesString(TYPES),
            transformStr = AsmTransformString(transform("label := when { child[2].\$alternative == 0 -> child[2].child[0].name  else -> 'none' }"))
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("item A named B item C unnamed")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val actual = res.asm!!.asString()
        assertTrue(actual.contains("label := 'B'") && actual.contains("label := 'none'"), actual)
    }

    @Test
    fun rule_choice__narrowed_by_own_alternative() {
        val iss = issues("label := \$nothing", "flag := when (\$alternative) { 0 -> child[0].name  else -> \$nothing }")
        assertEquals(1, iss.size, iss.toString())
        assertTrue(iss[0].first == LanguageIssueKind.ERROR && iss[0].second.contains("'flag'") && iss[0].second.contains("std.String"), iss.toString())
    }

    @Test
    fun not_an_alternative__error() {
        val iss = issues("label := when (child[2].\$alternative) { 2 -> 'x'  else -> \$nothing }")
        assertTrue(iss.any { it.first == LanguageIssueKind.ERROR && it.second.contains("'2' is not an alternative") && it.second.contains("2 alternatives (0..1)") }, iss.toString())
    }

    @Test
    fun evaluation() {
        val proc = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR), typeStr = TypesString(TYPES),
            transformStr = AsmTransformString(transform("label := when (child[2].\$alternative) { 0 -> child[2].child[0].name  else -> 'none' }"))
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("item A named B item C unnamed")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val actual = res.asm!!.asString()
        assertTrue(actual.contains("label := 'B'") && actual.contains("label := 'none'"), actual)
    }
}
