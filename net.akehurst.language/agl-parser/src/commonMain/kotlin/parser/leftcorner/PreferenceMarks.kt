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

import net.akehurst.language.agl.runtime.graph.GrowingNodeIndex
import net.akehurst.language.agl.runtime.graph.PrefChild
import net.akehurst.language.agl.runtime.graph.PrefElem
import net.akehurst.language.agl.runtime.graph.PrefEntry
import net.akehurst.language.agl.runtime.graph.PrefListChild
import net.akehurst.language.agl.runtime.graph.PrefMarkComplete
import net.akehurst.language.agl.runtime.graph.PrefMarkIncomplete
import net.akehurst.language.agl.runtime.graph.PrefMarkList
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.automaton.leftcorner.ParserState
import net.akehurst.language.automaton.leftcorner.ParserStateSet
import net.akehurst.language.automaton.leftcorner.PreferenceAnalysis
import net.akehurst.language.parser.api.Assoc
import net.akehurst.language.parser.api.OptionNum

/**
 * The preference rules on finished subtrees (formal definition, Section "Preference rules on finished subtrees").
 * Every node carries a mark (Def marks), computed bottom-up from the marks of its children at each (Height) and (Graft);
 * a step is refused when it decides a refused pair of Def refused (Prop markcheck). The check reads only the head's mark,
 * the previous node's mark and the target, never the next token or another stack, and a (Height) never reads the mark of the
 * context, so it is a local filter that needs no context tags (Prop marklocal).
 *
 * Every check of a node H is made at the step that completes H, except the conditions on the place of H and on the parent of a
 * two-element spine line, which become pending entries of H, decided where the chain of H stops. Some checks are made earlier,
 * as soon as all their conditions are decided (this only saves work): the entries of a child whose chain stops when it is attached.
 */
internal class PreferenceMarks(stateSet: ParserStateSet) {

    companion object {
        /** the value of a step that is refused */
        val REFUSED = Any()
    }

    private val a: PreferenceAnalysis = stateSet.core.preference
    val active: Boolean = a.active
    private val places = if (active) a.placesFor(stateSet.canonicalUserGoalRule) else null
    private val goalRule: RuntimeRule? = if (active) stateSet.goalRule as RuntimeRule else null

    /** number of steps refused (for measurements) */
    var refused = 0L; private set

    private fun refuse(): Any {
        refused++
        return REFUSED
    }

    // ---------------- children ----------------

    /**
     * what a parent of rule [parent] keeps of the complete [head] as a child, the operators it contributes to the parent and whether
     * it makes the parent read a foreign terminal (Def prefrule: operators read, repaired 01/01/2027, C2-3). A leaf child is always
     * read. A node of a symbol that can reach a named rule reads the operators that its children contribute by conditions (i) and (ii);
     * a node of any other symbol collects all operators of lines read below it and the foreign flag, to hand them to its parent.
     */
    private fun asChild(head: GrowingNodeIndex, parent: RuntimeRule): Triple<PrefChild, Set<RuntimeRule>, Boolean> {
        val nonEmpty = head.isEmptyMatch.not()
        val rule = head.state.firstRule
        val collects = a.passesOperators(parent)
        if (rule.isTerminal) {
            val isOp = a.operatorTerminals.contains(rule)
            val ops = if (isOp) setOf(rule) else emptySet()
            val foreign = collects && nonEmpty && isOp.not() && rule.isEmptyTerminal.not() && rule.isEmptyListTerminal.not() && a.isLiteral(rule).not()
            return Triple(if (nonEmpty) PrefChild.PLAIN else PrefChild.EMPTY, ops, foreign)
        }
        val m = head.prefMark as? PrefMarkComplete ?: return Triple(if (nonEmpty) PrefChild.PLAIN else PrefChild.EMPTY, emptySet(), false)
        val child = PrefChild(nonEmpty, m.left, m.right, m.entries)
        // m.ops and m.foreign are empty for a child that can reach a named rule: it contributes nothing (condition (i))
        return if (collects) Triple(child, m.ops, m.foreign) else Triple(child, a.contributes(parent, m.ops, m.foreign), false)
    }

