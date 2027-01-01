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

import net.akehurst.language.base.api.Import
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.grammar.api.*

data class OverrideRuleDefault(
    override val grammar: Grammar,
    override val name: GrammarRuleName,
    override val writtenIsSkip: Boolean,
    override val writtenIsLeaf: Boolean,
    override val overrideKind: OverrideKind
) : GrammarRuleAbstract(), OverrideRule {

    /** C15a: a replacing override has the markers as written, '+=|' and '==' have those of the rule they take */
    override val isSkip: Boolean
        get() = when (overrideKind) {
            OverrideKind.REPLACE -> writtenIsSkip
            else -> overriddenRuleOrNull?.isSkip ?: writtenIsSkip
        }

    override val isLeaf: Boolean
        get() = when (overrideKind) {
            OverrideKind.REPLACE -> writtenIsLeaf
            else -> overriddenRuleOrNull?.isLeaf ?: writtenIsLeaf
        }

    override val overriddenRuleOrNull: GrammarRule?
        get() = when (overrideKind) {
            OverrideKind.SUBSTITUTION -> substitutedRuleOrNull
            else -> this.grammar.findInheritedResolvedGrammarRuleList(this.name).singleOrNull()
        }

    /** for '==': the rule of the named (extended) grammar, null if it cannot be found */
    private val substitutedRuleOrNull: GrammarRule?
        get() {
            val nt = overriddenRhs as? NonTerminal ?: return null
            val tg = nt.targetGrammar?.resolved ?: return null
            return when {
                this.grammar.allExtendsResolved.any { eg -> tg == eg } -> tg.findAllGrammarRuleOrNull(this.name)
                else -> null
            }
        }

    override val isOverride: Boolean = true

    override var writtenInBrackets: Boolean = false

    private var _overridenRhs: RuleItem? = null
    override var overriddenRhs: RuleItem
        get() {
            return this._overridenRhs ?: error("overridenRhs of rule must be set")
        }
        set(value) {
            value.setOwningRule(this, listOf(0))
            this._overridenRhs = value
        }

    override val rhs: RuleItem
        get() = when (overrideKind) {
            OverrideKind.REPLACE -> overriddenRhs
            OverrideKind.SUBSTITUTION -> {
                when (overriddenRhs) {
                    is NonTerminal -> {
                        val tg = (overriddenRhs as NonTerminal).targetGrammar?.resolved
                        when {
                            tg == null -> error("Override rule using substitution must contain a \"qualified\" non-terminal, there is no reference to an extended grammar.")
                            this.grammar.allExtendsResolved.any { eg -> tg == eg } -> {
                                val or = tg.findAllGrammarRuleOrNull(this.name)
                                when {
                                    null == or -> error("Cannot find rule '${(overriddenRhs as NonTerminal).ruleReference}' in grammar '${tg.name}' for override substitution.")
                                    else -> {
                                        or.rhs
                                    }
                                }
                            }

                            else -> error("Grammar '${tg.name}' is not extended by this grammar, cannot substitute a rule if it is not inherited.")
                        }
                    }

                    else -> {
                        error("Override rule using inherited rule must contain a single qualified non-terminal.")
                    }
                }
            }

            OverrideKind.APPEND_ALTERNATIVE -> appendedRhs
        }

    /**
     * 'override R +=| β': the alternatives of R as resolved in the extended grammars (A14), followed by β; the new choice keeps the
     * inherited choice kind ('a || b' +=| c gives 'a || b || c', DP26a).
     * A rule that is not a choice becomes one alternative that refers to the inherited rule itself, the hidden rule 'R$base'
     * whose body is the inherited right-hand side ('R = a b' +=| c gives 'R = R$base | c', DP27); for a leaf the body is inlined (as a group).
     * The items are copies, so the items of the inherited rule keep their own rule (and grammar).
     * Fails when no extended grammar has R, or two of them define it differently (C14, reported by the semantic analyser).
     */
    private val appendedRhs: RuleItem
        get() = appended.second

    /** DP27: the hidden rule 'R$base' made by an append to a rule that is not a choice (and not a leaf), null otherwise */
    val hiddenBaseRuleOrNull: GrammarRule?
        get() = when (overrideKind) {
            OverrideKind.APPEND_ALTERNATIVE -> when {
                this.grammar.findInheritedResolvedGrammarRuleList(this.name).size != 1 -> null
                else -> appended.third
            }

            else -> null
        }

    /**
     * DP32.12: the hidden rules 'R$base' that belong to this rule entry: the one made by this append, else (an append to a choice)
     * those of the inherited rule; for '==' those of the rule it takes. They are not names of the rule map: they go when R is replaced,
     * come along with '==', and never conflict.
     */
    val carriedHiddenBaseRules: List<GrammarRule>
        get() = when (overrideKind) {
            OverrideKind.APPEND_ALTERNATIVE -> runCatching { appended }.getOrNull()?.let { (base, _, hidden) ->
                if (null != hidden) listOf(hidden) else carriedHiddenBaseRulesOf(base)
            } ?: emptyList()

            OverrideKind.SUBSTITUTION -> substitutedRuleOrNull?.let { carriedHiddenBaseRulesOf(it) } ?: emptyList()
            else -> emptyList()
        }

    private val appended: Triple<GrammarRule, RuleItem, GrammarRule?>
        get() {
            val inherited = this.grammar.findInheritedResolvedGrammarRuleList(this.name)
            return when {
                inherited.isEmpty() -> error("Rule ${this.name} is marked as override, but there is no super rule with that name to override.")
                inherited.size > 1 -> error("Rule ${this.name} is defined differently in the extended grammars ${inherited.joinToString { "'${it.grammar.name}'" }}, alternatives cannot be appended to it until one is chosen")
                else -> {
                    // the same items each time (the processor keys information on them), made again only if what is inherited changes
                    val base = inherited.first()
                    val cached = _appended
                    if (null != cached && cached.first === base) {
                        cached
                    } else {
                        val baseRhs = base.rhs
                        var hidden: GrammarRule? = null
                        val inheritedAlternatives: List<RuleItem> = when {
                            baseRhs is Choice -> baseRhs.alternative.map { it.deepCopy() }
                            base.isLeaf -> listOf(GroupDefault(baseRhs.deepCopy()))
                            else -> {
                                val hr = NormalRuleDefault(this.grammar, hiddenBaseRuleName(this.name), false, false)
                                hr.rhs = baseRhs.deepCopy()
                                hidden = hr
                                listOf(NonTerminalDefault(null, hr.name))
                            }
                        }
                        val ambiguous = baseRhs is ChoiceAmbiguous
                        val newAlternatives: List<RuleItem> = when (val o = overriddenRhs) {
                            // DP32.18: a choice in brackets is one new alternative
                            is Choice if writtenInBrackets -> listOf(GroupDefault(o))
                            // the other kind at the top level is an error (GRM-039); it is kept as one alternative
                            is ChoiceAmbiguous -> if (ambiguous) o.alternative else listOf(GroupDefault(o))
                            is ChoiceLongest -> if (ambiguous) listOf(GroupDefault(o)) else o.alternative
                            else -> listOf(o)
                        }.map { it.deepCopy() }
                        val alternatives = inheritedAlternatives + newAlternatives
                        val ac = when {
                            ambiguous -> ChoiceAmbiguousDefault(alternatives)
                            else -> ChoiceLongestDefault(alternatives)
                        }
                        ac.setOwningRule(this, listOf(0))
                        val r = Triple(base, ac as RuleItem, hidden)
                        _appended = r
                        r
                    }
                }
            }
        }

    private var _appended: Triple<GrammarRule, RuleItem, GrammarRule?>? = null

    companion object {
        /** the name of the hidden rule holding the inherited body of an appended rule that is not a choice (DP27); users cannot write '$' names */
        fun hiddenBaseRuleName(name: GrammarRuleName) = GrammarRuleName("${name.value}\$base")

        /** true if [rule] is a hidden rule 'R$base' made by an append (DP27) */
        fun isHiddenBaseRule(rule: GrammarRule) = rule !is OverrideRule && rule.name.value.endsWith("\$base")

        /** the hidden rules 'R$base' that belong to the rule entry [rule] (DP32.12) */
        fun carriedHiddenBaseRulesOf(rule: GrammarRule): List<GrammarRule> = (rule as? OverrideRuleDefault)?.carriedHiddenBaseRules ?: emptyList()

        /**
         * DP32.13: the hidden rule 'R$base' that an option of preference block [pref] naming [rule] (the resolved R) applies to:
         * when R is an append that holds the inherited body as R$base (DP27) and the block is from a grammar that R$base's grammar extends,
         * i.e. it was written before R was appended to; null otherwise (in a block of the appending grammar or below, R's alternative 0 is R$base)
         */
        fun hiddenBaseRuleForInheritedOptionOrNull(pref: PreferenceRule, rule: GrammarRule): GrammarRule? {
            val hidden = carriedHiddenBaseRulesOf(rule).singleOrNull() ?: return null
            return when {
                pref.grammar == hidden.grammar -> null
                hidden.grammar.allExtendsResolved.any { it == pref.grammar } -> hidden
                else -> null
            }
        }
    }


    override fun asString(indent: Indent, imports: List<Import>): String {
        var f = ""
        if (writtenIsSkip) f += "skip "
        if (writtenIsLeaf) f += "leaf "
        val op = when (overrideKind) {
            OverrideKind.REPLACE -> "="
            OverrideKind.SUBSTITUTION -> "=="
            OverrideKind.APPEND_ALTERNATIVE -> "+=|"
        }
        // print what was written (the operator and its rhs), not the resolved rhs, so the text round-trips
        val rhsStr = overriddenRhs.toString().let { if (writtenInBrackets) "($it)" else it } //TODO: rhs.asString(indent)
        return "override $f$name $op $rhsStr ;"
    }

    override fun hashCode(): Int = listOf(name, grammar).hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is OverrideRule -> false
        else -> this.name == other.name && other.grammar == this.grammar
    }

    override fun toString(): String {
        var f = ""
        if (isSkip) f += "skip "
        if (isLeaf) f += "leaf "
        return "override $f$name = $rhs ;"
    }

}
