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
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSeparated
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSimple
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsNonTerminal
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsTerminal
import net.akehurst.language.automaton.leftcorner.ParserState
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.treedata.CompleteTreeDataNode
import net.akehurst.language.sppt.treedata.contextTag


/** the context tag of a complete node with a preference mark: the context (or null) and the mark, both part of the forest node */
internal data class PrefTag(val context: Any?, val mark: Any) {
    override fun toString(): String = "${context ?: ""}$mark"
}

/*
 A node that is still growing is identified by
  - the state (and state set)
  - position in the input where it starts
  - position in the input where the node stops (i.e. its length)
    length/nextInputPosition is necessary because ?
  - size of a list ( only relevant for MULTI and SEPARATED_LIST)
 */
internal class GrowingNodeIndex(
    val runtimeState: RuntimeState,
    val startPosition: Int,
    val nextInputPositionBeforeSkip: Int,
    val nextInputPositionAfterSkip: Int,
    val numNonSkipChildren: Int, //for use with MULTI and SEPARATED_LIST
    val childrenPriorities: List<List<Int>>,
    /**
     * Only for a node in a recording state of the preference filter (ParserState.isPreferenceRecording), else null:
     * the state of its previous nodes, which are then all in this state (formal definition Def admissible, Def fpref, C1).
     * Part of the identity, so the filter, which reads it, sees the same state for every stack through this node.
     */
    val stateBelowPrevious: ParserState? = null,
    /**
     * Flag e of the list automaton with empty items (formal definition Def minempty, C16), part of the identity (the cap of the count keeps it).
     * Plain list: it has an empty item. Separated list: it has an empty item and separator next to each other.
     * Such a list takes items (separators) only while it has fewer than min items, and ends only at min.
     */
    val listEmpty: Boolean = false,
    /** Bit z of the separated-list automaton: the last child is empty (always false for other nodes). Part of the identity. */
    val listLastEmpty: Boolean = false,
    /**
     * Only for a node of a rule on the path of a list's items ([RuntimeRule.pathLists], formal definition: self-nested items and versions):
     * how many children so far have text (0, 1, or 2 for more). Part of the identity, with [pathVersion].
     */
    val pathText: Int = 0,
    /**
     * Only for a node of a rule on the path of a list's items, else null: the lists L for which the children so far make the node L again
     * (one child with text, which is L or L again) or, with no child with text, hold an empty L. Part of the identity, so the versions
     * of a node (L again or not) are separate nodes.
     */
    val pathVersion: Set<RuntimeRule>? = null,
    /**
     * The mark of the preference rules (formal definition Def marks, Prop marklocal), null for an empty mark or when the rule set has
     * no preference rules. Part of the identity, also of the forest node of a complete node (it is part of its context tag).
     */
    val prefMark: Any? = null
) {

    companion object {
        // used for start and leaf
        //fun index(state: ParserState, lhs: LookaheadSet, startPosition: Int, nextInputPosition: Int, listSize: Int): GrowingNodeIndex {
        //    return GrowingNodeIndex(state.runtimeRules,state.positions, lhs.number, startPosition, nextInputPosition, listSize)
        //}

        // used to augment the GrowingNodeIndex (GSS node identity) for MULTI and SEPARATED_LIST
        // needed because the 'RuleOptionPosition' does not capture the 'position' in the list.
        // For an unbounded list (max = -1) the count is capped at K = max(min, 1) (items),
        // the list guards give the same answer for every count >= K, so larger counts need not split the node.
        // Without the cap a list node is split n times (n^2 more edges).
        // Also capped when the item derives the list by two or more unit steps (W5): the tree order compares real counts and is stable
        // under extension, so deciding at the shared capped node gives the same tree (formal definition, lists that nest in themselves).
        fun listSize(runtimeRule: RuntimeRule, numNonSkipChildren: Int): Int = when (val rhs = runtimeRule.rhs) {
            is RuntimeRuleRhsListSimple -> {
                val k = maxOf(rhs.min, 1)
                if (-1 == rhs.max && numNonSkipChildren > k) k else numNonSkipChildren
            }

            is RuntimeRuleRhsListSeparated -> {
                // keep the parity (item vs separator position)
                val k = maxOf(rhs.min, 1)
                if (-1 == rhs.max && numNonSkipChildren > 2 * k + 1) 2 * k + (numNonSkipChildren % 2) else numNonSkipChildren
            }

            is RuntimeRuleRhsNonTerminal -> numNonSkipChildren
            is RuntimeRuleRhsTerminal -> 0
        }
    }

    val complete:SpptDataNode by lazy {
        val rule = runtimeState.state.firstRule
        val option = runtimeState.optionList[0]
        // the context tag: the state of the previous nodes, in a grammar whose forest is contextual (formal definition Def contextual forest)
        val tag0 = if (runtimeState.state.isContextTagged) stateBelowPrevious else null
        val tag = if (null == prefMark) tag0 else PrefTag(tag0, prefMark)
        CompleteTreeDataNode(rule, startPosition, nextInputPositionAfterSkip, nextInputPositionBeforeSkip, option, dynamicPriority, false, tag)
        //CompleteNodeIndex(runtimeState.state, startPosition, nextInputPositionBeforeSkip, nextInputPositionAfterSkip)
    }

    /**
     * The version of this complete node for the items of the list [list] (formal definition: self-nested items and versions):
     * the node L again over its text (for an empty text: holding an empty L) or not. Only for a node with [pathVersion].
     */
    fun completeVersion(list: RuntimeRule): SpptDataNode {
        val plain = complete
        return CompleteTreeDataNode(plain.rule, plain.startPosition, plain.nextInputPosition, plain.nextInputNoSkip, plain.option, plain.dynamicPriority, false,
            plain.contextTag, list, pathVersion?.contains(list) == true)
    }

    val dynamicPriority:List<Int> get() = childrenPriorities.map { it.get(0) }

    private val _hashCode = arrayOf(runtimeState, startPosition, nextInputPositionAfterSkip, numNonSkipChildren, stateBelowPrevious, listEmpty, listLastEmpty, pathText, pathVersion, prefMark).contentHashCode()

    val isComplete: Boolean get() = runtimeState.isAtEnd
    val isGoal: Boolean get() = runtimeState.state.isGoal

    val state: ParserState get() = this.runtimeState.state

    val isLeaf: Boolean get() = this.runtimeState.state.isLeaf
    val isEmptyMatch: Boolean get() = this.startPosition == this.nextInputPositionBeforeSkip

    override fun hashCode(): Int = _hashCode

    override fun equals(other: Any?): Boolean = when (other) {
        !is GrowingNodeIndex -> false
        else -> when {
            this.runtimeState != other.runtimeState -> false
            this.startPosition != other.startPosition -> false
            this.nextInputPositionAfterSkip != other.nextInputPositionAfterSkip -> false
            this.numNonSkipChildren != other.numNonSkipChildren -> false
            this.stateBelowPrevious != other.stateBelowPrevious -> false
            this.listEmpty != other.listEmpty -> false
            this.listLastEmpty != other.listLastEmpty -> false
            this.pathText != other.pathText -> false
            this.pathVersion != other.pathVersion -> false
            this.prefMark != other.prefMark -> false
            else -> true
        }
    }

    override fun toString(): String {
        val ct = runtimeState.runtimeLookaheadSet.map { it.fullContent.joinToString { it.tag } }
        val ctStr = ct.joinToString(
            prefix = "[",
            postfix = "]",
            separator = "|"
        ) { it }
        val below = stateBelowPrevious?.let { ",below=${it.number.value}" } ?: ""
        val e = (if (listEmpty) ",e" else "") + (if (listLastEmpty) ",z" else "")
        val v = pathVersion?.let { ",t=$pathText,v=${it.joinToString("|") { r -> r.tag }}" } ?: ""
        val pm = prefMark?.let { ",pm=$it" } ?: ""
        return "GNI{state=${runtimeState.state},lhs=$ctStr,sp=${startPosition},np=$nextInputPositionAfterSkip,nc=$numNonSkipChildren$below$e$v$pm}"
    }

}
/*
// Because of embedded grammars and skipnodes (as embedded)
// this must also contain the id of the TreeData...or rather an id of the grammar/ParserStateSet that it belongs to
// also the treeData object is needed when getting children of a node in the conversion to SPPT
/**
 * Identity of a node that has been completed - i.e. all children parsed/found
 * Identity based on:
 *  - runtimeRules - rather than RuleOptionPosition, as same runtimeRule can have alternatives
 *  - startPosition
 *  - nextInputPosition
 */
