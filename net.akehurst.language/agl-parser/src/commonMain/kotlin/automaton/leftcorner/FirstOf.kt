/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.automaton.leftcorner

import net.akehurst.language.agl.runtime.structure.*
import net.akehurst.language.automaton.api.AutomatonKind

//internal data class FirstOfResult(val needsFirstOfParentNext: Boolean, val result: LookaheadSetPart) {
//    fun union(other: FirstOfResult) = FirstOfResult(this.needsFirstOfParentNext || other.needsFirstOfParentNext, this.result.union(other.result))
//    fun endResult(firstOfParentNext: LookaheadSetPart) = when {
//        needsFirstOfParentNext -> result.union(firstOfParentNext)
//        else -> result
//    }
//}

internal class FirstOf(
) {

    // index by RuntimeRule.number
    private val _firstOfNotEmpty = hashMapOf<Int, FirstOfResult>()

    // true if the current expectedAt call read the FIRST values of an embedded grammar; those are kept by the embedded
    // automaton's own FirstOf between calls, so such a result is not only a function of the arguments and is not memoised
    private var _readEmbedded = false

    /**
     * The key of a memoised [expectedAt] result: the rule position and ifReachedEnd, including the order of its terminals
     * (the order of the terminals in the result depends on it).
     */
    data class ExpectedAtKey(val rulePosition: RulePositionRuntime, val includesRT: Boolean, val includesEOT: Boolean, val matchANY: Boolean, val content: List<RuntimeRule>)

    /**
     * The same as [expectedAt], with the result kept in [memo].
     * expectedAt computes its result from scratch (it clears its working values first) and only reads the grammar,
     * so the result is a function of its arguments, and a memoised result is the same as computing it again
     * (the same terminals, in the same order). Results that read an embedded grammar's FIRST values are not memoised (see [_readEmbedded]).
     */
    fun expectedAt(rulePosition: RulePositionRuntime, ifReachedEnd: LookaheadSetPart, memo: MutableMap<ExpectedAtKey, LookaheadSetPart>): LookaheadSetPart {
        val key = ExpectedAtKey(rulePosition, ifReachedEnd.includesRT, ifReachedEnd.includesEOT, ifReachedEnd.matchANY, ifReachedEnd.content.toList())
        val existing = memo[key]
        return if (null != existing) {
            existing
        } else {
            val res = expectedAt(rulePosition, ifReachedEnd)
            if (this._readEmbedded.not()) memo[key] = res
            res
        }
    }

    /*
     * return the LookaheadSet for the given RulePosition.
     * i.e. the set of all possible Terminals that would be expected in a sentence after the given RulePosition.
     *
     * firstOf needs to iterate along a rule (calling .next()) and down (recursively stopping appropriately)
     * next() needs to be called to skip over empty rules (empty or empty lists)
    */
    fun expectedAt(rulePosition: RulePositionRuntime, ifReachedEnd: LookaheadSetPart): LookaheadSetPart {
        this._firstOfNotEmpty.clear()
        this._readEmbedded = false
        // A rule met again while its first-set is being computed (recursion) gives the value of the previous pass
        // (initially: not nullable, no terminals). Repeat until the values no longer change (least fixpoint),
        // else terminals behind a nullable recursion are lost, e.g. S = 'a' N3 ; N3 = N1 N3 | <EMPTY> ; N1 = N3 'b'
        var res: LookaheadSetPart
        do {
            val before = HashMap(this._firstOfNotEmpty)
            res = expectedAtPass(rulePosition, ifReachedEnd)
        } while (before != this._firstOfNotEmpty)
        return res
    }

    private fun expectedAtPass(rulePosition: RulePositionRuntime, ifReachedEnd: LookaheadSetPart): LookaheadSetPart {
        return when {
            rulePosition.isAtEnd -> ifReachedEnd
            else -> {
                // this will iterate .next() until end of rule so no need to do it here
                val res = firstOfRpNotEmpty(rulePosition, mutableMapOf(), hashMapOf<Int, Boolean>())
                // res already holds FIRST of every position reached over empty items, and needsFirstOfParentNext
                // says that the end of the rule is one of them. Following next() again here would not end for a
                // separated list whose item and separator can both be empty (P3).
                when {
                    res.needsFirstOfParentNext -> res.result.union(ifReachedEnd)
                    else -> res.result
                }
                //res.endResult(ifReachedEnd)
            }
        }
    }

    private fun firstOfRpNotEmpty(rulePosition: RulePositionRuntime, doneRp: MutableMap<RulePositionRuntime, FirstOfResult>, done: MutableMap<Int, Boolean>): FirstOfResult {
        var existing = doneRp[rulePosition]
        if (null == existing) {
            /*DEBUG*/ if (rulePosition.isAtEnd) error("Internal Error")
            var needsNext = false
            var result = LookaheadSetPart.EMPTY
            // FIRST is a least fixed point: each position reached over empty items is visited once.
            // A separated list whose item and separator can both be empty steps item -> separator -> item ...,
            // so without the seen set this loop would never end (formal definition, FIRST; P3).
            val seen = mutableSetOf(rulePosition)
            var rps = setOf(rulePosition)
            while (rps.isNotEmpty()) { // loop here to handle empties
                val nrps = mutableSetOf<RulePositionRuntime>()
                for (rp in rps) {
                    if (rp.isAtEnd) {
                        needsNext = true
                    } else {
                        for (item in rp.items) {
                            val rhs = item.rhs
                            when {
                                else -> when (rhs) {
                                    is RuntimeRuleRhsEmpty -> nrps.addAll(rp.next())
                                    is RuntimeRuleRhsEmptyList -> nrps.addAll(rp.next())
                                    is RuntimeRuleRhsGoal -> TODO()
                                    is RuntimeRuleRhsEmbedded -> {
                                        this._readEmbedded = true
                                        val embSS = rhs.embeddedRuntimeRuleSet.fetchStateSetFor(rhs.embeddedStartRule.tag, AutomatonKind.LOOKAHEAD_1)
                                        val f = embSS.firstOf.firstOfGoalToFixedPoint(embSS.canonicalUserGoalRule)
                                        val embSkipTerms = rhs.embeddedRuntimeRuleSet.skipTerminals
                                        result = result.union(f.result).union(LookaheadSetPart.createFromRuntimeRules(embSkipTerms))
                                        // an embedded rule is a nonterminal: FIRST(X b) = FIRST(X) + (FIRST(b) if X is nullable),
                                        // so a nullable embedded rule goes on to the next item, as for RuntimeRuleRhsNonTerminal below
                                        if (f.needsFirstOfParentNext) {
                                            val rpnxt = rp.next()
                                            val notSelf = rpnxt - rp
                                            nrps.addAll(notSelf)
                                        }
                                    }

                                    is RuntimeRuleRhsTerminal -> result = result.union(LookaheadSetPart(false, false, false, setOf(item)))

                                    is RuntimeRuleRhsNonTerminal -> {
                                        val f = firstOfNotEmpty(item, doneRp, done)
                                        result = result.union(f.result)
                                        if (f.needsFirstOfParentNext) {
                                            val rpnxt = rp.next()
                                            val notSelf = rpnxt - rp
                                            nrps.addAll(notSelf)
                                        }
                                    }

                                }
                            }
                        }
                    }
                }
                nrps.removeAll(seen)
                seen.addAll(nrps)
                rps = nrps
            }
            existing = FirstOfResult(needsNext, result)
            doneRp[rulePosition] = existing
        }
        return existing
    }

    // FIRST of an embedded grammar's goal rule, to a fixed point, keyed by RuntimeRule.number
    private val _goalToFixedPoint = hashMapOf<Int, FirstOfResult>()

    /**
     * FIRST of the goal rule of this (embedded) grammar, repeated to a fixed point as in [expectedAt] (P5).
     * It is computed with fresh working values, so it does not depend on earlier calls, and is kept: the grammar does not change.
     * It terminates when no embedded grammar can be reached again at the same position (a same-position embedding cycle).
     */
    internal fun firstOfGoalToFixedPoint(goal: RuntimeRule): FirstOfResult = _goalToFixedPoint.getOrPut(goal.number) {
        val fo = FirstOf()
        var res: FirstOfResult
        do {
            val before = HashMap(fo._firstOfNotEmpty)
            res = fo.firstOfNotEmpty(goal, mutableMapOf(), hashMapOf())
        } while (before != fo._firstOfNotEmpty)
        res
    }

    private fun firstOfNotEmpty(rule: RuntimeRule, doneRp: MutableMap<RulePositionRuntime, FirstOfResult>, done: MutableMap<Int, Boolean>): FirstOfResult {
        return when {
            0 > rule.number -> when (rule.number) {
                // handle special kinds of RuntimeRule
                RuntimeRuleSet.GOAL_RULE_NUMBER -> TODO()
                RuntimeRuleSet.EOT_RULE_NUMBER -> TODO()
                RuntimeRuleSet.SKIP_RULE_NUMBER -> firstOfNotEmptySafe(rule, doneRp, done)//TODO()
                RuntimeRuleSet.SKIP_CHOICE_RULE_NUMBER -> firstOfNotEmptySafe(rule, doneRp, done)
                RuntimeRuleSet.RUNTIME_LOOKAHEAD_RULE_NUMBER -> TODO()
                else -> error("unsupported rule number $rule")
            }

            done.containsKey(rule.number) -> _firstOfNotEmpty[rule.number] ?: FirstOfResult(false, LookaheadSetPart.EMPTY)
            else -> {
                var result: FirstOfResult? = null//_firstOfNotEmpty[rule.number]
                if (null == result) {
                    done[rule.number] = true
                    result = firstOfNotEmptySafe(rule, doneRp, done)
                    // union with the previous pass, so the values only grow and the iteration in expectedAt ends
                    val prev = _firstOfNotEmpty[rule.number]
                    if (null != prev) result = prev.union(result)
                    _firstOfNotEmpty[rule.number] = result
                }
                result
            }
        }
    }

    private fun firstOfNotEmptySafe(rule: RuntimeRule, doneRp: MutableMap<RulePositionRuntime, FirstOfResult>, done: MutableMap<Int, Boolean>): FirstOfResult {
        var needsNext = false
        var result = LookaheadSetPart.EMPTY
        val rps = rule.rulePositionsAtStart
        for (rp in rps) {
            for (item in rp.items) {
                val rhs = item.rhs
                when {
                    item.isEmptyTerminal -> needsNext = true //should not happen
                    item.isEmptyListTerminal -> needsNext = true //should not happen
                    else -> when (rhs) {
                        is RuntimeRuleRhsGoal -> error("should never happen")
                        is RuntimeRuleRhsEmbedded -> {
                            // as for RuntimeRuleRhsNonTerminal: the rest of the rule is followed if the embedded rule is nullable
                            val f = firstOfRpNotEmpty(rp, doneRp, done)
                            result = result.union(f.result)
                            needsNext = needsNext || f.needsFirstOfParentNext
                        }

                        is RuntimeRuleRhsTerminal -> result = result.union(LookaheadSetPart(false, false, false, setOf(item)))
                        is RuntimeRuleRhsNonTerminal -> {
                            val f = firstOfRpNotEmpty(rp, doneRp, done)
                            result = result.union(f.result)
                            needsNext = needsNext || f.needsFirstOfParentNext
                        }
                    }
                }
            }
        }
        return FirstOfResult(needsNext, result)
    }

}