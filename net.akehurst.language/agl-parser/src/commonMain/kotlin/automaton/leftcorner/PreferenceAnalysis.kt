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

package net.akehurst.language.automaton.leftcorner

import net.akehurst.language.agl.runtime.structure.PreferenceLineRef
import net.akehurst.language.agl.runtime.structure.PreferenceRuleIssue
import net.akehurst.language.agl.runtime.structure.RuntimePreferenceRule
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsChoice
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsConcatenation
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmbedded
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmpty
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmptyList
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsGoal
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsList
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSeparated
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSimple
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsLiteral
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsOptional
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsPattern
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsTerminal
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.parser.api.Assoc
import net.akehurst.language.parser.api.OptionNum
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.regex.api.RegexMatcher

/**
 * The static part of the preference rules of a rule set (formal definition, Section "Preference rules on finished subtrees":
 * Def prefrule, Def spine, Def refused, Def prefblocks, Def marks). Everything is computed when first used and never changed
 * afterwards, so parallel parses can read it.
 *
 * A line is identified over all blocks by its rule, option and operator set (Def prefblocks); [PrefLine.id] numbers them.
 * A block is the preference rule of one rule E (the operand symbol at which its pairs are formed); a line has a rank in each
 * block that names it: its index there, later lines bind tighter.
 */
internal class PreferenceAnalysis(val runtimeRuleSet: RuntimeRuleSet) {

    /** a line of some block: a rule, with an option or [RulePosition.OPTION_NONE] for all its options, and its operators */
    class PrefLine(val id: Int, val rule: RuntimeRule, val option: OptionNum, val operators: Set<RuntimeRule>) {
        fun names(option: OptionNum) = this.option == RulePosition.OPTION_NONE || this.option == option
        override fun toString(): String = "${rule.tag}${if (option == RulePosition.OPTION_NONE) "" else ".$option"}${if (operators.isEmpty()) "" else operators.joinToString(prefix = " on ") { it.tag }}"
    }

    /** a line as it stands in one block: its rank (index), associativity and the parent of a two-element spine (null: no spine) */
    class BlockLine(val line: PrefLine, val rank: Int, val assoc: Assoc, val spineParent: RuntimeRule?) {
        override fun toString(): String = "$rank:${spineParent?.let { "${it.tag} <- " } ?: ""}$line $assoc"
    }

    class Block(val context: RuntimeRule, val lines: List<BlockLine>) {
        private val byLine: Map<Int, BlockLine> = lines.associateBy { it.line.id }

        /** the line of this block that ranks a node that read the lines [lineIds]: the lowest of this block's lines among them (Def prefrule, C1) */
        fun lineFor(lineIds: Set<Int>): BlockLine? {
            var best: BlockLine? = null
            for (id in lineIds) {
                val bl = byLine[id] ?: continue
                if (null == best || bl.rank < best.rank) best = bl
            }
            return best
        }

        fun lineOf(id: Int): BlockLine? = byLine[id]
    }

    private val prefRules: List<RuntimePreferenceRule> = runtimeRuleSet.precedenceRules.filterIsInstance<RuntimePreferenceRule>()

    /** true when the rule set has a preference rule with at least one line */
    val active: Boolean = prefRules.any { it.options.isNotEmpty() }

    val lines: List<PrefLine>
    val blocks: Map<RuntimeRule, Block>

    /** every block, in the order of the preference rules of the rule set (also a second block for the same rule) */
    private val allBlocks: List<Block>
    private val linesByRule: Map<RuntimeRule, List<PrefLine>>

    /** every terminal named after 'on' in some line: the only terminals that a mark records as read */
    val operatorTerminals: Set<RuntimeRule>

    init {
        val ls = ArrayList<PrefLine>()
        val byKey = HashMap<Triple<RuntimeRule, OptionNum, Set<RuntimeRule>>, PrefLine>()
        val bs = HashMap<RuntimeRule, Block>()
        val all = ArrayList<Block>()
        for (pr in prefRules) {
            val bls = pr.options.map { po ->
                val rule = po.spine.last() as RuntimeRule
                @Suppress("UNCHECKED_CAST")
                val ops = po.operators as Set<RuntimeRule>
                val key = Triple(rule, po.option, ops)
                val line = byKey.getOrPut(key) { PrefLine(ls.size, rule, po.option, ops).also { ls.add(it) } }
                val parent = if (po.spine.size >= 2) po.spine[po.spine.size - 2] as RuntimeRule else null
                BlockLine(line, po.precedence, po.associativity, parent)
            }
            val block = Block(pr.contextRule, bls)
            all.add(block)
            // a second block for the same rule is a grammar error (GRM-034); the first one is used
            if (bs.containsKey(pr.contextRule).not()) bs[pr.contextRule] = block
        }
        lines = ls
        blocks = bs
        allBlocks = all
        linesByRule = ls.groupBy { it.rule }
        operatorTerminals = ls.flatMap { it.operators }.toSet()
    }

    /** the lines that name the rule [rule] with option [option] (lines for all its options included) */
    fun linesOf(rule: RuntimeRule, option: OptionNum): List<PrefLine> = linesByRule[rule]?.filter { it.names(option) } ?: emptyList()

    /** some line names [rule] (any option): the drops (N1)-(N3) never target such a rule */
    fun isNamed(rule: RuntimeRule): Boolean = linesByRule.containsKey(rule)

    fun blockOf(rule: RuntimeRule): Block? = blocks[rule]

    // ---------------- a list directly in the same list (formal definition Prop early (d); second parser review C2-12 (b)) ----------------

    private val _directNestList = HashMap<RuntimeRule, Boolean>()

    /** [list] is a list rule without a maximum that is named in exactly one line, and that line has no spine (Prop early (d)) */
    fun isDirectNestList(list: RuntimeRule): Boolean = _directNestList.getOrPut(list) {
        val rhs = list.rhs as? RuntimeRuleRhsList
        when {
            null == rhs || RuntimeRuleRhsList.MULTIPLICITY_N != rhs.max -> false
            1 != linesByRule[list]?.size -> false
            else -> allBlocks.all { b -> b.lines.none { it.line.rule == list && null != it.spineParent } }
        }
    }

