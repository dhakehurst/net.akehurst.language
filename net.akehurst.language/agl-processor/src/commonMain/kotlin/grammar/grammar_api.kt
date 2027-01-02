/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.grammar.api

import net.akehurst.kotlinx.utils.ReferenceKey
import kotlin.jvm.JvmExposeBoxed
import kotlin.jvm.JvmInline

import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.PublicValueType
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.regex.api.EscapedPattern
import net.akehurst.language.regex.api.EscapedValue
import net.akehurst.language.regex.api.UnescapedValue

//class GrammarException(message: String, cause: Throwable?) : RuntimeException(message, cause)
//class GrammarRuleItemNotFoundException(message: String) : RuntimeException(message)


interface GrammarDomain : Domain<GrammarNamespace, Grammar> {

    val primary get() = this.namespace.lastOrNull()?.definition?.lastOrNull()
}

interface GrammarNamespace : Namespace<Grammar>

interface GrammarItem : Formatable {
    val grammar: Grammar
}

/**
 *
 * The definition of a Grammar. A grammar defines a list of rules and may be defined to extend a number of other Grammars.
 *
 */
interface Grammar : Definition<Grammar> {

    val selfReference: DefinitionReference<Grammar>

    /**
     * the List of grammar references directly extended by this one (non-transitive)
     */
    val extends: List<DefinitionReference<Grammar>>

    val extendsResolved: List<Grammar>

    /**
     * the goal used when a parse names none: the rule named by the option '#defaultGoalRule', else the first non-skip rule written in this grammar,
     * else (a grammar with no rules of its own) the default goal of the extended grammars if there is one or they all agree; null if there is none
     */
    val defaultGoalRule: GrammarRule?

    val grammarRule: List<GrammarRule>
    val preferenceRule: List<PreferenceRule>

    val allGrammarReferencesInRules: List<DefinitionReference<Grammar>>

    /**
     * the references to grammars extended by this one or those it extends (transitive), one per resolved grammar
     */
    val allExtends: List<DefinitionReference<Grammar>>

    /**
     * the OrderedSet of grammars extended by this one or those it extends (transitive)
     */
    val allExtendsResolved: OrderedSet<Grammar>

    /**
     * List of all grammar rules that belong to grammars this one extends (non-transitive)
     */
    val directInheritedGrammarRule: List<GrammarRule>

    /**
     * List of all grammar rules (transitive over extended grammars), including those overridden
     * the order of the rules is the order they are defined in with the top of the grammar extension
     * hierarchy coming first (in extension order where more than one grammar is extended)
     */
    val allGrammarRule: List<GrammarRule>

    /**
     * List of all grammar rules that belong to grammars this one extends (non-transitive)
     * with best-effort to resolve repetition and override
     */
    val directInheritedResolvedGrammarRule: OrderedSet<GrammarRule>

    /**
     * List of all grammar rules that belong to grammars this one extends (transitive)
     * with best-effort to resolve repetition and override
     */
    val allInheritedResolvedGrammarRule: OrderedSet<GrammarRule>

    val resolvedGrammarRule: OrderedSet<GrammarRule>

    /**
     * the List of rules defined by this grammar and those that this grammar extends (transitive),
     * with best-effort to handle repetition and overrides
     * the order of the rules is the order they are defined in with the top of the grammar extension
     * hierarchy coming first (in extension order where more than one grammar is extended)
     */
    val allResolvedGrammarRule: OrderedSet<GrammarRule>

    val allResolvedPreferenceRuleRule: OrderedSet<PreferenceRule>

    /**
     * the preference blocks this grammar inherits, for the rules (and terminals) that have no own block: through two bases the same block once;
     * for a rule taken with 'override E == B1.E', B1's block for E (or none) instead of the others (DP32.17)
     */
    val allInheritedResolvedPreferenceRule: List<PreferenceRule>

    /**
     * the Set of all non-terminal rules in this grammar and those that this grammar extends
     */
    val allResolvedNonTerminalRule: Set<GrammarRule>

    /**
     * DP30a: the rules of the flat grammar that are used, and used only inside leaves (directly or through other such rules):
     * they are inlined as text, so they get no parser rule and no generated type (they are still checked).
     * A rule that is used nowhere, a skip rule and the default goal rule are never in it.
     */
    val allResolvedTextOnlyRuleName: Set<GrammarRuleName>

    /**
     * the Set of all terminals in this grammar and those that this grammar extends
     */
    val allResolvedTerminal: Set<Terminal>

    /**
     * one [TerminalSymbol] for each distinct terminal (by [Terminal.id]) in this grammar and those that this grammar extends,
     * the terminal as a definition, not one of its occurrences (TP6 a, David 18 Dec 2026)
     */
    val allResolvedTerminalSymbol: List<TerminalSymbol>

