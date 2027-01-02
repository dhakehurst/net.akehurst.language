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

import net.akehurst.language.parsermessages.ParserIssues
import net.akehurst.language.agl.runtime.graph.GrowingNodeIndex
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.automaton.leftcorner.LookaheadSet
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.parser.api.ParseOptions
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.parsermessages.IssueMessage
import net.akehurst.language.regex.api.RegexEngine
import net.akehurst.language.scanner.api.Matchable
import net.akehurst.language.scanner.api.ScanOptions
import net.akehurst.language.scanner.api.ScanResult
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.scanner.api.ScannerKind
import net.akehurst.language.scanner.common.ScanResultDefault
import net.akehurst.language.scanner.common.ScannerOnDemand
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sentence.common.SentenceDefault
import net.akehurst.language.sppt.api.LeafData
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.sppt.treedata.CompleteTreeDataNode

/*
 * Parser error recovery, errors only (issue #20 phase 2, decisions RC1-RC5).
 * The formal model is Part III "Error recovery by repairing the input" of the (private) formal proof:
 * Def editscan (the edited scanner), Def relaxed / Lemma viable / Cor failpos (the failure position and the candidates),
 * Def search / Prop searchterm (the repair search).
 * A repair edits the input w into w' and runs the unchanged parser on w'; the edited input is never re-scanned as text:
 * the scanner of w' is an overlay over the scanner of w (ScannerRepair).
 */

/** one part of an edited input w': a span [wStart, wEnd) of the original text, or a placeholder that only [terminal] matches */
internal sealed class RepairSegment {
    abstract val length: Int

    data class Original(val wStart: Int, val wEnd: Int) : RepairSegment() {
        override val length: Int get() = wEnd - wStart
    }

    /** [wPosition]: the position in w that the placeholder maps to (the position map pi of Def editscan) */
    data class Placeholder(val terminal: RuntimeRule, val wPosition: Int) : RepairSegment() {
        override val length: Int get() = 1
    }
}

/**
 * An edited input w' given by its segments (Def editscan). [text] (with a placeholder character for each inserted terminal)
 * is only used for lengths, leaf text and locations, never for matching.
 */
