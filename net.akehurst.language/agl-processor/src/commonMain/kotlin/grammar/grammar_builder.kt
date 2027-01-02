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

package net.akehurst.language.grammar.builder

import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.agl.processor.SemanticAnalysisOptionsDefault
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.GrammarRegistry
import net.akehurst.language.api.processor.LanguageRegistry
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.grammar.api.*
import net.akehurst.language.grammar.asm.*
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import net.akehurst.language.regex.api.UnescapedLiteral
import net.akehurst.language.regex.api.UnescapedPattern

@DslMarker
annotation class GrammarBuilderMarker

fun grammarDomain(name: String, namespaces: List<GrammarNamespace> = emptyList(), registry: LanguageRegistry? = null, init: GrammarDomainBuilder.() -> Unit): GrammarDomain {
    val b = GrammarDomainBuilder(SimpleName(name), namespaces)
    b.init()
    val gm = b.build()
    registry?.let { reg ->
        gm.allDefinitions.forEach { reg.registerGrammar(it) }
        val sa = AglGrammarSemanticAnalyser()
        val opts = SemanticAnalysisOptionsDefault(
            sentenceContext = contextFromGrammarRegistry() //TODO:
        )
        sa.analyse(null,gm, LocationMapDefault(), opts)
    }
    return gm
}

@Deprecated("use 'grammarModel' instead")
fun grammar(namespace: String, name: String, init: GrammarBuilder.() -> Unit): Grammar {
    val ns = GrammarNamespaceDefault(QualifiedName(namespace))
    val b = GrammarBuilder(ns, SimpleName(name))
    b.init()
    return b.build()
}

@GrammarBuilderMarker
class GrammarDomainBuilder(
    name: SimpleName,
    namespaces: List<GrammarNamespace>
) {
    private val _options = mutableMapOf<String, String>()
    private val _model = GrammarDomainDefault(name, OptionHolderDefault(null, _options), namespaces)

    fun option(key: String, value: String) {
        _options[key] = value
    }

    fun namespace(qualifiedName: String, init: GrammarNamespaceBuilder.() -> Unit) {
        val b = GrammarNamespaceBuilder(_model, qualifiedName)
        b.init()
        val ns = b.build()
        _model.addNamespace(ns)
    }

    fun build() = _model
}

@GrammarBuilderMarker
class GrammarNamespaceBuilder(
    val grammarDomain: GrammarDomain,
    qualifiedName: String
) {
    private val _options = mutableMapOf<String, String>()
    private val _import = mutableListOf<Import>()
    private val _namespace = GrammarNamespaceDefault(qualifiedName.asQualifiedName, OptionHolderDefault(null, _options), _import)

    fun option(key: String, value: String) {
        _options[key] = value
    }

    fun import(qualifiedName: String) {
        _import.add(Import(qualifiedName))
    }

    fun grammar(name: String, init: GrammarBuilder.() -> Unit) {
        val b = GrammarBuilder(_namespace, SimpleName(name))
        b.init()
        b.build()
    }

    fun build() = _namespace
}