    /** the [TerminalSymbol] with the given id ('x' for a literal, "x" for a pattern), null if this grammar has no such terminal */
    fun findAllResolvedTerminalSymbolOrNull(id: String): TerminalSymbol?

    /**
     * the Set of all terminals that are part of skip rules in this grammar and those that this grammar extends
     */
    val allResolvedSkipTerminal: Set<Terminal>

    val allResolvedEmbeddedRules: Set<Embedded>

    val allResolvedEmbeddedGrammars: Set<Grammar>

    fun findOwnedGrammarRuleOrNull(ruleName: GrammarRuleName): GrammarRule?

    /**
     * find rule with given name in all rules that this grammar extends - but not in this grammar
     */
    fun findInheritedGrammarRuleList(ruleName: GrammarRuleName): List<GrammarRule>

    /**
     * the rules with the given name as resolved in each directly extended grammar (so an override in a base replaces what it overrides),
     * one entry per different rule: more than one means the bases define the name differently
     */
    fun findInheritedResolvedGrammarRuleList(ruleName: GrammarRuleName): List<GrammarRule>

    /**
     * find rule with given name in all rules from this grammar and ones that this grammar extends
     */
    fun findAllGrammarRuleList(ruleName: GrammarRuleName): List<GrammarRule>

    fun findAllGrammarRuleOrNull(ruleName: GrammarRuleName): GrammarRule?

    fun findAllTerminalByPattern(terminalPattern: EscapedPattern): Terminal

    fun findAllResolvedEmbeddedGrammars(found:Set<Grammar> = emptySet()) : Set<Grammar>

}

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class GrammarRuleName @JvmExposeBoxed constructor(override val value: String) : PublicValueType {
    override fun toString(): String = value
}

/** RQ10 (David 23 Dec 2026): a reference to a grammar rule is keyed by a [ReferenceKey] of one part, the rule name (an object, so that JS export names do not clash) */
object GrammarRuleNameExt {
    val GrammarRuleName.asReferenceKey: ReferenceKey get() = ReferenceKey(listOf(value))
    val ReferenceKey.asGrammarRuleName: GrammarRuleName get() = GrammarRuleName(asString("."))
}

interface PreferenceRule : GrammarItem {
    val forItem: SimpleItem
    val optionList: List<PreferenceOption>
}

enum class Associativity { LEFT, RIGHT, NONE }
enum class ChoiceIndicator { NONE, EMPTY, ITEM, NUMBER }

interface PreferenceOption : Formatable {
    val spine: Spine
    val choiceIndicator: ChoiceIndicator
    val choiceNumber: Int
    val onTerminals: List<SimpleItem>
    val associativity: Associativity
}

interface Spine {
    val parts: List<NonTerminal>
}

/**
 * A symbol of a grammar that other languages refer to, e.g. the item of a completion rule:
 * a [GrammarRule] or a [TerminalSymbol] (TP22).
 */
interface GrammarSymbol

interface GrammarRule : GrammarItem, GrammarSymbol {
    val name: GrammarRuleName
    val qualifiedName: QualifiedName
    val isOverride: Boolean
    val isSkip: Boolean
    val isLeaf: Boolean
    val isOneEmbedded: Boolean
    val rhs: RuleItem

    /** a leaf rule as one terminal, its references resolved in the grammar that defines this rule */
    val compressedLeaf: Terminal

    /**
     * a leaf rule as one terminal, its references resolved in [targetGrammar]:
     * when [targetGrammar] extends the grammar of this rule and overrides a rule this leaf references, the override is used.
     */
    fun compressedLeafFor(targetGrammar: Grammar): Terminal
}

interface NormalRule : GrammarRule {
}

enum class OverrideKind {
    /** '=' replace references to the original rule with this one */
    REPLACE,
    /** '+=|' either append this as another option or convert the original to a choice and append this option */
    APPEND_ALTERNATIVE,
    /** '==' when a rule is inherited via multiple inheritance paths (i.e. diamond), specify which one to use */
    SUBSTITUTION //TODO: document this!
}

interface OverrideRule : GrammarRule {
    val overrideKind: OverrideKind
    val overriddenRhs: RuleItem

    /** true if the written right-hand side is a choice in brackets, '+=| (c || d)': then an append adds it as one alternative (DP32.18) */
    val writtenInBrackets: Boolean

    /** the 'skip' marker as written; [isSkip] is this for a replacing override, the overridden rule's marker for '+=|' and '==' (C15a) */
    val writtenIsSkip: Boolean

    /** the 'leaf' marker as written; [isLeaf] is this for a replacing override, the overridden rule's marker for '+=|' and '==' (C15a) */
    val writtenIsLeaf: Boolean