internal class RepairedInput(
    val original: Sentence,
    val segments: List<RepairSegment>
) {
    companion object {
        const val PLACEHOLDER_CHAR = '\uFFFD'
        fun identity(original: Sentence) = RepairedInput(original, listOf(RepairSegment.Original(0, original.text.length)))
    }

    private val starts: IntArray = IntArray(segments.size).also { a ->
        var p = 0
        segments.forEachIndexed { i, s -> a[i] = p; p += s.length }
    }

    val length: Int = segments.sumOf { it.length }

    val text: String by lazy {
        val sb = StringBuilder()
        for (s in segments) when (s) {
            is RepairSegment.Original -> sb.append(original.text, s.wStart, s.wEnd)
            is RepairSegment.Placeholder -> sb.append(PLACEHOLDER_CHAR)
        }
        sb.toString()
    }

    val sentence: Sentence by lazy { SentenceDefault(text, null) }

    /** index of the segment holding position [p] of w' (a position at a boundary belongs to the next segment), -1 at the end */
    fun segmentIndexAt(p: Int): Int {
        if (p >= length) return -1
        var lo = 0
        var hi = segments.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (starts[mid] <= p) lo = mid else hi = mid - 1
        }
        // skip zero length segments
        while (lo < segments.size && 0 == segments[lo].length) lo++
        return lo
    }

    fun startOf(segmentIndex: Int) = starts[segmentIndex]

    fun isPlaceholder(p: Int): Boolean = segmentIndexAt(p).let { it >= 0 && segments[it] is RepairSegment.Placeholder }

    /** the position map pi from w' to w (Def editscan) */
    fun toOriginal(p: Int): Int {
        val i = segmentIndexAt(p)
        if (i < 0) return original.text.length.let { n -> (segments.lastOrNull() as? RepairSegment.Original)?.wEnd ?: n }
        return when (val s = segments[i]) {
            is RepairSegment.Original -> s.wStart + (p - starts[i])
            is RepairSegment.Placeholder -> s.wPosition
        }
    }

    /**
     * pi for an end position: the position in w just after the character of w' before [p] (0 at the start).
     * It differs from [toOriginal] only where text was removed at [p]: then [toOriginalEnd] is before and [toOriginal] after the removed text.
     */
    fun toOriginalEnd(p: Int): Int {
        if (p <= 0) return 0
        val i = segmentIndexAt(p - 1)
        return when (val s = segments[i]) {
            is RepairSegment.Original -> s.wStart + (p - 1 - starts[i]) + 1
            is RepairSegment.Placeholder -> s.wPosition
        }
    }

    /** the removed spans of w, each with the position of w' where it was: (position in w', start in w, end in w), in order */
    val removed: List<Triple<Int, Int, Int>> by lazy {
        val boundaries = (listOf(0, length) + starts.toList()).distinct().sorted()
        boundaries.mapNotNull { s ->
            val from = toOriginalEnd(s)
            val to = toOriginal(s)
            if (from < to) Triple(s, from, to) else null
        }
    }

    /** the first position >= [p] that is not a placeholder (Def search, step 1) */
    fun firstNonPlaceholderAtOrAfter(p: Int): Int {
        var q = p
        while (q < length && isPlaceholder(q)) q++
        return q
    }

    /** insert a placeholder for [terminal] at position [p] of w' */
    fun insert(p: Int, terminal: RuntimeRule): RepairedInput {
        val i = segmentIndexAt(p)
        val wPos = toOriginal(p)
        val ph = RepairSegment.Placeholder(terminal, wPos)
        if (i < 0) return RepairedInput(original, segments + ph)
        val result = segments.subList(0, i).toMutableList()
        when (val s = segments[i]) {
            is RepairSegment.Original -> {
                val split = s.wStart + (p - starts[i])
                result.add(RepairSegment.Original(s.wStart, split))
                result.add(ph)
                result.add(RepairSegment.Original(split, s.wEnd))
            }

            is RepairSegment.Placeholder -> {
                result.add(ph)
                result.add(s)
            }
        }
        result.addAll(segments.subList(i + 1, segments.size))
        return RepairedInput(original, result)
    }

    /** delete [p, k) of w', which must lie inside one original segment */
    fun delete(p: Int, k: Int): RepairedInput {
        val i = segmentIndexAt(p)
        val s = segments[i] as RepairSegment.Original
        val from = s.wStart + (p - starts[i])
        val to = s.wStart + (k - starts[i])
        check(to <= s.wEnd) { "Internal Error: a deleted span must lie inside one original segment" }
        val result = segments.subList(0, i).toMutableList()
        result.add(RepairSegment.Original(s.wStart, from))
        result.add(RepairSegment.Original(to, s.wEnd))
        result.addAll(segments.subList(i + 1, segments.size))
        return RepairedInput(original, result)
    }

    /** the end, in w', of the original segment holding [p] (matches must end at or before it, Def editscan) */
    fun segmentEnd(p: Int): Int {
        val i = segmentIndexAt(p)
        return if (i < 0) length else starts[i] + segments[i].length
    }
}

/**
 * The scanner of an edited input w' (Def editscan): an overlay over [inner], a scanner of the original text w.
 *  - at a placeholder, only its terminal matches (length 1), skip terminals do not;
 *  - elsewhere, a match of w is kept when it lies inside its original segment (a match that crosses an edit is dropped);
 *  - empty terminals match everywhere.
 * Leaves are given positions in w'.
 */
