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

import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.regex.api.EscapedValue
import net.akehurst.language.grammar.api.Terminal
import net.akehurst.language.grammar.api.TerminalSymbol
import net.akehurst.language.base.asm.optionsAsString
import net.akehurst.kotlinx.collections.*
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.asm.DomainAbstract
import net.akehurst.language.base.asm.NamespaceAbstract
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.grammar.api.*
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.regex.api.EscapedPattern


class GrammarDomainDefault(
    override val name: SimpleName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    namespace: List<GrammarNamespace> = emptyList()
) : GrammarDomain, DomainAbstract<GrammarNamespace, Grammar>(namespace,options) {

    override fun hashCode(): Int = arrayOf(name, namespace).contentHashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is GrammarDomain -> false
        this.name != other.name -> false
        this.namespace != other.namespace -> false
        else -> true
    }

    override fun toString(): String = "GrammarDomain '$name'"
}

@Deprecated("Just use a GrammarDomain", ReplaceWith("Just use a GrammarDomain"))
fun Grammar.asGrammarDomain(): GrammarDomain = GrammarDomainDefault(this.name, OptionHolderDefault(null, emptyMap()), listOf(this.namespace as GrammarNamespace))

class GrammarNamespaceDefault(
    override val qualifiedName: QualifiedName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    import: List<Import> = emptyList()
) : GrammarNamespace, NamespaceAbstract<Grammar>(options, import) {

}

/**
 * ID -> qualifiedName
 */
class GrammarDefault(
    namespace: GrammarNamespace,
    name: SimpleName,
    options: OptionHolder
) : GrammarAbstract(namespace, name,options) {

    companion object {
        fun fromString() {

        }
    }

    /**
     * the one default goal (A28, B32a, DP25a, DP32.16): the rule named by the option '#defaultGoalRule', otherwise the first non-skip rule written in this grammar
     * that is not an override; a grammar with no such rule of its own takes the default goal of its extended grammars when the bases that have one agree
     * (same rule name; a base with no goal does not count, a base whose own bases disagree is a disagreement)
     * (the name binds late: after 'override S = ...' the goal 'S' is the overriding rule);
     * otherwise there is none (a parse then needs a goal)
     */
    override val defaultGoalRule: GrammarRule?
        get() = when (val goal = defaultGoalNameOf(this)) {
            is DefaultGoalName.Named -> findAllGrammarRuleOrNull(goal.name)
            else -> null
        }
}

internal sealed class DefaultGoalName {
    object None : DefaultGoalName()
    object Disagreement : DefaultGoalName()
    data class Named(val name: GrammarRuleName) : DefaultGoalName()
}

/** DP32.16: the name of the default goal of [grammar], by the option, its own first rule, or the agreeing bases */
internal fun defaultGoalNameOf(grammar: Grammar): DefaultGoalName {
    val optionGoal = grammar.options.get<String?>(AglGrammar.OPTION_defaultGoalRule)
    val own = grammar.grammarRule.firstOrNull { it.isSkip.not() && it !is OverrideRule }
    return when {
        null != optionGoal -> DefaultGoalName.Named(GrammarRuleName(optionGoal))
        null != own -> DefaultGoalName.Named(own.name)
        else -> {
            val fromBases = grammar.extendsResolved.map { defaultGoalNameOf(it) }.filter { it != DefaultGoalName.None }
            when {
                fromBases.isEmpty() -> DefaultGoalName.None
                fromBases.any { it == DefaultGoalName.Disagreement } -> DefaultGoalName.Disagreement
                1 == fromBases.toSet().size -> fromBases.first()
                else -> DefaultGoalName.Disagreement
            }
        }
    }
}

