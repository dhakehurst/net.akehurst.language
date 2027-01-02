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

import net.akehurst.language.agl.runtime.structure.PreferenceLineRef
import net.akehurst.language.agl.runtime.structure.PreferenceRuleIssue
import net.akehurst.language.grammar.asm.OverrideRuleDefault
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.regex.api.RegexEngineKind
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.scanner.api.ScannerKind
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.automaton.api.ParseAction
import net.akehurst.language.automaton.leftcorner.ParserStateSet
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.grammar.api.*
import net.akehurst.language.grammar.asm.GrammarRuleAbstract
import net.akehurst.language.grammar.asm.preferenceRuleKey
import net.akehurst.language.regex.agl.regexMatcher
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder


class AglGrammarSemanticAnalyser() : SemanticAnalyser<GrammarDomain, SentenceContext> {

    companion object {
        private const val ns = "net.akehurst.language.agl.grammar.grammar"
        const val OPTIONS_KEY_AMBIGUITY_ANALYSIS = "$ns.ambiguity.analysis"

        fun findGrammarOrNull(sentenceContext: SentenceContext, localNamespace: QualifiedName, grammarNameOrQName: PossiblyQualifiedName): Grammar? =
            sentenceContext.findItemListByQualifiedName(grammarNameOrQName.asQualifiedName(localNamespace).parts.map { it.value }) { itemTypeName ->
                true
            }.firstOrNull()?.item as Grammar?
    }

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private val _resolvedReferences = mutableListOf<ResolvedReference>()
    private var _locationMap: LocationMap? = null
    private var _analyseAmbiguities = true

    // Grammar -> Set<Rules>, used rules have an entry in the set
    private val _unusedRules = mutableMapOf<Grammar, MutableSet<GrammarRule>>()

    private fun issueWarn(item: Any?, definition: LanguageIssueDefinition, message: String) {
        val location = this._locationMap?.get(item)
        _issues.warn(location, definition, message)
    }

    private fun issueError(item: Any, definition: LanguageIssueDefinition, message: String) {
        val location = this._locationMap?.get(item)
        _issues.error(location, definition, message)
    }

    override fun clear() {
        _unusedRules.clear()
        _issues.clear()
        _resolvedReferences.clear()
        _locationMap = null
    }

    override fun analyse(
        sentenceIdentity: Any?,
        asm: GrammarDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        val context = options.sentenceContext
        this._locationMap = locationMap ?: LocationMapDefault()
        this._analyseAmbiguities = options.other[OPTIONS_KEY_AMBIGUITY_ANALYSIS] as Boolean? == true

        if (null == context) {
            issueWarn(null, AglGrammarIssues.GRM_001_NO_CONTEXT, "No ContextFromGrammarRegistry supplied, grammar references cannot be resolved")
        } else {
            asm.allDefinitions.forEach {
                context.addToScope(sentenceIdentity, it.qualifiedName.parts.map { it.value }, QualifiedName("Grammar"), null, it)
            }
        }

//        asm.namespace.forEach { ns ->
//            ns.definition.forEach {
//                context?.grammarRegistry?.registerGrammar(it)
//            }
//        }

        checkGrammar(context, asm, AutomatonKind.LOOKAHEAD_1) //TODO: how to check using user specified AutomatonKind ?
        asm.reportDuplicateDefinitionName(_issues, locationMap, "grammar", AglGrammarIssues.GRM_025_DUPLICATE_GRAMMAR)
        return SemanticAnalysisResultDefault(_resolvedReferences, _issues)
    }

    private fun checkGrammar(context: SentenceContext?, grammarList: GrammarDomain, automatonKind: AutomatonKind) {
        grammarList.namespace.forEach { ns ->
            ns.definition.forEach { grammar ->
                this.resolveGrammarRefs(context, grammar)
                this.analyseGrammar(context, grammar)
                this.checkRuleUsage(grammar)
                this.checkForDuplicates(grammar)
                this.checkPreferenceRules(grammar)
                this.checkPatterns(grammar)
                // the structural checks need the rhs of every rule; an override that cannot be resolved
                // (e.g. nothing to override, TF4) has already been reported as an error by analyseGrammar
                if (allRhsResolvable(grammar)) {
                    this.checkLeafReferenceCycles(grammar)
                    this.checkLeafEmbedded(grammar)
                    this.checkLeafChoices(grammar)
                    this.checkTerminalsMatchingEmpty(grammar)
                    this.checkOptionalsCoveredByList(grammar)
                    this.checkUnitCycles(grammar)
                    this.checkProductiveRules(grammar)
                }
                this.checkOptions(grammar)
                if (this@AglGrammarSemanticAnalyser._issues.errors.isEmpty() && allRhsResolvable(grammar)) {
                    this.checkPreferenceConsistency(grammar)
                }
                if (this@AglGrammarSemanticAnalyser._issues.errors.isEmpty() && _analyseAmbiguities) {
                    this.checkForAmbiguities(grammar, automatonKind)
                }
            }
        }
        // after every grammar's references are resolved, because a cycle can go through several grammars
        val checkedHere = grammarList.namespace.flatMap { it.definition }.toSet()
        grammarList.namespace.forEach { ns ->
            ns.definition.forEach { grammar ->
                if (allRhsResolvable(grammar)) this.checkEmbeddingCycles(grammar, checkedHere)
            }
        }
    }

