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

package net.akehurst.language.parser.leftcorner

import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.regex.agl.platformRegex
import net.akehurst.language.parsermessages.ParserIssues
import net.akehurst.language.agl.runtime.structure.*
import net.akehurst.language.agl.util.Debug
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.automaton.api.ParseAction
import net.akehurst.language.automaton.leftcorner.LookaheadSet
import net.akehurst.language.automaton.leftcorner.ParserStateSet
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.parser.api.*
import net.akehurst.language.parsermessages.IssueMessage
import net.akehurst.language.scanner.api.Matchable
import net.akehurst.language.scanner.api.MatchableKind
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.scanner.common.ScanOptionsDefault
import net.akehurst.language.scanner.common.newInstance
import net.akehurst.language.agl.util.concurrentMutableMapOf
import kotlin.concurrent.Volatile
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sentence.common.SentenceDefault
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.sppt.treedata.SPPTFromTreeData
import kotlin.math.max

object SentenceIdentityFunctionNull : SentenceIdentityFunction {
    override fun invoke(): Any? = null
}

class ParseOptionsDefault(
    override var enabled: Boolean = true,
    override var goalRuleName: String? = null,
    override var sentenceIdentity: SentenceIdentityFunction = SentenceIdentityFunctionNull,
    override var reportErrors: Boolean = true,
    override var reportGrammarAmbiguities: Boolean = false,
    override var cacheSkip: Boolean = true,
    override var reverseFindWordStartRegex: String? = null,
    override var reverseFindWordStartBySkipRules: Boolean = true,
    override var expectedAtFromAllTokenStarts: Boolean = false,
    override var streamListener: ParseStreamListener? = null,
    override var streamLagWarningLimit: Int = 10000,
    override var interrupt: ParseInterrupt? = null,
    override var errorRecoveryMaxRepairs: Int = 0,
    override var errorRecoveryTokens: Int = 3
) : ParseOptions {
    override fun clone() = ParseOptionsDefault(
        enabled = enabled,
        goalRuleName = goalRuleName,
        sentenceIdentity = sentenceIdentity,
        reportErrors = reportErrors,
        reportGrammarAmbiguities = reportGrammarAmbiguities,
        cacheSkip = cacheSkip,
        reverseFindWordStartRegex = reverseFindWordStartRegex,
        reverseFindWordStartBySkipRules = reverseFindWordStartBySkipRules,
        expectedAtFromAllTokenStarts = expectedAtFromAllTokenStarts,
        streamListener = streamListener,
        streamLagWarningLimit = streamLagWarningLimit,
        interrupt = interrupt,
        errorRecoveryMaxRepairs = errorRecoveryMaxRepairs,
        errorRecoveryTokens = errorRecoveryTokens
    )
}

class ParseInterruptDefault : ParseInterrupt {
    @Volatile
    override var message: String? = null; private set

    override fun interrupt(message: String) {
        this.message = message
    }
}

/**
 * the message of a parse failure: the rules being matched and the text around the failure, '^' marking the position.
 * A failure at the end of the text says so, as nothing follows the '^' there (issue #20, ER11).
 */
fun parseFailureMessage(sentence: Sentence, rules: String, position: Int): String {
    val contextInText = sentence.contextInText(position)
    val at = if (position >= sentence.text.length) "at end of text" else "at"
    return "Failed to match {$rules} $at: $contextInText"
}

data class ParseResultDefault(
    override val sppt: SharedPackedParseTree?,
    override val issues: IssueCollection<LanguageIssue>
) : ParseResult

data class ParseFailureRuntime(
    override val failedSpines: List<RuntimeSpine>
) : ParseFailure {

    val expectedTerminals get() = failedSpines.flatMap { it.expectedNextTerminals }.toSet()
    val expected get() = expectedTerminals.map { it.tag }.toSet()

    fun message(sentence: Sentence, location: InputLocation): String {
        val p = failedSpines.map { it.elements.last().rule.tag }.joinToString(separator = " | ")
        return parseFailureMessage(sentence, p, location.position)
    }
}

data class ExpectedAtResultDefault(
    override val usedPosition: Int,
    override val spines: Set<RuntimeSpine>
) : ExpectedAtResult