@GrammarBuilderMarker
class GrammarBuilder(
    namespace: GrammarNamespace,
    name: SimpleName,
) {

    private val _options = mutableMapOf<String, String>()
    private val _grammar = GrammarDefault(namespace, name, OptionHolderDefault(null, _options))
    private val _terminals = mutableMapOf<String, Terminal>()

    fun option(key: String, value: String) {
        _options[key] = value
    }

    fun extends(nameOrQName: String) {
        _grammar.extends.add(DefinitionReferenceDefault<Grammar>(_grammar.namespace, nameOrQName.asPossiblyQualifiedName))
    }

    fun extendsGrammar(extended: DefinitionReference<Grammar>) {
        _grammar.extends.add(extended)
    }

//    private fun terminal(value: String, isPattern: Boolean): Terminal {
//        val t = _terminals[value]
//        return if (null == t) {
//            val tt = TerminalDefault(value, isPattern)
//            _terminals[value] = tt
//            tt
//        } else {
//            if (isPattern == t.isPattern) {
//                t
//            } else {
//                error("Error terminal defined as both pattern and literal!")
//            }
//        }
//    }

    private fun createRule(grammarRuleName: GrammarRuleName, overrideKind: OverrideKind?, isSkip: Boolean, isLeaf: Boolean, rhs: RuleItem) = when (overrideKind) {
        null -> {
            val gr = NormalRuleDefault(_grammar, grammarRuleName, isSkip, isLeaf)
            gr.rhs = rhs
            gr
        }

        else -> {
            val gr = OverrideRuleDefault(_grammar, grammarRuleName, isSkip, isLeaf, overrideKind)
            gr.overriddenRhs = rhs
            gr
        }
    }

//    fun terminalLiteral(value: String): Terminal {
//        return terminal(value, false)
//    }
//
//    fun terminalPattern(value: String): Terminal {
//        return terminal(value, true)
//    }

    /** adds [gr] to the grammar; a builder used from code throws when the grammar already has a rule with its name (EC1, EC2) */
    private fun addRule(gr: GrammarRule) {
        check(_grammar.grammarRule.none { it.name == gr.name }) { "Grammar '${_grammar.qualifiedName.value}' already contains a rule named '${gr.name.value}'" }
        _grammar.grammarRule.add(gr)
    }

    fun empty(grammarRuleName: String, overrideKind: OverrideKind? = null, isSkip: Boolean = false, isLeaf: Boolean = false) {
        val rhs = EmptyRuleDefault()
        val gr = createRule(GrammarRuleName(grammarRuleName), overrideKind, isSkip, isLeaf, rhs)
        addRule(gr)
    }

    fun choice(grammarRuleName: String, overrideKind: OverrideKind? = null, isSkip: Boolean = false, isLeaf: Boolean = false, init: ChoiceItemBuilder.() -> Unit) {
        val ib = ChoiceItemBuilder(_grammar.namespace)
        ib.init()
        val items = ib.build()
        val rhs = ChoiceLongestDefault(items)
        val gr = createRule(GrammarRuleName(grammarRuleName), overrideKind, isSkip, isLeaf, rhs)
        addRule(gr)
    }

    /** a rule whose rhs is an ambiguous choice (alternatives separated by '||') **/
    fun choiceAmbiguous(grammarRuleName: String, overrideKind: OverrideKind? = null, isSkip: Boolean = false, isLeaf: Boolean = false, init: ChoiceItemBuilder.() -> Unit) {
        val ib = ChoiceItemBuilder(_grammar.namespace)
        ib.init()
        val items = ib.build()
        val rhs = ChoiceAmbiguousDefault(items)
        val gr = createRule(GrammarRuleName(grammarRuleName), overrideKind, isSkip, isLeaf, rhs)
        addRule(gr)
    }

    fun concatenation(grammarRuleName: String, overrideKind: OverrideKind? = null, isSkip: Boolean = false, isLeaf: Boolean = false, init: ConcatenationItemBuilder.() -> Unit) {
        val ib = ConcatenationItemBuilder(_grammar.namespace)
        ib.init()
        val items = ib.build()
        // reduced as the grammar parser does, e.g. a single item is the rhs itself
        val rhs = ConcatenationDefault(items).reduced()
        val gr = createRule(GrammarRuleName(grammarRuleName), overrideKind, isSkip, isLeaf, rhs)
        addRule(gr)
    }

    fun optional(grammarRuleName: String, overrideKind: OverrideKind? = null, isSkip: Boolean = false, isLeaf: Boolean = false, init: SimpleItemsBuilder.() -> Unit) {
        val ib = SimpleItemsBuilder(_grammar.namespace)
        ib.init()
        val items = ib.build()
        when (items.size) {
            0 -> error("An optional must have one item defined")
            1 -> Unit
            else -> error("An optional must have only one item defined")
        }
        val rhs = OptionalItemDefault(items[0])
        val gr = createRule(GrammarRuleName(grammarRuleName), overrideKind, isSkip, isLeaf, rhs)
        addRule(gr)
    }

    fun list(grammarRuleName: String, min: Int, max: Int, overrideKind: OverrideKind? = null, isSkip: Boolean = false, isLeaf: Boolean = false, init: SimpleItemsBuilder.() -> Unit) {
        val ib = SimpleItemsBuilder(_grammar.namespace)
        ib.init()
        val items = ib.build()
        when (items.size) {
            0 -> error("A simple list must have one item defined")
            1 -> Unit
            else -> error("A simple list must have only one item defined")
        }
        val rhs = SimpleListDefault(min, max, items[0])
        val gr = createRule(GrammarRuleName(grammarRuleName), overrideKind, isSkip, isLeaf, rhs)
        addRule(gr)
    }

    fun separatedList(grammarRuleName: String, min: Int, max: Int, overrideKind: OverrideKind? = null, isSkip: Boolean = false, isLeaf: Boolean = false, init: SimpleItemsBuilder.() -> Unit) {
        val ib = SimpleItemsBuilder(_grammar.namespace)
        ib.init()
        val items = ib.build()
        when (items.size) {
            0 -> error("A separated list must have two items defined - item & separator")
            1 -> error("A separated list must have two items defined - item & separator")
            2 -> Unit
            else -> error("A simple list must have only two items defined - item & separator")
        }
        val rhs = SeparatedListDefault(min, max, items[0], items[1])
        val gr = createRule(GrammarRuleName(grammarRuleName), overrideKind, isSkip, isLeaf, rhs)
        addRule(gr)
    }

    fun preference(itemReference: String, init: PreferenceRuleBuilder.() -> Unit) {
        // as the grammar parser does, the non-terminal has no grammar reference
        val forItem = NonTerminalDefault(null, GrammarRuleName(itemReference))
        val prb = PreferenceRuleBuilder(_grammar, forItem)
        prb.init()
        val pr = prb.build()
        _grammar.preferenceRule.add(pr)
    }

    fun build(): Grammar = _grammar
}