    /**
     * GRM-027 (W17c, formal definition DP32.14): an embedding cycle at one position, where an embedded rule leads back to the rule
     * that embeds it without reading any text, e.g. grammar G { S = G::S 'x' | 'b' ; }. The parser cannot build it, so it is an error.
     * A cycle without an embedding (left recursion, unit cycles) is fine.
     * An embedded rule starts a parse of its grammar with that grammar's own skip rules, so a skip rule of the embedded grammar can close
     * the cycle too. The condition holds for this grammar and for every grammar it reaches by embedding: a cycle in a reached grammar that
     * is not defined with this grammar is reported at the embedding of this grammar that reaches it.
     */
    private fun checkEmbeddingCycles(grammar: Grammar, checkedHere: Set<Grammar>) {
        fun embeddedRule(e: Embedded): GrammarRule? = runCatching { e.embeddedGrammarReference.resolved?.let { e.referencedRule(it) } }.getOrNull()
        fun ruleOf(item: RuleItem): GrammarRule? = when (item) {
            is NonTerminal -> referencedRuleOrNull(item)?.takeIf { it.isLeaf.not() }
            is Embedded -> embeddedRule(item)?.takeIf { it.isLeaf.not() }
            else -> null
        }
        // the skip rules an embedded parse can start with: the non-leaf skip rules of the embedded grammar
        val skipRules = mutableMapOf<Grammar, List<GrammarRule>>()
        fun skipRulesOf(e: Embedded): List<GrammarRule> {
            val g = runCatching { e.embeddedGrammarReference.resolved }.getOrNull() ?: return emptyList()
            return skipRules.getOrPut(g) { runCatching { g.allResolvedGrammarRule.filter { it.isSkip && it.isLeaf.not() } }.getOrDefault(emptyList()) }
        }
        // what an item leads to at the position it starts: its rule, and for an embedding also the skip rules of the embedded grammar
        fun targetsOf(item: RuleItem): List<GrammarRule> = when (item) {
            is Embedded -> listOfNotNull(ruleOf(item)) + skipRulesOf(item)
            else -> listOfNotNull(ruleOf(item))
        }
        // the non-leaf rules reachable from this grammar's rules, through references and embeddings
        val rules = mutableSetOf<GrammarRule>()
        fun reach(from: Collection<GrammarRule>): Set<GrammarRule> {
            val seen = mutableSetOf<GrammarRule>()
            val todo = ArrayDeque(from)
            while (todo.isNotEmpty()) {
                val r = todo.removeFirst()
                if (seen.add(r)) {
                    val rhs = rhsOrNull(r) ?: continue
                    (rhs.allNonTerminal + rhs.allEmbedded).forEach { item -> targetsOf(item).forEach { n -> if (seen.contains(n).not()) todo.addLast(n) } }
                }
            }
            return seen
        }
        rules.addAll(reach(grammar.grammarRule.filter { it.isLeaf.not() }))
        // the rules that can match nothing; an embedded rule as its own rule
        val nullable = mutableSetOf<GrammarRule>()
        fun isNullableItem(item: RuleItem): Boolean = when (item) {
            is EmptyRule, is OptionalItem -> true
            is SeparatedList -> 0 == item.min || isNullableItem(item.item)
            is ListOfItems -> 0 == item.min || isNullableItem(item.item)
            is Concatenation -> item.items.all { isNullableItem(it) }
            is Choice -> item.alternative.any { isNullableItem(it) }
            is Group -> isNullableItem(item.groupedContent)
            is NonTerminal, is Embedded -> ruleOf(item)?.let { nullable.contains(it) } ?: false
            else -> false
        }
        var changed = true
        while (changed) {
            changed = false
            rules.forEach { r -> if (nullable.contains(r).not() && rhsOrNull(r)?.let { isNullableItem(it) } == true) { nullable.add(r); changed = true } }
        }
        // the references and embeddings that can start where their rule starts
        fun atStart(item: RuleItem, acc: MutableList<RuleItem>) {
            when (item) {
                is NonTerminal, is Embedded -> acc.add(item)
                is Concatenation -> for (it in item.items) { atStart(it, acc); if (isNullableItem(it).not()) break }
                is Choice -> item.alternative.forEach { atStart(it, acc) }
                is Group -> atStart(item.groupedContent, acc)
                is OptionalItem -> atStart(item.item, acc)
                is SeparatedList -> { atStart(item.item, acc); if (isNullableItem(item.item)) atStart(item.separator, acc) }
                is ListOfItems -> atStart(item.item, acc)
                else -> Unit
            }
        }
        val starts = mutableMapOf<GrammarRule, List<RuleItem>>()
        fun startsOf(r: GrammarRule) = starts.getOrPut(r) { mutableListOf<RuleItem>().also { acc -> rhsOrNull(r)?.let { atStart(it, acc) } } }
        // the first embedding cycle through an embedding e at the start of rule, as the rules on it; null if there is none
        fun cycleThrough(rule: GrammarRule, e: Embedded): List<GrammarRule>? {
            val parent = mutableMapOf<GrammarRule, GrammarRule>()
            val queue = ArrayDeque<GrammarRule>()
            for (t in targetsOf(e)) {
                if (t == rule) return listOf(rule, rule)
                if (parent.containsKey(t).not()) { parent[t] = rule; queue.addLast(t) }
            }
            while (queue.isNotEmpty()) {
                val r = queue.removeFirst()
                for (n in startsOf(r).flatMap { targetsOf(it) }) {
                    if (n == rule) {
                        val path = mutableListOf(rule)
                        var c = r
                        while (c != rule) { path.add(0, c); c = parent[c]!! }
                        return listOf(rule) + path
                    }
                    if (parent.containsKey(n).not()) { parent[n] = r; queue.addLast(n) }
                }
            }
            return null
        }
        fun names(path: List<GrammarRule>) = path.joinToString(" -> ") { "${it.grammar.name}::${it.name}" }
        fun firstCycleAtStartOf(rule: GrammarRule): List<GrammarRule>? =
            startsOf(rule).filterIsInstance<Embedded>().firstNotNullOfOrNull { cycleThrough(rule, it) }
        grammar.grammarRule.filter { it.isLeaf.not() }.forEach { rule ->
            startsOf(rule).filterIsInstance<Embedded>().forEach { e ->
                cycleThrough(rule, e)?.let { path ->
                    issueError(
                        e, AglGrammarIssues.GRM_027_EMBEDDING_CYCLE,
                        "In rule '${rule.name}', the embedded rule '$e' leads back to '${rule.name}' without reading any text (${names(path)})"
                    )
                }
            }
        }
        // grammars reached by embedding that are not checked with this grammar
        val reported = mutableSetOf<GrammarRule>()
        grammar.grammarRule.filter { it.isLeaf.not() }.forEach { rule ->
            rhsOrNull(rule)?.allEmbedded?.forEach { e ->
                val foreign = reach(targetsOf(e)).filter { r -> checkedHere.contains(r.grammar).not() && reported.contains(r).not() }
                val path = foreign.firstNotNullOfOrNull { r -> firstCycleAtStartOf(r) } ?: return@forEach
                reported.addAll(path)
                issueError(
                    e, AglGrammarIssues.GRM_027_EMBEDDING_CYCLE,
                    "In rule '${rule.name}', the embedded rule '$e' reaches a grammar with an embedded rule that leads back without reading any text (${names(path)})"
                )
            }
        }
    }

    /** the rhs of an override rule is computed from the extended grammars, and fails (throws) if that is not possible */
    private fun rhsOrNull(rule: GrammarRule): RuleItem? = try {
        rule.rhs
    } catch (e: IllegalStateException) {
        null
    }

    private fun allRhsResolvable(grammar: Grammar): Boolean =
        (listOf(grammar) + grammar.allExtendsResolved).all { g -> g.grammarRule.all { r -> null != rhsOrNull(r) } }

    private fun resolveGrammarRefs(context: SentenceContext?, grammar: Grammar) {
        grammar.extends.forEach { checkGrammarExistsAndResolve(context, it) }
        grammar.allGrammarReferencesInRules.forEach { checkGrammarExistsAndResolve(context, it) }
    }

    private fun checkGrammarExistsAndResolve(context: SentenceContext?, ref: DefinitionReference<Grammar>) {
        val g = context?.let { findGrammarOrNull(it, ref.localNamespace.qualifiedName, ref.reference.asPossiblyQualifiedName) }
        if (null == g) {
            this.issueError(ref, AglGrammarIssues.GRM_002_GRAMMAR_NOT_FOUND, "Grammar '${ref.reference.asString(".")}' not found")
        } else {
            ref.resolved = g
        }
    }

    /**
     * A leaf is matched with one regex, and a regex takes the first alternative of a choice that matches.
     * The alternatives of a longest choice ('|') are put longest first when they all have a fixed length,
     * otherwise their order is kept and the longest match is not guaranteed, so warn.
     */
    private fun checkOptions(grammar: Grammar) {
        val scanner = grammar.options.get<Any>(AglGrammar.OPTION_scanner)
        if (null != scanner && null == ScannerKind.entries.firstOrNull { it.name == scanner.toString() }) {
            issueWarn(grammar, AglGrammarIssues.GRM_003_SCANNER_OPTION, "Grammar option '${AglGrammar.OPTION_scanner}' has value '$scanner', expected one of ${ScannerKind.entries.joinToString { it.name }}, the default is used")
        }
        val regexEngine = grammar.options.get<Any>(AglGrammar.OPTION_regexEngine)
        if (null != regexEngine && null == RegexEngineKind.entries.firstOrNull { it.name == regexEngine.toString() }) {
            issueWarn(grammar, AglGrammarIssues.GRM_004_REGEX_ENGINE_OPTION, "Grammar option '${AglGrammar.OPTION_regexEngine}' has value '$regexEngine', expected one of ${RegexEngineKind.entries.joinToString { it.name }}, the default is used")
        }
        // DP28 (V5): the rule named by '#defaultGoalRule' must exist, and the default goal must not be a skip rule
        val optionGoal = grammar.options.get<String?>(AglGrammar.OPTION_defaultGoalRule)
        val goal = runCatching { grammar.defaultGoalRule }.getOrNull()
        when {
            null != optionGoal && null == goal ->
                issueError(grammar, AglGrammarIssues.GRM_036_DEFAULT_GOAL_NOT_FOUND, "Grammar option '${AglGrammar.OPTION_defaultGoalRule}' names the rule '$optionGoal', which is not a rule of grammar '${grammar.name}'")

            null != goal && goal.isSkip ->
                issueError(grammar, AglGrammarIssues.GRM_037_DEFAULT_GOAL_IS_SKIP, "The default goal rule '${goal.name}' of grammar '${grammar.name}' is a skip rule, but a skip rule cannot be a goal")
        }
    }

