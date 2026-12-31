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
package net.akehurst.language.m2mTransform.processor

/**
 * Collection calls (MT-Q33 as changed by the deletion switch and 'unique domain', David 30 Dec 2026): a 'relate all' / 'map all' relates
 * the related source elements (0 until [nSource]) and the target elements (0 until [nTarget], positions for ordered kinds) by a set P of pairs:
 *  (1) every source element is in a pair;
 *  (3) [uniqueSource]: no target object is paired with two different source objects (for an ordered kind also: one source per position);
 *  (4) [uniqueTarget]: no source object is paired with two different target objects;
 *  order ([ordered]): source i before source k gives position j <= l (j < l under (3)): the partners are a subsequence, extras anywhere;
 *  completion ([complete], switch on): every target element that matches the called rule's pattern ([matching]) is in a pair, else it is an extra.
 * With the switch off a source element has one pair and further target elements are allowed.
 * [compatible] (k, j): the called rule holds between source k and target j. [sameSource] / [sameTarget]: the same object at two positions.
 * [valuesNotShared] (DP71a, David 30 Dec 2026): the partners are values in a List or Bag: each source element gets a place of its own.
 * Returns the pairs found, or null if there is no such P.
 */
internal object M2mCollectionPairs {

    fun pairs(
        nSource: Int,
        nTarget: Int,
        ordered: Boolean,
        uniqueSource: Boolean,
        uniqueTarget: Boolean,
        complete: Boolean,
        valuesNotShared: Boolean,
        compatible: (k: Int, j: Int) -> Boolean,
        matching: (j: Int) -> Boolean,
        sameSource: (k1: Int, k2: Int) -> Boolean,
        sameTarget: (j1: Int, j2: Int) -> Boolean
    ): List<Pair<Int, Int>>? {
        val p = if (ordered) orderedPairs(nSource, nTarget, uniqueSource || valuesNotShared, uniqueTarget, complete, compatible, matching, sameTarget)
        else if (valuesNotShared) unorderedPairs(nSource, nTarget, true, uniqueTarget, complete, compatible, matching, { a, b -> a == b }, { a, b -> a == b })
        else unorderedPairs(nSource, nTarget, uniqueSource, uniqueTarget, complete, compatible, matching, sameSource, sameTarget)
        return p?.takeIf { holdsForObjects(it, uniqueSource, uniqueTarget, sameSource, sameTarget) }
    }

    /**
     * enforce's choice of P (David 31 Dec 2026, 16:56 CET) and check's choice of partners for the whole transform (recheck4 A1, recheck5 D): with the
     * switch off, the sets P (each source element one pair) in order, source element 0 first, each in target order, up to [limit] of them.
     * [allowed] (k, j): the pair breaks no 'unique' marker against the pairs chosen outside this call. Null if more than [budget] steps were needed
     * (the caller then takes the one P of [pairs]).
     */
    fun enumerate(
        nSource: Int,
        nTarget: Int,
        ordered: Boolean,
        uniqueSource: Boolean,
        uniqueTarget: Boolean,
        valuesNotShared: Boolean,
        compatible: (k: Int, j: Int) -> Boolean,
        allowed: (k: Int, j: Int) -> Boolean,
        sameSource: (k1: Int, k2: Int) -> Boolean,
        sameTarget: (j1: Int, j2: Int) -> Boolean,
        limit: Int,
        budget: Int = 100_000
    ): List<List<Pair<Int, Int>>>? {
        val strict = uniqueSource || valuesNotShared
        val result = mutableListOf<List<Pair<Int, Int>>>()
        val chosen = mutableListOf<Pair<Int, Int>>()
        var steps = 0
        var overBudget = false
        fun fits(k: Int, j: Int): Boolean {
            for ((kb, jb) in chosen) {
                if (valuesNotShared && ordered.not() && jb == j) return false
                if (uniqueSource && sameTarget(j, jb) && sameSource(k, kb).not()) return false
                if (uniqueTarget && sameSource(k, kb) && sameTarget(j, jb).not()) return false
            }
            return true
        }

        fun dfs(k: Int, minJ: Int) {
            if (k == nSource) {
                result.add(chosen.toList())
                return
            }
            for (j in (if (ordered) minJ else 0) until nTarget) {
                if (++steps > budget) {
                    overBudget = true
                    return
                }
                if (compatible(k, j).not() || allowed(k, j).not() || fits(k, j).not()) continue
                chosen.add(Pair(k, j))
                dfs(k + 1, if (strict) j + 1 else j)
                chosen.removeAt(chosen.lastIndex)
                if (overBudget || result.size >= limit) return
            }
        }
        if (limit > 0) dfs(0, 0)
        return if (overBudget) null else result
    }

