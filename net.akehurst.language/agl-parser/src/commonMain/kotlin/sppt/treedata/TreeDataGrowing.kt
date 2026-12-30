/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.sppt.treedata

import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSeparated
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSimple
import net.akehurst.language.agl.util.Debug
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.api.TreeData

/**
 * Append-only ("snoc") singly-linked chain of children for a growing parent.
 *
 * Storing the children of every growing parent as a [ChildChain] instead of
 * a [List] gives us:
 *  - O(1) [append]: a new chain shares its entire prefix with the receiver
 *    (no copy);
 *  - structural sharing across alternative parents that diverge from a
 *    common prefix (the very situation the previous `toMutableList()` was
 *    defending against by full copy).
 *
 * The trade-off: random index access is O(n - i). That's fine here --
 * reading is only required when materialising the final list to hand to
 * `complete.setChildren(...)`, which happens once per completion.
 *
 * The chain stores the *last* element at the head; [toList] walks
 * backwards then fills an array in reverse, costing one allocation of
 * size [size].
 */
internal class ChildChain<CN> private constructor(
    /** The most recently appended child (last element of the sequence). */
    val head: CN,
    /** The chain holding everything before [head]; `null` iff [size] == 1. */
    val prev: ChildChain<CN>?,
    /** Total number of children in this chain (>= 1). */
    val size: Int,
) {

    fun append(child: CN): ChildChain<CN> = ChildChain(child, this, size + 1)

    /**
     * The chains (this one included) of the same growing node that two or more derivations reached, when the tree
     * choice between them is made when the tree is read out (keyword tree choice, see ParseGraph.keywordReadOut).
     * Shared by all of them, so a chain extended from any of them sees every alternative.
     */
    var group: MutableList<ChildChain<CN>>? = null

    /** set on the chains of a [group] when the growing node is a node of a list rule (see [compareGrowingAlternatives]) */
    var groupOfList: Int = NOT_A_LIST

    /** set when a chain before this one had a group when this one was made (see TreeDataGrowing.groupBelowNow) */
    var groupBelow: Boolean = false

    /**
     * Materialise the chain into a [List] in insertion order
     * (oldest first, most-recent last). Single allocation, O(size).
     */
    fun toList(): List<CN> {
        val out = ArrayList<CN>(size)
        var node: ChildChain<CN>? = this
        while (node != null) {
            out.add(node.head)
            node = node.prev
        }
        // We walked from newest -> oldest; reverse in place to get
        // insertion order. ArrayList.reverse is O(n) and in-place.
        out.reverse()
        return out
    }

    override fun toString(): String = toList().toString()

    companion object {
        fun <CN> of(child: CN): ChildChain<CN> = ChildChain(child, null, 1)
    }
}

/**
 * Order independent choice between two child lists of the same node (same rule, start and end).
 * > 0 prefers [a], < 0 prefers [b].
 * Rule (formal definition Def treeorder, criterion 3): at the first child that differs in its original symbol or span, the longer child
 * wins; children are compared by their original symbol and span, not by their version or context. For a node of a list ([isList],
 * criterion 1 (f)) at the same span the item that is not self-nested wins. When all children have the same symbol and span, the result is 0:
 * the children's own selected trees decide, when the tree is read out (see ParseGraph.compareSelectedTrees).
 * Used both when two derivations meet at the same growing node and when they give the same complete node
 * that the merge decision can not decide (see ParseGraph).
 */
internal fun compareChildAlternatives(a: List<SpptDataNode>, b: List<SpptDataNode>, isList: Boolean = false): Int {
    for (i in 0 until minOf(a.size, b.size)) {
        val x = a[i]
        val y = b[i]
        if (x == y) continue
        val lx = x.nextInputPosition - x.startPosition
        val ly = y.nextInputPosition - y.startPosition
        if (lx != ly) return lx.compareTo(ly)
        // at the same span, the item that is not self-nested (for an empty text: does not hold an empty list), Def treeorder 1 (f)
        if (isList) {
            val vx = (x as? CompleteTreeDataNode)?.versionIs ?: false
            val vy = (y as? CompleteTreeDataNode)?.versionIs ?: false
            if (x.rule == y.rule && vx != vy) return if (vx) -1 else 1
        }
        // two children of one option at one index have the same symbol (a choice of the parent is decided by its option)
        if (x.rule.number != y.rule.number) return -x.rule.number.compareTo(y.rule.number)
    }
    return a.size.compareTo(b.size)
}

