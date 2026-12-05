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

package net.akehurst.language.scanner.api

import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.regex.api.Regex
import net.akehurst.language.regex.api.RegexEngine
import net.akehurst.language.regex.api.RegexMatcher
import net.akehurst.language.regex.agl.regexMatcher
import net.akehurst.language.regex.api.UnescapedValue
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.LeafData
import net.akehurst.language.sppt.api.SpptDataNode

interface ScanResult {
    /**
     * if the scan options resultsByLine is false, the first list of LeafData contains all tokens
     * else each list represents a separate line
     */
    val tokensByLine: List<List<LeafData>>

    val allTokens: List<LeafData>

    val issues: IssueCollection<LanguageIssue>
}

enum class ScannerKind {
    OnDemand, Classic
}

interface Scanner {
    val kind: ScannerKind
    val regexEngine: RegexEngine
    val matchables: List<Matchable>

    fun reset()
    fun isEnd(sentence: Sentence, position: Int): Boolean
    fun isLookingAt(sentence: Sentence, position: Int, terminalRule: Rule): Boolean
    fun matchedLength(sentence: Sentence, position: Int, terminalRule: Rule):Int
    fun findOrTryCreateLeaf(sentence: Sentence, position: Int, terminalRule: Rule): SpptDataNode?

    fun scan(sentence: Sentence, options: ScanOptions?=null): ScanResult
}

interface ScanOptions {
    var enabled:Boolean
    var resultsByLine:Boolean
    var startAtPosition: Int
    var offsetPosition: Int

    fun clone(): ScanOptions
}

enum class MatchableKind { EOT, LITERAL, REGEX }

//TODO: FIXME:
// the same 'tag' could come from different RuleSets when using embedded grammars
// - it could have different rhs
// - even if the same rhs patten the matchable could be a different object
// -- in which case the _regEx is not set for one of them because of Sets
// don't want to pass in the RuntimeRule because don't want to serialise it
// could pass in the rr id ? - may end up with duplicate tags/patterns for diff rr ids?
// -- maybe that is correct!
class Matchable(
    val ruleSetNumber: Int,
    val ruleNumber:Int,
    val tag: String,
    /**
     * must NOT be empty/blank
     * when(kind) {
     *   EOT -> ""
     *   LITERAL -> literal text to match
     *   REGEX -> Regular Expression
     * }
     */
    val expression: UnescapedValue,
    val kind: MatchableKind
) {
    // create this so Regex is cached
    // a Matchable belongs to a rule, so it is shared by every scanner (one per parse) of the rule set; a Regex can be used by several threads
    @kotlin.concurrent.Volatile
    private var _regEx: Regex? = null
    @kotlin.concurrent.Volatile
    private var _regExEngine: RegexEngine? = null

    fun using(regexEngine: RegexEngine): Matchable {
        if (regexEngine !== _regExEngine) { // do not create the Regex again for each new scanner
            _regEx = if (MatchableKind.REGEX == kind) regexEngine.createFor(expression.escapedForRegex) else null
            _regExEngine = regexEngine
        }
        return this
    }

    /**
     * true if the expression matches the text at the given position.
     * A scanner does not accept an empty match, so a REGEX that matches only the empty string is not a match.
     */
    fun isLookingAt(sentence: Sentence, atPosition: Int): Boolean = when (kind) {
        MatchableKind.EOT -> atPosition >= sentence.text.length
        MatchableKind.LITERAL -> sentence.text.regionMatches(atPosition, expression.value, 0, expression.value.length)
        MatchableKind.REGEX -> _regEx!!.matchesAt(sentence.text, atPosition) && matchedLength(sentence, atPosition) > 0
    }

    /**
     * length of text matched at the given position, -1 if no match.
     * A scanner does not accept an empty match, so a REGEX that matches only the empty string gives -1.
     */
    fun matchedLength(sentence: Sentence, atPosition: Int): Int = when (kind) {
        MatchableKind.EOT -> if (atPosition >= sentence.text.length) 0 else -1
        MatchableKind.LITERAL -> when {
            sentence.text.regionMatches(atPosition, expression.value, 0, expression.value.length) -> expression.value.length
            else -> -1
        }

        MatchableKind.REGEX -> {
            val m = _regEx!!.matchAt(sentence.text, atPosition)
            val len = m?.matchedText?.length ?: -1
            if (0 == len) -1 else len
        }
    }

    /**
     * The REGEX as an agl-regex matcher (an NFA, Kotlin Regex semantics), null if not a REGEX or not supported by agl-regex.
     * Used where a pattern is tried at positions the scanner itself does not try (keyword tree choice): the platform
     * Regex of the JVM recurses per character for some patterns and can overflow the stack on a long match.
     */
    val aglMatcher: RegexMatcher? by lazy {
        when (kind) {
            MatchableKind.REGEX -> try { regexMatcher(expression.escapedForRegex) } catch (e: Throwable) { null }
            else -> null
        }
    }

    override fun toString(): String = "Matchable($ruleSetNumber, $ruleNumber, $kind, $tag, $expression)"
    override fun hashCode(): Int  = Pair(ruleSetNumber, ruleNumber).hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is Matchable -> false
        else -> ruleSetNumber == other.ruleSetNumber && ruleNumber == other.ruleNumber
    }
}

