/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmbedded
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.api.TreeData
import net.akehurst.language.sppt.treedata.CompleteTreeDataNode
import net.akehurst.language.sppt.treedata.contextTag
import net.akehurst.language.sppt.treedata.PreferredNode
import net.akehurst.language.sppt.treedata.TreeDataComplete2

/**
 * A parse of a rule set that is in a family (see RuntimeRuleSetFamily) runs over the canonical rules.
 * This maps its tree to the rule set's own rules, and each embedded tree to its own rule set's rules,
 * so the trees given out are the same as without sharing (SX3).
 * Skip trees hold only the rule set's own skip rules and are kept as they are.
 */
internal object FamilyTreeMapper {

    /** true if a tree of [ruleSet], or of a rule set it embeds, needs mapping */
    fun needsMapping(ruleSet: RuntimeRuleSet): Boolean =
        null != ruleSet.family || ruleSet.findEmbeddedRuleSets().any { null != it.family }

    fun map(td: TreeData, ruleSet: RuntimeRuleSet): TreeData {
        td as TreeDataComplete2
        val fam = ruleSet.family
        val cache = HashMap<Pair<SpptDataNode, RuntimeRuleSet>, SpptDataNode>()
        fun mapNode(n: SpptDataNode, rs: RuntimeRuleSet = ruleSet): SpptDataNode = cache.getOrPut(Pair(n, rs)) {
            val rule = n.rule as RuntimeRule
            val own = rs.family?.toOwn(rule) ?: rule
            val cn = n as? CompleteTreeDataNode
            val versionOf = cn?.versionOf?.let { rs.family?.toOwn(it as RuntimeRule) ?: it }
            CompleteTreeDataNode(own, n.startPosition, n.nextInputPosition, n.nextInputNoSkip, n.option, n.dynamicPriority, n.isRepair, n.contextTag, versionOf, cn?.versionIs ?: false)
        }

        val r = TreeDataComplete2(td.forStateSetNumber)
        for ((p, alts) in td._complete) {
            val mp = mapNode(p)
            val mpRule = mp.rule as RuntimeRule
            // the child of an embedded node is the root of the embedded tree: a node of the embedded rule set
            val childRuleSet = if (mpRule.isEmbedded) (mpRule.rhs as RuntimeRuleRhsEmbedded).embeddedRuntimeRuleSet else ruleSet
            r._complete[mp] = alts.entries.associate { (opt, children) -> Pair(opt, children.map { mapNode(it, childRuleSet) }) }.toMutableMap()
        }
        for ((k, v) in td._preferred) {
            val rule = k.rule as RuntimeRule
            r._preferred[PreferredNode(fam?.toOwn(rule) ?: rule, k.startPosition, k.contextTag)] = mapNode(v)
        }
        r.root = td.root?.let { mapNode(it) }
        r.initialSkip = td.initialSkip
        for ((n, sd) in td._skipDataAfter) {
            r._skipDataAfter[mapNode(n)] = sd
        }
        for ((n, e) in td._embeddedFor) {
            val mn = mapNode(n)
            val embeddedRuleSet = ((mn.rule as RuntimeRule).rhs as RuntimeRuleRhsEmbedded).embeddedRuntimeRuleSet
            r._embeddedFor[mn] = when {
                needsMapping(embeddedRuleSet) -> map(e, embeddedRuleSet)
                else -> e
            }
        }
        return r
    }
}
