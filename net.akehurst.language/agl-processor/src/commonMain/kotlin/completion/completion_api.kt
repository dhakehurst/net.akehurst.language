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

package net.akehurst.language.completion.api

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammar.api.GrammarRule
import net.akehurst.language.grammar.api.GrammarSymbol
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.api.processor.CompletionItemKind
import net.akehurst.language.base.api.Definition
import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.Namespace
import net.akehurst.language.expressions.api.Expression

/**
 * The definitions (written in the AGL completion language) that customise the completion items offered for a language.
 *
 * Each [CompletionRule] applies where a grammar rule (or leaf) is expected next in the sentence,
 * optionally only when that is inside another rule (its context).
 */
interface AglCompletionDomain : Domain<CompletionNamespace, CompletionDefinition> {
    /** the rules of all completion sets, in the order they are defined */
    val allCompletionRules: List<CompletionRule>
}

interface CompletionNamespace : Namespace<CompletionDefinition> {
    val completionSet: List<CompletionSet>
}

interface CompletionDefinition : Definition<CompletionDefinition>

interface CompletionSet : CompletionDefinition {
    override val namespace: CompletionNamespace
    val rules: List<CompletionRule>
}

/**
 * `in <context> <forItem> -> <action>`, where forItem is a rule name or a literal, e.g. `'{'`
 */
interface CompletionRule {
    /**
     * the rule that must enclose the position (at any level), null if the rule applies anywhere;
     * a reference to the GrammarRule by its name as written (TP6 a, TP7)
     */
    val context: ResolvableReference<ReferenceKey, GrammarRule>?

    /**
     * the item expected next: a reference, by the text as written, to the GrammarRule (or leaf) with that name,
     * or, when [forLiteral], to the literal (a TerminalSymbol) with that text (TP6 a, David 18 Dec 2026)
     */
    val forItem: ResolvableReference<ReferenceKey, GrammarSymbol>

    /** true when [forItem] is a literal (quoted in the completion language): the rule is for every expected literal with that text */
    val forLiteral: Boolean

    val action: CompletionAction
}

interface CompletionAction

/** add the [items] to the generated items */
interface CompletionActionAdd : CompletionAction {
    val items: List<CompletionItemDefinition>
}

/** leave out the generated items for the rule, and add the [items] */
interface CompletionActionReplace : CompletionAction {
    val items: List<CompletionItemDefinition>
}

/** leave out the generated items for the rule */
interface CompletionActionHide : CompletionAction

/**
 * change the generated items for the rule, a null value keeps the generated value.
 * The values are expressions, see [CompletionItemDefinition].
 * In them `$self` is the generated item (kind, label, text, description), and `$expected` and `$rules` are as for an item.
 */
interface CompletionActionDecorate : CompletionAction {
    val label: Expression?
    val text: Expression?
    val description: Expression?
}

/** expand the rule to [depth] levels of rule references, instead of the depth given in the options */
interface CompletionActionDepth : CompletionAction {
    val depth: Int
}

/**
 * The values are expressions, evaluated each time the items are provided, they must give a String.
 * In them
 * - `$expected` is the name of the rule (or the text of the literal) the item is for (the forItem of the completion rule)
 * - `$rules` is the list of the names of the rules that enclose the position, innermost first
 */
interface CompletionItemDefinition {
    val kind: CompletionItemKind

    /** null for the same as the text */
    val label: Expression?
    val text: Expression

    /** null for no description */
    val description: Expression?
}