    /** the elements with no place yet get the place [place] and the parent rule [parent]: the chain of their node stops here */
    private fun placed(s: Set<PrefElem>, place: RuntimeRule, parent: RuntimeRule): Set<PrefElem> =
        if (s.none { null == it.place }) s else reduce(s.mapTo(HashSet(s.size)) { if (null == it.place) it.copy(place = place, parent = parent) else it })

    // a fixed order of elements, so that the element kept for a key is always the same one and the reduced mark is a function of the subtree
    private val elemOrder = compareBy<PrefElem>({ it.rule.number }, { it.option.value }, { it.open }, { it.place?.number ?: -1 }, { it.parent?.number ?: -1 }, { it.lines.sorted().joinToString(",") })

    /**
     * The reduced set of elements (Def marks, (R2) and (R3), second parser review C2-6): for each block b, of the elements ranked in b with
     * the same key (the open item symbol, the place, the parent rule if some line of b has a spine, and the parent of the element's spine
     * line in b), only one with the lowest rank in b; and for the elements that can be the L of a shared-beginning pair, one with the lowest
     * rank for each rule, option, open index and place (and the same spine data). Every element kept is in the full set, and for every
     * element of the full set that a check could use, one that it uses as well is kept (Prop markcheck (e)), so the same steps are refused.
     */
    private fun reduce(s: Set<PrefElem>): Set<PrefElem> {
        if (s.size <= 1) return s
        val keep = HashSet<PrefElem>()
        for (b in a.blockList) {
            val spine = a.blockHasSpine(b)
            val best = HashMap<List<Any?>, Pair<Int, PrefElem>>()
            for (e in s) {
                val bl = b.lineFor(e.lines) ?: continue
                val u = if (spine) e.parent else null
                val key = listOf(a.openItem(e.rule, e.option, e.open), e.place, u, bl.spineParent)
                keepLowest(best, key, bl.rank, e)
                if (a.canBeSharedBeginningL(e.rule, e.option)) keepLowest(best, listOf(e.rule, e.option, e.open, e.place, u, bl.spineParent, true), bl.rank, e)
            }
            for (v in best.values) keep.add(v.second)
        }
        return if (keep.size == s.size) s else keep
    }

    private fun keepLowest(best: HashMap<List<Any?>, Pair<Int, PrefElem>>, key: List<Any?>, rank: Int, e: PrefElem) {
        val o = best[key]
        if (null == o || rank < o.first || (rank == o.first && elemOrder.compare(e, o.second) < 0)) best[key] = Pair(rank, e)
    }

    /**
     * What a node of [rule] in the state [target] keeps of what it has read, with [ops] and [foreign] read now (C2-3, C2-6): a node whose symbol
     * cannot reach a named rule keeps the operators and the foreign flag for its parent; a node of a named rule keeps the lines read, reduced
     * to the lowest one per block for each option of the state ((R1)); a node of any other rule keeps nothing, since nothing uses it.
     */
    private fun accumulate(rule: RuntimeRule, target: ParserState, ops0: Set<RuntimeRule>, read0: Set<Int>, foreign0: Boolean, ops: Set<RuntimeRule>, foreign: Boolean): Triple<Set<RuntimeRule>, Set<Int>, Boolean> = when {
        a.passesOperators(rule) -> Triple(if (ops.isEmpty()) ops0 else ops0 + ops, emptySet(), foreign0 || foreign)
        a.isNamed(rule) -> {
            val nl = a.linesReadByOperators(rule, ops)
            val all = if (nl.isEmpty()) read0 else read0 + nl
            Triple(emptySet(), a.reducedRead(rule, target.rulePosition.mapTo(HashSet()) { it.option }, all), false)
        }
        else -> Triple(emptySet(), emptySet(), false)
    }

    /** some entry of [entries] refuses when the chain stops with the place [place] and the parent [parent] */
    private fun decides(entries: Set<PrefEntry>, place: RuntimeRule, parent: RuntimeRule): Boolean =
        entries.any { (null == it.place || a.epsDerives(place, it.place)) && (null == it.parent || it.parent == parent) }

    /** an entry without a parent condition whose place condition fits [place] at once: a place higher up derives [place] (Def marks) */
    private fun fitsAtOnce(entries: Set<PrefEntry>, place: RuntimeRule): Boolean =
        entries.any { null == it.parent && null != it.place && a.epsDerives(place, it.place) }

