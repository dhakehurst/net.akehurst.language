/**
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.issues.ram

import net.akehurst.kotlinx.issues.api.IssueCode
import net.akehurst.language.agl.util.ReentrantLockCommon
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.sentence.api.InputLocation

operator fun IssueCollection<LanguageIssue>.plus(other: IssueCollection<LanguageIssue>): IssueHolder {
    val issues = IssueHolder(LanguageProcessorPhase.ALL)
    issues.addAllFrom(this)
    issues.addAllFrom(other)
    return issues
}

/**
 * What an [IssueHolder] held, and how many issues of each kind had been raised to it, at one point (see [IssueHolder.mark]).
 * Used to find the issues raised by an action without relying on the number of issues held (identical issues are merged).
 */
class IssueMark internal constructor(
    internal val held: Set<LanguageIssue>,
    internal val raised: IntArray
)

/**
 * A mutable set of issues, in the order first raised; an issue identical to one already held is merged with it.
 * Safe for use from several threads or coroutines at once (A6, 22 Dec 2026): every read works on a copy.
 * To find the issues an action raised, take a [mark] before it (see [hasIssuesRaisedSince], [replaceIssuesRaisedSince]);
 * the issues raised by other threads or coroutines in the meantime are included.
 */
class IssueHolder(
    private val defaultPhase: LanguageProcessorPhase = LanguageProcessorPhase.ALL,
    issues: Iterable<LanguageIssue> = emptyList()
) : IssueCollection<LanguageIssue> {

    private val _lock = ReentrantLockCommon()
    private val _issues = issues.toCollection(LinkedHashSet())

    // the number of issues of each kind raised to this holder (also those merged with one already held), never reset
    private val _raised = IntArray(LanguageIssueKind.entries.size)

    private inline fun <T> locked(crossinline block: () -> T): T = _lock.withLock { block() }

    /** a copy of the issues, in the order first raised */
    private fun snapshot(): Set<LanguageIssue> = locked { _issues.toCollection(LinkedHashSet()) }

    override val all: Set<LanguageIssue> get() = snapshot()
    override val errors: List<LanguageIssue> get() = snapshot().filter { it.kind == LanguageIssueKind.ERROR }
    override val warnings: List<LanguageIssue> get() = snapshot().filter { it.kind == LanguageIssueKind.WARNING }
    override val informations: List<LanguageIssue> get() = snapshot().filter { it.kind == LanguageIssueKind.INFORMATION }

    fun clear() {
        locked { _issues.clear() }
    }

    fun raise(kind: LanguageIssueKind, phase: LanguageProcessorPhase, location: InputLocation?, code: IssueCode?, message: String, hint: String? = null, data: Any? = null) {
        val issue = LanguageIssue(kind, phase, location, code, message, hint, data)
        locked {
            _issues.add(issue)
            _raised[kind.ordinal]++
        }
    }

    /** raises an issue in the default phase of this holder */
    fun raise(kind: LanguageIssueKind, location: InputLocation?, code: IssueCode?, message: String, hint: String? = null, data: Any? = null) =
        raise(kind, defaultPhase, location, code, message, hint, data)

    fun info(location: InputLocation?, code: IssueCode?, message: String, hint: String? = null, data: Any? = null) =
        raise(LanguageIssueKind.INFORMATION, defaultPhase, location, code, message, hint, data)

    fun warn(location: InputLocation?, code: IssueCode?, message: String, hint: String? = null, data: Any? = null) =
        raise(LanguageIssueKind.WARNING, defaultPhase, location, code, message, hint, data)

    fun error(location: InputLocation?, code: IssueCode?, message: String, hint: String? = null, data: Any? = null) =
        raise(LanguageIssueKind.ERROR, defaultPhase, location, code, message, hint, data)

    /** raises an issue of the sort [definition] (its code and hint) */
    fun raise(kind: LanguageIssueKind, phase: LanguageProcessorPhase, location: InputLocation?, definition: LanguageIssueDefinition, message: String, data: Any? = null) =
        raise(kind, phase, location, definition.code, message, definition.hint, data)

    /** raises an issue of the sort [definition] (its code and hint) in the default phase of this holder */
    fun raise(kind: LanguageIssueKind, location: InputLocation?, definition: LanguageIssueDefinition, message: String, data: Any? = null) =
        raise(kind, defaultPhase, location, definition.code, message, definition.hint, data)

    fun info(location: InputLocation?, definition: LanguageIssueDefinition, message: String, data: Any? = null) =
        raise(LanguageIssueKind.INFORMATION, location, definition, message, data)

    fun warn(location: InputLocation?, definition: LanguageIssueDefinition, message: String, data: Any? = null) =
        raise(LanguageIssueKind.WARNING, location, definition, message, data)

    fun error(location: InputLocation?, definition: LanguageIssueDefinition, message: String, data: Any? = null) =
        raise(LanguageIssueKind.ERROR, location, definition, message, data)

    fun addAll(issues: Iterable<LanguageIssue>) {
        val list = issues.toList()
        locked {
            for (issue in list) {
                _issues.add(issue)
                _raised[issue.kind.ordinal]++
            }
        }
    }

    fun addAllFrom(other: IssueCollection<LanguageIssue>) {
        this.addAll(other.all)
    }

    /** removes [issues] (those held); how many issues have been raised ([raisedCount]) is not changed */
    fun remove(issues: Collection<LanguageIssue>) {
        val set = issues.toSet()
        locked { _issues.removeAll { it in set } }
    }

    /** what this holder holds now, and how many issues of each kind have been raised to it */
    fun mark(): IssueMark = locked { IssueMark(_issues.toSet(), _raised.copyOf()) }

    /**
     * runs 'action'; if 'drop' is true for its result, the issues of kind 'kind' that 'action' raised are removed again
     * (issues that were already held before are kept)
     */
    fun <T> dropIssuesRaisedIf(kind: LanguageIssueKind, action: () -> T, drop: (result: T) -> Boolean): T {
        val before = mark()
        val result = action()
        if (drop(result)) dropIssuesRaisedSince(kind, before)
        return result
    }

    /**
     * removes the issues of kind 'kind' that are not in 'before' (issues raised since 'before' was taken from 'all').
     * For callers that cannot use 'dropIssuesRaisedIf', e.g. because the action suspends.
     */
    fun dropIssuesRaisedSince(kind: LanguageIssueKind, before: Set<LanguageIssue>) {
        locked { _issues.removeAll { it.kind == kind && it !in before } }
    }

    /**
     * how many issues of kind 'kind' have been raised to this holder, also ones merged with an issue already held.
     * A cheap way (no copy of the issues, unlike [mark]) to see whether an action raised such an issue.
     */
    fun raisedCount(kind: LanguageIssueKind): Int = locked { _raised[kind.ordinal] }

    /** true if an issue of kind 'kind' was raised since [mark] was taken, also one merged with an issue already held */
    fun hasIssuesRaisedSince(kind: LanguageIssueKind, mark: IssueMark): Boolean = locked {
        _raised[kind.ordinal] > mark.raised[kind.ordinal]
    }

    /** removes the issues of kind 'kind' held now that were not held when [mark] was taken */
    fun dropIssuesRaisedSince(kind: LanguageIssueKind, mark: IssueMark) = dropIssuesRaisedSince(kind, mark.held)

    /** the issues held now that were not held when [mark] was taken, in the order first raised */
    fun issuesRaisedSince(mark: IssueMark): List<LanguageIssue> = locked { _issues.filter { it !in mark.held } }

    /**
     * replaces each issue held now that was not held when [mark] was taken by [transform] of it, e.g. to give it a location or more context
     * (an issue the transformed one is identical to is merged with it). The order of the issues is kept.
     */
    fun replaceIssuesRaisedSince(mark: IssueMark, transform: (LanguageIssue) -> LanguageIssue) {
        locked {
            if (_issues.any { it !in mark.held }) {
                val all = _issues.toList()
                _issues.clear()
                all.mapTo(_issues) { if (it in mark.held) it else transform(it) }
            }
        }
    }

    override val size: Int get() = locked { this._issues.size }
    override fun iterator(): Iterator<LanguageIssue> = snapshot().iterator()
    override fun isEmpty(): Boolean = locked { this._issues.isEmpty() }
    override fun contains(element: LanguageIssue): Boolean = locked { this._issues.contains(element) }
    override fun containsAll(elements: Collection<LanguageIssue>): Boolean = locked { this._issues.containsAll(elements) }

    override fun toString(): String = snapshot().joinToString(separator = "\n") { "$it" }

}
