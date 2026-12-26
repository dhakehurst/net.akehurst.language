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

package net.akehurst.language.issues.api

import net.akehurst.kotlinx.issues.api.Issue
import net.akehurst.kotlinx.issues.api.IssueCode
import net.akehurst.kotlinx.issues.api.IssueKind
import net.akehurst.language.sentence.api.InputLocation

/** the kinds of issue are those of kotlinx [IssueKind] (ERROR, WARNING, INFORMATION), so that a [LanguageIssue] is a kotlinx [Issue] */
typealias LanguageIssueKind = IssueKind

enum class LanguageProcessorPhase {
    GRAMMAR,
    SCAN, PARSE,
    SYNTAX_ANALYSIS, SEMANTIC_ANALYSIS,
    INTERPRET, GENERATE, FORMAT,
    ALL
}

/**
 * An issue found in user input (EH5), a kotlinx [Issue] that also says in which [phase] it was found.
 * [code] identifies the sort of issue and names the section of the agl docs that explains it, e.g. EXP-012;
 * [hint] is a short sentence with the known remedy. Both are null when there is none.
 */
data class LanguageIssue(
    override val kind: LanguageIssueKind,
    val phase: LanguageProcessorPhase,
    override val location: InputLocation?,
    override val code: IssueCode?,
    override val message: String,
    override val hint: String? = null,
    override val data: Any? = null //Set<String> for PARSE
) : Issue<InputLocation> {
    // An exception held as data (e.g. the cause of a failed evaluation) is compared by its class and message, not by the instance,
    // so the same failure raised by evaluating the same expression again is an identical issue (David 22 Dec 2026)
    override fun equals(other: Any?): Boolean = when {
        this === other -> true
        other !is LanguageIssue -> false
        else -> kind == other.kind && phase == other.phase && location == other.location && code == other.code && message == other.message && hint == other.hint && dataEquals(data, other.data)
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + phase.hashCode()
        result = 31 * result + (location?.hashCode() ?: 0)
        result = 31 * result + (code?.hashCode() ?: 0)
        result = 31 * result + message.hashCode()
        result = 31 * result + (hint?.hashCode() ?: 0)
        result = 31 * result + dataHashCode(data)
        return result
    }

    private companion object {
        fun dataEquals(a: Any?, b: Any?): Boolean = when {
            a is Throwable && b is Throwable -> a::class == b::class && a.message == b.message
            else -> a == b
        }

        fun dataHashCode(d: Any?): Int = when (d) {
            null -> 0
            is Throwable -> 31 * d::class.hashCode() + (d.message?.hashCode() ?: 0)
            else -> d.hashCode()
        }
    }
}

/**
 * One sort of issue: its stable [code] (e.g. EXP-012), which names the section of the agl docs that explains it,
 * and the [hint], a short sentence with the known remedy, or null if there is none.
 * Defined once per sort of issue, so that the code and hint stay in step with their docs section
 * (raise it with e.g. IssueHolder.error(location, definition, message)).
 */
class LanguageIssueDefinition(code: String, val hint: String?) {
    val code: IssueCode = IssueCode(code)
    override fun toString(): String = code.value
}

interface IssueCollection<T : Any> : Collection<T> {
    val all: Set<T>
    val errors: List<T>
    val warnings: List<T>
    val informations: List<T>
}