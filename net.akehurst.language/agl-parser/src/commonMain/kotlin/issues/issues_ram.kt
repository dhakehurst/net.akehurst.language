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

import net.akehurst.language.agl.util.ReentrantLockCommon
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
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
 * A mutable collection of issues, in the order they are raised.
 * Safe for use from several threads or coroutines at once (A6, 22 Dec 2026): every read works on a snapshot.
 * An issue raised twice is held twice, so that a size taken before an action is the position of the first issue the action raised
 * (see [hasIssuesRaisedSince], [replaceIssuesRaisedSince]); [all] holds each issue once.
 */
class IssueHolder(
    private val defaultPhase: LanguageProcessorPhase = LanguageProcessorPhase.ALL,
    issues: Iterable<LanguageIssue> = emptyList()
) : IssueCollection<LanguageIssue> {

    private val _lock = ReentrantLockCommon()
    private val _issues = issues.toMutableList()

    private inline fun <T> locked(crossinline block: () -> T): T = _lock.withLock { block() }

    /** a copy of the issues, in the order raised */
    private fun snapshot(): List<LanguageIssue> = locked { _issues.toList() }

    /** each issue once, in the order first raised */
    override val all: Set<LanguageIssue> get() = snapshot().toCollection(LinkedHashSet())
    override val errors: List<LanguageIssue> get() = snapshot().filter { it.kind == LanguageIssueKind.ERROR }
    override val warnings: List<LanguageIssue> get() = snapshot().filter { it.kind == LanguageIssueKind.WARNING }
    override val informations: List<LanguageIssue> get() = snapshot().filter { it.kind == LanguageIssueKind.INFORMATION }

    fun clear() {
        locked { _issues.clear() }
    }

    fun raise(kind: LanguageIssueKind, phase: LanguageProcessorPhase, location: InputLocation?, message: String, data: Any? = null) {
        val issue = LanguageIssue(kind, phase, location, message, data)
        locked { _issues.add(issue) }
    }

    /** raises an issue in the default phase of this holder */
    fun raise(kind: LanguageIssueKind, location: InputLocation?, message: String, data: Any? = null) =
        raise(kind, defaultPhase, location, message, data)

    fun info(location: InputLocation?, message: String, data: Any? = null) =
        raise(LanguageIssueKind.INFORMATION, defaultPhase, location, message, data)

    fun warn(location: InputLocation?, message: String, data: Any? = null) =
        raise(LanguageIssueKind.WARNING, defaultPhase, location, message, data)

    fun error(location: InputLocation?, message: String, data: Any? = null) =
        raise(LanguageIssueKind.ERROR, defaultPhase, location, message, data)

    fun addAll(issues: Iterable<LanguageIssue>) {
        val list = issues.toList()
        locked { this._issues.addAll(list) }
    }

    fun addAllFrom(other: IssueCollection<LanguageIssue>) {
        // every issue of an IssueHolder, also one held twice
        val list = when (other) {
            is IssueHolder -> other.snapshot()
            else -> other.toList()
        }
        this.addAll(list)
    }

    /**
     * runs 'action'; if 'drop' is true for its result, the issues of kind 'kind' that 'action' raised are removed again
     * (issues that were already held before are kept)
     */
    fun <T> dropIssuesRaisedIf(kind: LanguageIssueKind, action: () -> T, drop: (result: T) -> Boolean): T {
        val sizeBefore = size
        val result = action()
        if (drop(result)) dropIssuesRaisedSince(kind, sizeBefore)
        return result
    }

    /**
     * removes the issues of kind 'kind' that are not in 'before' (issues raised since 'before' was taken from 'all').
     * For callers that cannot use 'dropIssuesRaisedIf', e.g. because the action suspends.
     */
    fun dropIssuesRaisedSince(kind: LanguageIssueKind, before: Set<LanguageIssue>) {
        locked {
            if (_issues.size > before.size) {
                _issues.removeAll { it.kind == kind && it !in before }
            }
        }
    }

    /** true if an issue of kind 'kind' was raised since the holder had [sizeBefore] issues (the issues are kept in the order raised) */
    fun hasIssuesRaisedSince(kind: LanguageIssueKind, sizeBefore: Int): Boolean = locked {
        _issues.size > sizeBefore && _issues.subList(maxOf(0, sizeBefore), _issues.size).any { it.kind == kind }
    }

    /** removes the issues of kind 'kind' raised since the holder had [sizeBefore] issues (the issues are kept in the order raised) */
    fun dropIssuesRaisedSince(kind: LanguageIssueKind, sizeBefore: Int) {
        locked {
            if (_issues.size > sizeBefore) {
                val from = maxOf(0, sizeBefore)
                val kept = _issues.subList(from, _issues.size).filter { it.kind != kind }
                while (_issues.size > from) _issues.removeAt(_issues.size - 1)
                _issues.addAll(kept)
            }
        }
    }

    /** the issues raised since the holder had [sizeBefore] issues (the issues are kept in the order raised) */
    fun issuesRaisedSince(sizeBefore: Int): List<LanguageIssue> = locked {
        if (sizeBefore < 0 || _issues.size <= sizeBefore) emptyList() else _issues.subList(sizeBefore, _issues.size).toList()
    }

    /**
     * replaces each issue raised since the holder had [sizeBefore] issues (the issues are kept in the order raised)
     * by [transform] of it, e.g. to give it a location or more context. Nothing is done if the holder is smaller (e.g. it was cleared).
     */
    fun replaceIssuesRaisedSince(sizeBefore: Int, transform: (LanguageIssue) -> LanguageIssue) {
        locked {
            if (sizeBefore >= 0 && _issues.size > sizeBefore) {
                for (i in sizeBefore until _issues.size) {
                    _issues[i] = transform(_issues[i])
                }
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
