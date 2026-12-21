/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammarTypemodel.api.GrammarTypesNamespace
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain

fun TypesDomain.findVisibleTypeForGrammarRuleOrNull(ruleName: GrammarRuleName): TypeInstance? {
    return this.namespace.firstNotNullOfOrNull { ns ->
        when (ns) {
            is GrammarTypesNamespace -> ns.findVisibleTypeForGrammarRuleOrNull(ruleName)
            else -> null
        }
    }
}

/** the qualified name of the type of the items for terminals in a context from a grammar */
val TERMINAL_SYMBOL_TYPE_NAME = QualifiedName("net.akehurst.language.grammar.api.TerminalSymbol")

fun contextFromGrammar(vararg grammarDomains: GrammarDomain): SentenceContext {
    val proc = Agl.registry.agl.grammar.processor!!
    val aglGrammarTypeModel = proc.typesDomain
    val sentenceContext = SentenceContextAny()
    grammarDomains.forEach { dom ->
        dom.allDefinitions.forEach { g ->
            val scope = sentenceContext.newScopeForSentence(g.qualifiedName.toString())
            g.allResolvedGrammarRule.forEach {
                val rType = aglGrammarTypeModel.findVisibleTypeForGrammarRuleOrNull(GrammarRuleName("grammarRule")) ?: error("Type not found for rule '${it.name}'")
                scope.addToScope(it.name.value, rType.resolvedDefinition.qualifiedName, null, it, false) // the GrammarRule itself (TP6 a)
            }
            // one item per distinct terminal, a TerminalSymbol (TP6 a, David 18 Dec 2026), named by its id ('x' or "x")
            g.allResolvedTerminalSymbol.forEach { ts ->
                scope.addToScope(ts.id, TERMINAL_SYMBOL_TYPE_NAME, null, ts, false)
            }
        }
    }
    return sentenceContext
}
/*
// used by other languages that reference rules  in a grammar
class ContextFromGrammar(
) : SentenceContext {
    companion object {

    }

    var rootScope = ScopeSimple<String>(null, ScopeSimple.ROOT_ID, CrossReferenceModelDefault.ROOT_SCOPE_TYPE_NAME)

    fun clear() {
        this.rootScope = ScopeSimple<String>(null, ScopeSimple.ROOT_ID, CrossReferenceModelDefault.ROOT_SCOPE_TYPE_NAME)
    }

    override fun hashCode(): Int = rootScope.hashCode()

    override fun equals(other: Any?): Boolean = when {
        other !is ContextFromGrammar -> false
        this.rootScope != other.rootScope -> false
        else -> true
    }

    override fun toString(): String = "ContextFromGrammar"
}

 */