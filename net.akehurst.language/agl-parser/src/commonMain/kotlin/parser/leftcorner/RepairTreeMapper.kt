/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.parser.leftcorner

import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSimple
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.api.TreeData
import net.akehurst.language.sppt.treedata.CompleteTreeDataNode
import net.akehurst.language.sppt.treedata.PreferredNode
import net.akehurst.language.sppt.treedata.SPPTFromTreeData
import net.akehurst.language.sppt.treedata.TreeDataComplete2

/**
 * Maps the tree of a repaired sentence w' back to the original sentence w (issue #20, RC9 A2, RC10 B1, RC11 C1).
 *
 * The tree is P(w') (formal proof Part III, Lemma editinput); this only renames its positions by the position map pi,
 * which is monotone. A match of w' never crosses an edit (Def editscan), so no leaf spans removed text:
 *  - a start position maps by [RepairedInput.toOriginal] (after any text removed there), an end position by
 *    [RepairedInput.toOriginalEnd] (before it), so text removed at a position falls between the nodes that meet there;
 *  - a leaf over a placeholder becomes a zero-width leaf of its terminal at pi(f), with [SpptDataNode.isRepair] true (RC10 B1);
 *  - removed text becomes an <ERROR> leaf ([RuntimeRuleSet.ERROR]) in the skip data after the last non-empty leaf before it,
 *    or in the initial skip (RC11 C1), so the tree covers all of w and asSentence == w.
 */
