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

    // ---- formatting (an issue of an expression in a format rule keeps its EXP code) ----

    /** More than one format rule matches the type of an element, none more specific than the others. */
    val FMT_101_AMBIGUOUS_RULE = LanguageIssueDefinition("FMT-101", "Add a rule for the element's own type, or remove one of the rules.")

    /** The format set asked for is not found. */
    val FMT_102_FORMAT_SET_NOT_FOUND = LanguageIssueDefinition("FMT-102", "Check the name of the format set given to the formatter.")

    /** No value is given for a parameter of the format set; \$nothing is used. */
    val FMT_103_NO_PARAMETER_VALUE = LanguageIssueDefinition("FMT-103", "Give a value for the parameter when formatting.")

    /** The value given for a parameter of the format set is not of the parameter's type. */
    val FMT_104_PARAMETER_VALUE_TYPE = LanguageIssueDefinition("FMT-104", null)

    /** The option '#output' is not a literal String. */
    val FMT_105_OUTPUT_NOT_LITERAL = LanguageIssueDefinition("FMT-105", "Write the option's value as a literal String.")

    /** The type named in the option '#output' is not found. */
    val FMT_106_OUTPUT_TYPE_NOT_FOUND = LanguageIssueDefinition("FMT-106", null)

    /** The output directive of the option '#output' cannot be processed (its own issues follow). */
    val FMT_107_OUTPUT_DIRECTIVE = LanguageIssueDefinition("FMT-107", null)

    /** Two '#output' options name the same output. */
    val FMT_108_DUPLICATE_OUTPUT = LanguageIssueDefinition("FMT-108", "Give each output its own name.")

    /** No format rule for the type of an element; it is formatted by default. */
    val FMT_109_NO_RULE = LanguageIssueDefinition("FMT-109", null)

    /** An expression in a template gives null. */
    val FMT_110_EXPRESSION_NULL = LanguageIssueDefinition("FMT-110", null)

    /** An expression in a template gives a value that is not a String. */
    val FMT_111_EXPRESSION_NOT_STRING = LanguageIssueDefinition("FMT-111", null)

    /** A template loop over a value that is not a collection. */
    val FMT_112_NOT_A_COLLECTION = LanguageIssueDefinition("FMT-112", null)

    /** A 'when' condition in a template whose value is not a Boolean. */
    val FMT_113_CONDITION_NOT_BOOLEAN = LanguageIssueDefinition("FMT-113", null)

    /** A function called in a template is not found. */
    val FMT_114_FUNCTION_NOT_FOUND = LanguageIssueDefinition("FMT-114", null)

    /** A function called in a template cannot be executed. */
    val FMT_115_FUNCTION_FAILED = LanguageIssueDefinition("FMT-115", null)
}
