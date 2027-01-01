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

package net.akehurst.language.parser.leftcorner


import net.akehurst.language.parsermessages.ParserIssues
import net.akehurst.kotlinx.collections.lazyMutableMapNotNull
import net.akehurst.language.agl.runtime.graph.GrowingNodeIndex
import net.akehurst.language.agl.runtime.graph.PrevClass
import net.akehurst.language.agl.runtime.graph.RuntimeState
import net.akehurst.language.agl.runtime.graph.ParseGraph
import net.akehurst.language.agl.runtime.structure.*
import net.akehurst.language.agl.runtime.structure.RuntimePreferenceRule.RuntimePreferenceOption
import net.akehurst.language.agl.util.AutomatonBuildLock
import net.akehurst.language.agl.util.Debug
import kotlin.concurrent.Volatile
import net.akehurst.language.agl.util.debug
import net.akehurst.language.automaton.api.ParseAction
import net.akehurst.language.automaton.leftcorner.*
import net.akehurst.language.automaton.leftcorner.ParserState.Companion.lhs
import net.akehurst.kotlinx.collections.clone
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.parser.api.Assoc
import net.akehurst.language.parser.api.ParseInterrupt
import net.akehurst.language.parser.api.OptionNum
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.parser.api.RuntimeParser
import net.akehurst.language.parsermessages.IssueMessage
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.scanner.common.ScannerClassic
import net.akehurst.language.scanner.common.ScannerOnDemand
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.api.TreeData
import net.akehurst.language.sppt.treedata.CompleteTreeDataNode
import net.akehurst.language.sppt.treedata.treeData
import net.akehurst.language.sppt.api.isEmptyMatch
import kotlin.math.max

internal data class RuntimeContext(
    val head: GrowingNodeIndex,
    val prev: GrowingNodeIndex?, // null if head is goal
    // the class of prev's (shared) previous set that is grown over (formal proof Def sharedprev): its members all have the
    // state prevPrevState, the only thing about them that transitions and filters read; null if head is goal or prev is the start node
    val prevClass: PrevClass<GrowingNodeIndex>?
) {
    @Suppress("UNCHECKED_CAST")
    val prevPrevState: net.akehurst.language.automaton.leftcorner.ParserState? get() = prevClass?.state as net.akehurst.language.automaton.leftcorner.ParserState?
}

/**
 * Thrown when the parser exceeds the number of non-progressing steps.
 * Caught by LeftCornerParser.parse and reported as an error issue.
 */
internal class ParserWontStopException(
    val position: Int
) : RuntimeException(IssueMessage.PARSER_WONT_STOP)

/**
 * Thrown when the parser is asked to stop, via [RuntimeParserAgl.interrupt].
 * Caught by LeftCornerParser (parse, expectedAt) so callers get a normal result, it is never thrown to them.
 */
internal class ParserInterruptedException(
    val position: Int,
    val reason: String
) : RuntimeException(IssueMessage.parserTerminated(reason))