internal class ScannerRepair(
    val inner: Scanner,
    val terminals: List<Rule>,
    val input: RepairedInput
) : Scanner {

    override val kind: ScannerKind get() = inner.kind
    override val regexEngine: RegexEngine get() = inner.regexEngine
    override val matchables: List<Matchable> get() = inner.matchables

    private val _leaves = HashMap<Pair<Rule, Int>, CompleteTreeDataNode?>()

    /** the scanner for the skip parser: same edited input, over a scanner of w for the skip terminals */
    fun forSkip(skipTerminals: List<Rule>): ScannerRepair {
        val innerSkip = when (val i = inner) {
            is ScannerOnDemand -> ScannerOnDemand(i.regexEngine, skipTerminals, i.literalOverLongerPattern)
            else -> i // ScannerClassic is shared with the skip parser
        }
        return ScannerRepair(innerSkip, skipTerminals, input)
    }

    override fun reset() {
        _leaves.clear()
    }

    override fun isEnd(sentence: Sentence, position: Int): Boolean = position >= input.length

    /** length of the match of [terminalRule] at [position] of w', -1 if none */
    fun matchLength(position: Int, terminalRule: Rule): Int {
        if (terminalRule.isEmptyTerminal || terminalRule.isEmptyListTerminal) return 0
        val i = input.segmentIndexAt(position)
        if (i < 0) return -1
        return when (val s = input.segments[i]) {
            is RepairSegment.Placeholder -> if (s.terminal == terminalRule) 1 else -1
            is RepairSegment.Original -> {
                val q = s.wStart + (position - input.startOf(i))
                val leaf = inner.findOrTryCreateLeaf(input.original, q, terminalRule)
                when {
                    null == leaf -> -1
                    leaf.nextInputPosition <= s.wEnd -> leaf.nextInputPosition - q
                    else -> -1 // crosses an edit (Def editscan: matches before f ending after f are dropped)
                }
            }
        }
    }

    override fun isLookingAt(sentence: Sentence, position: Int, terminalRule: Rule): Boolean = matchLength(position, terminalRule) >= 0

    override fun matchedLength(sentence: Sentence, position: Int, terminalRule: Rule): Int = matchLength(position, terminalRule)

    override fun findOrTryCreateLeaf(sentence: Sentence, position: Int, terminalRule: Rule): CompleteTreeDataNode? =
        _leaves.getOrPut(Pair(terminalRule, position)) {
            val len = matchLength(position, terminalRule)
            if (len < 0) null else CompleteTreeDataNode(terminalRule, position, position + len, position + len, RulePosition.OPTION_NONE)
        }

    /** the longest match of any of [terminals] at [position] of w' (0 if none), and whether it is a skip or placeholder match */
    fun longestMatchAt(position: Int): Pair<Int, Boolean> {
        if (input.isPlaceholder(position)) return Pair(1, false)
        var best = 0
        var bestIsSkip = false
        for (t in terminals) {
            val l = matchLength(position, t)
            if (l > best) {
                best = l
                bestIsSkip = t.isSkip
            }
        }
        return Pair(best, bestIsSkip)
    }

    override fun scan(sentence: Sentence, options: ScanOptions?): ScanResult {
        // greedy longest match over the edited input, as ScannerAbstract.scan does over a text
        val tokens = mutableListOf<LeafData>()
        var p = 0
        while (p < input.length) {
            var bestLen = 0
            var bestTag = RuntimeRuleSet.UNDEFINED_RULE.tag
            var bestIsPattern = false
            for (t in terminals) {
                val l = matchLength(p, t)
                if (l > bestLen) {
                    bestLen = l; bestTag = t.tag; bestIsPattern = t.isPattern
                }
            }
            val len = if (bestLen > 0) bestLen else 1
            tokens.add(LeafData(bestTag, bestIsPattern, p, len, emptyList()))
            p += len
        }
        return ScanResultDefault(listOf(tokens), IssueHolder(LanguageProcessorPhase.SCAN))
    }
}

/**
 * The repair search (Def search) for a sentence the parser did not accept.
 * Gives one issue per repair, at the position in the original sentence, with the repair as a hint (RC5);
 * the search stops at the end of the text (RC1, errors only), when the edited sentence is accepted, or after [maxRepairs].
 */
