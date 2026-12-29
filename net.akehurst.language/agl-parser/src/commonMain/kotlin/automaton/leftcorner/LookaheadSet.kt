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

import net.akehurst.language.regex.agl.platformRegex
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsLiteral
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsPattern
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.automaton.api.LookaheadGuard

class Lookahead(
    val guardLookaheadSet: LookaheadSet,
    val upLookaheadSet: LookaheadSet
) : LookaheadGuard {
    companion object {
        val EMPTY = Lookahead(LookaheadSet.EMPTY, LookaheadSet.EMPTY)
        fun merge(automaton: LookaheadSetFactory, initial: Set<Lookahead>): Set<Lookahead> {
            return when (initial.size) {
                1 -> initial
                else -> {
                    val merged = initial
                        .groupBy { it.upLookaheadSet }
                        .map { me2 ->
                            val up = me2.key
                            val guard = me2.value.map { it.guardLookaheadSet }.reduce { acc, l -> acc.union(automaton, l) }
                            Lookahead(guard, up)
                        }.toSet()
                        .groupBy { it.guardLookaheadSet }
                        .map { me ->
                            val guard = me.key
                            val up = me.value.map { it.upLookaheadSet }.reduce { acc, l -> acc.union(automaton, l) }
                            Lookahead(guard, up)
                        }.toSet()
                    when (merged.size) {
                        1 -> merged
                        else -> {
                            val sortedMerged = merged.sortedByDescending { it.guardLookaheadSet.fullContent.size }
                            val result = mutableSetOf<Lookahead>()
                            val mergedIntoOther = mutableSetOf<Lookahead>()
                            for (i in sortedMerged.indices) {
                                var lh1 = sortedMerged[i]
                                if (mergedIntoOther.contains(lh1)) {
                                    //do nothing
                                } else {
                                    for (j in i + 1 until sortedMerged.size) {
                                        val lh2 = sortedMerged[j]
                                        if (lh1.guardLookaheadSet.containsAll(lh2.guardLookaheadSet)) {
                                            lh1 = Lookahead(lh1.guardLookaheadSet, lh1.upLookaheadSet.union(automaton, lh2.upLookaheadSet))
                                            mergedIntoOther.add(lh2)
                                        } else {
                                            //result.add(lh2)
                                        }
                                    }
                                    result.add(lh1)
                                }
                            }
                            result
                        }
                    }
                }
            }
        }
    }

    override val guard : Set<RuntimeRule> get() = guardLookaheadSet.fullContent
    override val up : Set<RuntimeRule> get() = upLookaheadSet.fullContent

    // -- Any --
    override fun hashCode(): Int = arrayOf(guardLookaheadSet, upLookaheadSet).contentHashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is Lookahead -> false
        this.upLookaheadSet != other.upLookaheadSet -> false
        this.guardLookaheadSet != other.guardLookaheadSet -> false
        else -> true
    }

    override fun toString(): String = "LH($guardLookaheadSet, $upLookaheadSet)"
}

