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

package net.akehurst.language.agl.runtime.graph

import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RulePositionRuntime
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsChoice
import net.akehurst.language.agl.util.Debug
import net.akehurst.language.automaton.leftcorner.LookaheadSet
import net.akehurst.language.automaton.leftcorner.LookaheadSetPart
import net.akehurst.language.automaton.leftcorner.ResolvedLookaheadMemo
import net.akehurst.language.automaton.leftcorner.ParserState
import net.akehurst.kotlinx.collections.binaryHeap
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.scanner.common.ScannerClassic
import net.akehurst.language.scanner.common.ScannerOnDemand
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.api.TreeData
import net.akehurst.language.sppt.treedata.TreeDataGrowing
import net.akehurst.language.sppt.treedata.ChildChain
import net.akehurst.language.sppt.treedata.compareGrowingAlternatives
import net.akehurst.language.sppt.treedata.listKindOf
import net.akehurst.language.sppt.treedata.sameTreeNode
import net.akehurst.language.sppt.treedata.TreeDataComplete2
import net.akehurst.language.sppt.treedata.CompleteTreeDataNode
import net.akehurst.language.parser.api.OptionNum
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsTerminal
import net.akehurst.language.scanner.api.MatchableKind
import net.akehurst.language.scanner.api.Matchable
import net.akehurst.language.regex.agl.regexMatcher

