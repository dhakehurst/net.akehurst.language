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
import net.akehurst.language.automaton.leftcorner.LookaheadSetsKey
import net.akehurst.language.automaton.leftcorner.ParserState
import net.akehurst.kotlinx.collections.binaryHeap
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.scanner.common.ScannerClassic
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.api.TreeData
import net.akehurst.language.sppt.treedata.TreeDataGrowing
import net.akehurst.language.sppt.treedata.compareChildAlternatives

internal class ParseGraph(
    val sentence: Sentence,
    val scanner: Scanner,
    val stateSetNumber: Int
) {

    companion object {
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
    var _gss = GraphStructuredStack<GrowingNodeIndex>(binaryHeap { parent, child ->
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
    }, keepRegrowHeads = true)

    var treeData = TreeDataGrowing<GrowingNodeIndex, SpptDataNode>(stateSetNumber)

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

    val isEmpty: Boolean get() = _gss.isEmpty && treeData.isClean

    fun createGrowingNodeIndex(
        state: ParserState,
        runtimeLookaheadSet: Set<LookaheadSet>,
        startPosition: Int,
        nextInputPositionBeforeSkip: Int,
        nextInputPositionAfterSkip: Int,
        numNonSkipChildren: Int,
        childrenPriorities: List<List<Int>> //maybe may a map, so we can have lists of priorities of preferred descendants!
    ): GrowingNodeIndex {
        val listSize = GrowingNodeIndex.listSize(state.runtimeRules.first(), numNonSkipChildren)
        return GrowingNodeIndex(
            runtimeState = RuntimeState(state, runtimeLookaheadSet),
            startPosition = startPosition,
            nextInputPositionBeforeSkip = nextInputPositionBeforeSkip,
            nextInputPositionAfterSkip = nextInputPositionAfterSkip,
            numNonSkipChildren = listSize,
            childrenPriorities = childrenPriorities
        )
    }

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
        val (cur, prev, rhd) = trip
        this._gss.pushTriple(cur, prev, rhd)
    }

    fun reset() {
        this.scanner.reset()
        //       this.completeNodes.clear()
        this._gss.clear()
        this._goals.clear()
        this._incompleteByPosition.clear()
        this.treeData = TreeDataGrowing(stateSetNumber)
    }

    /**
     * return next if a new head was created else oldHead
     */
    private fun addGrowingHead(oldHead: GrowingNodeIndex?, next: GrowingNodeIndex) {
        if (next.isComplete.not()) {
            this._incompleteByPosition.getOrPut(Pair(next.startPosition, next.nextInputPositionAfterSkip)) { hashSetOf() }.add(next)
        }
        when {
            null == oldHead -> {
                this._gss.root(next)
            }

            else -> {
                //this._growingHeadHeap.remove(oldHead)
                val new = this._gss.push(oldHead, next) // true if this._gss.contains(next)==false
                //if (new) {
                //    this._growingHeadHeap[next] = next
                //} else {
                //
                //}
            }
        }
    }

    fun dropGrowingHead(head: GrowingNodeIndex): Set<GrowingNodeIndex> {
        return this._gss.pop(head)
    }

    private fun preferNewCompleteParentFirstChild(oldParent: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        this.treeData.setFirstChildForComplete(newParent.complete, child, false)
        //this.dropGrowingHead(oldParent.gni!!) //TODO: do we need to do this...would one be growing ?
        this.addGrowingHead(previous, newParent)
        return true
    }

    private fun preferNewCompleteParentLastChild(oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex?): Boolean {
        // addNewPreferredTreeData(null, newParent, child)
        //createNewHeadAndDropExisting(oldParent, newParent, previous)
        this.treeData.setNextChildForCompleteParent(oldParent, newParent.complete, child, false)
        this.dropGrowingHead(oldParent) //TODO: do we need to do this...would one be growing ?
        this.addGrowingHead(previous, newParent)
        return true
    }

    private fun preferExistingCompleteParentFirstChild(oldParent: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        // ( dropNewHeadAndKeepExisting )
        // don't change TreeData
        // keep oldParent - no need to do anything with it
        // newParent should not have been added to anything......what if it already has been, should we remove it ?
        // child is the head we are not growing...will be removed later if not grown by other transitions
        return continueStackWithExistingCompleteParent(oldParent, newParent, previous)
    }

    private fun preferExistingCompleteParentLastChild(existing: SpptDataNode, oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex?): Boolean {
        // ( dropNewHeadAndKeepExisting )
        // don't change TreeData
        // keep oldParent - no need to do anything with it
        // newParent should not have been added to anything......what if it already has been, should we remove it ?
        // child is the head we are not growing...will be removed later if not grown by other transitions
        return continueStackWithExistingCompleteParent(existing, newParent, previous)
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
    private val _continuedWithExisting = mutableSetOf<Pair<GrowingNodeIndex, GrowingNodeIndex?>>()

    private fun continueStackWithExistingCompleteParent(existing: SpptDataNode, newParent: GrowingNodeIndex, previous: GrowingNodeIndex?): Boolean {
        return when {
            existing.nextInputPosition != newParent.nextInputPositionAfterSkip -> false
            existing.nextInputNoSkip != newParent.nextInputPositionBeforeSkip -> false
            this._continuedWithExisting.add(Pair(newParent, previous)).not() -> false
            else -> {
                if (Debug.CHECK) check(newParent.complete == existing)
                this.addGrowingHead(previous, newParent)
                true
            }
        }
    }

    private fun keepBothCompleteParentsFirstChild(oldParent: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        this.treeData.setFirstChildForComplete(newParent.complete, child, true)
        this.addGrowingHead(previous, newParent)
        return true
    }

    private fun keepBothCompleteParentsLastChild(oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex?): Boolean {
        this.treeData.setNextChildForCompleteParent(oldParent, newParent.complete, child, true)
        this.addGrowingHead(previous, newParent)
        return true
    }

    private fun useExistingCompleteParentFirstChild(newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        //this.treeData.setFirstChildForComplete(oldParent.complete, child, false)
        //this.addGrowingHead(previous, oldParent)
        this.addGrowingHead(previous, newParent)
        return true
    }

    private fun useExistingCompleteParentLastChild(newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex?): Boolean {
        //this.treeData.setInCompleteParentChildAt(oldParent, oldParent.complete, child, false)
        //this.addGrowingHead(previous, oldParent)
        this.addGrowingHead(previous, newParent)
        return true
    }

    /**
     * The merge decision could not decide between the existing complete node and the new one
     * (same rule, start, end, option and dynamic priority, e.g. different splits of the input between concatenation children).
     * Keeping whichever came first makes the tree depend on the order of the parse
     * (pre-built vs on-demand automaton, earlier parses with the same processor),
     * so the children are chosen with the same order independent rule as for growing nodes, see [compareChildAlternatives].
     */
    private fun chooseUndecidableCompleteParentFirstChild(existing: SpptDataNode, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex): Boolean {
        val newChildren = listOf(child)
        if (newIsPreferredAlternative(existing, newChildren)) {
            this.treeData.setFirstChildForComplete(newParent.complete, child, false)
        }
        this.addGrowingHead(previous, newParent)
        return true
    }

    /** see [chooseUndecidableCompleteParentFirstChild] */
    private fun chooseUndecidableCompleteParentLastChild(existing: SpptDataNode, oldParent: GrowingNodeIndex, newParent: GrowingNodeIndex, child: SpptDataNode, previous: GrowingNodeIndex?): Boolean {
        val chain = this.treeData.growingChainOf(oldParent)
        if (null != chain) {
            val newChildren = chain.toList() + child
            if (newIsPreferredAlternative(existing, newChildren)) {
                this.treeData.setNextChildForCompleteParent(oldParent, newParent.complete, child, false)
            }
        }
        this.addGrowingHead(previous, newParent)
        return true
    }

    private fun newIsPreferredAlternative(existing: SpptDataNode, newChildren: List<SpptDataNode>): Boolean {
        val existingAlternatives = this.treeData.complete.childrenFor(existing)
        return when (existingAlternatives.size) {
            1 -> {
                val existingChildren = existingAlternatives[0].second
                existingChildren != newChildren && compareChildAlternatives(newChildren, existingChildren) > 0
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

    private fun mergeDecisionOnPriority(existingParent: SpptDataNode, newParent: SpptDataNode, reasonList:List<MergeReason>, ifEqual: (reasonList:List<MergeReason>) -> MergeDecision): MergeDecision {
        if (Debug.CHECK) check(existingParent.rule.isChoice && newParent.rule.isChoice && existingParent.rule == newParent.rule) //are we comparing things with a choice
        val newReasonList = reasonList+MergeReason.CHOICE_RULE_PRIORITY
        val existingPriority = existingParent.option.asIndex
        val newPriority = newParent.option.asIndex
        return when {
            newPriority > existingPriority -> MergeDecision(newReasonList,MergeChoice.PREFER_NEW,"$newPriority > $existingPriority")
            newPriority < existingPriority -> MergeDecision(newReasonList,MergeChoice.PREFER_EXISTING,"$newPriority < $existingPriority")
            else -> ifEqual(newReasonList)
        }
    }

    private fun  mergeDecisionOnNumberOfChildren(existingParent: SpptDataNode, newParent: SpptDataNode, reasonList:List<MergeReason>, ifEqual: (reasonList:List<MergeReason>) -> MergeDecision): MergeDecision {
        val newReasonList = reasonList+MergeReason.NUM_NON_SKIP_CHILDREN
        val newNumCh = newParent.dynamicPriority.size //TODO: really need number of non-skip children!
        val extNumCh = existingParent.dynamicPriority.size //TODO: really need number of non-skip children!
        return when {
            newNumCh > extNumCh -> return MergeDecision(newReasonList,MergeChoice.PREFER_NEW, "${newNumCh} > ${extNumCh}")
            newNumCh < extNumCh -> return MergeDecision(newReasonList,MergeChoice.PREFER_EXISTING, "${newNumCh} < ${extNumCh}")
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

    // TODO: possibly remove dynamic priority (and collecting childrenPriorities) to save time; priorities of children
    //  can not decide well without looking at the whole tree. Kept for choice and list nodes for now (2026-11-16):
    //  without it test_leftRecursive aa/aaa never terminate and test_n_P_Im gives nested trees, so it needs a replacement first.
    private fun mergeDecisionOnDynamicPriority(existingParent: SpptDataNode, newParent: SpptDataNode, reasonList:List<MergeReason>, ifEqual: ( reasonList:List<MergeReason>) -> MergeDecision): MergeDecision {
        val newReasonList = reasonList+MergeReason.DYNAMIC_PRIORITY
        val extList = existingParent.dynamicPriority
        val newList = newParent.dynamicPriority
        for (i in 0 until minOf(extList.size, newList.size)) {
            val e = extList[i]
            val n = newList[i]
            when {
                n > e -> return MergeDecision(newReasonList,MergeChoice.PREFER_NEW, "${newList} > ${extList}")
                n < e -> return MergeDecision(newReasonList,MergeChoice.PREFER_EXISTING, "${newList} < ${extList}")
                else -> Unit
            }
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
            val stored = this.treeData.preferred(n) ?: n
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
                    RuntimeRuleChoiceKind.LONGEST_PRIORITY -> mergeDecisionOnLength(existingParent, newParent, emptyList()) { rl ->
                        mergeDecisionOnPriority(existingParent, newParent,rl) { rl2 ->
                            mergeDecisionOnDynamicPriority(existingParent, newParent, rl2) { rl3 ->
                                MergeDecision(rl3, MergeChoice.UNDECIDABLE, "${newParent.dynamicPriority} == ${existingParent.dynamicPriority}")
                            }
                        }
                    }

                    RuntimeRuleChoiceKind.AMBIGUOUS -> MergeDecision(listOf( MergeReason.CHOICE_RULE_AMBIGUOUS),MergeChoice.KEEP_BOTH_AS_ALTERNATIVES,"")
                }
            }

            newParent.rule.isList -> mergeDecisionOnLength(existingParent, newParent, emptyList()) { rl1 ->
                mergeDecisionOnNumberOfChildren(existingParent, newParent, rl1) { rl2 ->
                    mergeDecisionOnDynamicPriority(existingParent, newParent, rl2) { rl3 ->
                        MergeDecision(rl3, MergeChoice.UNDECIDABLE, "${newParent.dynamicPriority} == ${existingParent.dynamicPriority}")
                    }
                }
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
        val st = this.createGrowingNodeIndex(goalState, runtimeLookahead, nextInputPositionAfterSkip, nextInputPositionAfterSkip, nextInputPositionAfterSkip, 0, emptyList())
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
        val newHead = this.createGrowingNodeIndex(newState, runtimeLookaheadSet, startPosition, nextInputPosition, nextInputPositionAfterSkip, 0, emptyList())
        if (null != skipData) {
            this.treeData.setSkipDataAfter(newHead.complete, skipData)
        }
        this.addGrowingHead(head, newHead)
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
        val newHead = this.createGrowingNodeIndex(newState, runtimeLookaheadSet, startPosition, nextInputPosition, nextInputPositionAfterSkip, 0, emptyList())
        if (null != skipData) {
            this.treeData.setSkipDataAfter(newHead.complete, skipData)
        }
        val children = embeddedTreeData.childrenFor(embeddedTreeData.root!!)
        val child = children.first().second[0]
        this.treeData.setEmbeddedChild(newHead.complete, child, embeddedTreeData)

        this.addGrowingHead(head, newHead)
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
//        buildSPPT: Boolean //TODO:
    ): Boolean {
        if (Debug.CHECK) check(head.isComplete)
        val child = head.complete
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
            childrenPriorities
        )
        return if (parent.isComplete) {
            val newParent = parent.complete
            val existingComplete = this.treeData.preferred(newParent)
            if (null != existingComplete) {
                // already completed this parent - should we use new or existing parent
                val md = when {
                    // loop-free tree (David Q11, 2026-11-22): never take an alternative that leads back to this node over the same span
                    leadsBackTo(newParent, listOf(child)) -> MergeDecision(emptyList(), MergeChoice.PREFER_EXISTING, "new alternative is a loop")
                    else -> this.mergeDecision(existingComplete, newParent)
                }
                //println("MergeDecision-F on ${existingComplete} vs $newParent = ${md.choice} : ${md.reason} ${md.text}")
                when (md.choice) {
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
            } else {
                this.treeData.setFirstChildForComplete(newParent, child, false)
                this.addGrowingHead(previous, parent)
                true
            }
        } else {
            this.treeData.setFirstChildForGrowing(parent, child)
            this.addGrowingHead(previous, parent)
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
        prevPrev: GrowingNodeIndex?,
        newParentState: ParserState,
        newParentRuntimeLookaheadSet: Set<LookaheadSet>,
        //buildSPPT: Boolean  //TODO:
    ): Boolean {
        if (Debug.CHECK) check(head.isComplete)
        val child = head.complete
        val newParentNumNonSkipChildren = previous.numNonSkipChildren + 1
        val childPrio = when {
            head.state.isChoice -> listOf(head.state.priorityList)
            head.state.isOptional -> listOf(head.state.priorityList)
            head.state.isList -> listOf(head.state.priorityList)
            else -> emptyList()
        }
        val childrenPriorities: List<List<Int>> = previous.childrenPriorities.plus(childPrio)
        val parent = this.createGrowingNodeIndex(
            newParentState,
            newParentRuntimeLookaheadSet,
            previous.startPosition,
            head.nextInputPositionBeforeSkip,
            head.nextInputPositionAfterSkip,
            newParentNumNonSkipChildren,
            childrenPriorities
        )

        return if (parent.isComplete) {
            val newParent = parent.complete
            val existingComplete = this.treeData.preferred(newParent)
            if (null != existingComplete) {
                val md = when {
                    // loop-free tree, see growNextParent (only the last child can span the whole node)
                    leadsBackTo(newParent, listOf(child)) -> MergeDecision(emptyList(), MergeChoice.PREFER_EXISTING, "new alternative is a loop")
                    else -> this.mergeDecision(existingComplete, newParent)
                }
                //println("MergeDecision-N on ${existingComplete} vs $newParent = ${md.choice} : ${md.reason} ${md.text}")
                when (md.choice) {
                    MergeChoice.PREFER_NEW -> preferNewCompleteParentLastChild(previous, parent, child, prevPrev)
                    MergeChoice.PREFER_EXISTING -> preferExistingCompleteParentLastChild(existingComplete, previous, parent, child, prevPrev)
                    MergeChoice.KEEP_BOTH_AS_ALTERNATIVES -> {
                        onAmbiguity?.invoke(existingComplete) { (this.treeData.growingChainOf(previous)?.toList() ?: emptyList()) + child }
                        keepBothCompleteParentsLastChild(previous, parent, child, prevPrev)
                    }
                    MergeChoice.UNDECIDABLE -> {
                        onAmbiguity?.invoke(existingComplete) { (this.treeData.growingChainOf(previous)?.toList() ?: emptyList()) + child }
                        chooseUndecidableCompleteParentLastChild(existingComplete, previous, parent, child, prevPrev)
                        //keepBothCompleteParentsLastChild(previous, parent, child, prevPrev)
                    }
                }
            } else {
                this.treeData.setNextChildForCompleteParent(previous, newParent, child, false)
                this.addGrowingHead(prevPrev, parent)
                true
            }
        } else {
            this.treeData.setNextChildForGrowingParent(previous, parent, child)
            this.addGrowingHead(prevPrev, parent)
            true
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
        val dropped = this._gss.dropStack(head) { n ->
            dropGrowingTreeData(n)
        }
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
                val lhs = _resolvedForLookingAt.getOrPut(LookaheadSetsKey(arrayOf(lookaheadGuard, eotLookahead, runtimeLookahead))) {
                    val rtResolved = runtimeLookahead.resolve(eotLookahead, runtimeLookahead)
                    lookaheadGuard.resolve(eotLookahead, rtResolved)
                }
                isLookingAtResolved(lhs, nextInputPosition)
            }
        }
    }

    private val _resolvedForLookingAt = hashMapOf<LookaheadSetsKey, LookaheadSetPart>()

    /**
     * true if the next token at nextInputPosition is one of the (already resolved, no RT) lookahead 'lhs'
     */
    fun isLookingAtResolved(lhs: LookaheadSetPart, nextInputPosition: Int): Boolean = when {
        nextInputPosition == relaxedAt -> true
        lhs.matchANY -> true
        lhs.includesEOT && this.scanner.isEnd(sentence, nextInputPosition) -> true
        lhs.content.isEmpty() -> false
        else -> when (val sc = this.scanner) {
            is ScannerClassic -> sc.isLookingAtAny(sentence, nextInputPosition, lhs.content)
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