    /** the rule that this one overrides (for '==' the rule of the named grammar), null if there is none or it is not unique */
    val overriddenRuleOrNull: GrammarRule?
}

/**
 * DP28 (V3): 'override r == B.r' is the rule 'B.r' itself, so two equal substitutions (or a substitution and the rule it takes) reached through
 * two bases are the same rule, not a conflict. This is the rule a substitution stands for (following substitutions of substitutions), the rule itself otherwise.
 */
val GrammarRule.substitutionOrigin: GrammarRule
    get() {
        var r: GrammarRule = this
        val seen = mutableSetOf<GrammarRule>()
        while (r is OverrideRule && r.overrideKind == OverrideKind.SUBSTITUTION && seen.add(r)) {
            r = r.overriddenRuleOrNull ?: return r
        }
        return r
    }

interface RuleItem {
    val owningRule: GrammarRule
    val allTerminal: Set<Terminal>
    val allNonTerminal: Set<NonTerminal>
    val allEmbedded: Set<Embedded>

    /**
     * set of all terminals ar start of this item
     * non-terminals are not recursed into
     */
    val firstTerminal: Set<Terminal>

    /**
     * set of all Tangible items (Terminal, NonTerminal, Empty) ar start of this item
     * non-terminals are not recursed into
     */
    val firstTangible: Set<TangibleItem>

    /**
     * set of all first Tangible items, following non-terminals that are not leaf items
     */
    val firstTangibleRecursive: Set<TangibleItem>

    /**
     * set of all first Concatenations, following non-terminals
     */
    val firstConcatenationRecursive: Set<Concatenation>

    /**
     * The item at the index (not child number) given
     */
    fun subItem(index: Int): RuleItem

    fun itemsForChild(childNumber: Int): Set<RuleItem>

    fun setOwningRule(rule: GrammarRule, indices: List<Int>) //TODO: make internal not on interface
}

interface Choice : RuleItem {
    val alternative: List<RuleItem>
}

interface Concatenation : RuleItem {
    val items: List<RuleItem>
}

interface ConcatenationItem : RuleItem

interface ChoiceLongest : Choice
interface ChoiceAmbiguous : Choice

interface OptionalItem : ConcatenationItem {
    val item: RuleItem
}

interface SimpleItem : ConcatenationItem
interface ListOfItems : ConcatenationItem {
    val min: Int
    val max: Int
    val item: RuleItem
}

interface SimpleList : ListOfItems
interface SeparatedList : ListOfItems {
    val separator: RuleItem
    // val associativity: SeparatedListKind
}

enum class SeparatedListKind { Flat, Left, Right }

interface Group : SimpleItem {
    val groupedContent: RuleItem
}

interface TangibleItem : SimpleItem {
    // val name: RuleName
}

interface EmptyRule : TangibleItem
interface Terminal : TangibleItem {
    /**
     * id of the terminal is its value enclosed in '' or ""
     */
    val id: String
    val isLiteral: Boolean
    val isPattern: Boolean

    /**
     * with characters special to AGL (i.e. ") having a \ before
     */
    val escapedValue: EscapedValue

    /**
     * with characters special to AGL (i.e. ") not escaped
     */
    val unescapedValue: UnescapedValue
}

/**
 * A terminal of a grammar as a definition: one for each distinct terminal (literal or pattern) of the grammar,
 * whereas a [Terminal] is one occurrence of it in the right-hand side of a rule.
 * Referred to by other languages (style, completion) by [id].
 */
interface TerminalSymbol : GrammarSymbol {
    val grammar: Grammar

    /** the value enclosed in '' (a literal) or "" (a pattern), as [Terminal.id] */
    val id: String
    val isPattern: Boolean
    val escapedValue: EscapedValue

    /** the occurrences of the terminal in the rules of [grammar] (and those it extends) */
    val occurrence: List<Terminal>
}

interface NonTerminal : TangibleItem {
    /**
     * the name of the referenced rule. It is deliberately a name and not a reference (TP19): the rule is looked up in the
     * grammar being built (late binding), so with an extending grammar that overrides the rule there is no single target.
     * Use [referencedRule] with the grammar being built.
     */
    val ruleReference: GrammarRuleName
    val targetGrammar: DefinitionReference<Grammar>?
    fun referencedRuleOrNull(targetGrammar: Grammar): GrammarRule?
    fun referencedRule(targetGrammar: Grammar): GrammarRule
}

interface Embedded : TangibleItem {
    /**
     *  Name of the nonTerminal to start from in the embedded Grammar
     *  (== this.name)
     **/
    val embeddedGoalName: GrammarRuleName

    /**
     * The Grammar to embed
     */
    val embeddedGrammarReference: DefinitionReference<Grammar>

    fun referencedRule(targetGrammar: Grammar): GrammarRule
}