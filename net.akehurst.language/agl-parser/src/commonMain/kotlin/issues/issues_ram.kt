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

class IssueHolder(
    private val defaultPhase: LanguageProcessorPhase = LanguageProcessorPhase.ALL,
    issues: Iterable<LanguageIssue> = emptyList()
) : IssueCollection<LanguageIssue> {

    private val _issues = issues.toMutableSet()

    override val all: Set<LanguageIssue> get() = _issues
    override val errors: List<LanguageIssue> get() = _issues.filter { it.kind == LanguageIssueKind.ERROR }
    override val warnings: List<LanguageIssue> get() = _issues.filter { it.kind == LanguageIssueKind.WARNING }
    override val informations: List<LanguageIssue> get() = _issues.filter { it.kind == LanguageIssueKind.INFORMATION }

    fun clear() {
        _issues.clear()
    }

    fun raise(kind: LanguageIssueKind, phase: LanguageProcessorPhase, location: InputLocation?, message: String, data: Any? = null) {
        _issues.add(LanguageIssue(kind, phase, location, message, data))
    }

    fun info(location: InputLocation?, message: String, data: Any? = null) =
        raise(LanguageIssueKind.INFORMATION, defaultPhase, location, message, data)

    fun warn(location: InputLocation?, message: String, data: Any? = null) =
        raise(LanguageIssueKind.WARNING, defaultPhase, location, message, data)

    fun error(location: InputLocation?, message: String, data: Any? = null) =
        raise(LanguageIssueKind.ERROR, defaultPhase, location, message, data)

    fun addAll(issues: Iterable<LanguageIssue>) {
        this._issues.addAll(issues)
    }

    fun addAllFrom(other: IssueCollection<LanguageIssue>) {
        this.addAll(other.all)
    }

    /**
     * runs 'action'; if 'drop' is true for its result, the issues of kind 'kind' that 'action' raised are removed again
     * (issues that were already held before are kept)
     */
    fun <T> dropIssuesRaisedIf(kind: LanguageIssueKind, action: () -> T, drop: (result: T) -> Boolean): T {
        val before = _issues.toSet()
        val result = action()
        if (drop(result) && _issues.size > before.size) {
            _issues.removeAll { it.kind == kind && it !in before }
        }
        return result
    }

    /**
     * removes the issues of kind 'kind' that are not in 'before' (issues raised since 'before' was taken from 'all').
     * For callers that cannot use 'dropIssuesRaisedIf', e.g. because the action suspends.
     */
    fun dropIssuesRaisedSince(kind: LanguageIssueKind, before: Set<LanguageIssue>) {
        if (_issues.size > before.size) {
            _issues.removeAll { it.kind == kind && it !in before }
        }
    }

    /** true if an issue of kind 'kind' was raised since the holder had [sizeBefore] issues (the issues are kept in the order raised) */
    fun hasIssuesRaisedSince(kind: LanguageIssueKind, sizeBefore: Int): Boolean =
        _issues.size > sizeBefore && _issues.drop(maxOf(0, sizeBefore)).any { it.kind == kind }

    /** removes the issues of kind 'kind' raised since the holder had [sizeBefore] issues (the issues are kept in the order raised) */
    fun dropIssuesRaisedSince(kind: LanguageIssueKind, sizeBefore: Int) {
        if (_issues.size <= sizeBefore) return
        val raised = _issues.drop(maxOf(0, sizeBefore)).filter { it.kind == kind }
        _issues.removeAll(raised.toSet())
    }

    /**
     * replaces each issue raised since the holder had [sizeBefore] issues (the issues are kept in the order raised)
     * by [transform] of it, e.g. to give it a location or more context. Nothing is done if the holder is smaller (e.g. it was cleared).
     */
    fun replaceIssuesRaisedSince(sizeBefore: Int, transform: (LanguageIssue) -> LanguageIssue) {
        if (sizeBefore < 0 || _issues.size <= sizeBefore) return
        val all = _issues.toList()
        _issues.clear()
        _issues.addAll(all.subList(0, sizeBefore))
        _issues.addAll(all.subList(sizeBefore, all.size).map(transform))
    }

    override val size: Int get() = this._issues.size
    override fun iterator(): Iterator<LanguageIssue> = this._issues.iterator()
    override fun isEmpty(): Boolean = this._issues.isEmpty()
    override fun contains(element: LanguageIssue): Boolean = this._issues.contains(element)
    override fun containsAll(elements: Collection<LanguageIssue>): Boolean = this._issues.containsAll(elements)

    override fun toString(): String = this._issues.joinToString(separator = "\n") { "$it" }

}