internal class ParseRecovery(
    private val parser: LeftCornerParser,
    private val sentence: Sentence,
    private val goalRuleName: String,
    private val options: ParseOptions,
    private val automatonKind: AutomatonKind,
    private val issues: IssueHolder,
    /** the hint for a leaf refused as glued before a position of the sentence, when a preference rule may be the cause (C2-1) */
    private val glueHintAt: (Int) -> String? = { null }
) {
    private val runtimeRuleSet: RuntimeRuleSet = parser.runtimeRuleSet
    private val maxRepairs = options.errorRecoveryMaxRepairs
    private val numTokens = maxOf(1, options.errorRecoveryTokens) // N >= 1 (Prop searchterm)

    // the scanner of w, shared by every trial (its matches do not change)
    private val inner: Scanner = parser.newScannerInstance()

    private val allTerminals: List<Rule> = runtimeRuleSet.terminals.filterNot { it.isEmptyTerminal || it.isEmptyListTerminal || it.isEndOfText }

    private fun scannerFor(input: RepairedInput) = ScannerRepair(inner, allTerminals, input)

    // a parse over shared (canonical) rules orders by the rule set's own rules, as without sharing
    private fun own(t: RuntimeRule): RuntimeRule = runtimeRuleSet.family?.toOwnOrSelf(t) ?: t
    private val terminalOrder: Comparator<RuntimeRule> = compareBy<RuntimeRule>(
        { if (own(it).ruleSetNumber == runtimeRuleSet.number) 0 else 1 },
        { own(it).number }, // order of first appearance in the converted (flattened) grammar (R5)
        { it.tag }
    )

    private data class Viability(val position: Int, val coreAccepts: Boolean)
    private class Candidates(
        val terminals: List<RuntimeRule>,
        val rules: Set<RuntimeRule>,
        /** the incomplete heads at f of P^f and the previous nodes of the GSS, for the end-of-text completion */
        val heads: Set<GrowingNodeIndex>,
        val previousOf: (GrowingNodeIndex) -> Set<GrowingNodeIndex>
    )
    private data class Trial(val input: RepairedInput, val editEnd: Int, val hint: String, val location: Pair<Int, Int>)

    private val noPreferenceArgs = RuntimeParserAgl.Companion.GrowArgs(true, false, false, false, false, false, false, false, noPreference = true)

    private fun newRuntimeParser(input: RepairedInput): RuntimeParserAgl =
        parser.createRuntimeParserFor(input.sentence, goalRuleName, scannerFor(input), automatonKind, options.cacheSkip, IssueHolder(LanguageProcessorPhase.PARSE), options.interrupt)

    /** the normal parse (with filters) of [input] accepts */
    private fun accepts(input: RepairedInput): Boolean = null != treeOf(input)

    /** the tree of the normal parse (with filters) of [input], in positions of w'; null if it does not accept */
    private fun treeOf(input: RepairedInput): SharedPackedParseTree? = parser.treeFor(input.sentence, newRuntimeParser(input), options)

    /** f(w') = max { j | Viable(j) } (Cor failpos), from the parser without preference filters; null if that parse could not finish */
    private fun failurePosition(input: RepairedInput): Viability? {
        val rp = newRuntimeParser(input)
        rp.trackViability = true
        val eot = setOf(LookaheadSet.EOT)
        return try {
            rp.start(0, eot, noPreferenceArgs)
            while (rp.graph.hasNextHead && (rp.graph.goals.isEmpty() || rp.graph.goalMatchedAll.not())) {
                rp.grow3(eot, noPreferenceArgs)
            }
            val accepted = null != rp.graph.treeData.complete.root
            Viability(if (accepted) input.length else maxOf(0, rp.maxViable), accepted)
        } catch (e: ParserWontStopException) {
            null
        }
    }

    /** C(f) and the rules of the incomplete nodes ending at f, from the relaxed parser P^f (Def relaxed) */
    private fun candidates(input: RepairedInput, f: Int): Candidates? {
        val rp = newRuntimeParser(input)
        rp.viabilityAt = f
        rp.graph.relaxedAt = f
        rp.collectViableHeads = f >= input.length
        val eot = setOf(LookaheadSet.EOT)
        return try {
            rp.start(0, eot, noPreferenceArgs)
            while (rp.graph.hasNextHead && rp.graph.nextHeadNextInputPosition <= f) {
                rp.grow3(eot, noPreferenceArgs)
            }
            if (rp.collectViableHeads) rp.refreshViablePrevious()
            Candidates(rp.viableTerminals.sortedWith(terminalOrder), rp.viableRules, rp.viableHeads.toSet()) { rp.viablePrevious[it] ?: emptySet() }
        } catch (e: ParserWontStopException) {
            null
        }
    }

    /** e_N: the end of the N-th counted token from [e], tokenising greedily (skip and placeholder matches not counted), Def search */
    private fun endOfTokens(input: RepairedInput, e: Int): Int {
        val sc = scannerFor(input)
        var p = e
        var count = 0
        while (count < numTokens && p < input.length) {
            val placeholder = input.isPlaceholder(p)
            val (l, isSkip) = sc.longestMatchAt(p)
            val len = if (l > 0) l else 1 // a character no terminal matches is one token
            if (placeholder.not() && isSkip.not()) count++
            p += len
        }
        return p
    }

    private fun passes(t: Trial): Boolean {
        if (accepts(t.input)) return true
        val v = failurePosition(t.input) ?: return false
        if (v.coreAccepts) return true
        val eN = endOfTokens(t.input, t.editEnd)
        return v.position >= eN && eN > t.editEnd
    }

    private fun quoted(text: String) = "'" + text.replace("\n", "\\n").replace("\t", "\\t").replace("\r", "\\r") + "'"

    private fun report(input: RepairedInput, f: Int, cands: Candidates?, hint: String?, length: Int) {
        val pos = input.toOriginal(f)
        val len = if (pos >= sentence.text.length) 0 else maxOf(1, length)
        val location = sentence.locationFor(pos, len)
        // the goal rule (and an empty set, e.g. at a position reached only by skip after an empty match) is named by the user's goal rule
        val ruleNames = cands?.rules?.map { if (it.isGoal) goalRuleName else it.tag }?.toSet()?.takeIf { it.isNotEmpty() } ?: setOf(goalRuleName)
        val rules = ruleNames.sorted().joinToString(separator = " | ")
        val base = parseFailureMessage(sentence, rules, pos)
        // the repair found is the hint of the issue, not part of its message
        val expected = cands?.terminals?.map { it.tag }?.toSet() ?: emptySet<String>()
        val fix = hint?.let { "Possible fix: $it" }
        val glue = glueHintAt(pos)
        issues.error(location, ParserIssues.PRS_001_PARSE_FAILED.code, base, listOfNotNull(fix, glue).joinToString(". ").ifEmpty { null }, data = expected)
    }

    /**
     * Failure at the end of the text (f = n, formal proof §sec:eotcompl, Lemma eotcompl): insert the shortlex-least completion u*
     * at n, n+1, ... (one issue listing u*). The parser without filters accepts w#; when the normal parse (with preference filters)
     * rejects it, the issue is given without a fix and there is no tree. No later error can exist, so the search ends.
     */
    private fun endOfText(input: RepairedInput, f: Int, cands: Candidates?): Result {
        val u = cands?.let { c -> EotCompletion(c.previousOf, terminalOrder).completion(c.heads, (runtimeRuleSet.family?.canonical ?: runtimeRuleSet).runtimeRules) }
        if (null == u || u.isEmpty()) {
            report(input, f, cands, null, 0)
            return Result(null, true)
        }
        var completed = input
        u.forEachIndexed { i, t -> completed = completed.insert(f + i, t) }
        val tree = treeOf(completed)
        return if (null != tree) {
            report(input, f, cands, "insert ${u.joinToString(separator = " ") { it.tag }}", 0)
            Result(RepairTreeMapper(completed, runtimeRuleSet).map(tree), true)
        } else {
            report(input, f, cands, null, 0)
            Result(null, true)
        }
    }

    /**
     * [sppt]: the tree of the repaired sentence mapped back to the original sentence (RC8, RC9), null when there is none;
     * [reported]: an issue was reported (false only when the first parse without preference filters accepts, i.e. the filters rejected every tree)
     */
    data class Result(val sppt: SharedPackedParseTree?, val reported: Boolean)

    fun run(): Result {
        var input = RepairedInput.identity(sentence)
        var repairs = 0
        while (true) {
            if (repairs > 0) {
                val tree = treeOf(input)
                if (null != tree) return Result(RepairTreeMapper(input, runtimeRuleSet).map(tree), true)
            }
            val v = failurePosition(input)
            if (null == v) {
                // the parse without preference filters could not finish (parser step limit): report as today, at the start of the search
                report(input, 0, null, null, 0)
                return Result(null, true)
            }
            if (v.coreAccepts) return Result(null, repairs > 0)
            val f = v.position
            val cands = candidates(input, f)
            if (repairs >= maxRepairs) {
                if (f >= input.length) report(input, f, cands, null, 0) // the last error, reported as without recovery
                else issues.error(sentence.locationFor(input.toOriginal(f), 0), ParserIssues.PRS_002_RECOVERY_STOPPED, IssueMessage.parseRecoveryStopped(maxRepairs))
                return Result(null, true)
            }
            if (f >= input.length) return endOfText(input, f, cands)
            val terms = cands?.terminals ?: emptyList()
            val g = input.firstNonPlaceholderAtOrAfter(f)
            val trials = mutableListOf<Trial>()
            for (t in terms) {
                trials.add(Trial(input.insert(f, t), f + 1, "insert ${t.tag}", Pair(f, 0)))
            }
            var deleteTrial: Trial? = null
            if (g < input.length) {
                val (l, _) = scannerFor(input).longestMatchAt(g)
                val k = minOf(g + (if (l > 0) l else 1), input.segmentEnd(g))
                val deleted = input.text.substring(g, k)
                val del = input.delete(g, k)
                deleteTrial = Trial(del, g, "remove ${quoted(deleted)}", Pair(g, k - g))
                trials.add(deleteTrial)
                for (t in terms) {
                    trials.add(Trial(del.insert(g, t), g + 1, "replace ${quoted(deleted)} with ${t.tag}", Pair(g, k - g)))
                }
            }
            val chosen = trials.firstOrNull { passes(it) } ?: deleteTrial
            if (null == chosen) {
                report(input, f, cands, null, 0)
                return Result(null, true)
            }
            report(input, f, cands, chosen.hint, chosen.location.second)
            input = chosen.input
            repairs++
        }
    }
}
