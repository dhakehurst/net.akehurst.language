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

import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.grammar.api.*
import net.akehurst.language.regex.api.EscapedValue

sealed class RuleItemAbstract : RuleItem {

    protected var _owningRule: GrammarRule? = null

    override val owningRule: GrammarRule get() = this._owningRule ?: error("Internal Error: owningRule must be set")

    var index: List<Int>? = null

    abstract override val allTerminal: Set<Terminal>

    abstract override val allNonTerminal: Set<NonTerminal>

}

/**
 * text of an item where the grammar syntax needs a single item (an item of a concatenation, a list item or separator,
 * an alternative of a choice). The parser stores a grouped choice '( a | b )' as a bare Choice (no Group),
 * so a Choice (or a Concatenation of more than one item) must be printed inside parentheses here,
 * otherwise the printed grammar has a different meaning.
 */
internal fun RuleItem.asNestedString(): String = when (this) {
    is Choice -> "( $this )"
    is Concatenation -> when (this.items.size) {
        1 -> this.items[0].asNestedString()
        else -> "( $this )"
    }

    else -> this.toString()
}

class ConcatenationDefault(override val items: List<RuleItem>) : RuleItemAbstract(), Concatenation {

    override val allTerminal: Set<Terminal> by lazy {
        this.items.flatMap { it.allTerminal }.toSet()
    }

    override val allNonTerminal: Set<NonTerminal> by lazy {
        this.items.flatMap { it.allNonTerminal }.toSet()
    }

    override val allEmbedded: Set<Embedded> by lazy {
        this.items.flatMap { it.allEmbedded }.toSet()
    }

    override val firstTerminal: Set<Terminal> get() = items[0].firstTerminal
    override val firstTangible: Set<TangibleItem> get() = items[0].firstTangible
    override val firstTangibleRecursive: Set<TangibleItem> get() = items[0].firstTangibleRecursive
    override val firstConcatenationRecursive: Set<Concatenation> get() = setOf(this)

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
        var i: Int = 0
        this.items.forEach {
            val nextIndex: List<Int> = indices + (i++)
            it.setOwningRule(rule, nextIndex)
        }
    }

    override fun subItem(index: Int): RuleItem {
        return this.items.get(index)
    }

    override fun itemsForChild(childNumber: Int): Set<RuleItem> = this.items.getOrNull(childNumber)?.let { setOf(it) } ?: emptySet()

    override fun toString(): String = this.items.joinToString(separator = " ") { it.asNestedString() }

}

sealed class ChoiceAbstract(
    override val alternative: List<RuleItem>
) : RuleItemAbstract(), Choice {

    override val allTerminal: Set<Terminal> by lazy {
        this.alternative.flatMap { it.allTerminal }.toSet()
    }

    override val allNonTerminal: Set<NonTerminal> by lazy {
        this.alternative.flatMap { it.allNonTerminal }.toSet()
    }

    override val allEmbedded: Set<Embedded> by lazy {
        this.alternative.flatMap { it.allEmbedded }.toSet()
    }

    override val firstTerminal: Set<Terminal> get() = alternative.flatMap { it.firstTerminal }.toSet()
    override val firstTangible: Set<TangibleItem> get() = alternative.flatMap { it.firstTangible }.toSet()
    override val firstTangibleRecursive: Set<TangibleItem> get() = alternative.flatMap { it.firstTangibleRecursive }.toSet()
    override val firstConcatenationRecursive: Set<Concatenation> get() = alternative.flatMap { it.firstConcatenationRecursive }.toSet()

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
        var i: Int = 0
        this.alternative.forEach {
            val nextIndex: List<Int> = indices + (i++)
            it.setOwningRule(rule, nextIndex)
        }
    }

    override fun subItem(index: Int): RuleItem {
        return this.alternative.get(index)
    }

    override fun itemsForChild(childNumber: Int): Set<RuleItem> = when (childNumber) {
        0 -> alternative.toSet()
        else -> emptySet()
    }

    protected abstract val separatorText: String

    override fun toString(): String = this.alternative.joinToString(separator = " $separatorText ") {
        when (it) {
            is Choice -> "( $it )"
            else -> it.toString()
        }
    }

}

class ChoiceLongestDefault(override val alternative: List<RuleItem>) : ChoiceAbstract(alternative), ChoiceLongest {
    override val separatorText: String get() = "|"
}

class ChoiceAmbiguousDefault(override val alternative: List<RuleItem>) : ChoiceAbstract(alternative), ChoiceAmbiguous {
    override val separatorText: String get() = "||"
}

sealed class ConcatenationItemAbstract : RuleItemAbstract(), ConcatenationItem {}