    /**
     * A leaf rule is one regular expression: the rules it references are inlined as text, resolved in [grammar]
     * (so an override in [grammar] of a rule that an inherited leaf references is used). Inlining cannot finish
     * when the references go round a cycle, so that is an error. It is reported on the leaf rule when the leaf is
     * written in [grammar], otherwise on the rule of [grammar] (an override) that closes the cycle;
     * a cycle wholly inside an extended grammar is reported there.
     */
    private fun checkLeafReferenceCycles(grammar: Grammar) {
        for (rule in grammar.allResolvedGrammarRule) {
            if (rule.isLeaf) {
                val cycle = GrammarRuleAbstract.leafReferenceCycle(rule, grammar) ?: continue
                val reportOn = when {
                    rule.grammar == grammar -> rule
                    else -> cycle.firstOrNull { it.grammar == grammar }
                } ?: continue
                val chain = cycle.joinToString(" -> ") { it.name.value }
                val what = when {
                    cycle.last() == rule -> "references itself"
                    else -> "references rule '${cycle.last().name}', which references itself"
                }
                issueError(
                    reportOn, AglGrammarIssues.GRM_024_LEAF_REFERENCE_CYCLE,
                    "Leaf rule '${rule.name}' $what ($chain), but a leaf is one regular expression with the rules it references inlined as text, so they cannot go round a cycle."
                )
            }
        }
    }

    /**
     * DP20: a leaf rule is one regular expression, so it cannot contain an embedded rule 'G::r', directly or through the rules it inlines
     * (resolved in [grammar]); reported on the leaf rule written in [grammar]
     */
    private fun checkLeafEmbedded(grammar: Grammar) {
        fun embeddedIn(item: RuleItem, visiting: Set<GrammarRule>): Embedded? = when (item) {
            is Embedded -> item
            is Concatenation -> item.items.firstNotNullOfOrNull { embeddedIn(it, visiting) }
            is Choice -> item.alternative.firstNotNullOfOrNull { embeddedIn(it, visiting) }
            is OptionalItem -> embeddedIn(item.item, visiting)
            is SimpleList -> embeddedIn(item.item, visiting)
            is SeparatedList -> embeddedIn(item.item, visiting) ?: embeddedIn(item.separator, visiting)
            is Group -> embeddedIn(item.groupedContent, visiting)
            is NonTerminal -> runCatching { item.referencedRule(grammar) }.getOrNull()?.let { r ->
                if (r in visiting) null else embeddedIn(r.rhs, visiting + r)
            }

            else -> null
        }
        for (rule in grammar.grammarRule) {
            if (rule.isLeaf) {
                val emb = embeddedIn(rule.rhs, setOf(rule)) ?: continue
                issueError(
                    rule, AglGrammarIssues.GRM_033_EMBEDDED_IN_LEAF,
                    "Leaf rule '${rule.name}' contains the embedded rule '${emb.embeddedGrammarReference.reference.asPossiblyQualifiedName.value}::${emb.embeddedGoalName.value}', but a leaf is one regular expression, which cannot embed another grammar."
                )
            }
        }
    }

    /**
     * GRM-005: a choice inside a leaf is part of one regular expression. Alternatives of fixed length are tried longest first, which gives the
     * longest match only when the choice is the whole leaf; otherwise, or when an alternative can match a varying number of characters,
     * the first alternative that lets the rest match is taken, not the longest (DP28, V4 (b)).
     * Choices in rules the leaf inlines are checked where those rules are inlined.
     */
    private fun checkLeafChoices(grammar: Grammar) {
        grammar.grammarRule.forEach { rule ->
            if (rule.isLeaf) {
                var varying = false
                var followed = false
                fun visit(item: RuleItem, isFollowed: Boolean, visiting: Set<GrammarRule>) {
                    when (item) {
                        is Concatenation -> item.items.forEachIndexed { i, it -> visit(it, isFollowed || i < item.items.size - 1, visiting) }
                        is ChoiceLongest -> {
                            if (item.alternative.size > 1) {
                                val lengths = item.alternative.map { GrammarRuleAbstract.leafLength(it, grammar) }
                                when {
                                    lengths.any { it.isFixed.not() } -> varying = true
                                    isFollowed && lengths.map { it.min }.distinct().size > 1 -> followed = true
                                }
                            }
                            item.alternative.forEach { visit(it, isFollowed, visiting) }
                        }

                        is Choice -> item.alternative.forEach { visit(it, isFollowed, visiting) }
                        is OptionalItem -> visit(item.item, isFollowed, visiting)
                        is SimpleList -> visit(item.item, isFollowed || item.max != 1, visiting)
                        is SeparatedList -> {
                            visit(item.item, isFollowed || item.max != 1, visiting)
                            visit(item.separator, true, visiting)
                        }

                        is Group -> visit(item.groupedContent, isFollowed, visiting)
                        is NonTerminal -> runCatching { item.referencedRule(grammar) }.getOrNull()?.let { r ->
                            if (r !in visiting) visit(r.rhs, isFollowed, visiting + r)
                        }

                        else -> Unit
                    }
                }
                visit(rule.rhs, false, setOf(rule))
                when {
                    varying -> issueWarn(
                        rule, AglGrammarIssues.GRM_005_LEAF_CHOICE_FIRST_MATCH,
                        "Leaf rule '${rule.name}' has a choice with an alternative that can match a varying number of characters, the first alternative that matches is taken, not the longest."
                    )

                    followed -> issueWarn(
                        rule, AglGrammarIssues.GRM_005_LEAF_CHOICE_FIRST_MATCH,
                        "Leaf rule '${rule.name}' has a choice of alternatives of different lengths that is followed by more of the leaf, the first alternative (longest first) that lets the rest match is taken, which may not give the longest match."
                    )
                }
            }
        }
    }

    /**
     * A scanner never gives an empty token (TF3), so a leaf rule or a pattern that can match the empty text
     * only ever matches non-empty text: where the text is empty, the parse fails. Warn, so that the leaf is made to match
     * non-empty text and its use is made optional instead (e.g. `x = y? ;` with `leaf y = ...`).
     */
    private fun checkTerminalsMatchingEmpty(grammar: Grammar) {
        for (rule in grammar.grammarRule) {
            if (rule.isLeaf) {
                val leaf = runCatching { rule.compressedLeaf }.getOrNull()
                if (null != leaf && canMatchEmpty(leaf)) {
                    issueWarn(
                        rule, AglGrammarIssues.GRM_006_LEAF_MATCHES_EMPTY,
                        "Leaf rule '${rule.name.value}' can match the empty text, but a scanner never gives an empty token, so it only matches non-empty text."
                    )
                }
            } else {
                // only what is written in the rule: the rhs of an override rule may come from the extended grammar
                val written = when (rule) {
                    is OverrideRule -> rule.overriddenRhs
                    else -> rule.rhs
                }
                for (t in written.allTerminal) {
                    if (canMatchEmpty(t)) {
                        issueWarn(
                            t, AglGrammarIssues.GRM_007_PATTERN_MATCHES_EMPTY,
                            "Pattern ${t.id} in rule '${rule.name.value}' can match the empty text, but a scanner never gives an empty token, so it only matches non-empty text."
                        )
                    }
                }
            }
        }
    }

    private fun canMatchEmpty(t: Terminal): Boolean = when {
        t.isPattern.not() -> t.unescapedValue.value.isEmpty()
        else -> {
            // the agl regex parser, not Kotlin's Regex (on JS a JavaScript RegExp); a pattern it cannot read is reported as GRM-018/GRM-040
            val minLength = runCatching { regexMatcher(t.unescapedValue.value).minLength }.getOrNull()
            0 == minLength
        }
    }

