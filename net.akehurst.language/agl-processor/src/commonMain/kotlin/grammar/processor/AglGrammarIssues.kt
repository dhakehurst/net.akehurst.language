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

package net.akehurst.language.grammar.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in a grammar (codes GRM-nnn), each with its hint.
 * Each code is explained in 5_Documentation/issues/grammar.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object AglGrammarIssues {
    /** No ContextFromGrammarRegistry was given, so references to other grammars are not resolved. */
    val GRM_001_NO_CONTEXT = LanguageIssueDefinition("GRM-001", "Give a ContextFromGrammarRegistry as the sentence context of the semantic analysis options.")

    /** A grammar named by 'extends' or an embedded rule is not found. */
    val GRM_002_GRAMMAR_NOT_FOUND = LanguageIssueDefinition("GRM-002", "Check the qualified name, and that the grammar is in the same text or in the grammar registry given as context.")

    /** The value of the option '#scanner' is not a scanner kind. */
    val GRM_003_SCANNER_OPTION = LanguageIssueDefinition("GRM-003", "Use '#scanner: OnDemand' or '#scanner: Classic'.")

    /** The value of the option '#regexEngine' is not a regex engine kind. */
    val GRM_004_REGEX_ENGINE_OPTION = LanguageIssueDefinition("GRM-004", "Use '#regexEngine: PLATFORM' or '#regexEngine: AGL'.")

    /** A leaf rule is a choice with an alternative that can match texts of different lengths, so the first alternative that matches wins. */
    val GRM_005_LEAF_CHOICE_FIRST_MATCH = LanguageIssueDefinition("GRM-005", "Put the alternatives that can match more text first, or write the choice as one pattern.")

    /** A leaf rule can match the empty text, which a scanner never gives as a token. */
    val GRM_006_LEAF_MATCHES_EMPTY = LanguageIssueDefinition("GRM-006", "Make the leaf match non-empty text and make its use optional instead.")

    /** A pattern can match the empty text, which a scanner never gives as a token. */
    val GRM_007_PATTERN_MATCHES_EMPTY = LanguageIssueDefinition("GRM-007", "Make the pattern match non-empty text and make its use optional instead.")

    /** An item after a list can never match, because the greedy list before it matches everything the item can. */
    val GRM_008_UNREACHABLE_AFTER_LIST = LanguageIssueDefinition("GRM-008", "Change the list item so that it cannot match what the following item matches, or give the list a maximum.")

    /**
     * Withdrawn, no longer raised: a separated list with no maximum whose item and separator can both be empty is fully supported
     * (an empty item and separator next to each other only where the minimum needs them). The number is not reused.
     */
    val GRM_009_SEPARATED_LIST_INFINITE_TREES = LanguageIssueDefinition("GRM-009", "Make the item or the separator match non-empty text, or give the list a maximum.")

    /**
     * Withdrawn, no longer raised: a list with no maximum whose item can be empty is fully supported
     * (an item may be empty only where the minimum needs it). The number is not reused.
     */
    val GRM_010_LIST_INFINITE_TREES = LanguageIssueDefinition("GRM-010", "Make the item match non-empty text, or give the list a maximum.")

    /** A rule derives itself through rules of one item each, without consuming input: infinitely many trees. */
    val GRM_011_UNIT_CYCLE = LanguageIssueDefinition("GRM-011", "Break the cycle: change one of its rules so that it consumes input or is not a single item.")

    /** A rule can never match any text, every way to match it needs a rule that never finishes. */
    val GRM_012_RULE_NEVER_MATCHES = LanguageIssueDefinition("GRM-012", "Add an alternative that does not need the rule itself, so that the recursion can end.")

    /** A rule is not used by any other rule of the grammar. */
    val GRM_013_RULE_NOT_USED = LanguageIssueDefinition("GRM-013", null)

    /** A rule is marked 'override', but no extended grammar has a rule with its name. */
    val GRM_014_OVERRIDE_NOTHING = LanguageIssueDefinition("GRM-014", "Remove 'override', or check that the grammar extends the grammar that defines the rule.")

    /** More than one rule has the same name. */
    val GRM_015_DUPLICATE_RULE = LanguageIssueDefinition("GRM-015", "Rename one of the rules; to replace an inherited rule, mark it 'override'.")

    /** A list has a maximum of 0. */
    val GRM_016_LIST_MAX_ZERO = LanguageIssueDefinition("GRM-016", "Give the list a maximum of 1 or more, or remove the list.")

    /** A non-terminal names a rule that is not found in the grammar or the grammars it extends. */
    val GRM_017_RULE_NOT_FOUND = LanguageIssueDefinition("GRM-017", "Check the spelling, or define the rule.")

    /** A pattern is not a valid regular expression. */
    val GRM_018_INVALID_PATTERN = LanguageIssueDefinition("GRM-018", "Patterns use the syntax of Kotlin regular expressions; escape characters such as '(' or '[' that are meant literally.")

    /** A terminal after 'on' in a preference rule is not used in the grammar. */
    val GRM_019_PREFERENCE_TERMINAL_NOT_USED = LanguageIssueDefinition("GRM-019", "Use a terminal that the competing alternatives contain.")

    /** A rule after 'on' in a preference rule is not found, or is not a leaf rule. */
    val GRM_020_PREFERENCE_ON_RULE = LanguageIssueDefinition("GRM-020", "After 'on' use terminals, or leaf rules of the grammar.")

    /** A preference rule names an alternative (a rule) that is not found. */
    val GRM_021_PREFERENCE_RULE_NOT_FOUND = LanguageIssueDefinition("GRM-021", "Check the spelling of the alternative.")

    /** A preference line has the wrong option indicator for the kind of its rule. */
    val GRM_022_PREFERENCE_OPTION_INDICATOR = LanguageIssueDefinition("GRM-022", "A choice rule needs a choice number, a list rule needs ITEM or EMPTY, any other rule none.")

    /** Ambiguity analysis found two parse actions that compete on the same lookahead. */
    val GRM_023_AMBIGUITY = LanguageIssueDefinition("GRM-023", "If only one reading is wanted, add a preference rule or change the grammar.")

    /** The references of a leaf rule go round a cycle, so the referenced rules cannot be inlined into one regular expression. */
    val GRM_024_LEAF_REFERENCE_CYCLE = LanguageIssueDefinition("GRM-024", "Write the repetition as a list (e.g. 'a'+), or make the rule a normal (non-leaf) rule.")

    /** A namespace defines two grammars of the same name. */
    val GRM_025_DUPLICATE_GRAMMAR = LanguageIssueDefinition("GRM-025", "Rename one of them, or remove the duplicate.")

    /**
     * A preference option names more than two rules in its spine (`a <- b <- c`).
     * The formal definition covers a spine of the alternative and, optionally, the rule it is directly in; longer spines are future work.
     */
    val GRM_026_PREFERENCE_SPINE_TOO_LONG = LanguageIssueDefinition("GRM-026", "Name the alternative, and at most the one rule it is directly in (e.g. `infix <- prefix`).")

    /**
     * An embedded rule leads back, at the same position (without reading any text), to the rule that embeds it.
     * The formal definition does not cover such a cycle through an embedding (future work), and the parser cannot build it.
     */
    val GRM_027_EMBEDDING_CYCLE = LanguageIssueDefinition("GRM-027", "Make the embedded rule read some text before it leads back, or refer to the rule without embedding it.")

    /**
     * A rule (with option) is named with other lines (other operator sets) in another preference block.
     * The formal definition (consistent blocks) needs the same lines in every block, or a sentence could lose all its trees.
     */
    val GRM_042_PREFERENCE_LINES_DIFFER = LanguageIssueDefinition("GRM-042", "Name the rule with the same lines (the same operators after 'on') in every preference block that names it.")

    /**
     * A rule that has a preference line with a spine (`A <- B`) has another line, or a spine with another parent.
     * A spine only switches pairs off; with a second line the rank of a node could change when the tree is rotated.
     */
    val GRM_043_PREFERENCE_SPINE_WITH_OTHER_LINE = LanguageIssueDefinition("GRM-043", "Give the alternative of a spine line no other line, and the same parent everywhere (`A <- B` with `A <- C` is fine, `A <- B` with `D <- B` or with `B` is not).")

    /** A preference line has another associativity in another preference block. */
    val GRM_044_PREFERENCE_ASSOCIATIVITY_DIFFERS = LanguageIssueDefinition("GRM-044", "Give the line the same associativity in every preference block that names it.")

    /** The orders of the preference blocks, taken together, form a cycle: one line binds tighter than another in one block and looser in another. */
    val GRM_045_PREFERENCE_ORDER_CYCLE = LanguageIssueDefinition("GRM-045", "Order these lines the same way in every preference block that names them.")

    /** A preference line is never part of a pair of nodes that the block can compare, so it has no effect. */
    val GRM_046_PREFERENCE_LINE_NO_EFFECT = LanguageIssueDefinition("GRM-046", "Remove the line, or put it in the block of a rule that the alternative can be an operand of.")
}