class OptionalItemDefault(
    override val item: RuleItem
) : ConcatenationItemAbstract(), OptionalItem {

    override val allTerminal: Set<Terminal> get() = this.item.allTerminal

    override val allNonTerminal: Set<NonTerminal> get() = this.item.allNonTerminal

    override val allEmbedded: Set<Embedded> get() = this.item.allEmbedded

    override val firstTerminal: Set<Terminal> get() = item.firstTerminal
    override val firstTangible: Set<TangibleItem> get() = item.firstTangible
    override val firstTangibleRecursive: Set<TangibleItem> get() = item.firstTangibleRecursive
    override val firstConcatenationRecursive: Set<Concatenation> get() = item.firstConcatenationRecursive

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
        val nextIndex: List<Int> = indices + 0
        this.item.setOwningRule(rule, nextIndex)
    }

    override fun subItem(index: Int): RuleItem {
        return if (0 == index) this.item else error("subitem ${index} not found")
    }

    override fun itemsForChild(childNumber: Int): Set<RuleItem> = when (childNumber) {
        0 -> setOf(item)
        else -> emptySet()
    }

    override fun toString(): String = when (item) {
        is Choice -> "($item)?"
        is Concatenation -> "($item)?"
        else -> "$item?"
    }

}

sealed class SimpleItemAbstract : ConcatenationItemAbstract(), SimpleItem {
    //abstract val name: RuleName
}

class GroupDefault(
    override val groupedContent: RuleItem
) : SimpleItemAbstract(), Group {

    override val allTerminal: Set<Terminal> get() = this.groupedContent.allTerminal

    override val allNonTerminal: Set<NonTerminal> get() = this.groupedContent.allNonTerminal

    override val allEmbedded: Set<Embedded> get() = this.groupedContent.allEmbedded

    override val firstTerminal: Set<Terminal> get() = this.groupedContent.firstTerminal
    override val firstTangible: Set<TangibleItem> get() = this.groupedContent.firstTangible
    override val firstTangibleRecursive: Set<TangibleItem> get() = this.groupedContent.firstTangibleRecursive
    override val firstConcatenationRecursive: Set<Concatenation> get() = this.groupedContent.firstConcatenationRecursive

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
        val nextIndex: List<Int> = indices + 0
        this.groupedContent.setOwningRule(rule, nextIndex)
    }

    override fun subItem(index: Int): RuleItem {
        return if (0 == index) this.groupedContent else error("subitem ${index} not found")
    }

    override fun itemsForChild(childNumber: Int): Set<RuleItem> = when (childNumber) {
        0 -> setOf(groupedContent)
        else -> emptySet()
    }

    override fun toString(): String = "( $groupedContent )"
}

sealed class TangibleItemAbstract() : SimpleItemAbstract(), TangibleItem {
    override val firstTangible: Set<TangibleItem> get() = setOf(this)

    override fun itemsForChild(childNumber: Int): Set<RuleItem> = emptySet()
}

class EmptyRuleDefault : TangibleItemAbstract(), EmptyRule {

    override val allTerminal: Set<Terminal> get() = emptySet()

    override val allNonTerminal: Set<NonTerminal> get() = emptySet()

    override val allEmbedded: Set<Embedded> get() = emptySet()

    override val firstTerminal: Set<Terminal> get() = emptySet()

    override val firstTangibleRecursive: Set<Terminal> get() = emptySet()
    override val firstConcatenationRecursive: Set<Concatenation> get() = emptySet()

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
    }

    override fun subItem(index: Int): RuleItem {
        error("subitem ${index} not found")
    }

    override fun toString(): String = "/* empty */"
}

class TerminalDefault(
    override val escapedValue: EscapedValue,
    override val isPattern: Boolean
) : TangibleItemAbstract(), Terminal {

    companion object {
        /**
         * the id of a terminal: its escaped value enclosed in '' (literal) or "" (pattern).
         * A literal and a pattern with the same text are different terminals (e.g. '.' and "."), so they have different ids.
         */
        fun idFor(escapedValue: EscapedValue, isPattern: Boolean): String =
            if (isPattern) "\"${escapedValue.value}\"" else "'${escapedValue.value}'"
    }

    override val id: String = idFor(escapedValue, isPattern)

    override val unescapedValue get() = escapedValue.unescapedFromAgl

    override val isLiteral: Boolean get() = isPattern.not()

    override val allTerminal: Set<Terminal> get() = setOf(this) //emptySet()

    override val allNonTerminal: Set<NonTerminal> get() = emptySet()

    override val allEmbedded: Set<Embedded> get() = emptySet()

    override val firstTerminal: Set<Terminal> get() = setOf(this)

    override val firstTangibleRecursive: Set<Terminal> get() = setOf(this)
    override val firstConcatenationRecursive: Set<Concatenation> get() = emptySet()

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
    }

    override fun subItem(index: Int): RuleItem {
        error("subitem ${index} not found")
    }

    override fun toString(): String = if (isPattern) {
        "\"${escapedValue.value}\""
    } else {
        "'${escapedValue.value}'"
    }
}