/** kinds of node for [compareGrowingAlternatives] */
internal const val NOT_A_LIST = 0
internal const val LIST_SIMPLE = 1
internal const val LIST_SEPARATED = 2

/** added to the kind of a list whose item is the list itself (`L = [L / s]*`), see [isOwnItem] */
internal const val LIST_OWN_ITEM = 4

internal fun listKindOf(rule: Rule): Int = when {
    rule.isListSeparated -> LIST_SEPARATED + (if (isOwnItem(rule)) LIST_OWN_ITEM else 0)
    rule.isList -> LIST_SIMPLE + (if (isOwnItem(rule)) LIST_OWN_ITEM else 0)
    else -> NOT_A_LIST
}

/**
 * The choice between two child lists of the same node, growing or complete (formal definition Def treeorder: one order per node, extension stable).
 * For a node of a list (criterion 1, the flat-list rule), counting the real children (an empty list has none: its empty-list marker
 * is not a child): (a) fewer self-nested items; (b) fewer empty children, items and separators together; (c) fewer empty items;
 * (d) more items; (e) fewer empty items that hold an empty list; then (f) at the first child that differs the longer one, at the same
 * span the one that is not self-nested ([compareChildAlternatives]). An item of a list whose items have versions is the version of the
 * item for that list (see ParseGraph.childFor), so (a) and (e) are read from the children.
 * Adding the same children to both keeps the order (all counts add up), so choosing when the node is reached twice is the same
 * as choosing at completion.
 */
internal fun compareGrowingAlternatives(a: List<SpptDataNode>, b: List<SpptDataNode>, listKind: Int): Int {
    if (NOT_A_LIST != listKind) {
        val ca = listCounts(a, listKind)
        val cb = listCounts(b, listKind)
        if (ca.selfNested != cb.selfNested) return cb.selfNested.compareTo(ca.selfNested)
        if (ca.emptyChildren != cb.emptyChildren) return cb.emptyChildren.compareTo(ca.emptyChildren)
        if (ca.emptyItems != cb.emptyItems) return cb.emptyItems.compareTo(ca.emptyItems)
        if (ca.items != cb.items) return ca.items.compareTo(cb.items)
        if (ca.holdingEmpty != cb.holdingEmpty) return cb.holdingEmpty.compareTo(ca.holdingEmpty)
    }
    return compareChildAlternatives(a, b, NOT_A_LIST != listKind)
}

private class ListCounts(val items: Int, val emptyChildren: Int, val emptyItems: Int, val selfNested: Int, val holdingEmpty: Int)

/**
 * true if [rule] is a list whose item is the list itself (`L = [L / s]*`): every item of a node of such a list is a node of L, so it is
 * L again over its text (self-nested, or for an empty text it holds an empty L), formal definition: X = L gives self-nested items
 * (break-it B6)
 */
private fun isOwnItem(rule: Rule): Boolean = when (val rhs = (rule as? RuntimeRule)?.rhs) {
    is RuntimeRuleRhsListSimple -> rhs.repeatedRhsItem == rule
    is RuntimeRuleRhsListSeparated -> rhs.repeatedRhsItem == rule
    else -> false
}

/** the counts of the children of a list node: an empty list (only the empty-list marker) has none; a separated list has an item at each even index */
private fun listCounts(children: List<SpptDataNode>, kind: Int): ListCounts {
    val listKind = kind and LIST_OWN_ITEM.inv()
    val ownItem = 0 != (kind and LIST_OWN_ITEM)
    if (1 == children.size && children[0].rule.isEmptyListTerminal) return ListCounts(0, 0, 0, 0, 0)
    var emptyChildren = 0
    var emptyItems = 0
    var selfNested = 0
    var holdingEmpty = 0
    for (i in children.indices) {
        val c = children[i]
        val isItem = LIST_SIMPLE == listKind || 0 == i % 2
        val isL = isItem && ((c as? CompleteTreeDataNode)?.versionIs == true || ownItem)
        if (c.startPosition == c.nextInputNoSkip) {
            emptyChildren++
            if (isItem) emptyItems++
            if (isL) holdingEmpty++
        } else if (isL) {
            selfNested++
        }
    }
    val items = if (LIST_SEPARATED == listKind) (children.size + 1) / 2 else children.size
    return ListCounts(items, emptyChildren, emptyItems, selfNested, holdingEmpty)
}

