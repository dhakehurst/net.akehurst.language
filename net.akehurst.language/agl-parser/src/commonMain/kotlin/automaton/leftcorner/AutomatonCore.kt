/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.automaton.leftcorner

import net.akehurst.language.agl.runtime.structure.RulePositionRuntime
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsChoice
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsConcatenation
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsList
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSeparated
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSimple
import net.akehurst.language.parser.api.OptionNum
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.util.AutomatonBuildLock
import net.akehurst.language.agl.util.Debug
import net.akehurst.language.agl.util.concurrentMutableMapOf
import net.akehurst.language.agl.util.lazyUnderBuildLock
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.automaton.api.StateNumber

/** creates (interned) lookahead sets; implemented by [AutomatonCore] and, by delegation, by [ParserStateSet] */
interface LookaheadSetFactory {
    fun createLookaheadSet(includeRT: Boolean, includeEOT: Boolean, matchAny: Boolean, content: Set<RuntimeRule>): LookaheadSet
    fun createLookaheadSet(part: LookaheadSetPart): LookaheadSet = createLookaheadSet(part.includesRT, part.includesEOT, part.matchANY, part.content)
}

/**
 * The states, transitions and lookahead sets of one rule set (for one automaton kind), shared by every goal rule of that rule set.
 *
 * A state is identified by its rule positions. By the locality lemma of the formal definition (Lemma 'Locality of the automaton'),
 * the transitions of a context depend only on the rules reachable from that context, with what follows resolved at run time;
 * so the states of two goal rules of one rule set are the same states with the same transitions.
 * Only the goal rule positions (start and finish of each goal) are goal specific, and they are different rule positions
 * because every user goal rule has its own goal rule ([RuntimeRuleSet.goalRuleFor]).
 * Transitions are cached per context state (the previous state), so a transition whose context is a goal state belongs to that goal.
 *
 * The goal-specific parts (goal rule, used rules, whether it was built in advance) are in [ParserStateSet], one per goal rule.
 */
