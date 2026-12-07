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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.runtime.structure.RuntimeRuleSetFamily
import net.akehurst.language.api.processor.LanguageProcessorConfiguration
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.api.RuleItem
import net.akehurst.language.grammar.processor.ConverterToRuntimeRules
import net.akehurst.language.parser.api.RuleSet

internal class LanguageProcessorDefault<AsmType:Any, ContextType : Any>(
    override val grammarDomain: GrammarDomain,
    override val configuration: LanguageProcessorConfiguration<AsmType,  ContextType>,
) : LanguageProcessorAbstract<AsmType,  ContextType>() {

    override val targetRuleSet get() = this.targetGrammar?.let { _runtimeRuleSet[it.qualifiedName.value] }
    override val mapToGrammar: (Int, Int) -> RuleItem? = { ruleSetNumber, ruleNumber -> this._originalRuleMap[Pair(ruleSetNumber, ruleNumber)] }

    private var _originalRuleMap: MutableMap<Pair<Int, Int>, RuleItem> = mutableMapOf()
    private var _runtimeRuleSet: MutableMap<String,RuleSet> = mutableMapOf()

    override val ruleSets: Map<String, RuleSet> = _runtimeRuleSet

    init {
        val allGrammars = grammarDomain.allDefinitions.flatMap { it.allResolvedEmbeddedGrammars + it }.toSet()
        val converters = allGrammars.map  { ConverterToRuntimeRules(it) }
        val grmToRrs = converters.associateBy({ it.grammar}, { it.runtimeRuleSet })
        converters.forEach { c -> c.resolveEmbedded(grmToRrs) }
        // equal rules of the grammars share one automaton (Lemma 'Locality of the automaton'); trees keep each grammar's own rules
        RuntimeRuleSetFamily.share(converters.map { it.runtimeRuleSet })
        converters.forEach {c ->
            val rrs = c.runtimeRuleSet
            val orm = c.originalRuleItemMap
            _originalRuleMap.putAll(orm)
            _runtimeRuleSet[rrs.qualifiedName] = rrs
        }
    }
}
