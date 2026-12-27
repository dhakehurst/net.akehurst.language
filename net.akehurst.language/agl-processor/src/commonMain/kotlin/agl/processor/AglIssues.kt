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
package net.akehurst.language.agl.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * Issues of agl itself, that belong to no DSL: building processors, loading languages from folders, running a processor,
 * and what the syntax analysis of every DSL has in common. Documented in 5_Documentation/issues/agl.md.
 */
object AglIssues {
    // --- loading languages from folders (Agl.registerLanguages) ---

    /** A file of a language folder cannot be read. */
    val AGL_001_FILE_NOT_READ = LanguageIssueDefinition("AGL-001", "Check that the file exists and can be read.")

    /** A language folder has no grammar file. */
    val AGL_002_NO_GRAMMAR_FILE = LanguageIssueDefinition("AGL-002", "Add a grammar file ('.agl-grm') to the folder.")

    /** The options file of a language folder gives an option that is not known. */
    val AGL_003_UNKNOWN_OPTION = LanguageIssueDefinition("AGL-003", "Check the spelling: the known options are listed in the message.")

    /** An option in the options file of a language folder has no value. */
    val AGL_004_OPTION_NO_VALUE = LanguageIssueDefinition("AGL-004", "Write the value after the ':', e.g. 'grammar: Shapes'.")

    /** An option is given more than once in the options file of a language folder. */
    val AGL_005_OPTION_REPEATED = LanguageIssueDefinition("AGL-005", "Keep one line for each option.")

    /** A grammar of a language folder has the qualified name of a grammar already in the registry. */
    val AGL_006_GRAMMAR_IN_REGISTRY = LanguageIssueDefinition("AGL-006", "Give the grammar another name or namespace.")

    /** Two files of the language folders define a grammar with the same qualified name. */
    val AGL_007_GRAMMAR_DEFINED_TWICE = LanguageIssueDefinition("AGL-007", "Remove one of them, or give one another name or namespace.")

    /** Two of the files that a language is built from define a definition with the same qualified name. */
    val AGL_008_DEFINED_IN_TWO_FILES = LanguageIssueDefinition("AGL-008", "Remove one of them, or give one another name or namespace.")

    /** The language of a folder has the identity of a language already in the registry. */
    val AGL_009_LANGUAGE_IN_REGISTRY = LanguageIssueDefinition("AGL-009", "Give the language another identity with the option 'identity' in the options file.")

    /** The option 'grammar' names a grammar that the folder does not have. */
    val AGL_010_GRAMMAR_OPTION_NOT_FOUND = LanguageIssueDefinition("AGL-010", "Use the name or qualified name of a grammar in the folder's grammar files.")

    /** The target grammar of a language folder is not known: not exactly one grammar of the folder is unused by the others. */
    val AGL_011_TARGET_GRAMMAR_UNKNOWN = LanguageIssueDefinition("AGL-011", "Give the target grammar with the option 'grammar' in the options file.")

    /** The languages of some folders use each other. */
    val AGL_012_FOLDER_CYCLE = LanguageIssueDefinition("AGL-012", "Move what they share into a language that both use, so that none uses itself.")

    /** A language is not built, because a language it uses has errors. */
    val AGL_013_DEPENDENCY_FAILED = LanguageIssueDefinition("AGL-013", "Fix the errors of the languages named in the message first.")

    /** No processor can be built for the language of a folder; the issues before it say why. */
    val AGL_014_NO_PROCESSOR_FOR_FOLDER = LanguageIssueDefinition("AGL-014", "Fix the issues of the definition files reported with it.")

    // --- building and using processors (Agl) ---

    /** Building a processor from a grammar definition failed with an exception. */
    val AGL_020_PROCESSOR_NOT_CREATED = LanguageIssueDefinition("AGL-020", null)

    /** Formatting is asked for, but the format definition has no format set. */
    val AGL_021_NO_FORMAT_SET = LanguageIssueDefinition("AGL-021", "Add a format set to the format definition.")

    /** The m2m transform asked for is not in the transform definition. */
    val AGL_022_TRANSFORM_NOT_FOUND = LanguageIssueDefinition("AGL-022", "Check the spelling, or use the transform's qualified name.")

    /** The m2m transform text defines no transform. */
    val AGL_023_NO_TRANSFORM_IN_TEXT = LanguageIssueDefinition("AGL-023", "Check that the text has a namespace with a transform in it.")

    // --- running a processor (LanguageProcessor) ---

    /** The asm-transform definition of a processor gives no asm-transform. */
    val AGL_030_NO_ASM_TRANSFORM = LanguageIssueDefinition("AGL-030", "Check that the asm-transform definition has a namespace with a transform in it.")

    /** Streaming syntax analysis is asked for with a syntax analyser that does not use asm-transform rules (warning). */
    val AGL_031_STREAMING_NOT_SUPPORTED = LanguageIssueDefinition("AGL-031", "Use the default syntax analyser, built from an asm-transform, or turn streaming off.")

    /** The processor has no syntax analyser. */
    val AGL_032_NO_SYNTAX_ANALYSER = LanguageIssueDefinition("AGL-032", "Configure a syntax analyser, or an asm-transform from which one is built.")

    /** The streaming syntax analyser gave no result (information). */
    val AGL_033_NO_STREAMING_RESULT = LanguageIssueDefinition("AGL-033", null)

    /** The processor has no semantic analyser, so semantic analysis is skipped (information). */
    val AGL_034_NO_SEMANTIC_ANALYSER = LanguageIssueDefinition("AGL-034", null)

    /** The syntax analyser gave no ASM, so semantic analysis is skipped (information). */
    val AGL_035_NO_ASM = LanguageIssueDefinition("AGL-035", null)

    /** Semantic analysis is switched off in the options (information). */
    val AGL_036_SEMANTIC_ANALYSIS_OFF = LanguageIssueDefinition("AGL-036", null)

    // --- syntax analysis common to all DSLs ---

    /** An option is given again, for the same element, with a different value. */
    val AGL_040_OPTION_CONFLICT = LanguageIssueDefinition("AGL-040", "Give the option once, or with the same value.")

    /** The options of an element cannot be combined. */
    val AGL_041_OPTIONS_NOT_COMBINED = LanguageIssueDefinition("AGL-041", "Give all the options of the element in one place.")

    /** A namespace defines two definitions with the same name, in a DSL that has no code of its own for this. */
    val AGL_042_DUPLICATE_DEFINITION = LanguageIssueDefinition("AGL-042", "Rename one of them, or remove one.")
}
