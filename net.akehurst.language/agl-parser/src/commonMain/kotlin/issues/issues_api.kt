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

import net.akehurst.language.sentence.api.InputLocation

enum class LanguageIssueKind { ERROR, WARNING, INFORMATION }

enum class LanguageProcessorPhase {
    GRAMMAR,
    SCAN, PARSE,
    SYNTAX_ANALYSIS, SEMANTIC_ANALYSIS,
    INTERPRET, GENERATE, FORMAT,
    ALL
}

data class LanguageIssue(
    val kind: LanguageIssueKind,
    val phase: LanguageProcessorPhase,
    val location: InputLocation?,
    val message: String,
    val data: Any? = null //Set<String> for PARSE
) {
    // An exception held as data (e.g. the cause of a failed evaluation) is compared by its class and message, not by the instance,
    // so the same failure raised by evaluating the same expression again is an identical issue (David 22 Dec 2026)
    override fun equals(other: Any?): Boolean = when {
        this === other -> true
        other !is LanguageIssue -> false
        else -> kind == other.kind && phase == other.phase && location == other.location && message == other.message && dataEquals(data, other.data)
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + phase.hashCode()
        result = 31 * result + (location?.hashCode() ?: 0)
        result = 31 * result + message.hashCode()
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

interface IssueCollection<T : Any> : Collection<T> {
    val all: Set<T>
    val errors: List<T>
    val warnings: List<T>
    val informations: List<T>
}