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

import net.akehurst.language.parser.api.OptionNum
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.api.SpptWalker
import net.akehurst.language.sppt.api.TreeData

data class CompleteKey(
    val rule: Rule,
    val startPosition: Int,
    val nextInputPosition: Int,
)

// public so it can be serialised
class TreeDataComplete2(
    val forStateSetNumber: Int,
) : TreeData {
    companion object {
        //private val CompleteKey.preferred get() = PreferredNode(this.rule, this.startPosition)
        private val SpptDataNode.preferred get() = PreferredNode(this.rule, this.startPosition, this.contextTag)
        //private val SpptDataNode.completeKey get() = CompleteKey(this.rule, this.startPosition, this.nextInputPosition)
    }

    override val isEmpty: Boolean get() = null == root && null == initialSkip && this._complete.isEmpty() && this._skipDataAfter.isEmpty() && this._embeddedFor.isEmpty()

    // made public for serialisation support
    val completeChildren: Map<SpptDataNode, Map<OptionNum, List<SpptDataNode>>> get() = this._complete

    override var root: SpptDataNode? = null // Can't have set being private for JS serialisation, private set
    override var initialSkip: TreeData? = null // Can't have set being private for JS serialisation, private set

    override val userRoot get() = childrenFor(root!!).first().second.first()

    override fun setUserGoalChildrenAfterInitialSkip(nug: SpptDataNode, userGoalChildren: List<SpptDataNode>) {
        this._complete[nug] = mutableMapOf(RulePosition.OPTION_NONE to userGoalChildren.toMutableList())
    }

    //TODO: is _preferred actually useful ??
    override fun childrenFor(node: SpptDataNode): List<Pair<OptionNum, List<SpptDataNode>>> {
//        val keys = this._complete.keys.filter {
//            it.startPosition == node.startPosition && it.nextInputPosition == node.nextInputPosition && it.rule == node.rule
//        }
        val alternatives = this._complete[node]
        return when (alternatives) {
            null -> emptyList()
            //1 -> this._complete[keys[0]]!!.entries.map { Pair(it.key, it.value) }
            else -> {
//                val preferred = node.preferred
                //if (Debug.CHECK) check(keys.all { it.preferred == preferred })
                //               if (_preferred.containsKey(preferred)) {
                //                   this._complete[_preferred[preferred]!!]!!.entries.map { Pair(it.key, it.value) }
                //               } else {
                alternatives.map { Pair(it.key, it.value) }
                //               }
            }
        }
    }

    override fun skipDataAfter(node: SpptDataNode) = this._skipDataAfter[node]
    override fun embeddedFor(node: SpptDataNode) = this._embeddedFor[node]

    override fun skipNodesAfter(node: SpptDataNode): List<SpptDataNode> {
        /* remember
         * <SKIP-MULTI> = <SKIP-CHOICE>+
         * <SKIP-CHOICE> = SR-0 | ... | SR-n
         */
        val skipTreeData = this.skipDataAfter(node)
        return when (skipTreeData) {
            null -> emptyList()
            else -> {
                val sur = skipTreeData.userRoot
                val skpCh = skipTreeData.childrenFor(sur)
                return skpCh[0].second
            }
        }
    }
    // --- private implementation ---

    // index --> map-of-alternatives (optionList,lists-of-children)
    //maybe optimise because only ambiguous choice nodes have multiple child options
    // TODO #77 reduce memory: one TreeDataComplete2 (four maps) per skip occurrence, a map per node
    // need to be public for serialisation
    /*private*/ val _complete = hashMapOf<SpptDataNode, MutableMap<OptionNum, List<SpptDataNode>>>()
    // map startPosition -> CN
    /*private*/ val _preferred = hashMapOf<PreferredNode, SpptDataNode>()
    /*private*/ val _skipDataAfter = hashMapOf<SpptDataNode, TreeData>()
    /*private*/ val _embeddedFor = hashMapOf<SpptDataNode, TreeData>()

    // --- used only by TreeData ---
    fun reset() {
        this.root = null
        this.initialSkip = null
        this._complete.clear()
        this._preferred.clear()
        this._skipDataAfter.clear()
        this._embeddedFor.clear()
        this._sent.clear()
    }

    override fun preferred(node: SpptDataNode): SpptDataNode? = this._preferred[node.preferred]

    override fun setRootTo(root: SpptDataNode) {
        this.root = root
    }

    override fun start(initialSkipData: TreeData?) {
        this.initialSkip = initialSkipData
    }

    override fun remove(node: SpptDataNode) {
        this._complete[node]?.remove(node.option)
        if (this._complete[node]?.isEmpty() == true) this._complete.remove(node)
        this._preferred.remove(node.preferred)
        this._skipDataAfter.remove(node)
    }

    // the nodes sent to the listener when streaming (see removeSent)
    private val _sent = hashSetOf<SpptDataNode>()

    /** true if [node] was sent to the listener when streaming: its tree was chosen when it was sent */
    fun isSent(node: SpptDataNode): Boolean = _sent.contains(node)

    /**
     * Used when streaming: drop what is stored for a node that has been sent to the listener.
     * Only called for a node that ends before the committed frontier, so no later parse can produce
     * the same rule at the same start position, and the preferred entry is not needed any more.
     */
    fun removeSent(node: SpptDataNode) {
        this._sent.add(node)
        this._complete.remove(node)
        if (this._preferred[node.preferred] == node) this._preferred.remove(node.preferred)
        this._skipDataAfter.remove(node)
        this._embeddedFor.remove(node)
    }

    /**
     * Used when the tree is read out (keyword tree choice): the stored node of the same rule and span as [node]
     * gets [alternatives] instead of what it has. When the preferred node for its rule and start is this node,
     * it becomes [preferredInstance] (the node with the option and priorities of the chosen alternative).
     * A preferred node of another span is left as it is.
     */
    fun replaceAlternatives(node: SpptDataNode, preferredInstance: SpptDataNode?, alternatives: List<Pair<OptionNum, List<SpptDataNode>>>) {
        if (this._complete.containsKey(node).not()) return
        val alts = mutableMapOf<OptionNum, List<SpptDataNode>>()
        alternatives.forEach { (o, ch) -> alts[o] = ch }
        this._complete.remove(node)
        this._complete[preferredInstance ?: node] = alts
        if (null != preferredInstance && this._preferred[node.preferred] == node) this._preferred[node.preferred] = preferredInstance
    }

    /**
     * The first tree of a version of a node under the items of a list (formal definition: self-nested items and versions);
     * a version is never the preferred node of its rule and start, its other trees are chosen when the tree is read out.
     */
    fun setVersionTree(node: SpptDataNode, option: OptionNum, children: List<SpptDataNode>) {
        if (this._complete.containsKey(node)) return
        this._complete[node] = mutableMapOf(option to children)
    }

    private fun setEmbeddedChild(parent: SpptDataNode, child: SpptDataNode) {
        val completeChildren = listOf(child)
        this.setCompletedBy(parent, completeChildren, true)  //might it ever not be preferred!
    }

    override fun setChildren(parent: SpptDataNode, completeChildren: List<SpptDataNode>, isAlternative: Boolean) {
        this.setCompletedBy(parent, completeChildren, isAlternative)
    }

    override fun setSkipDataAfter(leafNodeIndex: SpptDataNode, skipData: TreeData) {
        _skipDataAfter[leafNodeIndex] = skipData
    }

    override fun setEmbeddedTreeFor(n: SpptDataNode, treeData: TreeData) {
        _embeddedFor[n] = treeData
    }

    private fun setCompletedBy(parent: SpptDataNode, children: List<SpptDataNode>, isAlternative: Boolean) {
        val ck = parent
        var alternatives = this._complete[ck]
        if (null == alternatives) {
            alternatives = mutableMapOf(parent.option to children)
            this._complete[ck] = alternatives
            if (isAlternative) {
                //ensure other is not preferred
                this._preferred.remove(ck.preferred)
            } else {
                this._preferred[ck.preferred] = parent
            }
        } else {
            if (isAlternative) {
                //ensure other is not preferred
                this._preferred.remove(ck.preferred)
            } else {
                this._preferred[ck.preferred] = parent
                alternatives.clear()
            }
            alternatives[parent.option] = children
        }
    }

    override fun traverseTreeDepthFirst(callback: SpptWalker, skipDataAsTree: Boolean) {
        val walker = TreeDataWalkerDepthFirst<SpptDataNode>(this)
        walker.traverse(callback, skipDataAsTree)
    }

    override fun matches(other: TreeData) = when {
        other !is TreeDataComplete2 -> false
        this.initialSkip != other.initialSkip -> false
        this._embeddedFor != other._embeddedFor -> false
        this._skipDataAfter != other._skipDataAfter -> false
        this._preferred != other._preferred -> false
        this._complete != other._complete -> false
        else -> true
    }

    override fun hashCode(): Int = this.forStateSetNumber
    override fun equals(other: Any?): Boolean = when {
        other !is TreeDataComplete2 -> false
        else -> other.forStateSetNumber == this.forStateSetNumber
    }

    override fun toString(): String = "TreeData{${forStateSetNumber}}"
}