class TreeDataGrowing<GN, CN : SpptDataNode>(
    val forStateSetNumber: Int
) {

    val isClean: Boolean get() = this._growingChildren.isEmpty() //&& this._numberOfGrowingParents.isEmpty()

    val isEmpty: Boolean get() = complete.isEmpty && this.isClean

    val complete = treeData(forStateSetNumber)

    /**
     * Snapshot view: materialises EVERY chain into a [List] on each call.
     * Cost is O(total children across all growing parents) per access plus
     * one [List] allocation per parent. **Do not call from a hot path** --
     * it is intended for tests and diagnostics only.
     */
    val growingChildren: Map<GN, List<CN>>
        get() = this._growingChildren.mapValues { (_, chain) -> chain?.toList() ?: emptyList() }

    fun preferred(node: CN): CN? = (this.complete.preferred(node) as CN?)

    fun initialise(gni: GN, initialSkipData: TreeData?) {
        // null chain == empty initial sequence (no children yet).
        this.setGrowingChildren(gni, null)
        this.complete.start(initialSkipData)
    }

    /**
     * remove the (completed) tree and recursively all its child-nodes - unless they have other parents
     */
//    fun removeTree(node: GN) { //, isGrowing: (GN) -> Boolean) {
//        if (hasParents(node.complete) || isGrowing(node)) {
//            // do not remove
//        } else {
//            if (node.isComplete) {
//                removeTreeComplete(node.complete)
//            } else {
//        removeTreeGrowing(node)
//            }
//        }
    //   }
/*
    fun removeTreeComplete(node: CN) {
        //val childrenOfRemoved = this.complete.completeChildren[node]
        this.complete.remove(node)
        // if (node.isEmbedded) {
        //     // children stored in other TreeData ? TODO
        // } else {
        // childrenOfRemoved?.entries?.forEach { (optionList, children) ->
        //     children.forEach { child -> decrementParents(child) }
        // }
        //}
    }
*/
    fun removeTreeGrowing(node: GN) {
        val childrenOfRemoved = this.removeGrowingNode(node)
        //childrenOfRemoved?.forEach { child -> decrementGrowingParents(child) }
    }

    fun setEmbeddedChild(parent: SpptDataNode, child: SpptDataNode, embeddedTreeData: TreeData) {
        val completeChildren = listOf(child)
        this.complete.setChildren(parent, completeChildren, true)  //might it ever not be preferred!
        this.complete.setEmbeddedTreeFor(parent, embeddedTreeData)
    }

    fun setFirstChildForComplete(parent: CN, child: CN, isAlternative: Boolean) {
        val completeChildren = listOf(child)
        this.complete.setChildren(parent, completeChildren, isAlternative)
        //this.incrementParents(child)
    }

    fun setFirstChildForGrowing(parent: GN, child: CN) {
        // The growing node may already hold a chain: another derivation reached it first (e.g. an unbounded list node,
        // whose identity caps the number of children, reached by GRAFT, then by HEIGHT from a complete node of the same span
        // with another runtime lookahead). Keep the better chain by the same order independent choice as for a next child
        // (formal proof C2), not the last one to arrive, else the tree depends on the order of the parse.
        // decrementGrowingParents(growing[0])  // (legacy ref-counting -- disabled)
        this.addGrowingChildren(parent, ChildChain.of(child))
        //this.incrementGrowingParents(child)
    }

    fun setNextChildForCompleteParent(oldParent: GN, newParent: CN, nextChild: CN, isAlternative: Boolean) {
        //TODO: want to not build tree is some situations, however tree is used for resolving ambiguities!
        //old parent should normally by still growing,
        //however, when grammar is ambiguous, the oldParent could have been completed by some other option, thus no longer growing
        if (this._growingChildren.containsKey(oldParent)) {
            val chain = this._growingChildren[oldParent]
            // O(1) append; old parent's chain is unchanged (structurally shared).
            val extended = extend(chain, nextChild)
            // O(n) materialisation, once, when promoting to `complete`.
            this.complete.setChildren(newParent, extended.toList(), isAlternative)
            this.lastCompletedChain = extended
            if (recordCompleteChains) this._completeChains[newParent] = extended
            //extended.toList().forEach { this.incrementParents(it) }
        } else {
            //must have already been completed!
            TODO("Need to figure out what to do here ! - write suitable test")
        }
    }

    /** [to] has the same children as [from] (a node that stands for some members of the merged node [from]) */
    fun copyGrowingChildren(from: GN, to: GN) {
        this._growingChildren[from]?.let { this.addGrowingChildren(to, it) }
    }

    fun setNextChildForGrowingParent(oldParent: GN, newParent: GN, nextChild: CN) {
        if (Debug.CHECK) check(this._growingChildren.containsKey(oldParent)) { "no growing entry for $oldParent" }
        val chain = this._growingChildren[oldParent]
        // O(1) append; old parent's chain is unchanged (structurally shared).
        val extended = extend(chain, nextChild)
        this.addGrowingChildren(newParent, extended)
    }

    /**
     * Set when the keyword tree choice is made when the tree is read out (see ParseGraph.keywordReadOut):
     * chains of the same growing node are then kept together (see [ChildChain.group]).
     */
    var keywordReadOut = false

    /** number of groups of chains made (see [ChildChain.group]) */
    var groupCount = 0
        private set

    /** the chain of children given to the complete node by the last [setNextChildForCompleteParent] */
    internal var lastCompletedChain: ChildChain<CN>? = null
        private set

    /** true when the growing node is a node of a list rule, see [compareGrowingAlternatives] */
    var listKindOfNode: (GN) -> Int = { NOT_A_LIST }

    /**
     * true when the choice of children in [chain] can only be made when the tree is read out:
     * a growing node in it was reached by more than one derivation (see [ChildChain.group]).
     */
    internal fun chainNeedsReadOut(chain: ChildChain<CN>): Boolean = 0 != groupCount && groupBelowNow(chain)

    /**
     * true when [chain] or a chain before it has a group. [ChildChain.groupBelow] is set when a chain is made; only a growing
     * node that ends at the current position can still get a group after that, i.e. one before a run of empty children.
     */
    private fun groupBelowNow(chain: ChildChain<CN>): Boolean {
        var c: ChildChain<CN>? = chain
        while (null != c) {
            if (null != c.group || c.groupBelow) return true
            if (c.head.startPosition != c.head.nextInputNoSkip) return false
            c = c.prev
        }
        return false
    }

    private fun extend(chain: ChildChain<CN>?, child: CN): ChildChain<CN> = when (chain) {
        null -> ChildChain.of(child)
        else -> chain.append(child).also { if (0 != groupCount) it.groupBelow = groupBelowNow(chain) }
    }
/*
    fun inGrowingParentChildAt(parent: GN, childIndex: Int): CN? {
        val children = this._growingChildren[parent]
        return if (null == children) {
            null
        } else {
            if (childIndex < children.size) {
                children[childIndex]
            } else {
                null
            }
        }
    }

    fun setUserGoalChildrenAfterInitialSkip(nug: CN, userGoalChildren: List<CN>) {
        this.complete.setUserGoalChildrenAfterInitialSkip(nug, userGoalChildren)
    }
*/
    /**
     * Set when streaming the parse: the chain of children of each node completed from a growing parent is kept
     * (see [completeChainOf]) so that the streamer can tell which children it has already sent.
     */
    var recordCompleteChains = false

    /** the chain of children of a growing parent, newest child first */
    internal fun growingChainOf(parent: GN): ChildChain<CN>? = this._growingChildren[parent]

    /** the chain of children a complete node was given from its growing parent, when [recordCompleteChains] is set */
    internal fun completeChainOf(node: CN): ChildChain<CN>? = this._completeChains[node]

    internal fun removeCompleteChain(node: CN) {
        this._completeChains.remove(node)
    }

    fun setSkipDataAfter(leafNodeIndex: CN, skipData: TreeData) {
        this.complete.setSkipDataAfter(leafNodeIndex, skipData)
    }

    override fun hashCode(): Int = this.forStateSetNumber
    override fun equals(other: Any?): Boolean = when {
        other !is TreeDataGrowing<*, *> -> false
        else -> other.forStateSetNumber == this.forStateSetNumber
    }

    override fun toString(): String = "TreeData{${forStateSetNumber}}"

    // --- Implementation ---

    private val _growingChildren = hashMapOf<GN, ChildChain<CN>?>()
    private val _completeChains = hashMapOf<CN, ChildChain<CN>>()
    // private val _numberOfGrowingParents = hashMapOf<CN, Int>()

    // private fun hasParents(child: CN) = (this._numberOfGrowingParents[child] ?: 0) != 0
    /*
        private fun incrementGrowingParents(child: CN) {
            val n = this._numberOfGrowingParents[child] ?: 0
            this._numberOfGrowingParents[child] = n + 1
        }

        private fun decrementGrowingParents(child: CN) {
            val n = this._numberOfGrowingParents[child]
            when (n) {
                null -> error("Internal Error: can't remove child with no recorded parents")
                1 -> {
                    // removeTreeComplete(child)
                    this._numberOfGrowingParents.remove(child)
                }

                else -> this._numberOfGrowingParents[child] = n - 1
            }
        }
    */
    private fun setGrowingChildren(parent: GN, children: ChildChain<CN>?) {
        if (Debug.OUTPUT_TREE_DATA) Debug.debug(Debug.IndentDelta.NONE) { "Set growing children: $parent = $children" }
        this._growingChildren[parent] = children
    }

    /** like [setGrowingChildren], but when [parent] already has a different chain, keep the better one (see [compareAlternatives]) */
    private fun addGrowingChildren(parent: GN, children: ChildChain<CN>) {
        // one map lookup in the usual case (parent not there yet)
        val existing = this._growingChildren.put(parent, children)
        if (null == existing || existing === children) return
        val existingGroup = existing.group
        if (sameChain(existing, children) || (null != existingGroup && existingGroup.any { it === children || sameChain(it, children) })) {
            // the same children reached this growing node again (e.g. regrown from an ambiguity further down):
            // keep the stored chain, it carries the group of alternatives kept for the keyword read-out
            this._growingChildren[parent] = existing
            return
        }
        run {
            // two derivations reached the same growing node: keep the better chain, using an order independent rule,
            // so that the tree does not depend on the order of the parse (e.g. pre-built vs on-demand automaton).
            // For an unbounded list the node identity caps the number of children (see GrowingNodeIndex.listSize),
            // so the two chains may have a different number of children. The choice is still the same as
            // keeping all chains and choosing when the node completes, because both chains get the same suffix
            // (the choice is extension stable), without keeping more than one chain.
            val isList = listKindOfNode(parent)
            if (compareGrowingAlternatives(children.toList(), existing.toList(), isList) <= 0) this._growingChildren[parent] = existing
            if (keywordReadOut) {
                // keep both: the keyword tree choice between them is made when the tree is read out
                val g = existing.group ?: mutableListOf(existing).also { existing.group = it; existing.groupOfList = isList; groupCount++ }
                children.groupOfList = isList
                if (g.none { it === children || sameChain(it, children) }) {
                    g.add(children)
                    children.group = g
                }
            }
        }
    }

    private fun sameChain(a: ChildChain<CN>, b: ChildChain<CN>): Boolean {
        var x: ChildChain<CN>? = a
        var y: ChildChain<CN>? = b
        while (x != null && y != null) {
            if (x === y) return true
            if (x.head != y.head) return false
            x = x.prev; y = y.prev
        }
        return x == null && y == null
    }

    private fun removeGrowingNode(gni: GN): ChildChain<CN>? {
        if (Debug.OUTPUT_TREE_DATA) Debug.debug(Debug.IndentDelta.NONE) { "Remove growing parent: $gni" }
        return _growingChildren.remove(gni)
    }

}