class AutomatonCore(
    val number: Int,
    val runtimeRuleSet: RuntimeRuleSet,
    val isSkip: Boolean,
    val automatonKind: AutomatonKind,
    /** true if only goals built in advance use this core (see RuntimeRuleSet.goalAutomatonCore) */
    val forPreBuiltGoals: Boolean = false
) : LookaheadSetFactory {

    // the automaton is built on demand, possibly by several parses at the same time:
    // what is built is changed only under AutomatonBuildLock, finding what is already built does not need the lock
    private var nextLookaheadSetId = 0
    private val lookaheadSets = concurrentMutableMapOf<LookaheadSetKey, LookaheadSet>()
    private var nextStateNumber = 0

    companion object {
        /** the items of the option of [rp] (concatenation or choice option) */
        internal fun bodyOf(rp: RulePositionRuntime): List<RuntimeRule> {
            val rule = rp.rule
            return when {
                rule.isChoice -> (rule.rhs as RuntimeRuleRhsChoice).options[rp.option.asIndex].rhsItems[0]
                else -> rule.rhsItems[0]
            }.map { it as RuntimeRule }
        }
    }

    /** the static part of the preference rules (formal definition, preference rules on finished subtrees) */
    internal val preference: PreferenceAnalysis by lazy { PreferenceAnalysis(this.runtimeRuleSet) }

    /**
     * The rule options whose nodes are tagged with their context (formal definition Def contextual forest, Prop partialtags):
     * a static superset of Z_F, the complete states (A,o,END) with an outer step that the drops can decide differently in two contexts:
     * the height of the first child X0 that the drops (N1), (N2) can drop (A is a list without maximum and minimum at most 1 whose item
     * derives A by unit steps, or X0 and A derive each other by unit steps).
     * The incomplete nodes of these options record their context too, so the children made in one context are not used in another.
     * The preference rules on finished subtrees need no tags (see PreferenceMarks); a grammar without self-nesting lists can still need
     * tags (for (N2), break-it B2). Value: the options of a rule tagged (null: every option of a list rule).
     */
    internal val contextTaggedOptions: Map<RuntimeRule, Set<OptionNum>?> by lazy {
        val rrs = this.runtimeRuleSet
        val res = HashMap<RuntimeRule, Set<OptionNum>?>()
        for (r in rrs.runtimeRules) {
            if (r.isNonTerminal.not() || r.isGoal || r.isEmbedded) continue
            val rhs = r.rhs
            if (rhs is RuntimeRuleRhsList) {
                if (isSelfNestingCandidate(r)) res[r] = null
                continue
            }
            val opts = mutableSetOf<OptionNum>()
            for (rp0 in r.rulePositionsAtStart) {
                val body = bodyOf(rp0)
                val x0 = body.firstOrNull() ?: continue
                val first = x0.isNonTerminal && unitDerivesStatic(x0, r) && unitDerivesStatic(r, x0)
                if (first) opts.add(rp0.option)
            }
            if (opts.isNotEmpty()) res[r] = opts
        }
        // closed up the tree (Prop partialtags): a first child has the context of its parent, so a rule with a tagged first item is
        // tagged too (up the left spine, by the heights); a child at a recording position takes its tag from its parent's context,
        // and every option with a recording position is tagged above already
        var changed = true
        while (changed) {
            changed = false
            for (r in rrs.runtimeRules) {
                if (r.isNonTerminal.not() || r.isGoal || r.isEmbedded || (res.containsKey(r) && null == res[r])) continue
                val rhs = r.rhs
                if (rhs is RuntimeRuleRhsList) {
                    if (res.containsKey(listItemOf(rhs))) { res[r] = null; changed = true }
                    continue
                }
                val have = res[r] ?: emptySet()
                val add = r.rulePositionsAtStart.filter { rp0 -> rp0.option !in have && bodyOf(rp0).firstOrNull()?.let { res.containsKey(it) } == true }.map { it.option }
                if (add.isNotEmpty()) { res[r] = have + add; changed = true }
            }
        }
        // a forest node of the implementation holds all options of its rule (and its stack nodes are compared with the other options
        // when they complete), so a rule is tagged when any of its options is
        for (r in res.keys.toList()) res[r] = null
        res
    }

    /**
     * a list without maximum, with minimum at most 1, whose item derives it by unit steps, or a list of [minTwoNestLists]
     * (the drop (N1) applies to its heights)
     */
    private fun isSelfNestingCandidate(list: RuntimeRule): Boolean {
        val rhs = list.rhs as? RuntimeRuleRhsList ?: return false
        if (RuntimeRuleRhsList.MULTIPLICITY_N != rhs.max) return false
        return when {
            rhs.min <= 1 -> unitDerivesStatic(listItemOf(rhs), list)
            else -> minTwoNestLists.contains(list)
        }
    }

    /**
     * The lists R with item E that satisfy condition (M2) of the formal definition (sec:selfnest, C2-8 of the second break-it round),
     * apart from its start symbol part, which depends on the goal (see RuntimeParserAgl): the drop (N1) also applies to them.
     *  (i) R = E{2,∞} or R = [E/s]{2,∞} where s does not derive the empty text;
     *  (ii) E does not derive the empty text;
     *  (iii) every occurrence of R is the whole body of an option of E (so E derives R by a unit step);
     *  (iv) no line of a preference block names E or a rule that E can reach.
     * With a list of minimum 2 the nested list cannot always be replaced by items of the outer one, but under (M2) the trees the drop
     * removes always have a better tree in the same option, so the selected tree and forest stay the same (Prop mintwo).
     */
    internal val minTwoNestLists: Set<RuntimeRule> by lazy {
        val rules = this.runtimeRuleSet.runtimeRules.filter { it.hasRhs }
        // the empty rules of options are not in runtimeRules: reach them through the items
        val reached = LinkedHashSet<RuntimeRule>()
        val todo = ArrayDeque(rules)
        while (todo.isNotEmpty()) {
            val r = todo.removeFirst()
            if (reached.add(r) && r.hasRhs && r.isNonTerminal && r.isEmbedded.not()) r.rhsItems.forEach { opt -> opt.forEach { todo.addLast(it as RuntimeRule) } }
        }
        val nullable = RuntimeRuleSet.SameSpanCycles.nullableRulesOf(reached)
        val res = HashSet<RuntimeRule>()
        for (list in rules) {
            val rhs = list.rhs as? RuntimeRuleRhsList ?: continue
            if (RuntimeRuleRhsList.MULTIPLICITY_N != rhs.max || 2 != rhs.min) continue
            val item = listItemOf(rhs)
            val sepOk = when (rhs) {
                is RuntimeRuleRhsListSimple -> true
                is RuntimeRuleRhsListSeparated -> nullable.contains(rhs.separatorRhsItem).not()
            }
            if (sepOk.not() || nullable.contains(item)) continue
            val occursOnlyAsOptionOfItem = rules.all { r ->
                r.isGoal || when (val rr = r.rhs) {
                    is RuntimeRuleRhsChoice -> rr.options.all { o ->
                        val body = o.rhsItems[0]
                        body.contains(list).not() || (r == item && 1 == body.size)
                    }
                    is RuntimeRuleRhsConcatenation -> rr.concatItems.contains(list).not() || (r == item && 1 == rr.concatItems.size)
                    else -> r.rhsItems.none { o -> o.contains(list) }
                }
            }
            if (occursOnlyAsOptionOfItem.not() || rules.none { r -> r == item && r.rhsItems.any { o -> o == listOf(list) } }) continue
            if (preference.reachesNamedRule(item)) continue
            res.add(list)
        }
        res
    }

    private fun listItemOf(rhs: RuntimeRuleRhsList): RuntimeRule = when (rhs) {
        is RuntimeRuleRhsListSimple -> rhs.repeatedRhsItem
        is RuntimeRuleRhsListSeparated -> rhs.repeatedRhsItem
    }

    private val _unitDerives = HashMap<Pair<RuntimeRule, RuntimeRule>, Boolean>()

    /** true if [from] derives [to] by zero or more unit steps (a choice option or a concatenation with exactly one item) */
    private fun unitDerivesStatic(from: RuntimeRule, to: RuntimeRule): Boolean = _unitDerives.getOrPut(Pair(from, to)) {
        val done = mutableSetOf<RuntimeRule>()
        val todo = ArrayDeque(listOf(from))
        var found = false
        while (todo.isNotEmpty() && found.not()) {
            val r = todo.removeFirst()
            if (r == to) found = true
            if (done.add(r).not()) continue
            when (val rhs = r.rhs) {
                is RuntimeRuleRhsChoice, is RuntimeRuleRhsConcatenation -> rhs.rhsItems.filter { 1 == it.size }.forEach { todo.add(it[0] as RuntimeRule) }
                else -> Unit
            }
        }
        found
    }

    /**
     * The read-out checks that the root has a repetition-free tree (Theorem exact (b)): needed when nodes are tagged and the grammar
     * has a same-span cycle; without a cycle every tree is repetition-free.
     */
    internal val checksRepetitionFree: Boolean by lazy {
        contextTaggedOptions.isNotEmpty() && this.runtimeRuleSet.runtimeRules.any { it.isOnSameSpanCycle }
    }

    private data class LookaheadSetKey(val includeRT: Boolean, val includeEOT: Boolean, val matchAny: Boolean, val content: Set<RuntimeRule>)

    internal val runtimeTransitionCalculator = RuntimeTransitionCalculator(this)

    internal val buildCache: BuildCache by lazyUnderBuildLock {
        when (automatonKind) {
            AutomatonKind.LOOKAHEAD_NONE -> TODO() //BuildCacheLC0(this)
            AutomatonKind.LOOKAHEAD_SIMPLE -> TODO()
            AutomatonKind.LOOKAHEAD_1 -> BuildCacheLC1(this)
        }
    }

    /** the goal automata (one per goal rule) that use this core */
    private val _goals = mutableListOf<ParserStateSet>()
    internal val goals: List<ParserStateSet> get() = AutomatonBuildLock.withLock { _goals.toList() }

    internal fun addGoal(goal: ParserStateSet) = AutomatonBuildLock.withLock {
        _goals.add(goal)
    }

    internal fun removeGoal(goal: ParserStateSet) = AutomatonBuildLock.withLock {
        _goals.remove(goal)
    }

    /** true if every goal that uses this core was built in advance, so no transition should need computing */
    val preBuilt: Boolean get() = AutomatonBuildLock.withLock { _goals.isNotEmpty() && _goals.all { it.preBuilt } }

    /*
     * A collection of RulePositions identifies a Parser state.
     * similar to LR(0) states
     * Lookahead on the transitions allows for equivalence to LR(1)
     */
    private val _statesByRulePosition = mutableMapOf<List<RulePositionRuntime>, ParserState>()
    private val _states = mutableListOf<ParserState>()

    // the states that contain each rule position, in the order they were created (the order of _states), so that
    // fetchState and fetchCompatibleState find the same state as a scan of _states would, without scanning all states
    private val _statesContaining = mutableMapOf<RulePositionRuntime, MutableList<ParserState>>()

    val allBuiltStates: List<ParserState> get() = AutomatonBuildLock.withLock { this._states.toList() }
    val allBuiltTransitions: Set<Transition> get() = this.allBuiltStates.flatMap { it.outTransitions.allBuiltTransitions }.toSet()

    internal val firstOf = FirstOf()

    /** RuntimeParserAgl.followInItem results; they depend only on the grammar (rule positions and FIRST), so are shared by every parse */
    internal val followInItemCache = concurrentMutableMapOf<Pair<RulePositionRuntime, RuntimeRule>, LookaheadSetPart>()

    internal fun createState(rulePositions: List<RulePositionRuntime>): ParserState = AutomatonBuildLock.withLock {
        val existing = this._statesByRulePosition[rulePositions]
        if (null != existing) {
            existing
        } else {
            val state = ParserState(StateNumber(this.nextStateNumber++), rulePositions.toList(), this)
            this._statesByRulePosition[rulePositions] = state
            this._states.add(state.number.value, state)
            for (rp in state.rulePosition.toSet()) this._statesContaining.getOrPut(rp) { mutableListOf() }.add(state)
            state
        }
    }

    internal fun createMergedState(rulePositions: List<RulePositionRuntime>): ParserState = AutomatonBuildLock.withLock {
        val existing = this._statesByRulePosition[rulePositions]
        if (null != existing) {
            existing
        } else {
            val si = this.buildCache.mergedStateInfoFor(rulePositions)
            val state = createState(si.rulePositions.toList())
            state
        }
    }

    // the first state (in the order of _states) with exactly these rule positions;
    // every such state contains rulePositions[0], so only the states containing it need to be looked at
    internal fun fetchState(rulePositions: List<RulePositionRuntime>): ParserState? = AutomatonBuildLock.withLock {
        val rps = rulePositions.toSet()
        when {
            rulePositions.isEmpty() -> this._states.firstOrNull { it.rulePosition.toSet() == rps }
            else -> this._statesContaining[rulePositions[0]]?.firstOrNull { it.rulePosition.toSet() == rps }
        }
    }

    internal fun fetchOrCreateMergedState(rulePositions: List<RulePositionRuntime>): ParserState =
        fetchState(rulePositions) ?: this.createMergedState(rulePositions)

    // the first state (in the order of _states) that contains all these rule positions;
    // every such state contains rulePositions[0], so only the states containing it need to be looked at
    internal fun fetchCompatibleState(rulePositions: List<RulePositionRuntime>): ParserState? = AutomatonBuildLock.withLock {
        when {
            rulePositions.isEmpty() -> this._states.firstOrNull()
            else -> this._statesContaining[rulePositions[0]]?.firstOrNull { it.rulePosition.containsAll(rulePositions) }
        }
    }

    internal fun fetchCompatibleOrCreateState(rulePositions: List<RulePositionRuntime>): ParserState =
        fetchCompatibleState(rulePositions) ?: this.createMergedState(rulePositions)

    override fun createLookaheadSet(includeRT: Boolean, includeEOT: Boolean, matchAny: Boolean, content: Set<RuntimeRule>): LookaheadSet {
        return when {
            content.isEmpty() -> when {
                matchAny -> LookaheadSet.ANY
                includeRT && includeEOT.not() && matchAny.not() -> LookaheadSet.RT
                includeRT.not() && includeEOT && matchAny.not() -> LookaheadSet.EOT
                includeRT.not() && includeEOT.not() && matchAny.not() -> LookaheadSet.EMPTY
                includeRT && includeEOT.not() && matchAny.not() -> LookaheadSet.RT
                includeRT && includeEOT && matchAny.not() -> LookaheadSet.RT_EOT
                else -> error("Internal Error: situation not handled")
            }

            else -> {
                val key = LookaheadSetKey(includeRT, includeEOT, matchAny, content)
                this.lookaheadSets[key] ?: AutomatonBuildLock.withLock {
                    this.lookaheadSets[key] ?: run {
                        val num = this.nextLookaheadSetId++
                        val lhs = LookaheadSet(num, includeRT, includeEOT, matchAny, content)
                        this.lookaheadSets[key] = lhs
                        lhs
                    }
                }
            }
        }
    }

    override fun hashCode(): Int = this.number
    override fun equals(other: Any?): Boolean = when (other) {
        is AutomatonCore -> this.number == other.number
        else -> false
    }

    override fun toString(): String = "AutomatonCore{$number (${this.runtimeRuleSet.qualifiedName}${if (isSkip) " skip" else ""}) }"
}