class NonTerminalDefault(
    override val targetGrammar: DefinitionReference<Grammar>?,
    override val ruleReference: GrammarRuleName
) : TangibleItemAbstract(), NonTerminal {

    override val allTerminal: Set<Terminal> get() = emptySet()

    override val allNonTerminal: Set<NonTerminal> get() = setOf(this)

    override val allEmbedded: Set<Embedded> get() = emptySet()

    override val firstTerminal: Set<Terminal> get() = emptySet()

    override val firstTangibleRecursive: Set<TangibleItem>
        get() {
            val refRule = this.referencedRule(this.owningRule.grammar)
            return when {
                refRule.isLeaf -> setOf(this)
                else -> refRule.rhs.firstTangibleRecursive
            }
        }
    override val firstConcatenationRecursive: Set<Concatenation>
        get() {
            val refRule = this.referencedRule(this.owningRule.grammar)
            return when {
                refRule.isLeaf -> emptySet()
                else -> refRule.rhs.firstConcatenationRecursive
            }
        }

    override fun referencedRuleOrNull(targetGrammar: Grammar): GrammarRule? =
        this.targetGrammar?.resolved?.findAllGrammarRuleOrNull(this.ruleReference)
            ?: targetGrammar.findAllGrammarRuleOrNull(this.ruleReference)

    override fun referencedRule(targetGrammar: Grammar): GrammarRule {
        return referencedRuleOrNull(targetGrammar)
            ?: error("Grammar Rule '$ruleReference' not found in grammar '${targetGrammar.qualifiedName}'")
    }

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
    }

    override fun subItem(index: Int): RuleItem {
        error("subitem ${index} not found")
    }

    override fun toString(): String = when (targetGrammar) {
        null -> ruleReference.value
        else -> "${targetGrammar.reference.asString(".")}.${ruleReference.value}"
    }
}

class EmbeddedDefault(
    override val embeddedGoalName: GrammarRuleName,
    override val embeddedGrammarReference: DefinitionReference<Grammar>
) : TangibleItemAbstract(), Embedded {

    val resolvedGrammarRule: GrammarRule? get() = embeddedGrammarReference.resolved?.findAllGrammarRuleOrNull(embeddedGoalName)

    override val allTerminal: Set<Terminal> get() = emptySet()

    override val allNonTerminal: Set<NonTerminal> get() = emptySet()

    override val allEmbedded: Set<Embedded> get() = setOf(this)

    override val firstTerminal: Set<Terminal> get() = emptySet()
    override val firstTangibleRecursive: Set<TangibleItem>
        get() = resolvedGrammarRule?.rhs?.firstTangibleRecursive ?: error("Embedded RuleItem is not resolved!")
    override val firstConcatenationRecursive: Set<Concatenation>
        get() = resolvedGrammarRule?.rhs?.firstConcatenationRecursive ?: error("Embedded RuleItem is not resolved!")

    override fun referencedRule(targetGrammar: Grammar): GrammarRule {
        return targetGrammar.findAllGrammarRuleOrNull(this.embeddedGoalName) ?: error("Grammar GrammarRule '$embeddedGoalName' not found in grammar '${targetGrammar.name}'")
    }

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
    }

    override fun subItem(index: Int): RuleItem {
        error("subitem ${index} not found")
    }

    override fun toString(): String = "${embeddedGrammarReference.reference.asString(".")}::$embeddedGoalName"
}

sealed class ListOfItemsAbstract(
) : ConcatenationItemAbstract(), ListOfItems {
    override val firstTerminal: Set<Terminal> get() = item.firstTerminal
    override val firstTangible: Set<TangibleItem> get() = this.item.firstTangible
    override val firstTangibleRecursive: Set<TangibleItem> get() = this.item.firstTangibleRecursive
    override val firstConcatenationRecursive: Set<Concatenation> get() = this.item.firstConcatenationRecursive
}

