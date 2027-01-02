/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.grammar.api.GrammarRuleNameExt.asGrammarRuleName
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.language.base.api.key
import net.akehurst.language.agl.semanticAnalyser.laterDuplicateList
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammar.api.GrammarRule
import net.akehurst.language.grammar.api.Choice
import net.akehurst.language.grammar.api.NonTerminal
import net.akehurst.language.base.api.isSimpleName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.agl.simple.Grammar2TypesDomainMapping
import net.akehurst.language.agl.simple.Grammar2TransformRuleSet
import net.akehurst.language.asmTransform.api.AsmTransformNamespace
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.asmTransform.api.AsmTransformationRule
import net.akehurst.language.asmTransform.api.ModifyObjectRule
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.agl.simple.TupleFieldCoverage
import net.akehurst.language.expressions.asm.CreateTupleExpressionDefault
import net.akehurst.language.asmTransform.asm.AsmTransformationRuleDefault
import net.akehurst.language.asmTransform.asm.asmTransformationRule
import net.akehurst.language.asmTransform.asm.unionMemberIndexByOption
import net.akehurst.language.base.api.OptionHolder
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.api.CastExpression
import net.akehurst.language.expressions.api.CreateObjectExpression
import net.akehurst.language.expressions.api.CreateTupleExpression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.asm.CreateObjectExpressionDefault
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.expressions.processor.TypeInstanceWithIndexedProperties
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammarTypemodel.api.GrammarTypesNamespace
import net.akehurst.language.grammarTypemodel.api.META_INFO_DERIVED_FROM_GRAMMAR
import net.akehurst.language.grammarTypemodel.asm.GrammarTypesNamespaceSimple
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.compositeIfCanHoldObject
import net.akehurst.language.types.builder.META_INFO_BUILDER_COMPOSITE
import net.akehurst.language.types.builder.finaliseBuilderComposite
import net.akehurst.language.types.asm.ParameterDefinitionSimple
import net.akehurst.language.types.asm.PropertyDeclarationStored
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeArgumentSimple
import net.akehurst.language.util.cached

class AsmTransformSemanticAnalyser() : SemanticAnalyser<AsmTransformDomain, SentenceContext> {

    companion object {
        /** the codes of the expression issues that are found only when the rule's expressions are typed here (EP52, EP63) */
        private val CHECKED_EXPRESSION_ISSUES = setOf(
            ExpressionsIssues.EXP_018_NOT_AN_ALTERNATIVE, ExpressionsIssues.EXP_008_TO_ENUM_NOT_ON_STRING,
            ExpressionsIssues.EXP_009_NO_METHOD, ExpressionsIssues.EXP_010_METHOD_ARGUMENT_COUNT, ExpressionsIssues.EXP_017_MAP_KEY_TYPE,
            // DP33a: the fields of a tuple literal built against a property type with 'ref' marks
            ExpressionsIssues.EXP_039_TUPLE_FIELD_REFERENCE, ExpressionsIssues.EXP_040_TUPLE_FITS_SEVERAL
        ).map { it.code }.toSet()

        const val OPTION_CREATE_TYPES = "create-missing-types"
        const val OPTION_OVERRIDE_DEFAULT = "override-default-transform"

        private val OptionHolder.createTypes:Boolean get() = this[OPTION_CREATE_TYPES] ?: false
        private val OptionHolder.overrideDefault:Boolean get() = this[OPTION_OVERRIDE_DEFAULT]  ?: false

    }

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private val _resolvedReferences = mutableListOf<ResolvedReference>()

    private var _context: SentenceContext? = null
    private var _locationMap: LocationMap? = null
    // written rules that are not used (error given), their type is not computed:
    // a rule for a grammar rule the grammar does not have, or a further rule for a grammar rule that already has one (AT-Q4)
    private val _rulesNotUsed = mutableSetOf<AsmTransformationRule>()
    // type-only rules that cannot be converted (error given), they are not typed
    private val _typeOnlyRulesInError = mutableSetOf<AsmTransformationRule>()
    private var __asm: AsmTransformDomain? = null
    private val _asm: AsmTransformDomain get() = __asm!!
    //TODO: rework to allow use of proper items in context
    private val _typesDomain: TypesDomain get() = _context!!.findVisibleItemList("types") { _ -> true }.first().item as TypesDomain
    private val _grammarDomain: GrammarDomain get() = _context!!.findVisibleItemList("grammar") { _ -> true }.first().item as GrammarDomain

    // a type-only rule 'r: T' (with '#override-default-transform') renames the type of 'r' to 'T' (AT-Q2 B),
    // so the default transform is generated with 'T' as the type name of 'r', making 'T' the type wherever the default uses the type of 'r'
    private val transformFromGrammar = cached {
        val res = AsmTransformDomainDefault.fromGrammarDomain(_grammarDomain, configuration = TypeNamesForTypeOnlyRules(typeOnlyRuleNames()))
        _issues.addAllFrom(res.allIssues)
        res.asm!!
    }

    override fun clear() {
        _issues.clear()
        _resolvedReferences.clear()
        _context = null
        _locationMap = null
        _rulesNotUsed.clear()
        _typeOnlyRulesInError.clear()
        _copiedDefaultRules.clear()
        __asm = null
        transformFromGrammar.reset()
    }

    override fun analyse(
        sentenceIdentity: Any?,
        asm: AsmTransformDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        _context = options.sentenceContext
        _locationMap = locationMap
        __asm = asm
        checkOneRulePerGrammarRule(asm)
        if (null == _context) {
            _issues.warn(null, AsmTransformIssues.ATR_003_NO_CONTEXT, "No sentence context provided, semantic analysis cannot be performed")
        } else {
            (asm as AsmTransformDomainDefault).typesDomain = _typesDomain
            // M6 (David 29 Dec 2026): the given (supplied) types, never altered: '#create-missing-types' only creates new types
            _suppliedTypes.clear()
            _typesDomain.namespace.filter { it !is StdLibDefault }.forEach { ns -> ns.ownedTypes.forEach { _suppliedTypes.add(it) } }
            for (trns in asm.namespace) {
                for (trs in trns.definition) {
                    checkRulesNameGrammarRules(trs)
                }
            }
            for (trns in asm.namespace) {
                overrideDefaultNamespace(trns)
                for (trs in trns.definition) {
                    createMissingTypeNamespaces(trs)
                }
            }
            _typesDomain.resolveImports()

            for (trns in asm.namespace) {
                for (trs in trns.definition) {
                    overrideDefaultRuleSet(trs)
                    checkEveryRuleHasATransformRule(trs)
                    convertRulesThatSimplyRedefineDefaultType(trs)
                    resolveModifyRules(trs)
                    createMissingTypes(trs)

                    for (ref in trs.extends) {
                        val resolved = asm.resolveReference(ref)
                        when (resolved) {
                            null -> _issues.error(_locationMap?.get(trs), AsmTransformIssues.ATR_004_EXTENDS_NOT_FOUND, "Cannot resolve '${ref.reference.asString(".")}' in the context of '${ref.localNamespace.qualifiedName}'")
                        }
                    }
                    for (trr in trs.rule) {
                        if (trr in _rulesNotUsed || trr in _typeOnlyRulesInError) {
                            trr.resolveTypeAs(StdLibDefault.NothingType)
                            continue
                        }
                        val ti = typeFor(trs, trr) // always fetch the type, so that it gets created if need be TODO: maybe do type creation in separate phase!
                        trr.resolveTypeAs(ti)
                    }
                    checkCreatedObjectProperties(trs)
                    checkAssignedValueTypes(trs)
                    checkModifyClauses(trs)
                    checkRuleExpressionsStrict(trs)
                    checkAmbiguityNames(trs)
                }
            }
            // Part IV N1 (David 31 Dec 2026): the generated rules use the types of the written rules
            useWrittenRuleTypesInGeneratedRules()
            for (trns in asm.namespace) {
                for (trs in trns.definition) {
                    replaceUnionAlternativesWithTransformTypes(trs)
                    setUnionMemberIndexByOption(trs)
                }
            }
            for (trns in asm.namespace) {
                for (trs in trns.definition) {
                    checkTypeNames(trs)
                }
            }
            // the created properties (and tuple fields) whose type can hold an object are 'cmp', known once all types are created (TP21 a)
            finaliseBuilderComposite(_typesDomain)
            // in case new namespaces/types were created TODO: maybe only if OPTION_CREATE_TYPES specified
            _typesDomain.resolveImports()
        }
        asm.reportDuplicateDefinitionName(_issues, locationMap, "asm-transform", AsmTransformIssues.ATR_026_DUPLICATE_TRANSFORM)
        return SemanticAnalysisResultDefault(_resolvedReferences, _issues)
    }

    /**
     * as [TypeNamesForTypeOnlyRules], and a non-terminal (or embedded item) whose rule has a written rule of another type than the
     * generated one has the written rule's type (Part IV N1)
     */
    private class TypeNamesAndWrittenRuleTypes(
        names: Map<Pair<QualifiedName, GrammarRuleName>, SimpleName>,
        val written: Map<Pair<QualifiedName, GrammarRuleName>, TypeInstance>
    ) : Grammar2TypesDomainMapping by TypeNamesForTypeOnlyRules(names) {
        override fun writtenRuleTypeOrNull(grammar: QualifiedName, ruleName: GrammarRuleName): TypeInstance? = written[Pair(grammar, ruleName)]
    }

    /**
     * the written rules (in rule sets with '#override-default-transform') whose type is not the type generated for their grammar rule,
     * by (grammar, rule); rules in error, type-only rules and copied default rules are not written rules here
     */
    private fun writtenRuleTypesDifferentFromGenerated(): Map<Pair<QualifiedName, GrammarRuleName>, TypeInstance> {
        val result = mutableMapOf<Pair<QualifiedName, GrammarRuleName>, TypeInstance>()
        for (trns in _asm.namespace) {
            for (trs in trns.definition) {
                if (trs.options.overrideDefault.not()) continue
                val defRs = transformFromGrammar.value.findDefinitionByQualifiedNameOrNull(trs.qualifiedName) ?: continue
                val typeOnly = typeOnlyRules(trs).toSet()
                for (trr in trs.rule) {
                    if (trr.isResolved.not() || _copiedDefaultRules.any { it === trr } || trr in _rulesNotUsed || trr in _typeOnlyRulesInError || trr in typeOnly) continue
                    val rn = trr.grammarRule.key.asGrammarRuleName
                    val defRule = defRs.findOwnedRuleForGrammarRuleOrNull(rn)?.takeIf { it.isResolved } ?: continue
                    // a default rule used for a type-only rule, or a retyped default rule
                    if (defRule === trr) continue
                    val wt = trr.resolvedType
                    if (wt.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinition && wt.isNullable.not()) continue // in error
                    if (wt.signature(null, 0) == defRule.resolvedType.signature(null, 0)) continue
                    result[Pair(trs.qualifiedName, rn)] = wt
                }
            }
        }
        return result
    }