@GrammarBuilderMarker
open class SimpleItemsBuilder(
    val localNamespace: Namespace<Grammar>
) {

    // a simple item, or a group, which may be a choice (a grouped choice is the choice itself, as the grammar parser does)
    private val items = mutableListOf<RuleItem>()

    protected open fun addItem(item: RuleItem) {
        items.add(item)
    }

    fun lit(unescapedValue: String) {
        addItem(TerminalDefault(UnescapedLiteral( unescapedValue).escapedFoAgl, false))
    }

    fun pat(unescapedValue: String) {
        addItem(TerminalDefault(UnescapedPattern(unescapedValue).escapedFoAgl, true))
    }

    fun ebd(embeddedGrammarReference: String, embeddedGoalName: String) {
        val gr = DefinitionReferenceDefault<Grammar>(localNamespace, embeddedGrammarReference.asPossiblyQualifiedName)
        addItem(EmbeddedDefault(GrammarRuleName(embeddedGoalName), gr))
    }

    fun ebd(embeddedGrammarReference: DefinitionReference<Grammar>, embeddedGoalName: String) {
        addItem(EmbeddedDefault(GrammarRuleName(embeddedGoalName), embeddedGrammarReference))
    }

    /** ref(erence) to grammar rule - non-terminal **/
    fun ref(ruleReference: String) {
        addItem(NonTerminalDefault(null, GrammarRuleName(ruleReference)))
    }

    /** ref(erence) to grammar rule [ruleReference] in grammar [grammarReference] - qualified non-terminal **/
    fun ref(ruleReference: String, grammarReference: String) {
        val gr = DefinitionReferenceDefault<Grammar>(localNamespace, grammarReference.asPossiblyQualifiedName)
        addItem(NonTerminalDefault(gr, GrammarRuleName(ruleReference)))
    }

    /** a grouped concatenation **/
    fun grp(init: ConcatenationItemBuilder.() -> Unit) {
        val gb = ConcatenationItemBuilder(localNamespace)
        gb.init()
        val items = gb.build()
        // as the grammar parser does, the content is reduced
        addItem(GroupDefault(ConcatenationDefault(items).reduced()))
    }

    /** a grouped choice **/
    fun chc(init: GroupChoiceBuilder.() -> Unit) {
        val gb = GroupChoiceBuilder(localNamespace)
        gb.init()
        // as the grammar parser does, a grouped choice is the choice itself (not wrapped in a Group)
        addItem(gb.build())
    }

    /** a grouped ambiguous choice **/
    fun chcAmbiguous(init: GroupChoiceBuilder.() -> Unit) {
        val gb = GroupChoiceBuilder(localNamespace)
        gb.init()
        addItem(ChoiceAmbiguousDefault(gb.alternatives))
    }

    open fun build(): List<RuleItem> {
        return items
    }
}

@GrammarBuilderMarker
class ChoiceItemBuilder(localNamespace: Namespace<Grammar>) : SimpleItemsBuilder(localNamespace) {
    private val items = mutableListOf<RuleItem>()

    override fun addItem(item: RuleItem) {
        items.add(item)
    }

    fun concat(init: ConcatenationItemBuilder.() -> Unit) {
        val b = ConcatenationItemBuilder(super.localNamespace)
        b.init()
        val items = b.build()
        // as the grammar parser does, an alternative is reduced, e.g. a single item is the alternative itself
        addItem(ConcatenationDefault(items).reduced())
    }

    override fun build(): List<RuleItem> {
        return items
    }
}

@GrammarBuilderMarker
class ConcatenationItemBuilder(localNamespace: Namespace<Grammar>) : SimpleItemsBuilder(localNamespace) {
    private val items = mutableListOf<RuleItem>()

    override fun addItem(item: RuleItem) {
        items.add(item)
    }

