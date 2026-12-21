/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
package net.akehurst.language.completion.processor

import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.completion.api.CompletionRule
import net.akehurst.language.completion.api.CompletionActionAdd
import net.akehurst.language.completion.api.CompletionActionDecorate
import net.akehurst.language.completion.api.CompletionActionReplace
import net.akehurst.language.completion.processor.AglCompletionSyntaxAnalyser.Companion.ITEM_PROPERTIES
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeArgumentNamedSimple
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder

/**
 * Checks that the rule names used in the completion rules (the expected item, unless it is a literal, and the context) are grammar rules,
 * when the sentence context holds the grammar of the language.
 */
class AglCompletionSemanticAnalyser : SemanticAnalyser<AglCompletionDomain, SentenceContext> {

    companion object {
        // as in AglStyleSemanticAnalyser
        private val grammarRuleQualifiedName = QualifiedName("net.akehurst.language.grammar.api.GrammarRule")

        /** the static type of the generated item, `$self` in a decoration (see CompletionProviderFromDomain.ValueEvaluator) */
        private val ITEM_TYPE = StdLibDefault.TupleType.typeTuple(ITEM_PROPERTIES.map { TypeArgumentNamedSimple(PropertyName(it), StdLibDefault.String) })
        private val SPECIAL_VALUE_TYPES = mapOf("\$expected" to StdLibDefault.String, "\$rules" to StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)))
        private val VALUES_TYPES_DOMAIN by lazy { typesDomain("CompletionValues", true) { } }
    }

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private var _locationMap: LocationMap? = null

    override fun clear() {
        _issues.clear()
    }

    override fun analyse(
        sentenceIdentity: Any?,
        asm: AglCompletionDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        this._locationMap = locationMap ?: LocationMapDefault()
        val sentenceContext = options.sentenceContext
        if (null != sentenceContext) {
            asm.allCompletionRules.forEach { rule ->
                // a literal is not checked (it can be in any rule)
                if (!rule.forLiteral) checkRuleName(sentenceContext, rule, rule.forItem)
                rule.context?.let { checkRuleName(sentenceContext, rule, it) }
            }
        }
        asm.allCompletionRules.forEach { rule -> checkExpressionTypes(rule) }
        asm.reportDuplicateDefinitionName(_issues, locationMap)
        return SemanticAnalysisResultDefault(emptyList(), _issues)
    }

    private fun checkRuleName(sentenceContext: SentenceContext, rule: CompletionRule, name: String) {
        if (sentenceContext.findVisibleItemList(name) { it == grammarRuleQualifiedName }.isEmpty()) {
            _issues.error(_locationMap?.get(rule), "Grammar Rule '$name' not found for completion rule")
        }
    }

    /**
     * EP54 (strong typing): each value of an item or a decoration is typed statically, as the expressions of the references DSL are (strict).
     * `$expected` is a String, `$rules` a List<String>, and in a decoration `$self` (also the root of names) is the generated item
     * (kind, label, text, description). A value that is not typable, or does not give a String, is a warning:
     * when the items are provided, an item whose text gives no String is left out, a decoration value that gives none keeps the generated value.
     */
    private fun checkExpressionTypes(rule: CompletionRule) {
        val (selfType, values) = when (val a = rule.action) {
            is CompletionActionDecorate -> ITEM_TYPE to listOfNotNull(a.label, a.text, a.description)
            is CompletionActionAdd -> StdLibDefault.AnyType to a.items.flatMap { listOfNotNull(it.label, it.text, it.description) }
            is CompletionActionReplace -> StdLibDefault.AnyType to a.items.flatMap { listOfNotNull(it.label, it.text, it.description) }
            else -> return
        }
        val location = _locationMap?.get(rule)
        val forRule = if (rule.forLiteral) "'${rule.forItem}'" else rule.forItem
        val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        val resolver = ExpressionTypeResolver(VALUES_TYPES_DOMAIN, StdLibDefault, exprIssues, strict = true, specialValueTypes = SPECIAL_VALUE_TYPES + ("\$self" to selfType))
        values.forEach { e ->
            exprIssues.clear()
            val t = resolver.typeFor(e, selfType, location)
            exprIssues.errors.distinctBy { it.message }.forEach { i -> _issues.warn(i.location ?: location, "Completion rule for $forRule: ${i.message}", i.data) }
            if (exprIssues.errors.isEmpty() && t.conformsTo(StdLibDefault.String).not()) {
                _issues.warn(location, "Completion rule for $forRule: the value '${e.asString()}' has type '${t.signature(StdLibDefault, 0)}', it must give a String", null)
            }
        }
    }

}
