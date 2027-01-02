package net.akehurst.language.agl.m2mTransform.processor.interpreter

import net.akehurst.kotlinx.collections.topologicalSort
import net.akehurst.language.agl.m2mTransform.processor.interpreter.ObjectTemplateObjectTemplateExt.constructorArgumentTemplates
import net.akehurst.language.agl.m2mTransform.processor.interpreter.ObjectTemplateObjectTemplateExt.propertyOnlyTemplates
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.asm.ExpressionExt.freeVariables
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.AglValueEquality
import net.akehurst.language.m2mTransform.processor.AssociationEnds
import net.akehurst.language.m2mTransform.processor.M2mTransformIssues
import net.akehurst.language.objectgraph.api.ExecutionTraceListener
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.*
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.error

/**
 * An execution step with a non-suspending and a suspending body.
 * A step that does not use the object graph can give only the non-suspending body, it is then used for both.
 */
class ExecutionStepCombined(
    val description: String,
    val inputs: List<String>,
    val outputs: List<String>,
    val execution: (evc: EvaluationContext) -> Unit,
    val executionSuspend: suspend (evc: EvaluationContext) -> Unit = { evc -> execution(evc) }
) {
    var index = -1 //unset initially

    override fun toString(): String = "$inputs -> $description -> $outputs"
}

/**
 * Same as M2mPatternExecutor2, but each step has a non-suspending and a suspending body,
 * so the plan can be run with 'execute' or 'executeSuspend'.
 * Step bodies that use the object graph are written once, as 'private inline fun xxxBody',
 * with the object graph calls passed in as lambdas (same approach as ObjectGraphAccessorMutatorByReflection).
 */