    // ---------------- steps ----------------

    /** HEIGHT of [head] into a new node of [target]: the mark of the new node, or [REFUSED] */
    fun height(head: GrowingNodeIndex, target: ParserState): Any? {
        val rp = target.rulePosition.first()
        val rule = rp.rule as RuntimeRule
        val (child, ops, foreign) = asChild(head, rule)
        val place = head.state.firstRule
        return when {
            rule.isList -> {
                // the chain of a child stops at a list
                if (decides(child.entries, place, rule)) return refuse()
                val lc = if (child.nonEmpty) PrefListChild(false, placed(child.left, place, rule), placed(child.right, place, rule)) else null
                val (o, r, f) = accumulate(rule, target, emptySet(), emptySet(), false, ops, foreign)
                val m = PrefMarkList(o, lc, null, emptySet(), emptySet(), f, r)
                if (target.isAtEnd) completeList(rule, rp.option, m) else m
            }

            rule.isOptional -> {
                if (decides(child.entries, place, rule)) return refuse()
                val (o, r, f) = accumulate(rule, target, emptySet(), emptySet(), false, ops, foreign)
                completeNonList(rule, rp.option, PrefMarkIncomplete(o, listOf(child), f, r))
            }

            else -> {
                if (child.nonEmpty && fitsAtOnce(child.entries, place)) return refuse()
                if (child.nonEmpty && target.isAtEnd.not() && firstOperandRefusedAtHeight(target, child)) return refuse()
                val (o, r, f) = accumulate(rule, target, emptySet(), emptySet(), false, ops, foreign)
                val m = PrefMarkIncomplete(o, listOf(child), f, r)
                if (target.isAtEnd) completeNonList(rule, rp.option, m) else m
            }
        }
    }

    /**
     * The edge pair at the first operand of the new node H, decided at the (Height) that makes H when all its conditions are known
     * already (only saves work): one rule position in the target, its rule and option have one line (so its rank is known before the
     * operators are read), H is sure to get a second non-empty child, its line has no spine, and every place of H derives the operand.
     * It reads the head's mark and the target only.
     */
    private fun firstOperandRefusedAtHeight(target: ParserState, child: PrefChild): Boolean {
        if (child.right.isEmpty()) return false
        val rps = target.rulePosition
        val rp = rps.first()
        if (rps.any { it.rule != rp.rule || it.option != rp.option }) return false
        val rule = rp.rule as RuntimeRule
        val sure = sureFirstOperand(rule, rp.option) ?: return false
        val (lam, y, h) = sure
        for (e in placed(child.right, y, rule)) {
            val el = rankedLine(h.second, e) ?: continue
            if (below(el, h.first, true) && fits(e, rule, y) && places!!.alwaysTakes(rule, y)) return true
        }
        return false
    }

    /**
     * Formal definition Prop early (c)(ii) (rules with several lines, second parser review C2-17): the incomplete node of H (mark [m], in the
     * state [target]) has just read an operator of one of its lines, and no later symbol of its body can read an operator of a line of H that
     * is lower than its current rank, so that rank is final. With it, conditions 1, 3, 4 and 5 of (b): H is sure to get another non-empty
     * child, an element of the right-most spine of its first child is below H at its first operand, the symbols fit and every place of H
     * derives its first item. No spine line for H or for the element's line. Then every tree with this node has a refused pair.
     */
    private fun firstOperandRefusedNow(target: ParserState, m: PrefMarkIncomplete): Boolean {
        val rps = target.rulePosition
        val rp = rps.first()
        if (rps.any { it.rule != rp.rule || it.option != rp.option }) return false
        val rule = rp.rule as RuntimeRule
        if (rule.isList || rule.isOptional || a.linesOf(rule, rp.option).size < 2) return false
        val body = a.body(rule, rp.option) ?: return false
        val pos = rp.position
        if (pos <= 0 || pos >= body.size || (pos until body.size).all { a.nullable.contains(body[it]) }) return false
        val c0 = m.children.firstOrNull() ?: return false
        if (c0.nonEmpty.not() || c0.right.isEmpty()) return false
        val y = body[0]
        if (a.isOperand(y).not()) return false
        val blk = a.blockOf(y) ?: return false
        if (blk.lines.any { it.line.rule == rule && null != it.spineParent }) return false
        val h = blk.lineFor(m.read) ?: return false
        if (h.line.rule != rule) return false
        val lower = blk.lines.filter { it.line.rule == rule && it.line.names(rp.option) && it.rank < h.rank }.flatMapTo(HashSet()) { it.line.operators }
        if (lower.isNotEmpty() && a.terminalsReadFrom(rule, rp.option, pos).any { lower.contains(it) }) return false
        if (places!!.alwaysTakes(rule, y).not()) return false
        for (e in placed(c0.right, y, rule)) {
            val el = rankedLine(blk, e) ?: continue
            if (null != el.spineParent) continue
            if (below(el, h, true) && fits(e, rule, y)) return true
        }
        return false
    }