class LookaheadSet(
    val number: Int,
    val includesRT: Boolean,
    val includesEOT: Boolean,
    val matchANY: Boolean,
    val content: Set<RuntimeRule>
) {
    companion object {
        val EMPTY = LookaheadSet(-1, false, false, false, emptySet())
        val ANY = LookaheadSet(-2, false, false, true, emptySet())
        val EOT = LookaheadSet(-3, false, true, false, emptySet())
        val RT = LookaheadSet(-4, true, false, false, emptySet())
        val RT_EOT = LookaheadSet(-5, true, true, false, emptySet())
        val UNCACHED_NUMBER = -6

        fun createFromRuntimeRules(automaton: LookaheadSetFactory, fullContent: Set<RuntimeRule>): LookaheadSet {
            return when {
                fullContent.isEmpty() -> LookaheadSet.EMPTY
                else -> {
                    val includeUP = fullContent.contains(RuntimeRuleSet.USE_RUNTIME_LOOKAHEAD)
                    val includeEOT = fullContent.contains(RuntimeRuleSet.END_OF_TEXT)
                    val matchAny = fullContent.contains(RuntimeRuleSet.ANY_LOOKAHEAD)
                    val content = fullContent.minus(RuntimeRuleSet.USE_RUNTIME_LOOKAHEAD).minus(RuntimeRuleSet.END_OF_TEXT).minus(RuntimeRuleSet.ANY_LOOKAHEAD)
                    automaton.createLookaheadSet(includeUP, includeEOT, matchAny, content)
                }
            }
        }
    }

    val fullContent: Set<RuntimeRule>
        get() {
            val c = mutableSetOf<RuntimeRule>()
            if (this.includesRT) c.add(RuntimeRuleSet.USE_RUNTIME_LOOKAHEAD)
            if (this.includesEOT) c.add(RuntimeRuleSet.END_OF_TEXT)
            if (this.matchANY) c.add(RuntimeRuleSet.ANY_LOOKAHEAD)
            c.addAll(this.content)
            return c
        }

    val regex: Regex by lazy {
       val str = this.content.joinToString(prefix = "(", separator = ")|(", postfix = ")") {
            if (it.isPattern) {
                (it.rhs as RuntimeRuleRhsPattern).patternUnescaped.escapedForRegex
            } else {
                (it.rhs as RuntimeRuleRhsLiteral).literalUnescaped.escapedForRegex
            }
        }
        platformRegex(str)
    }

    val part get() = LookaheadSetPart(this.includesRT, this.includesEOT, this.matchANY, this.content)

    /**
     * eotLookahead && runtimeLookahead must not include RT
     * replace RT in this with runtimeLookahead
     * replace EOT in this with eotLookahead
     */
    fun resolve(eotLookahead: LookaheadSet, runtimeLookahead: LookaheadSet): LookaheadSetPart {
        return when {
            eotLookahead.includesRT -> error("EOT lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            runtimeLookahead.includesRT -> error("EOT lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            this.matchANY || (this.includesEOT && eotLookahead.matchANY) || (this.includesRT && runtimeLookahead.matchANY) -> LookaheadSetPart(false, false, true, emptySet())
            else -> when {
                this.includesEOT && this.includesRT -> {
                    val resolvedContent = this.content.union(runtimeLookahead.content).union(eotLookahead.content)
                    val eot = eotLookahead.includesEOT || runtimeLookahead.includesEOT
                    LookaheadSetPart(false, eot, false, resolvedContent)
                }

                this.includesEOT -> {
                    val resolvedContent = this.content.union(eotLookahead.content)
                    val eot = eotLookahead.includesEOT
                    LookaheadSetPart(false, eot, false, resolvedContent)
                }

                this.includesRT -> {
                    val resolvedContent = this.content.union(runtimeLookahead.content)
                    val eot = runtimeLookahead.includesEOT
                    LookaheadSetPart(false, eot, false, resolvedContent)
                }

                else -> {
                    LookaheadSetPart(false, false, false, this.content)
                }
            }
        }
    }

    fun resolve(eotLookahead: LookaheadSet, runtimeLookahead: LookaheadSetPart): LookaheadSetPart {
        return when {
            eotLookahead.includesRT -> error("EOT lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            runtimeLookahead.includesRT -> error("EOT lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            this.matchANY || (this.includesEOT && eotLookahead.matchANY) || (this.includesRT && runtimeLookahead.matchANY) -> LookaheadSetPart(false, false, true, emptySet())
            else -> when {
                this.includesEOT && this.includesRT -> {
                    val resolvedContent = this.content.union(runtimeLookahead.content).union(eotLookahead.content)
                    val eot = eotLookahead.includesEOT || runtimeLookahead.includesEOT
                    LookaheadSetPart(false, eot, false, resolvedContent)
                }

                this.includesEOT -> {
                    val resolvedContent = this.content.union(eotLookahead.content)
                    val eot = eotLookahead.includesEOT
                    LookaheadSetPart(false, eot, false, resolvedContent)
                }

                this.includesRT -> {
                    val resolvedContent = this.content.union(runtimeLookahead.content)
                    val eot = runtimeLookahead.includesEOT
                    LookaheadSetPart(false, eot, false, resolvedContent)
                }

                else -> {
                    LookaheadSetPart(false, false, false, this.content)
                }
            }
        }
    }

    fun intersect(automaton: LookaheadSetFactory, lookahead: LookaheadSet): LookaheadSet {
        val rt = this.includesRT && lookahead.includesRT
        val eot = this.includesEOT && lookahead.includesEOT
        val ma = this.matchANY && lookahead.matchANY
        return automaton.createLookaheadSet(rt, eot, ma, this.content.intersect(lookahead.content))
    }

    fun union(automaton: LookaheadSetFactory, lookahead: LookaheadSet): LookaheadSet {
        val rt = this.includesRT || lookahead.includesRT
        val eot = this.includesEOT || lookahead.includesEOT
        val ma = this.matchANY || lookahead.matchANY
        return automaton.createLookaheadSet(rt, eot, ma, this.content.union(lookahead.content))
    }

    fun unionContent(automaton: LookaheadSetFactory, additionalContent: Set<RuntimeRule>): LookaheadSet {
        val rt = this.includesRT
        val eot = this.includesEOT
        val ma = this.matchANY
        return automaton.createLookaheadSet(rt, eot, ma, this.content.union(additionalContent))
    }

    fun containsAll(other: LookaheadSet): Boolean = when {
        this.matchANY -> true
        this.includesEOT.not() && other.includesEOT -> false
        this.includesRT.not() && other.includesRT -> false
        else -> this.fullContent.containsAll(other.fullContent)
    }

    override fun hashCode(): Int = number
    override fun equals(other: Any?): Boolean = when {
        other is LookaheadSet -> this.number == other.number
        else -> false
    }

    override fun toString(): String = when {
        this == EMPTY -> "LookaheadSet{$number,[EMPTY]}"
        this == ANY -> "LookaheadSet{$number,[ANY]}"
        this == RT -> "LookaheadSet{$number,[RT]}"
        this == EOT -> "LookaheadSet{$number,[EOT]}"
        else -> "LookaheadSet{$number,${this.fullContent.joinToString(prefix = "[", postfix = "]", separator = ",") { it.tag }}}"
    }

}
/**
 * Key over LookaheadSet objects compared by identity.
 * LookaheadSets are interned per automaton (ParserStateSet.createLookaheadSet), so identity equals content equality
 * within one automaton; sets of different automata (outer, skip, embedded) can share a number, so 'number' is only the hash.
 */
internal class LookaheadSetsKey(val sets: Array<LookaheadSet>) {
    companion object {
        /** separates groups of sets in one key; never part of an automaton, so it cannot be confused with a real set */
        val SEPARATOR = LookaheadSet(-100, false, false, false, emptySet())
    }
    private val hash = sets.fold(1) { acc, it -> acc * 31 + it.number }
    override fun hashCode(): Int = hash
    override fun equals(other: Any?): Boolean = when {
        other !is LookaheadSetsKey -> false
        other.sets.size != this.sets.size -> false
        else -> this.sets.indices.all { this.sets[it] === other.sets[it] }
    }
}

/**
 * Per-parse memo of a pure function of an automaton object [K] (a guard set or a transition) and two further arguments
 * (lookahead sets, or small sets of them), without building a key object per lookup (open addressing over parallel arrays).
 * [K] is compared by identity; the further arguments by identity of the (interned) lookahead sets, as [LookaheadSetsKey] does,
 * so sets of different automata with the same number are never confused.
 */
internal class ResolvedLookaheadMemo<K : Any, V : Any> {
    private var _keys = arrayOfNulls<Any>(64)
    private var _as = arrayOfNulls<Any>(64)
    private var _bs = arrayOfNulls<Any>(64)
    private var _values = arrayOfNulls<Any>(64)
    private var _hashes = IntArray(64)
    private var _size = 0

    private fun hashOf(x: Any): Int = when (x) {
        is LookaheadSet -> x.number
        is Set<*> -> {
            var h = 0
            for (e in x) h += (e as LookaheadSet).number * -0x61c88647
            h
        }
        else -> x.hashCode()
    }

    private fun same(x: Any, y: Any): Boolean = when {
        x === y -> true
        x is LookaheadSet || y is LookaheadSet -> false
        x is Set<*> && y is Set<*> -> x.size == y.size && x.all { xe -> y.any { it === xe } }
        else -> false
    }

    private fun mix(h: Int): Int {
        val m = h * -0x61c88647
        return m xor (m ushr 16)
    }

    fun getOrPut(key: K, a: Any, b: Any, compute: () -> V): V {
        val h = mix(mix(mix(key.hashCode()) + hashOf(a)) + hashOf(b))
        var i = h and (_keys.size - 1)
        while (true) {
            val k = _keys[i] ?: break
            if (k === key && _hashes[i] == h && same(_as[i]!!, a) && same(_bs[i]!!, b)) {
                @Suppress("UNCHECKED_CAST")
                return _values[i] as V
            }
            i = (i + 1) and (_keys.size - 1)
        }
        val v = compute()
        if (2 * (_size + 1) > _keys.size) {
            grow()
            i = h and (_keys.size - 1)
            while (null != _keys[i]) i = (i + 1) and (_keys.size - 1)
        }
        _keys[i] = key; _as[i] = a; _bs[i] = b; _values[i] = v; _hashes[i] = h
        _size++
        return v
    }

    private fun grow() {
        val ok = _keys; val oa = _as; val ob = _bs; val ov = _values; val oh = _hashes
        val n = ok.size * 2
        _keys = arrayOfNulls(n); _as = arrayOfNulls(n); _bs = arrayOfNulls(n); _values = arrayOfNulls(n); _hashes = IntArray(n)
        for (j in ok.indices) {
            if (null != ok[j]) {
                var i = oh[j] and (n - 1)
                while (null != _keys[i]) i = (i + 1) and (n - 1)
                _keys[i] = ok[j]; _as[i] = oa[j]; _bs[i] = ob[j]; _values[i] = ov[j]; _hashes[i] = oh[j]
            }
        }
    }
}
