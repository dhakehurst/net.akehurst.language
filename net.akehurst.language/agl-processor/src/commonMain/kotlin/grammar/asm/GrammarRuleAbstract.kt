/**
 * Copyright (C) 2018 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.grammar.asm

import net.akehurst.language.regex.agl.RegexTree
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.grammar.api.*
import net.akehurst.language.regex.agl.regexMatcher
import net.akehurst.language.regex.api.EscapedValue
import net.akehurst.language.regex.api.UnescapedPattern
import net.akehurst.language.regex.api.UnescapedValue

abstract class GrammarItemAbstract() : GrammarItem {
    //override lateinit var grammar: Grammar
}

abstract class GrammarRuleAbstract() : GrammarItemAbstract(), GrammarRule {

    companion object {
        class CompressedLeafRule(
            override val id: String,
            override val unescapedValue: UnescapedValue,
            override val isPattern: Boolean
        ) : Terminal, RuleItemAbstract() {

            override val isLiteral: Boolean get() = isPattern.not()
            override val escapedValue: EscapedValue get() = unescapedValue.escapedFoAgl
            override val allTerminal: Set<Terminal> = setOf(this)
            override val allNonTerminal: Set<NonTerminal> = emptySet()
            override val allEmbedded: Set<Embedded> = emptySet()
            override val firstTerminal: Set<Terminal> get() = emptySet()
            override val firstTangible: Set<TangibleItem> get() = emptySet()
            override val firstTangibleRecursive: Set<Terminal> get() = emptySet()
            override val firstConcatenationRecursive: Set<Concatenation> get() = emptySet()
            override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
                TODO("not implemented")
            }
            override fun subItem(index: Int): RuleItem {
                TODO("not implemented")
            }

            override fun itemsForChild(childNumber: Int): Set<RuleItem>  = emptySet()

        }

        /**
         * The fewest and most characters a leaf rule item can match. [max] is -1 when there is no maximum, or it is not known.
         */
        data class LeafLength(val min: Int, val max: Int) {
            val isFixed: Boolean get() = -1 != max && min == max

            companion object {
                val UNKNOWN = LeafLength(0, -1)
            }
        }

        /**
         * [targetGrammar] is the grammar whose (possibly overridden) rules the references in [item] resolve to,
         * by default the grammar of the rule that owns [item].
         */
        fun leafLength(item: RuleItem, targetGrammar: Grammar? = null): LeafLength = leafLength(item, targetGrammar, emptySet())

        private fun leafLength(item: RuleItem, targetGrammar: Grammar?, visiting: Set<GrammarRule>): LeafLength {
            fun plus(a: Int, b: Int) = if (-1 == a || -1 == b) -1 else a + b
            return when (item) {
                is Terminal -> when {
                    item.isPattern -> {
                        val m = runCatching { regexMatcher(item.unescapedValue.value) }.getOrNull()
                        when {
                            null == m || -1 == m.minLength -> LeafLength.UNKNOWN
                            else -> LeafLength(m.minLength, m.maxLength)
                        }
                    }

                    else -> LeafLength(item.unescapedValue.value.length, item.unescapedValue.value.length)
                }

                is Concatenation -> item.items.map { leafLength(it, targetGrammar, visiting) }.fold(LeafLength(0, 0)) { acc, it -> LeafLength(acc.min + it.min, plus(acc.max, it.max)) }

                is Choice -> {
                    val ls = item.alternative.map { leafLength(it, targetGrammar, visiting) }
                    LeafLength(ls.minOf { it.min }, if (ls.any { -1 == it.max }) -1 else ls.maxOf { it.max })
                }

                is OptionalItem -> LeafLength(0, leafLength(item.item, targetGrammar, visiting).max)

                is SimpleList -> {
                    val l = leafLength(item.item, targetGrammar, visiting)
                    val max = when {
                        0 == l.max -> 0
                        -1 == item.max || -1 == l.max -> -1
                        else -> item.max * l.max
                    }
                    LeafLength(item.min * l.min, max)
                }

                is Group -> leafLength(item.groupedContent, targetGrammar, visiting)

                is NonTerminal -> {
                    val rule = runCatching { item.referencedRule(targetGrammar ?: item.owningRule.grammar) }.getOrNull()
                    when {
                        null == rule || visiting.contains(rule) -> LeafLength.UNKNOWN
                        else -> leafLength(rule.rhs, targetGrammar, visiting + rule)
                    }
                }

                else -> LeafLength.UNKNOWN
            }
        }

        /**
         * The alternatives of a longest choice ('|') in the order to put them in a regex.
         * A regex takes the first alternative that matches, so when every alternative has a fixed length
         * they are put longest first (stable, so equal lengths keep their order) and the longest one that matches is taken.
         * Otherwise, and for other kinds of choice, the order as written is kept.
         */
        fun leafChoiceRegexOrder(item: Choice, targetGrammar: Grammar? = null): List<RuleItem> = when {
            item !is ChoiceLongest -> item.alternative
            else -> {
                val lengths = item.alternative.map { leafLength(it, targetGrammar) }
                when {
                    lengths.all { it.isFixed } -> item.alternative.zip(lengths).sortedByDescending { it.second.max }.map { it.first }
                    else -> item.alternative
                }
            }
        }

        /**
         * A leaf rule is one regular expression: every rule it references, directly or through other rules, is inlined as text.
         * That is not possible when the references go round a cycle. This gives the chain of rules from [rule] to the first rule
         * that is reached a second time (e.g. `[X, y, X]`), or null when there is no cycle.
         * References resolve in [targetGrammar], so an overridden rule is followed in place of the original.
         */
        fun leafReferenceCycle(rule: GrammarRule, targetGrammar: Grammar): List<GrammarRule>? {
            fun walk(item: RuleItem, path: List<GrammarRule>): List<GrammarRule>? = when (item) {
                is Concatenation -> item.items.firstNotNullOfOrNull { walk(it, path) }
                is Choice -> item.alternative.firstNotNullOfOrNull { walk(it, path) }
                is OptionalItem -> walk(item.item, path)
                is SimpleList -> walk(item.item, path)
                is SeparatedList -> walk(item.item, path) ?: walk(item.separator, path)
                is Group -> walk(item.groupedContent, path)
                is NonTerminal -> runCatching { item.referencedRule(targetGrammar) }.getOrNull()?.let { r ->
                    when {
                        path.contains(r) -> path + r
                        else -> walk(r.rhs, path + r)
                    }
                }

                else -> null
            }
            return walk(rule.rhs, listOf(rule))
        }

        /**
         * the regexes of [parts] joined by [separator] ("" or "|"), each in its canonical form in a non-capturing group (DP32.15): the canonical
         * form has no capturing groups, its flags scoped to its own atoms, no '\Q...\E' and no '(?x)' comments, so a part does not change
         * the meaning of the parts next to it
         */
        private fun combined(parts: List<String>, separator: String): String =
            parts.joinToString(separator = separator) { "(?:${canonical(it)})" }

        /** the canonical form of [pattern] (DP32.15); a pattern that is not valid is kept as it is (it is reported by the semantic analyser, GRM-018/GRM-040) */
        private fun canonical(pattern: String): String = try {
            RegexTree.canonical(pattern)
        } catch (_: Exception) {
            pattern
        }

        private fun toRegEx(value: String): String {
            return Regex.escape(value)
        }

        /**
         * The leaf [item] as one regular expression. Referenced rules are inlined as text and resolve in [targetGrammar],
         * so an overridden rule is used in place of the original (as for references in normal rules).
         * [visiting] holds the rules being inlined, to stop at a cycle of references (reported by the grammar semantic analyser).
         */
        fun compressRuleItem(compressedName: String, item: RuleItem, targetGrammar: Grammar = item.owningRule.grammar, visiting: List<GrammarRule> = emptyList()): CompressedLeafRule {
            val cr = when (item) {
                is Terminal -> when {
                    item.isPattern -> CompressedLeafRule(compressedName, item.unescapedValue, true)
                    //else -> CompressedLeafRule(compressedName, "(${toRegEx(item.value)})", true)
                    else -> {
                        //TODO: not escape literals if not needed ! asRegexLiteral ?
                        val unescapedValue = UnescapedPattern(toRegEx(item.unescapedValue.value))
                        CompressedLeafRule(compressedName, unescapedValue, false)
                    }
                }

                is Concatenation -> {
                    if (1 == item.items.size) {
                        this.compressRuleItem(compressedName, item.items[0], targetGrammar, visiting)
                    } else {
                        val items = item.items.mapIndexed { idx, it -> this.compressRuleItem("$compressedName$idx", it, targetGrammar, visiting) }
                        val pattern = combined(items.map { it.unescapedValue.value }, "")
                        CompressedLeafRule(compressedName, UnescapedPattern(pattern), true)
                    }
                }

                is Choice -> when (item.alternative.size) {
                    1 -> this.compressRuleItem(compressedName, item.alternative[0], targetGrammar, visiting)
                    else -> {
                        val ct = leafChoiceRegexOrder(item, targetGrammar).mapIndexed { idx, it -> this.compressRuleItem("$compressedName$idx", it, targetGrammar, visiting) }
                        val pattern = combined(ct.map { it.unescapedValue.value }, "|")
                        CompressedLeafRule(compressedName, UnescapedPattern(pattern), true)
                    }
                }

                is OptionalItem -> {
                    val ct = this.compressRuleItem("${compressedName}List", item.item, targetGrammar, visiting)
                    val pattern = "(?:${canonical(ct.unescapedValue.value)})?"
                    CompressedLeafRule(compressedName, UnescapedPattern(pattern), true)
                }

                is SimpleList -> {
                    val ct = this.compressRuleItem("${compressedName}List", item.item, targetGrammar, visiting)
                    val min = item.min
                    val max = if (-1 == item.max) "" else item.max
                    val pattern = "(?:${canonical(ct.unescapedValue.value)}){${min},${max}}"
                    CompressedLeafRule(compressedName, UnescapedPattern(pattern), true)
                }

                // DP20: '[X / s]{n..m}' is 'X(sX){n-1,m-1}', or '(X(sX){0,m-1})?' when n = 0 (parts in canonical form, DP32.15)
                is SeparatedList -> {
                    val x = canonical(this.compressRuleItem("${compressedName}Item", item.item, targetGrammar, visiting).unescapedValue.value)
                    val sep = canonical(this.compressRuleItem("${compressedName}Sep", item.separator, targetGrammar, visiting).unescapedValue.value)
                    fun rest(min: Int): String {
                        val max = if (-1 == item.max) "" else (item.max - 1).toString()
                        return "(?:(?:$sep)(?:$x)){$min,$max}"
                    }
                    val pattern = when {
                        0 == item.max -> ""
                        0 == item.min -> "(?:(?:$x)${rest(0)})?"
                        else -> "(?:$x)${rest(item.min - 1)}"
                    }
                    CompressedLeafRule(compressedName, UnescapedPattern(pattern), true)
                }

                // DP20: an empty right-hand side is the empty regex, which never matches (a terminal matches only non-empty text, TF3)
                is EmptyRule -> CompressedLeafRule(compressedName, UnescapedPattern(""), true)

                // DP20: an embedded rule cannot be part of one regex, a static error of the grammar (GRM-033); here it matches nothing
                is Embedded -> CompressedLeafRule(compressedName, UnescapedPattern(""), true)

                is Group -> {
                    val ct = this.compressRuleItem("${compressedName}Group", item.groupedContent, targetGrammar, visiting)
                    val pattern = "(?:${ct.unescapedValue.value})"
                    CompressedLeafRule(compressedName, UnescapedPattern(pattern), true)
                }

                is NonTerminal -> {
                    val rule = item.referencedRule(targetGrammar)
                    if (visiting.contains(rule)) {
                        error("Leaf rule '${(visiting.firstOrNull() ?: rule).name}' cannot be one regular expression, its references go round a cycle: ${(visiting + rule).joinToString(separator = " -> ") { it.name.value }}")
                    }
                    this.compressRuleItem(compressedName, rule.rhs, targetGrammar, visiting + rule)
                }

                else -> error("GrammarRule ${item.owningRule.name}, compressing ${item::class.simpleName} to leaf is not yet supported")
            }
            //cr.grammar = grammar
            return cr
        }

    }

    override val qualifiedName get() = this.grammar.qualifiedName.append(SimpleName(this.name.value))

    // exactly one item: a concatenation that only starts with an embedded rule keeps its other items (P4)
    override val isOneEmbedded: Boolean get() = this.rhs is Embedded || (this.rhs is Concatenation) && (this.rhs as Concatenation).items.let { it.size == 1 && it[0] is Embedded }

    override val compressedLeaf: Terminal by lazy { compressRuleItem(this.name.value, this.rhs, this.grammar, listOf(this)) }

    override fun compressedLeafFor(targetGrammar: Grammar): Terminal = when {
        targetGrammar == this.grammar -> compressedLeaf
        else -> compressRuleItem(this.name.value, this.rhs, targetGrammar, listOf(this))
    }
}
