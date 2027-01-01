/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.m2mTransform.api.M2mTransformAbstractRule
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.extendsRule
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.kotlinx.issues.api.IssueCode
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.agl.m2mTransform.processor.interpreter.TargetValueTypes
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.m2mTransform.api.M2mTransformPatternRule
import net.akehurst.language.m2mTransform.api.RuleCall
import net.akehurst.language.m2mTransform.api.RuleWhenMappingHoldsForAll
import net.akehurst.language.m2mTransform.api.RuleWhenRelationHoldsForAll
import net.akehurst.language.m2mTransform.api.RuleWhen
import net.akehurst.language.m2mTransform.api.RuleWhereCallMappingForAll
import net.akehurst.language.m2mTransform.api.RuleWhereCallRelationForAll
import net.akehurst.language.m2mTransform.api.RuleWhereForAll
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.grammarTypemodel.api.META_INFO_DERIVED_FROM_GRAMMAR
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.m2mTransform.api.M2mTransformRule
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.MethodName
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.m2mTransform.api.M2MTransformMapping
import net.akehurst.language.m2mTransform.api.M2MTransformRelation
import net.akehurst.language.m2mTransform.api.PropertyTemplateRhs
import net.akehurst.language.m2mTransform.api.ObjectTemplate
import net.akehurst.language.m2mTransform.api.CollectionTemplate
import net.akehurst.language.m2mTransform.api.CollectionTemplateGap
import net.akehurst.language.m2mTransform.api.CollectionPart
import net.akehurst.language.m2mTransform.api.CollectionPartCombination
import net.akehurst.language.m2mTransform.api.CollectionPartElement
import net.akehurst.language.m2mTransform.api.CollectionPartSegment
import net.akehurst.language.m2mTransform.api.CollectionCombinationKind
import net.akehurst.language.types.api.CollectionType
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.m2mTransform.api.PropertyTemplate
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.m2mTransform.api.M2MTransformTable
import net.akehurst.language.expressions.api.LiteralExpression
import net.akehurst.language.expressions.api.CreateObjectExpression
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.ExpressionExt.freeVariables
import net.akehurst.language.expressions.asm.asWritten
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.m2mTransform.api.PropertyTemplateExpression
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TupleType
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeParameterReference

/** DP61: as a domain argument of a call, "some partner exists" */
private const val SOMETHING = "\$something"