internal class RepairTreeMapper(
    private val input: RepairedInput,
    private val runtimeRuleSet: RuntimeRuleSet
) {

    fun map(tree: SharedPackedParseTree): SharedPackedParseTree {
        val td = mapTreeData(tree.treeData, false)
        return SPPTFromTreeData(td, input.original, tree.seasons, tree.maxNumHeads)
    }

    private fun mapNode(n: SpptDataNode, inSkip: Boolean): SpptDataNode {
        val s = n.startPosition
        val ns = n.nextInputNoSkip
        val nx = n.nextInputPosition
        val isEmpty = s == ns
        val ms = input.toOriginal(s)
        val mns = if (isEmpty) ms else input.toOriginalEnd(ns)
        val mnx = when {
            nx != ns -> input.toOriginal(nx)
            // no skip after it: in a skip tree it ends where its text ends,
            // in the main tree it also covers text removed where it ends (the <ERROR> skip after its last leaf)
            inSkip -> mns
            else -> maxOf(mns, input.toOriginal(nx))
        }
        val isRepair = n.rule.isTerminal && n.rule.isEmptyTerminal.not() && n.rule.isEmptyListTerminal.not() && ns == s + 1 && input.isPlaceholder(s)
        return CompleteTreeDataNode(n.rule, ms, mnx, mns, n.option, n.dynamicPriority, isRepair)
    }

    private fun mapTreeData(td: TreeData, inSkip: Boolean): TreeDataComplete2 {
        td as TreeDataComplete2
        val r = TreeDataComplete2(td.forStateSetNumber)
        for ((p, alts) in td._complete) {
            r._complete[mapNode(p, inSkip)] = alts.entries.associate { (opt, children) -> Pair(opt, children.map { mapNode(it, inSkip) }) }.toMutableMap()
        }
        for ((k, v) in td._preferred) {
            r._preferred[PreferredNode(k.rule, input.toOriginal(k.startPosition))] = mapNode(v, inSkip)
        }
        r.root = td.root?.let { mapNode(it, inSkip) }
        for ((n, e) in td._embeddedFor) {
            r._embeddedFor[mapNode(n, inSkip)] = mapTreeData(e, false)
        }
        if (inSkip) {
            // a skip tree holds no skip of its own
            for ((n, sd) in td._skipDataAfter) r._skipDataAfter[mapNode(n, true)] = mapTreeData(sd, true)
            r.initialSkip = td.initialSkip?.let { mapTreeData(it, true) }
            return r
        }

        // the removed spans not yet placed; each goes to the first place whose skip interval holds its position in w'
        val removed = input.removed.filter { (s, _, _) -> td.root?.let { s >= it.startPosition && s <= it.nextInputPosition } ?: false }.toMutableList()

        // initial skip: from the start of the tree to the end of the initial skip
        val root = td.root
        if (null != root) {
            val from = root.startPosition
            val to = td.initialSkip?.root?.nextInputPosition ?: from
            val here = removed.filter { (s, _, _) -> s in from..to }
            removed.removeAll(here)
            r.initialSkip = skipWith(td.initialSkip, here, input.toOriginal(from), input.toOriginal(to))
        }

        // skip after each leaf, leaves in order of position
        val leaves = (td._complete.values.flatMap { alts -> alts.values.flatten() } + listOfNotNull(root))
            .filter { it.rule.isTerminal }
            .distinct()
            .sortedWith(compareBy<SpptDataNode>({ it.nextInputNoSkip }, { it.startPosition }))
        for (leaf in leaves) {
            val isEmpty = leaf.startPosition == leaf.nextInputNoSkip
            val from = leaf.nextInputNoSkip
            val to = leaf.nextInputPosition
            // an empty leaf gets only what is removed after its start: text removed at its start goes before it
            val here = removed.filter { (s, _, _) -> if (isEmpty) s > from && s <= to else s in from..to }
            removed.removeAll(here)
            val old = td.skipDataAfter(leaf)
            val mappedLeaf = mapNode(leaf, false)
            val skip = skipWith(old, here, mappedLeaf.nextInputNoSkip, mappedLeaf.nextInputPosition)
            if (null != skip) r._skipDataAfter[mappedLeaf] = skip
        }
        check(removed.isEmpty()) { "Internal Error: removed text not placed in the repaired tree: $removed" }
        return r
    }

    /** the skip data [old] mapped to w, with an <ERROR> leaf for each span in [removed]; it covers [from, to) of w */
    private fun skipWith(old: TreeData?, removed: List<Triple<Int, Int, Int>>, from: Int, to: Int): TreeData? {
        if (removed.isEmpty()) return old?.let { mapTreeData(it, true) }
        val r = old?.let { mapTreeData(it, true) } ?: TreeDataComplete2(runtimeRuleSet.skipParserStateSet?.number ?: -1)
        val oldGoal = r.root
        val oldMulti = oldGoal?.let { r.childrenFor(it).firstOrNull()?.second?.firstOrNull() }
        val oldChoices = oldMulti?.let { r.childrenFor(it).firstOrNull()?.second } ?: emptyList()
        if (null != oldGoal) r._complete.remove(oldGoal)
        if (null != oldMulti) r._complete.remove(oldMulti)

        val goalRule = oldGoal?.rule ?: skipGoalRule
        val multiRule = oldMulti?.rule ?: skipMultiRule
        val choiceRule = oldChoices.firstOrNull()?.rule ?: skipChoiceRule
        val errorChoices = removed.map { (_, f, k) ->
            val choice = CompleteTreeDataNode(choiceRule, f, k, k, RulePosition.OPTION_NONE, emptyList())
            val leaf = CompleteTreeDataNode(RuntimeRuleSet.ERROR, f, k, k, RulePosition.OPTION_NONE, emptyList())
            r.setChildren(choice, listOf(leaf), false)
            choice
        }
        val choices = (oldChoices + errorChoices).sortedBy { it.startPosition }
        val multi = CompleteTreeDataNode(multiRule, from, to, to, oldMulti?.option ?: RulePosition.OPTION_MULTI_ITEM, oldMulti?.dynamicPriority ?: emptyList())
        val goal = CompleteTreeDataNode(goalRule, from, to, to, oldGoal?.option ?: RulePosition.OPTION_NONE, oldGoal?.dynamicPriority ?: emptyList())
        r.setChildren(multi, choices, false)
        r.setChildren(goal, listOf(multi), false)
        r.setRootTo(goal)
        return r
    }

    // the skip rules of the grammar, or (no skip rules) rules of the same shape: <SKIP-MULTI> = <SKIP-CHOICE>+
    private val skipMultiRule: RuntimeRule by lazy {
        runtimeRuleSet.skipParserStateSet?.userGoalRule
            ?: RuntimeRule(runtimeRuleSet.number, RuntimeRuleSet.SKIP_RULE_NUMBER, RuntimeRuleSet.SKIP_MULTI_TAG, false, false).also {
                it.setRhs(RuntimeRuleRhsListSimple(it, 1, -1, skipChoiceRule))
            }
    }
    private val skipChoiceRule: RuntimeRule by lazy {
        (runtimeRuleSet.skipParserStateSet?.userGoalRule?.rhs as? RuntimeRuleRhsListSimple)?.repeatedRhsItem
            ?: RuntimeRule(runtimeRuleSet.number, RuntimeRuleSet.SKIP_CHOICE_RULE_NUMBER, RuntimeRuleSet.SKIP_CHOICE_RULE_TAG, false, false).also {
                it.setRhs(net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsChoice(it, net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind.LONGEST_PRIORITY, emptyList()))
            }
    }
    private val skipGoalRule: net.akehurst.language.parser.api.Rule by lazy {
        runtimeRuleSet.skipParserStateSet?.goalRule ?: runtimeRuleSet.goalRuleFor[skipMultiRule]
    }
}
