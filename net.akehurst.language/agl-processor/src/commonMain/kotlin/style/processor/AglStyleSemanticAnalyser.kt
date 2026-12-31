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

package net.akehurst.language.style.processor

import net.akehurst.language.grammarTypemodel.api.ruleWithoutOwnTypeNoteOrNull
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.grammar.api.GrammarRuleNameExt.asGrammarRuleName
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.grammar.api.TerminalSymbol
import net.akehurst.language.grammar.api.GrammarRule
import net.akehurst.language.base.api.key
import net.akehurst.language.grammar.processor.TERMINAL_SYMBOL_TYPE_NAME
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.style.api.*

class AglStyleSemanticAnalyser() : SemanticAnalyser<AglStyleDomain, SentenceContext> {

    companion object {
        // TODO: AglGrammar.typesModel.findVisibleTypeForGrammarRuleOrNull(GrammarRuleName("grammarRule"))
        private val grammarRuleQualifiedName = QualifiedName("net.akehurst.language.grammar.api.GrammarRule")

        fun findStyleSetOrNull(sentenceContext: SentenceContext, localNamespace: QualifiedName, nameOrQName: PossiblyQualifiedName): StyleSet? =
            sentenceContext.findItemListByQualifiedName(nameOrQName.asQualifiedName(localNamespace).parts.map { it.value }) { itemTypeName ->
                itemTypeName.value == StyleSet::class.simpleName!! //TODO: use qualified when kotlin.JS supports it
            }.firstOrNull()?.item as StyleSet?
    }

    val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private val _resolvedReferences = mutableListOf<ResolvedReference>()
    private var _locationMap: LocationMap? = null

    override fun clear() {
        _issues.clear()
        _resolvedReferences.clear()
        _locationMap = null
    }

    override fun analyse(
        sentenceIdentity:Any?,
        asm: AglStyleDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        this._locationMap = locationMap ?: LocationMapDefault()
        val sentenceContext = options.sentenceContext
        val locMap = locationMap ?: LocationMapDefault()
        // the extended style sets are resolved first (also without a context), so that allRules of every style set is complete
        asm.namespace.forEach { ns ->
            ns.definition.forEach { ss -> resolveStyleSetRefs(asm, sentenceContext, ss) }
        }
        if (null != sentenceContext) {
            asm.namespace.forEach { ns ->
                ns.definition.forEach { ss ->
                    ss.rules.forEach { rule ->
                        when (rule) {
                            is AglStyleMetaRule -> analyseMetaRule(rule, locMap, sentenceContext)
                            is AglStyleTagRule -> analyseTagRule(ss, rule, locMap, sentenceContext)
                        }
                    }
                }
            }
            checkStyleSetNames(asm, sentenceContext)
         }

        asm.reportDuplicateDefinitionName(_issues, locationMap, "style set", AglStyleIssues.STY_001_DUPLICATE_STYLE_SET)
        return SemanticAnalysisResultDefault(_resolvedReferences,_issues)
    }

    private fun issueError(item: Any, definition: LanguageIssueDefinition, message: String, data: Any?) {
        val location = this._locationMap?.get(item)
        _issues.error(location, definition, message, data = data)
    }

    /**
     * A style set is used for the grammar with the same qualified name ('namespace example styles Shapes' for 'namespace example grammar Shapes').
     * A style set named after no grammar of the language gives a warning, unless another style set extends it (a base set). (issue #20, David ER5)
     * The grammars are the sentences of the context whose scope holds grammar rules (see contextFromGrammar); with no grammar in the context nothing is checked.
     */
    private fun checkStyleSetNames(asm: AglStyleDomain, sentenceContext: SentenceContext) {
        val grammarNames = sentenceContext.scopeForSentence
            .filter { (_, scope) -> scope.items.values.any { it.containsKey(grammarRuleQualifiedName) } }
            .keys.map { it.toString() }.toSet()
        if (grammarNames.isEmpty()) return
        val extended = asm.namespace.flatMap { ns -> ns.definition.flatMap { ss -> ss.extends.map { it.reference.asPossiblyQualifiedName.asQualifiedName(it.localNamespace.qualifiedName) } } }.toSet()
        asm.namespace.forEach { ns ->
            ns.definition.forEach { ss ->
                if (!grammarNames.contains(ss.qualifiedName.value) && !extended.contains(ss.qualifiedName)) {
                    _issues.warn(
                        this._locationMap?.get(ss), AglStyleIssues.STY_003_NOT_NAMED_AFTER_GRAMMAR,
                        "Style set '${ss.qualifiedName.value}' is not named after a grammar of the language, so its rules are not used. Expected one of ${grammarNames.sorted().joinToString { "'$it'" }}"
                    )
                }
            }
        }
    }