    private val _onlyDirectNest = HashMap<RuntimeRule, Boolean>()

    /**
     * Prop early (d)(ii): every option that can have a node of [list] (or a node above it on its path, through nodes with one non-empty
     * child) as its first non-empty child is a unit option (its other symbols derive only the empty text; that they can be empty is not
     * enough) or an option of [list] itself, and none is an option of an ambiguous choice. Then a new node of [list] started at an item of
     * [list] can only end as a self-nested item.
     */
    fun onlyDirectNest(list: RuntimeRule): Boolean = _onlyDirectNest.getOrPut(list) {
        val reached = LinkedHashSet<RuntimeRule>()
        val todo = ArrayDeque(listOf(list))
        var ok = true
        while (ok && todo.isNotEmpty()) {
            val y = todo.removeFirst()
            if (reached.add(y).not()) continue
            for (x in allRules) {
                if (x.hasRhs.not() || x.isEmbedded) continue
                val bodies: List<List<RuntimeRule>> = when (val rhs = x.rhs) {
                    is RuntimeRuleRhsConcatenation -> listOf(rhs.concatItems)
                    is RuntimeRuleRhsChoice -> rhs.options.map { o -> o.rhsItems[0].map { it as RuntimeRule } }
                    is RuntimeRuleRhsOptional -> listOf(listOf(rhs.optionalItem))
                    is RuntimeRuleRhsListSimple -> listOf(listOf(rhs.repeatedRhsItem))
                    is RuntimeRuleRhsListSeparated -> listOf(listOf(rhs.repeatedRhsItem), listOf(rhs.separatorRhsItem))
                    else -> emptyList() // the goal: a chain stops there
                }
                for (b in bodies) {
                    val k = b.indices.firstOrNull { i -> b[i] == y && (0 until i).all { nullable.contains(b[it]) } } ?: continue
                    val unit = b.indices.all { j -> j == k || canBeNonEmpty.contains(b[j]).not() }
                    val ambiguous = (x.rhs as? RuntimeRuleRhsChoice)?.choiceKind == RuntimeRuleChoiceKind.AMBIGUOUS
                    when {
                        x == list -> Unit
                        ambiguous || unit.not() || x.rhs is RuntimeRuleRhsList || x.rhs is RuntimeRuleRhsOptional -> ok = false
                        else -> todo.add(x)
                    }
                }
            }
        }
        ok
    }

    // ---------------- reduced marks (Def marks, (R1)-(R3), second parser review C2-6) ----------------

    /** the blocks that rank nodes, in a fixed order */
    val blockList: List<Block> by lazy { blocks.values.toList() }

    private val _blockHasSpine = HashMap<Block, Boolean>()

    /** some line of [block] has a two-element spine: the key of (R2) then holds the parent rule of an element */
    fun blockHasSpine(block: Block): Boolean = _blockHasSpine.getOrPut(block) { block.lines.any { null != it.spineParent } }

    private val _reducedLines = HashMap<Set<Int>, Set<Int>>()

    /** (R1): of the lines [lineIds] read by a node, for each block only the lowest of that block's lines (its rank there) */
    fun reducedLines(lineIds: Set<Int>): Set<Int> = if (lineIds.size <= 1) lineIds else _reducedLines.getOrPut(lineIds) {
        blockList.mapNotNullTo(HashSet()) { it.lineFor(lineIds)?.line?.id }
    }

    private val _reducedRead = HashMap<Triple<RuntimeRule, Set<OptionNum>, Set<Int>>, Set<Int>>()

    /**
     * (R1) for an incomplete node of [rule] whose state holds the options [options]: of the lines [lineIds] of the rule whose operators it read
     * so far, for each of those options and each block only the lowest line that names the option (the node's rank when it completes with
     * that option is the lowest of those)
     */
    fun reducedRead(rule: RuntimeRule, options: Set<OptionNum>, lineIds: Set<Int>): Set<Int> = if (lineIds.size <= 1) lineIds else _reducedRead.getOrPut(Triple(rule, options, lineIds)) {
        val res = HashSet<Int>()
        for (o in options) {
            val ids = linesOf(rule, o).mapNotNullTo(HashSet()) { l -> if (lineIds.contains(l.id)) l.id else null }
            for (b in blockList) b.lineFor(ids)?.let { res.add(it.line.id) }
        }
        res
    }

    /** the lines of [rule] (any option) that a node which read the operators [ops] has read */
    fun linesReadByOperators(rule: RuntimeRule, ops: Set<RuntimeRule>): Set<Int> =
        if (ops.isEmpty()) emptySet() else (linesByRule[rule] ?: emptyList()).filter { l -> l.operators.any { ops.contains(it) } }.mapTo(HashSet()) { it.id }

    private val _sharedBeginningL = HashMap<Pair<RuntimeRule, OptionNum>, Boolean>()

    /** (R3): a node of [rule] with [option] can be the L of a shared-beginning pair: its body is a proper prefix of the body of a named rule */
    fun canBeSharedBeginningL(rule: RuntimeRule, option: OptionNum): Boolean = _sharedBeginningL.getOrPut(Pair(rule, option)) {
        val lb = body(rule, option)
        null != lb && lines.any { h -> bodiesOf(h).any { hb -> lb.size < hb.size && lb == hb.subList(0, lb.size) } }
    }

    // ---------------- the grammar ----------------

    /** every rule reached from the rules of the set */
    private val allRules: Set<RuntimeRule> by lazy {
        val res = LinkedHashSet<RuntimeRule>()
        val todo = ArrayDeque<RuntimeRule>(runtimeRuleSet.runtimeRules)
        while (todo.isNotEmpty()) {
            val r = todo.removeFirst()
            if (res.add(r).not() || r.hasRhs.not()) continue
            itemsOfRule(r).forEach { todo.add(it) }
        }
        res
    }

