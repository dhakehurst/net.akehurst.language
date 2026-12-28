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
     * 'override R +=| β': the alternatives of R as resolved in the extended grammars (A14), followed by β.
     * A rule that is not a choice counts as a choice of one alternative (C13a). The items are copies,
     * so the items of the inherited rule keep their own rule (and grammar).
     * Fails when no extended grammar has R, or two of them define it differently (C14, reported by the semantic analyser).
     */
    private val appendedRhs: RuleItem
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
                        cached.second
                    } else {
                        fun alternativesOf(item: RuleItem): List<RuleItem> = when (item) {
                            is ChoiceLongest -> item.alternative
                            // an alternative of a choice is a single item: an ambiguous choice is one alternative, as if in brackets
                            is Choice -> listOf(GroupDefault(item))
                            else -> listOf(item)
                        }
                        val alternatives = (alternativesOf(base.rhs) + alternativesOf(overriddenRhs)).map { it.deepCopy() }
                        val ac = ChoiceLongestDefault(alternatives)
                        ac.setOwningRule(this, listOf(0))
                        _appended = Pair(base, ac)
                        ac
                    }
                }
            }
        }
    private var _appended: Pair<GrammarRule, RuleItem>? = null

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
        val rhsStr = overriddenRhs.toString() //TODO: rhs.asString(indent)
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