internal class CompleteNodeIndex(
    val state: ParserState,
    override val startPosition: Int,
    val nextInputPositionBeforeSkip: Int,
    val nextInputPositionAfterSkip: Int,
    override val dynamicPriority: Int
) : SpptDataNode {

    init {
        if (Debug.CHECK) check(state.rulePositions.all { it.isAtEnd })
    }

    override val rule: RuntimeRule get() = this.state.firstRule
    val runtimeRulesAsSet: Set<RuntimeRule> get() = this.state.runtimeRulesAsSet
    val rulePositions get() = this.state.rulePositions

    private val _hashCode_cache = arrayOf(runtimeRulesAsSet, startPosition, nextInputPositionAfterSkip).contentHashCode()

    val highestPriorityRule get() = this.state.rulePositions.maxBy { it.option }.rule as RuntimeRule
    val firstRule: RuntimeRule by lazy { this.state.rulePositions[0].rule as RuntimeRule }
    val isLeaf: Boolean get() = firstRule.isTerminal //should only be one if true
    val isEmbedded: Boolean get() = firstRule.isEmbedded //should only be one if true
    val isEmptyMatch: Boolean get() = this.startPosition == this.nextInputPositionBeforeSkip
    val hasSkipData: Boolean get() = this.nextInputPositionBeforeSkip != nextInputPositionAfterSkip

    override val nextInputPosition: Int get() = nextInputPositionAfterSkip
    override val nextInputNoSkip get() = this.nextInputPositionBeforeSkip

    override val option: Int get() = this.state.priorityList[0]
    val priorityList: List<Int> get() = this.state.priorityList

    override fun hashCode(): Int = this._hashCode_cache
    override fun equals(other: Any?): Boolean = when {
        other !is SpptDataNode -> false
        this.startPosition != other.startPosition -> false
        this.nextInputPosition != other.nextInputPosition -> false
        this.rule != other.rule -> false
        else -> true
    }

    override fun toString(): String {
        return "CNI{$startPosition-$nextInputPositionBeforeSkip,${
            runtimeRulesAsSet.joinToString(
                prefix = "(",
                postfix = ")",
                separator = ","
            ) { it.tag }
        }|${option}}"
    }
    /*
        //useful during debug
        fun toStringTree(input: InputFromString): String {
            val runtimeRules = state.runtimeRulesAsSet
            val nodes = when {
                state.isLeaf -> runtimeRules.map { rr ->
                    SPPTLeafFromInput(input, rr, this.startPosition, this.nextInputPosition, 0)
                }

                else -> runtimeRules.map { rr ->
                    SPPTBranchFromTreeData(treeData, input, rr, 0, this.startPosition, this.nextInputPosition, 0)
                }
            }
            val v = ToStringVisitor("\n", "  ")
            return nodes.joinToString(separator = "\n") { n -> v.visitNode(n, "  ").joinToString(separator = "\n") }
        }
    */
}
*/