    /** all item symbols of [r], of every option */
    private fun itemsOfRule(r: RuntimeRule): List<RuntimeRule> = when (val rhs = r.rhs) {
        is RuntimeRuleRhsTerminal, is RuntimeRuleRhsEmbedded -> emptyList()
        is RuntimeRuleRhsGoal -> listOf(rhs.userGoalRuleItem)
        is RuntimeRuleRhsConcatenation -> rhs.concatItems
        is RuntimeRuleRhsChoice -> rhs.options.flatMap { o -> o.rhsItems[0].map { it as RuntimeRule } }
        is RuntimeRuleRhsOptional -> listOf(rhs.optionalItem)
        is RuntimeRuleRhsListSimple -> listOf(rhs.repeatedRhsItem)
        is RuntimeRuleRhsListSeparated -> listOf(rhs.repeatedRhsItem, rhs.separatorRhsItem)
    }

    /** the body of a rule that is not a list (concatenation, option of a choice, optional, goal), null for a list or terminal */
    fun body(rule: RuntimeRule, option: OptionNum): List<RuntimeRule>? = when (val rhs = rule.rhs) {
        is RuntimeRuleRhsConcatenation -> rhs.concatItems
        is RuntimeRuleRhsChoice -> if (option.isChoiceOption && option.value < rhs.options.size) rhs.options[option.value].rhsItems[0].map { it as RuntimeRule } else null
        is RuntimeRuleRhsOptional -> if (option == RulePosition.OPTION_OPTIONAL_EMPTY) listOf(RuntimeRuleSet.EMPTY) else listOf(rhs.optionalItem)
        is RuntimeRuleRhsGoal -> listOf(rhs.userGoalRuleItem)
        else -> null
    }

    /** the item symbol of a list node at an item (false) or separator (true) */
    fun listItem(rule: RuntimeRule, separator: Boolean): RuntimeRule? = when (val rhs = rule.rhs) {
        is RuntimeRuleRhsListSimple -> rhs.repeatedRhsItem
        is RuntimeRuleRhsListSeparated -> if (separator) rhs.separatorRhsItem else rhs.repeatedRhsItem
        else -> null
    }

    /** the open item of an element (Def marks): index into the body, or for a list 0 = item, 1 = separator */
    fun openItem(rule: RuntimeRule, option: OptionNum, open: Int): RuntimeRule? = when (rule.rhs) {
        is RuntimeRuleRhsList -> listItem(rule, 1 == open)
        else -> body(rule, option)?.getOrNull(open)
    }

    fun listMin(rule: RuntimeRule): Int = (rule.rhs as? RuntimeRuleRhsList)?.min ?: 0

    /** lists and optionals: the chain of a child always stops at such a parent (Def spine) */
    fun stopsChain(rule: RuntimeRule): Boolean = rule.rhs is RuntimeRuleRhsList || rule.rhs is RuntimeRuleRhsOptional

    val nullable: Set<RuntimeRule> by lazy { RuntimeRuleSet.SameSpanCycles.nullableRulesOf(allRules) }

    /** [r] derives some non-empty text */
    private val canBeNonEmpty: Set<RuntimeRule> by lazy {
        val p = HashSet<RuntimeRule>()
        fun step(r: RuntimeRule): Boolean = when (val rhs = r.rhs) {
            is RuntimeRuleRhsEmpty, is RuntimeRuleRhsEmptyList -> false
            is RuntimeRuleRhsTerminal, is RuntimeRuleRhsEmbedded -> true
            else -> itemsOfRule(r).any { p.contains(it) }
        }
        var changed = true
        while (changed) {
            changed = false
            for (r in allRules) if (r.hasRhs && p.contains(r).not() && step(r)) {
                p.add(r); changed = true
            }
        }
        p
    }

    /**
     * Steps through empty siblings (Def spine): X -> Y if an option of a choice or concatenation X has the body α Y β with α and β
     * nullable. Options of lists and optionals are never such steps.
     */
    private val epsSteps: Map<RuntimeRule, Set<RuntimeRule>> by lazy {
        val m = HashMap<RuntimeRule, MutableSet<RuntimeRule>>()
        val n = nullable
        for (r in allRules) {
            if (r.hasRhs.not()) continue
            val bodies: List<List<RuntimeRule>> = when (val rhs = r.rhs) {
                is RuntimeRuleRhsConcatenation -> listOf(rhs.concatItems)
                is RuntimeRuleRhsChoice -> rhs.options.map { o -> o.rhsItems[0].map { it as RuntimeRule } }
                else -> emptyList()
            }
            for (b in bodies) {
                for (i in b.indices) {
                    val others = b.filterIndexed { j, _ -> j != i }
                    if (others.all { n.contains(it) }) m.getOrPut(r) { HashSet() }.add(b[i])
                }
            }
        }
        m
    }

    private val epsReach: Map<RuntimeRule, Set<RuntimeRule>> by lazy {
        val res = HashMap<RuntimeRule, Set<RuntimeRule>>()
        val steps = epsSteps
        for (r in allRules) {
            val seen = HashSet<RuntimeRule>()
            val todo = ArrayDeque(listOf(r))
            while (todo.isNotEmpty()) {
                val x = todo.removeFirst()
                if (seen.add(x)) steps[x]?.forEach { todo.add(it) }
            }
            res[r] = seen
        }
        res
    }

    /** X ⇒ε* Y (Def spine) */
    fun epsDerives(x: RuntimeRule, y: RuntimeRule): Boolean = x == y || epsReach[x]?.contains(y) == true