    /** (3) and (4) by object, for one object at several positions */
    fun holdsForObjects(p: List<Pair<Int, Int>>, uniqueSource: Boolean, uniqueTarget: Boolean, sameSource: (Int, Int) -> Boolean, sameTarget: (Int, Int) -> Boolean): Boolean {
        for (a in p.indices) for (b in a + 1 until p.size) {
            val (ka, ja) = p[a]
            val (kb, jb) = p[b]
            if (uniqueSource && sameTarget(ja, jb) && sameSource(ka, kb).not()) return false
            if (uniqueTarget && sameSource(ka, kb) && sameTarget(ja, jb).not()) return false
        }
        return true
    }

    private class Step(val reuse: Boolean, val advance: Int)

    /**
     * the target positions in order; the state is (position j, last source c that has a pair, the position of c's first pair).
     * At each position: leave it, pair it again with c (completion only), and/or pair it with the next sources c+1, c+2, ..
     */
    private fun orderedPairs(
        n: Int, m: Int, uniqueSource: Boolean, uniqueTarget: Boolean, complete: Boolean,
        compatible: (Int, Int) -> Boolean, matching: (Int) -> Boolean, sameTarget: (Int, Int) -> Boolean
    ): List<Pair<Int, Int>>? {
        val memo = mutableMapOf<Triple<Int, Int, Int>, Step?>()
        val fail = Step(false, -1)
        fun solve(j: Int, c: Int, pc: Int): Step? {
            if (j == m) return if (c == n - 1) Step(false, 0) else null
            val key = Triple(j, c, pc)
            memo[key]?.let { return if (it === fail) null else it }
            memo[key] = fail // no cycles: j grows
            val mustPair = complete && matching(j)
            var found: Step? = null
            val reuseOptions = if (complete && c >= 0 && compatible(c, j) && (uniqueTarget.not() || sameTarget(pc, j))) listOf(false, true) else listOf(false)
            loop@ for (reuse in reuseOptions) {
                var t = 0
                while (true) {
                    val count = t + (if (reuse) 1 else 0)
                    val ok = (mustPair.not() || count > 0) && (uniqueSource.not() || count <= 1)
                    if (ok) {
                        val nc = c + t
                        val npc = if (t > 0) j else pc
                        if (null != solve(j + 1, nc, npc)) {
                            found = Step(reuse, t)
                            break@loop
                        }
                    }
                    if (c + t + 1 >= n || compatible(c + t + 1, j).not()) break
                    if (uniqueSource && count >= 1) break
                    t++
                }
            }
            memo[key] = found ?: fail
            return found
        }

        if (null == solve(0, -1, -1)) return null
        val result = mutableListOf<Pair<Int, Int>>()
        var c = -1
        var pc = -1
        for (j in 0 until m) {
            val st = memo[Triple(j, c, pc)] ?: return null
            if (st.reuse) result.add(Pair(c, j))
            for (i in 1..st.advance) result.add(Pair(c + i, j))
            if (st.advance > 0) {
                c += st.advance
                pc = j
            }
        }
        return result
    }