internal class ParseGraph(
    val sentence: Sentence,
    val scanner: Scanner,
    val stateSetNumber: Int,
    /** (own rule set number, canonical rule set number) when the parsed rule set shares a canonical rule set: both number the terminals of one grammar */
    private val ruleSetAlias: Pair<Int, Int>? = null,
    /** the read-out checks that the root has a repetition-free tree (see AutomatonCore.checksRepetitionFree) */
    private val checksRepetitionFree: Boolean = false,
    /**
     * Later line wins (formal definition Def refused, PF4): the rank of an alternative (option) of a choice node in the preference
     * block of the choice rule, null when no line names it. A ranked alternative comes before an unranked one, a later line before an
     * earlier one; otherwise the option order decides.
     */
    private val choiceOptionRank: ((RuntimeRule, OptionNum) -> Int?)? = null
) {

    companion object {
        /** bound on the depth of [compareSelectedTrees]: a same-span repetition gives no order */
        private const val MAX_SELECTED_TREE_DEPTH = 64

        data class ToProcessPrevious(
            val previous: GrowingNodeIndex?,
            val remainingHeads: Set<GrowingNodeIndex>
        )

        data class NextToProcess(
            val growingNode: GrowingNodeIndex,
            val previous: List<ToProcessPrevious>
        ) {
            //no need for overhead of a Set, previous is a Set so should be no duplicates
            val triples: List<ToProcessTriple>
                get() = when {
                    previous.isEmpty() -> listOf(ToProcessTriple(growingNode, null, null))
                    else -> previous.flatMap { prv ->
                        if (prv.remainingHeads.isEmpty()) {
                            listOf(ToProcessTriple(growingNode, prv.previous, null))
                        } else {
                            prv.remainingHeads.map { hd ->
                                ToProcessTriple(growingNode, prv.previous, hd)
                            }
                        }
                    }
                }
        }

        data class ToProcessTriple(
            val growingNode: GrowingNodeIndex,
            val previous: GrowingNodeIndex?,
            val remainingHead: GrowingNodeIndex?
        ) {
            override fun toString(): String = "$growingNode ==> $previous ==> $remainingHead"
        }
    }

    data class MergeDecision(
        val reason:List<MergeReason>,
        val choice:MergeChoice,
        val text:String
    )

    enum class MergeReason { LENGTH, CHOICE_RULE_LENGTH, CHOICE_RULE_PRIORITY, CHOICE_RULE_AMBIGUOUS, NUM_NON_SKIP_CHILDREN, DYNAMIC_PRIORITY, OPTIONAL_EMPTY }

    enum class MergeChoice {
        /**
         * New head provides NON preferable parse due to higher priority or longer match
         */
        PREFER_EXISTING,

        /**
         * New head provides preferable parse due to higher priority or longer match
         */
        PREFER_NEW,

        /**
         * Cannot decide between new head and existing based on priority and length
         */
        UNDECIDABLE,

        /**
         * Ambiguous choice defined in grammar so keep both
         */
        KEEP_BOTH_AS_ALTERNATIVES,
    }

    internal val _goals: MutableSet<SpptDataNode> = mutableSetOf()

    // TODO: is the fifo version faster ? it might help with processing heads in a better order!
    // formal proof §sec:cubic: previous sets are shared per rule instance and split by the context of their members (SharedPreviousStack, F1)
    var _gss = SharedPreviousStack<GrowingNodeIndex>(binaryHeap { parent, child ->
        //val _growingHeadHeap: BinaryHeapFifo<GrowingNodeIndex, GrowingNode> = binaryHeapFifo { parent, child ->
        // Ordering rules:
        // 1) nextInputPosition lower number first
        // 2) shift before reduce (reduce happens if state.isAtEnd)
        // 3) choice point order - how to order diff choice points?
        // 4) choice last
        // 5) high priority first if same choice point...else !!
        //TODO: Really don't want the parse to depend on order of this
        when {
//            parent.startPosition == child.startPosition && parent.state.firstRule.isEmptyTerminal -> -1
//            parent.startPosition == child.startPosition && child.state.firstRule.isEmptyTerminal -> 1
            // 1) nextInputPosition lower number first
            parent.nextInputPositionAfterSkip < child.nextInputPositionAfterSkip -> 1
            parent.nextInputPositionAfterSkip > child.nextInputPositionAfterSkip -> -1
            else -> when {
                // 2) shift before reduce (reduce happens if state.isAtEnd)
                parent.state.isAtEnd && child.state.isAtEnd -> when {
                    // 3) same choice point
                    parent.state.runtimeRules == child.state.runtimeRules -> when {
                        // 4) do choice last
                        parent.state.isChoice && child.state.isChoice -> when {
                            // 5) high priority first if same choice point...else !!
                            parent.state.priorityList[0] > child.state.priorityList[0] -> 1 //TODO: can we be sure only one priority?
                            parent.state.priorityList[0] < child.state.priorityList[0] -> -1
                            else -> 0
                        }

                        parent.state.isChoice -> -1 // do non choice child first
                        child.state.isChoice -> 1   // do non choice parent first
                        else -> {
                            0
                        }
                    }

                    else -> when {
                        // startPosition lower number first
                        parent.startPosition < child.startPosition -> 1
                        parent.startPosition > child.startPosition -> -1
                        else -> 0
                    }
                }

                parent.state.isAtEnd -> -1 // shift child first
                child.state.isAtEnd -> 1 // shift parent first
                else -> when {
                    // startPosition lower number first
                    parent.startPosition < child.startPosition -> 1
                    parent.startPosition > child.startPosition -> -1
                    else -> 0
                }
            }
        }
    }, stateOf = { it.state }, recordedOf = { it.stateBelowPrevious }, isComplete = { it.isComplete }, endOf = { it.nextInputPositionAfterSkip }, keepRegrowHeads = true)

    var treeData = TreeDataGrowing<GrowingNodeIndex, SpptDataNode>(stateSetNumber).also { it.keywordReadOut = true; it.listKindOfNode = { gn -> listKindOf(gn.runtimeState.state.firstRule) } }

    // ---- keyword tree choice (formal proof §sec:kwpref, Def kwkey, Def kwmerge, Lemma kw; David Q17 and P3, 2026-12-04) ----
    // Where two trees of the same node (same rule and span) differ, the one whose keyword leaves come first wins
    // (see compareKeywordKeys), then the other merge decisions. During the parse every such tree is kept
    // (_kwCandidates, and ChildChain.group for growing nodes); the choice is made, bottom-up, when the tree is read out
    // (keywordReadOut, kwResolve), when the trees below are final.

    private val _isKeywordTerminal = hashMapOf<RuntimeRule, Boolean>()
    private fun isKeywordTerminal(rule: RuntimeRule): Boolean = _isKeywordTerminal.getOrPut(rule) {
        val rhs = rule.rhs
        when {
            rule.isEmptyTerminal || rule.isEmptyListTerminal -> false
            rhs !is RuntimeRuleRhsTerminal -> false
            else -> {
                val m = rhs.matchable
                when {
                    null == m -> false
                    MatchableKind.LITERAL == m.kind -> true
                    // a leaf that is a choice of literals ('int' | 'real') has a finite language
                    MatchableKind.REGEX == m.kind -> try { regexMatcher(m.expression.escapedForRegex).maxLength >= 0 } catch (e: Throwable) { false }
                    else -> false
                }
            }
        }
    }

    // the terminals of each rule set (its skip terminals included, embedded grammars excluded: those are other rule sets),
    // literals by their first character, so that only those that can match are tried
    private class KwTerminals(val literalsByFirstChar: Map<Char, List<Matchable>>, val patterns: List<Matchable>)
    private val _kwTerminals = hashMapOf<Int, KwTerminals>()
    private fun grammarOf(ruleSetNumber: Int): Int = if (null != ruleSetAlias && ruleSetNumber == ruleSetAlias.first) ruleSetAlias.second else ruleSetNumber
    private fun kwTerminals(ruleSetNumber: Int): KwTerminals = _kwTerminals.getOrPut(grammarOf(ruleSetNumber)) {
        val g = grammarOf(ruleSetNumber)
        val own = this.scanner.matchables.filter { grammarOf(it.ruleSetNumber) == g }
        KwTerminals(
            own.filter { it.kind == MatchableKind.LITERAL && it.expression.value.isNotEmpty() }.groupBy { it.expression.value[0] },
            own.filter { it.kind == MatchableKind.REGEX }
        )
    }
    private val _longestAt = hashMapOf<Long, Int>()

    /** the length of the longest match at [position] of a terminal of the rule set [ruleSetNumber] (skip included), -1 if none */
    private fun longestMatchAt(ruleSetNumber: Int, position: Int): Int = _longestAt.getOrPut((grammarOf(ruleSetNumber).toLong() shl 32) or position.toLong()) {
        val t = kwTerminals(ruleSetNumber)
        var max = -1
        if (position < sentence.text.length) t.literalsByFirstChar[sentence.text[position]]?.forEach { max = maxOf(max, it.matchedLength(sentence, position)) }
        t.patterns.forEach { m ->
            val agl = m.aglMatcher
            val len = when (agl) {
                null -> m.matchedLength(sentence, position)
                else -> agl.matchAt(sentence.text, position)?.matchedText?.length?.let { if (0 == it) -1 else it } ?: -1
            }
            max = maxOf(max, len)
        }
        max
    }

    /**
     * The local token-start condition of a keyword leaf at [position] (formal proof, Def kwkey, condition L2):
     * no terminal of the leaf's own grammar (skip included) has a match starting one character before that runs across [position],
     * so a keyword inside an identifier, a number ("0.0") or an operator run does not count.
     * Only one position is looked at, so the scanning stays on demand.
     */
    private fun noMatchRunsAcross(ruleSetNumber: Int, position: Int): Boolean = position == 0 || longestMatchAt(ruleSetNumber, position - 1) <= 1

    /**
     * intervals (start, end) of the keyword leaves of the trees of [nodes], in order (the trees below are resolved first).
     * When [raw], every non-empty leaf of a finite-language terminal: the keyword conditions on an interval
     * (longest match, token start) depend only on the interval, so equal raw keys give equal keys.
     */
    private fun keywordKey(nodes: List<SpptDataNode>, raw: Boolean): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        val onPath = mutableSetOf<SpptDataNode>()
        // an explicit stack, trees can be deep (break-it B12): a node to walk, or the end of the walk of a node (KwWalkExit)
        val stack = ArrayDeque<Any>()
        fun walk(n: SpptDataNode) {
            val r = n.rule as RuntimeRule
            if (r.isTerminal) {
                val len = n.nextInputNoSkip - n.startPosition
                if (len > 0 && isKeywordTerminal(r) && (raw || (len >= longestMatchAt(r.ruleSetNumber, n.startPosition) && noMatchRunsAcross(r.ruleSetNumber, n.startPosition)))) out.add(Pair(n.startPosition, n.nextInputNoSkip))
                return
            }
            if (r.isEmbedded) return
            if (onPath.add(n).not()) return
            stack.addLast(KwWalkExit(n))
            kwResolve(n)
            val alts = this.treeData.complete.childrenFor(n)
            if (alts.isNotEmpty()) {
                val first = alts[0].second
                // a stored tree that repeats a node on the walk: use a tree of the node without the repetition, it has the same
                // leaves (the upper and lower node of a repetition have the same non-empty leaves, formal definition F4)
                val children = when {
                    r.isOnSameSpanCycle.not() -> first
                    else -> {
                        val p = onPath.toList()
                        val rf = { l: List<SpptDataNode> -> l.all { c -> cycleSameSpan(c, n).not() || cycleHasTree(c, p) } }
                        if (rf(first)) first else cycleAlternatives(n).map { it.second }.firstOrNull { rf(it) } ?: first
                    }
                }
                for (i in children.indices.reversed()) stack.addLast(children[i])
            }
        }
        for (i in nodes.indices.reversed()) stack.addLast(nodes[i])
        while (stack.isNotEmpty()) {
            when (val x = stack.removeLast()) {
                is KwWalkExit -> onPath.remove(x.node)
                else -> walk(x as SpptDataNode)
            }
        }
        return out
    }

    private class KwWalkExit(val node: SpptDataNode)

    /** > 0 prefers [ka]: at the first interval (start ascending, longer first) in only one key, that key wins */
    private fun compareKeywordKeys(ka: List<Pair<Int, Int>>, kb: List<Pair<Int, Int>>): Int {
        var x = 0
        var y = 0
        while (x < ka.size && y < kb.size) {
            val p = ka[x]
            val q = kb[y]
            when {
                p == q -> { x++; y++ }
                p.first < q.first || (p.first == q.first && p.second > q.second) -> return 1
                else -> return -1
            }
        }
        return when {
            x < ka.size -> 1
            y < kb.size -> -1
            else -> 0
        }
    }

    /**
     * The keyword keys of [lists] (children of the same node, so over the same span).
     * Only the part where the lists differ is walked: the key of a list is the keys of its children in order,
     * and a common prefix and suffix of children add the same intervals before and after, which does not change the order.
     */
    private fun keywordKeys(lists: List<List<SpptDataNode>>): List<List<Pair<Int, Int>>> {
        if (lists.size < 2) return lists.map { emptyList() }
        if (lists.all { it == lists[0] }) return lists.map { emptyList() }
        val minSize = lists.minOf { it.size }
        var pre = 0
        while (pre < minSize && lists.all { it[pre] == lists[0][pre] }) pre++
        var suf = 0
        while (suf < minSize - pre && lists.all { it[it.size - 1 - suf] == lists[0][lists[0].size - 1 - suf] }) suf++
        val middles = lists.map { it.subList(pre, it.size - suf) }
        // usually the trees have the same keyword leaves: then the (costly) keyword conditions are not needed
        val raw = middles.map { keywordKey(it, true) }
        if (raw.all { it == raw[0] }) return lists.map { emptyList() }
        return middles.map { keywordKey(it, false) }
    }

    private class KwCandidate(val parent: SpptDataNode, val option: OptionNum, val list: List<SpptDataNode>?, val chain: ChildChain<SpptDataNode>?) {
        /** the children chosen during the parse */
        val online: List<SpptDataNode> get() = list ?: chain!!.toList()
    }

    // the trees of each complete node (rule and span) where the tree choice is made when the tree is read out
    private val _kwCandidates = hashMapOf<SpptDataNode, MutableList<KwCandidate>>()
    private val _kwResolved = hashSetOf<SpptDataNode>()
    private val _kwChainBest = hashMapOf<ChildChain<SpptDataNode>, List<SpptDataNode>>()
    private val _kwGroupsInProgress = mutableListOf<MutableList<ChildChain<SpptDataNode>>>()

    /** a same-span merge of [newParent] into [existing]: keep the stored trees (the first time) and the new one */
    private fun kwRecordMerge(existing: SpptDataNode, newParent: SpptDataNode, newList: List<SpptDataNode>?, newChain: ChildChain<SpptDataNode>?) {
        if (this.treeData.keywordReadOut.not()) return
        val cands = _kwCandidates.getOrPut(newParent) { mutableListOf() }
        if (cands.isEmpty()) {
            for ((opt, ch) in this.treeData.complete.childrenFor(existing)) cands.add(KwCandidate(existing, opt, ch, null))
        }
        cands.add(KwCandidate(newParent, newParent.option, newList, newChain))
    }

    // complete nodes whose last child is empty, completed at the current position: the growing node before that child
    // ends at this position too, and can still be reached by another derivation (a group, see ChildChain.group)
    private val _kwPendingEmptyTail = mutableListOf<Pair<SpptDataNode, ChildChain<SpptDataNode>>>()

    /** the tree of [node] was set afresh; keep its chain when a choice in it can only be made when the tree is read out */
    private fun kwRecordFresh(node: SpptDataNode, chain: ChildChain<SpptDataNode>?) {
        if (this.treeData.keywordReadOut.not()) return
        if (_kwCandidates.isNotEmpty()) _kwCandidates.remove(node)
        if (_cycleLoops.isNotEmpty()) _cycleLoops.remove(node)
        if (null != chain) {
            if (this.treeData.chainNeedsReadOut(chain)) {
                _kwCandidates[node] = kwFreshCandidates(node, chain)
            } else if (chain.head.startPosition == chain.head.nextInputNoSkip) {
                _kwPendingEmptyTail.add(Pair(node, chain))
            }
        }
    }

    /**
     * The candidates of [node] whose tree of its option is the chain [chain]: that chain, and the stored trees of its other options
     * (an ambiguous choice keeps one tree per option, all of them stay candidates; any other node has only the one option stored)
     */
    private fun kwFreshCandidates(node: SpptDataNode, chain: ChildChain<SpptDataNode>): MutableList<KwCandidate> {
        val cands = mutableListOf(KwCandidate(node, node.option, null, chain))
        for ((opt, ch) in this.treeData.complete.childrenFor(node)) if (opt != node.option) cands.add(KwCandidate(node, opt, ch, null))
        return cands
    }

    /**
     * Called when every head at the current position has been grown: no growing node that ends here is reached again.
     * A node completed here with an empty last child is kept for the read-out choice when a growing node in its chain
     * got a group after the node was completed (and the node still has that tree).
     */
    fun kwEndOfPosition() {
        if (_kwPendingEmptyTail.isEmpty()) return
        for ((node, chain) in _kwPendingEmptyTail) {
            if (this.treeData.chainNeedsReadOut(chain).not()) continue
            val list = chain.toList()
            val cands = _kwCandidates[node]
            if (null == cands) {
                val stored = this.treeData.complete.childrenFor(node)
                if (stored.any { it.first == node.option && it.second == list }) _kwCandidates[node] = kwFreshCandidates(node, chain)
            } else {
                // a merge took the stored tree as a list: use the chain instead, so the choices in it are made at read-out
                val i = cands.indexOfFirst { null == it.chain && it.option == node.option && it.list == list }
                if (i >= 0) cands[i] = KwCandidate(cands[i].parent, cands[i].option, null, chain)
            }
        }
        _kwPendingEmptyTail.clear()
    }

    /**
     * Makes the keyword tree choice of every node that has more than one tree. Called before the tree is read out,
     * when no node gets another tree. Each node takes, from its trees, those with the greatest keyword key over the final
     * trees below it; of those the one chosen during the parse when it is one of them, otherwise the greatest
     * by the merge decisions (formal proof C2). For an ambiguous choice rule all of them are kept.
     */
    fun keywordReadOut(anyGoal: Boolean = false): Boolean {
        var root = this.treeData.complete.root
        // a contextual forest with a same-span cycle (formal definition Prop partialtags, Theorem exact (b))
        _contextual = null != root && checksRepetitionFree
        materialiseVersions()
        if (_kwCandidates.isEmpty() && _cycleLoops.isEmpty() && _contextual.not()) return true
        // shorter nodes first: a node's choice needs the choices below it, so each kwResolve then finds them made (no deep recursion,
        // break-it B12); nodes of different spans do not depend on each other's order, the order among equal spans is kept
        for (k in _kwCandidates.keys.toList().sortedBy { it.nextInputPosition - it.startPosition }) kwResolve(k)
        // with a filter, the sentence is accepted only if the root has a repetition-free tree (Theorem exact (b), F2)
        var accepted = null == root || _contextual.not() || cycleHasTree(root, emptyList())
        // an inner parse (embedded text, skip) may end at any of its goals: the longest whose root has a repetition-free tree
        if (accepted.not() && anyGoal) {
            val g = _goals.filter { it != root }.sortedByDescending { it.nextInputPosition }.firstOrNull { cycleHasTree(it, emptyList()) }
            if (null != g) {
                this.treeData.complete.setRootTo(g)
                root = g
                accepted = true
            }
        }
        if (accepted && null != root) cycleReadOut(root)
        _cycleAlternatives.clear()
        _cycleLoops.clear()
        _kwCandidates.clear()
        _versionCands.clear()
        _versionsDirty = false
        _kwResolved.clear()
        _kwChainBest.clear()
        _rfTree.clear()
        _contextual = false
        return accepted
    }

    // the forest of this parse is contextual: every node is checked for a repetition-free tree (see cycleHasTree)
    private var _contextual = false

    /** set by the parser: throws when the parse is asked to stop, so a long read-out stops too (break-it B14) */
    internal var checkInterrupt: () -> Unit = {}
    private var _interruptCount = 0
    private fun interruptPoint() {
        if (0 == (++_interruptCount and 0x3FF)) checkInterrupt()
    }

    // whether a node has a repetition-free tree, for a node whose answer does not depend on the path (see cycleHasTree)
    private val _rfTree = hashMapOf<SpptDataNode, Boolean>()

    /** makes the keyword tree choice for [node] (and the nodes below it), see [keywordReadOut] */
    fun kwResolve(node: SpptDataNode) {
        // a streamed parse asks before the end of the parse: the versions known so far are made first
        if (_versionsDirty && _materialising.not()) materialiseVersions()
        if (_kwCandidates.isEmpty()) return
        val cands = _kwCandidates[node] ?: return
        if (_kwResolved.add(node).not()) return
        interruptPoint()
        val stored = this.treeData.complete.childrenFor(node)
        if (stored.isEmpty()) return
        val onlineChildren = cands.map { it.online }
        val lists = cands.map { c -> if (null == c.chain) c.list!! else kwBestChain(c.chain) }
        // the same children everywhere (e.g. the same tree reached twice): nothing to choose
        if (1 == stored.size && lists.all { it == stored[0].second } && cands.all { it.option == stored[0].first }) return
        val current = if (1 == stored.size) cands.indices.firstOrNull { cands[it].option == stored[0].first && onlineChildren[it] == stored[0].second } else null
        // never take a tree that leads back to this node over the same span (loop-free tree, David Q11);
        // in a contextual forest only a tree whose children have repetition-free trees (Theorem exact (b), F2)
        val nodePath = if ((node.rule as RuntimeRule).isOnSameSpanCycle) listOf(node) else emptyList()
        val ok = cands.indices.filter {
            (it == current || leadsBackTo(node, lists[it]).not()) && (_contextual.not() || lists[it].all { c -> cycleChildHasTree(c, node, nodePath) })
        }
        if (ok.isEmpty()) return
        val keys = keywordKeys(ok.map { lists[it] })
        var maxKey = keys[0]
        for (k in keys) if (compareKeywordKeys(k, maxKey) > 0) maxKey = k
        val top = ok.indices.filter { compareKeywordKeys(keys[it], maxKey) == 0 }.map { ok[it] }
        val rule = node.rule as RuntimeRule
        val isAmbiguousChoice = rule.isChoice && (rule.rhs as? RuntimeRuleRhsChoice)?.choiceKind == RuntimeRuleChoiceKind.AMBIGUOUS
        val chosen: List<Pair<OptionNum, List<SpptDataNode>>>
        val preferredInstance: SpptDataNode?
        if (isAmbiguousChoice) {
            // keyword key first, then exactly one tree per option: the greatest by the merge order within the option (Def treeorder)
            chosen = top.groupBy { cands[it].option }.values.map { g ->
                val best = g.reduce { b, x -> if (kwCompareC2(cands[x], lists[x], cands[b], lists[b]) > 0) x else b }
                Pair(cands[best].option, lists[best])
            }.sortedBy { it.first }
            preferredInstance = null
        } else {
            // the greatest by the merge order over the trees as read out now: a chain can have been extended before a better
            // chain reached one of its growing nodes, so the tree chosen during the parse can be out of date (W15); it wins a tie
            val best = top.reduce { b, x ->
                val c = kwCompareC2(cands[x], lists[x], cands[b], lists[b])
                if (c > 0 || (0 == c && x == current)) x else b
            }
            chosen = listOf(Pair(cands[best].option, lists[best]))
            preferredInstance = if (cands[best].option == cands[best].parent.option) cands[best].parent else null
        }
        if (chosen != stored) {
            keepTreesForRepetitionCheck(node)
            (this.treeData.complete as TreeDataComplete2).replaceAlternatives(node, preferredInstance, chosen)
        }
    }

    /**
     * Before the trees of [n] are replaced by the chosen ones: keep all of them for the check for a repetition-free tree ([cycleHasTree]),
     * so that its answer does not depend on the order in which the nodes are decided.
     */
    private fun keepTreesForRepetitionCheck(n: SpptDataNode) {
        if (_contextual || (n.rule as RuntimeRule).isOnSameSpanCycle) cycleAlternatives(n)
    }

    /**
     * Formal definition Def treeorder and Def kwmerge with F4: a node on a same-span cycle of the forest keeps all its trees, and its
     * choice is made here, along the path from the root: of its trees, those whose children have a repetition-free tree on this path
     * (no node twice over the same span), the greatest by keyword key, then by the merge order (as [kwResolve]).
     * Only nodes of rules that can lie on such a cycle ([RuntimeRule.isOnSameSpanCycle]) are decided here; every other node keeps the
     * choice of [kwResolve], which does not depend on the path. The path holds the ancestors of the same span that are on such a cycle;
     * below a node of another span or of another rule it is empty, since no node below can be equal to one above it.
     * Called before the candidates are cleared.
     */
    private fun cycleReadOut(root: SpptDataNode) {
        // the goal rule is not in the rule set: ask the rule of the user goal
        val userRule = this.treeData.complete.childrenFor(root).firstOrNull()?.second?.firstOrNull()?.rule as? RuntimeRule ?: return
        if (userRule.ruleSetHasSameSpanCycles.not()) return
        val done = HashSet<SpptDataNode>()
        // explicit stack: trees can be deep
        val stack = ArrayDeque<Pair<SpptDataNode, List<SpptDataNode>>>()
        stack.addLast(Pair(root, emptyList()))
        while (stack.isNotEmpty()) {
            val (n, path) = stack.removeLast()
            val rule = n.rule as RuntimeRule
            if (rule.isTerminal || rule.isEmbedded) continue
            val onCycle = rule.isOnSameSpanCycle
            if (onCycle.not() && done.add(n).not()) continue
            val chosen = when {
                onCycle -> cycleChoose(n, path)
                // in a contextual forest a tree is passed over if a child has no repetition-free tree (Theorem exact (b), F4)
                _contextual -> this.treeData.complete.childrenFor(n).let { st ->
                    val ok = st.filter { (_, ch) -> ch.all { c -> cycleChildHasTree(c, n, emptyList()) } }
                    if (ok.isNotEmpty() && ok.size < st.size) {
                        keepTreesForRepetitionCheck(n)
                        (this.treeData.complete as TreeDataComplete2).replaceAlternatives(n, null, ok)
                    }
                    ok.ifEmpty { st }
                }
                else -> this.treeData.complete.childrenFor(n)
            }
            val childPath = if (onCycle) path + n else emptyList()
            for ((_, children) in chosen) {
                for (c in children) stack.addLast(Pair(c, if (cycleSameSpan(c, n) && (c.rule as RuntimeRule).isOnSameSpanCycle) childPath else emptyList()))
            }
        }
    }

    /**
     * Streaming: the choice of [node] on the path [path] (see [cycleReadOut]), made before the node is sent.
     * The candidates of a node that is sent are final, but the cache of alternatives may hold nodes that were still growing.
     */
    fun cycleResolve(node: SpptDataNode, path: List<SpptDataNode>) {
        val rule = node.rule as? RuntimeRule ?: return
        if (rule.isOnSameSpanCycle.not()) return
        _cycleAlternatives.clear()
        cycleChoose(node, path)
    }

    /** the path of [child] of [node] that has the path [path] (see [cycleReadOut]) */
    fun cycleChildPath(node: SpptDataNode, path: List<SpptDataNode>, child: SpptDataNode): List<SpptDataNode> = when {
        (node.rule as RuntimeRule).isOnSameSpanCycle && cycleSameSpan(child, node) && (child.rule as? RuntimeRule)?.isOnSameSpanCycle == true -> path + node
        else -> emptyList()
    }

    private fun cycleSameSpan(a: SpptDataNode, b: SpptDataNode) = a.startPosition == b.startPosition && a.nextInputPosition == b.nextInputPosition

    /** the trees of [n]: what is stored, and every candidate kept for the read-out, with the choices in their chains that the path can change */
    private fun cycleAlternatives(n: SpptDataNode): List<Pair<KwCandidate, List<SpptDataNode>>> = _cycleAlternatives.getOrPut(n) {
        val res = mutableListOf<Pair<KwCandidate, List<SpptDataNode>>>()
        for ((opt, ch) in this.treeData.complete.childrenFor(n)) res.add(Pair(KwCandidate(n, opt, ch, null), ch))
        (_kwCandidates[n].orEmpty() + _cycleLoops[n].orEmpty()).forEach { c ->
            val lists = if (null == c.chain) listOf(c.list!!) else cycleExpandChain(c.chain, n.nextInputPosition, mutableListOf())
            lists.forEach { l -> res.add(Pair(c, l)) }
        }
        res.distinctBy { Pair(it.first.option, it.second) }
    }

    // the trees of a node that lead back to it over the same span (kept apart from the keyword candidates, which never take them)
    private val _cycleLoops = hashMapOf<SpptDataNode, MutableList<KwCandidate>>()

    private fun cycleRecordLoop(newParent: SpptDataNode, newList: List<SpptDataNode>?, newChain: ChildChain<SpptDataNode>?) {
        if ((newParent.rule as RuntimeRule).isOnSameSpanCycle.not()) return
        _cycleLoops.getOrPut(newParent) { mutableListOf() }.add(KwCandidate(newParent, newParent.option, newList, newChain))
    }

    // the trees of each node as they were before the read-out along the path replaced any of them
    private val _cycleAlternatives = hashMapOf<SpptDataNode, List<Pair<KwCandidate, List<SpptDataNode>>>>()

    /**
     * The children lists of [chain] with every choice at a growing node that more than one derivation reached and that ends at [end]
     * (the end of the complete node): only there can a child have the span of the complete node (the children after it are empty).
     * A choice at a growing node that ends earlier does not depend on the path, it is made as in [kwBestChain].
     */
    private fun cycleExpandChain(chain: ChildChain<SpptDataNode>?, end: Int, inProgress: MutableList<MutableList<ChildChain<SpptDataNode>>>): List<List<SpptDataNode>> {
        if (null == chain) return listOf(emptyList())
        if (chain.head.nextInputPosition < end) return listOf(kwBestChain(chain))
        val g = chain.group
        return if (null == g || inProgress.any { it === g }) {
            cycleExpandChain(chain.prev, end, inProgress).map { it + chain.head }
        } else {
            inProgress.add(g)
            val r = g.flatMap { m -> cycleExpandChain(m.prev, end, inProgress).map { it + m.head } }
            inProgress.removeAt(inProgress.lastIndex)
            r.distinct()
        }
    }

    /**
     * true if [n] has a repetition-free tree below the ancestors [path] of its span (formal definition Def deriv, F4).
     * Repetitions are judged on the tree nodes (rule and span), not on the context tags.
     * Without context tags every node has a repetition-free tree (the parse made its first tree from nodes made before it), so only
     * the children of the same span on a same-span cycle are checked. In a contextual forest a node can have trees only through a
     * repetition (its other trees were made in another context, F2), so every child is checked.
     */
    private fun cycleHasTree(n: SpptDataNode, path: List<SpptDataNode>): Boolean {
        interruptPoint()
        if (path.any { it.sameTreeNode(n) }) return false
        val rule = n.rule as RuntimeRule
        if (rule.isTerminal || rule.isEmbedded) return true
        // a streamed node: its tree was chosen when it was sent (cycleResolve), and its children are no longer stored
        if ((this.treeData.complete as? TreeDataComplete2)?.isSent(n) == true) return true
        val onCycle = rule.isOnSameSpanCycle
        // a node of a rule on no same-span cycle is not on the path, and no node below it of its span can be
        if (onCycle.not() && _contextual.not()) return true
        val p = if (onCycle) path + n else emptyList()
        val memo = onCycle.not() || path.isEmpty()
        if (memo) _rfTree[n]?.let { return it }
        val r = cycleAlternatives(n).any { (_, ch) -> ch.all { c -> cycleChildHasTree(c, n, p) } }
        if (memo) _rfTree[n] = r
        return r
    }

    /** true if the child [c] of [n] has a repetition-free tree, [p] being the path of the children of [n] of its span */
    private fun cycleChildHasTree(c: SpptDataNode, n: SpptDataNode, p: List<SpptDataNode>): Boolean = when {
        cycleSameSpan(c, n) -> cycleHasTree(c, p)
        _contextual -> cycleHasTree(c, emptyList())
        else -> true
    }

    /** the choice of [n] on the path [path] (see [cycleReadOut]); its stored trees are replaced by it */
    private fun cycleChoose(n: SpptDataNode, path: List<SpptDataNode>): List<Pair<OptionNum, List<SpptDataNode>>> {
        val stored = this.treeData.complete.childrenFor(n)
        val alts = cycleAlternatives(n)
        val p = path + n
        val ok = alts.filter { (_, ch) -> ch.all { c -> cycleChildHasTree(c, n, p) } }
        if (ok.isEmpty()) return stored // cannot happen for a node on a tree of the root (it has a repetition-free tree)
        val keys = keywordKeys(ok.map { it.second })
        var maxKey = keys[0]
        for (k in keys) if (compareKeywordKeys(k, maxKey) > 0) maxKey = k
        val top = ok.indices.filter { compareKeywordKeys(keys[it], maxKey) == 0 }.map { ok[it] }
        val rule = n.rule as RuntimeRule
        val isAmbiguousChoice = rule.isChoice && (rule.rhs as? RuntimeRuleRhsChoice)?.choiceKind == RuntimeRuleChoiceKind.AMBIGUOUS
        val chosen: List<Pair<OptionNum, List<SpptDataNode>>>
        val preferredInstance: SpptDataNode?
        if (isAmbiguousChoice) {
            // keyword key first, then exactly one tree per option: the greatest by the merge order within the option (Def treeorder)
            chosen = top.groupBy { it.first.option }.values.map { g ->
                val best = g.reduce { b, x -> if (kwCompareC2(x.first, x.second, b.first, b.second) > 0) x else b }
                Pair(best.first.option, best.second)
            }.sortedBy { it.first }
            preferredInstance = null
        } else {
            // the greatest by the merge order; the stored tree wins a tie (as in kwResolve)
            val isStored = { a: Pair<KwCandidate, List<SpptDataNode>> -> stored.size == 1 && stored[0].first == a.first.option && stored[0].second == a.second }
            // two options of a choice over the same span: the higher option wins (Def treeorder, criterion 2); the node instance
            // of a stored tree carries the option of the preferred tree, so kwCompareC2 cannot be used for it
            val compare = { a: Pair<KwCandidate, List<SpptDataNode>>, b: Pair<KwCandidate, List<SpptDataNode>> ->
                if (rule.isChoice && a.first.option != b.first.option) a.first.option.compareTo(b.first.option)
                else kwCompareC2(a.first, a.second, b.first, b.second)
            }
            val best = top.reduce { b, x ->
                val c = compare(x, b)
                if (c > 0 || (0 == c && isStored(x))) x else b
            }
            chosen = listOf(Pair(best.first.option, best.second))
            preferredInstance = if (best.first.option == best.first.parent.option) best.first.parent else null
        }
        if (chosen != stored) (this.treeData.complete as TreeDataComplete2).replaceAlternatives(n, preferredInstance, chosen)
        return chosen
    }

    /** the merge decisions (formal proof C2) between two trees of the same node: > 0 prefers [a] */
    private fun kwCompareC2(a: KwCandidate, aChildren: List<SpptDataNode>, b: KwCandidate, bChildren: List<SpptDataNode>): Int {
        if (a.parent.option == a.option && b.parent.option == b.option) {
            val md = this.mergeDecision(b.parent, a.parent)
            when (md.choice) {
                MergeChoice.PREFER_NEW -> return 1
                MergeChoice.PREFER_EXISTING -> return -1
                else -> Unit
            }
        }
        return readOutCompare(aChildren, bChildren, listKindOf(a.parent.rule))
    }

    /**
     * The tree order between two children lists of one node when the tree is read out (formal definition Def treeorder): as during the
     * parse ([compareGrowingAlternatives]), and when every child has the same original symbol and span, the children's own selected trees,
     * from left to right ([compareSelectedTrees]).
     */
    private fun readOutCompare(a: List<SpptDataNode>, b: List<SpptDataNode>, listKind: Int): Int {
        val c = compareGrowingAlternatives(a, b, listKind)
        if (0 != c || a == b || a.size != b.size) return c
        for (i in a.indices) {
            if (a[i] == b[i]) continue
            val t = compareSelectedTrees(a[i], b[i], 0)
            if (0 != t) return t
        }
        return 0
    }

    /**
     * Two nodes of the same original symbol and span (different versions or contexts): the lexicographic order of their selected trees,
     * the alternative at the root first (the higher option of a choice, then [compareGrowingAlternatives]), then the children from left
     * to right. The children's choices are made first ([kwResolve]); [depth] stops at a repetition.
     */
    private fun compareSelectedTrees(x: SpptDataNode, y: SpptDataNode, depth: Int): Int {
        if (x == y || depth > MAX_SELECTED_TREE_DEPTH) return 0
        val rx = x.rule as? RuntimeRule ?: return 0
        if (rx.isTerminal || rx.isEmbedded) return 0
        kwResolve(x)
        kwResolve(y)
        val ax = this.treeData.complete.childrenFor(x).firstOrNull() ?: return 0
        val ay = this.treeData.complete.childrenFor(y).firstOrNull() ?: return 0
        if (rx.isChoice && ax.first != ay.first) {
            val pf4 = compareByLine(rx, ax.first, ay.first)
            return if (0 != pf4) pf4 else ax.first.compareTo(ay.first)
        }
        val c = compareGrowingAlternatives(ax.second, ay.second, listKindOf(rx))
        if (0 != c || ax.second.size != ay.second.size) return c
        for (i in ax.second.indices) {
            if (ax.second[i] == ay.second[i]) continue
            val t = compareSelectedTrees(ax.second[i], ay.second[i], depth + 1)
            if (0 != t) return t
        }
        return 0
    }

    /**
     * The children of the chain [chain] with the choice made at each growing node that more than one derivation reached
     * (see [ChildChain.group]): greatest keyword key, then the chain chosen during the parse when it is one of those,
     * otherwise the greatest by [compareChildAlternatives]. All the chains of a group get the same suffix, so the choice
     * at each growing node does not depend on what comes after it.
     */
    private fun kwBestChain(chain: ChildChain<SpptDataNode>): List<SpptDataNode> {
        _kwChainBest[chain]?.let { return it }
        // walk back to the nearest chain that has a group, the cells after it have no choice
        val tail = ArrayList<SpptDataNode>()
        var c: ChildChain<SpptDataNode>? = chain
        while (null != c && null == c.group) {
            tail.add(c.head)
            c = c.prev
        }
        tail.reverse()
        val prefix: List<SpptDataNode> = when {
            null == c -> emptyList()
            // a group reached again inside its own choice (e.g. empty list items with a capped list size, so a chain
            // and its extension are at the same growing node): no choice inside the cycle, the chain as parsed
            _kwGroupsInProgress.any { it === c.group } -> return c.toList() + tail
            else -> _kwChainBest[c] ?: run {
                if (_kwGroupsInProgress.isEmpty()) kwPreResolveGroups(c)
                _kwChainBest[c] ?: kwBestGroupMember(c)
            }
        }
        val res = prefix + tail
        _kwChainBest[chain] = res
        return res
    }

    /**
     * Makes the choices of the groups below [start] first, deepest first, so that [kwBestGroupMember] then finds them made (a long list
     * gives a long line of groups, break-it B12). Only when the groups below form no cycle: then the choice of a group does not depend
     * on the order. With a cycle nothing is done here, and the recursion handles it as before.
     */
    private fun kwPreResolveGroups(start: ChildChain<SpptDataNode>) {
        fun groupChain(x: ChildChain<SpptDataNode>?): ChildChain<SpptDataNode>? {
            var c = x
            while (null != c && null == c.group) c = c.prev
            return c
        }
        fun key(c: ChildChain<SpptDataNode>) = c.group!![0]
        val onStack = HashSet<ChildChain<SpptDataNode>>()
        val done = HashSet<ChildChain<SpptDataNode>>()
        val order = ArrayList<ChildChain<SpptDataNode>>()
        val stack = ArrayDeque<Pair<ChildChain<SpptDataNode>, Iterator<ChildChain<SpptDataNode>>>>()
        fun push(c: ChildChain<SpptDataNode>) {
            onStack.add(key(c))
            stack.addLast(Pair(c, c.group!!.iterator()))
        }
        push(start)
        while (stack.isNotEmpty()) {
            val (c, members) = stack.last()
            if (members.hasNext()) {
                val g = groupChain(members.next().prev) ?: continue
                val k = key(g)
                if (onStack.contains(k)) return
                if (done.contains(k) || null != _kwChainBest[g]) continue
                push(g)
            } else {
                stack.removeLast()
                onStack.remove(key(c))
                done.add(key(c))
                order.add(c)
            }
        }
        order.removeAt(order.lastIndex) // start itself: made by the caller
        for (c in order) if (null == _kwChainBest[c]) kwBestGroupMember(c)
    }

    private fun kwBestGroupMember(c: ChildChain<SpptDataNode>): List<SpptDataNode> {
        val members = c.group!!
        _kwGroupsInProgress.add(members)
        val lists = members.map { m -> (m.prev?.let { kwBestChain(it) } ?: emptyList()) + m.head }
        _kwGroupsInProgress.removeAt(_kwGroupsInProgress.lastIndex)
        // only the members whose children have a repetition-free tree are trees (formal definition Def deriv, F4): a member whose
        // child has trees only through a repetition is no alternative, however it compares (the check with no ancestors is necessary
        // for any path; the read-out along the path checks the rest). Not while the versions are made: their trees are not known yet.
        val valid = if (_materialising) lists.indices.toList() else lists.indices.filter { m -> lists[m].all { c -> cycleHasTree(c, emptyList()) } }
        val cand = valid.ifEmpty { lists.indices.toList() }
        val keys = keywordKeys(cand.map { lists[it] })
        var maxKey = keys[0]
        for (k in keys) if (compareKeywordKeys(k, maxKey) > 0) maxKey = k
        val top = cand.indices.filter { compareKeywordKeys(keys[it], maxKey) == 0 }.map { cand[it] }
        // the merge order among the chains with the greatest key (not the chain this one was extended from:
        // it may have been extended before a better chain reached the node)
        val best = top.reduce { b, x -> if (readOutCompare(lists[x], lists[b], c.groupOfList) > 0) x else b }
        val res = lists[best]
        _kwChainBest[c] = res
        return res
    }

    /**
     * incomplete growing nodes by (startPosition, nextInputPositionAfterSkip).
     * Used to find nodes on other stacks that cover the same input,
     * i.e. nodes that would be one node if their parser states were merged.
     */
    private val _incompleteByPosition = hashMapOf<Pair<Int, Int>, MutableSet<GrowingNodeIndex>>()

    val goals: Set<SpptDataNode> get() = this._goals

    var goalMatchedAll = true

    val canGrow: Boolean get() = this._gss.isEmpty.not()

    /**
     * When set (e.g. when streaming), called with the existing node when a new parse of the same text
     * is found and the merge cannot pick one (undecidable, or the choice is marked ambiguous).
     * [newChildren] gives the children of the new parse.
     */
    var onAmbiguity: ((existing: SpptDataNode, newChildren: () -> List<SpptDataNode>) -> Unit)? = null

    val numberOfHeads get() = this._gss.numberOfHeads

    val hasNextHead: Boolean get() = this._gss.hasNextHead

    val nextHeadNextInputPosition: Int
        get() {
            val root = this._gss.peekFirstHead
            return when {
                null == root -> Int.MAX_VALUE
                //root.state.isGoal -> -1
                else -> root.nextInputPositionAfterSkip//startPosition
            }
        }

    val peekNextHead get() = this._gss.peekFirstHead!!

    fun startGrowing(head: GrowingNodeIndex) = this._gss.startGrowing(head)
    // a head whose transition is taken at the end of its position is no longer a head (nothing is removed from the GSS, see SharedPreviousStack)
    fun hold(head: GrowingNodeIndex) { this._gss.dropHead(head) }
    fun release(head: GrowingNodeIndex) {}

    val isEmpty: Boolean get() = _gss.isEmpty && treeData.isClean

    fun createGrowingNodeIndex(
        state: ParserState,
        runtimeLookaheadSet: Set<LookaheadSet>,
        startPosition: Int,
        nextInputPositionBeforeSkip: Int,
        nextInputPositionAfterSkip: Int,
        numNonSkipChildren: Int,
        childrenPriorities: List<List<Int>>, //maybe may a map, so we can have lists of priorities of preferred descendants!
        stateOfPrevious: ParserState?, // the state of the previous nodes of the new node; null: it has none (the start node)
        listEmpty: Boolean = false, // flag e of a list node (Def minempty)
        listLastEmpty: Boolean = false, // bit z of a separated list node: the last child is empty
        path: Pair<Int, Set<RuntimeRule>>? = null, // the version of a node on the path of a list's items (see GrowingNodeIndex.pathVersion)
        prefMark: Any? = null // the preference mark (see GrowingNodeIndex.prefMark)
    ): GrowingNodeIndex {
        val listSize = GrowingNodeIndex.listSize(state.runtimeRules.first(), numNonSkipChildren)
        return GrowingNodeIndex(
            runtimeState = RuntimeState(state, runtimeLookaheadSet),
            startPosition = startPosition,
            nextInputPositionBeforeSkip = nextInputPositionBeforeSkip,
            nextInputPositionAfterSkip = nextInputPositionAfterSkip,
            numNonSkipChildren = listSize,
            childrenPriorities = childrenPriorities,
            // only a recording state records the state below (formal definition C1): HEIGHT and WIDTH make the node for the state of
            // their previous node, GRAFT keeps it (the state of the class of previous nodes it shares)
            stateBelowPrevious = if (state.isPreferenceRecording || state.isContextTagged) stateOfPrevious else null,
            listEmpty = listEmpty,
            listLastEmpty = listLastEmpty,
            pathText = path?.first ?: 0,
            pathVersion = path?.second,
            prefMark = prefMark
        )
    }

    // ---- versions of the items of a list (formal definition: self-nested items and versions, Def treeorder 1 (a), (e), (f)) ----

    /** what [child] gives to the version of a node of [parentRule]: the lists L of the parent for which the child is L or L again */
    private fun pathContribution(parentLists: Set<RuntimeRule>, child: GrowingNodeIndex): Set<RuntimeRule> {
        val rule = child.state.firstRule
        return when {
            parentLists.contains(rule) -> setOf(rule)
            null == child.pathVersion -> emptySet()
            else -> child.pathVersion.intersect(parentLists)
        }
    }

    /** the version of a new node of [parentState] with the first child [head] */
    private fun pathFirst(parentState: ParserState, head: GrowingNodeIndex): Pair<Int, Set<RuntimeRule>>? {
        val lists = parentState.firstRule.pathLists ?: return null
        val c = pathContribution(lists, head)
        return if (head.isEmptyMatch) Pair(0, c) else Pair(1, c)
    }

    /** the version of the node of [parentState] that grows [previous] by the child [head] */
    private fun pathNext(parentState: ParserState, previous: GrowingNodeIndex, head: GrowingNodeIndex): Pair<Int, Set<RuntimeRule>>? {
        val lists = parentState.firstRule.pathLists ?: return null
        val t = previous.pathText
        val v = previous.pathVersion ?: emptySet()
        return when {
            // an empty child: with no child with text so far, the node holds an empty L if a child does
            head.isEmptyMatch -> if (0 == t) Pair(0, v + pathContribution(lists, head)) else Pair(t, v)
            0 == t -> Pair(1, pathContribution(lists, head))
            else -> Pair(2, emptySet())
        }
    }

    /**
     * The child that a node of [parentState] gets for [head] at child index [index]: an item of a list whose items have versions
     * takes the version of the item for that list (L again or not), every other node the node itself.
     */
    private fun childFor(parentState: ParserState, index: Int, head: GrowingNodeIndex): SpptDataNode {
        val list = parentState.firstRule
        return when {
            null == head.pathVersion -> head.complete
            list.listHasVersions.not() -> head.complete
            list.isListSeparated && 1 == index % 2 -> head.complete
            else -> head.completeVersion(list)
        }
    }

    /**
     * A tree of a version of a node, as the node completed: the children as parsed (the plain nodes, or the chain of the growing node),
     * and what the versions of the children must be (see [versionChildren]). The children's versions are decided when the tree is read
     * out ([materialiseVersions]), when every version that exists is known, so the result does not depend on the order of the parse.
     */
    private class VersionCand(
        val vnode: CompleteTreeDataNode,
        val option: OptionNum,
        val list: List<SpptDataNode>?,
        val chain: ChildChain<SpptDataNode>?,
        val pathText: Int,
        val isLoop: Boolean
    )

    // the trees of the versions of the complete nodes on the path of a list's items, by version node
    private val _versionCands = hashMapOf<CompleteTreeDataNode, MutableList<VersionCand>>()

    /**
     * A node [node] of a rule on the path of a list's items is complete with the children [list] (or the chain [chain]): keep the tree
     * for each of its versions, one per list (formal definition: self-nested items and versions). [isLoop]: the tree leads back to the
     * node over the same span; it is kept for the read-out along the path, as for the node itself.
     */
    private fun recordVersions(node: GrowingNodeIndex, list: List<SpptDataNode>?, chain: ChildChain<SpptDataNode>?, isLoop: Boolean) {
        if (null == node.pathVersion) return
        val lists = node.state.firstRule.pathLists ?: return
        for (l in lists) {
            val vnode = node.completeVersion(l) as CompleteTreeDataNode
            _versionCands.getOrPut(vnode) { mutableListOf() }.add(VersionCand(vnode, vnode.option, list, chain, node.pathText, isLoop))
            _versionsDirty = true
        }
    }

    private fun versionOf(c: SpptDataNode, list: RuntimeRule, isL: Boolean): CompleteTreeDataNode =
        CompleteTreeDataNode(c.rule, c.startPosition, c.nextInputPosition, c.nextInputNoSkip, c.option, c.dynamicPriority, false, (c as? CompleteTreeDataNode)?.contextTag, list, isL)

    private fun onPathOf(c: SpptDataNode, list: RuntimeRule) = (c.rule as? RuntimeRule)?.pathLists?.contains(list) == true

    /**
     * The children lists of the trees of the version [v] of a node, from its [children] as parsed (empty when the version has no such tree).
     * In the version that is L again (non-empty text) the child with the text is in its version that is L again (or is L), in the version
     * that is not, in its version that is not; the empty children are as parsed (a node as parsed has the trees of both its empty versions,
     * and chooses among them by the same order). With more than one child with text the node is not L again, and its children are as parsed.
     * For an empty text, in the version that does not hold an empty L no child holds one; in the version that does, at least one child
     * holds one: one tree for each child j that can hold one, j in its version that holds one (or the node of L) and the other children as
     * parsed. These trees give every tree of the version, and the greatest of them is the greatest of all its trees (the children are
     * compared from left to right, formal definition Def treeorder criterion 3). [exists]: the versions with a tree.
     */
    private fun versionChildren(v: CompleteTreeDataNode, pathText: Int, children: List<SpptDataNode>, exists: Set<CompleteTreeDataNode>): List<List<SpptDataNode>> {
        val list = v.versionOf as RuntimeRule
        val isL = v.versionIs
        fun canBe(c: SpptDataNode, b: Boolean) = if (c.rule == list) b else exists.contains(versionOf(c, list, b))
        fun asVersion(c: SpptDataNode, b: Boolean): SpptDataNode = if (c.rule == list) c else versionOf(c, list, b)
        fun onPath(c: SpptDataNode) = c.rule == list || onPathOf(c, list)
        return when (pathText) {
            0 -> if (isL) {
                children.indices.filter { onPath(children[it]) && canBe(children[it], true) }.map { j ->
                    children.mapIndexed { i, c -> if (i == j) asVersion(c, true) else c }
                }
            } else {
                listOf(children.map { c ->
                    when {
                        onPath(c).not() -> c
                        canBe(c, false) -> asVersion(c, false)
                        else -> return emptyList()
                    }
                })
            }

            1 -> listOf(children.map { c ->
                when {
                    c.startPosition == c.nextInputNoSkip -> c
                    c.rule == list -> if (isL) c else return emptyList()
                    onPathOf(c, list).not() -> if (isL) return emptyList() else c
                    canBe(c, isL) -> asVersion(c, isL)
                    else -> return emptyList()
                }
            })

            else -> if (isL) emptyList() else listOf(children)
        }
    }

    /**
     * Before the tree is read out: decide the children's versions of every tree of every version node, keep only the versions that have
     * a tree (those whose trees all need a version of a child that has none are removed, until none is), and store their trees as the
     * candidates of the read-out choice (kwResolve chooses the greatest by the merge order, formal proof C2), the trees through a
     * repetition for the read-out along the path.
     */
    private fun materialiseVersions() {
        if (_versionsDirty.not()) return
        _versionsDirty = false
        _materialising = true
        // the children lists of each tree (a chain with the choices at its end expanded, as for the read-out along the path)
        val raw = HashMap<VersionCand, List<List<SpptDataNode>>>()
        for (cands in _versionCands.values) for (vc in cands) {
            raw[vc] = if (null == vc.chain) listOf(vc.list!!) else cycleExpandChain(vc.chain, vc.vnode.nextInputPosition, mutableListOf())
        }
        val exists = HashSet<CompleteTreeDataNode>(_versionCands.keys)
        var changed = true
        while (changed) {
            changed = false
            val itr = exists.iterator()
            while (itr.hasNext()) {
                interruptPoint()
                val v = itr.next()
                val ok = _versionCands[v]!!.any { vc -> raw[vc]!!.any { ch -> versionChildren(v, vc.pathText, ch, exists).isNotEmpty() } }
                if (ok.not()) {
                    itr.remove()
                    changed = true
                }
            }
        }
        for (v in exists) {
            val trees = mutableListOf<KwCandidate>()
            val loops = mutableListOf<KwCandidate>()
            for (vc in _versionCands[v]!!) for (ch in raw[vc]!!) for (mapped in versionChildren(v, vc.pathText, ch, exists)) {
                val kc = KwCandidate(v, vc.option, mapped, null)
                val into = if (vc.isLoop) loops else trees
                if (into.none { it.option == kc.option && it.list == mapped }) into.add(kc)
            }
            val complete = this.treeData.complete as TreeDataComplete2
            if (trees.isEmpty()) {
                // only trees through a repetition: the read-out along the path decides
                complete.setVersionTree(v, loops[0].option, loops[0].list!!)
            } else {
                // the choice among the trees is made by the read-out (kwResolve), after the children's own choices,
                // which the order compares when the children differ only in their versions (Def treeorder criterion 3)
                complete.setVersionTree(v, trees[0].option, trees[0].list!!)
                if (trees.size > 1) _kwCandidates[v] = trees
            }
            if (loops.isNotEmpty() && (v.rule as RuntimeRule).isOnSameSpanCycle) _cycleLoops[v] = loops
        }
        // the candidates are kept until the read-out ends: a streamed parse makes the versions again when more are known
        _materialising = false
        // the chains chosen while the versions were made did not check the children's trees (see kwBestGroupMember)
        _kwChainBest.clear()
        // answers of the repetition check given before the versions had their trees (e.g. by the keyword key during the parse)
        _rfTree.clear()
        _cycleAlternatives.keys.removeAll { (it as? CompleteTreeDataNode)?.versionOf != null }
    }

    // the version nodes are being made (see materialiseVersions)
    private var _materialising = false

    // a version candidate was recorded since the versions were last made
    private var _versionsDirty = false

    fun peekAllNextToProcess(): List<ToProcessTriple> = this._gss.heads.flatMap {
        val gn = it
        val previous = this._gss.peekPrevious(gn)
        if (previous.isEmpty()) {
            listOf(ToProcessTriple(gn, null, null))
        } else {
            previous.flatMap { prev ->
                val heads = this._gss.peekPrevious(prev)
                if (heads.isEmpty()) {
                    listOf(ToProcessTriple(gn, prev, null))
                } else {
                    heads.map { hd -> ToProcessTriple(gn, prev, hd) }
                }
            }
        }
    }

    fun peekTripleFor(gn: GrowingNodeIndex): List<ToProcessTriple> {
        val previous = this._gss.peekPrevious(gn)
        return if (previous.isEmpty()) {
            listOf(ToProcessTriple(gn, null, null))
        } else {
            previous.flatMap { prev ->
                val heads = this._gss.peekPrevious(prev)
                if (heads.isEmpty()) {
                    listOf(ToProcessTriple(gn, prev, null))
                } else {
                    heads.map { hd -> ToProcessTriple(gn, prev, hd) }
                }
            }
        }
    }

    fun pushback(trip: ToProcessTriple) {
        // (not used by the parser) best effort with shared previous sets: the triple's previous links are made again
        val (cur, prev, rhd) = trip
        when {
            null == prev -> this._gss.root(cur)
            else -> {
                if (null != rhd) this._gss.pushMember(rhd, prev, heightKey(prev))
                this._gss.pushMember(prev, cur, if (cur.isLeaf) cur else heightKey(cur))
            }
        }
    }

    fun reset() {
        this.scanner.reset()
        //       this.completeNodes.clear()
        this._gss.clear()
        this._sweepAt = 1024
        this._goals.clear()
        this._incompleteByPosition.clear()
        this.treeData = TreeDataGrowing<GrowingNodeIndex, SpptDataNode>(stateSetNumber).also { it.keywordReadOut = true; it.listKindOfNode = { gn -> listKindOf(gn.runtimeState.state.firstRule) } }
        this._longestAt.clear()
        this._kwCandidates.clear()
        this._versionCands.clear()
        this._versionsDirty = false
        this._kwResolved.clear()
        this._kwChainBest.clear()
        this._kwPendingEmptyTail.clear()
    }

    /**
     * The rule instance of a node made by HEIGHT (formal proof Def sharedprev): its state, start and runtime lookahead.
     * Every node grafted from it has the same previous set, shared by all nodes of the instance whatever their end.
     */
    private fun heightKey(node: GrowingNodeIndex): Any = Pair(node.runtimeState, node.startPosition)

    private fun indexIncomplete(next: GrowingNodeIndex) {
        if (next.isComplete.not()) {
            this._incompleteByPosition.getOrPut(Pair(next.startPosition, next.nextInputPositionAfterSkip)) { hashSetOf() }.add(next)
        }
    }

    /** WIDTH, EMBED: [previous] becomes the previous of the leaf [next] (the leaf is its own key) */
    private fun addGrowingHeadWidth(previous: GrowingNodeIndex, next: GrowingNodeIndex) {
        indexIncomplete(next)
        this._gss.pushMember(previous, next, next)
    }

    /** HEIGHT: [previous] joins the shared previous set of the rule instance of [next] */
    private fun addGrowingHeadHeight(previous: GrowingNodeIndex, next: GrowingNodeIndex) {
        indexIncomplete(next)
        this._gss.pushMember(previous, next, heightKey(next))
    }

    /** GRAFT: [next] shares the class [prevClass] of the previous set of the node it was grafted from; null: graft into the start node */
    private fun addGrowingHeadGraft(prevClass: PrevClass<GrowingNodeIndex>?, next: GrowingNodeIndex) {
        indexIncomplete(next)
        this._gss.pushClass(prevClass, next)
    }

    /**
     * A node that stands for the members [keep] of the merged node [previous] (formal definition sec:merged): same start, end,
     * children and previous set (the class [cls]); its state holds only [keep]. Used when a leaf is glued for the other members
     * (Def glued decides per member, P10). Merging itself is unchanged.
     */
    fun restrictedPrevious(previous: GrowingNodeIndex, keep: List<RulePositionRuntime>, cls: PrevClass<GrowingNodeIndex>?): GrowingNodeIndex {
        val st = previous.state.core.createState(keep)
        val node = GrowingNodeIndex(
            RuntimeState(st, previous.runtimeState.runtimeLookaheadSet),
            previous.startPosition, previous.nextInputPositionBeforeSkip, previous.nextInputPositionAfterSkip,
            previous.numNonSkipChildren, previous.childrenPriorities,
            if (st.isPreferenceRecording || st.isContextTagged) previous.stateBelowPrevious else null,
            previous.listEmpty,
            previous.listLastEmpty,
            previous.pathText,
            previous.pathVersion,
            previous.prefMark
        )
        if (null == this.treeData.growingChainOf(node)) this.treeData.copyGrowingChildren(previous, node)
        indexIncomplete(node)
        if (null != cls) this._gss.addRestricted(node, cls)
        return node
    }

    fun dropGrowingHead(head: GrowingNodeIndex) {
        this._gss.dropHead(head)
    }

    private fun preferNewCompleteParentFirstChild(oldParent: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        this.treeData.setFirstChildForComplete(newParent.complete, child, false)
        //this.dropGrowingHead(oldParent.gni!!) //TODO: do we need to do this...would one be growing ?
        this.addGrowingHeadHeight(previous, newParent)
        return true
    }

    private fun preferNewCompleteParentLastChild(oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: PrevClass<GrowingNodeIndex>?): Boolean {
        // addNewPreferredTreeData(null, newParent, child)
        //createNewHeadAndDropExisting(oldParent, newParent, previous)
        this.treeData.setNextChildForCompleteParent(oldParent, newParent.complete, child, false)
        this.dropGrowingHead(oldParent) // ends oldParent as a head only: it stays in every shared previous set (Lemma sharedprev)
        this.addGrowingHeadGraft(previous, newParent)
        return true
    }

    private fun preferExistingCompleteParentFirstChild(oldParent: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        // ( dropNewHeadAndKeepExisting )
        // don't change TreeData
        // keep oldParent - no need to do anything with it
        // newParent should not have been added to anything......what if it already has been, should we remove it ?
        // child is the head we are not growing...will be removed later if not grown by other transitions
        return continueStackWithExistingCompleteParent(oldParent, newParent, previous) { addGrowingHeadHeight(previous, newParent) }
    }

    private fun preferExistingCompleteParentLastChild(existing: SpptDataNode, oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: PrevClass<GrowingNodeIndex>?): Boolean {
        // ( dropNewHeadAndKeepExisting )
        // don't change TreeData
        // keep oldParent - no need to do anything with it
        // newParent should not have been added to anything......what if it already has been, should we remove it ?
        // child is the head we are not growing...will be removed later if not grown by other transitions
        return continueStackWithExistingCompleteParent(existing, newParent, previous) { addGrowingHeadGraft(previous, newParent) }
    }

    /**
     * The merge decision keeps the existing tree for this span, but that tree may have been made in another stack
     * (another previous, or the same previous with a different runtime lookahead).
     * The choice of tree must not end this stack (formal proof C2, Thm 47): this stack goes on with the new node
     * in its OWN state (so its transitions and preference filters are its own), and its tree is the existing one:
     * the complete node of the new node is equal to the existing node (same rule and span), the tree data is not changed.
     * (Before 2026-11-21 the new head was dropped: which stacks survived depended on the order in which they arrived,
     * and so on lookahead that depends on what the (lazily built) automaton has seen before.)
     * Only when the existing node covers the same input; a longer existing node still replaces a shorter one.
     */
    // (node, previous) pairs already continued in this parse, so that unit cycles (S -> P -> S over the same span) end
    // (previous is the previous node for a first child, the shared previous class for a last child)
    private val _continuedWithExisting = mutableSetOf<Pair<GrowingNodeIndex, Any?>>()

    private fun continueStackWithExistingCompleteParent(existing: SpptDataNode, newParent: GrowingNodeIndex, previous: Any?, push: () -> Unit): Boolean {
        return when {
            existing.nextInputPosition != newParent.nextInputPositionAfterSkip -> false
            existing.nextInputNoSkip != newParent.nextInputPositionBeforeSkip -> false
            this._continuedWithExisting.add(Pair(newParent, previous)).not() -> false
            else -> {
                if (Debug.CHECK) check(newParent.complete == existing)
                push()
                true
            }
        }
    }

    private fun keepBothCompleteParentsFirstChild(oldParent: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        if (newIsPreferredInItsOption(newParent.complete, listOf(child))) this.treeData.setFirstChildForComplete(newParent.complete, child, true)
        this.addGrowingHeadHeight(previous, newParent)
        return true
    }

    private fun keepBothCompleteParentsLastChild(oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: PrevClass<GrowingNodeIndex>?): Boolean {
        val newChildren = (this.treeData.growingChainOf(oldParent)?.toList() ?: emptyList()) + child
        if (newIsPreferredInItsOption(newParent.complete, newChildren)) this.treeData.setNextChildForCompleteParent(oldParent, newParent.complete, child, true)
        this.addGrowingHeadGraft(previous, newParent)
        return true
    }

    /**
     * The stored complete node that [newParent] is merged with: the preferred node of its rule and start. Keeping a second option of an
     * ambiguous choice (`||`) leaves no preferred node, so for such a rule the stored node of the same span is used: without it the next
     * tree of the node would be stored as a fresh node and replace the trees of all its options.
     */
    private fun existingCompleteFor(newParent: SpptDataNode): SpptDataNode? {
        val preferred = this.treeData.preferred(newParent)
        if (null != preferred) return preferred
        val rule = newParent.rule as RuntimeRule
        val isAmbiguousChoice = rule.isChoice && (rule.rhs as? RuntimeRuleRhsChoice)?.choiceKind == RuntimeRuleChoiceKind.AMBIGUOUS
        return if (isAmbiguousChoice && this.treeData.complete.childrenFor(newParent).isNotEmpty()) newParent else null
    }

    /**
     * An ambiguous choice (`||`) keeps exactly one tree per option (formal definition Def treeorder): when its option already has a tree,
     * the new one is kept only if it is greater by the order within the option, so the tree kept does not depend on which came first.
     */
    private fun newIsPreferredInItsOption(newParent: SpptDataNode, newChildren: List<SpptDataNode>): Boolean {
        val existing = this.treeData.complete.childrenFor(newParent).firstOrNull { it.first == newParent.option }?.second ?: return true
        return existing != newChildren && compareGrowingAlternatives(newChildren, existing, listKindOf(newParent.rule)) > 0
    }

    private fun useExistingCompleteParentFirstChild(newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        //this.treeData.setFirstChildForComplete(oldParent.complete, child, false)
        //this.addGrowingHead(previous, oldParent)
        this.addGrowingHeadHeight(previous, newParent)
        return true
    }

    private fun useExistingCompleteParentLastChild(newParent: GrowingNodeIndex, child: SpptDataNode, previous: PrevClass<GrowingNodeIndex>?): Boolean {
        //this.treeData.setInCompleteParentChildAt(oldParent, oldParent.complete, child, false)
        //this.addGrowingHead(previous, oldParent)
        this.addGrowingHeadGraft(previous, newParent)
        return true
    }

    /**
     * The merge decision could not decide between the existing complete node and the new one
     * (same rule, start, end and option, e.g. different splits of the input between concatenation children).
     * Keeping whichever came first makes the tree depend on the order of the parse
     * (pre-built vs on-demand automaton, earlier parses with the same processor),
     * so the children are chosen with the same order independent rule as for growing nodes, see [compareChildAlternatives].
     */
    private fun chooseUndecidableCompleteParentFirstChild(existing: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        val newChildren = listOf(child)
        if (newIsPreferredAlternative(existing, newChildren)) {
            this.treeData.setFirstChildForComplete(newParent.complete, child, false)
        }
        this.addGrowingHeadHeight(previous, newParent)
        return true
    }

    /** see [chooseUndecidableCompleteParentFirstChild] */
    private fun chooseUndecidableCompleteParentLastChild(existing: SpptDataNode, oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: PrevClass<GrowingNodeIndex>?): Boolean {
        val chain = this.treeData.growingChainOf(oldParent)
        if (null != chain) {
            val newChildren = chain.toList() + child
            if (newIsPreferredAlternative(existing, newChildren)) {
                this.treeData.setNextChildForCompleteParent(oldParent, newParent.complete, child, false)
            }
        }
        this.addGrowingHeadGraft(previous, newParent)
        return true
    }

    private fun newIsPreferredAlternative(existing: SpptDataNode, newChildren: List<SpptDataNode>): Boolean {
        val existingAlternatives = this.treeData.complete.childrenFor(existing)
        return when (existingAlternatives.size) {
            1 -> {
                val existingChildren = existingAlternatives[0].second
                existingChildren != newChildren && compareGrowingAlternatives(newChildren, existingChildren, listKindOf(existing.rule)) > 0
            }
            else -> false // none, or ambiguous alternatives kept on purpose: leave as is
        }
    }

    // TODO: a meeting rule that prefers the alternative with more list children was tried (2026-11-22) and changed Dot trees (Cluster.dot); revisit after release.
    private fun mergeDecisionOnLength(existingParent: SpptDataNode, newParent: SpptDataNode, reasonList:List<MergeReason>,ifEqual: (reasonList:List<MergeReason>) -> MergeDecision): MergeDecision {
        val newReasonList = reasonList+MergeReason.LENGTH
        val existingLength = existingParent.nextInputPosition - existingParent.startPosition
        val newLength = newParent.nextInputPosition - newParent.startPosition
        return when {
            newLength > existingLength -> MergeDecision(newReasonList,MergeChoice.PREFER_NEW, "$newLength > $existingLength")
            newLength < existingLength -> MergeDecision(newReasonList,MergeChoice.PREFER_EXISTING, "$newLength < $existingLength")
            else -> ifEqual(newReasonList)
        }
    }

    /** later line wins (PF4): > 0 when option [a] of the choice [rule] comes first, < 0 when [b] does, 0 when the lines do not decide */
    private fun compareByLine(rule: RuntimeRule, a: OptionNum, b: OptionNum): Int {
        val f = choiceOptionRank ?: return 0
        val ra = f(rule, a)
        val rb = f(rule, b)
        return when {
            null == ra && null == rb -> 0
            null == rb -> 1
            null == ra -> -1
            else -> ra.compareTo(rb)
        }
    }

    private fun mergeDecisionOnPriority(existingParent: SpptDataNode, newParent: SpptDataNode, reasonList:List<MergeReason>, ifEqual: (reasonList:List<MergeReason>) -> MergeDecision): MergeDecision {
        if (Debug.CHECK) check(existingParent.rule.isChoice && newParent.rule.isChoice && existingParent.rule == newParent.rule) //are we comparing things with a choice
        val byLine = compareByLine(newParent.rule as RuntimeRule, newParent.option, existingParent.option)
        if (byLine > 0) return MergeDecision(reasonList + MergeReason.CHOICE_RULE_PRIORITY, MergeChoice.PREFER_NEW, "later preference line")
        if (byLine < 0) return MergeDecision(reasonList + MergeReason.CHOICE_RULE_PRIORITY, MergeChoice.PREFER_EXISTING, "later preference line")
        val newReasonList = reasonList+MergeReason.CHOICE_RULE_PRIORITY
        val existingPriority = existingParent.option.asIndex
        val newPriority = newParent.option.asIndex
        return when {
            newPriority > existingPriority -> MergeDecision(newReasonList,MergeChoice.PREFER_NEW,"$newPriority > $existingPriority")
            newPriority < existingPriority -> MergeDecision(newReasonList,MergeChoice.PREFER_EXISTING,"$newPriority < $existingPriority")
            else -> ifEqual(newReasonList)
        }
    }

    private fun mergeDecisionOnEmpty(existingParent: SpptDataNode, newParent: SpptDataNode, reasonList:List<MergeReason>, ifEqual: ( reasonList:List<MergeReason>) -> MergeDecision): MergeDecision {
        // Reached only when lengths are equal. For an optional this means both sides have length 0
        // (the EMPTY alternative has length 0 by definition; the content alternative reaches here
        // only if its content also matched zero input). On a length tie EMPTY wins over zero-length content.
        val newReasonList = reasonList+MergeReason.OPTIONAL_EMPTY
        val extOption = existingParent.option
        val newOption = newParent.option
        when {
            extOption.isEmpty && newOption.isEmpty.not() -> return MergeDecision(newReasonList,MergeChoice.PREFER_EXISTING,"existing EMPTY wins over zero-length content")
            newOption.isEmpty && extOption.isEmpty.not() -> return MergeDecision(newReasonList,MergeChoice.PREFER_NEW,"new EMPTY wins over zero-length content")
        }
        return ifEqual(newReasonList)
    }

    /**
     * true when one of [children] that spans the same input as [parent] leads, through stored children that also span
     * the same input, back to a node of the same rule and span as [parent].
     * Only possible with a cyclic grammar (a rule that derives itself by single-item steps, e.g. E = 'a' | L ; L = [E / ',']+),
     * which has infinitely many trees; taking such an alternative would make the tree loop.
     */
    private fun leadsBackTo(parent: SpptDataNode, children: List<SpptDataNode>): Boolean {
        val start = parent.startPosition
        val end = parent.nextInputPosition
        fun sameSpan(n: SpptDataNode) = n.startPosition == start && n.nextInputPosition == end
        val visited = mutableSetOf<SpptDataNode>()
        val todo = ArrayDeque(children.filter { sameSpan(it) })
        while (todo.isNotEmpty()) {
            val n = todo.removeFirst()
            if (n.rule == parent.rule) return true
            if (visited.add(n).not()) continue
            // the preferred node of the rule and start can be longer than n (it is the node n is merged with): only one of the same span is n
            val stored = this.treeData.preferred(n)?.takeIf { sameSpan(it) } ?: n
            if (stored.rule.isTerminal) continue
            this.treeData.complete.childrenFor(stored).forEach { (_, ch) -> ch.filter { sameSpan(it) }.forEach { todo.add(it) } }
        }
        return false
    }

    private fun mergeDecision(existingParent: SpptDataNode, newParent: SpptDataNode): MergeDecision {
        return when {
            newParent.rule.isChoice -> {
                val rhs = (newParent.rule as RuntimeRule).rhs
                val choiceKind = when (rhs) {
                    is RuntimeRuleRhsChoice -> rhs.choiceKind
                    else -> null
                }
                //if (Debug.CHECK) check(null != choiceKind) //TODO: could remove this check if always passes
                when (choiceKind!!) {
                    RuntimeRuleChoiceKind.NONE -> error("should never happen")
                    // no dynamic priority (the options chosen inside the children): formal definition Def treeorder (C19);
                    // an equal option is decided by the children, see chooseUndecidableCompleteParent*
                    RuntimeRuleChoiceKind.LONGEST_PRIORITY -> mergeDecisionOnLength(existingParent, newParent, emptyList()) { rl ->
                        mergeDecisionOnPriority(existingParent, newParent,rl) { rl2 ->
                            MergeDecision(rl2, MergeChoice.UNDECIDABLE, "same length and option")
                        }
                    }

                    RuntimeRuleChoiceKind.AMBIGUOUS -> MergeDecision(listOf( MergeReason.CHOICE_RULE_AMBIGUOUS),MergeChoice.KEEP_BOTH_AS_ALTERNATIVES,"")
                }
            }

            // list: longest, then more items (lists produce flat lists, David P7; the real count of items, an empty list has 0),
            // then the order independent child rule: both decided from the children (see chooseUndecidableCompleteParent*),
            // the same order as for growing list nodes (compareGrowingAlternatives), formal definition Def treeorder
            newParent.rule.isList -> mergeDecisionOnLength(existingParent, newParent, emptyList()) { rl1 ->
                MergeDecision(rl1, MergeChoice.UNDECIDABLE, "same length")
            }

            // optional: longest match wins; on a length tie EMPTY beats zero-length content
            newParent.rule.isOptional -> mergeDecisionOnLength(existingParent, newParent, emptyList()) { rl ->
                mergeDecisionOnEmpty(existingParent, newParent, rl) { rl2->
                    MergeDecision(rl2,MergeChoice.UNDECIDABLE,"both EMPTY or both 0 length")
                }
            }

            // concatenation: no dynamic priority of the children (lists are greedy),
            // TODO: possible future enhancement: a syntax for a non-greedy list
            // an equal length is decided by the order independent child rule, see chooseUndecidableCompleteParent*
            else -> mergeDecisionOnLength(existingParent, newParent, emptyList()) { rl ->
                MergeDecision(rl, MergeChoice.UNDECIDABLE, "same length")
            }
        }
    }

    fun previousOf(gn: GrowingNodeIndex): Set<GrowingNodeIndex> = this._gss.peekPrevious(gn)

    /**
     * Used when streaming, to keep memory flat: forget the index entries that can not be looked up again,
     * i.e. those whose next input position is before [position], the smallest next input position of any head.
     */
    internal fun dropIncompleteIndexBefore(position: Int) {
        this._incompleteByPosition.keys.removeAll { it.second < position }
    }

    /**
     * Every incomplete node created in this parse (and not dropped from the index for streaming) with the state, start and
     * next input position of [gn], whatever its runtime lookahead, including [gn]; also those no longer in the GSS.
     */
    fun incompleteGroupOf(gn: GrowingNodeIndex): List<GrowingNodeIndex> =
        this._incompleteByPosition[Pair(gn.startPosition, gn.nextInputPositionAfterSkip)]?.filter { it.state == gn.state } ?: emptyList()

    /**
     * Other incomplete nodes still in the GSS that cover the same input as 'gn'
     * (same start, same next input position, same number of children) but are in a different parser state.
     */
    fun siblingsOf(gn: GrowingNodeIndex): Set<GrowingNodeIndex> {
        val all = this._incompleteByPosition[Pair(gn.startPosition, gn.nextInputPositionAfterSkip)] ?: return emptySet()
        return all.filter { it != gn && it.state != gn.state && it.numNonSkipChildren == gn.numNonSkipChildren && this._gss.contains(it) }.toSet()
    }

    /**
     * START
     */
    fun start(goalState: ParserState, startPosition: Int, runtimeLookahead: Set<LookaheadSet>, initialSkipData: TreeData?): GrowingNodeIndex {
        this._continuedWithExisting.clear()
        val nextInputPositionAfterSkip = initialSkipData?.root?.nextInputPosition ?: startPosition
        val st = this.createGrowingNodeIndex(goalState, runtimeLookahead, nextInputPositionAfterSkip, nextInputPositionAfterSkip, nextInputPositionAfterSkip, 0, emptyList(), null)
        this._gss.root(st)
        this.treeData.initialise(st, initialSkipData)
        return st
    }

    /**
     * WIDTH
     *
     * return true if grown (always grows)
     */
    fun pushToStackOf(
        head: GrowingNodeIndex,
        newState: ParserState,
        runtimeLookaheadSet: Set<LookaheadSet>,
        startPosition: Int,
        nextInputPosition: Int,
        skipData: TreeData?
    ): Boolean {
        val nextInputPositionAfterSkip = skipData?.root?.nextInputPosition ?: nextInputPosition
        val newHead = this.createGrowingNodeIndex(newState, runtimeLookaheadSet, startPosition, nextInputPosition, nextInputPositionAfterSkip, 0, emptyList(), head.state)
        if (null != skipData) {
            this.treeData.setSkipDataAfter(newHead.complete, skipData)
        }
        this.addGrowingHeadWidth(head, newHead)
        return true
    }

    /**
     * EMBED
     *
     * return true if grown (always grows)
     */
    // for embedded segments
    fun pushEmbeddedToStackOf(
        head: GrowingNodeIndex,
        newState: ParserState,
        runtimeLookaheadSet: Set<LookaheadSet>,
        startPosition: Int,
        nextInputPosition: Int,
        embeddedTreeData: TreeData,
        skipData: TreeData?
    ): Boolean {
        val nextInputPositionAfterSkip = skipData?.root?.nextInputPosition ?: nextInputPosition
        val newHead = this.createGrowingNodeIndex(newState, runtimeLookaheadSet, startPosition, nextInputPosition, nextInputPositionAfterSkip, 0, emptyList(), head.state)
        if (null != skipData) {
            this.treeData.setSkipDataAfter(newHead.complete, skipData)
        }
        val children = embeddedTreeData.childrenFor(embeddedTreeData.root!!)
        val child = children.first().second[0]
        this.treeData.setEmbeddedChild(newHead.complete, child, embeddedTreeData)

        this.addGrowingHeadWidth(head, newHead)
        return true
    }

    /**
     * HEIGHT
     *
     * return true if grown
     */
    fun createWithFirstChild(
        head: GrowingNodeIndex,
        previous: GrowingNodeIndex,
        parentState: ParserState,
        parentRuntimeLookaheadSet: Set<LookaheadSet>,
        prefMark: Any? = null, // the preference mark of the new node (see PreferenceMarks)
//        buildSPPT: Boolean //TODO:
    ): Boolean {
        if (Debug.CHECK) check(head.isComplete)
        val child = childFor(parentState, 0, head)
        val childrenPriorities = when {
            head.state.isChoice -> listOf(head.state.priorityList)
            head.state.isOptional -> listOf(head.state.priorityList)
            head.state.isList -> listOf(head.state.priorityList)
            else -> emptyList()
        }
        val parent = this.createGrowingNodeIndex(
            parentState,
            parentRuntimeLookaheadSet,
            head.startPosition,
            head.nextInputPositionBeforeSkip,
            head.nextInputPositionAfterSkip,
            1,
            childrenPriorities,
            previous.state,
            parentState.firstRule.isListSimple && head.isEmptyMatch,
            parentState.firstRule.isListSeparated && head.isEmptyMatch,
            pathFirst(parentState, head),
            prefMark
        )
        return if (parent.isComplete) {
            val newParent = parent.complete
            recordVersions(parent, listOf(child), null, leadsBackTo(newParent, listOf(child)))
            val existingComplete = existingCompleteFor(newParent)
            if (null != existingComplete) {
                // already completed this parent - should we use new or existing parent
                val isLoop = leadsBackTo(newParent, listOf(child))
                val md = when {
                    // loop-free tree (David Q11, 2026-11-22): never take an alternative that leads back to this node over the same span
                    isLoop && existingComplete == newParent -> MergeDecision(emptyList(), MergeChoice.PREFER_EXISTING, "new alternative is a loop")
                    else -> this.mergeDecision(existingComplete, newParent)
                }
                // keyword tree choice: a tree of the same node is kept, the choice is made when the tree is read out
                val sameSpan = existingComplete == newParent
                if (sameSpan && isLoop.not()) kwRecordMerge(existingComplete, newParent, listOf(child), null)
                // a loop is kept for the read-out along the path, for a node on a same-span cycle (F4, see cycleReadOut)
                if (sameSpan && isLoop) cycleRecordLoop(newParent, listOf(child), null)
                //println("MergeDecision-F on ${existingComplete} vs $newParent = ${md.choice} : ${md.reason} ${md.text}")
                val res = when (md.choice) {
                    MergeChoice.PREFER_NEW -> preferNewCompleteParentFirstChild(existingComplete, parent, child, previous)
                    MergeChoice.PREFER_EXISTING -> preferExistingCompleteParentFirstChild(existingComplete, parent, child, previous)
                    MergeChoice.KEEP_BOTH_AS_ALTERNATIVES -> {
                        onAmbiguity?.invoke(existingComplete) { listOf(child) }
                        keepBothCompleteParentsFirstChild(existingComplete, parent, child, previous)
                    }
                    MergeChoice.UNDECIDABLE -> {
                        onAmbiguity?.invoke(existingComplete) { listOf(child) }
                        chooseUndecidableCompleteParentFirstChild(existingComplete, parent, child, previous)
                        //keepBothCompleteParentsFirstChild(existingComplete, parent, child, previous)
                    }
                }
                if (sameSpan.not() && (MergeChoice.PREFER_NEW == md.choice || MergeChoice.KEEP_BOTH_AS_ALTERNATIVES == md.choice)) kwRecordFresh(newParent, null)
                res
            } else {
                this.treeData.setFirstChildForComplete(newParent, child, false)
                kwRecordFresh(newParent, null)
                this.addGrowingHeadHeight(previous, parent)
                true
            }
        } else {
            this.treeData.setFirstChildForGrowing(parent, child)
            this.addGrowingHeadHeight(previous, parent)
            true
        }
    }

    /**
     * GRAFT
     *
     * return true if grown
     */
    fun growNextChild(
        head: GrowingNodeIndex,
        previous: GrowingNodeIndex,
        prevClass: PrevClass<GrowingNodeIndex>?, // the class of previous's previous set the graft is taken for; null: previous is the start node
        newParentState: ParserState,
        newParentRuntimeLookaheadSet: Set<LookaheadSet>,
        prefMark: Any? = null, // the preference mark of the new node (see PreferenceMarks)
        //buildSPPT: Boolean  //TODO:
    ): Boolean {
        if (Debug.CHECK) check(head.isComplete)
        val child = childFor(newParentState, previous.numNonSkipChildren, head)
        val newParentNumNonSkipChildren = previous.numNonSkipChildren + 1
        val childPrio = when {
            head.state.isChoice -> listOf(head.state.priorityList)
            head.state.isOptional -> listOf(head.state.priorityList)
            head.state.isList -> listOf(head.state.priorityList)
            else -> emptyList()
        }
        val childrenPriorities: List<List<Int>> = previous.childrenPriorities.plus(childPrio)
        // an empty child starts after the skip that follows the previous children, so it does not move the end before skip
        // (TF8, David 2026-12-24: 'T = a b?' on "a " ends at "a", not after the skip); the end before skip is not part of node identity
        val nextInputPositionBeforeSkip = if (head.isEmptyMatch) previous.nextInputPositionBeforeSkip else head.nextInputPositionBeforeSkip
        val parent = this.createGrowingNodeIndex(
            newParentState,
            newParentRuntimeLookaheadSet,
            previous.startPosition,
            nextInputPositionBeforeSkip,
            head.nextInputPositionAfterSkip,
            newParentNumNonSkipChildren,
            childrenPriorities,
            prevClass?.state as ParserState?,
            when {
                newParentState.firstRule.isListSimple -> previous.listEmpty || head.isEmptyMatch
                // an empty item and separator next to each other
                newParentState.firstRule.isListSeparated -> previous.listEmpty || (head.isEmptyMatch && previous.listLastEmpty)
                else -> false
            },
            newParentState.firstRule.isListSeparated && head.isEmptyMatch,
            pathNext(newParentState, previous, head),
            prefMark
        )

        return if (parent.isComplete) {
            val newParent = parent.complete
            if (null != parent.pathVersion) {
                val prevChain = this.treeData.growingChainOf(previous)
                val isLoop = leadsBackTo(newParent, listOf(child))
                if (null != prevChain) recordVersions(parent, null, prevChain.append(child), isLoop) else recordVersions(parent, listOf(child), null, isLoop)
            }
            val existingComplete = existingCompleteFor(newParent)
            if (null != existingComplete) {
                val isLoop = leadsBackTo(newParent, listOf(child))
                val md = when {
                    // loop-free tree, see growNextParent (only the last child can span the whole node)
                    isLoop && existingComplete == newParent -> MergeDecision(emptyList(), MergeChoice.PREFER_EXISTING, "new alternative is a loop")
                    else -> this.mergeDecision(existingComplete, newParent)
                }
                // keyword tree choice: a tree of the same node is kept, the choice is made when the tree is read out
                val sameSpan = existingComplete == newParent
                if (sameSpan) {
                    val prevChain = this.treeData.growingChainOf(previous)
                    when {
                        // a loop is kept for the read-out along the path, for a node on a same-span cycle (F4, see cycleReadOut)
                        isLoop -> if (null != prevChain) cycleRecordLoop(newParent, null, prevChain.append(child)) else cycleRecordLoop(newParent, listOf(child), null)
                        null != prevChain -> kwRecordMerge(existingComplete, newParent, null, prevChain.append(child))
                        else -> kwRecordMerge(existingComplete, newParent, listOf(child), null)
                    }
                }
                //println("MergeDecision-N on ${existingComplete} vs $newParent = ${md.choice} : ${md.reason} ${md.text}")
                val res = when (md.choice) {
                    MergeChoice.PREFER_NEW -> preferNewCompleteParentLastChild(previous, parent, child, prevClass)
                    MergeChoice.PREFER_EXISTING -> preferExistingCompleteParentLastChild(existingComplete, previous, parent, child, prevClass)
                    MergeChoice.KEEP_BOTH_AS_ALTERNATIVES -> {
                        onAmbiguity?.invoke(existingComplete) { (this.treeData.growingChainOf(previous)?.toList() ?: emptyList()) + child }
                        keepBothCompleteParentsLastChild(previous, parent, child, prevClass)
                    }
                    MergeChoice.UNDECIDABLE -> {
                        onAmbiguity?.invoke(existingComplete) { (this.treeData.growingChainOf(previous)?.toList() ?: emptyList()) + child }
                        chooseUndecidableCompleteParentLastChild(existingComplete, previous, parent, child, prevClass)
                        //keepBothCompleteParentsLastChild(previous, parent, child, prevClass)
                    }
                }
                if (sameSpan.not() && (MergeChoice.PREFER_NEW == md.choice || MergeChoice.KEEP_BOTH_AS_ALTERNATIVES == md.choice)) kwRecordFresh(newParent, this.treeData.lastCompletedChain)
                res
            } else {
                this.treeData.setNextChildForCompleteParent(previous, newParent, child, false)
                kwRecordFresh(newParent, this.treeData.lastCompletedChain)
                this.addGrowingHeadGraft(prevClass, parent)
                true
            }
        } else {
            this.treeData.setNextChildForGrowingParent(previous, parent, child)
            this.addGrowingHeadGraft(prevClass, parent)
            true
        }
    }

    // number of GSS nodes above which the next sweep is done (doubled after each sweep, so sweeping is amortised O(1) per node)
    private var _sweepAt = 1024

    /**
     * Called between positions (every head ends after every node made so far, and no deferred work is held):
     * with shared previous sets nothing is removed from the GSS while a node can still be used (Lemma sharedprev),
     * so nodes and growing tree data are released here, once they can no longer be reached from a head
     * or from an incomplete node that ends at or after [keepIncompleteFrom] (skip-required checks still read those).
     * When there are no heads left, everything is released.
     */
    fun releaseUnusable(keepIncompleteFrom: () -> Int) {
        when {
            this._gss.hasNextHead.not() -> this._gss.releaseAll { n -> dropGrowingTreeData(n) }
            this._gss.numberOfNodes > _sweepAt -> {
                val from = keepIncompleteFrom()
                this._gss.sweep({ n -> n.isComplete.not() && n.nextInputPositionAfterSkip >= from }) { n -> dropGrowingTreeData(n) }
                _sweepAt = maxOf(1024, 2 * this._gss.numberOfNodes)
            }
            else -> Unit
        }
    }

    fun dropGrowingTreeData(head: GrowingNodeIndex) {
        if (head.isLeaf.not() && head.isComplete.not()) {
            when {
                //head.isComplete -> treeData.removeTreeComplete(head.complete)
                else -> treeData.removeTreeGrowing(head)
            }
        }
    }

    fun dropStackWithHead(head: GrowingNodeIndex) {
        // ends the head only: nothing is removed from the shared previous sets (Lemma sharedprev)
        this._gss.dropHead(head)
    }

    /**
     * eotLookahead && runtimeLookahead must not include RT
     */
    /**
     * Error recovery (issue #20): every guard check at this position counts as passed (formal proof Def relaxed). -1 = none.
     */
    var relaxedAt: Int = -1

    fun isLookingAt(lookaheadGuard: LookaheadSet, eotLookahead: LookaheadSet, runtimeLookahead: LookaheadSet, nextInputPosition: Int): Boolean {
        return when {
            nextInputPosition == relaxedAt -> true
            lookaheadGuard.matchANY -> true
            runtimeLookahead.includesRT -> error("Runtime lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            eotLookahead.includesRT -> error("EOT lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            else -> {
                // the resolved set depends only on the three (immutable, interned) lookahead sets, so it is computed once per parse
                val lhs = _resolvedForLookingAt.getOrPut(lookaheadGuard, eotLookahead, runtimeLookahead) {
                    val rtResolved = runtimeLookahead.resolve(eotLookahead, runtimeLookahead)
                    resolvedLookahead(lookaheadGuard.resolve(eotLookahead, rtResolved))
                }
                isLookingAtResolved(lhs, nextInputPosition)
            }
        }
    }

    private val _resolvedForLookingAt = ResolvedLookaheadMemo<LookaheadSet, ResolvedLookahead>()

    /** a resolved lookahead set of this parse, numbered so that the result of checking it at a position can be remembered */
    class ResolvedLookahead(val part: LookaheadSetPart, val id: Int) {
        /** the dense indices of part.content in an OnDemand scanner, computed when first needed */
        internal var dense: IntArray? = null
    }

    private var _nextResolvedId = 0
    fun resolvedLookahead(part: LookaheadSetPart) = ResolvedLookahead(part, _nextResolvedId++)

    fun isLookingAtResolved(lhs: ResolvedLookahead, nextInputPosition: Int): Boolean {
        val sc = this.scanner
        val part = lhs.part
        return when {
            sc !is ScannerOnDemand -> isLookingAtResolved(part, nextInputPosition)
            nextInputPosition == relaxedAt -> true
            part.matchANY -> true
            part.includesEOT && sc.isEnd(sentence, nextInputPosition) -> true
            part.content.isEmpty() -> false
            else -> {
                val dense = lhs.dense ?: sc.denseIndicesOf(part.content).also { lhs.dense = it }
                sc.isLookingAtAnyDense(sentence, nextInputPosition, dense)
            }
        }
    }

    /**
     * true if the next token at nextInputPosition is one of the (already resolved, no RT) lookahead 'lhs'
     */
    fun isLookingAtResolved(lhs: LookaheadSetPart, nextInputPosition: Int): Boolean = when {
        nextInputPosition == relaxedAt -> true
        lhs.matchANY -> true
        lhs.includesEOT && this.scanner.isEnd(sentence, nextInputPosition) -> true
        lhs.content.isEmpty() -> false
        else -> when (val sc = this.scanner) {
            is ScannerClassic -> sc.isLookingAtAny(sentence, nextInputPosition, lhs.content, lhs.hasEmptyTerminal)
            else -> lhs.content.any { sc.isLookingAt(sentence, nextInputPosition, it) }
        }
    }

    /**
     * eotLookahead && runtimeLookahead must not include RT
     */
    fun isLookingAt(lookaheadGuard: LookaheadSetPart, eotLookahead: LookaheadSetPart, runtimeLookahead: LookaheadSetPart, nextInputPosition: Int): Boolean {
        return when {
            nextInputPosition == relaxedAt -> true
            lookaheadGuard.matchANY -> true
            runtimeLookahead.includesRT -> error("Runtime lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            eotLookahead.includesRT -> error("EOT lookahead must be real lookahead values") //TODO: could remove this for speed, it should never happen
            else -> {
                val rtResolved = runtimeLookahead.resolve(eotLookahead, runtimeLookahead)
                val lhs = lookaheadGuard.resolve(eotLookahead, rtResolved)
                when {
                    lhs.matchANY -> true
                    lhs.includesEOT && this.scanner.isEnd(sentence, nextInputPosition) -> true
                    lhs.content.isEmpty() -> false
                    else -> lhs.content.any { this.scanner.isLookingAt(sentence, nextInputPosition, it) }
                }
            }
        }
    }

    /**
     * GOAL
     */
    fun recordGoal(goal: GrowingNodeIndex) {
        doRecordGoal(goal.complete)
    }

    private fun doRecordGoal(goal: SpptDataNode) {
        this.treeData.complete.setRootTo(goal)
        this._goals.add(goal)
        this.goalMatchedAll = this.scanner.isEnd(sentence, goal.nextInputPosition)
    }

    private fun prevOfToString(n: GrowingNodeIndex): String {
        val prev = this._gss.peekPrevious(n).toList()
        return when {
            prev.isEmpty() -> ""
            1 == prev.size -> {
                val p = prev.first()
                " --> $p${this.prevOfToString(p)}"
            }

            else -> {
                val p = prev.first()
                " -${prev.size}-> $p${this.prevOfToString(p)}"
            }
        }
    }

    override fun toString(): String {
        val heads = this._gss.heads
        return "Heads [${heads.size}] \n" + heads.joinToString(separator = "\n") { h ->
            val p = this.prevOfToString(h)
            "  ${h}$p"
        }
    }
}
