/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.api.semanticAnalyser

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.scope.api.ItemInScope
import net.akehurst.language.scope.api.Scope
import net.akehurst.language.scope.asm.ScopeSimple
import net.akehurst.language.sentence.api.InputLocation

fun interface CreateScopedItem {
    fun invoke(qualifiedName: List<String>, item: Any, location: InputLocation?): Any
}

fun interface ResolveScopedItem {
    fun invoke(itemInScope: Any): Any?
}

/**
 * the scope paths of elements that are not AsmStructures (e.g. Kotlin objects, which have no property for it), by identity.
 * An AsmStructure holds its own (AsmStructure.semanticScopePath).
 * The scope path of an element is the path of the scope it is an item of, plus its name; it gives the scope the element creates.
 */
interface ElementScopePaths {
    /** the scope path of [element], null if it has none (it is not an item of a scope) */
    fun scopePathOf(element: Any): List<String>?

    /** [element], of the sentence [sentenceIdentity], has scope path [path] */
    fun setScopePath(sentenceIdentity: Any?, element: Any, path: List<String>)

    /** forgets the scope paths of the elements of sentence [sentenceIdentity] (e.g. when the sentence gets a new scope) */
    fun clearSentence(sentenceIdentity: Any?)

    /** adds the scope paths held by [other] */
    fun addAll(other: ElementScopePaths)

    /** each sentence identity with its elements and their scope paths */
    val bySentence: Map<Any, List<Pair<Any, List<String>>>>
}

interface SentenceContext{
    val resolveScopedItem: ResolveScopedItem
    val createScopedItem: CreateScopedItem
    val scopeForSentence: Map<Any, ScopeSimple>

    /** the scope paths of the elements that are not AsmStructures (see [ElementScopePaths]); not part of the context's value (equality, asString) */
    val elementScopePaths: ElementScopePaths

    /** identity design v5.1 Part D: the identity index of the domain (the sentences of this context); not part of the context's value (equality, asString) */
    val identityIndex: net.akehurst.language.reference.asm.IdentityIndex

    /** identity review V4: the names of the sentences of this context that found nothing in their own step, tried again at the end of later steps; not part of the context's value */
    val unresolvedNames: net.akehurst.language.reference.asm.UnresolvedNames

    fun newScopeForSentence(sentenceIdentity: Any?): Scope
    fun getScopeForSentenceOrNull(sentenceIdentity: Any?): Scope?
    fun getOrCreateScopeForSentence(sentenceIdentity: Any?): Scope

    fun findItemListByQualifiedName(qname: List<String>, conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): List<ItemInScope>
    fun findVisibleItemList(name: String, conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): List<ItemInScope>
    fun findOwnedItemList(conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): List<ItemInScope>

    fun addToScope(sentenceIdentity: Any?, qualifiedName: List<String>, itemTypeName: QualifiedName, location: InputLocation?, item: Any)

    fun union(other: SentenceContext): SentenceContext

    fun asString(indent: Indent = Indent()): String
}

//interface ContextWithScope : SentenceContext {
//
//}