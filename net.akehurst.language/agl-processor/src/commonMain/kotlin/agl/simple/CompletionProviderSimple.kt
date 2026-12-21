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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.completionProvider.CompletionProviderAbstract
import net.akehurst.language.api.processor.*
import net.akehurst.language.api.processor.Spine
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.kotlinx.collections.transitiveClosure
import net.akehurst.language.grammar.api.*
import net.akehurst.language.grammarTypemodel.asm.GrammarTypesNamespaceSimple
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.Throwable
import kotlin.collections.List
import kotlin.collections.Set
import kotlin.collections.all
import kotlin.collections.emptyList
import kotlin.collections.filter
import kotlin.collections.first
import kotlin.collections.firstOrNull
import kotlin.collections.flatMap
import kotlin.collections.getOrNull
import kotlin.collections.isNotEmpty
import kotlin.collections.map
import kotlin.collections.mapNotNull
import kotlin.collections.minByOrNull
import kotlin.collections.minOf
import kotlin.collections.plus
import kotlin.collections.setOf
import kotlin.collections.toList
import kotlin.collections.toSet
import kotlin.error
import kotlin.printStackTrace
import kotlin.ranges.until

class CompletionProviderSimple(
    val targetGrammar: Grammar,
    val grammar2TypesDomain: Grammar2TypesDomainMapping,
    val typesDomain: TypesDomain,
    val crossReferenceDomain: CrossReferenceDomain,
    /** the asm-transform rules of [targetGrammar], used to find the property a leaf gives a value to (see [provideReferencesForSpine]) */
    val transformRuleSet: AsmTransformRuleSet? = null
) : CompletionProviderAbstract<Asm, SentenceContext>() {

    /** the types namespace generated for [targetGrammar]; null when there is none (e.g. the asm-transform does not create it), then no rule has a type */
    val targetNamespace: GrammarTypesNamespaceSimple? = typesDomain.findNamespaceOrNull(targetGrammar.qualifiedName) as? GrammarTypesNamespaceSimple

    override fun provide(nextExpected: Set<Spine>, options: CompletionProviderOptions<SentenceContext>): List<CompletionItem> {
        val sentenceContext = options.sentenceContext
        // the rule items of all spines, without duplicates, so that each is expanded once
        // (the same list is used with a path, so that the ids of the items stay the same)
        val allRuleItems = nextExpected.flatMap { it.expectedNextRuleItems }.toSet()
        val allTangibles = nextExpected.flatMap { it.expectedNextLeafNonTerminalOrTerminal }.toSet()

        return when {
            options.path.isEmpty() -> {
                val defaultItems = expansionToCompletionItem(provideForRuleItems(allRuleItems, options, targetGrammar)) +
                        provideForTangibles(allTangibles, options, targetGrammar)
                val result = when (sentenceContext) {
                    null -> defaultItems
                    else -> {
                        val referred = nextExpected.flatMap { sp -> provideReferredFor(sp, sentenceContext) }
                        referred + defaultItems
                    }
                }
                defaultSortAndFilter(result.toSet().toList())
            }

            else -> {
                val path = options.path
                val (pthDepth0, pthExpIdx0) = path.first()
                val initExpansions = provideExpansionsForRuleItem(pthDepth0, allRuleItems, options, targetGrammar)
                val expansions = when (path.size) {
                    1 -> initExpansions
                    else -> {
                        var lastItems = initExpansions
                        // an index that is not in the list ends the path, as for the later path elements
                        var pthItem = lastItems.getOrNull(pthExpIdx0)?.ruleItem
                        for (i in 1 until path.size) {
                            if (null == pthItem) break
                            val (pthDepth, pthExpIdx) = path[i]
                            lastItems = expand(pthDepth, pthItem, options, targetGrammar)
                            pthItem = lastItems.getOrNull(pthExpIdx)?.ruleItem
                        }
                        lastItems
                    }
                }
                val cis = expansionToCompletionItem(expansions)
                defaultSortAndFilter(cis)
            }
        }
    }

    /**
     * the items of [sentenceContext] that can be referred to at the end of [spine].
     * Uses the grammar walk of [provideReferencesForSpine] when there is a [transformRuleSet],
     * otherwise none: without the rules it is not known which property a child gives a value to (PI-Q4).
     */
    private fun provideReferredFor(spine: Spine, sentenceContext: SentenceContext): List<CompletionItem> {
        val trs = transformRuleSet
        return when {
            null != trs -> provideReferencesForSpine(spine, sentenceContext, trs, typesDomain, crossReferenceDomain).values.flatten()
            else -> emptyList()
        }
    }

    fun typeFor(rule: GrammarRule): TypeInstance? = targetNamespace?.findVisibleTypeForGrammarRuleOrNull(rule.name)


    /*
        private fun provideForTerminal(item: Terminal, desiredDepth: Int, context: ContextAsmSimple?): List<CompletionItem> {
            val owningRule = item.owningRule
            return when {
                owningRule.isLeaf -> listOf(
                    CompletionItem(CompletionItemKind.PATTERN, "<${owningRule.name}>", owningRule.compressedLeaf.value)
                )

                else -> when {
                    item.isPattern -> listOf(CompletionItem(CompletionItemKind.PATTERN, "<${item.value}>", item.value))
                    else -> listOf(CompletionItem(CompletionItemKind.LITERAL, item.value, item.value))
                }
            }
        }

        private fun provideForRuleItem(item: RuleItem, desiredDepth: Int, context: ContextAsmSimple?): List<CompletionItem> {
            val rule = item.owningRule
            return when {
                rule.isLeaf -> listOf(
                    CompletionItem(CompletionItemKind.PATTERN, "<${rule.name}>", rule.compressedLeaf.value)
                )

                else -> {
                    val cis = getItems(item, desiredDepth, context, emptySet())
                    cis.mapNotNull { it }.toSet().toList()
                }
            }
        }

        // uses null to indicate that there is an empty item
        private fun getItems(item: RuleItem, desiredDepth: Int, context: ContextAsmSimple?, done: Set<RuleItem>): List<CompletionItem?> {
            //TODO: use scope to add real items to this list - maybe in a subclass
            return when {
                done.contains(item) -> emptyList()
                else -> when (item) {
                    is EmptyRule -> listOf(null)
                    is Choice -> item.alternative.flatMap { getItems(it, desiredDepth, context, done + item) }
                    is Concatenation -> {
                        var items = getItems(item.items[0], desiredDepth, context, done + item)
                        var index = 1
                        while (index < item.items.size && items.any { it == null }) {
                            items = items.mapNotNull { it } + getItems(item.items[index], desiredDepth, context, done + item)
                            index++
                        }
                        items
                    }

                    is Terminal -> provideForTerminal(item)

                    is NonTerminal -> {
                        //TODO: handle overridden vs embedded rules!
                        val refRule = item.referencedRuleOrNull(this.targetGrammar)
                        when (refRule) {
                            null -> emptyList()
                            else -> getItems(refRule.rhs, desiredDepth - 1, context, done + item)
                        }
                    }

                    is SeparatedList -> {
                        val items = getItems(item.item, desiredDepth, context, done + item)
                        if (item.min == 0) {
                            items + listOf(null)
                        } else {
                            items + emptyList<CompletionItem>()
                        }
                    }

                    is SimpleList -> {
                        val items = getItems(item.item, desiredDepth, context, done + item)
                        if (item.min == 0) {
                            items + listOf(null)
                        } else {
                            items + emptyList<CompletionItem>()
                        }
                    }

                    is Group -> getItems(item.groupedContent, desiredDepth, context, done + item)
                    else -> error("not yet supported!")
                }
            }
        }
     */
}