    private fun resolveStyleSetRefs(asm: AglStyleDomain, sentenceContext: SentenceContext?, styleSet: StyleSet) {
        styleSet.extends.forEach { ref ->
            checkStyleSetExistsAndResolve(asm, sentenceContext, styleSet, ref)
        }
    }

    /**
     * An extended style set is looked up by its qualified name; a simple name is qualified with the namespace of the
     * extending style set, then with each import of that namespace, in order (SD3).
     * For each of these qualified names, the style domain being analysed (the same style file) is searched first,
     * then the sentence context.
     * A style set that is not found is an error, reported only when there is a sentence context (without one, nothing is checked).
     * A style set must not extend itself, directly or indirectly (allRules would never end):
     * a reference that would close a cycle is an error and is left unresolved.
     */
    private fun checkStyleSetExistsAndResolve(asm: AglStyleDomain, sentenceContext: SentenceContext?, styleSet: StyleSet, ref: DefinitionReference<StyleSet>) {
        val ns = ref.localNamespace
        val lookIn = when (ref.reference.asPossiblyQualifiedName) {
            is QualifiedName -> listOf(ns.qualifiedName)
            else -> listOf(ns.qualifiedName) + ns.import.map { it.asQualifiedName }
        }
        val resolvedSS = lookIn.firstNotNullOfOrNull { nsQName ->
            asm.findDefinitionByQualifiedNameOrNull(ref.reference.asPossiblyQualifiedName.asQualifiedName(nsQName))
                ?: sentenceContext?.let { findStyleSetOrNull(it, nsQName, ref.reference.asPossiblyQualifiedName) }
        }
        when {
            null != resolvedSS && extendsOrIs(resolvedSS, styleSet, mutableSetOf()) ->
                this.issueError(ref, AglStyleIssues.STY_004_EXTENDS_ITSELF, "StyleSet '${styleSet.qualifiedName.value}' extends itself (via '${ref.reference.asString(".")}')", null)
            null != resolvedSS -> ref.resolved = resolvedSS
            null != sentenceContext -> this.issueError(ref, AglStyleIssues.STY_005_STYLE_SET_NOT_FOUND, "StyleSet '${ref.reference.asString(".")}' not found", null)
            else -> Unit
        }
    }

    /** true if [from] is [target] or extends it, following the references resolved so far */
    private fun extendsOrIs(from: StyleSet, target: StyleSet, visited: MutableSet<StyleSet>): Boolean =
        from == target || (visited.add(from) && from.extends.any { r -> r.resolved?.let { extendsOrIs(it, target, visited) } ?: false })

    /**
     * The pattern of a meta rule is matched against each terminal as written in the grammar, quotes included (e.g. 'circle').
     * A pattern that matches no terminal gives a warning.
     */
    private fun analyseMetaRule(rule: AglStyleMetaRule, locMap: LocationMap, sentenceContext: SentenceContext) {
        val loc = locMap[rule]
        val regex = try {
            Regex(rule.pattern.unescapedFromAgl.value)
        } catch (e: Throwable) {
            _issues.error(loc, AglStyleIssues.STY_006_INVALID_META_PATTERN, "Meta rule pattern \"${rule.pattern.value}\" is not a valid regular expression: ${e.message}")
            null
        }
        if (null != regex) {
            val terminals = sentenceContext.findOwnedItemList { it == TERMINAL_SYMBOL_TYPE_NAME }
            if (terminals.none { regex.matches(it.referableName) }) {
                _issues.warn(loc, AglStyleIssues.STY_007_META_PATTERN_MATCHES_NOTHING, "Meta rule pattern \"${rule.pattern.value}\" matches no terminal")
            }
        }
    }