    /**
     * Lists are greedy: an earlier list takes as much as it can.
     * So an optional (or a list with minimum 0) after a list with no maximum can never match anything
     * when every terminal it can contain is also matched by the item of the list, warn about it.
     * Items in between must be such optionals too (they are empty for the same reason).
     * Conservative: only a list whose item is a single terminal (literal, pattern or leaf rule) is checked,
     * and a terminal is covered when it is the same terminal or a literal that the pattern matches.
     */
    private fun checkOptionalsCoveredByList(grammar: Grammar) {
        grammar.grammarRule.forEach { rule ->
            if (rule.isLeaf.not() && rule.isSkip.not()) {
                concatenationsOf(rule.rhs, emptySet()).forEach { concat ->
                    concat.items.forEachIndexed { i, before ->
                        val listTerminal = unboundedListItemTerminal(before, emptySet())
                        if (null != listTerminal) {
                            // the items after the list, as long as each one is an optional the list covers:
                            // all of them are empty, because the list takes what they could match
                            var j = i + 1
                            while (j < concat.items.size && isCoveredOptional(listTerminal, concat.items[j])) {
                                val after = concat.items[j]
                                issueWarn(
                                    after, AglGrammarIssues.GRM_008_UNREACHABLE_AFTER_LIST,
                                    "In rule '${rule.name}', '${itemText(after)}' can never match anything: lists are greedy and the list '${itemText(before)}' before it matches everything '${itemText(after)}' can contain."
                                )
                                j++
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * A rule that derives itself by single-item steps (without consuming input), e.g. E = 'a' | L ; L = [E / ',']+ ,
     * is a cyclic grammar: a sentence has infinitely many trees. The parser gives a loop free tree, warn about it.
     * A single-item step is a choice alternative, a group, an optional, a list with minimum 0 or 1,
     * or a concatenation where all other items can be empty.
     */
    private fun checkUnitCycles(grammar: Grammar) {
        val nullableRules = nullableRules(grammar)
        fun unitRules(item: RuleItem): List<GrammarRule> = when (item) {
            is NonTerminal -> referencedRuleOrNull(item)?.let { if (it.isLeaf) emptyList() else listOf(it) } ?: emptyList()
            is Choice -> item.alternative.flatMap { unitRules(it) }
            is Group -> unitRules(item.groupedContent)
            is OptionalItem -> unitRules(item.item)
            is ListOfItems -> if (item.max != 0 && item.min <= 1) unitRules(item.item) else emptyList()
            is Concatenation -> item.items.flatMapIndexed { i, it ->
                val othersNullable = item.items.filterIndexed { j, _ -> j != i }.all { o -> isNullable(o, nullableRules) }
                if (othersNullable) unitRules(it) else emptyList()
            }
            else -> emptyList()
        }
        val edges = mutableMapOf<GrammarRule, List<GrammarRule>>()
        fun edgesOf(r: GrammarRule) = edges.getOrPut(r) { unitRules(r.rhs).distinct() }
        grammar.grammarRule.filter { it.isLeaf.not() && it.isSkip.not() }.forEach { rule ->
            // shortest cycle back to rule (breadth first)
            val parent = mutableMapOf<GrammarRule, GrammarRule>()
            val todo = ArrayDeque(listOf(rule))
            var found = false
            while (todo.isNotEmpty() && found.not()) {
                val r = todo.removeFirst()
                for (n in edgesOf(r)) {
                    if (n == rule) { parent[rule] = r; found = true; break }
                    if (parent.containsKey(n).not()) { parent[n] = r; todo.add(n) }
                }
            }
            if (found) {
                val path = mutableListOf(rule)
                var c = parent[rule]!!
                while (c != rule) { path.add(0, c); c = parent[c]!! }
                path.add(0, rule)
                issueWarn(
                    rule, AglGrammarIssues.GRM_011_UNIT_CYCLE,
                    "Rule '${rule.name}' derives itself by single-item steps without consuming input (${path.joinToString(" -> ") { it.name.toString() }}): a sentence has infinitely many trees."
                )
            }
        }
    }

    /**
     * A rule is productive when it can derive some finite string of terminals (the empty string counts).
     * A rule that is not, e.g. a = 'x' a ; or a = b 'x' ; b = a 'y' ; can never match any text: it is almost always a mistake.
     * (Parser error recovery also relies on every rule being productive: formal proof Part III, Lemma viable.)
     * Leaf rules, terminals, embedded grammars and references that cannot be resolved (reported elsewhere) are taken as productive.
     */
    private fun checkProductiveRules(grammar: Grammar) {
        val resolved = (runCatching { grammar.allResolvedGrammarRule.toList() }.getOrNull() ?: grammar.grammarRule).toSet()
        // a reference in a resolved rule is resolved in this grammar (so overrides apply), other rules in their own grammar
        fun refOf(nt: NonTerminal): GrammarRule? = when {
            resolved.contains(nt.owningRule) -> runCatching { nt.referencedRule(grammar) }.getOrNull() ?: referencedRuleOrNull(nt)
            else -> referencedRuleOrNull(nt)
        }
        // add the rules reached by qualified references (e.g. Base.A, or an overridden super rule), which are not resolved members of this grammar
        val rules = resolved.toMutableSet()
        val todo = ArrayDeque(resolved)
        while (todo.isNotEmpty()) {
            val r = todo.removeFirst()
            if (r.isLeaf.not()) nonTerminalsOf(r.rhs).forEach { nt ->
                refOf(nt)?.let { if (rules.add(it)) todo.addLast(it) }
            }
        }
        val productive = mutableSetOf<GrammarRule>()
        var changed = true
        while (changed) {
            changed = false
            rules.forEach { r ->
                if (productive.contains(r).not() && (r.isLeaf || isProductive(r.rhs, productive, ::refOf))) {
                    productive.add(r)
                    changed = true
                }
            }
        }
        grammar.grammarRule.filter { resolved.contains(it) && productive.contains(it).not() }.forEach { rule ->
            issueWarn(
                rule, AglGrammarIssues.GRM_012_RULE_NEVER_MATCHES,
                "Rule '${rule.name}' can never match any text: every way to match it needs a rule that can never finish (e.g. recursion without an option that ends it)."
            )
        }
    }

    private fun nonTerminalsOf(item: RuleItem): List<NonTerminal> = when (item) {
        is NonTerminal -> listOf(item)
        is SeparatedList -> nonTerminalsOf(item.item) + nonTerminalsOf(item.separator)
        is ListOfItems -> nonTerminalsOf(item.item)
        is OptionalItem -> nonTerminalsOf(item.item)
        is Concatenation -> item.items.flatMap { nonTerminalsOf(it) }
        is Choice -> item.alternative.flatMap { nonTerminalsOf(it) }
        is Group -> nonTerminalsOf(item.groupedContent)
        else -> emptyList()
    }

    private fun isProductive(item: RuleItem, productiveRules: Set<GrammarRule>, refOf: (NonTerminal) -> GrammarRule?): Boolean = when (item) {
        is EmptyRule -> true
        is OptionalItem -> true
        is SeparatedList -> 0 == item.min || (isProductive(item.item, productiveRules, refOf) && (item.min < 2 || isProductive(item.separator, productiveRules, refOf)))
        is ListOfItems -> 0 == item.min || isProductive(item.item, productiveRules, refOf)
        is Concatenation -> item.items.all { isProductive(it, productiveRules, refOf) }
        is Choice -> item.alternative.any { isProductive(it, productiveRules, refOf) }
        is Group -> isProductive(item.groupedContent, productiveRules, refOf)
        is NonTerminal -> refOf(item)?.let { productiveRules.contains(it) } ?: true
        else -> true // terminals, embedded grammars
    }

    /** the non-leaf rules (of this grammar and the grammars it extends) that can match nothing, computed as a fixpoint */
    private fun nullableRules(grammar: Grammar): Set<GrammarRule> {
        val rules = runCatching { grammar.allResolvedGrammarRule.toList() }.getOrNull() ?: grammar.grammarRule
        val nullable = mutableSetOf<GrammarRule>()
        var changed = true
        while (changed) {
            changed = false
            rules.forEach { r ->
                if (r.isLeaf.not() && nullable.contains(r).not() && isNullable(r.rhs, nullable)) {
                    nullable.add(r)
                    changed = true
                }
            }
        }
        return nullable
    }

    /**
     * true when [item] can match nothing, given the rules known to be nullable.
     * Terminals, leaf rules and embedded grammars are taken as not nullable.
     */
    private fun isNullable(item: RuleItem, nullableRules: Set<GrammarRule>): Boolean = when (item) {
        is EmptyRule -> true
        is OptionalItem -> true
        is SeparatedList -> 0 == item.min || isNullable(item.item, nullableRules)
        is ListOfItems -> 0 == item.min || isNullable(item.item, nullableRules)
        is Concatenation -> item.items.all { isNullable(it, nullableRules) }
        is Choice -> item.alternative.any { isNullable(it, nullableRules) }
        is Group -> isNullable(item.groupedContent, nullableRules)
        is NonTerminal -> referencedRuleOrNull(item)?.let { nullableRules.contains(it) } ?: false
        else -> false
    }

    private fun isCoveredOptional(listTerminal: Terminal, item: RuleItem): Boolean {
        val content = optionalContent(item, emptySet()) ?: return false
        val terminals = allTerminalsOf(content, emptySet()) ?: return false
        return terminals.isNotEmpty() && terminals.all { covers(listTerminal, it) }
    }

    private fun itemText(item: RuleItem): String = when (item) {
        is NonTerminal -> item.ruleReference.value
        is Terminal -> item.id
        else -> item.toString()
    }

    private fun referencedRuleOrNull(item: NonTerminal): GrammarRule? = runCatching { item.referencedRule(item.owningRule.grammar) }.getOrNull()

    /** concatenations in the rhs of a rule, also inside choices and groups (not inside other rules) */
    private fun concatenationsOf(item: RuleItem, visiting: Set<RuleItem>): List<Concatenation> = when {
        visiting.contains(item) -> emptyList()
        item is Concatenation -> listOf(item) + item.items.flatMap { concatenationsOf(it, visiting + item) }
        item is Choice -> item.alternative.flatMap { concatenationsOf(it, visiting + item) }
        item is Group -> concatenationsOf(item.groupedContent, visiting + item)
        item is OptionalItem -> concatenationsOf(item.item, visiting + item)
        item is ListOfItems -> concatenationsOf(item.item, visiting + item)
        else -> emptyList()
    }

    /** the single terminal that is the item of [item], when [item] is (a reference to) a simple list with no maximum */
    private fun unboundedListItemTerminal(item: RuleItem, visiting: Set<GrammarRule>): Terminal? = when (item) {
        is SimpleList -> if (-1 == item.max) singleTerminal(item.item, emptySet()) else null
        is Group -> unboundedListItemTerminal(item.groupedContent, visiting)
        is Concatenation -> if (1 == item.items.size) unboundedListItemTerminal(item.items[0], visiting) else null
        is NonTerminal -> referencedRuleOrNull(item)?.let { r ->
            if (r.isLeaf || visiting.contains(r)) null else unboundedListItemTerminal(r.rhs, visiting + r)
        }

        else -> null
    }

    private fun singleTerminal(item: RuleItem, visiting: Set<GrammarRule>): Terminal? = when (item) {
        is Terminal -> item
        is Group -> singleTerminal(item.groupedContent, visiting)
        is Concatenation -> if (1 == item.items.size) singleTerminal(item.items[0], visiting) else null
        is Choice -> if (1 == item.alternative.size) singleTerminal(item.alternative[0], visiting) else null
        is NonTerminal -> referencedRuleOrNull(item)?.let { r ->
            when {
                visiting.contains(r) -> null
                r.isLeaf -> runCatching { r.compressedLeaf }.getOrNull()
                else -> singleTerminal(r.rhs, visiting + r)
            }
        }

        else -> null
    }

    /** what [item] contains when it is (a reference to) an optional or a list with minimum 0 */
    private fun optionalContent(item: RuleItem, visiting: Set<GrammarRule>): RuleItem? = when (item) {
        is OptionalItem -> item.item
        is SimpleList -> if (0 == item.min) item.item else null
        is Group -> optionalContent(item.groupedContent, visiting)
        is Concatenation -> if (1 == item.items.size) optionalContent(item.items[0], visiting) else null
        is NonTerminal -> referencedRuleOrNull(item)?.let { r ->
            if (r.isLeaf || visiting.contains(r)) null else optionalContent(r.rhs, visiting + r)
        }

        else -> null
    }

    /** every terminal that can occur in what [item] matches, null when not known (e.g. embedded grammar) */
    private fun allTerminalsOf(item: RuleItem, visiting: Set<GrammarRule>): Set<Terminal>? = when (item) {
        is Terminal -> setOf(item)
        is EmptyRule -> emptySet()
        is Group -> allTerminalsOf(item.groupedContent, visiting)
        is OptionalItem -> allTerminalsOf(item.item, visiting)
        is SeparatedList -> {
            val i = allTerminalsOf(item.item, visiting)
            val s = allTerminalsOf(item.separator, visiting)
            if (null == i || null == s) null else i + s
        }

        is ListOfItems -> allTerminalsOf(item.item, visiting)
        is Concatenation -> item.items.map { allTerminalsOf(it, visiting) }.let { l -> if (l.any { null == it }) null else l.flatMap { it!! }.toSet() }
        is Choice -> item.alternative.map { allTerminalsOf(it, visiting) }.let { l -> if (l.any { null == it }) null else l.flatMap { it!! }.toSet() }
        is NonTerminal -> referencedRuleOrNull(item)?.let { r ->
            when {
                visiting.contains(r) -> emptySet()
                r.isLeaf -> runCatching { r.compressedLeaf }.getOrNull()?.let { setOf(it) }
                else -> allTerminalsOf(r.rhs, visiting + r)
            }
        }

        else -> null
    }

    /** true when every text [t] matches is also matched by [listTerminal] */
    private fun covers(listTerminal: Terminal, t: Terminal): Boolean = when {
        listTerminal.isPattern == t.isPattern && listTerminal.unescapedValue.value == t.unescapedValue.value -> true
        listTerminal.isPattern && t.isLiteral -> {
            val text = t.unescapedValue.value
            val m = runCatching { regexMatcher(listTerminal.unescapedValue.value) }.getOrNull()
            text.isNotEmpty() && m?.matchAt(text, 0)?.matchedText?.length == text.length
        }

        else -> false
    }

    private fun checkRuleUsage(grammar: Grammar) {
        _unusedRules[grammar]?.forEach {
            when {
                it is OverrideRule -> Unit // don't report it may be overriding something used in a base rule, TODO: check this
                else -> issueWarn(it, AglGrammarIssues.GRM_013_RULE_NOT_USED, "Rule '${it.name}' is not used in grammar ${grammar.name}.")
            }
        }
    }

    private fun recordUnusedRule(grammar: Grammar, rule: GrammarRule) {
        val set = this._unusedRules[grammar]
        set?.add(rule)
    }

    private fun analyseGrammar(context: SentenceContext?, grammar: Grammar) {
        _unusedRules[grammar] = mutableSetOf()
        // default usage is unused for all rules in this grammar
        grammar.grammarRule.forEach {
            when {
                it.isSkip -> Unit // skip skip rules
                else -> recordUnusedRule(grammar, it)
            }
        }
        // the default goal rule is used (A28: '#defaultGoalRule', else the first non-skip rule written here)
        runCatching { grammar.defaultGoalRule }.getOrNull()?.let { goal ->
            grammar.grammarRule.firstOrNull { it.name == goal.name }?.let { this._unusedRules[grammar]?.remove(it) }
        }
        // B32a: a grammar may have no rules of its own only if it extends a grammar
        if (grammar.grammarRule.isEmpty() && grammar.extends.isEmpty()) {
            issueError(grammar, AglGrammarIssues.GRM_031_EMPTY_GRAMMAR, "Grammar '${grammar.name}' has no rules and extends no grammar")
        }

        grammar.grammarRule.forEach {
            when (it) {
                is NormalRule -> this.analyseRuleItem(context, grammar, it.rhs)
                is OverrideRule -> {
                    //need to check what is overridden exists, before analysing the rule
                    val overridden = grammar.findInheritedGrammarRuleList(it.name)
                    val inheritedResolved = grammar.findInheritedResolvedGrammarRuleList(it.name)
                    when {
                        overridden.isEmpty() -> issueError(
                            it, AglGrammarIssues.GRM_014_OVERRIDE_NOTHING,
                            "Rule '${it.name}' is defined as override, but no rule with same name is found in extended grammars of '${grammar.name}'"
                        )

                        // C14: an append does not choose between different versions inherited from two bases
                        it.overrideKind == OverrideKind.APPEND_ALTERNATIVE && inheritedResolved.size > 1 -> issueError(
                            it, AglGrammarIssues.GRM_028_APPEND_TO_CONFLICT,
                            "Rule '${it.name}' is defined differently in the extended grammars ${inheritedResolved.joinToString { g -> "'${g.grammar.name}'" }}, so alternatives cannot be appended to it; choose one, e.g. 'override ${it.name} == ${inheritedResolved.first().grammar.name}.${it.name} ;'"
                        )

                        else -> {
                            checkOverrideMarkers(grammar, it)
                            if (it.overrideKind == OverrideKind.APPEND_ALTERNATIVE) checkAppendChoiceKind(it, inheritedResolved.firstOrNull())
                            when (val rhs = rhsOrNull(it)) {
                                // e.g. a substitution of an override rule that itself has nothing to override (reported on that rule)
                                null -> Unit
                                else -> this.analyseRuleItem(context, grammar, rhs)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * DP32.18: the appended text must not have the other choice kind at its top level (the new choice keeps the inherited kind, DP26a;
     * for a rule that is not a choice it is '|', DP27): 'override R +=| c || d' on a '|' choice is an error, '+=| (c || d)' is one new alternative
     */
    private fun checkAppendChoiceKind(rule: OverrideRule, inherited: GrammarRule?) {
        if (null == inherited || inherited.isLeaf || rule.writtenInBrackets) return
        val inheritedAmbiguous = inherited.rhs is ChoiceAmbiguous
        val written = rule.overriddenRhs
        val otherKind = when (written) {
            is ChoiceAmbiguous -> inheritedAmbiguous.not()
            is ChoiceLongest -> inheritedAmbiguous
            else -> false
        }
        if (otherKind) {
            val (inh, oth) = if (inheritedAmbiguous) Pair("||", "|") else Pair("|", "||")
            issueError(
                rule, AglGrammarIssues.GRM_039_APPEND_OTHER_CHOICE_KIND,
                "The alternatives appended to rule '${rule.name}' are a '$oth' choice, but the inherited choice is '$inh'"
            )
        }
    }

    /**
     * C15a: a replacing override has the markers as written, a WARNING when they differ from the replaced rule's (the change affects every rule,
     * e.g. a skip rule becomes a normal rule, and may change the default goal);
     * '+=|' and '==' keep the markers of the rule they take, writing a marker that rule does not have is an ERROR
     */
    private fun checkOverrideMarkers(grammar: Grammar, rule: OverrideRule) {
        val inherited = rule.overriddenRuleOrNull ?: return
        fun markers(skip: Boolean, leaf: Boolean) = listOfNotNull(if (skip) "skip" else null, if (leaf) "leaf" else null).joinToString(" ").ifEmpty { "no markers" }
        val written = markers(rule.writtenIsSkip, rule.writtenIsLeaf)
        val inheritedStr = markers(inherited.isSkip, inherited.isLeaf)
        when (rule.overrideKind) {
            OverrideKind.REPLACE -> if (rule.writtenIsSkip != inherited.isSkip || rule.writtenIsLeaf != inherited.isLeaf) {
                val asWritten = listOfNotNull(if (inherited.isSkip) "skip" else null, if (inherited.isLeaf) "leaf" else null, rule.name.value).joinToString(" ")
                // an override is never the default goal itself (DP25a), but the goal taken from the extended grammars binds late to the override
                val goalNote = when {
                    rule.writtenIsSkip == inherited.isSkip || null != grammar.options.get<String?>(AglGrammar.OPTION_defaultGoalRule) -> ""
                    rule.writtenIsSkip && grammar.defaultGoalRule?.name == rule.name -> "; it is the default goal rule of '${grammar.name}' (from the extended grammars), which is now a skip rule"
                    else -> ""
                }
                issueWarn(
                    rule, AglGrammarIssues.GRM_029_OVERRIDE_CHANGES_MARKERS,
                    "Rule '${rule.name}' replaces a rule with $inheritedStr, but is written with $written, so it is no longer the same kind of rule (to keep it, write 'override $asWritten = ...')$goalNote"
                )
            }

            OverrideKind.APPEND_ALTERNATIVE, OverrideKind.SUBSTITUTION -> {
                val differs = (rule.writtenIsSkip && inherited.isSkip.not()) || (rule.writtenIsLeaf && inherited.isLeaf.not())
                if (differs) {
                    val op = if (rule.overrideKind == OverrideKind.APPEND_ALTERNATIVE) "+=|" else "=="
                    issueError(
                        rule, AglGrammarIssues.GRM_030_OVERRIDE_MARKER_DIFFERS,
                        "Rule '${rule.name}' is written with $written, but '$op' keeps the markers of the inherited rule, which has $inheritedStr"
                    )
                }
            }
        }
    }

    private fun checkForDuplicates(grammar: Grammar) {
        val rules1 = mutableMapOf<GrammarRuleName, MutableList<GrammarRule>>() // must be a list for cheking in same grammar because rules would have the same id
        grammar.grammarRule.forEach {
            val list = rules1[it.name]
            if (null == list) {
                rules1[it.name] = mutableListOf(it)
            } else {
                list.add(it)
            }
        }
        rules1.values.forEach {
            when {
                1 < it.size -> {
                    val r = it.last() //can't get location because id is the same
                    issueError(r, AglGrammarIssues.GRM_015_DUPLICATE_RULE, "More than one rule named '${r.name}' found in grammar '${grammar.name}'")
                }

                else -> Unit //OK
            }
        }

        val rules2 = mutableMapOf<GrammarRuleName, MutableSet<GrammarRule>>()
        // DP28 (V3): a substitution 'override r == B.r' is the rule B.r, so equal substitutions from two bases are one rule
        grammar.allInheritedResolvedGrammarRule.distinctBy { it.substitutionOrigin.let { o -> Pair(o.grammar.qualifiedName, o.name) } }.forEach {
            val set = rules2[it.name]
            if (null == set) {
                rules2[it.name] = mutableSetOf(it)
            } else {
                set.add(it)
            }
        }

        grammar.grammarRule.forEach {
            val set = rules2[it.name]
            if (null == set) {
                rules2[it.name] = mutableSetOf(it)
            } else {
                set.add(it)
            }
        }
        rules2.values.forEach {
            when {
                1 < it.size -> {
                    val or = it.firstOrNull { it is OverrideRule && grammar === it.grammar }
                    when (or) {
                        null -> {
                            it.forEach {
                                issueError(it, AglGrammarIssues.GRM_015_DUPLICATE_RULE, "More than one rule named '${it.name}' found in grammar '${grammar.name}'")
                            }
                        }

                        else -> Unit // local override
                    }
                }

                else -> Unit // OK
            }
        }
    }

    private fun analyseRuleItem(context: SentenceContext?, grammar: Grammar, rhs: RuleItem) {
        when (rhs) {
            is EmptyRule -> Unit
            is Terminal -> Unit
            is Embedded -> checkGrammarExistsAndResolve(context, rhs.embeddedGrammarReference)
            is Concatenation -> rhs.items.forEach { analyseRuleItem(context, grammar, it) }
            is Choice -> rhs.alternative.forEach { analyseRuleItem(context, grammar, it) }
            is Group -> analyseRuleItem(context, grammar, rhs.groupedContent)
            is OptionalItem -> analyseRuleItem(context, grammar, rhs.item)
            is SimpleList -> {
                if (0 == rhs.max) issueError(rhs, AglGrammarIssues.GRM_016_LIST_MAX_ZERO, "A list must have a maximum greater than 0")
                if (-1 != rhs.max && rhs.min > rhs.max) issueError(rhs, AglGrammarIssues.GRM_041_LIST_MIN_ABOVE_MAX, "A list must have a minimum (${rhs.min}) that is not greater than its maximum (${rhs.max})")
                analyseRuleItem(context, grammar, rhs.item)
            }

            is SeparatedList -> {
                if (0 == rhs.max) issueError(rhs, AglGrammarIssues.GRM_016_LIST_MAX_ZERO, "A list must have a maximum greater than 0")
                if (-1 != rhs.max && rhs.min > rhs.max) issueError(rhs, AglGrammarIssues.GRM_041_LIST_MIN_ABOVE_MAX, "A list must have a minimum (${rhs.min}) that is not greater than its maximum (${rhs.max})")
                analyseRuleItem(context, grammar, rhs.item)
                analyseRuleItem(context, grammar, rhs.separator)
            }

            is NonTerminal -> {
                rhs.targetGrammar?.let { checkGrammarExistsAndResolve(context, it) }
                val rule = when {
                    null == rhs.targetGrammar -> grammar.findAllGrammarRuleOrNull(rhs.ruleReference)
                    else -> rhs.targetGrammar?.resolved?.findAllGrammarRuleOrNull(rhs.ruleReference)
                }
                //    .toSet() //convert result to set so that same rule from same grammar is not repeated
                when {
                    null == rule -> {
                        issueError(rhs, AglGrammarIssues.GRM_017_RULE_NOT_FOUND, "GrammarRule '${rhs.ruleReference}' not found in grammar '${grammar.name}'")
                    }

                    else -> {
                        this._unusedRules[grammar]?.remove(rule)
                    }
                }
            }
        }
    }

    /**
     * every pattern written in the grammar's own rules must be a valid regular expression
     * (agl-regex follows Kotlin Regex semantics, so Kotlin Regex is used to check),
     * otherwise the scanner fails when it first uses the pattern
     */
    private fun checkPatterns(grammar: Grammar) {
        for (rule in grammar.grammarRule) {
            // only what is written in the rule: the rhs of an override rule may come from (or need) the extended grammar
            val written = when (rule) {
                is OverrideRule -> rule.overriddenRhs
                else -> rule.rhs
            }
            for (t in written.allTerminal) {
                if (t.isPattern) {
                    try {
                        // DP32.15: every pattern is in the agl regex language, whichever engine is used; read by the agl regex parser,
                        // not Kotlin's Regex, which on JS is a JavaScript RegExp
                        regexMatcher(t.unescapedValue.value)
                    } catch (e: UnsupportedOperationException) {
                        issueError(
                            t, AglGrammarIssues.GRM_040_REGEX_NOT_IN_AGL_LANGUAGE,
                            "Pattern ${t.id} in rule '${rule.name.value}' uses a construct that agl patterns do not have: ${e.message?.substringAfterLast(": ") ?: e::class.simpleName}"
                        )
                    } catch (e: Throwable) {
                        issueError(t, AglGrammarIssues.GRM_018_INVALID_PATTERN, "Pattern ${t.id} in rule '${rule.name.value}' is not a valid regular expression: ${e.message?.lines()?.firstOrNull() ?: e::class.simpleName}")
                    }
                }
            }
        }
    }

    /**
     * the terminals after 'on' must be terminals the parser can read:
     * a literal or pattern used in the grammar (as written, a leaf rule made of several literals is one pattern),
     * or the name of a leaf rule
     */
    private fun checkPreferenceOnTerminals(grammar: Grammar, po: PreferenceOption) {
        val terminalIds = grammar.allResolvedTerminal.map { it.id }.toSet() // by id, so a literal and a pattern with the same text are different terminals
        for (term in po.onTerminals) {
            when (term) {
                is Terminal -> if (term.id !in terminalIds) {
                    issueError(po, AglGrammarIssues.GRM_019_PREFERENCE_TERMINAL_NOT_USED, "Preference option: the terminal ${term.id} after 'on' is not used in grammar '${grammar.name}'")
                }

                is NonTerminal -> {
                    val r = grammar.findAllGrammarRuleOrNull(term.ruleReference)
                    when {
                        null == r -> issueError(po, AglGrammarIssues.GRM_020_PREFERENCE_ON_RULE, "Preference option: rule '${term.ruleReference.value}' after 'on' is not found in grammar '${grammar.name}'")
                        r.isLeaf.not() -> issueError(po, AglGrammarIssues.GRM_020_PREFERENCE_ON_RULE, "Preference option: rule '${term.ruleReference.value}' after 'on' is not a leaf rule, only terminals and leaf rules can be used after 'on'")
                        else -> Unit
                    }
                }

                else -> Unit
            }
        }
    }

    /**
     * DP24a: preference blocks are flattened like rules, keyed by the rule each block is for (see GrammarDefault.allResolvedPreferenceRuleRule):
     * two own blocks for one rule are an error; two different inherited blocks for one rule, with no own block, are an error;
     * an inherited block that is not replaced is checked again against this grammar, where an override may have changed the rules it names.
     */
    private fun checkPreferenceRules(grammar: Grammar) {
        grammar.preferenceRule.groupBy { preferenceRuleKey(it.forItem) }.values.filter { it.size > 1 }.forEach { blocks ->
            blocks.drop(1).forEach { pr ->
                issueError(pr, AglGrammarIssues.GRM_034_DUPLICATE_PREFERENCE, "Grammar '${grammar.name}' has more than one preference block for '${pr.forItem}'")
            }
        }
        val inherited = grammar.allInheritedResolvedPreferenceRule
        inherited.groupBy { preferenceRuleKey(it.forItem) }.values.filter { it.size > 1 }.forEach { blocks ->
            val from = blocks.joinToString { "'${it.grammar.name}'" }
            issueError(
                grammar, AglGrammarIssues.GRM_035_INHERITED_PREFERENCE_CONFLICT,
                "Grammar '${grammar.name}' inherits different preference blocks for '${blocks.first().forItem}' (from $from)"
            )
        }
        grammar.preferenceRule.forEach { checkPreferenceRule(grammar, it) }
        // an inherited block can only become wrong here through an override of a rule it names
        if (grammar.grammarRule.any { it is OverrideRule }) inherited.forEach { checkPreferenceRule(grammar, it) }
    }

    private fun checkPreferenceRule(grammar: Grammar, pr: PreferenceRule) {
        val forItem = pr.forItem
        if (forItem is NonTerminal && null == grammar.findAllGrammarRuleOrNull(forItem.ruleReference)) {
            // break-it B13: the builder needs the rule, so a name that is not found is reported here
            issueError(pr, AglGrammarIssues.GRM_017_RULE_NOT_FOUND, "Preference rule: rule '${forItem.ruleReference.value}' after 'preference' is not found in grammar '${grammar.name}'")
        }
        run {
            for (po in pr.optionList) {
                checkPreferenceOnTerminals(grammar, po)
                if (po.spine.parts.size > 2) {
                    // W17d: the formal definition (and the parser) cover a spine of at most two rules
                    issueError(
                        po, AglGrammarIssues.GRM_026_PREFERENCE_SPINE_TOO_LONG,
                        "Preference option '${po.spine.parts.joinToString(separator = " <- ") { it.ruleReference.value }}' names ${po.spine.parts.size} rules, at most 2 are supported"
                    )
                }
                // DP37a: an inherited spine of two rules cannot reach the hidden rule of an appended non-choice rule
                if (po.spine.parts.size > 1) {
                    val last = grammar.findAllGrammarRuleOrNull(po.spine.parts.last().ruleReference)
                    if (null != last && null != OverrideRuleDefault.hiddenBaseRuleForInheritedOptionOrNull(pr, last)) {
                        issueError(
                            po, AglGrammarIssues.GRM_038_INHERITED_SPINE_TO_APPENDED_RULE,
                            "Inherited preference option '${po.spine.parts.joinToString(" <- ")}' ends in rule '${last.name.value}', which grammar '${grammar.name}' appends to"
                        )
                        continue
                    }
                }
                for (part in po.spine.parts) {
                    if (null == grammar.findAllGrammarRuleOrNull(part.ruleReference)) {
                        issueError(po, AglGrammarIssues.GRM_021_PREFERENCE_RULE_NOT_FOUND, "Preference option refers to rule '${part.ruleReference.value}', which is not found in grammar '${grammar.name}'")
                        continue
                    }
                    val refRule = part.referencedRule(grammar)
                    // DP32.13: an option written before its rule was appended to applies to the hidden rule R$base
                    val hidden = if (part === po.spine.parts.last()) OverrideRuleDefault.hiddenBaseRuleForInheritedOptionOrNull(pr, refRule) else null
                    val refRuleRhs = (hidden ?: refRule).rhs
                    when (refRuleRhs) {
                        is Choice -> {
                            when {
                                po.choiceIndicator == ChoiceIndicator.NUMBER -> Unit
                                po.choiceNumber >= 0 -> Unit
                                else -> issueError(po, AglGrammarIssues.GRM_022_PREFERENCE_OPTION_INDICATOR, "Preference option for Choice Rule '${part.ruleReference.value}' must have a valid choice number {NUMBER}")
                            }
                        }

                        is SimpleList -> {
                            when {
                                po.choiceIndicator == ChoiceIndicator.NUMBER -> Unit
                                po.choiceIndicator == ChoiceIndicator.ITEM -> Unit
                                else -> issueError(po, AglGrammarIssues.GRM_022_PREFERENCE_OPTION_INDICATOR, "Preference option for List(Simple) Rule '${part.ruleReference.value}' must have a valid option indicator {EMPTY,ITEM}")
                            }
                        }

                        is SeparatedList -> {
                            when {
                                po.choiceIndicator == ChoiceIndicator.NUMBER -> Unit
                                po.choiceIndicator == ChoiceIndicator.ITEM -> Unit
                                else -> issueError(po, AglGrammarIssues.GRM_022_PREFERENCE_OPTION_INDICATOR, "Preference option for List(Separated) Rule '${part.ruleReference.value}' must have a valid option indicator {EMPTY,ITEM}")
                            }
                        }

                        else -> {
                            when {
                                po.choiceIndicator == ChoiceIndicator.NONE -> Unit
                                po.choiceNumber < 0 -> Unit
                                else -> issueError(po, AglGrammarIssues.GRM_022_PREFERENCE_OPTION_INDICATOR, "Preference option for Rule '${part.ruleReference.value}' must have no option indicator {NONE}")
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * The checks of the preference rules that need the grammar's derivations (formal definition, Def prefrule and Def prefblocks):
     * the same lines in every block (GRM-042), the spine limit (GRM-043), the same associativity (GRM-044), no cycle in the orders
     * of the blocks (GRM-045), and a warning for a line that has no effect (GRM-046).
     * A finding is reported at a line of this grammar's own preference rules; one that involves only inherited lines is reported
     * when the grammar that has them is checked.
     */
    private fun checkPreferenceConsistency(grammar: Grammar) {
        // the same blocks, in the same order, as the runtime rule set has them (ConverterToRuntimeRules: empty blocks give no preference)
        val prefRules = grammar.allResolvedPreferenceRuleRule.filter { it.optionList.isNotEmpty() }
        if (prefRules.isEmpty()) return
        val rrs = ConverterToRuntimeRules(grammar).runtimeRuleSet
        val own = grammar.preferenceRule.toSet()
        fun ruleOf(ref: PreferenceLineRef) = prefRules[ref.block]
        fun optionOf(ref: PreferenceLineRef) = prefRules[ref.block].optionList[ref.line]
        fun forText(ref: PreferenceLineRef) = when (val fi = ruleOf(ref).forItem) {
            is NonTerminal -> fi.ruleReference.value
            is Terminal -> fi.id
            else -> fi.toString()
        }
        fun describe(ref: PreferenceLineRef) = "'${optionOf(ref).asString().trim()}' in 'preference ${forText(ref)}'"
        for (issue in rrs.preferenceRuleIssues()) {
            val refs = listOf(issue.at) + issue.related
            val at = refs.firstOrNull { own.contains(ruleOf(it)) } ?: continue
            val others = refs.filter { it != at }
            val po = optionOf(at)
            val line = describe(at)
            when (issue.kind) {
                PreferenceRuleIssue.Kind.INCONSISTENT_LINES -> issueError(
                    po, AglGrammarIssues.GRM_042_PREFERENCE_LINES_DIFFER,
                    "Preference option $line: the rule is named with other lines than in ${others.joinToString { describe(it) }}"
                )

                PreferenceRuleIssue.Kind.SPINE_WITH_OTHER_LINE -> issueError(
                    po, AglGrammarIssues.GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE,
                    "Preference option $line: the alternative has a spine line, so it may have no other line: ${others.joinToString { describe(it) }}"
                )

                PreferenceRuleIssue.Kind.INCONSISTENT_ASSOCIATIVITY -> issueError(
                    po, AglGrammarIssues.GRM_044_PREFERENCE_ASSOCIATIVITY_DIFFERS,
                    "Preference option $line has another associativity than ${others.joinToString { describe(it) }}"
                )

                PreferenceRuleIssue.Kind.ORDER_CYCLE -> issueError(
                    po, AglGrammarIssues.GRM_045_PREFERENCE_ORDER_CYCLE,
                    "Preference option $line: the preference blocks order these lines in a cycle: ${(listOf(at) + others).joinToString { describe(it) }}"
                )

                PreferenceRuleIssue.Kind.NO_EFFECT -> issueWarn(
                    po, AglGrammarIssues.GRM_046_PREFERENCE_LINE_NO_EFFECT,
                    "Preference option $line has no effect: a node of the alternative is never compared with another node in this block, nor can it read the same text as a lower ranked alternative"
                )

                PreferenceRuleIssue.Kind.OPERATORS_NOT_READ -> issueWarn(
                    po, AglGrammarIssues.GRM_047_PREFERENCE_OPERATORS_NOT_READ,
                    "Preference option $line: no node of the alternative can read any of its operators, so the line never ranks a node"
                )
            }
        }
    }

    private fun checkForAmbiguities(grammar: Grammar, automatonKind: AutomatonKind) {
        //val itemsSet = mutableSetOf<LanguageIssue>()
        //TODO: find a way to reuse RuntimeRuleSet rather than re compute here
        val conv = ConverterToRuntimeRules(grammar)
        val rrs = conv.runtimeRuleSet
        //TODO: pass in goalRuleName
        val goalRuleName = grammar.defaultGoalRule?.name?.value ?: return // no default goal (B32a): a parse names one
        //TODO: optionally do this...as it builds the automaton..we don't always want to build it!
        // and if built want to  reuse the build
        val automaton = rrs.automatonFor(goalRuleName, automatonKind)

        (automaton as ParserStateSet).allBuiltStates.forEach { state ->
            val trans = state.outTransitions.allBuiltTransitions
            if (trans.size > 1) {
                trans.forEach { tr1 ->
                    val same = trans.filter { tr2 ->
                        when (tr2.action) {
                            ParseAction.WIDTH,
                            ParseAction.EMBED -> tr1.lookaheadGuard == tr2.lookaheadGuard && tr1.target == tr2.target && tr1.context.intersect(tr2.context).isNotEmpty()

                            ParseAction.GOAL,
                            ParseAction.HEIGHT,
                            ParseAction.GRAFT -> tr1.lookaheadGuard == tr2.lookaheadGuard && tr1.context.intersect(tr2.context).isNotEmpty()
                        }
                    }
                    same.forEach { tr2 ->
                        //TODO: should we compare actions here? prob not
                        if (tr1 !== tr2) {
                            when {
                                //(tr1.action == Transition.ParseAction.WIDTH && tr2.action == Transition.ParseAction.WIDTH && tr1.to != tr2.to) -> Unit // no error
                                else -> {
                                    val lhg1 = tr1.lookaheadGuard.map { it.guardLookaheadSet.part }.reduce { acc, it -> acc.intersect(it) }
                                    val lhg2 = tr2.lookaheadGuard.map { it.guardLookaheadSet.part }.reduce { acc, it -> acc.intersect(it) }
                                    val lhi = lhg1.intersect(lhg2)
                                    if (lhi.isNotEmpty) {
                                        val frOr = conv.originalRuleItemFor(tr1.source.runtimeRules.first().ruleSetNumber, tr1.source.runtimeRules.first().number)
                                        val ori1 = conv.originalRuleItemFor(tr1.target.runtimeRules.first().ruleSetNumber, tr1.target.runtimeRules.first().number) //FIXME
                                        val ori2 = conv.originalRuleItemFor(tr2.target.runtimeRules.first().ruleSetNumber, tr2.target.runtimeRules.first().number) //FIXME
                                        val orF = frOr?.owningRule
                                        val or1 = ori1?.owningRule
                                        val or2 = ori2?.owningRule
                                        val lhStr = lhi.fullContent.map { it.tag }
                                        val msg = "Ambiguity: [${tr1.action}/${tr2.action}] conflict from '${orF?.name}' into '${or1?.name}/${or2?.name}' on $lhStr"
                                        issueWarn(ori1, AglGrammarIssues.GRM_023_AMBIGUITY, msg)
                                        //issueWarn(ori2, msg, null)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                //nothing to check
            }
        }
    }
}