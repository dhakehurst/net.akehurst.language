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

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.completion.asm.CompletionRuleDefault
import net.akehurst.language.base.api.key
import net.akehurst.language.grammar.processor.TERMINAL_SYMBOL_TYPE_NAME
import net.akehurst.language.grammar.api.TerminalSymbol
import net.akehurst.language.grammar.api.GrammarSymbol
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.kotlinx.utils.ResolvableReference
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
                when {
                    rule.forLiteral -> resolveLiteral(sentenceContext, rule, rule.forItem)
                    else -> resolveRule(sentenceContext, rule, rule.forItem)
                }
                rule.context?.let { resolveRule(sentenceContext, rule, it) }
            }
        }
        asm.allCompletionRules.forEach { rule -> checkExpressionTypes(rule) }
        asm.reportDuplicateDefinitionName(_issues, locationMap, "completion definition", AglCompletionIssues.CMP_010_DUPLICATE_DEFINITION)
        return SemanticAnalysisResultDefault(emptyList(), _issues)
    }

    /** resolves [ref] to the GrammarRule named by its key, an ERROR if there is none (TP6 a) */
    private fun resolveRule(sentenceContext: SentenceContext, rule: CompletionRule, ref: ResolvableReference<*, *>) {
        val name = when (val k = ref.reference) {
            is GrammarRuleName -> k.value
            else -> k.toString()
        }
        val target = sentenceContext.findVisibleItemList(name) { it == grammarRuleQualifiedName }.firstOrNull()?.item
        when (target) {
            null -> {
                ref.resolutionFailed()
                _issues.error(_locationMap?.get(rule), AglCompletionIssues.CMP_007_RULE_NOT_FOUND, "Grammar Rule '$name' not found for completion rule")
            }
            else -> @Suppress("UNCHECKED_CAST") (ref as ResolvableReference<*, Any>).resolved = target
        }
    }

    /**
     * resolves [ref] to the literal (a TerminalSymbol, not a pattern) whose text is its key;
     * a literal that is in no rule of the grammar is an ERROR (TP6 a: a literal is a reference to a terminal of the grammar)
     */
    private fun resolveLiteral(sentenceContext: SentenceContext, rule: CompletionRule, ref: ResolvableReference<ReferenceKey, GrammarSymbol>) {
        val text = ref.key.asString(".")
        val target = sentenceContext.findOwnedItemList { it == TERMINAL_SYMBOL_TYPE_NAME }
            .mapNotNull { it.item as? TerminalSymbol }
            .firstOrNull { it.isPattern.not() && it.escapedValue.unescapedFromAgl.value == text }
        when (target) {
            null -> {
                ref.resolutionFailed()
                _issues.error(_locationMap?.get(rule), AglCompletionIssues.CMP_008_LITERAL_NOT_FOUND, "Literal ${CompletionRuleDefault.quoteLiteral(text)} not found in the grammar for completion rule")
            }
            else -> ref.resolved = target
        }
    }

    /**
     * EP54 (strong typing): each value of an item or a decoration is typed statically, as the expressions of the references DSL are (strict).
     * `$expected` is a String, `$rules` a List<String>, and in a decoration `$self` (also the root of names) is the generated item
     * (kind, label, text, description). A value that is not typable, or does not give a String, is an ERROR (EP54, David 22 Dec 2026; was a warning).
     */
    private fun checkExpressionTypes(rule: CompletionRule) {
        val (selfType, values) = when (val a = rule.action) {
            is CompletionActionDecorate -> ITEM_TYPE to listOfNotNull(a.label, a.text, a.description)
            is CompletionActionAdd -> StdLibDefault.AnyType to a.items.flatMap { listOfNotNull(it.label, it.text, it.description) }
            is CompletionActionReplace -> StdLibDefault.AnyType to a.items.flatMap { listOfNotNull(it.label, it.text, it.description) }
            else -> return
        }
        val location = _locationMap?.get(rule)
        val forRule = if (rule.forLiteral) CompletionRuleDefault.quoteLiteral(rule.forItem.key.asString(".")) else rule.forItem.key.asString(".")
        val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        val resolver = ExpressionTypeResolver(VALUES_TYPES_DOMAIN, StdLibDefault, exprIssues, strict = true, specialValueTypes = SPECIAL_VALUE_TYPES + ("\$self" to selfType), refReadsBeforeResolution = true)
        values.forEach { e ->
            exprIssues.clear()
            val t = resolver.typeFor(e, selfType, location)
            exprIssues.errors.distinctBy { it.message }.forEach { i -> _issues.error(i.location ?: location, i.code, "Completion rule for $forRule: ${i.message}", i.hint, data = i.data) }
            if (exprIssues.errors.isEmpty() && t.conformsTo(StdLibDefault.String).not()) {
                _issues.error(location, AglCompletionIssues.CMP_009_VALUE_NOT_STRING, "Completion rule for $forRule: the value '${e.asString()}' has type '${t.signature(StdLibDefault, 0)}', it must give a String", data = null)
            }
        }
    }

}