class SimpleListDefault(
    override val min: Int,
    override val max: Int,
    override val item: RuleItem
) : ListOfItemsAbstract(), SimpleList {

    override val allTerminal: Set<Terminal> get() = this.item.allTerminal

    override val allNonTerminal: Set<NonTerminal> get() = this.item.allNonTerminal

    override val allEmbedded: Set<Embedded> get() = this.item.allEmbedded

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
        val nextIndex: List<Int> = indices + 0
        this.item.setOwningRule(rule, nextIndex)
    }

    override fun subItem(index: Int): RuleItem {
        return if (0 == index) this.item else error("subitem ${index} not found")
    }

    override fun itemsForChild(childNumber: Int): Set<RuleItem> = when {
        -1 != max && childNumber > max -> emptySet()
        else -> setOf(item)
    }

    override fun toString(): String {
        val mult = when {
            0 == min && 1 == max -> "?"
            0 == min && -1 == max -> "*"
            1 == min && -1 == max -> "+"
            -1 == max -> " $min+"
            else -> " $min..$max"
        }
        return "${item.asNestedString()}$mult"
    }
}

class SeparatedListDefault(
    override val min: Int,
    override val max: Int,
    override val item: RuleItem,
    override val separator: RuleItem,
    //override val associativity: SeparatedListKind
) : ListOfItemsAbstract(), SeparatedList {

    override val allTerminal: Set<Terminal> get() = this.item.allTerminal + this.separator.allTerminal

    override val allNonTerminal: Set<NonTerminal> get() = this.item.allNonTerminal + this.separator.allNonTerminal

    override val allEmbedded: Set<Embedded> get() = this.item.allEmbedded + this.separator.allEmbedded

    override fun setOwningRule(rule: GrammarRule, indices: List<Int>) {
        this._owningRule = rule
        this.index = indices
        val nextIndex: List<Int> = indices + 0
        this.item.setOwningRule(rule, nextIndex)
        this.separator.setOwningRule(rule, nextIndex)
    }

    override fun subItem(index: Int): RuleItem {
        return when (index) {
            0 -> this.item
            1 -> this.separator
            else -> error("subitem ${index} not found")
        }
    }

    override fun itemsForChild(childNumber: Int): Set<RuleItem> = when {
        -1 != max && childNumber > max -> emptySet()
        else -> when (childNumber % 2) {
            0 -> setOf(item)
            1 -> setOf(separator)
            else -> error("Internal error: should not happen!")
        }
    }

    override fun toString(): String {
        val mult = when {
            0 == min && 1 == max -> "?"
            0 == min && -1 == max -> "*"
            1 == min && -1 == max -> "+"
            -1 == max -> " $min+"
            else -> " $min..$max"
        }
        return "[${item.asNestedString()} / ${separator.asNestedString()}]$mult"
    }
}
/**
 * The rule item that a concatenation is reduced to, as the grammar parser (AglGrammarSyntaxAnalyser) does it
 * for the rhs of a rule, an alternative of a choice and the content of a group;
 * the grammar builder does the same, so that a built grammar and a parsed grammar are the same.
 * A concatenation of one item is that item, unless the item is a group of a concatenation;
 * a group of a choice is the choice.
 */
fun Concatenation.reduced(): RuleItem {
    return when (this.items.size) {
        1 -> when (val item = this.items[0]) {
            is TangibleItem -> item
            is OptionalItem -> item
            is ListOfItems -> item
            is Choice -> item
            is Group -> {
                val content = item.groupedContent
                when (content) {
                    is Choice -> content
                    else -> this
                }
            }

            else -> error("Internal Error: subtype of ConcatenationItem not handled - ${item::class.simpleName}")
        }

        else -> this
    }
}

/**
 * a copy of this item and all its sub-items, not yet owned by a rule (see [RuleItem.setOwningRule]);
 * used where a rule is made from the items of another rule (an appending override), so the items of that rule keep their owner
 */
internal fun RuleItem.deepCopy(): RuleItem = when (this) {
    is ConcatenationDefault -> ConcatenationDefault(items.map { it.deepCopy() })
    is ChoiceLongestDefault -> ChoiceLongestDefault(alternative.map { it.deepCopy() })
    is ChoiceAmbiguousDefault -> ChoiceAmbiguousDefault(alternative.map { it.deepCopy() })
    is OptionalItemDefault -> OptionalItemDefault(item.deepCopy())
    is GroupDefault -> GroupDefault(groupedContent.deepCopy())
    is EmptyRuleDefault -> EmptyRuleDefault()
    is TerminalDefault -> TerminalDefault(escapedValue, isPattern)
    is NonTerminalDefault -> NonTerminalDefault(targetGrammar, ruleReference)
    is EmbeddedDefault -> EmbeddedDefault(embeddedGoalName, embeddedGrammarReference)
    is SimpleListDefault -> SimpleListDefault(min, max, item.deepCopy())
    is SeparatedListDefault -> SeparatedListDefault(min, max, item.deepCopy(), separator.deepCopy())
    else -> error("Internal Error: subtype of RuleItem not handled - ${this::class.simpleName}")
}