    private val _sureFirstOperand = HashMap<Pair<RuntimeRule, OptionNum>, Triple<Set<Int>, RuntimeRule, Pair<PreferenceAnalysis.BlockLine, PreferenceAnalysis.Block>>?>()

    /**
     * For a node of [rule], [option] whose first child is non-empty: its lines (when it has exactly one line), its first item when that is an
     * operand with a block, and its line in that block, when the node is sure to have a second non-empty child and the line has no spine.
     */
    private fun sureFirstOperand(rule: RuntimeRule, option: OptionNum) = _sureFirstOperand.getOrPut(Pair(rule, option)) {
        val lines = a.linesOf(rule, option)
        val body = a.body(rule, option)
        when {
            1 != lines.size || null == body || body.size < 2 -> null
            (1 until body.size).all { a.nullable.contains(body[it]) } -> null
            a.isOperand(body[0]).not() -> null
            else -> {
                val blk = a.blockOf(body[0])
                val h = blk?.lineFor(setOf(lines[0].id))
                if (null == blk || null == h || null != h.spineParent) null else Triple(setOf(lines[0].id), body[0], Pair(h, blk))
            }
        }
    }

    private val _staticDrop = HashMap<Pair<Any, ParserState>, Boolean>()

    /**
     * Static drop (formal definition, "The next token only saves work", (1)): a (Height) of a non-empty head into [target] in the context
     * [member] (a rule position of the previous node) that makes, for every rule position of the target, a node C that is sure to be on the
     * left-most spine of the last operand of the context's node H and refused there: H's last item is next, H is sure to have a non-empty
     * child before it, H and C each have one line (no spine), C is open on the left and sure to get a second non-empty child, C is below H
     * at its last operand, the symbols fit and every place of H derives the operand. Only removes steps that the check on marks removes.
     */
    fun staticHeightDrop(member: net.akehurst.language.agl.runtime.structure.RulePositionRuntime, target: ParserState): Boolean = _staticDrop.getOrPut(Pair(member, target)) {
        val hRule = member.rule as RuntimeRule
        val hBody = a.body(hRule, member.option)
        val p = member.position
        val hLines = a.linesOf(hRule, member.option)
        when {
            target.isAtEnd -> false
            null == hBody || 1 != hLines.size || p <= 0 || p != hBody.size - 1 -> false
            (0 until p).all { a.nullable.contains(hBody[it]) } -> false
            else -> {
                val y = hBody[p]
                val blk = if (a.isOperand(y)) a.blockOf(y) else null
                val h = blk?.lineFor(setOf(hLines[0].id))
                if (null == blk || null == h || null != h.spineParent || places!!.alwaysTakes(hRule, y).not()) false
                else target.rulePosition.all { trp ->
                    val cRule = trp.rule as RuntimeRule
                    val cBody = a.body(cRule, trp.option)
                    val cLines = a.linesOf(cRule, trp.option)
                    val el = if (1 == cLines.size) blk.lineOf(cLines[0].id) else null
                    when {
                        null == cBody || cBody.size < 2 || null == el || null != el.spineParent -> false
                        a.isOperand(cBody[0]).not() -> false
                        (1 until cBody.size).all { a.nullable.contains(cBody[it]) } -> false
                        below(el, h, false).not() -> false
                        else -> a.epsDerives(cBody[0], hRule) && a.epsDerives(y, cBody[0])
                    }
                }
            }
        }
    }