    /**
     * Part IV N1, R4 (David 31 Dec 2026): a non-terminal has the type of the transform's rule for it, written or generated,
     * everywhere (properties, tuple fields, list elements, optionals), so the generated rules and types that use a rule with a written
     * rule of another type are made again with the written rule's type: the default transform is generated again with those types,
     * the copied default rules are replaced by the new ones and the properties of the types cloned from the default transform get the new types.
     * The written rules are typed against the first default transform; a written rule whose type changes again because of this
     * (it reads a generated value whose type changed) is typed once more, at most a few times.
     */
    private fun useWrittenRuleTypesInGeneratedRules() {
        var written = writtenRuleTypesDifferentFromGenerated()
        var rounds = 0
        while (written.isNotEmpty() && rounds < 3) {
            rounds++
            val regenerated = AsmTransformDomainDefault.fromGrammarDomain(_grammarDomain, configuration = TypeNamesAndWrittenRuleTypes(typeOnlyRuleNames(), written))
            val regenAsm = regenerated.asm ?: return
            val regenTypes = regenAsm.typesDomain ?: return
            for (trns in _asm.namespace) {
                for (trs in trns.definition) {
                    if (trs.options.overrideDefault.not()) continue
                    val regenRs = regenAsm.findDefinitionByQualifiedNameOrNull(trs.qualifiedName) ?: continue
                    val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)
                    for (trr in trs.rule.toList()) {
                        if (_copiedDefaultRules.none { it === trr }) continue
                        // a choice rule keeps its type: the written alternatives' types replace its members (replaceUnionAlternativesWithTransformTypes)
                        if (grammar?.findAllGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)?.rhs is Choice) continue
                        val nr = regenRs.findOwnedRuleForGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)?.takeIf { it.isResolved } ?: continue
                        if (nr.resolvedType.signature(null, 0) == trr.resolvedType.signature(null, 0) && nr.expression.asString() == trr.expression.asString()) continue
                        val ntype = nr.resolvedType.findInOrCloneTo(_typesDomain)
                        val newRule = AsmTransformationRuleDefault(nr.expression)
                        newRule.grammarRule = ResolvableReferenceDefault(trr.grammarRule.key, trr.grammarRule.resolved)
                        trr.modifyClauses.forEach { newRule.addModifyClause(it) }
                        newRule.resolveTypeAs(ntype)
                        newRule.setUnionMemberIndexByOption(nr.unionMemberIndexByOption)
                        _copiedDefaultRules.removeAll { it === trr }
                        _copiedDefaultRules.add(newRule)
                        trs.setRule(newRule)
                    }
                }
            }
            // the properties of the generated types (cloned from the default transform, never a supplied type) get the types made again
            for (ns in _typesDomain.namespace) {
                if (ns !is GrammarTypesNamespace) continue
                val regenNs = regenTypes.findNamespaceOrNull(ns.qualifiedName) ?: continue
                for (t in ns.ownedTypes) {
                    // a union (of a choice rule) is not changed here, see above
                    if (isSupplied(t) || t !is StructuredType) continue
                    val rt = regenNs.findOwnedTypeOrNull(t.name) as? StructuredType ?: continue
                    for (rp in rt.property) {
                        if (rp !is PropertyDeclarationStored) continue
                        when (val p = t.findOwnedPropertyOrNull(rp.name)) {
                            // R4: a rule that gives no property by its grammar gives one with a written rule
                            null -> t.appendPropertyStored(rp.name, rp.typeInstance.findInOrCloneTo(_typesDomain), rp.characteristics)
                                .also { (it as? net.akehurst.language.types.asm.PropertyDeclarationAbstract)?.metaInfo?.putAll(rp.metaInfo) }
                            is PropertyDeclarationStored -> if (p.typeInstance.signature(null, 0) != rp.typeInstance.signature(null, 0)) {
                                p.replaceTypeInstance(rp.typeInstance.findInOrCloneTo(_typesDomain))
                            }
                            else -> Unit
                        }
                    }
                }
            }
            _typesDomain.resolveImports()
            // the written rules typed again, against the new generated rules
            val before = written
            for (trns in _asm.namespace) {
                for (trs in trns.definition) {
                    for (trr in trs.rule) {
                        if (trr.isResolved.not() || _copiedDefaultRules.any { it === trr } || trr in _rulesNotUsed || trr in _typeOnlyRulesInError) continue
                        if (Pair(trs.qualifiedName, trr.grammarRule.key.asGrammarRuleName) !in before) continue
                        trr.resolveTypeAs(typeFor(trs, trr))
                    }
                }
            }
            val again = writtenRuleTypesDifferentFromGenerated()
            written = when {
                again.keys == before.keys && again.all { (k, v) -> v.signature(null, 0) == before[k]?.signature(null, 0) } -> emptyMap()
                else -> again
            }
        }
    }

    /**
     * maps a grammar rule's type name to the name given by a type-only rule 'r: T',
     * other rules get the default name
     */
    private class TypeNamesForTypeOnlyRules(
        val names: Map<Pair<QualifiedName, GrammarRuleName>, SimpleName>
    ) : Grammar2TypesDomainMapping by Grammar2TransformRuleSet.defaultConfiguration {
        override fun typeNameFor(rule: GrammarRule): SimpleName =
            names[Pair(rule.grammar.qualifiedName, rule.name)] ?: Grammar2TransformRuleSet.defaultConfiguration.typeNameFor(rule)
    }

    /**
     * the type-only rules 'r: T' with a simple name 'T' in rule sets with '#override-default-transform'.
     * A rule is left out (with an error) if 'T' is the default type name of another rule of the grammar,
     * because the two types would become one.
     */
    private fun typeOnlyRuleNames(): Map<Pair<QualifiedName, GrammarRuleName>, SimpleName> {
        val result = mutableMapOf<Pair<QualifiedName, GrammarRuleName>, SimpleName>()
        for (trns in _asm.namespace) {
            for (trs in trns.definition) {
                if (trs.options.overrideDefault.not()) continue
                val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName) ?: continue
                for (trr in typeOnlyRules(trs)) {
                    val name = (trr.expression as RootExpression).name
                    if (name.isSimpleName.not()) continue // not expected, a qualified name is parsed as a navigation
                    val tn = SimpleName(name)
                    val other = grammar.resolvedGrammarRule.firstOrNull {
                        it.name != trr.grammarRule.key.asGrammarRuleName && it.isLeaf.not() && it.isSkip.not() && Grammar2TransformRuleSet.defaultConfiguration.typeNameFor(it) == tn
                    }
                    when (other) {
                        null -> result[Pair(grammar.qualifiedName, trr.grammarRule.key.asGrammarRuleName)] = tn
                        else -> {
                            _typeOnlyRulesInError.add(trr)
                            _issues.error(
                                locationOfRuleName(trr), AsmTransformIssues.ATR_005_TYPE_NAME_OF_OTHER_RULE,
                                "Cannot change the type of rule '${trr.grammarRule.key.asGrammarRuleName.value}' to '${tn.value}', it is the type of rule '${other.name.value}'"
                            )
                        }
                    }
                }
            }
        }
        return result
    }

    /** the written rules 'r: T' that only give the type */
    // a default rule copied into the rule set (e.g. 'r: children' for a list rule) is never a written type-only rule
    private fun typeOnlyRules(trs: AsmTransformRuleSet) =
        trs.rule.filter { it.expression is RootExpression && (it.expression as RootExpression).isSelf.not() && it !in _rulesNotUsed && it !in _copiedDefaultRules }

    /**
     * every written rule must be for a grammar rule of the grammar the rule set is for (AT-Q1).
     * Checked before the default rules are added, so only the written rules are checked.
     */
    /**
     * only one rule for a grammar rule (AT-Q4): the first is used, each further one is an error (2_architecture/keyed-collections.md KL7)
     */
    private fun checkOneRulePerGrammarRule(asm: AsmTransformDomain) {
        for (trs in asm.allDefinitions) {
            trs.rule.laterDuplicateList { it.grammarRule.key.asGrammarRuleName }.forEach { dup ->
                _rulesNotUsed.add(dup)
                _issues.error(locationOfRuleName(dup), AsmTransformIssues.ATR_002_DUPLICATE_RULE, "Rule '${dup.grammarRule.key.asGrammarRuleName.value}' is already transformed in '${trs.qualifiedName.value}'")
            }
        }
    }

    private fun checkRulesNameGrammarRules(trs: AsmTransformRuleSet) {
        val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)
        when (grammar) {
            // the namespace and name of a rule set are those of its grammar (AT-Q3)
            null -> _issues.error(
                _locationMap?.get(trs), AsmTransformIssues.ATR_006_NO_GRAMMAR,
                "No grammar '${trs.qualifiedName.value}' for asm-transform '${trs.name.value}' in namespace '${trs.namespace.qualifiedName.value}', the namespace and name of an asm-transform must be those of its grammar (grammars: ${_grammarDomain.allDefinitions.joinToString { it.qualifiedName.value }})"
            )

            else -> trs.rule.forEach { trr ->
                val gr = grammar.findAllGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)
                if (null != gr) trr.grammarRule.resolved = gr else trr.grammarRule.resolutionFailed()
                if (null == gr) {
                    _rulesNotUsed.add(trr)
                    _issues.error(
                        locationOfRuleName(trr), AsmTransformIssues.ATR_007_RULE_NOT_IN_GRAMMAR,
                        "Grammar '${grammar.qualifiedName.value}' has no rule '${trr.grammarRule.key.asGrammarRuleName.value}' (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')"
                    )
                }
            }
        }
    }

    /** the location of the grammar rule name at the start of a written transformation rule, null if not known */
    private fun locationOfRuleName(trr: AsmTransformationRule): InputLocation? =
        _locationMap?.getPropertyLocation(trr, "grammarRuleName")

    /**
     * Without '#override-default-transform' the transform has only the rules written,
     * so every (non leaf, non skip) rule of the grammar needs a transformation rule.
     */
    private fun checkEveryRuleHasATransformRule(trs: AsmTransformRuleSet) {
        when {
            trs.options.overrideDefault -> Unit
            else -> {
                val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)
                when (grammar) {
                    null -> Unit // no grammar for this rule set, nothing to check
                    else -> {
                        val extendedRules = trs.extends.mapNotNull { _asm.resolveReference(it) }.flatMap { it.rule.map { r -> r.grammarRule.key.asGrammarRuleName } }.toSet()
                        val missing = grammar.resolvedGrammarRule
                            .filter { it.isLeaf.not() && it.isSkip.not() }
                            .filter { (null != trs.findOwnedRuleForGrammarRuleOrNull(it.name)).not() && extendedRules.contains(it.name).not() }
                        missing.forEach { gr ->
                            _issues.error(
                                _locationMap?.get(trs), AsmTransformIssues.ATR_008_MISSING_RULE,
                                "No transformation rule for grammar rule '${gr.name.value}' in '${trs.qualifiedName.value}'"
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * a type-only rule 'r: T' keeps the default rule of 'r' and changes only its type (AT-Q2 B):
     * - 'T' a simple name: the type of 'r' is renamed to 'T' (done when the default transform is generated, see [transformFromGrammar]),
     *   so e.g. for a choice 'T' is the supertype of the alternatives, and the rule stays 'child[0]'
     * ('T' is always a simple name: a qualified name is parsed as a navigation expression, not as a type-only rule)
     * - an error if the default has no type of its own to rename (e.g. a leaf, or a choice of leaves, is a String)
     */
    private fun convertRulesThatSimplyRedefineDefaultType(trs: AsmTransformRuleSet) {
        val rulesToConvert = typeOnlyRules(trs).filter { it !in _typeOnlyRulesInError }
        when {
            trs.options.overrideDefault -> {
                findOrCreateGrammarTypeNamespace(trs.qualifiedName) //ensure type namespace exists
                rulesToConvert.forEach { trr ->
                    val expr = trr.expression as RootExpression
                    val pqn = expr.name.asPossiblyQualifiedName
                    val defRs = transformFromGrammar.value.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)
                    val defRule = defRs?.findOwnedRuleForGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)
                    // no default rule: the grammar has no such rule (error given in checkRulesNameGrammarRules) or there is no default rule set (error given in overrideDefaultRuleSet)
                    if (null == defRule) return@forEach
                    val defDecl = defRule.resolvedType.resolvedDefinitionOrNull
                    val defExpr = defRule.expression
                    val imported = importedDataTypeOrNull(trs, pqn)
                    when {
                        // the named type is a data type of an imported namespace: it is used, no new type is made (TF6, David 2026-12-24)
                        null != imported && defExpr is CreateObjectExpression -> useExistingTypeForRetypedRule(trs, trr, imported, defRule, defExpr)

                        // the default type was generated with the name given by the rule, use the default rule and its type
                        expr.name.isSimpleName && null != defDecl && defDecl.name == pqn.simpleName && (defDecl is DataType || defDecl is UnionType) -> {
                            trs.setRule(defRule)
                            findOrCloneFromDefaultTypeForTransformRule(defRule.resolvedType.qualifiedTypeName, trs, defRule)
                        }

                        defExpr is CreateObjectExpression -> retypeCreatedObject(trs, trr, pqn, defRule, defExpr)

                        else -> {
                            _typeOnlyRulesInError.add(trr)
                            _issues.error(
                                locationOfRuleName(trr), AsmTransformIssues.ATR_009_RETYPE_NOT_OWN_TYPE,
                                "Cannot change only the type of rule '${trr.grammarRule.key.asGrammarRuleName.value}' to '${expr.name}', its default type is '${displayName(defRule.resolvedType)}', which is not a type of its own"
                            )
                        }
                    }
                }
            }

            else -> when {
                rulesToConvert.isNotEmpty() -> {
                    _issues.error(locationOfRuleName(rulesToConvert.first()), AsmTransformIssues.ATR_010_OVERRIDE_DEFAULT_MISSING, "Transformation rules in '${trs.qualifiedName}' rewrite their type, but '${OPTION_OVERRIDE_DEFAULT}' is not specified")
                }
            }
        }
    }

    /** nonTerm: a.b.T  =>  nonTerm: a.b.T() { ... <prop assignments from default> ...  } */
    private fun retypeCreatedObject(trs: AsmTransformRuleSet, trr: AsmTransformationRule, pqn: PossiblyQualifiedName, defRule: AsmTransformationRule, defExpr: CreateObjectExpression) {
        val exprType = _typesDomain.findAsmTransformTypeOrNull(trs, pqn)?.type() ?: StdLibDefault.NothingType
        val clonedTypeDeclOrCreated = findOrCloneFromDefaultTypeForTransformRule(pqn, trs, trr)
        val newExpr = CreateObjectExpressionDefault(pqn, defExpr.constructorArguments, defExpr.typeArguments).also { it.propertyAssignments = defExpr.propertyAssignments }
        val newRule = asmTransformationRule(clonedTypeDeclOrCreated.type(), newExpr)
        newRule.grammarRule = ResolvableReferenceDefault(trr.grammarRule.key, trr.grammarRule.resolved)
        trs.setRule(newRule)
        //also ensure properties are transferred
        val defDecl = defRule.resolvedType.resolvedDefinition
        when {
            clonedTypeDeclOrCreated is StructuredType -> {
                val tocopy = defDecl.property.filter {
                    it is PropertyDeclarationStored && null == exprType.resolvedDefinition.findOwnedPropertyOrNull(it.name)
                }
                tocopy.forEach { clonedTypeDeclOrCreated.appendPropertyStored(it.name, it.typeInstance, it.characteristics) }
            }
        }
    }

    /** the data type named 'pqn' in a namespace imported by the rule set with 'import-types' (std is not searched) */
    private fun importedDataTypeOrNull(trs: AsmTransformRuleSet, pqn: PossiblyQualifiedName): DataType? =
        trs.importTypes
            .mapNotNull { _typesDomain.findNamespaceOrNull(it.asQualifiedName) }
            .filter { it.qualifiedName != trs.qualifiedName && it !is GrammarTypesNamespace }
            .firstNotNullOfOrNull { it.findOwnedTypeOrNull(pqn.simpleName) as? DataType }

    /**
     * nonTerm: T  where 'T' is an existing data type (e.g. from an imported namespace), not one of the grammar's own types.
     * The rule creates a 'T' with the property assignments of the default rule,
     * so every stored property of the default type must be a property of 'T' that can hold its value.
     */
    private fun useExistingTypeForRetypedRule(trs: AsmTransformRuleSet, trr: AsmTransformationRule, existing: DataType, defRule: AsmTransformationRule, defExpr: CreateObjectExpression) {
        val defDecl = defRule.resolvedType.resolvedDefinition
        val mismatches = defDecl.property.filterIsInstance<PropertyDeclarationStored>().mapNotNull { defProp ->
            val prop = existing.findAllPropertyOrNull(defProp.name)
            when {
                null == prop -> "it has no property '${defProp.name.value}'"
                defProp.typeInstance.conformsTo(prop.typeInstance).not() ->
                    "its property '${defProp.name.value}' has type '${displayName(prop.typeInstance)}', but the default transform gives '${displayName(defProp.typeInstance)}'"
                else -> null
            }
        }
        if (mismatches.isNotEmpty()) {
            _typeOnlyRulesInError.add(trr)
            _issues.error(
                locationOfRuleName(trr), AsmTransformIssues.ATR_011_RETYPE_PROPERTIES_DIFFER,
                "Cannot change only the type of rule '${trr.grammarRule.key.asGrammarRuleName.value}' to '${existing.qualifiedName.value}': ${mismatches.joinToString(", ")}"
            )
            return
        }
        val newExpr = CreateObjectExpressionDefault(existing.qualifiedName, defExpr.constructorArguments, defExpr.typeArguments).also { it.propertyAssignments = defExpr.propertyAssignments }
        val newRule = asmTransformationRule(existing.type(), newExpr)
        newRule.grammarRule = ResolvableReferenceDefault(trr.grammarRule.key, trr.grammarRule.resolved)
        trs.setRule(newRule)
        findOrCreateGrammarTypeNamespace(trs.qualifiedName).setTypeForGrammarRule(trr.grammarRule.key.asGrammarRuleName, existing.type())
    }

    /**
     * nonTerm: { T -> p := e ... }
     * the object from child[0] is modified, its properties 'p' are set, 'T' is the type of the grammar rule.
     * 'T' must exist (or is created with '#create-missing-types'), as must its properties 'p'.
     */
    private fun resolveModifyRules(trs: AsmTransformRuleSet) {
        val modifyRules = trs.rule.filterIsInstance<ModifyObjectRule>().filter { it !in _rulesNotUsed }
        if (modifyRules.isEmpty()) return
        val gtns = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
        val exprTypeResolver = ExpressionTypeResolver(_typesDomain, gtns, _issues, checkCreatedObjectProperties = false, typeLookup = typeLookupFor(trs), refReadsBeforeResolution = true)
        modifyRules.forEach { trr ->
            val pqn = trr.typeDefinition.key.asPossiblyQualifiedName
            val existing = _typesDomain.findAsmTransformTypeOrNull(trs, pqn)
                ?: transformFromGrammar.value.typesDomain?.findFirstDefinitionByPossiblyQualifiedNameOrNull(pqn)?.let { findOrCloneFromDefaultTypeForTransformRule(pqn, trs, trr) }
            val typeDecl = when {
                null != existing -> existing
                trs.options.createTypes -> findOrCloneFromDefaultTypeForTransformRule(pqn, trs, trr)
                else -> null
            }
            when (typeDecl) {
                null -> trr.typeDefinition.resolutionFailed()
                else -> trr.typeDefinition.resolved = typeDecl
            }
            when (typeDecl) {
                null -> _issues.error(
                    locationOfRuleName(trr), AsmTransformIssues.ATR_012_TYPE_NOT_FOUND,
                    "Type '${pqn.value}' not found (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')"
                )

                else -> {
                    trr.modifyStatements.forEach { ms ->
                        val propName = PropertyName(ms.variable.name)
                        when {
                            null != typeDecl.findAllPropertyOrNull(propName) -> Unit
                            trs.options.createTypes && typeDecl is StructuredType -> {
                                var propType = exprTypeResolver.typeFor(ms.rhs, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
                                if (propType == StdLibDefault.NothingType) {
                                    // not known here (e.g. a type created later): Any?, a value that is \$nothing included (Q4)
                                    propType = StdLibDefault.AnyType.nullable()
                                }
                                // 'cmp' decided once all types are built (TP4/TP20/TP21), see finaliseBuilderComposite
                                // 'var', as the properties of the types generated from a grammar (a stored property says 'val' or 'var', David 26 Dec 2026)
                                typeDecl.appendPropertyStored(propName, propType, compositeIfCanHoldObject(propType) + PropertyCharacteristic.READ_WRITE).also {
                                    (it as? PropertyDeclarationStored)?.metaInfo?.set(META_INFO_BUILDER_COMPOSITE, "true")
                                }
                            }

                            else -> _issues.error(
                                _locationMap?.get(ms) ?: locationOfRuleName(trr), AsmTransformIssues.ATR_013_PROPERTY_NOT_FOUND,
                                "Type '${typeDecl.qualifiedName.value}' has no property '${propName.value}' (set in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')"
                            )
                        }
                    }
                    trr.resolveTypeAs(typeDecl.type())
                }
            }
        }
    }

    /**
     * without '#create-missing-types' every property set by 'T() { p := e }' must be a property of 'T' (AT-Q5),
     * as for a modify rule (see [resolveModifyRules])
     */
    private fun checkCreatedObjectProperties(trs: AsmTransformRuleSet) {
        for (trr in trs.rule) {
            val expr = trr.expression
            if (expr !is CreateObjectExpression || trr.isResolved.not()) continue
            val typeDecl = trr.resolvedType.resolvedDefinitionOrNull as? StructuredType ?: continue // type not found: error given in typeFor
            // '#create-missing-types' adds the properties to a type the transform creates, never to a supplied type (M6, David 29 Dec 2026)
            if (trs.options.createTypes && isSupplied(typeDecl).not()) continue
            val grn = trr.grammarRule.key.asGrammarRuleName.value
            expr.propertyAssignments.forEach { ass ->
                val propName = PropertyName(ass.variable.name)
                if (null == typeDecl.findAllPropertyOrNull(propName)) {
                    when {
                        // a default rule copied by '#override-default-transform': located at the rule set (M6, as Part IV section F)
                        trr in _copiedDefaultRules -> _issues.error(
                            _locationMap?.get(trs), AsmTransformIssues.ATR_013_PROPERTY_NOT_FOUND.code,
                            "Type '${typeDecl.qualifiedName.value}' has no property '${propName.value}' (set by the default transformation rule for '$grn', '${trs.qualifiedName.value}' has no rule for it), a supplied type is not changed",
                            AsmTransformIssues.generatedRuleSuppliedTypeHint(grn)
                        )

                        else -> _issues.error(
                            _locationMap?.get(ass) ?: locationOfRuleName(trr), AsmTransformIssues.ATR_013_PROPERTY_NOT_FOUND,
                            "Type '${typeDecl.qualifiedName.value}' has no property '${propName.value}' (set in the transformation rule for '$grn')"
                        )
                    }
                }
            }
        }
    }

    /**
     * EP45: sets the static types of 'child[i]' and 'children' in [res] for the rule 'trr', from the items of its grammar rule:
     * a terminal or leaf is a String, a non-terminal has the type of the transformation rule for it.
     * A rule 'r = x?' has a nullable child[0], the children of a rule 'r = x*' are all of the type of x,
     * the children of a rule 'r = [x / s]*' are a ListSeparated.
     * EP51: groups, choices, optional items and lists inside a concatenation are parse nodes, typed from their own items (see [ParseNodeTypes]);
     * child[i] of a choice is the common supertype of item i of its alternatives, EP52 narrows it to one alternative.
     */
    private fun setChildTypes(res: ExpressionTypeResolver, trs: AsmTransformRuleSet, trr: AsmTransformationRule) {
        val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)
        val gr = grammar?.findAllGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)
        res.rootTypes = emptyMap()
        res.indexedRootTypes = emptyMap()
        res.selfNode = null
        if (null == grammar || null == gr) return
        val types = ParseNodeTypes(grammar, trs)
        when (val rhs = gr.rhs) {
            is net.akehurst.language.grammar.api.Concatenation -> {
                val itemTypes = rhs.items.map { types.valueType(it) }
                res.indexedRootTypes = mapOf(AsmTransformInterpreter.CHILD.value to { i: Int -> itemTypes.getOrNull(i) })
            }
            is net.akehurst.language.grammar.api.SimpleList -> types.valueType(rhs.item)?.let { t ->
                res.indexedRootTypes = mapOf(AsmTransformInterpreter.CHILD.value to { _: Int -> t })
                res.rootTypes = mapOf(AsmTransformInterpreter.CHILDREN.value to StdLibDefault.List.type(listOf(t.asTypeArgument)))
            }
            is net.akehurst.language.grammar.api.SeparatedList -> types.separatedChildrenType(rhs)?.let { t ->
                res.rootTypes = mapOf(AsmTransformInterpreter.CHILDREN.value to t)
            }
            is net.akehurst.language.grammar.api.OptionalItem -> types.valueType(rhs.item)?.let { t ->
                res.indexedRootTypes = mapOf(AsmTransformInterpreter.CHILD.value to { i: Int -> if (0 == i) t.nullable() else null })
            }
            // DP49: '\$ambiguity[k]' is the place of alternative k, what 'child' is in that alternative, \$nothing if it has no reading
            is net.akehurst.language.grammar.api.ChoiceAmbiguous -> {
                val places = rhs.alternative.map { alt ->
                    val itemTypes = types.alternativeItemTypes(alt)
                    ParseNodeType(AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, { i -> itemTypes.getOrNull(i) }, null, indexable = true).nullable()
                }
                res.indexedRootTypes = mapOf(AsmTransformInterpreter.AMBIGUITY.value to { k: Int -> places.getOrNull(k) })
            }
            is net.akehurst.language.grammar.api.Choice -> {
                val childType = types.choiceChildType(rhs)
                res.indexedRootTypes = mapOf(AsmTransformInterpreter.CHILD.value to childType)
                // EP52: 'when (\$alternative) { k -> ... }' types the children from alternative k
                res.selfNode = types.nodeType(rhs) as? ParseNodeType
            }
            else -> types.valueType(rhs)?.let { t -> res.indexedRootTypes = mapOf(AsmTransformInterpreter.CHILD.value to { i: Int -> if (0 == i) t else null }) }
        }
    }

    /**
     * EP51: the static types of the values in the parse tree of a rule, from the items of the grammar.
     * Inside a concatenation, a group, optional, list or choice is a parse node (with 'child', 'children', '\$alternative'),
     * typed by [ParseNodeType] from its own items.
     */
    private inner class ParseNodeTypes(val grammar: net.akehurst.language.grammar.api.Grammar, val trs: AsmTransformRuleSet) {

        /** the type of the value of [item] where it is an item of a concatenation, null if not known */
        fun valueType(item: net.akehurst.language.grammar.api.RuleItem): TypeInstance? = when (item) {
            is net.akehurst.language.grammar.api.Terminal -> StdLibDefault.String
            is NonTerminal -> {
                val rr = item.referencedRuleOrNull(grammar)
                when {
                    null == rr -> null
                    rr.isLeaf -> StdLibDefault.String
                    else -> trs.findAllRuleForGrammarRuleOrNull(rr.name)?.takeIf { it.isResolved }?.resolvedType
                        // a rule type that does not resolve (e.g. 'as Any' in a namespace that does not see std) gives no static type
                        ?.takeIf { null != it.resolvedDefinitionOrNull }
                }
            }

            is net.akehurst.language.grammar.api.Group,
            is net.akehurst.language.grammar.api.OptionalItem,
            is net.akehurst.language.grammar.api.ListOfItems,
            is net.akehurst.language.grammar.api.Choice,
            is net.akehurst.language.grammar.api.Concatenation -> nodeType(item)

            else -> null
        }

        /** the parse node whose children are given by [content] */
        fun nodeType(content: net.akehurst.language.grammar.api.RuleItem): TypeInstance = when (content) {
            is net.akehurst.language.grammar.api.Group -> nodeType(content.groupedContent)
            is net.akehurst.language.grammar.api.Concatenation -> {
                val itemTypes = content.items.map { valueType(it) }
                ParseNodeType(AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, { i -> itemTypes.getOrNull(i) }, null)
            }

            is net.akehurst.language.grammar.api.OptionalItem -> {
                val t = valueType(content.item)?.nullable()
                ParseNodeType(AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, { i -> if (0 == i) t else null }, null)
            }

            is net.akehurst.language.grammar.api.SeparatedList ->
                ParseNodeType(AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SEPARATED, { null }, separatedChildrenType(content))

            is net.akehurst.language.grammar.api.SimpleList -> {
                val t = valueType(content.item)
                ParseNodeType(AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, { t }, t?.let { StdLibDefault.List.type(listOf(it.asTypeArgument)) })
            }

            is net.akehurst.language.grammar.api.Choice -> ParseNodeType(
                AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, choiceChildType(content), null,
                content.alternative.map { alt ->
                    val itemTypes = alternativeItemTypes(alt)
                    ParseNodeType(AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, { i -> itemTypes.getOrNull(i) }, null)
                }
            )
            else -> {
                val t = valueType(content)
                ParseNodeType(AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, { i -> if (0 == i) t else null }, null)
            }
        }

        /** 'children' of a separated list: ListSeparated<E, item, separator>, E the join of the item and separator types */
        fun separatedChildrenType(list: net.akehurst.language.grammar.api.SeparatedList): TypeInstance? {
            val it = valueType(list.item) ?: return null
            val st = valueType(list.separator) ?: return null
            return StdLibDefault.ListSeparated.type(listOf(it.join(st).asTypeArgument, it.asTypeArgument, st.asTypeArgument))
        }

        /** the types of the children of a parse node holding alternative [alt] of a choice */
        fun alternativeItemTypes(alt: net.akehurst.language.grammar.api.RuleItem): List<TypeInstance?> = when (alt) {
            is net.akehurst.language.grammar.api.Concatenation -> alt.items.map { valueType(it) }
            else -> listOf(valueType(alt))
        }

        /** 'child[i]' of a choice: the common supertype of item i of each alternative (the parse node does not say which alternative statically) */
        fun choiceChildType(choice: net.akehurst.language.grammar.api.Choice): (Int) -> TypeInstance? {
            val alts = choice.alternative.map { alternativeItemTypes(it) }
            return { i ->
                val ts = alts.map { it.getOrNull(i) }
                when {
                    ts.isEmpty() || ts.any { null == it } -> null
                    else -> ts.map { it!! }.reduce { acc, t -> if (acc == t) acc else acc.join(t) }
                }
            }
        }
    }

    /**
     * EP51: a parse node typed from the grammar: 'child[i]' (and 'children[i]') has the type of item i, 'children' the type of the list of items
     * (where known, else the type of [base], a parse-node type)
     */
    private class ParseNodeType(
        val base: TypeInstance,
        val childType: (Int) -> TypeInstance?,
        val childrenType: TypeInstance?,
        /** the parse node for each alternative, where this is the parse node of a choice (EP52) */
        val alternatives: List<ParseNodeType>? = null,
        /** DP49: a place '\$ambiguity[k]', whose items are read by index ('\$ambiguity[k][i]') */
        val indexable: Boolean = false
    ) : TypeInstanceWithIndexedProperties, TypeInstance by base {
        override val asTypeArgument: TypeArgument get() = TypeArgumentSimple(this)
        override fun nullable(): TypeInstance = if (isNullable) this else ParseNodeType(base.nullable(), childType, childrenType, alternatives, indexable)
        override fun notNullable(): TypeInstance = if (isNullable) ParseNodeType(base.notNullable(), childType, childrenType, alternatives, indexable) else this
        override fun indexTypeOrNull(index: Int): TypeInstance? = if (indexable) childType(index) else null
        override val alternativeCount: Int? get() = alternatives?.size
        override fun alternativeOrNull(k: Int): TypeInstanceWithIndexedProperties? = alternatives?.getOrNull(k)
        override fun propertyTypeOrNull(name: String): TypeInstance? = when (name) {
            AsmTransformInterpreter.CHILDREN.value, AsmTransformInterpreter.CHILD.value -> childrenType
            else -> null
        }

        override fun indexedPropertyTypeOrNull(name: String, index: Int): TypeInstance? = when (name) {
            AsmTransformInterpreter.CHILDREN.value, AsmTransformInterpreter.CHILD.value -> childType(index)
            else -> null
        }

        override fun toString(): String = "ParseNode(${base.signature(null, 0)})"
    }

    /**
     * EP45 (David 2026-12-08/09): in a rule 'T() { p := e }' or a modify rule, the type of 'e' must conform to the type of property 'p'
     * ('child[i]' and 'children' are typed from the grammar rule, see [setChildTypes]).
     * An ERROR (David 2026-12-11; was a WARNING while the existing transforms were cleaned).
     * '&p := e' sets the reference of a 'ref' property (a name or a reference), 'p := e' its value (David 2026-12-18, TP14 a).
     * Not checked: a value typed '\$nothing', copied default rules.
     */
    /**
     * DP44a: records each field marked 'ref' of a tuple literal built directly in a property assignment (also in a field of such a tuple)
     * that the rule gives a name ('link := tuple { &dest := n }', n a String, List<String> or ReferenceKey), see [AsmTransformDomainDefault.namedMarkedTupleFields]
     */
    private fun recordNamedMarkedTupleFields(res: ExpressionTypeResolver, rhs: Expression, owner: TypeDefinition, path: List<String>, location: InputLocation?, where: String) {
        var e = rhs
        while (e is GroupExpression) e = e.expression
        val lit = e as? CreateTupleExpressionDefault ?: return
        val tt = lit.expectedTupleTypeOrNull ?: return
        for (f in lit.propertyAssignments) {
            val field = tt.typeArguments.firstOrNull { it.name.value == f.variable.name } ?: continue
            val fieldPath = path + f.variable.name
            when {
                field.isReference && f.isReference -> {
                    val t = res.typeFor(f.rhs, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
                    if (isNameOrReferenceType(t) && t.resolvedDefinitionOrNull != StdLibDefault.Reference) {
                        (_asm as? AsmTransformDomainDefault)?.namedMarkedTupleFields?.add(TupleFieldCoverage.NamedField(owner, fieldPath.joinToString("."), location, where))
                    }
                }

                f.isReference.not() -> recordNamedMarkedTupleFields(res, f.rhs, owner, fieldPath, location, where)
            }
        }
    }

    private fun checkAssignedValueTypes(trs: AsmTransformRuleSet) {
        // no grammar for the rule set (an ERROR reported elsewhere): 'child[i]' cannot be typed, so nothing to check
        if (null == _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)) return
        val gtns = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
        // its own issue holder: issues in the expressions are reported where the rules are typed and evaluated
        // but an unknown enum literal ('Kind.unknown') is a static ERROR here
        val resIssues = IssueHolder(LanguageProcessorPhase.ALL)
        val res = ExpressionTypeResolver(_typesDomain, gtns, resIssues, checkCreatedObjectProperties = false, typeLookup = typeLookupFor(trs), enumLiteralIssues = _issues, refReadsBeforeResolution = true)
        val nothing = NothingValueCheck(trs)
        for (trr in trs.rule) {
            if (trr.isResolved.not() || trr in _copiedDefaultRules) continue
            val assigns = when {
                trr is ModifyObjectRule -> trr.modifyStatements
                trr.expression is CreateObjectExpression -> (trr.expression as CreateObjectExpression).propertyAssignments
                else -> emptyList()
            }
            if (assigns.isEmpty()) continue
            val typeDecl = trr.resolvedType.resolvedDefinitionOrNull as? StructuredType ?: continue
            setChildTypes(res, trs, trr)
            // `{ u: T -> ... }` names the object being modified
            if (trr is ModifyObjectRule) trr.variableName?.let { res.rootTypes = res.rootTypes + (it to trr.resolvedType) }
            nothing.prepare(trr, res.rootTypes)
            for (ass in assigns) {
                val pd = typeDecl.findAllPropertyOrNull(PropertyName(ass.variable.name)) ?: continue // unknown property: reported elsewhere
                resIssues.clear()
                // DP33a: a tuple literal is built against the property type and takes its 'ref' marks
                val vt = res.typeFor(ass.rhs, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, expected = if (ass.isReference) null else pd.typeInstance)
                // EP52: a 'k' that is not an alternative in 'when (X.\$alternative) { k -> ... }' (the values are typed only here)
                // EP52: ...; 'toEnum' called on an enum-typed value (strong typing); EP63: a method the receiver type does not have, a Map key of the wrong type
                resIssues.errors.filter {
                    it.code in CHECKED_EXPRESSION_ISSUES
                }.forEach {
                    _issues.error(_locationMap?.get(ass) ?: locationOfRuleName(trr), it.code, "${it.message} (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')", it.hint)
                }
                recordNamedMarkedTupleFields(res, ass.rhs, typeDecl, listOf(ass.variable.name), _locationMap?.get(ass) ?: locationOfRuleName(trr), "the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}'")
                // '&p := e' sets the reference of a 'ref' property, 'p := e' its value (David 2026-12-18, TP14 a)
                val refIssue = ExpressionTypeResolver.referenceAssignmentIssueOrNull(ass.isReference, vt, pd, typeDecl.name.value)
                if (null != refIssue) {
                    _issues.error(_locationMap?.get(ass) ?: locationOfRuleName(trr), AsmTransformIssues.ATR_015_REFERENCE_ASSIGNMENT, "$refIssue (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')")
                    continue
                }
                // a value type that does not resolve (e.g. 'as T' with a type not visible from the grammar's namespace) is not checked here
                // nor is a property whose type does not resolve (e.g. a types definition without 'import std'), the types DSL reports that
                // A26: a value typed Nothing is either '$nothing' (checked against the property) or an expression whose type is not known
                // (its issue is reported where the rule expressions are typed), see [NothingValueCheck]
                if (vt == StdLibDefault.NothingType) {
                    if (ass.isReference.not() && isFullyResolved(pd.typeInstance) && nothing.isNothingValue(ass.rhs)) {
                        nothing.checkProperty(_locationMap?.get(ass) ?: locationOfRuleName(trr), ass.variable.name, pd, typeDecl.name.value,
                            "in the rule for '${trr.grammarRule.key.asGrammarRuleName.value}'")
                    }
                    continue
                }
                val fits = ass.isReference || null == vt.resolvedDefinitionOrNull || isFullyResolved(pd.typeInstance).not() || ExpressionTypeResolver.fitsStore(vt, pd.typeInstance)
                // a property derived from the grammar or created, changed into a 'ref' property later by the references definition (EP36/EP43):
                // then 'p := name' is an ERROR (DP32.7), given once the references definition is known
                val nameToInferred = ass.isReference.not() && "true" == pd.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR] && isNameOrReferenceType(vt)
                if (nameToInferred) recordNameGivenToInferredProperty(typeDecl, ass.variable.name, _locationMap?.get(ass) ?: locationOfRuleName(trr), "the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}'")
                val ok = fits || nameToInferred
                if (!ok) {
                    _issues.error(
                        _locationMap?.get(ass) ?: locationOfRuleName(trr), AsmTransformIssues.ATR_014_VALUE_TYPE,
                        "The value of '${ass.variable.name}' in the rule for '${trr.grammarRule.key.asGrammarRuleName.value}' has type '${vt.signature(null, 0)}', which does not conform to the type '${pd.typeInstance.signature(null, 0)}' of property '${typeDecl.name.value}.${pd.name.value}'"
                    )
                }
            }
        }
    }

    private fun recordNameGivenToInferredProperty(owner: TypeDefinition, propertyName: String, location: InputLocation?, where: String) {
        (_asm as? AsmTransformDomainDefault)?.namesGivenToInferredProperties?.add(AsmTransformDomainDefault.NameGivenToInferredProperty(owner, propertyName, location, where))
    }

    /**
     * A26 (David 28 Dec 2026): the expression typing gives Nothing both for '$nothing' and for an expression whose type is not known
     * (e.g. a property the type does not have, reported as an issue). Typed again strictly, an expression that gives Nothing with no issue
     * is a value Nothing, '$nothing', which a property that is not nullable cannot take (a static ERROR).
     */
    private inner class NothingValueCheck(private val trs: AsmTransformRuleSet) {
        private val issues = IssueHolder(LanguageProcessorPhase.ALL)
        private val res = ExpressionTypeResolver(
            _typesDomain, findOrCreateGrammarTypeNamespace(trs.qualifiedName), issues, strict = true, checkCreatedObjectProperties = false, typeLookup = typeLookupFor(trs)
        )

        fun prepare(trr: AsmTransformationRule, rootTypes: Map<String, TypeInstance>) {
            setChildTypes(res, trs, trr)
            res.rootTypes = rootTypes
        }

        fun isNothingValue(expr: Expression): Boolean {
            issues.clear()
            val t = res.typeFor(expr, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
            return t == StdLibDefault.NothingType && issues.all.isEmpty()
        }

        fun checkProperty(location: InputLocation?, propertyName: String, pd: PropertyDeclaration, typeName: String, where: String) {
            if (pd.typeInstance.isNullable.not()) {
                _issues.error(
                    location, AsmTransformIssues.ATR_027_NOTHING_TO_NON_NULLABLE,
                    "The value of '$propertyName' is always \$nothing, but property '$typeName.${pd.name.value}' of type '${pd.typeInstance.signature(null, 0)}' is not nullable ($where)"
                )
            }
        }
    }

    /**
     * DP49 (Part IV 'A rule for an || rule' (1), (2)), static ERRORs: in a rule for an '||' rule 'child', 'children' and '\$alternative'
     * (ATR-029, use '\$ambiguity[k]'); '\$ambiguity' in any other rule, or not indexed by a literal number of an alternative (ATR-030);
     * 'X.\$alternative' for a child X that is an inline '||' choice (ATR-029). The body of a 'with' and of a lambda is about another value.
     */
    private fun checkAmbiguityNames(trs: AsmTransformRuleSet) {
        val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName) ?: return
        for (trr in trs.rule) {
            if (trr in _copiedDefaultRules) continue
            val gr = grammar.findAllGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName) ?: continue
            val rhs = gr.rhs
            val numAlternatives = (rhs as? net.akehurst.language.grammar.api.ChoiceAmbiguous)?.alternative?.size
            val rule = "in the transformation rule for '${gr.name.value}'"
            val loc = locationOfRuleName(trr)
            fun ambiguousItem(index: Int): Boolean {
                val items = (rhs as? net.akehurst.language.grammar.api.Concatenation)?.items ?: listOf(rhs)
                var item = items.getOrNull(index)
                while (item is net.akehurst.language.grammar.api.Group) item = item.groupedContent
                return item is net.akehurst.language.grammar.api.ChoiceAmbiguous
            }
            fun literalIndex(p: NavigationPart?): Long? = (((p as? IndexOperation)?.indices?.singleOrNull() as? LiteralExpression)?.value as? Long)
            fun visit(e: Expression?) {
                fun visitPart(p: NavigationPart) {
                    when (p) {
                        is MethodCall -> p.arguments.forEach { visit(it) }
                        is IndexOperation -> p.indices.forEach { visit(it) }
                        else -> Unit
                    }
                }
                when (e) {
                    null -> Unit
                    is RootExpression -> when {
                        e.name == AsmTransformInterpreter.AMBIGUITY.value -> _issues.error(
                            loc, AsmTransformIssues.ATR_030_AMBIGUITY_PLACE,
                            if (null == numAlternatives) "'${e.name}' is only in a rule for an '||' rule ($rule)" else "'${e.name}' must be indexed by the number of an alternative, '${e.name}[k]' ($rule)"
                        )
                        null != numAlternatives && e.name in setOf(AsmTransformInterpreter.CHILD.value, AsmTransformInterpreter.CHILDREN.value, AsmTransformInterpreter.ALTERNATIVE.value) ->
                            _issues.error(loc, AsmTransformIssues.ATR_029_NO_SINGLE_ALTERNATIVE, "'${e.name}' is not there in a rule for the '||' rule '${gr.name.value}', it has a place for each alternative ($rule)")
                    }
                    is NavigationExpression -> {
                        val st = e.start
                        if (st is RootExpression && st.name == AsmTransformInterpreter.AMBIGUITY.value) {
                            val k = literalIndex(e.parts.firstOrNull())
                            when {
                                null == numAlternatives -> _issues.error(loc, AsmTransformIssues.ATR_030_AMBIGUITY_PLACE, "'${st.name}' is only in a rule for an '||' rule ($rule)")
                                null == k -> _issues.error(loc, AsmTransformIssues.ATR_030_AMBIGUITY_PLACE, "'${st.name}' must be indexed by a literal number of an alternative, '${st.name}[k]' ($rule)")
                                k < 0 || k >= numAlternatives -> _issues.error(
                                    loc, AsmTransformIssues.ATR_030_AMBIGUITY_PLACE,
                                    "'${st.name}[$k]': '${gr.name.value}' has $numAlternatives alternatives, '${st.name}[0]' to '${st.name}[${numAlternatives - 1}]' ($rule)"
                                )
                            }
                            e.parts.drop(1).forEach { visitPart(it) }
                        } else {
                            // 'child[i].\$alternative' where item i is an inline '||' choice
                            if (null == numAlternatives && st is RootExpression && st.name == AsmTransformInterpreter.CHILD.value && 2 == e.parts.size
                                && (e.parts[1] as? PropertyCall)?.propertyName == AsmTransformInterpreter.ALTERNATIVE.value
                            ) {
                                val i = literalIndex(e.parts[0])
                                if (null != i && ambiguousItem(i.toInt())) _issues.error(
                                    loc, AsmTransformIssues.ATR_029_NO_SINGLE_ALTERNATIVE,
                                    "'child[$i].${AsmTransformInterpreter.ALTERNATIVE.value}': item $i of '${gr.name.value}' is an '||' choice, its value holds all its readings ($rule)"
                                )
                            }
                            visit(st)
                            e.parts.forEach { visitPart(it) }
                        }
                    }
                    is WithExpression -> visit(e.withContext)
                    is WhenExpression -> {
                        visit(e.subject); e.options.forEach { visit(it.condition); visit(it.expression) }; visit(e.elseOption.expression)
                    }
                    is CreateObjectExpression -> {
                        e.constructorArguments.forEach { visit(it.rhs) }; e.propertyAssignments.forEach { visit(it.rhs) }
                    }
                    is CreateTupleExpression -> e.propertyAssignments.forEach { visit(it.rhs) }
                    is InfixExpression -> e.expressions.forEach { visit(it) }
                    is FunctionCall -> e.arguments.forEach { visit(it) }
                    is CastExpression -> visit(e.expression)
                    is PrefixExpression -> visit(e.expression)
                    is GroupExpression -> visit(e.expression)
                    is TernaryConditionExpression -> {
                        visit(e.condition); visit(e.trueExpression); visit(e.falseExpression)
                    }
                    else -> Unit
                }
            }
            visit(trr.expression)
            (trr as? ModifyObjectRule)?.modifyStatements?.forEach { visit(it.rhs) }
            trr.modifyClauses.forEach { c -> c.modifyStatements.forEach { visit(it.rhs) } }
        }
    }

    /**
     * EP68 (David 2026-12-18): each rule expression is also typed strictly (e.g. a property or method the type does not have);
     * the issues found are ERRORs (EP54, David 22 Dec 2026; were WARNINGs while the SysML/KerML transforms were cleaned, EP69-EP72).
     * An issue already reported as an ERROR (see [checkAssignedValueTypes]) is not repeated.
     */
    private fun checkRuleExpressionsStrict(trs: AsmTransformRuleSet) {
        // no grammar for the rule set (an ERROR reported elsewhere): 'child[i]' cannot be typed
        if (null == _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)) return
        val gtns = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
        val resIssues = IssueHolder(LanguageProcessorPhase.ALL)
        val res = ExpressionTypeResolver(_typesDomain, gtns, resIssues, strict = true, checkCreatedObjectProperties = false, typeLookup = typeLookupFor(trs), refReadsBeforeResolution = true)
        val reported = _issues.errors.map { it.message }.toSet()
        // a rule 'r: T' gives only the type (checked in convertRulesThatSimplyRedefineDefaultType), 'T' is not an expression to type
        val typeOnly = typeOnlyRules(trs).toSet()
        for (trr in trs.rule) {
            if (trr.isResolved.not() || trr in _copiedDefaultRules || trr in _rulesNotUsed || trr in _typeOnlyRulesInError || trr in typeOnly) continue
            setChildTypes(res, trs, trr)
            // `{ u: T -> ... }` names the object being modified
            if (trr is ModifyObjectRule) trr.variableName?.let { res.rootTypes = res.rootTypes + (it to trr.resolvedType) }
            resIssues.clear()
            res.typeFor(trr.expression, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
            // each keeps the code and hint of the expression issue
            resIssues.errors.map { Pair("${it.message} (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')", it) }.distinctBy { it.first }
                .filter { it.first !in reported }
                .forEach { (msg, i) -> _issues.error(locationOfRuleName(trr), i.code, msg, i.hint) }
        }
    }

    /**
     * Modify clauses (David 2026-12-11), `r: ... modify (target) { u: T -> p := e }`, all ERRORs:
     * 'T' must be found; the elements of the target (typed with `$result` = the type of the rule) must be able to be a 'T';
     * each 'p' must be a property of 'T' (derived ones are reported by [checkTypeNames]), and 'e' must conform to its type (as EP44/EP45).
     */
    private fun checkModifyClauses(trs: AsmTransformRuleSet) {
        val lookup = typeLookupFor(trs)
        val gtns = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
        val resIssues = IssueHolder(LanguageProcessorPhase.ALL)
        val res = ExpressionTypeResolver(_typesDomain, gtns, resIssues, checkCreatedObjectProperties = false, typeLookup = lookup, enumLiteralIssues = _issues, refReadsBeforeResolution = true)
        val nothing = NothingValueCheck(trs)
        for (trr in trs.rule) {
            if (trr.modifyClauses.isEmpty() || trr.isResolved.not() || trr in _copiedDefaultRules || trr in _rulesNotUsed) continue
            for (clause in trr.modifyClauses) {
                val loc = _locationMap?.get(clause) ?: locationOfRuleName(trr)
                val rule = "in a modify clause of the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}'"
                val typeDef = lookup(clause.typeDefinition.key.asPossiblyQualifiedName)
                if (null != typeDef) clause.typeDefinition.resolved = typeDef else clause.typeDefinition.resolutionFailed()
                if (null == typeDef) {
                    _issues.error(loc, AsmTransformIssues.ATR_016_MODIFY_TYPE_NOT_FOUND, "Type '${clause.typeDefinition.key.asString(".")}' not found ($rule)")
                    continue
                }
                val t = typeDef.type()
                setChildTypes(res, trs, trr)
                res.rootTypes = res.rootTypes + (AsmTransformInterpreter.RESULT to trr.resolvedType)
                resIssues.clear()
                val targetType = res.typeFor(clause.target, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
                val elementType = when {
                    isCollectionType(targetType) -> targetType.typeArguments.singleOrNull()?.type
                    else -> targetType
                }
                val elDecl = elementType?.resolvedDefinitionOrNull
                val canMatch = null == elementType || null == elDecl || elementType == StdLibDefault.NothingType
                        || elDecl == StdLibDefault.AnyType.resolvedDefinitionOrNull
                        || t.conformsTo(elementType.notNullable()) || elementType.notNullable().conformsTo(t)
                if (!canMatch) {
                    _issues.error(loc, AsmTransformIssues.ATR_018_MODIFY_TARGET_TYPE, "The target of the modify clause gives '${elementType.signature(null, 0)}', which can never be a '${typeDef.qualifiedName.value}' ($rule)")
                }
                val st = typeDef as? StructuredType
                clause.variableName?.let { res.rootTypes = res.rootTypes + (it to t) }
                nothing.prepare(trr, res.rootTypes)
                for (ass in clause.modifyStatements) {
                    val pd = st?.findAllPropertyOrNull(PropertyName(ass.variable.name))
                    if (null == pd) {
                        _issues.error(_locationMap?.get(ass) ?: loc, AsmTransformIssues.ATR_017_MODIFY_PROPERTY_NOT_FOUND, "Type '${typeDef.qualifiedName.value}' has no property '${ass.variable.name}' ($rule)")
                        continue
                    }
                    resIssues.clear()
                    val vt = res.typeFor(ass.rhs, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE, expected = if (ass.isReference) null else pd.typeInstance)
                    if (null != st) recordNamedMarkedTupleFields(res, ass.rhs, st, listOf(ass.variable.name), _locationMap?.get(ass) ?: loc, rule)
                    // '&p := e' sets the reference of a 'ref' property, 'p := e' its value (David 2026-12-18, TP14 a)
                    val refIssue = ExpressionTypeResolver.referenceAssignmentIssueOrNull(ass.isReference, vt, pd, typeDef.name.value)
                    if (null != refIssue) {
                        _issues.error(_locationMap?.get(ass) ?: loc, AsmTransformIssues.ATR_015_REFERENCE_ASSIGNMENT, "$refIssue ($rule)")
                        continue
                    }
                    // A26: '$nothing' is checked against the property, an expression of unknown type is reported where it is typed
                    if (vt == StdLibDefault.NothingType) {
                        if (ass.isReference.not() && isFullyResolved(pd.typeInstance) && nothing.isNothingValue(ass.rhs)) {
                            nothing.checkProperty(_locationMap?.get(ass) ?: loc, ass.variable.name, pd, typeDef.name.value, rule)
                        }
                        continue
                    }
                    val fits = ass.isReference || null == vt.resolvedDefinitionOrNull || ExpressionTypeResolver.fitsStore(vt, pd.typeInstance)
                    // see the same check in the rules above (EP36/EP43, DP32.7)
                    val nameToInferred = ass.isReference.not() && "true" == pd.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR] && isNameOrReferenceType(vt)
                    if (nameToInferred) recordNameGivenToInferredProperty(typeDef, ass.variable.name, _locationMap?.get(ass) ?: loc, rule)
                    val ok = fits || nameToInferred
                    if (!ok) {
                        _issues.error(
                            _locationMap?.get(ass) ?: loc, AsmTransformIssues.ATR_014_VALUE_TYPE,
                            "The value of '${ass.variable.name}' has type '${vt.signature(null, 0)}', which does not conform to the type '${pd.typeInstance.signature(null, 0)}' of property '${typeDef.name.value}.${pd.name.value}' ($rule)"
                        )
                    }
                }
            }
        }
    }

    /**
     * EP49 (David 2026-12-09): every type named inside the expressions of the rules of 'trs' ('T()', 'as T', 'is T', type arguments,
     * declared variable types) must be found by [findAsmTransformTypeOrNull], else an ERROR (not left to the evaluation).
     * The type of a rule ('r: T() {...}', '{ T -> ...}') is checked where the rule is typed.
     * BT4 (David 2026-12-11): a property set in a rule or in a created object ('T() { p := e }') must not be derived ('drv'), else an ERROR;
     * a transformation sets the stored properties a derived property is computed from.
     * B25-E check A1 (F6): nor may it be 'idn', or a property of a value type: only the constructor sets those (ATR-030).
     */
    private fun checkTypeNames(trs: AsmTransformRuleSet) {
        val lookup = typeLookupFor(trs)
        for (trr in trs.rule) {
            if (trr in _copiedDefaultRules || trr in _rulesNotUsed || trr in _typeOnlyRulesInError) continue
            val reported = mutableSetOf<String>()
            fun derived(type: TypeDefinition?, assigns: List<VariableAssignmentStatement>) {
                val st = type as? StructuredType ?: return
                for (ass in assigns) {
                    val pd = st.findAllPropertyOrNull(PropertyName(ass.variable.name)) ?: continue // unknown property: reported elsewhere
                    if (pd.isDerived) {
                        _issues.error(
                            _locationMap?.get(ass) ?: locationOfRuleName(trr), AsmTransformIssues.ATR_019_DERIVED_PROPERTY_SET,
                            "Property '${st.name.value}.${pd.name.value}' is derived, it cannot be set (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')"
                        )
                    } else if (pd.isReadOnly && null != net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOf(pd)) {
                        // issue #84 (TE5, W15 iv; Part IV modify clauses): an initialised 'val' is set by its initialiser only
                        _issues.error(
                            _locationMap?.get(ass) ?: locationOfRuleName(trr), ExpressionsIssues.EXP_154_INITIALISED_VAL_SET,
                            "Property '${st.name.value}.${pd.name.value}' is a 'val' with an initialiser, so it cannot be set (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')"
                        )
                    } else if (pd.isIdentity || st is ValueType) {
                        // B25-E check A1 (F6): only the constructor sets an 'idn' property or a property of a value type
                        _issues.error(
                            _locationMap?.get(ass) ?: locationOfRuleName(trr), AsmTransformIssues.ATR_031_CONSTRUCTOR_ONLY_PROPERTY,
                            "Property '${st.name.value}.${pd.name.value}' is ${if (pd.isIdentity) "'idn'" else "a property of a value type"}, only the constructor sets it (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')"
                        )
                    }
                }
            }
            fun report(name: PossiblyQualifiedName) {
                if (null == lookup(name) && reported.add(name.value)) {
                    _issues.error(locationOfRuleName(trr), AsmTransformIssues.ATR_012_TYPE_NOT_FOUND, "Type '${name.value}' not found (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}')")
                }
            }

            fun typeRef(tr: TypeReference?) {
                when (tr) {
                    null -> Unit
                    is NamedTypeReference -> {
                        report(tr.typeName)
                        tr.typeArguments.forEach { typeRef(it) }
                    }

                    is UnionTypeReference -> tr.alternatives.forEach { typeRef(it) }
                    is TupleTypeReference -> tr.field.forEach { typeRef(it.typeRef) }
                }
            }

            fun expr(e: Expression?, isRuleExpression: Boolean = false) {
                when (e) {
                    null -> Unit
                    is CreateObjectExpression -> {
                        if (isRuleExpression.not()) report(e.possiblyQualifiedTypeName)
                        derived(if (isRuleExpression && trr.isResolved) trr.resolvedType.resolvedDefinitionOrNull else lookup(e.possiblyQualifiedTypeName), e.propertyAssignments)
                        e.constructorArguments.forEach { expr(it) }
                        e.propertyAssignments.forEach { expr(it) }
                    }

                    is VariableAssignmentStatement -> {
                        typeRef(e.variable.typeRef); expr(e.rhs)
                    }

                    is CreateTupleExpression -> e.propertyAssignments.forEach { expr(it) }
                    is OnExpression -> {
                        expr(e.expression); e.propertyAssignments.forEach { expr(it) }
                    }

                    is NavigationExpression -> {
                        expr(e.start)
                        e.parts.forEach { p ->
                            when (p) {
                                is MethodCall -> {
                                    p.typeArguments.forEach { typeRef(it) }; p.arguments.forEach { expr(it) }
                                }

                                is IndexOperation -> p.indices.forEach { expr(it) }
                                else -> Unit
                            }
                        }
                    }

                    is FunctionCall -> e.arguments.forEach { expr(it) }
                    is LambdaExpression -> expr(e.expression)
                    is StatementBlockExpression -> {
                        e.assignment.forEach { expr(it) }; expr(e.expression)
                    }

                    is WithExpression -> {
                        expr(e.withContext); expr(e.expression)
                    }

                    is WhenExpression -> {
                        e.options.forEach { expr(it.condition); expr(it.expression) }; expr(e.elseOption.expression)
                    }

                    is TernaryConditionExpression -> {
                        expr(e.condition); expr(e.trueExpression); expr(e.falseExpression)
                    }

                    is InfixExpression -> e.expressions.forEach { expr(it) }
                    is PrefixExpression -> expr(e.expression)
                    is CastExpression -> {
                        expr(e.expression); typeRef(e.targetType)
                    }

                    is TypeTestExpression -> {
                        expr(e.expression); typeRef(e.targetType)
                    }

                    is TypeReferenceExpression -> typeRef(e.targetType) // EP53: the type operand of 'as'/'is' in an infix chain

                    is GroupExpression -> expr(e.expression)
                    else -> Unit
                }
            }
            when (trr) {
                is ModifyObjectRule -> {
                    if (trr.isResolved) derived(trr.resolvedType.resolvedDefinitionOrNull, trr.modifyStatements)
                    trr.modifyStatements.forEach { expr(it) }
                }
                else -> expr(trr.expression, isRuleExpression = true)
            }
            // modify clauses: their own type is checked by checkModifyClauses
            trr.modifyClauses.forEach { clause ->
                expr(clause.target)
                derived(lookup(clause.typeDefinition.key.asPossiblyQualifiedName), clause.modifyStatements)
                clause.modifyStatements.forEach { expr(it) }
            }
        }
    }

    /** EP49: type names in the rules of 'trs' */
    private fun typeLookupFor(trs: AsmTransformRuleSet): (PossiblyQualifiedName) -> TypeDefinition? = { name -> _typesDomain.findAsmTransformTypeOrNull(trs, name) }

    private fun typeFor(trs: AsmTransformRuleSet, trr: AsmTransformationRule): TypeInstance {
        // A TrRule needs to know the target type because this type is used
        // to define the type for a grammar Rule
        // thus only certain expressions are valid.
        val expr = trr.expression
        val gtns = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
        val exprTypeResolver = ExpressionTypeResolver(_typesDomain, gtns, _issues, checkCreatedObjectProperties = false, typeLookup = typeLookupFor(trs), refReadsBeforeResolution = true)
        val exprType = when {
            trr.isResolved -> trr.resolvedType
            expr is CreateObjectExpression -> {
                val t = exprTypeResolver.typeFor(expr, StdLibDefault.AnyType)
                when {
                    StdLibDefault.NothingType != t -> t
                    // an existing type from the transform generated from the grammar
                    null != transformFromGrammar.value.typesDomain?.findFirstDefinitionByPossiblyQualifiedNameOrNull(expr.possiblyQualifiedTypeName) ->
                        findOrCloneFromDefaultTypeForTransformRule(expr.possiblyQualifiedTypeName, trs, trr).type()

                    else -> {
                        _issues.error(
                            locationOfRuleName(trr), AsmTransformIssues.ATR_012_TYPE_NOT_FOUND,
                            "Type '${expr.possiblyQualifiedTypeName.value}' for rule '${trr.grammarRule.key.asGrammarRuleName.value}' not found"
                        )
                        StdLibDefault.NothingType
                    }
                }
            }

            // self is the parse node of the rule (as for the property assignments of a created object), so 'children', 'child', '\$alternative' can be used;
            // they, and the places '\$ambiguity[k]' of an '||' rule, are typed from the grammar rule (Part IV, DP49)
            expr is CreateTupleExpression -> {
                setChildTypes(exprTypeResolver, trs, trr)
                exprTypeResolver.typeFor(expr, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
            }
            expr is CastExpression -> {
                setChildTypes(exprTypeResolver, trs, trr)
                exprTypeResolver.typeFor(expr, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
            }
            else -> unsupportedRuleExpression(trr)
        }
        return exprType
    }

    private fun unsupportedRuleExpression(trr: AsmTransformationRule): TypeInstance {
        _issues.error(
            locationOfRuleName(trr), AsmTransformIssues.ATR_020_RULE_TYPE_UNKNOWN,
            "The type of rule '${trr.grammarRule.key.asGrammarRuleName.value}' cannot be determined from '${trr.expression}'"
        )
        return StdLibDefault.NothingType
    }

    /**
     * find type for 'typePqn' in default-transform-from-grammar
     * if it exists, clone it into type-domain for this transform
     * else create or find grammar-type-namespace and create new datatype for 'typePqn'
     */
    private fun findOrCloneFromDefaultTypeForTransformRule(typePqn: PossiblyQualifiedName, trs: AsmTransformRuleSet, trr: AsmTransformationRule): TypeDefinition {
        val grmDecl = transformFromGrammar.value.typesDomain?.findFirstDefinitionByPossiblyQualifiedNameOrNull(typePqn)
        grmDecl?.let { cloneSupertypesFromDefault(it) }
        val provided = grmDecl?.let { providedTypeOfOtherKind(it) }
        if (null != provided) {
            // the provided type is used as the type of the rule (David U20 A)
            (provided.namespace as? GrammarTypesNamespace)?.setTypeForGrammarRule(trr.grammarRule.key.asGrammarRuleName, provided.type())
            return provided
        }
        val clonedTypeDeclOrCreated = grmDecl?.findInOrCloneTo(_typesDomain) ?: let {
            // need a grammarTypeNamespace
            val gtns = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
            // a provided type of another kind (e.g. an interface) is used as it is (David U20 A),
            // an error is given only if an object of it must be created
            val t = gtns.findOwnedTypeOrNull(typePqn.simpleName)?.takeIf { it !is DataType }
                ?: gtns.findOwnedDataTypeOrCreate(typePqn.simpleName)
            // no need to setTypeForGrammarRule, it is done later
            // gtns.setTypeForGrammarRule(trr.grammarRule.key.asGrammarRuleName, t.type())
            t
        }
        // if type was cloned (in findInOrCloneTo), it will not have had the tyoe for grammar rule set
        when (clonedTypeDeclOrCreated.namespace) {
            is GrammarTypesNamespace -> {
                //TODO: should really use clone of type from original!
                (clonedTypeDeclOrCreated.namespace as GrammarTypesNamespace).setTypeForGrammarRule(trr.grammarRule.key.asGrammarRuleName, clonedTypeDeclOrCreated.type())
            }
        }

        return clonedTypeDeclOrCreated
    }

    /**
     * a type with the qualified name of the default type 'grmDecl' is already in the types (e.g. provided in a types string),
     * but it is a different kind of type (e.g. an interface where the default type is a data type).
     * The provided type is then used for the rule (David U20 A), an error is given only if an object of it must be created.
     */
    private fun providedTypeOfOtherKind(grmDecl: TypeDefinition): TypeDefinition? {
        val existing = _typesDomain.findNamespaceOrNull(grmDecl.namespace.qualifiedName)?.findOwnedTypeOrNull(grmDecl.name)
        return when {
            null == existing -> null
            grmDecl is DataType && existing !is DataType -> existing
            grmDecl is UnionType && existing !is UnionType -> existing // e.g. a data type provided with the name of a choice rule default union
            else -> null
        }
    }

    /**
     * a type created by '#create-missing-types' in the rule 'r: T() { ... }' gets the supertypes that,
     * in the default transform, the type of rule 'r' has (NC4, matched by rule) and the type named 'T' has (NC2 a, matched by name),
     * e.g. the type of an alternative of a choice rule is a subtype of the type of the choice rule.
     * A supertype is the type with that qualified name in the types (e.g. an interface provided in a types string, David U20 A),
     * else it is cloned from the default transform.
     */
    private fun addSupertypesFromDefault(t: DataType, trs: AsmTransformRuleSet, trr: AsmTransformationRule) {
        val byRule = transformFromGrammar.value.findNamespaceOrNull(trs.namespace.qualifiedName)?.findVisibleDefinitionOrNull(trs.name)
            ?.findOwnedRuleForGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)?.let { if (it.isResolved) it.resolvedType.resolvedDefinitionOrNull else null }
        val byName = transformFromGrammar.value.typesDomain?.findFirstDefinitionByPossiblyQualifiedNameOrNull(t.qualifiedName)
        listOfNotNull(byRule, byName).distinct().forEach { addSupertypesOf(t, it) }
    }

    private fun addSupertypesOf(t: DataType, grmDecl: TypeDefinition) {
        grmDecl.supertypes.forEach { st ->
            val stDecl = st.resolvedDefinitionOrNull ?: return@forEach
            cloneSupertypesFromDefault(stDecl)
            val target = _typesDomain.findNamespaceOrNull(stDecl.namespace.qualifiedName)?.findOwnedTypeOrNull(stDecl.name)
                ?: stDecl.findInOrCloneTo(_typesDomain)
            when (target) {
                is DataType -> {
                    t.addSupertype(target.type())
                    target.addSubtype(t.type())
                }

                is InterfaceType -> {
                    t.addSupertype(target.type())
                    if (target.subtypes.none { it.resolvedDefinitionOrNull == t }) target.addSubtype(t.type())
                }

                else -> Unit // e.g. a union, the alternatives are given by the union
            }
        }
    }

    /**
     * the supertypes of a type from the default transform must also exist,
     * even if the rule that created them was overridden (e.g. a choice rule whose type is rewritten)
     */
    private fun cloneSupertypesFromDefault(grmDecl: TypeDefinition) {
        grmDecl.supertypes.forEach { st ->
            st.resolvedDefinitionOrNull?.let { stDecl ->
                cloneSupertypesFromDefault(stDecl)
                when (providedTypeOfOtherKind(stDecl)) {
                    null -> stDecl.findInOrCloneTo(_typesDomain)
                    else -> Unit // the provided type is used (David U20 A)
                }
            }
        }
    }

    /**
     * The default type of a choice rule can be a union of the (distinct) default types of its alternatives.
     * When the transform gives the rule of an alternative another type (e.g. 'literal: LiteralExpression() { ... }',
     * created by '#create-missing-types' or provided in a types definition), that type replaces the default type
     * of that alternative in the union (NC7), so that e.g. 'child[0] as Expression' gives the object.
     * The union members are then the distinct types of the alternatives, and the copied rule is replaced by a rule
     * typed by this union with its own map from option to member.
     * Only for a union copied from the default transform (by '#override-default-transform'), and only for
     * alternatives whose transform rule is written by the user.
     */
    private fun replaceUnionAlternativesWithTransformTypes(trs: AsmTransformRuleSet) {
        if (trs.options.overrideDefault.not()) return
        val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName) ?: return
        for (trr in trs.rule.toList()) {
            if (_copiedDefaultRules.none { it === trr } || trr.isResolved.not() || trr !is AsmTransformationRuleDefault) continue
            val defaultType = trr.resolvedType.resolvedDefinitionOrNull as? UnionType ?: continue
            // the clone in the types of this transform, not the union of the default transform
            val union = _typesDomain.findTypeByQualifiedNameOrNull(defaultType.qualifiedName) as? UnionType ?: continue
            val choice = grammar.findAllGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)?.rhs as? Choice ?: continue
            val defaultMap = trr.unionMemberIndexByOption
            if (choice.alternative.size != defaultMap.size) continue
            // the member of each option: the type of the rule written for the option, else the default member
            val memberOfOption = choice.alternative.mapIndexed { i, item ->
                val default = union.alternatives.getOrNull(defaultMap[i])
                val altRuleName = (item as? NonTerminal)?.ruleReference
                val altRule = altRuleName?.let { trs.findAllRuleForGrammarRuleOrNull(it) }
                val written = when {
                    null == altRule || _copiedDefaultRules.any { it === altRule } || altRule.isResolved.not() -> null
                    null == altRule.resolvedType.resolvedDefinitionOrNull -> null
                    altRule.resolvedType.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinition -> null
                    else -> altRule.resolvedType
                }
                written ?: default
            }
            if (memberOfOption.any { null == it }) continue
            val members = memberOfOption.map { it!! }.distinct()
            if (members == union.alternatives) continue
            union.setAlternatives(members)
            // a rule of its own (the default rule is shared with the default transform), typed by the union of this transform
            val newRule = AsmTransformationRuleDefault(trr.expression)
            newRule.grammarRule = ResolvableReferenceDefault(trr.grammarRule.key, trr.grammarRule.resolved)
            trr.modifyClauses.forEach { newRule.addModifyClause(it) }
            newRule.resolveTypeAs(union.type(emptyList(), trr.resolvedType.isNullable))
            newRule.setUnionMemberIndexByOption(unionMemberIndexByOption(union, memberOfOption))
            _copiedDefaultRules.removeAll { it === trr }
            _copiedDefaultRules.add(newRule)
            trs.setRule(newRule)
        }
    }

    /**
     * For each written rule whose type is a union and whose grammar rule is a choice, map each option of the choice
     * to the union member that the value of the option has (rules made from the grammar have the map already).
     * Where the rule's value is the value of the option ('child[0] as U'), an option whose type is known, is not a member and does not conform
     * to U is an ERROR (David 1 Jan 2027: an option typed U itself, or a union of some members, gives values of U).
     */
    private fun setUnionMemberIndexByOption(trs: AsmTransformRuleSet) {
        val grammar = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName) ?: return
        val types = ParseNodeTypes(grammar, trs)
        val defaultRs = transformFromGrammar.value.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)
        for (trr in trs.rule) {
            if (trr.isResolved.not() || _copiedDefaultRules.any { it === trr } || trr in _rulesNotUsed || trr in _typeOnlyRulesInError) continue
            // a default rule used for a rule that only names its type has the map already
            if (trr.unionMemberIndexByOption.isNotEmpty()) continue
            val union = trr.resolvedType.resolvedDefinitionOrNull as? UnionType ?: continue
            val choice = grammar.findAllGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)?.rhs as? Choice ?: continue
            val defaultRule = defaultRs?.findAllRuleForGrammarRuleOrNull(trr.grammarRule.key.asGrammarRuleName)?.takeIf { it.isResolved }
            val defaultUnion = defaultRule?.resolvedType?.resolvedDefinitionOrNull as? UnionType
            val optionType = choice.alternative.mapIndexed { i, alt ->
                val t = when (alt) {
                    is net.akehurst.language.grammar.api.Terminal, is NonTerminal -> types.valueType(alt)
                    else -> null
                }
                // e.g. a concatenation: the tuple type of the option in the default transform
                t ?: defaultUnion?.let { du -> defaultRule.unionMemberIndexByOption.getOrNull(i)?.let { du.alternatives.getOrNull(it) } }
            }
            val map = unionMemberIndexByOption(union, optionType)
            trr.setUnionMemberIndexByOption(map)
            if (isChild0Cast(trr.expression)) {
                map.forEachIndexed { i, m ->
                    val ot = optionType[i]
                    // an option whose type is the union itself (or conforms to it in another way, e.g. a union of its members) is a value of the union
                    if (-1 == m && null != ot && ot.conformsTo(trr.resolvedType).not()) {
                        _issues.error(
                            locationOfRuleName(trr), AsmTransformIssues.ATR_021_NOT_UNION_MEMBER,
                            "Option ${i} of rule '${trr.grammarRule.key.asGrammarRuleName.value}' has type '${displayName(ot)}', which is not a member of union '${union.qualifiedName.value}'"
                        )
                    }
                }
            }
        }
    }

    /** 'child[0] as T' (or 'as?') */
    private fun isChild0Cast(expr: Expression): Boolean {
        if (expr !is CastExpression) return false
        val nav = expr.expression as? NavigationExpression ?: return false
        val start = nav.start as? RootExpression ?: return false
        if (start.name != AsmTransformInterpreter.CHILD.value || nav.parts.size != 1) return false
        val idx = nav.parts[0] as? IndexOperation ?: return false
        val lit = idx.indices.singleOrNull() as? LiteralExpression ?: return false
        return lit.value == 0L || lit.value == 0
    }

    private fun overrideDefaultNamespace(ns: AsmTransformNamespace) {
        when {
            ns.options.overrideDefault -> {
                val grmNs = transformFromGrammar.value.findNamespaceOrNull(ns.qualifiedName)
                when (grmNs) {
                    null -> _issues.error(_locationMap?.get(ns), AsmTransformIssues.ATR_022_NO_DEFAULT_NAMESPACE, "No default namespace with name '${ns.qualifiedName}' found, can't override it")
                    else -> {
                        for (grmTrs in grmNs.definition) {
                            when {
                                null != ns.findOwnedDefinitionOrNull(grmTrs.name) -> Unit // overridden do not copy default
                                else -> {
                                    // create expected TransformRuleSet,
                                    // just create empty because rules maybe overridden - covered in overrideDefaultRuleSet
                                    ns.createOwnedTransformRuleSet(grmTrs.name, grmTrs.extends.map { it.cloneTo(ns) }, OptionHolderDefault())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun findOrCreateGrammarTypeNamespace(qn: QualifiedName): GrammarTypesNamespace {
        val tns = _typesDomain.findNamespaceOrNull(qn) as GrammarTypesNamespace?
            ?: GrammarTypesNamespaceSimple.findOrCreateGrammarNamespace(_typesDomain, qn).also { tns ->
                transformFromGrammar.value.typesDomain?.findNamespaceOrNull(tns.qualifiedName)?.let { gtns ->
                    gtns.import.forEach { tns.addImport(it) }
                }
                _typesDomain.addNamespace(tns)
            }
        // imports may have been added after the domain's imports were resolved (e.g. for a rule set that extends another),
        // unresolved imports would make simple std names such as in 'as Real' not resolve
        @Suppress("UNCHECKED_CAST")
        tns.resolveImports(_typesDomain as net.akehurst.language.base.api.Domain<net.akehurst.language.base.api.Namespace<TypeDefinition>, TypeDefinition>)
        return tns
    }

    private fun createMissingTypeNamespaces(trs: AsmTransformRuleSet) {
        when {
            trs.options.createTypes -> findOrCreateGrammarTypeNamespace(trs.qualifiedName)
        }
    }

    // default rules copied into rule sets by '#override-default-transform' (not written by the user)
    private val _copiedDefaultRules = mutableSetOf<AsmTransformationRule>()

    /** M6: the types given to the transform (a types definition), before any is created or cloned from the default transform; never altered */
    private val _suppliedTypes = mutableListOf<TypeDefinition>()
    private fun isSupplied(t: TypeDefinition?): Boolean = null != t && _suppliedTypes.any { it === t }

    /** a rule set that 'trs' extends (transitively) has a rule, written by the user (not a copied default), for grammar rule 'name' */
    private fun isWrittenInExtended(trs: AsmTransformRuleSet, name: GrammarRuleName, visited: MutableSet<AsmTransformRuleSet> = mutableSetOf()): Boolean =
        trs.extends.mapNotNull { _asm.resolveReference(it) }.any { ext ->
            when {
                visited.add(ext).not() -> false
                else -> when (val r = ext.findOwnedRuleForGrammarRuleOrNull(name)) {
                    null -> isWrittenInExtended(ext, name, visited)
                    else -> _copiedDefaultRules.none { it === r }
                }
            }
        }

    private fun overrideDefaultRuleSet(trs: AsmTransformRuleSet) {
        when {
            trs.options.overrideDefault -> {
                val grmRs = transformFromGrammar.value.findNamespaceOrNull(trs.namespace.qualifiedName)?.findVisibleDefinitionOrNull(trs.name)
                when (grmRs) {
                    null -> when (_grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)) {
                        null -> Unit // no grammar for the rule set, error given in checkRulesNameGrammarRules
                        else -> _issues.error(_locationMap?.get(trs), AsmTransformIssues.ATR_023_NO_DEFAULT_RULESET, "No default ruleset with name '${trs.qualifiedName}' found")
                    }
                    else -> {
                        val ownRuleNames = _grammarDomain.findDefinitionByQualifiedNameOrNull(trs.qualifiedName)?.grammarRule?.map { it.name }?.toSet() ?: emptySet()
                        for (grmRl in grmRs.rule) {
                            when {
                                (null != trs.findOwnedRuleForGrammarRuleOrNull(grmRl.grammarRule.key.asGrammarRuleName)) -> Unit  // overridden, do not copy default rule
                                // the default rule of an inherited grammar rule re-derived in this grammar (EP31 b):
                                // a rule written for it in an extended rule set is used, not this default
                                grmRl.grammarRule.key.asGrammarRuleName !in ownRuleNames && isWrittenInExtended(trs, grmRl.grammarRule.key.asGrammarRuleName) -> Unit
                                else -> {
                                    // rule not overridden so use default rule
                                    checkCopiedDefaultRuleCreatesDataType(trs, grmRl)
                                    _copiedDefaultRules.add(grmRl)
                                    trs.setRule(grmRl)
                                    // and its type, which is in the types of the default transform
                                    findOrCloneFromDefaultTypeForTransformRule(grmRl.resolvedType.qualifiedTypeName, trs, grmRl)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Part IV section F (David 29 Dec 2026): the default rule copied for a grammar rule with no written rule ('#override-default-transform')
     * creates an object of the rule's type; if the types of this transform have a type of that name that is not a data type
     * (e.g. an interface), that is ATR-024 for the default rule, located at the written rule set (which has no rule for the grammar rule)
     */
    private fun checkCopiedDefaultRuleCreatesDataType(trs: AsmTransformRuleSet, grmRl: AsmTransformationRule) {
        val expr = grmRl.expression as? CreateObjectExpression ?: return
        val existing = findOrCreateGrammarTypeNamespace(trs.qualifiedName).findOwnedTypeOrNull(expr.possiblyQualifiedTypeName.simpleName) ?: return
        val grn = grmRl.grammarRule.key.asGrammarRuleName.value
        if (existing is DataType) {
            if (isSupplied(existing)) checkCopiedDefaultRuleAgainstSuppliedType(trs, grmRl, expr, existing, grn)
            return
        }
        _issues.error(
            _locationMap?.get(trs), AsmTransformIssues.ATR_024_CANNOT_CREATE.code,
            "Cannot create an object of '${existing.qualifiedName.value}' (in the default transformation rule for '$grn', '${trs.qualifiedName.value}' has no rule for it): ${if (existing is InterfaceType) "it is an interface" else "it is not a data type"}",
            AsmTransformIssues.generatedRuleCannotCreateHint(grn, expr.possiblyQualifiedTypeName.simpleName.value)
        )
    }

    /**
     * M6 (David 29 Dec 2026): a supplied data type with the name of the type of a copied default rule is used as written, not changed;
     * each property the default rule sets must be declared and its (default) type conform, and some constructor must need only what the
     * rule gives; otherwise errors about that rule, located at the written rule set
     */
    private fun checkCopiedDefaultRuleAgainstSuppliedType(trs: AsmTransformRuleSet, grmRl: AsmTransformationRule, expr: CreateObjectExpression, supplied: DataType, grn: String) {
        val hint = AsmTransformIssues.generatedRuleSuppliedTypeHint(grn)
        val loc = _locationMap?.get(trs)
        val defaultType = grmRl.resolvedType.resolvedDefinitionOrNull as? StructuredType
        val given = mutableSetOf<String>()
        for (ass in expr.propertyAssignments) {
            val pn = PropertyName(ass.variable.name)
            given.add(pn.value)
            val pd = supplied.findAllPropertyOrNull(pn)
            val defaultPropType = defaultType?.findAllPropertyOrNull(pn)?.typeInstance
            when {
                null == pd -> _issues.error(
                    loc, AsmTransformIssues.ATR_013_PROPERTY_NOT_FOUND.code,
                    "Type '${supplied.qualifiedName.value}' has no property '${pn.value}' (set by the default transformation rule for '$grn', '${trs.qualifiedName.value}' has no rule for it), a supplied type is not changed", hint
                )
                null == defaultPropType || null == pd.typeInstance.resolvedDefinitionOrNull || null == defaultPropType.resolvedDefinitionOrNull -> Unit
                // EP27: a written name stored in a 'ref' property
                pd.isReference && (defaultPropType.conformsTo(StdLibDefault.String.nullable()) || defaultPropType.isListOrListSeparatedType()) -> Unit
                // compare by qualified names: the default type is in the types of the default transform, the supplied one in these types
                conformsByName(defaultPropType, pd.typeInstance).not() -> _issues.error(
                    loc, AsmTransformIssues.ATR_014_VALUE_TYPE.code,
                    "Property '${pn.value}' of supplied type '${supplied.qualifiedName.value}' has type '${displayName(pd.typeInstance)}' but the default transformation rule for '$grn' gives it a value of type '${displayName(defaultPropType)}'", hint
                )
            }
        }
        val ctors = supplied.constructors
        if (ctors.isNotEmpty() && ctors.none { c -> c.parameters.all { p -> null != p.defaultValue || (null != p.property && p.name.value in given) } }) {
            val missing = ctors.first().parameters.filter { p -> null == p.defaultValue && (null == p.property || p.name.value !in given) }.map { it.name.value }
            _issues.error(
                loc, AsmTransformIssues.ATR_024_CANNOT_CREATE.code,
                "Cannot create an object of supplied type '${supplied.qualifiedName.value}' in the default transformation rule for '$grn': it does not give constructor parameter(s) ${missing.joinToString { "'$it'" }}", hint
            )
        }
    }

    private fun TypeInstance.isListOrListSeparatedType(): Boolean =
        this.resolvedDefinitionOrNull == StdLibDefault.List || this.resolvedDefinitionOrNull == StdLibDefault.ListSeparated

    /** [actual] conforms to [declared], the type names looked up in these types (the default transform's types are another domain) */
    private fun conformsByName(actual: TypeInstance, declared: TypeInstance): Boolean {
        if (actual.isNullable && declared.isNullable.not()) return false
        val a = _typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(actual.qualifiedTypeName) ?: return true
        val d = declared.resolvedDefinitionOrNull ?: return true
        return a == d || a.conformsTo(d)
    }

    /** a type with the name of the created object exists in the namespace, but it is not a data type (e.g. an interface), so no object of it can be created */
    private fun isNotDataType(ns: GrammarTypesNamespace, expr: CreateObjectExpression): Boolean {
        val existing = ns.findOwnedTypeOrNull(expr.possiblyQualifiedTypeName.simpleName)
        return null != existing && existing !is DataType
    }

    /** qualified name if the type resolves, else the name as written plus a note (qualifiedTypeName throws for a type that does not resolve) */
    private fun displayName(ti: TypeInstance): String = when (ti.resolvedDefinitionOrNull) {
        null -> "${ti.typeName.value} (not resolved)"
        else -> ti.qualifiedTypeName.value
    } + if (ti.isNullable) "?" else ""

    /** String or List<String>: the type of a name as written, which assigned to a 'ref' property gives an unresolved reference (EP27) */
    /** a written name or a Reference, which a 'ref' property stores as a reference (EP27, EP45) */
    private fun isNameOrReferenceType(t: TypeInstance): Boolean = isWrittenNameType(t) || t.resolvedDefinitionOrNull == StdLibDefault.Reference

    private fun isFullyResolved(t: TypeInstance): Boolean = null != t.resolvedDefinitionOrNull && t.typeArguments.all { isFullyResolved(it.type) }

    private fun isCollectionType(t: TypeInstance): Boolean = t.resolvedDefinitionOrNull?.let { it == StdLibDefault.Collection || it.conformsTo(StdLibDefault.Collection) } == true

    private fun isWrittenNameType(t: TypeInstance): Boolean = t.conformsTo(StdLibDefault.String.nullable())
            || (t.resolvedDefinitionOrNull == StdLibDefault.List && t.typeArguments.singleOrNull()?.type?.conformsTo(StdLibDefault.String.nullable()) == true)

    private fun createMissingTypes(trs: AsmTransformRuleSet) {
        when {
            trs.options.createTypes -> {
                // first create every missing type, so that the property types below see all of them
                // (e.g. 'as List<Reference>' in one rule finds the type 'Reference' created by a later rule, not std.Reference)
                val gtnsForCreate = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
                for (trr in trs.rule) {
                    if (trr in _rulesNotUsed || trr.isResolved) continue
                    val expr = trr.expression
                    if (expr is CreateObjectExpression && isNotDataType(gtnsForCreate, expr).not()) {
                        val isNew = null == gtnsForCreate.findOwnedTypeOrNull(expr.possiblyQualifiedTypeName.simpleName)
                        val t = gtnsForCreate.findOwnedDataTypeOrCreate(expr.possiblyQualifiedTypeName.simpleName)
                        if (isNew) addSupertypesFromDefault(t, trs, trr)
                    }
                }
                for (trr in trs.rule) {
                    if (trr in _rulesNotUsed) continue
                    val expr = trr.expression
                    val exprPqn = when {
                        trr.isResolved -> trr.resolvedType.qualifiedTypeName
                        expr is CreateObjectExpression && isNotDataType(findOrCreateGrammarTypeNamespace(trs.qualifiedName), expr) -> {
                            val existing = findOrCreateGrammarTypeNamespace(trs.qualifiedName).findOwnedTypeOrNull(expr.possiblyQualifiedTypeName.simpleName)
                            _issues.error(
                                locationOfRuleName(trr), AsmTransformIssues.ATR_024_CANNOT_CREATE,
                                "Cannot create an object of '${expr.possiblyQualifiedTypeName.value}' (in the transformation rule for '${trr.grammarRule.key.asGrammarRuleName.value}'): ${if (existing is InterfaceType) "it is an interface" else "it is not a data type"}"
                            )
                            null
                        }

                        expr is CreateObjectExpression -> {
                            val gtns = findOrCreateGrammarTypeNamespace(trs.qualifiedName)
                            val exprTypeResolver = ExpressionTypeResolver(_typesDomain, gtns, _issues, checkCreatedObjectProperties = false, typeLookup = typeLookupFor(trs), refReadsBeforeResolution = true)
                            val isNew = null == gtns.findOwnedTypeOrNull(expr.possiblyQualifiedTypeName.simpleName)
                            val t = gtns.findOwnedDataTypeOrCreate(expr.possiblyQualifiedTypeName.simpleName)
                            if (isNew) addSupertypesFromDefault(t, trs, trr)
                            // M6: a supplied type is never altered, the properties the rule sets are checked (checkCreatedObjectProperties)
                            if (isSupplied(t).not()) {

                            val params = expr.constructorArguments.map { ass ->
                                val pName = TmParameterName(ass.variable.name)
                                var pType = exprTypeResolver.typeFor(ass.rhs, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
                                if (pType == StdLibDefault.NothingType) {
                                    // not known here (e.g. a type created later): Any?, a value that is \$nothing included (Q4)
                                    pType = StdLibDefault.AnyType.nullable()
                                }
                                ParameterDefinitionSimple(pName, pType, null)
                            }
                            t.addConstructor(params)

                            expr.propertyAssignments.forEach { ass ->
                                val propName = PropertyName(ass.variable.name)
                                var propType = exprTypeResolver.typeFor(ass.rhs, AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE)
                                if (propType == StdLibDefault.NothingType) {
                                    // not known here (e.g. a type created later): Any?, a value that is \$nothing included (Q4)
                                    propType = StdLibDefault.AnyType.nullable()
                                }
                                val existingProp = t.findOwnedPropertyOrNull(propName)
                                when {
                                    null == existingProp -> {
                                        // 'var', as the properties of the types generated from a grammar (a stored property says 'val' or 'var', David 26 Dec 2026)
                                        val characteristics = compositeIfCanHoldObject(propType) + PropertyCharacteristic.READ_WRITE
                                        val pd = t.appendPropertyStored(propName, propType, characteristics)
                                        // 'cmp' decided once all types are built (TP4/TP20/TP21), see finaliseBuilderComposite
                                        (pd as? PropertyDeclarationStored)?.metaInfo?.set(META_INFO_BUILDER_COMPOSITE, "true")
                                        // EP43 (David 2026-12-06): a created property is inferred, like one derived from the grammar,
                                        // so a 'property p refers-to T' line changes it to a 'ref' property (EP36)
                                        (pd as? PropertyDeclarationStored)?.metaInfo?.set(META_INFO_DERIVED_FROM_GRAMMAR, "true")
                                    }

                                    else -> when {
                                        existingProp.typeInstance == propType -> {
                                            //all ok
                                        }

                                        propType.conformsTo(existingProp.typeInstance) -> {
                                            // also OK
                                        }

                                        // EP27: a written name (String or List<String>) assigned to a 'ref' property is stored as an unresolved reference
                                        existingProp.isReference && isWrittenNameType(propType) -> {
                                            // also OK
                                        }
                                        // existingProp.typeInstance.conformsTo(propType) -> {
                                        //     // need to change type of prop to propType
                                        //     //TODO
                                        // }
                                        else -> _issues.error(
                                            _locationMap?.get(ass) ?: locationOfRuleName(trr), AsmTransformIssues.ATR_025_INCOMPATIBLE_CREATED_PROPERTY,
                                            "Trying to create missing property '${propName}: ${displayName(propType)}', '${t.qualifiedName}' already contains incompatible property '${existingProp.name}: ${displayName(existingProp.typeInstance)}'."
                                        )
                                    }
                                }
                            }
                            }
                            expr.possiblyQualifiedTypeName
                        }

                        expr is CreateTupleExpression -> StdLibDefault.TupleType.qualifiedName
                        // a cast to a union ('as A | B') has no single type to find or create
                        expr is CastExpression -> (expr.targetType as? NamedTypeReference)?.typeName
                        else -> null // error issue given in typeFor
                    }
                    exprPqn?.let { findOrCloneFromDefaultTypeForTransformRule(exprPqn, trs, trr) }
                }
            }
        }
    }
}