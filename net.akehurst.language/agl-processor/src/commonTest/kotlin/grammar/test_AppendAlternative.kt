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
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 'override R +=| β': an append to a rule that is not a choice adds the inherited rule as the hidden rule 'R$base' (DP27),
 * an append to a choice splices its alternatives and keeps its kind (DP26a), and the append keeps the inherited data type
 * when every alternative is compatible with it (DP29a), otherwise it is the union of the alternatives.
 */
class test_AppendAlternative {

    private companion object {
        const val WS = "skip leaf WS = \"\\s+\" ;"

        fun processor(grammars: String): LanguageProcessor<Asm, SentenceContext> {
            val res = Agl.processorFromStringSimple(GrammarString("namespace t\n$grammars"))
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            return res.processor!!
        }

        fun rhs(proc: LanguageProcessor<Asm, SentenceContext>, rule: String): String =
            proc.targetGrammar!!.allResolvedGrammarRule.first { it.name.value == rule }.let { "${it.grammar.name.value}.${it.name.value} = ${it.rhs}" }

        fun typeName(t: TypeInstance): String = when (val d = t.resolvedDefinition) {
            is UnionType -> d.alternatives.joinToString(" | ") { typeName(it) }
            else -> t.signature(null, 0)
        }

        fun type(proc: LanguageProcessor<Asm, SentenceContext>, grammar: String, rule: String): String =
            typeName(proc.transformDomain.findTypeForGrammarRuleOrNull(QualifiedName("t.$grammar"), GrammarRuleName(rule))!!)

        fun supertypes(proc: LanguageProcessor<Asm, SentenceContext>, grammar: String, rule: String): List<String> =
            (proc.transformDomain.findTypeForGrammarRuleOrNull(QualifiedName("t.$grammar"), GrammarRuleName(rule))!!.resolvedDefinition as DataType)
                .supertypes.map { it.resolvedDefinition.qualifiedName.value }

        fun asm(proc: LanguageProcessor<Asm, SentenceContext>, sentence: String): String {
            val res = proc.process(sentence)
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            return res.asm!!.asString().replace(Regex("\\s+"), " ").trim()
        }
    }