    /** GRAFT of [head] into [previous], making a node of [target]: the mark of the new node, or [REFUSED] */
    fun graft(previous: GrowingNodeIndex, head: GrowingNodeIndex, target: ParserState): Any? {
        val rp = target.rulePosition.first()
        val rule = rp.rule as RuntimeRule
        val (child, ops, foreign) = asChild(head, rule)
        val place = head.state.firstRule
        return when {
            rule.isList -> {
                val pm = previous.prefMark as? PrefMarkList ?: PrefMarkList.EMPTY
                if (decides(child.entries, place, rule)) return refuse()
                val sep = rule.isListSeparated && 1 == previous.numNonSkipChildren % 2
                val (o, r, f) = accumulate(rule, target, pm.ops, pm.read, pm.foreign, ops, foreign)
                val m0 = pm.copy(ops = o, read = r, foreign = f)
                val m = if (child.nonEmpty) {
                    val lc = PrefListChild(sep, placed(child.left, place, rule), placed(child.right, place, rule))
                    when {
                        null == m0.first -> m0.copy(first = lc)
                        null == m0.last -> m0.copy(last = lc)
                        m0.last.separator -> m0.copy(last = lc)
                        // the earlier last item is now a middle item: a non-empty child before it (the first) and after it (this one)
                        else -> m0.copy(middleLeft = reduce(m0.middleLeft + m0.last.left), middleRight = reduce(m0.middleRight + m0.last.right), last = lc)
                    }
                } else m0
                if (target.isAtEnd) completeList(rule, rp.option, m) else m
            }

            else -> {
                val pm = previous.prefMark as? PrefMarkIncomplete ?: PrefMarkIncomplete(emptySet(), emptyList())
                var c = child
                if (child.nonEmpty && child.entries.isNotEmpty()) {
                    if (pm.children.any { it.nonEmpty }) {
                        // a non-empty child before this one: the chain of this child stops here; the entries with no parent condition are
                        // decided now (the members of a merged previous have the same item symbols), the others when the node completes
                        if (child.entries.any { null == it.parent && (null == it.place || a.epsDerives(place, it.place)) }) return refuse()
                        c = child.copy(entries = child.entries.filterTo(HashSet()) { null != it.parent })
                    } else if (fitsAtOnce(child.entries, place)) return refuse()
                }
                val (o, r, f) = accumulate(rule, target, pm.ops, pm.read, pm.foreign, ops, foreign)
                val m = PrefMarkIncomplete(o, pm.children + c, f, r)
                if (target.isAtEnd.not() && r.isNotEmpty() && r != pm.read && firstOperandRefusedNow(target, m)) return refuse()
                if (target.isAtEnd) completeNonList(rule, rp.option, m) else m
            }
        }
    }

    /** GOAL: the chain of the root of the tree stops at the goal, its place is the start symbol (Def spine); true if refused */
    fun goalRefused(head: GrowingNodeIndex): Boolean {
        val m = head.prefMark as? PrefMarkComplete ?: return false
        if (m.entries.isEmpty()) return false
        return decides(m.entries, head.state.firstRule, goalRule!!).also { if (it) refused++ }
    }

    // ---------------- completion ----------------

    /** the line of [block] that ranks the element [e], null if it is not ranked there (a spine line whose parent is not the element's) */
    private fun rankedLine(block: PreferenceAnalysis.Block, e: PrefElem): PreferenceAnalysis.BlockLine? {
        val bl = block.lineFor(e.lines) ?: return null
        return if (null != bl.spineParent && bl.spineParent != e.parent) null else bl
    }

    /** L (line [l]) is below H (line [h]) at H's first operand ([first]) or last operand (Def refused) */
    private fun below(l: PreferenceAnalysis.BlockLine, h: PreferenceAnalysis.BlockLine, first: Boolean): Boolean = when {
        l.rank < h.rank -> true
        l.rank > h.rank -> false
        first -> Assoc.RIGHT == h.assoc
        else -> Assoc.LEFT == h.assoc
    }