class M2mTransformSemanticAnalyser : SemanticAnalyser<M2mTransformDomain, SentenceContext> {

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)

    override fun clear() {
        _issues.clear()
    }

    private val _typeNames = mutableMapOf<M2mTransformRuleSet, M2mTypeNames>()
    private val _ambiguousTypeNameReported = mutableSetOf<Triple<M2mTransformRuleSet, SimpleName, PossiblyQualifiedName>>()

    /**
     * the types [name] can mean in rule [ruleName] of [def], looked up in [domains] (see [M2mTypeNames]);
     * more than one is reported (M2M-048), once for each rule and name
     */
    private fun typeCandidates(def: M2mTransformRuleSet, ruleName: SimpleName, name: PossiblyQualifiedName, domains: List<TypesDomain>): List<TypeDefinition> {
        val candidates = _typeNames.getOrPut(def) { M2mTypeNames(def) }.candidates(name, domains)
        if (candidates.size > 1 && _ambiguousTypeNameReported.add(Triple(def, ruleName, name))) {
            val names = candidates.joinToString { "'${it.qualifiedName.value}'" }
            _issues.error(
                ruleLocation(def, ruleName), M2mTransformIssues.M2M_048_AMBIGUOUS_TYPE_NAME,
                "In rule '${ruleName.value}' of transform '${def.name.value}', the type name '${name.value}' is ambiguous, it could be any of $names"
            )
        }
        return candidates
    }

    /** as [typeCandidates], the first candidate (null if none) */
    private fun lookupType(def: M2mTransformRuleSet, ruleName: SimpleName, name: PossiblyQualifiedName, domains: List<TypesDomain>): TypeDefinition? =
        typeCandidates(def, ruleName, name, domains).firstOrNull()

    override fun analyse(
        sentenceIdentity: Any?,
        asm: M2mTransformDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        _locationMap = locationMap
        _asm = asm
        _typeNames.clear()
        _ambiguousTypeNameReported.clear()
        _checkEnforceDirections = options.other[M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS] as Boolean? == true
        val sentenceContext = options.sentenceContext
        _functionLib = sentenceContext?.let { functionLibOf(it) }
        val strictlyTyped = mutableListOf<Pair<M2mTransformRuleSet, M2mTransformPatternRule>>()
        val combinationChecks = mutableListOf<Pair<M2mTransformRuleSet, M2mTransformPatternRule>>()
        checkUniqueNames(asm)
        checkCallBounds(asm)
        checkTableRowsUsed(asm)
        checkSubRuleTemplates(asm)
        checkUniqueMarkers(asm)
        checkWhenCycles(asm)
        when {
            null == sentenceContext -> _issues.warn(null, M2mTransformIssues.M2M_001_NO_CONTEXT, "No sentence context provided.")
            else -> {
                // transform extends: resolve first, the rules of a transform include the inherited ones (allRule)
                asm.allTransformRuleSet.forEach { def -> resolveTransformExtends(asm, def, sentenceContext) }
                asm.allTransformRuleSet.forEach { def -> checkTransformExtends(def) }
                asm.allTransformRuleSet.forEach { def ->
                    def.domainParameterByName.entries.forEach { (k, v) ->
                        val td = (sentenceContext.findVisibleItemList(v.value) { true }).firstOrNull()?.item
                        when (td) {
                            null -> _issues.error(locationMap?.get(def), M2mTransformIssues.M2M_002_DOMAIN_NOT_FOUND, "TypesDomain '${v.value}' for parameter '${k.value}' of transform '${def.name.value}' not found in the sentence context.")
                            !is TypesDomain -> _issues.error(locationMap?.get(def), M2mTransformIssues.M2M_003_DOMAIN_NOT_TYPES, "'${v.value}' for parameter '${k.value}' of transform '${def.name.value}' is not a TypesDomain in the sentence context, rather a '${td::class.simpleName}'")
                            else -> def.resolveDomainParameter(k, td)
                        }
                    }
                    def.rule.forEach { v ->
            val k = v.name
                        // EP78: a rule with errors (e.g. a called rule not found) is not also typed strictly, no follow-on reports
                        val before = _issues.mark()
                        // resolve extends references
                        v.extends.forEach { e ->
                            when (val r = def.findAllRuleOrNull(e.reference.asPossiblyQualifiedName.simpleName)) { //TODO: support qnames !
                                null -> _issues.error(locationMap?.get(def), M2mTransformIssues.M2M_004_EXTENDED_RULE_NOT_FOUND, "Rule '${e.reference.asString(".")}' extended by rule '${k.value}' in transform '${def.name.value}' not found.")
                                else -> e.resolved = r
                            }
                        }
                        v.domainSignatureByDomain.forEach { (dr, dv) ->
                            val typesDomain = def.domainParameterResolved[dr]
                            when {
                                // an unresolved domain parameter is reported once, for the transform
                                null == typesDomain && def.domainParameterByName.containsKey(dr) -> Unit
                                null == typesDomain -> _issues.error(ruleLocation(def, k), M2mTransformIssues.M2M_005_DOMAIN_NOT_PARAMETER, "Domain '${dr.value}' used in rule '${k.value}' is not a parameter of transform '${def.name.value}', expected one of ${def.domainParameterByName.keys.joinToString { "'${it.value}'" }}")
                                else -> {
                                    // a simple name is a type of the 'import-types' namespaces, else of any namespace of the domain (M2mTypeNames)
                                    val typeIssues = dv.variable.typeRef.resolveTypesBy(typesDomain) { n -> typeCandidates(def, k, n, listOf(typesDomain)) }
                                    _issues.addAll(withRuleLocation(typeIssues, def, v))
                                }
                            }
                        }
                        // the types of the rule parameters and pivots ('prefix: String'), looked up in the domains of the transform in turn (EP78)
                        val ownVariables = v.parameters + ((v as? M2mTransformPatternRule)?.pivot ?: emptyList())
                        val allDomains = def.domainParameterResolved.values.distinct()
                        allDomains.firstOrNull()?.let { firstDomain ->
                            ownVariables.forEach { vd ->
                                val failed = vd.typeRef.resolveTypesBy(firstDomain) { n -> typeCandidates(def, k, n, allDomains) }
                                _issues.addAll(withRuleLocation(failed, def, v))
                            }
                        }
                        // resolve where and when rule refs
                        when (v) {
                            is M2mTransformPatternRule -> {
                                v.domainTemplateByDomain.forEach { (dr,rhs) ->
                                    val typesDomain = def.domainParameterResolved[dr]
                                    if (null == typesDomain) {
                                        // already reported for the domain signature of the rule
                                    } else if (null == v.domainSignatureByDomain[dr]?.variable?.type) {
                                        // the type of the domain variable is not resolved (reported), the template has the same type reference
                                    } else {
                                         // TODO: check that a template value conforms to its property type, e.g. an object template
                                         //  'key == Key {..}' for a collection property 'key: Set<Key>' is not reported
                                         // simple type names are looked up as seen from the namespace of the domain variable's type (David 25 Dec 2026)
                                         val homeNamespace = v.domainSignatureByDomain[dr]?.variable?.type?.resolvedDefinitionOrNull?.namespace
                                         val typeIssues = rhs.resolveTypes(typesDomain, homeNamespace)
                                         _issues.addAll(withRuleLocation(typeIssues, def, v))
                                         checkTemplateProperties(def, k, rhs)
                                    }
                                }
                                if (v is M2MTransformMapping) {
                                    v.domainAssignment.forEach { checkCreateObject(def, k, it.domainRef, v, it.expression) }
                                }

                                M2mWhenCalls.sites(v.when_).forEach { resolveRuleCall(def, k, "when", it.call, locationMap) }
                                checkCallPositions(def, v)
                                v.where.forEach { w ->
                                    resolveRuleCall(def, k, "where", w, locationMap)
                                }
                                combinationChecks += Pair(def, v)
                                checkVariablesBound(def, v)
                                checkCallDomainVariables(def, v)
                                // IV1 (optional): the domains a relation cannot be enforced towards
                                if (_checkEnforceDirections && v is M2MTransformRelation) checkEnforceDirections(def, v)
                                if (v is M2MTransformMapping) checkAssignedTypes(def, v)
                                // a rule with errors already reported for its variables or values is not also typed strictly (no double reports)
                                if (!_issues.hasIssuesRaisedSince(LanguageIssueKind.ERROR, before)) strictlyTyped += Pair(def, v)
                            }
                        }
                    }
                }
                // after all rules are resolved, as a rule's variables can be typed by the rules it calls
                // after all rules are resolved, as a segment is given by a call of a rule that may come later
                combinationChecks.forEach { (def, r) -> checkCollectionCombinations(def, r) }
                strictlyTyped.forEach { (def, r) -> checkExpressionTypes(def, r) }
                // needs the template types
                checkUpdateIdentity(asm)
                // rules inherited from transforms of the sentence context (MT20)
                asm.allTransformRuleSet.forEach { def -> checkLibraryRules(asm, def) }
            }
        }

        asm.reportDuplicateDefinitionName(_issues, locationMap, "transform", M2mTransformIssues.M2M_006_DUPLICATE_TRANSFORM)
        return SemanticAnalysisResultDefault(emptyList(), _issues)
    }

    /**
     * resolves the rule called in a 'when' or 'where' clause of rule 'callerName',
     * and checks that the called rule has the domains and parameters named in the call
     */
    private var _locationMap: LocationMap? = null

    /** issues made by the asm (no location map there) get the location of the rule they are in */
    private fun withRuleLocation(issues: List<LanguageIssue>, def: M2mTransformRuleSet, rule: M2mTransformRule): List<LanguageIssue> {
        val loc = ruleLocation(def, rule.name) ?: return issues
        return issues.map { if (null == it.location) it.copy(location = loc) else it }
    }

    /**
     * the names an object template of type [t] may give, with their types: its properties and the parameters of its constructors
     * (a constructor parameter that is not a property is given to the constructor when the object is created)
     */
    private fun templateNameTypes(t: TypeInstance): Map<PropertyName, TypeInstance> {
        // #93 (David 30 Dec 2026): association ends the type owns through associations can be named too
        val props = AssociationEnds.allProperty(t).associate { Pair(it.name, it.typeInstance) }
        val ctorParams = when (val td = t.resolvedDefinitionOrNull) {
            is DataType -> td.constructors
            is ValueType -> td.constructors
            else -> emptyList()
        }.flatMap { c -> c.parameters.map { p -> Pair(PropertyName(p.name.value), p.typeInstance) } }
            .filter { (n, _) -> n !in props }
        return props + ctorParams.toMap()
    }

    /**
     * a property named in an object template must be a property of the template's type (David, issue #20 ER3),
     * also when the type has subtypes: a property only a subtype has needs a template of that subtype (EP15, as QVT).
     */
    private fun checkTemplateProperties(def: M2mTransformRuleSet, ruleName: SimpleName, rhs: PropertyTemplateRhs) {
        when (rhs) {
            is ObjectTemplate -> {
                val td = rhs.type?.resolvedDefinition
                // union types design (David 26 Dec 2026): an object template creates objects (enforce), so it names one type
                if (rhs.typeRef is UnionTypeReference) {
                    _issues.error(
                        ruleLocation(def, ruleName), null,
                        "In rule '${ruleName.value}' of transform '${def.name.value}', the object template for '${rhs.typeRef.asWritten}' has a union type, an object template must name one type",
                        "Write one template, or one rule, for each type of the union."
                    )
                }
                if (td is DataType || td is InterfaceType || td is ValueType) {
                    val props = templateNameTypes(td.type())
                    rhs.propertyTemplateByName.forEach { (pn, pt) ->
                        val pd = props[PropertyName(pn.value)]
                        // a constructor parameter that is not a property has no declaration here
                        val propDecl = td.type().findAllResolvedPropertyOrNull(PropertyName(pn.value))
                        when {
                            null == pd -> _issues.error(
                                ruleLocation(def, ruleName), M2mTransformIssues.M2M_007_TEMPLATE_NO_PROPERTY,
                                "In rule '${ruleName.value}' of transform '${def.name.value}', type '${td.name.value}' has no property '${pn.value}' (used in the template '${pn.value} == ...'), expected one of ${props.keys.joinToString { "'${it.value}'" }}"
                            )
                            // EP73: '&p == e' is about the reference (key) of a 'ref' property
                            pt.isReference && (null == propDecl || (propDecl.isReference.not() && "true" != propDecl.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR])) -> _issues.error(
                                ruleLocation(def, ruleName), M2mTransformIssues.M2M_008_REF_TEMPLATE_NOT_REF,
                                "In rule '${ruleName.value}' of transform '${def.name.value}', '&${pn.value} == ...': property '${pn.value}' of '${td.name.value}' is not declared 'ref', '&' is about the reference of a 'ref' property"
                            )
                            pt.isReference && pt.rhs is ObjectTemplate -> _issues.error(
                                ruleLocation(def, ruleName), M2mTransformIssues.M2M_009_REF_TEMPLATE_OBJECT,
                                "In rule '${ruleName.value}' of transform '${def.name.value}', '&${pn.value} == ...' is about the reference of property '${pn.value}' of '${td.name.value}' (a name or a reference), so it cannot be an object template"
                            )
                            else -> Unit
                        }
                    }
                }
                rhs.propertyTemplate.forEach { checkTemplateProperties(def, ruleName, it.rhs) }
            }

            is CollectionTemplate -> rhs.elements.forEach { checkTemplateProperties(def, ruleName, it) }
            else -> Unit
        }
    }

    /**
     * for 'domain d x:T := T() { p := ... }' the created type must be found (in the domains of the transform)
     * and, for a data type without subtypes, each assigned property must be a property of it
     */
    private fun checkCreateObject(def: M2mTransformRuleSet, ruleName: SimpleName, dr: DomainReference, rule: M2mTransformPatternRule, expr: Expression) {
        if (expr !is CreateObjectExpression) return
        val preferred = def.domainParameterResolved[dr] ?: return // the unresolved domain is already reported
        val domains = (listOf(preferred) + def.domainParameterResolved.values).distinct()
        val candidates = typeCandidates(def, ruleName, expr.possiblyQualifiedTypeName, domains)
        val td = candidates.firstOrNull()
        when {
            candidates.size > 1 -> Unit // ambiguous, reported
            null == td -> _issues.error(
                ruleLocation(def, ruleName), M2mTransformIssues.M2M_010_CREATE_TYPE_NOT_FOUND,
                "In rule '${ruleName.value}' of transform '${def.name.value}', the type '${expr.possiblyQualifiedTypeName.value}' to create for domain '${dr.value}' is not found in the domains of the transform"
            )

            td is DataType && td.subtypes.isEmpty() -> {
                val props = td.type().allResolvedProperty.associateBy { it.name }
                expr.propertyAssignments.forEach { pa ->
                    if (null == props[PropertyName(pa.variable.name)]) {
                        _issues.error(
                            ruleLocation(def, ruleName), M2mTransformIssues.M2M_011_ASSIGN_NO_PROPERTY,
                            "In rule '${ruleName.value}' of transform '${def.name.value}', type '${td.name.value}' has no property '${pa.variable.name}' (assigned in '${td.name.value}() { ${pa.variable.name} := ... }'), expected one of ${props.keys.joinToString { "'${it.value}'" }}"
                        )
                    }
                }
            }

            else -> Unit
        }
    }

    /**
     * Each variable used in an expression of a pattern rule must be bound (issue #20, ER8): by the rule's domain signatures,
     * parameters or pivots, by a template ('name == n', 'p:Point { }', a gap 'rest:...', a member that is only a variable),
     * or as an argument of a 'when'/'where' call that is only a variable (it may be the target the call binds).
     * Bindings of the rules this rule extends count too. Names inside 'with', in lambdas and block assignments are local.
     * The values of '{ p := e }' are evaluated where the object is created (EP44), so their names are checked as the others are.
     */
    private fun checkVariablesBound(def: M2mTransformRuleSet, rule: M2mTransformPatternRule) {
        val bound = mutableSetOf<String>()
        val visited = mutableSetOf<M2mTransformRule>()
        fun bindAll(r: M2mTransformRule) {
            if (!visited.add(r)) return
            r.domainSignature.forEach { bound.add(it.variable.name.value) }
            r.parameters.forEach { bound.add(it.name.value) }
            if (r is M2mTransformPatternRule) {
                r.pivot.forEach { bound.add(it.name.value) }
                r.domainTemplate.map { it.rhs }.forEach { bindTemplate(it, bound) }
                // A2: a 'when' call binds only where it stands alone or is joined only by 'and'
                val calls = M2mWhenCalls.sites(r.when_).filter { it.binds }.map { it.call } + r.where
                calls.forEach { c -> c.domainArgumentByDomain.values.forEach { a -> if (a is RootExpression) bound.add(a.name) } }
            }
            r.extends.forEach { e -> e.resolved?.let { bindAll(it) } }
        }
        bindAll(rule)

        val used = mutableListOf<String>()
        rule.domainTemplate.map { it.rhs }.forEach { usesInTemplate(it, used) }
        if (rule is M2MTransformMapping) rule.domainAssignment.forEach { usesIn(it.expression, emptySet(), used) }
        // A2: the bare variable given to a call under 'not' or 'or' is not bound by it, and is no use of a variable either
        // (any value matches there); used anywhere else it must be bound
        _unboundCallArgs.clear()
        M2mWhenCalls.sites(rule.when_).filterNot { it.binds }.forEach { site ->
            site.call.domainArgument.map { it.expression }.filterIsInstance<RootExpression>().filter { it.name !in bound }.forEach { _unboundCallArgs.add(it) }
        }
        rule.when_?.let { usesIn(it, emptySet(), used) }
        _unboundCallArgs.clear()
        rule.where.forEach { callUses(it, used) }

        // 'E.LITERAL' with 'E' an enum type of the transform's domains (and not a bound variable) is an enum value, not a use of the variable 'E'
        val domains = def.domainParameterResolved.values.distinct()
        fun isEnumTypeName(n: String) = lookupType(def, rule.name, n.asPossiblyQualifiedName, domains) is EnumType
        val enumLiteralStarts = _enumLiteralStarts.toSet()
        _enumLiteralStarts.clear()
        val usedVariables = used.filterIndexed { i, n -> (i in enumLiteralStarts && isEnumTypeName(n)).not() }
        usedVariables.filter { it !in bound }.distinct().forEach { n ->
            _issues.error(
                ruleLocation(def, rule.name), M2mTransformIssues.M2M_012_UNBOUND_VARIABLE,
                "In rule '${rule.name.value}' of transform '${def.name.value}', the variable '$n' is used but never bound"
            )
        }
    }

    /**
     * In a mapping, a value assigned with ':=' must conform to the type it is assigned to (issue #20, ER8):
     * the property in 'T() { p := v }', or the target variable in 'domain d x:T := v'.
     * Only checked when the type of the value is certain: a variable whose type is given by the domain signature,
     * a pivot or parameter, or by the template property it is bound to, a literal, and property navigations from them.
     * Collections, 'Any' and nullability are not checked.
     */
    private fun checkAssignedTypes(def: M2mTransformRuleSet, rule: M2MTransformMapping) {
        val env = mutableMapOf<String, TypeInstance?>() // null: bound more than once with different types
        // a variable declared with a type (domain signature, pivot, parameter) has that type, the templates that bind it do not change it
        val declared = mutableSetOf<String>()
        fun declare(name: String, t: TypeInstance?) {
            if (null == t) return
            env[name] = if (env.containsKey(name)) env[name]?.let { mostSpecificOrNull(it, t) } else t
            declared.add(name)
        }
        fun bind(name: String, t: TypeInstance?) {
            if (null == t || name in declared) return
            env[name] = if (env.containsKey(name)) env[name]?.let { mostSpecificOrNull(it, t) } else t
        }
        rule.domainSignature.forEach { declare(it.variable.name.value, it.variable.type) }
        rule.pivot.forEach { declare(it.name.value, it.type) }
        rule.parameters.forEach { declare(it.name.value, it.type) }
        fun bindTemplate(rhs: PropertyTemplateRhs, type: TypeInstance?) {
            when (rhs) {
                is ObjectTemplate -> {
                    val t = rhs.type ?: type
                    rhs.identifier?.let { bind(it.value, t) }
                    val props = t?.takeIf { null != it.resolvedDefinitionOrNull }?.let { templateNameTypes(it) } ?: emptyMap()
                    rhs.propertyTemplateByName.forEach { (pn, pt) -> bindTemplate(pt.rhs, if (pt.isReference) templatePropertyType(pt, t?.findAllResolvedPropertyOrNull(PropertyName(pn.value))) else props[PropertyName(pn.value)]) }
                }

                is PropertyTemplateExpression -> (rhs.expression as? RootExpression)?.let { if (!it.isSelf && !it.isNothing) bind(it.name, type) }
                else -> Unit
            }
        }
        rule.domainTemplateByDomain.forEach { (dr, rhs) -> bindTemplate(rhs, rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type) }

        fun literalType(qn: QualifiedName): TypeInstance? =
            def.domainParameterResolved.values.firstNotNullOfOrNull { it.findTypeByQualifiedNameOrNull(qn) }?.type()
                ?: StdLibDefault.findOwnedTypeOrNull(qn.last)?.type()

        // withMethods: also the declared return type of method calls and the element type of index operations,
        // e.g. 'p.links.filter(...)' is a 'List<Link>' (used for the source object check, D13)
        fun typeOf(e: Expression, withMethods: Boolean = false): TypeInstance? = when (e) {
            is RootExpression -> if (e.isSelf || e.isNothing) null else env[e.name]
            is LiteralExpression -> literalType(e.qualifiedTypeName)
            is GroupExpression -> typeOf(e.expression, withMethods)
            is NavigationExpression -> e.parts.fold(typeOf(e.start, withMethods)) { t, part ->
                when {
                    null == t || null == t.resolvedDefinitionOrNull -> null
                    part is PropertyCall -> t.findAllResolvedPropertyOrNull(PropertyName(part.propertyName))?.typeInstance
                    withMethods && part is MethodCall -> t.findAllResolvedMethodOrNull(MethodName(part.methodName))?.returnType
                    withMethods && part is IndexOperation -> t.typeArguments.firstOrNull()?.type
                    else -> null
                }
            }

            else -> null
        }

        // D13: a value given to a target object must not be, or hold, an object of a source domain type
        fun checkNoSourceObjects(dr: DomainReference, valueExpr: Expression, what: String) {
            val target = def.domainParameterResolved[dr] ?: return
            val sources = def.domainParameterResolved.filterKeys { it != dr }.values.toList()
            val vt = typeOf(valueExpr, true) ?: return
            val (td, domain) = TargetValueTypes.firstSourceTypeIn(vt, target, sources) ?: return
            _issues.error(
                ruleLocation(def, rule.name), M2mTransformIssues.M2M_013_SOURCE_OBJECT_IN_TARGET,
                "In rule '${rule.name.value}' of transform '${def.name.value}', the value '${valueExpr.asString()}' for $what is, or holds, objects of type '${td.qualifiedName.value}' of source domain '${domain.name.value}'; a target object must not hold source objects"
            )
        }

        fun checkable(t: TypeInstance?): TypeInstance? = t?.takeIf {
            val td = it.resolvedDefinitionOrNull
            null != td && it !is TypeParameterReference && !it.isCollection
                && td != StdLibDefault.AnyType.resolvedDefinition && td != StdLibDefault.NothingType.resolvedDefinition
        }?.notNullable()

        fun check(valueExpr: Expression, target: TypeInstance?, what: String) {
            val tt = checkable(target) ?: return
            val vt = checkable(typeOf(valueExpr)) ?: return
            if (!vt.conformsTo(tt)) {
                _issues.error(
                    ruleLocation(def, rule.name), M2mTransformIssues.M2M_014_VALUE_TYPE,
                    "In rule '${rule.name.value}' of transform '${def.name.value}', the value '${valueExpr.asString()}' has type '${vt.typeName.value}', which does not conform to the type '${tt.typeName.value}' of $what"
                )
            }
        }

        rule.domainAssignment.forEach { da ->
            val dr = da.domainRef
            val expr = da.expression
            val targetVar = rule.findOwnedDomainSignatureOrNull(dr)?.variable
            when (expr) {
                is CreateObjectExpression -> {
                    val domains = (listOfNotNull(def.domainParameterResolved[dr]) + def.domainParameterResolved.values).distinct()
                    val td = lookupType(def, rule.name, expr.possiblyQualifiedTypeName, domains)
                    expr.constructorArguments.forEach { ca -> checkNoSourceObjects(dr, ca.rhs, "property '${ca.variable.name}' of '${expr.possiblyQualifiedTypeName.value}'") }
                    expr.propertyAssignments.forEach { pa -> checkNoSourceObjects(dr, pa.rhs, "property '${pa.variable.name}' of '${expr.possiblyQualifiedTypeName.value}'") }
                    if (td is DataType) {
                        val props = td.type().allResolvedProperty.associateBy { it.name }
                        expr.propertyAssignments.forEach { pa ->
                            props[PropertyName(pa.variable.name)]?.let { pd -> check(pa.rhs, pd.typeInstance, "property '${pa.variable.name}' of '${td.name.value}'") }
                        }
                    }
                }

                else -> targetVar?.let { check(expr, it.type, "'${it.name.value}'") }
            }
        }
    }

    /**
     * the type of what template [pt] is about: the type of property [pd], or for '&p == e' on a 'ref' property (EP73)
     * the type of its reference, as '&p' is typed in expressions (Reference<P>, a List<Reference<E>> for a collection property)
     */
    private fun templatePropertyType(pt: PropertyTemplate, pd: PropertyDeclarationResolved?): TypeInstance? {
        val t = pd?.typeInstance ?: return null
        return when {
            pt.isReference.not() || pd.isReference.not() -> t
            t.resolvedDefinitionOrNull is CollectionType -> {
                val el = t.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                StdLibDefault.List.type(listOf(StdLibDefault.Reference.type(listOf(el.asTypeArgument)).asTypeArgument))
            }

            else -> StdLibDefault.Reference.type(listOf(t.asTypeArgument))
        }
    }

    /**
     * DP60a (David 30 Dec 2026), recheck6 F2/F3: what [rule] accepts for domain [dr] as the guide of a segment, decided from types and literals only.
     *  - a template: its type (or the domain's type) and the property templates that are a literal or a string start ('p_' + n);
     *    it is [SegmentGuard.decided] only when nothing else in it, or a 'when' of the rule, can restrict what it accepts
     *    (each other property template is a variable that occurs once in the template).
     *  - a construction (':=', a mapping's target): the constructed type (or a subtype) with the literal values it gives
     *    to properties in the braces or to constructor parameters that are properties; '&p := ..' does not count; always decided.
     *  - a mapping target that is no construction, or no template: the domain's type.
     */
    private fun segmentGuard(def: M2mTransformRuleSet, rule: M2mTransformRule, dr: DomainReference): SegmentGuard {
        fun literalOrStart(e: Expression?): Pair<Any, Boolean>? = when {
            e is LiteralExpression -> Pair(e.value, true)
            e is InfixExpression && e.operators.firstOrNull() == "+" && (e.expressions.first() as? LiteralExpression)?.value is String ->
                Pair((e.expressions.first() as LiteralExpression).value, false)

            else -> null
        }

        val sigType = rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type
        val tpl = (rule as? M2mTransformPatternRule)?.findOwnedDomainTemplateOrNull(dr)?.rhs
        val asg = if (null == tpl) (rule as? M2MTransformMapping)?.findOwnedDomainAssignmentOrNull(dr) else null
        return when {
            rule is M2MTransformTable -> SegmentGuard(sigType, emptyMap(), false)
            null != asg -> when (val ex = asg.expression) {
                is CreateObjectExpression -> {
                    val preferred = def.domainParameterResolved[dr]
                    val domains = (listOfNotNull(preferred) + def.domainParameterResolved.values).distinct()
                    val td = _typeNames.getOrPut(def) { M2mTypeNames(def) }.candidates(ex.possiblyQualifiedTypeName, domains).singleOrNull()
                    val t = td?.type() ?: sigType
                    val value = mutableMapOf<String, Pair<Any, Boolean>>()
                    ex.constructorArguments.forEach { a ->
                        val lit = a.rhs as? LiteralExpression
                        if (null != lit && a.isReference.not() && null != t?.findAllResolvedPropertyOrNull(PropertyName(a.variable.name))) value[a.variable.name] = Pair(lit.value, true)
                    }
                    ex.propertyAssignments.forEach { a ->
                        val lit = a.rhs as? LiteralExpression
                        if (null != lit && a.isReference.not()) value[a.variable.name] = Pair(lit.value, true)
                    }
                    SegmentGuard(t, value, null != td)
                }

                else -> SegmentGuard(sigType, emptyMap(), true)
            }

            tpl is ObjectTemplate -> {
                val value = mutableMapOf<String, Pair<Any, Boolean>>()
                val names = mutableListOf<String>()
                tpl.propertyTemplate.forEach { pt -> ((pt.rhs as? PropertyTemplateExpression)?.expression)?.let { names.addAll(it.freeVariables) } }
                var decided = (rule as? M2mTransformPatternRule)?.when_ == null
                tpl.propertyTemplateByName.forEach { (pn, pt) ->
                    val e = (pt.rhs as? PropertyTemplateExpression)?.expression
                    val known = if (pt.isReference) null else literalOrStart(e)
                    when {
                        null != known -> value[pn.value] = known
                        // a variable that occurs once in the template is bound by it and accepts every value
                        e is RootExpression && !e.isSelf && !e.isNothing && null == pt.rhs.identifier && names.count { it == e.name } == 1 -> Unit
                        else -> decided = false
                    }
                }
                SegmentGuard(tpl.type ?: sigType, value, decided)
            }

            null == tpl -> SegmentGuard(sigType, emptyMap(), (rule as? M2mTransformPatternRule)?.when_ == null)
            else -> SegmentGuard(sigType, emptyMap(), false)
        }
    }

    /**
     * Collection templates whose parts are combined by ',', '&' or '|' (RL2-RL9, David 26 Dec 2026):
     * finds the 'where' call that gives each segment (its guide), and checks what can be checked statically.
     */
    private fun checkCollectionCombinations(def: M2mTransformRuleSet, rule: M2mTransformPatternRule) {
        val loc = ruleLocation(def, rule.name)
        val inRule = "In rule '${rule.name.value}' of transform '${def.name.value}'"
        fun isForAll(c: RuleCall) = c is RuleWhereCallRelationForAll || c is RuleWhereCallMappingForAll
        fun guideType(g: CollectionTemplateGap): TypeInstance? = g.guide?.let { c -> g.guideDomain?.let { dr -> c.resolved?.findOwnedDomainSignatureOrNull(dr)?.variable?.type } }

        fun checkCombination(ct: CollectionTemplate, comb: CollectionPartCombination, type: TypeInstance?, dr: DomainReference) {
            val where = "$inRule, in the template '${ct.asString().replace(Regex("\\s+"), " ")}'"
            // guides: the 'where' call whose argument for this domain is the segment's variable
            ct.gaps.forEach { g ->
                g ?: return@forEach
                val name = g.name?.value
                val calls = if (null == name) emptyList() else rule.where.filter { c -> (c.domainArgumentByDomain[dr] as? RootExpression)?.name == name }
                when {
                    calls.size > 1 -> {
                        g.setGuide(null, null)
                        _issues.error(loc, M2mTransformIssues.M2M_041_SEGMENT_SEVERAL_CALLS, "$where, segment '$name' is given by ${calls.size} 'where' calls.")
                    }

                    calls.size == 1 -> {
                        g.setGuide(calls[0], dr)
                        if (!isForAll(calls[0])) _issues.error(loc, M2mTransformIssues.M2M_047_SEGMENT_CALL_NOT_ALL, "$where, segment '$name' is given by a call of rule '${calls[0].ruleName.value}' that is not an 'all' call.")
                    }

                    else -> g.setGuide(null, null)
                }
            }
            val elType = type?.typeArguments?.firstOrNull()?.type
            ct.gaps.forEach { g ->
                val gt = g?.let { guideType(it) }
                if (null != gt && null != elType && null != elType.resolvedDefinitionOrNull && null != gt.resolvedDefinitionOrNull && !gt.conformsTo(elType)) {
                    _issues.error(loc, M2mTransformIssues.M2M_046_SEGMENT_ELEMENT_TYPE, "$where, segment '${g.name?.value}' is given by rule '${g.guide?.ruleName?.value}' whose domain '${dr.value}' has type '${gt.signature(null, 0)}', which does not conform to the element type '${elType.signature(null, 0)}'.")
                }
            }
            val rd = type?.resolvedDefinitionOrNull
            val ordered = null == rd || rd == StdLibDefault.List || rd == StdLibDefault.OrderedSet || rd.conformsTo(StdLibDefault.List) || rd.conformsTo(StdLibDefault.OrderedSet)
            fun isUnguidedSegment(p: CollectionPart) = p is CollectionPartSegment && null == p.segment.guide
            fun hasRemainder(p: CollectionPart): Boolean = when (p) {
                is CollectionPartSegment -> isUnguidedSegment(p)
                is CollectionPartCombination -> p.part.any { hasRemainder(it) }
                else -> false
            }
            fun guidedSegments(p: CollectionPart): List<CollectionTemplateGap> = when (p) {
                is CollectionPartSegment -> listOfNotNull(p.segment.takeIf { null != it.guide })
                is CollectionPartCombination -> p.part.flatMap { guidedSegments(it) }
                else -> emptyList()
            }

            // the value a property template gives: exactly a literal, or a string that starts with a literal ('p_' + n); null if not known
            fun knownStringStart(rhs: PropertyTemplateRhs): Pair<Any, Boolean>? {
                val e = (rhs as? PropertyTemplateExpression)?.expression ?: return null
                return when {
                    e is LiteralExpression -> Pair(e.value, true)
                    e is InfixExpression && e.operators.firstOrNull() == "+" && (e.expressions.first() as? LiteralExpression)?.value is String ->
                        Pair((e.expressions.first() as LiteralExpression).value, false)

                    else -> null
                }
            }

            fun cannotBeEqual(a: Pair<Any, Boolean>, b: Pair<Any, Boolean>): Boolean = when {
                a.second && b.second -> a.first != b.first
                a.first is String && b.first is String -> {
                    val sa = a.first as String
                    val sb = b.first as String
                    // a string that starts with sa and one that starts with sb (or is it) are different if neither start is a start of the other
                    sa.startsWith(sb).not() && sb.startsWith(sa).not()
                }

                else -> false
            }

            // the rules a call applies to an element: the rule, and the (non-abstract) rules that extend it; for an abstract rule only those, if any
            fun appliedRules(g: CollectionTemplateGap): List<M2mTransformRule> {
                val rule = g.guide?.resolved ?: return emptyList()
                val overriding = def.allRule.filter { r -> r !is M2mTransformAbstractRule && r !== rule && r.extendsRule(rule) { n -> def.allRule.firstOrNull { it.name == n } } }
                return when (rule) {
                    is M2mTransformAbstractRule -> overriding.ifEmpty { listOf(rule) }
                    else -> listOf(rule) + overriding
                }
            }

            // TODO #94 also compare simple 'when' conditions (e.g. hasPrefix with different literals)
            // DP60a (David 30 Dec 2026), recheck6 F2/F3: what a rule accepts for domain [dr] as a segment's guide, decided from types and literals only
            fun guardOf(r: M2mTransformRule, dr: DomainReference): SegmentGuard = segmentGuard(def, r, dr)

            // two guards can accept the same element unless their types are unrelated, or a property has values that cannot be equal
            fun canOverlap(ra: M2mTransformRule, rb: M2mTransformRule, dr: DomainReference): Boolean {
                val ga = guardOf(ra, dr)
                val gb = guardOf(rb, dr)
                val ta = ga.type ?: return true
                val tb = gb.type ?: return true
                if (null == ta.resolvedDefinitionOrNull || null == tb.resolvedDefinitionOrNull) return true
                if (!ta.conformsTo(tb) && !tb.conformsTo(ta)) return false
                val differs = ga.value.any { (pn, va) -> gb.value[pn]?.let { vb -> cannotBeEqual(va, vb) } ?: false }
                return !differs
            }

            fun canOverlap(a: CollectionTemplateGap, b: CollectionTemplateGap): Boolean {
                val dr = a.guideDomain ?: return true
                return appliedRules(a).any { ra -> appliedRules(b).any { rb -> canOverlap(ra, rb, dr) } }
            }

            // a value known for b implies the value known for a: the same literal, or a string that starts with a's start
            fun implies(vb: Pair<Any, Boolean>, va: Pair<Any, Boolean>): Boolean = when {
                va.second -> vb.second && vb.first == va.first
                else -> (va.first as? String)?.let { sa -> (vb.first as? String)?.startsWith(sa) } ?: false
            }

            // guard a accepts everything guard b accepts, decided from types and literals (false when it cannot be decided that way)
            fun accepts(ga: SegmentGuard, gb: SegmentGuard): Boolean {
                val ta = ga.type ?: return false
                val tb = gb.type ?: return false
                if (!ga.decided || null == ta.resolvedDefinitionOrNull || null == tb.resolvedDefinitionOrNull) return false
                return tb.conformsTo(ta) && ga.value.all { (pn, va) -> gb.value[pn]?.let { vb -> implies(vb, va) } ?: false }
            }

            // segment a accepts every element that segment b accepts: each rule b's call can apply is accepted by one that a's call can apply
            fun segmentAccepts(a: CollectionTemplateGap, b: CollectionTemplateGap): Boolean {
                val dr = a.guideDomain ?: return false
                if (b.guideDomain != dr) return false
                val ra = appliedRules(a)
                val rb = appliedRules(b)
                return ra.isNotEmpty() && rb.isNotEmpty() && rb.all { r -> ra.any { accepts(guardOf(it, dr), guardOf(r, dr)) } }
            }

            // C3a (David 28 Dec 2026): two member templates can match the same element unless their types are unrelated, or a property has values that cannot be equal
            fun membersCanOverlap(a: PropertyTemplateRhs, b: PropertyTemplateRhs): Boolean {
                val tplA = a as? ObjectTemplate ?: return true
                val tplB = b as? ObjectTemplate ?: return true
                val ta = tplA.type ?: elType ?: return true
                val tb = tplB.type ?: elType ?: return true
                if (null != ta.resolvedDefinitionOrNull && null != tb.resolvedDefinitionOrNull && !ta.conformsTo(tb) && !tb.conformsTo(ta)) return false
                val differs = tplA.propertyTemplateByName.any { (pn, pta) ->
                    val va = knownStringStart(pta.rhs)
                    val vb = tplB.propertyTemplateByName[pn]?.let { knownStringStart(it.rhs) }
                    null != va && null != vb && cannotBeEqual(va, vb)
                }
                return !differs
            }

            fun warnMemberOverlaps(p: CollectionPartCombination) {
                val members = p.part.filterIsInstance<CollectionPartElement>()
                for (i in members.indices) for (j in i + 1 until members.size) {
                    if (membersCanOverlap(members[i].element, members[j].element)) _issues.warn(
                        loc, M2mTransformIssues.M2M_053_MEMBERS_MAY_OVERLAP,
                        "$where, members ${memberText(members[i].element)} and ${memberText(members[j].element)} of one '${if (p.kind == CollectionCombinationKind.UNION) "|" else "&"}' group can match the same element: every split is a separate binding."
                    )
                }
            }

            // DP60a, recheck6 F2: any two guided segments of one ',' or '&' group, constructing or not
            fun warnOverlaps(parts: List<CollectionPart>) {
                for (i in parts.indices) for (j in i + 1 until parts.size) {
                    for (a in guidedSegments(parts[i])) for (b in guidedSegments(parts[j])) {
                        when {
                            segmentAccepts(a, b) || segmentAccepts(b, a) -> _issues.error(
                                loc, M2mTransformIssues.M2M_127_SEGMENTS_NOT_SPLITTABLE,
                                "$where, segments '${a.name?.value}' and '${b.name?.value}' are given by rules '${a.guide?.ruleName?.value}' and '${b.guide?.ruleName?.value}': " +
                                        "'${(if (segmentAccepts(a, b)) a else b).name?.value}' accepts every element the other accepts, so where one ends and the other starts cannot be decided."
                            )

                            canOverlap(a, b) -> _issues.warn(
                                loc, M2mTransformIssues.M2M_045_PARTS_MAY_OVERLAP,
                                "$where, segments '${a.name?.value}' and '${b.name?.value}' are given by rules '${a.guide?.ruleName?.value}' and '${b.guide?.ruleName?.value}' whose templates can match the same element."
                            )
                        }
                    }
                }
            }

            fun walk(p: CollectionPart) {
                if (p !is CollectionPartCombination) return
                when (p.kind) {
                    CollectionCombinationKind.CONCATENATION -> {
                        if (!ordered && p.part.size > 1) _issues.error(loc, M2mTransformIssues.M2M_042_CONCATENATION_UNORDERED, "$where, ',' joins parts of a '${rd?.name?.value}', which has no order.")
                        p.part.zipWithNext().forEach { (a, b) ->
                            if (hasRemainder(a) && hasRemainder(b)) _issues.error(loc, M2mTransformIssues.M2M_043_UNDETERMINED_SPLIT, "$where, where one part ends and the next starts cannot be determined.")
                        }
                        warnOverlaps(p.part)
                    }

                    CollectionCombinationKind.INTERLEAVE -> {
                        if (p.part.count { hasRemainder(it) } > 1) _issues.error(loc, M2mTransformIssues.M2M_044_SEVERAL_REMAINDERS, "$where, more than one part of the '&' group can hold the remaining elements.")
                        warnOverlaps(p.part)
                        warnMemberOverlaps(p)
                    }

                    CollectionCombinationKind.UNION -> {
                        if (p.part.count { hasRemainder(it) } > 1) _issues.error(loc, M2mTransformIssues.M2M_044_SEVERAL_REMAINDERS, "$where, more than one part of the '|' group can hold the remaining elements.")
                        warnMemberOverlaps(p)
                    }
                }
                p.part.forEach { walk(it) }
            }
            walk(comb)
        }

        fun walk(rhs: PropertyTemplateRhs, type: TypeInstance?, dr: DomainReference) {
            when (rhs) {
                is ObjectTemplate -> {
                    val t = rhs.type ?: type
                    val props = t?.takeIf { null != it.resolvedDefinitionOrNull }?.let { templateNameTypes(it) } ?: emptyMap()
                    rhs.propertyTemplateByName.forEach { (pn, pt) ->
                        walk(pt.rhs, if (pt.isReference) templatePropertyType(pt, t?.findAllResolvedPropertyOrNull(PropertyName(pn.value))) else props[PropertyName(pn.value)], dr)
                    }
                }

                is CollectionTemplate -> {
                    rhs.elements.forEach { walk(it, type?.typeArguments?.firstOrNull()?.type, dr) }
                    rhs.combination?.let { checkCombination(rhs, it, type, dr) }
                }

                else -> Unit
            }
        }
        rule.domainTemplateByDomain.forEach { (dr, rhs) -> walk(rhs, rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type, dr) }
    }

    private fun bindTemplate(rhs: PropertyTemplateRhs, bound: MutableSet<String>) {
        rhs.identifier?.let { bound.add(it.value) }
        when (rhs) {
            is ObjectTemplate -> rhs.propertyTemplate.forEach { bindTemplate(it.rhs, bound) }
            is CollectionTemplate -> {
                rhs.gaps.forEach { g -> g?.name?.let { bound.add(it.value) } }
                rhs.elements.forEach { bindTemplate(it, bound) }
            }
            is PropertyTemplateExpression -> (rhs.expression as? RootExpression)?.let { if (!it.isSelf && !it.isNothing) bound.add(it.name) }
            else -> Unit
        }
    }

    private fun usesInTemplate(rhs: PropertyTemplateRhs, used: MutableList<String>) {
        when (rhs) {
            is ObjectTemplate -> rhs.propertyTemplate.forEach { usesInTemplate(it.rhs, used) }
            is CollectionTemplate -> rhs.elements.forEach { usesInTemplate(it, used) }
            // a template that is only a variable binds it
            is PropertyTemplateExpression -> {
                val e = rhs.expression
                if (e !is RootExpression) usesIn(e, emptySet(), used) else if (SOMETHING == e.name) _somethingUses?.add(e)
            }
            else -> Unit
        }
    }

    private fun callUses(call: RuleCall, used: MutableList<String>) {
        call.ruleArgumentByName.values.forEach { usesIn(it, emptySet(), used) }
        call.domainArgumentByDomain.values.forEach { usesIn(it, emptySet(), used) }
    }

    /** the root names used in [expr] that are not [local] */
    /** the indices in the 'used' list of [checkVariablesBound] of the names that start a navigation 'E.x' (E may be an enum type) */
    private val _enumLiteralStarts = mutableListOf<Int>()

    private fun usesIn(expr: Expression, local: Set<String>, used: MutableList<String>) {
        fun u(e: Expression) = usesIn(e, local, used)
        when (expr) {
            is RootExpression -> if (SOMETHING == expr.name) _somethingUses?.add(expr) else if (!expr.isSelf && !expr.isNothing && !expr.name.startsWith("$") && expr.name !in local && _unboundCallArgs.none { it === expr }) used.add(expr.name)
            is LiteralExpression -> Unit
            is NavigationExpression -> {
                // 'E.x': 'E' may be an enum type, see checkVariablesBound
                val st = expr.start
                if (st is RootExpression && expr.parts.firstOrNull() is PropertyCall && st.name !in local) _enumLiteralStarts.add(used.size)
                u(st)
                expr.parts.forEach { p ->
                    when (p) {
                        is MethodCall -> p.arguments.forEach { u(it) }
                        is IndexOperation -> p.indices.forEach { u(it) }
                        else -> Unit
                    }
                }
            }
            // EP78: the values of '{ p := e }' are evaluated where the object is created (EP44), as the constructor arguments are
            is CreateObjectExpression -> (expr.constructorArguments + expr.propertyAssignments).forEach { u(it.rhs) }
            is CreateTupleExpression -> expr.propertyAssignments.forEach { u(it.rhs) }
            is OnExpression -> {
                u(expr.expression)
                expr.propertyAssignments.forEach { u(it.rhs) }
            }
            is FunctionCall -> expr.arguments.forEach { u(it) }
            is LambdaExpression -> usesIn(expr.expression, local + expr.variables + "it", used)
            is StatementBlockExpression -> {
                val names = local + expr.assignment.map { it.variable.name }
                expr.assignment.forEach { usesIn(it.rhs, names, used) }
                usesIn(expr.expression, names, used)
            }
            is WithExpression -> u(expr.withContext) // names in its expression may be properties of the context
            is WhenExpression -> {
                expr.options.forEach { u(it.condition); u(it.expression) }
                u(expr.elseOption.expression)
            }
            is TernaryConditionExpression -> { u(expr.condition); u(expr.trueExpression); u(expr.falseExpression) }
            is InfixExpression -> expr.expressions.forEach { u(it) }
            is PrefixExpression -> u(expr.expression)
            is CastExpression -> u(expr.expression)
            is TypeTestExpression -> u(expr.expression)
            is GroupExpression -> u(expr.expression)
            is RuleCall -> callUses(expr, used)
            else -> Unit
        }
    }

    private var _asm: M2mTransformDomain? = null

    /** DP61: while [checkCallDomainVariables] runs, the uses of '\$something' found by [usesIn] */
    private var _somethingUses: MutableList<RootExpression>? = null

    /** A2: the bare variables given to 'when' calls under 'not' or 'or' and bound nowhere else (see [checkVariablesBound]) */
    private val _unboundCallArgs = mutableListOf<RootExpression>()

    // IV1: option [M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS]
    private var _checkEnforceDirections = false

    /**
     * IV1 (David 24 Dec 2026), only with option [M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS]: a WARNING for each domain of [rule]
     * that it cannot be enforced (transformed) towards, see [M2mEnforceDirection]. A transform towards such a domain reports an ERROR.
     */
    private fun checkEnforceDirections(def: M2mTransformRuleSet, rule: M2MTransformRelation) {
        rule.domainSignature.map { it.domainRef }.distinct().forEach { dr ->
            val problems = M2mEnforceDirection.problems(rule, dr)
            if (problems.isNotEmpty()) _issues.warn(ruleLocation(def, rule.name), M2mTransformIssues.M2M_015_NOT_ENFORCEABLE, M2mEnforceDirection.message(rule, dr, problems))
        }
    }

    /** EP80: the functions given in the sentence context (see [M2mTransform.functionLibItemTypeName]), null if none */
    private var _functionLib: FunctionLib? = null

    private fun functionLibOf(sentenceContext: SentenceContext): FunctionLib? {
        val libs = sentenceContext.findOwnedItemList { it == M2mTransform.functionLibItemTypeName }.mapNotNull { it.item as? FunctionLib }
        return when (libs.size) {
            0 -> null
            1 -> libs[0]
            // several: a function is found in the first that has it
            else -> object : FunctionLib {
                override val declaration: List<FunctionDefinitionFloating> get() = libs.flatMap { it.declaration }
                override fun findOwnedDeclarationOrNull(functionName: String) = libs.firstNotNullOfOrNull { it.findOwnedDeclarationOrNull(functionName) }
            }
        }
    }

    /**
     * rules are data classes (equal when name and 'top' are equal), so the location of a rule is only used
     * when no other transform has an equal rule, otherwise the location of the transform is used
     */
    private fun ruleLocation(def: M2mTransformRuleSet, ruleName: SimpleName): InputLocation? {
        val rule = def.findOwnedRuleOrNull(ruleName)
        val unique = null != rule && (_asm?.allTransformRuleSet?.count { rs -> rs.findOwnedRuleOrNull(ruleName) == rule } ?: 0) <= 1
        return when {
            unique -> _locationMap?.get(rule) ?: _locationMap?.get(def)
            else -> _locationMap?.get(def)
        }
    }

    /**
     * DP61 (David 30 Dec 2026): a variable given as a domain argument of a call, that nothing else binds, is bound by the call;
     * if it is used nowhere else that may be a typo: a WARNING (M2M-059). '\$something' as a domain argument means "some partner exists";
     * anywhere else it is an ERROR (M2M-060). (That every domain is given is checked by [resolveRuleCall], M2M-058.)
     */
    private fun checkCallDomainVariables(def: M2mTransformRuleSet, rule: M2mTransformPatternRule) {
        val bound = mutableSetOf<String>()
        val visited = mutableSetOf<M2mTransformRule>()
        fun bindAll(r: M2mTransformRule) {
            if (!visited.add(r)) return
            r.domainSignature.forEach { bound.add(it.variable.name.value) }
            r.parameters.forEach { bound.add(it.name.value) }
            if (r is M2mTransformPatternRule) {
                r.pivot.forEach { bound.add(it.name.value) }
                r.domainTemplate.map { it.rhs }.forEach { bindTemplate(it, bound) }
            }
            r.extends.forEach { e -> e.resolved?.let { bindAll(it) } }
        }
        bindAll(rule)
        val used = mutableListOf<String>()
        val somethingUses = mutableListOf<RootExpression>()
        _somethingUses = somethingUses
        try {
            rule.domainTemplate.map { it.rhs }.forEach { usesInTemplate(it, used) }
            if (rule is M2MTransformMapping) rule.domainAssignment.forEach { usesIn(it.expression, emptySet(), used) }
            rule.when_?.let { usesIn(it, emptySet(), used) }
            rule.where.forEach { callUses(it, used) }
        } finally {
            _somethingUses = null
            _enumLiteralStarts.clear()
        }
        val calls = M2mWhenCalls.sites(rule.when_).map { it.call } + rule.where
        val asDomainArgument = calls.flatMap { c -> c.domainArgument.map { it.expression }.filterIsInstance<RootExpression>().filter { SOMETHING == it.name } }
        val inRule = "In rule '${rule.name.value}' of transform '${def.name.value}'"
        somethingUses.filter { u -> asDomainArgument.none { it === u } }.forEach { _ ->
            _issues.error(ruleLocation(def, rule.name), M2mTransformIssues.M2M_060_SOMETHING_NOT_A_DOMAIN_ARGUMENT, "$inRule, '$SOMETHING' is used, but it may only be the value of a domain in a rule call.")
        }
        // DP61: in a mapping (one direction), a call cannot find a value for a source domain (mode analysis; relations: M2M-108/M2M-015 when run)
        if (rule is M2MTransformMapping) {
            rule.domainAssignment.map { it.domainRef }.distinct().forEach { td ->
                val args = M2mCheckDirection.unboundSourceArguments(rule, td)
                if (args.isNotEmpty()) _issues.error(ruleLocation(def, rule.name), M2mTransformIssues.M2M_061_CALL_FINDS_SOURCE, M2mCheckDirection.unboundSourceArgumentsMessage(rule, td, args))
            }
        }
        val warned = mutableSetOf<String>()
        calls.forEach { c ->
            c.domainArgument.forEach { da ->
                val a = da.expression
                if (a is RootExpression && !a.isSelf && !a.isNothing && !a.name.startsWith("$") && a.name !in bound && used.count { it == a.name } <= 1 && warned.add(a.name)) {
                    _issues.warn(
                        ruleLocation(def, rule.name), M2mTransformIssues.M2M_059_CALL_VARIABLE_NOT_USED,
                        "$inRule, the variable '${a.name}' given for domain '${da.domainRef.value}' of the call of rule '${c.ruleName.value}' is bound by the call and used nowhere else."
                    )
                }
            }
        }
    }

    private fun resolveRuleCall(def: M2mTransformRuleSet, callerName: SimpleName, clause: String, call: RuleCall, locationMap: LocationMap?) {
        val location = locationMap?.get(def)
        val called = def.findAllRuleOrNull(call.ruleName)
        when (called) {
            null -> _issues.error(location, M2mTransformIssues.M2M_016_CALLED_RULE_NOT_FOUND, "In '$clause' clause of rule '${callerName.value}' in transform '${def.name.value}', the called rule '${call.ruleName.value}' is not found.")
            else -> {
                call.resolveAs(called)
                call.domainArgumentByDomain.keys.filter { it !in called.domainRefs }.forEach { dr ->
                    _issues.error(location, M2mTransformIssues.M2M_017_CALLED_RULE_NO_DOMAIN, "In '$clause' clause of rule '${callerName.value}' in transform '${def.name.value}', the called rule '${call.ruleName.value}' has no domain '${dr.value}'.")
                }
                // DP61 (David 30 Dec 2026): every call names all domains of the called rule
                called.domainRefs.distinct().filter { it !in call.domainArgumentByDomain.keys }.forEach { dr ->
                    _issues.error(location, M2mTransformIssues.M2M_058_CALL_DOMAIN_MISSING, "In '$clause' clause of rule '${callerName.value}' in transform '${def.name.value}', the call of rule '${call.ruleName.value}' does not give domain '${dr.value}'.")
                }
                val paramNames = called.parameters.map { it.name }
                call.ruleArgumentByName.keys.filter { it !in paramNames }.forEach { an ->
                    _issues.error(location, M2mTransformIssues.M2M_018_CALLED_RULE_NO_PARAMETER, "In '$clause' clause of rule '${callerName.value}' in transform '${def.name.value}', the called rule '${call.ruleName.value}' has no parameter '${an.value}'.")
                }
            }
        }
    }

    /**
     * a transform named in 'extends' is looked up in this text: by qualified name, or by simple name in the same namespace first;
     * then (MT20) in the sentence context, as an item of type [M2mTransform.transformRuleSetItemTypeName] (e.g. a library transform):
     * by qualified name, or by simple name in the namespace of [def] then in each namespace it imports ('import ns', first import first).
     * A transform from the context was analysed in its own context; it is used as it is, never changed (see [checkLibraryRules]).
     */
    private fun resolveTransformExtends(asm: M2mTransformDomain, def: M2mTransformRuleSet, sentenceContext: SentenceContext) {
        def.extends.forEach { ref ->
            val name = ref.reference.asPossiblyQualifiedName
            val all = asm.allTransformRuleSet
            val found = when (name) {
                is QualifiedName -> all.firstOrNull { it.qualifiedName == name }
                else -> all.firstOrNull { it.namespace === def.namespace && it.name.value == name.value }
                    ?: all.firstOrNull { it.name.value == name.value }
            } ?: findTransformInContext(sentenceContext, def, name)
            when (found) {
                null -> _issues.error(null, M2mTransformIssues.M2M_019_EXTENDED_TRANSFORM_NOT_FOUND, "Transform '${name.value}' extended by transform '${def.name.value}' not found, neither in the text nor in the sentence context.")
                else -> ref.resolved = found
            }
        }
    }

    private fun findTransformInContext(sentenceContext: SentenceContext, def: M2mTransformRuleSet, name: PossiblyQualifiedName): M2mTransformRuleSet? {
        val candidates = when (name) {
            is QualifiedName -> listOf(name)
            is SimpleName -> listOf(def.namespace.qualifiedName.append(name)) + def.namespace.import.map { QualifiedName(it.value).append(name) }
        }
        return candidates.firstNotNullOfOrNull { qn ->
            sentenceContext.findItemListByQualifiedName(qn.parts.map { it.value }) { it == M2mTransform.transformRuleSetItemTypeName }
                .firstNotNullOfOrNull { it.item as? M2mTransformRuleSet }
        }
    }

    /**
     * MT20 link check (David 19 Dec 2026, MTX4): the rules that [def] inherits from transforms that are not in this text (library transforms)
     * were analysed against the types of the library. Where they run with the types of this text, each type they use must be in the
     * types domains of [def] (same qualified name), each property they use must be a property of that type, and its type must conform
     * to the type the library expects. Only read: the library rules are not changed.
     */
    private fun checkLibraryRules(asm: M2mTransformDomain, def: M2mTransformRuleSet) {
        val ownRules = asm.allTransformRuleSet.flatMap { it.rule }
        val libraryOwner = mutableMapOf<M2mTransformRule, M2mTransformRuleSet>()
        val visited = mutableListOf<M2mTransformRuleSet>()
        fun collect(rs: M2mTransformRuleSet) {
            rs.extends.mapNotNull { it.resolved }.forEach { sup ->
                if (visited.none { it === sup }) {
                    visited.add(sup)
                    if (asm.allTransformRuleSet.none { it === sup }) sup.rule.forEach { r -> if (!libraryOwner.containsKey(r)) libraryOwner[r] = sup }
                    collect(sup)
                }
            }
        }
        collect(def)
        if (libraryOwner.isEmpty()) return
        val inherited = def.allRule.filter { r -> ownRules.none { it === r } && libraryOwner.keys.any { it === r } }
        val userDomains = def.domainParameterResolved
        if (userDomains.size != def.domainParameterByName.size) return // an unresolved domain is already reported
        val location = _locationMap?.get(def)
        inherited.forEach { rule ->
            val owner = libraryOwner.entries.first { it.key === rule }.value
            val reported = mutableSetOf<String>()
            fun err(code: IssueCode?, hint: String?, msg: String) {
                if (reported.add(msg)) _issues.error(location, code, "Rule '${rule.name.value}' of transform '${owner.name.value}' (extended by transform '${def.name.value}'): $msg", hint)
            }
            checkLibraryRule(rule, owner, def, ::err)
        }
    }

    private fun checkLibraryRule(rule: M2mTransformRule, owner: M2mTransformRuleSet, def: M2mTransformRuleSet, err: (IssueCode?, String?, String) -> Unit) {
        val userDomains = def.domainParameterResolved
        val allUserDomains = userDomains.values.toList()
        fun isStd(td: TypeDefinition) = td.namespace.qualifiedName == StdLibDefault.qualifiedName
        fun userDefinition(td: TypeDefinition, domains: List<TypesDomain>): TypeDefinition? =
            domains.firstNotNullOfOrNull { it.findFirstDefinitionByPossiblyQualifiedNameOrNull(td.qualifiedName) }

        fun checkType(t: TypeInstance?, domains: List<TypesDomain>, domainText: String) {
            val td = t?.resolvedDefinitionOrNull ?: return
            if (!isStd(td) && td !is TupleType && null == userDefinition(td, domains)) {
                err(M2mTransformIssues.M2M_020_LIBRARY_RULE_TYPE.code, M2mTransformIssues.M2M_020_LIBRARY_RULE_TYPE.hint, "type '${td.qualifiedName.value}' is not in $domainText.")
            }
            t.typeArguments.forEach { checkType(it.type, domains, domainText) }
        }

        fun checkTemplate(rhs: PropertyTemplateRhs, type: TypeInstance?, domains: List<TypesDomain>, domainText: String) {
            when (rhs) {
                is ObjectTemplate -> {
                    val t = rhs.type ?: type
                    checkType(t, domains, domainText)
                    val libDef = t?.resolvedDefinitionOrNull
                    val libProps = t?.takeIf { null != libDef }?.allResolvedProperty?.associateBy { it.name } ?: emptyMap()
                    val userDef = libDef?.let { if (isStd(it)) it else userDefinition(it, domains) }
                    val userProps = userDef?.type()?.allResolvedProperty?.associateBy { it.name } ?: emptyMap()
                    rhs.propertyTemplateByName.forEach { (pn, pt) ->
                        val propName = PropertyName(pn.value)
                        val libProp = libProps[propName]
                        if (null != userDef && null != libProp) {
                            val userProp = userProps[propName]
                            when {
                                null == userProp -> err(M2mTransformIssues.M2M_021_LIBRARY_RULE_PROPERTY.code, M2mTransformIssues.M2M_021_LIBRARY_RULE_PROPERTY.hint, "type '${userDef.qualifiedName.value}' in $domainText has no property '${pn.value}'.")
                                userProp.typeInstance.conformsTo(libProp.typeInstance).not() ->
                                    err(M2mTransformIssues.M2M_022_LIBRARY_RULE_PROPERTY_TYPE.code, M2mTransformIssues.M2M_022_LIBRARY_RULE_PROPERTY_TYPE.hint, "property '${pn.value}' of type '${userDef.qualifiedName.value}' in $domainText has type '${userProp.typeInstance.signature(null, 0)}', which does not conform to '${libProp.typeInstance.signature(null, 0)}'.")
                            }
                        }
                        checkTemplate(pt.rhs, libProp?.typeInstance, domains, domainText)
                    }
                }

                is CollectionTemplate -> rhs.elements.forEach { checkTemplate(it, type?.typeArguments?.firstOrNull()?.type, domains, domainText) }
                else -> Unit
            }
        }

        fun domainText(dr: DomainReference): String = "the types domain '${def.domainParameterByName[dr]?.value}' of domain '${dr.value}'"
        rule.domainSignatureByDomain.forEach { (dr, dv) ->
            userDomains[dr]?.let { checkType(dv.variable.type, listOf(it), domainText(dr)) }
        }
        val anyDomainText = "the types domains of transform '${def.name.value}'"
        rule.parameters.forEach { checkType(it.type, allUserDomains, anyDomainText) }
        if (rule is M2mTransformPatternRule) {
            rule.pivot.forEach { checkType(it.type, allUserDomains, anyDomainText) }
            rule.domainTemplateByDomain.forEach { (dr, rhs) ->
                userDomains[dr]?.let { checkTemplate(rhs, rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type, listOf(it), domainText(dr)) }
            }
            // expressions (navigation, created objects, casts): typed with the library's types and with the types of 'def';
            // what fails only with the types of 'def' is a link error
            val libTypes = variableTypesOf(rule)
            fun rebase(t: TypeInstance): TypeInstance {
                val td = t.resolvedDefinitionOrNull ?: return t
                if (td is TupleType) return t
                val args = t.typeArguments.map { rebase(it.type).asTypeArgument }
                val target = if (isStd(td)) td else userDefinition(td, allUserDomains) ?: return t
                return if (target === td && args == t.typeArguments) t else target.type(args, t.isNullable)
            }
            val libErrors = expressionTypeErrors(owner, owner.domainParameterResolved, rule, libTypes).map { it.message }.toSet()
            val userErrors = expressionTypeErrors(owner, userDomains, rule, libTypes.mapValues { (_, t) -> rebase(t) })
            userErrors.filter { it.message !in libErrors }.forEach { err(it.code, it.hint, it.message) }
        }
    }

    /** the errors of typing (strictly) the expressions of [rule] in [domains], its variables typed by [variableTypes] */
    private fun expressionTypeErrors(owner: M2mTransformRuleSet, domainParameterResolved: Map<DomainReference, TypesDomain>, rule: M2mTransformPatternRule, variableTypes: Map<String, TypeInstance>): List<LanguageIssue> {
        val domains = domainParameterResolved.values.toList()
        val firstDomain = domains.firstOrNull() ?: return emptyList()
        val ns = firstDomain.namespace.firstOrNull { it.qualifiedName != StdLibDefault.qualifiedName } ?: firstDomain.namespace.firstOrNull() ?: return emptyList()
        val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        val resolvers = mutableMapOf<DomainReference?, ExpressionTypeResolver>()
        fun resolverFor(dr: DomainReference?) = resolvers.getOrPut(dr) {
            val lookup = typesDomainsFor(domainParameterResolved, dr)
            // the rule's type names as written in [owner] (its 'import-types'); an ambiguous name is reported for [owner] itself
            val typeNames = _typeNames.getOrPut(owner) { M2mTypeNames(owner) }
            ExpressionTypeResolver(
                firstDomain, ns, exprIssues, strict = true, specialValueTypes = variableTypes, functionLib = _functionLib, otherExpressionType = whenCallType,
                typeLookup = { pqn -> typeNames.lookup(pqn, lookup) }
            )
        }
        expressionsByDomainOf(rule).forEach { (e, dr) -> resolverFor(dr).typeFor(e, StdLibDefault.AnyType, null) }
        return exprIssues.errors.distinctBy { it.message }
    }

    /**
     * the lists of the ASM whose entries are found by name (or domain) must not have two entries with the same name;
     * checked here, not by the syntax analyser, so an ASM made in another way (e.g. by a transform) is checked too
     */
    private fun checkUniqueNames(asm: M2mTransformDomain) {
        fun <T, K> List<T>.reportDuplicates(key: (T) -> K, report: (K) -> Unit) =
            groupBy(key).filter { it.value.size > 1 }.keys.forEach(report)

        fun checkTemplate(rhs: PropertyTemplateRhs, where: String) {
            when (rhs) {
                is ObjectTemplate -> {
                    rhs.propertyTemplate.reportDuplicates({ it.propertyName }) { _issues.error(_locationMap?.get(rhs), M2mTransformIssues.M2M_023_DUPLICATE_PROPERTY_TEMPLATE, "$where, property '${it.value}' has more than one template in '${rhs.asString().replace(Regex("\\s+"), " ")}'.") }
                    rhs.propertyTemplate.forEach { checkTemplate(it.rhs, where) }
                }

                is CollectionTemplate -> rhs.elements.forEach { checkTemplate(it, where) }
                else -> Unit
            }
        }

        fun checkCall(call: RuleCall, where: String) {
            call.ruleArgument.reportDuplicates({ it.name }) { _issues.error(_locationMap?.get(call), M2mTransformIssues.M2M_024_DUPLICATE_RULE_ARGUMENT, "$where, the call of rule '${call.ruleName.value}' gives parameter '${it.value}' more than once.") }
            call.domainArgument.reportDuplicates({ it.domainRef }) { _issues.error(_locationMap?.get(call), M2mTransformIssues.M2M_025_DUPLICATE_DOMAIN_ARGUMENT, "$where, the call of rule '${call.ruleName.value}' gives domain '${it.value}' more than once.") }
        }

        asm.allTransformRuleSet.forEach { def ->
            val inTransform = "transform '${def.name.value}'"
            def.domainParameter.reportDuplicates({ it.name }) { _issues.error(_locationMap?.get(def), M2mTransformIssues.M2M_026_DUPLICATE_DOMAIN_PARAMETER, "Domain '${it.value}' is a parameter of $inTransform more than once.") }
            def.rule.reportDuplicates({ it.name }) { _issues.error(_locationMap?.get(def), M2mTransformIssues.M2M_027_DUPLICATE_RULE, "Rule '${it.value}' is defined more than once in $inTransform.") }
            def.rule.forEach { rule ->
                val inRule = "In rule '${rule.name.value}' of $inTransform"
                rule.parameters.reportDuplicates({ it.name }) { _issues.error(_locationMap?.get(rule), M2mTransformIssues.M2M_028_DUPLICATE_RULE_PARAMETER, "$inRule, parameter '${it.value}' is declared more than once.") }
                rule.domainSignature.reportDuplicates({ it.domainRef }) { _issues.error(_locationMap?.get(rule), M2mTransformIssues.M2M_029_DUPLICATE_RULE_DOMAIN, "$inRule, domain '${it.value}' is given more than once.") }
                if (rule is M2mTransformPatternRule) {
                    rule.pivot.reportDuplicates({ it.name }) { _issues.error(_locationMap?.get(rule), M2mTransformIssues.M2M_030_DUPLICATE_PIVOT, "$inRule, pivot '${it.value}' is declared more than once.") }
                    rule.domainTemplate.forEach { checkTemplate(it.rhs, inRule) }
                    (M2mWhenCalls.sites(rule.when_).map { it.call } + rule.where).forEach { checkCall(it, inRule) }
                }
            }
        }
        asm.allTransformTest.forEach { test ->
            val inTest = "transform-test '${test.name.value}'"
            test.domainParameter.reportDuplicates({ it.name }) { _issues.error(_locationMap?.get(test), M2mTransformIssues.M2M_031_DUPLICATE_TEST_DOMAIN, "Domain '${it.value}' is a parameter of $inTest more than once.") }
            test.testCase.reportDuplicates({ it.name }) { _issues.error(_locationMap?.get(test), M2mTransformIssues.M2M_032_DUPLICATE_TEST_CASE, "$inTest already contains a test-case named '${it.value}'.") }
            test.testCase.forEach { tc ->
                tc.domain.reportDuplicates({ it.domainRef }) { _issues.error(_locationMap?.get(tc), M2mTransformIssues.M2M_033_DUPLICATE_TEST_CASE_DOMAIN, "test-case '${tc.name.value}' gives domain '${it.value}' more than once.") }
            }
        }
    }

    private fun checkTransformExtends(def: M2mTransformRuleSet) {
        val supers = def.extends.mapNotNull { it.resolved }
        if (extendsTransitively(def, def, mutableListOf())) {
            _issues.error(null, M2mTransformIssues.M2M_034_EXTENDS_ITSELF, "Transform '${def.name.value}' extends itself (directly or through other transforms).")
            return
        }
        supers.forEach { sup ->
            if (sup.domainParameterByName != def.domainParameterByName) {
                val fmt = { m: Map<DomainReference, SimpleName> -> m.entries.joinToString { "${it.key.value}:${it.value.value}" } }
                _issues.error(null, M2mTransformIssues.M2M_035_EXTENDS_DOMAINS_DIFFER, "Transform '${def.name.value}' extends '${sup.name.value}', but their domains differ: (${fmt(def.domainParameterByName)}) and (${fmt(sup.domainParameterByName)}).")
            }
        }
        val inherited = supers.flatMap { it.allRule.map { r -> r.name } }.toSet()
        def.rule.forEach { r ->
            when {
                r.isOverride && r.name !in inherited ->
                    _issues.error(null, M2mTransformIssues.M2M_036_OVERRIDE_NOTHING, "Rule '${r.name.value}' in transform '${def.name.value}' is marked 'override', but no rule named '${r.name.value}' is inherited.")

                r.isOverride.not() && r.name in inherited ->
                    _issues.error(null, M2mTransformIssues.M2M_037_OVERRIDE_MISSING, "Rule '${r.name.value}' in transform '${def.name.value}' replaces an inherited rule with the same name, it must be marked 'override'.")
            }
        }
    }

    private fun extendsTransitively(def: M2mTransformRuleSet, target: M2mTransformRuleSet, visited: MutableList<M2mTransformRuleSet>): Boolean =
        def.extends.mapNotNull { it.resolved }.any { sup ->
            when {
                sup === target -> true
                visited.any { it === sup } -> false
                else -> {
                    visited.add(sup)
                    extendsTransitively(sup, target, visited)
                }
            }
        }

    /**
     * EP54 (strong typing): each expression of a pattern rule (template values, the target expressions of a mapping, a 'when' condition,
     * the arguments of 'when'/'where' calls) is typed statically, as the expressions of the references DSL are (strict).
     * The variables are typed by the domain signatures, pivots, parameters and templates of the rule, and by the domains of the rules
     * it calls ('map all' gives a List), and calls of functions by the function libs of the sentence context (EP80).
     * An untypable expression is an ERROR (EP78, David 24 Dec 2026; was a warning).
     */
    private fun checkExpressionTypes(def: M2mTransformRuleSet, rule: M2mTransformPatternRule) {
        val domains = def.domainParameterResolved.values.toList()
        val firstDomain = domains.firstOrNull() ?: return
        val ns = firstDomain.namespace.firstOrNull { it.qualifiedName != StdLibDefault.qualifiedName } ?: firstDomain.namespace.firstOrNull() ?: return
        val variableTypes = variableTypesOf(rule)
        val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        // a type name in an expression of a domain is looked up in that domain's types first, then in the others (as when the transform runs)
        val resolvers = mutableMapOf<DomainReference?, ExpressionTypeResolver>()
        fun resolverFor(dr: DomainReference?) = resolvers.getOrPut(dr) {
            val lookup = typesDomainsFor(def.domainParameterResolved, dr)
            ExpressionTypeResolver(
                firstDomain, ns, exprIssues, strict = true, specialValueTypes = variableTypes, functionLib = _functionLib, otherExpressionType = whenCallType,
                typeLookup = { pqn -> lookupType(def, rule.name, pqn, lookup) }
            )
        }
        val location = ruleLocation(def, rule.name)
        val exprTypes = expressionsByDomainOf(rule).map { (e, dr) -> Pair(e, resolverFor(dr).typeFor(e, StdLibDefault.AnyType, location)) }
        exprIssues.errors.distinctBy { it.message }.forEach { i ->
            _issues.error(i.location ?: location, i.code, "In rule '${rule.name.value}' of transform '${def.name.value}': ${i.message}", i.hint, data = i.data)
        }
        checkTemplateReferenceValues(def, rule, exprTypes)
    }

    /**
     * EP73 (David 21 Dec 2026): for a 'ref' property p (as Reference<K,V>), the value in 'p == e' must be a V (the referred object),
     * the value in '&p == e' a K (a name, String or List<String>, or a reference); the same rule as for '&p := e' / 'p := e'
     * (see [ExpressionTypeResolver.referenceAssignmentIssueOrNull]). An ERROR. A template that is only a variable binds it, so is not checked.
     */
    private fun checkTemplateReferenceValues(def: M2mTransformRuleSet, rule: M2mTransformPatternRule, exprTypes: List<Pair<Expression, TypeInstance>>) {
        fun typeOf(e: Expression): TypeInstance? = exprTypes.firstOrNull { it.first === e }?.second
        fun walk(rhs: PropertyTemplateRhs, type: TypeInstance?) {
            when (rhs) {
                is ObjectTemplate -> {
                    val t = rhs.type ?: type
                    rhs.propertyTemplateByName.forEach { (pn, pt) ->
                        val pd = t?.takeIf { null != it.resolvedDefinitionOrNull }?.findAllResolvedPropertyOrNull(PropertyName(pn.value))
                        val ptRhs = pt.rhs
                        // '&' on a property not declared 'ref' is reported by checkTemplateProperties
                        val ampOnNonRef = null != pd && pt.isReference && pd.isReference.not() && "true" != pd.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR]
                        if (null != pd && !ampOnNonRef && ptRhs is PropertyTemplateExpression && ptRhs.expression !is RootExpression) {
                            val vt = typeOf(ptRhs.expression)
                            val issue = vt?.let { ExpressionTypeResolver.referenceAssignmentIssueOrNull(pt.isReference, it, pd, t!!.typeName.value, "==") }
                            if (null != issue) {
                                _issues.error(ruleLocation(def, rule.name), M2mTransformIssues.M2M_038_TEMPLATE_REFERENCE_VALUE, "In rule '${rule.name.value}' of transform '${def.name.value}', $issue")
                            }
                        }
                        walk(ptRhs, templatePropertyType(pt, pd))
                    }
                }

                is CollectionTemplate -> rhs.elements.forEach { walk(it, type?.typeArguments?.firstOrNull()?.type) }
                else -> Unit
            }
        }
        rule.domainTemplateByDomain.forEach { (dr, rhs) -> walk(rhs, rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type) }
    }

    /**
     * the expressions of [rule], each with the domain it belongs to (null if none): the values in a domain's template,
     * the target expression of a mapping's domain, a domain argument of a 'when'/'where' call;
     * a type name in such an expression is found in the types of that domain first, as when the transform runs
     */
    private fun expressionsByDomainOf(rule: M2mTransformPatternRule): List<Pair<Expression, DomainReference?>> {
        val exprs = mutableListOf<Pair<Expression, DomainReference?>>()
        fun inTemplate(rhs: PropertyTemplateRhs, dr: DomainReference) {
            when (rhs) {
                is ObjectTemplate -> rhs.propertyTemplate.forEach { inTemplate(it.rhs, dr) }
                is CollectionTemplate -> rhs.elements.forEach { inTemplate(it, dr) }
                // a template that is only a variable binds it
                is PropertyTemplateExpression -> if (rhs.expression !is RootExpression) exprs.add(Pair(rhs.expression, dr))
                else -> Unit
            }
        }
        rule.domainTemplateByDomain.forEach { (dr, rhs) -> inTemplate(rhs, dr) }
        if (rule is M2MTransformMapping) rule.domainAssignment.forEach { exprs.add(Pair(it.expression, it.domainRef)) }
        fun inCall(c: RuleCall) {
            c.ruleArgumentByName.values.forEach { exprs.add(Pair(it, null)) }
            c.domainArgumentByDomain.forEach { (dr, a) -> if (a !is RootExpression) exprs.add(Pair(a, dr)) }
        }
        when (val wn = rule.when_) {
            null -> Unit
            is RuleCall -> inCall(wn)
            else -> {
                // a Boolean 'when': the calls in it are typed Boolean (see [whenCallType]), their arguments here
                exprs.add(Pair(wn, null))
                M2mWhenCalls.sites(wn).forEach { inCall(it.call) }
            }
        }
        rule.where.forEach { inCall(it) }
        return exprs
    }

    /** the types domains of [domainParameterResolved] in the order a type name in an expression of domain [dr] is looked up: that domain first */
    private fun typesDomainsFor(domainParameterResolved: Map<DomainReference, TypesDomain>, dr: DomainReference?): List<TypesDomain> =
        (listOfNotNull(dr?.let { domainParameterResolved[it] }) + domainParameterResolved.values).distinct()

    /**
     * the type of a variable bound to values of types [a] and [b]: its value fits both, so it is the more specific of them
     * (nullable only if both are), or null if neither conforms to the other
     */
    private fun mostSpecificOrNull(a: TypeInstance, b: TypeInstance): TypeInstance? {
        if (a == b) return a
        // an unresolvable type (reported elsewhere) can't be compared
        if (null == a.resolvedDefinitionOrNull || null == b.resolvedDefinitionOrNull) return null
        val an = a.notNullable()
        val bn = b.notNullable()
        val t = when {
            an.conformsTo(bn) -> a
            bn.conformsTo(an) -> b
            else -> return null
        }
        return if (a.isNullable && b.isNullable) t.nullable() else t.notNullable()
    }

    /** the static types of the variables of [rule]: Any where a variable is bound but its type is not known (or its bindings have types neither of which conforms to the other) */
    private fun variableTypesOf(rule: M2mTransformPatternRule): Map<String, TypeInstance> {
        val bound = mutableSetOf<String>()
        val visited = mutableSetOf<M2mTransformRule>()
        fun bindAll(r: M2mTransformRule) {
            if (!visited.add(r)) return
            r.domainSignature.forEach { bound.add(it.variable.name.value) }
            r.parameters.forEach { bound.add(it.name.value) }
            if (r is M2mTransformPatternRule) {
                r.pivot.forEach { bound.add(it.name.value) }
                r.domainTemplate.map { it.rhs }.forEach { bindTemplate(it, bound) }
                (M2mWhenCalls.sites(r.when_).filter { it.binds }.map { it.call } + r.where).forEach { c -> c.domainArgumentByDomain.values.forEach { a -> if (a is RootExpression) bound.add(a.name) } }
            }
            r.extends.forEach { e -> e.resolved?.let { bindAll(it) } }
        }
        bindAll(rule)

        val typed = mutableMapOf<String, TypeInstance?>() // null: bound more than once with different types
        // a variable declared with a type (domain signature, pivot, parameter) has that type, the templates that bind it do not change it
        val declared = mutableSetOf<String>()
        fun declare(name: String, t: TypeInstance?) {
            if (null == t) return
            typed[name] = if (typed.containsKey(name)) typed[name]?.let { mostSpecificOrNull(it, t) } else t
            declared.add(name)
        }
        fun bind(name: String, t: TypeInstance?) {
            if (null == t || name in declared) return
            typed[name] = if (typed.containsKey(name)) typed[name]?.let { mostSpecificOrNull(it, t) } else t
        }
        rule.domainSignature.forEach { declare(it.variable.name.value, it.variable.type) }
        rule.pivot.forEach { declare(it.name.value, it.type) }
        rule.parameters.forEach { declare(it.name.value, it.type) }
        fun bindTemplate(rhs: PropertyTemplateRhs, type: TypeInstance?) {
            when (rhs) {
                is ObjectTemplate -> {
                    val t = rhs.type ?: type
                    rhs.identifier?.let { bind(it.value, t) }
                    val props = t?.takeIf { null != it.resolvedDefinitionOrNull }?.let { templateNameTypes(it) } ?: emptyMap()
                    rhs.propertyTemplateByName.forEach { (pn, pt) -> bindTemplate(pt.rhs, if (pt.isReference) templatePropertyType(pt, t?.findAllResolvedPropertyOrNull(PropertyName(pn.value))) else props[PropertyName(pn.value)]) }
                }

                is CollectionTemplate -> {
                    rhs.identifier?.let { bind(it.value, type) }
                    rhs.gaps.forEach { g -> g?.name?.let { bind(it.value, type) } }
                    rhs.elements.forEach { bindTemplate(it, type?.typeArguments?.firstOrNull()?.type) }
                }

                is PropertyTemplateExpression -> (rhs.expression as? RootExpression)?.let { if (!it.isSelf && !it.isNothing) bind(it.name, type) }
                else -> Unit
            }
        }
        rule.domainTemplateByDomain.forEach { (dr, rhs) -> bindTemplate(rhs, rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type) }
        // a variable that is only given to a called rule gets the type of that rule's domain
        val boundByRule = typed.keys.toSet()
        (M2mWhenCalls.sites(rule.when_).filter { it.binds }.map { it.call } + rule.where).forEach { c ->
            val forAll = c is RuleWhenRelationHoldsForAll || c is RuleWhenMappingHoldsForAll || c is RuleWhereCallRelationForAll || c is RuleWhereCallMappingForAll
            c.domainArgumentByDomain.forEach { (dr, a) ->
                if (a is RootExpression && !a.isSelf && !a.isNothing && a.name !in boundByRule) {
                    val t = c.resolved?.findOwnedDomainSignatureOrNull(dr)?.variable?.type
                    // R3d: a variable given only to an 'all[..1]' / 'opt' call holds one nullable value
                    val single = (c as? RuleWhereForAll)?.bounds?.atMostOne ?: false
                    bind(a.name, when {
                        forAll && null != t && single -> t.nullable()
                        forAll && null != t -> StdLibDefault.List.type(listOf(t.asTypeArgument))
                        else -> t
                    })
                }
            }
        }
        return bound.associateWith { typed[it] ?: StdLibDefault.AnyType }
    }


    /** R3d: 'all[min..max]': 0 <= min <= max, max >= 1 */
    private fun checkCallBounds(asm: M2mTransformDomain) {
        asm.allTransformRuleSet.forEach { rs ->
            rs.rule.forEach { r ->
                (r as? M2mTransformPatternRule)?.where?.filterIsInstance<RuleWhereForAll>()?.forEach { c ->
                    val b = c.bounds
                    val max = b.max
                    if (b.min < 0 || (null != max && (max < b.min || max < 1))) {
                        _issues.error(_locationMap?.get(c), M2mTransformIssues.M2M_050_CALL_BOUNDS, "In rule '${r.name.value}', the bounds of the call '${b.keyword()}' to rule '${c.ruleName.value}' are not valid.")
                    }
                }
            }
        }
    }

    /**
     * C18a (David 28 Dec 2026): the first row (in written order) with the source values wins. A row whose values for all domains but one
     * are literals equal to those of an earlier row is never used towards that one domain: WARNING.
     */
    /** a 'related'/'mapped' call is typed Boolean (its arguments are typed as expressions of the rule, see [expressionsByDomainOf]) */
    private val whenCallType: (ExpressionTypeResolver, Expression, TypeInstance) -> TypeInstance? = { _, e, _ -> if (e is RuleWhen) StdLibDefault.Boolean else null }

    /**
     * A6 (Boolean 'when', David 28 Dec 2026): a 'related'/'mapped' call may stand only as an operand of 'and', 'or', 'not' or parentheses
     * in a 'when'; under '==', 'xor', '?:', in a lambda or in any other expression of the rule it is an ERROR (M2M-054).
     */
    private fun checkCallPositions(def: M2mTransformRuleSet, rule: M2mTransformRule) {
        fun report(call: RuleWhen, where: String) = _issues.error(
            ruleLocation(def, rule.name), M2mTransformIssues.M2M_054_CALL_POSITION,
            "In rule '${rule.name.value}' of transform '${def.name.value}', '${call.asString().replace(Regex("\\s+"), " ").trim()}' $where."
        )
        fun callsIn(e: Expression?): List<RuleWhen> = when (e) {
            null -> emptyList()
            is RuleWhen -> listOf(e) + M2mWhenCalls.subExpressions(e).flatMap { callsIn(it) }
            else -> M2mWhenCalls.subExpressions(e).flatMap { callsIn(it) }
        }
        fun inTemplate(rhs: PropertyTemplateRhs?): List<RuleWhen> = when (rhs) {
            is ObjectTemplate -> rhs.propertyTemplate.flatMap { inTemplate(it.rhs) }
            is CollectionTemplate -> rhs.elements.flatMap { inTemplate(it) }
            is PropertyTemplateExpression -> callsIn(rhs.expression)
            else -> emptyList()
        }
        val sites = M2mWhenCalls.sites((rule as? M2mTransformPatternRule)?.when_)
        sites.filterNot { it.allowed }.forEach { report(it.call, "may be combined only by 'and', 'or', 'not' and parentheses") }
        sites.forEach { site -> M2mWhenCalls.subExpressions(site.call).flatMap { callsIn(it) }.forEach { report(it, "is an argument of a call") } }
        val outside = mutableListOf<RuleWhen>()
        if (rule is M2mTransformPatternRule) {
            rule.domainTemplate.forEach { outside += inTemplate(it.rhs) }
            rule.where.forEach { w -> (w.ruleArgument.map { it.expression } + w.domainArgument.map { it.expression }).forEach { outside += callsIn(it) } }
        }
        if (rule is M2MTransformMapping) rule.domainAssignment.forEach { outside += callsIn(it.expression) }
        if (rule is M2MTransformTable) rule.row.forEach { row -> row.value.forEach { outside += callsIn(it) } }
        outside.forEach { report(it, "may stand only in a 'when'") }
    }

    private fun checkTableRowsUsed(asm: M2mTransformDomain) {
        fun literalKey(e: Expression?): Any? = (e as? LiteralExpression)?.let { Pair(it.qualifiedTypeName, it.value) }
        asm.allTransformRuleSet.forEach { rs ->
            rs.rule.filterIsInstance<M2MTransformTable>().forEach { t ->
                val n = t.domainSignature.size
                for (towards in 0 until n) {
                    val seen = mutableMapOf<List<Any?>, Int>()
                    t.row.forEachIndexed { ri, row ->
                        val key = (0 until n).filter { it != towards }.map { literalKey(row.value.getOrNull(it)) }
                        if (key.all { null != it }) {
                            val earlier = seen[key]
                            when (earlier) {
                                null -> seen[key] = ri
                                else -> _issues.warn(
                                    _locationMap?.get(row), M2mTransformIssues.M2M_051_TABLE_ROW_NEVER_USED,
                                    "In table '${t.name.value}', row ${ri + 1} is never used towards domain '${t.domainSignature[towards].domainRef.value}': row ${earlier + 1} has the same values for the other domains."
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * B24 (David 28 Dec 2026), #93: enforcing a relation again changes nothing (hippocraticness) only if its existing partner is found again, i.e. the relation
     * has pivots or its template sets every identifying property of the target type. Detectable here: a target type with 'idn' properties that the template
     * of a relation without pivots does not set (a references identity is not known here): WARNING.
     */
    private fun checkUpdateIdentity(asm: M2mTransformDomain) {
        asm.allTransformRuleSet.forEach { rs ->
            rs.rule.filterIsInstance<M2MTransformRelation>().filter { it.pivot.isEmpty() }.forEach { rel ->
                rel.domainTemplate.forEach { dt ->
                    val obj = dt.rhs as? ObjectTemplate
                    val type = obj?.type
                    if (null != obj && null != type) {
                        val idn = type.allResolvedProperty.filter { it.isIdentity }.map { it.name }
                        val notSet = idn.filter { null == obj.findOwnedPropertyTemplateOrNull(SimpleName(it.value)) }
                        if (idn.isNotEmpty() && notSet.isNotEmpty()) {
                            _issues.warn(
                                ruleLocation(rs, rel.name), M2mTransformIssues.M2M_057_UPDATE_IDENTITY_NOT_SET,
                                "The template of relation '${rel.name.value}' for domain '${dt.domainRef.value}' does not set the 'idn' propert${if (notSet.size == 1) "y" else "ies"} ${notSet.joinToString { "'${it.value}'" }} of '${type.typeName.value}' and the relation has no pivots: enforcing it again may not find the objects it built."
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * B23a (David 28 Dec 2026): a rule that extends another is checked and applied instead of it, so a property template of the extended
     * rule's template for a domain that the extending rule's template for that domain does not have is neither checked nor applied for it: WARNING.
     */
    private fun checkSubRuleTemplates(asm: M2mTransformDomain) {
        asm.allTransformRuleSet.forEach { rs ->
            rs.rule.filterIsInstance<M2mTransformPatternRule>().forEach { sub ->
                sub.extends.forEach { e ->
                    val base = rs.findAllRuleOrNull(e.reference.asPossiblyQualifiedName.simpleName) as? M2mTransformPatternRule
                    base?.domainTemplate?.forEach { bt ->
                        val baseObj = bt.rhs as? ObjectTemplate
                        val subObj = sub.findOwnedDomainTemplateOrNull(bt.domainRef)?.rhs as? ObjectTemplate
                        if (null != baseObj && null != subObj) {
                            val missing = baseObj.propertyTemplate.map { it.propertyName }.filter { null == subObj.findOwnedPropertyTemplateOrNull(it) }
                            if (missing.isNotEmpty()) {
                                _issues.warn(
                                    ruleLocation(rs, sub.name), M2mTransformIssues.M2M_052_SUBRULE_OMITS_BASE_TEMPLATE,
                                    "Rule '${sub.name.value}' extends rule '${base.name.value}' but its template for domain '${bt.domainRef.value}' does not have ${missing.joinToString { "'${it.value}'" }}: that part of the template of '${base.name.value}' is not checked or applied where '${sub.name.value}' is chosen."
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 'unique domain': Q22 (David 31 Dec 2026), the marker on a mapping's target domain is an ERROR (each binding builds or finds its own target, so it
     * says nothing); Q23, a rule inherits the marker of each rule it extends, so dropping it on a domain the extending rule declares is an ERROR
     * (adding it is allowed: it only narrows the extending rule)
     */
    private fun checkUniqueMarkers(asm: M2mTransformDomain) {
        asm.allTransformRuleSet.forEach { rs ->
            rs.rule.forEach { rule ->
                if (rule is M2MTransformMapping) {
                    rule.domainAssignment.forEach { da ->
                        if (rule.domainSignature.any { it.domainRef == da.domainRef && it.isUnique }) {
                            _issues.error(
                                ruleLocation(rs, rule.name), M2mTransformIssues.M2M_137_UNIQUE_MAPPING_TARGET,
                                "Mapping '${rule.name.value}' marks its target domain '${da.domainRef.value}' 'unique': each binding of a mapping builds or finds its own target object, so the marker says nothing there."
                            )
                        }
                    }
                }
                rule.extends.forEach { e ->
                    val base = rs.findAllRuleOrNull(e.reference.asPossiblyQualifiedName.simpleName) ?: return@forEach
                    base.domainSignature.filter { it.isUnique }.forEach { bs ->
                        val own = rule.domainSignature.firstOrNull { it.domainRef == bs.domainRef }
                        if (null != own && own.isUnique.not()) {
                            _issues.error(
                                ruleLocation(rs, rule.name), M2mTransformIssues.M2M_138_UNIQUE_DROPPED,
                                "Rule '${rule.name.value}' extends rule '${base.name.value}', whose domain '${bs.domainRef.value}' is 'unique', but does not mark that domain 'unique': an extending rule inherits the marker and may not drop it."
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * A3/B4 (Boolean 'when', David 28 Dec 2026): a rule depends on every rule called in its 'when' (negatively under an odd number of 'not'),
     * and negatively on the rules that extend those (choosing an extending rule hides a negation); 'where' calls add no dependency.
     * A cycle of dependencies with a negative one is a WARNING (M2M-055): such answers may be caught waiting for each other,
     * which is a run-time ERROR for those bindings only.
     */
    private fun checkWhenCycles(asm: M2mTransformDomain) {
        asm.allTransformRuleSet.forEach { rs ->
            val rules = rs.allRule
            fun named(n: SimpleName) = rs.findAllRuleOrNull(n)
            fun withExtending(r: M2mTransformRule) = listOf(r) + rules.filter { e -> e !== r && e.extendsRule(r) { named(it) } }
            // the edges of one call site: (called rule, negative), and each rule extending it (negative: choosing it means the base does not apply)
            fun siteEdges(site: WhenCallSite): List<Pair<M2mTransformRule, Boolean>> = when (val called = site.call.resolved ?: named(site.call.ruleName)) {
                null -> emptyList()
                else -> listOf(Pair(called, site.negative)) + withExtending(called).drop(1).map { Pair(it, true) }
            }
            // edges: rule -> (called rule, negative); nested waits (1', 28 Dec 2026): a rule also depends on the 'when's its 'where' reaches,
            // except calls about a rule on the way down (an ancestor binding, answered in place)
            val edges = rules.associateWith { top ->
                val own = M2mWhenCalls.sites((top as? M2mTransformPatternRule)?.when_).flatMap { siteEdges(it) }
                val reached = mutableListOf<Pair<M2mTransformRule, List<M2mTransformRule>>>()
                val seen = mutableSetOf<M2mTransformRule>()
                fun walk(r: M2mTransformRule, path: List<M2mTransformRule>) {
                    val pr = r as? M2mTransformPatternRule ?: return
                    for (w in pr.where) {
                        val called = w.resolved ?: named(w.ruleName) ?: continue
                        for (c in withExtending(called)) {
                            if (c in path || c === r || seen.add(c).not()) continue
                            reached.add(Pair(c, path + r))
                            walk(c, path + r)
                        }
                    }
                }
                walk(top, emptyList())
                val inTree = reached.map { it.first }.toSet()
                val nested = reached.flatMap { (q, path) ->
                    M2mWhenCalls.sites((q as? M2mTransformPatternRule)?.when_).flatMap { site ->
                        val called = site.call.resolved ?: named(site.call.ruleName)
                        when {
                            null == called || called in path -> emptyList()
                            else -> {
                                if (called in inTree && called !== q) {
                                    _issues.warn(
                                        ruleLocation(rs, q.name), M2mTransformIssues.M2M_056_WHEN_CALL_INSIDE_OWN_UNIT,
                                        "The 'when' of rule '${q.name.value}', reached through the 'where' of rule '${top.name.value}', asks about rule '${called.name.value}', which the same 'where' calls also reach, not on the way down to '${q.name.value}': if it asks about a binding of the same unit, that is an ERROR when the transform runs."
                                    )
                                }
                                siteEdges(site)
                            }
                        }
                    }
                }
                own + nested
            }
            // strongly connected components (Tarjan)
            var index = 0
            val idx = mutableMapOf<M2mTransformRule, Int>()
            val low = mutableMapOf<M2mTransformRule, Int>()
            val stack = mutableListOf<M2mTransformRule>()
            val onStack = mutableSetOf<M2mTransformRule>()
            val sccs = mutableListOf<List<M2mTransformRule>>()
            fun strong(v: M2mTransformRule) {
                idx[v] = index; low[v] = index; index++
                stack.add(v); onStack.add(v)
                edges[v]?.forEach { (w, _) ->
                    if (null == idx[w]) {
                        strong(w); low[v] = minOf(low[v]!!, low[w]!!)
                    } else if (w in onStack) low[v] = minOf(low[v]!!, idx[w]!!)
                }
                if (low[v] == idx[v]) {
                    val c = mutableListOf<M2mTransformRule>()
                    do {
                        val w = stack.removeLast(); onStack.remove(w); c.add(w)
                    } while (w !== v)
                    sccs.add(c)
                }
            }
            rules.forEach { if (null == idx[it]) strong(it) }
            sccs.forEach { c ->
                val inC = c.toSet()
                val negative = c.any { r -> edges[r]?.any { (w, neg) -> neg && w in inC } ?: false }
                if (negative) {
                    val first = rules.first { it in inC }
                    val names = rules.filter { it in inC }.joinToString { "'${it.name.value}'" }
                    _issues.warn(
                        ruleLocation(rs, first.name), M2mTransformIssues.M2M_055_WHEN_CYCLE_THROUGH_NOT,
                        "The 'when' clauses of rule(s) $names depend on each other through 'not' (or the choice of an extending rule): bindings that wait only for each other there cannot be answered, which is an ERROR when the transform runs or checks."
                    )
                }
            }
        }
    }

    private fun memberText(rhs: PropertyTemplateRhs): String = when (rhs) {
        is ObjectTemplate -> rhs.identifier?.let { "'${it.value}'" } ?: "'${rhs.asString().replace(Regex("\\s+"), " ").trim()}'"
        else -> "'${rhs.asString().replace(Regex("\\s+"), " ").trim()}'"
    }
}

/** DP60a: what a segment's rule accepts, as a type and the known values of properties (a literal: true; a string start: false) */
private class SegmentGuard(val type: TypeInstance?, val value: Map<String, Pair<Any, Boolean>>, val decided: Boolean)