    /**
     * The type of a semantic selector ('type T', 'identify T', 'refers-to T') is resolved in the types domain of the context (if it has one):
     * a qualified name directly; a simple name in the types namespace with the qualified name of the style set
     * (e.g. 'example.Shapes' for 'namespace example styles Shapes', where the types of 'namespace example grammar Shapes' are),
     * then in the 'import-types' namespaces, in order.
     */
    private fun resolveSemanticSelector(styleSet: StyleSet, sel: AglStyleSemanticSelector, loc: InputLocation?, sentenceContext: SentenceContext) {
        val typesDomain = sentenceContext.findOwnedItemList { it.value == TypesDomain::class.simpleName }.firstOrNull()?.item as TypesDomain?
        if (null != typesDomain) {
            val name = sel.typeDefinition.reference.asPossiblyQualifiedName
            val type = when (name) {
                is QualifiedName -> typesDomain.findTypeByQualifiedNameOrNull(name)
                is SimpleName -> {
                    val namespaces = listOf(styleSet.qualifiedName) + styleSet.importTypes.map { it.asQualifiedName }
                    namespaces.firstNotNullOfOrNull { typesDomain.findNamespaceOrNull(it)?.findOwnedTypeOrNull(name) }
                }

                else -> null
            }
            when (type) {
                null -> {
                    sel.typeDefinition.resolutionFailed()
                    _issues.error(loc, AglStyleIssues.STY_008_TYPE_NOT_FOUND, "Type '${name.value}' not found for style rule" + (typesDomain.ruleWithoutOwnTypeNoteOrNull(name.value)?.let { ": $it" } ?: ""))
                }

                else -> sel.typeDefinition.resolved = type
            }
        }
    }

    private fun analyseTagRule(styleSet: StyleSet, rule: AglStyleTagRule, locMap: LocationMap, sentenceContext: SentenceContext) {
        rule.selector.forEach { sel ->
            val loc = locMap[sel]
            // TODO: user types
            when (sel) {
                is AglStyleTerminalSelector -> {
                    val key = sel.terminalSymbol.key.asString(".")
                    val ts = sentenceContext.findVisibleItemList(key) { it == TERMINAL_SYMBOL_TYPE_NAME }
                        .firstNotNullOfOrNull { (it.item as? TerminalSymbol)?.takeIf { t -> t.isPattern == sel.isPattern } }
                    when (ts) {
                        null -> {
                            sel.terminalSymbol.resolutionFailed()
                            val what = if (sel.isPattern) "Pattern" else "Literal"
                            _issues.error(loc, AglStyleIssues.STY_009_TERMINAL_NOT_FOUND, "Terminal $what $key not found for style rule")
                        }

                        else -> sel.terminalSymbol.resolved = ts
                    }
                }

                is AglStyleRuleSelector -> {
                    val key = sel.grammarRule.key.asGrammarRuleName
                    val gr = sentenceContext.findVisibleItemList(key.value) { it == grammarRuleQualifiedName }
                        .firstNotNullOfOrNull { it.item as? GrammarRule }
                    when (gr) {
                        null -> {
                            sel.grammarRule.resolutionFailed()
                            _issues.error(loc, AglStyleIssues.STY_010_RULE_NOT_FOUND, "Grammar Rule '${key.value}' not found for style rule")
                        }

                        else -> sel.grammarRule.resolved = gr
                    }
                }

                is AglStyleSpecialSelector -> Unit
                // semantic selectors, matched against the tags from semantic analysis of a sentence
                is AglStyleSemanticSelector -> resolveSemanticSelector(styleSet, sel, loc, sentenceContext)
            }
        }
    }
}