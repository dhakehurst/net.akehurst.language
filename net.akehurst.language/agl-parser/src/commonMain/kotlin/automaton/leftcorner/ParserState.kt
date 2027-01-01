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
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.automaton.api.AutomatonState
import net.akehurst.language.automaton.api.StateNumber
import net.akehurst.language.parser.api.*

class ParserState(
    override val number: StateNumber,
    override val rulePosition: List<RulePositionRuntime>, //must be a list (not a set) so that we can index against Growing children
    /** the shared automaton of the rule set; a state is shared by every goal rule of the rule set (Lemma 'Locality of the automaton') */
    val core: AutomatonCore
) : AutomatonState {

    companion object {
        fun LookaheadSetPart.lhs(factory: LookaheadSetFactory): LookaheadSet {
            return factory.createLookaheadSet(this.includesRT, this.includesEOT, this.matchANY, this.content)
        }
    }

    val outTransitions: TransitionCache = when (this.core.automatonKind) {
        AutomatonKind.LOOKAHEAD_NONE -> TODO() //TransitionCacheLC0()
        AutomatonKind.LOOKAHEAD_SIMPLE -> TODO()
        AutomatonKind.LOOKAHEAD_1 -> TransitionCacheLC1()
    }

    //TODO: fast at runtime if not lazy
    //val rulePositionIdentity = rulePositions.map { it.identity }.toSet()
    val runtimeRules: List<RuntimeRule> by lazy { this.rulePosition.map { it.rule as RuntimeRule }.toList() }
    val runtimeRulesAsSet: Set<RuntimeRule> by lazy { this.rulePosition.map { it.rule as RuntimeRule }.toSet() }
    val optionList: List<OptionNum> by lazy { this.rulePosition.map { it.option }.toList() }
    val priorityList: List<Int> get() = optionList.map { it.value }
    val isChoice: Boolean by lazy { this.firstRule.isChoice }
    val isOptional: Boolean by lazy { this.firstRule.isOptional }
    val isList: Boolean by lazy { this.firstRule.isList }

    val firstRule get() = runtimeRules.first()

    val isLeaf: Boolean get() = this.firstRule.isTerminal

    val isAtEnd: Boolean = this.rulePosition.any { it.isAtEnd } //all in state should be either atEnd or notAtEnd
    val isNotAtEnd: Boolean get() = this.rulePosition.any { it.isAtEnd.not() } //all in state should be either atEnd or notAtEnd

    val isGoal = this.firstRule.isGoal

    /**
     * A recording state of the preference filter (formal definition Def fpref, Def admissible): a state with a rule position (A,o,p)
     * whose item B has a preference rule and whose graft of B completes A. The static lookahead of that graft, and so whether the
     * filter keeps a HEIGHT of a complete B in this context, depends on the state of the node below the node in this state,
     * so a node in a recording state records that state (see GrowingNodeIndex.stateBelowPrevious).
     */
    /**
     * A node in this state records the state of its previous nodes (as a recording state does), and its complete node is tagged
     * with it (formal definition Def contextual forest, Prop partialtags, see AutomatonCore.contextTaggedOptions). Leaves are not tagged.
     */
    val isContextTagged: Boolean by lazy {
        this.firstRule.isNonTerminal && this.core.contextTaggedOptions.isNotEmpty() && this.rulePosition.any { rp ->
            this.core.contextTaggedOptions.containsKey(rp.rule) && (this.core.contextTaggedOptions[rp.rule]?.contains(rp.option) ?: true)
        }
    }

    val isPreferenceRecording: Boolean by lazy {
        this.isNotAtEnd && (this.rulePosition.any { rp -> this.core.isPreferenceRecordingPosition(rp) } || this.hasRecordingPrefixMember)
    }

    /**
     * A merged state is a recording state iff one of its members is (formal definition, merged automaton). The filter also reads
     * prefix-merged members that are not rule positions of this state (RuntimeParserAgl.staticMembers: a rule position with the
     * same consumed symbols X0..X(p-1)), so this state records when any rule position that could be such a member is a recording one.
     * The members depend on the context below; this takes every context, which can only add recording states (more nodes, same result).
     */
    private val hasRecordingPrefixMember: Boolean
        get() = this.core.recordingPositionsByPrefix.isNotEmpty() && this.rulePosition.any { rp ->
            val rule = rp.rule
            when {
                rule.isListSimple || rule.isListSeparated || rule.isTerminal || rp.isAtStart || rp.isAtEnd -> false
                else -> this.core.recordingPositionsByPrefix.containsKey(AutomatonCore.bodyOf(rp).subList(0, rp.position))
            }
        }

    internal fun createLookaheadSet(includesUP: Boolean, includeEOT: Boolean, matchAny: Boolean, content: Set<RuntimeRule>): LookaheadSet =
        this.core.createLookaheadSet(includesUP, includeEOT, matchAny, content)

    // transitions are calculated (and cached) on demand, under AutomatonBuildLock so that parallel parses can share the automaton.
    // Finding cached transitions does not take the lock, they are found only once all transitions of the context are added.
    fun transitionsGoal(previous: ParserState): List<Transition> =
        this.outTransitions.findTransitionForIncompleteByPrevious(previous) ?: AutomatonBuildLock.withLock {
            this.outTransitions.findTransitionForIncompleteByPrevious(previous) ?: run {
                // the transitions may already be there (added when the automaton was built), otherwise calculate them
                if (this.outTransitions.hasTransitionForIncomplete(previous).not()) {
                    if (Debug.CHECK) check(this.core.preBuilt.not()) { "Transitions not built for $this -previous-> $previous" }
                    val filteredTransitions = this.core.runtimeTransitionCalculator.calTransitionsForGoal(this, previous).toList()
                    filteredTransitions.forEach { this.outTransitions.addTransitionForIncomplete(previous, it) }
                }
                this.outTransitions.calculatedIncomplete(previous)
            }
        }

    fun transitionsInComplete(previous: ParserState): List<Transition> =
        this.outTransitions.findTransitionForIncompleteByPrevious(previous) ?: AutomatonBuildLock.withLock {
            this.outTransitions.findTransitionForIncompleteByPrevious(previous) ?: run {
                // the transitions may already be there (added when the automaton was built), otherwise calculate them
                if (this.outTransitions.hasTransitionForIncomplete(previous).not()) {
                    if (Debug.CHECK) check(this.core.preBuilt.not()) { "Transitions not built for $this -previous-> $previous" }
                    val filteredTransitions = this.core.runtimeTransitionCalculator.calcTransitionsForInComplete(this, previous).toList()
                    filteredTransitions.forEach { this.outTransitions.addTransitionForIncomplete(previous, it) }
                }
                this.outTransitions.calculatedIncomplete(previous)
            }
        }

    fun transitionsComplete(previous: ParserState, prevPrev: ParserState): List<Transition> =
        this.outTransitions.findTransitionForCompleteByPrevious(previous, prevPrev) ?: AutomatonBuildLock.withLock {
            this.outTransitions.findTransitionForCompleteByPrevious(previous, prevPrev) ?: run {
                // the transitions may already be there (added when the automaton was built), otherwise calculate them
                if (this.outTransitions.hasTransitionForComplete(previous, prevPrev).not()) {
                    if (Debug.CHECK) check(this.core.preBuilt.not()) { "Transitions not built for $this -previous-> $previous" }
                    val filteredTransitions = this.core.runtimeTransitionCalculator.calcTransitionsForComplete(this, previous, prevPrev).toList()
                    filteredTransitions.forEach { this.outTransitions.addTransitionForComplete(previous, prevPrev, it) }
                }
                this.outTransitions.calculatedComplete(previous, prevPrev)
            }
        }

    override fun hashCode(): Int = this.number.value + this.core.number * 31

    override fun equals(other: Any?): Boolean = when {
        other !is ParserState -> false
        this.number.value != other.number.value -> false
        this.core.number != other.core.number -> false
        else -> true
    }

    override fun toString(): String = "State(${this.number.value}/${this.core.number}-${rulePosition})"

}
