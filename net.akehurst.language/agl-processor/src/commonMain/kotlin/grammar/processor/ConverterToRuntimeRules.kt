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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.runtime.structure.*
import net.akehurst.language.agl.util.Debug
import net.akehurst.language.base.api.Namespace
import net.akehurst.language.grammar.api.*
import net.akehurst.language.grammar.asm.OverrideRuleDefault
import net.akehurst.language.grammar.asm.TerminalDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.parser.api.Assoc
import net.akehurst.language.parser.api.OptionNum
import net.akehurst.language.parser.api.PrefRule
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.regex.api.EscapedValue
import net.akehurst.language.regex.api.UnescapedLiteral
import net.akehurst.language.regex.api.UnescapedPattern

/**
 * arg: String =
 */
internal class ConverterToRuntimeRules(
    val grammar: Grammar
) {

    val runtimeRuleSet: RuntimeRuleSet by lazy {
        this.convertGrammar(grammar, "")
        val rules = this._runtimeRules.values.toList()
        RuntimeRuleSet(_ruleSetNumber, grammar.qualifiedName.value, rules, _precRules, skipRequiredBetweenTokens)
    }

    /** grammar option '#skipRequiredBetweenTokens: false' makes skips always optional, default true */
    private val skipRequiredBetweenTokens: Boolean
        get() = when (val v = grammar.options.get<Any>(AglGrammar.OPTION_skipRequiredBetweenTokens)) {
            null -> true
            is Boolean -> v
            else -> v.toString().toBooleanStrictOrNull() ?: true
        }

    val originalRuleItemMap get() = _originalRuleItem

    fun originalRuleItemFor(runtimeRuleSetNumber: Int, runtimeRuleNumber: Int): RuleItem? =
        this._originalRuleItem[Pair(runtimeRuleSetNumber, runtimeRuleNumber)]

    private val _issues = IssueHolder(LanguageProcessorPhase.SYNTAX_ANALYSIS)

    private val _ruleSetNumber by lazy { RuntimeRuleSet.numberForGrammar[grammar.qualifiedName.value] }

    // index by tag
    private val _runtimeRules = mutableMapOf<String, RuntimeRule>()

    private var _precRules = emptyList<PrefRule>()

    // index by terminal id, i.e. 'x' for a literal and "x" for a pattern, so that a literal and a pattern with the same text are different rules
    private val _terminalRules = mutableMapOf<String, RuntimeRule>()
    private val _embeddedRules = mutableMapOf<Embedded, RuntimeRule>()
    // the pseudo rule of an embedded item, by embedded grammar and goal: all items that embed the same grammar and goal share one rule (David 23 Dec 2026)
    private val _embeddedPseudoRules = mutableMapOf<Pair<String, String>, RuntimeRule>()
    private val _originalRuleItem: MutableMap<Pair<Int, Int>, RuleItem> = mutableMapOf()
    private val _pseudoRuleNameGenerator by lazy { PseudoRuleNames(grammar) }

    fun resolveEmbedded(embeddedConverters: Map<Grammar, RuntimeRuleSet>) {
        _embeddedRules.forEach { (ebd,rule) ->
            val embeddedGrammar = ebd.embeddedGrammarReference.resolved ?: error("embedded grammar reference '${ebd.embeddedGrammarReference.reference.asString(".")}' not resolved")
            val embeddedGoalRuleName = ebd.embeddedGoalName.value
            val embeddedRuntimeRuleSet = embeddedConverters[embeddedGrammar] ?: error("Embedded ConverterToRuntimeRules not found for grammar '${embeddedGrammar.qualifiedName.value}'")
            val embeddedStartRuntimeRule = embeddedRuntimeRuleSet.findRuntimeRule(embeddedGoalRuleName)
            rule.setRhs(RuntimeRuleRhsEmbedded(rule, embeddedRuntimeRuleSet, embeddedStartRuntimeRule))
        }
    }

    private fun recordOriginalRuleItem(runtimeRule: RuntimeRule, originalRuleItem: RuleItem) {
        this._originalRuleItem[Pair(runtimeRule.ruleSetNumber, runtimeRule.number)] = originalRuleItem
    }

    private fun nextRule(name: String, isSkip: Boolean, isPseudo: Boolean): RuntimeRule {
        if (Debug.CHECK) check(this._runtimeRules.containsKey(name).not())
        val newRule = RuntimeRule(_ruleSetNumber, _runtimeRules.size, name, isSkip, isPseudo)
        _runtimeRules[name] = newRule
        return newRule
    }

    private fun terminalRule(name: String?, escapedValue: EscapedValue, kind: RuntimeRuleKind, isPattern: Boolean, isSkip: Boolean): RuntimeRule {
        val newRule = RuntimeRule(_ruleSetNumber, _runtimeRules.size, name, isSkip, false).also {
            if (isPattern) {
                it.setRhs(RuntimeRuleRhsPattern(it, escapedValue.unescapedFromAgl as UnescapedPattern))
            } else {
                it.setRhs(RuntimeRuleRhsLiteral(it, escapedValue.unescapedFromAgl as UnescapedLiteral))
            }
        }
        if (Debug.CHECK) check(this._runtimeRules.containsKey(newRule.tag).not()) { "Already got rule with tag '$name'" }
//TODO: warn in analyser        check(this.terminalRules.containsKey(value).not()) { "Already got terminal rule with value '$value'" }
        _runtimeRules[newRule.tag] = newRule
        _terminalRules[TerminalDefault.idFor(escapedValue, isPattern)] = newRule
        name?.let { _terminalRules[it] = newRule } // add terminal by leaf name
        return newRule
    }

    private fun embeddedRule(embeddedRuleName:String?, item:Embedded, isSkip: Boolean): RuntimeRule {
        val embeddedRuleName = embeddedRuleName ?: _pseudoRuleNameGenerator.nameForRuleItem(item)
        if (Debug.CHECK) check(this._runtimeRules.containsKey(embeddedRuleName).not())
        val newRule = RuntimeRule(_ruleSetNumber, _runtimeRules.size, embeddedRuleName, isSkip, false)
        _runtimeRules[newRule.tag] = newRule
        _embeddedRules[item] = newRule
        return newRule
    }

    private fun findNamedRule(name: String): RuntimeRule? = this._runtimeRules[name]

    private fun findTerminal(terminal: Terminal): RuntimeRule? = this._terminalRules[terminal.id]

    private fun findEmbedded(item: Embedded): RuntimeRule? = this._embeddedRules[item]

    private fun buildCompressedRule(target: GrammarRule, isSkip: Boolean): RuntimeRule {
        val ci = target.compressedLeafFor(grammar)
        val rule = if (ci.isPattern) {
            this.terminalRule(target.name.value, ci.escapedValue, RuntimeRuleKind.TERMINAL, true, isSkip)
        } else {
            this.terminalRule(target.name.value, ci.escapedValue, RuntimeRuleKind.TERMINAL, false, isSkip)
        }
        return rule
    }

    private fun visitNamespace(target: Namespace<Grammar>, arg: String): Set<RuntimeRule> {
        return emptySet()
    }

    private fun convertGrammar(target: Grammar, arg: String): Set<RuntimeRule> {
        // DP30a: a rule used only inside leaves is text there, it has no parser rule
        val textOnly = target.allResolvedTextOnlyRuleName
        val rules = target.allResolvedGrammarRule.filter { it.name !in textOnly }.map {
            this.convertGrammarRule(it, arg)
        }.toSet()
        // DP31a: an empty block only removes the inherited block for its rule, it gives no preference
        _precRules = target.allResolvedPreferenceRuleRule.filter { it.optionList.isNotEmpty() }.map {
            this.convertPreferenceRule(it, arg)
        }
        return rules
    }

    private fun convertPreferenceRule(target: PreferenceRule, arg: String): RuntimePreferenceRule {
        val forItem = target.forItem
        val contextRule = when (forItem) {
            // DP32.13: an inherited block for a non-choice rule that was appended to is for its hidden rule R$base
            is NonTerminal -> OverrideRuleDefault.hiddenBaseRuleForInheritedOptionOrNull(target, forItem.referencedRule(grammar))
                ?.let { findNamedRule(it.name.value)!! }
                ?: findNamedRule(forItem.ruleReference.value)!!
            is Embedded -> TODO()
            is Terminal -> findTerminal(forItem)!!
            else -> error("Internal Error: subtype '${forItem::class.simpleName}' of SimpleItem not handled")
        }
        val options = target.optionList.mapIndexed { idx, it ->
            val prec = idx
            val lastRule = it.spine.parts.last().referencedRule(grammar)
            // DP32.13: an option written before its rule R was appended to (R = R$base | ...) applies to the hidden rule R$base,
            // with its original indicator; in a block of the appending grammar or below, R's alternative 0 is R$base
            val hidden = OverrideRuleDefault.hiddenBaseRuleForInheritedOptionOrNull(target, lastRule)
            val tgtSpine = it.spine.parts.map { findNamedRule(it.ruleReference.value)!! }.let { sp ->
                if (null == hidden) sp else sp.dropLast(1) + findNamedRule(hidden.name.value)!!
            }
            val refRhs = (hidden ?: lastRule).rhs

            val optionNum = when (it.choiceIndicator) {
                ChoiceIndicator.NONE -> RulePosition.OPTION_NONE
                ChoiceIndicator.EMPTY -> when (refRhs) {
                    is OptionalItem -> RulePosition.OPTION_OPTIONAL_EMPTY
                    is SimpleList ->  RulePosition.OPTION_MULTI_EMPTY
                    is SeparatedList -> RulePosition.OPTION_SLIST_EMPTY
                    else -> error("Only Optional and List items can be EMPTY")
                }
                ChoiceIndicator.ITEM -> when (refRhs) {
                    is OptionalItem -> RulePosition.OPTION_OPTIONAL_ITEM
                    is SimpleList ->  RulePosition.OPTION_MULTI_ITEM
                    is SeparatedList -> RulePosition.OPTION_SLIST_ITEM_OR_SEPERATOR
                    else -> error("Only Optional and List items can be ITEM")
                }
                ChoiceIndicator.NUMBER -> when (refRhs) {
                    is Choice -> OptionNum(it.choiceNumber)
                    else -> error("Only Choice items can be NUMBER")
                }
            }
            val terminals = it.onTerminals.map {
                when (it) {
                    is Terminal -> findTerminal(it) ?: error("Terminal ${it.id} not found")
                    is NonTerminal -> {
                        val r = findNamedRule(it.ruleReference.value)
                        when {
                            null == r -> error("Rule named '${it.ruleReference}' not found")
                            r.isTerminal.not() -> error("Rule named '${it.ruleReference}' is not a terminal")
                            else -> r
                        }
                    }

                    is Embedded -> TODO()
                    else -> error("Internal Error: subtype '${forItem::class.simpleName}' of SimpleItem not handled")
                }
            }.toSet()
            val assoc = when (it.associativity) {
                Associativity.LEFT -> Assoc.LEFT
                Associativity.RIGHT -> Assoc.RIGHT
                Associativity.NONE -> Assoc.NONE
            }
            RuntimePreferenceRule.RuntimePreferenceOption(prec, tgtSpine, optionNum, terminals, assoc)
        }
        return RuntimePreferenceRule(contextRule, options)
    }

    private fun convertGrammarRule(target: GrammarRule, arg: String): RuntimeRule {
        val rule = this.findNamedRule(target.name.value)
        val rhs = target.rhs
        return if (null == rule) {
            val (rrule, ruleItem) = when {
                target.isLeaf -> when {
                    rhs is Terminal -> {
                        val rrule = this.terminalRule(target.name.value, rhs.escapedValue, RuntimeRuleKind.TERMINAL, rhs.isPattern, target.isSkip)
                        recordOriginalRuleItem(rrule, rhs)
                        Pair(rrule, rhs)
                    }

                    rhs is Concatenation && rhs.items.size == 1 && rhs.items[0] is Terminal -> {
                        val t = (rhs.items[0] as Terminal)
                        val rrule = this.terminalRule(target.name.value, t.escapedValue, RuntimeRuleKind.TERMINAL, t.isPattern, target.isSkip)
                        recordOriginalRuleItem(rrule, rhs)
                        Pair(rrule, t)
                    }

                    rhs is Choice && rhs.alternative.size == 1 && rhs.alternative[0] is Terminal -> {
                        val t = (rhs.alternative[0] as Terminal)
                        val rrule = this.terminalRule(target.name.value, t.escapedValue, RuntimeRuleKind.TERMINAL, t.isPattern, target.isSkip)
                        recordOriginalRuleItem(rrule, rhs)
                        Pair(rrule, t)
                    }

                    else -> {
                        val rrule = this.buildCompressedRule(target, target.isSkip)
                        //fake Term
                        val compRhs = rrule.rhs
                        val escapedValue = when(compRhs) {
                            is RuntimeRuleRhsPattern -> compRhs.patternUnescaped.escapedFoAgl
                            is RuntimeRuleRhsLiteral -> compRhs.literalUnescaped.escapedFoAgl
                            else -> error("unsupported")
                        }
                       val ft = TerminalDefault(escapedValue, true)
                        ft.setOwningRule(target, listOf(0))
                        recordOriginalRuleItem(rrule, ft)
                        Pair(rrule, ft)
                    }
                }

                target.isOneEmbedded -> {
                    val embeddedRuleName = target.name.value
                    val e = if (target.rhs is Embedded) {
                        target.rhs as Embedded
                    } else {
                        (target.rhs as Concatenation).items[0] as Embedded
                    }
                    val embeddedRule = this.embeddedRule(embeddedRuleName, e, false)
                    this.recordOriginalRuleItem(embeddedRule, e)
                    Pair(embeddedRule, e)
                }

                else -> {
                    val nrule = this.nextRule(target.name.value, target.isSkip, false)
                    val rrhs = createRhs(nrule, target.rhs, target.name.value)
                    nrule.setRhs(rrhs)
                    recordOriginalRuleItem(nrule, target.rhs)
                    Pair(nrule, target.rhs)
                }
            }
//            recordOriginalRuleItem(rrule, ruleItem)
            rrule
        } else {
            rule
        }
    }

    private fun createRhs(rule: RuntimeRule, target: RuleItem, arg: String): RuntimeRuleRhs = when (target) {
        is EmptyRule -> createRhsForEmpty(target, rule)
        is Terminal -> createRhsForTerminal(target, rule, arg)
        is NonTerminal -> createRhsForNonTerminal(target, rule, arg)
        is Embedded -> createRhsForEmbedded(target, rule, arg)
        // need to allow r = A* to have r as a list, so that preference disambiguation is clear.
        is Concatenation -> createRhsForConcatenation(target, rule, arg)
        is Choice -> this.createRhsForChoice(target, rule, arg)
        is OptionalItem -> this.createRhsForOptional(target, rule, arg)
        is SimpleList -> this.createRhsForListSimple(target, rule, arg)
        is SeparatedList -> this.createRhsForListSeparated(target, rule, arg)
        is Group -> this.createRhsForGroup(target, rule, arg)
        else -> error("Unsupported")
    }

    private fun createRhsForEmpty(grammarRuleItem: EmptyRule, rule: RuntimeRule): RuntimeRuleRhsConcatenation {
        return RuntimeRuleRhsConcatenation(rule, listOf(RuntimeRuleSet.EMPTY))
    }

    private fun createRhsForTerminal(grammarRuleItem: Terminal, rule: RuntimeRule, arg: String): RuntimeRuleRhsConcatenation {
        return RuntimeRuleRhsConcatenation(rule, listOf(this.createRuleForRuleItemTerminal(grammarRuleItem, arg)))
    }

    private fun createRhsForNonTerminal(grammarRuleItem: NonTerminal, rule: RuntimeRule, arg: String): RuntimeRuleRhsConcatenation {
        val item = this.createRuleForRuleItemNonTerminal(grammarRuleItem, arg)
        return RuntimeRuleRhsConcatenation(rule, listOf(item))
    }

    private fun createRhsForEmbedded(grammarRuleItem: Embedded, rule: RuntimeRule, arg: String): RuntimeRuleRhsConcatenation {
        TODO()
    }

    private fun createRhsForConcatenation(grammarRuleItem: Concatenation, rule: RuntimeRule, arg: String): RuntimeRuleRhsConcatenation {
        if (Debug.CHECK) check(grammarRuleItem.items.size > 1)
        val items = grammarRuleItem.items.map { this.runtimeRuleForRuleItem(it, arg) }
        return RuntimeRuleRhsConcatenation(rule, items)
    }

    private fun createRhsForChoice(grammarRuleItem: Choice, rule: RuntimeRule, arg: String): RuntimeRuleRhsChoice {
        return when (grammarRuleItem.alternative.size) {
            1 -> error("Internal Error: choice should have more than one alternative")
            else -> {
                val items = grammarRuleItem.alternative.map { this.createRhsForChoiceAlternative(rule, it, arg) }
                val choiceKind = when (grammarRuleItem) {
                    is ChoiceLongest -> RuntimeRuleChoiceKind.LONGEST_PRIORITY
                    is ChoiceAmbiguous -> RuntimeRuleChoiceKind.AMBIGUOUS
                    else -> error("Internal Error: choice kind '${grammarRuleItem::class.simpleName}' not handled")
                }
                RuntimeRuleRhsChoice(rule, choiceKind, items)
            }
        }
    }

    private fun createRhsForChoiceAlternative(rule: RuntimeRule, target: RuleItem, arg: String): RuntimeRuleRhsConcatenation {
        val items = when (target) {
            is Concatenation -> target.items.map { this.runtimeRuleForRuleItem(it, arg) }
            is ConcatenationItem -> listOf(runtimeRuleForRuleItem(target, arg))
            else -> error("Should not happen")
        }
        return RuntimeRuleRhsConcatenation(rule, items)
    }

    private fun createRhsForOptional(grammarRuleItem: OptionalItem, rule: RuntimeRule, arg: String): RuntimeRuleRhsOptional {
        val item = this.runtimeRuleForRuleItem(grammarRuleItem.item, arg)
        return RuntimeRuleRhsOptional(rule, item)
    }

    private fun createRhsForListSimple(grammarRuleItem: SimpleList, rule: RuntimeRule, arg: String): RuntimeRuleRhsListSimple {
        val item = this.runtimeRuleForRuleItem(grammarRuleItem.item, arg)
        return RuntimeRuleRhsListSimple(rule, grammarRuleItem.min, grammarRuleItem.max, item)
    }

    private fun createRhsForListSeparated(grammarRuleItem: SeparatedList, rule: RuntimeRule, arg: String): RuntimeRuleRhsListSeparated {
        val item = this.runtimeRuleForRuleItem(grammarRuleItem.item, arg)
        val separator = this.runtimeRuleForRuleItem(grammarRuleItem.separator, arg)
        return RuntimeRuleRhsListSeparated(rule, grammarRuleItem.min, grammarRuleItem.max, item, separator)
    }

    private fun createRhsForGroup(grammarRuleItem: Group, rule: RuntimeRule, arg: String): RuntimeRuleRhs {
        val content = grammarRuleItem.groupedContent
        return when (content) {
            is Choice -> this.createRhsForChoice(content, rule, arg)
            else -> {
                val groupRuleName = this._pseudoRuleNameGenerator.nameForRuleItem(grammarRuleItem)
                this.createRhs(rule, grammarRuleItem.groupedContent, groupRuleName)
            }
        }
    }

    private fun runtimeRuleForRuleItem(target: RuleItem, arg: String): RuntimeRule = when (target) {
        is EmptyRule -> RuntimeRuleSet.EMPTY
        is Terminal -> this.createRuleForRuleItemTerminal(target, arg)
        is NonTerminal -> this.createRuleForRuleItemNonTerminal(target, arg)
        is Embedded -> this.createRuleForRuleItemEmbedded(target, arg)
        is Choice -> this.createPseudoRuleForRuleItemChoice(target, arg)
        is OptionalItem -> this.createPseudoRuleForRuleItemOptional(target, arg)
        is SimpleList -> this.createPseudoRuleForRuleItemListSimple(target, arg)
        is SeparatedList -> this.createPseudoRuleForRuleItemListSeparated(target, arg)
        is Group -> this.createPseudoRuleForRuleItemGroup(target, arg)
        else -> error("${target::class} is not a supported subtype of RuleItem")
    }

    private fun createRuleForRuleItemTerminal(target: Terminal, arg: String): RuntimeRule {
        val existing = this.findTerminal(target)
        return if (null == existing) {
            val terminalRule = this.terminalRule(null, target.escapedValue, RuntimeRuleKind.TERMINAL, target.isPattern, false)
            this.recordOriginalRuleItem(terminalRule, target)
            terminalRule
        } else {
            existing
        }
    }

    private fun createRuleForRuleItemNonTerminal(target: NonTerminal, arg: String): RuntimeRule {
        val refName = target.ruleReference
        return findNamedRule(refName.value)
            ?: this.convertGrammarRule(target.referencedRule(this.grammar), arg)
    }

    private fun createRuleForRuleItemEmbedded(target: Embedded, arg: String): RuntimeRule {
        val grammarKey = target.embeddedGrammarReference.resolved?.qualifiedName?.value ?: target.embeddedGrammarReference.reference.asString(".")
        val key = Pair(grammarKey, target.embeddedGoalName.value)
        val existing = this.findEmbedded(target) ?: _embeddedPseudoRules[key]
        return if (null == existing) {
            val embeddedRule = this.embeddedRule(null, target, false)
            this.recordOriginalRuleItem(embeddedRule, target)
            _embeddedPseudoRules[key] = embeddedRule
            embeddedRule
        } else {
            existing
        }
    }

    private fun createPseudoRuleForRuleItemChoice(target: Choice, arg: String): RuntimeRule {
        val chRuleName = _pseudoRuleNameGenerator.nameForRuleItem(target)//this.createSimpleListRuleName(arg)
        val nrule = createPseudoRule(target, chRuleName)
        val rhs = this.createRhsForChoice(target, nrule, chRuleName)
        nrule.setRhs(rhs)
        return nrule
    }

    private fun createPseudoRuleForRuleItemOptional(target: OptionalItem, arg: String): RuntimeRule {
        val optRuleName = _pseudoRuleNameGenerator.nameForRuleItem(target)//this.createSimpleListRuleName(arg)
        val nrule = this.nextRule(optRuleName, false, true)
        nrule.setRhs(this.createRhsForOptional(target, nrule, optRuleName))
        this.recordOriginalRuleItem(nrule, target)
        return nrule
    }

    private fun createPseudoRuleForRuleItemListSimple(target: SimpleList, arg: String): RuntimeRule {
        val multiRuleName = _pseudoRuleNameGenerator.nameForRuleItem(target)//this.createSimpleListRuleName(arg)
        val nrule = this.nextRule(multiRuleName, false, true)
        nrule.setRhs(this.createRhsForListSimple(target, nrule, multiRuleName))
        this.recordOriginalRuleItem(nrule, target)
        return nrule
    }

    private fun createPseudoRuleForRuleItemListSeparated(target: SeparatedList, arg: String): RuntimeRule {
        val sListRuleName = _pseudoRuleNameGenerator.nameForRuleItem(target)//this.createSeparatedListRuleName(arg)
        val nrule = this.nextRule(sListRuleName, false, true)
        nrule.setRhs(this.createRhsForListSeparated(target, nrule, sListRuleName))
        this.recordOriginalRuleItem(nrule, target)
        return nrule
    }

    private fun createPseudoRuleForRuleItemGroup(target: Group, arg: String): RuntimeRule {
        val content = target.groupedContent
        return when (content) {
            is Choice -> createPseudoRuleForRuleItemChoice(content, arg)
            else -> {
                val grRuleName = _pseudoRuleNameGenerator.nameForRuleItem(target)//this.createSimpleListRuleName(arg)
                val nrule = createPseudoRule(target.groupedContent, grRuleName)
                val rhs = this.createRhs(nrule, target.groupedContent, grRuleName)
                nrule.setRhs(rhs)
                nrule
            }
        }
    }

    private fun createPseudoRule(target: RuleItem, psudeoRuleName: String): RuntimeRule {
        val nrule = this.nextRule(psudeoRuleName, false, true)
        this.recordOriginalRuleItem(nrule, target)
        return nrule
    }

    override fun toString(): String = "Converter for '${grammar.qualifiedName}'"
}