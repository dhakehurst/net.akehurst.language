/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.reference.asm

import net.akehurst.kotlinx.utils.ResolvableReference

/**
 * Identity review V4 (Part I, rule 10 (i)): the names of the sentences of a domain that found nothing in their own step. Each stays unresolved,
 * with the ERROR of its own step, and is tried again at the end of every later step on the domain. The entries of a sentence go when the sentence
 * is parsed again or dropped: the references of an old object are never resolved again (review drop-P3 D1).
 */
class UnresolvedNames {

    /**
     * one name: the [reference] that [holder] holds at the place given by [referenceExpression] (element [index] of a collection, or the property
     * itself), with the [name] looked up and the path of the lookup scope the lookup started in ([scopePath], in the holder's sentence)
     */
    class Entry(
        val holder: Any,
        val referenceExpression: ReferenceExpressionPropertyDefault,
        val index: Int?,
        val name: List<String>,
        val scopePath: List<String>,
        val reference: ResolvableReference<*, *>?
    )

    private val _bySentence = LinkedHashMap<Any, List<Entry>>()

    /** the names of [sentence] that are still unresolved (replacing those kept before) */
    fun setSentence(sentence: Any, entries: List<Entry>) {
        if (entries.isEmpty()) _bySentence.remove(sentence) else _bySentence[sentence] = entries
    }

    /** the entries of every sentence other than [sentence], in the order the sentences were first given */
    fun otherSentences(sentence: Any): List<Pair<Any, List<Entry>>> = _bySentence.entries.filter { it.key != sentence }.map { Pair(it.key, it.value) }

    fun entriesOf(sentence: Any): List<Entry> = _bySentence[sentence] ?: emptyList()

    /** forgets the names of [sentence] (it is parsed again or dropped) */
    fun clearSentence(sentence: Any) {
        _bySentence.remove(sentence)
    }

    fun clear() = _bySentence.clear()
}