    /** the non-terminals that derive infinitely many texts (a terminal is one symbol, so it derives one text) */
    private val infinite: Set<RuntimeRule> by lazy {
        val nonTerms = allRules.filter { it.hasRhs && it.isNonTerminal && it.isEmbedded.not() && it.isGoal.not() }
        val reach = HashMap<RuntimeRule, Set<RuntimeRule>>()
        fun reachOf(r: RuntimeRule): Set<RuntimeRule> = reach.getOrPut(r) {
            val seen = HashSet<RuntimeRule>()
            val todo = ArrayDeque(listOf(r))
            while (todo.isNotEmpty()) {
                val x = todo.removeFirst()
                if (seen.add(x) && x.hasRhs) itemsOfRule(x).forEach { todo.add(it) }
            }
            seen
        }
        val cne = canBeNonEmpty
        // a rule that by itself gives infinitely many texts from one of its children: an unbounded list whose item or separator can be non-empty
        val sources = HashSet<RuntimeRule>()
        for (r in nonTerms) {
            when (val rhs = r.rhs) {
                is RuntimeRuleRhsListSimple -> if (-1 == rhs.max && cne.contains(rhs.repeatedRhsItem)) sources.add(r)
                is RuntimeRuleRhsListSeparated -> if (-1 == rhs.max && (cne.contains(rhs.repeatedRhsItem) || cne.contains(rhs.separatorRhsItem))) sources.add(r)
                else -> Unit
            }
        }
        // pumping edges u -> v: v has a sibling in the body of u that can be non-empty (or u repeats v); on a cycle (v reaches u) they pump
        for (u in nonTerms) {
            val bodies: List<List<RuntimeRule>> = when (val rhs = u.rhs) {
                is RuntimeRuleRhsConcatenation -> listOf(rhs.concatItems)
                is RuntimeRuleRhsChoice -> rhs.options.map { o -> o.rhsItems[0].map { it as RuntimeRule } }
                is RuntimeRuleRhsOptional -> listOf(listOf(rhs.optionalItem))
                is RuntimeRuleRhsListSimple -> if (rhs.max != 1) listOf(listOf(rhs.repeatedRhsItem, rhs.repeatedRhsItem)) else listOf(listOf(rhs.repeatedRhsItem))
                is RuntimeRuleRhsListSeparated -> if (rhs.max != 1) listOf(listOf(rhs.repeatedRhsItem, rhs.separatorRhsItem, rhs.repeatedRhsItem)) else listOf(listOf(rhs.repeatedRhsItem))
                else -> emptyList()
            }
            for (b in bodies) {
                for (i in b.indices) {
                    val v = b[i]
                    if (v.hasRhs.not() || v.isNonTerminal.not() || v.isEmbedded) continue // a rule with no body yet is never reached by a parse
                    val pumps = b.indices.any { j -> j != i && cne.contains(b[j]) }
                    if (pumps && reachOf(v).contains(u)) sources.add(u)
                }
            }
        }
        nonTerms.filter { r -> reachOf(r).any { sources.contains(it) } }.toSet()
    }

    /**
     * a child with item symbol [item] is an operand: a non-terminal that is not embedded (Def spine; repaired 01/01/2027, C2-3 of the
     * second parser review; earlier: one that derives infinitely many texts). The fit conditions of a pair do the rest.
     */
    fun isOperand(item: RuntimeRule): Boolean = item.isNonTerminal && item.isEmbedded.not() && item.isGoal.not()

    /** the symbols that can reach a rule named in a line ([symbol] ⇒* α B β for a named B), the named rules included */
    private val reachesNamed: Set<RuntimeRule> by lazy {
        val named = linesByRule.keys
        val res = HashSet<RuntimeRule>(named)
        var changed = true
        val nonTerms = allRules.filter { it.hasRhs && it.isNonTerminal && it.isEmbedded.not() }
        while (changed) {
            changed = false
            for (r in nonTerms) if (res.contains(r).not() && itemsOfRule(r).any { res.contains(it) }) { res.add(r); changed = true }
        }
        res
    }

    /** true if a line of a block names [symbol] or a rule that [symbol] can reach ([symbol] ⇒* α B β for a named B) */
    fun reachesNamedRule(symbol: RuntimeRule): Boolean = reachesNamed.contains(symbol)

    /**
     * a child with item symbol [symbol] can contribute the terminals read in its subtree to the operators read by its parent:
     * [symbol] cannot reach a rule named in a block (Def prefrule, condition (i)); condition (ii) is checked at the parent ([contributes])
     */
    fun passesOperators(symbol: RuntimeRule): Boolean = symbol.isNonTerminal && symbol.isEmbedded.not() && reachesNamed.contains(symbol).not()

    private val _isLiteral = HashMap<RuntimeRule, Boolean>()

    /** [terminal] is a literal: it matches only finitely many strings (Def kwkey) */
    fun isLiteral(terminal: RuntimeRule): Boolean = _isLiteral.getOrPut(terminal) {
        when (val rhs = terminal.rhs) {
            is RuntimeRuleRhsLiteral -> true
            is RuntimeRuleRhsPattern -> try { net.akehurst.language.regex.agl.regexMatcher(rhs.matchable.expression.escapedForRegex).maxLength >= 0 } catch (e: Throwable) { false }
            else -> false
        }
    }

    private val lineOperatorsOf = HashMap<RuntimeRule, Set<RuntimeRule>>()

    /**
     * the operators that a child contributes to a node of [parent], when the child read [ops] (the operators of lines it read, a
     * child that [passesOperators]) and [foreign] (it also read a terminal that is neither a literal nor an operator of any line):
     * all of [ops] if every terminal it read is a literal or an operator of a line of [parent] (Def prefrule, condition (ii)), else none
     */
    fun contributes(parent: RuntimeRule, ops: Set<RuntimeRule>, foreign: Boolean): Set<RuntimeRule> {
        if (foreign) return emptySet()
        if (ops.isEmpty()) return ops
        val own = lineOperatorsOf.getOrPut(parent) { linesByRule[parent]?.flatMap { it.operators }?.toSet() ?: emptySet() }
        return if (ops.all { isLiteral(it) || own.contains(it) }) ops else emptySet()
    }

