/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.parser.api

import net.akehurst.kotlinx.collections.MapNotNull
import net.akehurst.language.automaton.api.Automaton
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.sppt.api.SpptDataNode

interface RuleSet {
    val rule : List<Rule>
    val nonSkipTerminals: List<Rule>

    /** all terminals in this RuleSet */
    val terminals: List<Rule>

    /** all transitive terminals from RuleSets of embedded rules */
    val embeddedTerminals: List<Rule>

    val goalRuleFor: MapNotNull<Rule, Rule>

    fun automatonFor(goalRuleName: String, automatonKind: AutomatonKind): Automaton
    fun usedAutomatonFor(goalRuleName: String):Automaton
    fun addPreBuiltFor(userGoalRuleName: String, automaton: Automaton)

    fun clone(): RuleSet
}

interface Rule {
    val ruleSetNumber: Int
    val number: Int
    val tag: String

    val isSkip: Boolean

    val isGoal: Boolean

    /**
     * pseudo rules are created where there is not a 1:1 mapping from (user-defined) grammar-rule to runtime-rule
     */
    val isPseudo: Boolean

    /**
     * Empty, Literal, Pattern, Embedded
     */
    val isTerminal: Boolean
    val isEndOfText:Boolean
    val isEmptyTerminal: Boolean
    val isEmptyListTerminal: Boolean
    val isLiteral: Boolean
    val isPattern: Boolean
    val isEmbedded: Boolean

    val isChoice: Boolean
    val isChoiceAmbiguous: Boolean
    val isList: Boolean
    val isListSimple: Boolean
    val isListSeparated: Boolean

    val isOptional: Boolean
    val isListOptional: Boolean

    val rhsItems: List<List<Rule>>

    /**
     * will throw an error if this rule is not a Terminal
     */
    val unescapedTerminalValue: String
}

interface PrefRule {
    val contextRule: Rule
    val options: List<PrefOption>
}

enum class Assoc { NONE, LEFT, RIGHT }

interface PrefOption {
    val precedence: Int
    val spine: List<Rule>
    val option: OptionNum
    val operators: Set<Rule>
    val associativity: Assoc
}

// @JvmInline
// TODO: value classes don't work (fully) in js and wasm
data class OptionNum(val value:Int) :Comparable<OptionNum> {
    val asIndex:Int get() {
        if(value < 0) error("Should not happen")
        return value
    }

    val isEmpty get() = this == RulePosition.OPTION_OPTIONAL_EMPTY || this == RulePosition.OPTION_MULTI_EMPTY || this == RulePosition.OPTION_SLIST_EMPTY
    val isChoiceOption get() = value >= 0
    val isNoneOption get() = this == RulePosition.OPTION_NONE
    val isOptionalOption get() = this == RulePosition.OPTION_OPTIONAL_EMPTY || this == RulePosition.OPTION_OPTIONAL_ITEM
    val isListSimpleOption get() = this == RulePosition.OPTION_MULTI_EMPTY || this == RulePosition.OPTION_MULTI_ITEM
    val isListSeparatedOption get() = this == RulePosition.OPTION_SLIST_EMPTY || this == RulePosition.OPTION_SLIST_ITEM_OR_SEPERATOR

    override fun compareTo(other: OptionNum): Int = this.value.compareTo(other.value)

    override fun toString(): String = when(this) {
        RulePosition.OPTION_NONE -> "oN"
        RulePosition.OPTION_OPTIONAL_EMPTY -> "OE"
        RulePosition.OPTION_OPTIONAL_ITEM -> "OI"
        RulePosition.OPTION_MULTI_EMPTY -> "LE"
        RulePosition.OPTION_MULTI_ITEM -> "LI"
        RulePosition.OPTION_SLIST_EMPTY -> "SE"
        RulePosition.OPTION_SLIST_ITEM_OR_SEPERATOR -> "SI"
        else -> "o$value"
    }
}

interface RulePosition {
    val rule: Rule
    val option: OptionNum
    val position: Int

    val asString: String

    companion object {
        const val START_OF_RULE = 0
        const val END_OF_RULE = -1

        val OPTION_NONE = OptionNum(-1)

        // Option is used to compute priority in choice and dynamic priority
        // EMPTY should be the lowest priority so that full is preferred
        val OPTION_OPTIONAL_ITEM = OptionNum(-2)
        val OPTION_OPTIONAL_EMPTY = OptionNum(-3)

        // Option is used to compute priority in choice and dynamic priority
        // EMPTY should be the lowest priority so that full is preferred - for greedy lists TODO: maybe add lazy lists where this is different!
        val OPTION_MULTI_ITEM = OptionNum(-4)
        val OPTION_MULTI_EMPTY = OptionNum(-5)

        val OPTION_SLIST_ITEM_OR_SEPERATOR = OptionNum(-6)
        val OPTION_SLIST_EMPTY = OptionNum(-7)

        //for use in multi and separated list
        const val POSITION_MULIT_ITEM = 1 //TODO: make -ve
        const val POSITION_SLIST_SEPARATOR = 1 //TODO: make -ve
        const val POSITION_SLIST_ITEM = 2 //TODO: make -ve
    }
}

