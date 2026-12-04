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

package net.akehurst.language.automaton.leftcorner

import net.akehurst.language.agl.runtime.structure.*
import net.akehurst.language.agl.util.AutomatonBuildLock
import net.akehurst.language.agl.util.Debug
import net.akehurst.language.agl.util.concurrentMutableMapOf
import net.akehurst.language.agl.util.lazyUnderBuildLock
import kotlin.concurrent.Volatile
import net.akehurst.language.automaton.api.Automaton
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.automaton.api.AutomatonState
import net.akehurst.language.automaton.api.AutomatonTransition
import net.akehurst.language.automaton.api.StateNumber
import net.akehurst.language.automaton.leftcorner.ParserState.Companion.lhs
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.parser.api.RuleSet

class ParserStateSet(
    val number: Int,
    val runtimeRuleSet: RuntimeRuleSet,
    val userGoalRule: RuntimeRule,
    val isSkip: Boolean,
    val automatonKind: AutomatonKind,
    preBuilt: Boolean
) : Automaton {

    // the automaton is built on demand, possibly by several parses at the same time:
    // what is built is changed only under AutomatonBuildLock, finding what is already built does not need the lock
    private var nextLookaheadSetId = 0
    private val lookaheadSets = concurrentMutableMapOf<LookaheadSetKey, LookaheadSet>()
    private var nextStateNumber = 0

    private data class LookaheadSetKey(val includeRT: Boolean, val includeEOT: Boolean, val matchAny: Boolean, val content: Set<RuntimeRule>)

    internal val runtimeTransitionCalculator = RuntimeTransitionCalculator(this)

    @Volatile
    var preBuilt = preBuilt; private set
    internal val buildCache: BuildCache by lazyUnderBuildLock {
        when (automatonKind) {
            AutomatonKind.LOOKAHEAD_NONE -> TODO() //BuildCacheLC0(this)
            AutomatonKind.LOOKAHEAD_SIMPLE -> TODO()
            AutomatonKind.LOOKAHEAD_1 -> BuildCacheLC1(this)
        }
    }

    val usedRules: Set<RuntimeRule> by lazyUnderBuildLock { this.runtimeRuleSet.calcUsedRules(this.startState.runtimeRules.first()) }
    val usedTerminalRules: Set<RuntimeRule> by lazyUnderBuildLock { this.usedRules.filter { it.isTerminal }.toSet() }
    val usedNonTerminalRules: Set<RuntimeRule> by lazyUnderBuildLock { this.usedRules.filter { it.isNonTerminal }.toSet() }
    val firstTerminals: Set<RuntimeRule> by lazyUnderBuildLock { this.startState.transitionsGoal(this.startState).map { it.target.firstRule }.toSet() }
    val embeddedRuntimeRuleSet: Set<RuntimeRuleSet> by lazyUnderBuildLock {
        val embRules = this.usedRules.filter { it.isEmbedded }.toSet()
        embRules.map {
            val rhs = it.rhs as RuntimeRuleRhsEmbedded
            rhs.embeddedRuntimeRuleSet
        }.toSet()
    }

    /*
     * A collection of RulePositions identifies a Parser state.
     * similar to LR(0) states
     * Lookahead on the transitions allows for equivalence to LR(1)
     */
    private val _statesByRulePosition = mutableMapOf<List<RulePositionRuntime>, ParserState>()
    private val _states = mutableListOf<ParserState>()

    val allBuiltStates: List<ParserState> get() = AutomatonBuildLock.withLock { this._states.toList() }
    val allBuiltTransitions: Set<Transition> get() = this.allBuiltStates.flatMap { it.outTransitions.allBuiltTransitions }.toSet()

    val goalRule by lazyUnderBuildLock { runtimeRuleSet.goalRuleFor[userGoalRule] }
    val startRulePosition by lazyUnderBuildLock { RulePositionRuntime(goalRule as RuntimeRule, RulePosition.OPTION_NONE, RulePosition.START_OF_RULE) }
    val finishRulePosition by lazyUnderBuildLock { RulePositionRuntime(goalRule as RuntimeRule, RulePosition.OPTION_NONE, RulePosition.END_OF_RULE) }
    val startState: ParserState by lazyUnderBuildLock { this.createState(listOf(startRulePosition)) }
    val finishState: ParserState by lazyUnderBuildLock { this.createState(listOf(finishRulePosition)) }

    internal val firstOf = FirstOf()

    /** RuntimeParserAgl.followInItem results; they depend only on the grammar (rule positions and FIRST), so are shared by every parse */
    internal val followInItemCache = net.akehurst.language.agl.util.concurrentMutableMapOf<Pair<RulePositionRuntime, net.akehurst.language.agl.runtime.structure.RuntimeRule>, LookaheadSetPart>()

    /*
    internal val firstTerminals by lazyMutableMapNotNull<RulePosition, List<RuntimeRule>> { rp ->
        when (rp.runtimeRule.kind) {
            RuntimeRuleKind.TERMINAL -> listOf(rp.runtimeRule)
            RuntimeRuleKind.EMBEDDED -> {
                TODO()
            }
            RuntimeRuleKind.GOAL -> when {
                rp.isAtStart -> when {
                    this.isSkip -> {
                        this.runtimeRuleSet.skipRules.flatMap {
                            this.runtimeRuleSet.firstTerminals[it.number].filter { this.usedTerminalRules.contains(it) }
                        }.toSet().toList()
                    }
                    else -> this.runtimeRuleSet.firstTerminals[this.userGoalRule.number].filter { this.usedTerminalRules.contains(it) }.toSet().toList()
                }
                rp.isAtEnd -> emptyList()
                else -> emptyList()//this.possibleEndOfText
            }
            RuntimeRuleKind.NON_TERMINAL -> {
                this.runtimeRuleSet.firstTerminals2[rp]
                /*
                rp.items.flatMap {
                    when {
                        it.number >= 0 -> this.runtimeRuleSet.firstTerminals[it.number].filter { this.usedTerminalRules.contains(it) }
                        else -> when (it.number) {
                            RuntimeRuleSet.GOAL_RULE_NUMBER -> TODO()
                            RuntimeRuleSet.SKIP_RULE_NUMBER -> this.runtimeRuleSet.skipRules.flatMap {
                                this.runtimeRuleSet.firstTerminals[it.number].filter { this.usedTerminalRules.contains(it) }
                            }.toSet()
                            // RuntimeRuleSet.SKIP_CHOICE_RULE_NUMBER -> it.rhs.items.flatMap {
                            //     this.runtimeRuleSet.firstTerminals[it.number]
                            // }.toSet()
                            else -> error("should not happen")
                        }
                    }
                }.toSet()
                 */
            }
        }
    }