    /**
     * Later line wins (PF4, Def refused): the rank of the alternative [option] of a choice node of [choice] in the block of [choice],
     * the latest line that names the option's rule (an option of exactly one item) or the option itself; null: no line.
     */
    fun choiceOptionRank(choice: RuntimeRule, option: OptionNum): Int? {
        if (option.isChoiceOption.not()) return null
        val block = blocks[choice] ?: return null
        return choiceOptionLine(block, choice, option)?.rank
    }

    /** the line of [block] that gives the option [option] of [choice] its rank for "later line wins" (see [choiceOptionRank]) */
    private fun choiceOptionLine(block: Block, choice: RuntimeRule, option: OptionNum): BlockLine? {
        val item = body(choice, option)?.singleOrNull()
        var best: BlockLine? = null
        for (bl in block.lines) {
            val l = bl.line
            val hit = (l.rule == choice && l.names(option)) || (null != item && l.rule == item)
            if (hit && (null == best || bl.rank > best.rank)) best = bl
        }
        return best
    }

    /**
     * A static over-approximation of "the bodies [b1] and [b2] can read the same text": both can be empty, or their non-empty texts can
     * begin with the same character (a literal begins with its first character, a pattern with any character it can begin a match with;
     * two patterns, a pattern that matches the empty text, or an embedded grammar can begin with any).
     */
    private fun maySameText(b1: List<RuntimeRule>, b2: List<RuntimeRule>): Boolean {
        if (b1.all { nullable.contains(it) || it.isEmptyTerminal } && b2.all { nullable.contains(it) || it.isEmptyTerminal }) return true
        val f1 = firstOf(b1) ?: return true
        val f2 = firstOf(b2) ?: return true
        return when {
            f1.chars.any { f2.chars.contains(it) } -> true
            f1.patterns.isNotEmpty() && f2.patterns.isNotEmpty() -> true
            else -> f1.patterns.any { p -> f2.chars.any { p.isPrefixOfMatch(it.toString()) } } ||
                    f2.patterns.any { p -> f1.chars.any { p.isPrefixOfMatch(it.toString()) } }
        }
    }

    /** the first characters (literals) and first patterns of the non-empty texts of a symbol or body */
    private class FirstText(val chars: MutableSet<Char> = HashSet(), val patterns: MutableSet<RegexMatcher> = HashSet())

    /** the first texts of the non-empty texts of [body]; null: any character can be first */
    private fun firstOf(body: List<RuntimeRule>): FirstText? {
        val res = FirstText()
        for (x in body) {
            val f = firstText[x] ?: return null
            res.chars.addAll(f.chars)
            res.patterns.addAll(f.patterns)
            if (nullable.contains(x).not() && x.isEmptyTerminal.not()) break
        }
        return res
    }