interface RuntimeSpine {
    val expectedNextTerminals: Set<Rule>
    val elements: List<RulePosition>
    val nextChildNumber: Int

    /**
     * position in the sentence up to which the text was parsed to produce this spine,
     * i.e. the position at which the [expectedNextTerminals] are expected to start.
     * In an [ExpectedAtResult] this can differ between spines, e.g. at the end of a partially typed word
     * one spine may be for the word being unfinished (position of the word start)
     * and another for the word being complete (the requested position).
     */
    val usedPosition: Int
}

interface ExpectedAtResult {
    /**
     * start of the word containing/preceding the requested position (each spine has its own [RuntimeSpine.usedPosition])
     */
    val usedPosition: Int
    val spines: Set<RuntimeSpine>
}

// need this as an interface so we can have a serialisable instance
fun interface SentenceIdentityFunction {
    fun invoke(): Any?
}

/**
 * Options to configure the parsing of a sentence
 * there is no separate scanner, so scanner options are passed to the parser
 */
// cannot have targetGrammar as an option because the grammar converted to rule set is needed to construct the parser TODO: change this, it could be possible
interface ParseOptions {
    /**
     * default = true
     */
    var enabled:Boolean
    /**
     * default = null, use first non skip rule found in last Grammar
     */
    var goalRuleName: String?
    /**
     * default = { null }
     */
    var sentenceIdentity: SentenceIdentityFunction
    /**
     * default = true
     */
    var reportErrors: Boolean
    /**
     * default = false
     */
    var reportGrammarAmbiguities: Boolean
    /**
     * default = true
     */
    var cacheSkip: Boolean

    /**
     * A regular expression pattern used for identifying the start of a word
     * while looking for the nextExpected Tokens
     * (in the reverse direction, i.e. a sentence position going backwards towards the start of the sentence).
     *
     * This allows for handling of partial-words. The 'next-expected' could be partially written/covered by a position.
     *
     * This property is optional and can be set to null, in which case the parser
     * may resort to a default behavior or other mechanisms for determining word boundaries.
     *
     * The Regex should identify the first character (i.e. not part of a word) after which the search for the next expected tokens should start.
     *
     * Default value: `null`.
     */
    var reverseFindWordStartRegex: String?

    /**
     * Indicates whether the parser should use the skip rules of the grammar to determine a word's start position
     * while looking for the nextExpected Tokens
     * (in the reverse direction, i.e. a sentence position going backwards towards the start of the sentence).
     *
     * Default value: `true`.
     */
    var reverseFindWordStartBySkipRules: Boolean

    /**
     * Only used by expectedAt when [reverseFindWordStartBySkipRules] is true.
     * The text between the last skip match (e.g. whitespace) and the position is scanned into tokens.
     * When false, only the start of the last of those tokens is used as the start of a possibly unfinished word.
     * When true, the start of every one of those tokens is used,
     * e.g. so that 'ab' (scanned as 'a' 'b') can also be the start of an unfinished 'abc'.
     *
     * Default value: `false`.
     */
    var expectedAtFromAllTokenStarts: Boolean

    /**
     * When not null, the parse is streamed to this listener while parsing,
     * and no parse tree is kept: [ParseResult.sppt] is null.
     * Nodes are sent bottom-up (post-order), left to right, once they can no longer change.
     *
     * Default value: `null` (no streaming, the parse tree is built as normal).
     */
    var streamListener: ParseStreamListener?

    /**
     * Only used when [streamListener] is not null.
     * When the text parsed but not yet sent to the listener gets longer than this (in characters),
     * one warning is raised, naming the rules that are still competing.
     *
     * Default value: `10000`.
     */
    var streamLagWarningLimit: Int

    /**
     * When not null, the parse (or expectedAt) using these options can be stopped by calling [ParseInterrupt.interrupt] on it,
     * e.g. from another thread. Other parses (of the same processor) are not affected.
     * Use a new [ParseInterrupt] for each parse, once interrupted it stays interrupted.
     *
     * Default value: `null`.
     */
    var interrupt: ParseInterrupt?