    /** conditions (1) and (2) of an edge or list pair: [e] is open towards H, and the symbols fit (X ⇒ε* H's rule, Y ⇒ε* X) */
    private fun fits(e: PrefElem, hRule: RuntimeRule, y: RuntimeRule): Boolean {
        val x = a.openItem(e.rule, e.option, e.open) ?: return false
        return a.epsDerives(x, hRule) && a.epsDerives(y, x)
    }

    /**
     * A pair of H (rule [hRule], line [h]) whose conditions other than the place of H hold: refused now if every place of H derives
     * [placeMust] and H's line has no spine, otherwise a pending entry of H.
     */
    private fun pair(hRule: RuntimeRule, h: PreferenceAnalysis.BlockLine, placeMust: RuntimeRule, entries: MutableSet<PrefEntry>): Boolean {
        val always = places!!.alwaysTakes(hRule, placeMust)
        return when {
            always && null == h.spineParent -> true
            else -> {
                entries.add(PrefEntry(if (always) null else placeMust, h.spineParent))
                false
            }
        }
    }

    /**
     * the lines read by a node of [rule] with [option] whose incomplete node kept the lines [read] (Def prefrule, C1), reduced to the lowest
     * line of each block ((R1)); empty: unranked
     */
    private fun linesRead(rule: RuntimeRule, option: OptionNum, read: Set<Int>): Set<Int> {
        val lines = a.linesOf(rule, option)
        return when {
            lines.isEmpty() -> emptySet()
            1 == lines.size -> setOf(lines[0].id)
            else -> a.reducedLines(lines.mapNotNullTo(HashSet()) { l -> if (read.contains(l.id)) l.id else null })
        }
    }

    private fun result(left: Set<PrefElem>, right: Set<PrefElem>, entries: Set<PrefEntry>, ops: Set<RuntimeRule>, foreign: Boolean): PrefMarkComplete? =
        if (left.isEmpty() && right.isEmpty() && entries.isEmpty() && ops.isEmpty() && foreign.not()) null else PrefMarkComplete(reduce(left), reduce(right), entries, ops, foreign)

    /** the node of [rule], [option] with the children of [inc] completes: its mark, or [REFUSED] */
    private fun completeNonList(rule: RuntimeRule, option: OptionNum, inc: PrefMarkIncomplete): Any? {
        val body = a.body(rule, option) ?: error("Internal Error: no body for ${rule.tag} $option")
        val ch = inc.children
        val ne = ch.indices.filter { ch[it].nonEmpty }
        val stops = a.stopsChain(rule) || ne.size >= 2
        val entries = HashSet<PrefEntry>()
        var left: Set<PrefElem>
        var right: Set<PrefElem>
        if (ne.isEmpty()) {
            left = emptySet(); right = emptySet()
        } else if (stops.not()) {
            // one non-empty child, in a choice or concatenation: the chain goes on, the sets and entries pass up unchanged
            val c = ch[ne[0]]
            left = c.left; right = c.right; entries.addAll(c.entries)
        } else {
            for (i in ne) if (decides(ch[i].entries, body[i], rule)) return refuse()
            left = placed(ch[ne.first()].left, body[ne.first()], rule)
            right = placed(ch[ne.last()].right, body[ne.last()], rule)
        }
        val ops = inc.ops
        if (ne.size >= 2) {
            val lam = linesRead(rule, option, inc.read)
            if (lam.isNotEmpty()) {
                val f = ne.first()
                val l = ne.last()
                val yF = body[f]
                val yL = body[l]
                val fOperand = a.isOperand(yF)
                val lOperand = a.isOperand(yL)
                // edge pair at the first operand: L in R(f), open on the right
                if (fOperand) a.blockOf(yF)?.let { blk ->
                    val h = blk.lineFor(lam)
                    if (null != h) for (e in placed(ch[f].right, yF, rule)) {
                        val el = rankedLine(blk, e) ?: continue
                        if (below(el, h, true) && fits(e, rule, yF) && pair(rule, h, yF, entries)) return refuse()
                    }
                }
                // edge pair at the last operand: L in L(l), open on the left
                if (lOperand) a.blockOf(yL)?.let { blk ->
                    val h = blk.lineFor(lam)
                    if (null != h) for (e in placed(ch[l].left, yL, rule)) {
                        val el = rankedLine(blk, e) ?: continue
                        if (below(el, h, false) && fits(e, rule, yL) && pair(rule, h, yL, entries)) return refuse()
                    }
                }
                // shared-beginning pairs (dangling else): L in R(c), c at the index q of L's last non-empty child, with a non-empty child before c
                for (q in ne) {
                    if (q == f) continue
                    val rc = ch[q].right
                    if (rc.isEmpty()) continue
                    val blk = a.blockOf(body[q]) ?: continue
                    val h = blk.lineFor(lam) ?: continue
                    for (e in placed(rc, body[q], rule)) {
                        if (e.open != q) continue
                        val lBody = a.body(e.rule, e.option) ?: continue
                        if (lBody.size >= body.size || lBody != body.subList(0, lBody.size)) continue
                        if ((q + 1 until lBody.size).any { ch[it].nonEmpty }) continue
                        val el = rankedLine(blk, e) ?: continue
                        if (el.rank >= h.rank) continue
                        val pl = e.place ?: continue
                        if (a.epsDerives(pl, rule).not()) continue
                        if (pair(rule, h, e.rule, entries)) return refuse()
                    }
                }
                // the node's own element (named, two non-empty children, open on that side)
                if (fOperand) left = left + PrefElem(rule, option, lam, f, null, null)
                if (lOperand) right = right + PrefElem(rule, option, lam, l, null, null)
            }
        }
        return if (a.passesOperators(rule)) result(left, right, entries, ops, inc.foreign) else result(left, right, entries, emptySet(), false)
    }