    fun opt(init: SimpleItemsBuilder.() -> Unit) {
        val b = SimpleItemsBuilder(super.localNamespace)
        b.init()
        val items = b.build()
        when (items.size) {
            0 -> error("An optional must have one item defined")
            1 -> Unit
            else -> error("An optional must have only one item defined")
        }
        addItem(OptionalItemDefault(items[0]))
    }

    fun lst(min: Int, max: Int, init: SimpleItemsBuilder.() -> Unit) {
        val b = SimpleItemsBuilder(super.localNamespace)
        b.init()
        val items = b.build()
        when (items.size) {
            0 -> error("A simple list must have one item defined")
            1 -> Unit
            else -> error("A simple list must have only one item defined")
        }
        addItem(SimpleListDefault(min, max, items[0]))
    }

    fun spLst(min: Int, max: Int, init: SimpleItemsBuilder.() -> Unit) {
        val b = SimpleItemsBuilder(super.localNamespace)
        b.init()
        val items = b.build()
        when (items.size) {
            0 -> error("A separated list must have two items defined - item & separator")
            1 -> error("A separated list must have two items defined - item & separator")
            2 -> Unit
            else -> error("A simple list must have only two items defined - item & separator")
        }
        addItem(SeparatedListDefault(min, max, items[0], items[1]))
    }

    override fun build(): List<RuleItem> {
        return items
    }
}

@GrammarBuilderMarker
class GroupChoiceBuilder(val localNamespace: Namespace<Grammar>) {

    val alternatives = mutableListOf<RuleItem>()

    fun alt(init: ConcatenationItemBuilder.() -> Unit) {
        val b = ConcatenationItemBuilder(localNamespace)
        b.init()
        val items = b.build()
        // as the grammar parser does, an alternative is reduced, e.g. a single item is the alternative itself
        val alt = ConcatenationDefault(items).reduced()
        alternatives.add(alt)
    }

    fun build(): Choice {
        return ChoiceLongestDefault(alternatives)
    }
}

@GrammarBuilderMarker
class PreferenceRuleBuilder(
    val grammar: Grammar,
    val forItem: SimpleItem
) {
    val optionList = mutableListOf<PreferenceOption>()

    fun optionLeft(spine: List<String>, choiceIndicator: ChoiceIndicator, choiceNumber: Int, terminals: List<String>) {
        optionList.add(
            PreferenceOptionDefault(
                spine = SpineDefault(spine.map { NonTerminalDefault(null, GrammarRuleName(it)) }),
                choiceIndicator = choiceIndicator,
                choiceNumber = choiceNumber,
                onTerminals = terminals.map { TerminalDefault(UnescapedLiteral(it).escapedFoAgl, false) },
                Associativity.LEFT
            )
        )
    }

    fun optionRight(spine: List<String>, choiceIndicator: ChoiceIndicator, choiceNumber: Int, terminals: List<String>) {
        optionList.add(
            PreferenceOptionDefault(
                spine = SpineDefault(spine.map { NonTerminalDefault(null, GrammarRuleName(it)) }),
                choiceIndicator = choiceIndicator,
                choiceNumber = choiceNumber,
                onTerminals = terminals.map { TerminalDefault(UnescapedLiteral(it).escapedFoAgl, false) },
                Associativity.RIGHT
            )
        )
    }

    /** an option of a line with associativity 'none': two nodes of the line are not ordered, so neither nesting is refused */
    fun optionNone(spine: List<String>, choiceIndicator: ChoiceIndicator, choiceNumber: Int, terminals: List<String>) {
        optionList.add(
            PreferenceOptionDefault(
                spine = SpineDefault(spine.map { NonTerminalDefault(null, GrammarRuleName(it)) }),
                choiceIndicator = choiceIndicator,
                choiceNumber = choiceNumber,
                onTerminals = terminals.map { TerminalDefault(UnescapedLiteral(it).escapedFoAgl, false) },
                Associativity.NONE
            )
        )
    }

    /** an option whose 'on' items (terminals or non-terminals) are given by [onItems] */
    fun option(associativity: Associativity, spine: List<String>, choiceIndicator: ChoiceIndicator, choiceNumber: Int, onItems: SimpleItemsBuilder.() -> Unit) {
        val b = SimpleItemsBuilder(grammar.namespace)
        b.onItems()
        optionList.add(
            PreferenceOptionDefault(
                spine = SpineDefault(spine.map { NonTerminalDefault(null, GrammarRuleName(it)) }),
                choiceIndicator = choiceIndicator,
                choiceNumber = choiceNumber,
                onTerminals = b.build().map { it as SimpleItem },
                associativity
            )
        )
    }

    fun build(): PreferenceRule {
        return PreferenceRuleDefault(
            grammar = grammar,
            forItem = forItem,
            optionList = optionList
        )
    }
}