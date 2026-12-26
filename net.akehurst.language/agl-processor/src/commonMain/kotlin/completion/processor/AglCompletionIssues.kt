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
package net.akehurst.language.completion.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in a completion definition (codes CMP-nnn), each with its hint.
 * An issue found in a value expression keeps the code and hint of that expression issue.
 * Each code is explained in 5_Documentation/issues/completion.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object AglCompletionIssues {
    /** The 'kind' of an item is not a literal string. */
    val CMP_001_KIND_NOT_LITERAL = LanguageIssueDefinition("CMP-001", "Write the kind as a literal in single quotes, e.g. kind := 'LITERAL'.")

    /** The 'kind' of an item is not one of the completion item kinds. */
    val CMP_002_UNKNOWN_KIND = LanguageIssueDefinition("CMP-002", "Use one of the kinds listed in the message.")

    /** An item has no 'text'. */
    val CMP_003_ITEM_WITHOUT_TEXT = LanguageIssueDefinition("CMP-003", "Give the text to insert, e.g. text := 'c1'.")

    /** An item of 'add' or 'replace' is not written as 'CompletionItem() { ... }'. */
    val CMP_004_NOT_AN_ITEM = LanguageIssueDefinition("CMP-004", "Write each item as CompletionItem() { text := '...' }.")

    /** An item or decoration sets a property that it does not have. */
    val CMP_005_UNKNOWN_PROPERTY = LanguageIssueDefinition("CMP-005", "Use only the properties listed in the message.")

    /** A literal value of an item or decoration is not a String. */
    val CMP_006_VALUE_NOT_STRING_LITERAL = LanguageIssueDefinition("CMP-006", "Write the value in single quotes.")

    /** A completion rule names a rule that is not in the grammar. */
    val CMP_007_RULE_NOT_FOUND = LanguageIssueDefinition("CMP-007", "Check the spelling of the rule name.")

    /** A completion rule names a literal that is not in the grammar. */
    val CMP_008_LITERAL_NOT_FOUND = LanguageIssueDefinition("CMP-008", "Write the literal exactly as in the grammar.")

    /** A value expression of an item or decoration does not give a String. */
    val CMP_009_VALUE_NOT_STRING = LanguageIssueDefinition("CMP-009", "Change the expression so that it gives a String.")

    /** A namespace defines two completion definitions of the same name. */
    val CMP_010_DUPLICATE_DEFINITION = LanguageIssueDefinition("CMP-010", "Rename one of them, or merge them.")
}