class M2mPatternExecutorCombined(
    val issues: IssueHolder,
    val accessorMutator: ObjectGraphAccessorMutator,
    initialKnownVariableNames: Set<String>,
    initialExes: List<ExecutionStepCombined>,
    /** further types domains for type references in expressions, e.g. the source domains of the transform */
    otherTypesDomains: List<net.akehurst.language.types.api.TypesDomain> = emptyList(),
    /** if given, told about each expression node evaluated by the steps; null means no tracing */
    traceListener: ExecutionTraceListener? = null,
    /** if given, each value put into a target object is checked to hold no source objects (D13) */
    val targetValueCheck: TargetValueCheck? = null,
    /** if given, how type names in expressions are looked up (m2m 'import-types', see M2mTypeNames) */
    typeLookup: ((net.akehurst.language.base.api.PossiblyQualifiedName) -> net.akehurst.language.types.api.TypeDefinition?)? = null,
    /** #93: if given, the existing target model: an object template's existing partner is found and updated instead of building a new object */
    val partners: TargetPartners? = null,
    /** #93: the pivot variables of the relation whose target template this is (the root object's partner may be found by them) */
    val pivotNames: Set<String> = emptySet(),
    /** #93 (F13): a description of the binding the steps enforce, named when another binding wants a different value */
    val bindingText: String = "",
    /** #93 (repaired step 1): the place a calling rule gives the root object (its object and property), null: top-level, in the root scope */
    val rootPlace: Pair<TypedObject, String>? = null,
    /** #93 (DP53b, David 30 Dec 2026): whether an existing object already matches the whole target template under the binding (to choose among pivot matches) */
    val rootFullMatch: ((TypedObject) -> Boolean)? = null,
    /** #93 (David 30 Dec 2026): whether an existing object matches a whole object template, as check matches it (an element of an existing collection is used only then) */
    val templateMatch: ((template: ObjectTemplate, obj: TypedObject, evc: EvaluationContext) -> Boolean)? = null,
    /** DP58e Z1, Z2 (1) (David 30 Dec 2026): for a binding applied as top without an owner, the candidates of which one that already matches the whole template ([rootFullMatch]) is the partner */
    val rootTopCandidates: List<TypedObject>? = null,
    /** DP58e Z3: as [rootFullMatch], judged on the target as it was before the run (for the input objects that are candidates of a top binding) */
    val rootFullMatchBefore: ((TypedObject) -> Boolean)? = null,
    /** DP57a (David 30 Dec 2026): whether the binding's 'where' calls already hold for a candidate partner of the root object (judged before the run) */
    val rootWhereHoldsBefore: ((TypedObject) -> Boolean)? = null,
    /** DP59a: the variables a 'relate all'/'map all' call of the rule binds (their elements must stay apart in a Set) */
    /** the target variables of the 'relate all'/'map all' calls of the rule, each with whether the called rule's source side is 'unique' (DP59a, DP67a) */
    val forAllTargetNames: Map<String, Boolean> = emptyMap(),
    /** the target variables of the 'relate all'/'map all' calls of the rule, each with the called rule (its extras are judged by the deletion switch) */
    val forAllTargetRule: Map<String, M2mTransformRule> = emptyMap(),
    /**
     * DP58e Z7 (David 30 Dec 2026): for a binding applied as 'top', the target of the trace entry of its rule and source binding at an owned place
     * (owner, property), null if there is none: the place its own template gives is part of its trace key
     */
    val rootTraceEntryAt: ((owner: TypedObject, property: String) -> TypedObject?)? = null,
    /**
     * 'unique domain' (3), (4) (recheck3/recheck7): why the pair of the binding with the given partner of its root object (null: a new object) would break
     * a 'unique' marker, null if it would not; asked before anything is built or changed for the binding
     */
    val rootUniqueConflict: ((partner: TypedObject?) -> String?)? = null,
    /** DP109a, DP110a: if given, values that read a lookup of the target wait as the run decides */
    val lookupWaits: LookupWaits? = null
) {

    companion object {
        /**
         * +1 if e1 comes after e2
         * -1 if e2 comes after e1
         * exe1 comes after exe2 when:
         *  exe1.input contains any of exe2.outputs
         *  exe2.doAfterMe contains exe1
         */
        /** TE11a (T2): the output of the steps that compare an initialised 'val'; the step that records the binding takes it as an input */
        const val INITIALISED_VALS_COMPARED = "\$initialisedValsCompared"

        private fun compareExecutions(exe1: ExecutionStepCombined, exe2: ExecutionStepCombined): Int {
            return when {
                //    exe2.doMeBefore.contains(exe1) -> 1 // do exe1 after exe2
                //    exe1.doMeBefore.contains(exe2) -> -1 // do exe2 after exe1
                //exe2.mustComeBefore(exe1) -> 1 // do parent after child
                //exe1.mustComeBefore(exe2) -> -1 // do parent after child
                exe2.outputs.any { exe1.inputs.contains(it) } -> 1 // do outputs before inputs
                exe1.outputs.any { exe2.inputs.contains(it) } -> -1 // do outputs before inputs
                else -> 0
            }
        }

        private fun expressionFreeVariableNames(expression: Expression): List<String>  = expression.freeVariables // TODO: does not handle RuleWhen
    }

    /**
     * Records where a variable's value may already exist in the model.
     * If [fromCollection] is false the source is the property '[parentVar].[propName]' itself.
     * If [fromCollection] is true the source is an element of the collection '[parentVar].[propName]',
     * to be located at runtime by matching the object template's constrained properties.
     */
    data class HarvestSource(val parentVar: String, val propName: String, val fromCollection: Boolean)

    /** the full lhs names ('parent$p') of the templates '&p == ...' (EP73), whose values are the references of 'ref' properties */
    private val _asReferenceLhs = mutableSetOf<String>()

    internal val _executions = initialExes.mapIndexed { index, execution -> execution.also { it.index = index } }.toMutableList()
    internal val _knownVariables = initialKnownVariableNames.toMutableSet()
    private val _initialKnownVariables = initialKnownVariableNames.toSet()
    // Keep your initial properties, then add this compilation-state tracker:
    internal val _locallyBoundVars = initialKnownVariableNames.toMutableSet()
    // Maps variable name -> the model location to harvest/match it from
    internal val _harvestSources = mutableMapOf<String, HarvestSource>()
    val executionPlan get() = _executions.topologicalSort(::compareExecutions)

    /**
     * #93: the ERROR that stopped the steps for this binding (an existing partner that cannot be found or updated), null if none:
     * the steps after the one that set it are not run, so nothing more is applied for the binding
     */
    var aborted: Pair<LanguageIssueDefinition, String>? = null
        private set

    /** DP109a: a constructor value of the root object reads a lookup that may still change: the binding waits, nothing more is done for it now */
    var waitRequested: Boolean = false
        private set

    /** DP109a, DP110a: what the evaluation of each expression variable ('lhs\$rhs') read (see [LookupReads]) */
    private val _reads = mutableMapOf<String, LookupReads>()

    /** DP110a: for the full lhs name of a property set from an expression, the expression variable and the expression */
    private val _lhsExpression = mutableMapOf<String, Pair<String, Expression>>()

    /** DP109a: the variable of the root object of the template */
    private var _rootObjVar: String? = null

    /** evaluates [expression], with what it read (DP109a, DP110a) when [lookupWaits] is given */
    private fun evaluateRecording(evc: EvaluationContext, expression: Expression): Pair<TypedObject, LookupReads> {
        if (null == lookupWaits) return Pair(_exprInterp.evaluateExpression(evc, expression), LookupReads.NONE)
        val pendingBefore = accessorMutator.pendingReadCount
        val (v, types) = accessorMutator.recordingLookupReads { _exprInterp.evaluateExpression(evc, expression) }
        return Pair(v, LookupReads(types.distinct(), accessorMutator.pendingReadCount != pendingBefore))
    }

    private suspend fun evaluateRecordingSuspend(evc: EvaluationContext, expression: Expression): Pair<TypedObject, LookupReads> {
        if (null == lookupWaits) return Pair(_exprInterp.evaluateExpressionSuspend(evc, expression), LookupReads.NONE)
        // a suspending evaluation cannot run inside the recording: the reads are counted only
        val pendingBefore = accessorMutator.pendingReadCount
        val lookupsBefore = accessorMutator.lookupReadCount
        val v = _exprInterp.evaluateExpressionSuspend(evc, expression)
        val types = if (accessorMutator.lookupReadCount != lookupsBefore) listOf(StdLibDefault.AnyType) else emptyList()
        return Pair(v, LookupReads(types, accessorMutator.pendingReadCount != pendingBefore))
    }

    /** DP109a: the variables whose values wait for a lookup (a constructor value, and what is built from it), and the steps skipped for them */
    private val _deferredVars = mutableSetOf<String>()
    private val _deferredSteps = mutableListOf<ExecutionStepCombined>()
    private var _deferredReads = LookupReads.NONE

    /** DP109a: after the expression variable [vn] of a constructor value of [parentName] is evaluated, with [reads] */
    private fun afterConstructorValue(parentName: String?, reads: LookupReads, vn: String) {
        if (null == lookupWaits || reads.any.not() || null == parentName) return
        val root = parentName == _rootObjVar
        if (lookupWaits.constructorValueWaits(reads, root)) {
            if (root) waitRequested = true else {
                _deferredVars.add(vn)
                _deferredReads = LookupReads((_deferredReads.types + reads.types).distinct(), _deferredReads.readPending || reads.readPending)
            }
        }
    }

    /** DP109a: whether [step] is skipped because one of its inputs waits (then its outputs wait too) */
    private fun skippedForDeferred(step: ExecutionStepCombined): Boolean {
        if (_deferredVars.isEmpty() || step.inputs.none { it in _deferredVars }) return false
        _deferredVars.addAll(step.outputs)
        _deferredSteps.add(step)
        return true
    }

    /** DP109a: after [step] ran: if it evaluated a constructor value that waits, it is run again with the others */
    private var _deferCurrentStep = false

    private fun afterStep(step: ExecutionStepCombined) {
        if (_deferCurrentStep) {
            _deferCurrentStep = false
            _deferredVars.addAll(step.outputs)
            if (_deferredSteps.none { it === step }) _deferredSteps.add(step)
            _deferredReads = LookupReads(_deferredReads.types, true)
            return
        }
        lookupWaits?.takeStepWait()?.let { reads ->
            _deferredVars.addAll(step.outputs)
            if (_deferredSteps.none { it === step }) _deferredSteps.add(step)
            _deferredReads = LookupReads((_deferredReads.types + reads.types).distinct(), _deferredReads.readPending || reads.readPending)
            return
        }
        if (_deferredVars.isNotEmpty() && step.outputs.any { it in _deferredVars } && _deferredSteps.none { it === step }) _deferredSteps.add(step)
    }

    /** DP109a: hands the skipped steps to the run, to be run again with [evc] once their wait has ended */
    private fun handOverDeferred(evc: EvaluationContext) {
        if (_deferredSteps.isEmpty() || null == lookupWaits) return
        val reads = _deferredReads
        lookupWaits.deferSteps(reads) {
            val steps = _deferredSteps.toList()
            _deferredSteps.clear()
            _deferredVars.clear()
            _deferredReads = LookupReads.NONE
            for (step in steps) {
                if (null != aborted || alreadyApplied) break
                if (skippedForDeferred(step)) continue
                step.execution.invoke(evc)
                afterStep(step)
            }
            Pair(_deferredSteps.isEmpty(), _deferredReads)
        }
    }

    /**
     * DP58e Z7: the owned place (owner, property) the template of a binding applied as 'top' gives its root object, once that object is resolved;
     * null if it gives none
     */
    var rootOwnPlace: Pair<TypedObject, String>? = null
        private set

    /**
     * DP58e Z7: the binding's trace key (with the place its own template gives) already has an entry, so the binding is not applied again:
     * the steps after the one that found it are not run (no issue)
     */
    var alreadyApplied: Boolean = false
        private set

    /** an ERROR found outside the steps (e.g. 'unique domain'): nothing more is applied for the binding */
    fun abortBinding(code: LanguageIssueDefinition, message: String) = abort(code, message)

    private fun abort(code: LanguageIssueDefinition, message: String) {
        if (null == aborted) {
            aborted = Pair(code, message)
            issues.error(null, code, message)
            partners?.aborted(bindingText)
        }
    }

    /** #93: the full lhs names of collection templates that keep the existing elements (membership, R5d): each binding adds, so they do not conflict (F13) */
    private val _membershipLhs = mutableSetOf<String>()

    /** the properties given the elements of a 'relate all'/'map all' call (lhs full name -> the call's target variable) */
    private val _forAllLhs = mutableMapOf<String, String>()

    /** #93: for a collection template set in a property, the variable of the object that owns the collection and the property */
    private val _collectionOwner = mutableMapOf<String, Pair<String, String>>()

    private val _exprInterp = ExpressionsInterpreterOverTypedObjectCombined(accessorMutator, null, otherTypesDomains, traceListener).also { it.typeLookup = typeLookup }

    fun addExecution(value: ExecutionStepCombined) {
        value.index = _executions.size
        _executions.add(value)
    }

    /** a step that does not use the object graph, the same body is used for execute and executeSuspend */
    fun createStep(description: String, inputs: List<String>, outputs: List<String>, execution: (evc: EvaluationContext) -> Unit) {
        val step = ExecutionStepCombined(description, inputs, outputs, execution)
        addExecution(step)
    }

    fun createStep(description: String, inputs: List<String>, outputs: List<String>, execution: (evc: EvaluationContext) -> Unit, executionSuspend: suspend (evc: EvaluationContext) -> Unit) {
        val step = ExecutionStepCombined(description, inputs, outputs, execution, executionSuspend)
        addExecution(step)
    }

    fun buildAndExecute(tgtName: String, template: PropertyTemplateRhs, lhsType: TypeInstance, evc: EvaluationContext) {
        build(tgtName, template, lhsType)
        execute(evc, tgtName)
    }

    suspend fun buildAndExecuteSuspend(tgtName: String, template: PropertyTemplateRhs, lhsType: TypeInstance, evc: EvaluationContext) {
        build(tgtName, template, lhsType)
        executeSuspend(evc, tgtName)
    }

    /**
     * Resets compiler state, runs the pre-scan to locate all harvestable variables,
     * and compiles the AST into executable steps.
     */
    fun build(tgtName: String, template: PropertyTemplateRhs, tgtType: TypeInstance) {
        // Run the pre-scan to a fixpoint: a variable may become 'known' part-way through a pass
        // (e.g. 'sm' via 'observableStateMachine == sm' inside 'pd'), and that knowledge must
        // propagate to sub-templates visited earlier in the traversal order (e.g. 'sm.state').
        var prevKnown = -1
        var prevHarvest = -1
        while (prevKnown != _knownVariables.size || prevHarvest != _harvestSources.size) {
            prevKnown = _knownVariables.size
            prevHarvest = _harvestSources.size
            harvestVariables(_knownVariables.contains(tgtName), null, null, template)
        }
        // 3. Begin main traversal
        traversePropertyTemplateRhs(false, null, StdLibDefault.NothingType, tgtName, tgtType, template)
    }

    /** DP112b: the number of the expression evaluation whose result a variable of this template holds (0: none, e.g. read from the model) */
    private val _evaluationOfVariable = mutableMapOf<String, Long>()

    fun execute(evc: EvaluationContext, tgtName: String): TypedObject {
        val sorted = executionPlan
        val evcExecution = evc.child()
        for (count in 0 until sorted.size) {
            if (null != aborted || alreadyApplied || waitRequested) break
            val pe = sorted[count]
            if (skippedForDeferred(pe)) continue
            pe.execution.invoke(evcExecution)
            afterStep(pe)
        }
        if (null == aborted && !alreadyApplied && !waitRequested) handOverDeferred(evcExecution)
        val value = evcExecution.getOrInParent(tgtName) ?: accessorMutator.nothing()
        return value
    }

    suspend fun executeSuspend(evc: EvaluationContext, tgtName: String): TypedObject {
        val sorted = executionPlan
        val evcExecution = evc.child()
        for (count in 0 until sorted.size) {
            if (null != aborted || alreadyApplied || waitRequested) break
            val pe = sorted[count]
            if (skippedForDeferred(pe)) continue
            pe.executionSuspend.invoke(evcExecution)
            afterStep(pe)
        }
        if (null == aborted && !alreadyApplied && !waitRequested) handOverDeferred(evcExecution)
        val value = evcExecution.getOrInParent(tgtName) ?: accessorMutator.nothing()
        return value
    }

    /**
     * Pre-scan the template to find variables whose value may exist in the model
     * (i.e. variables constrained equal to a property of a 'known' object).
     * For each such variable record its potential harvest source (parentVar, propertyName).
     * Whether the value is actually read from the model or constructed is a runtime decision,
     * because it depends on whether the model property is populated.
     */
    fun harvestVariables(parentIsKnown: Boolean, parentVar: String?, propName: String?, template: PropertyTemplateRhs, fromCollection: Boolean = false, ancestors: Set<String> = emptySet()) {
        // 'ancestors' are the object variables of the enclosing object templates that the current object is located via.
        // Such an ancestor is never given a harvest source inside its own sub-template:
        // the sub-template's object is located via the ancestor, so locating the ancestor
        // via that object would make each depend on the other (a cycle in the execution plan).
        // An object that is known in its own right (an initially known variable) is not located via its ancestors,
        // so for its sub-template the chain starts again.
        when (template) {
            is ObjectTemplate -> {
                val objVar = template.identifier?.value
                val isKnown = parentIsKnown || (objVar != null && _knownVariables.contains(objVar))
                if (isKnown && objVar != null) {
                    _knownVariables.add(objVar)
                    if (parentIsKnown && parentVar != null && propName != null && !_harvestSources.containsKey(objVar) && !ancestors.contains(objVar)) {
                        _harvestSources[objVar] = HarvestSource(parentVar, propName, fromCollection)
                    }
                }
                val subAncestors = when {
                    null == objVar -> ancestors
                    _initialKnownVariables.contains(objVar) -> setOf(objVar)
                    else -> ancestors + objVar
                }
                template.propertyTemplate.forEach { pt ->
                    harvestVariables(isKnown, objVar, pt.propertyName.value, pt.rhs, false, subAncestors)
                }
            }
            is PropertyTemplateExpression -> {
                // Unify variable targeting: look at both the identifier and the RHS expression
                val templateVarName = template.identifier?.value
                val rootExprName = (template.expression as? RootExpression)?.name
                val targetVarName = templateVarName ?: rootExprName

                // expression elements of collections are unified via collection synchronization,
                // not via property harvesting
                if (parentIsKnown && targetVarName != null && !fromCollection) {
                    _knownVariables.add(targetVarName)
                    if (parentVar != null && propName != null && !_harvestSources.containsKey(targetVarName) && !ancestors.contains(targetVarName)) {
                        _harvestSources[targetVarName] = HarvestSource(parentVar, propName, false)
                    }
                }
            }
            is CollectionTemplate -> {
                val colVar = template.identifier?.value
                val isKnown = parentIsKnown || (colVar != null && _knownVariables.contains(colVar))
                if (isKnown && colVar != null) {
                    _knownVariables.add(colVar)
                }
                template.elements.forEach { et ->
                    // elements of a known collection property may be matched against
                    // existing elements of that collection (parentVar.propName) at runtime
                    harvestVariables(isKnown, parentVar, propName, et, fromCollection = true, ancestors = ancestors)
                }
            }
        }
    }

    /**
     * traverse the template.
     * create Execution steps
     * set inputs and outputs based on known variables and their properties
     */
    fun traversePropertyTemplateRhs(setLhs: Boolean, parentName: String?, parentType: TypeInstance, lhsName: String, lhsType: TypeInstance, template: PropertyTemplateRhs) {
        when (template) {
            is PropertyTemplateExpression -> traversePropertyTemplateExpression(setLhs, parentName, parentType, lhsName, lhsType, template)
            // Now passing setLhs to both object and collection templates!
            is ObjectTemplate -> traverseObjectTemplate(setLhs, parentName, parentType, lhsName, lhsType, template)
            is CollectionTemplate -> traverseCollectionTemplate(setLhs, parentName, parentType, lhsName, lhsType, template)
            else -> error("Unknown rhs type ${template::class}")
        }
    }

    /*
     <lhs> == <var>? : <expression>

     if this is called from a collection element template, then the parentName is null
     */
    fun traversePropertyTemplateExpression(setLhs: Boolean, parentName: String?, parentType: TypeInstance, lhsName: String, lhsType: TypeInstance, template: PropertyTemplateExpression) {
        val lhsFullName = parentName?.let { "$parentName$$lhsName" } ?: lhsName

        val templateVarName = template.identifier?.value
        // '$nothing' is a value (no value), not a variable
        val isRootExpr = template.expression.let { it is RootExpression && !it.isNothing }
        val rootExprName = if (isRootExpr) (template.expression as RootExpression).name else null
        val targetVarName = templateVarName ?: rootExprName
        // Root-only references ("p") consume an existing variable; they do not define it unless harvested.
        val bindTargetInEnforce = !(templateVarName == null && isRootExpr)

        var canBeHarvested = false

        if (targetVarName != null) {
            val isAlreadyBound = _locallyBoundVars.contains(targetVarName)

            // Determine if the RHS expression can be fully evaluated
            val expressionFreeVars = expressionFreeVariableNames(template.expression)
            val canEvaluateExpression = expressionFreeVars.all { _locallyBoundVars.contains(it) }

            // CRITICAL UNIFICATION RULE:
            // We can only harvest from the model if we CANNOT evaluate the expression!
            canBeHarvested = _knownVariables.contains(targetVarName) &&
                    !isAlreadyBound &&
                    !canEvaluateExpression &&
                    parentName != null &&
                    _locallyBoundVars.contains(parentName)

            val inputs = mutableListOf<String>()
            val outputs = mutableListOf(lhsFullName)

            val expressionVarName = if (!isRootExpr) {
                val vn = "$lhsFullName\$rhs"
                val freeVars = expressionFreeVars
                if (setLhs && null != parentName) _lhsExpression[lhsFullName] = Pair(vn, template.expression)
                createStep("$vn := ${template.expression.asString()}", freeVars, listOf(vn), { evc ->
                    val (v, reads) = evaluateRecording(evc, template.expression)
                    _reads[vn] = reads
                    evc.setNamedValue(vn, v)
                    _evaluationOfVariable[vn] = accessorMutator.lastEvaluation
                    if (!setLhs) afterConstructorValue(parentName, reads, vn)
                }, { evc ->
                    val (v, reads) = evaluateRecordingSuspend(evc, template.expression)
                    _reads[vn] = reads
                    evc.setNamedValue(vn, v)
                    _evaluationOfVariable[vn] = accessorMutator.lastEvaluation
                    if (!setLhs) afterConstructorValue(parentName, reads, vn)
                })
                inputs.add(vn)
                vn
            } else {
                rootExprName!!
            }

            if (canBeHarvested) {
                // Harvesting Path: Model is the source of truth
                outputs.add(targetVarName)
                _locallyBoundVars.add(targetVarName)

                // If there is a root expression variable (like p in q:p) that is not bound,
                // it also gets bound to this harvested value
                if (rootExprName != null && !_locallyBoundVars.contains(rootExprName)) {
                    outputs.add(rootExprName)
                    _locallyBoundVars.add(rootExprName)
                }

                inputs.add(parentName!!)
            } else {
                // Enforcing Path: Expression/variable is the source of truth
                if (!isAlreadyBound) {
                    if (bindTargetInEnforce) {
                        outputs.add(targetVarName)
                        _locallyBoundVars.add(targetVarName)
                    } else {
                        inputs.add(targetVarName)
                    }
                } else {
                    inputs.add(targetVarName)
                }

                expressionFreeVars.forEach { fv ->
                    if (!inputs.contains(fv)) {
                        inputs.add(fv)
                    }
                }
            }

            // Dynamically adjust step description based on the actual evaluation direction
            val description = if (canBeHarvested) {
                if (rootExprName != null && rootExprName != targetVarName) {
                    "$lhsFullName := $targetVarName := $rootExprName := $parentName.$lhsName"
                } else {
                    "$lhsFullName := $targetVarName := $parentName.$lhsName"
                }
            } else {
                if (targetVarName != expressionVarName) {
                    "$lhsFullName := $targetVarName := $expressionVarName"
                } else {
                    "$lhsFullName := $targetVarName"
                }
            }

            // '&p == x' (EP73): harvests the reference of 'ref' property p, not the referred object
            val asReference = _asReferenceLhs.contains(lhsFullName)
            // DP59a, DP67a: the elements a 'relate all'/'map all' call relates, put into a Set: with a 'unique' source side they must not merge,
            // otherwise source elements share one element (J1 (a)), which the Set holds once
            val forAllUnique = if (setLhs && !canBeHarvested && isSetKind(lhsType) && null != rootExprName) forAllTargetNames[rootExprName] else null
            if (setLhs && !canBeHarvested && null != rootExprName && forAllTargetRule.containsKey(rootExprName)) _forAllLhs[lhsFullName] = rootExprName
            createStep(description, inputs, outputs, { evc ->
                propertyTemplateExpressionBody(evc, canBeHarvested, parentName, lhsName, lhsFullName, targetVarName, rootExprName, expressionVarName, bindTargetInEnforce) { o, n ->
                    if (asReference) accessorMutator.getPropertyAsReference(o, n) else o.getProperty(n)
                }
                relatedElementsIntoSet(evc, forAllUnique, lhsFullName, lhsName, lhsType)
            }, { evc ->
                propertyTemplateExpressionBody(evc, canBeHarvested, parentName, lhsName, lhsFullName, targetVarName, rootExprName, expressionVarName, bindTargetInEnforce) { o, n ->
                    if (asReference) accessorMutator.getPropertyAsReferenceSuspend(o, n) else o.getPropertySuspend(n)
                }
                relatedElementsIntoSet(evc, forAllUnique, lhsFullName, lhsName, lhsType)
            })
        } else {
            val expressionVarName = "$lhsFullName\$rhs"
            val freeVars = expressionFreeVariableNames(template.expression)
            if (setLhs && null != parentName) _lhsExpression[lhsFullName] = Pair(expressionVarName, template.expression)
            createStep("$expressionVarName := ${template.expression.asString()}", freeVars, listOf(expressionVarName), { evc ->
                val (v, reads) = evaluateRecording(evc, template.expression)
                _reads[expressionVarName] = reads
                evc.setNamedValue(expressionVarName, v)
                _evaluationOfVariable[expressionVarName] = accessorMutator.lastEvaluation
                if (!setLhs) afterConstructorValue(parentName, reads, expressionVarName)
            }, { evc ->
                val (v, reads) = evaluateRecordingSuspend(evc, template.expression)
                _reads[expressionVarName] = reads
                evc.setNamedValue(expressionVarName, v)
                _evaluationOfVariable[expressionVarName] = accessorMutator.lastEvaluation
                if (!setLhs) afterConstructorValue(parentName, reads, expressionVarName)
            })

            createStep("$lhsFullName := $expressionVarName", listOf(expressionVarName), listOf(lhsFullName)) { evc ->
                val exprValue = evc.getOrInParent(expressionVarName) ?: error("$expressionVarName not found")
                evc.setNamedValue(lhsFullName, exprValue)
                _evaluationOfVariable[lhsFullName] = _evaluationOfVariable[expressionVarName] ?: 0L
            }
        }

        // CRITICAL: Skip writing back (setLhs) if we harvested the property from the model
        val shouldSetLhs = setLhs && !canBeHarvested
        if (shouldSetLhs && parentName != null) {
            createSetLhsStep(parentName, parentType, lhsName, lhsFullName)
        }
    }

    fun createSetLhsStep(parentName: String?, parentType: TypeInstance, lhsName: String, lhsFullName: String) {
        if (null != parentName && parentType.isCollection.not()) {
            // TE11a (T2): the comparison of an initialised 'val' comes before the binding is recorded, so that a difference known before the build builds nothing
            val outputs = if (isInitialisedValOf(parentType, lhsName)) listOf(INITIALISED_VALS_COMPARED) else emptyList()
            // set lhs value in parent
            createStep("$parentName.$lhsName := $lhsFullName", listOf(parentName, lhsFullName), outputs, { evc ->
                setLhsBody(evc, parentName, lhsName, lhsFullName, { o, n -> o.getProperty(n) }) { o, n, v -> o.setProperty(n, v) }
            }, { evc ->
                setLhsBody(evc, parentName, lhsName, lhsFullName, { o, n -> o.getPropertySuspend(n) }) { o, n, v -> o.setPropertySuspend(n, v) }
            })
        }
    }

    /*
      <lhs> == <var>? : Type { <propertyTemplateList> }
     */
    /**
     * #93 (Part III, repaired step 1, "the owner the template gives through an opposite end"): a property template 'p == o' of [template]
     * where 'p' is not composite and its opposite end is composite: the object 'o' holds the new object in that opposite end
     */
    private fun oppositeEndPlace(template: ObjectTemplate): Pair<String, String>? {
        val type = template.type ?: return null
        template.propertyTemplate.forEach { pt ->
            val v = ((pt.rhs as? PropertyTemplateExpression)?.expression as? RootExpression)?.name ?: return@forEach
            val p = AssociationEnds.allProperty(type).firstOrNull { it.name.value == pt.propertyName.value } ?: return@forEach
            if (p.isComposite) return@forEach
            val opp = (p.opposite.ifEmpty { (p as? PropertyDeclarationResolved)?.original?.opposite ?: emptyList() }).firstOrNull { it.isComposite } ?: return@forEach
            return Pair(v, opp.name.value)
        }
        return null
    }

    fun traverseObjectTemplate(setLhs: Boolean, parentName: String?, parentType: TypeInstance, lhsName: String, lhsType: TypeInstance, template: ObjectTemplate) {
        val lhsFullName = parentName?.let { "$parentName$$lhsName" } ?: lhsName
        val templateVarName = template.identifier?.value

        // 1. Use the simple variable identity name
        val objVarName = templateVarName ?: "$lhsFullName\$obj"
        val isAlreadyBound = _locallyBoundVars.contains(objVarName)

        val conArgTemplates = template.constructorArgumentTemplates
        val conArgNames = conArgTemplates.map { it.propertyName.value }.map { "$objVarName$$it" }
        val hasBoundParent = parentName != null && _locallyBoundVars.contains(parentName)

        // 2. CHECK FOR HARVESTING: If this object's variable was constrained (elsewhere in the template)
        // to equal a property of a 'known' object, it has a registered harvest source.
        // If the source is a collection, the object is MATCHED against existing collection elements
        // (by its constrained constructor-argument properties). Whether the value is actually read
        // from the model or freshly constructed is a RUNTIME decision:
        // it depends on whether the source property/matching element is populated in the model.
        val harvestSource = if (isAlreadyBound) null else _harvestSources[objVarName]
        val shouldHarvestFromSource = harvestSource != null
        val harvestSourceParentName = harvestSource?.parentVar
        val harvestSourcePropName = harvestSource?.propName
        val harvestFromCollection = harvestSource?.fromCollection ?: false

        val requireParentInput = !shouldHarvestFromSource && hasBoundParent && (parentType.isCollection.not() || isAlreadyBound)

        // #93: where the object is placed, to find its existing partner: the root object of the template is top-level (root scope);
        // an element of a collection set in a property is placed in that property of the collection's owner; another object in property 'lhsName' of its parent,
        // unless it is a constructor argument (its parent is made from it, so it has no existing partner of its own)
        val isRootObject = null == parentName
        if (isRootObject && !isAlreadyBound) _rootObjVar = objVarName
        // the owner the template gives through an opposite end (Part III, repaired step 1): 'p == o' where 'p' is a reference end whose opposite end is composite;
        // for the root object a place given by the caller comes first (see objectTemplateBody)
        val oppositeOwner: Pair<String, String>? = when {
            null == partners || isAlreadyBound -> null
            else -> oppositeEndPlace(template)
        }
        val placeOwner: Pair<String, String>? = when {
            null == partners || isAlreadyBound -> null
            isRootObject -> oppositeOwner
            parentType.isCollection -> _collectionOwner[parentName] ?: oppositeOwner
            setLhs -> Pair(parentName!!, lhsName)
            else -> oppositeOwner
        }
        val placeOwnerInput = placeOwner?.first?.takeIf { _locallyBoundVars.contains(it) }
        // the properties the root object's template gives by pivot variables
        val pivotProps: Map<String, String> = when {
            isRootObject && pivotNames.isNotEmpty() -> template.propertyTemplate.mapNotNull { pt ->
                ((pt.rhs as? PropertyTemplateExpression)?.expression as? RootExpression)?.name?.takeIf { it in pivotNames }?.let { Pair(pt.propertyName.value, it) }
            }.toMap()

            else -> emptyMap()
        }

        val stepInputs = mutableListOf<String>().apply {
            if (requireParentInput) add(parentName!!)
            if (null != placeOwnerInput && placeOwnerInput !in this) add(placeOwnerInput)
            if (shouldHarvestFromSource) add(harvestSourceParentName!!)
            if (isAlreadyBound) {
                add(objVarName) // If bound, only depend on its identity resolution
            } else {
                addAll(conArgNames) // needed to physically construct it (or as fallback when harvesting)
                // DP121a: the template's values for initialised 'val's that an identity may read, when they are computed from known variables only
                initialisedValTemplateNames(template, objVarName).forEach { if (it !in this) add(it) }
            }
        }

        val stepOutputs = mutableListOf(lhsFullName).apply {
            if (!isAlreadyBound) add(objVarName)
        }

        // the type of the object is the template's type; lhsType is the type of the property the object is assigned to
        // (it may differ, e.g. a collection property, or a supertype)
        val tplType = template.type ?: error("Cannot traverseObjectTemplate, type not resolved")

        // 2. Recursively resolve constructor arguments (always setLhs = false)
        // Note: we pass objVarName as the parent name!
        traverseObjectTemplateProperties(false, objVarName, tplType, conArgTemplates)

        // 3. Emit the Object Resolution Step
        val conStr = "${tplType.typeName.value}(${conArgNames.joinToString()}){}"
        val harvestStr = when {
            !shouldHarvestFromSource -> null
            harvestFromCollection -> {
                val matchStr = conArgTemplates.joinToString(", ") { "${it.propertyName.value}==$objVarName$${it.propertyName.value}" }
                "$harvestSourceParentName.$harvestSourcePropName[$matchStr]"
            }
            else -> "$harvestSourceParentName.$harvestSourcePropName"
        }
        val description = when {
            null == templateVarName -> when {
                isAlreadyBound -> "$lhsFullName := $objVarName"
                shouldHarvestFromSource -> "$lhsFullName := $harvestStr ?: $conStr"
                else -> "$lhsFullName := $conStr"
            }
            else -> when {
                isAlreadyBound -> "$lhsFullName := $templateVarName"
                shouldHarvestFromSource -> "$lhsFullName := $templateVarName := $harvestStr ?: $conStr"
                else -> "$lhsFullName := $templateVarName := $conStr"
            }
        }
        // S9, S10: the partner search matches against properties; one that waits for a lookup makes the object wait
        val matchedProps = template.propertyTemplate.map { it.propertyName.value }.toSet()
        fun matchWaits(evc: EvaluationContext): Boolean {
            if (null == lookupWaits || null == partners || isAlreadyBound) return false
            val conValues = conArgTemplates.mapNotNull { t -> evc.getOrInParent("$objVarName$${t.propertyName.value}")?.let { Pair(t.propertyName.value, it) } }.toMap()
            if (!lookupWaits.matchWaits(tplType, matchedProps, conValues, isRootObject)) return false
            if (isRootObject && _rootObjVar == objVarName) waitRequested = true else _deferCurrentStep = true
            return true
        }
        createStep(description, stepInputs, stepOutputs, { evc ->
            if (matchWaits(evc)) return@createStep
            objectTemplateBody(
                evc, template, tplType, conArgTemplates, objVarName, lhsName, lhsFullName, parentName, parentType,
                shouldHarvestFromSource, harvestSourceParentName, harvestSourcePropName, harvestFromCollection,
                isRootObject, placeOwner, pivotProps,
                { o, n -> o.getProperty(n) }
            ) { tn, args -> accessorMutator.createStructureValue(tn, args) }
        }, { evc ->
            if (matchWaits(evc)) return@createStep
            objectTemplateBody(
                evc, template, tplType, conArgTemplates, objVarName, lhsName, lhsFullName, parentName, parentType,
                shouldHarvestFromSource, harvestSourceParentName, harvestSourcePropName, harvestFromCollection,
                isRootObject, placeOwner, pivotProps,
                { o, n -> o.getPropertySuspend(n) }
            ) { tn, args -> accessorMutator.createStructureValueSuspend(tn, args) }
        })

        if (!isAlreadyBound) {
            _locallyBoundVars.add(objVarName)
        }

        if (setLhs) {
            createSetLhsStep(parentName, parentType, lhsName, lhsFullName)
        }

        // 4. Recursively resolve non-constructor properties
        traverseObjectTemplateProperties(true, objVarName, tplType, template.propertyOnlyTemplates)
    }

    fun traverseObjectTemplateProperties(setLhs: Boolean, parentVarName: String, parentType: TypeInstance, propertyTemplates: Collection<PropertyTemplate>) {
        for (pt in propertyTemplates) {
            val propLhsName = pt.propertyName.value
            if (pt.isReference) _asReferenceLhs.add("$parentVarName$$propLhsName")
            val propType = (parentType.findAllResolvedPropertyOrNull(PropertyName(propLhsName)) ?: AssociationEnds.allProperty(parentType).firstOrNull { it.name.value == propLhsName })?.typeInstance ?: StdLibDefault.AnyType
            // Pass the parent's actual variable name down as the parentName parameter
            traversePropertyTemplateRhs(setLhs, parentVarName, parentType, propLhsName, propType, pt.rhs)
        }
    }

    fun traverseCollectionTemplate(setLhs: Boolean, parentName: String?, parentType: TypeInstance, lhsName: String, lhsType: TypeInstance, template: CollectionTemplate) {
        val lhsFullName = parentName?.let { "$parentName$$lhsName" } ?: lhsName
        val templateVarName = template.identifier?.value
        // Named collections bind their value to the lhs location; unnamed ones use a synthetic backing var.
        val colVarName = templateVarName?.let { lhsFullName } ?: "$lhsFullName\$col"

        val isColAlreadyBound = _locallyBoundVars.contains(colVarName) || (templateVarName != null && _locallyBoundVars.contains(templateVarName))
        // #93: the elements are placed in property 'lhsName' of the parent (not when the collection is a constructor argument of a parent made from it)
        if (setLhs && null != parentName && parentType.isCollection.not()) _collectionOwner[colVarName] = Pair(parentName, lhsName)
        val keepsExistingElements = when (template.combination) {
            null -> template.isSubset
            else -> template.gaps.any { null != it && null == it.name }
        }
        if (keepsExistingElements) _membershipLhs.add(lhsFullName)

        // 1. Generate purely local LHS name segments to pass to children (e.g., "el0")
        val elementLhsNames = template.elements.mapIndexed { i, et ->
            val explicitVarName = (et as? ObjectTemplate)?.identifier?.value
            explicitVarName ?: "el$i"
        }

        // 2. Pre-calculate the exact single-nested full names the children will use to save their values
        val elementFullNames = elementLhsNames.map { "$colVarName$$it" }

        // 3. Compile the elements by passing down the local segment name
        val elType = lhsType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
        template.elements.forEachIndexed { i, et ->
            val elLhsName = elementLhsNames[i]
            traversePropertyTemplateRhs(false, colVarName, lhsType, elLhsName, elType, et)
        }

        // the variables of the named gaps ('v:...'), given e.g. by a 'where' call, whose elements fill the gaps
        val gapVarNames = template.gaps.map { it?.name?.value }

        // 4. Map the inputs using the pre-calculated full names so the sorter behaves
        val stepInputs = mutableListOf<String>().apply {
            addAll(elementFullNames) // Wait for the children to write to their full names
            addAll(gapVarNames.filterNotNull())
            // an existing collection can only be read from a parent that exists before the collection is made:
            // not when the collection is a constructor argument of the parent (setLhs is false), the parent is made from it
            val keepsExisting = when (template.combination) {
                null -> template.isSubset
                else -> template.gaps.any { null != it && null == it.name }
            }
            if (keepsExisting && parentName != null && setLhs) add(parentName)
            if (isColAlreadyBound) add(colVarName)
        }

        val stepOutputs = mutableListOf(lhsFullName).apply {
            if (!isColAlreadyBound) add(colVarName)
            if (!isColAlreadyBound && templateVarName != null && templateVarName != colVarName) add(templateVarName)
        }

        if (!isColAlreadyBound) {
            _locallyBoundVars.add(colVarName)
            if (templateVarName != null) _locallyBoundVars.add(templateVarName)
        }

        val listExpr = when (template.combination) {
            null -> "List(${(0..elementFullNames.size).flatMap { i -> listOfNotNull(gapVarNames[i]?.let { "$it..." }, elementFullNames.getOrNull(i)) }.joinToString(", ")})"
            else -> template.asString().replace(Regex("\\s+"), " ")
        }
        val collectionStepDescription = when {
            null != template.combination -> "$lhsFullName := $listExpr"
            template.isSubset -> "Synchronize Collection $lhsFullName"
            templateVarName != null -> "$lhsFullName := $templateVarName := $listExpr"
            else -> "$lhsFullName := $listExpr"
        }

        // 5. Emit the collection step using the matching elementFullNames keys.
        createStep(collectionStepDescription, stepInputs, stepOutputs, { evc ->
            collectionTemplateBody(evc, template, elementFullNames, gapVarNames, setLhs, lhsType, elType, parentName, lhsName, lhsFullName, colVarName, templateVarName) { o, n -> o.getProperty(n) }
        }, { evc ->
            collectionTemplateBody(evc, template, elementFullNames, gapVarNames, setLhs, lhsType, elType, parentName, lhsName, lhsFullName, colVarName, templateVarName) { o, n -> o.getPropertySuspend(n) }
        })

        if (setLhs) {
            createSetLhsStep(parentName, parentType, lhsName, lhsFullName)
        }
    }

    fun traverseCollectionTemplateElement(parentName: String?, lhsName: String, lhsType: TypeInstance, lhs: TypedObject, initialKnownVariables: EvaluationContext, template: CollectionTemplate) {
        val elType = lhsType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
        val elParentName = parentName?.let { "$parentName$$lhsName" } ?: lhsName
        when {
            lhsType.isCollection -> when {
                accessorMutator.isNothing(lhs) -> {
                    // must simply create elements from template
                    template.elements.forEachIndexed { etIndex, et ->
                        //val elLhsName = "el$etIndex"
                        val elLhsName = "${elParentName}\$el$etIndex"
                        traversePropertyTemplateRhs(false, null, lhsType, elLhsName, elType, et)
                    }
                }

                lhs.type.isCollection -> {
                    accessorMutator.forEachIndexed(lhs) { elIndex, elValue ->
                        template.elements.forEachIndexed { etIndex, et ->
                            // TODO: if elValue matches el template ?
                            val elLhsName = "${elParentName}\$el$elIndex"
                            traversePropertyTemplateRhs(false, null, lhsType, elLhsName, elType, et)
                        }
                    }
                }

                else -> error("lhs is not a collection")
            }

            else -> error("lhsType is not a collection")
        }
    }


    // --- step bodies, shared by execute and executeSuspend ---

    /**
     * Reads a target property to find out if its value already exists in the model.
     * The property may validly be unset (it is about to be enforced), so an error raised for reading
     * an unset property is dropped when the result is \$nothing.
     */
    /**
     * true if 'value', read from the model, is an existing object that an object template of type 'tplType' describes:
     * it is set and of the template's type (e.g. an unset collection property reads as an empty collection, which is not such an object)
     */
    private fun isExistingObjectFor(value: TypedObject, tplType: TypeInstance): Boolean =
        !accessorMutator.isNothing(value) && accessorMutator.typeFor(accessorMutator.untyped(value), value.type).conformsTo(tplType)

    private inline fun harvestRead(obj: TypedObject, propertyName: String, getProperty: (obj: TypedObject, name: String) -> TypedObject): TypedObject {
        val before = accessorMutator.issues.all.toSet()
        val value = getProperty(obj, propertyName)
        if (accessorMutator.isNothing(value)) {
            accessorMutator.issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
        }
        return value
    }

    private inline fun propertyTemplateExpressionBody(
        evc: EvaluationContext,
        canBeHarvested: Boolean,
        parentName: String?,
        lhsName: String,
        lhsFullName: String,
        targetVarName: String,
        rootExprName: String?,
        expressionVarName: String,
        bindTargetInEnforce: Boolean,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ) {
        if (canBeHarvested) {
            val parent = evc.getOrInParent(parentName!!) ?: error("$parentName not found")
            val modelValue = harvestRead(parent, lhsName, getProperty)
            evc.setNamedValue(targetVarName, modelValue)
            if (rootExprName != null) {
                evc.setNamedValue(rootExprName, modelValue)
            }
            evc.setNamedValue(lhsFullName, modelValue)
            _evaluationOfVariable[lhsFullName] = 0L
        } else {
            // FIX: Look up the value from the expression variable ("b"), NEVER the unbound target variable ("r")!
            val sourceValue = evc.getOrInParent(expressionVarName) ?: error("$expressionVarName not found")

            if (bindTargetInEnforce) {
                val boundVal = evc.getOrInParent(targetVarName)
                if (boundVal == null) {
                    evc.setNamedValue(targetVarName, sourceValue)
                } else {
                    check(boundVal == sourceValue) { "Paradox! Variable $targetVarName ($boundVal) conflicts with expression ($sourceValue)" }
                }
            }

            evc.setNamedValue(lhsFullName, sourceValue)
            // DP112b: the value is an evaluation's result only when it comes from the expression's own variable, not from an m2m variable
            _evaluationOfVariable[lhsFullName] = if (expressionVarName.endsWith("\$rhs")) _evaluationOfVariable[expressionVarName] ?: 0L else 0L
        }
    }

    private inline fun setLhsBody(
        evc: EvaluationContext,
        parentName: String,
        lhsName: String,
        lhsFullName: String,
        getProperty: (obj: TypedObject, name: String) -> TypedObject,
        setProperty: (obj: TypedObject, name: String, value: TypedObject) -> Unit
    ) {
        val value = evc.getOrInParent(lhsFullName) ?: error("$lhsFullName not found")
        val parent = evc.getOrInParent(parentName) ?: error("$parentName not found")
        // DP109a, DP110a: a value that reads a lookup of the target is set when its own wait ends; a second binding's value for a property that waits is a wish
        if (null != partners && null != lookupWaits && lhsFullName !in _membershipLhs && _forAllLhs.containsKey(lhsFullName).not()) {
            val expr = _lhsExpression[lhsFullName]
            val reads = expr?.let { _reads[it.first] } ?: LookupReads.NONE
            val evaluate: () -> Pair<TypedObject, LookupReads> = when (expr) {
                null -> { -> Pair(value, LookupReads.NONE) }
                else -> { -> evaluateRecording(evc, expr.second) }
            }
            val apply: (TypedObject) -> Unit = { v -> setLhsValue(v, parent, lhsName, lhsFullName, { o, n -> o.getProperty(n) }) { o, n, x -> o.setProperty(n, x) } }
            if (lookupWaits.propertyValue(parent, lhsName, reads, evaluate, apply, bindingText)) return
        }
        setLhsValue(value, parent, lhsName, lhsFullName, getProperty, setProperty)
    }

    private inline fun setLhsValue(
        givenValue: TypedObject,
        parent: TypedObject,
        lhsName: String,
        lhsFullName: String,
        getProperty: (obj: TypedObject, name: String) -> TypedObject,
        setProperty: (obj: TypedObject, name: String, value: TypedObject) -> Unit
    ) {
        var value = givenValue
        targetValueCheck?.check(value, null) { "property '$lhsName' of '${parent.type.typeName.value}'" }
        value = asPropertyKind(parent, lhsName, value)
        // TE11a (David 2 Jan 2027, Part III "Initialised val"): a 'val' with an initialiser is compared, never written, also on an object this run built
        if (isInitialisedVal(parent, lhsName)) {
            compareInitialisedVal(parent, lhsName, value, getProperty)
            return
        }
        if (null != partners) {
            // DP58e X4: a call for a 'ref' property that waits gives no value yet; the property is set at the end of the run
            if (accessorMutator.isNothing(value) && partners.isDeferred(parent, lhsName)) return
            // the elements of a 'relate all'/'map all' into a collection of an existing object: the elements no source relates to stay
            // J1 (a) with List order (c): a partner that source elements share is written once where the order allows it
            if (_forAllLhs.containsKey(lhsFullName)) value = sharedPartners(parent, lhsName, value) ?: return
            _forAllLhs[lhsFullName]?.let { v -> if (partners.isExisting(parent)) value = keepExtras(parent, lhsName, value, forAllTargetRule[v]!!, getProperty) }
            val parentType = accessorMutator.typeFor(accessorMutator.untyped(parent), parent.type)
            // F13: another binding of the run gave this property of this object a different value
            if (lhsFullName !in _membershipLhs) partners.conflictingSet(parent, lhsName, value, bindingText)?.let { other ->
                abort(M2mTransformIssues.M2M_118_CONFLICTING_VALUES, "Property '$lhsName' of '${parentType.typeName.value}' is given a different value by $bindingText than by $other.")
                return
            }
            if (partners.isExisting(parent)) {
                val current = harvestRead(parent, lhsName, getProperty)
                // an existing object that already has the value is not changed
                if (AglValueEquality.equalIn(accessorMutator, accessorMutator.untyped(current), accessorMutator.untyped(value))) return
                // Q11: a 'val' property of an existing object is not changed
                val prop = parentType.findAllResolvedPropertyOrNull(PropertyName(lhsName))
                if (null != prop && prop.isReadOnly && accessorMutator.isNothing(current).not()) {
                    abort(M2mTransformIssues.M2M_117_VAL_DIFFERS, "Property '$lhsName' of the existing '${parentType.typeName.value}' is 'val' and has another value than $bindingText gives it; the object is left unchanged.")
                    return
                }
            }
            partners.touched(parent, lhsName, bindingText, value)
        }
        // DP112b (the definition thread, 1 Jan 2027): this write stores the evaluation's result directly, marked so that no other write counts
        val storing = accessorMutator.beginStoringResultOf(_evaluationOfVariable[lhsFullName] ?: 0L)
        try {
            setProperty(parent, lhsName, value)
        } finally {
            accessorMutator.endStoringResultOf(storing)
        }
    }

    /**
     * DP121a: the variables of the property templates of [template] on initialised 'val's of its type whose value is an expression of known variables
     * only (so the object's construction can wait for them without a circle)
     */
    private fun initialisedValTemplateNames(template: ObjectTemplate, objVarName: String): List<String> {
        val type = template.type ?: return emptyList()
        return template.propertyTemplate.filter { pt ->
            val rhs = pt.rhs as? PropertyTemplateExpression ?: return@filter false
            isInitialisedValOf(type, pt.propertyName.value) && rhs.expression.freeVariables.all { it in _knownVariables }
        }.map { "$objVarName$${it.propertyName.value}" }
    }

    /** DP121a: the template's values of initialised 'val's (see [initialisedValTemplateNames]) that are computed already */
    private fun initialisedValTemplateValues(evc: EvaluationContext, template: ObjectTemplate, objVarName: String): Map<String, TypedObject> {
        val type = template.type ?: return emptyMap()
        return template.propertyTemplate.mapNotNull { pt ->
            if (pt.rhs !is PropertyTemplateExpression || isInitialisedValOf(type, pt.propertyName.value).not()) return@mapNotNull null
            evc.getOrInParent("$objVarName$${pt.propertyName.value}")?.let { Pair(pt.propertyName.value, it) }
        }.toMap()
    }

    /** TE11a: true if [type] declares [lhsName] as a 'val' with an initialiser (Part I W15 (iv)) */
    private fun isInitialisedValOf(type: TypeInstance, lhsName: String): Boolean {
        val prop = type.findAllResolvedPropertyOrNull(PropertyName(lhsName)) ?: return false
        return prop.isReadOnly && null != net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOf(prop)
    }

    /** TE11a: true if [parent]'s own type declares [lhsName] as a 'val' with an initialiser (Part I W15 (iv)) */
    private fun isInitialisedVal(parent: TypedObject, lhsName: String): Boolean {
        val parentType = accessorMutator.typeFor(accessorMutator.untyped(parent), parent.type)
        val prop = parentType.findAllResolvedPropertyOrNull(PropertyName(lhsName)) ?: return false
        return prop.isReadOnly && null != net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOf(prop)
    }

    /**
     * TE11a, DP122a (Part III "Initialised val"): the template's [value] for the initialised 'val' [lhsName] is compared with what the object holds;
     * the property is never written. Nested partners found in it were already updated by their own templates (step 6), so what is left is the value of
     * the property itself: another object, or another or an added or removed element, is the Q11 ERROR for the binding.
     */
    private inline fun compareInitialisedVal(parent: TypedObject, lhsName: String, value: TypedObject, getProperty: (obj: TypedObject, name: String) -> TypedObject) {
        val current = harvestRead(parent, lhsName, getProperty)
        if (AglValueEquality.equalIn(accessorMutator, accessorMutator.untyped(current), accessorMutator.untyped(value))) return
        val parentType = accessorMutator.typeFor(accessorMutator.untyped(parent), parent.type)
        val which = if (null != partners && partners.isExisting(parent)) "existing" else "new"
        abort(
            M2mTransformIssues.M2M_117_VAL_DIFFERS,
            "Property '$lhsName' of the $which '${parentType.typeName.value}' is a 'val' with an initialiser, which gives it another value than $bindingText gives it; the property is never set by a template. Give the constructor values that make the initialiser give this value."
        )
    }

    /**
     * a collection value of another kind than the property's (the List of a 'relate all' variable for a 'Set' property, 'disc == ds') becomes a collection
     * of the property's kind, so that the object holds what its type says (before, the List was stored as it was, and check then treated it as ordered)
     */
    private fun asPropertyKind(parent: TypedObject, lhsName: String, value: TypedObject): TypedObject {
        if (accessorMutator.isNothing(value) || value.type.isCollection.not()) return value
        val parentType = accessorMutator.typeFor(accessorMutator.untyped(parent), parent.type)
        val propType = parentType.findAllResolvedPropertyOrNull(PropertyName(lhsName))?.typeInstance ?: return value
        if (propType.isCollection.not()) return value
        val valueKind = value.type.resolvedDefinitionOrNull ?: return value
        val propKind = propType.resolvedDefinitionOrNull ?: return value
        if (valueKind.conformsTo(propKind)) return value
        val els = mutableListOf<TypedObject>()
        accessorMutator.forEachIndexed(value) { _, el -> els.add(el) }
        return accessorMutator.createCollection(propType, els)
    }

    /**
     * J1 (a) with List order (c) (David 30 Dec 2026, Part III "Collection calls"): [related] are the partners of the source elements of a 'relate all'/'map all',
     * in source order. Several source elements may share a partner object: if it is already in the collection at a place that fits the order (the place
     * of the previous source element, or anywhere in a kind without order), nothing is added (source [A, C, B], A and C sharing p: [p, q]); otherwise,
     * in a 'ref' List it gets another place ([A, B, C], A and C sharing p: [p, q, p]), and in an owned List or an OrderedSet, which cannot hold it twice,
     * it is an ERROR for the binding naming the elements (M2M-135, null). Values are not shared in a List or Bag (DP71a), and a Set holds an object once.
     */
    private fun sharedPartners(parent: TypedObject, lhsName: String, related: TypedObject): TypedObject? {
        if (accessorMutator.isNothing(related) || related.type.isCollection.not()) return related
        val kind = related.type.resolvedDefinitionOrNull ?: return related
        val isOrderedSet = kind.conformsTo(StdLibDefault.OrderedSet)
        val isList = kind.conformsTo(StdLibDefault.List)
        val isSet = kind.conformsTo(StdLibDefault.Set) && isOrderedSet.not()
        if (isSet) return related
        val els = mutableListOf<TypedObject>()
        accessorMutator.forEachIndexed(related) { _, el -> els.add(el) }
        fun isValue(v: TypedObject): Boolean {
            if (accessorMutator.isNothing(v)) return true
            val d = accessorMutator.typeFor(accessorMutator.untyped(v), v.type).resolvedDefinitionOrNull
            return d !is net.akehurst.language.types.api.DataType
        }
        val result = mutableListOf<TypedObject>()
        var changed = false
        for ((i, el) in els.withIndex()) {
            val u = accessorMutator.untyped(el)
            val value = isValue(el)
            fun same(o: TypedObject) = accessorMutator.untyped(o).let { it === u || (value && AglValueEquality.equalIn(accessorMutator, it, u)) }
            val earlier = if (value && isOrderedSet.not()) -1 else result.indexOfFirst { same(it) }
            when {
                earlier < 0 -> result.add(el)
                isList.not() && isOrderedSet.not() -> changed = true // a kind without order: it is already in it
                earlier == result.lastIndex -> changed = true // the place of the previous source element fits the order
                isOrderedSet || isComposite(parent, lhsName) -> {
                    val ownerType = accessorMutator.typeFor(accessorMutator.untyped(parent), parent.type).typeName.value
                    val first = els.indexOfFirst { same(it) }
                    abort(
                        M2mTransformIssues.M2M_135_SHARED_PARTNER_ORDER,
                        "Source elements ${first + 1} and ${i + 1} of the call share a partner, with another partner between them, so the '${related.type.typeName.value}' '$lhsName' of '$ownerType' would need it twice in source order, which it cannot hold."
                    )
                    return null
                }

                else -> result.add(el) // a 'ref' List: another place
            }
        }
        return if (changed) accessorMutator.createCollection(related.type, result) else related
    }

    private fun isComposite(parent: TypedObject, lhsName: String): Boolean {
        val type = accessorMutator.typeFor(accessorMutator.untyped(parent), parent.type)
        return AssociationEnds.allProperty(type).firstOrNull { it.name.value == lhsName }?.isComposite ?: false
    }

    /**
     * the deletion switch (#93 Q10) and List order (c) (David 30 Dec 2026): [related] are the partners of the source elements of a 'relate all'/'map all',
     * in source order; the elements of the existing collection that are none of them (the extras of the call) are kept: for a List or OrderedSet
     * the old list is cut into blocks, a front block of the elements before the first partner and one block for each partner with the extras after it,
     * and the front block, then the blocks in source order are written, each new partner as a block of its own; for another kind the extras are added.
     * The extras are told to [partners] (with the switch on, those that stay extras are deleted at the end).
     */
    private inline fun keepExtras(parent: TypedObject, lhsName: String, related: TypedObject, calledRule: M2mTransformRule, getProperty: (obj: TypedObject, name: String) -> TypedObject): TypedObject {
        val current = harvestRead(parent, lhsName, getProperty)
        if (accessorMutator.isNothing(current) || current.type.isCollection.not() || accessorMutator.isNothing(related) || related.type.isCollection.not()) return related
        val old = mutableListOf<TypedObject>()
        accessorMutator.forEachIndexed(current) { _, el -> old.add(el) }
        val new = mutableListOf<TypedObject>()
        accessorMutator.forEachIndexed(related) { _, el -> new.add(el) }
        // which old element each new element is (the same object; a value: an equal one not taken yet)
        val oldOfNew = IntArray(new.size) { -1 }
        val taken = BooleanArray(old.size)
        new.forEachIndexed { i, n ->
            val u = accessorMutator.untyped(n)
            val isObject = old.indices.any { accessorMutator.untyped(old[it]) === u }
            val j = when {
                isObject -> old.indices.firstOrNull { accessorMutator.untyped(old[it]) === u }
                else -> old.indices.firstOrNull { taken[it].not() && AglValueEquality.equalIn(accessorMutator, accessorMutator.untyped(old[it]), u) }
            }
            if (null != j) {
                oldOfNew[i] = j
                taken[j] = true
            }
        }
        val isPartner = BooleanArray(old.size) { taken[it] }
        val extras = old.indices.filter { isPartner[it].not() }
        if (extras.isEmpty()) return related
        val ordered = current.type.resolvedDefinitionOrNull?.let { it.conformsTo(StdLibDefault.List) || it.conformsTo(StdLibDefault.OrderedSet) } ?: false
        val result = mutableListOf<TypedObject>()
        val resultPositionOfExtra = mutableMapOf<Int, Int>()
        if (ordered) {
            val firstPartner = old.indices.firstOrNull { isPartner[it] } ?: old.size
            for (j in 0 until firstPartner) {
                resultPositionOfExtra[j] = result.size
                result.add(old[j])
            }
            val written = BooleanArray(old.size)
            new.forEachIndexed { i, n ->
                val j = oldOfNew[i]
                when {
                    j < 0 -> result.add(n)
                    written[j] -> result.add(old[j]) // J1 (a): shared, with another partner between ([sharedPartners] left only such ones in a 'ref' List): another place
                    else -> {
                        written[j] = true
                        result.add(old[j])
                        var e = j + 1
                        while (e < old.size && isPartner[e].not()) {
                            resultPositionOfExtra[e] = result.size
                            result.add(old[e])
                            e++
                        }
                    }
                }
            }
        } else {
            result.addAll(new)
            extras.forEach { j ->
                resultPositionOfExtra[j] = result.size
                result.add(old[j])
            }
        }
        partners?.relatedExtras(parent, lhsName, calledRule, extras.map { Pair(resultPositionOfExtra[it] ?: -1, old[it]) })
        return accessorMutator.createCollection(current.type, result)
    }

    private inline fun objectTemplateBody(
        evc: EvaluationContext,
        template: ObjectTemplate,
        tplType: TypeInstance,
        conArgTemplates: List<PropertyTemplate>,
        objVarName: String,
        lhsName: String,
        lhsFullName: String,
        parentName: String?,
        parentType: TypeInstance,
        shouldHarvestFromSource: Boolean,
        harvestSourceParentName: String?,
        harvestSourcePropName: String?,
        harvestFromCollection: Boolean,
        isRootObject: Boolean,
        placeOwner: Pair<String, String>?,
        pivotProps: Map<String, String>,
        getProperty: (obj: TypedObject, name: String) -> TypedObject,
        createStructureValue: (qualifiedTypeName: QualifiedName, args: Map<String, TypedObject>) -> TypedObject
    ) {
        val boundVar = evc.getOrInParent(objVarName)
        // #93: the existing partner, found by identity, 'idn' key or pivots (Part III, Q9 and the repaired steps)
        val fromCaller = if (isRootObject) rootPlace else null
        val placeContainer = fromCaller?.first ?: placeOwner?.let { evc.getOrInParent(it.first) }?.takeIf { accessorMutator.isNothing(it).not() }
        val placeProperty = fromCaller?.second ?: placeOwner?.second
        var identified = false
        // DP99a: the partner by identity of another runtime type that the object built here replaces (deletion switch on)
        var replacing: TypedObject? = null
        val isTopRoot = isRootObject && null != rootTopCandidates && null == fromCaller
        if (isTopRoot && null == boundVar && null != placeContainer && null != placeProperty) {
            rootOwnPlace = Pair(placeContainer, placeProperty)
            // DP58e Z7: the trace key of a binding applied as 'top' includes the owned place its own template gives; an entry there (made by a
            // call that gives the same place) is this binding's entry: the rule is not applied again
            rootTraceEntryAt?.invoke(placeContainer, placeProperty)?.let { entry ->
                evc.setNamedValue(objVarName, entry)
                evc.setNamedValue(lhsFullName, entry)
                alreadyApplied = true
                return
            }
        }
        val partner: TypedObject? = when {
            null == partners || boundVar != null -> null
            isRootObject.not() && null == placeContainer -> null
            else -> {
                val args = conArgTemplates.associate {
                    val argValName = "$objVarName$${it.propertyName.value}"
                    it.propertyName.value to (evc.getOrInParent(argValName) ?: error("$argValName not found"))
                } + initialisedValTemplateValues(evc, template, objVarName) // DP121a: the identity takes the template's value of an initialised 'val'
                val pivotValues = pivotProps.mapNotNull { (p, v) -> evc.getOrInParent(v)?.let { Pair(p, it) } }.toMap()
                // DP58e Z2-Z4: the partner of a binding applied as top
                val answer = when {
                    isTopRoot -> partners.findTop(
                        tplType, args, placeContainer, placeProperty, pivotValues,
                        { o -> isExistingObjectFor(o, tplType) && (rootFullMatchBefore ?: rootFullMatch)?.invoke(o) == true },
                        { o -> isExistingObjectFor(o, tplType) && rootFullMatch?.invoke(o) == true },
                        rootWhereHoldsBefore
                    )

                    else -> partners.find(tplType, args, placeContainer, placeProperty, pivotValues, if (isRootObject) rootFullMatch else null)
                }
                when (answer) {
                    is PartnerAnswer.Found -> answer.partner
                    is PartnerAnswer.None -> {
                        identified = answer.identified
                        null
                    }
                    is PartnerAnswer.Replace -> {
                        identified = true
                        replacing = answer.old
                        null
                    }
                    is PartnerAnswer.Failed -> {
                        abort(answer.code, answer.message)
                        accessorMutator.nothing()
                    }
                }
            }
        }
        // #93 (David 29 Dec 2026): an element of an existing collection that already matches is used (else one is added, R5d)
        // in a single-valued property, the object there is the partner of a template whose type has no identity, 'idn' key or pivots
        val existingElement: TypedObject? = when {
            null == partners || boundVar != null || partner != null || null != aborted -> null
            null == placeContainer || null == placeProperty -> null
            // DP122a, T1: what the initialiser gave an initialised 'val' counts for this template as there before, also on an object built in this run
            partners.isExisting(placeContainer).not() && isInitialisedVal(placeContainer, placeProperty).not() -> null
            else -> {
                val col = harvestRead(placeContainer, placeProperty, getProperty)
                val elements = mutableListOf<TypedObject>()
                when {
                    accessorMutator.isNothing(col) -> Unit
                    col.type.isCollection -> accessorMutator.forEachIndexed(col) { _, el -> elements.add(el) }
                    identified.not() && isExistingObjectFor(col, tplType) -> elements.add(col)
                }
                if (col.type.isCollection.not()) elements.firstOrNull() else elements.filter { el ->
                    // an element that matches the whole template (David 30 Dec 2026), as check matches it
                    isExistingObjectFor(el, tplType) && (templateMatch?.invoke(template, el, evc) ?: conArgTemplates.all {
                        val argVal = evc.getOrInParent("$objVarName$${it.propertyName.value}") ?: error("$objVarName$${it.propertyName.value} not found")
                        AglValueEquality.equalIn(accessorMutator, accessorMutator.untyped(getProperty(el, it.propertyName.value)), accessorMutator.untyped(argVal))
                    })
                }.let { ms ->
                    // DP57a: of several matches of the root object, one whose 'where' calls already hold; else the first in the order of the collection
                    if (ms.size > 1 && isRootObject && null != rootWhereHoldsBefore) ms.firstOrNull { rootWhereHoldsBefore.invoke(it) } ?: ms.firstOrNull() else ms.firstOrNull()
                }
            }
        }
        // 'unique domain': a pair against a marker is an ERROR for the binding before anything is built or changed for it
        if (isRootObject && null != rootUniqueConflict && boundVar == null && null == aborted) {
            rootUniqueConflict.invoke(partner ?: existingElement)?.let { why ->
                abort(M2mTransformIssues.M2M_132_NOT_UNIQUE, "${bindingText.replaceFirstChar { it.uppercase() }} is not applied: $why.")
                evc.setNamedValue(lhsFullName, accessorMutator.nothing())
                return
            }
        }
        val resolvedObj = when {
            boundVar != null -> boundVar
            partner != null -> {
                evc.setNamedValue(objVarName, partner)
                partner
            }

            existingElement != null -> {
                evc.setNamedValue(objVarName, existingElement)
                existingElement
            }

            // DP99a: the object that replaces the partner of another type is built at once
            null != replacing -> objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)

            // Try harvest source first if it exists
            shouldHarvestFromSource && harvestSourceParentName != null && harvestSourcePropName != null -> {
                val harvestParent = evc.getOrInParent(harvestSourceParentName)
                    ?: error("$harvestSourceParentName not found for harvest source")
                val sourceValue = harvestRead(harvestParent, harvestSourcePropName, getProperty)
                when {
                    harvestFromCollection -> {
                        // MATCH: find an element of the existing collection whose constrained
                        // (constructor-argument) properties equal the template's values
                        var matchedElement: TypedObject? = null
                        if (!accessorMutator.isNothing(sourceValue)) {
                            // collect the elements first, getProperty may suspend so cannot be called inside forEachIndexed
                            val elements = mutableListOf<TypedObject>()
                            sourceValue.forEachIndexed { _, elValue -> elements.add(elValue) }
                            for (elValue in elements) {
                                if (matchedElement == null) {
                                    val matches = conArgTemplates.all {
                                        val argValName = "$objVarName$${it.propertyName.value}"
                                        val argVal = evc.getOrInParent(argValName) ?: error("$argValName not found")
                                        val elProp = getProperty(elValue, it.propertyName.value)
                                        elProp.self == argVal.self
                                    }
                                    if (matches) matchedElement = elValue
                                }
                            }
                        }
                        if (matchedElement != null) {
                            // Success: matched an existing element of the collection
                            evc.setNamedValue(objVarName, matchedElement)
                            matchedElement
                        } else {
                            // No matching element: construct fresh object
                            objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)
                        }
                    }

                    // the existing value is the object the template describes, so it must be of the template's type
                    isExistingObjectFor(sourceValue, tplType) -> {
                        // Success: harvest the existing value
                        evc.setNamedValue(objVarName, sourceValue)
                        sourceValue
                    }

                    else -> {
                        // Harvest source is null: construct fresh object
                        objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)
                    }
                }
            }

            parentName != null -> {
                val parentObj = evc.getOrInParent(parentName)
                if (parentObj == null && parentType.isCollection) {
                    objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)
                } else if (parentObj == null) {
                    objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)
                    //error("$parentName not found")
                } else if (parentType.isCollection) {
                    // #93 (David 29 Dec 2026): an element that already matches (its type fits and its constructor-argument properties have the template's values)
                    val elements = mutableListOf<TypedObject>()
                    accessorMutator.forEachIndexed(parentObj) { _, elValue -> elements.add(elValue) }
                    var matchedElement: TypedObject? = null
                    for (elValue in elements) {
                        if (matchedElement == null && isExistingObjectFor(elValue, tplType) && conArgTemplates.all {
                                val argVal = evc.getOrInParent("$objVarName$${it.propertyName.value}") ?: error("$objVarName$${it.propertyName.value} not found")
                                AglValueEquality.equalIn(accessorMutator, accessorMutator.untyped(getProperty(elValue, it.propertyName.value)), accessorMutator.untyped(argVal))
                            }
                        ) matchedElement = elValue
                    }

                    if (matchedElement != null) {
                        evc.setNamedValue(objVarName, matchedElement)
                        matchedElement
                    } else {
                        objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)
                    }
                } else {
                    val existing = harvestRead(parentObj, lhsName, getProperty)
                    // #93: an object there with another identity is not this template's partner
                    if (identified.not() && isExistingObjectFor(existing, tplType)) {
                        evc.setNamedValue(objVarName, existing)
                        existing
                    } else {
                        objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)
                    }
                }
            }

            else -> objectTemplateConstructFresh(evc, tplType, conArgTemplates, objVarName, createStructureValue)
        }

        if (null != partners && boundVar == null && null == aborted) {
            when {
                partners.isExisting(resolvedObj) -> partners.matched(resolvedObj)
                else -> partners.built(resolvedObj, placeContainer)
            }
            replacing?.let { partners.replaced(it, resolvedObj) }
            if (isTopRoot && partners.isExisting(resolvedObj).not()) partners.builtForTop(resolvedObj, placeContainer, placeProperty)
        }
        evc.setNamedValue(lhsFullName, resolvedObj)
    }

    private inline fun objectTemplateConstructFresh(
        evc: EvaluationContext,
        tplType: TypeInstance,
        conArgTemplates: List<PropertyTemplate>,
        objVarName: String,
        createStructureValue: (qualifiedTypeName: QualifiedName, args: Map<String, TypedObject>) -> TypedObject
    ): TypedObject {
        val args = conArgTemplates.associate {
            val argValName = "$objVarName$${it.propertyName.value}"
            it.propertyName.value to (evc.getOrInParent(argValName) ?: error("$argValName not found"))
        }
        targetValueCheck?.let { c -> args.forEach { (n, v) -> c.check(v, null) { "property '$n' of '${tplType.typeName.value}'" } } }
        val fresh = createStructureValue(tplType.qualifiedTypeName, args)
        evc.setNamedValue(objVarName, fresh)
        return fresh
    }

    private fun isSetKind(type: TypeInstance) = type.typeName.value == "Set" || type.typeName.value == "OrderedSet"

    /** DP59a: two values that one Set would hold once (the same object, or equal as Set elements are) */
    private fun mergeInSet(a: TypedObject, b: TypedObject): Boolean {
        val ua = accessorMutator.untyped(a)
        val ub = accessorMutator.untyped(b)
        return ua === ub || AglValueEquality.equalIn(accessorMutator, ua, ub)
    }

    private fun relatedElementsIntoSet(evc: EvaluationContext, unique: Boolean?, lhsFullName: String, lhsName: String, lhsType: TypeInstance) {
        when (unique) {
            null -> Unit
            true -> checkRelatedElementsApart(evc, lhsFullName, lhsName, lhsType)
            false -> mergeRelatedElements(evc, lhsFullName, lhsType)
        }
    }

    /** J1 (a), DP67a: source elements that share one target element give it once to the Set (the first kept) */
    private fun mergeRelatedElements(evc: EvaluationContext, lhsFullName: String, lhsType: TypeInstance) {
        val col = evc.getOrInParent(lhsFullName) ?: return
        if (accessorMutator.isNothing(col) || col.type.isCollection.not()) return
        val els = mutableListOf<TypedObject>()
        accessorMutator.forEachIndexed(col) { _, el -> els.add(el) }
        val kept = mutableListOf<TypedObject>()
        els.forEach { a -> if (kept.none { mergeInSet(it, a) }) kept.add(a) }
        if (kept.size != els.size) evc.setNamedValue(lhsFullName, accessorMutator.createCollection(lhsType, kept))
    }

    /** DP59a with DP67a (David 30 Dec 2026): with a 'unique' source side the call needs one target element for each related source element, so two equal ones in a Set are an ERROR */
    private fun checkRelatedElementsApart(evc: EvaluationContext, lhsFullName: String, lhsName: String, lhsType: TypeInstance) {
        val col = evc.getOrInParent(lhsFullName) ?: return
        if (accessorMutator.isNothing(col) || col.type.isCollection.not()) return
        val els = mutableListOf<TypedObject>()
        accessorMutator.forEachIndexed(col) { _, el -> els.add(el) }
        els.forEachIndexed { i, a ->
            if (els.subList(0, i).any { mergeInSet(it, a) }) {
                abort(M2mTransformIssues.M2M_124_MEMBERS_MERGE_IN_SET, "Two elements related by a 'relate all'/'map all' call are equal, and would be one element of the '${lhsType.typeName.value}' ('$lhsName'); the call needs one element for each.")
                return
            }
        }
    }

    /** DP59a: the values of the members of [template] that are not inside a '|' group, in order (a segment is not a member) */
    private fun membersOutsideUnion(template: CollectionTemplate, evc: EvaluationContext, p: CollectionPart?, elementFullNames: List<String>): List<TypedObject> = when (p) {
        null -> elementFullNames.mapNotNull { evc.getOrInParent(it) }
        is CollectionPartElement -> template.indexOf(p).let { i -> listOfNotNull(evc.getOrInParent(elementFullNames[i])) }
        is CollectionPartCombination -> when (p.kind) {
            CollectionCombinationKind.UNION -> emptyList()
            else -> p.part.flatMap { membersOutsideUnion(template, evc, it, elementFullNames) }
        }

        else -> emptyList()
    }

    /** the elements a segment variable gives: those of its collection value, or the value itself, none if it has no value */
    private fun segmentElements(evc: EvaluationContext, gv: String?): List<TypedObject> {
        val gapValue = gv?.let { evc.getOrInParent(it) }
        val els = mutableListOf<TypedObject>()
        when {
            null == gapValue || accessorMutator.isNothing(gapValue) -> Unit
            gapValue.type.isCollection -> accessorMutator.forEachIndexed(gapValue) { _, el -> els.add(el) }
            else -> els.add(gapValue)
        }
        return els
    }

    /** RL2-RL9 (David 26 Dec 2026), enforce by creation: the parts left to right; '|' keeps an object that is in several parts once (RL11) */
    private fun buildCombination(template: CollectionTemplate, evc: EvaluationContext, p: CollectionPart, elementFullNames: List<String>, gapVarNames: List<String?>): List<TypedObject> = when (p) {
        is CollectionPartElement -> template.indexOf(p).let { i -> listOf(evc.getOrInParent(elementFullNames[i]) ?: error("${elementFullNames[i]} not found")) }
        is CollectionPartSegment -> segmentElements(evc, gapVarNames[template.indexOf(p)])
        is CollectionPartCombination -> when (p.kind) {
            CollectionCombinationKind.UNION -> {
                val res = mutableListOf<TypedObject>()
                p.part.forEach { pt -> buildCombination(template, evc, pt, elementFullNames, gapVarNames).forEach { el -> if (res.none { accessorMutator.untyped(it) === accessorMutator.untyped(el) }) res.add(el) } }
                res
            }

            else -> p.part.flatMap { buildCombination(template, evc, it, elementFullNames, gapVarNames) }
        }

        else -> error("Unsupported collection part '$p'")
    }

    private inline fun collectionTemplateBody(
        evc: EvaluationContext,
        template: CollectionTemplate,
        elementFullNames: List<String>,
        gapVarNames: List<String?>,
        setLhs: Boolean,
        lhsType: TypeInstance,
        elType: TypeInstance,
        parentName: String?,
        lhsName: String,
        lhsFullName: String,
        colVarName: String,
        templateVarName: String?,
        getProperty: (obj: TypedObject, name: String) -> TypedObject
    ) {
        val combination = template.combination
        val resolvedElements = mutableListOf<TypedObject>()
        if (null == combination) {
            // the members in order, each named gap filled with the elements of its variable's value (none if it has no value)
            for (i in 0..elementFullNames.size) {
                gapVarNames[i]?.let { gv -> resolvedElements.addAll(segmentElements(evc, gv)) }
                elementFullNames.getOrNull(i)?.let { resolvedElements.add(evc.getOrInParent(it) ?: error("$it not found")) }
            }
        } else {
            resolvedElements.addAll(buildCombination(template, evc, combination, elementFullNames, gapVarNames))
        }
        targetValueCheck?.let { c -> resolvedElements.forEach { el -> c.check(el, null) { "an element of a '${lhsType.typeName.value}'" } } }
        // R9: two data objects equal by 'idn' built into one Set (one would be lost, and check would fail after enforce);
        // two element templates that give the same object count too (DP52a: the Set would not match the template at the end)
        if (lhsType.typeName.value == "Set" || lhsType.typeName.value == "OrderedSet") {
            resolvedElements.forEachIndexed { i, a ->
                val ua = accessorMutator.untyped(a)
                val isIdnData = accessorMutator.typeFor(ua, a.type).allResolvedProperty.any { it.isIdentity }
                if (isIdnData) resolvedElements.subList(0, i).firstOrNull { b -> accessorMutator.untyped(b) === ua || AglValueEquality.equalIn(accessorMutator, accessorMutator.untyped(b), ua) }?.let {
                    abort(M2mTransformIssues.M2M_120_EQUAL_DATA_IN_SET, "Two '${a.type.typeName.value}' objects equal by their 'idn' properties are built into one '${lhsType.typeName.value}' ('$lhsName'); one would be lost.")
                    return
                }
            }
        }
        // DP59a (David 30 Dec 2026): two members of a ',' or '&' group that would be one element of the Set, for every kind of value
        if (isSetKind(lhsType)) {
            val members = membersOutsideUnion(template, evc, combination, elementFullNames)
            members.forEachIndexed { i, a ->
                if (members.subList(0, i).any { mergeInSet(it, a) }) {
                    abort(M2mTransformIssues.M2M_124_MEMBERS_MERGE_IN_SET, "Two members of the template of '$lhsName' are equal, and would be one element of the '${lhsType.typeName.value}'; write '|' between members that may be the same element.")
                    return
                }
            }
        }
        val newElementColl = accessorMutator.createCollection(lhsType, resolvedElements)

        // with a combination, existing elements are kept only for an unnamed remainder segment ('...'), as for a template without one
        // TODO #93 update an existing collection of a combination (keep valid positions, unmatched elements)
        val keepExisting = when (combination) {
            null -> template.isSubset
            else -> template.gaps.any { null != it && null == it.name }
        }
        val finalCol = if (keepExisting) {
            // a constructor argument (setLhs is false) has no existing collection, its parent is made from it
            val parent = if (setLhs) parentName?.let { evc.getOrInParent(it) } else null
            val existingCol = when {
                templateVarName != null -> evc.getOrInParent(templateVarName) ?: parent?.let { getProperty(it, lhsName) }
                else -> parent?.let { getProperty(it, lhsName) }
            }
            val col = if (existingCol != null && !accessorMutator.isNothing(existingCol)) {
                existingCol
            } else {
                accessorMutator.createCollection(lhsType, emptyList())
            }
            // 'collectionUnion' relies on object equality (hashcode/equals) to determine the union - should be ok!
            accessorMutator.collectionUnion(col, newElementColl, elType)
        } else {
            newElementColl
        }

        evc.setNamedValue(lhsFullName, finalCol)
        evc.setNamedValue(colVarName, finalCol)
        if (templateVarName != null) {
            evc.setNamedValue(templateVarName, finalCol)
        }
    }

}