    /**
     * Parse error recovery (issue #20): when the sentence is not accepted, the parser repairs the input
     * (inserts, removes or replaces one token at each failure) to find further errors.
     * One error is reported for each repair, with the repair as a possible fix.
     * This is the maximum number of repairs; 0 turns recovery off.
     * When the repaired sentence parses, [ParseResult.sppt] is its tree, with positions in the original sentence:
     * an inserted terminal is a zero-width leaf with [net.akehurst.language.sppt.api.SpptDataNode.isRepair] true, removed text is an
     * `<ERROR>` leaf in the skip data. The errors are still in [ParseResult.issues], so success is no errors, not a non-null tree.
     * When the search ends at the end of the text, or at the maximum number of repairs, there is no tree (null).
     * Not used when streaming ([streamListener]).
     *
     * Default value: `0` (off).
     */
    var errorRecoveryMaxRepairs: Int

    /**
     * Only used when [errorRecoveryMaxRepairs] > 0.
     * A repair is taken when the parse of the repaired sentence then reads at least this many tokens after it (at least 1).
     *
     * Default value: `3`.
     */
    var errorRecoveryTokens: Int

    fun clone(): ParseOptions
}

/**
 * Stops the parses that were given it (in [ParseOptions.interrupt]).
 * The parse stops at its next check (once per step of the parse), with a parse error giving the message.
 */
interface ParseInterrupt {
    /** the message given to [interrupt], null if not interrupted */
    val message: String?

    /** can be called from a different thread to the one doing the parse */
    fun interrupt(message: String)
}

/**
 * Receives a parse bottom-up while it is parsed.
 *
 * Nodes arrive in post-order, left to right: the children of a branch are sent before the branch.
 * A consumer can keep its own stack of values: push one value for each [leaf],
 * and for each [branch] pop [numChildren] values and push one.
 * Skip (e.g. whitespace) is not counted as a child; it is reported with [skip].
 *
 * A node is sent only once nothing later in the sentence can change it.
 * If some text can be parsed in more than one way (an ambiguity the grammar does not resolve),
 * an error is raised in the parse issues and the parse stops: [failed] is called.
 */
interface ParseStreamListener {
    /** called once, before any node, with the sentence being parsed */
    fun start(sentence: Sentence) {}

    /** a terminal */
    fun leaf(node: SpptDataNode)

    /** skip text (e.g. whitespace or comments) from [startPosition] up to (not including) [nextInputPosition] */
    fun skip(startPosition: Int, nextInputPosition: Int)

    /** a non-terminal, its [numChildren] children were the most recent nodes sent and not yet used by another branch */
    fun branch(node: SpptDataNode, numChildren: Int)

    /**
     * an embedded (other grammar) node starts: the nodes of the embedded tree follow, then [endEmbedded].
     * Not called for an embedded node that has no embedded tree; that is sent with [leaf].
     */
    fun beginEmbedded(node: SpptDataNode) {}

    /** the embedded node, after its embedded tree; it has one child, the embedded root. By default this is [branch] with one child */
    fun endEmbedded(node: SpptDataNode) = branch(node, 1)

    /** the parse finished and the whole sentence was sent; [issues] holds any warnings */
    fun finished(issues: IssueCollection<LanguageIssue>)

    /**
     * the parse failed (a syntax error, or an ambiguity); the nodes sent so far are correct but the sentence is not complete.
     * [committedUpTo] is the sentence position up to which nodes were sent.
     */
    fun failed(issues: IssueCollection<LanguageIssue>, committedUpTo: Int)
}

interface ParseResult {
    /**
     * the parse tree; null when the parse failed.
     * With error recovery on ([ParseOptions.errorRecoveryMaxRepairs]), the tree of the repaired sentence is given even though
     * [issues] holds errors, so check [issues] for errors to know whether the parse succeeded.
     */
    val sppt: SharedPackedParseTree?
    val issues: IssueCollection<LanguageIssue>
}

class ParserTerminatedException : RuntimeException()

interface Parser {

    val ruleSet: RuleSet

    fun reset()

    /** stops all parses of this parser that are running now, see also [ParseOptions.interrupt] */
    fun interrupt(message: String)

    /**
     * It is not necessary to call this method, but doing so will speed up future calls to parse as it will build the internal caches for the parser,
     */
    fun buildFor(goalRuleName: String)

    /**
     * parse the inputText starting with the given grammar rule and return the shared packed parse Tree.
     *
     * @param goalRuleName
     * @param inputText
     * @return the result of parsing
     */
    fun parseForGoal(goalRuleName: String, sentenceText: String): ParseResult

    fun parse(sentenceText: String, options: ParseOptions): ParseResult

    /**
     * list of non-terminal or terminal runtime rules expected at the position
     *
     **/
    fun expectedAt(sentenceText: String, position: Int, options: ParseOptions): ExpectedAtResult

    /*
     * List of terminal rules expected at the position
     */
    fun expectedTerminalsAt(sentenceText: String, position: Int, options: ParseOptions): Set<Rule>

}

interface ParseFailure {
    val failedSpines: List<RuntimeSpine>
}

interface RuntimeParser {

}