    /** the list node of [rule], [option] with the mark [m] completes: its mark, or [REFUSED] */
    private fun completeList(rule: RuntimeRule, option: OptionNum, m: PrefMarkList): Any? {
        val first = m.first
        val last = m.last ?: m.first
        var left = first?.left ?: emptySet()
        var right = last?.right ?: emptySet()
        val entries = HashSet<PrefEntry>()
        if (null != first && null != m.last) {
            val lam = linesRead(rule, option, m.read)
            if (lam.isNotEmpty()) {
                val lastC = m.last
                val yF = a.listItem(rule, first.separator)!!
                val yL = a.listItem(rule, lastC.separator)!!
                val fOperand = a.isOperand(yF)
                val lOperand = a.isOperand(yL)
                // the pairs of a list are between its items, never at a separator, also when a separator is its first or
                // last non-empty child (formal definition Def refused, item 1; second parser review C2-13)
                if (fOperand && first.separator.not()) a.blockOf(yF)?.let { blk ->
                    val h = blk.lineFor(lam)
                    if (null != h) for (e in first.right) {
                        val el = rankedLine(blk, e) ?: continue
                        if (below(el, h, true) && fits(e, rule, yF) && pair(rule, h, yF, entries)) return refuse()
                    }
                }
                if (lOperand && lastC.separator.not()) a.blockOf(yL)?.let { blk ->
                    val h = blk.lineFor(lam)
                    if (null != h) for (e in lastC.left) {
                        val el = rankedLine(blk, e) ?: continue
                        if (below(el, h, false) && fits(e, rule, yL) && pair(rule, h, yL, entries)) return refuse()
                    }
                }
                // middle items, for min <= 2 only (strictly below: associativity selects only at the first and last operand)
                if (a.listMin(rule) <= 2 && (m.middleLeft.isNotEmpty() || m.middleRight.isNotEmpty())) {
                    val y = a.listItem(rule, false)!!
                    if (a.isOperand(y)) a.blockOf(y)?.let { blk ->
                        val h = blk.lineFor(lam)
                        if (null != h) for (e in m.middleLeft + m.middleRight) {
                            val el = rankedLine(blk, e) ?: continue
                            if (el.rank < h.rank && fits(e, rule, y) && pair(rule, h, y, entries)) return refuse()
                        }
                    }
                }
                if (fOperand) left = left + PrefElem(rule, option, lam, if (first.separator) 1 else 0, null, null)
                if (lOperand) right = right + PrefElem(rule, option, lam, if (lastC.separator) 1 else 0, null, null)
            }
        }
        return if (a.passesOperators(rule)) result(left, right, entries, m.ops, m.foreign) else result(left, right, entries, emptySet(), false)
    }
}
