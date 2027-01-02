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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.objectgraph.api.whileAsking
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.expressions.asm.asWritten
import net.akehurst.language.base.api.key
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.AsmValue
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.agl.m2mTransform.processor.interpreter.ExecutionStepCombined
import net.akehurst.language.agl.m2mTransform.processor.interpreter.M2mPatternExecutorCombined
import net.akehurst.language.agl.m2mTransform.processor.interpreter.TargetValueCheck
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.CreateObjectExpression
import net.akehurst.language.expressions.api.LiteralExpression
import net.akehurst.language.agl.m2mTransform.processor.interpreter.PartnerAnswer
import net.akehurst.language.agl.m2mTransform.processor.interpreter.LookupReads
import net.akehurst.language.agl.m2mTransform.processor.interpreter.LookupWaits
import net.akehurst.language.expressions.processor.AglValueEquality
import net.akehurst.language.expressions.asm.ExpressionExt.freeVariables
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.InfixExpression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.expressions.api.PropertyCall
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.api.VariableAssignmentStatement
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.TypedLambda
import net.akehurst.language.m2mTransform.asm.DomainAssignmentDefault
import net.akehurst.language.m2mTransform.asm.CallBoundsDefault
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.m2mTransform.asm.RuleWhenRelationHoldsDefault
import net.akehurst.language.m2mTransform.api.*
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.RESULT
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.cartesianProduct
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.collectionTemplateMatches
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.domainArgumentNames
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.ruleArgumentNames
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.MappingStep
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.MappingStepKind
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.orderMappingSteps
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.extendsRule
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.ruleFor
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.ruleNamed
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.hasOverridingRule
import net.akehurst.language.m2mTransform.processor.TemplateMatchResult.Companion.merge
import net.akehurst.language.m2mTransform.api.RuleWhereForAll
import net.akehurst.language.agl.m2mTransform.processor.interpreter.ObjectTemplateObjectTemplateExt.constructorArgumentTemplates
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ExecutionTraceListener
import net.akehurst.language.objectgraph.api.TraceStepKind
import net.akehurst.language.objectgraph.api.allVisibleNamedValues
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.objectgraph.api.withTypeCache
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.api.PrimitiveType
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.api.TupleType
import net.akehurst.language.types.api.CollectionType
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.reference.asm.IdentityIndex
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection

/**
 * One m2m interpreter with both a non-suspending and a suspending API (transform / transformSuspend).
 * Behaviour is that of M2mTransformInterpreter.
 *
 * Same approach as ObjectGraphAccessorMutatorByReflection and ExpressionsInterpreterOverTypedObjectCombined:
 * each function body is written once, as a 'private inline fun xxxInternal', called by a non-suspending
 * and a suspending wrapper. The calls that differ (other rule functions, expression evaluation, object graph access)
 * are passed in as lambdas. Inline functions cannot be recursive, so every call to another rule function
 * goes through a lambda that calls the (non-inline) wrapper of the same mode.
 *
 * Relation rules are executed by M2mPatternExecutorCombined, whose steps have a non-suspending and a suspending body.
 */
class M2mTransformInterpreterCombined(
    val m2m: M2mTransformDomain,
    val domainAccessorMutatorByDomainName: Map<SimpleName, ObjectGraphAccessorMutator>,
    val issues: IssueHolder = IssueHolder(LanguageProcessorPhase.INTERPRET),
    /**
     * if given, told about each step of a transform: the rule set, each rule, 'when' and 'where',
     * and (from the expression interpreters) each expression node; null means no tracing
     */
    val traceListener: ExecutionTraceListener? = null
) {

    companion object {
        /** recheck5 D: by default, the most choices of partners that check tries for one direction before it gives up (WARNING M2M-136); a parameter of check and enforce (David 31 Dec 2026) */
        const val MAX_CHECK_CHOICES = 1000

        /**
         * Same as M2mTransformInterpreterHelpers.findCoveringSubsets2, but inline so that 'matches' may suspend.
         */
        inline fun <T, B, R> findCoveringSubsets2(
            cover: Collection<T>,
            bySubsetsOf: Collection<B>,
            matches: (c: T, b: B) -> Pair<Boolean, R>
        ): List<List<R>> {
            val tToCoverMap: Map<T, List<R>> = cover.associateWith { tElement ->
                bySubsetsOf.mapNotNull { cElement ->
                    val (isMatch, rValue) = matches(tElement, cElement)
                    if (isMatch) rValue else null
                }
            }
            val cp = tToCoverMap.values.cartesianProduct()
            return cp
        }
    }

    // ===================================================================================
    // --- Non-suspending API ---
    // ===================================================================================

    /**
     * @param targetDomainRef reference to the domain that is the target of the transformation
     * @param domainGraphs the objects for each source domain, keyed by the domain reference
     */
    fun transform(targetTransform: M2mTransformRuleSet, targetDomainRef: DomainReference, ruleArguments: Map<String, TypedObject>, domainGraphs: Map<DomainReference, List<TypedObject>>, deleteUnmatched: Boolean = false, maxCheckChoices: Int = MAX_CHECK_CHOICES): M2MTransformResult =
        transformInternal(targetTransform, targetDomainRef, ruleArguments, domainGraphs, deleteUnmatched, maxCheckChoices) { x, r, s, a -> executeRule(x, r, s, a) }

    /**
     * checks (QVT 'checkonly') that the objects of the domains are consistent with each other: nothing is created or changed.
     * For each direction (a domain) and each top relation, every binding of the other domains must have a matching binding
     * in the objects of that domain (its template matches, and its 'where' calls hold).
     * A binding whose 'when' does not hold is not applicable.
     *
     * @param domainGraphs the objects of each domain, a domain not given has no objects
     * @param directions the domains to check against the others, default all domains of the transform
     */
    fun check(
        ruleSet: M2mTransformRuleSet,
        domainGraphs: Map<DomainReference, List<TypedObject>>,
        directions: Set<DomainReference> = ruleSet.domainParameter.map { it.name }.toSet(),
        ruleArguments: Map<String, TypedObject> = emptyMap(),
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = MAX_CHECK_CHOICES
    ): M2mCheckResult =
        checkInternal(ruleSet, domainGraphs, directions, ruleArguments, deleteUnmatched, maxCheckChoices) { x, r, s, a -> executeRule(x, r, s, a) }

    private fun checkRelationOwn(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        checkRelationOwnInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariables(x, r, s, a) },
            { x, r, w, e -> executeWhen(x, r, w, e) },
            { x, e, og, s, rhs -> matchVariablesFromRhs(x, e, og, s, rhs) },
            { x, r, w, e -> checkWhere(x, r, w, e) },
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) }
        ) { o, n -> o.getProperty(n) }

    private fun checkWhere(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext): Pair<EvaluationContext?, String?> =
        m2mExecution.evaluationStep(TraceStepKind.WHERE, where, evc.allVisibleNamedValues(), { whereText(owningRule, where) }) {
            checkWhereInternal(
                m2mExecution, owningRule, where, evc,
                { og, e, ex -> evaluate(m2mExecution, og, e, ex) },
                { x, c, r, t, e -> sourceApplicabilityInternal(x, c, r, t, e, { og, e2, ex -> evaluate(m2mExecution, og, e2, ex) }, { x2, e2, og, s, rhs -> matchVariablesFromRhs(x2, e2, og, s, rhs) }, { x2, r2, w, e2 -> executeWhen(x2, r2, w, e2) }, false) },
                { x, c, t, r, e -> checkRuleCall(x, c, t, r, e) }
            ) { x, c, t, r, e -> checkForAllCall(x, c, t, r, e) }
        }

    /** check mode: a call of a mapping or table, from a 'where' or a 'when' */
    private fun checkRuleCall(m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext): Pair<EvaluationContext?, String?> = when {
        // A10: a call of a rule that other rules extend is checked by the rule enforcing would choose (abstract or not)
        rule is M2mTransformAbstractRule || m2mExecution.hasOverridingRule(rule) -> checkWithOverridesInternal(
            m2mExecution, call, callText, rule, evc,
            { x, c, r, e -> subruleAppliesToCallInternal(x, c, r, e, { og, e2, ex -> evaluate(m2mExecution, og, e2, ex) }, { x2, e2, og, s, rhs -> matchVariablesFromRhs(x2, e2, og, s, rhs) }) { x2, r2, w, e2 -> executeWhen(x2, r2, w, e2) } },
            { x, c, t, r, e -> checkRuleCall(x, c, t, r, e) }
        ) { x, c, t, r, e -> checkRuleCallOwn(x, c, t, r, e) }

        else -> checkRuleCallOwn(m2mExecution, call, callText, rule, evc)
    }

    private fun checkRuleCallOwn(m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext): Pair<EvaluationContext?, String?> = when (rule) {
        is M2MTransformMapping -> checkMappingCallInternal(
            m2mExecution, call, callText, rule, evc,
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) },
            { x, e, og, s, rhs -> matchVariablesFromRhs(x, e, og, s, rhs) },
            { x, r, w, e -> executeWhen(x, r, w, e) },
            { x, r, w, e -> checkWhere(x, r, w, e) }
        ) { o, n -> o.getProperty(n) }

        is M2MTransformTable -> checkTableCallInternal(m2mExecution, call, callText, rule, evc) { og, e, ex -> evaluate(m2mExecution, og, e, ex) }
        is M2MTransformRelation -> checkRelation(m2mExecution, rule, call.domainArgumentByDomain, evc, call.ruleArgumentByName).let { (holds, after) -> if (holds) Pair(after, null) else Pair(null, "$callText does not hold") }
        else -> Pair(null, "$callText: rule '${rule.name.value}' is not a relation, mapping or table")
    }

    /** check mode: 'relate all' / 'map all' / 'mapped all' (MT-Q33) */
    private fun checkForAllCall(m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext): Pair<EvaluationContext?, String?> =
        checkForAllCallInternal(
            m2mExecution, call, callText, rule, evc,
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) },
            { x, c, r, t, e -> sourceApplicabilityInternal(x, c, r, t, e, { og, e2, ex -> evaluate(m2mExecution, og, e2, ex) }, { x2, e2, og, s, rhs -> matchVariablesFromRhs(x2, e2, og, s, rhs) }, { x2, r2, w, e2 -> executeWhen(x2, r2, w, e2) }) }
        ) { x, c, t, r, e -> checkRuleCall(x, c, t, r, e) }

    private fun checkMappingOwn(m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        checkMappingOwnInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariables(x, r, s, a) },
            { x, r, w, e -> executeWhen(x, r, w, e) },
            { x, r, w, e -> checkWhere(x, r, w, e) },
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) }
        ) { o, n -> o.getProperty(n) }

    private fun checkTableOwn(m2mExecution: M2mTransformExecution, rule: M2MTransformTable, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        checkTableOwnInternal(m2mExecution, rule, source, ruleArguments) { og, e, ex -> evaluate(m2mExecution, og, e, ex) }

    /** applies 'rule', or for each source binding the most specific rule that extends it and applies there (rule extends as override) */
    private fun executeRule(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Unit =
        executeRuleWithOverridesInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> ruleApplies(x, r, s, a) },
            { x, r, s, a -> executeRuleOwn(x, r, s, a) }
        ) { x, r, s, a -> executeRule(x, r, s, a) }

    private fun ruleApplies(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Boolean =
        ruleAppliesInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariables(x, r, s, a) },
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) }
        ) { x, r, w, e -> executeWhen(x, r, w, e) }

    private fun executeRuleOwn(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Unit = when (rule) {
        is M2mTransformAbstractRule -> Unit // an abstract rule is never applied itself, only the rules that extend it
        else -> m2mExecution.evaluationStep(TraceStepKind.RULE, rule, ruleArguments, { ruleText(rule) }) {
            when {
                // EC3: a rule whose domain types are not resolved is reported and not run (it cannot create or match objects)
                hasUnresolvedDomainType(m2mExecution, rule) -> Unit

                m2mExecution.checkOnly -> when (rule) {
                    is M2MTransformRelation -> checkRelationOwn(m2mExecution, rule, source, ruleArguments)
                    is M2MTransformMapping -> checkMappingOwn(m2mExecution, rule, source, ruleArguments)
                    is M2MTransformTable -> checkTableOwn(m2mExecution, rule, source, ruleArguments)
                    else -> checkNotSupported(m2mExecution, rule)
                }

                // IV1: a relation that cannot be enforced towards the target domain is reported (once) and skipped
                rule is M2MTransformRelation && m2mExecution.cannotEnforce(rule) -> Unit
                rule is M2MTransformRelation -> executeRelation(m2mExecution, rule, source, ruleArguments)
                rule is M2MTransformMapping -> executeMapping(m2mExecution, rule, source, ruleArguments)
                rule is M2MTransformTable -> executeTable(m2mExecution, rule, source, ruleArguments)
                else -> error("Unknown rule type ${rule::class}")
            }
        }
    }

    // replaced by executeRuleWithOverridesInternal (an abstract rule applies the one most specific rule that extends it)
//    private fun executeAbstract(m2mExecution: M2mTransformExecution, rule: M2mTransformAbstractRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Unit =
//        executeAbstractInternal(m2mExecution, rule, source, ruleArguments) { x, r, s, a -> executeRule(x, r, s, a) }

    private fun executeMapping(m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        executeMappingInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariables(x, r, s, a) },
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) },
            { x, r, w, e -> executeWhen(x, r, w, e) },
            { x, e, t, ex -> createFromExpression(x, e, t, ex) },
            { x, r, w, e -> executeWhere(x, r, w, e) }
        ) { x, r, s, o, p, e, ex -> setMappingProperties(x, r, s, o, p, e, ex) }

    private fun executeRelation(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        executeRelationInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariables(x, r, s, a) },
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) },
            { x, r, w, e -> executeWhen(x, r, w, e) }
        ) { x, r, alt, e, steps -> executeRelationMainBody(x, r, alt, e, steps) }

    private fun executeRelationMainBody(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, srcMatch: Map<DomainReference, TemplateMatchResult>, varsAfterWhen: EvaluationContext, whereSteps: List<ExecutionStepCombined>) {
        val (executor, tgtName) = buildRelationExecutor(m2mExecution, rule, srcMatch, varsAfterWhen, whereSteps)
        withApplicationFrame(m2mExecution, rule, srcMatch, varsAfterWhen) { executor.execute(varsAfterWhen, tgtName) }
        if (executor.waitRequested) m2mExecution.bodyWaitedForLookup = true
    }

    /**
     * DP56a (D7, recheck2 D8): runs [body], the application of [rule] to the source values of [srcMatch], as a frame of
     * [M2mTransformExecution.applicationFrames], so that the objects coming out of it are known
     */
    private inline fun withApplicationFrame(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, srcMatch: Map<DomainReference, TemplateMatchResult>, evc: EvaluationContext, body: () -> Unit) {
        if (m2mExecution.checkOnly) return body()
        val source = applicationSource(m2mExecution, rule, srcMatch)
        val given = givenTargets(m2mExecution, rule, evc)
        val frame = M2mTransformExecution.ApplicationFrame(rule, source, applicationArguments(m2mExecution, rule) { evc.getOrInParent(it) }, m2mExecution.framesGivingOneOf(given))
        m2mExecution.applicationFrames.add(frame)
        try {
            body()
        } finally {
            m2mExecution.applicationFrames.removeAt(m2mExecution.applicationFrames.lastIndex)
        }
    }

    /** the source objects of a binding, by domain */
    private fun applicationSource(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, srcMatch: Map<DomainReference, TemplateMatchResult>): Map<DomainReference, TypedObject> =
        srcMatch.entries.mapNotNull { (d, m) -> (rule as? M2mTransformPatternRule)?.findOwnedDomainTemplateOrNull(d)?.rhs?.identifier?.value?.let { id -> m.getValueNamed(id)?.let { Pair(d, it) } } }.toMap()

    /**
     * DP56a: the parameter values of a binding that are source values: those that do not hold an object (an object may be a target object;
     * "leaving out those that hold target objects")
     */
    private inline fun applicationArguments(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, value: (String) -> TypedObject?): Map<String, TypedObject> =
        parameterArguments(rule, value).filterValues { v -> m2mExecution.targetAccessorMutator.isNothing(v) || v.type.resolvedDefinitionOrNull !is DataType }

    /** DP56a: the target objects given to a binding: the place its caller gives, and its target variable if already bound (a target argument) */
    private fun givenTargets(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, evc: EvaluationContext): List<TypedObject> {
        val place = m2mExecution.placeStack.lastOrNull()?.first
        val tgtVar = rule.findOwnedDomainSignatureOrNull(m2mExecution.targetDomainRef)?.variable?.name?.value
        val tgtArg = tgtVar?.let { evc.getOrInParent(it) }
        return listOfNotNull(place, tgtArg)
    }

    private fun executeTable(m2mExecution: M2mTransformExecution, rule: M2MTransformTable, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        executeTableInternal(m2mExecution, rule, source, ruleArguments) { og, e, ex -> evaluate(m2mExecution, og, e, ex) }

    private fun matchSourceVariables(m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Map<DomainReference, TemplateMatchAlternatives> =
        matchSourceVariablesInternal(m2mExecution, rule, source, ruleArguments) { x, e, og, s, rhs -> matchVariablesFromRhs(x, e, og, s, rhs) }

    fun matchVariablesFromRhs(m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs): TemplateMatchAlternatives =
        matchVariablesFromRhsInternal(
            m2mExecution, evc, accessorMutator, src, rhs,
            { x, e, og, l, r -> matchVariablesFromPropertyTemplateExpression(x, e, og, l, r) },
            { x, e, t, og, s -> matchVariablesFromObjectTemplate(x, e, t, og, s) }
        ) { x, e, t, og, s -> matchVariablesFromCollectionTemplate(x, e, t, og, s) }

    /**
     * always returns isMatch==true
     */
    fun matchVariablesFromPropertyTemplateExpression(m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, lhs: TypedObject, rhs: PropertyTemplateExpression): TemplateMatchResult =
        matchVariablesFromPropertyTemplateExpressionInternal(m2mExecution, evc, accessorMutator, lhs, rhs) { og, e, ex -> evaluate(m2mExecution, og, e, ex, asking = true) }

    fun matchVariablesFromObjectTemplate(m2mExecution: M2mTransformExecution, evc: EvaluationContext, objectTemplate: ObjectTemplate, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject): TemplateMatchAlternatives =
        matchVariablesFromObjectTemplateInternal(m2mExecution, evc, objectTemplate, accessorMutator, src, { o, n, r -> m2mExecution.valueBeforeRun(o, n, r) ?: if (r) accessorMutator.getPropertyAsReference(o, n) else o.getProperty(n) }) { x, e, og, s, rhs -> matchVariablesFromRhs(x, e, og, s, rhs) }

    fun matchVariablesFromCollectionTemplate(m2mExecution: M2mTransformExecution, evc: EvaluationContext, collectionTemplate: CollectionTemplate, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject): TemplateMatchAlternatives =
        matchVariablesFromCollectionTemplateInternal(m2mExecution, evc, collectionTemplate, accessorMutator, src) { x, e, t, og, ct, els -> matchVariablesFromCollectionTemplateToElementsIn(x, e, t, og, ct, els) }

    // get the different alternative combinations of objects from elements that (cover) match the defined templates
    // Set(  List(element-match per template)  )
    fun matchVariablesFromCollectionTemplateToElementsIn(m2mExecution: M2mTransformExecution, evc: EvaluationContext, collectionTemplate: CollectionTemplate, accessorMutator: ObjectGraphAccessorMutator, collectionType: TypeInstance, elements: List<TypedObject>): List<TemplateMatchResult> =
        matchVariablesFromCollectionTemplateToElementsInInternal(m2mExecution, evc, collectionTemplate, accessorMutator, collectionType, elements) { x, e, og, s, rhs -> matchVariablesFromRhs(x, e, og, s, rhs) }

    fun executeWhen(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext): Pair<Boolean, EvaluationContext> =
        m2mExecution.evaluationStep(TraceStepKind.WHEN, when_, evc.allVisibleNamedValues(), { whenText(owningRule, when_) }) {
            val errorsBefore = m2mExecution.errorsRaisedCount()
            executeWhenInternal(m2mExecution, owningRule, when_, evc) { og, e, ex -> evaluate(m2mExecution, og, e, ex, asking = true) }
                // a 'when' that gave an ERROR (e.g. D1 (4)) is reported already: it is not evaluated again at the end
                .also { if (m2mExecution.errorsRaisedCount() == errorsBefore) recordUsedWhen(m2mExecution, owningRule, when_, evc, it) }
                .also { m2mExecution.evaluationTrace(if (it.first) "when holds" else "when does not hold") }
        }

    /** B2 (David 28 Dec 2026): the units that waited are tried again while that answers some of them */
    private fun retryWaitingUnits(m2mExecution: M2mTransformExecution) {
        settlePendingLookups(m2mExecution, false)
        while (m2mExecution.postponedUnits.isNotEmpty()) {
            val waiting = m2mExecution.postponedUnits.toList()
            m2mExecution.postponedUnits.clear()
            retry(m2mExecution, waiting)
            // DP110a: properties whose lookups can no longer change are set; that may answer units that wait for them
            if (settlePendingLookups(m2mExecution, false) && m2mExecution.postponedUnits.size >= waiting.size) continue
            if (m2mExecution.postponedUnits.size >= waiting.size) {
                // B2 point 4: the units left wait only for each other: a wait not under 'not' is false, under 'not' an ERROR
                val left = m2mExecution.postponedUnits.toList()
                m2mExecution.postponedUnits.clear()
                m2mExecution.finalRound = true
                retry(m2mExecution, left)
                m2mExecution.finalRound = false
                m2mExecution.postponedUnits.clear()
            }
        }
        // DP110a: every unit is finished (or decided): the properties still waiting are set, except those in a circle
        settlePendingLookups(m2mExecution, true)
    }

    /** tries the units that waited again; a unit not yet tried in this round (in the final round: every unit left) still counts as one that could build a partner */
    private fun retry(m2mExecution: M2mTransformExecution, units: List<M2mTransformExecution.PostponedUnit>) {
        m2mExecution.retryingUnits.clear()
        m2mExecution.retryingUnits.addAll(units)
        for (u in units) {
            // B2 point 4: in the final round the units left are decided together, each still counts for the others
            if (m2mExecution.finalRound.not()) m2mExecution.retryingUnits.remove(u)
            executeRule(m2mExecution, u.rule, u.source, u.ruleArguments)
        }
        m2mExecution.retryingUnits.clear()
    }

    /**
     * B5 (David 28 Dec 2026), enforce: a 'when' that a binding used (to apply it or not), evaluated again at the end; not one asked while answering a call,
     * in the pre-evaluation of a unit, or in a wait (its answer is used only once it is final)
     */
    private fun recordUsedWhen(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext, result: Pair<Boolean, EvaluationContext>) {
        if (m2mExecution.checkOnly || m2mExecution.recheck || m2mExecution.relatedInProgress.isNotEmpty() || m2mExecution.preEvaluationPath.isNotEmpty() || m2mExecution.whenWaited) return
        // DP65a: the search for a further partner is not an answer enforce used again; the first answer is re-checked
        if (m2mExecution.excludedPartners.values.any { it.isNotEmpty() } || m2mExecution.forcedPartners.isNotEmpty()) return
        // only a call can give another answer on the final models: the source models do not change
        if (M2mWhenCalls.hasCall(when_).not()) return
        val bound = result.second.allVisibleNamedValues().filterKeys { null == evc.getOrInParent(it) }
        m2mExecution.usedWhens.add(M2mTransformExecution.UsedWhen(owningRule, when_, evc, result.first, bound))
    }

    fun checkRelation(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        domainArguments: Map<DomainReference, Expression>,
        callerEvc: EvaluationContext,
        ruleArguments: Map<SimpleName, Expression> = emptyMap()
    ): Pair<Boolean, EvaluationContext> =
        checkRelationInternal(
            m2mExecution, rule, domainArguments, ruleArguments, callerEvc,
            { og, e, ex -> evaluate(m2mExecution, og, e, ex) },
            { x, e, og, s, rhs -> matchVariablesFromRhs(x, e, og, s, rhs) },
            { x, t, n, e -> lookupTargetViaBoundNeighbors(x, t, n, e) },
            { x, r, w, e -> executeWhen(x, r, w, e) }
        ) { x, r, w, e -> checkWhere(x, r, w, e) }

    private fun lookupTargetViaBoundNeighbors(m2mExecution: M2mTransformExecution, template: PropertyTemplateRhs, tgtVarName: String, evc: EvaluationContext): TypedObject? =
        lookupTargetViaBoundNeighborsInternal(m2mExecution, template, tgtVarName, evc, { o, n -> o.getProperty(n) }) { x, t, n, e -> lookupTargetViaBoundNeighbors(x, t, n, e) }

    /*
     * returns matchedVariables + variables set by executing the where
     */
    fun executeWhere(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext): EvaluationContext =
        m2mExecution.evaluationStep(TraceStepKind.WHERE, where, evc.allVisibleNamedValues(), { whereText(owningRule, where) }) {
            executeWhereInternal(
                m2mExecution, owningRule, where, evc,
                { og, e, ex -> evaluate(m2mExecution, og, e, ex) },
                { x, a, e -> evaluateArguments(x, a, e) },
                { x, r, s, a -> sourceMatchesInternal(x, r, s, a, { x2, r2, s2, a2 -> matchSourceVariables(x2, r2, s2, a2) }) { og, e, ex -> evaluate(m2mExecution, og, e, ex) } }
            ) { x, o, r, a, s -> executeRuleWhere(x, o, r, a, s) }
        }

    /*
     * returns null if the where-rule matches nothing
     */
    fun executeRuleWhere(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, rule: M2mTransformRule, ruleArguments: Map<String, TypedObject>, source: Map<DomainReference, List<TypedObject>>): TypedObject? =
        executeRuleWhereInternal(m2mExecution, owningRule, rule, ruleArguments, source) { x, r, s, a -> executeRule(x, r, s, a) }

    fun evaluateArguments(m2mExecution: M2mTransformExecution, arguments: Map<DomainReference, Expression>, evc: EvaluationContext): Map<DomainReference, List<TypedObject>> =
        evaluateArgumentsInternal(m2mExecution, arguments, evc) { og, e, ex -> evaluate(m2mExecution, og, e, ex) }

    fun getSource(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, arguments: Map<DomainReference, Expression>, evc: EvaluationContext): Map<DomainReference, List<TypedObject>> =
        getSourceInternal(m2mExecution, rule, arguments, evc) { og, e, ex -> evaluate(m2mExecution, og, e, ex) }

    fun evaluateArgs(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, arguments: List<Expression>, matchedVariables: Map<String, TypedObject>): Map<DomainReference, List<TypedObject>> =
        evaluateArgsInternal(m2mExecution, rule, arguments, matchedVariables) { og, e, ex -> evaluate(m2mExecution, og, e, ex) }

    fun createFromRhs(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateRhs): Pair<TypedObject, Map<String, TypedObject>> =
        createFromRhsInternal(
            m2mExecution, evc, lhsType, rhs,
            { x, e, t, r -> createFromPropertyTemplateExpression(x, e, t, r) },
            { x, e, t, r -> createFromObjectTemplate(x, e, t, r) }
        ) { x, e, t, r -> createFromCollectionTemplate(x, e, t, r) }

    fun createFromPropertyTemplateExpression(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateExpression): Pair<TypedObject, Map<String, TypedObject>> =
        createFromPropertyTemplateExpressionInternal(m2mExecution, evc, lhsType, rhs) { x, e, t, ex -> createFromExpression(x, e, t, ex) }

    /**
     * returns value of expression evaluated in context of provided variables
     */
    fun createFromExpression(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, expression: Expression): TypedObject =
        createFromExpressionInternal(
            m2mExecution, evc, lhsType, expression,
            { og, e, ex -> interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount).constructObject(e, ex) }
        ) { og, e, ex -> interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount).evaluateExpression(e, ex) }

    fun createFromObjectTemplate(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, objectTemplate: ObjectTemplate): Pair<TypedObject, Map<String, TypedObject>> =
        createFromObjectTemplateInternal(
            m2mExecution, evc, lhsType, objectTemplate,
            { x, e, t, r -> createFromRhs(x, e, t, r) }
        ) { og, tn, args -> og.createStructureValue(tn, args) }

    fun createFromCollectionTemplate(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, collectionTemplate: CollectionTemplate): Pair<TypedObject, Map<String, TypedObject>> =
        createFromCollectionTemplateInternal(
            m2mExecution, evc, lhsType, collectionTemplate,
            { x, e, t, r -> createFromRhs(x, e, t, r) }
        ) { x, e, t, og, ct, els -> matchVariablesFromCollectionTemplateToElementsIn(x, e, t, og, ct, els) }

    fun setPropertiesFromRhs(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, rhs: PropertyTemplateRhs): Unit =
        setPropertiesFromRhsInternal(
            m2mExecution, obj, evc, rhs,
            { x, o, e, ex -> setPropertiesFromExpression(x, o, e, ex) },
            { x, o, e, t -> setPropertiesFromObjectTemplate(x, o, e, t) }
        ) { x, o, e, t -> setPropertiesFromCollectionTemplate(x, o, e, t) }

    fun setPropertiesFromExpression(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, expression: Expression) =
        setPropertiesFromExpressionInternal(m2mExecution, obj, evc, expression) { og, e, o, pa -> interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount).propertyAssignmentBlock(e, o, pa) }

    fun setPropertiesFromObjectTemplate(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, objectTemplate: ObjectTemplate): Unit =
        setPropertiesFromObjectTemplateInternal(
            m2mExecution, obj, evc, objectTemplate,
            { o, n -> o.getProperty(n) },
            { x, e, t, r -> createFromRhs(x, e, t, r) }
        ) { x, o, e, r -> setPropertiesFromRhs(x, o, e, r) }

    fun setPropertiesFromCollectionTemplate(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, collectionTemplate: CollectionTemplate): Unit =
        setPropertiesFromCollectionTemplateInternal(m2mExecution, obj, evc, collectionTemplate) { x, o, e, r -> setPropertiesFromRhs(x, o, e, r) }

    /** DP80a: in a check, and for source templates and conditions ([asking]), the expression only asks: it may not change an object that existed before */
    private fun evaluate(m2mExecution: M2mTransformExecution, og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression, asking: Boolean = false): TypedObject = when {
        asking || m2mExecution.checkOnly -> og.whileAsking { interpreter(m2mExecution, og).evaluateExpression(evc, expression) }
        else -> interpreter(m2mExecution, og).evaluateExpression(evc, expression)
    }

    // ===================================================================================
    // --- Suspending API ---
    // ===================================================================================

    /**
     * @param targetDomainRef reference to the domain that is the target of the transformation
     * @param domainGraphs the objects for each source domain, keyed by the domain reference
     */
    suspend fun transformSuspend(targetTransform: M2mTransformRuleSet, targetDomainRef: DomainReference, ruleArguments: Map<String, TypedObject>, domainGraphs: Map<DomainReference, List<TypedObject>>, deleteUnmatched: Boolean = false, maxCheckChoices: Int = MAX_CHECK_CHOICES): M2MTransformResult =
        transformInternal(targetTransform, targetDomainRef, ruleArguments, domainGraphs, deleteUnmatched, maxCheckChoices) { x, r, s, a -> executeRuleSuspend(x, r, s, a) }

    /** as [check] */
    suspend fun checkSuspend(
        ruleSet: M2mTransformRuleSet,
        domainGraphs: Map<DomainReference, List<TypedObject>>,
        directions: Set<DomainReference> = ruleSet.domainParameter.map { it.name }.toSet(),
        ruleArguments: Map<String, TypedObject> = emptyMap(),
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = MAX_CHECK_CHOICES
    ): M2mCheckResult =
        checkInternal(ruleSet, domainGraphs, directions, ruleArguments, deleteUnmatched, maxCheckChoices) { x, r, s, a -> executeRuleSuspend(x, r, s, a) }

    private suspend fun checkRelationOwnSuspend(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        checkRelationOwnInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariablesSuspend(x, r, s, a) },
            { x, r, w, e -> executeWhenSuspend(x, r, w, e) },
            { x, e, og, s, rhs -> matchVariablesFromRhsSuspend(x, e, og, s, rhs) },
            { x, r, w, e -> checkWhereSuspend(x, r, w, e) },
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }
        ) { o, n -> o.getPropertySuspend(n) }

    private suspend fun checkWhereSuspend(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext): Pair<EvaluationContext?, String?> =
        m2mExecution.evaluationStep(TraceStepKind.WHERE, where, evc.allVisibleNamedValues(), { whereText(owningRule, where) }) {
            checkWhereInternal(
                m2mExecution, owningRule, where, evc,
                { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) },
                { x, c, r, t, e -> sourceApplicabilityInternal(x, c, r, t, e, { og, e2, ex -> evaluateSuspend(m2mExecution, og, e2, ex) }, { x2, e2, og, s, rhs -> matchVariablesFromRhsSuspend(x2, e2, og, s, rhs) }, { x2, r2, w, e2 -> executeWhenSuspend(x2, r2, w, e2) }, false) },
                { x, c, t, r, e -> checkRuleCallSuspend(x, c, t, r, e) }
            ) { x, c, t, r, e -> checkForAllCallSuspend(x, c, t, r, e) }
        }

    private suspend fun checkRuleCallSuspend(m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext): Pair<EvaluationContext?, String?> = when {
        // A10: a call of a rule that other rules extend is checked by the rule enforcing would choose (abstract or not)
        rule is M2mTransformAbstractRule || m2mExecution.hasOverridingRule(rule) -> checkWithOverridesInternal(
            m2mExecution, call, callText, rule, evc,
            { x, c, r, e -> subruleAppliesToCallInternal(x, c, r, e, { og, e2, ex -> evaluateSuspend(m2mExecution, og, e2, ex) }, { x2, e2, og, s, rhs -> matchVariablesFromRhsSuspend(x2, e2, og, s, rhs) }) { x2, r2, w, e2 -> executeWhenSuspend(x2, r2, w, e2) } },
            { x, c, t, r, e -> checkRuleCallSuspend(x, c, t, r, e) }
        ) { x, c, t, r, e -> checkRuleCallOwnSuspend(x, c, t, r, e) }

        else -> checkRuleCallOwnSuspend(m2mExecution, call, callText, rule, evc)
    }

    private suspend fun checkRuleCallOwnSuspend(m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext): Pair<EvaluationContext?, String?> = when (rule) {
        is M2MTransformMapping -> checkMappingCallInternal(
            m2mExecution, call, callText, rule, evc,
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) },
            { x, e, og, s, rhs -> matchVariablesFromRhsSuspend(x, e, og, s, rhs) },
            { x, r, w, e -> executeWhenSuspend(x, r, w, e) },
            { x, r, w, e -> checkWhereSuspend(x, r, w, e) }
        ) { o, n -> o.getPropertySuspend(n) }

        is M2MTransformTable -> checkTableCallInternal(m2mExecution, call, callText, rule, evc) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }
        is M2MTransformRelation -> checkRelationSuspend(m2mExecution, rule, call.domainArgumentByDomain, evc, call.ruleArgumentByName).let { (holds, after) -> if (holds) Pair(after, null) else Pair(null, "$callText does not hold") }
        else -> Pair(null, "$callText: rule '${rule.name.value}' is not a relation, mapping or table")
    }

    private suspend fun checkForAllCallSuspend(m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext): Pair<EvaluationContext?, String?> =
        checkForAllCallInternal(
            m2mExecution, call, callText, rule, evc,
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) },
            { x, c, r, t, e -> sourceApplicabilityInternal(x, c, r, t, e, { og, e2, ex -> evaluateSuspend(m2mExecution, og, e2, ex) }, { x2, e2, og, s, rhs -> matchVariablesFromRhsSuspend(x2, e2, og, s, rhs) }, { x2, r2, w, e2 -> executeWhenSuspend(x2, r2, w, e2) }) }
        ) { x, c, t, r, e -> checkRuleCallSuspend(x, c, t, r, e) }

    private suspend fun checkMappingOwnSuspend(m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        checkMappingOwnInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariablesSuspend(x, r, s, a) },
            { x, r, w, e -> executeWhenSuspend(x, r, w, e) },
            { x, r, w, e -> checkWhereSuspend(x, r, w, e) },
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }
        ) { o, n -> o.getPropertySuspend(n) }

    private suspend fun checkTableOwnSuspend(m2mExecution: M2mTransformExecution, rule: M2MTransformTable, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        checkTableOwnInternal(m2mExecution, rule, source, ruleArguments) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }

    /** applies 'rule', or for each source binding the most specific rule that extends it and applies there (rule extends as override) */
    private suspend fun executeRuleSuspend(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Unit =
        executeRuleWithOverridesInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> ruleAppliesSuspend(x, r, s, a) },
            { x, r, s, a -> executeRuleOwnSuspend(x, r, s, a) }
        ) { x, r, s, a -> executeRuleSuspend(x, r, s, a) }

    private suspend fun ruleAppliesSuspend(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Boolean =
        ruleAppliesInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariablesSuspend(x, r, s, a) },
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }
        ) { x, r, w, e -> executeWhenSuspend(x, r, w, e) }

    private suspend fun executeRuleOwnSuspend(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Unit = when (rule) {
        is M2mTransformAbstractRule -> Unit // an abstract rule is never applied itself, only the rules that extend it
        else -> m2mExecution.evaluationStep(TraceStepKind.RULE, rule, ruleArguments, { ruleText(rule) }) {
            when {
                // EC3: a rule whose domain types are not resolved is reported and not run (it cannot create or match objects)
                hasUnresolvedDomainType(m2mExecution, rule) -> Unit

                m2mExecution.checkOnly -> when (rule) {
                    is M2MTransformRelation -> checkRelationOwnSuspend(m2mExecution, rule, source, ruleArguments)
                    is M2MTransformMapping -> checkMappingOwnSuspend(m2mExecution, rule, source, ruleArguments)
                    is M2MTransformTable -> checkTableOwnSuspend(m2mExecution, rule, source, ruleArguments)
                    else -> checkNotSupported(m2mExecution, rule)
                }

                // IV1: a relation that cannot be enforced towards the target domain is reported (once) and skipped
                rule is M2MTransformRelation && m2mExecution.cannotEnforce(rule) -> Unit
                rule is M2MTransformRelation -> executeRelationSuspend(m2mExecution, rule, source, ruleArguments)
                rule is M2MTransformMapping -> executeMappingSuspend(m2mExecution, rule, source, ruleArguments)
                rule is M2MTransformTable -> executeTableSuspend(m2mExecution, rule, source, ruleArguments)
                else -> error("Unknown rule type ${rule::class}")
            }
        }
    }

    // replaced by executeRuleWithOverridesInternal (an abstract rule applies the one most specific rule that extends it)
//    private suspend fun executeAbstractSuspend(m2mExecution: M2mTransformExecution, rule: M2mTransformAbstractRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Unit =
//        executeAbstractInternal(m2mExecution, rule, source, ruleArguments) { x, r, s, a -> executeRuleSuspend(x, r, s, a) }

    private suspend fun executeMappingSuspend(m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        executeMappingInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariablesSuspend(x, r, s, a) },
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) },
            { x, r, w, e -> executeWhenSuspend(x, r, w, e) },
            { x, e, t, ex -> createFromExpressionSuspend(x, e, t, ex) },
            { x, r, w, e -> executeWhereSuspend(x, r, w, e) }
        ) { x, r, s, o, p, e, ex -> setMappingPropertiesSuspend(x, r, s, o, p, e, ex) }

    private suspend fun executeRelationSuspend(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        executeRelationInternal(
            m2mExecution, rule, source, ruleArguments,
            { x, r, s, a -> matchSourceVariablesSuspend(x, r, s, a) },
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) },
            { x, r, w, e -> executeWhenSuspend(x, r, w, e) }
        ) { x, r, alt, e, steps -> executeRelationMainBodySuspend(x, r, alt, e, steps) }

    private suspend fun executeRelationMainBodySuspend(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, srcMatch: Map<DomainReference, TemplateMatchResult>, varsAfterWhen: EvaluationContext, whereSteps: List<ExecutionStepCombined>) {
        val (executor, tgtName) = buildRelationExecutor(m2mExecution, rule, srcMatch, varsAfterWhen, whereSteps)
        withApplicationFrame(m2mExecution, rule, srcMatch, varsAfterWhen) { executor.executeSuspend(varsAfterWhen, tgtName) }
        if (executor.waitRequested) m2mExecution.bodyWaitedForLookup = true
    }

    private suspend fun executeTableSuspend(m2mExecution: M2mTransformExecution, rule: M2MTransformTable, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) =
        executeTableInternal(m2mExecution, rule, source, ruleArguments) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }

    private suspend fun matchSourceVariablesSuspend(m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Map<DomainReference, TemplateMatchAlternatives> =
        matchSourceVariablesInternal(m2mExecution, rule, source, ruleArguments) { x, e, og, s, rhs -> matchVariablesFromRhsSuspend(x, e, og, s, rhs) }

    suspend fun matchVariablesFromRhsSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs): TemplateMatchAlternatives =
        matchVariablesFromRhsInternal(
            m2mExecution, evc, accessorMutator, src, rhs,
            { x, e, og, l, r -> matchVariablesFromPropertyTemplateExpressionSuspend(x, e, og, l, r) },
            { x, e, t, og, s -> matchVariablesFromObjectTemplateSuspend(x, e, t, og, s) }
        ) { x, e, t, og, s -> matchVariablesFromCollectionTemplateSuspend(x, e, t, og, s) }

    /**
     * always returns isMatch==true
     */
    suspend fun matchVariablesFromPropertyTemplateExpressionSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, lhs: TypedObject, rhs: PropertyTemplateExpression): TemplateMatchResult =
        matchVariablesFromPropertyTemplateExpressionInternal(m2mExecution, evc, accessorMutator, lhs, rhs) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex, asking = true) }

    suspend fun matchVariablesFromObjectTemplateSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, objectTemplate: ObjectTemplate, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject): TemplateMatchAlternatives =
        matchVariablesFromObjectTemplateInternal(m2mExecution, evc, objectTemplate, accessorMutator, src, { o, n, r -> m2mExecution.valueBeforeRun(o, n, r) ?: if (r) accessorMutator.getPropertyAsReferenceSuspend(o, n) else o.getPropertySuspend(n) }) { x, e, og, s, rhs -> matchVariablesFromRhsSuspend(x, e, og, s, rhs) }

    suspend fun matchVariablesFromCollectionTemplateSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, collectionTemplate: CollectionTemplate, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject): TemplateMatchAlternatives =
        matchVariablesFromCollectionTemplateInternal(m2mExecution, evc, collectionTemplate, accessorMutator, src) { x, e, t, og, ct, els -> matchVariablesFromCollectionTemplateToElementsInSuspend(x, e, t, og, ct, els) }

    suspend fun matchVariablesFromCollectionTemplateToElementsInSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, collectionTemplate: CollectionTemplate, accessorMutator: ObjectGraphAccessorMutator, collectionType: TypeInstance, elements: List<TypedObject>): List<TemplateMatchResult> =
        matchVariablesFromCollectionTemplateToElementsInInternal(m2mExecution, evc, collectionTemplate, accessorMutator, collectionType, elements) { x, e, og, s, rhs -> matchVariablesFromRhsSuspend(x, e, og, s, rhs) }

    suspend fun executeWhenSuspend(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext): Pair<Boolean, EvaluationContext> =
        m2mExecution.evaluationStep(TraceStepKind.WHEN, when_, evc.allVisibleNamedValues(), { whenText(owningRule, when_) }) {
            val errorsBefore = m2mExecution.errorsRaisedCount()
            executeWhenInternal(m2mExecution, owningRule, when_, evc) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex, asking = true) }
                .also { if (m2mExecution.errorsRaisedCount() == errorsBefore) recordUsedWhen(m2mExecution, owningRule, when_, evc, it) }
                .also { m2mExecution.evaluationTrace(if (it.first) "when holds" else "when does not hold") }
        }

    suspend fun checkRelationSuspend(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        domainArguments: Map<DomainReference, Expression>,
        callerEvc: EvaluationContext,
        ruleArguments: Map<SimpleName, Expression> = emptyMap()
    ): Pair<Boolean, EvaluationContext> =
        checkRelationInternal(
            m2mExecution, rule, domainArguments, ruleArguments, callerEvc,
            { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) },
            { x, e, og, s, rhs -> matchVariablesFromRhsSuspend(x, e, og, s, rhs) },
            { x, t, n, e -> lookupTargetViaBoundNeighborsSuspend(x, t, n, e) },
            { x, r, w, e -> executeWhenSuspend(x, r, w, e) }
        ) { x, r, w, e -> checkWhereSuspend(x, r, w, e) }

    private suspend fun lookupTargetViaBoundNeighborsSuspend(m2mExecution: M2mTransformExecution, template: PropertyTemplateRhs, tgtVarName: String, evc: EvaluationContext): TypedObject? =
        lookupTargetViaBoundNeighborsInternal(m2mExecution, template, tgtVarName, evc, { o, n -> o.getPropertySuspend(n) }) { x, t, n, e -> lookupTargetViaBoundNeighborsSuspend(x, t, n, e) }

    /*
     * returns matchedVariables + variables set by executing the where
     */
    suspend fun executeWhereSuspend(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext): EvaluationContext =
        m2mExecution.evaluationStep(TraceStepKind.WHERE, where, evc.allVisibleNamedValues(), { whereText(owningRule, where) }) {
            executeWhereInternal(
                m2mExecution, owningRule, where, evc,
                { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) },
                { x, a, e -> evaluateArgumentsSuspend(x, a, e) },
                { x, r, s, a -> sourceMatchesInternal(x, r, s, a, { x2, r2, s2, a2 -> matchSourceVariablesSuspend(x2, r2, s2, a2) }) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) } }
            ) { x, o, r, a, s -> executeRuleWhereSuspend(x, o, r, a, s) }
        }

    /*
     * returns null if the where-rule matches nothing
     */
    suspend fun executeRuleWhereSuspend(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, rule: M2mTransformRule, ruleArguments: Map<String, TypedObject>, source: Map<DomainReference, List<TypedObject>>): TypedObject? =
        executeRuleWhereInternal(m2mExecution, owningRule, rule, ruleArguments, source) { x, r, s, a -> executeRuleSuspend(x, r, s, a) }

    suspend fun evaluateArgumentsSuspend(m2mExecution: M2mTransformExecution, arguments: Map<DomainReference, Expression>, evc: EvaluationContext): Map<DomainReference, List<TypedObject>> =
        evaluateArgumentsInternal(m2mExecution, arguments, evc) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }

    suspend fun getSourceSuspend(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, arguments: Map<DomainReference, Expression>, evc: EvaluationContext): Map<DomainReference, List<TypedObject>> =
        getSourceInternal(m2mExecution, rule, arguments, evc) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }

    suspend fun evaluateArgsSuspend(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, arguments: List<Expression>, matchedVariables: Map<String, TypedObject>): Map<DomainReference, List<TypedObject>> =
        evaluateArgsInternal(m2mExecution, rule, arguments, matchedVariables) { og, e, ex -> evaluateSuspend(m2mExecution, og, e, ex) }

    suspend fun createFromRhsSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateRhs): Pair<TypedObject, Map<String, TypedObject>> =
        createFromRhsInternal(
            m2mExecution, evc, lhsType, rhs,
            { x, e, t, r -> createFromPropertyTemplateExpressionSuspend(x, e, t, r) },
            { x, e, t, r -> createFromObjectTemplateSuspend(x, e, t, r) }
        ) { x, e, t, r -> createFromCollectionTemplateSuspend(x, e, t, r) }

    suspend fun createFromPropertyTemplateExpressionSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateExpression): Pair<TypedObject, Map<String, TypedObject>> =
        createFromPropertyTemplateExpressionInternal(m2mExecution, evc, lhsType, rhs) { x, e, t, ex -> createFromExpressionSuspend(x, e, t, ex) }

    /**
     * returns value of expression evaluated in context of provided variables
     */
    suspend fun createFromExpressionSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, expression: Expression): TypedObject =
        createFromExpressionInternal(
            m2mExecution, evc, lhsType, expression,
            { og, e, ex -> interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount).constructObjectSuspend(e, ex) }
        ) { og, e, ex -> interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount).evaluateExpressionSuspend(e, ex) }

    suspend fun createFromObjectTemplateSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, objectTemplate: ObjectTemplate): Pair<TypedObject, Map<String, TypedObject>> =
        createFromObjectTemplateInternal(
            m2mExecution, evc, lhsType, objectTemplate,
            { x, e, t, r -> createFromRhsSuspend(x, e, t, r) }
        ) { og, tn, args -> og.createStructureValueSuspend(tn, args) }

    suspend fun createFromCollectionTemplateSuspend(m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, collectionTemplate: CollectionTemplate): Pair<TypedObject, Map<String, TypedObject>> =
        createFromCollectionTemplateInternal(
            m2mExecution, evc, lhsType, collectionTemplate,
            { x, e, t, r -> createFromRhsSuspend(x, e, t, r) }
        ) { x, e, t, og, ct, els -> matchVariablesFromCollectionTemplateToElementsInSuspend(x, e, t, og, ct, els) }

    suspend fun setPropertiesFromRhsSuspend(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, rhs: PropertyTemplateRhs): Unit =
        setPropertiesFromRhsInternal(
            m2mExecution, obj, evc, rhs,
            { x, o, e, ex -> setPropertiesFromExpressionSuspend(x, o, e, ex) },
            { x, o, e, t -> setPropertiesFromObjectTemplateSuspend(x, o, e, t) }
        ) { x, o, e, t -> setPropertiesFromCollectionTemplateSuspend(x, o, e, t) }

    suspend fun setPropertiesFromExpressionSuspend(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, expression: Expression) =
        setPropertiesFromExpressionInternal(m2mExecution, obj, evc, expression) { og, e, o, pa -> interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount).propertyAssignmentBlockSuspend(e, o, pa) }

    suspend fun setPropertiesFromObjectTemplateSuspend(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, objectTemplate: ObjectTemplate): Unit =
        setPropertiesFromObjectTemplateInternal(
            m2mExecution, obj, evc, objectTemplate,
            { o, n -> o.getPropertySuspend(n) },
            { x, e, t, r -> createFromRhsSuspend(x, e, t, r) }
        ) { x, o, e, r -> setPropertiesFromRhsSuspend(x, o, e, r) }

    suspend fun setPropertiesFromCollectionTemplateSuspend(m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, collectionTemplate: CollectionTemplate): Unit =
        setPropertiesFromCollectionTemplateInternal(m2mExecution, obj, evc, collectionTemplate) { x, o, e, r -> setPropertiesFromRhsSuspend(x, o, e, r) }

    /** as [evaluate] */
    private suspend fun evaluateSuspend(m2mExecution: M2mTransformExecution, og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression, asking: Boolean = false): TypedObject = when {
        asking || m2mExecution.checkOnly -> og.whileAsking { interpreter(m2mExecution, og).evaluateExpressionSuspend(evc, expression) }
        else -> interpreter(m2mExecution, og).evaluateExpressionSuspend(evc, expression)
    }

    // ===================================================================================
    // --- Shared, not dependent on suspend ---
    // ===================================================================================

    /**
     * types of all domains of the transform can be referred to in expressions (e.g. 'is', 'as'), those of 'og' first.
     * With [targetValueCheck] (for expressions on the target side), each value given to a created object is checked to hold no source objects (D13)
     */
    private fun interpreter(m2mExecution: M2mTransformExecution, og: ObjectGraphAccessorMutator, targetValueCheck: TargetValueCheck? = null, errorsRaisedCount: (() -> Int)? = null): ExpressionsInterpreterOverTypedObjectCombined {
        // og may be a front (A5) of one of the accessor-mutators: compared by its types
        val others = domainAccessorMutatorByDomainName.values.filter { it !== og && it.typesDomain !== og.typesDomain }.map { it.typesDomain }
        return when (targetValueCheck) {
            null -> ExpressionsInterpreterOverTypedObjectCombined(og, null, others, traceListener)
            else -> TargetExpressionsInterpreter(og, others, traceListener, targetValueCheck)
        }.also {
            it.errorsRaisedCount = errorsRaisedCount
            it.typeLookup = typeLookup(m2mExecution, og.typesDomain, others)
        }
    }

    /** type names in expressions are resolved as the semantic analyser resolves them (import-types, see M2mTypeNames), the types of [first] first */
    private fun typeLookup(m2mExecution: M2mTransformExecution, first: TypesDomain, others: List<TypesDomain>): (PossiblyQualifiedName) -> TypeDefinition? {
        val domains = (listOf(first) + others).distinct()
        return { pqn -> m2mExecution.typeNames.lookup(pqn, domains) }
    }

    /** true, with an error for each, when a domain of [rule] has a type that is not resolved (e.g. the transform text had errors) */
    private fun hasUnresolvedDomainType(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): Boolean {
        val unresolved = rule.domainSignature.filter { null == it.variable.type }
        unresolved.forEach {
            m2mExecution.issues.error(null, M2mTransformIssues.M2M_101_DOMAIN_TYPE_NOT_RESOLVED, "In ${ruleText(rule)}, the type '${it.variable.typeRef.asWritten}' of domain '${it.domainRef.value}' is not resolved, the rule is not run.")
        }
        return unresolved.isNotEmpty()
    }

    private fun ruleText(rule: M2mTransformRule): String = when (rule) {
        is M2MTransformMapping -> "mapping '${rule.name.value}'"
        is M2MTransformRelation -> "relation '${rule.name.value}'"
        is M2MTransformTable -> "table '${rule.name.value}'"
        else -> "rule '${rule.name.value}'"
    }

    private fun whenText(owningRule: M2mTransformRule, when_: Expression): String =
        "when of '${owningRule.name.value}': ${when_.asString().replace(Regex("\\s+"), " ").trim()}"

    private fun whereText(owningRule: M2mTransformRule, where: RuleWhere): String =
        "where of '${owningRule.name.value}': call '${where.ruleName.value}'"


    private fun compileRelationWhereClause(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        varsAfterWhen: EvaluationContext
    ): List<ExecutionStepCombined> {
        val steps = mutableListOf<ExecutionStepCombined>()

        // Assuming your where AST contains a list of relation calls (e.g. `mapped StringConvert`)
        for (call in rule.where) { // <-- Replace with your AST property
            val whereTargetArgName = (call.domainArgumentByDomain[m2mExecution.targetDomainRef] as? RootExpression)?.name
            // Determine direction strictly by checking if the variable is already bound in our environment context
            val isWhereTargetAlreadyBound = whereTargetArgName != null && varsAfterWhen.getOrInParent(whereTargetArgName) != null
            // Part III, nested waits: a call given the rule's own target variable is about the object the rule's template resolves (built or found):
            // the template comes first and the call is enforced on that object (before, the call ran first, built another object and replaced the
            // partner). Only if the template cannot build the object alone (a constructor value it does not give) does the call give it (mode
            // analysis: the call whose result the template's constructor values need runs first); the call then has the rule's own place
            val isOwnTarget = m2mExecution.checkOnly.not() && whereTargetArgName != null &&
                    whereTargetArgName == rule.findOwnedDomainSignatureOrNull(m2mExecution.targetDomainRef)?.variable?.name?.value
            val ownTargetFirst = isOwnTarget && (rule.findOwnedDomainTemplateOrNull(m2mExecution.targetDomainRef)?.rhs as? ObjectTemplate)?.let { templateBuildsAlone(it) } == true
            val whereOutputs = if (isWhereTargetAlreadyBound || ownTargetFirst || whereTargetArgName == null) emptyList() else listOf(whereTargetArgName)
            val whereInputs = call.ruleArgumentNames + call.domainArgumentNames - whereOutputs
            val description = call.asString() // <-- Replace with your AST property

            // #93: the caller's template sets a property of one of its objects to the call's target: the call's target is placed there,
            // so the call runs after that object is resolved
            val place = whereTargetArgName?.let { y -> if (m2mExecution.checkOnly) null else targetPlaceOf(rule, m2mExecution.targetDomainRef, y) }
            val inputs = if (null != place && place.first !in whereInputs) whereInputs + place.first else whereInputs
            // the own target built by the call: at the place the rule's caller gives the rule's object
            val ownPlace = if (isOwnTarget && ownTargetFirst.not()) m2mExecution.placeStack.lastOrNull() else null
            val step = ExecutionStepCombined(description, inputs, whereOutputs, { evc ->
                m2mExecution.whereFromStep = true
                withPlace(m2mExecution, place, evc, ownPlace) { executeWhere(m2mExecution, rule, call, evc) }
            }, { evc ->
                m2mExecution.whereFromStep = true
                withPlace(m2mExecution, place, evc, ownPlace) { executeWhereSuspend(m2mExecution, rule, call, evc) }
            })

            steps.add(step)
        }

        return steps
    }

    /** whether the object template [tmpl] gives every constructor value one of its type's constructors needs (one without a default, not nullable) */
    private fun templateBuildsAlone(tmpl: ObjectTemplate): Boolean {
        val ctors = when (val def = tmpl.type?.resolvedDefinitionOrNull) {
            is DataType -> def.constructors
            is ValueType -> def.constructors
            null -> return false
            else -> return true
        }
        if (ctors.isEmpty()) return true
        val given = tmpl.propertyTemplate.map { it.propertyName.value }.toSet()
        return ctors.any { c -> c.parameters.all { p -> p.name.value in given || null != p.defaultValue || p.typeInstance.isNullable } }
    }

    private inline fun withPlace(m2mExecution: M2mTransformExecution, place: Pair<String, String>?, evc: EvaluationContext, given: Pair<TypedObject, String>? = null, body: () -> Unit) {
        m2mExecution.placeStack.add(place?.let { (v, p) -> evc.getOrInParent(v)?.let { Pair(it, p) } } ?: given)
        try {
            body()
        } finally {
            m2mExecution.placeStack.removeAt(m2mExecution.placeStack.lastIndex)
        }
    }

    /**
     * DP56a, DP62a: the place a mapping's target construction gives the target [y] of a 'where' call: ([tgtName], p) when it sets property 'p'
     * (not a constructor argument, the object is made from those) to the bare variable [y]; null otherwise
     */
    private fun mappingTargetPlaceOf(tgtExpr: Expression, tgtName: String, y: String): Pair<String, String>? {
        if (tgtExpr !is CreateObjectExpression) return null
        if (tgtExpr.constructorArguments.any { a -> (a.rhs as? RootExpression)?.name == y }) return null
        return tgtExpr.propertyAssignments.firstOrNull { a -> (a.rhs as? RootExpression)?.name == y }?.let { Pair(tgtName, it.variable.name) }
    }

    /** whether an element of the collection template [ct] is the bare variable [y] ('disc == [ d2 ]') */
    private fun elementNames(ct: CollectionTemplate, y: String): Boolean = ct.elements.any { e ->
        e is PropertyTemplateExpression && ((e.expression as? RootExpression)?.name == y || e.identifier?.value == y)
    }

    /**
     * #93: the variable of the object of [rule]'s target template whose property (not a constructor argument) is set to the variable [y], and that property;
     * the root object's variable is named as the pattern executor names it
     */
    private fun targetPlaceOf(rule: M2MTransformRelation, target: DomainReference, y: String): Pair<String, String>? {
        val template = rule.findOwnedDomainTemplateOrNull(target)?.rhs as? ObjectTemplate ?: return null
        val rootVar = template.identifier?.value ?: "$RESULT\$obj"
        fun search(obj: ObjectTemplate, objVar: String): Pair<String, String>? {
            val conArgs = obj.constructorArgumentTemplates.map { it.propertyName.value }.toSet()
            obj.propertyTemplate.forEach { pt ->
                val name = pt.propertyName.value
                val rhs = pt.rhs
                val namesY = when (rhs) {
                    is PropertyTemplateExpression -> (rhs.expression as? RootExpression)?.name == y || rhs.identifier?.value == y
                    // an element of a collection template ('disc == [ d2 ]') is placed in the property the collection is set in
                    is CollectionTemplate -> rhs.identifier?.value == y || elementNames(rhs, y)
                    else -> false
                }
                if (namesY && name !in conArgs) return Pair(objVar, name)
                if (rhs is ObjectTemplate) rhs.identifier?.value?.let { v -> search(rhs, v)?.let { return it } }
                if (rhs is CollectionTemplate) rhs.elements.forEach { e -> if (e is ObjectTemplate) e.identifier?.value?.let { v -> search(e, v)?.let { return it } } }
            }
            return null
        }
        return search(template, rootVar)
    }

    /**
     * returns the executor and the name of the target variable
     */
    private fun buildRelationExecutor(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        srcMatch: Map<DomainReference, TemplateMatchResult>,
        varsAfterWhen: EvaluationContext,
        whereSteps: List<ExecutionStepCombined>
    ): Pair<M2mPatternExecutorCombined, String> {
        val template = rule.findOwnedDomainTemplateOrNull(m2mExecution.targetDomainRef)?.rhs ?: error("...")
        val lhsType = rule.findOwnedDomainSignatureOrNull(m2mExecution.targetDomainRef)?.variable?.type ?: error("...")
        val tgtName = template.identifier?.value ?: RESULT

        val srcs = srcMatch.entries.associate { (srcDomainRef, v) ->
            val srcObjPat = rule.findOwnedDomainTemplateOrNull(srcDomainRef)?.rhs ?: error("...")
            val srcId = srcObjPat.identifier?.value ?: error("...")
            Pair(srcDomainRef, v.getValueNamed(srcId) ?: error("..."))
        }

        val mappedVars = rule.domainTemplateByDomain.map { (k, v) -> v.identifier?.value ?: error("...") }

        var executorRef: M2mPatternExecutorCombined? = null
        // TE11a (T2): recorded after the comparisons of initialised 'val's, so that a difference known before the build builds nothing
        val recordMapping = ExecutionStepCombined("Record Mapping", mappedVars + tgtName + M2mPatternExecutorCombined.INITIALISED_VALS_COMPARED, emptyList(), { evc ->
            val tgtValue = evc.getOrInParent(tgtName) ?: error("Target value '$tgtName' not found in evaluation context.")
            val mapping = srcs + Pair(m2mExecution.targetDomainRef, tgtValue)
            // 'unique domain' (3), (4): a pair against a marker is an ERROR for this binding, nothing more is applied for it
            val notUnique = m2mExecution.chooseUniquePair(rule, mapping)
            if (null != notUnique) {
                executorRef?.abortBinding(M2mTransformIssues.M2M_132_NOT_UNIQUE, "The binding of '${rule.name.value}' for ${srcs.entries.joinToString { (d, v) -> valueText(m2mExecution.domainAccessorMutator[d] ?: m2mExecution.targetAccessorMutator, v) }} is not applied: $notUnique.")
            } else {
                // DP58e Z7: the entry of a binding applied as 'top' has the owned place its own template gives (or none)
                val top = null != executorRef?.rootTopCandidates
                m2mExecution.addRecord(rule, mapping, parameterArguments(rule) { varsAfterWhen.getOrInParent(it) }, top, if (top) executorRef?.rootOwnPlace else null)
            }
        })
        val initVars = varsAfterWhen.namedValues.keys + whereSteps.flatMap { it.outputs }.toSet()
        val initExes = listOf(recordMapping) + whereSteps
        val otherTypesDomains = domainAccessorMutatorByDomainName.values.filter { it !== m2mExecution.targetAccessorMutator && it.typesDomain !== m2mExecution.targetAccessorMutator.typesDomain }.map { it.typesDomain }
        val bindingText = "the binding of '${rule.name.value}' for " + srcs.entries.joinToString { (d, v) -> valueText(m2mExecution.domainAccessorMutator[d] ?: m2mExecution.targetAccessorMutator, v) }
        val executor = M2mPatternExecutorCombined(
            m2mExecution.issues, m2mExecution.targetAccessorMutator, initVars, initExes,
            otherTypesDomains,
            traceListener,
            m2mExecution.targetValueCheck,
            typeLookup(m2mExecution, m2mExecution.targetAccessorMutator.typesDomain, otherTypesDomains),
            m2mExecution.targetPartners,
            rule.pivot.map { it.name.value }.toSet(),
            bindingText,
            m2mExecution.placeStack.lastOrNull(),
            (template as? ObjectTemplate)?.let { tpl ->
                { o: TypedObject -> quietly(m2mExecution.targetAccessorMutator) { matchVariablesFromObjectTemplate(m2mExecution, varsAfterWhen, tpl, m2mExecution.targetAccessorMutator, o).isMatch } }
            },
            { tpl: ObjectTemplate, o: TypedObject, evc: EvaluationContext ->
                deferringUnbound(m2mExecution) { quietly(m2mExecution.targetAccessorMutator) { matchVariablesFromObjectTemplate(m2mExecution, evc, tpl, m2mExecution.targetAccessorMutator, o).isMatch } }
            },
            if (isTopSearch(m2mExecution, rule)) m2mExecution.targetPartners?.topCandidates() else null,
            (template as? ObjectTemplate)?.let { tpl ->
                { o: TypedObject -> m2mExecution.asBeforeRun { quietly(m2mExecution.targetAccessorMutator) { matchVariablesFromObjectTemplate(m2mExecution, varsAfterWhen, tpl, m2mExecution.targetAccessorMutator, o).isMatch } } }
            },
            // DP57a: of several matches, one whose 'where' calls already hold (judged before the run); enforce's choice of P (i), (ii): the partner
            // of the choice that check accepts on the target before the run, if there is one
            // (David 31 Dec 2026, 16:56 CET: also for called bindings, by the pairs of calls and collection calls in that choice)
            when (val preferred = m2mExecution.preferredTopPartner(rule, srcs)) {
                null -> when (val fromCalls = m2mExecution.preferredCallPartners(rule, srcs).map { m2mExecution.targetAccessorMutator.untyped(it) }) {
                    emptyList<Any>() -> { o: TypedObject -> whereHoldsFor(m2mExecution, rule, varsAfterWhen, o) }
                    else -> { o: TypedObject -> m2mExecution.targetAccessorMutator.untyped(o).let { u -> fromCalls.any { it === u } } }
                }

                else -> { o: TypedObject -> m2mExecution.targetAccessorMutator.untyped(o) === m2mExecution.targetAccessorMutator.untyped(preferred) }
            },
            // DP59a narrowed by DP67a (David 30 Dec 2026): equal elements of a 'relate all'/'map all' into a set kind are an ERROR only when the called rule's source side is 'unique'
            rule.where.filterIsInstance<RuleWhereForAll>()
                .mapNotNull { c -> (c.findOwnedDomainArgumentOrNull(m2mExecution.targetDomainRef)?.expression as? RootExpression)?.name?.let { Pair(it, hasUniqueSourceSide(m2mExecution, c)) } }.toMap(),
            // the deletion switch (#93 Q10): the elements of an existing collection that no source element relates to are kept (List order (c))
            rule.where.filterIsInstance<RuleWhereForAll>()
                .mapNotNull { c -> (c.findOwnedDomainArgumentOrNull(m2mExecution.targetDomainRef)?.expression as? RootExpression)?.name?.let { n -> m2mExecution.ruleFor(c)?.let { Pair(n, it) } } }.toMap(),
            // DP58e Z7: the trace key of a binding applied as 'top' includes the owned place its own template gives
            { owner: TypedObject, property: String ->
                val args = parameterArguments(rule) { varsAfterWhen.getOrInParent(it) }
                m2mExecution.entryAt(rule, srcs, args, owner, property)?.let { i ->
                    m2mExecution.markTopEntry(rule, i)
                    m2mExecution.records[rule]?.alternatives?.get(i)?.get(m2mExecution.targetDomainRef)
                }
            },
            // 'unique domain': tested before anything is built or changed for the binding
            { partner: TypedObject? ->
                when (partner) {
                    null -> m2mExecution.uniquePairConflictNew(rule, srcs, m2mExecution.targetDomainRef)
                    else -> m2mExecution.uniquePairConflict(rule, srcs + Pair(m2mExecution.targetDomainRef, partner))
                }
            },
            // DP109a, DP110a: values that read a lookup of the target wait
            lookupWaitsFor(m2mExecution, rule)
        )
        executorRef = executor
        executor.build(tgtName, template, lhsType)
        return Pair(executor, tgtName)
    }

    /** DP67a: the rule called by [call] marks one of its source domains (in the current direction) 'unique' */
    private fun hasUniqueSourceSide(m2mExecution: M2mTransformExecution, call: RuleWhere): Boolean =
        m2mExecution.ruleFor(call)?.let { r -> withExtendedRules(m2mExecution, r).any { x -> x.domainSignature.any { it.isUnique && it.domainRef != m2mExecution.targetDomainRef } } } ?: false

    /** Q23 (David 31 Dec 2026): [rule] and the rules it extends, whose 'unique' markers it inherits */
    private fun withExtendedRules(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): List<M2mTransformRule> =
        listOf(rule) + m2mExecution.targetTransform.allRule.filter { r -> r !== rule && rule.extendsRule(r) { m2mExecution.ruleNamed(it) } }

    private fun extractWhenAndWhereTargets(rule: M2MTransformRelation, tgt: DomainReference): List<String> {
        val fromWhen = rule.when_?.let { extractWhenTarget(it, tgt) } ?: emptyList()

        val fromWhere = rule.where.mapNotNull {
            val exp = it.domainArgumentByDomain[tgt]
            when (exp) {
                is RootExpression -> exp.name
                else -> null
            }
        }
        return fromWhen + fromWhere
    }

    // A2: the bare variables a 'when' call that binds gives for the target domain
    private fun extractWhenTarget(exp: Expression, tgt: DomainReference): List<String> =
        M2mWhenCalls.sites(exp).filter { it.binds }.mapNotNull { (it.call.domainArgumentByDomain[tgt] as? RootExpression)?.name }

    /**
     * the record of 'rule' whose source values are the given ones, i.e. 'rule' was applied for them (as QVT 'when'),
     * null if 'rule' was not applied for them
     */
    private fun findAppliedRecord(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        source: Map<DomainReference, List<TypedObject>>,
        arguments: Map<String, TypedObject>? = null // null: any arguments
    ): Map<DomainReference, TypedObject>? {
        val rec = m2mExecution.records[rule] ?: return null
        return rec.alternatives.filterIndexed { i, _ -> null == arguments || sameBinding(rec.arguments[i], arguments) }.firstOrNull { mapping ->
            mapping.entries.all { (dr, v) ->
                when (dr) {
                    m2mExecution.targetDomainRef -> true // do not match it
                    else -> source[dr]?.any { //FIXME: this maybe not correct if multiple alternatives !
                        M2mTraceKey.same(v, it) // the trace: the same object (B25-E)
                    } ?: false
                }
            }
        }
    }

    /**
     * binds the target-domain argument of a 'when' rule call to the given value
     */
    private fun bindWhenTarget(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: RuleWhen, tgtValue: TypedObject?, evc: EvaluationContext): EvaluationContext {
        val targetArg = when_.domainArgumentByDomain[m2mExecution.targetDomainRef]
        return when (targetArg) {
            null -> {
                m2mExecution.errorIssue(
                    "Argument for target domain '${m2mExecution.targetDomainRef.value}' not found in rule call '${when_.ruleName.value}' in 'when' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                )
                evc
            }

            // DP61: '$something' asks only that some partner exists, it binds nothing
            is RootExpression -> if ("\$something" == targetArg.name) evc else evc.child(mapOf(targetArg.name to (tgtValue ?: m2mExecution.targetAccessorMutator.nothing())))

            else -> {
                m2mExecution.warnIssue(
                    "Argument for target domain '${m2mExecution.targetDomainRef.value}' must be a variable, in rule call '${when_.ruleName.value}' in 'when' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                )
                evc
            }
        }
    }

    /**
     * true if 'rule' was already applied for the variables bound in 'matched' (as QVT, a rule is applied at most once for the same binding)
     */
    private fun isAlreadyApplied(m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, matched: TemplateMatchResult, arguments: Map<String, TypedObject>): Boolean =
        m2mExecution.appliedBindings[rule]?.contains(m2mExecution.bindingIdentity(bindingKeyAtPlace(m2mExecution, matched, arguments))) ?: false

    private fun markApplied(m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, matched: TemplateMatchResult, arguments: Map<String, TypedObject>) {
        m2mExecution.appliedBindings.getOrPut(rule) { mutableSetOf() }.add(m2mExecution.bindingIdentity(bindingKeyAtPlace(m2mExecution, matched, arguments)))
    }

    private fun sameBinding(a: Map<String, TypedObject>, b: Map<String, TypedObject>): Boolean =
        a.keys == b.keys && a.all { (k, v) -> M2mTraceKey.same(v, b[k]!!) } // the trace: the same object (B25-E)

    /** the values of the parameters of 'rule' (MT13: results are kept per rule arguments) */
    private inline fun parameterArguments(rule: M2mTransformRule, value: (String) -> TypedObject?): Map<String, TypedObject> =
        rule.parameters.mapNotNull { p -> value(p.name.value)?.let { Pair(p.name.value, it) } }.toMap()

    /** the variables bound by a match plus the rule's parameter values, as a key for 'applied at most once' */
    private fun bindingKey(matched: TemplateMatchResult, arguments: Map<String, TypedObject>): Map<String, TypedObject> =
        matched.matchedVariables + arguments.mapKeys { "§arg ${it.key}" }

    /** DP56a (David 30 Dec 2026): the trace key includes the owned place the caller gives (see [M2mTransformExecution.ownedPlace]) */
    private fun bindingKeyAtPlace(m2mExecution: M2mTransformExecution, matched: TemplateMatchResult, arguments: Map<String, TypedObject>): Map<String, TypedObject> {
        val key = bindingKey(matched, arguments)
        val place = if (m2mExecution.checkOnly) null else m2mExecution.ownedPlace()
        return when (place) {
            null -> key
            else -> key + mapOf("§place owner" to place.first, "§place property" to m2mExecution.targetAccessorMutator.any(place.second))
        }
    }

    /**
     * for 'related all' / 'mapped all': element i of each collection argument (as for 'map all' in a 'where' clause),
     * null (and an error issue) if an argument is not a collection
     */
    private fun sourceElementsForAll(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        when_: RuleWhen,
        source: Map<DomainReference, List<TypedObject>>
    ): List<Map<DomainReference, List<TypedObject>>>? {
        // FR1 (David 24 Dec 2026): \$nothing (e.g. a property that could not be read, or is null) is no elements, without an issue
        if (source.values.any { vs -> vs.any { it.type.isCollection.not() && it.isNothing.not() } }) {
            m2mExecution.errorIssue(
                "In 'when' clause of rule '${owningRule.name.value}' in '${m2mExecution.targetTransform.name.value}', the all call to rule '${when_.ruleName.value}' is expecting a collection."
            )
            return null
        }
        val sourceElements = mutableListOf<MutableMap<DomainReference, MutableList<TypedObject>>>()
        source.forEach { (dr, colls) ->
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            colls.forEach { coll ->
                if (coll.isNothing) return@forEach
                og.forEachIndexed(coll) { idx, el ->
                    while (idx >= sourceElements.size) sourceElements.add(mutableMapOf())
                    sourceElements[idx].getOrPut(dr) { mutableListOf() }.add(el)
                }
            }
        }
        return sourceElements
    }

    fun checkMapping(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformMapping,
        domainArguments: Map<DomainReference, Expression>,
        callerEvc: EvaluationContext
    ): Pair<Boolean, EvaluationContext> {
        val source = getSource(m2mExecution, rule, domainArguments, callerEvc)
        val found = findAppliedRecord(m2mExecution, rule, source) ?: return Pair(false, callerEvc)
        val targetArg = domainArguments[m2mExecution.targetDomainRef]
        val tgtValue = found[m2mExecution.targetDomainRef]
        return when {
            targetArg is RootExpression && null != tgtValue && "\$something" != targetArg.name -> Pair(true, callerEvc.child(mapOf(targetArg.name to tgtValue)))
            else -> Pair(true, callerEvc)
        }
    }

    /**
     * DP58e X4: the place of a call that gives no owned place but a 'ref' property of an object (the caller's object and property), if the
     * property holds a single value; null otherwise
     */
    private fun refPlace(m2mExecution: M2mTransformExecution): Pair<TypedObject, String>? {
        if (m2mExecution.checkOnly || null != m2mExecution.ownedPlace()) return null
        val place = m2mExecution.placeStack.lastOrNull() ?: return null
        val og = m2mExecution.targetAccessorMutator
        if (og.isNothing(place.first)) return null
        val type = og.typeFor(og.untyped(place.first), place.first.type)
        val p = AssociationEnds.allProperty(type).firstOrNull { it.name.value == place.second } ?: return null
        return if (p.typeInstance.isCollection) null else place
    }

    /** DP58e X4: the value the 'ref' property of the call's place holds now, null if there is no such place or it holds nothing */
    private fun refPlaceValue(m2mExecution: M2mTransformExecution): TypedObject? {
        val (owner, prop) = refPlace(m2mExecution) ?: return null
        val og = m2mExecution.targetAccessorMutator
        return quietly(og) { og.getProperty(owner, prop) }.takeIf { og.isNothing(it).not() }
    }

    /**
     * DP58e X4 (David 30 Dec 2026): a call that gives neither an owned place nor a target object, for a 'ref' property of an object that existed
     * before the run, keeps what the property held before the run if the call holds for it, judged on the target as it was before the run (D4, D5):
     * the called rule applies to the source values and the value matches its target template. It makes no trace entry of its own.
     */
    private fun refCallKept(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, srcArgs: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>, boundArgs: Map<DomainReference, List<TypedObject>>): TypedObject? {
        val td = m2mExecution.targetDomainRef
        if (boundArgs[td]?.any { m2mExecution.targetAccessorMutator.isNothing(it).not() } == true) return null // a call that gives a target object uses it
        val (owner, prop) = refPlace(m2mExecution) ?: return null
        val source = srcArgs.mapValues { (_, l) -> l.singleOrNull() ?: return null }
        // recheck7 K6: with a 'unique' target side, a call takes the partner of the rule's application to the source as 'top' or by a call with an
        // owned place (the entry X4 names, waiting as D4 says), also where X4 would first keep an earlier value; the earlier value is kept only if
        // no such application comes (then at the end of the run, resolveDeferredRefCalls)
        if (hasUniqueTargetSide(m2mExecution, rule)) {
            val args = parameterArguments(rule) { ruleArguments[it] }
            if (m2mExecution.records[rule]?.let { rec -> findMatchInMappingRecord(m2mExecution, rec, srcArgs, args) } != null) return null
            val topLater = rule.isTop && source.all { (d, v) -> m2mExecution.enforceDomainGraphs[d]?.any { M2mTraceKey.same(it, v) } ?: false }
            val unitsLeft = m2mExecution.pendingTopRules.isNotEmpty() || m2mExecution.postponedUnits.isNotEmpty() || m2mExecution.retryingUnits.isNotEmpty()
            if (topLater || (unitsLeft && hasOwnedCallSite(m2mExecution, rule))) return null
        }
        return refValueKept(m2mExecution, rule, source, ruleArguments, owner, prop)
    }

    /** DP58e X4: what 'ref' property [prop] of [owner] held before the run, if [owner] existed then and the call of [rule] for [source] holds for it */
    private fun refValueKept(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>, ruleArguments: Map<String, TypedObject>, owner: TypedObject, prop: String): TypedObject? {
        val partners = m2mExecution.targetPartners ?: return null
        if (partners.isExisting(owner).not()) return null
        val og = m2mExecution.targetAccessorMutator
        val before = partners.valueBefore(owner, prop, false) ?: quietly(og) { og.getProperty(owner, prop) }
        if (og.isNothing(before) || before.type.isCollection) return null
        return before.takeIf { m2mExecution.asBeforeRun { callHoldsFor(m2mExecution, rule, source, ruleArguments, before) } }?.also { partners.matched(it) }
    }

    /** recheck7 K6: the target side of [rule] (or of a rule it extends) is marked 'unique' (each source object relates to one target object) */
    private fun hasUniqueTargetSide(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): Boolean =
        withExtendedRules(m2mExecution, rule).any { r -> r.domainSignature.any { it.isUnique && it.domainRef == m2mExecution.targetDomainRef } }

    /**
     * DP58e X4: [rule] applies to [source] (its templates match and its 'when' holds) and [cand] matches its target template under that binding (A1).
     * DP57a at any depth: with a [path] (the rules followed so far), also the 'where' calls of [rule] hold for that match ([whereCallsHold]), unless
     * [rule] is in the path (a rule inside itself is followed only once)
     */
    private fun callHoldsFor(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>, ruleArguments: Map<String, TypedObject>, cand: TypedObject, path: Set<M2mTransformRule>? = null): Boolean {
        val td = m2mExecution.targetDomainRef
        val tdOg = m2mExecution.targetAccessorMutator
        val sig = rule.findOwnedDomainSignatureOrNull(td) ?: return false
        val sigType = sig.variable.type
        if (null != sigType && cand.type.conformsTo(sigType).not()) return false
        val alts = quietly(tdOg) { applyingAlternatives(m2mExecution, rule, source, ruleArguments).first }
        val tgtName = sig.variable.name.value
        return alts.any { aevc ->
            when (rule) {
                is M2mTransformPatternRule -> when (val tmpl = rule.findOwnedDomainTemplateOrNull(td)?.rhs) {
                    null -> true
                    else -> quietly(tdOg) {
                        val cevc = aevc.child(mapOf(tgtName to cand))
                        matchVariablesFromRhs(m2mExecution, cevc, tdOg, cand, tmpl).alternatives.any {
                            it.isMatch && deferredHoldWhereBound(it) { og, e, ex -> evaluate(m2mExecution, og, e, ex) } &&
                                    (null == path || rule in path || rule.where.isEmpty() || whereCallsHold(m2mExecution, rule, cevc.child(it.matchedVariables), path + rule))
                        }
                    }
                }

                else -> false
            }
        }
    }

    /**
     * DP57a (David 30 Dec 2026; at any depth, David 31 Dec 2026, 16:57 CET): whether the 'where' calls of [rule] already hold for the candidate
     * target [cand] under the binding [evc] (source variables, parameters, 'when' results), judged on the target as it was before the run (D5): the
     * target template is matched on [cand], and each call holds for the target value it names (a single call: its rule applies, the value matches its
     * target template and the called rule's own 'where' calls hold in the same way, nested ones included; a collection call: each source element has
     * such a target element). A rule met again inside itself is followed only once (its template is matched, its 'where' calls are not followed again).
     * Calls whose rule does not apply towards the target are left out.
     */
    private fun whereHoldsFor(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, evc: EvaluationContext, cand: TypedObject): Boolean {
        val td = m2mExecution.targetDomainRef
        val tdOg = m2mExecution.targetAccessorMutator
        if (rule.where.isEmpty()) return true
        val tmpl = rule.findOwnedDomainTemplateOrNull(td)?.rhs ?: return true
        val tgtName = rule.findOwnedDomainSignatureOrNull(td)?.variable?.name?.value
        return m2mExecution.asBeforeRun {
            quietly(tdOg) {
                val cevc = tgtName?.let { evc.child(mapOf(it to cand)) } ?: evc
                matchVariablesFromRhs(m2mExecution, cevc, tdOg, cand, tmpl).alternatives.filter { it.isMatch }.any { alt ->
                    whereCallsHold(m2mExecution, rule, cevc.child(alt.matchedVariables), setOf(rule))
                }
            }
        }
    }

    /**
     * DP57a: the 'where' calls of [rule] hold under [vevc] (its variables bound, the target template matched), judged as [whereHoldsFor] says;
     * [path]: the rules followed on the way here (a rule in it is not followed again)
     */
    private fun whereCallsHold(m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, vevc: EvaluationContext, path: Set<M2mTransformRule>): Boolean {
        val td = m2mExecution.targetDomainRef
        val tdOg = m2mExecution.targetAccessorMutator
        return rule.where.all { call ->
            val called = m2mExecution.ruleFor(call) ?: return@all false
            if (called is M2MTransformMapping && null == called.findOwnedDomainAssignmentOrNull(td)) return@all true
            val args = call.ruleArgumentByName.entries.associate { Pair(it.key.value, evaluate(m2mExecution, tdOg, vevc, it.value)) }
            val values = call.domainArgumentByDomain.mapValues { (d, e) -> evaluate(m2mExecution, m2mExecution.domainAccessorMutator[d] ?: tdOg, vevc, e) }
            val tgt = values[td] ?: return@all false
            val src = values.filterKeys { it != td }
            when (call) {
                is RuleWhereForAll -> {
                    val srcEls = src.mapValues { (d, v) -> mutableListOf<TypedObject>().also { l -> if (v.isNothing.not()) (m2mExecution.domainAccessorMutator[d] ?: tdOg).forEachIndexed(v) { _, el -> l.add(el) } } }
                    val tgtEls = mutableListOf<TypedObject>().also { l -> if (tgt.isNothing.not() && tgt.type.isCollection) tdOg.forEachIndexed(tgt) { _, el -> l.add(el) } }
                    val n = srcEls.values.maxOfOrNull { it.size } ?: 0
                    (0 until n).all { i ->
                        val one = srcEls.mapValues { (_, l) -> l.getOrNull(i) ?: return@all true }
                        tgtEls.any { t -> callHoldsFor(m2mExecution, called, one, args, t, path) }
                    }
                }

                else -> {
                    val one = src.filterValues { it.isNothing.not() }
                    tgt.isNothing.not() && one.size == src.size && callHoldsFor(m2mExecution, called, one, args, tgt, path)
                }
            }
        }
    }

    /**
     * DP58e X4, V3 (a): a call for a 'ref' property that finds no entry of the rule and source binding waits while a unit that is not finished
     * can still make an owned entry for them: only the setting of the property waits (it is done at the end of the run, [resolveDeferredRefCalls]);
     * the other steps of the unit go on. It does not wait for a 'top' application: that it may start itself (as the call does when not deferred).
     * Gives \$nothing for the target variable when deferred, else null.
     */
    private fun refCallDeferred(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, srcArgs: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>, boundArgs: Map<DomainReference, List<TypedObject>>): TypedObject? {
        val td = m2mExecution.targetDomainRef
        if (boundArgs[td]?.any { m2mExecution.targetAccessorMutator.isNothing(it).not() } == true) return null
        val place = refPlace(m2mExecution) ?: return null
        val source = srcArgs.mapValues { (_, l) -> l.singleOrNull() ?: return null }
        val args = parameterArguments(rule) { ruleArguments[it] }
        m2mExecution.records[rule]?.let { rec -> if (null != findMatchInMappingRecord(m2mExecution, rec, srcArgs, args)) return null }
        val unitsLeft = m2mExecution.pendingTopRules.isNotEmpty() || m2mExecution.postponedUnits.isNotEmpty() || m2mExecution.retryingUnits.isNotEmpty()
        if (unitsLeft.not() || hasOwnedCallSite(m2mExecution, rule).not()) return null
        // a 'top' application of the rule for these source values is started by the call itself
        if (rule.isTop && source.all { (d, v) -> m2mExecution.enforceDomainGraphs[d]?.any { M2mTraceKey.same(it, v) } ?: false }) return null
        m2mExecution.deferredRefCalls.add(M2mTransformExecution.DeferredRefCall(place.first, place.second, rule, srcArgs, ruleArguments, m2mExecution.placeStack.toList()))
        m2mExecution.targetPartners?.deferred(place.first, place.second)
        return m2mExecution.targetAccessorMutator.nothing()
    }

    /** DP58e X4: some 'where' call of the transform calls [rule] for a target that its caller places in an owned ('cmp') property */
    private fun hasOwnedCallSite(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): Boolean = m2mExecution.ownedCallSite.getOrPut(rule) {
        val td = m2mExecution.targetDomainRef
        m2mExecution.targetTransform.allRule.filterIsInstance<M2MTransformRelation>().any { caller ->
            caller.where.any { call ->
                val called = m2mExecution.ruleFor(call)
                val v = (call.domainArgumentByDomain[td] as? RootExpression)?.name
                null != called && (called === rule || rule.extendsRule(called) { m2mExecution.ruleNamed(it) } || called.extendsRule(rule) { m2mExecution.ruleNamed(it) }) &&
                        null != v && ownedPlaceInTemplate(caller, td, v)
            }
        }
    }

    /** whether the target template of [rule] sets a composite property (not a constructor argument) to the variable [y] */
    private fun ownedPlaceInTemplate(rule: M2MTransformRelation, target: DomainReference, y: String): Boolean {
        val template = rule.findOwnedDomainTemplateOrNull(target)?.rhs as? ObjectTemplate ?: return false
        fun search(obj: ObjectTemplate): Boolean {
            val type = obj.type
            val conArgs = obj.constructorArgumentTemplates.map { it.propertyName.value }.toSet()
            obj.propertyTemplate.forEach { pt ->
                val name = pt.propertyName.value
                val rhs = pt.rhs
                val namesY = when (rhs) {
                    is PropertyTemplateExpression -> (rhs.expression as? RootExpression)?.name == y || rhs.identifier?.value == y
                    is CollectionTemplate -> rhs.identifier?.value == y || elementNames(rhs, y)
                    else -> false
                }
                if (namesY && name !in conArgs) {
                    val p = type?.let { t -> AssociationEnds.allProperty(t).firstOrNull { it.name.value == name } }
                    if (null != p && p.isComposite) return true
                }
                if (rhs is ObjectTemplate && search(rhs)) return true
                if (rhs is CollectionTemplate && rhs.elements.any { e -> e is ObjectTemplate && search(e) }) return true
            }
            return false
        }
        return search(template)
    }

    /**
     * DP58e X4: at the end of the run, when no unit can make an entry any more, the deferred calls for 'ref' properties take the entry
     * ('top', else the only owned one, several: ERROR), else they make one entry that all such calls share; the property is then set.
     */
    private inline fun resolveDeferredRefCalls(
        m2mExecution: M2mTransformExecution,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ) {
        val og = m2mExecution.targetAccessorMutator
        while (m2mExecution.deferredRefCalls.isNotEmpty()) {
            val calls = m2mExecution.deferredRefCalls.toList()
            m2mExecution.deferredRefCalls.clear()
            for (c in calls) {
                val saved = m2mExecution.placeStack.toList()
                m2mExecution.placeStack.clear()
                m2mExecution.placeStack.addAll(c.placeStack)
                try {
                    val args = parameterArguments(c.rule) { c.ruleArguments[it] }
                    var found = m2mExecution.records[c.rule]?.let { findMatchInMappingRecord(m2mExecution, it, c.source, args) }
                    // recheck7 K6: a call of a rule with a 'unique' target side waited for an owned entry that did not come: X4, the value kept
                    if (null == found && hasUniqueTargetSide(m2mExecution, c.rule)) {
                        val one = c.source.entries.mapNotNull { (d, l) -> l.singleOrNull()?.let { Pair(d, it) } }.toMap()
                        if (one.size == c.source.size) found = refValueKept(m2mExecution, c.rule, one, c.ruleArguments, c.owner, c.property)
                    }
                    if (null == found) {
                        executeRule(m2mExecution, c.rule, c.source, c.ruleArguments)
                        found = m2mExecution.records[c.rule]?.let { findMatchInMappingRecord(m2mExecution, it, c.source, args) }
                    }
                    if (null != found) {
                        val partners = m2mExecution.targetPartners
                        val binding = "the call of '${c.rule.name.value}' for property '${c.property}'"
                        val current = quietly(og) { og.getProperty(c.owner, c.property) }
                        if (AglValueEquality.equalIn(og, og.untyped(current), og.untyped(found)).not()) {
                            partners?.touched(c.owner, c.property, binding, found)
                            og.setProperty(c.owner, c.property, found)
                        }
                    }
                } finally {
                    m2mExecution.placeStack.clear()
                    m2mExecution.placeStack.addAll(saved)
                }
            }
        }
    }

    fun findMatchInMappingRecord(m2mExecution: M2mTransformExecution, record: MappingRecord, source: Map<DomainReference, List<TypedObject>>, arguments: Map<String, TypedObject> = emptyMap()): TypedObject? {
        val indices = record.alternatives.indices.filter { i -> sameBinding(record.arguments[i], arguments) }.filter { i ->
            val rec = record.alternatives[i]
            source.all { (k, v) ->
                val alt = rec[k]!!
                v.any { M2mTraceKey.same(alt, it) } // the trace: the same object (B25-E)
            }
        }
        // DP56a (David 30 Dec 2026): the trace key includes the owned place the caller gives. A call with an owned place uses only the entry
        // at that place. A call without one ('ref' property, DP58e X4) takes the entry without an owned place (the 'top' entry, or the one
        // that all such calls share), else the only owned entry; several owned entries are an ERROR.
        val alts = when {
            m2mExecution.checkOnly -> indices.map { record.alternatives[it] }
            else -> {
                val owned = m2mExecution.ownedPlace()?.let { (o, p) -> Pair(m2mExecution.targetAccessorMutator.untyped(o), p) }
                when {
                    null != owned -> indices.filter { i -> record.places.getOrNull(i)?.let { it.first === owned.first && it.second == owned.second } ?: false }
                    else -> {
                        // DP58e X4: what the property holds, if that is the 'top' entry or an owned entry of the rule and source binding;
                        // else the entry without an owned place ('top', or shared by such calls); else the only owned one (several: ERROR)
                        val td = m2mExecution.targetDomainRef
                        val holds = refPlaceValue(m2mExecution)
                        val held = holds?.let { h -> indices.filter { i -> record.alternatives[i][td]?.let { M2mTraceKey.same(it, h) } ?: false } } ?: emptyList()
                        when {
                            held.isNotEmpty() -> held.take(1)
                            else -> indices.filter { i -> null == record.places.getOrNull(i) || record.tops.getOrNull(i) == true }.ifEmpty { indices }
                        }
                    }
                }.map { record.alternatives[it] }
            }
        }
        // DP65a (David 31 Dec 2026): bindings that differ only in their 'when' partners can give the same target object; that is one result
        val td = m2mExecution.targetDomainRef
        val results = alts.fold(emptyList<Map<DomainReference, TypedObject>>()) { acc, a ->
            when {
                acc.any { b -> null != a[td] && null != b[td] && M2mTraceKey.same(a[td]!!, b[td]!!) } -> acc
                else -> acc + a
            }
        }
        return when (results.size) {
            0 -> null
            1 -> results.first()[td]
            else -> {
                //TODO: handle multiple matches from where
                m2mExecution.errorIssue("Rule '${record.rule.name.value}' has ${results.size} results for the same source values, cannot choose one.")
                null
            }
        }
    }

    // ===================================================================================
    // --- Internal, shared by both APIs ---
    // ===================================================================================

    /**
     * The holders and accessor-mutator fronts of one transform or check call (A5, 22 Dec 2026): the call runs over fronts of the accessor-mutators,
     * each reporting to a holder of its own, and the transform's own issues go to [issues], so that two calls at the same time do not mix their issues.
     * At the end ([finish]) the call's issues are the result, and they are also added to the long-lived holders, as before.
     */
    private inner class CallIssues {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)

        // one front for each accessor-mutator (two domains may have the same one)
        private val bases = domainAccessorMutatorByDomainName.values.fold(mutableListOf<ObjectGraphAccessorMutator>()) { acc, am -> if (acc.none { it === am }) acc.add(am); acc }
        private val holders = bases.map { IssueHolder(LanguageProcessorPhase.INTERPRET) }
        private val fronts = bases.mapIndexed { i, am -> am.withIssues(holders[i]) }

        fun frontOf(am: ObjectGraphAccessorMutator): ObjectGraphAccessorMutator = fronts[bases.indexOfFirst { it === am }]

        val allFronts: List<ObjectGraphAccessorMutator> get() = fronts

        /** what the holders of this call hold now */
        fun marks(): List<net.akehurst.language.issues.ram.IssueMark> = listOf(issues.mark()) + holders.map { it.mark() }

        /** the number of ERROR issues the holders of this call hold now */
        fun errorCount(): Int = (listOf(issues) + holders).sumOf { it.errors.size }

        /** removes every issue raised to the holders of this call since [marks] (a choice of check that is not kept) */
        fun dropSince(marks: List<net.akehurst.language.issues.ram.IssueMark>) {
            (listOf(issues) + holders).forEachIndexed { i, h -> LanguageIssueKind.entries.forEach { k -> h.dropIssuesRaisedSince(k, marks[i]) } }
        }

        /** [obj] typed by one of the accessor-mutators of the transform, re-typed by its front, so that reads on it report to the front */
        fun retyped(obj: TypedObject): TypedObject = when {
            obj is TypedLambda -> obj
            else -> when (val i = bases.indexOfFirst { it === obj.accessor }) {
                -1 -> obj
                else -> fronts[i].typedAs(obj.self, obj.type)
            }
        }

        fun retyped(objs: Map<DomainReference, List<TypedObject>>): Map<DomainReference, List<TypedObject>> = objs.mapValues { (_, l) -> l.map { retyped(it) } }

        /** the issues of this call (those of the transform, then those of each accessor-mutator), also added to the long-lived holders */
        fun finish(): IssueHolder {
            val all = IssueHolder(LanguageProcessorPhase.INTERPRET)
            all.addAllFrom(issues)
            holders.forEach { all.addAllFrom(it) }
            this@M2mTransformInterpreterCombined.issues.addAllFrom(issues)
            bases.forEachIndexed { i, am -> am.issues.addAllFrom(holders[i]) }
            return all
        }
    }

    private fun checkNotSupported(m2mExecution: M2mTransformExecution, rule: M2mTransformRule) {
        //TODO: checking a mapping (MT-Q30 a) or a table
        m2mExecution.errorIssue("Checking rule '${rule.name.value}' is not supported, only relations can be checked.")
    }

    private inline fun checkInternal(
        ruleSet: M2mTransformRuleSet,
        domainGraphs: Map<DomainReference, List<TypedObject>>,
        directions: Set<DomainReference>,
        ruleArguments: Map<String, TypedObject>,
        deleteUnmatched: Boolean,
        maxCheckChoices: Int,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ): M2mCheckResult {
        // as transformInternal: only the issues of this call are in the result (MT16), the call runs over fronts (A5)
        val call = CallIssues()
        val issues = call.issues
        val domainAccessorMutator = ruleSet.domainParameterByName.entries.associate { (k, v) ->
            Pair(k, call.frontOf(domainAccessorMutatorByDomainName[v] ?: error("Domain ObjectGraph not found for domain $k")))
        }
        // a domain that is not given has no objects
        val allGraphs = call.retyped(ruleSet.domainParameter.map { it.name }.toSet().associateWith { domainGraphs[it] ?: emptyList() })
        @Suppress("NAME_SHADOWING") val ruleArguments = ruleArguments.mapValues { (_, v) -> call.retyped(v) }
        val ruleChecks = mutableListOf<M2mRuleCheck>()
        val unmatched = mutableListOf<M2mCheckBinding>()
        directions.forEach { direction ->
            when {
                ruleSet.domainParameterByName.containsKey(direction).not() -> issues.error(null, M2mTransformIssues.M2M_102_NOT_A_DIRECTION, "Direction '${direction.value}' is not a domain of transform '${ruleSet.qualifiedName.value}'.")
                else -> {
                    // relations and tables in every direction, a mapping only in its own direction
                    val topRules = ruleSet.topRule.filter { r ->
                        when (r) {
                            is M2MTransformRelation, is M2MTransformTable, is M2mTransformAbstractRule -> true
                            is M2MTransformMapping -> mappingTarget(r)?.first == direction
                            else -> false
                        }
                    }
                    val dirUnmatched = mutableListOf<M2mCheckBinding>()
                    val (m2mExecution, search) = searchCheckChoice(call, ruleSet, direction, domainAccessorMutator, issues, allGraphs, ruleArguments, deleteUnmatched, maxCheckChoices, topRules, dirUnmatched, false, executeRule)
                    if (search == CheckChoiceSearch.LIMIT) issues.warn(
                        null, M2mTransformIssues.M2M_136_CHECK_CHOICES_LIMIT,
                        "Check of direction '${direction.value}' tried $maxCheckChoices choices of partners and none held; other choices were not tried, so the transform may hold for one of them."
                    )
                    unmatched.addAll(dirUnmatched)
                    // Part III "Partner by identity": check makes the same duplicate check as enforce (identity design v5.1 rule 7 on the model of the
                    // direction, with the owners its objects have; nothing is kept with the objects)
                    domainAccessorMutator[direction]?.let { og ->
                        M2mTargetPartners.identitiesAndDuplicates(og, allGraphs[direction] ?: emptyList(), keep = false, skip = { false }) { code, message -> issues.error(null, code, message) }
                    }
                    topRules.forEach { rule ->
                        val oc = m2mExecution.checkOutcome[rule]
                        ruleChecks.add(
                            M2mRuleCheck(
                                rule, direction,
                                oc?.held?.toList() ?: emptyList(),
                                oc?.notHeld?.toList() ?: emptyList(),
                                oc?.notApplicable?.toList() ?: emptyList()
                            )
                        )
                    }
                }
            }
        }
        return M2mCheckResult(call.finish(), ruleChecks, unmatched)
    }

    /**
     * enforce's choice of P, steps (i) and (ii) (recheck3 E1, E5, recheck4 A1): if a choice of partners for the whole transform that check accepts
     * exists on the target before the run, enforce takes it; otherwise one that meets everything except (2) (unmatched targets). Check is run
     * towards [targetDomainRef] on the models as given and its issues are dropped; the result is the partner of each top binding in that choice, and
     * the pairs that its calls and collection calls chose (David 31 Dec 2026, 16:56 CET: enforce takes those too).
     * Empty if the target has no objects (there is nothing to choose), or if no such choice exists or check reports an ERROR (step (iii): call by call).
     */
    private inline fun preferredTopPartners(
        call: CallIssues,
        ruleSet: M2mTransformRuleSet,
        targetDomainRef: DomainReference,
        domainAccessorMutator: Map<DomainReference, ObjectGraphAccessorMutator>,
        issues: IssueHolder,
        domainGraphs: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        deleteUnmatched: Boolean,
        maxCheckChoices: Int,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ): Pair<Map<M2mTransformRule, List<Pair<Map<DomainReference, TypedObject>, TypedObject>>>, List<Triple<M2mTransformRule, Map<DomainReference, TypedObject>, TypedObject>>> {
        if (domainGraphs[targetDomainRef].isNullOrEmpty() || ruleSet.domainParameterByName.containsKey(targetDomainRef).not()) return Pair(emptyMap(), emptyList())
        val topRules = ruleSet.topRule.filter { r ->
            when (r) {
                is M2MTransformRelation, is M2MTransformTable, is M2mTransformAbstractRule -> true
                is M2MTransformMapping -> mappingTarget(r)?.first == targetDomainRef
                else -> false
            }
        }
        val allGraphs = ruleSet.domainParameter.map { it.name }.toSet().associateWith { domainGraphs[it] ?: emptyList() }
        val marks = call.marks()
        val errorsBefore = call.errorCount()
        val (x, search) = searchCheckChoice(call, ruleSet, targetDomainRef, domainAccessorMutator, issues, allGraphs, ruleArguments, deleteUnmatched, maxCheckChoices, topRules, mutableListOf(), true, executeRule)
        val accepted = (search == CheckChoiceSearch.HELD || search == CheckChoiceSearch.HELD_EXCEPT_UNMATCHED) && call.errorCount() == errorsBefore
        call.dropSince(marks)
        if (accepted.not()) return Pair(emptyMap(), emptyList())
        val tops = x.checkOutcome.mapValues { (_, oc) ->
            oc.held.mapNotNull { b -> b.objects[targetDomainRef]?.let { t -> Pair(b.objects.filterKeys { it != targetDomainRef }, t) } }
        }
        return Pair(tops, x.checkPairs.toList())
    }

    /** how [searchCheckChoice] ended */
    private enum class CheckChoiceSearch { HELD, HELD_EXCEPT_UNMATCHED, NONE, LIMIT }

    /**
     * recheck4 A1, recheck5 D (4'): check of [direction] holds when some choice of partners for the whole transform holds; the choices are tried in
     * order (the first fitting candidate at each point, then the next one at the last point that has one, and so on). The execution returned is that
     * of the first choice that holds; else, if [exceptUnmatched], that of the first choice that holds except for unmatched targets (2) (enforce's
     * choice of P, step (ii)); else that of the first choice. [dirUnmatched] holds the unmatched targets of the execution returned.
     */
    private inline fun searchCheckChoice(
        call: CallIssues,
        ruleSet: M2mTransformRuleSet,
        direction: DomainReference,
        domainAccessorMutator: Map<DomainReference, ObjectGraphAccessorMutator>,
        issues: IssueHolder,
        allGraphs: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        deleteUnmatched: Boolean,
        maxCheckChoices: Int,
        topRules: List<M2mTransformRule>,
        dirUnmatched: MutableList<M2mCheckBinding>,
        exceptUnmatched: Boolean,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ): Pair<M2mTransformExecution, CheckChoiceSearch> {
        val marks = call.marks()
        var preset = emptyList<Int>()
        var tries = 0
        var finalRun = false
        var result = CheckChoiceSearch.NONE
        var exceptUnmatchedPreset: List<Int>? = null
        var m2mExecution: M2mTransformExecution
        while (true) {
            m2mExecution = M2mTransformExecution(ruleSet, direction, domainAccessorMutator, issues, traceListener, allGraphs, deleteUnmatched)
            m2mExecution.choicePreset = preset
            dirUnmatched.clear()
            m2mExecution.evaluationStep(TraceStepKind.TRANSFORM, ruleSet, ruleArguments, { "check '${ruleSet.qualifiedName.value}' direction '${direction.value}'" }) {
                call.allFronts.withTypeCache {
                    warnSourcesOnlyContained(m2mExecution, topRules, allGraphs)
                    topRules.forEach { rule -> executeRule(m2mExecution, rule, allGraphs, ruleArguments) }
                    // the deletion switch on: check is two-directional, nothing that enforce would delete or remove may be left (J2, (2))
                    if (deleteUnmatched) unmatchedInCheck(m2mExecution, topRules, allGraphs[direction] ?: emptyList()).forEach { dirUnmatched.add(it) }
                }
            }
            tries++
            val failedExceptUnmatched = m2mExecution.choiceExhausted || topRules.any { r -> m2mExecution.checkOutcome[r]?.notHeld?.isNotEmpty() == true }
            val failed = failedExceptUnmatched || dirUnmatched.isNotEmpty()
            if (finalRun) break
            if (failed.not()) {
                result = CheckChoiceSearch.HELD
                break
            }
            if (exceptUnmatched && failedExceptUnmatched.not() && null == exceptUnmatchedPreset) exceptUnmatchedPreset = preset
            val next = nextChoicePreset(m2mExecution)
            when {
                // the first choice is the only one
                null == next && 1 == tries -> {
                    if (null != exceptUnmatchedPreset) result = CheckChoiceSearch.HELD_EXCEPT_UNMATCHED
                    break
                }

                null == next || tries >= maxCheckChoices -> {
                    result = when {
                        null != exceptUnmatchedPreset -> CheckChoiceSearch.HELD_EXCEPT_UNMATCHED
                        null != next -> CheckChoiceSearch.LIMIT
                        else -> CheckChoiceSearch.NONE
                    }
                    finalRun = true
                    preset = exceptUnmatchedPreset ?: emptyList()
                }

                else -> preset = next
            }
            call.dropSince(marks)
        }
        return Pair(m2mExecution, result)
    }

    /**
     * recheck5 D: the choice to try after the run [x]: the same choices up to the last point (before a point whose preset could not be met) where a
     * later candidate could still fit, which takes the next one; null if there is none (every choice has been tried)
     */
    private fun nextChoicePreset(x: M2mTransformExecution): List<Int>? {
        val end = if (x.choiceExhausted) x.choiceExhaustedAt else x.choiceTaken.size
        val last = (0 until end).lastOrNull { x.choiceHasMore[it] } ?: return null
        return x.choiceTaken.subList(0, last) + (x.choiceTaken[last] + 1)
    }

    /**
     * check mode, a top mapping: checked only in its own direction (the domain it creates). For each binding of its source templates
     * (whose 'when' holds) an object of the target domain must match its target expression and its 'where' calls must hold
     * (see checkMappingCallInternal).
     */
    private inline fun checkMappingOwnInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformMapping,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        matchSourceVariables: (m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Map<DomainReference, TemplateMatchAlternatives>,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>,
        checkWhere: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ) {
        val (td, tgtExpr) = mappingTarget(rule) ?: return
        if (td != m2mExecution.targetDomainRef) return // a mapping goes one way
        val outcome = m2mExecution.checkOutcome.getOrPut(rule) { M2mTransformExecution.CheckOutcome() }
        m2mExecution.ensureRecord(rule)
        val tdOg = m2mExecution.targetAccessorMutator
        val tgtType = rule.findOwnedDomainSignatureOrNull(td)?.variable?.type
        val tgtName = rule.findOwnedDomainSignatureOrNull(td)?.variable?.name?.value
        val candidates = (m2mExecution.checkDomainGraphs?.get(td) ?: emptyList()).filter { null == tgtType || it.type.conformsTo(tgtType) }
        val args = parameterArguments(rule) { ruleArguments[it] }
        val altSources = matchSourceVariables(m2mExecution, rule, source, ruleArguments).map { (k, v) -> Pair(k, v.alternatives) }.toMap().cartesianProduct()
        for (alt in altSources) {
            val allVars = alt.values.merge()
            if (allVars.isMatch.not()) continue
            if (isAlreadyApplied(m2mExecution, rule, allVars, args)) continue
            markApplied(m2mExecution, rule, allVars, args)
            val srcObjects = alt.entries.associate { (dr, mr) ->
                val id = rule.findOwnedDomainTemplateOrNull(dr)?.rhs?.identifier?.value ?: error("No identifier for domain '${dr.value}' in mapping '${rule.name.value}'")
                Pair(dr, mr.getValueNamed(id) ?: error("No value for '$id' in mapping '${rule.name.value}'"))
            }
            val evcForWhen = EvaluationContext.of(ruleArguments + allVars.matchedVariables)
            val whenResult = rule.when_?.let { executeWhen(m2mExecution, rule, it, evcForWhen) } ?: Pair(true, evcForWhen)
            if (whenResult.first.not()) {
                outcome.notApplicable.add(M2mCheckBinding(srcObjects, allVars.matchedVariables))
                continue
            }
            var found: TypedObject? = null
            var onlyDiff: String? = null
            // recheck5 D: a choice point of the whole transform (see checkRelationOwnInternal)
            val skip = m2mExecution.nextChoiceSkip()
            var fitting = 0
            var foundAt = -1
            for ((ci, cand) in candidates.withIndex()) {
                var cevc = if (null != tgtName) whenResult.second.child(mapOf(tgtName to cand)) else whenResult.second
                cevc = bindTargetExpressionVariablesInternal(tgtExpr, cand, cevc, getProperty)
                var diff: String? = null
                for (rw in rule.where) {
                    val (next, reason) = checkWhere(m2mExecution, rule, rw, cevc)
                    if (null == next) {
                        diff = reason
                        break
                    }
                    cevc = next
                }
                if (null == diff) diff = matchTargetExpressionInternal(tdOg, tgtExpr, cand, cevc, evaluate, getProperty)
                if (null == diff) diff = m2mExecution.uniquePairConflict(rule, srcObjects + Pair(td, cand))?.let { "the partner found is not allowed: $it" }
                if (null == diff) {
                    if (fitting < skip) {
                        fitting++
                        continue
                    }
                    found = cand
                    foundAt = ci
                    break
                } else if (1 == candidates.size) {
                    onlyDiff = diff
                }
            }
            // whether a later candidate could still fit (it matches the target expression): only then another choice is tried here
            val hasMore = foundAt >= 0 && (foundAt + 1 until candidates.size).any { i ->
                val c = candidates[i]
                quietly(tdOg) {
                    var hevc = if (null != tgtName) whenResult.second.child(mapOf(tgtName to c)) else whenResult.second
                    hevc = bindTargetExpressionVariablesInternal(tgtExpr, c, hevc, getProperty)
                    null == matchTargetExpressionInternal(tdOg, tgtExpr, c, hevc, evaluate, getProperty)
                }
            }
            m2mExecution.choiceMade(skip, hasMore, null != found)
            when (found) {
                null -> {
                    val exprText = tgtExpr.asString().replace(Regex("\\s+"), " ").trim()
                    val reason = onlyDiff?.let { "the only object in domain '${td.value}' does not match: $it" }
                        ?: "no object in domain '${td.value}' matches: $exprText"
                    outcome.notHeld.add(M2mCheckBinding(srcObjects, allVars.matchedVariables, reason))
                }

                else -> {
                    val objects = srcObjects + Pair(td, found)
                    // 'unique domain' (3), (4) on the chosen pairs of the rule (top bindings and calls together), for a mapping as for a relation
                    when (val notUnique = m2mExecution.chooseUniquePair(rule, objects)) {
                        null -> {
                            m2mExecution.addRecord(rule, objects, args)
                            outcome.held.add(M2mCheckBinding(objects, allVars.matchedVariables))
                        }

                        else -> outcome.notHeld.add(M2mCheckBinding(srcObjects, allVars.matchedVariables, "the partner found is not allowed: $notUnique"))
                    }
                }
            }
        }
    }

    /**
     * check mode, a top table: for each combination of objects of the other domains for which a row has the values of all of them
     * (compared as in a transform, MT-Q27), an object of the checked domain must equal the row's value for it.
     * A combination that no row has is not a binding of the table.
     */
    private inline fun checkTableOwnInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformTable,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ) {
        val td = m2mExecution.targetDomainRef
        val outcome = m2mExecution.checkOutcome.getOrPut(rule) { M2mTransformExecution.CheckOutcome() }
        m2mExecution.ensureRecord(rule)
        val tdOg = m2mExecution.targetAccessorMutator
        val candidates = m2mExecution.checkDomainGraphs?.get(td) ?: emptyList()
        val args = parameterArguments(rule) { ruleArguments[it] }
        val noVars = EvaluationContext.of(emptyMap())
        val srcGraphs = rule.domainRefs.filter { it != td }.associateWith { source[it] ?: emptyList() }
        for (combo in srcGraphs.cartesianProduct()) {
            val row = rule.rowValueByDomain.firstOrNull { vs ->
                combo.all { (dr, v) ->
                    val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
                    val rowExp = vs[dr]
                    null != rowExp && tableValueEqual(og, v, rowExp, evaluate(og, noVars, rowExp))
                }
            } ?: continue
            val tgtExp = row[td] ?: continue
            val expected = evaluate(tdOg, noVars, tgtExp)
            val found = candidates.firstOrNull { tableValueEqual(tdOg, it, tgtExp, expected) }
            when (found) {
                null -> outcome.notHeld.add(M2mCheckBinding(combo, emptyMap(), "no object in domain '${td.value}' equals ${valueText(tdOg, expected)}"))
                else -> {
                    val objects = combo + Pair(td, found)
                    m2mExecution.addRecord(rule, objects, args)
                    outcome.held.add(M2mCheckBinding(objects, emptyMap()))
                }
            }
        }
    }

    /**
     * check mode: for each binding of the source domains (all domains but the target, here the direction checked)
     * the relation holds if an object of the target domain matches the target template (with the same values for shared variables
     * and pivots) and every 'where' call holds. A binding whose 'when' does not hold is not applicable.
     * A binding that holds is recorded (as by a transform), so that 'related' and nested checks find it.
     */
    private inline fun checkRelationOwnInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        matchSourceVariables: (m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Map<DomainReference, TemplateMatchAlternatives>,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives,
        checkWhere: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ) {
        val tgtRef = m2mExecution.targetDomainRef
        val outcome = m2mExecution.checkOutcome.getOrPut(rule) { M2mTransformExecution.CheckOutcome() }
        // MT-Q35: a 'when' that uses a variable with no value in this direction: reported (once) and the relation is skipped
        if (m2mExecution.cannotCheck(rule)) return
        m2mExecution.ensureRecord(rule)
        val tgtTemplate = rule.findOwnedDomainTemplateOrNull(tgtRef)?.rhs ?: error("No template for domain '${tgtRef.value}' in relation '${rule.name.value}'")
        val tgtType = rule.findOwnedDomainSignatureOrNull(tgtRef)?.variable?.type ?: error("No type for domain '${tgtRef.value}' in relation '${rule.name.value}'")
        val tgtOg = m2mExecution.targetAccessorMutator
        val allCandidates = (m2mExecution.checkDomainGraphs?.get(tgtRef) ?: emptyList()).filter { it.type.conformsTo(tgtType) }
        val args = parameterArguments(rule) { ruleArguments[it] }
        // TX1 b: a property expression using a variable that another domain binds is compared after the target template is matched
        val domToListOfAlts = deferringUnbound(m2mExecution) { matchSourceVariables(m2mExecution, rule, source, ruleArguments) }
        val altSources = domToListOfAlts.map { (k, v) -> Pair(k, v.alternatives) }.toMap().cartesianProduct()
        for (alt in altSources) {
            val allVars = alt.values.merge()
            if (allVars.isMatch.not()) continue // a variable shared by domains has different values: not a binding
            if (isAlreadyApplied(m2mExecution, rule, allVars, args)) continue
            markApplied(m2mExecution, rule, allVars, args)
            val srcObjects = alt.entries.associate { (dr, mr) ->
                val id = rule.findOwnedDomainTemplateOrNull(dr)?.rhs?.identifier?.value ?: error("No identifier for domain '${dr.value}' in relation '${rule.name.value}'")
                Pair(dr, mr.getValueNamed(id) ?: error("No value for '$id' in relation '${rule.name.value}'"))
            }
            val evcForWhen = EvaluationContext.of(ruleArguments + allVars.matchedVariables)
            val whenResult = rule.when_?.let { executeWhen(m2mExecution, rule, it, evcForWhen) } ?: Pair(true, evcForWhen)
            if (whenResult.first.not()) {
                m2mExecution.evaluationTrace("when clause evaluated to false for direction '${tgtRef.value}' of relation '${rule.name.value}': not applicable.")
                outcome.notApplicable.add(M2mCheckBinding(srcObjects, allVars.matchedVariables))
                continue
            }
            // speed only: the candidates a String constructor 'val' of the template already rules out for this binding are not tried (M2mRelatedIndex)
            val candidates = (tgtTemplate as? ObjectTemplate)?.let { t ->
                M2mRelatedIndex.candidates(m2mExecution, tgtOg, t, listOf(EvaluationContext.of(allVars.matchedVariables)), allCandidates, -3)
            } ?: allCandidates
            var found: Pair<TypedObject, TemplateMatchResult>? = null
            val whereFailures = mutableMapOf<TypedObject, String>() // first failing 'where' for each candidate that matched the template
            // recheck5 D: a choice point of the whole transform: the fitting candidates (template, 'where' calls, 'unique' pairs) in order, passing over
            // as many as the choice being tried says
            val skip = m2mExecution.nextChoiceSkip()
            var fitting = 0
            var foundAt = -1
            candidateLoop@ for ((ci, cand) in candidates.withIndex()) {
                val tgtMatch = deferringUnbound(m2mExecution) { matchVariablesFromRhs(m2mExecution, EvaluationContext.of(emptyMap()), tgtOg, cand, tgtTemplate) }
                for (tm in tgtMatch.alternatives) {
                    val merged = allVars.merge(tm)
                    if (merged.isMatch.not()) continue
                    var evc: EvaluationContext = whenResult.second.child(tm.matchedVariables)
                    if (deferredHoldInternal(merged.deferred, evc, evaluate).not()) continue
                    var failure: String? = null
                    for (rw in rule.where) {
                        val (next, reason) = checkWhere(m2mExecution, rule, rw, evc)
                        if (null == next) {
                            failure = reason
                            break
                        } else {
                            evc = next
                        }
                    }
                    // 'unique domain' (3), (4): a candidate whose pair is against a marker does not fit (recheck5: one with a partner takes it first)
                    if (null == failure) failure = m2mExecution.uniquePairConflict(rule, srcObjects + Pair(tgtRef, cand))?.let { "the partner found is not allowed: $it" }
                    when (failure) {
                        null -> {
                            if (fitting < skip) {
                                fitting++
                                continue@candidateLoop
                            }
                            found = Pair(cand, merged)
                            foundAt = ci
                            break@candidateLoop
                        }

                        else -> if (whereFailures.containsKey(cand).not()) whereFailures[cand] = failure
                    }
                }
            }
            // whether a later candidate could still fit (its template matches): only then another choice is tried here
            val hasMore = foundAt >= 0 && (foundAt + 1 until candidates.size).any { i ->
                quietly(tgtOg) {
                    deferringUnbound(m2mExecution) { matchVariablesFromRhs(m2mExecution, EvaluationContext.of(emptyMap()), tgtOg, candidates[i], tgtTemplate) }.alternatives.any { tm ->
                        allVars.merge(tm).let { mg -> mg.isMatch && deferredHoldInternal(mg.deferred, whenResult.second.child(tm.matchedVariables), evaluate) }
                    }
                }
            }
            m2mExecution.choiceMade(skip, hasMore, null != found)
            when (found) {
                null -> {
                    val reason = notHeldReasonInternal(m2mExecution, rule, tgtTemplate, allCandidates, allVars, whereFailures, getProperty)
                    outcome.notHeld.add(M2mCheckBinding(srcObjects, allVars.matchedVariables, reason))
                }

                else -> {
                    val objects = srcObjects + Pair(tgtRef, found.first)
                    // 'unique domain' (3), (4) on the chosen pairs of the rule (top bindings and calls together)
                    when (val notUnique = m2mExecution.chooseUniquePair(rule, objects)) {
                        null -> {
                            m2mExecution.addRecord(rule, objects, args)
                            outcome.held.add(M2mCheckBinding(objects, found.second.matchedVariables))
                        }

                        else -> outcome.notHeld.add(M2mCheckBinding(srcObjects, allVars.matchedVariables, "the partner found is not allowed: $notUnique"))
                    }
                }
            }
        }
    }

    /** check mode (TX1 b) and transform source matching (IV1): run [block] (template matching) with property expressions over variables without a value deferred */
    private inline fun <T> deferringUnbound(m2mExecution: M2mTransformExecution, block: () -> T): T {
        val before = m2mExecution.deferUnboundTemplateExpressions
        m2mExecution.deferUnboundTemplateExpressions = true
        try {
            return block()
        } finally {
            m2mExecution.deferUnboundTemplateExpressions = before
        }
    }

    /**
     * once every domain of a relation is matched (check mode, TX1 b), or the source domains of a rule (transform, IV1),
     * each deferred property template 'p == e' holds if e, evaluated with all the variables now bound,
     * equals the property's value (as when the expression is matched directly)
     */
    private inline fun deferredHoldInternal(
        deferred: List<TemplateDeferredCheck>,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Boolean {
        for (d in deferred) {
            val value = evaluate(d.accessorMutator, evc, d.expression)
            val isMatch = M2mTransformInterpreterHelpers.referenceKeyEqualsOrNull(d.lhs, value) ?: tableValueEqual(d.accessorMutator, d.lhs, d.expression, value) // R2
            if (isMatch.not()) return false
        }
        return true
    }

    /**
     * check mode, the reason a binding does not hold (MT-Q31 a, David 2026-12-09):
     * if the relation has pivots, the partner is an object of the target domain with the same pivot values; the reason names
     * the first property of the target template that differs (source value vs partner value), or else the first 'where' that does not hold.
     * Without a partner (or without pivots): the first 'where' that does not hold for an object that matches the template, else no object matches.
     */
    private inline fun notHeldReasonInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        tgtTemplate: PropertyTemplateRhs,
        candidates: List<TypedObject>,
        binding: TemplateMatchResult,
        whereFailures: Map<TypedObject, String>,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ): String {
        val tgtRef = m2mExecution.targetDomainRef
        val og = m2mExecution.targetAccessorMutator
        val noMatch = "no object in domain '${tgtRef.value}' matches: ${tgtTemplate.asString().replace(Regex("\\s+"), " ")}"
        // property name -> variable name, for the properties of the target template that are just a variable ('p == v')
        val propVars: List<Pair<String, String>> = when (tgtTemplate) {
            is ObjectTemplate -> tgtTemplate.propertyTemplate.mapNotNull { pt ->
                val rhs = pt.rhs
                when {
                    // '&p == v' (EP73) is about a reference, not compared here
                    pt.isReference -> null
                    rhs is PropertyTemplateExpression && rhs.expression is RootExpression && !(rhs.expression as RootExpression).isNothing -> Pair(pt.propertyName.value, (rhs.expression as RootExpression).name)
                    else -> null
                }
            }

            else -> emptyList()
        }
        val pivotNames = rule.pivot.map { it.name }.map { it.value }.toSet()
        val pivotProps = propVars.filter { (_, v) -> v in pivotNames && null != binding.matchedVariables[v] }
        val partner = when {
            pivotProps.isEmpty() -> null
            else -> candidates.firstOrNull { cand ->
                pivotProps.all { (p, v) -> og.equalTo(getProperty(cand, p), binding.matchedVariables[v]!!) }
            }
        }
        return when (partner) {
            null -> candidates.firstNotNullOfOrNull { whereFailures[it] } ?: noMatch
            else -> {
                val pivotText = pivotProps.joinToString(separator = ", ") { (_, v) -> "$v = ${valueText(og, binding.matchedVariables[v]!!)}" }
                val differs = propVars.firstNotNullOfOrNull { (p, v) ->
                    val expected = binding.matchedVariables[v]
                    when {
                        v in pivotNames || null == expected -> null
                        else -> {
                            val actual = getProperty(partner, p)
                            when {
                                og.equalTo(actual, expected) -> null
                                else -> "property $p differs: ${valueText(og, expected)} vs ${valueText(og, actual)}"
                            }
                        }
                    }
                }
                val what = differs ?: whereFailures[partner] ?: "it does not match: ${tgtTemplate.asString().replace(Regex("\\s+"), " ")}"
                "partner found by pivot $pivotText but $what"
            }
        }
    }

    /** the domain a mapping creates: the one with a target expression */
    private fun mappingTarget(rule: M2MTransformMapping): Pair<DomainReference, Expression>? =
        rule.domainAssignment.firstOrNull()?.let { Pair(it.domainRef, it.expression) }

    /**
     * check mode: a variable that the target expression of a mapping gives as the whole value of a constructor argument or property
     * ('p := v', also in nested constructor expressions) and that has no value yet gets the value of that property of the checked
     * object 'cand' (a target expression that is only such a variable gets 'cand' itself), so that the mapping's 'where' calls can use it (e.g. 'elements := els' with 'map all C { m := els }').
     * When enforcing, such a variable gets its value from the 'where' calls; in check mode the object already exists.
     */
    private inline fun bindTargetExpressionVariablesInternal(
        tgtExpr: Expression,
        cand: TypedObject,
        evc: EvaluationContext,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ): EvaluationContext {
        val bind = mutableMapOf<String, TypedObject>()
        // the whole target expression is a variable with no value yet (e.g. 'domain ed cs: List<Child> := xs'): it is the checked object
        if (tgtExpr is RootExpression && !tgtExpr.isNothing && !tgtExpr.isSelf && null == evc.getOrInParent(tgtExpr.name)) {
            return evc.child(mapOf(tgtExpr.name to cand))
        }
        // without recursion (inline): a work list of (expression, object)
        val work = ArrayDeque<Pair<Expression, TypedObject>>()
        work.add(Pair(tgtExpr, cand))
        while (work.isNotEmpty()) {
            val (ex, obj) = work.removeFirst()
            if (ex !is CreateObjectExpression) continue
            (ex.constructorArguments + ex.propertyAssignments).forEach { a ->
                val rhs = a.rhs
                when {
                    rhs is RootExpression && !rhs.isNothing && !rhs.isSelf && null == evc.getOrInParent(rhs.name) && !bind.containsKey(rhs.name) ->
                        bind[rhs.name] = getProperty(obj, a.variable.name)

                    rhs is CreateObjectExpression -> work.add(Pair(rhs, getProperty(obj, a.variable.name)))
                }
            }
        }
        return if (bind.isEmpty()) evc else evc.child(bind)
    }

    /**
     * check mode: does object 'cand' match the target expression 'tgtExpr' of a mapping; null if it does, else the first difference.
     * For a constructor expression, the object has the type, and each constructor argument and each property set in the block is
     * equal to the object's property (nested constructor expressions are matched the same way); any other expression is compared
     * with the object by the object graph's equality.
     */
    private inline fun matchTargetExpressionInternal(
        og: ObjectGraphAccessorMutator,
        tgtExpr: Expression,
        cand: TypedObject,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ): String? {
        // without recursion (inline): a work list of (expression, object, path)
        val work = ArrayDeque<Triple<Expression, TypedObject, String>>()
        work.add(Triple(tgtExpr, cand, ""))
        var diff: String? = null
        while (work.isNotEmpty() && null == diff) {
            val (ex, obj, path) = work.removeFirst()
            when (ex) {
                is CreateObjectExpression -> {
                    val typeName = obj.type.qualifiedTypeName
                    val pqn = ex.possiblyQualifiedTypeName
                    val sameType = typeName.parts.last() == pqn.simpleName && (pqn is SimpleName || typeName == pqn)
                    when {
                        og.isNothing(obj) -> diff = "${path.ifEmpty { "the object" }} has no value, expected a '${pqn.value}'"
                        sameType.not() -> diff = "${path.ifEmpty { "the object" }} is a '${typeName.value}', expected a '${pqn.value}'"
                        else -> (ex.constructorArguments + ex.propertyAssignments).forEach { a ->
                            val p = a.variable.name
                            work.add(Triple(a.rhs, getProperty(obj, p), if (path.isEmpty()) p else "$path.$p"))
                        }
                    }
                }

                else -> {
                    val expected = evaluate(og, evc, ex)
                    if (og.equalTo(obj, expected).not()) {
                        diff = "property ${path.ifEmpty { "value" }} differs: ${valueText(og, expected)} vs ${valueText(og, obj)}"
                    }
                }
            }
        }
        return diff
    }

    /**
     * check mode, a call of a mapping (MT-Q30 a, David 2026-12-09) from a 'where' or a 'when' ('mapped'): checked like a relation, nothing is created.
     * The arguments of the mapping's source domains must match its source templates, its 'when' must hold and its 'where' calls must hold;
     * then the object given for its target domain must match the target expression (see matchTargetExpressionInternal).
     * If the argument for the target domain is a variable with no value, the objects given for that domain are tried, and the
     * variable is bound to the first that matches.
     */
    private inline fun checkMappingCallInternal(
        m2mExecution: M2mTransformExecution,
        call: RuleCall,
        callText: String,
        rule: M2MTransformMapping,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>,
        checkWhere: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ): Pair<EvaluationContext?, String?> {
        val (td, tgtExpr) = mappingTarget(rule)
            ?: return Pair(null, "$callText does not hold: mapping '${rule.name.value}' has no target expression")
        val tdOg = m2mExecution.domainAccessorMutator[td] ?: error("ObjectGraph not found for domain '${td.value}'")
        // source domains
        var matched = TemplateMatchResult.EMPTY()
        // A13: the call's rule arguments are bound when the source templates are matched
        val ruleArgs = call.ruleArgumentByName.entries.associate { Pair(it.key.value, evaluate(tdOg, evc, it.value)) }
        for ((dr, tmpl) in rule.domainTemplateByDomain) {
            if (dr == td) continue
            val argExpr = call.domainArgumentByDomain[dr] ?: return Pair(null, "$callText does not hold: no argument for domain '${dr.value}'")
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            val arg = evaluate(og, evc, argExpr)
            if (og.isNothing(arg)) return Pair(null, "$callText does not hold: the argument for domain '${dr.value}' has no value")
            val m = matchVariablesFromRhs(m2mExecution, EvaluationContext.of(ruleArgs), og, arg, tmpl)
            matched = m.alternatives.map { matched.merge(it) }.firstOrNull { it.isMatch }
                ?: return Pair(null, "$callText does not hold: the argument for domain '${dr.value}' does not match: ${tmpl.asString().replace(Regex("\\s+"), " ")}")
        }
        var mevc = EvaluationContext.of(ruleArgs + matched.matchedVariables)
        rule.when_?.let { w ->
            val (ok, after) = executeWhen(m2mExecution, rule, w, mevc)
            if (ok.not()) return when (call) {
                // as QVT (MT-Q34): from a 'where', the 'when' is a precondition, the call holds trivially (enforcing creates nothing)
                is RuleWhereCallMapping -> Pair(evc, null)
                else -> Pair(null, "$callText does not hold: the 'when' of mapping '${rule.name.value}' does not hold")
            }
            mevc = after
        }
        // target
        val tgtType = rule.findOwnedDomainSignatureOrNull(td)?.variable?.type
        val tgtName = rule.findOwnedDomainSignatureOrNull(td)?.variable?.name?.value
        val tgtArg = call.domainArgumentByDomain[td]
        val bound = tgtArg?.let { evaluate(tdOg, evc, it) }?.takeIf { tdOg.isNothing(it).not() }
        val candidates = when (bound) {
            null -> m2mExecution.checkDomainGraphs?.get(td) ?: emptyList()
            else -> listOf(bound)
        }
        var firstDiff: String? = null
        // recheck5 D: a choice point of the whole transform (see checkRelationOwnInternal); 'unique domain' (3), (4) as for a relation
        val skip = m2mExecution.nextChoiceSkip()
        var fitting = 0
        val srcPair = rule.domainSignature.filter { it.domainRef != td }.mapNotNull { sig -> matched.matchedVariables[sig.variable.name.value]?.let { Pair(sig.domainRef, it) } }.toMap()
        for ((ci, cand) in candidates.withIndex()) {
            if (null != tgtType && cand.type.conformsTo(tgtType).not()) {
                if (null == firstDiff) firstDiff = "the object is not a '${tgtType.qualifiedTypeName.value}'"
                continue
            }
            // the mapping's 'where' calls, with its target variable bound to the candidate (a call may use the target)
            var cevc = if (null != tgtName) mevc.child(mapOf(tgtName to cand)) else mevc
            cevc = bindTargetExpressionVariablesInternal(tgtExpr, cand, cevc, getProperty)
            var diff: String? = null
            for (rw in rule.where) {
                val (next, reason) = checkWhere(m2mExecution, rule, rw, cevc)
                if (null == next) {
                    diff = reason
                    break
                }
                cevc = next
            }
            if (null == diff) diff = matchTargetExpressionInternal(tdOg, tgtExpr, cand, cevc, evaluate, getProperty)
            val pair = srcPair + Pair(td, cand)
            if (null == diff && pair.size == rule.domainSignature.size) diff = m2mExecution.uniquePairConflict(rule, pair)?.let { "the partner found is not allowed: $it" }
            if (null == diff && fitting < skip) {
                fitting++
                continue
            }
            when (diff) {
                null -> {
                    // whether a later candidate could still fit (its type and the target expression): only then another choice is tried here
                    val hasMore = (ci + 1 until candidates.size).any { i ->
                        val c = candidates[i]
                        (null == tgtType || c.type.conformsTo(tgtType)) && quietly(tdOg) {
                            var hevc = if (null != tgtName) mevc.child(mapOf(tgtName to c)) else mevc
                            hevc = bindTargetExpressionVariablesInternal(tgtExpr, c, hevc, getProperty)
                            null == matchTargetExpressionInternal(tdOg, tgtExpr, c, hevc, evaluate, getProperty)
                        }
                    }
                    m2mExecution.choiceMade(skip, hasMore, true)
                    if (pair.size == rule.domainSignature.size) m2mExecution.chooseUniquePair(rule, pair)
                    m2mExecution.chooseCheckPair(rule, srcPair, cand)
                    val out = when {
                        null == bound && tgtArg is RootExpression && "\$something" != tgtArg.name -> evc.child(mapOf(tgtArg.name to cand))
                        else -> evc
                    }
                    return Pair(out, null)
                }

                else -> if (null == firstDiff) firstDiff = diff
            }
        }
        m2mExecution.choiceMade(skip, false, false)
        return Pair(null, "$callText does not hold: ${firstDiff ?: "no object in domain '${td.value}'"}")
    }

    /**
     * check mode, a call of a table: holds if a row of the table has, for each domain, the value of the argument
     * (compared as rows are in a transform, MT-Q27); an argument that is a variable with no value is bound to the row's value.
     */
    private inline fun checkTableCallInternal(
        m2mExecution: M2mTransformExecution,
        call: RuleCall,
        callText: String,
        rule: M2MTransformTable,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Pair<EvaluationContext?, String?> {
        val args = call.domainArgumentByDomain.entries.associate { (dr, ex) ->
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            val v = evaluate(og, evc, ex)
            Pair(dr, if (og.isNothing(v)) null else v)
        }
        // C18a (David 28 Dec 2026): the first row (in written order) that has the source values is the one enforcing uses,
        // so the call holds only if that row also has the value of the checked domain
        val tgt = m2mExecution.targetDomainRef
        val firstSourceRow = rule.rowValueByDomain.firstOrNull { row ->
            call.domainArgumentByDomain.all { (dr, _) ->
                val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
                val rowExp = row[dr]
                val arg = args[dr]
                when {
                    dr == tgt -> true
                    null == rowExp || null == arg -> false
                    else -> tableValueEqual(og, arg, rowExp, evaluate(og, EvaluationContext.of(emptyMap()), rowExp))
                }
            }
        }
        for (row in listOfNotNull(firstSourceRow)) {
            val toBind = mutableMapOf<String, TypedObject>()
            val rowMatches = call.domainArgumentByDomain.all { (dr, ex) ->
                val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
                val rowExp = row[dr]
                val rowValue = rowExp?.let { evaluate(og, EvaluationContext.of(emptyMap()), it) }
                val arg = args[dr]
                when {
                    null == rowValue -> false
                    null == arg && ex is RootExpression -> {
                        toBind[ex.name] = rowValue
                        true
                    }

                    null == arg -> false
                    else -> tableValueEqual(og, arg, rowExp, rowValue)
                }
            }
            if (rowMatches) return Pair(if (toBind.isEmpty()) evc else evc.child(toBind), null)
        }
        val argText = args.entries.joinToString { (dr, v) ->
            val og = m2mExecution.domainAccessorMutator[dr]!!
            "${dr.value} = ${v?.let { valueText(og, it) } ?: "\$nothing"}"
        }
        return when (firstSourceRow) {
            null -> Pair(null, "$callText does not hold: no row of table '${rule.name.value}' has $argText")
            else -> Pair(null, "$callText does not hold: the first row of table '${rule.name.value}' with the source values does not have $argText")
        }
    }

    /**
     * check mode, 'relate all' / 'map all' / 'mapped all' (MT-Q33, David 2026-12-09): every argument is a collection.
     * The collection given for the checked domain (or, if the call has no argument for it, the last one) is the target, the others
     * are the sources: their elements are taken element by element (element i of each), so they must have the same size.
     * In a 'where' ('relate all' / 'map all'), as enforcing does, the source elements for which the rule's 'when' does not hold are
     * skipped (MT-Q34, David 2026-12-19); in a 'when' ('related all' / 'mapped all') every element must hold.
     * The remaining source elements are related to the target elements by a set of pairs (David 30 Dec 2026, see [M2mCollectionPairs]):
     * each has a partner, in source order for a List or OrderedSet, several may share one unless the called rule's source domain is 'unique'
     * or the partners are values in a List or Bag (DP71a); further target elements are allowed with the deletion switch off, with it on
     * every target element that matches the called rule's pattern must be related.
     */
    private inline fun checkForAllCallInternal(
        m2mExecution: M2mTransformExecution,
        call: RuleCall,
        callText: String,
        rule: M2mTransformRule,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        sourceApplicability: (m2mExecution: M2mTransformExecution, call: RuleCall, rule: M2mTransformRule, tgt: DomainReference, evc: EvaluationContext) -> SourceApplies,
        checkOne: (m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>
    ): Pair<EvaluationContext?, String?> {
        val tgt = m2mExecution.targetDomainRef.takeIf { call.domainArgumentByDomain.containsKey(it) } ?: call.domainArgumentByDomain.keys.last()
        // R3d (David 28 Dec 2026): 'all[min..max]' / 'opt'; with max <= 1 a domain value may be a single (nullable) value, \$nothing is no element
        val bounds = (call as? RuleWhereForAll)?.bounds ?: CallBoundsDefault.ANY
        val elements = mutableMapOf<DomainReference, List<TypedObject>>()
        var tgtOrdered = true
        var tgtValuesNotShared = false
        var tgtCollection: TypedObject? = null
        for ((dr, ex) in call.domainArgumentByDomain) {
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            val v = evaluate(og, evc, ex)
            val l = mutableListOf<TypedObject>()
            when {
                bounds.atMostOne && og.isNothing(v) -> Unit
                // C2a: a source collection that is \$nothing has no elements (as when enforcing, FR1)
                og.isNothing(v) -> Unit
                v.type.isCollection -> og.forEachIndexed(v) { _, el -> l.add(el) }
                bounds.atMostOne -> l.add(v)
                else -> {
                    m2mExecution.errorIssue("In $callText, the argument for domain '${dr.value}' must be a collection.")
                    return Pair(null, "$callText does not hold: the argument for domain '${dr.value}' is not a collection")
                }
            }
            elements[dr] = l
            if (dr == tgt && v.type.isCollection) {
                tgtOrdered = v.type.resolvedDefinitionOrNull?.let { it.conformsTo(StdLibDefault.List) || it.conformsTo(StdLibDefault.OrderedSet) } ?: false
                tgtCollection = v
                // DP71a: values in a List or Bag are never shared
                val kind = v.type.resolvedDefinitionOrNull
                val setKind = null != kind && (kind.conformsTo(StdLibDefault.Set) || kind.conformsTo(StdLibDefault.OrderedSet))
                tgtValuesNotShared = setKind.not() && (v.type.typeArguments.firstOrNull()?.type?.let { isValueType(it) } ?: false)
            }
        }
        val sourceRefs = elements.keys.filter { it != tgt }
        val nSource = sourceRefs.firstOrNull()?.let { elements[it]!!.size } ?: elements[tgt]!!.size
        if (sourceRefs.any { elements[it]!!.size != nSource }) {
            return Pair(null, "$callText does not hold: the collections have different sizes (${elements.entries.joinToString { "${it.key.value}: ${it.value.size}" }})")
        }
        val names = call.domainArgumentByDomain.keys.associateWith { "\$all\$${it.value}" }
        val elementCall = ForAllElementCall(call.ruleName, call.ruleArgument, names.map { DomainAssignmentDefault(it.key, RootExpressionDefault(it.value)) }, rule)
        // the indexes of the source elements that are related
        val skipNotApplicable = sourceRefs.isNotEmpty() && (call is RuleWhereCallRelationForAll || call is RuleWhereCallMappingForAll)
        val related = (0 until nSource).filter { i ->
            skipNotApplicable.not() || when (sourceApplicability(m2mExecution, elementCall, rule, tgt, evc.child(sourceRefs.associate { Pair(names[it]!!, elements[it]!![i]) }))) {
                SourceApplies.APPLIES -> true
                SourceApplies.WHEN_FALSE -> false
                SourceApplies.NOT_MATCHING -> {
                    // C2a: skipped, with the same warning as when enforcing
                    m2mExecution.warnSourceNotMatched(rule, sourceRefs.associateWith { listOf(elements[it]!![i]) })
                    false
                }
            }
        }
        val n = related.size
        // R3d with C2a: the bounds count the elements that are related (not those skipped)
        if (bounds.allows(n).not()) {
            return Pair(null, "$callText does not hold: $n element(s) are related, the call allows ${bounds.min} to ${bounds.max ?: "*"}")
        }
        // Collection calls by pairs (MT-Q33 as changed by the deletion switch, 'unique domain' and DP71a, David 30 Dec 2026), see M2mCollectionPairs
        val targets = elements[tgt]!!
        val tgtOg = m2mExecution.domainAccessorMutator[tgt] ?: error("ObjectGraph not found for domain '${tgt.value}'")
        val marked = withExtendedRules(m2mExecution, rule).flatMap { r -> r.domainSignature.filter { it.isUnique } }
        val uniqueSource = marked.any { it.domainRef != tgt }
        val uniqueTarget = marked.any { it.domainRef == tgt }
        var firstReason: String? = null
        // pairs that cannot hold by a cheap test are not checked one by one; the reason of the first pair that does not hold is then found only if needed
        val mayHold = pairPrefilter(m2mExecution, rule, tgt, sourceRefs, elements, related)
        var firstReasonUnknown = false
        val srcOgs = sourceRefs.map { dr -> Pair(dr, m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")) }
        val sameSource = { k1: Int, k2: Int -> srcOgs.all { (dr, og) -> sameObject(og, elements[dr]!![related[k1]], elements[dr]!![related[k2]]) } }
        val sameTarget = { j1: Int, j2: Int -> sameObject(tgtOg, targets[j1], targets[j2]) }
        // the elements are only tried here (the pairs chosen before this call count, what is tried is not chosen); the pairs are chosen below
        val pairs: List<Pair<Int, Int>>? = if ((uniqueSource || uniqueTarget) && m2mExecution.deleteUnmatched.not()) {
            // enforce's choice of P (David 31 Dec 2026, 16:56 CET), check's choice for the whole transform (recheck4 A1, recheck5 D): with a 'unique'
            // marker the pairs chosen here decide what other calls may take, so the sets P are a choice point (in order, source element 0 first)
            val compat = Array(n) { BooleanArray(targets.size) }
            m2mExecution.probe {
                for (k in 0 until n) for (j in targets.indices) {
                    // a pair that cannot hold is not checked (its reason is found below if it is needed)
                    if (null != mayHold && mayHold(k, j).not()) {
                        if (null == firstReason) firstReasonUnknown = true
                        continue
                    }
                    val (after, reason) = checkOne(m2mExecution, elementCall, callText, rule, evc.child(forAllElementValues(names, elements, tgt, related[k], j)))
                    compat[k][j] = null != after
                    if (null == after && null == firstReason) firstReason = reason
                }
            }
            val allowed = Array(n) { k ->
                BooleanArray(targets.size) { j -> compat[k][j] && null == m2mExecution.uniquePairConflict(rule, sourceRefs.associateWith { elements[it]!![related[k]] } + Pair(tgt, targets[j])) }
            }
            val skip = m2mExecution.nextChoiceSkip()
            when (val all = M2mCollectionPairs.enumerate(n, targets.size, tgtOrdered, uniqueSource, uniqueTarget, tgtValuesNotShared, { k, j -> compat[k][j] }, { k, j -> allowed[k][j] }, sameSource, sameTarget, skip + 2)) {
                // too many steps: the one P of the pairs below, as before (no choice point)
                null -> M2mCollectionPairs.pairs(
                    n, targets.size, tgtOrdered, uniqueSource, uniqueTarget, false, tgtValuesNotShared,
                    compatible = { k, j -> compat[k][j] }, matching = { true }, sameSource = sameSource, sameTarget = sameTarget
                )

                else -> all.getOrNull(skip).also { m2mExecution.choiceMade(skip, all.size > skip + 1, null != it) }
            }
        } else if (tgtOrdered && m2mExecution.deleteUnmatched.not()) {
            // switch off, ordered: each source element takes the first target element after the previous partner (at it, if it may be shared)
            // that the rule holds for; taking the first is never worse, and the rule is checked at most once per target element
            val strict = uniqueSource || tgtValuesNotShared
            val found = mutableListOf<Pair<Int, Int>>()
            var j = 0
            m2mExecution.probe {
                for (k in 0 until n) {
                    var partner = -1
                    while (j < targets.size) {
                        val (after, reason) = checkOne(m2mExecution, elementCall, callText, rule, evc.child(forAllElementValues(names, elements, tgt, related[k], j)))
                        if (null != after) {
                            partner = j
                            break
                        }
                        if (null == firstReason) firstReason = reason
                        j++
                    }
                    if (partner < 0) break
                    found.add(Pair(k, partner))
                    if (strict) j++
                }
            }
            found.takeIf { it.size == n && M2mCollectionPairs.holdsForObjects(it, uniqueSource, uniqueTarget, sameSource, sameTarget) }
        } else {
            val compat = Array(n) { BooleanArray(targets.size) }
            m2mExecution.probe {
                for (k in 0 until n) for (j in targets.indices) {
                    // a pair that cannot hold is not checked (its reason is found below if it is needed)
                    if (null != mayHold && mayHold(k, j).not()) {
                        if (null == firstReason) firstReasonUnknown = true
                        continue
                    }
                    val (after, reason) = checkOne(m2mExecution, elementCall, callText, rule, evc.child(forAllElementValues(names, elements, tgt, related[k], j)))
                    compat[k][j] = null != after
                    if (null == after && null == firstReason) firstReason = reason
                }
            }
            val matching = { j: Int -> targetMatchesCalledRule(m2mExecution, rule, tgt, tgtOg, targets[j]) }
            M2mCollectionPairs.pairs(
                n, targets.size, tgtOrdered, uniqueSource, uniqueTarget, false, tgtValuesNotShared,
                compatible = { k, j -> compat[k][j] }, matching = matching, sameSource = sameSource, sameTarget = sameTarget
            )?.also { p ->
                // the deletion switch on (J2, recheck3 E2): what the completion leaves in no pair is an extra of this collection, judged at the end
                if (m2mExecution.deleteUnmatched) {
                    M2mCollectionPairs.extras(p, n, targets.size, tgtOrdered, uniqueSource, uniqueTarget, tgtValuesNotShared, { k, j -> compat[k][j] }, matching, sameSource, sameTarget)
                        .forEach { j -> m2mExecution.checkExtraCandidates.add(M2mTransformExecution.ExtraCandidate(tgtCollection, j, targets[j])) }
                }
            }
        }
        // enforce's choice of P (i), (ii) (David 31 Dec 2026, 16:56 CET): the pairs chosen here, for enforce to prefer
        pairs?.forEach { (k, j) -> m2mExecution.chooseCheckPair(rule, sourceRefs.associateWith { elements[it]!![related[k]] }, targets[j]) }
        // 'unique domain' (3), (4) over all the chosen pairs of the called rule, with those of its other calls and top bindings
        if (null != pairs && (uniqueSource || uniqueTarget || rule.domainSignature.isEmpty().not())) {
            for ((k, j) in pairs) {
                val mapping = sourceRefs.associateWith { elements[it]!![related[k]] } + Pair(tgt, targets[j])
                val notUnique = m2mExecution.chooseUniquePair(rule, mapping)
                if (null != notUnique) return Pair(null, "$callText does not hold: element ${related[k]} $notUnique")
            }
        }
        if (null == pairs && firstReasonUnknown) {
            firstReason = m2mExecution.probe {
                var r: String? = null
                loop@ for (k in 0 until n) for (j in targets.indices) {
                    val (after, reason) = checkOne(m2mExecution, elementCall, callText, rule, evc.child(forAllElementValues(names, elements, tgt, related[k], j)))
                    if (null == after) {
                        r = reason
                        break@loop
                    }
                }
                r
            }
        }
        if (null == pairs) {
            val sizes = elements.entries.joinToString { "${it.key.value}: ${it.value.size}" }
            val skipped = nSource - n
            val skippedText = if (skipped > 0) ", $skipped source element(s) skipped as '${rule.name.value}' does not apply to them" else ""
            val how = buildList {
                if (tgtOrdered) add("in source order")
                if (uniqueSource) add("no target element for two source elements ('unique' source domain)")
                if (uniqueTarget) add("one target element for each source element ('unique' target domain)")
                if (tgtValuesNotShared) add("a place of its own for each source element (values)")
                if (m2mExecution.deleteUnmatched) add("every matching target element related (deletion switch on)")
            }.let { if (it.isEmpty()) "" else " (${it.joinToString("; ")})" }
            return Pair(null, "$callText does not hold: the elements cannot be related$how ($sizes$skippedText)${firstReason?.let { "; e.g. $it" } ?: ""}")
        }
        return Pair(evc, null)
    }

    /**
     * MT-Q34 (as QVT) and C2a (David 28 Dec 2026): how 'rule' applies to the values the call gives for its source domains (every domain but 'tgt',
     * for a mapping every domain but its own target): NOT_MATCHING if the values do not match the source templates (the element is skipped,
     * with a warning, in check and enforce), WHEN_FALSE if they match but the 'when' holds for no match, else APPLIES.
     * For an abstract rule: APPLIES if a rule that extends it applies to the source values (as enforcing chooses one), else WHEN_FALSE.
     */
    private inline fun sourceApplicabilityInternal(
        m2mExecution: M2mTransformExecution,
        call: RuleCall,
        rule: M2mTransformRule,
        tgt: DomainReference,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>,
        evaluateWhen: Boolean = true
    ): SourceApplies {
        // an abstract rule: as enforcing, an element is related only if a rule that extends it applies (see checkWithOverridesInternal)
        if (rule is M2mTransformAbstractRule) {
            val anyApplies = m2mExecution.targetTransform.allRule.any { r ->
                r !is M2mTransformAbstractRule && r !== rule && r.extendsRule(rule) { m2mExecution.ruleNamed(it) }
                        && subruleAppliesToCallInternal(m2mExecution, call, r, evc, evaluate, matchVariablesFromRhs, executeWhen)
            }
            return if (anyApplies) SourceApplies.APPLIES else SourceApplies.WHEN_FALSE
        }
        if (rule !is M2mTransformPatternRule) return SourceApplies.APPLIES // a table has no templates and no 'when'
        val ruleTgt = when (rule) {
            is M2MTransformMapping -> mappingTarget(rule)?.first ?: tgt
            else -> tgt
        }
        // A13: the call's rule arguments are bound when the source templates are matched
        val ruleArgs = call.ruleArgumentByName.entries.associate { Pair(it.key.value, evaluate(m2mExecution.targetAccessorMutator, evc, it.value)) }
        var alts = listOf(TemplateMatchResult.EMPTY())
        val params = mutableMapOf<String, TypedObject>()
        for ((dr, tmpl) in rule.domainTemplateByDomain) {
            if (dr == ruleTgt) continue
            val argExpr = call.domainArgumentByDomain[dr] ?: continue
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            val arg = evaluate(og, evc, argExpr)
            if (og.isNothing(arg)) return SourceApplies.NOT_MATCHING
            rule.findOwnedDomainSignatureOrNull(dr)?.variable?.name?.value?.let { params[it] = arg }
            val m = deferringUnbound(m2mExecution) { matchVariablesFromRhs(m2mExecution, EvaluationContext.of(ruleArgs), og, arg, tmpl) }
            alts = alts.flatMap { a -> m.alternatives.map { a.merge(it) } }.filter { it.isMatch }
            if (alts.isEmpty()) return SourceApplies.NOT_MATCHING
        }
        alts = alts.filter { deferredHoldWhereBound(it, evaluate) }
        if (alts.isEmpty()) return SourceApplies.NOT_MATCHING
        if (evaluateWhen.not()) return SourceApplies.APPLIES // only the templates are asked about
        val w = rule.when_ ?: return SourceApplies.APPLIES
        val holds = alts.any { executeWhen(m2mExecution, rule, w, EvaluationContext.of(ruleArgs + params + it.matchedVariables)).first }
        return if (holds) SourceApplies.APPLIES else SourceApplies.WHEN_FALSE
    }

    /**
     * check mode, a single call of an abstract rule (with 'relate' or 'map'): as enforcing does (executeRuleWithOverridesInternal),
     * the most specific rule that extends it and applies to the call's source values is chosen, and the call holds if the call of that rule holds.
     * If no rule that extends it applies, the call holds trivially (enforcing applies nothing, as for a 'when' that does not hold, MT-Q34);
     * if more than one applies and none of them extends the others, that is an error issue (as when enforcing) and the call does not hold.
     */
    private inline fun checkWithOverridesInternal(
        m2mExecution: M2mTransformExecution,
        call: RuleCall,
        callText: String,
        rule: M2mTransformRule,
        evc: EvaluationContext,
        subruleApplies: (m2mExecution: M2mTransformExecution, call: RuleCall, rule: M2mTransformRule, evc: EvaluationContext) -> Boolean,
        checkOne: (m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>,
        checkSelf: (m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>
    ): Pair<EvaluationContext?, String?> {
        val overriding = m2mExecution.targetTransform.allRule.filter { r -> r !is M2mTransformAbstractRule && r !== rule && r.extendsRule(rule) { m2mExecution.ruleNamed(it) } }
        val applying = overriding.filter { subruleApplies(m2mExecution, call, it, evc) }
        val mostSpecific = applying.filter { r -> applying.none { o -> o !== r && o.extendsRule(r) { m2mExecution.ruleNamed(it) } } }
        return when {
            // A10: a rule that is not abstract is checked itself when no rule that extends it applies, as enforcing applies it
            mostSpecific.isEmpty() && rule !is M2mTransformAbstractRule -> checkSelf(m2mExecution, call, callText, rule, evc)

            mostSpecific.isEmpty() -> {
                m2mExecution.evaluationTrace("no rule that extends abstract rule '${rule.name.value}' applies towards '${m2mExecution.targetDomainRef.value}': the call holds trivially.")
                Pair(evc, null)
            }

            mostSpecific.size > 1 -> {
                m2mExecution.errorIssue(
                    "More than one rule that extends '${rule.name.value}' applies to the same source, and none of them extends the others: ${mostSpecific.joinToString { "'${it.name.value}'" }}."
                )
                Pair(null, "$callText does not hold: more than one rule that extends '${rule.name.value}' applies (${mostSpecific.joinToString { "'${it.name.value}'" }})")
            }

            else -> {
                val sr = mostSpecific.first()
                val (after, reason) = checkOne(m2mExecution, call, callText, sr, evc)
                when (after) {
                    null -> Pair(null, "$callText does not hold by rule '${sr.name.value}': $reason")
                    else -> Pair(after, null)
                }
            }
        }
    }

    /**
     * check mode: whether 'rule' (a rule that extends the abstract rule a call names) applies to the call, towards the checked domain
     * (as ruleAppliesInternal when enforcing): a mapping only if it maps towards the checked domain; the call's arguments for the
     * source domains (all but the checked domain) have values that match the rule's source templates; and its 'when' holds.
     * A table (or other rule kind) is never chosen, as when enforcing.
     */
    private inline fun subruleAppliesToCallInternal(
        m2mExecution: M2mTransformExecution,
        call: RuleCall,
        rule: M2mTransformRule,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>
    ): Boolean {
        val tgt = m2mExecution.targetDomainRef
        when {
            rule is M2MTransformMapping && null == rule.findOwnedDomainAssignmentOrNull(tgt) -> return false
            rule !is M2mTransformPatternRule -> return false
        }
        rule as M2mTransformPatternRule
        var alts = listOf(TemplateMatchResult.EMPTY())
        val params = mutableMapOf<String, TypedObject>()
        // A13: the call's rule arguments are bound when the source templates are matched
        val ruleArgs = call.ruleArgumentByName.entries.associate { Pair(it.key.value, evaluate(m2mExecution.targetAccessorMutator, evc, it.value)) }
        for ((dr, tmpl) in rule.domainTemplateByDomain) {
            if (dr == tgt) continue
            val argExpr = call.domainArgumentByDomain[dr] ?: continue
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            val arg = evaluate(og, evc, argExpr)
            if (og.isNothing(arg)) return false
            rule.findOwnedDomainSignatureOrNull(dr)?.variable?.name?.value?.let { params[it] = arg }
            // an expression over a variable that another property binds (e.g. n == 'p_' + m with k == m) is compared once all are matched
            val m = deferringUnbound(m2mExecution) { matchVariablesFromRhs(m2mExecution, EvaluationContext.of(ruleArgs), og, arg, tmpl) }
            alts = alts.flatMap { a -> m.alternatives.map { a.merge(it) } }.filter { it.isMatch }
            if (alts.isEmpty()) return false
        }
        alts = alts.filter { deferredHoldWhereBound(it, evaluate) }
        if (alts.isEmpty()) return false
        val w = rule.when_ ?: return true
        return alts.any { executeWhen(m2mExecution, rule, w, EvaluationContext.of(ruleArgs + params + it.matchedVariables)).first }
    }


    /**
     * A cheap necessary condition for [rule] to hold between source element k and target element j of a collection call, so that the pairs that
     * cannot hold are not checked one by one (checking every source element against every target element made a second run quadratic and slow):
     * where the target template has, at its top level, 'p == v' and the source template binds the variable v at its top level by 'q == v' (neither
     * marked '&'), the rule can hold only if target j's p equals source k's q. Only a String, Boolean or whole number is compared, and only with a value
     * of the same kind; anything else ($nothing, other values) may hold and is checked. Null (check every pair) for a rule that is not a relation or
     * mapping with one source domain, or that another rule extends (it may be applied instead, with other templates).
     */
    private fun pairPrefilter(
        m2mExecution: M2mTransformExecution, rule: M2mTransformRule, tgt: DomainReference, sourceRefs: List<DomainReference>,
        elements: Map<DomainReference, List<TypedObject>>, related: List<Int>
    ): ((k: Int, j: Int) -> Boolean)? {
        if (rule !is M2mTransformPatternRule || rule is M2mTransformAbstractRule || sourceRefs.size != 1) return null
        if (m2mExecution.targetTransform.allRule.any { r -> r !== rule && r.extendsRule(rule) { m2mExecution.ruleNamed(it) } }) return null
        val src = sourceRefs[0]
        val tgtTpl = rule.findOwnedDomainTemplateOrNull(tgt)?.rhs as? ObjectTemplate ?: return null
        val srcTpl = rule.findOwnedDomainTemplateOrNull(src)?.rhs as? ObjectTemplate ?: return null
        fun varOf(pt: net.akehurst.language.m2mTransform.api.PropertyTemplate): String? =
            if (pt.isReference) null else ((pt.rhs as? net.akehurst.language.m2mTransform.api.PropertyTemplateExpression)?.expression as? RootExpression)?.takeIf { it.asReference.not() && it.isNothing.not() }?.name
        val pq = tgtTpl.propertyTemplate.firstNotNullOfOrNull { tp ->
            val v = varOf(tp) ?: return@firstNotNullOfOrNull null
            srcTpl.propertyTemplate.firstOrNull { sp -> varOf(sp) == v }?.let { sp -> Pair(tp.propertyName.value, sp.propertyName.value) }
        } ?: return null
        val srcOg = m2mExecution.domainAccessorMutator[src] ?: return null
        val tgtOg = m2mExecution.domainAccessorMutator[tgt] ?: return null
        // the kind ('S', 'B', 'I') and the value of a simple value, else null
        fun keyOf(og: ObjectGraphAccessorMutator, obj: TypedObject, property: String): Pair<Char, Any>? {
            if (og.isNothing(obj) || obj.type.isCollection) return null
            val v = quietly(og) { og.getProperty(obj, property) }
            if (og.isNothing(v) || v.type.isCollection) return null
            return when (val u = og.untyped(v).let { (it as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: it }) {
                is String -> Pair('S', u)
                is Boolean -> Pair('B', u)
                is Long -> Pair('I', u)
                is Int -> Pair('I', u.toLong())
                is Short -> Pair('I', u.toLong())
                is Byte -> Pair('I', u.toLong())
                else -> null
            }
        }
        val tgtKeys = elements[tgt]!!.map { keyOf(tgtOg, it, pq.first) }
        val srcKeys = related.map { i -> keyOf(srcOg, elements[src]!![i], pq.second) }
        return { k, j ->
            val a = srcKeys[k]
            val b = tgtKeys[j]
            null == a || null == b || a.first != b.first || a.second == b.second
        }
    }
    /** the variables for one element call: element i of each argument, and element j of the argument of domain 'tgt' */
    private fun forAllElementValues(names: Map<DomainReference, String>, elements: Map<DomainReference, List<TypedObject>>, tgt: DomainReference, i: Int, j: Int): Map<String, TypedObject> =
        names.entries.associate { (dr, name) -> Pair(name, elements[dr]!![if (dr == tgt) j else i]) }

    /** a maximum one-to-one matching of rows to columns (Kuhn's algorithm); null if every row is matched, else the first row that is not */
    /**
     * the deletion switch on, check (J2, J3, references (c), DP68a; the same words as for enforce): the extras of direction [m2mExecution].targetDomainRef,
     * the input objects that match the target template of a top rule and the elements of related collections that no pair takes, worked out as
     * enforce would ([M2mUnmatchedTargets]); each object enforce would delete and each entry it would remove is returned, those that stay are warned of
     */
    private fun unmatchedInCheck(m2mExecution: M2mTransformExecution, topRules: List<M2mTransformRule>, inputs: List<TypedObject>): List<M2mCheckBinding> {
        val dir = m2mExecution.targetDomainRef
        val og = m2mExecution.domainAccessorMutator[dir] ?: return emptyList()
        val partners = m2mExecution.records.values.flatMap { r -> r.alternatives.mapNotNull { it[dir] } }.map { og.untyped(it) }
        fun isPartner(o: TypedObject) = og.untyped(o).let { u -> partners.any { it === u } }
        val model = M2mUnmatchedTargets(og, inputs) { isPartner(it) }
        val top = inputs.filter { o -> isPartner(o).not() && topRules.any { r -> targetMatchesCalledRule(m2mExecution, r, dir, og, o) } }
            .map { M2mUnmatchedTargets.Candidate(it, null, null, -1) }
        val inCollections = m2mExecution.checkExtraCandidates.mapNotNull { c ->
            val owner = c.collection?.let { model.ownerOf(it) } ?: return@mapNotNull null
            M2mUnmatchedTargets.Candidate(c.element, owner.first, owner.second, c.position)
        }
        val outcome = model.outcome(top + inCollections)
        warnKeptExtras(m2mExecution, og, outcome.kept)
        return outcome.deleted.map { c -> M2mCheckBinding(mapOf(dir to c.obj), emptyMap(), "${placeText(og, c)} has no source and would be deleted (deletion switch on)") } +
                outcome.removedEntry.map { c -> M2mCheckBinding(mapOf(dir to c.obj), emptyMap(), "${placeText(og, c)} has no source and would be removed from '${c.property}' (deletion switch on)") }
    }

    private fun placeText(og: ObjectGraphAccessorMutator, c: M2mUnmatchedTargets.Candidate): String = when (c.owner) {
        null -> "The '${c.obj.type.typeName.value}' ${valueText(og, c.obj)} of direction"
        else -> "Element ${c.position} (${valueText(og, c.obj)}) of '${c.property}' of the '${c.owner.type.typeName.value}'"
    }

    /** the deletion switch on: the extras that stay, each with its WARNING (J3 M2M-128, references (c) M2M-129, recheck4 A6 M2M-130, H3 M2M-131) */
    private fun warnKeptExtras(m2mExecution: M2mTransformExecution, og: ObjectGraphAccessorMutator, kept: List<M2mUnmatchedTargets.Kept>) {
        kept.forEach { k ->
            val what = "The '${k.obj.type.typeName.value}' ${valueText(og, k.obj)}"
            val other = k.other?.let { "the '${it.type.typeName.value}' ${valueText(og, it)}" } ?: "another object"
            when (k.reason) {
                M2mUnmatchedTargets.KeptReason.CONTAINS_PARTNER -> m2mExecution.warnIssue(M2mTransformIssues.M2M_128_EXTRA_CONTAINS_PARTNER, "$what has no source but contains $other, which is related; it is kept.")
                M2mUnmatchedTargets.KeptReason.REFERRED_TO -> m2mExecution.warnIssue(M2mTransformIssues.M2M_129_EXTRA_REFERRED_TO, "$what has no source but $other, which is kept, refers to it; it is kept.")
                M2mUnmatchedTargets.KeptReason.HELD_BY_VAL_OR_NOT_NULLABLE -> m2mExecution.warnIssue(M2mTransformIssues.M2M_130_EXTRA_HELD_BY_VAL, "$what has no source but is held by $other in a 'val' or non-nullable property; it is kept.")
                M2mUnmatchedTargets.KeptReason.ENTRY_NOT_REMOVABLE -> m2mExecution.warnIssue(M2mTransformIssues.M2M_131_ENTRY_NOT_REMOVABLE, "$what is an entry with no source in a collection of $other that cannot be changed; it is kept.")
                M2mUnmatchedTargets.KeptReason.LINK_NOT_REMOVABLE -> m2mExecution.warnIssue(M2mTransformIssues.M2M_139_LINK_NOT_REMOVABLE, "$what has no source but is linked to $other, which is kept, at an association end that cannot be changed; it is kept.")
            }
        }
    }

    /**
     * the deletion switch on, enforce (J2, J3, references (c), DP68a, W2; David 30 Dec 2026): when the run has no ERROR, the extras (input objects that
     * match the target template of a top rule and elements of related collections that no source relates to, each matching the called rule's pattern)
     * are worked out as check does ([M2mUnmatchedTargets]); the largest set that nothing kept refers into is deleted with its contents, extra entries of
     * 'ref' collections are removed, the others stay with a WARNING. The applied targets are then matched again on the changed model (DP52a).
     * Deleting can make a new extra, so this is repeated, each round on the model as the previous ones left it, until nothing more is removed
     * (recheck3 E3, recheck6 H1). The end re-check (the used 'when's and the applied targets) is then made on the model after all deletions,
     * and the deletions are kept only if it reports no ERROR; otherwise they are undone (D4) and its ERRORs stand.
     * Returns the deleted top-level input objects.
     */
    private fun deleteUnmatchedTargets(m2mExecution: M2mTransformExecution, partners: M2mTargetPartners, unowned: List<TypedObject>): List<TypedObject> {
        if (m2mExecution.issues.errors.isNotEmpty()) {
            // W2: nothing is deleted when the run has an ERROR, so a replaced object (DP99a) stands at its place as before (DP114a: the replacement is undone)
            undoReplacements(m2mExecution, partners, unowned)
            return emptyList()
        }
        val og = m2mExecution.targetAccessorMutator
        val tgt = m2mExecution.targetDomainRef
        val topRules = m2mExecution.targetTransform.topRule
        val undo = mutableListOf<Triple<TypedObject, String, TypedObject>>()
        val deletedTop = mutableListOf<TypedObject>()
        val deletedAny = mutableListOf<M2mUnmatchedTargets.Candidate>()
        var kept = emptyList<M2mUnmatchedTargets.Kept>()
        fun isDeletedTop(o: TypedObject) = deletedTop.any { og.untyped(it) === og.untyped(o) }
        // DP89a, DP81a: the two-way unlinking of association ends is recorded, so that it can be undone exactly (D4)
        val journal = og.beginEndWriteJournal()
        var applied = false
        // DP99a (David 31 Dec 2026): after all units, a replaced partner of another type is deleted as an extra is, if no other binding relates to
        // it and nothing kept refers to it; otherwise an ERROR for the binding, nothing is deleted, and it stands at its place as before
        if (partners.replacements().isNotEmpty()) {
            val tested = partners.testReplacements { message -> m2mExecution.issues.error(null, M2mTransformIssues.M2M_141_REPLACED_PARTNER_KEPT, message) }
            if (null == tested) {
                og.endEndWriteJournal(journal, false)
                undoReplacements(m2mExecution, partners, unowned)
                return emptyList()
            }
            tested.first.apply(tested.second, undo)
            applied = true
            tested.second.deleted.forEach { c -> m2mExecution.evaluationTrace("deleted (deletion switch on): the replaced ${placeText(og, c)}") }
        }
        var rounds = 0
        while (rounds++ < 1000) {
            val roots = (partners.currentRoots() + unowned).filterNot { isDeletedTop(it) }
            val model = M2mUnmatchedTargets(og, roots) { partners.isMatchedOrBuilt(it) }
            val top = partners.existingRoots.filter { o -> isDeletedTop(o).not() && partners.isReplaced(o).not() && partners.isMatchedOrBuilt(o).not() && topRules.any { r -> targetMatchesCalledRule(m2mExecution, r, tgt, og, o) } }
                .map { M2mUnmatchedTargets.Candidate(it, null, null, -1) }
            // the extras of related collections still in their collection, at their position now
            val inCollections = partners.relatedExtrasList().mapNotNull { e ->
                if (partners.isMatchedOrBuilt(e.element) || (e.calledRule as? M2mTransformRule)?.let { targetMatchesCalledRule(m2mExecution, it, tgt, og, e.element) } != true) return@mapNotNull null
                val col = quietly(og) { og.getProperty(e.owner, e.property) }
                var pos = -1
                if (og.isNothing(col).not() && col.type.isCollection) og.forEachIndexed(col) { i, el -> if (pos < 0 && og.untyped(el) === og.untyped(e.element)) pos = i }
                if (pos < 0) null else M2mUnmatchedTargets.Candidate(e.element, e.owner, e.property, pos)
            }
            val outcome = model.outcome(top + inCollections)
            kept = outcome.kept
            if (outcome.isEmpty) break
            model.apply(outcome, undo)
            applied = true
            deletedAny.addAll(outcome.deleted)
            deletedTop.addAll(outcome.deleted.filter { null == it.owner }.map { it.obj })
        }
        warnKeptExtras(m2mExecution, og, kept)
        if (applied.not()) {
            og.endEndWriteJournal(journal, false)
            return emptyList()
        }
        // D4: the end re-check on the model as it is after all deletions; they are carried out only if it reports nothing
        val errorsBefore = m2mExecution.issues.errors.size
        recheckUsedWhens(m2mExecution)
        recheckAppliedTargets(m2mExecution, partners)
        if (m2mExecution.issues.errors.size > errorsBefore) {
            og.endEndWriteJournal(journal, true)
            undo.asReversed().forEach { (owner, property, value) -> og.setProperty(owner, property, value) }
            // DP99a: nothing is deleted, so a replaced object stands at its place as before (DP114a: the replacement is undone)
            undoReplacements(m2mExecution, partners, unowned)
            m2mExecution.evaluationTrace("deletions undone (deletion switch on): the end re-check reports ERRORs on the model after them")
            return emptyList()
        }
        og.endEndWriteJournal(journal, false)
        deletedAny.forEach { c -> m2mExecution.evaluationTrace("deleted (deletion switch on): ${placeText(og, c)}") }
        return deletedTop
    }

    /**
     * DP114a (David 1 January 2027): the replacements of the run are undone ([M2mTargetPartners.undoReplacements]; what could not be given back is an
     * ERROR, M2M-143); the trace entries whose partner left the result are removed (A7); then identity rule 10 is made again on the model after the
     * undos, and its earlier reports that no longer hold are withdrawn (A8, W3)
     */
    private fun undoReplacements(m2mExecution: M2mTransformExecution, partners: M2mTargetPartners, unowned: List<TypedObject>) {
        val gone = partners.undoReplacements { message -> m2mExecution.issues.error(null, M2mTransformIssues.M2M_143_UNDO_INCOMPLETE, message) }
        if (gone.isEmpty()) return
        m2mExecution.removeEntriesWithTargetIn(gone)
        val withdrawn = partners.withdrawn()
        fun isWithdrawn(o: TypedObject) = withdrawn.any { it.untyped === o.untyped }
        // DP114 review A8: names made unresolved by the release are resolved again on the undone model (those held by what left are not reached);
        // an earlier report of a name stays, even if the name is resolved now: it is an ERROR of the run, the reason for the undo
        val namesAgain = resolveWrittenNames(m2mExecution, partners, unowned.filterNot { isWithdrawn(it) })
        val namesEarlier = m2mExecution.resolutionReports
        fun sameReport(a: net.akehurst.language.issues.api.LanguageIssue, b: net.akehurst.language.issues.api.LanguageIssue) = a.code == b.code && a.message == b.message
        m2mExecution.issues.addAll(namesAgain.filter { a -> namesEarlier.none { sameReport(it, a) } })
        m2mExecution.resolutionReports = emptyList()
        val again = mutableListOf<Pair<net.akehurst.language.issues.api.LanguageIssueDefinition, String>>()
        partners.identitiesAtEndOfRun((partners.existingRoots + partners.builtTop() + unowned).filterNot { isWithdrawn(it) }) { code, message -> again.add(Pair(code, message)) }
        val earlier = m2mExecution.rule10Reports
        m2mExecution.issues.remove(earlier.filter { e -> again.none { (c, msg) -> c.code == e.code && msg == e.message } })
        again.filter { (c, msg) -> earlier.none { e -> c.code == e.code && msg == e.message } }.forEach { (c, msg) -> m2mExecution.issues.error(null, c, msg) }
        m2mExecution.rule10Reports = emptyList()
        m2mExecution.evaluationTrace("replacements undone (DP114a): ${gone.size} object(s) left the result")
    }

    /**
     * DP94a (David 31 December 2026; Part I rule 10 (i) with the retries of unresolved names, V4): the names held by the target, the run's own and
     * older ones not resolved yet, are resolved with the target's references definition, in a context of the target alone (the given model with what
     * the run built, as it stands after the replacements, DP99a; a replaced object and what is under it are not found, DP114 review A9), before the
     * end re-check, rule 10 (ii)-(iv) and deletion, so that a name on a kept object that finds an object keeps it. A name that finds nothing is an
     * ERROR and stays unresolved (so the run deletes nothing). Returns the issues, which the caller reports. Nothing is done without a references
     * definition.
     */
    private fun resolveWrittenNames(m2mExecution: M2mTransformExecution, partners: M2mTargetPartners, unowned: List<TypedObject>): List<net.akehurst.language.issues.api.LanguageIssue> {
        val og = m2mExecution.targetAccessorMutator as? ObjectGraphAccessorMutatorByReflection ?: return emptyList()
        val crd = og.crossReferenceDomain ?: return emptyList()
        if (crd.isEmpty) return emptyList()
        val roots = (partners.existingRoots + partners.builtTop() + unowned).filterNot { partners.isHidden(it) }
        // identity rule 9: names of 'globally-identify' types are found through the index of the identities the objects have now (not kept)
        val index by lazy { M2mTargetPartners.identitiesAndDuplicates(og, roots, keep = false, skip = { partners.isHidden(it) }) { _, _ -> } ?: IdentityIndex() }
        val analyser = SemanticAnalyserSimple(og.typesDomain, crd, null, og)
        return analyser.resolveUnresolvedNames(roots.map { og.untyped(it) }, { index }, og.locationMap).all.toList()
    }

    /** DP71a: a value has no identity of its own: a primitive, an enum, a value type, a tuple or a collection of values */
    private fun isValueType(t: TypeInstance): Boolean = when (val d = t.resolvedDefinitionOrNull) {
        null -> false
        is PrimitiveType, is EnumType, is ValueType, is TupleType -> true
        is CollectionType -> t.typeArguments.all { a -> isValueType(a.type) }
        else -> false
    }

    /** the same object (by sameness of the untyped object); values by equality */
    private fun sameObject(og: ObjectGraphAccessorMutator, a: TypedObject, b: TypedObject): Boolean =
        when {
            og.untyped(a) === og.untyped(b) -> true
            // value-interface review A3: the object's own type decides, not the declared one
            isValueType(og.typeFor(og.untyped(a), a.type)) || isValueType(og.typeFor(og.untyped(b), b.type)) -> og.equalTo(a, b)
            else -> false
        }

    /**
     * the deletion switch (J2): [el] matches the target template of [rule] (or of a rule that extends it) for domain [tgt], source values ignored,
     * as the guard of a guided segment does but without the rule's 'when' (see [guideTemplateAccepts])
     */
    private fun targetMatchesCalledRule(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, tgt: DomainReference, og: ObjectGraphAccessorMutator, el: TypedObject): Boolean {
        val overriding = m2mExecution.targetTransform.allRule.filter { r -> r !is M2mTransformAbstractRule && r !== rule && r.extendsRule(rule) { m2mExecution.ruleNamed(it) } }
        val candidates = when (rule) {
            is M2mTransformAbstractRule -> overriding.ifEmpty { listOf(rule) }
            else -> listOf(rule) + overriding
        }
        return candidates.any { r -> guideTemplateAccepts(m2mExecution, og, r, tgt, el, withWhen = false) }
    }

    /** C2a (David 28 Dec 2026): a source element that the called rule's templates do not match is skipped, with this warning, in check and enforce */
    private fun M2mTransformExecution.warnSourceNotMatched(rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>) {
        val text = source.entries.joinToString { (dr, vs) ->
            val og = domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            "${dr.value}: ${vs.joinToString { valueText(og, it).replace(Regex("\\s+"), " ") }}"
        }
        warnIssue(M2mTransformIssues.M2M_109_SOURCE_NOT_MATCHED, "Rule '${rule.name.value}' is not applied to ($text): the values do not match its source templates, so they are skipped.")
    }

    private fun valueText(og: ObjectGraphAccessorMutator, value: TypedObject): String = when {
        og.isNothing(value) -> "\$nothing"
        else -> when (val v = og.valueOf(value)) {
            is String -> "'$v'"
            is Number, is Boolean -> v.toString()
            else -> value.untyped.asString().trim()
        }
    }

    /**
     * check mode: a 'where' call; returns the context with the variables bound by the call, or null and the reason if it does not hold
     */
    private inline fun checkWhereInternal(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        where: RuleWhere,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        sourceApplicability: (m2mExecution: M2mTransformExecution, call: RuleCall, rule: M2mTransformRule, tgt: DomainReference, evc: EvaluationContext) -> SourceApplies,
        checkRuleCall: (m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>,
        checkForAllCall: (m2mExecution: M2mTransformExecution, call: RuleCall, callText: String, rule: M2mTransformRule, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>
    ): Pair<EvaluationContext?, String?> {
        val rule = m2mExecution.ruleFor(where)
        val callText = "where '${where.asString()}'"
        return when {
            null == rule -> {
                m2mExecution.errorIssue("In 'where' clause of rule '${owningRule.name.value}', rule '${where.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                Pair(null, "rule '${where.ruleName.value}' is unresolved")
            }

            // C2a: source values that the called rule's templates do not match are skipped (the call holds), with the same warning as when enforcing
            (where is RuleWhereCallRelation || where is RuleWhereCallMapping) && rule is M2mTransformPatternRule
                    && SourceApplies.NOT_MATCHING == sourceApplicability(m2mExecution, where, rule, m2mExecution.targetDomainRef, evc) -> {
                val srcArgs = where.domainArgumentByDomain.filterKeys { it != m2mExecution.targetDomainRef }.mapValues { (dr, ex) ->
                    val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
                    listOf(evaluate(og, evc, ex))
                }
                m2mExecution.warnSourceNotMatched(rule, srcArgs)
                Pair(evc, null)
            }

            // A10: through checkRuleCall, so that a rule that extends the called relation is chosen as when enforcing
            where is RuleWhereCallRelation && rule is M2MTransformRelation -> checkRuleCall(m2mExecution, where, callText, rule, evc)

            where is RuleWhereCallMapping && (rule is M2MTransformMapping || rule is M2MTransformTable) -> checkRuleCall(m2mExecution, where, callText, rule, evc)

            // a single call of an abstract rule, with either keyword: checked by the rule that extends it and applies, as enforcing applies it
            (where is RuleWhereCallRelation || where is RuleWhereCallMapping) && rule is M2mTransformAbstractRule -> checkRuleCall(m2mExecution, where, callText, rule, evc)

            where is RuleWhereCallRelationForAll || where is RuleWhereCallMappingForAll -> checkForAllCall(m2mExecution, where, callText, rule, evc)

            else -> {
                m2mExecution.errorIssue("In 'where' clause of rule '${owningRule.name.value}', '${where.asString()}' calls rule '${rule.name.value}' of the wrong kind.")
                Pair(null, "$callText calls rule '${rule.name.value}' of the wrong kind")
            }
        }
    }

    /**
     * DP63a (David 30 Dec 2026): a rule applied as 'top' matches only the input objects of its source domains. If no input object of a source
     * domain has the type of the rule's source template there, but objects of that type are contained in the input objects, a WARNING
     * (check and enforce alike): the rule probably needs those objects as inputs, or to be called from a 'where'.
     */
    private fun warnSourcesOnlyContained(m2mExecution: M2mTransformExecution, topRules: List<M2mTransformRule>, domainGraphs: Map<DomainReference, List<TypedObject>>) {
        val containedTypes = mutableMapOf<DomainReference, List<TypeInstance>>()
        fun containedTypesOf(dr: DomainReference): List<TypeInstance> = containedTypes.getOrPut(dr) {
            val og = m2mExecution.domainAccessorMutator[dr] ?: return@getOrPut emptyList()
            M2mContainment(og, domainGraphs[dr] ?: emptyList()).contained.map { og.typeFor(og.untyped(it), it.type) }
        }
        topRules.filterIsInstance<M2mTransformPatternRule>().forEach { rule ->
            rule.domainSignature.filter { it.domainRef != m2mExecution.targetDomainRef }.forEach { sig ->
                val type = sig.variable.type ?: return@forEach
                val inputs = domainGraphs[sig.domainRef] ?: emptyList()
                val og = m2mExecution.domainAccessorMutator[sig.domainRef] ?: return@forEach
                val anyInput = inputs.any { og.isNothing(it).not() && og.typeFor(og.untyped(it), it.type).conformsTo(type) }
                if (anyInput.not() && containedTypesOf(sig.domainRef).any { it.conformsTo(type) }) {
                    m2mExecution.issues.warn(
                        null, M2mTransformIssues.M2M_122_SOURCES_ONLY_CONTAINED,
                        "No input object of domain '${sig.domainRef.value}' is a '${type.typeName.value}', the source type of top rule '${rule.name.value}', but the input objects contain such objects; a top rule matches only input objects."
                    )
                }
            }
        }
    }

    /**
     * DP58e X6 (David 30 Dec 2026): the target of a called binding that no object of the target model contains (after every binding has run)
     * is a top-level object of the model, added after the others, with a WARNING. Only data objects count: values (Strings, numbers, ...),
     * objects of value types and collections are not objects of the model.
     */
    private fun unownedCalledTargets(m2mExecution: M2mTransformExecution, existing: List<TypedObject>): List<TypedObject> {
        val og = m2mExecution.targetAccessorMutator
        val td = m2mExecution.targetDomainRef
        val topTargets = M2MTransformResult(IssueHolder(LanguageProcessorPhase.INTERPRET), m2mExecution.records, td, existing).targets
        val model = M2mContainment(og, topTargets)
        val result = mutableListOf<TypedObject>()
        m2mExecution.records.values.filter { it.rule.isTop.not() }.forEach { rec ->
            rec.alternatives.forEach { alt ->
                val t = alt[td] ?: return@forEach
                if (og.isNothing(t)) return@forEach
                val u = og.untyped(t)
                // only data objects: not values, value-type objects or collections
                if (t.type.isCollection || u is Collection<*> || u is Map<*, *>) return@forEach
                if (og.typeFor(u, t.type).resolvedDefinitionOrNull !is DataType) return@forEach
                if (model.isInModel(t) || result.any { og.untyped(it) === u }) return@forEach
                result.add(t)
                m2mExecution.issues.warn(
                    null, M2mTransformIssues.M2M_123_CALLED_TARGET_NOT_OWNED,
                    "The '${t.type.typeName.value}' ${valueText(og, t)} built by rule '${rec.rule.name.value}' is contained in no object of the target model; it is added at the top level."
                )
            }
        }
        return result
    }

    private inline fun transformInternal(
        targetTransform: M2mTransformRuleSet,
        targetDomainRef: DomainReference,
        ruleArguments: Map<String, TypedObject>,
        domainGraphs: Map<DomainReference, List<TypedObject>>,
        deleteUnmatched: Boolean,
        maxCheckChoices: Int,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ): M2MTransformResult {
        // issues raised before this call (earlier transforms on the same interpreter or accessor-mutators) are not part of this result (MT16):
        // the call runs over fronts of the accessor-mutators, each with a holder of its own, so two calls at the same time do not mix their issues (A5)
        val call = CallIssues()
        val issues = call.issues
        val domainAccessorMutator = targetTransform.domainParameterByName.entries.associate { (k, v) ->
            Pair(k, call.frontOf(domainAccessorMutatorByDomainName[v] ?: error("Domain ObjectGraph not found for domain $k")))
        }
        @Suppress("NAME_SHADOWING") val domainGraphs = call.retyped(domainGraphs)
        @Suppress("NAME_SHADOWING") val ruleArguments = ruleArguments.mapValues { (_, v) -> call.retyped(v) }
        val m2mExecution = M2mTransformExecution(targetTransform, targetDomainRef, domainAccessorMutator, issues, traceListener, deleteUnmatched = deleteUnmatched)
        // the step of this run starts (Part I, Def. Domains): the given target model is in its domain
        val liveRoots = M2mLiveRoots(m2mExecution.targetAccessorMutator, domainGraphs[targetDomainRef] ?: emptyList())
        m2mExecution.targetAccessorMutator.beginStep(liveRoots, movesOnlyWithinEvaluation = true)
        preferredTopPartners(call, targetTransform, targetDomainRef, domainAccessorMutator, issues, domainGraphs, ruleArguments, deleteUnmatched, maxCheckChoices, executeRule).let { (tops, calls) ->
            m2mExecution.preferredTopPartners = tops
            m2mExecution.preferredCallPairs = calls
        }
        var unowned = emptyList<TypedObject>()
        var deletedTop = emptyList<TypedObject>()
        var replacedTop = emptyList<Pair<TypedObject, TypedObject>>()
        var withdrawn = emptyList<TypedObject>()
        m2mExecution.evaluationStep(TraceStepKind.TRANSFORM, targetTransform, ruleArguments, { "transform '${targetTransform.qualifiedName.value}' to domain '${targetDomainRef.value}'" }) {
            // the types do not change during a transform, so type lookups are cached
            call.allFronts.withTypeCache {
                when {
                    targetTransform.topRule.isEmpty() -> m2mExecution.errorIssue("No conforming top rule found for target domain '${targetDomainRef.value}'")
                    else -> {
                        m2mExecution.enforceDomainGraphs = domainGraphs
                        // #93 (Q1, David 29 Dec 2026): the objects given in the target domain are the existing target model
                        val partners = M2mTargetPartners(m2mExecution.targetAccessorMutator, domainGraphs[targetDomainRef] ?: emptyList(), deleteUnmatched)
                        m2mExecution.targetPartners = partners
                        partners.onBuilt = { o -> m2mExecution.objectBuilt(o) }
                        // DP105a, DP109a: a lookup read during the run searches the target as it is then: the given model and what the run built
                        liveRoots.built = partners.builtTopLive
                        warnSourcesOnlyContained(m2mExecution, targetTransform.topRule, domainGraphs)
                        m2mExecution.topRuleArguments = ruleArguments
                        m2mExecution.pendingTopRules.addAll(targetTransform.topRule)
                        targetTransform.topRule.forEach { topRule ->
                            executeRule(m2mExecution, topRule, domainGraphs, ruleArguments)
                            m2mExecution.pendingTopRules.removeAll { it === topRule }
                        }
                        retryWaitingUnits(m2mExecution)
                        resolveDeferredRefCalls(m2mExecution, executeRule)
                        // DP65a: a partner that appeared after a binding call was answered gives a further binding: the top rules with such a call
                        // are applied again (bindings already applied are skipped) until no further binding comes
                        val withBindingCall = targetTransform.topRule.filter { bindingCallSites(m2mExecution, it).isNotEmpty() }
                        var rounds = 0
                        while ((withBindingCall.isNotEmpty() || m2mExecution.calledApplications.isNotEmpty()) && rounds++ < 100) {
                            val before = m2mExecution.appliedBindings.values.sumOf { it.size }
                            withBindingCall.forEach { r -> executeRule(m2mExecution, r, domainGraphs, ruleArguments) }
                            // DP65a (David 31 Dec 2026): called rules too
                            reapplyCalledApplications(m2mExecution)
                            retryWaitingUnits(m2mExecution)
                            resolveDeferredRefCalls(m2mExecution, executeRule)
                            if (m2mExecution.appliedBindings.values.sumOf { it.size } == before) break
                        }
                        // DP99a: the objects that replace partners of another type stand at their places (the replaced ones are not there)
                        partners.placeReplacements()
                        unowned = unownedCalledTargets(m2mExecution, domainGraphs[targetDomainRef] ?: emptyList())
                        // DP94a: the names the run wrote (and older unresolved ones) are resolved before the end re-check, rule 10 and deletion
                        m2mExecution.resolutionReports = resolveWrittenNames(m2mExecution, partners, unowned).also { m2mExecution.issues.addAll(it) }
                        recheckUsedWhens(m2mExecution)
                        recheckAppliedTargets(m2mExecution, partners)
                        // identity design v5.1 Part D, rule 10 (ii), (iii): the target's identities with their owners, its index, duplicates (before deletion)
                        val rule10Mark = m2mExecution.issues.mark()
                        partners.identitiesAtEndOfRun(partners.existingRoots + partners.builtTop() + unowned) { code, message ->
                            m2mExecution.issues.error(null, code, message)
                        }
                        m2mExecution.rule10Reports = m2mExecution.issues.issuesRaisedSince(rule10Mark)
                        when {
                            // Q10, switch off: the existing objects that no binding corresponds to are kept, with a WARNING
                            deleteUnmatched.not() -> partners.unmatched().forEach { o ->
                                m2mExecution.issues.warn(null, M2mTransformIssues.M2M_119_UNMATCHED_TARGET, "The existing '${o.type.typeName.value}' ${valueText(m2mExecution.targetAccessorMutator, o)} corresponds to no binding of the transform; it is kept.")
                            }

                            else -> deletedTop = deleteUnmatchedTargets(m2mExecution, partners, unowned)
                        }
                        // DP99a: a replaced top-level object is replaced in the result by the new one, at its position
                        replacedTop = partners.replacements()
                        withdrawn = partners.withdrawn()
                    }
                }
            }
        }
        // end of the step (Part I, order at the end of a step): after the deletions, DP78a's test of emptied ends
        // ID1: the created objects are complete, so what depends on the whole target graph is finished (e.g. identities given by scopes)
        // the deletion switch on: deleted top-level objects are not in the result
        val given = (domainGraphs[targetDomainRef] ?: emptyList()).filter { g -> deletedTop.none { it === g } }
            .map { g -> replacedTop.firstOrNull { (old, _) -> old.untyped === g.untyped }?.second ?: g }
        m2mExecution.targetAccessorMutator.endOfStep(m2mExecution.issues, M2MTransformResult(IssueHolder(LanguageProcessorPhase.INTERPRET), m2mExecution.records, targetDomainRef, given, unowned, withdrawn).targets)
        m2mExecution.targetAccessorMutator.objectGraphComplete(M2MTransformResult(IssueHolder(LanguageProcessorPhase.INTERPRET), m2mExecution.records, targetDomainRef, given, unowned, withdrawn).targets)
        return M2MTransformResult(call.finish(), m2mExecution.records, targetDomainRef, given, unowned, withdrawn)
    }

    /**
     * rule extends as override: for each source binding, the most specific (non-abstract) rule that extends 'rule' and applies there
     * (its templates match and its 'when' holds) is applied instead of 'rule', and its records are also recorded for 'rule'.
     * If none applies, 'rule' itself is applied (an abstract rule applies nothing).
     * If more than one applies and none of them extends the others, that is an error issue and nothing is applied for that binding.
     */
    private inline fun executeRuleWithOverridesInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        ruleApplies: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Boolean,
        executeRuleOwn: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ) {
        val overriding = m2mExecution.targetTransform.allRule.filter { r -> r !is M2mTransformAbstractRule && r !== rule && r.extendsRule(rule) { m2mExecution.ruleNamed(it) } }
        when {
            overriding.isEmpty() -> executeRuleOwn(m2mExecution, rule, source, ruleArguments)
            else -> {
                // one binding at a time: each combination of one object per source domain (a bound target value is kept as given)
                val srcDomains = source.filterKeys { it != m2mExecution.targetDomainRef }
                val tgtPart = source.filterKeys { it == m2mExecution.targetDomainRef }
                srcDomains.cartesianProduct().forEach { combination ->
                    val single = combination.mapValues { listOf(it.value) } + tgtPart
                    m2mExecution.whenWaited = false
                    val applying = askingAs(m2mExecution, Pair(rule, combination)) { overriding.filter { ruleApplies(m2mExecution, it, single, ruleArguments) } }
                    // DP55a, DP66a: the top binding is tried, whatever comes of it
                    markTopBindingTried(m2mExecution, rule, combination)
                    // B2: the choice among the extending rules waits for an answer of one of their 'when's
                    if (m2mExecution.whenWaited && m2mExecution.checkOnly.not()) {
                        m2mExecution.whenWaited = false
                        postponeOrReport(m2mExecution, rule, combination, ruleArguments)
                        return@forEach
                    }
                    val mostSpecific = applying.filter { r -> applying.none { o -> o !== r && o.extendsRule(r) { m2mExecution.ruleNamed(it) } } }
                    when {
                        mostSpecific.isEmpty() -> executeRuleOwn(m2mExecution, rule, single, ruleArguments)
                        mostSpecific.size > 1 -> m2mExecution.errorIssue(
                            "More than one rule that extends '${rule.name.value}' applies to the same source, and none of them extends the others: ${mostSpecific.joinToString { "'${it.name.value}'" }}."
                        )

                        else -> {
                            val winner = mostSpecific.first()
                            // A9: in a check, the outcome of the rule that was applied is the outcome of 'rule' for this binding
                            val winnerOutcomeBefore = m2mExecution.checkOutcome[winner]?.let { Triple(it.held.size, it.notHeld.size, it.notApplicable.size) } ?: Triple(0, 0, 0)
                            executeRule(m2mExecution, winner, single, ruleArguments)
                            if (m2mExecution.checkOnly) {
                                m2mExecution.checkOutcome[winner]?.let { wo ->
                                    val ro = m2mExecution.checkOutcome.getOrPut(rule) { M2mTransformExecution.CheckOutcome() }
                                    ro.held.addAll(wo.held.drop(winnerOutcomeBefore.first))
                                    ro.notHeld.addAll(wo.notHeld.drop(winnerOutcomeBefore.second))
                                    ro.notApplicable.addAll(wo.notApplicable.drop(winnerOutcomeBefore.third))
                                }
                            }
                            // the winner's results are also results of 'rule' (e.g. for 'where map Rule' and 'mapped Rule')
                            // entries are added after the loop, so 'known' does not change while it is used (as when records were copied on each add)
                            val known = m2mExecution.records[rule]?.alternatives ?: emptyList()
                            val winnerArgs = parameterArguments(winner) { ruleArguments[it] }
                            m2mExecution.records[winner]?.let { rec ->
                                val srcOnly = combination.mapValues { listOf(it.value) }
                                val toAdd = mutableListOf<Int>()
                                rec.alternatives.forEachIndexed { i, alt ->
                                    val isForThis = sameBinding(rec.arguments[i], winnerArgs) && rec.bySourceMatches(alt, srcOnly)
                                    if (isForThis && known.none { it === alt }) toAdd.add(i)
                                }
                                val ruleArgs = parameterArguments(rule) { ruleArguments[it] }
                                toAdd.forEach { i -> m2mExecution.addRecordCopiedFrom(rule, winner, i, ruleArgs) }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * true if 'rule' applies to 'source' (one object per source domain): its templates match and its 'when' holds
     */
    private inline fun ruleAppliesInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        matchSourceVariables: (m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Map<DomainReference, TemplateMatchAlternatives>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>
    ): Boolean = when (rule) {
        // a mapping goes one way: it never applies towards a domain it does not map to (MA4)
        is M2MTransformMapping if null == rule.findOwnedDomainAssignmentOrNull(m2mExecution.targetDomainRef) -> false
        // IV1: in a transform, nor does a relation that cannot be enforced towards it (reported once); a check can check it
        is M2MTransformRelation if m2mExecution.checkOnly.not() && m2mExecution.cannotEnforce(rule) -> false
        // MT-Q35: in a check, nor does a relation whose 'when' cannot be evaluated in this direction (reported once)
        is M2MTransformRelation if m2mExecution.checkOnly && m2mExecution.cannotCheck(rule) -> false
        is M2mTransformPatternRule -> {
            val domToListOfAlts = deferringUnbound(m2mExecution) { matchSourceVariables(m2mExecution, rule, source, ruleArguments) }
            val altSources = domToListOfAlts.map { (k, v) -> Pair(k, v.alternatives) }.toMap().cartesianProduct()
            altSources.any { alt ->
                val allVars = alt.values.merge()
                when {
                    allVars.isMatch.not() -> false
                    else -> {
                        val evc = EvaluationContext.of(ruleArguments + allVars.matchedVariables)
                        when {
                            deferredHoldInternal(allVars.deferred, evc, evaluate).not() -> false
                            else -> rule.when_?.let { executeWhen(m2mExecution, rule, it, evc).first } ?: true
                        }
                    }
                }
            }
        }
        //TODO: a table (or other rule kind) that extends another rule is never chosen as its override
        else -> false
    }

    private inline fun executeAbstractInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformAbstractRule,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ) {
        val subrules = m2mExecution.targetTransform.rule.filter { r -> r !is M2mTransformAbstractRule && r.conformsTo(rule) }
        subrules.forEach { sr ->
            executeRule(m2mExecution, sr, source, ruleArguments)
            val rec = m2mExecution.records[sr]
            if (null != rec) {
                // the indices first (a copy), then the entries are added to the record of 'rule' (another rule, sr is not abstract)
                val indices = rec.bySourceIndices(source)
                m2mExecution.ensureRecord(rule) // as before: the abstract rule has a record, even if empty
                indices.forEach { i -> m2mExecution.addRecordCopiedFrom(rule, sr, i) }
            }
        }
    }

    private inline fun executeMappingInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformMapping,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        matchSourceVariables: (m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Map<DomainReference, TemplateMatchAlternatives>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>,
        createFromExpression: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, expression: Expression) -> TypedObject,
        executeWhere: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext) -> EvaluationContext,
        setMappingProperties: (
            m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, TypedObject>, obj: TypedObject, isPartner: Boolean, evc: EvaluationContext, expression: CreateObjectExpression
        ) -> Boolean
    ) {
        // a mapping goes one way, towards its ':=' domain; in the other direction it is skipped, trace only (MA4, David 2026-12-21)
        if (null == rule.findOwnedDomainAssignmentOrNull(m2mExecution.targetDomainRef)) {
            m2mExecution.evaluationTrace("mapping '${rule.name.value}' does not map towards '${m2mExecution.targetDomainRef.value}', skipped.")
            return
        }
        // for each domain reference get the match alternatives for each source object
        // Map of DomainReference -> List< TemplateMatchAlternatives per object >
        // IV1: a source property expression using a variable that another template (or a rule parameter) binds is compared once the sources are matched
        val domToListOfAlts = deferringUnbound(m2mExecution) { matchSourceVariables(m2mExecution, rule, source, ruleArguments) }
        when {
            domToListOfAlts.isEmpty() -> m2mExecution.warnIssue("No matches found in source domains for rule '${rule.name}'.")
            else -> {
                val altSources = domToListOfAlts
                    .map { (k, v) -> Pair(k, v.alternatives) }
                    .toMap()
                    .cartesianProduct()
                when {
                    altSources.isEmpty() -> emptyList<Unit>() // no match for this rule - a valid situation
                    else -> altSources.map { alt ->
                        val expression = rule.findOwnedDomainAssignmentOrNull(m2mExecution.targetDomainRef)?.expression
                        when (expression) {
                            null -> m2mExecution.errorIssue("No expression found for target domain ref '$${m2mExecution.targetDomainRef.value}' of rule '${rule.name}'.")
                            else -> {
                                val allVars = alt.values.merge()
                                if (allVars.isMatch.not()) return@map Unit // a variable shared by domains has different values: no match
                                if (deferredHoldInternal(allVars.deferred, EvaluationContext.of(ruleArguments + allVars.matchedVariables), evaluate).not()) return@map Unit
                                val evcForWhen = EvaluationContext.of(ruleArguments + allVars.matchedVariables)
                                val unitKey = Pair<M2mTransformRule, Map<DomainReference, TypedObject>>(rule, bindingSourceObjects(m2mExecution, rule, allVars))
                                // DP55a, DP66a: the top binding is tried, whatever comes of it
                                markTopBindingTried(m2mExecution, rule, unitKey.second)
                                if (isAlreadyApplied(m2mExecution, rule, allVars, parameterArguments(rule) { ruleArguments[it] })) return@map Unit
                                if (isErroredTopBinding(m2mExecution, rule, unitKey.second)) return@map Unit
                                m2mExecution.whenWaited = false
                                val errorsBeforeWhen = m2mExecution.errorsRaisedCount()
                                val whenResult = rule.when_?.let {
                                    askingAs(m2mExecution, unitKey) { executeWhen(m2mExecution, rule, it, evcForWhen) }
                                } ?: Pair(true, evcForWhen)
                                if (whenResult.first.not() && m2mExecution.errorsRaisedCount() > errorsBeforeWhen) markErroredTopBinding(m2mExecution, rule, unitKey.second)
                                // B2 / nested waits (1'): the binding (a unit, with the bindings its 'where' calls reach) waits for an answer
                                if (waitsForAnswer(m2mExecution, rule, unitKey.second, whenResult)) {
                                    postponeOrReport(m2mExecution, rule, unitKey.second, ruleArguments)
                                    return@map Unit
                                }
                                if (whenResult.first) {
                                    markApplied(m2mExecution, rule, allVars, parameterArguments(rule) { ruleArguments[it] })
                                    enterUnitBinding(m2mExecution, rule, unitKey)
                                    try {
                                    val varsAfterWhen = whenResult.second// + allVars.matchedVariables
                                    val tgtExpr = rule.findOwnedDomainAssignmentOrNull(m2mExecution.targetDomainRef)?.expression
                                        ?: error("No expression found for target domain '${m2mExecution.targetDomainRef.value}'") // should never happen
                                    val lhsVar = rule.findOwnedDomainSignatureOrNull(m2mExecution.targetDomainRef)?.variable
                                        ?: error("No domainSignature found for target domain '${m2mExecution.targetDomainRef.value}'") // should never happen
                                    val lhsType = lhsVar.type ?: error("No domainSignature found for target domain '${m2mExecution.targetDomainRef.value}'") // should never happen
                                    val tgtName = lhsVar.name.value
                                    // the steps are done in the order their variables need (as for a relation):
                                    // create the target, record the mapping, each 'where' call, set the target's '{ ... }' properties
                                    val createInputs = when (tgtExpr) {
                                        is CreateObjectExpression -> tgtExpr.constructorArguments.flatMap { it.freeVariables }
                                        else -> tgtExpr.freeVariables
                                    }
                                    val steps = mutableListOf(
                                        MappingStep(MappingStepKind.CREATE, null, createInputs.toSet() - tgtName, setOf(tgtName)),
                                        MappingStep(MappingStepKind.RECORD, null, setOf(tgtName), emptySet())
                                    )
                                    rule.where.forEach { call ->
                                        val whereTargetArgName = (call.domainArgumentByDomain[m2mExecution.targetDomainRef] as? RootExpression)?.name
                                        val isBound = whereTargetArgName != null && varsAfterWhen.getOrInParent(whereTargetArgName) != null
                                        val outputs = if (isBound || whereTargetArgName == null) emptySet() else setOf(whereTargetArgName)
                                        // DP56a, DP62a (David 30 Dec 2026): the target construction sets a property to the call's target ('T() { p := y }'):
                                        // the call's target is placed there, so the call runs after the target is created
                                        val place = whereTargetArgName?.let { y -> if (m2mExecution.checkOnly) null else mappingTargetPlaceOf(tgtExpr, tgtName, y) }
                                        val inputs = (call.ruleArgumentNames + call.domainArgumentNames).toSet() - outputs + listOfNotNull(place?.first)
                                        steps.add(MappingStep(MappingStepKind.WHERE, call, inputs, outputs))
                                    }
                                    if (tgtExpr is CreateObjectExpression) {
                                        val setInputs = tgtExpr.propertyAssignments.flatMap { it.freeVariables }.toSet() + tgtName
                                        steps.add(MappingStep(MappingStepKind.SET_PROPERTIES, null, setInputs, emptySet()))
                                    }
                                    val (orderedSteps, cyclicSteps) = orderMappingSteps(steps)
                                    if (cyclicSteps.isNotEmpty()) {
                                        m2mExecution.errorIssue(
                                            "In mapping '${rule.name.value}' the target and the 'where' clause need each other's variables, the steps cannot be ordered: ${cyclicSteps.joinToString(separator = "; ")}"
                                        )
                                        return@map Unit
                                    }
                                    var evc = varsAfterWhen.child()
                                    var tgtObj: TypedObject? = null
                                    var isPartner = false
                                    for (step in orderedSteps) {
                                        when (step.kind) {
                                            MappingStepKind.CREATE -> {
                                                val built = createFromExpression(m2mExecution, evc, lhsType, tgtExpr)
                                                // #93 (David 30 Dec 2026): a target written as 'T(..) { .. }' finds and updates its existing partner, as a relation's target
                                                val obj = when (val found = mappingPartner(m2mExecution, rule, unitKey.second, tgtExpr, built, evc)) {
                                                    null -> return@map Unit // an ERROR for the binding
                                                    else -> found
                                                }
                                                isPartner = obj !== built
                                                tgtObj = obj
                                                evc.setNamedValue(tgtName, obj)
                                            }

                                            MappingStepKind.RECORD -> {
                                                val mapping = rule.domainSignatureByDomain.entries.associate { (dr, ds) ->
                                                    val v = when (dr) {
                                                        m2mExecution.targetDomainRef -> tgtObj ?: error("Target not created before recording mapping '${rule.name.value}'") // should never happen, CREATE is before RECORD
                                                        else -> evc.getOrInParent(ds.variable.name.value)
                                                            ?: error("No variable found for '${ds.variable.name.value}' of domain '$dr'.") // should never be error!
                                                    }
                                                    Pair(dr, v)
                                                }
                                                // 'unique domain' (3), (4): a pair against a marker is an ERROR for this binding, nothing more is applied for it (as for a relation)
                                                val notUnique = m2mExecution.chooseUniquePair(rule, mapping)
                                                if (null != notUnique) {
                                                    val bindingText = mappingBindingText(m2mExecution, rule, unitKey.second)
                                                    m2mExecution.issues.error(null, M2mTransformIssues.M2M_132_NOT_UNIQUE, "${bindingText.replaceFirstChar { it.uppercase() }} is not applied: $notUnique.")
                                                    m2mExecution.targetPartners?.aborted(bindingText)
                                                    return@map Unit
                                                }
                                                m2mExecution.addRecord(rule, mapping, parameterArguments(rule) { ruleArguments[it] })
                                            }

                                            MappingStepKind.WHERE -> {
                                                val y = (step.where!!.domainArgumentByDomain[m2mExecution.targetDomainRef] as? RootExpression)?.name
                                                val place = y?.let { if (m2mExecution.checkOnly) null else mappingTargetPlaceOf(tgtExpr, tgtName, it) }
                                                // a call gives only its own place (or none), not the place of the caller of this mapping
                                                withPlace(m2mExecution, place, evc) { evc = executeWhere(m2mExecution, rule, step.where, evc) }
                                            }

                                            MappingStepKind.SET_PROPERTIES -> {
                                                val obj = tgtObj ?: error("Target not created before setting properties of mapping '${rule.name.value}'") // should never happen, CREATE is before SET_PROPERTIES
                                                if (setMappingProperties(m2mExecution, rule, unitKey.second, obj, isPartner, evc, tgtExpr as CreateObjectExpression).not()) return@map Unit
                                            }
                                        }
                                    }
                                    } finally {
                                        m2mExecution.unitStack.removeLast()
                                    }
                                } else {
                                    // as QVT, a false 'when' means the rule does not apply; trace only, as for a relation (MT-Q29)
                                    m2mExecution.evaluationTrace("when clause evaluated to false for target domain ref '${m2mExecution.targetDomainRef.value}' of rule '${rule.name}'.")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * B5 (David 28 Dec 2026), enforce: every 'when' a binding used is evaluated again on the final models, as check would;
     * an answer, or a value a call bound, that changed is an ERROR (a later step changed what the 'when' asked about)
     */
    private fun recheckUsedWhens(m2mExecution: M2mTransformExecution) {
        m2mExecution.recheck = true
        try {
            val seen = mutableListOf<M2mTransformExecution.UsedWhen>()
            for (u in m2mExecution.usedWhens.toList()) {
                val values = u.evc.allVisibleNamedValues()
                if (seen.any { o -> o.rule === u.rule && o.whenExpression === u.whenExpression && o.evc.allVisibleNamedValues().let { ov -> ov.keys == values.keys && ov.all { (k, v) -> M2mTraceKey.same(v, values[k]!!) } } }) continue
                seen.add(u)
                val (holds, after) = executeWhen(m2mExecution, u.rule, u.whenExpression, u.evc)
                val bound = after.allVisibleNamedValues().filterKeys { null == u.evc.getOrInParent(it) }
                val sameBound = holds.not() || (bound.keys == u.bound.keys && bound.all { (k, v) -> M2mTraceKey.same(v, u.bound[k]!!) })
                // DP65a: a 'when' whose binding calls had no partner yet is not a final 'false': a partner that appeared later gave a further binding
                if (u.holds.not() && holds && appliedAsFurtherBinding(m2mExecution, u, after)) continue
                if (holds != u.holds || sameBound.not()) {
                    val what = when {
                        holds != u.holds -> "it ${if (u.holds) "held" else "did not hold"} when enforce used it, but ${if (holds) "holds" else "does not hold"} on the final models"
                        else -> "a call in it bound a different value on the final models than when enforce used it"
                    }
                    m2mExecution.issues.error(null, M2mTransformIssues.M2M_112_WHEN_CHANGED, "The 'when' of rule '${u.rule.name.value}' changed during enforce: $what: ${whenText(u.rule, u.whenExpression)}")
                }
            }
        } finally {
            m2mExecution.recheck = false
        }
    }

    /** DP65a: a binding of [u]'s rule with the source values of [u] and the partners its binding calls bind on the final models ([after]) was applied */
    private fun appliedAsFurtherBinding(m2mExecution: M2mTransformExecution, u: M2mTransformExecution.UsedWhen, after: EvaluationContext): Boolean {
        val sites = bindingCallSites(m2mExecution, u.rule)
        if (sites.isEmpty()) return false
        val partners = sites.map { (_, v) -> Pair(v, after.getOrInParent(v) ?: return false) }
        val values = u.evc.allVisibleNamedValues()
        return m2mExecution.whenPartnerBindings.any { b ->
            b.rule === u.rule &&
                b.matched.all { (k, v) -> values[k]?.let { M2mTraceKey.same(it, v) } ?: true } &&
                partners.all { (v, o) -> b.partners[v]?.let { M2mTraceKey.same(it, o) } ?: false }
        }
    }

    /**
     * DP52a (David 30 Dec 2026), enforce: the target template of every binding of a relation that enforce applied is matched again on the final target model;
     * a target that no longer matches is an ERROR naming the binding and the bindings whose steps changed the object.
     * An entry recorded for several rules (an extended rule) is matched with the rule that was applied, the one that extends the others.
     */
    private fun recheckAppliedTargets(m2mExecution: M2mTransformExecution, partners: M2mTargetPartners) {
        val td = m2mExecution.targetDomainRef
        val tgtOg = m2mExecution.targetAccessorMutator
        val byId = mutableMapOf<Int, MutableList<Pair<M2mTransformRule, Int>>>()
        val noId = mutableListOf<Pair<M2mTransformRule, Int>>()
        m2mExecution.records.forEach { (rule, rec) ->
            rec.alternatives.indices.forEach { i ->
                val id = rec.entryIds[i]
                if (MappingRecord.NO_ID == id) noId.add(Pair(rule, i)) else byId.getOrPut(id) { mutableListOf() }.add(Pair(rule, i))
            }
        }
        val entries = byId.values.map { group ->
            group.firstOrNull { (r, _) -> group.none { (o, _) -> o !== r && o.extendsRule(r) { m2mExecution.ruleNamed(it) } } } ?: group.first()
        } + noId
        for ((rule, i) in entries) {
            val relation = rule as? M2MTransformRelation ?: continue
            val rec = m2mExecution.records[rule] ?: continue
            val alt = rec.alternatives[i]
            val target = alt[td] ?: continue
            if (tgtOg.isNothing(target)) continue
            val tgtTemplate = relation.findOwnedDomainTemplateOrNull(td)?.rhs as? ObjectTemplate ?: continue
            val bindingText = "the binding of '${relation.name.value}' for " + alt.filterKeys { it != td }.entries.joinToString { (d, v) -> valueText(m2mExecution.domainAccessorMutator[d] ?: tgtOg, v) }
            if (partners.isAborted(bindingText)) continue
            // only another binding's step can change what this binding matched (a template that never matched, e.g. a part only a mapping constructs, is not re-checked here)
            val others = partners.touchedBy(target).filter { it.second != bindingText }
            if (others.isEmpty()) continue
            val params = rec.arguments.getOrNull(i) ?: emptyMap()
            val stillMatches = deferringUnbound(m2mExecution) {
                // the source variables of the binding, from its source objects, then the target template on the final target object
                var vars: List<Map<String, TypedObject>> = listOf(params)
                for ((dr, srcObj) in alt) {
                    if (dr == td) continue
                    val og = m2mExecution.domainAccessorMutator[dr] ?: continue
                    val tpl = relation.findOwnedDomainTemplateOrNull(dr)?.rhs as? ObjectTemplate ?: continue
                    vars = vars.flatMap { v ->
                        quietly(og) { matchVariablesFromObjectTemplate(m2mExecution, EvaluationContext.of(v), tpl, og, srcObj) }.alternatives.filter { it.isMatch }.map { v + it.matchedVariables }
                    }
                }
                vars.isEmpty() || vars.any { v -> quietly(tgtOg) { matchVariablesFromObjectTemplate(m2mExecution, EvaluationContext.of(v), tgtTemplate, tgtOg, target).isMatch } }
            }
            if (stillMatches) continue
            val by = others.groupBy { it.second }.entries.joinToString("; ") { (b, ps) -> "$b set ${ps.joinToString { "'${it.first}'" }}" }
            m2mExecution.issues.error(
                null, M2mTransformIssues.M2M_121_BINDING_NO_LONGER_MATCHES,
                "The target '${target.type.typeName.value}' of $bindingText no longer matches its template at the end of enforce: $by."
            )
        }
    }

    /** the source objects of a binding of 'rule': the value of each source domain's variable */
    private fun bindingSourceObjects(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, vars: TemplateMatchResult): Map<DomainReference, TypedObject> =
        rule.domainSignature.filter { it.domainRef != m2mExecution.targetDomainRef }
            .mapNotNull { ds -> vars.matchedVariables[ds.variable.name.value]?.let { Pair(ds.domainRef, it) } }.toMap()

    /**
     * B2 and nested waits (1') (David 28 Dec 2026), enforce: a top binding waits if its 'when' waited, or, before anything is built,
     * if a 'when' that its 'where' calls would meet must wait (pre-evaluation; calls about an ancestor binding are deferred).
     * A binding reached through 'where' waits only if its 'when' waited (see [postponeOrReport]).
     */
    private fun waitsForAnswer(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>, whenResult: Pair<Boolean, EvaluationContext>): Boolean {
        if (m2mExecution.checkOnly) return false
        val waited = m2mExecution.whenWaited
        m2mExecution.whenWaited = false
        return when {
            waited -> true
            whenResult.first.not() -> false
            m2mExecution.unitStack.isNotEmpty() -> false
            whereReachesCallWhen(m2mExecution, rule).not() -> false
            else -> {
                // a look ahead only: what it would report is reported when the unit is applied
                val before = m2mExecution.issues.all
                val accessorBefore = m2mExecution.domainAccessorMutator.values.distinct().map { Pair(it, it.issues.all) }
                try {
                    preEvaluateNestedWaits(m2mExecution, rule, source, whenResult.second)
                } finally {
                    LanguageIssueKind.entries.forEach { k ->
                        m2mExecution.issues.dropIssuesRaisedSince(k, before)
                        accessorBefore.forEach { (am, b) -> am.issues.dropIssuesRaisedSince(k, b) }
                    }
                }
            }
        }
    }

    /** whether a rule that the 'where' of 'rule' reaches (directly or further, or a rule extending one of them) has a 'when' with a call: only then can the unit of 'rule' wait for it */
    private fun whereReachesCallWhen(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): Boolean = m2mExecution.whereReachesCallWhen.getOrPut(rule) {
        val seen = mutableSetOf<M2mTransformRule>()
        val todo = ArrayDeque<M2mTransformRule>().also { it.add(rule) }
        var found = false
        while (todo.isNotEmpty() && found.not()) {
            val pr = todo.removeFirst() as? M2mTransformPatternRule ?: continue
            for (w in pr.where) {
                val called = m2mExecution.ruleFor(w) ?: continue
                val candidates = listOf(called) + m2mExecution.targetTransform.allRule.filter { e -> e !== called && e.extendsRule(called) { m2mExecution.ruleNamed(it) } }
                for (c in candidates) {
                    if (seen.add(c).not()) continue
                    if (M2mWhenCalls.hasCall((c as? M2mTransformPatternRule)?.when_)) found = true
                    todo.add(c)
                }
            }
        }
        found
    }

    /**
     * a binding of 'rule' starts to be applied (its template is built next): pushed on the unit stack.
     * Nested waits (1'): a binding of the unit that a 'when' of the same unit already asked about (not as an ancestor) is an ERROR.
     */
    private fun enterUnitBinding(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, unitKey: Pair<M2mTransformRule, Map<DomainReference, TypedObject>>) {
        if (m2mExecution.unitStack.isEmpty()) {
            m2mExecution.unitBuilt.clear()
            m2mExecution.unitAsked.clear()
        } else {
            val asked = m2mExecution.unitAsked.firstOrNull { (r, src) ->
                (rule === r || rule.extendsRule(r) { m2mExecution.ruleNamed(it) }) && src.keys == unitKey.second.keys && src.all { (d, v) -> M2mTraceKey.same(v, unitKey.second[d]!!) }
            }
            if (null != asked) reportSiblingCall(m2mExecution, asked.first, asked.second)
            m2mExecution.unitBuilt.add(unitKey)
        }
        m2mExecution.unitStack.add(unitKey)
    }

    private fun reportSiblingCall(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>) {
        val top = m2mExecution.unitStack.firstOrNull()?.first?.name?.value ?: "?"
        m2mExecution.issues.error(
            null, M2mTransformIssues.M2M_111_WHEN_CALL_INSIDE_OWN_UNIT,
            "A 'when' asks whether rule '${rule.name.value}' holds for ${source.entries.joinToString { (dr, v) -> "${dr.value}: ${valueText(m2mExecution.domainAccessorMutator[dr]!!, v)}" }}, a binding that the same unit of rule '$top' builds beside it or later, not one of its callers: the answer would depend on the order inside the unit."
        )
    }


    private fun mappingBindingText(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>): String =
        "the binding of '${rule.name.value}' for " + source.entries.joinToString { (d, v) -> valueText(m2mExecution.domainAccessorMutator[d] ?: m2mExecution.targetAccessorMutator, v) }

    /**
     * #93 (David 30 Dec 2026): the target of a mapping written as 'T(..) { .. }' finds its existing partner by the rules of a relation's target
     * (references identity at its place, 'idn' key, pivots; after a wait for a place, an object anywhere that already has the values).
     * The object [built] by the expression is the candidate: its identity is computed from its constructor arguments, and it is dropped if a partner is found.
     * Gives the partner (its constructor arguments updated), or [built] if there is none, or null after an ERROR for the binding.
     */
    private fun mappingPartner(
        m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, TypedObject>,
        tgtExpr: Expression, built: TypedObject, evc: EvaluationContext
    ): TypedObject? {
        val partners = m2mExecution.targetPartners
        val og = m2mExecution.targetAccessorMutator
        if (null == partners || m2mExecution.checkOnly || tgtExpr !is CreateObjectExpression || og.isNothing(built)) return built
        val bindingText = mappingBindingText(m2mExecution, rule, source)
        val type = og.typeFor(og.untyped(built), built.type)
        val args = quietly(og) { tgtExpr.constructorArguments.associate { a -> Pair(a.variable.name, og.getProperty(built, a.variable.name)) } }
        val pivotNames = rule.pivot.map { it.name.value }.toSet()
        val pivotValues = (tgtExpr.constructorArguments + tgtExpr.propertyAssignments).mapNotNull { a ->
            (a.rhs as? RootExpression)?.name?.takeIf { it in pivotNames }?.let { n -> evc.getOrInParent(n)?.let { Pair(a.variable.name, it) } }
        }.toMap()
        // whether an object already has the values the expression gives (the expression read as a template, R2)
        fun matches(o: TypedObject, read: (String) -> TypedObject) = quietly(og) {
            tgtExpr.constructorArguments.all { a -> AglValueEquality.equalIn(og, og.untyped(read(a.variable.name)), og.untyped(args[a.variable.name]!!)) } &&
                    tgtExpr.propertyAssignments.all { a -> AglValueEquality.equalIn(og, og.untyped(read(a.variable.name)), og.untyped(evaluate(m2mExecution, og, evc, a.rhs))) }
        }
        val fullMatch = { o: TypedObject -> matches(o) { n -> og.getProperty(o, n) } }
        // DP58e Z3: an input object judged as it was before the run
        val fullMatchBefore = { o: TypedObject -> og.typeFor(og.untyped(o), o.type).conformsTo(type) && matches(o) { n -> partners.valueBefore(o, n, false) ?: og.getProperty(o, n) } }
        val place = m2mExecution.placeStack.lastOrNull()
        // DP58e Z2-Z4: the partner of a binding applied as top
        val isTop = null == place && m2mExecution.unitStack.size <= 1
        val answer = when {
            isTop -> {
                // enforce's choice of P (i), (ii): of several matches, the partner of the choice that check accepts
                val preferred = m2mExecution.preferredTopPartner(rule, source.filterKeys { it != m2mExecution.targetDomainRef })
                partners.findTop(
                    type, args, null, null, pivotValues, fullMatchBefore, { o -> og.typeFor(og.untyped(o), o.type).conformsTo(type) && fullMatch(o) },
                    preferred?.let { p -> { o: TypedObject -> og.untyped(o) === og.untyped(p) } }
                )
            }
            else -> partners.find(type, args, place?.first, place?.second, pivotValues, fullMatch)
        }
        return when (answer) {
            is PartnerAnswer.Found -> {
                partners.matched(answer.partner)
                val ok = updateMappingPartnerValues(m2mExecution, answer.partner, args, bindingText)
                if (ok) answer.partner else null
            }

            is PartnerAnswer.None -> {
                partners.built(built, place?.first)
                if (isTop) partners.builtForTop(built, null, null)
                built
            }

            // DP99a (deletion switch on): the built object replaces the partner of another type
            is PartnerAnswer.Replace -> {
                partners.built(built, place?.first)
                if (isTop) partners.builtForTop(built, null, null)
                partners.replaced(answer.old, built)
                built
            }

            is PartnerAnswer.Failed -> {
                m2mExecution.issues.error(null, answer.code, answer.message)
                partners.aborted(bindingText)
                null
            }
        }
    }

    /**
     * The '{ .. }' block of a mapping's target 'T(..) { p := e }' on the object [obj] the mapping built, or on its existing partner ([isPartner], #93, see
     * [updateMappingPartnerValues]). DP109a, DP110a (S9, S10): an assignment whose value reads a lookup of the target that may still change waits, as a
     * property of a relation's target does: the property is set when its wait ends; a value for a property that already waits is a wish. False after an ERROR.
     */
    private fun setMappingProperties(
        m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, TypedObject>, obj: TypedObject, isPartner: Boolean,
        evc: EvaluationContext, expression: CreateObjectExpression
    ): Boolean {
        val og = m2mExecution.targetAccessorMutator
        val interp = interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount)
        val waits = if (null == m2mExecution.targetPartners) null else lookupWaitsFor(m2mExecution, rule)
        if (null == waits) return when {
            isPartner -> updateMappingPartner(m2mExecution, rule, source, obj, expression.propertyAssignments, evc)
            else -> true.also { interp.propertyAssignmentBlock(evc, obj, expression.propertyAssignments) }
        }
        val bindingText = mappingBindingText(m2mExecution, rule, source)
        val partnerValues = mutableMapOf<String, TypedObject>()
        for (a in expression.propertyAssignments) {
            val evaluate: () -> Pair<TypedObject, LookupReads> = { ->
                recordingLookupReadsOf(og) { if (isPartner) evaluate(m2mExecution, og, evc, a.rhs) else interp.assignedValue(evc, obj, a) }
            }
            val apply: (TypedObject) -> Unit = when {
                isPartner -> { v -> updateMappingPartnerValues(m2mExecution, obj, mapOf(a.variable.name to v), bindingText) }
                else -> { v -> storeBuiltMappingValue(m2mExecution, interp, obj, a, v, bindingText) }
            }
            val (value, reads) = evaluate()
            if (waits.propertyValue(obj, a.variable.name, reads, evaluate, apply, bindingText)) continue
            if (isPartner) partnerValues[a.variable.name] = value else storeBuiltMappingValue(m2mExecution, interp, obj, a, value, bindingText)
        }
        return isPartner.not() || updateMappingPartnerValues(m2mExecution, obj, partnerValues, bindingText)
    }

    /** as [setMappingProperties]; a value evaluated by suspending is not recorded by lookup type: a lookup read in it counts as one of any type */
    private suspend fun setMappingPropertiesSuspend(
        m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, TypedObject>, obj: TypedObject, isPartner: Boolean,
        evc: EvaluationContext, expression: CreateObjectExpression
    ): Boolean {
        val og = m2mExecution.targetAccessorMutator
        val interp = interpreter(m2mExecution, og, m2mExecution.targetValueCheck, m2mExecution::errorsRaisedCount)
        val waits = if (null == m2mExecution.targetPartners) null else lookupWaitsFor(m2mExecution, rule)
        if (null == waits) return when {
            isPartner -> updateMappingPartner(m2mExecution, rule, source, obj, expression.propertyAssignments, evc)
            else -> true.also { interp.propertyAssignmentBlockSuspend(evc, obj, expression.propertyAssignments) }
        }
        val bindingText = mappingBindingText(m2mExecution, rule, source)
        val partnerValues = mutableMapOf<String, TypedObject>()
        for (a in expression.propertyAssignments) {
            // the value is evaluated again, not suspending, when its wait ends
            val evaluate: () -> Pair<TypedObject, LookupReads> = { ->
                recordingLookupReadsOf(og) { if (isPartner) evaluate(m2mExecution, og, evc, a.rhs) else interp.assignedValue(evc, obj, a) }
            }
            val apply: (TypedObject) -> Unit = when {
                isPartner -> { v -> updateMappingPartnerValues(m2mExecution, obj, mapOf(a.variable.name to v), bindingText) }
                else -> { v -> storeBuiltMappingValue(m2mExecution, interp, obj, a, v, bindingText) }
            }
            val pendingBefore = og.pendingReadCount
            val lookupsBefore = og.lookupReadCount
            val value = if (isPartner) evaluateSuspend(m2mExecution, og, evc, a.rhs) else interp.assignedValueSuspend(evc, obj, a)
            val reads = LookupReads(if (og.lookupReadCount != lookupsBefore) listOf(StdLibDefault.AnyType) else emptyList(), og.pendingReadCount != pendingBefore)
            if (waits.propertyValue(obj, a.variable.name, reads, evaluate, apply, bindingText)) continue
            if (isPartner) partnerValues[a.variable.name] = value else {
                interp.storeAssignedValueSuspend(obj, a, value)
                m2mExecution.targetPartners?.let { p ->
                    p.conflictingSet(obj, a.variable.name, value, bindingText)
                    p.touched(obj, a.variable.name, bindingText, value)
                }
            }
        }
        return isPartner.not() || updateMappingPartnerValues(m2mExecution, obj, partnerValues, bindingText)
    }

    /**
     * a value of the '{ .. }' block of a mapping's target on the object the binding built: stored, and recorded as this binding's value, so that another
     * binding that gives the object (as its partner, #93) a different value is the F13 ERROR, as for a relation's target
     */
    private fun storeBuiltMappingValue(
        m2mExecution: M2mTransformExecution, interp: ExpressionsInterpreterOverTypedObjectCombined, obj: TypedObject, a: VariableAssignmentStatement, value: TypedObject, bindingText: String
    ) {
        interp.storeAssignedValue(obj, a, value)
        m2mExecution.targetPartners?.let { p ->
            p.conflictingSet(obj, a.variable.name, value, bindingText)
            p.touched(obj, a.variable.name, bindingText, value)
        }
    }

    /** DP109a, DP110a: [body]'s value with what it read through [og]: the types of the lookups, and whether it read a property that waits for one */
    private fun recordingLookupReadsOf(og: ObjectGraphAccessorMutator, body: () -> TypedObject): Pair<TypedObject, LookupReads> {
        val pendingBefore = og.pendingReadCount
        val (v, types) = og.recordingLookupReads(body)
        return Pair(v, LookupReads(types.distinct(), og.pendingReadCount != pendingBefore))
    }

    /** #93: sets the property assignments of a mapping's target on its existing partner (see [updateMappingPartnerValues]); false after an ERROR */
    private fun updateMappingPartner(
        m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>,
        partner: TypedObject, assignments: List<net.akehurst.language.expressions.api.VariableAssignmentStatement>, evc: EvaluationContext
    ): Boolean {
        val og = m2mExecution.targetAccessorMutator
        // DP112b: the evaluation whose result each value is, for the write that stores it
        val evaluations = mutableMapOf<String, Long>()
        val values = assignments.associate { a -> Pair(a.variable.name, evaluate(m2mExecution, og, evc, a.rhs).also { evaluations[a.variable.name] = og.lastEvaluation }) }
        return updateMappingPartnerValues(m2mExecution, partner, values, mappingBindingText(m2mExecution, rule, source), evaluations)
    }

    /**
     * #93: gives the existing [partner] the [values]: one it already has is not changed; a differing 'val' is the Q11 ERROR (M2M-117);
     * another binding's different value is the F13 ERROR (M2M-118). False after an ERROR (nothing more is set).
     */
    private fun updateMappingPartnerValues(
        m2mExecution: M2mTransformExecution, partner: TypedObject, values: Map<String, TypedObject>, bindingText: String, evaluations: Map<String, Long> = emptyMap()
    ): Boolean {
        val partners = m2mExecution.targetPartners ?: return true
        val og = m2mExecution.targetAccessorMutator
        val type = og.typeFor(og.untyped(partner), partner.type)
        for ((name, value) in values) {
            partners.conflictingSet(partner, name, value, bindingText)?.let { other ->
                m2mExecution.issues.error(null, M2mTransformIssues.M2M_118_CONFLICTING_VALUES, "Property '$name' of '${type.typeName.value}' is given a different value by $bindingText than by $other.")
                partners.aborted(bindingText)
                return false
            }
            val current = quietly(og) { og.getProperty(partner, name) }
            if (AglValueEquality.equalIn(og, og.untyped(current), og.untyped(value))) continue
            val prop = type.findAllResolvedPropertyOrNull(net.akehurst.language.types.api.PropertyName(name))
            if (null != prop && prop.isReadOnly && og.isNothing(current).not()) {
                m2mExecution.issues.error(null, M2mTransformIssues.M2M_117_VAL_DIFFERS, "Property '$name' of the existing '${type.typeName.value}' is 'val' and has another value than $bindingText gives it; the object is left unchanged.")
                partners.aborted(bindingText)
                return false
            }
            partners.touched(partner, name, bindingText, value)
            // DP112b: the write that stores an evaluation's result directly
            val storing = og.beginStoringResultOf(evaluations[name] ?: 0L)
            try {
                og.setProperty(partner, name, value)
            } finally {
                og.endStoringResultOf(storing)
            }
        }
        return true
    }

    /**
     * DP58e Z1-Z4 (David 30 Dec 2026): a binding applied as top, in enforce (its unit alone on the stack, no place from a caller; an extending rule chosen
     * in place of a top rule has the top role, X7): it never waits for another binding to place its object, and its partner is searched as Z2-Z4 say
     * ([TargetPartners.findTop])
     */
    private fun isTopSearch(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation): Boolean {
        if (m2mExecution.checkOnly || null == m2mExecution.targetPartners) return false
        // the binding's own unit is on the stack while its target is built: one entry means it is applied as top
        if (m2mExecution.unitStack.size > 1 || null != m2mExecution.placeStack.lastOrNull()) return false
        // DP58e Z2-Z4: also with an owner given by the template (then the candidates are the input objects in that owner)
        return rule.findOwnedDomainTemplateOrNull(m2mExecution.targetDomainRef)?.rhs is ObjectTemplate
    }

    /** runs [body] as a look only: the issues it raises are dropped */
    private inline fun <T> quietly(og: ObjectGraphAccessorMutator, body: () -> T): T {
        val before = og.issues.all
        try {
            return body()
        } finally {
            LanguageIssueKind.entries.forEach { k -> og.issues.dropIssuesRaisedSince(k, before) }
        }
    }

    /** a top binding that waits is applied later; a binding reached through 'where' that waits asks about a binding of its own unit that is not an ancestor: an ERROR */
    private fun postponeOrReport(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>, ruleArguments: Map<String, TypedObject>) {
        when {
            m2mExecution.unitStack.isEmpty() -> {
                m2mExecution.evaluationTrace("rule '${rule.name.value}' waits for an answer of its 'when' (or of a 'when' its 'where' calls meet), it is applied later.")
                m2mExecution.postponedUnits.add(M2mTransformExecution.PostponedUnit(rule, source.mapValues { listOf(it.value) }, ruleArguments))
            }

            else -> m2mExecution.issues.error(
                null, M2mTransformIssues.M2M_111_WHEN_CALL_INSIDE_OWN_UNIT,
                "The 'when' of rule '${rule.name.value}' for ${source.entries.joinToString { (dr, v) -> "${dr.value}: ${valueText(m2mExecution.domainAccessorMutator[dr]!!, v)}" }} cannot be answered while the rule '${m2mExecution.unitStack.first().first.name.value}' that it is called for is applied: it asks about a binding of the same unit that is not one of its callers."
            )
        }
    }

    /**
     * nested waits (1'): true if a 'when' that the 'where' calls of 'rule' would meet (for its binding 'source', variables 'evc') must wait.
     * Only source values are needed (M2M-108); calls about a binding on the way down (an ancestor) are deferred, they are answered in place.
     */
    private fun preEvaluateNestedWaits(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>, evc: EvaluationContext): Boolean {
        val pr = rule as? M2mTransformPatternRule ?: return false
        if (pr.where.isEmpty()) return false
        val td = m2mExecution.targetDomainRef
        m2mExecution.preEvaluationPath.add(Pair(rule, source))
        try {
            for (w in pr.where) {
                val called = m2mExecution.ruleFor(w) ?: continue
                val candidates = (listOf(called) + m2mExecution.targetTransform.allRule.filter { e -> e !== called && e.extendsRule(called) { m2mExecution.ruleNamed(it) } })
                    .filterIsInstance<M2mTransformPatternRule>()
                val tdOg = m2mExecution.domainAccessorMutator[td] ?: continue
                val ruleArgs = w.ruleArgumentByName.entries.associate { Pair(it.key.value, evaluate(m2mExecution, tdOg, evc, it.value)) }
                val values = w.domainArgumentByDomain.filterKeys { it != td }.entries.associate { (dr, ex) ->
                    val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
                    val v = inSourceDomain(m2mExecution, dr, og) { evaluate(m2mExecution, og, evc, ex) }
                    val elements = when {
                        og.isNothing(v) -> emptyList()
                        w is RuleWhereForAll && v.type.isCollection -> mutableListOf<TypedObject>().also { l -> og.forEachIndexed(v) { _, el -> l.add(el) } }
                        else -> listOf(v)
                    }
                    Pair(dr, elements)
                }
                val combinations: List<Map<DomainReference, TypedObject>> = when (w) {
                    is RuleWhereForAll -> (0 until (values.values.maxOfOrNull { it.size } ?: 0)).map { i -> values.mapNotNull { (dr, l) -> l.getOrNull(i)?.let { Pair(dr, it) } }.toMap() }
                    else -> values.mapValues { it.value }.cartesianProduct()
                }
                for (combination in combinations) {
                    if (m2mExecution.preEvaluationPath.any { (r, src) -> r === called && src.keys == combination.keys && src.all { (d, v) -> M2mTraceKey.same(v, combination[d]!!) } }) continue
                    for (r in candidates) {
                        val (applying, waited) = applyingAlternatives(m2mExecution, r, combination, ruleArgs)
                        if (waited) return true
                        for (after in applying) {
                            if (preEvaluateNestedWaits(m2mExecution, r, combination, after)) return true
                        }
                    }
                }
            }
            return false
        } finally {
            m2mExecution.preEvaluationPath.removeLast()
            m2mExecution.whenWaited = false
        }
    }

    private inline fun executeRelationInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        matchSourceVariables: (m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Map<DomainReference, TemplateMatchAlternatives>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>,
        executeRelationMainBody: (m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, srcMatch: Map<DomainReference, TemplateMatchResult>, varsAfterWhen: EvaluationContext, whereSteps: List<ExecutionStepCombined>) -> Unit
    ) {
        // IV1: a source property expression using a variable that another template (or a rule parameter) binds is compared once the sources are matched
        val domToListOfAlts = deferringUnbound(m2mExecution) { matchSourceVariables(m2mExecution, rule, source, ruleArguments) }
        when {
            domToListOfAlts.isEmpty() -> m2mExecution.warnIssue("No matches found in source domains for rule '${rule.name}'.")
            else -> {
                val altSources = domToListOfAlts
                    .map { (k, v) -> Pair(k, v.alternatives) }
                    .toMap()
                    .cartesianProduct()
                when {
                    altSources.isEmpty() -> emptyList<Unit>() //no match for this rule - a valid situation
                    else -> altSources.map { alt ->
                        val allVars = alt.values.merge()
                        // DP55a, DP66a: the top binding is tried, whatever comes of it (it counts as a unit not finished until then)
                        try {
                            if (allVars.isMatch.not()) return@map Unit // a variable shared by domains has different values: no match
                            if (deferredHoldInternal(allVars.deferred, EvaluationContext.of(ruleArguments + allVars.matchedVariables), evaluate).not()) return@map Unit
                            // DP65a (David 30 and 31 Dec 2026): with 'when' calls that bind partners, each combination of partners gives a binding (the binding includes them)
                            val sites = bindingCallSites(m2mExecution, rule)
                            if (sites.isEmpty() && isAlreadyApplied(m2mExecution, rule, allVars, parameterArguments(rule) { ruleArguments[it] })) return@map Unit
                            val evcForWhen = EvaluationContext.of(ruleArguments + allVars.matchedVariables + givenTargetVariables(m2mExecution, rule, source))
                            val unitKey = Pair<M2mTransformRule, Map<DomainReference, TypedObject>>(rule, bindingSourceObjects(m2mExecution, rule, allVars))
                            if (isErroredTopBinding(m2mExecution, rule, unitKey.second)) return@map Unit
                            val recordsBefore = m2mExecution.records[rule]?.alternatives?.size ?: 0
                            // the search for the combinations, depth first in the order of the calls: a frame fixes the partners of the calls before
                            // call 'i' and holds the partners of call 'i' already taken with them
                            val frames = mutableListOf(BindingSearchFrame(0, emptyMap()))
                            var firstAsk = true
                            while (frames.isNotEmpty()) {
                                val f = frames.last()
                                val site = sites.getOrNull(f.i)
                                m2mExecution.whenWaited = false
                                val errorsBeforeWhen = m2mExecution.errorsRaisedCount()
                                val whenResult = rule.when_?.let { w ->
                                    askingAs(m2mExecution, unitKey) {
                                        m2mExecution.forcedPartners.putAll(f.fixed)
                                        site?.let { m2mExecution.excludedPartners[it.first] = f.taken.toList() }
                                        try {
                                            executeWhen(m2mExecution, rule, w, evcForWhen)
                                        } finally {
                                            f.fixed.keys.forEach { m2mExecution.forcedPartners.remove(it) }
                                            site?.let { m2mExecution.excludedPartners.remove(it.first) }
                                        }
                                    }
                                } ?: Pair(true, evcForWhen)
                                if (whenResult.first.not() && m2mExecution.errorsRaisedCount() > errorsBeforeWhen) markErroredTopBinding(m2mExecution, rule, unitKey.second)
                                val wasFirst = firstAsk
                                firstAsk = false
                                when {
                                    // B2 / nested waits (1'): the binding (a unit, with the bindings its 'where' calls reach) waits for an answer;
                                    // a later partner of a binding call gives a further binding (DP65a), so only the first question postpones the unit
                                    waitsForAnswer(m2mExecution, rule, unitKey.second, whenResult) -> {
                                        if (wasFirst) postponeOrReport(m2mExecution, rule, unitKey.second, ruleArguments)
                                        frames.removeLast()
                                        continue
                                    }

                                    whenResult.first.not() -> {
                                        if (wasFirst) m2mExecution.evaluationTrace("when clause evaluated to false for target domain ref '${m2mExecution.targetDomainRef.value}' of rule '${rule.name}'.")
                                        frames.removeLast()
                                        continue
                                    }
                                }
                                if (null != site) {
                                    // DP65a: the partner of call 'i'; the next search leaves it out
                                    val bound = whenResult.second.getOrInParent(site.second)
                                    if (null == bound || f.taken.any { M2mTraceKey.same(it, bound) }) {
                                        frames.removeLast()
                                        continue
                                    }
                                    f.taken.add(bound)
                                    if (f.i < sites.lastIndex) {
                                        frames.add(BindingSearchFrame(f.i + 1, f.fixed + Pair<RuleCall, TypedObject>(site.first, bound)))
                                        continue
                                    }
                                } else frames.removeLast()
                                // a binding: one combination of partners (or the only binding, without binding calls)
                                val keyVars = sites.fold(allVars) { acc, (_, v) -> whenResult.second.getOrInParent(v)?.let { acc.withVariable("§when $v", it) } ?: acc }
                                if (sites.isEmpty() || isAlreadyApplied(m2mExecution, rule, keyVars, parameterArguments(rule) { ruleArguments[it] }).not()) {
                                    markApplied(m2mExecution, rule, keyVars, parameterArguments(rule) { ruleArguments[it] })
                                    if (sites.isNotEmpty()) m2mExecution.whenPartnerBindings.add(
                                        M2mTransformExecution.WhenPartnerBinding(rule, allVars.matchedVariables, sites.mapNotNull { (_, v) -> whenResult.second.getOrInParent(v)?.let { Pair(v, it) } }.toMap())
                                    )
                                    val whereClauseSteps = compileRelationWhereClause(m2mExecution, rule, whenResult.second)
                                    enterUnitBinding(m2mExecution, rule, unitKey)
                                    m2mExecution.bodyWaitedForLookup = false
                                    try {
                                        executeRelationMainBody(m2mExecution, rule, alt, whenResult.second, whereClauseSteps)
                                    } finally {
                                        m2mExecution.unitStack.removeLast()
                                    }
                                    // DP109a: a constructor value of the root object read a lookup of the target that may still change: nothing was built,
                                    // the unit waits and is applied later (as a #93 wait)
                                    if (m2mExecution.bodyWaitedForLookup) {
                                        m2mExecution.bodyWaitedForLookup = false
                                        m2mExecution.appliedBindings[rule]?.remove(m2mExecution.bindingIdentity(bindingKeyAtPlace(m2mExecution, keyVars, parameterArguments(rule) { ruleArguments[it] })))
                                        postponeOrReport(m2mExecution, rule, unitKey.second, ruleArguments)
                                    }
                                }
                            }
                            // DP65a: a called application with binding calls is applied again in the further-binding rounds (a later partner gives a further binding)
                            if (sites.isNotEmpty()) rememberCalledApplication(m2mExecution, rule, source, ruleArguments, recordsBefore)
                        } finally {
                            markTopBindingTried(m2mExecution, rule, bindingSourceObjects(m2mExecution, rule, allVars))
                            // DP110a: a property whose lookup can no longer change is set once its unit is finished
                            if (m2mExecution.unitStack.isEmpty() && (m2mExecution.pendingLookups.isNotEmpty() || m2mExecution.pendingSteps.isNotEmpty())) settlePendingLookups(m2mExecution, false)
                        }

                    }
                }
            }
        }
    }

    /**
     * R2 (B25-E, David 28 Dec 2026; Part III, matching): a table row value built by an expression is read as a template, not compared by '==':
     * - a row value written as an object construction 'T(..) { p := e }' matches a value whose runtime type conforms to T
     *   and whose given properties (constructor arguments and assignments) match, each read the same way;
     * - another object built by the row's expression (e.g. a function result) matches an object of the same type whose stored properties all match;
     * - any other value is compared by '==' (one equality; B25a's comparison by property values is dropped).
     */
    private fun tableValueEqual(og: ObjectGraphAccessorMutator, value: TypedObject, rowExp: Expression?, rowValue: TypedObject): Boolean =
        valueMatchesBuilt(og, resolvedOrSelf(og, value), rowExp, resolvedOrSelf(og, rowValue), mutableSetOf())

    /** a resolved AsmReference stands for the object it refers to, as reading the property gives it */
    private fun resolvedOrSelf(og: ObjectGraphAccessorMutator, v: TypedObject): TypedObject = when (val s = v.self) {
        is AsmReference -> s.value?.let { og.toTypedObject(it, v.type) } ?: v
        else -> v
    }

    private fun isBuiltDataObject(og: ObjectGraphAccessorMutator, v: TypedObject): Boolean =
        og.isNothing(v).not() && og.typeFor(v.self, v.type).resolvedDefinitionOrNull is DataType

    private fun valueMatchesBuilt(og: ObjectGraphAccessorMutator, value: TypedObject, rowExp: Expression?, rowValue: TypedObject, visited: MutableSet<Pair<Any, Any>>): Boolean {
        if (value.self === rowValue.self) return true
        return when {
            rowExp is CreateObjectExpression && isBuiltDataObject(og, rowValue) -> {
                val rowType = og.typeFor(rowValue.self, rowValue.type)
                val valueType = og.typeFor(value.self, value.type)
                when {
                    og.isNothing(value) || valueType.conformsTo(rowType).not() -> false
                    else -> (rowExp.constructorArguments + rowExp.propertyAssignments).all { a ->
                        val n = a.variable.name
                        valueMatchesBuilt(og, resolvedOrSelf(og, og.getProperty(value, n)), a.rhs, resolvedOrSelf(og, og.getProperty(rowValue, n)), visited)
                    }
                }
            }

            isBuiltDataObject(og, rowValue) && og.isNothing(value).not() -> {
                val rowType = og.typeFor(rowValue.self, rowValue.type)
                val valueType = og.typeFor(value.self, value.type)
                when {
                    rowType.resolvedDefinitionOrNull?.qualifiedName != valueType.resolvedDefinitionOrNull?.qualifiedName -> false
                    visited.add(Pair(value.self, rowValue.self)).not() -> true // already being compared (a cycle)
                    else -> og.allResolvedPropertyOf(rowType).filter { it.isStored }.all { p ->
                        val n = p.name.value
                        valueMatchesBuilt(og, resolvedOrSelf(og, og.getProperty(value, n)), null, resolvedOrSelf(og, og.getProperty(rowValue, n)), visited)
                    }
                }
            }

            else -> og.equalTo(value, rowValue)
        }
    }

    private inline fun executeTableInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformTable,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ) {
        source.cartesianProduct().mapNotNull { srcAlt ->
            val mapping = rule.rowValueByDomain.firstNotNullOfOrNull { vs ->
                val srcValues = srcAlt.mapNotNull { (srcDomainRef, v) ->
                    val srcObjectGraph = m2mExecution.domainAccessorMutator[srcDomainRef] ?: error("ObjectGraph not found for domain '$srcDomainRef'")
                    val evc = EvaluationContext.of(emptyMap<String, TypedObject>()) //TODO: are there any variables !
                    val drExp = vs[srcDomainRef] ?: error("")
                    val value = evaluate(srcObjectGraph, evc, drExp)
                    val match = tableValueEqual(srcObjectGraph, v, drExp, value)
                    if (match) {
                        Pair(srcDomainRef, value)
                    } else {
                        null
                    }
                }
                // the row matches only if the value of every source domain matches
                if (srcValues.isEmpty() || srcValues.size != srcAlt.size) {
                    null
                } else {
                    val evc = EvaluationContext.of(emptyMap<String, TypedObject>()) //TODO: are there any variables !
                    val drExp = vs[m2mExecution.targetDomainRef] ?: error("")
                    val value = evaluate(m2mExecution.targetAccessorMutator, evc, drExp)
                    srcValues + Pair(m2mExecution.targetDomainRef, value)
                }
            }?.toMap()
            mapping?.let {
                m2mExecution.addRecord(rule, mapping, parameterArguments(rule) { ruleArguments[it] })
            }
        }
    }

    private inline fun matchSourceVariablesInternal(
        m2mExecution: M2mTransformExecution, //FIXME: only needed for 'issues' - just pass issues!
        rule: M2mTransformPatternRule,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives
    ): Map<DomainReference, TemplateMatchAlternatives> {
        // A13: matching starts with the rule's parameters bound (a parameter in a template is a value, not a variable)
        val initialEvc = EvaluationContext.of(parameterArguments(rule) { ruleArguments[it] })
        val srcDomainRefs = rule.domainSignatureByDomain.filterKeys { k -> k != m2mExecution.targetDomainRef }
        val results = srcDomainRefs.map { (srcDomainRef, srcDomainItem) ->
            val srcDomainType = rule.findOwnedDomainSignatureOrNull(srcDomainRef)?.variable?.type ?: error("Source domain type not found for domain '$srcDomainRef'")
            val srcOg = m2mExecution.domainAccessorMutator[srcDomainRef] ?: error("ObjectGraph not found for domain '$srcDomainRef'")
            val srcObjPat = rule.findOwnedDomainTemplateOrNull(srcDomainRef)?.rhs ?: error("No object pattern found for domain '$srcDomainRef'")
            // match variables from source domain
            val srcList = source[srcDomainRef] ?: error("No source object found for domain '$srcDomainRef'")
            //filter list to only those objects whoes types match this rule
            val filtered = srcList.filter { it.type.conformsTo(srcDomainType) }
            val alts = inSourceDomain(m2mExecution, srcDomainRef, srcOg) {
                filtered.map { src ->
                    matchVariablesFromRhs(m2mExecution, initialEvc, srcOg, src, srcObjPat)
                }.filter { it.isMatch }
            }
            Pair(srcDomainRef, TemplateMatchAlternatives(alts.flatMap { it.alternatives }))
        }
        // results contains, for each source domain, a list of alternative MatchResults
        return results.toMap()
    }

    private inline fun matchVariablesFromRhsInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        accessorMutator: ObjectGraphAccessorMutator,
        src: TypedObject,
        rhs: PropertyTemplateRhs,
        matchVariablesFromPropertyTemplateExpression: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, lhs: TypedObject, rhs: PropertyTemplateExpression) -> TemplateMatchResult,
        matchVariablesFromObjectTemplate: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, objectTemplate: ObjectTemplate, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject) -> TemplateMatchAlternatives,
        matchVariablesFromCollectionTemplate: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, collectionTemplate: CollectionTemplate, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject) -> TemplateMatchAlternatives
    ): TemplateMatchAlternatives =
        when (rhs) {
            is PropertyTemplateExpression -> {
                val mr = matchVariablesFromPropertyTemplateExpression(m2mExecution, evc, accessorMutator, src, rhs)
                // only keep the result if it is a match
                mr.takeIf { it.isMatch }?.let { TemplateMatchAlternatives(listOf(it)) } ?: TemplateMatchAlternatives(emptyList())
            }

            is ObjectTemplate -> matchVariablesFromObjectTemplate(m2mExecution, evc, rhs, accessorMutator, src)
            is CollectionTemplate -> matchVariablesFromCollectionTemplate(m2mExecution, evc, rhs, accessorMutator, src)
            else -> error("Unknown rhs type ${rhs::class}")
        }.let { tma ->
            rhs.identifier?.let { id ->
                tma.withVariable(id.value, src)
            } ?: tma
        }

    private inline fun matchVariablesFromPropertyTemplateExpressionInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        accessorMutator: ObjectGraphAccessorMutator,
        lhs: TypedObject,
        rhs: PropertyTemplateExpression,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TemplateMatchResult {
        // either :
        // 1) rhs is a free-variable with no value set, in which case set it to the lhs
        // 2) rhs is an expression with a value that matches the lhs
        val expr = rhs.expression
        return when {
            // A12: '$nothing' (as every '$' name) is a value, never a variable of the template
            expr is RootExpression && expr.name.startsWith("\$").not() && null == evc.getOrInParent(expr.name) -> {
                TemplateMatchResult(true, mapOf(expr.name to lhs))
            }

            // check mode (TX1 b): an expression using a variable without a value is compared once all domains are matched
            m2mExecution.deferUnboundTemplateExpressions && expr.freeVariables.any { !it.startsWith("\$") && null == evc.getOrInParent(it) } ->
                TemplateMatchResult(true, emptyMap(), listOf(TemplateDeferredCheck(accessorMutator, lhs, expr)))

            else -> {
                val value = evaluate(accessorMutator, evc, expr)
                val isMatch = M2mTransformInterpreterHelpers.referenceKeyEqualsOrNull(lhs, value) ?: tableValueEqual(accessorMutator, lhs, expr, value) // R2: a built object is read as a template
                TemplateMatchResult(isMatch, emptyMap())
            }
        }
    }

    private inline fun matchVariablesFromObjectTemplateInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        objectTemplate: ObjectTemplate,
        accessorMutator: ObjectGraphAccessorMutator,
        src: TypedObject,
        getProperty: (obj: TypedObject, name: String, asReference: Boolean) -> TypedObject,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives
    ): TemplateMatchAlternatives {
        // as QVT Relations: an object template matches only an object (not nothing) that conforms to the template's type
        val objType = objectTemplate.type
        return when {
            src.isNothing -> TemplateMatchAlternatives(emptyList())
            null != objType && src.type.conformsTo(objType).not() -> TemplateMatchAlternatives(emptyList())
            objectTemplate.propertyTemplate.isEmpty() -> TemplateMatchAlternatives(listOf(TemplateMatchResult.EMPTY()))
            else -> {
                val propTemplateMatches = objectTemplate.propertyTemplateByName.map { (k, v) ->
                    val rhsPat = v.rhs
                    // '&p == e' (EP73): matched against the reference of 'ref' property p, not the referred object
                    val lhs = getProperty(src, k.value, v.isReference)
                    matchVariablesFromRhs(m2mExecution, evc, accessorMutator, lhs, rhsPat)
                } //TODO: determine no match before cartesianProduct
                val result = propTemplateMatches.map { it.alternatives }.cartesianProduct()
                val alts = result.map { l -> l.merge() }.filter { it.isMatch }
                TemplateMatchAlternatives(alts)
            }
        }
    }

    private inline fun matchVariablesFromCollectionTemplateInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        collectionTemplate: CollectionTemplate,
        accessorMutator: ObjectGraphAccessorMutator,
        src: TypedObject,
        matchVariablesFromCollectionTemplateToElementsIn: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, collectionTemplate: CollectionTemplate, accessorMutator: ObjectGraphAccessorMutator, collectionType: TypeInstance, elements: List<TypedObject>) -> List<TemplateMatchResult>
    ): TemplateMatchAlternatives {
        val result = when {
            src.type.isCollection -> {
                val elements = mutableListOf<TypedObject>()
                accessorMutator.forEachIndexed(src) { idx, el -> elements.add(el) } //TODO: find a way not to 'collect' the list
                when {
                    // without '...' the collection must match exactly, a different size is no match
                    null == collectionTemplate.combination && collectionTemplate.isSubset.not() && elements.size != collectionTemplate.elements.size -> emptyList()
                    else -> matchVariablesFromCollectionTemplateToElementsIn(m2mExecution, evc, collectionTemplate, accessorMutator, src.type, elements)
                }
            }

            // as for an object template: no value ($nothing), or a value that is not a collection, is no match
            else -> emptyList()
        }
        return TemplateMatchAlternatives(result)
    }

    /**
     * whether the template of [rule] for domain [dr] accepts [el], as the guide of a segment: its type, its property templates,
     * and each expression whose variables that template binds itself (e.g. name == 'p_' + n with value == n), and the rule's 'when'
     * if its variables are all bound by that template; an expression or 'when' over variables that only the rule's other domains bind
     * is not compared here. A side that only constructs (':=', a mapping's target) accepts the objects of the constructed type
     * (or a subtype) with the literal values the construction gives (DP60a, David 30 Dec 2026, see [constructionAccepts]).
     */
    private fun guideTemplateAccepts(m2mExecution: M2mTransformExecution, accessorMutator: ObjectGraphAccessorMutator, rule: M2mTransformRule, dr: DomainReference, el: TypedObject, withWhen: Boolean = true): Boolean {
        val tpl = (rule as? M2mTransformPatternRule)?.findOwnedDomainTemplateOrNull(dr)?.rhs
        val asg = if (null == tpl) (rule as? M2MTransformMapping)?.findOwnedDomainAssignmentOrNull(dr) else null
        if (null != asg) return constructionAccepts(m2mExecution, accessorMutator, rule, dr, asg.expression, el)
        val variable = rule.findOwnedDomainSignatureOrNull(dr)?.variable
        val type = variable?.type
        val w = if (withWhen) (rule as? M2mTransformPatternRule)?.when_ else null
        fun whenHolds(vars: Map<String, TypedObject>): Boolean {
            if (null == w) return true
            val all = vars + listOfNotNull(variable?.name?.value?.let { Pair(it, el) })
            // A7: Kleene logic, a call and an expression with a variable that has no value yet are unknown; unknown accepts
            return M2mWhenCalls.kleene(w, all.keys) { e -> executeWhen(m2mExecution, rule, e, EvaluationContext.of(all)).first } ?: true
        }
        return when {
            el.isNothing -> false
            null != type && el.type.conformsTo(type).not() -> false
            null == tpl -> whenHolds(emptyMap())
            else -> deferringUnbound(m2mExecution) { matchVariablesFromRhs(m2mExecution, EvaluationContext.of(emptyMap()), accessorMutator, el, tpl) }.alternatives
                .any { alt -> alt.isMatch && deferredHoldWhereBound(alt) { og, e, ex -> evaluate(m2mExecution, og, e, ex) } && whenHolds(alt.matchedVariables) }
        }
    }

    /**
     * DP60a (David 30 Dec 2026), recheck6 F3: the guard of a constructing side [expression] of [rule] for domain [dr]:
     * an object of the constructed type (or a subtype) whose properties have the literal values the construction gives,
     * in the braces or to constructor parameters that are properties ('&p := ..' does not count); every other value is not evaluated
     * and accepts. A target that is no construction accepts the objects of the domain's type.
     */
    private fun constructionAccepts(m2mExecution: M2mTransformExecution, accessorMutator: ObjectGraphAccessorMutator, rule: M2mTransformRule, dr: DomainReference, expression: Expression, el: TypedObject): Boolean {
        if (el.isNothing) return false
        val sigType = rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type
        if (expression !is CreateObjectExpression) return null == sigType || el.type.conformsTo(sigType)
        val others = domainAccessorMutatorByDomainName.values.filter { it.typesDomain !== accessorMutator.typesDomain }.map { it.typesDomain }
        val td = m2mExecution.typeNames.lookup(expression.possiblyQualifiedTypeName, (listOf(accessorMutator.typesDomain) + others).distinct())
        val type = td?.type() ?: sigType
        if (null != type && el.type.conformsTo(type).not()) return false
        val literals = expression.constructorArguments.filter { a -> a.isReference.not() && a.rhs is LiteralExpression && null != type?.findAllResolvedPropertyOrNull(PropertyName(a.variable.name)) } +
                expression.propertyAssignments.filter { a -> a.isReference.not() && a.rhs is LiteralExpression }
        return literals.all { a ->
            val expected = evaluate(m2mExecution, accessorMutator, EvaluationContext.of(emptyMap()), a.rhs)
            accessorMutator.equalTo(el.getProperty(a.variable.name), expected)
        }
    }

    /**
     * the deferred property templates of [alt] whose expression uses only variables [alt] binds hold (as [deferredHoldInternal]);
     * one that uses a variable bound elsewhere (another domain, a 'where') is not compared here
     */
    private inline fun deferredHoldWhereBound(alt: TemplateMatchResult, evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject): Boolean =
        deferredHoldInternal(alt.deferred.filter { d -> d.expression.freeVariables.all { alt.matchedVariables.containsKey(it) } }, EvaluationContext.of(alt.matchedVariables), evaluate)

    /**
     * all the ways the members of the template match the elements, each member a different element (as QVT Relations).
     * A List or OrderedSet keeps the order of the members, and elements not matched by a member must be in a gap ('...') at that position.
     * Any other collection is unordered: elements not matched by a member must be covered by a gap anywhere.
     * A named gap ('name:...') is bound to a collection (of the same type) of the elements in it.
     */
    private inline fun matchVariablesFromCollectionTemplateToElementsInInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        collectionTemplate: CollectionTemplate,
        accessorMutator: ObjectGraphAccessorMutator,
        collectionType: TypeInstance,
        elements: List<TypedObject>,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives
    ): List<TemplateMatchResult> {
        val members = collectionTemplate.elements
        val gaps = collectionTemplate.gaps
        val rd = collectionType.resolvedDefinition
        val ordered = rd == StdLibDefault.List || rd == StdLibDefault.OrderedSet || rd.conformsTo(StdLibDefault.List) || rd.conformsTo(StdLibDefault.OrderedSet)
        val combination = collectionTemplate.combination
        if (null != combination) {
            // RL2-RL9 (David 26 Dec 2026): parts combined by ',', '&', '|'; a guided segment holds the elements its call's rule template matches
            // (what each member and each guide accepts is found first, as the matching itself is not suspending)
            val memberResults = members.map { mt -> elements.map { el -> matchVariablesFromRhs(m2mExecution, evc, accessorMutator, el, mt).alternatives.filter { it.isMatch } } }
            // an element is accepted if the template of the called rule for that domain matches it (guideTemplateAccepts).
            // For an abstract rule (or one that others extend) the rules that extend it are tried too, as a call applies them
            // (executeRuleWithOverridesInternal).
            val guideAccepts = gaps.map { gap ->
                val call = gap?.guide
                val dr = gap?.guideDomain
                val rule = call?.let { m2mExecution.ruleFor(it) }
                when {
                    null == rule || null == dr -> null
                    else -> {
                        val overriding = m2mExecution.targetTransform.allRule.filter { r -> r !is M2mTransformAbstractRule && r !== rule && r.extendsRule(rule) { m2mExecution.ruleNamed(it) } }
                        val candidates = when (rule) {
                            is M2mTransformAbstractRule -> overriding.ifEmpty { listOf(rule) }
                            else -> listOf(rule) + overriding
                        }
                        elements.map { el -> candidates.any { r -> guideTemplateAccepts(m2mExecution, accessorMutator, r, dr, el) } }
                    }
                }
            }
            val templateText = collectionTemplate.asString().replace(Regex("\\s+"), " ")
            val matches = M2mTransformInterpreterHelpers.combinationMatches(
                combination, collectionTemplate, elements.size, ordered,
                segmentGuided = { si -> null != guideAccepts[si] },
                segmentAccepts = { si, ei -> guideAccepts[si]?.get(ei) ?: false },
                memberMatches = { mi, ei -> memberResults[mi][ei] },
                onSeveralParts = { ei ->
                    m2mExecution.issues.error(
                        null, M2mTransformIssues.M2M_107_ELEMENT_IN_SEVERAL_PARTS,
                        "Element $ei (${elements[ei].type.typeName.value}) of the collection is matched by more than one part of the template '$templateText'."
                    )
                }
            )
            return matches.map { cm ->
                val segVars = cm.segmentElements.mapNotNull { (si, els) ->
                    gaps[si]?.name?.let { n -> TemplateMatchResult(true, mapOf(n.value to accessorMutator.createCollection(collectionType, els.map { elements[it] }))) }
                }
                (cm.memberResults.values.toList() + segVars).merge()
            }.filter { it.isMatch }
        }
        val namedGapIndices = gaps.indices.filter { null != gaps[it]?.name }
        if (ordered.not() && namedGapIndices.size > 1) {
            m2mExecution.errorIssue("A template on an unordered collection (${rd.name.value}) can name at most one gap, found ${namedGapIndices.size}.")
            return emptyList()
        }
        // alternatives of member i matching element k
        val memberMatches = members.map { tp -> elements.map { el -> matchVariablesFromRhs(m2mExecution, evc, accessorMutator, el, tp).alternatives } }
        val leftoverGapIndex = namedGapIndices.firstOrNull() ?: gaps.indices.firstOrNull { null != gaps[it] }
        val matches = collectionTemplateMatches(members.size, elements.size, ordered, gaps.map { null != it }, leftoverGapIndex, memberMatches)
        val res = matches.map { cm ->
            val gapVars = cm.gapElements.mapIndexedNotNull { i, els ->
                val name = gaps[i]?.name
                when {
                    null == name || null == els -> null
                    else -> TemplateMatchResult(true, mapOf(name.value to accessorMutator.createCollection(collectionType, els.map { elements[it] })))
                }
            }
            (cm.memberResults + gapVars).merge()
        }.filter { it.isMatch } // a repeated variable with different values is no match
        return res
    }

    private inline fun executeWhenInternal(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        when_: Expression,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Pair<Boolean, EvaluationContext> {
        // Boolean 'when' (item 11, David 28 Dec 2026): 'and', 'or', 'not' and parentheses over calls and expressions,
        // evaluated left to right and stopping early (A8); an ERROR is neither true nor false and 'not' keeps it (A5);
        // only a call that stands alone or is joined only by 'and' binds (A2). Iterative, as this function is inline.
        // B2 (enforce): an answer that must wait is WAIT, combined with Kleene logic; in the last round (B2 point 4) a wait under 'not'
        // is an ERROR and any other wait is false. Nested waits (1'): a deferred call (UNKNOWN) takes no part in the pre-evaluation.
        val stack = mutableListOf(WhenFrame(WhenNode.of(when_), evc))
        var result = WhenValue.TRUE
        var resultEvc = evc
        m2mExecution.whenOwners.add(owningRule)
        try {
        while (stack.isNotEmpty()) {
            val f = stack.last()
            when (val n = f.node) {
                is WhenNode.Atom -> {
                    val errorsBefore = m2mExecution.errorsRaisedCount()
                    val (v, after) = whenAtomInternal(m2mExecution, owningRule, n.expression, n.binds, f.evcIn, evaluate)
                    result = if (m2mExecution.errorsRaisedCount() > errorsBefore) WhenValue.ERROR else v
                    resultEvc = if (WhenValue.TRUE == result && n.binds) after else f.evcIn
                    stack.removeLast()
                }

                is WhenNode.Not -> when (f.phase) {
                    0 -> { f.phase = 1; stack.add(WhenFrame(n.child, f.evcIn)) }
                    else -> {
                        result = when (result) {
                            WhenValue.TRUE -> WhenValue.FALSE
                            WhenValue.FALSE -> WhenValue.TRUE
                            WhenValue.WAIT -> when {
                                m2mExecution.finalRound -> {
                                    m2mExecution.issues.error(
                                        null, M2mTransformIssues.M2M_110_WHEN_WAITS_UNDER_NOT,
                                        "The 'when' of rule '${owningRule.name.value}' cannot be answered: under 'not' it waits for bindings that wait only for each other: ${whenText(owningRule, when_)}"
                                    )
                                    WhenValue.ERROR
                                }

                                else -> WhenValue.WAIT
                            }

                            else -> result
                        }
                        resultEvc = f.evcIn
                        stack.removeLast()
                    }
                }

                is WhenNode.And -> when (f.phase) {
                    0 -> { f.phase = 1; stack.add(WhenFrame(n.left, f.evcIn)) }
                    1 -> when {
                        WhenValue.FALSE == result || WhenValue.ERROR == result -> { resultEvc = f.evcIn; stack.removeLast() }
                        // A7: the right operand reads a variable that the left one has not bound yet (it waits): its value is not known, so it is not
                        // evaluated (before, it was, with the variable missing: a false 'false' and a warning) and the 'and' keeps the left's value
                        WhenValue.TRUE != result && M2mWhenCalls.readsUnbound(n.right, M2mWhenCalls.callVariables(n.left).filter { null == f.evcIn.getOrInParent(it) }.toSet()) -> {
                            resultEvc = f.evcIn; stack.removeLast()
                        }
                        else -> { f.phase = 2; f.left = result; stack.add(WhenFrame(n.right, if (WhenValue.TRUE == result) resultEvc else f.evcIn)) }
                    }
                    else -> {
                        result = when {
                            WhenValue.FALSE == result || WhenValue.ERROR == result -> result
                            WhenValue.TRUE == f.left -> result
                            WhenValue.WAIT == f.left || WhenValue.WAIT == result -> WhenValue.WAIT
                            else -> WhenValue.UNKNOWN
                        }
                        if (WhenValue.TRUE != result) resultEvc = f.evcIn
                        stack.removeLast()
                    }
                }

                is WhenNode.Or -> when (f.phase) {
                    0 -> { f.phase = 1; stack.add(WhenFrame(n.left, f.evcIn)) }
                    1 -> when (result) {
                        WhenValue.TRUE, WhenValue.ERROR -> { resultEvc = f.evcIn; stack.removeLast() }
                        else -> { f.phase = 2; f.left = result; stack.add(WhenFrame(n.right, f.evcIn)) }
                    }
                    else -> {
                        result = when {
                            WhenValue.TRUE == result || WhenValue.ERROR == result -> result
                            WhenValue.FALSE == f.left -> result
                            WhenValue.WAIT == f.left || WhenValue.WAIT == result -> WhenValue.WAIT
                            else -> WhenValue.UNKNOWN
                        }
                        resultEvc = f.evcIn
                        stack.removeLast()
                    }
                }
            }
        }
        } finally {
            m2mExecution.whenOwners.removeLast()
        }
        // B2 point 4: in the last round a wait not under 'not' is false
        if (WhenValue.WAIT == result && m2mExecution.finalRound.not()) m2mExecution.whenWaited = true
        if (WhenValue.UNKNOWN == result) m2mExecution.deferredCallMet = true
        return Pair(WhenValue.TRUE == result, resultEvc)
    }

    /**
     * A1 (David 28 Dec 2026): 'related R {args}' / 'mapped M {args}' holds if R, with the same choice among the rules that extend it,
     * applies to the source values (its source templates match and its 'when' holds) and the target value matches R's target template
     * (for a mapping: its target expression). R's 'where' is not part of it, and it is never trivially true.
     * A9: a domain without an argument, or whose argument is a variable without a value, ranges over all objects of that domain.
     * B1b: the call only asks the models (in check the given ones, in enforce the source models and the target objects built so far), it never applies a rule.
     * B2: in enforce, when R applies but no partner is there yet and a binding that has not run yet could still build one, the answer waits;
     * a call about an ancestor binding of the unit being applied (nested waits (1')) is answered at once, and in the pre-evaluation it is deferred.
     * Not suspending: the models are given. A call asked again for the same rule and source values while it is answered is false (least fixed point).
     */
    private fun relatedInModels(m2mExecution: M2mTransformExecution, call: RuleCall, rule: M2mTransformRule, evc: EvaluationContext): Pair<WhenValue, TypedObject?> {
        val evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject = { og, e, ex -> evaluate(m2mExecution, og, e, ex) }
        val getProperty: (obj: TypedObject, name: String) -> TypedObject = { o, n -> o.getProperty(n) }
        val td = m2mExecution.targetDomainRef
        val tdOg = m2mExecution.domainAccessorMutator[td] ?: error("ObjectGraph not found for domain '${td.value}'")
        val ruleArgs = call.ruleArgumentByName.entries.associate { Pair(it.key.value, evaluate(tdOg, evc, it.value)) }
        fun modelObjects(dr: DomainReference): List<TypedObject> = when {
            m2mExecution.checkOnly -> m2mExecution.checkDomainGraphs?.get(dr) ?: emptyList()
            dr == td -> m2mExecution.targetModelObjects()
            else -> m2mExecution.enforceDomainGraphs[dr] ?: emptyList()
        }
        fun valuesOf(dr: DomainReference, type: TypeInstance?): List<TypedObject> {
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            val arg = call.domainArgumentByDomain[dr]
            val unbound = null == arg || (arg is RootExpression && !arg.isNothing && !arg.isSelf && null == evc.getOrInParent(arg.name))
            return when {
                // the target objects of a type, listed again only when the target model changed (speed only)
                unbound && dr == td && m2mExecution.checkOnly.not() -> {
                    val key = type?.let { "${it.resolvedDefinitionOrNull?.qualifiedName?.value}|$it" } ?: "*"
                    val version = m2mExecution.targetModelVersion
                    m2mExecution.relatedCandidates[key]?.takeIf { it.first == version }?.second
                        ?: modelObjects(dr).filter { null == type || it.type.conformsTo(type) }.also { m2mExecution.relatedCandidates[key] = Pair(version, it) }
                }

                unbound -> modelObjects(dr).filter { null == type || it.type.conformsTo(type) }
                else -> listOfNotNull(evaluate(og, evc, arg!!).takeIf { og.isNothing(it).not() })
            }
        }
        fun sameKey(k: Pair<M2mTransformRule, Map<DomainReference, TypedObject>>, r: M2mTransformRule, combination: Map<DomainReference, TypedObject>) =
            k.first === r && k.second.keys == combination.keys && k.second.all { (d, v) -> M2mTraceKey.same(v, combination[d]!!) }
        fun applying(r: M2mTransformRule, source: Map<DomainReference, TypedObject>) = applyingAlternatives(m2mExecution, r, source, ruleArgs)
        val srcDomains = rule.domainSignature.map { it.domainRef }.filter { it != td }.distinct()
        val srcValues = srcDomains.associateWith { dr -> valuesOf(dr, rule.findOwnedDomainSignatureOrNull(dr)?.variable?.type) }
        val overriding = m2mExecution.targetTransform.allRule.filter { r -> r !is M2mTransformAbstractRule && r !== rule && r.extendsRule(rule) { m2mExecution.ruleNamed(it) } }
        var anyApplies = false
        var anyWait = false
        var aboutAncestor = false
        var deferred = false
        var breakWait = false
        for (combination in srcValues.cartesianProduct()) {
            // nested waits (1'): a call about an ancestor binding of the unit takes no part in the pre-evaluation of the unit
            if (m2mExecution.preEvaluationPath.any { sameKey(it, rule, combination) }) {
                deferred = true
                continue
            }
            if (m2mExecution.unitStack.any { sameKey(it, rule, combination) }) {
                aboutAncestor = true
            } else if (m2mExecution.unitStack.isNotEmpty() && m2mExecution.checkOnly.not() && m2mExecution.recheck.not() && m2mExecution.preEvaluationPath.isEmpty() && m2mExecution.relatedInProgress.isEmpty()) {
                // nested waits (1'): a call about a binding its own unit builds beside it or later (not an ancestor) is an ERROR
                if (m2mExecution.unitBuilt.any { (r, src) -> (r === rule || r.extendsRule(rule) { m2mExecution.ruleNamed(it) }) && sameKey(Pair(rule, src), rule, combination) }) {
                    reportSiblingCall(m2mExecution, rule, combination)
                    return Pair(WhenValue.ERROR, null)
                }
                m2mExecution.unitAsked.add(Pair(rule, combination))
            }
            if (m2mExecution.relatedInProgress.any { sameKey(it, rule, combination) }) continue
            m2mExecution.relatedInProgress.add(Pair(rule, combination))
            try {
                // the same choice among the extending rules as when the rule is applied
                val subs = overriding.map { r -> Pair(r, applying(r, combination)) }
                if (subs.any { it.second.second }) anyWait = true
                val applyingSubs = subs.filter { it.second.first.isNotEmpty() }.map { Pair(it.first, it.second.first) }
                val mostSpecific = applyingSubs.filter { (r, _) -> applyingSubs.none { (o, _) -> o !== r && o.extendsRule(r) { m2mExecution.ruleNamed(it) } } }
                val (chosen, alts) = when {
                    mostSpecific.size > 1 -> {
                        m2mExecution.errorIssue("More than one rule that extends '${rule.name.value}' applies to the same source, and none of them extends the others: ${mostSpecific.joinToString { "'${it.first.name.value}'" }}.")
                        return Pair(WhenValue.ERROR, null)
                    }

                    mostSpecific.size == 1 -> mostSpecific.first()
                    rule is M2mTransformAbstractRule -> continue
                    else -> applying(rule, combination).let { (al, w) -> if (w) anyWait = true; Pair(rule, al) }
                }
                if (alts.isEmpty()) continue
                anyApplies = true
                val tgtType = chosen.findOwnedDomainSignatureOrNull(td)?.variable?.type
                val tgtName = chosen.findOwnedDomainSignatureOrNull(td)?.variable?.name?.value
                // DP65a: the partners that already gave a binding of the asking source match are left out, to find a further one
                val excluded = if (m2mExecution.checkOnly) null else m2mExecution.excludedPartners[call]
                // DP65a: the partner fixed for this call by the combination being searched
                val forced = if (m2mExecution.checkOnly) null else m2mExecution.forcedPartners[call]
                val allCandidates = valuesOf(td, tgtType)
                // speed only: the objects a String constructor 'val' in the template already rules out are not tried (M2mRelatedIndex)
                val tdArg = call.domainArgumentByDomain[td]
                val tdUnbound = null == tdArg || (tdArg is RootExpression && !tdArg.isNothing && !tdArg.isSelf && null == evc.getOrInParent(tdArg.name))
                val indexTemplate = (chosen as? M2mTransformPatternRule)?.findOwnedDomainTemplateOrNull(td)?.rhs as? ObjectTemplate
                val candidates = when {
                    tdUnbound.not() || null == indexTemplate -> allCandidates
                    else -> {
                        val version = if (m2mExecution.checkOnly) -2 else m2mExecution.targetModelVersion
                        M2mRelatedIndex.candidates(m2mExecution, tdOg, indexTemplate, alts, allCandidates, version) ?: allCandidates
                    }
                }
                for (cand in candidates) {
                    if (null != excluded && excluded.any { M2mTraceKey.same(it, cand) }) continue
                    if (null != forced && M2mTraceKey.same(forced, cand).not()) continue
                    for (aevc in alts) {
                        val matches = when (chosen) {
                            is M2MTransformMapping -> mappingTarget(chosen)?.let { (_, tgtExpr) ->
                                val cevc = bindTargetExpressionVariablesInternal(tgtExpr, cand, aevc, getProperty)
                                null == matchTargetExpressionInternal(tdOg, tgtExpr, cand, cevc, evaluate, getProperty)
                            } ?: false

                            is M2mTransformPatternRule -> when (val tmpl = chosen.findOwnedDomainTemplateOrNull(td)?.rhs) {
                                null -> true
                                else -> {
                                    val cevc = tgtName?.let { aevc.child(mapOf(it to cand)) } ?: aevc
                                    matchVariablesFromRhs(m2mExecution, cevc, tdOg, cand, tmpl).alternatives.any { it.isMatch && deferredHoldWhereBound(it, evaluate) }
                                }
                            }

                            else -> false
                        }
                        if (matches) {
                            // DP55a (David 30 Dec 2026): true only when no unit that is not finished could still break the partner
                            // (set a property the asked template reads, or add to a list it describes exactly)
                            if (m2mExecution.checkOnly.not() && m2mExecution.recheck.not() && m2mExecution.unitStack.none { sameKey(it, rule, combination) } && couldStillBreak(m2mExecution, chosen, cand)) {
                                breakWait = true
                            } else return Pair(WhenValue.TRUE, cand)
                        }
                    }
                }
            } finally {
                m2mExecution.relatedInProgress.removeLast()
            }
        }
        if (deferred) m2mExecution.deferredCallMet = true
        return when {
            deferred && anyApplies.not() && anyWait.not() -> Pair(WhenValue.UNKNOWN, null)
            m2mExecution.checkOnly || m2mExecution.recheck -> Pair(WhenValue.FALSE, null)
            aboutAncestor -> Pair(WhenValue.FALSE, null) // answered in place by B2 points 1 and 2
            // DP55a, D1 (3), (4): in a closed group a possible break counts like a 'not': no answer is justified, the binding is in a run-time ERROR
            m2mExecution.finalRound && breakWait && anyWait.not() -> {
                val asking = m2mExecution.whenOwners.firstOrNull()?.name?.value ?: rule.name.value
                val binding = (m2mExecution.unitStack.firstOrNull() ?: m2mExecution.askingUnits.firstOrNull())?.let { (r, src) -> " (" + mappingBindingText(m2mExecution, r, src) + ")" } ?: ""
                m2mExecution.issues.error(
                    null, M2mTransformIssues.M2M_134_WHEN_READ_MAY_CHANGE,
                    "The 'when' of rule '$asking'$binding cannot be answered: the partner of its call of '${rule.name.value}' could still be changed, so that it no longer matches, by bindings waiting only for each other."
                )
                Pair(WhenValue.ERROR, null)
            }
            anyWait || breakWait -> Pair(WhenValue.WAIT, null)
            anyApplies && m2mExecution.couldStillBuild(rule.findOwnedDomainSignatureOrNull(td)?.variable?.type) { r -> builtTypes(m2mExecution, r) } -> Pair(WhenValue.WAIT, null)
            // DP55a: a unit that is not finished could still change an object so that it becomes a partner
            anyApplies && couldStillChange(m2mExecution, readPairs(m2mExecution, rule).map { (t, p, _) -> M2mTransformExecution.TargetRead(t, p, null) }) -> Pair(WhenValue.WAIT, null)
            else -> Pair(WhenValue.FALSE, null)
        }
    }

    /**
     * DP65a (David 30 and 31 Dec 2026): the 'when' calls of [rule] that bind a partner (a single call, not 'related all', that binds a target variable),
     * each with that variable, in written order; every one of them gives bindings (a binding for each combination of partners)
     */
    private fun bindingCallSites(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): List<Pair<RuleWhen, String>> = m2mExecution.bindingCallSiteCache.getOrPut(rule) {
        if (m2mExecution.checkOnly) return@getOrPut emptyList()
        M2mWhenCalls.sites((rule as? M2mTransformPatternRule)?.when_).filter { it.binds }
            .filter { it.call is RuleWhenRelationHolds || it.call is RuleWhenMappingHolds }
            .mapNotNull { site ->
                val v = (site.call.domainArgumentByDomain[m2mExecution.targetDomainRef] as? RootExpression)?.name?.takeIf { it.startsWith("\$").not() }
                if (null != v && rule.domainSignature.none { it.variable.name.value == v }) Pair(site.call as RuleWhen, v) else null
            }
            // a variable bound by an earlier call is given to the later ones, which then bind nothing
            .distinctBy { it.second }
    }

    /**
     * DP55a: the (type, property) pairs the target template of [rule] reads (nested object templates with their own types); exact collection templates also;
     * with whether the property is one of the root object's (the partner's own properties)
     */
    private fun readPairs(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): List<Triple<TypeInstance, String, Boolean>> = m2mExecution.readPairsCache.getOrPut(rule) {
        val pairs = mutableListOf<Triple<TypeInstance, String, Boolean>>()
        fun walk(t: PropertyTemplateRhs, isRoot: Boolean) {
            when (t) {
                is ObjectTemplate -> t.propertyTemplate.forEach { pt ->
                    val rhs = pt.rhs
                    // a membership template ('[ ... x ... ]') is not broken by adding to the list
                    val membership = rhs is CollectionTemplate && rhs.isSubset
                    t.type?.let { ty -> if (membership.not()) pairs.add(Triple(ty, pt.propertyName.value, isRoot)) }
                    walk(rhs, false)
                }

                is CollectionTemplate -> t.elements.forEach { walk(it, false) }
                else -> Unit
            }
        }
        (rule as? M2mTransformPatternRule)?.findOwnedDomainTemplateOrNull(m2mExecution.targetDomainRef)?.rhs?.let { walk(it, true) }
        pairs
    }

    /**
     * DP55a, DP66a: the (type, property) pairs that applying [rule] can set or add to towards the target: the property templates of its target template
     * and nested ones, and of the rules its 'where' calls (and those extending them), transitively; setting an association end also changes its opposite end (Z6).
     * First the properties of the root object of the rule's own target template or construction (its partner, judged by value per unit), then all the others (judged by type).
     */
    private fun setPairs(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): Pair<List<Pair<TypeInstance, String>>, List<Pair<TypeInstance, String>>> = m2mExecution.setPairsCache.getOrPut(rule) {
        val td = m2mExecution.targetDomainRef
        val root = mutableListOf<Pair<TypeInstance, String>>()
        val pairs = mutableListOf<Pair<TypeInstance, String>>()
        val rootTemplate = (rule as? M2MTransformRelation)?.findOwnedDomainTemplateOrNull(td)?.rhs as? ObjectTemplate
        val visited = mutableListOf<M2mTransformRule>()
        val work = ArrayDeque(listOf(rule))
        while (work.isNotEmpty()) {
            val r = work.removeFirst()
            if (visited.any { it === r }) continue
            visited.add(r)
            val tw = ArrayDeque<PropertyTemplateRhs>()
            (r as? M2mTransformPatternRule)?.findOwnedDomainTemplateOrNull(td)?.rhs?.let { tw.add(it) }
            while (tw.isNotEmpty()) {
                when (val t = tw.removeFirst()) {
                    is ObjectTemplate -> t.propertyTemplate.forEach { pt ->
                        t.type?.let { ty ->
                            if (t === rootTemplate && r === rule) root.add(Pair(ty, pt.propertyName.value)) else pairs.add(Pair(ty, pt.propertyName.value))
                            AssociationEnds.oppositeOf(ty, pt.propertyName.value)?.let { opp ->
                                AssociationEnds.allProperty(ty).firstOrNull { it.name.value == pt.propertyName.value }?.typeInstance?.let { ot ->
                                    val elType = if (ot.isCollection) ot.typeArguments.firstOrNull()?.type ?: ot else ot
                                    pairs.add(Pair(elType, opp))
                                }
                            }
                        }
                        tw.add(pt.rhs)
                    }

                    is CollectionTemplate -> t.elements.forEach { tw.add(it) }
                    else -> Unit
                }
            }
            // a mapping's target construction sets its assignments
            (r as? M2MTransformMapping)?.let { m -> mappingTarget(m)?.second?.let { e -> (e as? CreateObjectExpression)?.let { c ->
                val ty = r.findOwnedDomainSignatureOrNull(td)?.variable?.type
                if (null != ty) (c.constructorArguments + c.propertyAssignments).forEach { a -> if (r === rule) root.add(Pair(ty, a.variable.name)) else pairs.add(Pair(ty, a.variable.name)) }
            } } }
            (r as? M2mTransformPatternRule)?.where?.forEach { w ->
                m2mExecution.ruleFor(w)?.let { c ->
                    work.add(c)
                    m2mExecution.targetTransform.allRule.filter { e -> e !== c && e.extendsRule(c) { m2mExecution.ruleNamed(it) } }.forEach { work.add(it) }
                }
            }
        }
        Pair(root, pairs)
    }

    /**
     * DP55a, DP66a (David 31 Dec 2026): the units not finished (B2), each one binding: the bindings that wait, and (not in the last round) the bindings of
     * the top rules still to apply that were not tried yet
     */
    private fun unfinishedUnits(m2mExecution: M2mTransformExecution, ofRule: ((M2mTransformRule) -> Boolean)? = null): Sequence<M2mTransformExecution.UnfinishedUnit> {
        // speed only: [ofRule] leaves out the units of other rules before their bindings are listed
        val waiting = (m2mExecution.postponedUnits + m2mExecution.retryingUnits).asSequence().filter { u -> ofRule?.invoke(u.rule) != false }.map { u ->
            val single = u.source.takeIf { s -> s.values.all { it.size == 1 } }?.mapValues { it.value.first() }
            M2mTransformExecution.UnfinishedUnit(u.rule, single, u.ruleArguments)
        }
        // DP109a: a unit with an object that waits for a constructor value can still build it
        val withSteps = m2mExecution.pendingSteps.asSequence().mapNotNull { p -> p.unit?.let { (r, src) -> M2mTransformExecution.UnfinishedUnit(r, src, m2mExecution.topRuleArguments) } }
            .filter { u -> ofRule?.invoke(u.rule) != false }
        if (m2mExecution.finalRound) return waiting + withSteps
        val pending = m2mExecution.pendingTopRules.toList().asSequence().filter { r -> ofRule?.invoke(r) != false }.flatMap { r ->
            val done = m2mExecution.topBindingsDone[r]
            val all = topRuleBindings(m2mExecution, r)
            // speed only: the bindings done from the first on are not looked at again ([topBindingsDone] only grows)
            var from = m2mExecution.topBindingsDonePrefix[r] ?: 0
            if (null != done) while (from < all.size && m2mExecution.sourceKey(all[from]) in done) from++
            m2mExecution.topBindingsDonePrefix[r] = from
            all.subList(from, all.size).asSequence()
                .filter { src -> null == done || m2mExecution.sourceKey(src) !in done }
                .map { src -> M2mTransformExecution.UnfinishedUnit(r, src, m2mExecution.topRuleArguments) }
        }
        return pending + waiting + withSteps
    }

    /** the possible top bindings of top rule [r]: one input object per source domain, of the type of its variable */
    private fun topRuleBindings(m2mExecution: M2mTransformExecution, r: M2mTransformRule): List<Map<DomainReference, TypedObject>> = m2mExecution.topRuleBindingsCache.getOrPut(r) {
        val td = m2mExecution.targetDomainRef
        val lists = r.domainSignature.filter { it.domainRef != td }.associate { ds ->
            val t = ds.variable.type
            Pair(ds.domainRef, (m2mExecution.enforceDomainGraphs[ds.domainRef] ?: emptyList()).filter { o -> null == t || o.type.conformsTo(t) })
        }
        lists.cartesianProduct()
    }

    /** DP55a, DP66a: runs [body] (the evaluation of a 'when') with [unit] as the asking unit, if no unit is applied yet */
    private inline fun <T> askingAs(m2mExecution: M2mTransformExecution, unit: Pair<M2mTransformRule, Map<DomainReference, TypedObject>>, body: () -> T): T {
        val push = m2mExecution.unitStack.isEmpty() && m2mExecution.checkOnly.not()
        if (push) m2mExecution.askingUnits.add(unit)
        try {
            return body()
        } finally {
            if (push) m2mExecution.askingUnits.removeLast()
        }
    }

    /**
     * enforce: a call that gives the called relation its target object ('relate R { s := r  d := t }' with 't' bound, e.g. the caller's own target):
     * the binding is about that object, so its target variable holds it and its template is enforced on it (Part III, nested waits; before, the
     * given object was left out and the call built another one)
     */
    private fun givenTargetVariables(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, source: Map<DomainReference, List<TypedObject>>): Map<String, TypedObject> {
        // a top rule is given the whole target model for its target domain: only a call (inside a unit) gives a target object
        if (m2mExecution.checkOnly || m2mExecution.unitStack.isEmpty()) return emptyMap()
        val td = m2mExecution.targetDomainRef
        val given = source[td]?.singleOrNull()?.takeIf { m2mExecution.targetAccessorMutator.isNothing(it).not() } ?: return emptyMap()
        val names = listOfNotNull(rule.findOwnedDomainSignatureOrNull(td)?.variable?.name?.value, rule.findOwnedDomainTemplateOrNull(td)?.rhs?.identifier?.value)
        return names.associateWith { given }
    }

    /**
     * DP65a: remembers an application of a called rule (inside a unit) with binding 'when' calls, with the target object it is about (the target given by
     * the call, else the partner its first binding recorded), so that the further-binding rounds apply it again
     */
    private fun rememberCalledApplication(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>, recordsBefore: Int) {
        if (m2mExecution.checkOnly || m2mExecution.unitStack.isEmpty()) return
        val td = m2mExecution.targetDomainRef
        val target = source[td]?.singleOrNull()?.takeIf { m2mExecution.targetAccessorMutator.isNothing(it).not() }
            ?: m2mExecution.records[rule]?.alternatives?.getOrNull(recordsBefore)?.get(td)
            ?: return
        val src = source.filterKeys { it != td } + Pair(td, listOf(target))
        val place = m2mExecution.placeStack.lastOrNull()
        val already = m2mExecution.calledApplications.any { a ->
            a.rule === rule && a.source.keys == src.keys && a.source.all { (d, l) -> src[d]!!.size == l.size && l.zip(src[d]!!).all { (x, y) -> M2mTraceKey.same(x, y) } }
        }
        if (already.not()) m2mExecution.calledApplications.add(M2mTransformExecution.CalledApplication(rule, src, ruleArguments, place, m2mExecution.unitStack.first()))
    }

    /** DP65a: the remembered called applications applied again, inside their unit and at their place, so that partners found since give further bindings */
    private fun reapplyCalledApplications(m2mExecution: M2mTransformExecution) {
        for (a in m2mExecution.calledApplications.toList()) {
            m2mExecution.unitBuilt.clear()
            m2mExecution.unitAsked.clear()
            m2mExecution.unitStack.add(a.topUnit)
            m2mExecution.placeStack.add(a.place)
            try {
                executeRule(m2mExecution, a.rule, a.source, a.ruleArguments)
            } finally {
                m2mExecution.placeStack.removeAt(m2mExecution.placeStack.lastIndex)
                m2mExecution.unitStack.removeLast()
            }
        }
    }

    /** enforce: a top binding whose 'when' gave an ERROR is in a run-time ERROR: it is not applied in a later pass (DP65a further bindings, B2 retries) */
    private fun markErroredTopBinding(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>) {
        if (m2mExecution.checkOnly || m2mExecution.unitStack.isNotEmpty() || m2mExecution.relatedInProgress.isNotEmpty()) return
        m2mExecution.erroredTopBindings.getOrPut(rule) { mutableSetOf() }.add(m2mExecution.sourceKey(source))
    }

    private fun isErroredTopBinding(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>): Boolean =
        m2mExecution.checkOnly.not() && m2mExecution.unitStack.isEmpty() && m2mExecution.erroredTopBindings[rule]?.contains(m2mExecution.sourceKey(source)) == true

    /** enforce: the top binding of [rule] for [source] has been tried in the first pass (it is applied, does not apply, or waits) */
    private fun markTopBindingTried(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, TypedObject>) {
        if (m2mExecution.checkOnly || m2mExecution.unitStack.isNotEmpty() || m2mExecution.relatedInProgress.isNotEmpty()) return
        if (m2mExecution.pendingTopRules.none { it === rule }) return
        m2mExecution.topBindingsDone.getOrPut(rule) { mutableSetOf() }.add(m2mExecution.sourceKey(source))
    }

    /** runs [body] as a look only: the issues it raises (in the execution and in every object graph) are dropped */
    private inline fun <T> lookOnly(m2mExecution: M2mTransformExecution, body: () -> T): T {
        val before = m2mExecution.issues.all
        val accessorBefore = m2mExecution.domainAccessorMutator.values.distinct().map { Pair(it, it.issues.all) }
        try {
            return body()
        } finally {
            LanguageIssueKind.entries.forEach { k ->
                m2mExecution.issues.dropIssuesRaisedSince(k, before)
                accessorBefore.forEach { (am, b) -> am.issues.dropIssuesRaisedSince(k, b) }
            }
        }
    }

    /**
     * DP55a, DP66a: whether the source templates of [r] match [source] (the source models do not change, so this is fixed), and, for a relation whose target
     * template is an object template, the root values that follow from the binding alone (see [M2mTransformExecution.UnitRootValues])
     */
    private fun unitInfo(m2mExecution: M2mTransformExecution, r: M2mTransformRule, source: Map<DomainReference, TypedObject>, ruleArgs: Map<String, TypedObject>): M2mTransformExecution.UnitInfo =
        m2mExecution.unitInfoCache.getOrPut(r) { mutableMapOf() }.getOrPut(m2mExecution.sourceKey(source)) {
            lookOnly(m2mExecution) {
                val td = m2mExecution.targetDomainRef
                val pr = r as? M2mTransformPatternRule
                var alts = listOf(TemplateMatchResult.EMPTY())
                if (null != pr) for ((dr, v) in source) {
                    val sigType = r.findOwnedDomainSignatureOrNull(dr)?.variable?.type
                    if (null != sigType && v.type.conformsTo(sigType).not()) { alts = emptyList(); break }
                    val name = r.findOwnedDomainSignatureOrNull(dr)?.variable?.name?.value
                    val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
                    val withName = alts.map { a -> name?.let { a.withVariable(it, v) } ?: a }.filter { it.isMatch }
                    alts = when (val tmpl = pr.findOwnedDomainTemplateOrNull(dr)?.rhs) {
                        null -> withName
                        else -> {
                            val m = inSourceDomain(m2mExecution, dr, og) { matchVariablesFromRhs(m2mExecution, EvaluationContext.of(ruleArgs), og, v, tmpl) }
                            withName.flatMap { a -> m.alternatives.map { a.merge(it) } }.filter { it.isMatch }
                        }
                    }
                    if (alts.isEmpty()) break
                }
                val tmpl = (r as? M2MTransformRelation)?.findOwnedDomainTemplateOrNull(td)?.rhs as? ObjectTemplate
                val type = tmpl?.type
                val tdOg = m2mExecution.targetAccessorMutator
                val params = parameterArguments(r) { ruleArgs[it] }
                val pivotNames = pr?.pivot?.map { it.name.value }?.toSet() ?: emptySet()
                // the value of an expression that uses only the binding's variables, else null
                fun valueOf(evc: EvaluationContext, e: Expression?): TypedObject? {
                    val special = e is RootExpression && (e.isNothing || e.isSelf || e.name.startsWith("\$"))
                    return if (null != e && special.not() && e.freeVariables.all { null != evc.getOrInParent(it) }) evaluate(m2mExecution, tdOg, evc, e) else null
                }
                when {
                    null == pr -> M2mTransformExecution.UnitInfo(true, null)
                    alts.isEmpty() -> M2mTransformExecution.UnitInfo(false, emptyList())
                    // a mapping written as an object construction finds its partner as a relation does (#93); the values are its arguments and assignments
                    r is M2MTransformMapping -> {
                        val c = r.findOwnedDomainAssignmentOrNull(td)?.expression as? CreateObjectExpression
                        val sigType = r.findOwnedDomainSignatureOrNull(td)?.variable?.type
                        val pqn = c?.possiblyQualifiedTypeName
                        val sameType = null != pqn && null != sigType && sigType.typeName == pqn.simpleName && (pqn is SimpleName || sigType.qualifiedTypeName == pqn)
                        when {
                            null == c || null == sigType || sameType.not() -> M2mTransformExecution.UnitInfo(true, null)
                            else -> M2mTransformExecution.UnitInfo(true, alts.map { a ->
                                val evc = EvaluationContext.of(params + a.matchedVariables)
                                val values = mutableMapOf<String, TypedObject>()
                                (c.constructorArguments + c.propertyAssignments).forEach { asg -> valueOf(evc, asg.rhs)?.let { values[asg.variable.name] = it } }
                                val conArgNames = c.constructorArguments.map { it.variable.name }
                                val args = if (conArgNames.all { it in values }) values.filterKeys { it in conArgNames } else null
                                var pivotsKnown = true
                                val pivots = (c.constructorArguments + c.propertyAssignments).mapNotNull { asg ->
                                    (asg.rhs as? RootExpression)?.name?.takeIf { it in pivotNames }?.let { values[asg.variable.name]?.let { v -> Pair(asg.variable.name, v) } ?: run { pivotsKnown = false; null } }
                                }.toMap()
                                M2mTransformExecution.UnitRootValues(sigType, values, args, if (pivotsKnown) pivots else null)
                            })
                        }
                    }

                    null == tmpl || null == type -> M2mTransformExecution.UnitInfo(true, null)
                    else -> {
                        val conArgNames = tmpl.constructorArgumentTemplates.map { it.propertyName.value }.toSet()
                        val roots = alts.map { a ->
                            val evc = EvaluationContext.of(params + a.matchedVariables)
                            val values = mutableMapOf<String, TypedObject>()
                            val pivots = mutableMapOf<String, TypedObject>()
                            var pivotsKnown = true
                            tmpl.propertyTemplate.forEach { pt ->
                                val e = (pt.rhs as? PropertyTemplateExpression)?.expression
                                if (pt.isReference.not()) valueOf(evc, e)?.let { values[pt.propertyName.value] = it }
                                (e as? RootExpression)?.name?.takeIf { it in pivotNames }?.let {
                                    when (val v = values[pt.propertyName.value]) {
                                        null -> pivotsKnown = false
                                        else -> pivots[pt.propertyName.value] = v
                                    }
                                }
                            }
                            val args = if (conArgNames.all { it in values }) values.filterKeys { it in conArgNames } else null
                            M2mTransformExecution.UnitRootValues(type, values, args, if (pivotsKnown) pivots else null)
                        }
                        M2mTransformExecution.UnitInfo(true, roots)
                    }
                }
            }
        }

    /**
     * DP55a, DP66a: whether the top unit [u] could set one of [props] of the existing [obj] through the root object of its target template: only if [obj] could
     * be its partner (by identity, 'idn' key, pivots, or matching the values that follow from the binding) and the value it gives is not known to be the one
     * [obj] has now
     */
    private fun unitCouldSetRoot(m2mExecution: M2mTransformExecution, u: M2mTransformExecution.UnfinishedUnit, obj: TypedObject, props: List<String>): Boolean {
        val src = u.source ?: return true
        val partners = m2mExecution.targetPartners ?: return true
        val roots = unitInfo(m2mExecution, u.rule, src, u.ruleArguments).roots ?: return true
        val og = m2mExecution.targetAccessorMutator
        fun now(o: TypedObject, n: String) = quietly(og) { og.getProperty(o, n) }
        fun equal(a: TypedObject, b: TypedObject) = AglValueEquality.equalIn(og, og.untyped(a), og.untyped(b))
        return roots.any { rv ->
            val couldBePartner = when {
                null == rv.args || null == rv.pivots -> obj.let { og.typeFor(og.untyped(it), it.type).conformsTo(rv.type) }
                else -> partners.couldBeTopPartner(obj, rv.type, rv.args, rv.pivots) { o ->
                    rv.values.all { (n, v) -> equal(now(o, n), v) || (partners.valueBefore(o, n, false)?.let { equal(it, v) } ?: false) }
                }
            }
            couldBePartner && props.any { p -> rv.values[p]?.let { v -> equal(now(obj, p), v).not() } ?: true }
        }
    }

    private fun typesRelated(a: TypeInstance, b: TypeInstance) = a.conformsTo(b) || b.conformsTo(a)

    /**
     * DP55a, DP66a (David 31 Dec 2026): a unit that is not finished could still set one of [read]. Judged per binding unit: only the asking unit is left out
     * (what it sets later is reported by the end re-check), other bindings of the same rule count. A property of the root object of a relation's target
     * template is judged by value where the object read is known and the values follow from the binding; everything else by type and property name.
     */
    private fun couldStillChange(m2mExecution: M2mTransformExecution, read: List<M2mTransformExecution.TargetRead>): Boolean {
        if (read.isEmpty()) return false
        val asking = m2mExecution.unitStack.firstOrNull() ?: m2mExecution.askingUnits.firstOrNull()
        val askingRule = asking?.first ?: m2mExecution.whenOwners.firstOrNull()
        fun related(r: M2mTransformRule, a: M2mTransformRule) = r === a || r.extendsRule(a) { m2mExecution.ruleNamed(it) } || a.extendsRule(r) { m2mExecution.ruleNamed(it) }
        fun isAsking(u: M2mTransformExecution.UnfinishedUnit): Boolean = when {
            null == askingRule || related(u.rule, askingRule).not() -> false
            // no binding known for the asking 'when': the whole rule is left out
            null == asking -> true
            null == u.source -> false
            else -> u.source.keys == asking.second.keys && u.source.all { (d, v) -> M2mTraceKey.same(v, asking.second[d]!!) }
        }
        fun hits(pairs: List<Pair<TypeInstance, String>>, rd: M2mTransformExecution.TargetRead) = pairs.any { (t, p) -> rd.property == p && typesRelated(t, rd.type) }
        // speed only: a rule none of whose set pairs can hit a read is ruled out once for all its units (the test below needs a hit)
        val ruleCanHit = HashMap<M2mTransformRule, Boolean>()
        return unfinishedUnits(m2mExecution).any { u ->
            val canHit = ruleCanHit.getOrPut(u.rule) { setPairs(m2mExecution, u.rule).let { (rootPairs, otherPairs) -> read.any { rd -> hits(otherPairs, rd) || hits(rootPairs, rd) } } }
            if (canHit.not()) return@any false
            if (isAsking(u)) return@any false
            // a binding whose source templates do not match applies nothing
            if (null != u.source && unitInfo(m2mExecution, u.rule, u.source, u.ruleArguments).applies.not()) return@any false
            val (rootPairs, otherPairs) = setPairs(m2mExecution, u.rule)
            read.any { rd ->
                hits(otherPairs, rd) || (hits(rootPairs, rd) && (null == rd.obj || unitCouldSetRoot(m2mExecution, u, rd.obj, listOf(rd.property))))
            }
        }
    }

    /**
     * DP105a: runs [body] (matching or evaluating on source domain [dr] through [og]) so that a lookup it reads searches that source domain, not the
     * target (the two may have one accessor-mutator); in enforce only, where the source domains are given as a whole
     */
    private inline fun <T> inSourceDomain(m2mExecution: M2mTransformExecution, dr: DomainReference, og: ObjectGraphAccessorMutator, body: () -> T): T {
        val graphs = m2mExecution.enforceDomainGraphs[dr]
        if (m2mExecution.checkOnly || dr == m2mExecution.targetDomainRef || null == graphs) return body()
        og.enterValueLookupDomain(m2mExecution.sourceLookupRoots.getOrPut(dr) { M2mLiveRoots(og, graphs) })
        try {
            return body()
        } finally {
            og.exitValueLookupDomain()
        }
    }

    // --- value lookups read in target templates (DP109a, DP110a, David 1 January 2027; Part III, DP66a paragraph, S9, S10, R13) ---

    /**
     * DP109a, R13: a unit that is not finished could still change what a lookup of the target for an object of one of [types] finds: it builds an object
     * of a related type, or sets a property of one (the properties its identity reads among them). Judged by type, as other reads of unknown objects.
     * The unit [except] (the one whose template reads the lookup) is left out: it counts as one that can still set the property, not as one that can
     * still change the lookup, unless it builds an object of a related type itself.
     */
    private fun lookupCouldStillChange(m2mExecution: M2mTransformExecution, types: List<TypeInstance>, except: Pair<M2mTransformRule, Map<DomainReference, TypedObject>>?): Boolean {
        if (types.isEmpty()) return false
        fun relatedToLookup(t: TypeInstance) = types.any { lt -> typesRelated(t, lt) }
        val canChange = HashMap<M2mTransformRule, Boolean>()
        fun ruleCanChange(r: M2mTransformRule) = canChange.getOrPut(r) {
            builtTypes(m2mExecution, r).any { relatedToLookup(it) } || setPairs(m2mExecution, r).let { (a, b) -> (a + b).any { (t, _) -> relatedToLookup(t) } }
        }
        // the unit whose template reads the lookup: only what it builds counts
        if (null != except && m2mExecution.lookupsRerun.not() && builtTypes(m2mExecution, except.first).any { relatedToLookup(it) } && m2mExecution.unitStack.isNotEmpty()) return true
        return unfinishedUnits(m2mExecution) { r -> ruleCanChange(r) }.any { u ->
            if (ruleCanChange(u.rule).not()) return@any false
            if (null != except && u.rule === except.first && null != u.source && u.source.keys == except.second.keys && u.source.all { (d, v) -> M2mTraceKey.same(v, except.second[d]!!) }) return@any false
            null == u.source || unitInfo(m2mExecution, u.rule, u.source, u.ruleArguments).applies
        }
    }

    /** DP109a: whether a 'where' call whose arguments read [reads] waits */
    private fun whereArgumentsWait(m2mExecution: M2mTransformExecution, reads: LookupReads): Boolean =
        m2mExecution.finalRound.not() && (reads.readPending || lookupCouldStillChange(m2mExecution, reads.types, m2mExecution.unitStack.firstOrNull()))

    /** DP109a, DP110a: how the pattern executor of a binding of [rule] hands values that read a lookup of the target to the run */
    private fun lookupWaitsFor(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): LookupWaits? {
        if (m2mExecution.checkOnly) return null
        return object : LookupWaits {
            override fun propertyValue(parent: TypedObject, property: String, reads: LookupReads, evaluate: () -> Pair<TypedObject, LookupReads>, apply: (TypedObject) -> Unit, bindingText: String): Boolean {
                val og = m2mExecution.targetAccessorMutator
                val waiting = m2mExecution.pendingLookupOf(parent, property)
                if (null != waiting) {
                    // DP110a: a second binding that wants a value for a property that waits records its wish (differing wishes are F13, in every order)
                    waiting.wishes.add(M2mTransformExecution.LookupWish(evaluate, apply, bindingText))
                    m2mExecution.setPendingTypes(waiting, (waiting.types + reads.types).distinct())
                    waiting.readPending = waiting.readPending || reads.readPending
                    m2mExecution.evaluationTrace("property '$property' waits for a lookup: the value $bindingText wants is set with it.")
                    return true
                }
                if (reads.any.not()) return false
                val unit = m2mExecution.unitStack.firstOrNull()
                // nothing can change what the lookup finds, and it reads no property that waits: the value is final, it is set now
                if (reads.readPending.not() && lookupCouldStillChange(m2mExecution, reads.types, unit).not()) return false
                m2mExecution.addPendingLookup(M2mTransformExecution.PendingLookup(parent, property, unit, mutableListOf(M2mTransformExecution.LookupWish(evaluate, apply, bindingText))).also {
                    it.types = reads.types
                    it.readPending = reads.readPending
                    it.computedAt = m2mExecution.lookupSettled
                })
                og.markPendingProperty(parent, property, true)
                m2mExecution.evaluationTrace("property '$property' of '${parent.type.typeName.value}' reads a lookup of the target that may still change: it is set when its wait ends.")
                return true
            }

            override fun constructorValueWaits(reads: LookupReads, root: Boolean): Boolean {
                if (m2mExecution.finalRound || m2mExecution.lookupsFinal) return false
                // the root object of a top unit's own template: the unit waits (nothing is built for it yet); another object waits alone
                if (root && (m2mExecution.unitStack.size != 1 || m2mExecution.unitStack.first().first !== rule)) return constructorValueWaits(reads, false)
                if (root.not() && m2mExecution.unitStack.isEmpty()) return false
                return reads.readPending || lookupCouldStillChange(m2mExecution, reads.types, m2mExecution.unitStack.firstOrNull())
            }

            override fun matchWaits(type: TypeInstance, properties: Set<String>, constructorValues: Map<String, TypedObject>, root: Boolean): Boolean {
                if (m2mExecution.finalRound || m2mExecution.lookupsFinal || m2mExecution.pendingLookups.isEmpty()) return false
                if (root && (m2mExecution.unitStack.size != 1 || m2mExecution.unitStack.first().first !== rule)) return matchWaits(type, properties, constructorValues, false)
                if (root.not() && m2mExecution.unitStack.isEmpty()) return false
                val inside = m2mExecution.unitStack.firstOrNull()
                val og = m2mExecution.targetAccessorMutator
                val primitive = constructorValues.filterValues { v -> og.untyped(v).let { it is net.akehurst.language.asm.api.AsmPrimitive || it is String || it is Number || it is Boolean } }
                // speed only: with a primitive constructor 'val', only the pending lookups whose object has that value can be of an object the template matches
                val fixed = primitive.entries.firstOrNull { (n, _) ->
                    type.findAllResolvedPropertyOrNull(net.akehurst.language.types.api.PropertyName(n))?.let { it.isConstructor && it.isReadOnly && it.isStored } == true
                }
                val among: List<M2mTransformExecution.PendingLookup> = when (val first = fixed) {
                    null -> m2mExecution.pendingLookups
                    else -> {
                        val (at, byHash) = m2mExecution.pendingLookupsByValue.getOrPut(first.key) { Pair(IntArray(1), HashMap()) }
                        val log = m2mExecution.pendingLookupLog
                        while (at[0] < log.size) {
                            val p = log[at[0]++]
                            val v = og.untyped(quietly(og) { og.getProperty(p.obj, first.key) })
                            byHash.getOrPut(AglValueEquality.hashIn(og, v)) { mutableListOf() }.add(p)
                        }
                        byHash[AglValueEquality.hashIn(og, og.untyped(first.value))]?.filter { it.alive } ?: emptyList()
                    }
                }
                return among.any { p ->
                    p.property in properties && typesRelated(og.typeFor(og.untyped(p.obj), p.obj.type), type) &&
                            primitive.all { (n, v) -> AglValueEquality.equalIn(og, og.untyped(quietly(og) { og.getProperty(p.obj, n) }), og.untyped(v)) } &&
                            (null == inside || null == p.unit || p.unit.first !== inside.first || p.unit.second.keys != inside.second.keys || p.unit.second.any { (d, v) -> M2mTraceKey.same(v, inside.second[d]!!).not() })
                }
            }

            override fun takeStepWait(): LookupReads? = m2mExecution.stepWaitReads.also { m2mExecution.stepWaitReads = null }

            override fun deferSteps(reads: LookupReads, rerun: () -> Pair<Boolean, LookupReads>) {
                m2mExecution.pendingSteps.add(M2mTransformExecution.PendingSteps(m2mExecution.unitStack.firstOrNull(), m2mExecution.placeStack.lastOrNull(), reads, rerun).also { it.computedAt = m2mExecution.lookupSettled })
                m2mExecution.evaluationTrace("a constructor value reads a lookup of the target that may still change: the object is built when its wait ends.")
            }
        }
    }

    /**
     * DP110a: sets each property that waits for a lookup whose wait has ended (no unit that is not finished can still change what its lookup finds, and
     * it reads no property that still waits), with the values its wishes give now, in order (F13 between differing wishes, Q11 for a 'val' of an existing
     * object, as for any value). With [final] (every unit is finished or decided) every property is set, except those that wait for each other: an ERROR.
     * True if one was set.
     */
    private fun settlePendingLookups(m2mExecution: M2mTransformExecution, final: Boolean): Boolean {
        var any = false
        while (true) {
            val steps = settlePendingSteps(m2mExecution, final)
            val props = settlePendingProperties(m2mExecution, final)
            if (steps.not() && props.not()) return any
            any = true
        }
    }

    /** DP109a: runs again the skipped steps of each binding whose constructor value's wait has ended (with [final]: all, the values read as they are) */
    private fun settlePendingSteps(m2mExecution: M2mTransformExecution, final: Boolean): Boolean {
        if (m2mExecution.pendingSteps.isEmpty()) return false
        var any = false
        var changed = true
        while (changed) {
            changed = false
            for (p in m2mExecution.pendingSteps.toList()) {
                if (final.not() && p.reads.readPending && p.computedAt == m2mExecution.lookupSettled) continue
                if (final.not() && lookupCouldStillChange(m2mExecution, p.reads.types, null)) continue
                if (final && p.reads.readPending) m2mExecution.issues.error(
                    null, M2mTransformIssues.M2M_142_LOOKUP_WAIT_CIRCLE,
                    "A constructor value in the template of rule '${p.unit?.first?.name?.value}' reads a lookup of the target and a property that waits for it in turn: the values wait for each other in a circle; the object is built with the values as they are."
                )
                m2mExecution.pendingSteps.remove(p)
                p.unit?.let { m2mExecution.unitStack.add(it) }
                m2mExecution.placeStack.add(p.place)
                m2mExecution.lookupsFinal = final
                m2mExecution.lookupsRerun = true
                val (done, reads) = try {
                    p.rerun()
                } finally {
                    m2mExecution.lookupsRerun = false
                    m2mExecution.lookupsFinal = false
                    m2mExecution.placeStack.removeAt(m2mExecution.placeStack.lastIndex)
                    p.unit?.let { m2mExecution.unitStack.removeLast() }
                }
                // steps that wait again are handed over again by the executor (deferSteps); only their reads are kept here
                if (done.not()) {
                    m2mExecution.pendingSteps.lastOrNull()?.let { it.reads = reads }
                    continue
                }
                any = true
                changed = true
            }
        }
        return any
    }

    private fun settlePendingProperties(m2mExecution: M2mTransformExecution, final: Boolean): Boolean {
        if (m2mExecution.pendingLookups.isEmpty()) return false
        val og = m2mExecution.targetAccessorMutator
        var any = false
        var changed = true
        // speed only: whether a lookup of these types can still change, once per settling (no unit acts during it)
        val canChange = HashMap<List<TypeInstance>, Boolean>()
        fun couldChange(types: List<TypeInstance>) = canChange.getOrPut(types) { lookupCouldStillChange(m2mExecution, types, null) }
        while (changed) {
            changed = false
            // speed only: those whose lookup types can still change are skipped as groups (in the order of [pendingLookups])
            val consider = when {
                final -> m2mExecution.pendingLookups.toList()
                else -> m2mExecution.pendingLookupsByTypes.entries.filter { couldChange(it.key).not() }.flatMap { it.value }.sortedBy { it.seq }
            }
            for (p in consider) {
                if (p.alive.not()) continue
                // speed only: judged first by what the values read when last computed; they are computed again only when that wait may have ended
                if (final.not() && couldChange(p.types)) continue
                if (final.not() && p.readPending && p.computedAt == m2mExecution.lookupSettled) continue
                // its own property is not a read of a property that waits
                og.markPendingProperty(p.obj, p.property, false)
                val values = p.wishes.map { it.evaluate() }
                val readPending = values.any { it.second.readPending }
                m2mExecution.setPendingTypes(p, values.flatMap { it.second.types }.distinct())
                p.readPending = readPending
                p.computedAt = m2mExecution.lookupSettled
                val waits = readPending || couldChange(p.types)
                if (waits && final.not()) {
                    og.markPendingProperty(p.obj, p.property, true)
                    continue
                }
                m2mExecution.removePendingLookup(p)
                if (waits && readPending) {
                    // only properties that wait for each other are left: a circle
                    m2mExecution.issues.error(
                        null, M2mTransformIssues.M2M_142_LOOKUP_WAIT_CIRCLE,
                        "Property '${p.property}' of '${p.obj.type.typeName.value}', given by ${p.wishes.first().bindingText}, reads a lookup of the target and a property that waits for it in turn: the values wait for each other in a circle and the property is not set."
                    )
                    continue
                }
                p.wishes.zip(values).forEach { (w, v) -> w.apply(v.first) }
                m2mExecution.lookupSettled++
                any = true
                changed = true
            }
        }
        return any
    }

    /**
     * S10 (DP110a): whether the 'when' just evaluated read a property that waits for a lookup: counted by the accessor-mutators ([readDelta]) or found
     * among its target reads; a property of the unit that is being applied, read by a 'when' inside it (a deferred question about an ancestor), is read as it is
     */
    private fun readsPendingLookup(m2mExecution: M2mTransformExecution, reads: List<M2mTransformExecution.TargetRead>, readDelta: Boolean): Boolean {
        if (m2mExecution.pendingLookups.isEmpty()) return false
        val inside = m2mExecution.unitStack.firstOrNull()
        fun sameUnit(p: M2mTransformExecution.PendingLookup) = null != inside && null != p.unit && p.unit.first === inside.first &&
                p.unit.second.keys == inside.second.keys && p.unit.second.all { (d, v) -> M2mTraceKey.same(v, inside.second[d]!!) }
        val relevant = m2mExecution.pendingLookups.filter { sameUnit(it).not() }
        if (relevant.isEmpty()) return false
        if (readDelta) return true
        return reads.any { rd -> relevant.any { p -> p.property == rd.property && (rd.obj?.let { M2mTraceKey.same(it, p.obj) } ?: typesRelated(rd.type, p.obj.type)) } }
    }

    /** DP55a: a unit that is not finished could still break the partner [cand] of [rule]'s target template (its own properties judged on [cand]) */
    private fun couldStillBreak(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, cand: TypedObject?): Boolean =
        couldStillChange(m2mExecution, readPairs(m2mExecution, rule).map { (t, p, isRoot) -> M2mTransformExecution.TargetRead(t, p, if (isRoot) cand else null) })

    /**
     * the alternatives (variables) of 'r' that apply to 'source', one object per source domain: its templates match and its 'when' holds;
     * and whether a 'when' had to wait (B2). A mapping that does not map towards the target domain does not apply (MA4).
     */
    private fun applyingAlternatives(m2mExecution: M2mTransformExecution, r: M2mTransformRule, source: Map<DomainReference, TypedObject>, ruleArgs: Map<String, TypedObject>): Pair<List<EvaluationContext>, Boolean> {
        val pr = r as? M2mTransformPatternRule ?: return Pair(emptyList(), false)
        if (r is M2MTransformMapping && null == r.findOwnedDomainAssignmentOrNull(m2mExecution.targetDomainRef)) return Pair(emptyList(), false)
        var alts = listOf(TemplateMatchResult.EMPTY())
        for ((dr, v) in source) {
            val tmpl = pr.findOwnedDomainTemplateOrNull(dr)?.rhs
            val sigType = r.findOwnedDomainSignatureOrNull(dr)?.variable?.type
            if (null != sigType && v.type.conformsTo(sigType).not()) return Pair(emptyList(), false)
            val name = r.findOwnedDomainSignatureOrNull(dr)?.variable?.name?.value
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            val withName = alts.map { a -> name?.let { a.withVariable(it, v) } ?: a }.filter { it.isMatch }
            alts = when (tmpl) {
                null -> withName
                else -> {
                    val m = inSourceDomain(m2mExecution, dr, og) { matchVariablesFromRhs(m2mExecution, EvaluationContext.of(ruleArgs), og, v, tmpl) }
                    withName.flatMap { a -> m.alternatives.map { a.merge(it) } }.filter { it.isMatch }
                }
            }
            if (alts.isEmpty()) return Pair(emptyList(), false)
        }
        alts = alts.filter { deferredHoldWhereBound(it) { og, e, ex -> evaluate(m2mExecution, og, e, ex) } }
        val params = parameterArguments(r) { ruleArgs[it] }
        val w = pr.when_
        var waited = false
        val applies = alts.mapNotNull { a ->
            val aevc = EvaluationContext.of(params + a.matchedVariables)
            when (w) {
                null -> aevc
                else -> {
                    val waitedBefore = m2mExecution.whenWaited
                    m2mExecution.whenWaited = false
                    val (ok, after) = executeWhen(m2mExecution, r, w, aevc)
                    if (m2mExecution.whenWaited) waited = true
                    m2mExecution.whenWaited = waitedBefore
                    if (ok) after else null
                }
            }
        }
        return Pair(applies, waited)
    }

    /** the types of the objects 'rule' can build towards the target domain: its target template and the rules its 'where' calls, and the rules extending those */
    private fun builtTypes(m2mExecution: M2mTransformExecution, rule: M2mTransformRule): List<TypeInstance> {
        val td = m2mExecution.targetDomainRef
        val visited = mutableListOf<M2mTransformRule>()
        val types = mutableListOf<TypeInstance>()
        val work = ArrayDeque(listOf(rule))
        while (work.isNotEmpty()) {
            val r = work.removeFirst()
            if (visited.any { it === r }) continue
            visited.add(r)
            r.findOwnedDomainSignatureOrNull(td)?.variable?.type?.let { types.add(it) }
            val tw = ArrayDeque<PropertyTemplateRhs>()
            (r as? M2mTransformPatternRule)?.findOwnedDomainTemplateOrNull(td)?.rhs?.let { tw.add(it) }
            while (tw.isNotEmpty()) {
                when (val t = tw.removeFirst()) {
                    is ObjectTemplate -> { t.type?.let { types.add(it) }; t.propertyTemplate.forEach { tw.add(it.rhs) } }
                    is CollectionTemplate -> t.elements.forEach { tw.add(it) }
                    else -> Unit
                }
            }
            (r as? M2mTransformPatternRule)?.where?.forEach { w ->
                m2mExecution.ruleFor(w)?.let { c ->
                    work.add(c)
                    m2mExecution.targetTransform.allRule.filter { e -> e !== c && e.extendsRule(c) { m2mExecution.ruleNamed(it) } }.forEach { work.add(it) }
                }
            }
        }
        return types
    }

    /**
     * one atom of a 'when': a 'related'/'mapped' call, or an expression without calls (see [executeWhenInternal]).
     * B1b (David 28 Dec 2026): a call only asks the models, see [relatedInModels]; a table call is answered by its first row with the source values (C18a).
     */
    private inline fun whenAtomInternal(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        when_: Expression,
        binds: Boolean,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Pair<WhenValue, EvaluationContext> = when (when_) {
        is RuleWhenRelationHolds, is RuleWhenMappingHolds -> when (val rule = m2mExecution.ruleFor(when_)) {
            null -> {
                m2mExecution.errorIssue("In 'when' clause of rule '${owningRule.name.value}', rule '${when_.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                Pair(WhenValue.ERROR, evc)
            }

            is M2MTransformTable -> {
                val (after, _) = checkTableCallInternal(m2mExecution, when_, "when '${when_.asString()}'", rule, evc, evaluate)
                when (after) {
                    null -> Pair(WhenValue.FALSE, evc)
                    else -> Pair(WhenValue.TRUE, if (binds) after else evc)
                }
            }

            else -> {
                val (v, found) = relatedInModels(m2mExecution, when_, rule, evc)
                val bindTarget = binds && when_.domainArgumentByDomain[m2mExecution.targetDomainRef].let { it is RootExpression && null == evc.getOrInParent(it.name) }
                Pair(v, if (WhenValue.TRUE == v && bindTarget) bindWhenTarget(m2mExecution, owningRule, when_, found, evc) else evc)
            }
        }

        is RuleWhenRelationHoldsForAll, is RuleWhenMappingHoldsForAll -> when (val rule = m2mExecution.ruleFor(when_)) {
            null -> {
                m2mExecution.errorIssue("In 'when' clause of rule '${owningRule.name.value}', rule '${when_.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                Pair(WhenValue.ERROR, evc)
            }

            else -> {
                // element-wise: element i of each source collection; the target value is the list of the partners found
                val source = when_.domainArgumentByDomain.filterKeys { it != m2mExecution.targetDomainRef }.entries.associate { (dr, ex) ->
                    val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
                    Pair(dr, listOf(evaluate(og, evc, ex)))
                }
                when (val elements = sourceElementsForAll(m2mExecution, owningRule, when_, source)) {
                    null -> Pair(WhenValue.ERROR, evc)
                    else -> {
                        var result = WhenValue.TRUE
                        val partners = mutableListOf<TypedObject>()
                        for (el in elements) {
                            val names = el.keys.associateWith { "\$element ${it.value}" }
                            val elEvc = evc.child(names.entries.associate { (dr, n) -> Pair(n, el[dr]!!.first()) })
                            val elCall = RuleWhenRelationHoldsDefault(when_.ruleName, when_.ruleArgument, names.entries.map { (dr, n) -> DomainAssignmentDefault(dr, RootExpressionDefault(n)) })
                            val (v, found) = when (rule) {
                                is M2MTransformTable -> checkTableCallInternal(m2mExecution, elCall, "when '${when_.asString()}'", rule, elEvc, evaluate).first
                                    ?.let { Pair(WhenValue.TRUE, null) } ?: Pair(WhenValue.FALSE, null)

                                else -> relatedInModels(m2mExecution, elCall, rule, elEvc)
                            }
                            when (v) {
                                WhenValue.TRUE -> found?.let { partners.add(it) }
                                WhenValue.FALSE, WhenValue.ERROR -> { result = v; break }
                                WhenValue.WAIT, WhenValue.UNKNOWN -> if (WhenValue.TRUE == result) result = v
                            }
                        }
                        when {
                            WhenValue.TRUE != result -> Pair(result, evc)
                            binds -> {
                                val tgtElemType = rule.findOwnedDomainSignatureOrNull(m2mExecution.targetDomainRef)?.variable?.type ?: StdLibDefault.AnyType
                                val tgtValue = m2mExecution.targetAccessorMutator.createCollection(StdLibDefault.List.type(listOf(tgtElemType.asTypeArgument)), partners)
                                val bindTarget = when_.domainArgumentByDomain[m2mExecution.targetDomainRef].let { it is RootExpression && null == evc.getOrInParent(it.name) }
                                Pair(WhenValue.TRUE, if (bindTarget) bindWhenTarget(m2mExecution, owningRule, when_, tgtValue, evc) else evc)
                            }

                            else -> Pair(WhenValue.TRUE, evc)
                        }
                    }
                }
            }
        }

        else -> {
            val srcOg = m2mExecution.domainAccessorMutator.entries.filterNot { it.key == m2mExecution.targetDomainRef }.first().value //should never be null!
            //FIXME: which og to use? all might be needed!
            val errorsBefore = m2mExecution.errorsRaisedCount()
            // DP66a (David 30 Dec 2026): an expression that reads a target object waits while a unit that is not finished can still set what it reads
            val reads = if (m2mExecution.checkOnly || m2mExecution.recheck) emptyList() else targetReads(m2mExecution, owningRule, when_, evc)
            val mayChange0 = reads.isNotEmpty() && couldStillChange(m2mExecution, reads)
            val pendingOgs = m2mExecution.domainAccessorMutator.values.distinct()
            val pendingBefore = pendingOgs.sumOf { it.pendingReadCount }
            val res = evaluate(srcOg, evc, when_)
            // S10 (DP110a): a read of a property that waits for a lookup waits for it like a #93 wait
            val readsPending = m2mExecution.checkOnly.not() && m2mExecution.recheck.not() &&
                    readsPendingLookup(m2mExecution, reads, pendingOgs.sumOf { it.pendingReadCount } != pendingBefore)
            val mayChange = mayChange0 || readsPending
            val v0 = when {
                res.type.conformsTo(StdLibDefault.Boolean) -> if (srcOg.valueOf(res) as Boolean) WhenValue.TRUE else WhenValue.FALSE
                // FR2 (David 24 Dec 2026): \$nothing because the evaluation raised an ERROR (e.g. a property that could not be read):
                // the 'when' does not hold, without a second ERROR, the first one reports the cause
                res.isNothing && m2mExecution.errorsRaisedCount() > errorsBefore -> WhenValue.ERROR
                else -> {
                    m2mExecution.errorIssue("In 'when' clause of rule '${owningRule.name.value}', the expression '${when_.asString()}' must give a Boolean, not a '${res.type.qualifiedTypeName.value}'.")
                    WhenValue.ERROR
                }
            }
            val v = when {
                mayChange.not() || WhenValue.ERROR == v0 -> v0
                m2mExecution.finalRound.not() -> WhenValue.WAIT
                // a closed group: no unit of it acts, so a value that makes the expression false stays false (DP66a, D1 (3)); not so for a property
                // that waits for a lookup, whose value is not known at all (S10)
                WhenValue.FALSE == v0 && readsPending.not() -> WhenValue.FALSE
                // otherwise no answer is justified (D1 (4))
                else -> {
                    // the binding asking, so that each binding caught in the circle is named
                    val asking = (m2mExecution.unitStack.firstOrNull() ?: m2mExecution.askingUnits.firstOrNull())?.let { (r, src) ->
                        " (" + mappingBindingText(m2mExecution, r, src) + ")"
                    } ?: ""
                    if (readsPending) m2mExecution.issues.error(
                        null, M2mTransformIssues.M2M_142_LOOKUP_WAIT_CIRCLE,
                        "The 'when' of rule '${owningRule.name.value}'$asking cannot be answered: the expression '${when_.asString()}' reads a target property whose value waits for a lookup that bindings waiting only for each other could still change."
                    ) else m2mExecution.issues.error(
                        null, M2mTransformIssues.M2M_134_WHEN_READ_MAY_CHANGE,
                        "The 'when' of rule '${owningRule.name.value}'$asking cannot be answered: the expression '${when_.asString()}' reads target values that bindings waiting only for each other could still change."
                    )
                    WhenValue.ERROR
                }
            }
            Pair(v, evc)
        }
    }

    /**
     * DP66a: the (type, property) pairs an expression of a 'when' reads from target objects: every property on the way from a variable that holds
     * a target object (the rule's target variable, or one bound by a 'when' call) to the value; the type of the first property is that of the object
     */
    private fun targetReads(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, expr: Expression, evc: EvaluationContext): List<M2mTransformExecution.TargetRead> {
        val td = m2mExecution.targetDomainRef
        val tdOg = m2mExecution.targetAccessorMutator
        val targetVars = (listOfNotNull(owningRule.findOwnedDomainSignatureOrNull(td)?.variable?.name?.value) +
                M2mWhenCalls.sites((owningRule as? M2mTransformPatternRule)?.when_).mapNotNull { (it.call.domainArgumentByDomain[td] as? RootExpression)?.name }).toSet()
        val reads = mutableListOf<M2mTransformExecution.TargetRead>()
        fun walk(e: Expression) {
            if (e is NavigationExpression) {
                val root = (e.start as? RootExpression)?.name
                val value = root?.takeIf { it in targetVars }?.let { evc.getOrInParent(it) }?.takeIf { tdOg.isNothing(it).not() }
                if (null != value) {
                    var type: TypeInstance = tdOg.typeFor(tdOg.untyped(value), value.type)
                    // DP66a (David 31 Dec 2026): the object of the first property read is known, so it is judged by value
                    var obj: TypedObject? = value
                    for (p in e.parts) {
                        if (p !is PropertyCall) break
                        reads.add(M2mTransformExecution.TargetRead(type, p.propertyName, obj))
                        type = StdLibDefault.AnyType
                        obj = null
                    }
                }
            }
            M2mWhenCalls.subExpressions(e).forEach { walk(it) }
        }
        walk(expr)
        return reads
    }

    /**
     * check mode: a call of a relation from a 'where'. The objects given for its source domains (every domain but the checked one,
     * m2mExecution.targetDomainRef) must match their templates. As QVT (MT-Q34, David 2026-12-19), the 'when' is a precondition
     * on the source values: if it does not hold for any match of them, the call holds trivially (nothing is required of the checked domain).
     * Otherwise the object of the checked domain (given, or found via records or bound neighbours) must match its template
     * and every 'where' call must hold.
     */
    private inline fun checkRelationInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        domainArguments: Map<DomainReference, Expression>,
        ruleArguments: Map<SimpleName, Expression>,
        callerEvc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        matchVariablesFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, accessorMutator: ObjectGraphAccessorMutator, src: TypedObject, rhs: PropertyTemplateRhs) -> TemplateMatchAlternatives,
        lookupTargetViaBoundNeighbors: (m2mExecution: M2mTransformExecution, template: PropertyTemplateRhs, tgtVarName: String, evc: EvaluationContext) -> TypedObject?,
        executeWhen: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: Expression, evc: EvaluationContext) -> Pair<Boolean, EvaluationContext>,
        checkWhere: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>
    ): Pair<Boolean, EvaluationContext> {
        // MT-Q35: a 'when' that uses a variable with no value in this direction (beyond those the call gives): reported (once), the call does not hold
        val givenVariables = rule.domainSignatureByDomain.filterKeys { it in domainArguments }.values.map { it.variable.name.value }.toSet()
        if (m2mExecution.cannotCheck(rule, givenVariables)) return Pair(false, callerEvc)

        // --- STEP 1: MAP INCOMING ARGUMENTS TO LOCAL PARAMETERS ---
        val localBindings = mutableMapOf<String, TypedObject>()
        ruleArguments.forEach { (name, exp) -> localBindings[name.value] = evaluate(m2mExecution.targetAccessorMutator, callerEvc, exp) }
        rule.domainSignatureByDomain.forEach { (domainRef, signature) ->
            val argExpr = domainArguments[domainRef]
            if (argExpr != null) {
                val og = m2mExecution.domainAccessorMutator[domainRef] ?: error("ObjectGraph not found for domain $domainRef")
                val resolvedArg = evaluate(og, callerEvc, argExpr)

                val localParamName = signature.variable.name.value
                localBindings[localParamName] = resolvedArg
            }
        }
        // Create an isolated child context for the relation's internal matching execution
        val childInitialEvc = EvaluationContext.of(localBindings)

        // --- STEP 2: INTERNAL DOMAIN PATTERN MATCHING ---
        // the source domains first, then (after the 'when') the checked domain
        var currentAlternatives = listOf(childInitialEvc)
        // TX1 b: for each alternative, the property templates whose expressions use a variable another domain binds (compared before the 'where')
        var deferredOf: Map<EvaluationContext, List<TemplateDeferredCheck>> = emptyMap()
        // A11: the source binding (index) each alternative extends; every source binding must hold, not just one
        var bindingOf: Map<EvaluationContext, Int> = emptyMap()
        var bindingCount = 0
        val (checkedTemplates, sourceTemplates) = rule.domainTemplateByDomain.entries.partition { it.key == m2mExecution.targetDomainRef }
        for (phase in listOf(sourceTemplates, checkedTemplates)) {
            if (phase === checkedTemplates) {
                // the 'when' is a precondition on the source values
                val w = rule.when_
                if (null != w) {
                    val holding = currentAlternatives.filter { executeWhen(m2mExecution, rule, w, it).first }
                    if (holding.isEmpty()) {
                        m2mExecution.evaluationTrace("when clause of relation '${rule.name.value}' does not hold for the source values: the call holds trivially.")
                        return Pair(true, callerEvc)
                    }
                    currentAlternatives = holding
                }
                bindingOf = currentAlternatives.withIndex().associate { (i, a) -> Pair(a, i) }
                bindingCount = currentAlternatives.size
            }
            for ((domainRef, objectTemplate) in phase) {
                val og = m2mExecution.domainAccessorMutator[domainRef] ?: error("ObjectGraph not found for domain $domainRef")
                val nextAlternatives = mutableListOf<EvaluationContext>()
                val nextDeferred = mutableMapOf<EvaluationContext, List<TemplateDeferredCheck>>()
                val nextBinding = mutableMapOf<EvaluationContext, Int>()

                for (altEvc in currentAlternatives) {
                    val localParamName = rule.findOwnedDomainSignatureOrNull(domainRef)?.variable?.name?.value ?: error("Domain signature name not found")
                    val alreadyBoundObj = altEvc.getOrInParent(localParamName)

                    if (alreadyBoundObj != null && !og.isNothing(alreadyBoundObj)) {
                        // Scenario A: The parameter was passed in by the caller. Validate it.
                        val matchResult = deferringUnbound(m2mExecution) { matchVariablesFromRhs(m2mExecution, altEvc, og, alreadyBoundObj, objectTemplate) }
                        if (matchResult.alternatives.isNotEmpty()) {
                            matchResult.alternatives.forEach {
                                val newFrame = altEvc.child(it.matchedVariables)
                                nextAlternatives.add(newFrame)
                                nextDeferred[newFrame] = (deferredOf[altEvc] ?: emptyList()) + it.deferred
                                bindingOf[altEvc]?.let { b -> nextBinding[newFrame] = b }
                            }
                        }
                    } else {
                        // Scenario B: Parameter wasn't passed. Look it up using neighbors or trace records.
                        val candidateObjects = mutableListOf<TypedObject>()

                        // Fallback check 1: Trace records
                        val record = m2mExecution.records[rule]
                        record?.alternatives?.mapNotNull { it[domainRef] }?.let { candidateObjects.addAll(it) }

                        // Fallback check 2: Neighbor template tracking (like finding 'sm' from bound 'pd')
                        val targetVarName = rule.findOwnedDomainSignatureOrNull(domainRef)!!.variable.name.value
                        val neighborCandidate = lookupTargetViaBoundNeighbors(m2mExecution, objectTemplate, targetVarName, altEvc)
                        if (neighborCandidate != null) candidateObjects.add(neighborCandidate)

                        for (candidate in candidateObjects) {
                            val matchResult = deferringUnbound(m2mExecution) { matchVariablesFromRhs(m2mExecution, altEvc, og, candidate, objectTemplate) }
                            if (matchResult.alternatives.isNotEmpty()) {
                                matchResult.alternatives.forEach {
                                    val newFrame = altEvc.child(it.matchedVariables)
                                    newFrame.setNamedValue(localParamName, candidate)
                                    nextAlternatives.add(newFrame)
                                    nextDeferred[newFrame] = (deferredOf[altEvc] ?: emptyList()) + it.deferred
                                    bindingOf[altEvc]?.let { b -> nextBinding[newFrame] = b }
                                }
                            }
                        }
                    }
                }
                currentAlternatives = nextAlternatives
                deferredOf = nextDeferred
                bindingOf = nextBinding
                if (currentAlternatives.isEmpty()) return Pair(false, callerEvc) // Early exit if any domain match falls through
            }
        }
        // TX1 b: every domain is matched, so the deferred property templates can be compared
        currentAlternatives = currentAlternatives.filter { deferredHoldInternal(deferredOf[it] ?: emptyList(), it, evaluate) }

        // --- STEP 3: the 'where' calls (of any kind: relation, mapping, table, 'all'), each may bind variables for the next ---
        // A11: every source binding must hold (by one of its alternatives); the values bound back are those of the first binding
        var winningAlternative: EvaluationContext? = null
        for (b in 0 until bindingCount) {
            val winner = firstAlternativeWhereHolds(m2mExecution, rule, currentAlternatives.filter { bindingOf[it] == b }, checkWhere)
            if (null == winner) {
                winningAlternative = null
                break
            }
            if (0 == b) winningAlternative = winner
        }

        // --- STEP 4: PREPARE PAIR RETURN FOR CALLER ---
        return if (winningAlternative != null) {
            // Create an isolated return frame on top of the caller context to receive values
            val outputFrame = callerEvc.child()

            rule.domainSignatureByDomain.forEach { (domainRef, signature) ->
                val argExpr = domainArguments[domainRef]
                if (argExpr is RootExpression) { // E.g. mapping internal 'sm' back to caller's 'myStateMachineVar'
                    val localParamName = signature.variable.name.value
                    val resolvedValue = winningAlternative.getOrInParent(localParamName)
                    if (resolvedValue != null) {
                        outputFrame.setNamedValue(argExpr.name, resolvedValue)
                    }
                }
            }
            Pair(true, outputFrame)
        } else {
            Pair(false, callerEvc)
        }
    }

    /** the first of 'alternatives' for which every 'where' call of 'rule' holds, with the variables the calls bind; null if there is none */
    private inline fun firstAlternativeWhereHolds(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformPatternRule,
        alternatives: List<EvaluationContext>,
        checkWhere: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, where: RuleWhere, evc: EvaluationContext) -> Pair<EvaluationContext?, String?>
    ): EvaluationContext? {
        // recheck5 D: a choice point of the whole transform (the fitting alternatives in order, passing over as many as the choice being tried says);
        // 'unique domain' (3), (4): an alternative whose pair is against a marker does not fit, and the pair taken counts for the rule (as in enforce)
        val skip = m2mExecution.nextChoiceSkip()
        var fitting = 0
        for ((ai, altEvc) in alternatives.withIndex()) {
            var cevc: EvaluationContext = altEvc
            var wherePassed = true
            for (rw in rule.where) {
                val next = checkWhere(m2mExecution, rule, rw, cevc).first
                if (null == next) {
                    wherePassed = false
                    break
                }
                cevc = next
            }
            if (wherePassed.not()) continue
            val pair = rule.domainSignature.mapNotNull { sig -> cevc.getOrInParent(sig.variable.name.value)?.let { Pair(sig.domainRef, it) } }.toMap()
            if (pair.size == rule.domainSignature.size && null != m2mExecution.uniquePairConflict(rule, pair)) continue
            if (fitting < skip) {
                fitting++
                continue
            }
            m2mExecution.choiceMade(skip, ai + 1 < alternatives.size, true)
            if (pair.size == rule.domainSignature.size) m2mExecution.chooseUniquePair(rule, pair)
            pair[m2mExecution.targetDomainRef]?.let { t -> m2mExecution.chooseCheckPair(rule, pair.filterKeys { it != m2mExecution.targetDomainRef }, t) }
            return cevc
        }
        m2mExecution.choiceMade(skip, false, false)
        return null
    }

    private inline fun lookupTargetViaBoundNeighborsInternal(
        m2mExecution: M2mTransformExecution,
        template: PropertyTemplateRhs,
        tgtVarName: String,
        evc: EvaluationContext,
        getProperty: (obj: TypedObject, name: String) -> TypedObject,
        lookupTargetViaBoundNeighbors: (m2mExecution: M2mTransformExecution, template: PropertyTemplateRhs, tgtVarName: String, evc: EvaluationContext) -> TypedObject?
    ): TypedObject? {
        if (template !is ObjectTemplate) return null

        // Scan properties of this template to find nested elements that are already bound
        template.propertyTemplateByName.forEach { (propName, propTemplate) ->
            val rhs = propTemplate.rhs
            if (rhs is ObjectTemplate) {
                val nestedId = rhs.identifier?.value
                val boundNeighbor = nestedId?.let { evc.getOrInParent(it) }

                if (boundNeighbor != null && !m2mExecution.targetAccessorMutator.isNothing(boundNeighbor)) {
                    // We found a bound neighbor (like 'pd' inside the StateMachine template)!
                    // Look at the nested template properties to see if it points back to our target variable name
                    rhs.propertyTemplateByName.forEach { (neighborPropName, neighborPropTemplate) ->
                        val neighborRhs = neighborPropTemplate.rhs
                        // not '&q == x' (EP73): that is a reference, not the target object
                        if (neighborPropTemplate.isReference.not() && neighborRhs is PropertyTemplateExpression && neighborRhs.expression is RootExpression) {
                            if ((neighborRhs.expression as RootExpression).name == tgtVarName) {
                                // Jackpot! The neighbor's property (e.g., pd.observableStateMachine) points to our target variable (sm)
                                val candidate = getProperty(boundNeighbor, neighborPropName.value)
                                if (!m2mExecution.targetAccessorMutator.isNothing(candidate)) {
                                    return candidate
                                }
                            }
                        }
                    }
                }
                // Recurse deeper into nested object templates if needed
                val deepMatch = lookupTargetViaBoundNeighbors(m2mExecution, rhs, tgtVarName, evc)
                if (deepMatch != null) return deepMatch
            }
        }
        return null
    }

    private inline fun executeWhereInternal(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        where: RuleWhere,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject,
        evaluateArguments: (m2mExecution: M2mTransformExecution, arguments: Map<DomainReference, Expression>, evc: EvaluationContext) -> Map<DomainReference, List<TypedObject>>,
        sourceMatches: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Boolean,
        executeRuleWhere: (m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, rule: M2mTransformRule, ruleArguments: Map<String, TypedObject>, source: Map<DomainReference, List<TypedObject>>) -> TypedObject?
    ): EvaluationContext {
        // R2 (David 28 Dec 2026, Part III "Calls that do not apply"): a call's arguments are evaluated only when the called rule applies
        // in the current direction; a mapping that does not map towards the target domain is skipped without evaluating them
        m2mExecution.ruleFor(where)?.let { rule ->
            if (rule is M2MTransformMapping && null == rule.findOwnedDomainAssignmentOrNull(m2mExecution.targetDomainRef)) {
                m2mExecution.evaluationTrace("mapping '${rule.name.value}' does not map towards '${m2mExecution.targetDomainRef.value}', the call in the 'where' of '${owningRule.name.value}' is skipped, its arguments are not evaluated.")
                val targetArg = where.domainArgumentByDomain[m2mExecution.targetDomainRef]
                return when (targetArg) {
                    is RootExpression if "\$something" == targetArg.name -> evc
                    is RootExpression -> evc.setNamedValue(targetArg.name, m2mExecution.targetAccessorMutator.nothing())
                    else -> evc
                }
            }
        }
        // DP109a: a call whose arguments read a lookup of the target that may still change waits (it is run when the wait ends)
        val tdOg = m2mExecution.targetAccessorMutator
        val fromStep = m2mExecution.whereFromStep
        m2mExecution.whereFromStep = false
        val recording = fromStep && m2mExecution.checkOnly.not() && m2mExecution.unitStack.isNotEmpty() && m2mExecution.lookupsFinal.not()
        val pendingBefore = tdOg.pendingReadCount
        val mark = if (recording) tdOg.beginRecordingLookupReads() else null
        val ruleArguments: Map<String, TypedObject>
        val boundArgsEarly: Map<DomainReference, List<TypedObject>>?
        try {
            ruleArguments = where.ruleArgumentByName.entries.associate {
                val value = evaluate(m2mExecution.targetAccessorMutator, evc, it.value)
                Pair(it.key.value, value)
            }
            boundArgsEarly = if (where is RuleWhereCallRelation || where is RuleWhereCallMapping) evaluateArguments(m2mExecution, where.domainArgumentByDomain, evc) else null
        } finally {
            if (recording) {
                val reads = LookupReads(tdOg.endRecordingLookupReads(mark).distinct(), tdOg.pendingReadCount != pendingBefore)
                if (reads.any && whereArgumentsWait(m2mExecution, reads)) m2mExecution.stepWaitReads = reads
            }
        }
        if (null != m2mExecution.stepWaitReads) {
            m2mExecution.evaluationTrace("the arguments of the call '${where.ruleName.value}' in the 'where' of '${owningRule.name.value}' read a lookup of the target that may still change: the call is made when the wait ends.")
            return evc
        }
        return when (where) { //TODO: support more complex expressions - override the expression interpreter to intercept function calls as rule-calls
            is RuleWhereCallRelation, is RuleWhereCallMapping -> m2mExecution.ruleFor(where)?.let { rule ->
                val boundArgs = boundArgsEarly!!
                val srcArgs = boundArgs.filterKeys { it != m2mExecution.targetDomainRef }
                var skipped = false
                val tgtValue = when {
                    // C2a: source values that the called rule's templates do not match are skipped, with the same warning as in a check
                    sourceMatches(m2mExecution, rule, srcArgs, ruleArguments).not() -> {
                        m2mExecution.warnSourceNotMatched(rule, srcArgs)
                        skipped = true
                        null
                    }

                    // DP58e X4: a call for a 'ref' property keeps what it held before the run if the call holds for it
                    else -> refCallKept(m2mExecution, rule, srcArgs, ruleArguments, boundArgs)
                        ?: refCallDeferred(m2mExecution, rule, srcArgs, ruleArguments, boundArgs)
                        ?: executeRuleWhere(m2mExecution, owningRule, rule, ruleArguments, boundArgs).also {
                            // IV1: a relation that cannot be enforced towards the target domain is already reported
                            if (null == it && (rule is M2MTransformRelation && m2mExecution.cannotEnforce(rule)).not()) m2mExecution.warnIssue("In rule '${owningRule.name.value}' the 'where' clause matched nothing.")
                        }
                }
                val targetArg = where.domainArgumentByDomain[m2mExecution.targetDomainRef]
                when (targetArg) {
                    null -> {
                        m2mExecution.errorIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' not found in rule call '${where.ruleName.value}' in 'where' clause of TransformRuleSet '${m2mExecution.targetTransform.name.value}'."
                        )
                        evc
                    }

                    // DP61: '$something' binds nothing

                    is RootExpression if "\$something" == targetArg.name -> evc

                    // C2a: a skipped call gives its target variable no value, so the caller's own template still finds or builds that object
                    is RootExpression if skipped -> evc

                    is RootExpression -> when (tgtValue) {
                        null -> evc.setNamedValue(targetArg.name, m2mExecution.targetAccessorMutator.nothing())
                        else -> evc.setNamedValue(targetArg.name, tgtValue)
                    }

                    else -> {
                        m2mExecution.warnIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' must be a variable, in rule call '${where.ruleName.value}' in 'where' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                        )
                        evc
                    }
                }
            } ?: run {
                m2mExecution.errorIssue("In 'where' clause of rule '${owningRule.name.value}', rule '${where.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                evc
            }

            is RuleWhereCallRelationForAll, is RuleWhereCallMappingForAll -> m2mExecution.ruleFor(where)?.let { rule ->
                val tgtElemType = rule.findOwnedDomainSignatureOrNull(m2mExecution.targetDomainRef)?.variable?.type ?: StdLibDefault.AnyType
                val tgtType = StdLibDefault.List.type(listOf(tgtElemType.asTypeArgument)) //TODO: get this from tgt variable
                val boundArgs = evaluateArguments(m2mExecution, where.domainArgumentByDomain, evc)
                // R3d (David 28 Dec 2026): 'all[min..max]' / 'opt'; with max <= 1 a domain value may be a single (nullable) value
                val bounds = (where as? RuleWhereForAll)?.bounds ?: CallBoundsDefault.ANY
                val callText = "the '${if (rule is M2MTransformRelation) "relate" else "map"} ${bounds.keyword()}' call to rule '${where.ruleName.value}' in the 'where' of '${owningRule.name.value}'"
                val targetArgName = (where.domainArgumentByDomain[m2mExecution.targetDomainRef] as? RootExpression)?.name
                val targetSingle = bounds.atMostOne && null != targetArgName && isSingleValuedVariable(owningRule, m2mExecution.targetDomainRef, targetArgName)
                val tgtValue = when {
                    // FR1 (David 24 Dec 2026): \$nothing (e.g. a property that could not be read, or is null) is no elements, without an issue
                    boundArgs.all { (k, v) -> v.all { it.type.isCollection || it.isNothing || bounds.atMostOne } } -> {
                        val sourceElements = mutableListOf<Map<DomainReference, List<TypedObject>>>()
                        val sourceCollType = mutableListOf<TypeInstance>()
                        boundArgs.entries.forEach { (dr, alts) ->
                            alts.forEach { to ->
                                sourceCollType.add(to.type)
                                if (to.isNothing) return@forEach
                                val og = m2mExecution.domainAccessorMutator[dr]!!
                                val add = { idx: Int, el: TypedObject ->
                                    if (idx >= sourceElements.size) {
                                        sourceElements.add(mutableMapOf())
                                    }
                                    if (null == sourceElements[idx][dr]) {
                                        (sourceElements[idx] as MutableMap)[dr] = mutableListOf()
                                    }
                                    (sourceElements[idx][dr] as MutableList).add(el)
                                }
                                when {
                                    to.type.isCollection -> og.forEachIndexed(to) { idx, el -> add(idx, el) }
                                    else -> add(0, to) // R3d: a single value is one element
                                }
                            }
                        }
                        val tgtList = sourceElements.mapNotNull { src ->
                            val srcOnly = src.filterKeys { it != m2mExecution.targetDomainRef }
                            when {
                                // C2a: an element that the called rule's templates do not match is skipped, with the same warning as in a check
                                sourceMatches(m2mExecution, rule, srcOnly, ruleArguments).not() -> {
                                    m2mExecution.warnSourceNotMatched(rule, srcOnly)
                                    null
                                }

                                else -> executeRuleWhere(m2mExecution, owningRule, rule, ruleArguments, src)
                            }
                        }
                        // warn only when no element matched
                        if (sourceElements.isNotEmpty() && tgtList.isEmpty() && (rule is M2MTransformRelation && m2mExecution.cannotEnforce(rule)).not()) m2mExecution.warnIssue("In rule '${owningRule.name.value}' the 'where' clause matched nothing.")
                        // R3d with C2a: the bounds count the elements that are related (the results), not those skipped
                        //if(sourceCollType.all { it. }) //TODO: check all colls are type of tgt
                        when {
                            bounds.allows(tgtList.size).not() -> {
                                m2mExecution.errorIssue("In ${callText}, ${tgtList.size} element(s) are related, the call allows ${bounds.min} to ${bounds.max ?: "*"}.")
                                null
                            }
                            // R3d: the target is a single nullable value, \$nothing for no element
                            targetSingle -> tgtList.firstOrNull() ?: m2mExecution.targetAccessorMutator.nothing()
                            sourceCollType.isEmpty() -> m2mExecution.targetAccessorMutator.nothing()
                            else -> m2mExecution.targetAccessorMutator.createCollection(tgtType, tgtList)
                        }
                    }

                    else -> {
                        m2mExecution.errorIssue(
                            "In 'where' clause of rule '${owningRule.name.value}' in '${m2mExecution.targetTransform.name.value}', the all call to rule '${where.ruleName.value}' is expecting a collection."
                        )
                        null
                    }
                }
                val targetArg = where.domainArgumentByDomain[m2mExecution.targetDomainRef]
                when (targetArg) {
                    null -> {
                        m2mExecution.errorIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' not found in rule call '${where.ruleName.value}' in 'where' clause of TransformRuleSet '${m2mExecution.targetTransform.name.value}'."
                        )
                        evc
                    }

                    // DP61: '$something' binds nothing

                    is RootExpression if "\$something" == targetArg.name -> evc

                    is RootExpression -> when (tgtValue) {
                        null -> evc.setNamedValue(targetArg.name, m2mExecution.targetAccessorMutator.nothing())
                        else -> evc.setNamedValue(targetArg.name, tgtValue)
                    }

                    else -> {
                        m2mExecution.warnIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' must be a variable, in rule call '${where.ruleName.value}' in 'where' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                        )
                        evc
                    }
                }
            } ?: run {
                m2mExecution.errorIssue("In 'where' clause of rule '${owningRule.name.value}', rule '${where.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                evc
            }

            else -> {
                m2mExecution.errorIssue("Cannot execute the 'where' clause.")
                evc
            }
        }
    }

    /**
     * R3d: true if variable [varName] of [rule]'s template for [domain] holds a single value (it is bound by a property whose type is not a collection),
     * false if it holds a collection (a collection property or a named gap) or is not found
     */
    private fun isSingleValuedVariable(rule: M2mTransformRule, domain: DomainReference, varName: String): Boolean {
        fun inRhs(rhs: PropertyTemplateRhs, owner: TypeInstance?, propertyName: SimpleName?): Boolean? = when (rhs) {
            is PropertyTemplateExpression -> when {
                (rhs.expression as? RootExpression)?.name == varName -> owner?.findAllResolvedPropertyOrNull(PropertyName(propertyName?.value ?: ""))?.typeInstance?.let { it.isCollection.not() }
                else -> null
            }

            is ObjectTemplate -> rhs.propertyTemplate.firstNotNullOfOrNull { pt -> inRhs(pt.rhs, rhs.type, pt.propertyName) }
            is CollectionTemplate -> when {
                rhs.gaps.any { it?.name?.value == varName } -> false
                else -> rhs.elements.firstNotNullOfOrNull { inRhs(it, null, null) }
            }

            else -> null
        }
        val pr = rule as? M2mTransformPatternRule ?: return false
        return pr.domainTemplate.filter { it.domainRef == domain }.firstNotNullOfOrNull { inRhs(it.rhs, null, null) } ?: false
    }

    /**
     * C2a: whether the source values of a call (one value per source domain) match the source templates of 'rule' (its 'when' is not evaluated).
     * True for a rule without templates (a table, an abstract rule: there the rules that extend it decide) and for a call that does not give
     * every source domain (a partial call).
     */
    private inline fun sourceMatchesInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        source: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        matchSourceVariables: (m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Map<DomainReference, TemplateMatchAlternatives>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Boolean {
        if (rule !is M2mTransformPatternRule) return true
        // IV1: a relation that cannot be enforced towards the target domain is reported when it is applied
        if (rule is M2MTransformRelation && m2mExecution.checkOnly.not() && m2mExecution.cannotEnforce(rule)) return true
        val srcDomains = rule.domainSignatureByDomain.keys.filter { it != m2mExecution.targetDomainRef }
        if (srcDomains.any { source.containsKey(it).not() }) return true
        val domToListOfAlts = deferringUnbound(m2mExecution) { matchSourceVariables(m2mExecution, rule, source, ruleArguments) }
        val altSources = domToListOfAlts.map { (k, v) -> Pair(k, v.alternatives) }.toMap().cartesianProduct()
        return altSources.any { alt ->
            val allVars = alt.values.merge()
            allVars.isMatch && deferredHoldInternal(allVars.deferred, EvaluationContext.of(ruleArguments + allVars.matchedVariables), evaluate)
        }
    }

    private inline fun executeRuleWhereInternal(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        rule: M2mTransformRule,
        ruleArguments: Map<String, TypedObject>,
        source: Map<DomainReference, List<TypedObject>>,
        executeRule: (m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) -> Unit
    ): TypedObject? {
        var mappingRecord = m2mExecution.records[rule]
        val match = when {
            null == mappingRecord -> {
                if (ruleInsideItself(m2mExecution, rule, source, ruleArguments)) return null
                executeRule(m2mExecution, rule, source, ruleArguments)
                mappingRecord = m2mExecution.records[rule]
                mappingRecord?.let { findMatchInMappingRecord(m2mExecution, mappingRecord, source, parameterArguments(rule) { ruleArguments[it] }) }
            }

            else -> {
                val matchFromExisting = findMatchInMappingRecord(m2mExecution, mappingRecord, source, parameterArguments(rule) { ruleArguments[it] })
                when {
                    null == matchFromExisting -> {
                        if (ruleInsideItself(m2mExecution, rule, source, ruleArguments)) return null
                        executeRule(m2mExecution, rule, source, ruleArguments)
                        mappingRecord = m2mExecution.records[rule]
                        mappingRecord?.let { findMatchInMappingRecord(m2mExecution, mappingRecord, source, parameterArguments(rule) { ruleArguments[it] }) }
                    }

                    else -> matchFromExisting
                }
            }
        }

        return match // the caller warns if nothing matched
    }

    /**
     * DP56a "Rule inside itself" (corrected by D7 and recheck2 D8): a call of [rule] with the same source values as an application of it
     * that is still running, with a target argument or place that comes out of that application, would build again: an ERROR, and the
     * call is not applied (otherwise two rules can build for each other for ever). Calls that hand on no built object end by "at most once".
     */
    private fun ruleInsideItself(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>): Boolean {
        if (m2mExecution.checkOnly || m2mExecution.applicationFrames.isEmpty()) return false
        val td = m2mExecution.targetDomainRef
        val src = source.filterKeys { it != td }
        val args = applicationArguments(m2mExecution, rule) { ruleArguments[it] }
        val given = listOfNotNull(m2mExecution.placeStack.lastOrNull()?.first) + (source[td] ?: emptyList())
        val givenKeys = given.filterNot { m2mExecution.targetAccessorMutator.isNothing(it) }.map { M2mSame(m2mExecution.targetAccessorMutator.untyped(it)) }
        if (givenKeys.isEmpty()) return false
        val earlier = m2mExecution.applicationFrames.firstOrNull { f ->
            f.rule === rule &&
                    src.all { (d, vs) -> f.source[d]?.let { fv -> vs.any { M2mTraceKey.same(it, fv) } } ?: false } &&
                    f.arguments.keys == args.keys && args.all { (k, v) -> M2mTraceKey.same(v, f.arguments[k]!!) } &&
                    givenKeys.any { it in f.out }
        } ?: return false
        val srcText = earlier.source.entries.joinToString { (d, v) -> valueText(m2mExecution.domainAccessorMutator[d] ?: m2mExecution.targetAccessorMutator, v) }
        m2mExecution.issues.error(
            null, M2mTransformIssues.M2M_126_RULE_INSIDE_ITSELF,
            "Rule '${rule.name.value}' is called again for the same source values ($srcText), with a target object that its earlier application built, and would build again; the call is not applied."
        )
        return true
    }

    private inline fun evaluateArgumentsInternal(
        m2mExecution: M2mTransformExecution,
        arguments: Map<DomainReference, Expression>,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Map<DomainReference, List<TypedObject>> {
        return arguments.mapNotNull { (domainRef, expr) ->
            if (expr is RootExpression) { // shortcut, saves evaluating a simple var name
                val value = evc.getOrInParent(expr.name)
                // a source value of $nothing is a value (it matches only $nothing), it is not unbound
                val isUnbound = null == value || (domainRef == m2mExecution.targetDomainRef && m2mExecution.targetAccessorMutator.isNothing(value))
                if (isUnbound.not()) {
                    Pair(domainRef, listOf(value!!))
                } else {
                    null // Omit from the map if it's currently unbound
                }
            } else {
                val og = m2mExecution.domainAccessorMutator[domainRef] ?: error("Domain Reference '${domainRef.value}' not found.")
                val res = inSourceDomain(m2mExecution, domainRef, og) { evaluate(og, evc, expr) }
                Pair(domainRef, listOf(res))
            }
        }.toMap()
    }

    private inline fun getSourceInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        arguments: Map<DomainReference, Expression>,
        evc: EvaluationContext,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Map<DomainReference, List<TypedObject>> {
        return (arguments - m2mExecution.targetDomainRef).mapValues { (k, v) ->
            val og = m2mExecution.domainAccessorMutator[k] ?: error("Cannot find ObjectGraph for domain reference '${k.value}'.")
            val res = evaluate(og, evc, v)
            listOf(res)
        }
    }

    //TODO: merge code with above efficiently
    private inline fun evaluateArgsInternal(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        arguments: List<Expression>,
        matchedVariables: Map<String, TypedObject>,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Map<DomainReference, List<TypedObject>> {
        val argsValues = arguments.mapIndexed { idx, argExpr ->
            val domainRef = rule.domainRefs.elementAt(idx)
            Pair(domainRef, argExpr)
        }.associate { it }
        return argsValues.mapValues { (k, v) ->
            val og = m2mExecution.domainAccessorMutator[k] ?: error("Cannot find ObjectGraph for domain reference '${k.value}'.")
            val evc = EvaluationContext.of(matchedVariables)
            val res = evaluate(og, evc, v)
            listOf(res)
        }
    }

    private inline fun createFromRhsInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        rhs: PropertyTemplateRhs,
        createFromPropertyTemplateExpression: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateExpression) -> Pair<TypedObject, Map<String, TypedObject>>,
        createFromObjectTemplate: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, objectTemplate: ObjectTemplate) -> Pair<TypedObject, Map<String, TypedObject>>,
        createFromCollectionTemplate: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, collectionTemplate: CollectionTemplate) -> Pair<TypedObject, Map<String, TypedObject>>
    ): Pair<TypedObject, Map<String, TypedObject>> = when (rhs) {
        is PropertyTemplateExpression -> createFromPropertyTemplateExpression(m2mExecution, evc, lhsType, rhs)
        is ObjectTemplate -> createFromObjectTemplate(m2mExecution, evc, lhsType, rhs)
        is CollectionTemplate -> createFromCollectionTemplate(m2mExecution, evc, lhsType, rhs)
        else -> error("Unknown rhs type ${rhs::class}")
    }

    private inline fun createFromPropertyTemplateExpressionInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        rhs: PropertyTemplateExpression,
        createFromExpression: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, expression: Expression) -> TypedObject
    ): Pair<TypedObject, Map<String, TypedObject>> {
        val o = createFromExpression(m2mExecution, evc, lhsType, rhs.expression)
        val mv = rhs.identifier?.let { mapOf(it.value to o) } ?: emptyMap()
        return Pair(o, mv)
    }

    private inline fun createFromExpressionInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        expression: Expression,
        constructObject: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: CreateObjectExpression) -> TypedObject,
        evaluate: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        return when (expression) {
            is CreateObjectExpression -> {
                constructObject(m2mExecution.targetAccessorMutator, evc, expression)
            }

            else -> {
                val value = evaluate(m2mExecution.targetAccessorMutator, evc, expression)
                m2mExecution.targetValueCheck.check(value, { expression.asString() }) { "the target of type '${lhsType.typeName.value}'" }
                value
            }
        }
    }

    private inline fun createFromObjectTemplateInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        objectTemplate: ObjectTemplate,
        createFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateRhs) -> Pair<TypedObject, Map<String, TypedObject>>,
        createStructureValue: (og: ObjectGraphAccessorMutator, qualifiedTypeName: net.akehurst.language.base.api.QualifiedName, constructorArgs: Map<String, TypedObject>) -> TypedObject
    ): Pair<TypedObject, Map<String, TypedObject>> {
        val tplType = objectTemplate.type
        if (null == tplType) {
            // EC3: an issue, not an exception; the object is not created
            issues.error(null, M2mTransformIssues.M2M_103_TEMPLATE_TYPE_NOT_RESOLVED, "Cannot create an object for the template of type '${objectTemplate.typeRef.asWritten}': the type is not resolved.")
            return Pair(m2mExecution.targetAccessorMutator.nothing(), emptyMap())
        } else {
            val decl = tplType.resolvedDefinition
            return when (decl) {
                is DataType, is ValueType -> {
                    val matchedVars = mutableMapOf<String, TypedObject>()
                    val constructors = when (decl) {
                        is DataType -> decl.constructors
                        is ValueType -> decl.constructors
                        else -> error("Type '${decl.qualifiedName.value}' has no constructors")
                    }
                    val possibleConArgNames = constructors.flatMap { it -> it.parameters.map { it.name.value } } //FIXME: this is not really accurate!
                    val conArgs = mutableMapOf<String, TypedObject>()
                    objectTemplate.propertyTemplateByName.forEach { (k, v) ->
                        if (possibleConArgNames.contains(k.value)) {
                            val propType = lhsType.findAllResolvedPropertyOrNull(PropertyName(k.value))?.typeInstance ?: StdLibDefault.AnyType
                            val (value, mv) = createFromRhs(m2mExecution, evc, propType, v.rhs)
                            matchedVars.putAll(mv)
                            conArgs[k.value] = value
                        }
                    }
                    conArgs.forEach { (n, v) -> m2mExecution.targetValueCheck.check(v, null) { "property '$n' of '${tplType.typeName.value}'" } }
                    val o = createStructureValue(m2mExecution.targetAccessorMutator, tplType.qualifiedTypeName, conArgs)
                    val mv = objectTemplate.identifier?.let { matchedVars + Pair(it.value, o) } ?: matchedVars
                    Pair(o, mv)
                }

                else -> {
                    // EC3: an issue, not an exception; the object is not created
                    issues.error(null, M2mTransformIssues.M2M_104_NOT_CREATABLE, "Cannot create an object of type '${tplType.qualifiedTypeName.value}' from a template: only data and value types can be created.")
                    Pair(m2mExecution.targetAccessorMutator.nothing(), emptyMap())
                }
            }
        }
    }

    private inline fun createFromCollectionTemplateInternal(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        collectionTemplate: CollectionTemplate,
        createFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateRhs) -> Pair<TypedObject, Map<String, TypedObject>>,
        matchVariablesFromCollectionTemplateToElementsIn: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, collectionTemplate: CollectionTemplate, accessorMutator: ObjectGraphAccessorMutator, collectionType: TypeInstance, elements: List<TypedObject>) -> List<TemplateMatchResult>
    ): Pair<TypedObject, Map<String, TypedObject>> {
        //collection may already have been created, (via when/where/etc) and be a captured variable
        val existing = collectionTemplate.identifier?.let { evc.getOrInParent(it.value) }
        return when {
            null == existing -> {
                // create new collection from template elements
                val matchedVars = mutableMapOf<String, TypedObject>()
                val elements = collectionTemplate.elements.map {
                    val (o, mv) = createFromRhs(m2mExecution, evc, lhsType.typeArguments[0].type, it)
                    matchedVars.putAll(mv)
                    o
                }
                elements.forEach { el -> m2mExecution.targetValueCheck.check(el, null) { "an element of a '${lhsType.typeName.value}'" } }
                val col = m2mExecution.targetAccessorMutator.createCollection(lhsType, elements)
                val mv = collectionTemplate.identifier?.let { matchedVars + Pair(it.value, col) } ?: matchedVars
                Pair(col, mv)
            }

            else -> {
                // try to match template elements against existing collection elements, if not matched then create them.
                val elements = mutableListOf<TypedObject>()
                m2mExecution.targetAccessorMutator.forEachIndexed(existing) { idx, el -> elements.add(el) } //TODO: find a way not to 'collect' the list
                val matches = matchVariablesFromCollectionTemplateToElementsIn(m2mExecution, evc, collectionTemplate, m2mExecution.targetAccessorMutator, existing.type, elements)

                when {
                    matches.isEmpty() -> {
                        // create new collection from template elements
                        val matchedVars = mutableMapOf<String, TypedObject>()
                        val elements = collectionTemplate.elements.map {
                            val (o, mv) = createFromRhs(m2mExecution, evc, lhsType.typeArguments[0].type, it)
                            matchedVars.putAll(mv)
                            o
                        }
                        val col = m2mExecution.targetAccessorMutator.createCollection(lhsType, elements)
                        val mv = collectionTemplate.identifier?.let { matchedVars + Pair(it.value, col) } ?: matchedVars
                        Pair(col, mv)
                    }

                    // EC3: not supported yet, an issue rather than TODO(); the existing collection is kept as it is
                    else -> {
                        issues.error(null, M2mTransformIssues.M2M_105_COLLECTION_MATCH_UNSUPPORTED, "Matching the template of collection '${collectionTemplate.identifier?.value}' against the elements of the existing collection is not supported yet.")
                        Pair(existing, emptyMap())
                    }
                }
            }
        }
    }

    private inline fun setPropertiesFromRhsInternal(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        rhs: PropertyTemplateRhs,
        setPropertiesFromExpression: (m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, expression: Expression) -> Unit,
        setPropertiesFromObjectTemplate: (m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, objectTemplate: ObjectTemplate) -> Unit,
        setPropertiesFromCollectionTemplate: (m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, collectionTemplate: CollectionTemplate) -> Unit
    ) = when (rhs) {
        is PropertyTemplateExpression -> setPropertiesFromExpression(m2mExecution, obj, evc, rhs.expression)
        is ObjectTemplate -> setPropertiesFromObjectTemplate(m2mExecution, obj, evc, rhs)
        is CollectionTemplate -> setPropertiesFromCollectionTemplate(m2mExecution, obj, evc, rhs)
        else -> error("Unknown rhs type ${rhs::class}")
    }

    private inline fun setPropertiesFromExpressionInternal(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        expression: Expression,
        propertyAssignmentBlock: (og: ObjectGraphAccessorMutator, evc: EvaluationContext, self: TypedObject, propertyAssignments: List<VariableAssignmentStatement>) -> Unit
    ) {
        when (expression) {
            is CreateObjectExpression -> {
                propertyAssignmentBlock(m2mExecution.targetAccessorMutator, evc, obj, expression.propertyAssignments)
            }

            else -> {
                // nothing to do, already done when createFromPropertyPatternExpression was called
            }
        }
    }

    private inline fun setPropertiesFromObjectTemplateInternal(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        objectTemplate: ObjectTemplate,
        getProperty: (obj: TypedObject, name: String) -> TypedObject,
        createFromRhs: (m2mExecution: M2mTransformExecution, evc: EvaluationContext, lhsType: TypeInstance, rhs: PropertyTemplateRhs) -> Pair<TypedObject, Map<String, TypedObject>>,
        setPropertiesFromRhs: (m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, rhs: PropertyTemplateRhs) -> Unit
    ) {
        val tplType = objectTemplate.type
        if (null == tplType) {
            // EC3: an issue, not an exception; no properties are set
            issues.error(null, M2mTransformIssues.M2M_103_TEMPLATE_TYPE_NOT_RESOLVED, "Cannot set the properties of the template of type '${objectTemplate.typeRef.asWritten}': the type is not resolved.")
        } else {
            val decl = tplType.resolvedDefinition
            return when (decl) {
                // only DataTypes have properties that can be set
                is DataType -> {
                    val propValues = mutableMapOf<String, TypedObject>()
                    objectTemplate.propertyTemplateByName.forEach { (k, v) ->
                        val propType = obj.type.findAllResolvedPropertyOrNull(PropertyName(k.value))?.typeInstance ?: StdLibDefault.AnyType

                        // TODO: if property is a constructor arg, it is already set, else it will have no value yet
                        // can we deduce this rather than getting all properties and just checking for nothing

                        val possiblePv = getProperty(obj, k.value)
                        val pv = when {
                            m2mExecution.targetAccessorMutator.isNothing(possiblePv) -> {
                                val (o, vars) = createFromRhs(m2mExecution, evc, propType, v.rhs)
                                setPropertiesFromRhs(m2mExecution, o, evc, v.rhs)
                                o
                            }

                            else -> {
                                setPropertiesFromRhs(m2mExecution, possiblePv, evc, v.rhs)
                                possiblePv
                            }
                        }
                        propValues[k.value] = pv
                    }
                }

                else -> Unit
            }
        }
    }

    private inline fun setPropertiesFromCollectionTemplateInternal(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        collectionTemplate: CollectionTemplate,
        setPropertiesFromRhs: (m2mExecution: M2mTransformExecution, obj: TypedObject, evc: EvaluationContext, rhs: PropertyTemplateRhs) -> Unit
    ) {
        val elements = mutableListOf<TypedObject>()
        m2mExecution.targetAccessorMutator.forEachIndexed(obj) { i, el ->
            elements.add(el)
        }
        collectionTemplate.elements.map { elTemplate ->
            when {
                // if elTemplate is named, then it should be a variable we can et it
                null != elTemplate.identifier -> {
                    val el = evc.getOrInParent(elTemplate.identifier!!.value)
                    el?.let {
                        check(elements.contains(el)) //maybe not needed
                        setPropertiesFromRhs(m2mExecution, el, evc, elTemplate)
                    }
                }

                // EC3: not supported yet, an issue rather than TODO(); the element is skipped
                else -> issues.error(null, M2mTransformIssues.M2M_106_UNNAMED_ELEMENT_UNSUPPORTED, "Setting the properties of an unnamed element of a collection template is not supported yet.")
            }
        }
    }
}

/** evaluates expressions on the target side of a transform, checking each value given to a created object (D13) */
private class TargetExpressionsInterpreter(
    objectGraph: ObjectGraphAccessorMutator,
    otherTypesDomains: List<TypesDomain>,
    traceListener: ExecutionTraceListener?,
    val targetValueCheck: TargetValueCheck
) : ExpressionsInterpreterOverTypedObjectCombined(objectGraph, null, otherTypesDomains, traceListener) {
    // a front of the object graph keeps the check of the values given to created objects (A3)
    override fun forObjectGraph(objectGraph: ObjectGraphAccessorMutator): TargetExpressionsInterpreter =
        TargetExpressionsInterpreter(objectGraph, otherTypesDomains, traceListener, targetValueCheck).also { it.typeLookup = this.typeLookup; it.errorsRaisedCount = this.errorsRaisedCount }

    override fun withIssues(issues: IssueHolder): TargetExpressionsInterpreter = forObjectGraph(objectGraph.withIssues(issues))

    override fun valueForCreatedObject(valueExpression: Expression, value: TypedObject, createdOrExpression: Any, propertyName: String) {
        val typeName = when (createdOrExpression) {
            is CreateObjectExpression -> createdOrExpression.possiblyQualifiedTypeName.value
            is TypedObject -> createdOrExpression.type.typeName.value
            else -> createdOrExpression.toString()
        }
        targetValueCheck.check(value, { valueExpression.asString() }) { "property '$propertyName' of '$typeName'" }
    }
}

/** check mode: a call of a rule for one element of 'relate all' / 'map all', its domain arguments are variables bound to the elements */
private class ForAllElementCall(
    override val ruleName: SimpleName,
    override val ruleArgument: List<ArgumentAssignment>,
    override val domainArgument: List<DomainAssignment>,
    override var resolved: M2mTransformRule?
) : RuleCall {
    override fun findOwnedRuleArgumentOrNull(name: SimpleName): ArgumentAssignment? = ruleArgument.firstOrNull { it.name == name }
    override fun findOwnedDomainArgumentOrNull(domainRef: DomainReference): DomainAssignment? = domainArgument.firstOrNull { it.domainRef == domainRef }

    override fun resolveAs(resolved: M2mTransformRule) {
        this.resolved = resolved
    }
}

/** C2a / MT-Q34: how a called rule applies to the source values of one element of a call */
internal enum class SourceApplies { APPLIES, WHEN_FALSE, NOT_MATCHING }

/** DP65a: a frame of the search for the combinations of partners of a rule's binding 'when' calls: the partners fixed for the calls before call [i], and the partners of call [i] already taken with them */
internal class BindingSearchFrame(val i: Int, val fixed: Map<RuleCall, TypedObject>, val taken: MutableList<TypedObject> = mutableListOf())
