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
package net.akehurst.language.format.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in a format definition (codes FMT-nnn), each with its hint.
 * An issue found in the expression of a format rule keeps the code and hint of that expression issue.
 * Each code is explained in 5_Documentation/issues/format.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object AglFormatIssues {
    /** The format definition is analysed with no sentence context, so the grammar and types are not known. */
    val FMT_001_NO_CONTEXT = LanguageIssueDefinition("FMT-001", "Give a sentence context in the semantic analysis options, e.g. contextFromGrammar(grammarDomain).")

    /** A parameter of a format set is declared more than once. */
    val FMT_002_DUPLICATE_PARAMETER = LanguageIssueDefinition("FMT-002", "Give each parameter a different name.")

    /** A parameter of a format set has a default value. */
    val FMT_003_PARAMETER_DEFAULT_VALUE = LanguageIssueDefinition("FMT-003", "Remove the default value: the caller gives the value of each parameter when formatting.")

    /** The type of a parameter of a format set is not found. */
    val FMT_004_PARAMETER_TYPE_NOT_FOUND = LanguageIssueDefinition("FMT-004", "Check the spelling of the type, or use its qualified name.")

    /** A format set extends or uses (via) another that needs a parameter it does not declare. */
    val FMT_005_NEEDED_PARAMETER_MISSING = LanguageIssueDefinition("FMT-005", "Declare the parameter, with the same name, in this format set too.")

    /** A format set extends or uses (via) another whose parameter has a type that this format set's parameter does not conform to. */
    val FMT_006_NEEDED_PARAMETER_TYPE = LanguageIssueDefinition("FMT-006", "Give the parameter a type that conforms to the type the other format set declares.")

    /** The type of a format rule is not found in the types of the language. */
    val FMT_007_RULE_TYPE_NOT_FOUND = LanguageIssueDefinition("FMT-007", "Check the spelling of the type, or use its qualified name.")

    /** Two rules of a format set both match some types, and neither is more specific. */
    val FMT_008_AMBIGUOUS_RULES = LanguageIssueDefinition("FMT-008", "Add a rule for each of these types to choose.")

    /** The format set to extend is not found. */
    val FMT_009_FORMAT_SET_NOT_FOUND = LanguageIssueDefinition("FMT-009", "Check the spelling of the format set, or use its qualified name.")

    /** A format set extends itself, directly or through others. */
    val FMT_010_EXTENDS_ITSELF = LanguageIssueDefinition("FMT-010", "Remove one of the 'extends' that make the cycle.")

    /** A namespace defines two format sets of the same name. */
    val FMT_011_DUPLICATE_FORMAT_SET = LanguageIssueDefinition("FMT-011", "Rename one of them, or merge them.")

    /** A sentence is formatted, but the format definition of the language has errors. */
    val FMT_012_DEFINITION_HAS_ERRORS = LanguageIssueDefinition("FMT-012", "Correct the errors of the format definition first.")

    // the issues found when formatting are given codes with those of the expressions they share (FMT-1nn)
}
