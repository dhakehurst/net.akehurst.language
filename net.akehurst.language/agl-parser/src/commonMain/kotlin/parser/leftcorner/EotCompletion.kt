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

import net.akehurst.language.agl.runtime.graph.GrowingNodeIndex
import net.akehurst.language.agl.runtime.structure.*
import net.akehurst.language.parser.api.RulePosition

/**
 * The shortlex-least completion u* at the end of the text (formal proof Part III, §sec:eotcompl: Def compl, Def sigma, Lemma sigma, Lemma eotcompl).
 *
 * u* = min over the nodes nu ending at n in the guard-free closure P^n and their previous paths nu_r -> ... -> nu_0 of
 *   hd(nu_r) . prod_l tau(sym nu_{l+1}, item q_l) . sigma(rest q_l)
 * where hd(nu) = sigma(rest of its item) (nu incomplete), sigma(X) is the shortlex-least yield of X and tau(X, B) the shortlex-least
 * word of the rests along a left-corner chain from X up to B. Words are ordered shortlex: shorter first, then by [terminalOrder] (R5).
 * Concatenation is monotone in that order, so the least value per node is kept.
 */
internal class EotCompletion(
    private val previousOf: (GrowingNodeIndex) -> Set<GrowingNodeIndex>,
    private val terminalOrder: Comparator<RuntimeRule>
) {
    private val wordOrder: Comparator<List<RuntimeRule>> = Comparator { a, b ->
        when {
            a.size != b.size -> a.size.compareTo(b.size)
            else -> {
                var r = 0
                for (i in a.indices) {
                    r = terminalOrder.compare(a[i], b[i])
                    if (0 != r) break
                }
                r
            }
        }
    }

    private fun min(a: List<RuntimeRule>?, b: List<RuntimeRule>?): List<RuntimeRule>? = when {
        null == a -> b
        null == b -> a
        wordOrder.compare(b, a) < 0 -> b
        else -> a
    }

    private fun concat(vararg ws: List<RuntimeRule>?): List<RuntimeRule>? = if (ws.any { null == it }) null else ws.flatMap { it!! }

    private fun repeat(w: List<RuntimeRule>?, k: Int): List<RuntimeRule>? = when {
        k <= 0 -> emptyList()
        null == w -> null
        else -> (1..k).flatMap { w }
    }

    // --- sigma: the shortlex-least yield (Def sigma), a fixpoint, exact after |N| rounds for a cycle-free productive grammar ---

    private val sigmaCache = HashMap<RuntimeRule, List<RuntimeRule>?>()
    private val sigmaDone = HashSet<RuntimeRule>()

    fun sigma(rule: RuntimeRule): List<RuntimeRule>? {
        if (sigmaDone.contains(rule).not()) computeSigma(rule)
        return sigmaCache[rule]
    }

    private fun sigmaOfItems(items: List<RuntimeRule>): List<RuntimeRule>? = concat(*items.map { sigmaCache[it] }.toTypedArray())

    private fun sigmaStep(rule: RuntimeRule): List<RuntimeRule>? = when (val rhs = rule.rhs) {
        is RuntimeRuleRhsEmpty, is RuntimeRuleRhsEmptyList -> emptyList()
        is RuntimeRuleRhsTerminal -> listOf(rule)
        is RuntimeRuleRhsGoal -> sigmaCache[rhs.userGoalRuleItem]
        is RuntimeRuleRhsEmbedded -> sigmaCache[rhs.embeddedStartRule]
        is RuntimeRuleRhsConcatenation -> sigmaOfItems(rhs.concatItems)
        is RuntimeRuleRhsChoice -> rhs.options.fold(null as List<RuntimeRule>?) { acc, op -> min(acc, sigmaOfItems(op.rhsItems[0].map { it as RuntimeRule })) }
        is RuntimeRuleRhsOptional -> emptyList()
        is RuntimeRuleRhsListSimple -> repeat(sigmaCache[rhs.repeatedRhsItem], rhs.min)
        is RuntimeRuleRhsListSeparated -> listSeparated(sigmaCache[rhs.repeatedRhsItem], sigmaCache[rhs.separatorRhsItem], rhs.min)
    }

    private fun listSeparated(item: List<RuntimeRule>?, sep: List<RuntimeRule>?, numItems: Int): List<RuntimeRule>? = when {
        numItems <= 0 -> emptyList()
        else -> concat(item, repeat(concat(sep, item), numItems - 1))
    }

    private fun computeSigma(start: RuntimeRule) {
        // the rules reachable from start that are not done yet
        val universe = LinkedHashSet<RuntimeRule>()
        val todo = ArrayDeque(listOf(start))
        while (todo.isNotEmpty()) {
            val r = todo.removeFirst()
            if (sigmaDone.contains(r) || universe.add(r).not()) continue
            todo.addAll(itemsOf(r))
        }
        var changed = true
        while (changed) {
            changed = false
            for (r in universe) {
                val v = min(sigmaCache[r], sigmaStep(r))
                if (v != sigmaCache[r]) {
                    sigmaCache[r] = v
                    changed = true
                }
            }
        }
        sigmaDone.addAll(universe)
    }

    private fun itemsOf(rule: RuntimeRule): List<RuntimeRule> = when (val rhs = rule.rhs) {
        is RuntimeRuleRhsTerminal -> emptyList()
        is RuntimeRuleRhsGoal -> listOf(rhs.userGoalRuleItem)
        is RuntimeRuleRhsEmbedded -> listOf(rhs.embeddedStartRule)
        is RuntimeRuleRhsConcatenation -> rhs.concatItems
        is RuntimeRuleRhsChoice -> rhs.options.flatMap { op -> op.rhsItems[0].map { it as RuntimeRule } }
        is RuntimeRuleRhsOptional -> listOf(rhs.optionalItem)
        is RuntimeRuleRhsListSimple -> listOf(rhs.repeatedRhsItem)
        is RuntimeRuleRhsListSeparated -> listOf(rhs.repeatedRhsItem, rhs.separatorRhsItem)
    }

    // --- rests of items ---

    /** items of [rp]'s option from position [p] on (concatenation-like rules only) */
    private fun concatItemsFrom(rp: RulePositionRuntime, p: Int): List<RuntimeRule>? = when (val rhs = rp.rule.rhs) {
        is RuntimeRuleRhsConcatenation -> rhs.concatItems.drop(p)
        is RuntimeRuleRhsChoice -> rhs.options[rp.option.asIndex].rhsItems[0].map { it as RuntimeRule }.drop(p)
        else -> null
    }

    /** number of items (not separators) a list node holds, from its number of non-skip children */
    private fun listItems(rhs: RuntimeRuleRhsList, numChildren: Int): Int = when (rhs) {
        is RuntimeRuleRhsListSimple -> numChildren
        is RuntimeRuleRhsListSeparated -> (numChildren + 1) / 2
    }

    /** sigma(rest q): the least word that completes the item [rp] of a node with [numChildren] non-skip children */
    private fun restFrom(rp: RulePositionRuntime, numChildren: Int): List<RuntimeRule>? {
        if (rp.isAtEnd) return emptyList()
        return when (val rhs = rp.rule.rhs) {
            is RuntimeRuleRhsTerminal -> emptyList()
            is RuntimeRuleRhsGoal -> if (rp.isAtStart) sigma(rhs.userGoalRuleItem) else emptyList()
            is RuntimeRuleRhsEmbedded -> if (rp.isAtStart) sigma(rp.rule) else emptyList()
            is RuntimeRuleRhsConcatenation, is RuntimeRuleRhsChoice -> concatItemsFrom(rp, rp.position)?.let { items -> concat(*items.map { sigma(it) }.toTypedArray()) }
            is RuntimeRuleRhsOptional -> if (rp.option == RulePosition.OPTION_OPTIONAL_ITEM && rp.isAtStart) sigma(rhs.optionalItem) else emptyList()
            is RuntimeRuleRhsListSimple -> when {
                rp.option.isEmpty -> emptyList()
                rp.isAtStart -> repeat(sigma(rhs.repeatedRhsItem), rhs.min)
                else -> repeat(sigma(rhs.repeatedRhsItem), rhs.min - listItems(rhs, numChildren))
            }

            is RuntimeRuleRhsListSeparated -> when {
                rp.option.isEmpty -> emptyList()
                rp.isAtStart -> listSeparated(sigma(rhs.repeatedRhsItem), sigma(rhs.separatorRhsItem), rhs.min)
                RulePosition.POSITION_SLIST_SEPARATOR == rp.position -> {
                    // after an item: the list may end once it has min items, else a separator and an item each
                    repeat(concat(sigma(rhs.separatorRhsItem), sigma(rhs.repeatedRhsItem)), rhs.min - listItems(rhs, numChildren))
                }

                else -> {
                    // after a separator: an item is needed
                    val have = listItems(rhs, numChildren)
                    concat(sigma(rhs.repeatedRhsItem), repeat(concat(sigma(rhs.separatorRhsItem), sigma(rhs.repeatedRhsItem)), rhs.min - have - 1))
                }
            }
        }
    }

    /** sigma(rest after the next item B) of item [rp], for each B it expects: B -> that rest */
    private fun restsAfterNext(rp: RulePositionRuntime, numChildren: Int): Map<RuntimeRule, List<RuntimeRule>?> {
        if (rp.isAtEnd) return emptyMap()
        return when (val rhs = rp.rule.rhs) {
            is RuntimeRuleRhsTerminal -> emptyMap()
            is RuntimeRuleRhsGoal -> if (rp.isAtStart) mapOf(rhs.userGoalRuleItem to emptyList()) else emptyMap()
            is RuntimeRuleRhsEmbedded -> emptyMap()
            is RuntimeRuleRhsConcatenation, is RuntimeRuleRhsChoice -> {
                val items = concatItemsFrom(rp, rp.position) ?: emptyList()
                if (items.isEmpty()) emptyMap() else mapOf(items[0] to concat(*items.drop(1).map { sigma(it) }.toTypedArray()))
            }

            is RuntimeRuleRhsOptional -> if (rp.isAtStart && rp.option == RulePosition.OPTION_OPTIONAL_ITEM) mapOf(rhs.optionalItem to emptyList()) else emptyMap()
            is RuntimeRuleRhsListSimple -> when {
                rp.option.isEmpty -> emptyMap()
                else -> {
                    val have = if (rp.isAtStart) 0 else listItems(rhs, numChildren)
                    mapOf(rhs.repeatedRhsItem to repeat(sigma(rhs.repeatedRhsItem), rhs.min - have - 1))
                }
            }

            is RuntimeRuleRhsListSeparated -> when {
                rp.option.isEmpty -> emptyMap()
                rp.isAtStart -> mapOf(rhs.repeatedRhsItem to repeat(concat(sigma(rhs.separatorRhsItem), sigma(rhs.repeatedRhsItem)), rhs.min - 1))
                RulePosition.POSITION_SLIST_SEPARATOR == rp.position -> {
                    val have = listItems(rhs, numChildren)
                    mapOf(rhs.separatorRhsItem to concat(sigma(rhs.repeatedRhsItem), repeat(concat(sigma(rhs.separatorRhsItem), sigma(rhs.repeatedRhsItem)), rhs.min - have - 1)))
                }

                else -> {
                    val have = listItems(rhs, numChildren)
                    mapOf(rhs.repeatedRhsItem to repeat(concat(sigma(rhs.separatorRhsItem), sigma(rhs.repeatedRhsItem)), rhs.min - have - 1))
                }
            }
        }
    }

    // --- tau: least rests along a left-corner chain (a shortest path, Dijkstra with shortlex words) ---

    /** Y -> (C, sigma of the rest of an option of C after its first item Y) */
    private fun leftCornerEdges(rules: Collection<RuntimeRule>): Map<RuntimeRule, List<Pair<RuntimeRule, List<RuntimeRule>?>>> =
        rules.flatMap { c -> firstItemsOf(c).map { y -> Pair(y, c) } }.groupBy({ it.first }, { it.second }).mapValues { (y, cs) -> cs.distinct().flatMap { leftCornerEdges(y, listOf(it)) } }

    private fun firstItemsOf(c: RuntimeRule): List<RuntimeRule> = when (val rhs = c.rhs) {
        is RuntimeRuleRhsConcatenation -> listOfNotNull(rhs.concatItems.firstOrNull())
        is RuntimeRuleRhsChoice -> rhs.options.mapNotNull { op -> op.rhsItems[0].firstOrNull() as RuntimeRule? }
        is RuntimeRuleRhsOptional -> listOf(rhs.optionalItem)
        is RuntimeRuleRhsListSimple -> listOf(rhs.repeatedRhsItem)
        is RuntimeRuleRhsListSeparated -> listOf(rhs.repeatedRhsItem)
        else -> emptyList()
    }

    private fun leftCornerEdges(y: RuntimeRule, rules: Collection<RuntimeRule>): List<Pair<RuntimeRule, List<RuntimeRule>?>> = rules.flatMap { c ->
        when (val rhs = c.rhs) {
            is RuntimeRuleRhsConcatenation -> if (rhs.concatItems.firstOrNull() == y) listOf(c to concat(*rhs.concatItems.drop(1).map { sigma(it) }.toTypedArray())) else emptyList()
            is RuntimeRuleRhsChoice -> rhs.options.mapNotNull { op ->
                val items = op.rhsItems[0].map { it as RuntimeRule }
                if (items.firstOrNull() == y) c to concat(*items.drop(1).map { sigma(it) }.toTypedArray()) else null
            }

            is RuntimeRuleRhsOptional -> if (rhs.optionalItem == y) listOf(c to emptyList()) else emptyList()
            is RuntimeRuleRhsListSimple -> if (rhs.repeatedRhsItem == y) listOf(c to repeat(sigma(y), rhs.min - 1)) else emptyList()
            is RuntimeRuleRhsListSeparated -> if (rhs.repeatedRhsItem == y) listOf(c to repeat(concat(sigma(rhs.separatorRhsItem), sigma(y)), rhs.min - 1)) else emptyList()
            else -> emptyList()
        }
    }

    private var edgesFrom: Map<RuntimeRule, List<Pair<RuntimeRule, List<RuntimeRule>?>>> = emptyMap()
    private val tauCache = HashMap<RuntimeRule, Map<RuntimeRule, List<RuntimeRule>>>()

    /** tau(x, b) for every b reachable from x by left-corner chains */
    private fun tauFrom(x: RuntimeRule): Map<RuntimeRule, List<RuntimeRule>> = tauCache.getOrPut(x) {
        val dist = HashMap<RuntimeRule, List<RuntimeRule>>()
        val done = HashSet<RuntimeRule>()
        dist[x] = emptyList()
        while (true) {
            val u = dist.entries.filter { done.contains(it.key).not() }.minWithOrNull { a, b -> wordOrder.compare(a.value, b.value) } ?: break
            done.add(u.key)
            for ((c, w) in edgesFrom[u.key] ?: emptyList()) {
                if (null == w || done.contains(c)) continue
                val cand = u.value + w
                val cur = dist[c]
                if (null == cur || wordOrder.compare(cand, cur) < 0) dist[c] = cand
            }
        }
        dist
    }

    // --- u* ---

    /**
     * u* for the heads [heads] of P^n (incomplete, at n), or null if none is found.
     * [rules]: the rules that can hold the heads (for the left-corner chains).
     */
    fun completion(heads: Set<GrowingNodeIndex>, rules: Collection<RuntimeRule>): List<RuntimeRule>? {
        edgesFrom = leftCornerEdges(rules)
        // up(nu, x): the least word completing everything above node nu once its symbol x (the rule of one of its items) is complete.
        // The (node, rule) pairs with their links form a graph that can have cycles (empty steps), so up is computed as a fixpoint
        // (values only decrease, and shortlex is a well-order), not by a memo with cycles cut.
        val links = HashMap<Pair<GrowingNodeIndex, RuntimeRule>, List<Pair<Pair<GrowingNodeIndex, RuntimeRule>, List<RuntimeRule>>>>()
        val todo = ArrayDeque(heads.flatMap { nu -> nu.runtimeState.state.rulePosition.map { Pair(nu, it.rule) } })
        while (todo.isNotEmpty()) {
            val key = todo.removeFirst()
            if (links.containsKey(key)) continue
            val (nu, x) = key
            val out = mutableListOf<Pair<Pair<GrowingNodeIndex, RuntimeRule>, List<RuntimeRule>>>()
            if (x.isGoal.not()) {
                val taus = tauFrom(x)
                for (p in previousOf(nu)) {
                    for (q in p.runtimeState.state.rulePosition) {
                        for ((b, rest) in restsAfterNext(q, p.numNonSkipChildren)) {
                            val tau = taus[b] ?: continue
                            if (null == rest) continue
                            val above = Pair(p, q.rule)
                            out.add(Pair(above, tau + rest))
                            todo.addLast(above)
                        }
                    }
                }
            }
            links[key] = out
        }
        val upValue = HashMap<Pair<GrowingNodeIndex, RuntimeRule>, List<RuntimeRule>>()
        for (key in links.keys) if (key.second.isGoal) upValue[key] = emptyList()
        var changed = true
        while (changed) {
            changed = false
            for ((key, out) in links) {
                var best = upValue[key]
                for ((above, w) in out) {
                    val a = upValue[above] ?: continue
                    best = min(best, w + a)
                }
                if (null != best && best != upValue[key]) {
                    upValue[key] = best
                    changed = true
                }
            }
        }
        fun up(nu: GrowingNodeIndex, x: RuntimeRule): List<RuntimeRule>? = upValue[Pair(nu, x)]

        var result: List<RuntimeRule>? = null
        for (nu in heads) {
            for (q in nu.runtimeState.state.rulePosition) {
                if (q.isAtEnd) continue
                result = min(result, concat(restFrom(q, nu.numNonSkipChildren), up(nu, q.rule)))
            }
        }
        return result
    }
}