*/
    //internal fun createLookaheadSet(content: Set<RuntimeRule>): LookaheadSet = this.runtimeRuleSet.createLookaheadSet(content) //TODO: Maybe cache here rather than in rrs
    //fun createWithParent(upLhs: LookaheadSet, parentLookahead: LookaheadSet): LookaheadSet = this.runtimeRuleSet.createWithParent(upLhs, parentLookahead)

    internal fun createState(rulePositions: List<RulePositionRuntime>): ParserState = AutomatonBuildLock.withLock {
        if (Debug.CHECK) check(this._statesByRulePosition.contains(rulePositions).not()) { "State already created for $rulePositions" }
        val existing = this._statesByRulePosition[rulePositions]
        if (null != existing) {
            existing
        } else {
            val state = ParserState(StateNumber(this.nextStateNumber++), rulePositions.toList(), this)
            this._statesByRulePosition[rulePositions] = state
            this._states.add(state.number.value, state)
            state
        }
    }

    internal fun createMergedState(rulePositions: List<RulePositionRuntime>): ParserState = AutomatonBuildLock.withLock {
        if (Debug.CHECK) check(this._statesByRulePosition.contains(rulePositions).not()) { "State already created for $rulePositions" }
        val existing = this._statesByRulePosition[rulePositions]
        if (null != existing) {
            existing
        } else {
            val si = this.buildCache.mergedStateInfoFor(rulePositions)
            val state = createState(si.rulePositions.toList())
            state
        }
    }

    internal fun fetchState(rulePositions: List<RulePositionRuntime>): ParserState? =
        this.allBuiltStates.firstOrNull { it.rulePosition.toSet() == rulePositions.toSet() }

    internal fun fetchOrCreateMergedState(rulePositions: List<RulePositionRuntime>): ParserState =
        fetchState(rulePositions) ?: this.createMergedState(rulePositions)

    internal fun fetchCompatibleState(rulePositions: List<RulePositionRuntime>): ParserState? {
        val existing = this.allBuiltStates.firstOrNull {
            it.rulePosition.containsAll(rulePositions)
        }
        return existing
    }

    internal fun fetchCompatibleOrCreateState(rulePositions: List<RulePositionRuntime>): ParserState =
        fetchCompatibleState(rulePositions) ?: this.createMergedState(rulePositions)

    internal fun createLookaheadSet(includeRT: Boolean, includeEOT: Boolean, matchAny: Boolean, content: Set<RuntimeRule>): LookaheadSet {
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

    internal fun createLookaheadSet(part: LookaheadSetPart): LookaheadSet = createLookaheadSet(part.includesRT, part.includesEOT, part.matchANY, part.content)

    fun precedenceRulesFor(sourceState: ParserState): RuntimePreferenceRule? =
        sourceState.runtimeRules.firstNotNullOfOrNull { src -> this.runtimeRuleSet.precedenceRulesFor(src) } //FIXME: if more than one rule has precedence rules ?

    fun build(): ParserStateSet = AutomatonBuildLock.withLock {
        if (this.preBuilt.not()) {
            this.buildCache.switchCacheOn()
            buildAndTraverse()
            preBuilt = true
            this.buildCache.clearAndOff()
        } else {
            // already built
            //TODO: would like to throw error here! error("Automaton already built")
        }
        this
    }

    private fun buildAndTraverse() {
        // this.buildCache.buildCaches()
        val stateInfos = this.buildCache.stateInfo()
        for (si in stateInfos) {
            if (si.rulePositions != this.startState.rulePosition) {
                if (Debug.CHECK) check(this._statesByRulePosition.any { it.key.toSet() == si.rulePositions }.not()) { "State already created for $si.rulePositions" }
                val state = this.fetchCompatibleOrCreateState(si.rulePositions.toList())
            }
        }
        for (si in stateInfos) {
            val state = this.fetchState(si.rulePositions.toList())!!
            for (ti in si.possibleTrans) {
                val from = state
                val action = ti.action
                val to = this.fetchCompatibleState(ti.to.toList()) ?: error("Internal error, state not created for ${ti.to}")
                val lhs = ti.lookahead.map { Lookahead(it.guard.lhs(this), it.up.lhs(this)) }.toSet()
                // Iterate atomic (prevPrev, prev) pairs — never the Cartesian product of two
                // independent sets, which would fabricate stack triples that cannot occur.
                for (pp in ti.prevPairs) {
                    val prev = this.fetchCompatibleState(pp.prev.toList()) ?: error("Internal error, state not created for ${pp.prev}")
                    when {
                        state.isNotAtEnd -> state.outTransitions.createTransitionForIncomplete(prev, from, action, to, lhs)
                        else -> {
                            val prevPrev = this.fetchCompatibleState(pp.prevPrev.toList()) ?: error("Internal error, state not created for ${pp.prevPrev}")
                            state.outTransitions.createTransitionForComplete(prev, prevPrev, from, action, to, lhs)
                        }
                    }
                }
            }
        }
    }

    /*
        fun expectedAfter(rulePosition: RulePosition, doneDn: MutableMap<RulePosition, Set<RuntimeRule>> = mutableMapOf(), doneUp: MutableMap<RulePosition, Set<RuntimeRule>> = mutableMapOf()): Set<RuntimeRule> {
            return when {
                doneDn.containsKey(rulePosition) -> doneDn[rulePosition]!!
                rulePosition.runtimeRule == this.startState.runtimeRule -> when {
                    rulePosition.isAtStart -> this.expectedAfter(RulePosition(rulePosition.item!!, 0, 0), doneDn, doneUp)
                    rulePosition.isAtEnd -> LookaheadSet.UP.content
                    else -> error("should never happen")
                }
                rulePosition.isAtEnd -> {
                    val pps = this.parentPosition[rulePosition.runtimeRule]
                    val ppsn = pps.flatMap { it.next() }.toSet()
                    ppsn.flatMap { parentRp ->
                        doneUp[rulePosition] = emptySet()
                        val lh = this.expectedAfter(parentRp, doneDn, doneUp)
                        doneUp[rulePosition] = lh
                        lh
                    }.toSet()
                }
                else -> {
                    doneDn[rulePosition] = emptySet()
                    val fst = rulePosition.item
                    val nextRp = rulePosition.next()
                    val next = nextRp.flatMap {
                        expectedAfter(it, doneDn, doneUp)
                    }.toSet()
                    val lh = when {
                        null == fst -> error("Internal Error: should never happen")
                        fst.isEmptyRule -> next
                        else -> when (fst.kind) {
                            RuntimeRuleKind.GOAL -> TODO()
                            RuntimeRuleKind.TERMINAL -> setOf(fst)
                            RuntimeRuleKind.NON_TERMINAL -> {
                                val fs = fst.rulePositionsAt[0]
                                fs.flatMap {
                                    firstOf(it, next)
                                }.toSet()
                            }
                            RuntimeRuleKind.EMBEDDED -> TODO()
                        }
                    }
                    doneDn[rulePosition] = lh
                    lh
                }
            }
        }
    */
    override fun hashCode(): Int = this.number
    override fun equals(other: Any?): Boolean = when (other) {
        is ParserStateSet -> this.number == other.number
        else -> false
    }


    fun usedAutomatonToString(withStates: Boolean = false): String {
        val b = StringBuilder()
        val states = this.allBuiltStates
        val transitions = states.flatMap { it.outTransitions.allBuiltTransitions }

        b.append("UsedRules: ${this.usedRules.size}  States: ${states.size}  Transitions: ${transitions.size} ")
        b.append("\n")

        if (withStates) {
            states.forEach {
                val str = "$it {${it.outTransitions.allPrevious.joinToString { it.toString() }}}"
                b.append(str).append("\n")
            }
        }

        transitions.sortedBy { it.source.rulePosition.toString() }.sortedBy { it.target.rulePosition.toString() }
            .forEach { tr ->
                val prev = tr.source.outTransitions.previousFor(tr)
                    .joinToString { it.toString() }
                val frStr = "${tr.source.number.value}:(${tr.source.rulePosition.joinToString { "$it" }})"
                val toStr = "${tr.target.number.value}:${tr.target.rulePosition}"
                val trStr = "$frStr --> $toStr"
                val lh = tr.lookaheadGuard.joinToString(separator = "|") { "[${it.guardLookaheadSet.fullContent.joinToString { it.tag }}](${it.upLookaheadSet.fullContent.joinToString { it.tag }})" }
                b.append(" ${tr.action} ")
                b.append(trStr)
                b.append(lh)
                b.append(" {${prev}} ")
                b.append("\n")
            }

        return b.toString()
    }

    override fun toString(): String = "ParserStateSet{$number (${this.userGoalRule.tag}) }"

    // Automaton

    override val ruleSet: RuleSet get() = this.runtimeRuleSet
    override val state: Set<AutomatonState> get() = _states.toSet()
    override val transition: Set<AutomatonTransition> get() = this.allBuiltTransitions

    override fun asString(withStates: Boolean) = usedAutomatonToString(withStates)

}