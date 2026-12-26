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
package net.akehurst.language.m2mTransformTest.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in an m2m transform test (codes MTT-nnn), each with its hint.
 * Each code is explained in 5_Documentation/issues/m2m-transform-test.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object M2mTransformTestIssues {
    /** The transform test is analysed with no sentence context, so the transforms it tests are not known. */
    val MTT_001_NO_CONTEXT = LanguageIssueDefinition("MTT-001", "Give a sentence context in the semantic analysis options (e.g. contextFromM2mTransformDomain), or switch semantic analysis off.")

    /** The transform that a transform test tests is not found. */
    val MTT_002_TRANSFORM_NOT_FOUND = LanguageIssueDefinition("MTT-002", "Check the spelling of the transform, or import its namespace.")

    /** A transform test has two test cases of the same name. */
    val MTT_003_DUPLICATE_TEST_CASE = LanguageIssueDefinition("MTT-003", "Give each test case a different name.")

    /** A test case gives a domain more than once. */
    val MTT_004_DUPLICATE_DOMAIN = LanguageIssueDefinition("MTT-004", "Give each domain once.")

    /** A test case gives a domain that the transform does not have. */
    val MTT_005_NOT_A_DOMAIN = LanguageIssueDefinition("MTT-005", "Use the names of the domains of the transform.")

    /** An 'expect holds R' names no rule of the transform. */
    val MTT_006_RELATION_NOT_FOUND = LanguageIssueDefinition("MTT-006", "Check the spelling of the relation.")

    /** An 'expect holds R' names a rule that is not a relation. */
    val MTT_007_NOT_A_RELATION = LanguageIssueDefinition("MTT-007", "Name a top relation of the transform.")

    /** An 'expect holds R' names a relation that is not a top relation. */
    val MTT_008_NOT_A_TOP_RELATION = LanguageIssueDefinition("MTT-008", "Name a top relation, or make the relation 'top'.")

    /** The direction of an expectation is not a domain of the transform. */
    val MTT_009_DIRECTION_NOT_A_DOMAIN = LanguageIssueDefinition("MTT-009", "Use the name of a domain of the transform.")

    /** The target of an 'expect target' is not a domain of the transform. */
    val MTT_010_TARGET_NOT_A_DOMAIN = LanguageIssueDefinition("MTT-010", "Use the name of a domain of the transform.")

    /** A domain is given with 'domain d' and also expected with 'expect target d'. */
    val MTT_011_GIVEN_AND_TARGET = LanguageIssueDefinition("MTT-011", "Remove it from the given domains, or from the expected targets.")

    /** A target is expected more than once. */
    val MTT_012_DUPLICATE_TARGET = LanguageIssueDefinition("MTT-012", "Expect each target once.")

    /** A test case combines 'expect target' with 'expect holds' or 'expect not holds'. */
    val MTT_013_TARGET_WITH_HOLDS = LanguageIssueDefinition("MTT-013", "Write them in separate test cases.")

    /** A test case gives fewer than two domains, and no 'expect target'. */
    val MTT_014_TOO_FEW_DOMAINS = LanguageIssueDefinition("MTT-014", "Give at least two domains, or one domain and an 'expect target'.")

    /** A namespace has two transform tests of the same name. */
    val MTT_015_DUPLICATE_TRANSFORM_TEST = LanguageIssueDefinition("MTT-015", "Rename one of them, or merge them.")

    /** A simple type name in a test object is the name of types in more than one namespace (as M2M-048, with the 'import-types' of the transform under test). */
    val MTT_016_AMBIGUOUS_TYPE_NAME = LanguageIssueDefinition("MTT-016", "Write the qualified name of the type, or name only one of its namespaces with 'import-types' in the transform.")
}