class LeftCornerParser(
    val scanner: Scanner,
    ruleSet: RuleSet
) : Parser {

    val automatonKind = AutomatonKind.LOOKAHEAD_1 //TODO: make configuration arg
    override val ruleSet: RuleSet get() = runtimeRuleSet
    internal val runtimeRuleSet = ruleSet as RuntimeRuleSet

    /*
     * Several parses (parse, expectedAt) may run at the same time, e.g. in different threads.
     * Each parse has its own scanner (see [Scanner.newInstance]), RuntimeParserAgl (graph, heads) and issues.
     * The automaton (in the RuntimeRuleSet) is shared, it is built on demand under AutomatonBuildLock.
     */

    // the parses running now, kept only so they can be interrupted
    private val _running = concurrentMutableMapOf<RuntimeParserAgl, Boolean>()

    // the last parse that was started, only for [runtimeDataIsEmpty]
    @Volatile
    private var lastRuntimeParser: RuntimeParserAgl? = null

    val runtimeDataIsEmpty: Boolean get() = lastRuntimeParser?.graph?.isEmpty ?: true

    override fun reset() {
        // each parse has its own runtime data, nothing is shared that needs to be reset
        lastRuntimeParser = null
    }

    /** interrupts all parses of this parser that are running now */
    override fun interrupt(message: String) {
        this._running.keys.forEach { it.interrupt(message) }
    }

    private inline fun <T> running(rp: RuntimeParserAgl, block: () -> T): T {
        this.lastRuntimeParser = rp
        this._running[rp] = true
        return try {
            block()
        } finally {
            this._running.remove(rp)
        }
    }

    override fun buildFor(goalRuleName: String) {
        this.runtimeRuleSet.buildFor(goalRuleName, automatonKind)
    }

    override fun parseForGoal(goalRuleName: String, sentenceText: String): ParseResult =
        this.parse(
            sentenceText,
            ParseOptionsDefault(
                goalRuleName = goalRuleName
            )
        )

    override fun parse(sentenceText: String, options: ParseOptions): ParseResult {
        check(sentenceText.length < Int.MAX_VALUE) { "The parser can only handle a max sentence size < ${Int.MAX_VALUE} characters, requested size was ${sentenceText.length}" }
        val sentence = SentenceDefault(sentenceText, options.sentenceIdentity?.invoke())
        val goalRuleName = options.goalRuleName ?: error("Must define a goal rule in options")
        val cacheSkip = options.cacheSkip
        val issues = IssueHolder(LanguageProcessorPhase.PARSE)
        // EC7: the goal is an option of the parse call, an unknown one is an error of the result, not an exception
        if (null == runtimeRuleSet.findRuntimeRuleOrNull(goalRuleName)) {
            issues.error(null, ParserIssues.PRS_003_GOAL_RULE_NOT_FOUND, "Goal rule '$goalRuleName' not found in grammar '${runtimeRuleSet.qualifiedName}'")
            return ParseResultDefault(null, issues)
        }
        val rp = createRuntimeParser(sentence, goalRuleName, scanner.newInstance(), automatonKind, cacheSkip, issues, options.interrupt)
        return running(rp) { parse(sentence, options, rp, issues) }
    }

    private fun parse(sentence: Sentence, options: ParseOptions, rp: RuntimeParserAgl, issues: IssueHolder): ParseResult {
        val reportErrors = options.reportErrors
        val reportGrammarAmbiguities = options.reportGrammarAmbiguities

        val possibleEndOfText = setOf(LookaheadSet.EOT)
        val parseArgs = RuntimeParserAgl.Companion.GrowArgs(
            true,
            false,
            false,
            false,
            reportErrors,
            reportGrammarAmbiguities,
            false,
            false
        )
        var seasons = 1
        var maxNumHeads = 0
        val streamListener = options.streamListener
        val streamer = streamListener?.let { ParseStreamer(it, sentence, issues, options.streamLagWarningLimit, this.runtimeRuleSet) }
        if (null != streamer) {
            rp.graph.onAmbiguity = { existing, newChildren -> streamer.ambiguity(existing, newChildren) }
            streamer.start(rp.graph)
        }
        try {
            val startSkipFailures = rp.start(0, possibleEndOfText, parseArgs)
            if (null != streamer) streamer.start(rp.graph)
            maxNumHeads = rp.graph.numberOfHeads
            var totalWork = maxNumHeads

            while (rp.graph.hasNextHead && (rp.graph.goals.isEmpty() || rp.graph.goalMatchedAll.not())) {
                if (Debug.OUTPUT_RUNTIME) println("season $seasons ===================================")
                val steps = rp.grow3(possibleEndOfText, parseArgs)
                seasons += steps
                maxNumHeads = max(maxNumHeads, rp.graph.numberOfHeads)
                totalWork += rp.graph.numberOfHeads
                // once a goal is found, the remaining heads may still fail, so nothing more is sent until the end
                if (null != streamer) {
                    if (streamer.stopped) break // an ambiguity was found, streaming stops with an error
                    if (rp.graph.goals.isEmpty()) streamer.seasonEnd(rp)
                    if (streamer.stopped) break
                }
            }
        } catch (e: ParserWontStopException) {
            val length = if (e.position < sentence.text.length) 1 else 0
            issues.error(sentence.locationFor(e.position, length), ParserIssues.PRS_004_PARSER_WONT_STOP, IssueMessage.PARSER_WONT_STOP)
            streamer?.fail()
            return ParseResultDefault(null, issues)
        }
        catch (e: ParserInterruptedException) {
            issues.error(sentence.locationFor(e.position, 0), ParserIssues.PRS_005_TERMINATED, IssueMessage.parserTerminated(e.reason))
            streamer?.fail()
            return ParseResultDefault(null, issues)
        }

        if (true == streamer?.stopped) {
            streamer.fail()
            return ParseResultDefault(null, issues)
        }

        val match = rp.graph.treeData.complete

        // the read-out also checks, in a contextual forest, that the root has a repetition-free tree (Theorem exact (b))
        // the read-out can be long, so it stops when asked, like the parse (break-it B14)
        val accepted = try {
            match.root != null && rp.graph.keywordReadOut()
        } catch (e: ParserInterruptedException) {
            issues.error(sentence.locationFor(e.position, 0), ParserIssues.PRS_005_TERMINATED, IssueMessage.parserTerminated(e.reason))
            streamer?.fail()
            return ParseResultDefault(null, issues)
        }
        return if (accepted) {
            if (null != streamer) {
                try {
                    streamer.finish(rp.graph.treeData)
                } catch (e: ParserInterruptedException) {
                    issues.error(sentence.locationFor(e.position, 0), ParserIssues.PRS_005_TERMINATED, IssueMessage.parserTerminated(e.reason))
                    streamer.fail()
                }
                ParseResultDefault(null, issues)
            } else {
                // a parse over shared (canonical) rules gives its tree with the rule set's own rules (SX3)
                val td = if (FamilyTreeMapper.needsMapping(this.runtimeRuleSet)) FamilyTreeMapper.map(match, this.runtimeRuleSet) else match
                val sppt = SPPTFromTreeData(td, sentence, seasons, maxNumHeads)
                ParseResultDefault(sppt, issues)
            }
        } else {
            // issue #20: with recovery on, the repair search gives the errors (formal proof Part III, Def search)
            // and the tree of the repaired sentence, mapped back to this sentence (RC8, RC9)
            val recovered: ParseRecovery.Result? = when {
                options.reportErrors && options.errorRecoveryMaxRepairs > 0 && null == streamer ->
                    try {
                        ParseRecovery(this, sentence, goalRuleNameOf(options), options, automatonKind, issues) { pos -> glueHint(sentence, rp, pos) }.run()
                    } catch (e: ParserInterruptedException) {
                        issues.error(sentence.locationFor(e.position, 0), ParserIssues.PRS_005_TERMINATED, IssueMessage.parserTerminated(e.reason))
                        ParseRecovery.Result(null, true)
                    }

                else -> null
            }
            if (null == recovered || recovered.reported.not()) createParseIssuesFromFailures(sentence, options, rp, issues)
            streamer?.fail()

            ParseResultDefault(recovered?.sppt, issues)
        }
    }

    private fun createParseIssuesFromFailures(sentence: Sentence, options: ParseOptions, rp: RuntimeParserAgl, issues: IssueHolder) {
        if (options.reportErrors) {
            // need to include the 'startSkipFailures',
            val map1 = rp.failedReasons //no need to clone it as it will not be modified after this point
            //         startSkipFailures.forEach {
            //             val l = map[it.key] ?: mutableListOf()
            //             l.addAll(it.value)
            //             map[it.key] = l
            //         }

            // an embedded failure is reported at the position where the embedded parse stopped,
            // but in the context of the outer (embedding) rule, i.e. using the spine of the embedding head
            // (which also removes outer skip terminals that are not terminals of the embedded grammar)
            // Triple(position, isSkipFailure, spine)
            // spines with the own rules of the rule set parsed (an embedded failure: the embedded rule set), as without sharing (SX3)
            val failures: List<Triple<Int, Boolean, RuntimeSpine>> = map1.values.flatten().flatMap { v ->
                when {
                    v is FailedParseReasonEmbedded && v.embededFailedParseReasons.isNotEmpty() -> {
                        val embeddedRuleSet = (v.transition.target.runtimeRules.first().rhs as RuntimeRuleRhsEmbedded).embeddedRuntimeRuleSet
                        v.embededFailedParseReasons
                            .groupBy { Pair(it.failedAtPosition, it.skipFailure) }
                            .map { (key, reasons) -> Triple(key.first, key.second, ownSpine(v.spineFor(reasons), this.runtimeRuleSet, embeddedRuleSet)) }
                    }

                    else -> listOf(Triple(v.failedAtPosition, v.skipFailure, ownSpine(v.spine, this.runtimeRuleSet)))
                }
            }
            val map2 = failures.groupBy { it.first }

            if (map2.isNotEmpty()) {
                val failedAtPosition = map2.keys.max()
                val nextExpected = map2[failedAtPosition]?.filter { it.second.not() }?.map { it.third } ?: emptyList()
                val loc = sentence.locationFor(failedAtPosition, 0)
                addParseIssue(sentence, loc, nextExpected, issues, glueHint(sentence, rp, failedAtPosition))
            }
        }
    }

    private fun goalRuleNameOf(options: ParseOptions): String = options.goalRuleName ?: error("Must define a goal rule in options")

    /** a new scanner, of the same kind as the one of this parser, with no state */
    internal fun newScannerInstance(): Scanner = scanner.newInstance()

    /** a runtime parser for an edited sentence (error recovery), with its own [scanner] */
    internal fun createRuntimeParserFor(sentence: Sentence, goalRuleName: String, scanner: Scanner, automatonKind: AutomatonKind, cacheSkip: Boolean, issues: IssueHolder, interrupt: ParseInterrupt?): RuntimeParserAgl =
        createRuntimeParser(sentence, goalRuleName, scanner, automatonKind, cacheSkip, issues, interrupt)

    /** the tree of the normal parse (with [rp]) of [sentence], null if it does not accept; no errors are reported and no recovery is done */
    internal fun treeFor(sentence: Sentence, rp: RuntimeParserAgl, options: ParseOptions): SharedPackedParseTree? {
        val opts = options.clone().also {
            it.reportErrors = false
            it.errorRecoveryMaxRepairs = 0
            it.streamListener = null
        }
        val issues = IssueHolder(LanguageProcessorPhase.PARSE)
        val r = parse(sentence, opts, rp, issues)
        return r.sppt
    }

    private fun createRuntimeParser(sentence: Sentence, goalRuleName: String, scanner: Scanner, automatonKind: AutomatonKind, cacheSkip: Boolean, issues: IssueHolder, interrupt: ParseInterrupt?): RuntimeParserAgl {
        val goalRule = this.runtimeRuleSet.findRuntimeRule(goalRuleName)
        val stateSet = runtimeRuleSet.fetchStateSetFor(goalRuleName, automatonKind)
        val skipStateSet = runtimeRuleSet.skipParserStateSet
        return RuntimeParserAgl(sentence, false, stateSet, skipStateSet, cacheSkip, goalRule, scanner, issues).also { it.parseInterrupt = interrupt }
    }

    private val expectedTerminalOrder: Comparator<Rule> = compareBy<Rule>(
        { if ((it as? RuntimeRule)?.ruleSetNumber == runtimeRuleSet.number) 0 else 1 },
        { (it as? RuntimeRule)?.number ?: Int.MAX_VALUE }, // order of first appearance in the converted grammar
        { it.tag }
    )

    /**
     * The hint of a failed parse when a preference rule may be the cause (formal definition Thm prefglue, C2-1): a leaf before
     * [failedAtPosition] was not taken because it is glued (it can be read as the start of a longer token and no skip follows it).
     * With preference rules, this is the only way a preference can make a text fail, and a space after the leaf repairs it.
     * Null when the grammar has no preference rules or no leaf was refused as glued.
     */
    internal fun glueHint(sentence: Sentence, rp: RuntimeParserAgl, failedAtPosition: Int): String? {
        if (rp.stateSet.core.preference.active.not()) return null
        val (start, end) = rp.gluedLeaves.filter { it.second <= failedAtPosition }.maxWithOrNull(compareBy({ it.second }, { it.first })) ?: return null
        val loc = sentence.locationFor(end, 0)
        val token = sentence.text.substring(start, end).replace("\n", "\\n")
        return "Add a space after '$token' (line ${loc.line}, column ${loc.column}): it can start a longer token, so it is taken on its own " +
                "only before a space, and the preference rules may leave no other reading."
    }

    private fun addParseIssue(
        sentence: Sentence,
        lastLocation: InputLocation,
        nextExpected: List<RuntimeSpine>,
        issues: IssueHolder,
        hint: String?
    ) {
        // a fixed order (as in ParseRecovery): the order of a lookahead set depends on which build created it first
        val expectedTerminals = nextExpected.flatMap { it.expectedNextTerminals }.toSet().sortedWith(expectedTerminalOrder)
        val expected = expectedTerminals.map { it.tag }.toSet()
        val errorPos = lastLocation.position + lastLocation.length
        val errorLength = 1 //TODO: determine a better length
        val location = sentence.locationFor(errorPos, errorLength)

        val p = nextExpected.map { it.elements.last().rule.tag }.toSet().sorted().joinToString(separator = " | ")
        val message = parseFailureMessage(sentence, p, location.position)

        issues.error(location, ParserIssues.PRS_001_PARSE_FAILED.code, message, hint, data = expected)
    }

    private fun findNextExpectedAfterError3(
        sentence: Sentence,
        options: ParseOptions,
        failedParseReasons: List<FailedParseReason>,
        automatonKind: AutomatonKind,
        stateSet: ParserStateSet,
        failedAtPosition: Int
    ): Pair<InputLocation, Set<RuntimeSpineDefault>> {

        val failedReasonsAtPos = failedParseReasons
        val maxReasons = failedReasonsAtPos.filter { fr ->
            when (fr) {
                is FailedParseReasonLookahead -> {
                    when (fr.attemptedAction) {
                        // don't use this unless the transition.to matches text at the current position
                        ParseAction.WIDTH -> {
                            val rhs = fr.transition.target.firstRule.rhs
                            when {
                                rhs.rule.isEmptyTerminal -> true
                                rhs.rule.isEmptyListTerminal -> true
                                else -> (rhs as RuntimeRuleRhsTerminal).matchable!!.isLookingAt(sentence, fr.position)
                            }
                        }

                        else -> true
                    }
                }

                else -> true
            }
        }
        val x: List<Pair<InputLocation, RuntimeSpineDefault>> = maxReasons.map { fr ->
            when (fr) {
                is FailedParseReasonWidthTo -> Pair(
                    sentence.locationFor(fr.failedAtPosition, 0),
                    RuntimeSpineDefault(fr.head, fr.gssSnapshot, setOf(fr.transition.target.firstRule), fr.head.numNonSkipChildren)
                )

                is FailedParseExpectedSkipAfter -> TODO()

                is FailedParseReasonGraftRTG -> {
                    val exp = fr.transition.runtimeGuard.expectedWhenFailed(fr.prevNumNonSkipChildren)
                    Pair(sentence.locationFor(fr.failedAtPosition, 0), RuntimeSpineDefault(fr.head, fr.gssSnapshot, exp, fr.head.numNonSkipChildren))
                }

                is FailedParseReasonLookahead -> {
                    val expected: Set<RuntimeRule> = fr.possibleEndOfText.flatMap { eot ->
                        fr.runtimeLhs.flatMap { rt ->
                            fr.transition.lookaheadGuard.flatMap { lh ->
                                lh.guardLookaheadSet.resolve(eot, rt).fullContent
                            }
                        }
                    }.toSet()
                    val terms = stateSet.usedTerminalRules
                    val embeddedSkipTerms = stateSet.embeddedRuntimeRuleSet.flatMap { it.skipTerminals }.toSet()
                    val exp = expected.minus(embeddedSkipTerms.minus(terms))
                    Pair(sentence.locationFor(fr.failedAtPosition, 0), RuntimeSpineDefault(fr.head, fr.gssSnapshot, exp, fr.head.numNonSkipChildren + 1))
                }

                is FailedParseReasonEmbedded -> {
                    // Outer skip terms are part of the 'possibleEndOfText' and thus could be in the expected terms
                    // if these skip terms are not part of the embedded 'normal' terms...remove them
                    val embeddedRhs = fr.transition.target.runtimeRules.first().rhs as RuntimeRuleRhsEmbedded // should only ever be one
                    val embeddedStateSet = embeddedRhs.embeddedRuntimeRuleSet.fetchStateSetFor(embeddedRhs.embeddedStartRule.tag, automatonKind)
                    val x = findNextExpectedAfterError3(sentence, options, fr.embededFailedParseReasons, automatonKind, embeddedStateSet, failedAtPosition)
                    val embeddedRuntimeRuleSet = embeddedRhs.embeddedRuntimeRuleSet
                    val embeddedTerms = embeddedRuntimeRuleSet.fetchStateSetFor(embeddedRhs.embeddedStartRule.tag, automatonKind).usedTerminalRules
                    val skipTerms = runtimeRuleSet.skipParserStateSet?.usedTerminalRules ?: emptySet()
                    val exp = x.second.flatMap { it.expectedNextTerminals }.minus(skipTerms.minus(embeddedTerms)).toSet()
                    Pair(x.first, RuntimeSpineDefault(fr.head, fr.gssSnapshot, exp, fr.head.numNonSkipChildren))
                }
            }
        }
        val y = x.groupBy { it.first.position }
        return y[failedAtPosition]?.let { Pair(it.first().first, it.map { it.second }.toSet()) }
            ?: Pair(InputLocation(failedAtPosition, 0, 0, 1, options.sentenceIdentity.invoke()), emptySet())

    }

    override fun expectedAt(sentenceText: String, position: Int, options: ParseOptions): ExpectedAtResult {
        return try {
            expectedAtUninterrupted(sentenceText, position, options)
        } catch (e: ParserInterruptedException) {
            // terminated on request: nothing is expected
            ExpectedAtResultDefault(position, emptySet())
        }
    }

    private fun expectedAtUninterrupted(sentenceText: String, position: Int, options: ParseOptions): ExpectedAtResult {
        // the text between a word start and position (if any) could be either
        //  1) an unfinished token - so expected terminals are those at the word start, that could start with the partial word
        //  2) a complete token - so expected terminals are those after the partial word
        // the result is the union of both, each spine records the position it was computed for
        val wordStarts = findWordStartPositions(sentenceText, position, options)
        val wordStartPosition = wordStarts.last()
        val unfinished = wordStarts.flatMap { ws ->
            val atWordStart = expectedSpinesAt(sentenceText, ws, options)
            if (ws == position) {
                atWordStart.map { RuntimeSpineAt(it, ws, it.expectedNextTerminals.filterIsInstance<RuntimeRule>().toSet()) }
            } else {
                val partial = sentenceText.substring(ws, position)
                atWordStart.mapNotNull { sp ->
                    val exp = sp.expectedNextTerminals.filterIsInstance<RuntimeRule>().filter { rr ->
                        when {
                            rr.isLiteral -> rr.unescapedTerminalValue.startsWith(partial)
                            rr.isPattern -> true // pattern might match the partial word, keep it
                            rr.isTerminal -> false // e.g. <EOT>, <EMPTY> cannot be the partial word
                            else -> true
                        }
                    }.toSet()
                    when {
                        exp.isEmpty() -> null
                        else -> RuntimeSpineAt(sp, ws, exp)
                    }
                }
            }
        }.toSet()
        val complete = when {
            wordStartPosition == position -> emptySet()
            else -> expectedSpinesAt(sentenceText, position, options).map { RuntimeSpineAt(it, position, it.expectedNextTerminals.filterIsInstance<RuntimeRule>().toSet()) }.toSet()
        }
        return ExpectedAtResultDefault(wordStartPosition, unfinished + complete)
    }

    /**
     * possible start positions (ascending) of a word that might be unfinished at 'position'.
     * When finding the word start by skip rules, the text after the last skip match (or from 0 if there are no skip rules)
     * is scanned into tokens, and the start of the last token (or of all tokens, see [ParseOptions.expectedAtFromAllTokenStarts]) is used.
     * The last entry is the start of the last token.
     */
    private fun findWordStartPositions(sentenceText: String, position: Int, options: ParseOptions): List<Int> {
        return when {
            options.reverseFindWordStartBySkipRules -> {
                val matchables = this.runtimeRuleSet.skipParserStateSet?.let {
                    it.usedTerminalRules.mapNotNull { (it.rhs as RuntimeRuleRhsTerminal).matchable }
                }
                val afterSkip = when (matchables) {
                    null -> 0
                    else -> position - (findLastMatchOf2(sentenceText.substring(0, position), matchables) ?: position)
                }
                val tokenStarts = when {
                    afterSkip >= position -> emptyList()
                    else -> {
                        val sr = scanner.newInstance().scan(SentenceDefault(sentenceText.substring(0, position), options.sentenceIdentity.invoke()), ScanOptionsDefault(startAtPosition = afterSkip))
                        sr.allTokens.map { it.position }.filter { it in afterSkip until position }.distinct().sorted()
                    }
                }
                when {
                    tokenStarts.isEmpty() -> listOf(afterSkip)
                    options.expectedAtFromAllTokenStarts -> tokenStarts
                    else -> listOf(tokenStarts.last())
                }
            }

            else -> listOf(position - findReverseStartPosition(sentenceText, position, options))
        }
    }

    /**
     * parse the sentence from 0 up to 'usedPosition' (ignoring the rest of the text)
     * and return the spines of the parse that fail at that position, i.e. what is expected next.
     * If the text up to 'usedPosition' is a complete sentence, a spine expecting <EOT> is also returned.
     */
    private fun expectedSpinesAt(sentenceText: String, usedPosition: Int, options: ParseOptions): Set<RuntimeSpine> {
        val goalRuleName = options.goalRuleName ?: error("Must define a goal rule in options")
        val cacheSkip = options.cacheSkip
        val usedText = sentenceText.substring(0, usedPosition) // parse from start (0) to position - ignore rest of text
        val rp = createRuntimeParser(SentenceDefault(usedText, options.sentenceIdentity.invoke()), goalRuleName, scanner.newInstance(), automatonKind, cacheSkip, IssueHolder(LanguageProcessorPhase.PARSE), options.interrupt)
        return running(rp) { expectedSpinesAt(rp, usedPosition) }
    }

    private fun expectedSpinesAt(rp: RuntimeParserAgl, usedPosition: Int): Set<RuntimeSpine> {

        val possibleEndOfText = setOf(LookaheadSet.EOT)
        val parseArgs = RuntimeParserAgl.forExpectedAt
        val startSkipFailures = rp.start(0, possibleEndOfText, parseArgs)
        var seasons = 1

        while (rp.graph.canGrow && (rp.graph.goals.isEmpty() || rp.graph.goalMatchedAll.not())) {
            rp.grow3(possibleEndOfText, parseArgs) //TODO: maybe no need to build tree!
            seasons++
        }
        // if the text parsed is a complete sentence, then end-of-text is a valid next 'terminal'
        val eotSpines: Set<RuntimeSpine> = when {
            rp.graph.goals.isNotEmpty() && rp.graph.goalMatchedAll -> setOf(ownSpine(RuntimeSpineEndOfText(rp.stateSet.finishRulePosition, usedPosition), rp.stateSet.runtimeRuleSet))
            else -> emptySet()
        }
        return eotSpines + if (rp.failedReasons.isEmpty()) {
            emptySet()
        } else {
            // need to include the 'startSkipFailures',
            val map = rp.failedReasons //no need to clone it as it will not be modified after this point
            startSkipFailures.forEach {
                val l = map[it.key] ?: mutableListOf()
                l.addAll(it.value)
                map[it.key] = l
            }
            // each reason with the rule set of the parse that gave it (an embedded failure: the embedded rule set)
            val validFailReasons = map[map.keys.max()]?.flatMap {
                when (it) {
                    is FailedParseReasonEmbedded -> {
                        val embeddedRuleSet = (it.transition.target.runtimeRules.first().rhs as RuntimeRuleRhsEmbedded).embeddedRuntimeRuleSet
                        it.embededFailedParseReasons.filter { it.skipFailure.not() && it.failedAtPosition == usedPosition }.map { Pair(it, embeddedRuleSet) }
                    }

                    else -> when {
                        it.skipFailure.not() && it.failedAtPosition == usedPosition -> listOf(Pair(it, rp.stateSet.runtimeRuleSet))
                        else -> emptyList()
                    }
                }
            } ?: emptyList()
            // parse might fail BEFORE the requested 'position' - so filter to get {} if it does
            validFailReasons.map { (r, rs) -> ownSpine(r.spine, rs) }.toSet()
        }
    }

    /**
     * a spine of a parse of [ruleSet] over shared (canonical) rules is given with the rule set's own rules (SX3);
     * an embedded failure reported on the embedding spine has the expected terminals of the embedded rule set [terminalsRuleSet]
     */
    private fun ownSpine(spine: RuntimeSpine, ruleSet: RuntimeRuleSet, terminalsRuleSet: RuntimeRuleSet = ruleSet): RuntimeSpine = when {
        null == ruleSet.family && null == terminalsRuleSet.family -> spine
        else -> RuntimeSpineOwn(spine, ruleSet.family, terminalsRuleSet.family)
    }

    override fun expectedTerminalsAt(sentenceText: String, position: Int, options: ParseOptions): Set<Rule> {
        val res = this.expectedAt(sentenceText, position, options)
        return res.spines.flatMap { it.expectedNextTerminals }.flatMap {
            when {
                it.isTerminal -> listOf(it)
                //RuntimeRuleKind.NON_TERMINAL -> this.runtimeRuleSet.firstTerminals[it.ruleNumber]
                else -> emptyList() // TODO()
            }
        }.toSet()
    }

    private fun findReverseStartPosition(sentenceText: String, position: Int, options: ParseOptions): Int {
        val previousText = sentenceText.substring(0, position)
        return when {
            options.reverseFindWordStartBySkipRules -> {
                //TODO: actually parse rather than simply OR the regexes
                val matchables = this.runtimeRuleSet.skipParserStateSet?.let {
                    it.usedTerminalRules.mapNotNull { (it.rhs as RuntimeRuleRhsTerminal).matchable }
                }
                when (matchables) {
                    null -> 0
                    else -> {
                        val revPos = findLastMatchOf2(previousText, matchables) ?: position
                        revPos
                    }
                }
            }

            null != options.reverseFindWordStartRegex -> {
                val regex = platformRegex(options.reverseFindWordStartRegex!!)
                previousText.reversed().let {
                    regex.find(it)?.range?.start
                } ?: 0//position
            }

            else -> 0
        }
    }

    private fun findLastMatchOf(text:String, matchables: List<Matchable>):Int ?{
        //Does not really work, as regExs are not reversed
        val str = matchables.joinToString(separator = "|") {
            when (it.kind) {
                MatchableKind.EOT -> ""
                else -> it.expression.escapedForRegex
            }
        }
        val regex = platformRegex(str)
        return text.reversed().let {
            regex.find(it)?.range?.start
        }
    }

    /**
     * Finds the start of the word being typed at the end of [text]:
     * the end of the last skip match before the end of [text].
     * Returns how many characters before the end of [text] the word starts,
     * or null if no skip text is found (i.e. the word starts at the beginning of [text]).
     */
    private fun findLastMatchOf2(text: String, matchables: List<Matchable>): Int? {
        val exprs = matchables
            .filter { it.kind != MatchableKind.EOT }
            .map { "(${it.expression.escapedForRegex})" }
        if (exprs.isEmpty()) return null
        val regex = RegexEnginePlatform.createFor(exprs.joinToString(separator = "|"))
        var pos = text.length - 1
        while (pos >= 0) {
            val match = regex.matchAt(text, pos)
            if (null != match && match.matchedText.isNotEmpty()) {
                val wordStart = pos + match.matchedText.length
                return text.length - wordStart
            }
            pos -= 1
        }
        return null
    }
}