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
package net.akehurst.language.parsermessages

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found when a sentence is parsed (codes PRS-nnn), each with its hint.
 * Each code is explained in 5_Documentation/issues/parser.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object ParserIssues {
    /**
     * The sentence does not match the grammar. The static hint is null:
     * when error recovery finds a repair, the issue's hint gives it ("Possible fix: ...").
     */
    val PRS_001_PARSE_FAILED = LanguageIssueDefinition("PRS-001", null)

    /** Error recovery stopped after the maximum number of repairs; later errors are not reported. */
    val PRS_002_RECOVERY_STOPPED = LanguageIssueDefinition("PRS-002", "Correct the errors reported so far, then parse again.")

    /** The goal rule given in the parse options is not a rule of the grammar. */
    val PRS_003_GOAL_RULE_NOT_FOUND = LanguageIssueDefinition("PRS-003", "Check the goal rule name given in the parse options.")

    /** The parser made too many steps without reading more of the sentence, and stopped. */
    val PRS_004_PARSER_WONT_STOP = LanguageIssueDefinition("PRS-004", null)

    /** The parse was stopped on request (e.g. by the parse options' interrupt). */
    val PRS_005_TERMINATED = LanguageIssueDefinition("PRS-005", null)

    /** With grammar ambiguity reporting on, more than one parse action is possible at a position. */
    val PRS_006_AMBIGUITY = LanguageIssueDefinition("PRS-006", "If only one reading is wanted, add a preference rule or change the grammar.")

    /** Streaming holds back text, because more than one parse of it is still possible. */
    val PRS_007_STREAM_HELD_BACK = LanguageIssueDefinition("PRS-007", "A preference rule or a priority choice in the grammar lets the parser decide sooner.")

    /** Streaming stopped, because part of the sentence can be parsed in more than one way. */
    val PRS_008_STREAM_AMBIGUITY = LanguageIssueDefinition("PRS-008", "Add a preference rule or a priority choice to the grammar to remove the ambiguity.")
}
