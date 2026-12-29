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

package net.akehurst.language.agl.runtime.structure

import net.akehurst.language.parser.api.Rule
import net.akehurst.language.parser.api.RulePosition

/**
 * identified by: (runtimeRuleSetNumber, number, optionIndex)
 */
class RuntimeRule(
    override val ruleSetNumber: Int,
    override val number: Int,
    val name: String?,
    override val isSkip: Boolean,
    override val isPseudo: Boolean
) : Rule {

    private lateinit var _rhs: RuntimeRuleRhs
    fun setRhs(value: RuntimeRuleRhs) {
        this._rhs = value
    }

    val rhs get() = this._rhs

    internal val hasRhs: Boolean get() = this::_rhs.isInitialized

    /** set by the RuntimeRuleSet that holds the rule; computed on first use, when the rules of all grammars are complete */
    internal var productivity: RuntimeRuleSet.Productivity? = null

    /**
     * false when the rule derives no string of terminals (it can never match any text, GRM-012).
     * The formal definition removes such rules, and the options that use them, before the parser and its automaton are built (W17b),
     * so the rule positions at start leave them out: they give no transitions, expected terminals, recovery or completion.
     */
    internal val isProductive: Boolean get() = productivity?.isProductive(this) ?: true

    /** indices of the options of a choice that use a rule that is not productive (see isProductive) */
    internal val nonProductiveOptions: Set<Int> get() = productivity?.nonProductiveOptions(this) ?: emptySet()

    /** set by the rule set (see [RuntimeRuleSet.SameSpanCycles]) */
    internal var sameSpanCycles: RuntimeRuleSet.SameSpanCycles? = null

    /** true if a node of this rule can lie on a same-span cycle of a forest (formal definition Def treeorder, F4) */
    internal val isOnSameSpanCycle: Boolean get() = sameSpanCycles?.contains(this) ?: false

    /** set by the rule set (see [RuntimeRuleSet.SelfNestPaths]) */
    internal var selfNestPaths: RuntimeRuleSet.SelfNestPaths? = null

    /** the lists L for which this rule is on a path from the item of L down to L (it has versions under L's items), null if none */
    internal val pathLists: Set<RuntimeRule>? get() = selfNestPaths?.pathListsOf(this)

    /** true for a list whose items have versions (self-nested or not, formal definition Def treeorder 1 (a)) */
    internal val listHasVersions: Boolean get() = selfNestPaths?.hasVersions(this) ?: false

    /** true if a rule of the rule set of this rule can lie on a same-span cycle */
    internal val ruleSetHasSameSpanCycles: Boolean get() = sameSpanCycles?.isEmpty?.not() ?: false

    //TODO: needs properties- maybe:
    // isUnnamedLiteral - so we can eliminate from AsmSimple
    // isGenerated - also w.r.t. AsmSimple so we know if we should try and get a property name from the elements
    // not sure if I really want to add the data to this class as only used for AsmSimple not runtime use?

    val isExplicitlyNamed: Boolean get() = this.name != null
    override val tag: String
        get() =
            this.name
                ?: if (this.isTerminal) {
                    (this.rhs as RuntimeRuleRhsTerminal).toString() //TODO: a bit unsafe to use toString here!
                } else {
                    error("Internal Error: no tag")
                }

    override val isGoal get() = this.rhs is RuntimeRuleRhsGoal
    override val isEndOfText: Boolean get() = this == RuntimeRuleSet.END_OF_TEXT
    override val isEmptyTerminal get() = this.rhs is RuntimeRuleRhsEmpty
    override val isEmptyListTerminal get() = this.rhs is RuntimeRuleRhsEmptyList
    override val isEmbedded get() = this.rhs is RuntimeRuleRhsEmbedded
    override val isPattern get() = this.rhs is RuntimeRuleRhsPattern
    override val isLiteral get() = this.rhs is RuntimeRuleRhsLiteral

    /**
     * Empty, Literal, Pattern, Embedded
     */
    override val isTerminal
        get() = when (this.rhs) {
            is RuntimeRuleRhsNonTerminal -> false
            is RuntimeRuleRhsEmpty -> true
            is RuntimeRuleRhsEmptyList -> true
            is RuntimeRuleRhsLiteral -> true
            is RuntimeRuleRhsPattern -> true
            is RuntimeRuleRhsEmbedded -> true
            is RuntimeRuleRhsCommonTerminal -> true
        }

    /**
     * Goal, Concatenation, ListSimple, ListSeparated
     */
    val isNonTerminal
        get() = when (this.rhs) {
            is RuntimeRuleRhsTerminal -> false
            is RuntimeRuleRhsGoal -> true
            is RuntimeRuleRhsConcatenation -> true
            is RuntimeRuleRhsChoice -> true
            is RuntimeRuleRhsOptional -> true
            is RuntimeRuleRhsList -> true
        }

    override val isChoice get() = this.rhs is RuntimeRuleRhsChoice
    override val isChoiceAmbiguous get() = this.isChoice && (this.rhs as RuntimeRuleRhsChoice).choiceKind == RuntimeRuleChoiceKind.AMBIGUOUS
    override val isOptional: Boolean get() = this.rhs is RuntimeRuleRhsOptional
    override val isListOptional: Boolean get() = this.rhs is RuntimeRuleRhsList && 0 == (this.rhs as RuntimeRuleRhsList).min
    override val isList get() = this.rhs is RuntimeRuleRhsList
    override val isListSimple: Boolean get() = this.rhs is RuntimeRuleRhsListSimple
    override val isListSeparated: Boolean get() = this.rhs is RuntimeRuleRhsListSeparated

//    @Deprecated("use 'rhs is'")
//    val kind
//        get() = when {
//            isEmbedded -> RuntimeRuleKind.EMBEDDED
//            isGoal -> RuntimeRuleKind.GOAL
//            isTerminal -> RuntimeRuleKind.TERMINAL
//            isNonTerminal -> RuntimeRuleKind.NON_TERMINAL
//            else -> error("Internal Error")
//        }

    //val ruleThatIsEmpty: RuntimeRule get() = (this.rhs as RuntimeRuleRhsEmpty).ruleThatIsEmpty

    internal val asTerminalRulePosition by lazy { RulePositionRuntime(this, RulePosition.OPTION_NONE, RulePosition.END_OF_RULE) }

    //used in automaton build
    internal val rulePositions: Set<RulePositionRuntime> get() = rulePositionsAtStart + rulePositionsNotAtStart

    internal val rulePositionsNotAtStart: Set<RulePositionRuntime> get() = rhs.rulePositionsNotAtStart

    internal val rulePositionsAtStart get() = rhs.rulePositionsAtStart

    override val rhsItems get() = this.rhs.rhsItems

    override val unescapedTerminalValue: String
        get() = when (rhs) {
            is RuntimeRuleRhsLiteral -> (rhs as RuntimeRuleRhsLiteral).literalUnescaped.value
            is RuntimeRuleRhsPattern -> (rhs as RuntimeRuleRhsPattern).patternUnescaped.value
            else -> error("'unescapedTerminalValue' is only valid for Literals and Patterns")
        }

    //val rhsItems get() = this.rulePositions.flatMap { it.items }.toSet()

    val asString: String
        get() {
            val ps = if (isPseudo) "pseudo " else ""
            return when {
                isTerminal -> if (tag == rhs.asString) tag else "$tag(${rhs.asString})"
                isNonTerminal -> "$ps$tag = ${rhs.asString}"
                else -> error("All rules should be either Terminal or NonTerminal")
            }
        }

    // --- Any ---
    private val _hashCode = arrayOf(this.ruleSetNumber, this.number).contentHashCode()
    override fun hashCode(): Int = _hashCode
    override fun equals(other: Any?): Boolean = when {
        other !is RuntimeRule -> false
        this.ruleSetNumber != other.ruleSetNumber -> false
        this.number != other.number -> false
        // every user goal rule has its own goal rule (all numbered GOAL_RULE_NUMBER); they are different rules, so the goal states of
        // different goal rules of a rule set are different states of its shared automaton (Lemma 'Locality of the automaton')
        RuntimeRuleSet.GOAL_RULE_NUMBER == this.number -> (this.rhs as? RuntimeRuleRhsGoal)?.userGoalRuleItem == (other.rhs as? RuntimeRuleRhsGoal)?.userGoalRuleItem
        else -> true
    }

    override fun toString(): String = when {
        isTerminal -> if (tag == rhs.toString()) tag else "$tag($rhs)"
        isNonTerminal -> "$tag = $rhs"
        else -> error("All rules should be either Terminal or NonTerminal")
    }
}