abstract class GrammarAbstract(
    final override val namespace: GrammarNamespace,
    final override val name: SimpleName,
    override val options: OptionHolder,
) : Grammar {

    private companion object {
        fun resolve(rule: GrammarRule, inheritedRules: List<GrammarRule>): GrammarRule? {
            return when {
                rule is OverrideRule -> {
                    val overridden = inheritedRules.find { it.name == rule.name }
                    when (overridden) {
                        null -> {
                            // overridden rule not found, so add it as a NormalRule to enable best-effort, though this is an error
                            val nr = NormalRuleDefault(rule.grammar, rule.name, rule.isSkip, rule.isLeaf)
                            nr.rhs = (rule as OverrideRule).overriddenRhs
                            nr.rhs.setOwningRule(nr, emptyList())
                            nr
                        }

                        else -> rule
                    }
                }

                else -> {
                    val overriddenBy = inheritedRules.find { it.name == rule.name && it is OverrideRule }
                    when (overriddenBy) {
                        null -> rule
                        else -> overriddenBy
                    }
                }
            }
        }
    }

    init {
        namespace.addDefinition(this)
    }

    override val selfReference by lazy {
        DefinitionReferenceDefault<Grammar>(this.namespace, this.name).also {
            it.resolved = this
        }
    }

    override val qualifiedName: QualifiedName get() = namespace.qualifiedName.append(name)

    override val extends = mutableListOf<DefinitionReference<Grammar>>()

    override val grammarRule = mutableListOf<GrammarRule>()
    override val preferenceRule = mutableListOf<PreferenceRule>()

    override val allGrammarReferencesInRules: List<DefinitionReference<Grammar>> by lazy {
        val refs: List<DefinitionReference<Grammar>> = allGrammarRule.flatMap {
            when {
                it is OverrideRule -> {
                    if (it.overriddenRhs is NonTerminal) {
                        (it.overriddenRhs as NonTerminal).targetGrammar?.let { listOf(it) } ?: emptyList<DefinitionReference<Grammar>>()
                    } else {
                        emptyList<DefinitionReference<Grammar>>()
                    }
                }

                else -> {
                    it.rhs.allEmbedded.map {
                        it.embeddedGrammarReference
                    }
                }
            }
        }

        this.extends + refs
    }

    override val extendsResolved: List<Grammar> get() = extends.mapNotNull { it.resolved }

    override val allExtends: List<DefinitionReference<Grammar>> by lazy {
        // references are equal by the name as written (kotlinx rule), and the same name can mean different grammars,
        // so keep one reference per resolved grammar (by identity), and every unresolved reference
        val result = mutableListOf<DefinitionReference<Grammar>>()
        (extends.flatMap { it.resolved?.allExtends ?: emptyList() } + extends).forEach { r ->
            val target = r.resolved
            val dup = result.any { it === r || (null != target && it.resolved === target) }
            if (dup.not()) result.add(r)
        }
        result
    }

    override val allExtendsResolved: OrderedSet<Grammar>
        get() {
            return allExtends.flatMap {
                it.resolved?.allExtendsResolved ?: orderedSetOf()
            }.toOrderedSet() + extendsResolved
        }

    override val directInheritedGrammarRule: List<GrammarRule> by lazy {
        val inheritedRules = this.extends.flatMap { it.resolved?.grammarRule ?: emptyList() }
        inheritedRules
    }

    override val allGrammarRule: List<GrammarRule> by lazy {
        val inheritedRules = this.extends.flatMap { it.resolved?.allGrammarRule ?: emptyList() }
        inheritedRules + grammarRule
    }

    override val directInheritedResolvedGrammarRule: OrderedSet<GrammarRule> by lazy {
        val resolvedRules = linkedMapOf<GrammarRuleName, GrammarRule>() //use linkedMap so order stays the same
        val inheritedRules = this.extends.flatMap { it.resolved?.resolvedGrammarRule ?: emptyList() }
        inheritedRules.forEach { rule ->
            val r = resolve(rule, inheritedRules) ?: rule
            resolvedRules[r.name] = r
        }
        resolvedRules.values.toOrderedSet()
    }

    override val allInheritedResolvedGrammarRule: OrderedSet<GrammarRule> by lazy {
//        val resolvedRules = linkedSetOf<GrammarRule>() //use linkedMap so order stays the same
//        val inheritedRules = this.extends.flatMap { it.resolved?.allResolvedGrammarRule ?: emptyList() }
//        inheritedRules.forEach { rule ->
//            val r = resolve(rule, inheritedRules) ?: rule
//            resolvedRules.add(r)
//        }
//        resolvedRules.toOrderedSet()
        // DP32.12: a hidden rule 'R$base' is not inherited by name, it comes with the rule entry R it belongs to
        this.extends.flatMap { it.resolved?.allResolvedGrammarRule ?: emptyList() }.filterNot { OverrideRuleDefault.isHiddenBaseRule(it) }.toOrderedSet()
    }

    override val resolvedGrammarRule: OrderedSet<GrammarRule> by lazy {
        val resolvedRules = linkedMapOf<GrammarRuleName, GrammarRule>() //use linkedMap so order stays the same
        val inheritedRules = allInheritedResolvedGrammarRule//emptyList<GrammarRule>()
        this.grammarRule.forEach { rule ->
            val r = resolve(rule, inheritedRules.toList()) ?: rule
            resolvedRules[r.name] = r
        }
        addHiddenBaseRules(resolvedRules)
        resolvedRules.values.toOrderedSet()
    }

    /** DP27, DP32.12: the hidden rules 'R$base' (the inherited body of an append) that belong to the resolved rule entries */
    private fun addHiddenBaseRules(resolvedRules: MutableMap<GrammarRuleName, GrammarRule>) {
        resolvedRules.values.toList().flatMap { OverrideRuleDefault.carriedHiddenBaseRulesOf(it) }.forEach { resolvedRules[it.name] = it }
    }

    override val allResolvedGrammarRule: OrderedSet<GrammarRule> by lazy {
        val resolvedRules = linkedMapOf<GrammarRuleName, GrammarRule>() //use linkedMap so order stayes the same
        val inheritedRules = allInheritedResolvedGrammarRule.toList()

        inheritedRules.forEach { rule ->
            val r = resolve(rule, inheritedRules) ?: rule
            resolvedRules[r.name] = r
        }
        this.grammarRule.forEach { rule ->
            val r = resolve(rule, inheritedRules) ?: rule
            resolvedRules[r.name] = r
        }
        addHiddenBaseRules(resolvedRules)
        resolvedRules.values.toOrderedSet()
    }

    override val allResolvedTerminal: Set<Terminal> by lazy {
        this.allResolvedGrammarRule.toSet().flatMap {
            when (it.isLeaf) {
                true -> setOf(it.compressedLeafFor(this))
                false -> it.rhs.allTerminal
            }
        }.toSet()
    }

    override val allResolvedTerminalSymbol: List<TerminalSymbol> by lazy {
        this.allResolvedTerminal.groupBy { it.id }.map { (id, occ) -> TerminalSymbolDefault(this, id, occ.first().isPattern, occ.first().escapedValue, occ) }
    }

    private val _terminalSymbolById: Map<String, TerminalSymbol> by lazy { allResolvedTerminalSymbol.associateBy { it.id } }

    override fun findAllResolvedTerminalSymbolOrNull(id: String): TerminalSymbol? = _terminalSymbolById[id]

    override val allResolvedSkipTerminal: Set<Terminal> by lazy {
        this.allResolvedGrammarRule
            .filter { it.isSkip }
            .flatMap { it.rhs.allTerminal }
            .toSet()
    }

    override val allResolvedNonTerminalRule: Set<GrammarRule> by lazy {
        this.allResolvedGrammarRule.filter { it.isLeaf.not() }.toSet()
    }

    override val allResolvedTextOnlyRuleName: Set<GrammarRuleName> by lazy {
        val rules = this.allResolvedGrammarRule.associateBy { it.name }
        fun closure(seeds: Collection<GrammarRuleName>, follow: (GrammarRule) -> Boolean): Set<GrammarRuleName> {
            val result = mutableSetOf<GrammarRuleName>()
            val todo = ArrayDeque(seeds)
            while (todo.isNotEmpty()) {
                val n = todo.removeFirst()
                if (result.add(n)) rules[n]?.let { r -> if (follow(r)) r.rhs.allNonTerminal.forEach { todo.addLast(it.ruleReference) } }
            }
            return result
        }
        // used inside a leaf: the rules a leaf refers to, and the rules they refer to
        val inLeaf = closure(rules.values.filter { it.isLeaf }.flatMap { r -> r.rhs.allNonTerminal.map { it.ruleReference } }) { true }
        // used as a rule: every rule not used inside a leaf, a skip rule, the default goal, and the rules a non-leaf rule used as a rule refers to
        val asRule = closure(rules.values.filter { it.name !in inLeaf || it.isSkip }.map { it.name } + listOfNotNull(this.defaultGoalRule?.name)) { it.isLeaf.not() }
        inLeaf.filter { it in rules && it !in asRule }.toSet()
    }

    /**
     * the preference blocks of the flat grammar (DP24a), keyed by the rule (or terminal) each block is for:
     * an own block replaces the inherited ones for its rule; the same block reached through two bases counts once.
     * Two different inherited blocks for a rule with no own block, and two own blocks for a rule, are errors (AglGrammarSemanticAnalyser), all are kept here.
     */
    override val allInheritedResolvedPreferenceRule: List<PreferenceRule> by lazy {
        val ownKeys = this.preferenceRule.map { preferenceRuleKey(it.forItem) }.toSet()
        // DP32.17: 'override E == B1.E' takes B1's block for E (or none) with it
        val substituted = this.grammarRule.filterIsInstance<OverrideRule>()
            .filter { it.overrideKind == OverrideKind.SUBSTITUTION && "rule:${it.name.value}" !in ownKeys }
            .associate { r ->
                val from = (r.overriddenRhs as? NonTerminal)?.targetGrammar?.resolved
                Pair("rule:${r.name.value}", from?.allResolvedPreferenceRuleRule?.firstOrNull { preferenceRuleKey(it.forItem) == "rule:${r.name.value}" })
            }
        val inherited = this.extends.flatMap { it.resolved?.allResolvedPreferenceRuleRule ?: emptyList() }.distinct()
            .filter { preferenceRuleKey(it.forItem).let { k -> k !in ownKeys && k !in substituted.keys } }
        inherited + substituted.values.filterNotNull()
    }

    override val allResolvedPreferenceRuleRule: OrderedSet<PreferenceRule> by lazy {
        (allInheritedResolvedPreferenceRule + this.preferenceRule).toMutableOrderedSet()
    }

    override val allResolvedEmbeddedRules: Set<Embedded> by lazy {
        this.allResolvedGrammarRule.flatMap { it.rhs.allEmbedded }.toSet()
    }

    override val allResolvedEmbeddedGrammars: Set<Grammar> by lazy { findAllResolvedEmbeddedGrammars() }

    override fun findOwnedGrammarRuleOrNull(ruleName: GrammarRuleName): GrammarRule? {
        return grammarRule.firstOrNull { it.name == ruleName }
    }

    override fun findInheritedGrammarRuleList(ruleName: GrammarRuleName): List<GrammarRule> {
        val rules = this.extends.flatMap { it.resolved?.allGrammarRule ?: emptyList() }.toMutableOrderedSet()
        return rules.filter { it.grammar != this && it.name == ruleName }
    }

    override fun findInheritedResolvedGrammarRuleList(ruleName: GrammarRuleName): List<GrammarRule> =
        this.extends
            .mapNotNull { it.resolved?.allResolvedGrammarRule?.firstOrNull { r -> r.name == ruleName } }
            // DP28 (V3): a substitution is the rule it takes
            .distinctBy { it.substitutionOrigin.let { o -> Pair(o.grammar.qualifiedName, o.name) } }

    override fun findAllGrammarRuleList(ruleName: GrammarRuleName): List<GrammarRule> =
        this.allGrammarRule.filter { it.name == ruleName }

    override fun findAllGrammarRuleOrNull(ruleName: GrammarRuleName): GrammarRule? {
        val all = this.allResolvedGrammarRule.filter { it.name == ruleName }
        return when {
            all.isEmpty() -> null
            all.map { it.substitutionOrigin }.toSet().size > 1 -> error("More than one rule named '${ruleName}' in grammar '${this.name}', have you remembered the 'override' modifier")
            else -> all.first()
        }
    }

    override fun findAllTerminalByPattern(terminalPattern: EscapedPattern): Terminal {
        val all = this.allResolvedTerminal.filter { it.escapedValue == terminalPattern }
        when {
            all.isEmpty() -> error("$terminalPattern in Grammar(${this.name}).findTerminalRule")
            all.size > 1 -> error("More than one rule named $terminalPattern in Grammar(${this.name}).findTerminalRule")
        }
        return all.first()
    }

    override fun findAllResolvedEmbeddedGrammars(found:Set<Grammar> ): Set<Grammar> {
        return when {
            found.contains(this) -> emptySet()
            else -> {
                val egs = this.allResolvedEmbeddedRules.mapNotNull { it.embeddedGrammarReference.resolved }.toSet()
                egs + egs.flatMap { it.findAllResolvedEmbeddedGrammars(found+egs) }.toSet()
            }
        }
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("grammar $name")
        val extendsStr = when {
            extends.isEmpty() -> ""
            else -> " : ${extends.joinToString(separator = ", ") { it.reference.asString(".") }}"
        }
        sb.append(extendsStr)
        sb.append(" {\n")
        val ni = indent.inc
        sb.append(optionsAsString(options, ni))
        val rulesStr = grammarRule.joinToString(separator = "\n") { "${ni}${it.asString(ni)}" }
        sb.append(rulesStr)
        // preference rules are held separately from the grammar rules, so they are printed after all grammar rules
        preferenceRule.forEach { sb.append("\n${ni}${it.asString(ni)}") }
        sb.append("\n$indent}")
        return sb.toString()
    }

    override fun hashCode(): Int = this.qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is Grammar -> false
        else -> this.qualifiedName == other.qualifiedName
    }

    override fun toString(): String = qualifiedName.value



}

/** see [TerminalSymbol] */
class TerminalSymbolDefault(
    override val grammar: Grammar,
    override val id: String,
    override val isPattern: Boolean,
    override val escapedValue: EscapedValue,
    override val occurrence: List<Terminal>
) : TerminalSymbol {
    override fun equals(other: Any?): Boolean = other is TerminalSymbol && other.grammar == grammar && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id
}

/** the key of a preference block: the rule (or terminal) it is for (DP24a) */
internal fun preferenceRuleKey(forItem: SimpleItem): String = when (forItem) {
    is NonTerminal -> "rule:${forItem.ruleReference.value}"
    is Terminal -> "terminal:${forItem.id}"
    else -> "item:$forItem"
}