internal class RuntimeParserAgl(
    val sentence: Sentence, //FIXME: should really be a method argument
    val isSkipParser: Boolean,
    val stateSet: ParserStateSet,
    val skipStateSet: ParserStateSet?, // null if this is a skipParser
    val cacheSkip: Boolean,
    val userGoalRule: RuntimeRule,
    private val scanner: Scanner,
    private val _issues: IssueHolder
) : RuntimeParser {
    companion object {
        data class GrowArgs(
            val buildTree: Boolean, //TODO: want to not build tree is some situations, however tree is used for resolving ambiguities!
            val noLookahead: Boolean,
            val heightGraftOnly: Boolean,
            val nonEmptyWidthOnly: Boolean,
            val reportErrors: Boolean,
            val reportGrammarAmbiguities: Boolean,
            val allowEOTAfterSkip: Boolean,
            val snapshoGss: Boolean,
            /**
             * error recovery (issue #20): run the core rules without preference filters (formal proof Def relaxed, Remark recdisamb).
             * Merge decisions and the self-nesting drops ([heightOnlyNests], [nestsListAtStart]) are kept.
             */
            val noPreference: Boolean = false
        )

        //val normalArgs = GrowArgs(true, false, false, false, true)
        //val forPossErrors = GrowArgs(false, true, false, true, true, true)
        //val heightGraftOnly = GrowArgs(false, true, true, false, false, true)
        val forExpectedAt = GrowArgs(false, false, false, false, true, false, true, true)

    }

    // when the rule set shares a canonical rule set (RuntimeRuleSetFamily), its non-skip leaves carry canonical rules and its skip leaves its own:
    // both are terminals of the same grammar for the keyword conditions
    val graph = ParseGraph(
        sentence, scanner, this.stateSet.number, this.stateSet.runtimeRuleSet.family?.let { Pair(this.stateSet.runtimeRuleSet.number, it.canonical.number) },
        this.stateSet.core.checksRepetitionFree,
        if (PreferenceMarks.enabled && this.stateSet.core.preference.active) { r, o -> this.stateSet.core.preference.choiceOptionRank(r, o) } else null
    ).also { it.checkInterrupt = { this.checkForTerminationRequest() } }

    // the preference rules on finished subtrees (formal definition, Def marks, Prop markcheck)
    private val prefMarks = PreferenceMarks(this.stateSet)

    /** the earlier next-token filter decides the preference rules (only when switched back to it, see [PreferenceMarks.enabled]) */
    private val usesPreferenceFilter: Boolean get() = PreferenceMarks.enabled.not()

    /** the preference rules of a rule named in some line: the drops (N1)-(N3) never target such a rule (formal definition, sec:pref) */
    private fun namedInPreference(rule: RuntimeRule): Boolean = this.stateSet.core.preference.isNamed(rule)

    // memo of matchedLookahead's resolved sets, a pure function of the lookahead sets (one parse)
    private val _matchedLookaheadByTransition = ResolvedLookaheadMemo<Transition, Pair<ParseGraph.ResolvedLookahead, LookaheadSetPart>>()

    // memo of this.stateSet.createLookaheadSet(lh.resolve(eot, rt)), a pure function of the three lookahead sets (one parse)
    private val _resolvedLookaheadSet = ResolvedLookaheadMemo<LookaheadSet, LookaheadSet>()
    private fun createResolvedLookaheadSet(lh: LookaheadSet, eot: LookaheadSet, rt: LookaheadSet): LookaheadSet =
        _resolvedLookaheadSet.getOrPut(lh, eot, rt) { this.stateSet.createLookaheadSet(lh.resolve(eot, rt)) }

    val canGrow: Boolean get() = this.graph.canGrow

    val failedReasons = mutableMapOf<Int, MutableList<FailedParseReason>>()

    /**
     * Error recovery (issue #20), viability run (formal proof Def relaxed, Lemma viable, Cor failpos).
     * [maxViable] is the largest position j at which the relaxed parser P^j has a node:
     * the end (after skip) of a processed head, or of a WIDTH leaf whose only failure was its guard check at that end.
     * When [viabilityAt] >= 0 the parse stops after position [viabilityAt] (set [ParseGraph.relaxedAt] to the same position);
     * the incomplete heads ending there do not consume a token, their WIDTH terminals are collected in [viableTerminals]
     * and their rules in [viableRules].
     */
    var trackViability = false
    var maxViable = -1; private set
    var viabilityAt = -1
    val viableTerminals = mutableSetOf<RuntimeRule>()
    val viableRules = mutableSetOf<RuntimeRule>()

    /** collect [viableHeads] and [viablePrevious] (only needed for the end-of-text completion) */
    internal var collectViableHeads = false

    /** the incomplete heads ending at [viabilityAt] that read a non-empty terminal there (for the end-of-text completion) */
    internal val viableHeads = mutableSetOf<GrowingNodeIndex>()

    /** the previous nodes of [viableHeads] and of their ancestors, copied when collected (the GSS drops a head and its links later) */
    internal val viablePrevious = mutableMapOf<GrowingNodeIndex, Set<GrowingNodeIndex>>()

    /** at the end of the viability run: add the links made after a node was copied (to a node still in the GSS) */
    internal fun refreshViablePrevious() {
        var changed = true
        while (changed) {
            changed = false
            for (n in viablePrevious.keys.toList()) {
                val now = viablePrevious[n]!! + graph.previousOf(n)
                if (now.size != viablePrevious[n]!!.size) {
                    viablePrevious[n] = now
                    changed = true
                }
                for (p in now) if (viablePrevious.containsKey(p).not()) {
                    copyPrevious(p)
                    changed = true
                }
            }
        }
    }

    private fun copyPrevious(node: GrowingNodeIndex) {
        val todo = ArrayDeque(listOf(node))
        while (todo.isNotEmpty()) {
            val n = todo.removeFirst()
            if (viablePrevious.containsKey(n)) continue
            val prev = graph.previousOf(n)
            viablePrevious[n] = prev
            todo.addAll(prev)
        }
    }

    private fun viable(position: Int) {
        if (position > maxViable) maxViable = position
    }

    /** at the position the viability run stops: collect the WIDTH terminals and only take empty WIDTHs, true if the head was handled */
    private fun collectViableAt(head: GrowingNodeIndex, transitions: List<Transition>, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs): Boolean {
        if (viabilityAt < 0 || head.nextInputPositionAfterSkip != viabilityAt) return false
        var grown = false
        for (tr in transitions) {
            if (ParseAction.WIDTH == tr.action) {
                val t = tr.target.firstRule
                if (t.isEmptyTerminal || t.isEmptyListTerminal) {
                    grown = doWidth(head, tr, possibleEndOfText, parseArgs) || grown
                } else {
                    viableTerminals.add(t)
                    viableRules.addAll(head.state.runtimeRulesAsSet)
                    if (collectViableHeads && viableHeads.add(head)) copyPrevious(head)
                }
            }
        }
        return grown
    }

    // set by another thread
    @Volatile
    private var interruptedMessage: String? = null

    private val _skip_cache = mutableMapOf<Pair<Int, Set<LookaheadSet>>, TreeData?>()

    // furthest position at which the skip parse (for the same key as _skip_cache) recorded a failure, null if none
    private val _skip_failedAt_cache = mutableMapOf<Pair<Int, Set<LookaheadSet>>, Int?>()

    // furthest failure position of the skip parse whose result was returned by the last call to tryParseSkipUntilNone
    // (taken from the cache when the skip result is cached, so it always belongs to that skip parse)
    private var _lastSkipFailedAtPosition: Int? = null

    // must use a different instance of Input, so it can be reset, reset clears cached leaves. //TODO: check this
    private val skipParser = skipStateSet?.let {
        if (this.stateSet.preBuilt) this.skipStateSet.build()
        val skipScanner = when (scanner) {
            is ScannerOnDemand -> ScannerOnDemand(this.scanner.regexEngine, skipStateSet.usedTerminalRules.toList(), this.scanner.literalOverLongerPattern)
            is ScannerClassic -> scanner //ScannerClassic(this.scanner.sentence.text, skipStateSet.usedTerminalRules.toList())
            is ScannerRepair -> scanner.forSkip(skipStateSet.usedTerminalRules.toList())
            else -> error("subtype of Scanner unsupported - ${scanner::class.simpleName}")
        }
        RuntimeParserAgl(sentence, true, it, null, false, skipStateSet.userGoalRule, skipScanner, _issues)
    }

    // --- skip of leaves only (formal proof §sec:embedmode, mode 1) ---
    // When every skip rule is a single terminal and the scanner is Classic (one token per position), the skip ends from e are the
    // token boundaries of the run of skip tokens at e, and the token at every end but the last is a skip terminal. So for an end set E
    // with no skip terminal, the skip of mode 1 is the longest skip if the token at its end (or the end of the text) is in E,
    // else none. The longest skip is found once per position and filtered for each E, instead of a skip parse per (position, E).
    // Its tree has no choice (<GOAL> = <SKIP-MULTI> = <SKIP-CHOICE>+, one skip token each), so it is built from the scanned tokens
    // directly instead of running the skip automaton.
    private val skipLeavesOnly: Boolean = null != skipParser && scanner is ScannerClassic && skipStateSet!!.runtimeRuleSet.skipRules.all { it.isTerminal }
    private val _skipTerminals: Set<RuntimeRule> = if (skipLeavesOnly) skipStateSet!!.usedTerminalRules else emptySet()
    private val _skipLongest = hashMapOf<Int, TreeData?>()
    private val _hasSkipTerminal = hashMapOf<LookaheadSet, Boolean>()
    private fun hasSkipTerminal(lh: LookaheadSet): Boolean = _hasSkipTerminal.getOrPut(lh) { lh.includesRT || lh.content.any { _skipTerminals.contains(it) } }

    private class SkipDirect(val stateSetNumber: Int, val goalRule: RuntimeRule, val multiRule: RuntimeRule, val choiceRule: RuntimeRule, val optionOf: Map<RuntimeRule, Int>)

    // null (use the skip automaton) unless the skip goal has exactly the structure above, each option one distinct terminal
    private val _skipDirect: SkipDirect? = if (skipLeavesOnly) {
        val ss = skipStateSet!!
        val goal = ss.goalRule as RuntimeRule
        val multi = (goal.rhs as? RuntimeRuleRhsGoal)?.userGoalRuleItem
        val choice = (multi?.rhs as? RuntimeRuleRhsListSimple)?.repeatedRhsItem
        val options = (choice?.rhs as? RuntimeRuleRhsChoice)?.options
        val optionOf = options?.mapIndexedNotNull { i, o -> (o as? RuntimeRuleRhsConcatenation)?.concatItems?.singleOrNull()?.let { Pair(it, i) } }?.toMap()
        when {
            null == multi || null == choice || null == options || null == optionOf || optionOf.size != options.size -> null
            else -> SkipDirect(ss.number, goal, multi, choice, optionOf)
        }
    } else null

    /** the tree of the longest skip at [startPosition], null if there is none; the same tree as the skip parser gives with ANY */
    private fun skipDirectLongest(sd: SkipDirect, startPosition: Int): TreeData? {
        val sc = this.graph.scanner as ScannerClassic
        val leaves = mutableListOf<CompleteTreeDataNode>()
        var pos = startPosition
        while (true) {
            val leaf = sc.leafAt(sentence, pos) ?: break
            if (leaf.nextInputPosition <= pos || sd.optionOf.containsKey(leaf.rule).not()) break
            leaves.add(leaf)
            pos = leaf.nextInputPosition
        }
        return when {
            leaves.isEmpty() -> null
            else -> {
                val td = treeData(sd.stateSetNumber)
                // the leaves are the scanner's own leaf nodes
                val choices = leaves.map { leaf ->
                    val ch = CompleteTreeDataNode(sd.choiceRule, leaf.startPosition, leaf.nextInputPosition, leaf.nextInputPosition, OptionNum(sd.optionOf[leaf.rule]!!), emptyList())
                    td.setChildren(ch, listOf(leaf), false)
                    ch
                }
                // dynamic priorities as the parser gives them: the option of each choice child, the list option for the list child
                val multi = CompleteTreeDataNode(sd.multiRule, startPosition, pos, pos, RulePosition.OPTION_MULTI_ITEM, choices.map { it.option.value })
                td.setChildren(multi, choices, false)
                val goal = CompleteTreeDataNode(sd.goalRule, startPosition, pos, pos, RulePosition.OPTION_NONE, listOf(RulePosition.OPTION_MULTI_ITEM.value))
                td.setChildren(goal, listOf(multi), false)
                td.setRootTo(goal)
                td
            }
        }
    }

    /**
     * the skip of mode 1 for end sets [ends] at [startPosition] and the failure position the exact skip parse records,
     * null if this does not apply (error recovery, or some E has a skip terminal) and the exact skip parse must be used
     */
    private fun skipLeavesOnlyFor(ends: Set<LookaheadSet>, startPosition: Int, growArgs: GrowArgs): Pair<TreeData?, Int?>? = when {
        this.graph.relaxedAt >= 0 -> null // error recovery relaxes the guard checks
        ends.any { hasSkipTerminal(it) } -> null
        else -> {
            val parse = {
                when (val sd = _skipDirect) {
                    null -> tryParseSkip(setOf(LookaheadSet.ANY), startPosition, growArgs)
                    else -> skipDirectLongest(sd, startPosition)
                }
            }
            val longest = if (this.cacheSkip) _skipLongest.getOrPut(startPosition, parse) else parse()
            val e = longest?.root?.nextInputNoSkip
            // the exact skip parse records (when errors are reported) its furthest failure where no further skip token is read:
            // the end of the longest skip, or the start position if there is no skip, whatever E is
            val failedAt = if (growArgs.reportErrors) (e ?: startPosition) else null
            when {
                null == longest -> Pair(null, failedAt)
                null == e -> null
                else -> {
                    val inE = ends.any { lh -> lh.matchANY || this.graph.isLookingAt(lh, LookaheadSet.EMPTY, LookaheadSet.EMPTY, e) || (lh.includesEOT && this.graph.scanner.isEnd(sentence, e)) }
                    when (inE) {
                        true -> Pair(longest, failedAt)
                        false -> Pair(null, failedAt)
                    }
                }
            }
        }
    }

    // --- skip required between tokens (grammar option skipRequiredBetweenTokens) ---
    // A leaf t over [s,e) with no skip after it is rejected on a stack below it when a terminal x that can follow t
    // matches longer than t at s (e.g. S = 'key' ID on "keyid": ID matches "keyid"). Which x can follow is decided on
    // the GSS, not on the runtime lookahead (that grows with lookahead merged into the automaton by earlier parses, so
    // the result depended on the history of the processor): for a previous N of the leaf, the union of the follow of t
    // over every path through every node with N's (state, start, next position), whatever its runtime lookahead.
    // That set of paths depends only on the input before s, so it is read when the leaf is grown (at e > s, when every
    // node at s and its previous links are final), and nodes removed from the GSS before then are kept as snapshots.
    private val skipCheckDeferred: Boolean = null != skipParser && this.stateSet.runtimeRuleSet.skipRequiredBetweenTokens

    // nodes removed from the GSS are also needed for the group follow of skip and embedded ends (see EndOfPositionWork)
    private val keepRemovedNodes: Boolean = skipCheckDeferred || null != skipParser || this.stateSet.usedRules.any { it.isEmbedded }
    private val _scRemoved = hashMapOf<GrowingNodeIndex, Set<GrowingNodeIndex>>()
    private val _scRemovedAt = hashMapOf<Int, MutableList<GrowingNodeIndex>>()
    private val _scPending = hashSetOf<Triple<net.akehurst.language.automaton.leftcorner.ParserState, Int, Int>>()
    private var _scPhase = 0
    private fun scKey(n: GrowingNodeIndex) = Triple(n.state, n.startPosition, n.nextInputPositionAfterSkip)

    // (nothing is removed from the GSS with shared previous sets, formal proof Def sharedprev, so _scRemoved stays empty)

    private fun scClear() {
        _scFollowBelow.clear()
        _scMl.clear(); _scMlPos = -1
        _scRemoved.clear()
        _scRemovedAt.clear()
        _scPending.clear()
    }

    /** all previous links that [node] has had while a skip-required check may still read them */
    private fun scPreviousOf(node: GrowingNodeIndex): Set<GrowingNodeIndex> {
        val live = this.graph.previousOf(node)
        val removed = _scRemoved[node]
        return if (null == removed) live else live + removed
    }

    // matched lengths at one position, as many heads at a position check the same terminals
    private var _scMlPos = -1
    private val _scMl = hashMapOf<RuntimeRule, Int>()
    private fun scLonger(x: RuntimeRule, s: Int, len: Int): Boolean {
        if (s != _scMlPos) {
            _scMl.clear(); _scMlPos = s
        }
        return _scMl.getOrPut(x) { this.graph.scanner.matchedLength(sentence, s, x) } > len
    }

    // the follow of [rule] read in [node]'s state, going down the GSS while it reaches the end of the rules there.
    // Only asked for nodes before the current position, whose previous links are final, so it is kept for the parse.
    private val _scFollowBelow = hashMapOf<Pair<GrowingNodeIndex, RuntimeRule>, Set<RuntimeRule>>()

    /**
     * The least solution of the equations of the follow below (one set per (node, rule): what follows the rule in the node's items,
     * and, where the items can end, the follow below of the node's rule in each previous), for every (node, rule) reachable from the one
     * asked: all of them are computed together, so a cycle of previous links is walked once (break-it B11; walking every path through
     * the cycle took exponential time).
     */
    private fun scFollowBelow(node: GrowingNodeIndex, rule: RuntimeRule, possibleEndOfText: Set<LookaheadSet>): Set<RuntimeRule> {
        val key = Pair(node, rule)
        _scFollowBelow[key]?.let { return it }
        val eot = hashSetOf<RuntimeRule>()
        possibleEndOfText.forEach { eot.addAll(it.content); if (it.includesEOT) eot.add(RuntimeRuleSet.END_OF_TEXT) }
        val res = LinkedHashMap<Pair<GrowingNodeIndex, RuntimeRule>, MutableSet<RuntimeRule>>()
        val deps = HashMap<Pair<GrowingNodeIndex, RuntimeRule>, MutableList<Pair<GrowingNodeIndex, RuntimeRule>>>()
        val todo = ArrayDeque(listOf(key))
        while (todo.isNotEmpty()) {
            val k = todo.removeLast()
            if (res.containsKey(k)) continue
            val set = hashSetOf<RuntimeRule>()
            val ds = mutableListOf<Pair<GrowingNodeIndex, RuntimeRule>>()
            res[k] = set
            deps[k] = ds
            for (rp0 in k.first.state.rulePosition) {
                val f = followInItem(rp0, k.second)
                set.addAll(f.content)
                if (f.includesEOT) set.addAll(eot)
                if (f.includesRT) {
                    val prevs = scPreviousOf(k.first)
                    if (prevs.isEmpty()) set.addAll(eot)
                    for (p in prevs) {
                        val d = Pair(p, rp0.rule)
                        val known = _scFollowBelow[d]
                        if (null != known) set.addAll(known) else {
                            ds.add(d)
                            todo.addLast(d)
                        }
                    }
                }
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for ((k, set) in res) for (d in deps[k]!!) if (set.addAll(res[d]!!)) changed = true
        }
        res.forEach { (k, v) -> _scFollowBelow[k] = v }
        return res[key]!!
    }

    /** the part of [scFollowBelow] for the one rule position [rp0] of [node]'s state */
    private fun scFollowBelowRp(node: GrowingNodeIndex, rp0: RulePositionRuntime, rule: RuntimeRule, possibleEndOfText: Set<LookaheadSet>): Set<RuntimeRule> {
        val res = hashSetOf<RuntimeRule>()
        fun addEot() = possibleEndOfText.forEach { res.addAll(it.content); if (it.includesEOT) res.add(RuntimeRuleSet.END_OF_TEXT) }
        val f = followInItem(rp0, rule)
        res.addAll(f.content)
        if (f.includesEOT) addEot()
        if (f.includesRT) {
            val prevs = scPreviousOf(node)
            if (prevs.isEmpty()) addEot() else for (p in prevs) res.addAll(scFollowBelow(p, rp0.rule, possibleEndOfText))
        }
        return res
    }

    /**
     * The rule positions of [previous]'s state for which [leaf] (no skip after it) is glued (formal definition Def glued):
     * some terminal that can follow the leaf on a path through that position, in a node with [previous]'s (state, start, next position),
     * matches longer than the leaf at its start. A merged node stands for one node per rule position (sec:merged), so this is decided
     * per rule position (P10).
     */
    private fun gluedMembers(leaf: GrowingNodeIndex, previous: GrowingNodeIndex, possibleEndOfText: Set<LookaheadSet>): List<RulePositionRuntime> {
        val t = leaf.state.firstRule
        val s = leaf.startPosition
        val len = leaf.nextInputPositionBeforeSkip - s
        val members = this.graph.incompleteGroupOf(previous).ifEmpty { listOf(previous) }
        return previous.state.rulePosition.filter { rp0 ->
            members.any { m -> scFollowBelowRp(m, rp0, t, possibleEndOfText).any { x -> x !== RuntimeRuleSet.END_OF_TEXT && scLonger(x, s, len) } }
        }
    }

    /**
     * true when, for every rule position of [head]'s state, a terminal that can follow [t] inside its items (not below it) matches longer than [t] at [s].
     * Every node with [head]'s state has these items, so such a terminal is in what [gluedMembers] reads for that rule position
     * for every previous of the leaf: the leaf can be rejected at once, without waiting for the GSS at [s] to be final.
     */
    private fun skipRequiredFailsInState(head: GrowingNodeIndex, t: RuntimeRule, s: Int, len: Int): Boolean =
        head.state.rulePosition.all { rp0 -> followInItem(rp0, t).content.any { x -> scLonger(x, s, len) } }

    /** the smallest position from which the GSS index must be kept for the skip-required checks still to be done, given the lowest head at [position] */
    internal fun skipRequiredKeepFrom(position: Int): Int = _scPending.minOfOrNull { it.second }?.coerceAtMost(position) ?: position

    /** [leaf] has been grown at its end position: forget what no later skip-required check can read */
    private fun skipRequiredDone(leaf: GrowingNodeIndex) {
        val e = leaf.nextInputPositionAfterSkip
        _scPending.remove(scKey(leaf))
        _scPending.removeAll { it.third < e } // leaves dropped before they were grown
        if (_scPending.isEmpty()) {
            val old = _scRemovedAt.keys.filter { it < e }
            old.forEach { ph -> _scRemovedAt.remove(ph)!!.forEach { _scRemoved.remove(it) } }
        }
    }

    fun reset() {
        scClear()
        this._skip_cache.clear()
        this._skip_failedAt_cache.clear()
        this._skipLongest.clear()
        this._lastSkipFailedAtPosition = null
        this.graph.reset()
        this.failedReasons.clear()
    }

    fun buildSkipParser() {
        skipParser?.stateSet?.build()
    }

    fun start(startPosition: Int, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs): Map<Int, List<FailedParseReason>> {
        val gState = stateSet.startState
        val initialSkipData = if (this.stateSet.isSkip) {
            null
        } else {
            //val skipLhsp = gState.rulePositions.map { this.stateSet.firstOf.expectedAt(it, LookaheadSetPart.EOT) }.fold(LookaheadSetPart.EMPTY) { acc, e -> acc.union(e) }
            val skipLhsp = gState.rulePosition.flatMap {
                possibleEndOfText.map { eot ->
                    // FirstOf keeps a cache while it calculates, so it is used under the lock
                    AutomatonBuildLock.withLock { this.stateSet.firstOf.expectedAt(it, eot.part) }
                }
            }.fold(LookaheadSetPart.EMPTY) { acc, e -> acc.union(e) }
            val endOfSkipLookaheadSet = this.stateSet.createLookaheadSet(skipLhsp)
            this.tryParseSkipUntilNone(setOf(endOfSkipLookaheadSet), startPosition, parseArgs, exact = true) //TODO: think this might allow some wrong things, might be a better way
        }
        val runtimeLookahead = possibleEndOfText//setOf(LookaheadSet.EOT)
        this.graph.start(gState, startPosition, runtimeLookahead, initialSkipData) //TODO: remove LH
        return skipParser?.failedReasons?.clone() ?: emptyMap()
    }

    fun interrupt(message: String) {
        this.interruptedMessage = message
    }

    // given in the parse options, to stop only this parse
    var parseInterrupt: ParseInterrupt? = null

    fun checkForTerminationRequest() {
        val m = this.interruptedMessage ?: this.parseInterrupt?.message
        if (null == m) {
            //do nothing
        } else {
            val position = if (this.graph.hasNextHead) this.graph.nextHeadNextInputPosition else 0
            throw ParserInterruptedException(position, m)
        }
    }

    fun resetGraphToLastGrown(lastGrown: List<ParseGraph.Companion.ToProcessTriple>) {

        for (trip in lastGrown) {
            this.graph.pushback(trip)
        }

        /*
        this.graph._gss = this._lastGss
        for (r in this.graph._gss.roots) {
            this.graph._growingHeadHeap[r] = GrowingNode(this.graph, r)
        }
        */

        // this.graph.replaceHeads(this.lastGrown)
        //val maxLastGrown = this.lastGrown.maxOf { it.nextInputPosition }
        //this.lastGrown.filter { it.nextInputPosition==maxLastGrown }.forEach { gn ->
        //     val prv = this.grownInLastPassPrevious[gn]!!
        //     if (prv.isEmpty()) {
        //         this.graph._gss.root(gn.index)
        //         this.graph._growingHeadHeap[gn.index] = gn
        //     } else {
        //         prv.forEach { prev ->
        //             this.graph.addGrowingHead(prev, gn)
        //         }
        //     }
        // }
    }

    var debugCount = 0
    fun debugOutput() {
        fun GrowingNodeIndex.asString() = "(s${runtimeState.state.number.value},${startPosition}-${nextInputPositionAfterSkip}{${numNonSkipChildren}}${
            runtimeState.state.rulePosition.joinToString()
        }${
            runtimeState.runtimeLookaheadSet.joinToString(
                prefix = "[",
                postfix = "]",
                separator = "|"
            ) { it.toString() }
        })"

        fun GrowingNodeIndex.chains(): List<List<GrowingNodeIndex>> {
            val prevs = this@RuntimeParserAgl.graph.previousOf(this)
            return when {
                prevs.isEmpty() -> listOf(listOf(this))
                else -> prevs.flatMap { prev ->
                    val chains = prev.chains()
                    val r: List<List<GrowingNodeIndex>> = chains.map { chain ->
                        listOf(this) + chain
                    }
                    r
                }
            }
        }
        if (true) {
            if (Debug.OUTPUT_RUNTIME) debug(Debug.IndentDelta.NONE) { "--- ${debugCount++} --------------------------------------------------------" }
            this.graph._gss.heads.forEach {
                val chains = it.chains()
                chains.forEach { chain ->
                    val str = chain.joinToString(separator = "-->") {
                        it.asString()
                    }
                    if (Debug.OUTPUT_RUNTIME) debug(Debug.IndentDelta.NONE) { str }
                }
            }
            if (Debug.OUTPUT_RUNTIME) debug(Debug.IndentDelta.NONE) { "" }
        }
    }

    fun grow3(possibleEndOfText: Set<LookaheadSet>, growArgs: GrowArgs): Int {
        val currentNextInputPosition = this.graph.nextHeadNextInputPosition
        this.failedReasonsClear(currentNextInputPosition)
        //this.lastDropped.clear()
        //this.lastToGrow = this.graph.peekAllNextToProcess()

        var steps = 0
        val progressSteps = lazyMutableMapNotNull<GrowingNodeIndex, Int> { 0 }

        while (this.graph.hasNextHead && this.graph.nextHeadNextInputPosition <= currentNextInputPosition) {
            checkForTerminationRequest()
            val graph = this.graph //TODO: remove..for debug only
            if (Debug.OUTPUT_RUNTIME) {
                println("step $steps --------------------------------------")
                println(graph)
            }

            val head = this.graph.peekNextHead
            if (viabilityAt >= 0 && head.nextInputPositionAfterSkip > viabilityAt) break
            this.graph.startGrowing(head)
            _scPhase = head.nextInputPositionAfterSkip
            if (trackViability) viable(head.nextInputPositionAfterSkip)

            // (2026-11-22, David Q12) no 'doneEmpties' shortcut any more: dropping an empty head whose state and previous pairs were seen
            // chose trees and dropped stacks (formal proof C2, Thm 47), and it saved no measurable work; it is redundant in the model (§12)
            growHead(head, possibleEndOfText, growArgs)
            steps++

            val progStep = progressSteps[head] //FIXME: maybe slow - is there a better way?
            if (progStep > 1000) { //FIXME: make part of config
                //TODO: include why - which node/rule
                throw ParserWontStopException(head.nextInputPositionAfterSkip)
            } else {
                progressSteps[head] = progStep + 1
            }
        }
        // every head at this position has been grown: the group follows at this position are final
        this.doEndOfPositionWork(possibleEndOfText, growArgs)
        // (keyword tree choice, see ParseGraph.kwEndOfPosition)
        this.graph.kwEndOfPosition()
        // the end-of-text completion reads the previous links of the collected heads: add the links that arrived after a head
        // was collected now, before the release below can drop the nodes they lead to (P8, Lemma eotcompl)
        if (collectViableHeads) refreshViablePrevious()
        // release what can no longer be used (shared previous sets, formal proof Def sharedprev); keep what skip-required checks still read
        val lowest = this.graph.nextHeadNextInputPosition
        this.graph.releaseUnusable { if (lowest == Int.MAX_VALUE) Int.MAX_VALUE else skipRequiredKeepFrom(lowest) }
        return steps
    }

    private fun growHead(head: GrowingNodeIndex, possibleEndOfText: Set<LookaheadSet>, growArgs: GrowArgs): Boolean {
        return when {
            head.isGoal -> growGoal(head, possibleEndOfText, growArgs) //GOAL
            head.isComplete -> growComplete(head, possibleEndOfText, growArgs) // HEIGHT,GRAFT
            else -> growIncomplete(head, possibleEndOfText, growArgs) // WIDTH, EMBED
        }
    }

    private fun growGoal(head: GrowingNodeIndex, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs): Boolean {
        return if (head.isComplete) {
            graph.recordGoal(head)
            graph.dropStackWithHead(head)
            if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Dropped: $head" }
            false
        } else {
            val runtimeContext = RuntimeContext(head, null, null)
            var grown = false
            var deferred = false
            val transTaken = mutableSetOf<Transition>()
            val transitions = head.runtimeState.transitionsGoal(stateSet.startState)
            val trans2 = resolveTransitionAmbiguity(runtimeContext, transitions, possibleEndOfText, parseArgs)
            if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Choices:\n${trans2.joinToString(separator = "\n") { "  $it" }}" }
            if (viabilityAt == head.nextInputPositionAfterSkip) {
                val g = collectViableAt(head, trans2, possibleEndOfText, parseArgs)
                if (g.not()) doNoTransitionsTaken(head)
                return g
            }
            for (tr in trans2) {
                val b = when (tr.action) {
                    ParseAction.WIDTH -> doWidth(head, tr, possibleEndOfText, parseArgs)
                    ParseAction.EMBED -> doEmbedded(head, tr, possibleEndOfText, parseArgs)
                    else -> error("Internal Error: should only have WIDTH or EMBED transitions here")
                }
                if (b && _lastDeferred) {
                    deferred = true
                } else {
                    if (b) transTaken.add(tr)
                    grown = grown || b
                }
            }
            when {
                grown -> Unit
                deferred -> Unit // held, see doEndOfPositionWork
                else -> doNoTransitionsTaken(head)
            }
            grown || deferred
        }
    }

    private fun growIncomplete(head: GrowingNodeIndex, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs): Boolean {
        var grown = false
        var deferred = false
        // WIDTH reads only the state of the previous, so the head is grown once for each state of its previous set
        // that is new for it (formal proof Def sharedprev); a member with that state stands for all of them
        val prevStates = this.graph._gss.takePendingStates(head)
        val classes = this.graph._gss.classesOf(head)
        val transTaken = mutableSetOf<Transition>()
        for (prevState in prevStates) {
            val previous = classes.first { it.state == prevState }.members.first()
            val runtimeContext = RuntimeContext(head, previous, null)
            val transitions = head.runtimeState.transitionsInComplete(previous.state)
            val trans2 = resolveTransitionAmbiguity(runtimeContext, transitions, possibleEndOfText, parseArgs)
            if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Choices:\n${trans2.joinToString(separator = "\n") { "  $it" }}" }
            if (viabilityAt == head.nextInputPositionAfterSkip) {
                grown = collectViableAt(head, trans2, possibleEndOfText, parseArgs) || grown
                continue
            }
            for (tr in trans2) {
                val b = when (tr.action) {
                    ParseAction.WIDTH -> doWidth(head, tr, possibleEndOfText, parseArgs)
                    ParseAction.EMBED -> doEmbedded(head, tr, possibleEndOfText, parseArgs)
                    else -> error("Internal Error: should only have WIDTH or EMBED transitions here")
                }
                if (b && _lastDeferred) {
                    deferred = true
                } else {
                    if (b) transTaken.add(tr)
                    grown = grown || b
                }
            }
        }

        when {
            grown -> Unit
            deferred -> Unit // held, see doEndOfPositionWork
            else -> doNoTransitionsTaken(head)
        }
        return grown || deferred
    }

    private fun growComplete(head: GrowingNodeIndex, possibleEndOfText: Set<LookaheadSet>, growArgs: GrowArgs): Boolean {
        var headGrownHeight = false
        var headGrownGraft = false
        // the (previous, class of previous's previous set) pairs that are new for the head, grouped by previous (formal proof Def sharedprev)
        val pairsByPrevious = LinkedHashMap<GrowingNodeIndex, MutableList<PrevClass<GrowingNodeIndex>?>>()
        for ((p, c) in this.graph._gss.takePendingPairs(head)) pairsByPrevious.getOrPut(p) { mutableListOf() }.add(c)
        val prevSet = pairsByPrevious.keys
        val dropPrevs = mutableMapOf<GrowingNodeIndex, Boolean>()
        val skipCheck = skipCheckDeferred && head.isLeaf && head.isEmptyMatch.not() && head.nextInputPositionBeforeSkip == head.nextInputPositionAfterSkip
                && (graph.relaxedAt < 0 || head.nextInputPositionAfterSkip != graph.relaxedAt)
        for (previous in prevSet) {
            var prevGrownHeight = false
            var prevGrownGraft = false
            // whether the leaf is glued is decided per rule position of previous (Def glued, sec:merged, P10): glued for all of them,
            // the leaf does not grow over previous; for some, it grows over a node that stands for the others only
            val glued = if (skipCheck) gluedMembers(head, previous, possibleEndOfText) else emptyList()
            if (glued.size == previous.state.rulePosition.size) {
                recordFailedSkipRequired(growArgs, head, previous)
                dropPrevs[previous] = true
                continue
            }
            val keep = if (glued.isEmpty()) null else previous.state.rulePosition.filterNot { it in glued }
            // one call per class of previous's previous set (null: previous is the start node), not per node below previous:
            // a graft takes the whole class as the previous set of the new node, nothing is copied (formal proof Thm cubic)
            for (prevClass in pairsByPrevious[previous]!!) {
                val over = if (null == keep) previous else this.graph.restrictedPrevious(previous, keep, prevClass)
                val (h, g) = growComplete2(head, over, prevClass, possibleEndOfText, growArgs)
                prevGrownHeight = prevGrownHeight || h
                prevGrownGraft = prevGrownGraft || g
            }
            if (prevGrownHeight.not()) {
                //have to drop previous after dropping head, so record here for later drop
                // only drop previous if we did not grow with HEIGHT - HEIGHT keeps same previous
                // true indicate drop whole stack - i.e. not GRAFT or HEIGHT
                // false just drop the previous - GRAFT was done
                dropPrevs[previous] = prevGrownGraft
            }
            headGrownHeight = headGrownHeight || prevGrownHeight
            headGrownGraft = headGrownGraft || prevGrownGraft
        }

        when {
            headGrownHeight.not() && headGrownGraft.not() -> doNoTransitionsTaken(head)
            headGrownHeight && headGrownGraft.not() -> {
                graph.dropStackWithHead(head)
                if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Dropped: $head" }
            }

            headGrownHeight.not() && headGrownGraft -> {
                graph.dropStackWithHead(head)
                if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Dropped: $head" }
            }

            headGrownHeight && headGrownGraft -> {
                graph.dropStackWithHead(head)
                if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Dropped: $head" }
            }
        }

        dropPrevs.forEach {
            if (it.value) {
                graph.dropStackWithHead(it.key)
                //graph.dropGrowingTreeData(it.key)
                if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Dropped: $it" }
            } else {
                doNoTransitionsTaken(it.key)
            }
        }

        if (skipCheck) skipRequiredDone(head)
        return headGrownHeight || headGrownGraft
    }

    private fun matchedLookahead(transition: Transition, position: Int, possibleEndOfText: Set<LookaheadSet>, runtimeLhs: Set<LookaheadSet>, acceptEOT: Boolean) =
        when {
//            possibleEndOfText.size > 1 -> TODO()
//            runtimeLhs.size > 1 -> TODO()
            else -> {
                // the resolved sets depend only on the (immutable, interned) lookahead sets, not on the position,
                // so they are computed once per parse; the scanner check below still uses the position
                val lookahead = transition.lookaheadGuard
                val (forLookingAt, resolvedNoEnd) = _matchedLookaheadByTransition.getOrPut(transition, possibleEndOfText, runtimeLhs) {
                    val lh1: LookaheadSetPart = lookahead.map { it.guardLookaheadSet.part }.fold(LookaheadSetPart.EMPTY) { acc, it -> acc.union(it) }
                    val eot = possibleEndOfText.map { it.part }.fold(LookaheadSetPart.EMPTY) { acc, it -> acc.union(it) }
                    val rt: LookaheadSetPart = runtimeLhs.map { it.part }.fold(LookaheadSetPart.EMPTY) { acc, it -> acc.union(it) }
                    // as ParseGraph.isLookingAt(LookaheadSetPart, LookaheadSetPart, LookaheadSetPart, Int)
                    val forLookingAt = when {
                        lh1.matchANY -> LookaheadSetPart.ANY
                        rt.includesRT -> error("Runtime lookahead must be real lookahead values")
                        eot.includesRT -> error("EOT lookahead must be real lookahead values")
                        else -> lh1.resolve(eot, rt.resolve(eot, rt))
                    }
                    Pair(this.graph.resolvedLookahead(forLookingAt), lh1.resolve(eot, rt))
                }
                //possibleEndOfText.flatMap { eot ->
                //    runtimeLhs.map { rt ->
                // acceptEOT: also accept the real end of the text (e.g. the position given to expectedAt).
                // EOT is not added to the guard before resolving, because in an embedded (or skip) parser
                // EOT resolves to the lookahead of the outer parser, which would make every transition valid there.
                val atEnd = acceptEOT && this.graph.scanner.isEnd(sentence, position)
                val lookingAt: Boolean = atEnd || this.graph.isLookingAtResolved(forLookingAt, position)
                val resolved = when (atEnd) {
                    true -> resolvedNoEnd.union(LookaheadSetPart.EOT)
                    false -> resolvedNoEnd
                }
                Pair(lookingAt, resolved)
                //     }
                // }
            }
        }

    /**
     * A HEIGHT that starts a list L without maximum with a complete [head] E whose option is exactly L
     * (E = ... | L | ... or E = L) only nests the start of L in L: L{ E{ L{x} } w }.
     * The same text is accepted by the flat L{ x w } (no maximum, and x already has the minimum number of items),
     * so the HEIGHT is not needed. Together with [heightOnlyNests] (nesting after the first item) the lists stay flat.
     * Not when the head is empty: the empty E can be the needed first item.
     * Static (head state, target and whether the head is empty), so it does not depend on what was parsed before.
     */
    private fun nestsListAtStart(head: GrowingNodeIndex, tr: Transition): Boolean {
        if (ParseAction.HEIGHT != tr.action) return false
        val list = tr.target.runtimeRulesAsSet.singleOrNull() ?: return false
        val unbounded = when (val rhs = list.rhs) {
            is RuntimeRuleRhsListSimple -> RuntimeRuleRhsList.MULTIPLICITY_N == rhs.max
            is RuntimeRuleRhsListSeparated -> RuntimeRuleRhsList.MULTIPLICITY_N == rhs.max
            else -> false
        }
        if (unbounded.not()) return false
        // not for a head with a preference rule (formal definition: the drops need a head without one, as (N1) and (N2); break-it B3);
        // with the preference rules on finished subtrees: not when a line names the target rule (formal definition, sec:pref)
        if (usesPreferenceFilter && null != this.stateSet.precedenceRulesFor(head.state)) return false
        if (usesPreferenceFilter.not() && namedInPreference(list)) return false
        // not for an empty head (formal definition (N3), W8): an empty first item can be needed, e.g. S = 'b' 'b' 'a' | [S / 'a']* on 'a'
        if (head.startPosition == head.nextInputPositionBeforeSkip) return false
        return head.state.rulePosition.all { rp ->
            rp.isAtEnd && when (val rhs = rp.rule.rhs) {
                is RuntimeRuleRhsChoice -> rhs.rhsItems.getOrNull(rp.option.asIndex)?.let { 1 == it.size && it[0] == list } ?: false
                is RuntimeRuleRhsConcatenation -> rhs.rhsItems.size == 1 && rhs.rhsItems[0].let { 1 == it.size && it[0] == list }
                else -> false
            }
        }
    }

    /**
     * Moves of the plain list automaton with empty items (formal definition Def minempty and the automaton with empty items, C16):
     * a list node has an empty item only when it has exactly min items. So an empty item is taken only while the list has fewer than
     * min items (never as the first item when min = 0), and a list that has an empty item (flag e, [GrowingNodeIndex.listEmpty])
     * takes items only while it has fewer than min and ends only at min. The head is empty iff its span is empty.
     * The count of [previous] is capped at K >= min, so "fewer than min" is exact.
     */
    private fun listEmptyStepNotAllowed(head: GrowingNodeIndex, previous: GrowingNodeIndex, tr: Transition): Boolean {
        val list = tr.target.firstRule
        if (list.isListSeparated) return separatedListEmptyStepNotAllowed(head, previous, tr)
        if (list.isListSimple.not()) return false
        // the empty list (option OPTION_MULTI_EMPTY) is not an item
        if (head.state.firstRule.isEmptyListTerminal) return false
        val before = when (tr.action) {
            ParseAction.HEIGHT -> 0
            ParseAction.GRAFT -> previous.numNonSkipChildren
            else -> return false
        }
        val e = head.isEmptyMatch || (ParseAction.GRAFT == tr.action && previous.listEmpty)
        if (e.not()) return false
        val min = (list.rhs as RuntimeRuleRhsListSimple).min
        if (before >= min) return true
        val count = before + 1
        return when {
            tr.target.rulePosition.first().isAtEnd -> count != min
            else -> count >= min
        }
    }

    /**
     * Moves of the separated list automaton with empty items (formal definition Def minempty and the automaton with empty items, C16, F6):
     * a list node with more than min items has no item and separator next to each other that are both empty, and is not a lone empty item.
     * Flag e ([GrowingNodeIndex.listEmpty]): such an empty pair has been taken; bit z ([GrowingNodeIndex.listLastEmpty]): the last child is empty.
     * An empty separator after an empty item m only if m < min, an empty item m+1 after an empty separator only if m+1 <= min;
     * with e a separator is taken only while the list has fewer than min items, and it ends only at min items;
     * it ends with one empty item only if min >= 1. The children count is capped above min items, so the comparisons with min are exact.
     */
    private fun separatedListEmptyStepNotAllowed(head: GrowingNodeIndex, previous: GrowingNodeIndex, tr: Transition): Boolean {
        // the empty list (option OPTION_SLIST_EMPTY) is not an item
        if (head.state.firstRule.isEmptyListTerminal) return false
        val list = tr.target.firstRule
        val before = when (tr.action) {
            ParseAction.HEIGHT -> 0
            ParseAction.GRAFT -> previous.numNonSkipChildren
            else -> return false
        }
        val graft = ParseAction.GRAFT == tr.action
        val min = (list.rhs as RuntimeRuleRhsListSeparated).min
        val emptyPair = head.isEmptyMatch && graft && previous.listLastEmpty
        val e = (graft && previous.listEmpty) || emptyPair
        return if (0 == before % 2) {
            // an item, the list then has 'items' items
            val items = before / 2 + 1
            when {
                emptyPair && items > min -> true
                tr.target.rulePosition.first().isAtEnd -> (e && items != min) || (1 == items && head.isEmptyMatch && min < 1)
                else -> e && items >= min // a separator follows
            }
        } else {
            // a separator after 'items' items
            val items = (before + 1) / 2
            (emptyPair || e) && items >= min
        }
    }

    private val _selfNestingListItem = HashMap<Set<RuntimeRule>, RuntimeRule?>()

    /**
     * When [rules] is one list rule L without a maximum and with a minimum of at most 1, whose item rule E derives L by unit steps only
     * (E = ... | L, possibly through other single item rules), return E, else null.
     * For such a list, when a complete E can both be GRAFTed into an L (as its next item) and start a new L by HEIGHT,
     * the HEIGHT is not needed: every sentence the new (nested) L leads to is also accepted
     * by continuing the outer L with the items of the nested one (no maximum, so any number of items is allowed).
     * Without dropping it, an expression like '1 + 1 + ... + 1' is parsed in every possible nesting (very slow).
     * Only for a minimum of at most 1 (formal definition, drop (N1) and Def selfnestscope): with a minimum of 2 or more the nested L
     * cannot be replaced by items of the outer one in every sentence (S = E ; E = 'a' | M 'b' | M ; M = E 2+ needs it for 'aaabb').
     */
    private fun selfNestingListItem(rules: Set<RuntimeRule>): RuntimeRule? = _selfNestingListItem.getOrPut(rules) {
        val list = rules.singleOrNull() ?: return@getOrPut null
        val item = when (val rhs = list.rhs) {
            is RuntimeRuleRhsListSimple -> if (RuntimeRuleRhsList.MULTIPLICITY_N == rhs.max && rhs.min <= 1) rhs.repeatedRhsItem else null
            is RuntimeRuleRhsListSeparated -> if (RuntimeRuleRhsList.MULTIPLICITY_N == rhs.max && rhs.min <= 1) rhs.repeatedRhsItem else null
            else -> null
        } ?: return@getOrPut null
        // unit steps: a choice option or a concatenation with exactly one item
        val done = mutableSetOf<RuntimeRule>()
        val todo = ArrayDeque(listOf(item))
        var found = false
        while (todo.isNotEmpty() && found.not()) {
            val r = todo.removeFirst()
            if (done.add(r).not()) continue
            val units = when (val rhs = r.rhs) {
                is RuntimeRuleRhsChoice, is RuntimeRuleRhsConcatenation -> rhs.rhsItems.filter { 1 == it.size }.map { it[0] as RuntimeRule }
                else -> emptyList()
            }
            for (u in units) {
                if (u == list) found = true else todo.add(u)
            }
        }
        if (found) item else null
    }

    private val _unitDerives = HashMap<Pair<RuntimeRule, RuntimeRule>, Boolean>()

    /** true if [from] derives [to] by zero or more unit steps (a choice option or a concatenation with exactly one item) */
    private fun unitDerives(from: RuntimeRule, to: RuntimeRule): Boolean = _unitDerives.getOrPut(Pair(from, to)) {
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
     * When a complete [head] (rule E) can both GRAFT into a previous R and HEIGHT into a new R (all [trgs] and [trhs] target rule R),
     * the HEIGHT only nests R in itself and is not needed, when there are no preference rules for [head] (they choose the nesting) and either:
     *  - R is a list without maximum, with minimum at most 1, E derives R by unit steps (see [selfNestingListItem]),
     *    and the GRAFT takes E as an item of R, not as its separator ([graftTakesAsItem]), or
     *  - the GRAFT completes R (E is its last item) and E and R derive each other by unit steps, usually E == R
     *    (e.g. E = E '+' E | ... , or S = S S | 'a').
     * Every sentence the nested R leads to is also accepted without it:
     *  a + (b w) via the HEIGHT is the same text as (a + b) w via the GRAFT, because (a + b) is again an E
     *  that can start w the same way as b did, and the result is again an R;
     *  for a list, the outer list takes the items of the nested one.
     * (With E deriving R but not R deriving E, the result is not again an R, e.g. S = N1 'a' N1 | <EMPTY> ; N1 = S 'b' | S needs the HEIGHT for 'aabb'.)
     * Without this, an expression like '1 + 1 + ... + 1' is parsed in every possible nesting (very slow).
     * The trees are the ones the GRAFT gives (flat lists, left nested binary rules), as before 2026-11-21.
     */
    // TODO: more pruning of transitions that only build trees the meeting rule always rejects (speed); each needs a language-preservation proof. Postponed after release.
    private fun heightOnlyNests(head: GrowingNodeIndex, rules: Set<RuntimeRule>, trgs: List<Transition>, trhs: List<Transition>): Boolean {
        val r = rules.singleOrNull() ?: return false
        return when {
            trgs.isEmpty() || trhs.isEmpty() -> false
            usesPreferenceFilter && null != this.stateSet.precedenceRulesFor(head.state) -> false
            // a drop never targets a rule named in a preference line (formal definition, sec:pref)
            usesPreferenceFilter.not() && namedInPreference(r) -> false
            else -> {
                val nestItem = selfNestingListItem(rules)
                when {
                    null != nestItem && head.state.runtimeRulesAsSet.contains(nestItem) && trgs.any { graftTakesAsItem(it, r) } -> true
                    trgs.all { it.target.isAtEnd } && head.state.runtimeRulesAsSet.any { unitDerives(it, r) && unitDerives(r, it) } -> true
                    else -> false
                }
            }
        }
    }

    /**
     * true when the GRAFT [tr] takes the head as an item of the list [list], not as its separator (formal definition, drop (N1):
     * only then can the outer list take the items of the nested one, e.g. S = 'a' | L 'b' | L ; L = [S/S]+ on 'aaba' needs the nested L
     * where S is grafted as a separator). After an item the separated list is at its separator or at its end, after a separator at an item.
     */
    private fun graftTakesAsItem(tr: Transition, list: RuntimeRule): Boolean = tr.target.rulePosition.any { rp ->
        rp.rule == list && (list.rhs !is RuntimeRuleRhsListSeparated || rp.position != RulePosition.POSITION_SLIST_ITEM)
    }

    /**
     * The drops (N1, N2) by [heightOnlyNests] of the heights among the [candidates] of a complete [head] over a previous in [previousState]:
     * decided for each rule position (member) of the previous by itself, with its own candidates (formal definition, drops in a merged
     * context, C5 (a)). A height is made if it is kept for at least one member. [HeightDrops.dropped]: the heights dropped for every member
     * they are a candidate through; [HeightDrops.keptFor]: the heights kept for only some of those members, with those members (the node
     * the height makes stands for them only). Static: no guard and no runtime lookahead is read (G2), so the drops are a local filter.
     */
    private fun heightDrops(head: GrowingNodeIndex, previousState: ParserState, candidates: List<Transition>, withPreference: Boolean): HeightDrops {
        if (usesPreferenceFilter && null != this.stateSet.precedenceRulesFor(head.state)) return HeightDrops.NONE
        if (candidates.none { it.action == ParseAction.HEIGHT }) return HeightDrops.NONE
        val candidateFor = HashMap<Transition, MutableList<RulePositionRuntime?>>()
        val keptFor = HashMap<Transition, MutableList<RulePositionRuntime?>>()
        for ((rp, perRp) in transitionsOfPreviousRulePositions(previousState, candidates)) {
            for ((rules, grp) in perRp.groupBy { it.target.runtimeRulesAsSet }) {
                val trhs = grp.filter { it.action == ParseAction.HEIGHT }
                if (trhs.isEmpty()) continue
                val trgs = grp.filter { it.action == ParseAction.GRAFT }
                val dropped = heightOnlyNests(head, rules, trgs, trhs)
                for (h in trhs) {
                    candidateFor.getOrPut(h) { mutableListOf() }.add(rp)
                    if (dropped.not() && (withPreference.not() || prefStaticDrop(head, rp ?: previousState.rulePosition.first(), h).not())) keptFor.getOrPut(h) { mutableListOf() }.add(rp)
                }
            }
        }
        val droppedAll = candidateFor.keys.filter { null == keptFor[it] }.toSet()
        // only a merged previous (several rule positions, none null) can keep a height for some of them
        val partly = keptFor.filter { (h, kept) -> kept.size < candidateFor[h]!!.size }.mapValues { (_, kept) -> kept.filterNotNull() }
        return if (droppedAll.isEmpty() && partly.isEmpty()) HeightDrops.NONE else HeightDrops(droppedAll, partly)
    }

    /** the static drop of the preference rules for the height [tr] of a non-empty [head] in the context [member] (see [PreferenceMarks.staticHeightDrop]) */
    private fun prefStaticDrop(head: GrowingNodeIndex, member: RulePositionRuntime, tr: Transition): Boolean =
        prefMarks.active && head.isEmptyMatch.not() && prefMarks.staticHeightDrop(member, tr.target)

    private class HeightDrops(val dropped: Set<Transition>, val keptFor: Map<Transition, List<RulePositionRuntime>>) {
        companion object {
            val NONE = HeightDrops(emptySet(), emptyMap())
        }
    }

    private fun growComplete2(
        head: GrowingNodeIndex,
        previous: GrowingNodeIndex,
        prevClass: PrevClass<GrowingNodeIndex>?,
        possibleEndOfText: Set<LookaheadSet>,
        parseArgs: GrowArgs
    ): Pair<Boolean, Boolean> {
        val runtimeContext = RuntimeContext(head, previous, prevClass)
        var grownHeight = false
        var grownGraft = false
        val candidates = head.runtimeState.transitionsComplete(previous.state, runtimeContext.prevPrevState ?: stateSet.startState)
            .filterNot { nestsListAtStart(head, it) || listEmptyStepNotAllowed(head, previous, it) }
        // the drops (N1), (N2) are decided on the candidates, before any guard is read (formal definition, the drops read no guard, G2),
        // in a merged previous for each rule position by itself (C5 (a))
        val drops = heightDrops(head, previous.state, candidates, parseArgs.noPreference.not())
        val transitions = candidates.minus(drops.dropped)
        // take each transition at most once, even when it is a choice for more than one rule position of a merged previous
        val taken = mutableMapOf<Transition, Boolean>()
        fun take(tr: Transition): Boolean = taken.getOrPut(tr) {
            when (tr.action) {
                // a height kept for only some members of a merged previous makes a node that stands for those members only
                ParseAction.HEIGHT -> {
                    val keep = drops.keptFor[tr]
                    val over = if (null == keep) previous else this.graph.restrictedPrevious(previous, keep, prevClass)
                    doHeight(head, over, tr, possibleEndOfText, parseArgs)
                }
                ParseAction.GRAFT -> doGraft(head, previous, prevClass, tr, possibleEndOfText, parseArgs)
                ParseAction.GOAL -> doGoal(head, previous, tr, possibleEndOfText, parseArgs)
                else -> error("Internal Error: should only have GOAL, HEIGHT or GRAFT transitions here")
            }
        }
        // Preference rules compare the alternatives of all rule positions of a merged previous together
        // (as resolvePrecedence does with sibling stacks when states are not merged).
        // Without preference rules, choose separately for each rule position, as if previous were not merged.
        val resolvedPerPrevRp = when {
            usesPreferenceFilter && parseArgs.noPreference.not() && null != this.stateSet.precedenceRulesFor(head.state) -> {
                val resolved = resolveTransitionAmbiguity(runtimeContext, transitions, possibleEndOfText, parseArgs)
                transitionsByPreviousRulePosition(previous.state, resolved)
            }

            else -> transitionsByPreviousRulePosition(previous.state, transitions).map {
                resolveTransitionAmbiguity(runtimeContext, it, possibleEndOfText, parseArgs)
            }
        }
        for (trans2 in resolvedPerPrevRp) {
            if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Choices:\n${trans2.joinToString(separator = "\n") { "  $it" }}" }
            val grouped = trans2.groupBy { it.target.runtimeRulesAsSet }
            for (grp in grouped) {
                when {
                    1 == grp.value.size -> {
                        val tr = grp.value[0]
                        when (tr.action) {
                            ParseAction.HEIGHT -> {
                                val b = take(tr)
                                grownHeight = grownHeight || b
                            }

                            ParseAction.GRAFT -> {
                                val b = take(tr)
                                grownGraft = grownGraft || b
                            }

                            ParseAction.GOAL -> {
                                val b = take(tr)
                                grownGraft = grownGraft || b
                            }

                            else -> error("Internal Error: should only have GOAL, HEIGHT or GRAFT transitions here")
                        }
                    }

                    else -> {
                        /*
                        val trgs = grp.value.filter { it.action == ParseAction.GRAFT }
                            // if multiple GRAFT trans to same rule, prefer left most target
                            .sortedWith(Comparator { t1, t2 ->
                                val p1 = t1.to.rulePositions.first().position
                                val p2 = t2.to.rulePositions.first().position
                                when {
                                    p1 == p2 -> 0
                                    RulePosition.END_OF_RULE == p1 -> 1
                                    RulePosition.END_OF_RULE == p2 -> -1
                                    p1 > p2 -> 1
                                    p1 < p2 -> -1
                                    else -> 0// should never happen !
                                }
                            })
                        val trhs = grp.value.filter { it.action == ParseAction.HEIGHT }
                        */
                        // every transition is taken: preferring GRAFT over HEIGHT here dropped a HEIGHT before the rest of the input was seen,
                        // which changed the language (e.g. S = N1 'a' N1 | <EMPTY> ; N1 = S 'b' | S rejected 'aabb').
                        // The heights that only nest the rule in itself are already left out (see [heightDrops])
                        for (tr in grp.value) {
                            when (tr.action) {
                                ParseAction.HEIGHT -> {
                                    val b = take(tr)
                                    grownHeight = grownHeight || b
                                }

                                ParseAction.GRAFT -> {
                                    val b = take(tr)
                                    grownGraft = grownGraft || b
                                }

                                ParseAction.GOAL -> {
                                    val b = take(tr)
                                    grownGraft = grownGraft || b
                                }

                                else -> error("Internal Error: should only have HEIGHT or GRAFT or GOAL transitions here")
                            }
                        }
                    }
                }
            }

        }

        return Pair(grownHeight, grownGraft)
    }

    /**
     * When the previous state is merged (it holds several rule positions with a common prefix),
     * the choice between transitions must be made separately for each of those rule positions,
     * just as it would be if each was its own (unmerged) previous state.
     * A GRAFT belongs to the rule positions of previous that it continues; a HEIGHT to those at which its rule can start
     * (break-it B4: a height counts only for the members it can start from); any other transition belongs to all of them.
     */
    private fun transitionsByPreviousRulePosition(previous: ParserState, transitions: List<Transition>): List<List<Transition>> = when {
        2 > previous.rulePosition.size -> listOf(transitions)
        else -> transitionsOfPreviousRulePositions(previous, transitions).map { it.second }.filter { it.isNotEmpty() }.distinct()
    }

    /** the [transitions] that belong to each rule position of [previous] (see [transitionsByPreviousRulePosition]) */
    private fun transitionsOfPreviousRulePositions(previous: ParserState, transitions: List<Transition>): List<Pair<RulePositionRuntime?, List<Transition>>> = when {
        // not merged: all of them belong to its one rule position (null: none is needed)
        2 > previous.rulePosition.size -> listOf(Pair(null, transitions))
        else -> previous.rulePosition.map { prevRp ->
            val nextRps = prevRp.next()
            Pair(prevRp, transitions.filter { tr ->
                when (tr.action) {
                    ParseAction.GRAFT -> tr.target.rulePosition.any { nextRps.contains(it) }
                    ParseAction.HEIGHT -> startableAt(prevRp).let { st -> tr.target.runtimeRulesAsSet.any { st.contains(it) } }
                    else -> true
                }
            })
        }
    }

    // the rules that can start at a rule position, by rule position (see startableAt)
    private val _startableAt = HashMap<RulePositionRuntime, Set<RuntimeRule>>()
    private val _nullableRules: Set<RuntimeRule> by lazy { RuntimeRuleSet.SameSpanCycles.nullableRulesOf(this.stateSet.usedRules) }

    /** the rules whose derivation can start at [rp]: its items, the rules at their start, and so on, past items that can be empty */
    private fun startableAt(rp: RulePositionRuntime): Set<RuntimeRule> = _startableAt.getOrPut(rp) {
        val res = HashSet<RuntimeRule>()
        val seen = HashSet<RulePositionRuntime>()
        val todo = ArrayDeque(listOf(rp))
        while (todo.isNotEmpty()) {
            val p = todo.removeFirst()
            if (seen.add(p).not() || p.isAtEnd) continue
            for (item in p.items) {
                if (res.add(item) && item.isNonTerminal) todo.addAll(item.rulePositionsAtStart)
                if (_nullableRules.contains(item)) todo.addAll(p.next())
            }
        }
        res
    }

    private fun resolveGrafts1(grafts: List<Pair<Transition, LookaheadSetPart>>): List<Transition> {
        // if multiple GRAFT trans to same rule, prefer left most target (i.e. the one least far along the rule, END_OF_RULE last)
        val sortedGrafts = grafts.sortedWith(Comparator { t1, t2 ->
            val p1 = t1.first.target.rulePosition.first().position
            val p2 = t2.first.target.rulePosition.first().position
            when {
                p1 == p2 -> 0
                RulePosition.END_OF_RULE == p1 -> 1
                RulePosition.END_OF_RULE == p2 -> -1
                p1 > p2 -> 1
                p1 < p2 -> -1
                else -> 0// should never happen !
            }
        })
        return listOf(sortedGrafts.first().first)
    }

    private fun resolveGrafts2(grafts: List<Pair<Transition, LookaheadSetPart>>): List<Transition> {
        // this approach causes issues

        // if multiple GRAFT trans to same rule with same lh, prefer left most target
        val graftsGrpByLh = grafts.groupBy { it.second }
        return graftsGrpByLh.map {
            val sorted = it.value.sortedWith(Comparator { t1, t2 ->
                val p1 = t1.first.target.rulePosition.first().position
                val p2 = t2.first.target.rulePosition.first().position
                when {
                    p1 == p2 -> 0
                    RulePosition.END_OF_RULE == p1 -> 1
                    RulePosition.END_OF_RULE == p2 -> -1
                    p1 > p2 -> 1
                    p1 < p2 -> -1
                    else -> 0// should never happen !
                }
            })
            sorted.last().first
        }
    }

    private fun resolveTransitionAmbiguity(
        runtimeContext: RuntimeContext,
        transitions: List<Transition>,
        possibleEndOfText: Set<LookaheadSet>,
        parseArgs: GrowArgs
    ): List<Transition> {
        val trans2 = when {
            runtimeContext.head.isComplete -> {
                if (null == runtimeContext.prev) {
                    error("previous must have a value if head is incomplete")
                }
                // formal proof Def 55: the preference filter is a side condition on all transitions of (head state, context) (Cand),
                // using only the static guards and the input (C0 by ĝ ∩ N); the guard check with the runtime lookahead is applied
                // separately, to what the filter keeps. So the filter never reads the runtime lookahead (C1, Thm 47/52).
                val atEnd = parseArgs.allowEOTAfterSkip && this.graph.scanner.isEnd(sentence, runtimeContext.head.nextInputPositionAfterSkip)
                val kept = when {
                    // at the end of the text (e.g. the position given to expectedAt) every continuation is still possible,
                    // so preference rules (which choose by the next token) must not drop any
                    atEnd -> transitions
                    // the preference rules on finished subtrees are checked on the marks when a step is taken (see PreferenceMarks)
                    usesPreferenceFilter.not() -> transitions
                    // no preference rule for the head: the filter keeps every candidate (Def 55), so no static guard is needed
                    null == this.stateSet.precedenceRulesFor(runtimeContext.head.state) -> transitions
                    // error recovery viability run: the core rules, no filter (formal proof Def relaxed)
                    parseArgs.noPreference -> transitions
                    else -> resolvePrecedence(transitions.map { Pair(it, staticGuard(it, runtimeContext)) }, runtimeContext)
                }
                val transWithValidLookahead = transitionsWithValidLookahead(runtimeContext, kept, possibleEndOfText, parseArgs)
                transitions.minus(transWithValidLookahead.map { it.first }).forEach {
                    when (it.action) {
                        ParseAction.HEIGHT -> recordFailedHeightLh(parseArgs, runtimeContext.head, it, runtimeContext.prev.runtimeState.runtimeLookaheadSet, possibleEndOfText)
                        ParseAction.GRAFT -> recordFailedGraftLH(parseArgs, runtimeContext.head, it, runtimeContext.prev.runtimeState.runtimeLookaheadSet, possibleEndOfText)
                        ParseAction.GOAL -> recordFailedGraftLH(parseArgs, runtimeContext.head, it, runtimeContext.prev.runtimeState.runtimeLookaheadSet, possibleEndOfText)
                        else -> error("Internal Error: should never happen - transition is: ${it}")
                    }
                }
                transWithValidLookahead.map { it.first }
            }

            else -> transitions
        }
        if (parseArgs.reportGrammarAmbiguities && trans2.size > 1) {
            ambiguity(runtimeContext, trans2, possibleEndOfText)
        }
        return trans2
    }

    /**
     * Choices that consume different tokens at the next position (e.g. '-' and '->', both found by the on-demand scanner)
     * are not alternatives for the same input: the following input decides between them, so all are kept.
     * Only choices for the same token are resolved against each other (preference rules, else GRAFT over HEIGHT and the left-most GRAFT).
     * A token is identified by the length of its match; a choice whose lookahead matches several tokens is a choice for each of them.
     * Exception: if one preference rule has options that match choices for different tokens, that rule decides between all the choices.
     */
    private fun resolvePrecedenceByToken(
        transitions: List<Pair<Transition, LookaheadSetPart>>,
        runtimeContext: RuntimeContext,
        possibleEndOfText: Set<LookaheadSet>,
        parseArgs: GrowArgs
    ): List<Transition> {
        if (2 > transitions.size || parseArgs.noLookahead) return resolvePrecedence(transitions, runtimeContext)
        val position = runtimeContext.head.nextInputPositionAfterSkip
        // for each choice, the tokens (by match length) found at the position that its lookahead allows; null = any token
        val tokensOf = transitions.map { (_, lh) -> tokensFoundAt(lh, position) }
        val allTokens = tokensOf.filterNotNull().flatten().toSet()
        val forEveryToken = tokensOf.all { null == it || it == allTokens }
        return when {
            allTokens.size < 2 || forEveryToken -> resolvePrecedence(transitions, runtimeContext)
            preferenceRuleCoversDifferentTokens(transitions, tokensOf, runtimeContext) -> resolvePrecedence(transitions, runtimeContext)
            else -> allTokens.flatMap { tk ->
                val forToken = transitions.filterIndexed { i, _ -> tokensOf[i]?.contains(tk) ?: true }
                resolvePrecedence(forToken, runtimeContext)
            }.distinct()
        }
    }

    /** the lengths of the tokens allowed by 'lh' that are found at 'position' (-1 for end of text); null if 'lh' allows any token */
    private fun tokensFoundAt(lh: LookaheadSetPart, position: Int): Set<Int>? = when {
        lh.matchANY -> null
        else -> {
            val lengths = lh.content.mapNotNull { t ->
                this.graph.scanner.findOrTryCreateLeaf(sentence, position, t)?.let { it.nextInputPosition - position }
            }.toMutableSet()
            if (lh.includesEOT && this.graph.scanner.isEnd(sentence, position)) lengths.add(-1)
            lengths
        }
    }

    /** true if one preference option matches a choice for one token and another option of the same rule matches a choice for a different token */
    private fun preferenceRuleCoversDifferentTokens(transitions: List<Pair<Transition, LookaheadSetPart>>, tokensOf: List<Set<Int>?>, runtimeContext: RuntimeContext): Boolean {
        val precRules = this.stateSet.precedenceRulesFor(runtimeContext.head.state) ?: return false
        val matched = transitions.mapIndexedNotNull { i, (tr, lh) ->
            when {
                precedenceFor(precRules, tr.target.rulePosition, lh, runtimeContext, tr.action, tr, longestTokensAt(runtimeContext.head.nextInputPositionAfterSkip, transitions.map { staticGuard(it.first, runtimeContext) })).isEmpty() -> null
                else -> tokensOf[i]
            }
        }
        return matched.any { a -> matched.any { b -> null != a && null != b && a.intersect(b).isEmpty() } }
    }

    private fun transitionsWithValidLookahead(
        runtimeContext: RuntimeContext,
        transitions: List<Transition>,
        possibleEndOfText: Set<LookaheadSet>,
        parseArgs: GrowArgs
    ): List<Pair<Transition, LookaheadSetPart>> = when {
        parseArgs.noLookahead -> transitions.map { Pair(it, LookaheadSetPart.ANY) }
        else -> transitions.mapNotNull {
            val m = matchedLookahead(
                it,
                runtimeContext.head.nextInputPositionAfterSkip,
                possibleEndOfText,
                runtimeContext.prev!!.runtimeState.runtimeLookaheadSet,
                parseArgs.allowEOTAfterSkip
            )
            when {
                m.first -> Pair(it, m.second)
                else -> null
            }
        }
    }

    /**
     * The transitions the same complete head could take if 'previous' were another member of its prefix-merged state
     * (formal proof §11.6, sec:merged): a rule position that has consumed the same symbols X0..X(p-1) over the same input
     * in the same context. The members are computed from the automaton only (see [staticMembers]), never from the GSS,
     * so the set does not depend on the order in which heads are processed. Only the own transitions are applied;
     * those of the members only compete with them in the preference rules (Def 55).
     */
    private fun siblingTransitions(
        runtimeContext: RuntimeContext
    ): List<Triple<Transition, LookaheadSetPart, RuntimeContext>> {
        val head = runtimeContext.head
        val previous = runtimeContext.prev ?: return emptyList()
        // the model has one context per node: the members are those of this context only (its pp), never of other
        // previous nodes of 'previous', which arrive in processing order (C1)
        val pp = runtimeContext.prevPrevState ?: return emptyList()
        return staticMembers(previous.state, pp).flatMap { memberState ->
            val member = GrowingNodeIndex(
                RuntimeState(memberState, previous.runtimeState.runtimeLookaheadSet),
                previous.startPosition, previous.nextInputPositionBeforeSkip, previous.nextInputPositionAfterSkip,
                previous.numNonSkipChildren, previous.childrenPriorities, previous.stateBelowPrevious, previous.listEmpty, previous.listLastEmpty,
                previous.pathText, previous.pathVersion
            )
            val ctx = RuntimeContext(head, member, runtimeContext.prevClass)
            val trs = head.runtimeState.transitionsComplete(memberState, pp)
            // a member is a candidate when it is statically possible: its static lookahead ĝ (fixed by the context below, RT read as
            // any token, Def fpref) looks at the next token. Not the transition's own guard: a pre-built automaton may have resolved
            // its RT already (allowed for a guard, not for ĝ), which would make the candidates depend on how the automaton was built
            trs.mapNotNull { tr ->
                val g = staticGuard(tr, ctx)
                if (this.graph.isLookingAtResolved(g, head.nextInputPositionAfterSkip)) Triple(tr, g, ctx) else null
            }
        }
    }

    private val _staticMembers = hashMapOf<Pair<ParserState, ParserState>, List<ParserState>>()

    /**
     * The other members of the prefix-merged state of [pState] in the context [ppState] (formal proof §11.6):
     * M1 = { (C,o,1) | body(C,o) starts with X0, C is left-corner reachable from an item expected in [ppState], |o| > 1 },
     * M(k+1) = { (A,o,k+1) | (A,o,k) in Mk, body(A,o)[k] = Xk, k+1 < |o| }; the members are Mp,
     * for each rule position of [pState] with consumed symbols X0..X(p-1). A list position is only a member of itself (c)(i).
     * A member is a member whether or not a GSS node exists for it; its own guards are checked with its transitions (C0).
     * Each member is given a state holding exactly its rule position; members already in [pState] are left out.
     */
    private fun staticMembers(pState: ParserState, ppState: ParserState): List<ParserState> = _staticMembers.getOrPut(Pair(pState, ppState)) {
        AutomatonBuildLock.withLock {
            // rules left-corner reachable from the items expected in ppState (reflexive)
            val lc = mutableSetOf<RuntimeRule>()
            val work = ArrayDeque<RuntimeRule>()
            ppState.rulePosition.forEach { q -> q.items.filter { it.isNonTerminal }.forEach { if (lc.add(it)) work.add(it) } }
            while (work.isNotEmpty()) {
                val r = work.removeFirst()
                r.rulePositionsAtStart.forEach { rp0 -> rp0.items.filter { it.isNonTerminal }.forEach { if (lc.add(it)) work.add(it) } }
            }
            val own = pState.rulePosition.toSet()
            val memberRps = pState.rulePosition.flatMap { rpP ->
                val rule = rpP.rule
                when {
                    rule.isListSimple || rule.isListSeparated || rule.isTerminal || rpP.isAtStart || rpP.isAtEnd -> emptyList()
                    else -> {
                        val x = bodyOf(rpP).subList(0, rpP.position)
                        lc.filter { it.isListSimple.not() && it.isListSeparated.not() }.flatMap { c ->
                            c.rulePositionsAtStart.mapNotNull { rp0 ->
                                val body = bodyOf(rp0)
                                when {
                                    body.size > x.size && body.subList(0, x.size) == x -> RulePositionRuntime(c, rp0.option, x.size)
                                    else -> null
                                }
                            }
                        }
                    }
                }
            }.filter { it !in own }.toSet()
            // a state holding exactly the member rule position (a function of the rule position alone, the same pre-built and on-demand),
            // not an ELR-merged state, so no rule position outside Mp takes part in the comparison
            memberRps.map { this.stateSet.fetchState(listOf(it)) ?: this.stateSet.createState(listOf(it)) }.filter { it != pState }.distinct()
        }
    }

    private fun bodyOf(rp: RulePositionRuntime): List<RuntimeRule> {
        val rule = rp.rule
        return when {
            rule.isChoice -> (rule.rhs as RuntimeRuleRhsChoice).options[rp.option.asIndex].rhsItems[0]
            else -> rule.rhsItems[0]
        }.map { it as RuntimeRule }
    }

    private val _consumedPrefixes = hashMapOf<net.akehurst.language.automaton.leftcorner.ParserState, Set<List<Any>>>()

    /**
     * The symbols each rule position of [state] has consumed (static, fixed by the automaton).
     * For a list the position inside the list rule is used, so positions of different list rules never compare equal.
     */
    private fun consumedPrefixes(state: net.akehurst.language.automaton.leftcorner.ParserState): Set<List<Any>> = _consumedPrefixes.getOrPut(state) {
        state.rulePosition.map { rp ->
            val rule = rp.rule
            when {
                rule.isListSimple || rule.isListSeparated || rule.isTerminal -> listOf(rule, rp.option, rp.position)
                else -> {
                    val items = when {
                        rule.isChoice -> (rule.rhs as RuntimeRuleRhsChoice).options[rp.option.asIndex].rhsItems[0]
                        else -> rule.rhsItems[0]
                    }
                    val pos = if (rp.isAtEnd) items.size else rp.position
                    items.subList(0, pos)
                }
            }
        }.toSet()
    }

    private fun precedenceSpineMatches(prOpt: RuntimePreferenceRule.RuntimePreferenceOption, to: RulePositionRuntime, runtimeContext: RuntimeContext): Boolean {
        val optSpineRev = prOpt.spine.reversed()
        return when {
            // W17d: a grammar is rejected statically (GRM-026); only a hand-built rule set reaches this
            optSpineRev.size > 2 -> error("A preference option spine of more than 2 rules is not supported: ${prOpt.spine.joinToString(separator = " <- ") { it.tag }}")
            to.option != prOpt.option -> false
            to.rule != optSpineRev.first() -> false
            optSpineRev.size > 1 && optSpineRev[1] != runtimeContext.prev!!.state.firstRule -> false
            else -> true
        }
    }

    /**
     * The preference options that apply to the transition [tr] (formal proof Def 55).
     * The transition is a candidate only when its static guard in this context (see [staticGuard]) meets the token at the position
     * (N = what the scanner finds in the input there, never the runtime lookahead, which depends on what was parsed before).
     * An option applies when its spine matches and
     *  (B) one of its operators is the token at the position and in the static guard, or
     *  (A) the transition is a GRAFT that completes the option's rule and the rule's body contains one of its operators.
     */
    /**
     * N of Def 55: the terminals that the scanner finds at [pos] by longest match, taken over the terminals the candidates can read
     * there (the union of their static [guards]; a guard that reads any token stands for every terminal of the grammar).
     * All terminals of the longest length are kept. It depends only on the input and the static guards, never on the runtime
     * lookahead or earlier parses. A terminal that is only the start of a longer token there (e.g. 'or' at the start of the
     * IDENTIFIER originalType, or '-' at the start of '->') is not in N.
     */
    private fun longestTokensAt(pos: Int, guards: List<LookaheadSetPart>): Set<RuntimeRule> {
        val terminals: Collection<RuntimeRule> = when {
            guards.any { it.matchANY } -> this.stateSet.usedTerminalRules
            else -> guards.flatMap { it.content }.toSet()
        }
        val lengths = terminals.mapNotNull { t ->
            when {
                t.isEmptyTerminal || t.isEmptyListTerminal || t.isEndOfText || t.rhs !is RuntimeRuleRhsTerminal -> null
                else -> this.graph.scanner.matchedLength(sentence, pos, t).let { if (it > 0) Pair(t, it) else null }
            }
        }
        val max = lengths.maxOfOrNull { it.second } ?: return emptySet()
        return lengths.filter { it.second == max }.map { it.first }.toSet()
    }

    private fun precedenceFor(precRules: RuntimePreferenceRule, to: List<RulePositionRuntime>, lh: LookaheadSetPart, runtimeContext: RuntimeContext, action: ParseAction, tr: Transition, n: Set<RuntimeRule>): List<RuntimePreferenceOption> {
        val pos = runtimeContext.head.nextInputPositionAfterSkip
        val g = staticGuard(tr, runtimeContext)
        val isCandidate = g.matchANY || (g.includesEOT && this.graph.scanner.isEnd(sentence, pos)) || g.content.any { n.contains(it) }
        if (isCandidate.not()) return emptyList()
        return precRules.options.filter { prOpt ->
            val matching = to.filter { precedenceSpineMatches(prOpt, it, runtimeContext) }
            when {
                matching.isEmpty() -> false
                prOpt.operators.any { (g.matchANY || g.content.contains(it)) && n.contains(it) } -> true // (B)
                ParseAction.GRAFT == action -> matching.any { rp -> rp.isAtEnd && prOpt.operators.any { op -> bodyTerminals(rp, precRules.contextRule).contains(op) } } // (A)
                else -> false
            }
        }
    }

    /**
     * The static guard of [tr] in the context of [ctx] (formal proof Def 55, the canonical guard with RT read as any token):
     * for a target that is not at its end, FIRST of the rest of the target;
     * for a target at its end, the follow of its rule where it is expected in the closure of the state below
     * (the previous for a HEIGHT, the previous of the previous for a GRAFT); what is above that is read as any token.
     * It depends only on the automaton states, not on the runtime lookahead, so it is the same for a pre-built and an on-demand automaton.
     */
    private val _staticGuard = hashMapOf<Triple<Transition, Any?, Any?>, LookaheadSetPart>()

    private fun staticGuard(tr: Transition, ctx: RuntimeContext): LookaheadSetPart {
        val q = ctx.prev?.state
        val p = ctx.prevPrevState
        return _staticGuard.getOrPut(Triple(tr, q, p)) {
            fun anyIfRT(l: LookaheadSetPart) = if (l.includesRT) LookaheadSetPart.ANY else l
            fun followIn(state: net.akehurst.language.automaton.leftcorner.ParserState?, rule: RuntimeRule): LookaheadSetPart {
                // [state] is null only for the previous of the start node, which a transition never grafts into (that is the GOAL action);
                // reading it as any token is the conservative (over-approximating) guard
                if (null == state) return LookaheadSetPart.ANY
                // follow of [rule] where it is expected in the closure of [state]; what is above [state] is read as any token
                val fol = hashMapOf<RulePositionRuntime, LookaheadSetPart>()
                val work = ArrayDeque<RulePositionRuntime>()
                state.rulePosition.forEach { fol[it] = LookaheadSetPart.ANY; work.add(it) }
                var result = LookaheadSetPart.EMPTY
                while (work.isNotEmpty()) {
                    val rp = work.removeFirst()
                    val f = fol[rp]!!
                    val followOfItem = rp.next().map { n -> AutomatonBuildLock.withLock { this.stateSet.firstOf.expectedAt(n, f) } }.fold(LookaheadSetPart.EMPTY) { x, y -> x.union(y) }
                    if (rp.items.contains(rule)) result = result.union(followOfItem)
                    rp.items.filter { it.isNonTerminal }.forEach { x ->
                        x.rulePositionsAtStart.forEach { rp0 ->
                            val old = fol[rp0]
                            val nw = old?.union(followOfItem) ?: followOfItem
                            if (old != nw) { fol[rp0] = nw; work.add(rp0) }
                        }
                    }
                }
                // the transition exists, so [rule] is expected in the closure of [state] and the result is not empty
                if (Debug.CHECK) check(result.isEmpty.not()) { "static guard: ${rule.tag} not expected in the closure of $state" }
                return if (result.isEmpty) LookaheadSetPart.ANY else result
            }
            tr.target.rulePosition.map { rpT ->
                when {
                    // the GOAL action ends the parse (end of text, or the end of an embedded text): no preference applies to it
                    ParseAction.GOAL == tr.action -> LookaheadSetPart.ANY
                    rpT.isAtEnd.not() -> anyIfRT(AutomatonBuildLock.withLock { this.stateSet.firstOf.expectedAt(rpT, LookaheadSetPart.RT) })
                    ParseAction.GRAFT == tr.action -> followIn(p, rpT.rule)
                    else -> followIn(q, rpT.rule)
                }
            }.fold(LookaheadSetPart.EMPTY) { a, b -> a.union(b) }
        }
    }


    /**
     * The follow of [rule] where it is expected in the closure of the single rule position [rp0];
     * RT in the result stands for the follow of [rp0]'s rule (what is below it on the stack).
     */
    private fun followInItem(rp0: RulePositionRuntime, rule: RuntimeRule): LookaheadSetPart {
        val key = Pair(rp0, rule)
        return this.stateSet.followInItemCache[key] ?: AutomatonBuildLock.withLock {
            this.stateSet.followInItemCache.getOrPut(key) { followInItemCalc(rp0, rule) }
        }
    }

    private fun followInItemCalc(rp0: RulePositionRuntime, rule: RuntimeRule): LookaheadSetPart {
        val fol = hashMapOf<RulePositionRuntime, LookaheadSetPart>()
        val work = ArrayDeque<RulePositionRuntime>()
        fol[rp0] = LookaheadSetPart.RT
        work.add(rp0)
        var result = LookaheadSetPart.EMPTY
        while (work.isNotEmpty()) {
            val rp = work.removeFirst()
            val f = fol[rp]!!
            val followOfItem = rp.next().map { n -> AutomatonBuildLock.withLock { this.stateSet.firstOf.expectedAt(n, f) } }.fold(LookaheadSetPart.EMPTY) { x, y -> x.union(y) }
            if (rp.items.contains(rule)) result = result.union(followOfItem)
            rp.items.filter { it.isNonTerminal }.forEach { x ->
                x.rulePositionsAtStart.forEach { rpS ->
                    val old = fol[rpS]
                    val nw = old?.union(followOfItem) ?: followOfItem
                    if (old != nw) {
                        fol[rpS] = nw; work.add(rpS)
                    }
                }
            }
        }
        return result
    }

    private val _bodyTerminals = hashMapOf<Pair<RulePositionRuntime, RuntimeRule>, Set<RuntimeRule>>()

    private fun bodyTerminals(rp: RulePositionRuntime, contextRule: RuntimeRule): Set<RuntimeRule> = _bodyTerminals.getOrPut(Pair(rp, contextRule)) { bodyTerminalsCalc(rp, contextRule) }

    private fun bodyTerminalsCalc(rp: RulePositionRuntime, contextRule: RuntimeRule): Set<RuntimeRule> {
        // ops(A,o) of formal proof Def 55: the terminals reachable from the option's body through non-terminals other than
        // the operands (the preference's context rule), e.g. EqualityOperator = '==' | '!=' (SysML), or the operator rules of AnsiC expressions.
        // The visited set makes the walk terminate; there is no depth bound.
        val rule = rp.rule
        val items: List<RuntimeRule> = when {
            rule.isChoice && rp.option.isChoiceOption -> (rule.rhsItems.getOrNull(rp.option.asIndex) ?: rule.rhsItems.flatten()).map { it as RuntimeRule }
            else -> rule.rhsItems.flatten().map { it as RuntimeRule }
        }
        val result = mutableSetOf<RuntimeRule>()
        val visited = mutableSetOf(rule, contextRule)
        fun walk(rs: List<RuntimeRule>) {
            for (r in rs) when {
                r.isTerminal -> result.add(r)
                visited.add(r) -> walk(r.rhsItems.flatten().map { it as RuntimeRule })
            }
        }
        walk(items)
        return result
    }

    private fun resolvePrecedence(
        transitions: List<Pair<Transition, LookaheadSetPart>>,
        runtimeContext: RuntimeContext
    ): List<Transition> {
        val precRules = this.stateSet.precedenceRulesFor(runtimeContext.head.state)
        return when {
            null == precRules -> when {
                // no preference rule: all transitions are kept, the tree is chosen when the alternatives meet (merge decision).
                // (Before 2026-11-21 GRAFT was preferred over HEIGHT here, which could drop a needed HEIGHT.)
                else -> transitions.map { it.first }
            }

            else -> {
                // include the transitions of sibling stacks, so the result does not depend on whether parser states are merged
                val own = transitions.map { Triple(it.first, it.second, runtimeContext) }
                val all = when {
                    transitions.isEmpty() -> own
                    else -> own + siblingTransitions(runtimeContext)
                }
                when {
                    2 > all.size -> transitions.map { it.first }
                    else -> {
                        // transitions that would go to the same state if parser states were merged act as one transition
                        val groups = all.groupBy { mergedTargetKey(it) }
                        val merged = groups.values.map { grp -> Triple(grp.first().first, grp.map { it.second }.reduce { acc, it -> acc.union(it) }, grp.first().third) to grp }
                        val keptMerged = resolvePrecedenceWith(precRules, merged.map { it.first }, merged.associate { it.first to it.second.flatMap { g -> g.first.target.rulePosition } }, merged.associate { it.first to it.second })
                        val kept = merged.filter { m -> keptMerged.any { it === m.first } }.flatMap { it.second }
                        kept.filter { it.third === runtimeContext }.map { it.first }
                    }
                }
            }
        }
    }

    /**
     * Key that is the same for transitions that would go to the same parser state if states were merged
     * (same action, same target position, same expected items; a target at the end of a rule is never merged).
     */
    private fun mergedTargetKey(t: Triple<Transition, LookaheadSetPart, RuntimeContext>): Any {
        val tgt = t.first.target.rulePosition
        return when {
            tgt.any { it.isAtEnd } -> t
            else -> Triple(t.first.action, tgt.map { it.position }.toSet(), tgt.flatMap { it.items }.toSet())
        }
    }

    private fun resolvePrecedenceWith(
        precRules: RuntimePreferenceRule,
        transitions: List<Triple<Transition, LookaheadSetPart, RuntimeContext>>,
        targetsOf: Map<Triple<Transition, LookaheadSetPart, RuntimeContext>, List<RulePositionRuntime>>,
        membersOf: Map<Triple<Transition, LookaheadSetPart, RuntimeContext>, List<Triple<Transition, LookaheadSetPart, RuntimeContext>>>
    ): List<Triple<Transition, LookaheadSetPart, RuntimeContext>> {
        // a group of transitions that would be one transition if the states were merged is matched by the union over
        // all its members (each with its own transition and context), so the result does not depend on the order in the group (C1)
        // N (Def 55): the tokens found at the position by longest match over what the candidates (with all their group members) can read there
        val allMembers = transitions.flatMap { t -> membersOf[t] ?: listOf(t) }
        val n = when {
            allMembers.isEmpty() -> emptySet()
            else -> longestTokensAt(allMembers.first().third.head.nextInputPositionAfterSkip, allMembers.map { (tr, _, ctx) -> staticGuard(tr, ctx) })
        }
        val precedence = transitions.flatMap { t ->
            val targets = targetsOf[t] ?: t.first.target.rulePosition
            val prec = (membersOf[t] ?: listOf(t)).flatMap { (tr, lh, ctx) -> precedenceFor(precRules, targets, lh, ctx, tr.action, tr, n) }.distinct()
            prec.map { Pair(t, it) }
        }
        return when {
            precedence.isEmpty() -> transitions
            else -> {
                val max = precedence.map { it.second.precedence }.maxOrNull() ?: 0
                val maxPrec = precedence.filter { max == it.second.precedence }
                val byTarget = maxPrec.groupBy { Pair(it.first.first.target.runtimeRules, it.second.associativity) }
                val assoc = byTarget.flatMap {
                    when (it.key.second) {
                        Assoc.NONE -> it.value
                        Assoc.LEFT -> when {
                            it.key.first[0].isList -> {
                                val grafts = it.value.filter { it.first.first.action == ParseAction.GRAFT }
                                val left = grafts.filter { it.first.first.target.rulePosition[0].isAtEnd.not() }
                                when (left.isEmpty()) {
                                    true -> grafts
                                    false -> left
                                }
                            }

                            else -> it.value.filter { it.first.first.action == ParseAction.GRAFT }
                        }

                        Assoc.RIGHT -> when {
                            it.key.first[0].isList -> {
                                val heights = it.value.filter { it.first.first.action == ParseAction.HEIGHT }
                                val right = heights.filter { it.first.first.target.rulePosition[0].isAtEnd.not() }
                                when (right.isEmpty()) {
                                    true -> heights
                                    false -> right
                                }
                            }

                            else -> it.value.filter { it.first.first.action == ParseAction.HEIGHT }
                        }
                    }
                }
                val sel = when (assoc.size) {
                    0 -> maxPrec.map { it.first }
                    else -> assoc.map { it.first }
                }
                // formal proof Def 55 (3): Sel together with every candidate that the preference rule does not cover,
                // i.e. whose target is a rule position of no option of the rule (with spine match); the rule decides only
                // among transitions into the options it names (for a list option: the positions of the list rule)
                val notCovered = transitions.filter { t ->
                    val targets = targetsOf[t] ?: t.first.target.rulePosition
                    precRules.options.none { prOpt -> (membersOf[t] ?: listOf(t)).any { m -> targets.any { rp -> precedenceSpineMatches(prOpt, rp, m.third) } } }
                }
                sel + notCovered.filter { u -> sel.none { it === u } }
            }
        }
    }

    fun growNonEmptyWidthForError(possibleEndOfText: Set<LookaheadSet>, growArgs: GrowArgs): Set<GrowingNodeIndex> {
        val lg = mutableSetOf<GrowingNodeIndex>()
        val currentStartPosition = this.graph.nextHeadNextInputPosition
        while (this.graph.hasNextHead && this.graph.nextHeadNextInputPosition <= currentStartPosition) {
            //while ((this.canGrow && this.graph.goals.isEmpty())) {
            //val nextToProcess = this.graph.nextToProcess()
            val head = this.graph.peekNextHead
            this.graph.startGrowing(head)
            _scPhase = head.nextInputPositionAfterSkip
            checkForTerminationRequest()
            // val grown = this.growNormal(nextToProcess, possibleEndOfText, growArgs)
            val grown = growHead(head, possibleEndOfText, growArgs)
            if (grown.not()) {
                lg.add(head)
                doNoTransitionsTaken(head)
            }
        }
        return lg
    }

    fun growHeightOrGraftForError(possibleEndOfText: Set<LookaheadSet>, growArgs: GrowArgs): Set<ParseGraph.Companion.ToProcessTriple> {
        val lg = mutableSetOf<ParseGraph.Companion.ToProcessTriple>()
        val currentStartPosition = this.graph.nextHeadNextInputPosition
        while (this.graph.hasNextHead && this.graph.nextHeadNextInputPosition <= currentStartPosition) {
            //while ((this.canGrow && this.graph.goals.isEmpty())) {
            //val nextToProcess = this.graph.nextToProcess()
            val head = this.graph.peekNextHead
            this.graph.startGrowing(head)
            _scPhase = head.nextInputPositionAfterSkip
            checkForTerminationRequest()
            //val grown = this.growNormal(nextToProcess, possibleEndOfText, growArgs)
            val grown = growHead(head, possibleEndOfText, growArgs)
            if (grown.not()) {
                lg.addAll(this.graph.peekTripleFor(head))
                doNoTransitionsTaken(head)
            }
        }
        return lg
    }

    private fun doNoTransitionsTaken(head: GrowingNodeIndex) {
        graph.dropStackWithHead(head)
        if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "Dropped stack with Head: $head" }
    }

    /**
     *  GOAL
     */
    private fun doGoal(
        head: GrowingNodeIndex, previous: GrowingNodeIndex?,
        transition: Transition, possibleEndOfText: Set<LookaheadSet>, growArgs: GrowArgs
    ): Boolean {
        return when {
            growArgs.nonEmptyWidthOnly -> false
            // heightGraftOnly includes goal so do it
            else -> {
                if (transition.runtimeGuard.execute(previous!!.numNonSkipChildren)) {
                    val runtimeLhs = head.runtimeState.runtimeLookaheadSet //FIXME: Use previous runtimeLookahead ?
                    val lhWithMatch = transition.lookaheadGuard.filter { lh -> //TODO: should always be only one I think!!
                        possibleEndOfText.any { eot ->
                            runtimeLhs.any { rt ->
                                this.graph.isLookingAt(lh.guardLookaheadSet, eot, rt, head.nextInputPositionAfterSkip)
                            }
                        }
                    }
                    // allowEOTAfterSkip: accept the real end of the text, see matchedLookahead
                    // (in an embedded parser possibleEndOfText is the outer lookahead, it does not contain the real end of text)
                    val atEnd = growArgs.allowEOTAfterSkip && this.graph.scanner.isEnd(sentence, head.nextInputPositionAfterSkip)
                    val hasLh = atEnd || lhWithMatch.isNotEmpty()//TODO: if(transition.lookaheadGuard.includesUP) {
                    if (growArgs.noLookahead || hasLh) {
                        if (growArgs.noPreference.not() && prefMarks.active && prefMarks.goalRefused(head)) return false
                        if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "For $head\n  taking: $transition" }
                        this.graph.growNextChild(
                            head = head,
                            previous = previous,
                            prevClass = null,
                            newParentState = transition.target,
                            newParentRuntimeLookaheadSet = runtimeLhs,
//                            buildSPPT = growArgs.buildTree
                        )
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
        }
    }

    /**
     * WIDTH
     * consumes input if
     *  - 'to' can be consumed from input &
     *  - lookahead matches
     *  will consume skip after 'to' is consumed,
     *  check for lookahead after consuming skip
     * return true is grown
     */
    private fun doWidth(
        head: GrowingNodeIndex, transition: Transition, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs
    ): Boolean {
        _lastDeferred = false
        // Use current/growing runtimeLookahead
        return when {
            parseArgs.heightGraftOnly -> false
            parseArgs.nonEmptyWidthOnly && (transition.target.firstRule.isEmptyTerminal || transition.target.firstRule.isEmptyListTerminal) -> false
            else -> {
                val l = this.graph.scanner.findOrTryCreateLeaf(sentence, head.nextInputPositionAfterSkip, transition.target.firstRule)
                if (null != l) {
                    val lh = widthGuard(transition, parseArgs)
                    val (known, skipData) = skipAfterLeafNow(lh, l, possibleEndOfText, parseArgs)
                    if (known) {
                        widthWithSkip(head, transition, l, skipData, possibleEndOfText, parseArgs)
                    } else {
                        // the end of the skip depends on the group follow of the head, final at the end of this position
                        _eopWidth.add(EopWidth(head, transition, l))
                        this.graph.hold(head)
                        _lastDeferred = true
                        true
                    }
                } else {
                    recordFailedWidthTo(parseArgs, head, transition)
                    false
                }
            }
        }
    }

    private fun widthGuard(transition: Transition, parseArgs: GrowArgs): LookaheadSet {
        val lh1 = transition.lookaheadGuard.map { it.guardLookaheadSet }.reduce { acc, e -> acc.union(this.stateSet, e) } //TODO:reduce to 1 in SM
        return when (parseArgs.allowEOTAfterSkip) {
            true -> lh1.union(this.stateSet, LookaheadSet.EOT)
            false -> lh1
        }
    }

    /**
     * The skip after the leaf [l] (formal proof §sec:embedmode, default mode): the longest skip whose next token can follow the leaf,
     * where what can follow is the group follow of the head (union over every path through every node with the head's
     * state, start and next position), not the runtime lookahead (which depends on earlier parses).
     * Returns (true, skip) when that is known now, (false, null) when it needs the group follow (see [doEndOfPositionWork]):
     * - no RT in the guard [lh]: the follow is in the head's items only, so the guard is the group follow;
     * - otherwise the longest skip with any follow is taken when its next token is in the follow within the head's items,
     *   which is in the group follow of every node of the group (proof Lemma glued (c)).
     */
    private fun skipAfterLeafNow(lh: LookaheadSet, l: SpptDataNode, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs): Pair<Boolean, TreeData?> {
        if (null == skipParser) return Pair(true, null)
        // an empty leaf must be pushed in this phase (it adds a node at this position); the skip before it already ended here
        // as the longest skip, so none follows it (skip regions concatenate, as for an empty embedded text)
        if (l.isEmptyMatch) {
            _lastSkipFailedAtPosition = null // no skip parse for this token
            return Pair(true, null)
        }
        val pos = l.nextInputPosition
        return if (lh.includesRT.not()) {
            val skipLh = if (lh.includesEOT) possibleEndOfText.map { eot -> createResolvedLookaheadSet(lh, eot, LookaheadSet.EMPTY) }.toSet() else setOf(lh)
            Pair(true, this.tryParseSkipUntilNone(skipLh, pos, parseArgs))
        } else {
            val longest = this.tryParseSkipUntilNone(setOf(LookaheadSet.ANY), pos, parseArgs)
            val e = longest?.root?.nextInputNoSkip ?: pos
            val inItems = possibleEndOfText.any { eot -> this.graph.isLookingAt(lh, eot, LookaheadSet.EMPTY, e) }
                    || (parseArgs.allowEOTAfterSkip && this.graph.scanner.isEnd(sentence, e))
            if (inItems) Pair(true, longest) else Pair(false, null)
        }
    }

    /** the group follow of [rule] read in [head]'s state (formal proof Def glued), with [RuntimeRuleSet.END_OF_TEXT] for the end of the text */
    private fun groupFollow(head: GrowingNodeIndex, rule: RuntimeRule, possibleEndOfText: Set<LookaheadSet>): Set<RuntimeRule> {
        val members = this.graph.incompleteGroupOf(head).ifEmpty { listOf(head) }
        val res = hashSetOf<RuntimeRule>()
        for (m in members) res.addAll(scFollowBelow(m, rule, possibleEndOfText))
        return res
    }

    private fun lookaheadSetFor(ss: ParserStateSet, rules: Set<RuntimeRule>, withEot: Boolean): LookaheadSet =
        ss.createLookaheadSet(false, withEot || rules.contains(RuntimeRuleSet.END_OF_TEXT), false, rules - RuntimeRuleSet.END_OF_TEXT)

    private fun widthWithSkip(
        head: GrowingNodeIndex, transition: Transition, l: SpptDataNode, skipData: TreeData?, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs
    ): Boolean {
        val lh1 = transition.lookaheadGuard.map { it.guardLookaheadSet }.reduce { acc, e -> acc.union(this.stateSet, e) }
        val runtimeLhs = head.runtimeState.runtimeLookaheadSet
        // skip required after the leaf: rejected here when the conflict is within the head's state, otherwise when the leaf is grown
        val skipFailed = (skipCheckDeferred && null == skipData && l.isEmptyMatch.not()
                && skipRequiredFailsInState(head, transition.target.firstRule, l.startPosition, l.nextInputPosition - l.startPosition))
        return if (skipFailed.not() || l.isEmptyMatch) { //TODO: check for isEmptyMatch feels like a hack!
            val nextInputPositionAfterSkip = skipData?.root?.nextInputNoSkip ?: l.nextInputPosition
            // allowEOTAfterSkip: accept the real end of the text, see matchedLookahead
            val atEnd = parseArgs.allowEOTAfterSkip && this.graph.scanner.isEnd(sentence, nextInputPositionAfterSkip)
            val hasLh = atEnd || possibleEndOfText.any { eot ->
                runtimeLhs.any { rt ->
                    this.graph.isLookingAt(lh1, eot, rt, nextInputPositionAfterSkip)
                }
            }
            if (parseArgs.noLookahead || hasLh) {
                val startPosition = l.startPosition
                val nextInputPosition = l.nextInputPosition //TODO: should just be/pass nextInputPositionAfterSkip ?
                if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "For $head\n  taking: $transition" }
                if (skipCheckDeferred && null == skipData && l.isEmptyMatch.not()) _scPending.add(Triple(transition.target, startPosition, nextInputPosition))
                this.graph.pushToStackOf(head, transition.target, setOf(LookaheadSet.EMPTY), startPosition, nextInputPosition, skipData)
            } else if ((trackViability || graph.relaxedAt >= 0) && relaxedWidth(head, transition, l, possibleEndOfText, parseArgs)) {
                true
            } else {
                // use the failure position of the skip parse done for this token,
                // not whatever skip parse ran last (which differs when the skip result came from the cache)
                val pos = _lastSkipFailedAtPosition ?: nextInputPositionAfterSkip
                recordFailedWidthLH(parseArgs, head, pos, transition, runtimeLhs, possibleEndOfText)
                false
            }
        } else {
            recordFailedExpectedSkipAfter(parseArgs, head, l, transition)
            false
        }
    }

    // ---- work held back until every head at a position has been grown (formal proof §sec:embedmode, default mode) ----
    // TODO #74 other modes for the end of embedded texts and skip regions (every length; longest, any follow)
    private class EopWidth(val head: GrowingNodeIndex, val transition: Transition, val leaf: SpptDataNode)
    private class EopEmbed(val head: GrowingNodeIndex, val transition: Transition)

    private var _lastDeferred = false
    private val _eopWidth = mutableListOf<EopWidth>()
    private val _eopEmbed = mutableListOf<EopEmbed>()

    /**
     * Called when every head at the current position has been grown, so the group follows of the nodes at this position are final
     * (their previous links are added only in this phase, those below them in earlier phases). The skip ends and embedded ends held back
     * at this position are chosen now. They create nodes only after this position (an embedded text is not empty).
     */
    private fun doEndOfPositionWork(possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs) {
        if (_eopWidth.isEmpty() && _eopEmbed.isEmpty()) return
        val widths = _eopWidth.toList(); _eopWidth.clear()
        val embeds = _eopEmbed.toList(); _eopEmbed.clear()
        for (w in widths) {
            val t = w.transition.target.firstRule
            val g = groupFollow(w.head, t, possibleEndOfText)
            val skipLh = lookaheadSetFor(this.stateSet, g, parseArgs.allowEOTAfterSkip)
            val skipData = this.tryParseSkipUntilNone(setOf(skipLh), w.leaf.nextInputPosition, parseArgs)
            widthWithSkip(w.head, w.transition, w.leaf, skipData, possibleEndOfText, parseArgs)
        }
        for (e in embeds) doEmbeddedNow(e.head, e.transition, possibleEndOfText, parseArgs)
        // the holds end after every push, so a head is dropped only when nothing was pushed onto it
        for (w in widths) this.graph.release(w.head)
        for (e in embeds) this.graph.release(e.head)
        if (skipCheckDeferred.not() && _scPending.isEmpty()) {
            val p = _scPhase
            val old = _scRemovedAt.keys.filter { it < p }
            old.forEach { ph -> _scRemovedAt.remove(ph)!!.forEach { _scRemoved.remove(it) } }
        }
    }

    /**
     * Error recovery (formal proof Def relaxed): the WIDTH leaf [l] failed only its guard check at its end.
     * Its end is the position after the skip that follows it, parsed without an end-of-skip lookahead
     * (the skip parse with the guard as its end lookahead fails as well when the guard fails).
     * Records that end as viable, and at [ParseGraph.relaxedAt] (where every check counts as passed) takes the WIDTH.
     */
    private fun relaxedWidth(head: GrowingNodeIndex, transition: Transition, l: SpptDataNode, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs): Boolean {
        val runtimeLhs = head.runtimeState.runtimeLookaheadSet
        val (skipData, skipFailed) = parseSkipIfAny(head.nextInputPositionAfterSkip, l.nextInputPosition, runtimeLhs, LookaheadSet.ANY, possibleEndOfText, parseArgs)
        if (skipFailed && l.isEmptyMatch.not()) return false
        val end = skipData?.root?.nextInputNoSkip ?: l.nextInputPosition
        if (trackViability) viable(end)
        return if (end == graph.relaxedAt) {
            this.graph.pushToStackOf(head, transition.target, setOf(LookaheadSet.EMPTY), l.startPosition, l.nextInputPosition, skipData)
        } else {
            false
        }
    }

    // Use previous runtimeLookahead
    private fun doHeight(
        head: GrowingNodeIndex, previous: GrowingNodeIndex?, transition: Transition, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs
    ): Boolean {
        return when {
            parseArgs.nonEmptyWidthOnly -> false
            else -> {
                //FIXME: we already know lookahead is matched because it was tested during resolveTransitionAmbiguity !
                val runtimeLhs = previous!!.runtimeState.runtimeLookaheadSet
                val lhWithMatch = transition.lookaheadGuard.flatMap { lh ->
                    possibleEndOfText.flatMap { eot ->
                        runtimeLhs.mapNotNull { rt ->
                            // allowEOTAfterSkip: accept the real end of the text, see matchedLookahead
                            val atEnd = parseArgs.allowEOTAfterSkip && this.graph.scanner.isEnd(sentence, head.nextInputPositionAfterSkip)
                            val b = atEnd || this.graph.isLookingAt(lh.guardLookaheadSet, eot, rt, head.nextInputPositionAfterSkip) //TODO: if(transition.lookaheadGuard.includesUP) {
                            if (b) Triple(eot, rt, lh.upLookaheadSet) else null
                        }
                    }
                }
                // val hasLh = lhWithMatch.isNotEmpty()
                val hasLh = true // transitions lookahead already checked in resolveTransitionAmbiguity
                return if (parseArgs.noLookahead || hasLh) { //TODO: don't resolve EOT
                    val newRuntimeLhs = if (parseArgs.noLookahead) {
                        transition.lookaheadGuard.flatMap { lh ->
                            val up = lh.upLookaheadSet
                            possibleEndOfText.flatMap { eot ->
                                runtimeLhs.map { rt ->
                                    if (up.includesRT || up.includesEOT) {
                                        //this.stateSet.createWithParent(up, rt)
                                        createResolvedLookaheadSet(up, eot, rt)
                                    } else {
                                        up
                                    }
                                }
                            }
                        }.toSet()
                    } else {
                        lhWithMatch.map { t ->
                            val eot = t.first
                            val rt = t.second
                            val up = t.third
                            if (up.includesRT || up.includesEOT) {
                                //this.stateSet.createWithParent(up, rt)
                                createResolvedLookaheadSet(up, eot, rt)
                            } else {
                                up
                            }
                        }.toSet()
                    }
                    val prefMark = if (parseArgs.noPreference || prefMarks.active.not()) null else prefMarks.height(head, transition.target)
                    if (PreferenceMarks.REFUSED === prefMark) return false
                    if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "For $head\n  taking: $transition" }
                    this.graph.createWithFirstChild(
                        head = head,
                        previous = previous,
                        parentState = transition.target,
                        parentRuntimeLookaheadSet = newRuntimeLhs,
                        prefMark = prefMark,
//                         buildSPPT = parseArgs.buildTree
                    )
                } else {
                    recordFailedHeightLh(parseArgs, head, transition, runtimeLhs, possibleEndOfText)
                    false
                }
            }
        }
    }

    // Use previous runtimeLookahead
    private fun doGraft(
        head: GrowingNodeIndex, previous: GrowingNodeIndex?, prevClass: PrevClass<GrowingNodeIndex>?,
        transition: Transition, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs
    ): Boolean {
        return when {
            parseArgs.nonEmptyWidthOnly -> false
            else -> {
                if (transition.runtimeGuard.execute(previous!!.numNonSkipChildren)) {
                    val runtimeLhs = previous.runtimeState.runtimeLookaheadSet
                    val lhWithMatch = matchedLookahead(transition, head.nextInputPositionAfterSkip, possibleEndOfText, runtimeLhs, parseArgs.allowEOTAfterSkip)
                    val hasLh = lhWithMatch.first//isNotEmpty()//TODO: if(transition.lookaheadGuard.includesUP) {
                    if (parseArgs.noLookahead || hasLh) {
                        val prefMark = if (parseArgs.noPreference || prefMarks.active.not()) null else prefMarks.graft(previous, head, transition.target)
                        if (PreferenceMarks.REFUSED === prefMark) return false
                        if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "For $head\n  taking: $transition" }
                        this.graph.growNextChild(
                            head = head,
                            previous = previous,
                            prevClass = prevClass,
                            newParentState = transition.target,
                            newParentRuntimeLookaheadSet = runtimeLhs,
                            prefMark = prefMark,
//                            buildSPPT = parseArgs.buildTree
                        )
                    } else {
                        recordFailedGraftLH(parseArgs, head, transition, runtimeLhs, possibleEndOfText)
                        false
                    }
                } else {
                    recordFailedGraftRTG(parseArgs, head, transition, previous.numNonSkipChildren)
                    false
                }
            }
        }
    }

    /**
     * return pair containing TreeData of skip and bool indicating if skip has failed
     * sometimes skip is required, but there is none!
     */
    fun parseSkipIfAny(
        lastTokenStart: Int,
        atPosition: Int,
        runtimeLhs: Set<LookaheadSet>,
        lhs: LookaheadSet,
        possibleEndOfText: Set<LookaheadSet>,
        parseArgs: GrowArgs
    ): Pair<TreeData?, Boolean> {

        return if (null == skipParser) {
            //this is a skipParser, so no skipData
            Pair(null, false)
        } else {
            val skipLh = if (lhs.includesEOT || lhs.includesRT) {
                //possibleEndOfText.map { eot -> this.stateSet.createWithParent(lh, eot) }.toSet()
                runtimeLhs.flatMap { rt -> possibleEndOfText.map { eot -> createResolvedLookaheadSet(lhs, eot, rt) } }.toSet()
            } else {
                setOf(lhs)
            }

            // whether a skip is required after the last token is not decided here but on the GSS, see gluedMembers.
            // OPEN ISSUE (2026-11-04): the check cannot tell 'keyid' (skip wanted between keyword and ID) from Xml '>' then
            // CHARDATA "[^<]+" (no skip wanted); both look the same from the terminals. For now the grammar option
            // '#skipRequiredBetweenTokens: false' turns the check off per grammar. A finer, per-terminal setting may be needed.
            val skipData = this.tryParseSkipUntilNone(skipLh, atPosition, parseArgs)
            Pair(skipData, false)
        }
    }

    /**
     * Used when streaming, to keep memory flat: forget cached skip results and scanned leaves before [position],
     * the smallest next input position of any head. No new leaf can start or end before it, so they are not used again
     * (and if they are, e.g. for error messages, they are just computed again).
     */
    internal fun dropCachesBefore(position: Int) {
        _scFollowBelow.clear()
        this._skip_cache.keys.removeAll { it.first < position }
        this._skipLongest.keys.removeAll { it < position }
        this._skip_failedAt_cache.keys.removeAll { it.first < position }
        when (val sc = this.graph.scanner) {
            is ScannerOnDemand -> sc.dropLeavesBefore(position)
            is ScannerClassic -> sc.dropLeavesBefore(position)
        }
        this.skipParser?.dropCachesBefore(position)
    }

    private fun tryParseSkipUntilNone(possibleEndOfSkip: Set<LookaheadSet>, startPosition: Int, growArgs: GrowArgs, exact: Boolean = false): TreeData? {
        val slh = when (growArgs.allowEOTAfterSkip) {
            true -> possibleEndOfSkip + LookaheadSet.EOT
            false -> possibleEndOfSkip
        }
        // the skip parser's failure reasons feed expected terminals and messages: the initial skip (whose reasons start() returns),
        // expectedAt (allowEOTAfterSkip) and error recovery (noPreference) keep the exact skip parse
        if (skipLeavesOnly && exact.not() && growArgs.allowEOTAfterSkip.not() && growArgs.noPreference.not()) {
            val r = skipLeavesOnlyFor(slh, startPosition, growArgs)
            if (null != r) {
                _lastSkipFailedAtPosition = r.second
                return r.first
            }
        }
        return if (this.cacheSkip) {
            val key = Pair(startPosition, slh)
            if (_skip_cache.containsKey(key)) {
                // can cache null as a valid result
                _lastSkipFailedAtPosition = _skip_failedAt_cache[key]
                _skip_cache[key]
            } else {
                val skipData = when (skipParser) { //TODO: raise test to outer level
                    null -> {
                        _lastSkipFailedAtPosition = null
                        null
                    }
                    else -> tryParseSkip(slh, startPosition, growArgs)
                }
                _skip_cache[key] = skipData
                _skip_failedAt_cache[key] = _lastSkipFailedAtPosition
                skipData
            }
        } else {
            when (skipParser) {
                null -> {
                    _lastSkipFailedAtPosition = null
                    null
                }
                else -> tryParseSkip(slh, startPosition, growArgs)
            }
        }
    }

    private fun tryParseSkip(
        possibleEndOfSkip: Set<LookaheadSet>,
        startPosition: Int,
        growArgs: GrowArgs
    ): TreeData? {//, lh:Set<RuntimeRule>): List<SPPTNode> {
        if (Debug.OUTPUT_RUNTIME) println("*** Start skip Parser")
        skipParser!!.reset()
        skipParser.start(startPosition, possibleEndOfSkip, growArgs)
        do {
            skipParser.grow3(possibleEndOfSkip, growArgs)
        } while (skipParser.graph.canGrow && (skipParser.graph.goals.isEmpty() || skipParser.graph.goalMatchedAll.not()))
        //TODO: get longest skip match
        if (Debug.OUTPUT_RUNTIME) println("*** End skip Parser")
        _lastSkipFailedAtPosition = skipParser.failedReasons.keys.maxOrNull()
        return when {
            skipParser.graph.goals.isEmpty() -> null
            // the skip parse is an inner parse: a goal without a repetition-free tree is no result (Theorem exact (b))
            skipParser.graph.keywordReadOut(anyGoal = true).not() -> null
            else -> skipParser.graph.treeData.complete
        }
    }

    // EMBED is held back to the end of the position, see doEndOfPositionWork
    internal fun doEmbedded(
        head: GrowingNodeIndex, transition: Transition, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs
    ): Boolean {
        _lastDeferred = false
        return when {
            parseArgs.heightGraftOnly -> false
            else -> {
                // the empty end (proof §sec:embedmode, empty embedded text) needs no follow: it is taken now, in this phase
                val empty = doEmbeddedEmpty(head, transition, parseArgs)
                // the non-empty ends need the group follow of the head, final at the end of this position
                _eopEmbed.add(EopEmbed(head, transition))
                this.graph.hold(head)
                _lastDeferred = empty.not()
                true
            }
        }
    }

    private fun embeddedParserFor(transition: Transition): Pair<RuntimeParserAgl, ParserStateSet> {
        val embeddedRhs = transition.target.runtimeRules.first().rhs as RuntimeRuleRhsEmbedded // should only ever be one
        val embeddedRuntimeRuleSet = embeddedRhs.embeddedRuntimeRuleSet
        val embeddedStartRule = embeddedRhs.embeddedStartRule
        val embeddedStateSet = embeddedRuntimeRuleSet.fetchStateSetFor(embeddedStartRule.tag, this.stateSet.automatonKind)
        val embeddedSkipStateSet = embeddedRuntimeRuleSet.skipParserStateSet
        return Pair(RuntimeParserAgl(sentence, false, embeddedStateSet, embeddedSkipStateSet, this.cacheSkip, embeddedStartRule, this.scanner, _issues), embeddedStateSet)
    }

    /**
     * The empty embedded text at the head's position, if the embedded goal derives it: the inner forest of the goal at that position
     * does not depend on the end set (proof Lemma inner), so it is parsed with any end, for the inner phase at that position only.
     * The leaf is pushed now and joins this position like an empty step.
     */
    private fun doEmbeddedEmpty(head: GrowingNodeIndex, transition: Transition, parseArgs: GrowArgs): Boolean {
        val (embeddedParser, _) = embeddedParserFor(transition)
        val startPosition = head.nextInputPositionAfterSkip
        val anyEnd = setOf(LookaheadSet.ANY)
        embeddedParser.start(startPosition, anyEnd, parseArgs)
        while (embeddedParser.graph.canGrow && embeddedParser.graph.nextHeadNextInputPosition <= startPosition) {
            embeddedParser.grow3(anyEnd, parseArgs)
        }
        val match = embeddedParser.graph.treeData.complete
        // the inner result is the inner core's result: accepted only with a repetition-free tree (Theorem exact (b))
        return if (match.root?.nextInputPosition == startPosition && embeddedParser.graph.goals.isNotEmpty() && embeddedParser.graph.keywordReadOut()) {
            this.graph.pushEmbeddedToStackOf(head, transition.target, head.runtimeState.runtimeLookaheadSet, startPosition, startPosition, match, null)
        } else {
            false
        }
    }

    /**
     * EMBED from [head] (formal proof §sec:embedmode, default mode): the embedded text takes the longest end whose next token
     * can follow the embedded rule, i.e. is in its group follow G_E or starts outer skip; the skip after it ends on G_E.
     * Called when the group follow of [head] is final.
     */
    private fun doEmbeddedNow(
        head: GrowingNodeIndex, transition: Transition, possibleEndOfText: Set<LookaheadSet>, parseArgs: GrowArgs
    ): Boolean {
        val (embeddedParser, embeddedStateSet) = embeddedParserFor(transition)
        val skipTerms = this.skipStateSet?.firstTerminals ?: emptySet()
        val gE = groupFollow(head, transition.target.firstRule, possibleEndOfText)
        val withEot = parseArgs.allowEOTAfterSkip
        val embeddedEOT = setOf(lookaheadSetFor(embeddedStateSet, gE + skipTerms, withEot))
        val startPosition = head.nextInputPositionAfterSkip
        embeddedParser.start(startPosition, embeddedEOT, parseArgs)
        do {
            embeddedParser.grow3(embeddedEOT, parseArgs)
        } while (embeddedParser.graph.canGrow && (embeddedParser.graph.goals.isEmpty() || embeddedParser.graph.goalMatchedAll.not()))
        val match = embeddedParser.graph.treeData.complete
        // the inner result is the inner core's result: the longest end whose root has a repetition-free tree (Theorem exact (b))
        val accepted = null != match.root && embeddedParser.graph.keywordReadOut(anyGoal = true)
        val ni = if (accepted) match.root?.nextInputPosition else null
        return if (null != ni && ni > startPosition) {
            // for expectedAt (allowEOTAfterSkip): the embedded text could also continue,
            // keep what the embedded parser expected, at the position it expected it
            if (parseArgs.allowEOTAfterSkip) {
                recordSucceededEmbeddedExpectations(parseArgs, head, transition, embeddedParser.failedReasons)
            }
            val skipLh = setOf(lookaheadSetFor(this.stateSet, gE, withEot))
            val skipData = this.tryParseSkipUntilNone(skipLh, ni, parseArgs)
            if (Debug.OUTPUT_RUNTIME) Debug.debug(Debug.IndentDelta.NONE) { "For $head\n  taking: $transition" }
            this.graph.pushEmbeddedToStackOf(head, transition.target, head.runtimeState.runtimeLookaheadSet, startPosition, ni, match, skipData)
        } else {
            // could not parse a non-empty embedded text (the empty one is taken in doEmbeddedEmpty)
            recordFailedEmbedded(parseArgs, head, transition, embeddedParser.failedReasons)
            false
        }
    }

    private fun ambiguity(runtimeContext: RuntimeContext, trans: Collection<Transition>, possibleEndOfText: Set<LookaheadSet>) {
        val from = runtimeContext.head.runtimeState.state.runtimeRules.joinToString(separator = ",") { it.tag }
        val ambigStr = trans.map { tr ->
            val lh: LookaheadSetPart = tr.lookaheadGuard.map { it.guardLookaheadSet.part }.fold(LookaheadSetPart.EMPTY) { acc, it -> acc.union(it) }
            val eot = possibleEndOfText.map { it.part }.fold(LookaheadSetPart.EMPTY) { acc, it -> acc.union(it) }
            val rt: LookaheadSetPart = runtimeContext.head.runtimeState.runtimeLookaheadSet.map { it.part }.fold(LookaheadSetPart.EMPTY) { acc, it -> acc.union(it) }
            val lhr = lh.resolve(eot, rt).fullContent
            val spine = when (tr.action) {
                ParseAction.GOAL -> ""
                ParseAction.GRAFT -> "${runtimeContext.prevPrevState!!.firstRule.tag} <- "
                ParseAction.HEIGHT -> "${runtimeContext.prev!!.state.firstRule.tag} <-- "
                ParseAction.WIDTH -> ""
                ParseAction.EMBED -> ""
            }

            "$spine${tr.target.rulePosition.map { "(${it.rule.tag},${it.option})" }} on ${lhr.map { it.tag }}"
        }
        val ambigOn = trans.map { it.action }.toSet()
        val ambigOnStr = ambigOn.joinToString(separator = "/") { "$it" }
        val into = when (ambigStr.size) {
            1 -> ambigStr.first()
            else -> ambigStr.joinToString(prefix = "\n    ", separator = "\n    ", postfix = "\n") { it }
        }
        val loc = sentence.locationFor(runtimeContext.head.nextInputPositionAfterSkip, 1)
        _issues.raise(LanguageIssueKind.WARNING, LanguageProcessorPhase.GRAMMAR, loc, ParserIssues.PRS_006_AMBIGUITY, "Ambiguity in parse (on $ambigOnStr):\n  ($from) into $into", data = ambigOn)
    }

    private fun failedReasonsClear(beforePosition: Int) {
        val rmv = failedReasons.keys.filter { it < beforePosition }
        rmv.forEach {
            failedReasons.remove(it)
        }
    }

    private fun failedReasonsAdd(fr: FailedParseReason) {
        val l = failedReasons[fr.failedAtPosition]
        if (null == l) {
            failedReasons[fr.failedAtPosition] = mutableListOf(fr)
        } else {
            l.add(fr)
        }
    }

    private fun recordFailedExpectedSkipAfter(parseArgs: GrowArgs, head: GrowingNodeIndex, nextLeaf: SpptDataNode, transition: Transition) {
        if (parseArgs.reportErrors) {
            val failedAtPosition = nextLeaf.nextInputNoSkip
            val gssSnapshot = when {
                parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                else -> emptyMap()
            }
            val skipTerms = skipStateSet?.firstTerminals ?: emptySet()
            failedReasonsAdd(FailedParseExpectedSkipAfter(this.isSkipParser, failedAtPosition, head, transition, gssSnapshot, skipTerms))
        }
    }

    private fun recordFailedSkipRequired(parseArgs: GrowArgs, leaf: GrowingNodeIndex, previous: GrowingNodeIndex) {
        if (parseArgs.reportErrors) {
            // the WIDTH transition from [previous] that read [leaf]
            val pps = this.graph.previousOf(previous)
            val trs = if (pps.isEmpty()) previous.runtimeState.transitionsGoal(stateSet.startState) else pps.flatMap { previous.runtimeState.transitionsInComplete(it.state) }
            val tr = trs.firstOrNull { it.action == ParseAction.WIDTH && it.target == leaf.state }
            if (null != tr) recordFailedExpectedSkipAfter(parseArgs, previous, leaf.complete, tr)
        }
    }

    private fun recordFailedWidthTo(parseArgs: GrowArgs, head: GrowingNodeIndex, transition: Transition) {
        if (parseArgs.reportErrors) {
            val failedAtPosition = head.nextInputPositionAfterSkip
            val gssSnapshot = when {
                parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                else -> emptyMap()
            }
            failedReasonsAdd(FailedParseReasonWidthTo(this.isSkipParser, failedAtPosition, head, transition, gssSnapshot))
        }
    }

    private fun recordFailedWidthLH(
        parseArgs: GrowArgs,
        head: GrowingNodeIndex,
        failedAtPosition: Int,
        transition: Transition,
        runtimeLhs: Set<LookaheadSet>,
        possibleEndOfText: Set<LookaheadSet>
    ) {
        if (parseArgs.reportErrors) {
            val gssSnapshot = when {
                parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                else -> emptyMap()
            }
            failedReasonsAdd(FailedParseReasonLookahead(this.isSkipParser, failedAtPosition, head, transition, gssSnapshot, runtimeLhs, possibleEndOfText, this.stateSet))
        }
    }

    /**
     * the embedded parse succeeded, but (for expectedAt) what it expected at its furthest position is also expected,
     * recorded at that position, so it is kept together with the failures of this parser at the same position
     */
    private fun recordSucceededEmbeddedExpectations(parseArgs: GrowArgs, head: GrowingNodeIndex, transition: Transition, failedEmbeddedReasons: Map<Int, MutableList<FailedParseReason>>) {
        if (parseArgs.reportErrors) {
            val pos = failedEmbeddedReasons.keys.maxOrNull()
            if (null != pos) {
                val gssSnapshot = when {
                    parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                    else -> emptyMap()
                }
                failedReasonsAdd(FailedParseReasonEmbedded(this.isSkipParser, pos, head, transition, gssSnapshot, failedEmbeddedReasons[pos]!!, this.stateSet))
            }
        }
    }

    private fun recordFailedEmbedded(parseArgs: GrowArgs, head: GrowingNodeIndex, transition: Transition, failedEmbeddedReasons: Map<Int, MutableList<FailedParseReason>>) {
        if (parseArgs.reportErrors) {
            val failedAtPosition = head.nextInputPositionAfterSkip
            val gssSnapshot = when {
                parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                else -> emptyMap()
            }
            // embedded parser may not have recorded any reasons
            val fr = failedEmbeddedReasons.keys.maxOrNull()?.let { failedEmbeddedReasons[it] } ?: emptyList()
            failedReasonsAdd(FailedParseReasonEmbedded(this.isSkipParser, failedAtPosition, head, transition, gssSnapshot, fr, this.stateSet))
        }
    }

    private fun recordFailedHeightLh(parseArgs: GrowArgs, head: GrowingNodeIndex, transition: Transition, runtimeLhs: Set<LookaheadSet>, possibleEndOfText: Set<LookaheadSet>) {
        if (parseArgs.reportErrors) {
            val failedAtPosition = head.nextInputPositionAfterSkip
            val gssSnapshot = when {
                parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                else -> emptyMap()
            }
            failedReasonsAdd(FailedParseReasonLookahead(this.isSkipParser, failedAtPosition, head, transition, gssSnapshot, runtimeLhs, possibleEndOfText, this.stateSet))
        }
    }

    private fun recordFailedGraftRTG(parseArgs: GrowArgs, head: GrowingNodeIndex, transition: Transition, prevNumNonSkipChildren: Int) {
        if (parseArgs.reportErrors) {
            val failedAtPosition = head.nextInputPositionAfterSkip
            val gssSnapshot = when {
                parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                else -> emptyMap()
            }
            failedReasonsAdd(FailedParseReasonGraftRTG(this.isSkipParser, failedAtPosition, head, transition, gssSnapshot, prevNumNonSkipChildren))
        }
    }

    private fun recordFailedGraftLH(parseArgs: GrowArgs, head: GrowingNodeIndex, transition: Transition, runtimeLhs: Set<LookaheadSet>, possibleEndOfText: Set<LookaheadSet>) {
        if (parseArgs.reportErrors) {
            val failedAtPosition = head.nextInputPositionAfterSkip
            val gssSnapshot = when {
                parseArgs.snapshoGss -> this.graph._gss.snapshotFor(head) ?: emptyMap()
                else -> emptyMap()
            }
            failedReasonsAdd(FailedParseReasonLookahead(this.isSkipParser, failedAtPosition, head, transition, gssSnapshot, runtimeLhs, possibleEndOfText, this.stateSet))
        }
    }
}