    /** per symbol, the first texts of its non-empty texts; no entry: any character can be first */
    private val firstText: Map<RuntimeRule, FirstText> by lazy {
        val any = HashSet<RuntimeRule>()
        val res = HashMap<RuntimeRule, FirstText>()
        for (r in allRules) {
            if (r.hasRhs.not()) {
                any.add(r); continue
            }
            when (val rhs = r.rhs) {
                is RuntimeRuleRhsLiteral -> rhs.literalUnescaped.value.firstOrNull()?.let { res[r] = FirstText(mutableSetOf(it)) } ?: any.add(r)
                is RuntimeRuleRhsEmpty, is RuntimeRuleRhsEmptyList -> res[r] = FirstText()
                is RuntimeRuleRhsPattern -> {
                    val m = rhs.matchable.aglMatcher
                    if (null == m || null != m.matchAt("", 0)) any.add(r) else res[r] = FirstText(patterns = mutableSetOf(m))
                }

                else -> if (r.isNonTerminal && r.isEmbedded.not()) res[r] = FirstText() else any.add(r)
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for (r in allRules) {
                if (any.contains(r) || r.hasRhs.not() || r.isTerminal) continue
                val bodies: List<List<RuntimeRule>> = when (val rhs = r.rhs) {
                    is RuntimeRuleRhsGoal -> listOf(listOf(rhs.userGoalRuleItem))
                    is RuntimeRuleRhsConcatenation -> listOf(rhs.concatItems)
                    is RuntimeRuleRhsChoice -> rhs.options.map { o -> o.rhsItems[0].map { it as RuntimeRule } }
                    is RuntimeRuleRhsOptional -> listOf(listOf(rhs.optionalItem))
                    is RuntimeRuleRhsListSimple -> listOf(listOf(rhs.repeatedRhsItem))
                    is RuntimeRuleRhsListSeparated -> listOf(listOf(rhs.repeatedRhsItem, rhs.separatorRhsItem))
                    else -> emptyList()
                }
                val cur = res.getOrPut(r) { FirstText() }
                loop@ for (b in bodies) {
                    for (x in b) {
                        if (any.contains(x) || res.containsKey(x).not()) {
                            any.add(r); changed = true; break@loop
                        }
                        res[x]?.let {
                            if (cur.chars.addAll(it.chars)) changed = true
                            if (cur.patterns.addAll(it.patterns)) changed = true
                        }
                        if (nullable.contains(x).not() && x.isEmptyTerminal.not()) break
                    }
                }
            }
        }
        for (r in any) res.remove(r)
        res
    }

    // ---------------- build-time checks (Def prefrule, Def prefblocks) ----------------

    /** the options of [rule] that a line with [option] names: every option of a choice for [RulePosition.OPTION_NONE], else the option */
    private fun namedOptions(rule: RuntimeRule, option: OptionNum): List<OptionNum> = when (val rhs = rule.rhs) {
        is RuntimeRuleRhsChoice -> if (option == RulePosition.OPTION_NONE) rhs.options.indices.map { OptionNum(it) } else listOf(option)
        else -> listOf(option)
    }

    /** the bodies of the nodes that [line] ranks and that are not lists */
    private fun bodiesOf(line: PrefLine): List<List<RuntimeRule>> = when (line.rule.rhs) {
        is RuntimeRuleRhsChoice -> namedOptions(line.rule, line.option).mapNotNull { body(line.rule, it) }
        is RuntimeRuleRhsConcatenation -> listOfNotNull(body(line.rule, line.option))
        else -> emptyList()
    }

    /** a node of the list rule [rule] can have two non-empty children */
    private fun listTwoNonEmpty(rule: RuntimeRule): Boolean = when (val rhs = rule.rhs) {
        is RuntimeRuleRhsListSimple -> rhs.max != 0 && rhs.max != 1 && canBeNonEmpty.contains(rhs.repeatedRhsItem)
        is RuntimeRuleRhsListSeparated -> rhs.max != 0 && (
                (rhs.max != 1 && canBeNonEmpty.contains(rhs.repeatedRhsItem)) ||
                        (canBeNonEmpty.contains(rhs.repeatedRhsItem) && canBeNonEmpty.contains(rhs.separatorRhsItem))
                )

        else -> false
    }

    /** the item symbols of a list rule, item and separator */
    private fun listItems(rule: RuntimeRule): List<RuntimeRule> = when (val rhs = rule.rhs) {
        is RuntimeRuleRhsListSimple -> listOf(rhs.repeatedRhsItem)
        is RuntimeRuleRhsListSeparated -> listOf(rhs.repeatedRhsItem, rhs.separatorRhsItem)
        else -> emptyList()
    }

    /**
     * The open items of a node that [line] ranks, open on the left ([left]) or on the right: the item symbol of its first (last) non-empty
     * child, an operand, where another child can be non-empty (Def spine).
     */
    private fun openItems(line: PrefLine, left: Boolean): Set<RuntimeRule> {
        val res = HashSet<RuntimeRule>()
        if (line.rule.rhs is RuntimeRuleRhsList) {
            if (listTwoNonEmpty(line.rule)) listItems(line.rule).filter { isOperand(it) }.forEach { res.add(it) }
        } else {
            for (b in bodiesOf(line)) {
                for (j in b.indices) {
                    if (isOperand(b[j]).not()) continue
                    val outside = if (left) b.subList(0, j) else b.subList(j + 1, b.size)
                    val inside = if (left) b.subList(j + 1, b.size) else b.subList(0, j)
                    if (outside.all { nullable.contains(it) } && inside.any { canBeNonEmpty.contains(it) }) res.add(b[j])
                }
            }
        }
        return res
    }

    /**
     * A node that [line] ranks can have [e] as the item symbol of its first ([first]) or last non-empty child, an operand, with another
     * non-empty child: the pairs at that child are ranked by the block of [e] (Def refused).
     */
    private fun hasOperandAt(line: PrefLine, e: RuntimeRule, first: Boolean): Boolean {
        if (isOperand(e).not()) return false
        if (line.rule.rhs is RuntimeRuleRhsList) return listTwoNonEmpty(line.rule) && listItems(line.rule).contains(e)
        return bodiesOf(line).any { b ->
            b.indices.any { i ->
                val outside = if (first) b.subList(0, i) else b.subList(i + 1, b.size)
                val inside = if (first) b.subList(i + 1, b.size) else b.subList(0, i)
                b[i] == e && outside.all { nullable.contains(it) } && inside.any { canBeNonEmpty.contains(it) }
            }
        }
    }

    /** a node of line [l] fits under a node of line [h] at h's first ([first]) or last operand, in the block of [e]: condition (2) of Def refused */
    private fun fitsStatic(l: PrefLine, h: PrefLine, e: RuntimeRule, first: Boolean): Boolean =
        hasOperandAt(h, e, first) && openItems(l, first.not()).any { x -> epsDerives(x, h.rule) && epsDerives(e, x) }

    /** a shared-beginning pair (dangling else) of [l] below [h] can be formed in the block of [e] (Def refused, 3) */
    private fun sharedBeginning(l: PrefLine, h: PrefLine, e: RuntimeRule): Boolean = bodiesOf(l).any { lb ->
        bodiesOf(h).any { hb ->
            lb.size < hb.size && lb == hb.subList(0, lb.size) && lb.indices.any { q ->
                lb[q] == e && isOperand(e) &&
                        lb.subList(q + 1, lb.size).all { nullable.contains(it) } && lb.subList(0, q).any { canBeNonEmpty.contains(it) }
            }
        }
    }

    /** the build-time checks of the preference rules: P1, the spine limit (PF5), associativity, cycles (Def prefblocks) and lines with no effect */
    fun staticIssues(): List<PreferenceRuleIssue> {
        val res = ArrayList<PreferenceRuleIssue>()
        class Occ(val ref: PreferenceLineRef, val block: Block, val bl: BlockLine)

        val occs = allBlocks.flatMapIndexed { bi, b -> b.lines.mapIndexed { li, bl -> Occ(PreferenceLineRef(bi, li), b, bl) } }

        // P1: a rule (with option) has the same lines in every block that names it
        val namedIn = LinkedHashMap<Pair<RuntimeRule, OptionNum>, LinkedHashMap<Int, MutableList<Occ>>>()
        for (o in occs) {
            for (opt in namedOptions(o.bl.line.rule, o.bl.line.option)) {
                namedIn.getOrPut(Pair(o.bl.line.rule, opt)) { LinkedHashMap() }.getOrPut(o.ref.block) { ArrayList() }.add(o)
            }
        }
        val reportedP1 = HashSet<PreferenceLineRef>()
        for ((_, perBlock) in namedIn) {
            val blocks = perBlock.entries.toList()
            val first = blocks.first()
            val firstLines = first.value.map { it.bl.line.id }.toSet()
            for (other in blocks.drop(1)) {
                if (other.value.map { it.bl.line.id }.toSet() != firstLines) {
                    val at = other.value.first().ref
                    if (reportedP1.add(at)) res.add(PreferenceRuleIssue(PreferenceRuleIssue.Kind.INCONSISTENT_LINES, at, first.value.map { it.ref }))
                }
            }
        }

        // PF5: a rule that has a spine line has no other line, and one spine parent
        for ((_, os) in occs.groupBy { it.bl.line.rule }) {
            if (os.none { null != it.bl.spineParent }) continue
            val lineIds = os.map { it.bl.line.id }.toSet()
            // the same line without its spine is allowed in another block, not in a block that has the spine line (Def prefrule)
            val parents = os.mapNotNull { it.bl.spineParent }.toSet()
            val plainBesideSpine = os.any { o -> null == o.bl.spineParent && os.any { it.ref.block == o.ref.block && null != it.bl.spineParent } }
            if (lineIds.size > 1 || parents.size > 1 || plainBesideSpine) {
                val at = os.firstOrNull { o -> o.bl.line.id != os.first().bl.line.id || o.bl.spineParent != os.first().bl.spineParent } ?: os.first()
                res.add(PreferenceRuleIssue(PreferenceRuleIssue.Kind.SPINE_WITH_OTHER_LINE, at.ref, os.filter { it !== at }.map { it.ref }))
            }
        }

        // the same associativity for a line in every block
        for ((_, os) in occs.groupBy { it.bl.line.id }) {
            val a0 = os.first().bl.assoc
            os.filter { it.bl.assoc != a0 }.forEach { o ->
                res.add(PreferenceRuleIssue(PreferenceRuleIssue.Kind.INCONSISTENT_ASSOCIATIVITY, o.ref, listOf(os.first().ref)))
            }
        }

        // pairs that fit: the order of the lines (strictly below), and which lines are part of some pair
        val edges = HashMap<Int, MutableSet<Int>>()
        val edgeOcc = HashMap<Pair<Int, Int>, Pair<Occ, Occ>>()
        val effective = HashSet<Int>()
        for (b in allBlocks.indices) {
            val bos = occs.filter { it.ref.block == b }
            val e = allBlocks[b].context
            for (lo in bos) for (ho in bos) {
                val l = lo.bl
                val h = ho.bl
                when {
                    l.rank < h.rank -> {
                        if (fitsStatic(l.line, h.line, e, true) || fitsStatic(l.line, h.line, e, false)) {
                            effective.add(l.line.id); effective.add(h.line.id)
                            if (edges.getOrPut(l.line.id) { HashSet() }.add(h.line.id)) edgeOcc[Pair(l.line.id, h.line.id)] = Pair(lo, ho)
                        }
                        if (sharedBeginning(l.line, h.line, e)) {
                            effective.add(l.line.id); effective.add(h.line.id)
                        }
                    }

                    lo === ho -> {
                        val selects = (Assoc.RIGHT == h.assoc && fitsStatic(l.line, h.line, e, true)) || (Assoc.LEFT == h.assoc && fitsStatic(l.line, h.line, e, false))
                        if (selects) effective.add(l.line.id)
                    }

                    else -> Unit
                }
            }
        }

        // no cycle in the orders of all blocks taken together (strongly connected components with more than one line, or a line below itself)
        for (scc in stronglyConnected(lines.map { it.id }, edges)) {
            val cyclic = scc.size > 1 || edges[scc.first()]?.contains(scc.first()) == true
            if (cyclic.not()) continue
            val inScc = scc.toSet()
            val involved = edgeOcc.filterKeys { inScc.contains(it.first) && inScc.contains(it.second) }.values.flatMap { listOf(it.first, it.second) }
            val refs = involved.map { it.ref }.distinct().sortedWith(compareBy({ it.block }, { it.line }))
            res.add(PreferenceRuleIssue(PreferenceRuleIssue.Kind.ORDER_CYCLE, refs.first(), refs.drop(1)))
        }

        // later line wins (PF4, repaired with C2-4/C2-7): a line that can rank the node of an option o of the block's choice (it names the
        // choice with o, or the rule of o's single item) has an effect if another option may read the same text as o (Def prefblocks)
        for ((choice, block) in blocks) {
            val rhs = choice.rhs as? RuntimeRuleRhsChoice ?: continue
            val opts = rhs.options.indices.map { OptionNum(it) }
            for (o in opts) {
                val item = body(choice, o)?.singleOrNull()
                val ranking = block.lines.filter { bl -> (bl.line.rule == choice && bl.line.names(o)) || (null != item && bl.line.rule == item) }
                if (ranking.isEmpty()) continue
                val wins = opts.any { o2 -> o2 != o && maySameText(body(choice, o) ?: emptyList(), body(choice, o2) ?: emptyList()) }
                if (wins) ranking.forEach { effective.add(it.line.id) }
            }
        }

        // a line k of a rule that has another line k', where a node of the rule can read an operator of both: k can lower the rank of
        // such a node without being in a pair itself (C2-7), so it gets no warning (over-approximation)
        for ((_, ls) in lines.groupBy { it.rule }) {
            if (ls.size < 2) continue
            for (k in ls) for (k2 in ls) {
                if (k === k2) continue
                val opts = namedOptions(k.rule, k.option).filter { o -> namedOptions(k2.rule, k2.option).contains(o) }
                val readable = opts.flatMap { readableOperators(k.rule, it) }.toSet()
                if (k.operators.any { readable.contains(it) } && k2.operators.any { readable.contains(it) }) effective.add(k.id)
            }
        }

        // a line whose operators no node of the rule it names can read (Def prefrule, C2-3; over-approximation: condition (ii) is not checked)
        for (o in occs) {
            val line = o.bl.line
            val readable = namedOptions(line.rule, line.option).flatMap { readableOperators(line.rule, it) }.toSet()
            if (line.operators.none { readable.contains(it) }) res.add(PreferenceRuleIssue(PreferenceRuleIssue.Kind.OPERATORS_NOT_READ, o.ref, emptyList()))
        }

        // a line that is never part of a pair, nor decides a choice by "later line wins", has no effect
        for (o in occs) {
            if (effective.contains(o.bl.line.id).not()) res.add(PreferenceRuleIssue(PreferenceRuleIssue.Kind.NO_EFFECT, o.ref, emptyList()))
        }
        return res
    }

    private val _laterTerminals = HashMap<Triple<RuntimeRule, OptionNum, Int>, Set<RuntimeRule>>()

    /**
     * The terminals that the children at the symbols of the body of [rule], [option] from index [from] on can make a node of [rule] read
     * (an over-approximation, Def prefrule): a terminal itself, every terminal below a symbol that passes operators on, nothing from a
     * symbol that can reach a named rule (condition (i)) or from an embedded one.
     */
    fun terminalsReadFrom(rule: RuntimeRule, option: OptionNum, from: Int): Set<RuntimeRule> = _laterTerminals.getOrPut(Triple(rule, option, from)) {
        val b = body(rule, option) ?: return@getOrPut emptySet()
        (from until b.size).flatMapTo(HashSet()) { i ->
            val x = b[i]
            when {
                x.isTerminal -> setOf(x)
                passesOperators(x) -> terminalsBelow(x)
                else -> emptySet()
            }
        }
    }

    /** every terminal below [symbol] (itself if it is a terminal), embedded grammars excluded */
    private fun terminalsBelow(symbol: RuntimeRule): Set<RuntimeRule> {
        val res = HashSet<RuntimeRule>()
        val seen = HashSet<RuntimeRule>()
        val todo = ArrayDeque(listOf(symbol))
        while (todo.isNotEmpty()) {
            val x = todo.removeFirst()
            if (seen.add(x).not()) continue
            if (x.isTerminal) res.add(x) else if (x.isEmbedded.not()) itemsOfRule(x).forEach { todo.add(it) }
        }
        return res
    }

    /**
     * the terminals that a node of [rule] with [option] may read (Def prefrule): its leaf children, and the terminals below a child
     * whose symbol cannot reach a named rule (condition (i)); an over-approximation, since condition (ii) is not checked
     */
    private fun readableOperators(rule: RuntimeRule, option: OptionNum): Set<RuntimeRule> {
        val items = body(rule, option) ?: listItems(rule)
        val res = HashSet<RuntimeRule>()
        for (it in items) {
            when {
                it.isTerminal -> res.add(it)
                passesOperators(it) -> res.addAll(terminalsBelow(it))
                else -> Unit
            }
        }
        return res
    }

    /** Tarjan's strongly connected components of the graph [nodes], [edges] */
    private fun stronglyConnected(nodes: List<Int>, edges: Map<Int, Set<Int>>): List<List<Int>> {
        val index = HashMap<Int, Int>()
        val low = HashMap<Int, Int>()
        val onStack = HashSet<Int>()
        val stack = ArrayList<Int>()
        val res = ArrayList<List<Int>>()
        var next = 0
        fun visit(v: Int) {
            index[v] = next; low[v] = next; next++
            stack.add(v); onStack.add(v)
            for (w in edges[v] ?: emptySet()) {
                if (index.containsKey(w).not()) {
                    visit(w); low[v] = minOf(low[v]!!, low[w]!!)
                } else if (onStack.contains(w)) low[v] = minOf(low[v]!!, index[w]!!)
            }
            if (low[v] == index[v]) {
                val comp = ArrayList<Int>()
                do {
                    val w = stack.removeAt(stack.size - 1)
                    onStack.remove(w); comp.add(w)
                } while (w != v)
                res.add(comp)
            }
        }
        for (v in nodes) if (index.containsKey(v).not()) visit(v)
        return res
    }

    // ---------------- places, per goal ----------------

    /** the places (item symbols at the top of a chain) that nodes can have in a parse for the goal [goalItem]; one per parser (it fills a cache) */
    fun placesFor(goalItem: RuntimeRule): Places = Places(goalItem)

    inner class Places(goalItem: RuntimeRule) {
        /**
         * The possible places (formal definition Prop early; C2-11): the item symbols at which a chain can stop, that is the start symbol,
         * an item of a list or optional body, and an item of a body that has another symbol that can derive a non-empty text. An item that
         * is alone in its body is never a place: the chain of its node always goes on up.
         */
        private val candidates: List<RuntimeRule>

        init {
            val seen = LinkedHashSet<RuntimeRule>()
            val todo = ArrayDeque(listOf(goalItem))
            val items = LinkedHashSet<RuntimeRule>()
            fun place(it: RuntimeRule) {
                if (it.hasRhs && it.isNonTerminal) items.add(it)
            }
            place(goalItem)
            while (todo.isNotEmpty()) {
                val r = todo.removeFirst()
                if (seen.add(r).not() || r.hasRhs.not()) continue
                val its = itemsOfRule(r)
                its.forEach { todo.add(it) }
                when (val rhs = r.rhs) {
                    is RuntimeRuleRhsList, is RuntimeRuleRhsOptional -> its.forEach { place(it) }
                    is RuntimeRuleRhsGoal -> place(rhs.userGoalRuleItem)
                    is RuntimeRuleRhsConcatenation -> placesInBody(rhs.concatItems).forEach { place(it) }
                    is RuntimeRuleRhsChoice -> rhs.options.forEach { o -> placesInBody(o.rhsItems[0].map { it as RuntimeRule }).forEach { place(it) } }
                    else -> Unit
                }
            }
            candidates = items.toList()
        }

        /** the items of [body] that have another symbol in the body that can derive a non-empty text */
        private fun placesInBody(body: List<RuntimeRule>): List<RuntimeRule> =
            body.filterIndexed { i, _ -> body.indices.any { j -> j != i && canBeNonEmpty.contains(body[j]) } }

        private val placesOf = HashMap<RuntimeRule, List<RuntimeRule>>()

        private fun placesOf(a: RuntimeRule): List<RuntimeRule> = placesOf[a] ?: candidates.filter { epsDerives(it, a) }.also { placesOf[a] = it }

        /** every place where a node of [a] can stand derives [y] through steps with empty siblings: condition (3) holds for every place */
        fun alwaysTakes(a: RuntimeRule, y: RuntimeRule): Boolean = placesOf(a).all { epsDerives(it, y) }
    }
}
