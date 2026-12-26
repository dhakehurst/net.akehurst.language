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

package net.akehurst.language.scanner.common

import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsTerminal
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.regex.api.RegexEngine
import net.akehurst.language.scanner.api.ScannerKind
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.treedata.CompleteTreeDataNode

/**
 * Classical scanner: one token per position, chosen from all terminals (skip terminals included).
 * Tokens are scanned lazily, when the parser asks for a position, and cached,
 * which gives the same tokens as scanning the whole sentence up-front.
 * The skip parser shares this scanner, so it sees the same token at a position as the main parser.
 * When there are multiple options to match,
 * Longest match takes priority.
 * For matches of the same length, literal values take priority over patterns (i.e. Keywords will take priority over identifiers).
 * Set [literalOverLongerPattern] to true to make literals take priority even over longer pattern matches.
 */
class ScannerClassic(
    regexEngine: RegexEngine,
    terminals: List<Rule>,
    literalOverLongerPattern: Boolean = false
) : ScannerAbstract(regexEngine, literalOverLongerPattern) {

    companion object {
        val LEAF_NONE = CompleteTreeDataNode(RuntimeRuleSet.UNDEFINED_RULE, -1, -1, -1, RulePosition.OPTION_NONE, emptyList())
    }

    //    val issues = IssueHolder(LanguageProcessorPhase.SCAN)
    override val validTerminals = terminals.filterNot { it.isEmptyTerminal || it.isEmptyListTerminal }

    init {
        this.matchables // iterate this to set the regexengine
    }

    override val kind: ScannerKind = ScannerKind.Classic

    override fun reset() {

    }

    override fun isEnd(sentence: Sentence, position: Int): Boolean = position >= sentence.text.length

    override fun isLookingAt(sentence: Sentence, position: Int, terminalRule: Rule): Boolean {
        val l = findOrTryCreateLeaf(sentence, position, terminalRule)
        return l?.rule?.equals(terminalRule) ?: false
    }

    /**
     * Same result as terminalRules.any { isLookingAt(sentence, position, it) }.
     * The classic scanner has one leaf per position, so a non-empty terminal is looked at iff it is the rule of that leaf
     * (RuntimeRule equality is by rule set and rule number, consistent with its hashCode, so Set.contains is that test).
     * Empty (list) terminals do not depend on the leaf, so if there are any, each terminal is checked as before.
     */
    fun isLookingAtAny(
        sentence: Sentence, position: Int, terminalRules: Set<Rule>,
        hasEmptyTerminal: Boolean = terminalRules.any { it.isEmptyTerminal || it.isEmptyListTerminal }
    ): Boolean = when {
        terminalRules.isEmpty() -> false
        hasEmptyTerminal -> terminalRules.any { isLookingAt(sentence, position, it) }
        else -> {
            val leaf = leafAt(sentence, position)
            null != leaf && terminalRules.contains(leaf.rule)
        }
    }

    /** the leaf at position (scanned and cached if not yet), null if no terminal matches there */
    internal fun leafAt(sentence: Sentence, position: Int): CompleteTreeDataNode? {
        if (sentence !== _leavesSentence) {
            _leaves.clear()
            _leavesSentence = sentence
        }
        val l = _leaves[position] ?: scanAt(sentence, position).also { _leaves[position] = it }
        return if (l === LEAF_NONE) null else l
    }

    override fun findOrTryCreateLeaf(sentence: Sentence, position: Int, terminalRule: Rule): CompleteTreeDataNode? {
        // cached leaves belong to one sentence; reset() is not used to clear them
        // because the skip parser shares this scanner and resets it at every skip parse
        if (sentence !== _leavesSentence) {
            _leaves.clear()
            _leavesSentence = sentence
        }
        val l = _leaves[position]
        val res = when {
            terminalRule.isEmptyTerminal -> CompleteTreeDataNode(RuntimeRuleSet.EMPTY, position, position, position, RulePosition.OPTION_NONE,emptyList())
            terminalRule.isEmptyListTerminal -> CompleteTreeDataNode(RuntimeRuleSet.EMPTY_LIST, position, position, position, RulePosition.OPTION_NONE,emptyList())
            null == l -> {
                val lf = scanAt(sentence, position)
                _leaves[position] = lf
                if (LEAF_NONE == lf) null else lf
            }

            LEAF_NONE == l -> null
            else -> l
        }
        return if (res?.rule == terminalRule) {
            res
        } else {
//            val len = res?.nextInputPosition?.let { it - position } ?: 1
//            issues.error(sentence.locationFor(position, len), null, "Expecting ${terminalRule.tag} bu got ${res?.rule?.tag}", data = terminalRule)
            null
        }
    }

    private val _leaves = mutableMapOf<Int, CompleteTreeDataNode>()
    private var _leavesSentence: Sentence? = null

    /** Used when streaming, to keep memory flat: forget scanned leaves before [position]. They are re-scanned if asked for again. */
    internal fun dropLeavesBefore(position: Int) {
        this._leaves.keys.removeAll { it < position }
    }

    private fun scanAt(sentence: Sentence, position: Int): CompleteTreeDataNode {
        // the first longest match (as maxWithOrNull over the matches in terminal order), creating only its leaf
        var best: Rule? = null
        var bestLength = 0
        for (t in validTerminals) {
            val matchLength = ((t as RuntimeRule).rhs as RuntimeRuleRhsTerminal).matchable!!.matchedLength(sentence, position)
            if (matchLength > 0 && (null == best || compareMatches(best.isPattern, bestLength, t.isPattern, matchLength) < 0)) {
                best = t
                bestLength = matchLength
            }
        }
        return when (best) {
            null -> LEAF_NONE
            else -> {
                val nip = position + bestLength
                CompleteTreeDataNode(best, position, nip, nip, RulePosition.OPTION_NONE, emptyList())
            }
        }
    }

}