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

package net.akehurst.language.agl.runtime.structure

import net.akehurst.kotlinx.collections.MapNotNull
import net.akehurst.kotlinx.collections.lazyMapNotNull
import net.akehurst.language.agl.util.AutomatonBuildLock
import net.akehurst.language.agl.util.concurrentMutableMapOf
import net.akehurst.language.agl.util.lazyUnderBuildLock
import net.akehurst.language.automaton.api.Automaton
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.automaton.leftcorner.AutomatonCore
import net.akehurst.language.automaton.leftcorner.ParserStateSet
import net.akehurst.language.automaton.leftcorner.PreferenceAnalysis
import net.akehurst.language.parser.api.PrefRule
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.parser.api.RuleSet

class RuntimeRuleSet(
    val number: Int,
    val qualifiedName: String, //QualifiedName,
    val runtimeRules: List<RuntimeRule>,
    val precedenceRules: List<PrefRule>,
    /**
     * true (default): a skip (e.g. whitespace) is required between two tokens when the next token,
     * matched from the start of the previous one, would run past the end of the previous one (e.g. keyword then identifier).
     * false: skips are always optional.
     * Set per grammar with the grammar option '#skipRequiredBetweenTokens: false'.
     */
    val skipRequiredBetweenTokens: Boolean = true
) : RuleSet {

    companion object {
        var nextRuntimeRuleSetNumber = 0

        // val numberForGrammar by lazyMutableMapNotNull<Grammar, Int> { nextRuntimeRuleSetNumber++ }
        /** Grammar.qualifiedName -> number **/
        val numberForGrammar by lazyMapNotNull<String, Int> { nextRuntimeRuleSetNumber++ }

        const val NO_RRS = -1

        const val GOAL_RULE_NUMBER = -1
        const val EOT_RULE_NUMBER = -2
        const val SKIP_RULE_NUMBER = -3
        const val SKIP_CHOICE_RULE_NUMBER = -4
        const val RUNTIME_LOOKAHEAD_RULE_NUMBER = -6
        const val ANY_LOOKAHEAD_RULE_NUMBER = -7
        const val UNDEFINED_LOOKAHEAD_RULE_NUMBER = -8
        const val EMPTY_RULE_NUMBER = -9
        const val EMPTY_LIST_RULE_NUMBER = -10
        const val ERROR_RULE_NUMBER = -11

        const val END_OF_TEXT_TAG = "<EOT>"
        const val GOAL_TAG = "<GOAL>"
        const val SKIP_MULTI_TAG = "<SKIP-MULTI>"
        const val SKIP_CHOICE_RULE_TAG = "<SKIP-CHOICE>"
        const val RUNTIME_LOOKAHEAD_RULE_TAG = "<RT>"
        const val ANY_LOOKAHEAD_RULE_TAG = "<ANY>"
        const val UNDEFINED_LOOKAHEAD_RULE_TAG = "<UNDEFINED>"
        const val EMPTY_RULE_TAG = "<EMPTY>"
        const val EMPTY_LIST_RULE_TAG = "<EMPTY_LIST>"
        const val ERROR_RULE_TAG = "<ERROR>"

        val END_OF_TEXT = RuntimeRule(NO_RRS, EOT_RULE_NUMBER, END_OF_TEXT_TAG, false, false)
            .also { it.setRhs(RuntimeRuleRhsCommonTerminal(it)) }
        val USE_RUNTIME_LOOKAHEAD = RuntimeRule(NO_RRS, RUNTIME_LOOKAHEAD_RULE_NUMBER, RUNTIME_LOOKAHEAD_RULE_TAG, false, false)
            .also { it.setRhs(RuntimeRuleRhsCommonTerminal(it)) }
        val ANY_LOOKAHEAD = RuntimeRule(NO_RRS, ANY_LOOKAHEAD_RULE_NUMBER, ANY_LOOKAHEAD_RULE_TAG, false, false)
            .also { it.setRhs(RuntimeRuleRhsCommonTerminal(it)) }
        val UNDEFINED_RULE = RuntimeRule(NO_RRS, UNDEFINED_LOOKAHEAD_RULE_NUMBER, UNDEFINED_LOOKAHEAD_RULE_TAG, false, false)
            .also { it.setRhs(RuntimeRuleRhsCommonTerminal(it)) }
        val EMPTY = RuntimeRule(NO_RRS, EMPTY_RULE_NUMBER, EMPTY_RULE_TAG, false, false)
            .also { it.setRhs(RuntimeRuleRhsEmpty(it)) }
        val EMPTY_LIST = RuntimeRule(NO_RRS, EMPTY_LIST_RULE_NUMBER, EMPTY_LIST_RULE_TAG, false, false)
            .also { it.setRhs(RuntimeRuleRhsEmptyList(it)) }

        /** the leaf over text that parse error recovery removed; it is put in the skip data (issue #20, RC11) */
        val ERROR = RuntimeRule(NO_RRS, ERROR_RULE_NUMBER, ERROR_RULE_TAG, true, false)
            .also { it.setRhs(RuntimeRuleRhsCommonTerminal(it)) }
    }

    override val goalRuleFor: MapNotNull<Rule,Rule> by lazyMapNotNull<Rule, Rule> {
        val ug = it as RuntimeRule //this.findRuntimeRule(it)
        val gr = RuntimeRule(this.number, GOAL_RULE_NUMBER, GOAL_TAG, false, false)
        gr.setRhs(RuntimeRuleRhsGoal(gr, ug))
        gr
    }

    // Mutable list used, so that 'setRules' can set it
    //val runtimeRules: List<RuntimeRule> = mutableListOf()

    init {
        val productivity = Productivity(this.runtimeRules)
        val sameSpanCycles = SameSpanCycles(this.runtimeRules)
        val selfNestPaths = SelfNestPaths(this.runtimeRules)
        this.runtimeRules.forEach {
            it.productivity = productivity
            it.sameSpanCycles = sameSpanCycles
            it.selfNestPaths = selfNestPaths
        }
    }

    /**
     * The formal definition removes the rules that derive no string of terminals, and the options that use them,
     * before the parser and its automaton are built (Section 1, W17b). This finds them (RuntimeRule.isProductive,
     * RuntimeRule.nonProductiveOptions) so that the rule positions at start leave them out. Removing them changes
     * neither the language nor the trees, only what is expected (expected terminals, error recovery, completion).
     * Terminals and embedded grammars are productive. A least fixpoint over the rules reached from the rules of the set,
     * computed on first use (the rules of an embedded or extended grammar may get their right-hand side after this set is made).
     */
    internal class Productivity(private val rules: List<RuntimeRule>) {
        private val productive: Set<RuntimeRule> by lazy { compute() }

        // per choice rule, computed once from 'productive' (read by parallel parses, so not filled on demand)
        private val nonProductiveOptionsOf: Map<RuntimeRule, Set<Int>> by lazy {
            val p = productive
            reachedRules.mapNotNull { r ->
                (r.rhs as? RuntimeRuleRhsChoice)?.let { rhs -> rhs.options.indices.filterNot { allIn(p, rhs.options[it].rhsItems[0]) }.toSet() }
                    ?.takeIf { it.isNotEmpty() }?.let { r to it }
            }.toMap()
        }

        fun isProductive(rule: RuntimeRule): Boolean = rule.hasRhs.not() || rule.isTerminal || productive.contains(rule)

        fun nonProductiveOptions(rule: RuntimeRule): Set<Int> = nonProductiveOptionsOf[rule] ?: emptySet()

        private var reachedRules: Set<RuntimeRule> = emptySet()

        private fun allIn(p: Set<RuntimeRule>, items: List<Rule>) = items.all { (it as RuntimeRule).let { r -> r.hasRhs.not() || r.isTerminal || p.contains(r) } }

        private fun compute(): Set<RuntimeRule> {
            val reached = LinkedHashSet<RuntimeRule>()
            val todo = ArrayDeque(rules)
            while (todo.isNotEmpty()) {
                val r = todo.removeFirst()
                if (reached.add(r) && r.hasRhs && r.isNonTerminal) r.rhsItems.forEach { opt -> opt.forEach { todo.addLast(it as RuntimeRule) } }
            }
            val p = HashSet<RuntimeRule>()
            fun step(r: RuntimeRule): Boolean = when (val rhs = r.rhs) {
                is RuntimeRuleRhsTerminal -> true
                is RuntimeRuleRhsGoal -> allIn(p, listOf(rhs.userGoalRuleItem))
                is RuntimeRuleRhsConcatenation -> allIn(p, rhs.concatItems)
                is RuntimeRuleRhsChoice -> rhs.options.any { allIn(p, it.rhsItems[0]) }
                is RuntimeRuleRhsOptional -> true
                is RuntimeRuleRhsListSimple -> 0 == rhs.min || allIn(p, listOf(rhs.repeatedRhsItem))
                is RuntimeRuleRhsListSeparated -> 0 == rhs.min || (allIn(p, listOf(rhs.repeatedRhsItem)) && (rhs.min < 2 || allIn(p, listOf(rhs.separatorRhsItem))))
            }
            var changed = true
            while (changed) {
                changed = false
                for (r in reached) if (r.hasRhs && p.contains(r).not() && step(r)) {
                    p.add(r)
                    changed = true
                }
            }
            reachedRules = reached
            return p
        }
    }

    /**
     * The versions of the items of a list (formal definition, self-nested items and versions, Def treeorder 1 (a), (e), (f)):
     * for a list L with item X, the rules P_L on a path from X down to L on which every node can have the whole text of the item
     * (an edge Y -> Z for every Z in an option of Y whose other items are nullable) and that goes through no other list.
     * A node of such a rule is L again over its text, or not (for an empty text: it holds an empty L, or not); the items of L
     * use these versions. Computed on first use, like [SameSpanCycles].
     */
    internal class SelfNestPaths(private val rules: List<RuntimeRule>) {
        private val listsOf: Map<RuntimeRule, Set<RuntimeRule>> by lazy { compute() }

        /** the lists L with [rule] in P_L, or null when there is none */
        fun pathListsOf(rule: RuntimeRule): Set<RuntimeRule>? = listsOf[rule]

        /** true when the item of the list [list] is in P_list, so its items have versions */
        fun hasVersions(list: RuntimeRule): Boolean = when (val rhs = list.rhs) {
            is RuntimeRuleRhsListSimple -> listsOf[rhs.repeatedRhsItem]?.contains(list) == true
            is RuntimeRuleRhsListSeparated -> listsOf[rhs.repeatedRhsItem]?.contains(list) == true
            else -> false
        }

        private fun compute(): Map<RuntimeRule, Set<RuntimeRule>> {
            val reached = LinkedHashSet<RuntimeRule>()
            val todo = ArrayDeque(rules)
            while (todo.isNotEmpty()) {
                val r = todo.removeFirst()
                if (reached.add(r) && r.hasRhs && r.isNonTerminal) r.rhsItems.forEach { opt -> opt.forEach { todo.addLast(it as RuntimeRule) } }
            }
            val lists = reached.filter { it.hasRhs && it.rhs is RuntimeRuleRhsList }
            if (lists.isEmpty()) return emptyMap()
            val nullable = SameSpanCycles.nullableRulesOf(reached)
            fun isNullable(r: Rule) = nullable.contains(r as RuntimeRule)
            fun unitItems(items: List<Rule>): List<RuntimeRule> = items.indices
                .filter { i -> items.indices.all { k -> k == i || isNullable(items[k]) } }
                .map { items[it] as RuntimeRule }
            // edges of the rules that can be inside a path (no list, no terminal, no goal)
            val edges = HashMap<RuntimeRule, Set<RuntimeRule>>()
            for (r in reached) {
                if (r.hasRhs.not()) continue
                val next: List<RuntimeRule> = when (val rhs = r.rhs) {
                    is RuntimeRuleRhsConcatenation -> unitItems(rhs.concatItems)
                    is RuntimeRuleRhsChoice -> rhs.options.flatMap { unitItems(it.rhsItems[0]) }
                    is RuntimeRuleRhsOptional -> listOf(rhs.optionalItem)
                    else -> continue
                }
                edges[r] = next.filter { it.isNonTerminal }.toSet()
            }
            val res = HashMap<RuntimeRule, MutableSet<RuntimeRule>>()
            for (list in lists) {
                val item = when (val rhs = list.rhs) {
                    is RuntimeRuleRhsListSimple -> rhs.repeatedRhsItem
                    is RuntimeRuleRhsListSeparated -> rhs.repeatedRhsItem
                    else -> continue
                }
                if (edges.containsKey(item).not()) continue
                // the rules that reach the list
                val reachL = HashSet<RuntimeRule>()
                var changed = true
                while (changed) {
                    changed = false
                    for ((y, ns) in edges) if (reachL.contains(y).not() && ns.any { it == list || reachL.contains(it) }) {
                        reachL.add(y)
                        changed = true
                    }
                }
                if (reachL.contains(item).not()) continue
                // of those, the rules reached from the item
                val seen = HashSet<RuntimeRule>()
                val st = ArrayDeque(listOf(item))
                while (st.isNotEmpty()) {
                    val y = st.removeLast()
                    if (reachL.contains(y).not() || seen.add(y).not()) continue
                    edges[y]?.forEach { st.addLast(it) }
                }
                seen.forEach { res.getOrPut(it) { HashSet() }.add(list) }
            }
            return res
        }
    }

    /**
     * The rules that can lie on a same-span cycle of a forest (formal definition Def treeorder, F4): X derives X with every other
     * symbol on the way empty. Computed statically and on first use (the rules of other grammars get their rhs later), as a superset:
     * an edge X -> Y for every Y in an option of X whose other items are nullable (all items of lists and optionals).
     * Only nodes of these rules keep the choice for the read-out along the path (ParseGraph.cycleReadOut).
     */
    internal class SameSpanCycles(private val rules: List<RuntimeRule>) {
        private val onCycle: Set<RuntimeRule> by lazy { compute() }

        fun contains(rule: RuntimeRule): Boolean = onCycle.contains(rule)

        val isEmpty: Boolean get() = onCycle.isEmpty()

        private fun compute(): Set<RuntimeRule> {
            val reached = LinkedHashSet<RuntimeRule>()
            val todo = ArrayDeque(rules)
            while (todo.isNotEmpty()) {
                val r = todo.removeFirst()
                if (reached.add(r) && r.hasRhs && r.isNonTerminal) r.rhsItems.forEach { opt -> opt.forEach { todo.addLast(it as RuntimeRule) } }
            }
            val nullable = nullableRules(reached)
            fun isNullable(r: Rule) = nullable.contains(r as RuntimeRule)
            // edges X -> Y: Y can be the only non-empty symbol of a tree of X
            fun unitItems(items: List<Rule>): List<RuntimeRule> = items.indices
                .filter { i -> items.indices.all { k -> k == i || isNullable(items[k]) } }
                .map { items[it] as RuntimeRule }
            val edges = HashMap<RuntimeRule, Set<RuntimeRule>>()
            for (r in reached) {
                if (r.hasRhs.not()) continue
                val next: List<RuntimeRule> = when (val rhs = r.rhs) {
                    is RuntimeRuleRhsTerminal -> emptyList()
                    is RuntimeRuleRhsGoal -> listOf(rhs.userGoalRuleItem)
                    is RuntimeRuleRhsConcatenation -> unitItems(rhs.concatItems)
                    is RuntimeRuleRhsChoice -> rhs.options.flatMap { unitItems(it.rhsItems[0]) }
                    is RuntimeRuleRhsOptional -> listOf(rhs.optionalItem)
                    is RuntimeRuleRhsListSimple -> listOf(rhs.repeatedRhsItem)
                    is RuntimeRuleRhsListSeparated -> listOf(rhs.repeatedRhsItem, rhs.separatorRhsItem)
                }
                edges[r] = next.filter { it.isNonTerminal }.toSet()
            }
            // a rule is on a cycle if it reaches itself
            val result = HashSet<RuntimeRule>()
            for (r in edges.keys) {
                val seen = HashSet<RuntimeRule>()
                val stack = ArrayDeque(edges[r] ?: emptySet())
                while (stack.isNotEmpty()) {
                    val n = stack.removeLast()
                    if (n == r) {
                        result.add(r)
                        break
                    }
                    if (seen.add(n)) edges[n]?.forEach { stack.addLast(it) }
                }
            }
            return result
        }

        private fun nullableRules(reached: Set<RuntimeRule>): Set<RuntimeRule> = nullableRulesOf(reached)

        companion object {
            /** the rules of [reached] that can derive the empty string */
            fun nullableRulesOf(reached: Set<RuntimeRule>): Set<RuntimeRule> {
                val p = HashSet<RuntimeRule>()
                fun n(r: Rule) = p.contains(r as RuntimeRule)
                fun step(r: RuntimeRule): Boolean = when (val rhs = r.rhs) {
                    is RuntimeRuleRhsEmpty, is RuntimeRuleRhsEmptyList -> true
                    is RuntimeRuleRhsTerminal -> false
                    is RuntimeRuleRhsGoal -> n(rhs.userGoalRuleItem)
                    is RuntimeRuleRhsConcatenation -> rhs.concatItems.all { n(it) }
                    is RuntimeRuleRhsChoice -> rhs.options.any { o -> o.rhsItems[0].all { n(it) } }
                    is RuntimeRuleRhsOptional -> true
                    is RuntimeRuleRhsListSimple -> 0 == rhs.min || n(rhs.repeatedRhsItem)
                    is RuntimeRuleRhsListSeparated -> 0 == rhs.min || (n(rhs.repeatedRhsItem) && (rhs.min < 2 || n(rhs.separatorRhsItem)))
                }
                var changed = true
                while (changed) {
                    changed = false
                    for (r in reached) if (r.hasRhs && p.contains(r).not() && step(r)) {
                        p.add(r)
                        changed = true
                    }
                }
                return p
            }
        }
    }

    val skipRules: List<RuntimeRule> by lazy { this.runtimeRules.filter { it.isSkip } }

    val skipTerminals: Set<RuntimeRule> by lazyUnderBuildLock { this.skipParserStateSet?.usedTerminalRules ?: emptySet() }

    val nonSkipRules: Array<RuntimeRule> by lazy { this.runtimeRules.filter { it.isSkip.not() }.toTypedArray() }

    // used if scanning (excluding skip)
    // the canonical terminals if this rule set is in a family, as the parse runs over the canonical rules
    override val nonSkipTerminals: List<RuntimeRule> by lazy {
        this.runtimeRules.flatMap {
            when {
                it.isEmbedded -> (it.rhs as RuntimeRuleRhsEmbedded).embeddedRuntimeRuleSet.nonSkipTerminals.toList()
                it.isTerminal && it.isSkip.not() -> listOf(this.family?.toCanonical(it) ?: it)
                else -> emptyList()
            }
        }
    }

    // used if scanning (including skip)
    override val terminals: List<RuntimeRule> by lazy {
        // the canonical terminals if this rule set is in a family, as the parse runs over the canonical rules
        val fam = this.family
        if (null == fam) this.terminalByTag.values.toList() else this.terminalByTag.values.map { fam.toCanonical(it) }
        //this.runtimeRules.flatMap {
        //    when {
        //        it.isEmbedded -> (it.rhs as RuntimeRuleRhsEmbedded).embeddedRuntimeRuleSet.terminals.toList()
        //        it.isTerminal -> listOf(it)
        //       else -> emptyList()
        //    }
        //}
    }

    override val embeddedTerminals: List<RuntimeRule> by lazy {
        //TODO("What about recursive !")
        findEmbeddedRuleSets().flatMap {
            it.terminals
        }.toSet().toList()
    }

    /*
        val firstTerminals: Array<Set<RuntimeRule>> by lazy {
            this.runtimeRules.map { this.calcFirstTerminals(it) }
                .toTypedArray()
        }

        // used when calculating lookahead
        val expectedTerminalRulePositions = lazyMap<RulePosition, Array<RulePosition>> {
            calcExpectedTerminalRulePositions(it).toTypedArray()
        }
    */
    /*
    // used when calculating lookahead
    val firstTerminals2 by lazyMutableMapNotNull<RulePosition, List<RuntimeRule>> {
        val trps = expectedTerminalRulePositions[it] ?: arrayOf()
        trps.flatMap { it.items }.toSet().toList()
    }
*/

    private val rulesByTag by lazy {
        runtimeRules.associate { Pair(it.tag, it) }
    }
    private val nonTerminalRuleNumber by lazy {
        rulesByTag.filter { (k, v) -> v.isNonTerminal }.entries.associate { (k, v) -> Pair(k, v.number) }
    }
    private val terminalByTag: Map<String, RuntimeRule> by lazy {
        rulesByTag.filter { (k, v) -> v.isTerminal }
    }
    private val embeddedRuleNumber by lazy {
        rulesByTag.filter { (k, v) -> v.isEmbedded }.entries.associate { (k, v) -> Pair(k, v.number) }
    }

    // userGoalRule -> ParserStateSet
    // read without a lock by parses running in parallel, written under AutomatonBuildLock
    private val states_cache = concurrentMutableMapOf<String, ParserStateSet>()

    // the automaton cores shared by the (non-skip) goal rules of this rule set, per automaton kind; only changed under AutomatonBuildLock.
    // Goals built on demand share one core, goals built in advance (buildFor) share another: a build in advance gives each transition
    // the follow of the contexts of its own goal in place of the runtime placeholder, so its transitions hold only for the goals built
    // into the core, and a goal built on demand must not find them (it could have a context, e.g. the end of text, that they lack).
    private val goalAutomatonCore = mutableMapOf<AutomatonKind, AutomatonCore>()
    private val preBuiltGoalAutomatonCore = mutableMapOf<AutomatonKind, AutomatonCore>()

    /** must be called under AutomatonBuildLock */
    internal fun goalAutomatonCoreFor(automatonKind: AutomatonKind, forPreBuiltGoals: Boolean): AutomatonCore = when {
        forPreBuiltGoals -> this.preBuiltGoalAutomatonCore.getOrPut(automatonKind) { AutomatonCore(nextStateSetNumber++, this, false, automatonKind, true) }
        else -> this.goalAutomatonCore.getOrPut(automatonKind) { AutomatonCore(nextStateSetNumber++, this, false, automatonKind, false) }
    }

    /** must be called under AutomatonBuildLock */
    private fun createGoalStateSet(userGoalRuleName: String, automatonKind: AutomatonKind, forPreBuilt: Boolean): ParserStateSet {
        // all goal rules of this rule set share one automaton core (Lemma 'Locality of the automaton'), see [goalAutomatonCore]
        // and rule sets of one family share the automaton cores of their canonical rule set (same Lemma)
        val fam = this.family
        val userGoalRule = this.findRuntimeRule(userGoalRuleName)
        return when (fam) {
            null -> ParserStateSet(nextStateSetNumber++, this, userGoalRule, false, automatonKind, false, this.goalAutomatonCoreFor(automatonKind, forPreBuilt))
            else -> {
                val core = fam.canonical.goalAutomatonCoreFor(automatonKind, forPreBuilt)
                ParserStateSet(nextStateSetNumber++, this, userGoalRule, false, automatonKind, false, core, fam.toCanonical(userGoalRule))
            }
        }
    }

    /**
     * set when this rule set shares an automaton with other rule sets (see [RuntimeRuleSetFamily]);
     * the parse then runs over the canonical rules and its trees are mapped back to the rules of this rule set
     */
    var family: RuntimeRuleSetFamilyMember? = null
        internal set
    private val skipStateSet = mutableMapOf<RuntimeRule, ParserStateSet>()

    /**
     * <SKIP-MULTI> = <SKIP-CHOICE>+
     * <SKIP-CHOICE> = SR-0 | ... | SR-n
     */
    val skipParserStateSet: ParserStateSet? by lazyUnderBuildLock {
        if (skipRules.isEmpty()) {
            null
        } else {
            val skipChoiceRule = RuntimeRule(this.number, SKIP_CHOICE_RULE_NUMBER, SKIP_CHOICE_RULE_TAG, false, false).also {
                val options = skipRules.map { skpRl ->
                    RuntimeRuleRhsConcatenation(it, listOf(skpRl))
                }
                val rhs = RuntimeRuleRhsChoice(it, RuntimeRuleChoiceKind.LONGEST_PRIORITY, options)
                it.setRhs(rhs)
            }
            val skipMultiRule = RuntimeRule(this.number, SKIP_RULE_NUMBER, SKIP_MULTI_TAG, false, false)
                .also { it.setRhs(RuntimeRuleRhsListSimple(it, 1, -1, skipChoiceRule)) }

            //TODO: how to set AutomatonKind here!
            val ss = ParserStateSet(nextStateSetNumber++, this, skipMultiRule, true, AutomatonKind.LOOKAHEAD_1, false)
            ss
        }
    }

    /*
    //called from ParserStateSet, which adds the Goal GrammarRule bits
    internal val parentPosition by lazyMutableMapNotNull<RuntimeRule, Set<RulePosition>> { childRR ->
        //TODO: this is slow, is there a better way?
        this.runtimeRules.flatMap { rr ->
            val rps = rr.rulePositions
            val f = rps.filter { rp ->
                rp.items.contains(childRR)
            }
            f
        }.toSet()
    }
*/
    internal var nextStateSetNumber = 0

    override fun automatonFor(goalRuleName: String, automatonKind: AutomatonKind): Automaton {
        this.buildFor(goalRuleName, automatonKind)
        return this.states_cache[goalRuleName]!! //findRuntimeRule would throw exception if not exist
    }

    override fun usedAutomatonFor(goalRuleName: String): Automaton {
        return this.states_cache[goalRuleName]!!
    }

    /*
        internal fun createAllSkipStates() {
            this.skipRules.forEach { skipRule ->
                val stateSet = ParserStateSet(nextStateSetNumber++, this, skipRule, emptySet(), true)
                this.skipStateSet[skipRule] = stateSet
                val startSet = skipRule.rulePositions.map { rp ->
                    stateSet.states[rp]
                    RulePositionWithLookahead(rp, emptySet())
                }.toSet()
                startSet.transitiveClosure { parent ->
                    val parentRP = parent.rulePosition
                    parentRP.items.flatMap { rr ->
                        rr.rulePositions.mapNotNull { childRP ->
                            val childRPEnd = RulePosition(childRP.runtimeRule, childRP.option, RulePosition.END_OF_RULE)
                            //val elh = this.calcLookahead(parent, childRPEnd, parent.lookahead)
                            val childEndState = stateSet.states[childRPEnd] // create state!
                            val lh = this.calcLookahead(parent, childRP, parent.lookahead)
                            //childEndState.addParentRelation(ParentRelation(parentRP, elh))
                            RulePositionWithLookahead(childRP, lh)
                            //TODO: this seems different to the other closures!
                        }
                    }.toSet()
                }
            }
        }

        fun fetchSkipStates(rulePosition: RulePosition): ParserState {
            return this.skipStateSet.values.mapNotNull { it.fetchOrNull(rulePosition) }.first() //TODO: maybe more than 1 !
        }
    */
    /*
    internal fun calcLookahead(parent: RulePositionWithLookahead?, childRP: RulePosition, ifEmpty: Set<RuntimeRule>): Set<RuntimeRule> {
        return when (childRP.runtimeRule.kind) {
            RuntimeRuleKind.TERMINAL -> useParentLH(parent, ifEmpty)
            RuntimeRuleKind.EMBEDDED -> useParentLH(parent, ifEmpty)
            //val rr = childRP.runtimeRule
            //rr.embeddedRuntimeRuleSet!!.firstTerminals[rr.embeddedStartRule!!.number]
            //}
            RuntimeRuleKind.GOAL -> when (childRP.position) {
                0 -> childRP.runtimeRule.rhs.items.drop(1).toSet()
                else -> emptySet()
            }

            RuntimeRuleKind.NON_TERMINAL -> {
                when {
                    childRP.isAtEnd -> useParentLH(parent, ifEmpty)
                    else -> {
                        //this childRP will not itself be applied to Height or GRAFT,
                        // however it should carry the FIRST of next in the child,
                        // so that this childs children can use it if needed
                        childRP.items.flatMap { fstChildItem ->
                            val nextRPs = childRP.next() //nextRulePosition(childRP, fstChildItem)
                            nextRPs.flatMap { nextChildRP ->
                                if (nextChildRP.isAtEnd) {
                                    if (null == parent) {
                                        ifEmpty
                                    } else {
                                        calcLookahead(null, parent.rulePosition, parent.lookahead)
                                    }
                                } else {
                                    val lh: List<RuntimeRule> = this.firstTerminals2[nextChildRP]
                                    if (lh.isEmpty()) {
                                        error("should never happen")
                                    } else {
                                        lh
                                    }
                                }
                            }
                        }.toSet()
                    }
                }
            }
        }
    }

    private fun useParentLH(parent: RulePositionWithLookahead?, ifEmpty: Set<RuntimeRule>): Set<RuntimeRule> {
        return if (null == parent) {
            ifEmpty
        } else {
            if (parent.isAtEnd) {
                parent.lookahead
            } else {
                val nextRPs = parent.rulePosition.next()//nextRulePosition(parent.rulePosition, childRP.runtimeRule)
                nextRPs.flatMap { nextRP ->
                    if (nextRP.isAtEnd) {
                        calcLookahead(null, parent.rulePosition, parent.lookahead)
                    } else {
                        val lh: List<RuntimeRule> = this.firstTerminals2[nextRP]
                        if (lh.isEmpty()) {
                            error("should never happen")
                        } else {
                            lh
                        }
                    }
                }.toSet()
            }
        }
    }
*/
    fun buildFor(userGoalRuleName: String, automatonKind: AutomatonKind): ParserStateSet = AutomatonBuildLock.withLock {
        val existing = this.states_cache[userGoalRuleName]
        val ss = when {
            null == existing -> this.createGoalStateSet(userGoalRuleName, automatonKind, true)
            existing.core.forPreBuiltGoals -> existing
            else -> {
                // built on demand so far: build it in the core of the goals built in advance (see [goalAutomatonCore]).
                // Parsers that still hold the on-demand goal keep using it, it stays correct.
                val odCore = existing.core
                odCore.removeGoal(existing)
                if (odCore.goals.isEmpty() && this.goalAutomatonCore[automatonKind] === odCore) this.goalAutomatonCore.remove(automatonKind)
                this.createGoalStateSet(userGoalRuleName, automatonKind, true)
            }
        }
        this.states_cache[userGoalRuleName] = ss
        ss.build()
    }

    override fun addPreBuiltFor(userGoalRuleName: String, automaton: Automaton) {
        AutomatonBuildLock.withLock { this.states_cache[userGoalRuleName] = automaton as ParserStateSet }
    }

    fun fetchStateSetFor(userGoalRule: Rule, automatonKind: AutomatonKind): ParserStateSet =
        fetchStateSetFor(userGoalRule.tag, automatonKind)

    internal fun fetchStateSetFor(userGoalRuleName: String, automatonKind: AutomatonKind): ParserStateSet {
        //TODO: need to cache by possibleEndOfText also
        return this.states_cache[userGoalRuleName] ?: AutomatonBuildLock.withLock {
            var stateSet = this.states_cache[userGoalRuleName]
            if (null == stateSet) {
                stateSet = this.createGoalStateSet(userGoalRuleName, automatonKind, false)
                this.states_cache[userGoalRuleName] = stateSet
            }
            stateSet
        }
    }

    fun findEmbeddedRuleSets(found: Set<RuntimeRuleSet> = emptySet()): Set<RuntimeRuleSet> {
        return when {
            found.contains(this) -> found
            else -> {
                val res = runtimeRules.filter { it.isEmbedded }.flatMap {
                    val es = (it.rhs as RuntimeRuleRhsEmbedded).embeddedRuntimeRuleSet
                    val r = es.findEmbeddedRuleSets(found + this)
                    r + es
                }.toSet()
                res
            }
        }
    }

    /** the build-time checks of the preference rules (formal definition, Def prefrule and Def prefblocks) */
    fun preferenceRuleIssues(): List<PreferenceRuleIssue> = PreferenceAnalysis(this).staticIssues()

    fun findRuntimeRule(tag: String): RuntimeRule {
        return this.rulesByTag[tag] ?: error("Internal Error: RuntimeRule '${tag}' not found")
    }

    fun findRuntimeRuleOrNull(tag: String): RuntimeRule? = this.rulesByTag[tag]

    fun findTerminalRule(tag: String): RuntimeRule {
        return this.terminalByTag[tag]
            ?: error("Terminal RuntimeRule ${tag} not found")
    }

    internal fun precedenceRulesFor(precedenceContext: RuntimeRule): RuntimePreferenceRule? =
        this.precedenceRules.firstOrNull {
            (it as RuntimePreferenceRule).contextRule == precedenceContext
        } as RuntimePreferenceRule?

    /*
    // used when calculating lookahead ?
    private fun calcExpectedItemRulePositionTransitive(rp: RulePosition): Set<RulePosition> {
        val s = setOf(rp)//rp.runtimeRule.calcExpectedRulePositions(rp.position)

        return s.transitiveClosure { rp ->
            if (RulePosition.END_OF_RULE == rp.position) {
                emptySet()
            } else {
                when (rp.runtimeRule.kind) {
                    RuntimeRuleKind.TERMINAL -> emptySet<RulePosition>()
                    RuntimeRuleKind.GOAL,
                    RuntimeRuleKind.NON_TERMINAL -> {
                        val item = rp.runtimeRule.item(rp.option, rp.position) ?: TODO()
                        when (item.kind) {
                            RuntimeRuleKind.GOAL -> TODO()
                            RuntimeRuleKind.TERMINAL -> setOf(rp)
                            RuntimeRuleKind.NON_TERMINAL -> item.calcExpectedRulePositions(0)
                            RuntimeRuleKind.EMBEDDED -> {
                                val embeddedStartRp = RulePosition(item.embeddedStartRule!!, 0, RulePosition.START_OF_RULE)
                                item.embeddedRuntimeRuleSet!!.expectedTerminalRulePositions[embeddedStartRp]!!.toSet()
                            }
                        }
                    }

                    RuntimeRuleKind.EMBEDDED -> TODO()
                }
            }.toSet()
        }
    }

    private fun calcExpectedTerminalRulePositions(rp: RulePosition): Set<RulePosition> {
        val nextItems = this.calcExpectedItemRulePositionTransitive(rp)
        return nextItems.filter {
            when (it.runtimeRule.kind) {
                RuntimeRuleKind.TERMINAL -> false
                else -> {
                    if (RulePosition.END_OF_RULE == it.position) {
                        false
                    } else {
                        it.items.any { it.kind == RuntimeRuleKind.TERMINAL }
                    }
                }
            }
        }.toSet() //TODO: cache ?
    }


      private fun calcFirstSubRules(runtimeRule: RuntimeRule): Set<RuntimeRule> {
          return runtimeRule.findSubRulesAt(0)
      }

      private fun calcFirstTerminals(runtimeRule: RuntimeRule): Set<RuntimeRule> {
          var rr = runtimeRule.findTerminalAt(0)
          for (r in this.calcFirstSubRules(runtimeRule)) {
              rr += r.findTerminalAt(0)
          }
          return rr
      }
  */
    fun usedAutomatonToString(userGoalRuleName: String, withStates: Boolean = false) =
        this.states_cache[userGoalRuleName]!!.usedAutomatonToString(withStates)

    internal fun fullAutomatonToString(goalRuleName: String, automatonKind: AutomatonKind): String {
        this.buildFor(goalRuleName, automatonKind)
        return this.usedAutomatonToString("S")
    }

    fun calcUsedRules(
        rule: RuntimeRule,
        used: MutableSet<RuntimeRule> = mutableSetOf(),
        done: BooleanArray = BooleanArray(this.runtimeRules.size)
    ): Set<RuntimeRule> {
        return when {
            rule.isGoal -> {
                used.add(rule)
                for (sr in rule.rhsItems.flatten()) {
                    calcUsedRules(sr as RuntimeRule, used, done)
                }
                used
            }

            rule.number >= 0 && done[rule.number] -> used
            else -> when {
                rule.isNonTerminal -> {
                    used.add(rule)
                    if (rule.number >= 0) done[rule.number] = true
                    for (sr in rule.rhsItems.flatten()) {
                        calcUsedRules(sr as RuntimeRule, used, done)
                    }
                    used
                }

                else -> {
                    used.add(rule)
                    if (rule.number > 0) done[rule.number] = true
                    used
                }
            }
        }
    }

    // only used in test
    override fun clone(): RuntimeRuleSet {
        val cloneNumber = nextRuntimeRuleSetNumber++
        val clonedRules = this.runtimeRules.associate { rr ->
            val cr = RuntimeRule(cloneNumber, rr.number, rr.name, rr.isSkip, rr.isPseudo)
            Pair(rr.tag, cr)
        }
        // rules shared by all rule sets (e.g. <EMPTY>) are not in runtimeRules, they are used as they are
        val shared = listOf(EMPTY, EMPTY_LIST, END_OF_TEXT, USE_RUNTIME_LOOKAHEAD, ANY_LOOKAHEAD, UNDEFINED_RULE).associateBy { it.tag }
        val ruleMap = shared + clonedRules
        this.runtimeRules.forEach {
            val cr = clonedRules[it.tag] ?: error("Internal Error: cannot find cloned rule with tag '${it.tag}' ")
            cr.setRhs(it.rhs.clone(ruleMap))
        }
        val rules = clonedRules.values.toList()
        fun cloned(rr: RuntimeRule) = ruleMap[rr.tag] ?: error("Internal Error: cannot find cloned rule with tag '${rr.tag}' ")
        val clonedPrecedenceRules = this.precedenceRules.map {
            val clonedCtx = cloned(it.contextRule as RuntimeRule)
            val clonedPrecRules = (it as RuntimePreferenceRule).options.map { pr ->
                val cTgt = pr.spine.map { cloned(it) }
                val cOp = pr.operators.map { cloned(it) }.toSet()
                RuntimePreferenceRule.RuntimePreferenceOption(pr.precedence, cTgt, pr.option, cOp, pr.associativity)
            }
            RuntimePreferenceRule(clonedCtx, clonedPrecRules)
        }
        val clone = RuntimeRuleSet(cloneNumber, qualifiedName, rules, clonedPrecedenceRules, skipRequiredBetweenTokens)
        return clone
    }

    // --- RuleSet ---
    override val rule: List<Rule> get() = runtimeRules

    override fun toString(): String {
        val rulesStr = this.runtimeRules
            .sortedBy { it.tag }
            .map {
                "  " + it.asString
            }.joinToString("\n")
        val precRules = this.precedenceRules
            .sortedBy { it.contextRule.tag }
            .joinToString(separator = "\n") {
                val opts = it.options.joinToString(separator = "\n") {
                    "    ${it.precedence} ${it.associativity} ${it.spine.joinToString(separator = "<-") { it.tag }} ${it.option} ${it.operators}"
                }
                "  PREC ${it.contextRule.tag} {\n${opts}\n  }"
            }
        val s = """
RuntimeRuleSet '$qualifiedName' {
${rulesStr}
${precRules}
}
""".trimIndent()
        return s
    }

    override fun hashCode(): Int = number
    override fun equals(other: Any?): Boolean = when {
        other is RuntimeRuleSet -> this.number == other.number
        else -> false
    }
}