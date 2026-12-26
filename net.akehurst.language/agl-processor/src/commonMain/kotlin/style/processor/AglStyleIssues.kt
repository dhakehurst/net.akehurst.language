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
package net.akehurst.language.style.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in a style definition (codes STY-nnn), each with its hint.
 * Each code is explained in 5_Documentation/issues/style.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object AglStyleIssues {
    /** A namespace defines two style sets of the same name; the first is kept. */
    val STY_001_DUPLICATE_STYLE_SET = LanguageIssueDefinition("STY-001", "Rename one of them, or merge them.")

    /** A style name is declared more than once in one rule; the last value is used. */
    val STY_002_DUPLICATE_DECLARATION = LanguageIssueDefinition("STY-002", "Keep only one declaration of the style in the rule.")

    /** A style set is named after no grammar of the language, and no style set extends it, so its rules are not used. */
    val STY_003_NOT_NAMED_AFTER_GRAMMAR = LanguageIssueDefinition("STY-003", "Give the style set the namespace and name of the grammar it styles.")

    /** A style set extends itself, directly or through others. */
    val STY_004_EXTENDS_ITSELF = LanguageIssueDefinition("STY-004", "Remove one of the 'extends' that make the cycle.")

    /** The style set that a style set extends is not found. */
    val STY_005_STYLE_SET_NOT_FOUND = LanguageIssueDefinition("STY-005", "Check the spelling, or import the namespace of the style set.")

    /** The pattern of a meta rule is not a valid regular expression. */
    val STY_006_INVALID_META_PATTERN = LanguageIssueDefinition("STY-006", "Correct the regular expression (Kotlin Regex syntax).")

    /** The pattern of a meta rule matches no terminal of the grammar. */
    val STY_007_META_PATTERN_MATCHES_NOTHING = LanguageIssueDefinition("STY-007", "The pattern is matched against each terminal as written in the grammar, quotes included.")

    /** The type named by a semantic selector is not found. */
    val STY_008_TYPE_NOT_FOUND = LanguageIssueDefinition("STY-008", "Check the spelling, or add the namespace of the type with 'import-types'.")

    /** A literal or pattern selector is not a terminal of the grammar. */
    val STY_009_TERMINAL_NOT_FOUND = LanguageIssueDefinition("STY-009", "Write the literal or pattern exactly as in the grammar.")

    /** A rule selector names no rule of the grammar. */
    val STY_010_RULE_NOT_FOUND = LanguageIssueDefinition("STY-010", "Check the spelling of the rule name.")
}