    @Test
    fun append_to_concatenation() {
        // DP27: the inherited body is the hidden rule R$base, it has Base's type R; 'c' has no 'id', so the type is the union (DP29a)
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = 'r' ID ; leaf ID = "[a-z]+" ; }
            grammar Ext : Base { #defaultGoalRule: S override R +=| C ; C = 'c' ; }
            """
        )
        assertEquals("Ext.R = R\$base | C", rhs(proc, "R"))
        assertEquals("Ext.R\$base = 'r' ID", rhs(proc, "R\$base"))
        assertEquals("t.Base.R", type(proc, "Ext", "R\$base"))
        assertEquals("t.Base.R | t.Ext.C", type(proc, "Ext", "R"))
        assertEquals(emptyList(), supertypes(proc, "Ext", "C"))
        assertEquals("t.Ext.S() { r := t.Base.R() { id := 'x' } }", asm(proc, "r x"))
        assertEquals("t.Ext.S() { r := t.Ext.C() { } }", asm(proc, "c"))
    }

    @Test
    fun append_to_concatenation_compatible() {
        // DP29a: C has every property of Base.R, so it is a subtype and the rule keeps Base.R; S is not given a type in Ext
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = 'r' ID ; leaf ID = "[a-z]+" ; }
            grammar Ext : Base { #defaultGoalRule: S override R +=| C ; C = 'c' ID ; }
            """
        )
        assertEquals("t.Base.R", type(proc, "Ext", "R"))
        assertEquals(listOf("t.Base.R"), supertypes(proc, "Ext", "C"))
        assertEquals("t.Base.S", type(proc, "Ext", "S"))
        assertEquals("t.Base.S() { r := t.Base.R() { id := 'x' } }", asm(proc, "r x"))
        assertEquals("t.Base.S() { r := t.Ext.C() { id := 'y' } }", asm(proc, "c y"))
    }

    @Test
    fun append_to_list() {
        // DP27: 'R = X*' +=| C gives List<X> | C
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = X* ; X = 'x' ; }
            grammar Ext : Base { #defaultGoalRule: S override R +=| C ; C = 'c' ; }
            """
        )
        assertEquals("Ext.R = R\$base | C", rhs(proc, "R"))
        assertEquals("List<t.Base.X> | t.Ext.C", type(proc, "Ext", "R"))
        assertEquals("t.Ext.S() { r := List( t.Base.X() { }, t.Base.X() { } ) }", asm(proc, "x x"))
        assertEquals("t.Ext.S() { r := List() }", asm(proc, ""))
        assertEquals("t.Ext.S() { r := t.Ext.C() { } }", asm(proc, "c"))
    }

    @Test
    fun append_to_choice_splices_alternatives() {
        // DP26a: no hidden rule, the alternatives are spliced; C is compatible with Base.E (it has 'id'), so E keeps Base.E (DP29a)
        val proc = processor(
            """
            grammar Base { $WS S = E ; E = A | B ; A = 'a' ID ; B = 'b' ID ; leaf ID = "[a-z]+" ; }
            grammar Ext : Base { #defaultGoalRule: S override E +=| C ; C = 'c' ID ; }
            """
        )
        assertEquals("Ext.E = A | B | C", rhs(proc, "E"))
        assertTrue(proc.targetGrammar!!.allResolvedGrammarRule.none { it.name.value == "E\$base" })
        assertEquals("t.Base.E", type(proc, "Ext", "E"))
        assertEquals(listOf("t.Base.E"), supertypes(proc, "Ext", "C"))
        assertEquals("t.Base.S", type(proc, "Ext", "S"))
        assertEquals("t.Base.S() { e := t.Ext.C() { id := 'x' } }", asm(proc, "c x"))
    }

    @Test
    fun append_to_choice_incompatible() {
        // DP29a: C has no 'id', so it is not a subtype of Base.E, E is the union and S gets a type in Ext (EP30/EP31)
        val proc = processor(
            """
            grammar Base { $WS S = E ; E = A | B ; A = 'a' ID ; B = 'b' ID ; leaf ID = "[a-z]+" ; }
            grammar Ext : Base { #defaultGoalRule: S override E +=| C ; C = 'c' ; }
            """
        )
        assertEquals("t.Base.A | t.Base.B | t.Ext.C", type(proc, "Ext", "E"))
        assertEquals(emptyList(), supertypes(proc, "Ext", "C"))
        assertEquals("t.Ext.S", type(proc, "Ext", "S"))
        assertEquals("t.Ext.S() { e := t.Ext.C() { } }", asm(proc, "c"))
    }

    @Test
    fun append_keeps_ambiguous_choice() {
        // DP26a: 'A || B' +=| C gives 'A || B || C'
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = A || B ; A = 'a' ; B = 'b' ; }
            grammar Ext : Base { #defaultGoalRule: S override R +=| C ; C = 'c' ; }
            """
        )
        assertEquals("Ext.R = A || B || C", rhs(proc, "R"))
        // DP49: an '||' rule gives an Ambiguity; its type is not a data type, so the append has its own type and S gets one too (DP29a cascade)
        assertEquals("t.Ext.S() { r := Ambiguity(alternative := List(t.Base.A() { })) { } }", asm(proc, "a"))
        assertEquals("t.Ext.S() { r := Ambiguity(alternative := List(t.Ext.C() { })) { } }", asm(proc, "c"))
    }

    @Test
    fun second_append_keeps_base_and_first_append() {
        // DP27: the second append splices Ext.R's alternatives, so R$base and C stay
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = 'r' ID ; leaf ID = "[a-z]+" ; }
            grammar Ext : Base { #defaultGoalRule: S override R +=| C ; C = 'c' ; }
            grammar Ext2 : Ext { #defaultGoalRule: S override R +=| D ; D = 'd' ; }
            """
        )
        assertEquals("Ext2.R = R\$base | C | D", rhs(proc, "R"))
        assertEquals("Ext.R\$base = 'r' ID", rhs(proc, "R\$base"))
        assertEquals("t.Base.R | t.Ext.C | t.Ext2.D", type(proc, "Ext2", "R"))
        assertEquals("t.Ext2.S() { r := t.Base.R() { id := 'x' } }", asm(proc, "r x"))
        assertEquals("t.Ext2.S() { r := t.Ext.C() { } }", asm(proc, "c"))
        assertEquals("t.Ext2.S() { r := t.Ext2.D() { } }", asm(proc, "d"))
    }

    @Test
    fun append_to_leaf_stays_one_leaf() {
        // DP27: for a leaf the inherited body is inlined, the whole stays one leaf of type String
        val proc = processor(
            """
            grammar Base { S = R ; leaf R = 'a' 'b' ; }
            grammar Ext : Base { #defaultGoalRule: S override R +=| 'c' ; }
            """
        )
        assertNull(proc.targetGrammar!!.allResolvedGrammarRule.firstOrNull { it.name.value == "R\$base" })
        assertTrue(proc.targetGrammar!!.allResolvedGrammarRule.first { it.name.value == "R" }.isLeaf)
        assertEquals("String", type(proc, "Ext", "R").substringAfterLast('.'))
        assertEquals("t.Ext.S() { r := 'ab' }", asm(proc, "ab"))
        assertEquals("t.Ext.S() { r := 'c' }", asm(proc, "c"))
    }

    @Test
    fun hidden_rule_binds_late() {
        // DP27: names in R$base bind late, in the extending grammar
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = 'r' X ; X = 'x' ; }
            grammar Ext : Base { #defaultGoalRule: S override R +=| 'c' ; override X = 'y' ; }
            """
        )
        assertTrue(proc.parse("r y").issues.errors.isEmpty())
        assertTrue(proc.parse("r x").issues.errors.isNotEmpty())
    }

    @Test
    fun hidden_rule_gets_its_own_type_when_a_late_bound_name_is_retyped() {
        // DP38a: the cascade applies to the hidden rule: X is retyped in Ext, so R$base gets its own type, named RBase (DP39)
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = 'a' X ; X = 'x' ; }
            grammar Ext : Base { #defaultGoalRule: S override X = 'y' Z ; Z = 'z' ; override R +=| C ; C = 'c' ; }
            """
        )
        // RBase and C are data types of Ext, so the choice R is their supertype 't.Ext.R'
        assertEquals("t.Ext.R", type(proc, "Ext", "R"))
        assertEquals("t.Ext.RBase", type(proc, "Ext", "R\$base"))
        assertEquals(listOf("t.Ext.R"), supertypes(proc, "Ext", "R\$base"))
        assertEquals(listOf("t.Ext.R"), supertypes(proc, "Ext", "C"))
        assertTrue(proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("t.Ext.R\$base")) == null)
    }

    @Test
    fun hidden_rule_type_name_is_numbered_on_a_clash() {
        // DP39: 'RBase' is the name of a rule of the grammar, so the hidden rule's type is 'RBase2'
        val proc = processor(
            """
            grammar Base { $WS S = R ; R = 'a' X ; X = 'x' ; }
            grammar Ext : Base { #defaultGoalRule: S override X = 'y' Z ; Z = 'z' ; override R +=| RBase ; RBase = 'c' ; }
            """
        )
        assertEquals("t.Ext.RBase2", type(proc, "Ext", "R\$base"))
        assertEquals("t.Ext.RBase", type(proc, "Ext", "RBase"))
    }

    @Test
    fun hidden_rule_in_a_diamond_comes_with_the_substituted_rule() {
        // DP32.12: R$base belongs to the R entry of the append, so two appends in a diamond give no conflict when G takes B1's R with '=='
        val proc = processor(
            """
            grammar A { $WS S = R ; R = 'a' 'b' ; }
            grammar B1 : A { override R +=| 'c1' ; }
            grammar B2 : A { override R +=| 'c2' ; }
            grammar G : B1, B2 { #defaultGoalRule: S override R == B1.R ; }
            """
        )
        assertEquals("B1.R\$base = 'a' 'b'", rhs(proc, "R\$base"))
        assertTrue(proc.parse("a b").issues.errors.isEmpty())
        assertTrue(proc.parse("c1").issues.errors.isEmpty())
        assertTrue(proc.parse("c2").issues.errors.isNotEmpty())
    }

    @Test
    fun append_after_replace_wraps_the_replaced_body() {
        // DP32.12: the hidden rule goes when R is replaced; a new append wraps the replacing body
        val proc = processor(
            """
            grammar A { $WS S = R ; R = 'a' 'b' ; }
            grammar B : A { override R +=| 'c' ; }
            grammar C : B { override R = 'x' 'y' ; }
            grammar D : C { #defaultGoalRule: S override R +=| 'd' ; }
            """
        )
        assertEquals("D.R\$base = 'x' 'y'", rhs(proc, "R\$base"))
        assertTrue(proc.parse("x y").issues.errors.isEmpty())
        assertTrue(proc.parse("d").issues.errors.isEmpty())
        assertTrue(proc.parse("a b").issues.errors.isNotEmpty())
        assertTrue(proc.parse("c").issues.errors.isNotEmpty())
    }

    @Test
    fun inherited_preference_applies_to_the_hidden_rule() {
        // DP32.13: Base's option 'add on '+' left' applies to add$base after Ext appends to add, so Base's precedence holds
        val proc = processor(
            """
            grammar Base {
                $WS
                S = E ;
                E = v | add | mul ;
                add = E '+' E ;
                mul = E '*' E ;
                leaf v = "[a-z]" ;
                preference E {
                    add on '+' left
                    mul on '*' left
                }
            }
            grammar Ext : Base { #defaultGoalRule: S override add +=| E 'plus' E ; }
            """
        )
        fun tree(s: String): String {
            val res = proc.parse(s)
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            return res.sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim()
        }
        val ext = tree("a + b + c")
        val baseProc = Agl.processorFromStringSimple(GrammarString("namespace t\ngrammar Base { $WS S = E ; E = v | add | mul ; add = E '+' E ; mul = E '*' E ; leaf v = \"[a-z]\" ; preference E { add on '+' left  mul on '*' left } }")).processor!!
        fun baseTree(s: String) = baseProc.parse(s).sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim()
        // the same nesting as in Base, with add\$base under each add
        assertEquals(baseTree("a + b + c"), withoutHiddenRule(ext))
        val ext2 = tree("a + b * c")
        assertEquals(baseTree("a + b * c"), withoutHiddenRule(ext2))
    }

    @Test
    fun inherited_ITEM_option_applies_to_the_hidden_list_rule() {
        // DP32.13: the option keeps its indicator: 'A ITEM' applies to A$base, the inherited separated list
        val base = "grammar Base { $WS S = v | A | D ; leaf v = \"[a-z]+\" ; A = [S / '+']2+ ; D = [S / '*']2+ ; preference S { A ITEM on '+' left  D ITEM on '*' left } }"
        val proc = processor("$base\ngrammar Ext : Base { #defaultGoalRule: S override A +=| S 'plus' S ; }")
        val baseProc = Agl.processorFromStringSimple(GrammarString("namespace t\n$base")).processor!!
        for (s in listOf("a+b+c", "a+b*c", "a*b+c")) {
            val res = proc.parse(s)
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val ext = res.sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim()
            val expected = baseProc.parse(s).sppt!!.toStringAll.replace(Regex("\\s+"), " ").trim()
            assertEquals(expected, withoutHiddenRule(ext, "A"), s)
        }
    }

    /** the tree [original] without the 'add$base { ... }' wrappers (their content stays) */
    private fun withoutHiddenRule(original: String, rule: String = "add"): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<Boolean>()
        var i = 0
        val marker = " $rule\$base {"
        while (i < original.length) {
            when {
                original.startsWith(marker, i) -> { stack.addLast(true); i += marker.length }
                original[i] == '{' -> { stack.addLast(false); sb.append('{'); i++ }
                original[i] == '}' -> { val h = stack.removeLast(); if (!h) sb.append('}') else if (sb.endsWith(" ")) sb.setLength(sb.length - 1); i++ }
                else -> { sb.append(original[i]); i++ }
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }
}