    /** Set, Bag, Collection: the same conditions without order, by objects (the distinct source and target objects) */
    private fun unorderedPairs(
        n: Int, m: Int, uniqueSource: Boolean, uniqueTarget: Boolean, complete: Boolean,
        compatible: (Int, Int) -> Boolean, matching: (Int) -> Boolean, sameSource: (Int, Int) -> Boolean, sameTarget: (Int, Int) -> Boolean
    ): List<Pair<Int, Int>>? {
        val src = (0 until n).filter { k -> (0 until k).none { sameSource(it, k) } }
        val tgt = (0 until m).filter { j -> (0 until j).none { sameTarget(it, j) } }
        val adj = src.map { k -> tgt.indices.filter { ti -> compatible(k, tgt[ti]) } }
        val needed = if (complete) tgt.indices.filter { matching(tgt[it]) } else emptyList()
        // a source object takes one target object; under (3) a target object is taken by one source object
        val owner = IntArray(tgt.size) { -1 }
        val partner = IntArray(src.size) { -1 }
        fun augment(s: Int, seen: BooleanArray): Boolean {
            for (t in adj[s]) {
                if (seen[t]) continue
                seen[t] = true
                if (owner[t] < 0 || augment(owner[t], seen)) {
                    owner[t] = s
                    partner[s] = t
                    return true
                }
            }
            return false
        }

        val pairs = mutableListOf<Pair<Int, Int>>()
        when {
            complete && uniqueTarget -> {
                // each source object one target object, every matching target object the partner of its own source object:
                // first a matching that covers the needed targets (from their side), then each source object (augmenting keeps what is matched)
                val radj = tgt.indices.map { t -> src.indices.filter { t in adj[it] } }
                fun augmentT(t: Int, seen: BooleanArray): Boolean {
                    for (s in radj[t]) {
                        if (seen[s]) continue
                        seen[s] = true
                        if (partner[s] < 0 || augmentT(partner[s], seen)) {
                            partner[s] = t
                            owner[t] = s
                            return true
                        }
                    }
                    return false
                }
                for (t in needed) if (augmentT(t, BooleanArray(src.size)).not()) return null
                for (s in src.indices) if (partner[s] < 0) {
                    if (uniqueSource) {
                        if (augment(s, BooleanArray(tgt.size)).not()) return null
                    } else {
                        partner[s] = adj[s].firstOrNull() ?: return null
                    }
                }
                src.indices.forEach { s -> pairs.add(Pair(src[s], tgt[partner[s]])) }
            }

            else -> {
                for (s in src.indices) {
                    if (uniqueSource) {
                        if (augment(s, BooleanArray(tgt.size)).not()) return null
                    } else {
                        partner[s] = adj[s].firstOrNull() ?: return null
                    }
                }
                src.indices.forEach { s -> pairs.add(Pair(src[s], tgt[partner[s]])) }
                // completion: every matching target object is related to some source object (several allowed without (4))
                for (t in needed) {
                    if (src.indices.any { partner[it] == t }) continue
                    val s = src.indices.firstOrNull { t in adj[it] && (uniqueTarget.not()) } ?: return null
                    pairs.add(Pair(src[s], tgt[t]))
                }
            }
        }
        // every source position (also a repeated object) is in a pair, with its object's partner
        val byObject = pairs.groupBy { it.first }
        return (0 until n).flatMap { k -> (byObject[src.first { sameSource(it, k) }] ?: emptyList()).map { Pair(k, it.second) } }
    }

    /**
     * the completion (3') of [pairs] (switch on): in target order, a matching target element in no pair gets the first source element the rule holds for
     * such that (3), (4), the order and DP71a stay true; returns the target positions that stay in no pair (the extras of this call)
     */
    fun extras(
        pairs: List<Pair<Int, Int>>,
        nSource: Int,
        nTarget: Int,
        ordered: Boolean,
        uniqueSource: Boolean,
        uniqueTarget: Boolean,
        valuesNotShared: Boolean,
        compatible: (k: Int, j: Int) -> Boolean,
        matching: (j: Int) -> Boolean,
        sameSource: (k1: Int, k2: Int) -> Boolean,
        sameTarget: (j1: Int, j2: Int) -> Boolean
    ): List<Int> {
        val p = pairs.toMutableList()
        val strict = uniqueSource || valuesNotShared
        val result = mutableListOf<Int>()
        for (j in 0 until nTarget) {
            if (matching(j).not() || p.any { it.second == j }) continue
            val k = (0 until nSource).firstOrNull { k ->
                compatible(k, j) &&
                        (ordered.not() || p.all { (k2, j2) -> if (k2 < k) (if (strict) j2 < j else j2 <= j) else if (k2 > k) (if (strict) j2 > j else j2 >= j) else true }) &&
                        (uniqueSource.not() || p.none { (k2, j2) -> sameTarget(j2, j) && sameSource(k2, k).not() }) &&
                        (uniqueTarget.not() || p.none { (k2, j2) -> sameSource(k2, k) && sameTarget(j2, j).not() })
            }
            if (null == k) result.add(j) else p.add(Pair(k, j))
        }
        return result
    }
}
