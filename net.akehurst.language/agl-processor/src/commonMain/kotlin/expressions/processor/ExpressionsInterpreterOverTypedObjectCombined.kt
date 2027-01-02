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

package net.akehurst.language.expressions.processor

import net.akehurst.language.objectgraph.api.whileAsking
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.types.asm.viewsAsSupertype
import kotlin.time.Instant
import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.key
import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmEnumLiteral
import net.akehurst.language.expressions.asm.typeReferenceFromStringOrNull
import net.akehurst.language.expressions.asm.asWritten
import net.akehurst.language.expressions.asm.PropertyCallDefault
import net.akehurst.language.agl.Agl
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.groupedByPrecedence
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.PrefixExpressionDefault
import net.akehurst.language.expressions.asm.InfixExpressionDefault
import net.akehurst.language.expressions.asm.CreateTupleExpressionDefault
import net.akehurst.language.objectgraph.api.*
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.*
import net.akehurst.language.grammarTypemodel.api.META_INFO_DERIVED_FROM_GRAMMAR
import net.akehurst.language.types.asm.TypeArgumentNamedSimple
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.asm.simple.AsmReferenceSimple

/**
 * One interpreter with both a non-suspending and a suspending API.
 *
 * Same approach as ObjectGraphAccessorMutatorByReflection: each part of the evaluation is written once,
 * as a 'private inline fun xxxInternal', and called from a non-suspending and a suspending wrapper.
 * What differs between the two (recursive evaluation, getProperty, setProperty, executeMethod, createStructureValue)
 * is passed in as lambda parameters. Because the internal function is inlined, the lambdas passed by the
 * suspending wrapper may call suspend functions.
 *
 * Inline functions cannot be recursive, so recursion always goes through the 'eval' lambda,
 * which calls the (non-inline) evaluateExpression or evaluateExpressionSuspend.
 */
open class ExpressionsInterpreterOverTypedObjectCombined(
    val objectGraph: ObjectGraphAccessorMutator,
    val customFunctions: FunctionLib? = null,
    /**
     * further types domains in which type references (e.g. in 'is', 'as') are looked up,
     * after the types domain of the objectGraph, e.g. the source domains of a model-to-model transform
     */
    val otherTypesDomains: List<TypesDomain> = emptyList(),
    /**
     * if given, told about each expression node as it is evaluated (a step of kind EXPRESSION), with its result;
     * null means no tracing
     */
    val traceListener: ExecutionTraceListener? = null
) {


    /**
     * true for an interpreter of a processor on the referring side of references (reference resolution, formatting), where '&p'
     * gives the reference of a 'ref' property and the value of any other property; else '&p' on a property not declared 'ref' gives \$nothing (EP35)
     */
    protected open val referenceOfOtherPropertyIsValue: Boolean = false

    /**
     * Q4 (David 26 Dec 2026): true if reading a non-nullable 'ref' property whose reference is not resolved fails the evaluation (as a failed 'as').
     * Only after reference resolution has finished (m2m transforms, a user's evaluations); false before or during it (the asm-transform,
     * the references and format processors on the referring side, completion), where the read gives \$nothing with no issue
     * (an unresolved reference is reported by the resolution itself).
     */
    open val unresolvedReferenceReadFails: Boolean get() = referenceOfOtherPropertyIsValue.not()

    private fun isNotReferenceProperty(obj: TypedObject, name: String): Boolean =
        false == objectGraph.findAllResolvedPropertyOrNull(obj.type, net.akehurst.language.types.api.PropertyName(name))?.isReference

    protected fun propertyAsReference(obj: TypedObject, name: String): TypedObject = when {
        referenceOfOtherPropertyIsValue && isNotReferenceProperty(obj, name) -> obj.getProperty(name)
        else -> objectGraph.getPropertyAsReference(obj, name)
    }

    private suspend fun propertyAsReferenceSuspend(obj: TypedObject, name: String): TypedObject = when {
        referenceOfOtherPropertyIsValue && isNotReferenceProperty(obj, name) -> obj.getPropertySuspend(name)
        else -> objectGraph.getPropertyAsReferenceSuspend(obj, name)
    }


    /**
     * EP49: when set, the type named in 'T()', 'as T', 'is T' and type arguments is looked up with it first
     * (e.g. by an asm-transform rule set, see findAsmTransformTypeOrNull), so that evaluation finds the type found when the expression was checked
     */
    var typeLookup: ((PossiblyQualifiedName) -> TypeDefinition?)? = null

    val issues get() = objectGraph.issues
    val locationMap: LocationMap get() = objectGraph.locationMap
    val typesDomain get() = objectGraph.typesDomain

    fun issueError(item: Any?, definition: LanguageIssueDefinition, message: String, data: Any? = null) {
        val location = item?.let { this.locationMap[item] }
        issues.error(location, definition, message, data = data)
    }

    fun issueErrorReturnNothing(item: Any?, definition: LanguageIssueDefinition, message: String, data: Any? = null): TypedObject {
        issueError(item, definition, message, data)
        return objectGraph.nothing()
    }

    /**
     * Called with each value given to a constructor argument of a created object ([createdOrExpression] is the CreateObjectExpression),
     * and with each value set by a property assignment block ([createdOrExpression] is the object).
     * Does nothing here; e.g. a model-to-model transform checks that a target object holds no source objects (D13).
     */
    protected open fun valueForCreatedObject(valueExpression: Expression, value: TypedObject, createdOrExpression: Any, propertyName: String) {}

    fun issueWarn(item: Any?, definition: LanguageIssueDefinition, message: String, data: Any? = null) {
        val location = item?.let { this.locationMap[item] }
        issues.warn(location, definition, message, data = data)
    }

    // the depth of nested evaluateExpression calls, issues are given their context when the outermost one ends
    private var _evaluationDepth = 0

    /** true if the last outermost evaluation failed (its ERROR is reported; its result is \$nothing), see [EvaluationFailure] */
    var lastEvaluationFailed: Boolean = false
        private set

    /** one error per failure: reading a failed value fails the evaluation without a new issue */
    private fun failIfFailedValue(value: TypedObject): TypedObject {
        if (value.self === EvaluationFailure) throw EvaluationFailedException("it reads a value whose evaluation failed")
        return value
    }

    /** as [failIfFailedValue] for 'children', which holds the values of all the children */
    private fun failIfHoldsFailedValue(name: String, value: TypedObject): TypedObject {
        if ("children" == name && (value.self as? Collection<*>)?.any { (it as? TypedObject)?.self === EvaluationFailure || it === EvaluationFailure } == true) {
            throw EvaluationFailedException("it reads a value whose evaluation failed")
        }
        return failIfFailedValue(value)
    }

    /**
     * Issues raised while evaluating [expression] (the outermost evaluation) that have no location get the location of 'self'
     * in the object graph (e.g. the element of the user's sentence), and each message quotes the expression. (issue #20, ER7)
     */
    private inline fun withIssueContext(evc: EvaluationContext, expression: Expression, eval: () -> TypedObject): TypedObject {
        _evaluationDepth++
        if (1 == _evaluationDepth) lastEvaluationFailed = false
        val before = if (1 == _evaluationDepth) issues.mark() else null
        // DP81a: with no catch point, a failure undoes the end writes made since the start of the evaluation
        val endWrites = if (1 == _evaluationDepth) objectGraph.beginEndWriteJournal() else null
        var failed = false
        try {
            return try {
                eval()
            } catch (failure: EvaluationFailedException) {
                failed = true
                // Q4: no catch point up to the outermost evaluation, so the evaluation fails; its ERROR is reported, the user of the interpreter carries on
                if (1 == _evaluationDepth) objectGraph.nothing().also { lastEvaluationFailed = true } else throw failure
            }
        } finally {
            if (null != endWrites) objectGraph.endEndWriteJournal(endWrites, failed)
            _evaluationDepth--
            if (null != before && issues.issuesRaisedSince(before).isNotEmpty()) {
                val loc = evc.self?.let { self -> locationMap[self.self] }
                val exprText = expression.asString().replace(Regex("\\s+"), " ").trim().let { if (it.length > 80) it.take(77) + "..." else it }
                issues.replaceIssuesRaisedSince(before) { iss ->
                    iss.copy(location = iss.location ?: loc, message = "${iss.message.trimEnd().removeSuffix(".")}, in the expression '$exprText'")
                }
            }
        }
    }

    /**
     * Q4 (David 25 Dec 2026): evaluates a value for a position whose static expected type is nullable if [expectedIsNullable] says so (a catch point):
     * a failure of the evaluation (e.g. a failed 'as', its ERROR is already reported) gives \$nothing there; otherwise the failure goes on outwards.
     * [expectedIsNullable] is only called when the evaluation fails.
     */
    private inline fun catchFailureIf(expectedIsNullable: () -> Boolean, eval: () -> TypedObject): TypedObject {
        // DP81a: a failure undoes the end writes made since this point
        val mark = objectGraph.beginEndWriteJournal()
        var failed = false
        try {
            return eval()
        } catch (failure: EvaluationFailedException) {
            failed = true
            return if (expectedIsNullable()) objectGraph.nothing() else throw failure
        } finally {
            objectGraph.endEndWriteJournal(mark, failed)
        }
    }

    /**
     * E1a (David 28 Dec 2026): the result of a call of a function defined in the expression language, '[body]' evaluated in [evc]
     * (which holds the arguments): a declared nullable result type ('fun f(..): T? = e') is a catch point, so a failure of the body
     * (its ERROR already reported) gives \$nothing; otherwise the failure goes on to the caller's catch point.
     */
    protected fun evaluateFunctionBody(evc: EvaluationContext, returnTypeReference: TypeReference?, body: Expression): TypedObject =
        catchFailureIf({ true == returnTypeReference?.isNullable }) {
            withExpectedTupleType(body, { returnTypeReference?.let { evaluateTypeReferenceOrNull(it, null) } }) { evaluateExpression(evc, body) }
        }

    /**
     * the tuple literals being evaluated for a position with a tuple type, and that type (C8c, David 28 Dec 2026):
     * a field of a tuple literal is a catch point when the expected tuple type gives it a nullable type, see [withExpectedTupleType]
     */
    private val _expectedTupleType = ArrayDeque<Pair<CreateTupleExpression, TupleTypeInstance>>()

    /** a tuple literal, possibly in parentheses, or null */
    private fun tupleLiteralOrNull(expression: Expression): CreateTupleExpression? = when (expression) {
        is CreateTupleExpression -> expression
        is GroupExpression -> tupleLiteralOrNull(expression.expression)
        else -> null
    }

    /**
     * evaluates [rhs] (by [eval]) for a position whose static type is [expected]: if [rhs] is a tuple literal and [expected] a tuple type,
     * the fields of the literal get their expected types from it (C8c); [expected] is only called for a tuple literal
     */
    private inline fun withExpectedTupleType(rhs: Expression, expected: () -> TypeInstance?, eval: () -> TypedObject): TypedObject {
        val tuple = tupleLiteralOrNull(rhs) ?: return eval()
        val tt = expected() as? TupleTypeInstance ?: return eval()
        _expectedTupleType.addLast(Pair(tuple, tt))
        try {
            return eval()
        } finally {
            _expectedTupleType.removeLast()
        }
    }

    /** raises the ERROR [definition] with [message] (and [hint], by default that of the definition) for [item] and fails the evaluation (Q4), see [catchFailureIf] */
    private fun failEvaluation(item: Any?, definition: LanguageIssueDefinition, message: String, hint: String? = definition.hint): Nothing {
        val location = item?.let { this.locationMap[item] }
        issues.error(location, definition.code, message, hint)
        throw EvaluationFailedException(message)
    }

    /**
     * the Real [value] given by the infix operator [op] (David 26 Dec 2026: a Real is always finite):
     * a result that is not finite (infinity or NaN) fails the evaluation (Q6), as division by zero when the divisor [rhsv] is zero, otherwise as overflow
     */
    private fun realResult(op: String, value: Double, rhsv: Double): TypedObject = when {
        value.isFinite() -> objectGraph.createPrimitiveValue(StdLibDefault.Real.qualifiedTypeName, value)
        ("/" == op || "%" == op) && 0.0 == rhsv -> failEvaluation(null, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO, "Division by zero in '$op'")
        else -> failEvaluation(null, ExpressionsIssues.EXP_124_REAL_NOT_FINITE, "The result of '$op' is not a finite Real")
    }

    /**
     * C9a (David 28 Dec 2026): the Integer [value] given by the operator [op], computed exactly; null (outside the 64-bit range of an Integer)
     * fails the evaluation (Q6), as Real overflow does
     */
    private fun integerResult(op: String, value: Long?): TypedObject = when (value) {
        null -> failEvaluation(null, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW, "The result of '$op' is outside the range of an Integer (64 bits)")
        else -> objectGraph.createPrimitiveValue(StdLibDefault.Integer.qualifiedTypeName, value)
    }

    /** true if the property [name] of [type] has a nullable type; a property that is not found counts as not nullable */
    private fun propertyIsNullable(type: TypeInstance, name: String): Boolean =
        type.allResolvedProperty.firstOrNull { it.name.value == name }?.typeInstance?.isNullable ?: false

    /**
     * true if the constructor argument [name] of a [typeDef] has a nullable type in each constructor that has a parameter of that name, else that of its property [name];
     * DP32.8 (David 28 Dec 2026): the type after the creation's type arguments [typeArgs] are put in ('Box<Integer?>(x := e)' with 'data Box<T>(val x: T)')
     */
    private fun constructorArgumentIsNullable(typeDef: TypeDefinition, name: String, typeArgs: List<TypeInstance> = emptyList()): Boolean {
        val constructors = when (typeDef) {
            is DataType -> typeDef.constructors
            is ValueType -> typeDef.constructors
            else -> emptyList()
        }
        val subst = typeArgumentMapOf(typeDef, typeArgs)
        val params = constructors.mapNotNull { c -> c.parameters.firstOrNull { it.name.value == name } }
        return when {
            params.isNotEmpty() -> params.all { it.typeInstance.withTypeArguments(subst).isNullable }
            else -> propertyIsNullable(typeDef.type(if (subst.isEmpty()) emptyList() else typeArgs.map { it.asTypeArgument }), name)
        }
    }

    /** DP32.8: this type with the type arguments [subst] put in for type parameters; itself if there are none */
    private fun TypeInstance.withTypeArguments(subst: Map<TypeParameter, TypeInstance>): TypeInstance = if (subst.isEmpty()) this else this.resolved(subst)

    /** DP32.8: the type parameters of [typeDef] given the type arguments [typeArgs] (empty if none are written or the numbers differ) */
    private fun typeArgumentMapOf(typeDef: TypeDefinition, typeArgs: List<TypeInstance>): Map<TypeParameter, TypeInstance> = when {
        typeArgs.isEmpty() || typeArgs.size != typeDef.typeParameters.size -> emptyMap()
        else -> typeDef.typeParameters.zip(typeArgs).toMap()
    }

    /**
     * the type of the constructor argument [name] of [typeDef] (in the first constructor that has a parameter of that name, else that of its property [name]), or null;
     * with the creation's type arguments [typeArgs] put in (DP32.8)
     */
    private fun constructorArgumentType(typeDef: TypeDefinition, name: String, typeArgs: List<TypeInstance> = emptyList()): TypeInstance? {
        val constructors = when (typeDef) {
            is DataType -> typeDef.constructors
            is ValueType -> typeDef.constructors
            else -> emptyList()
        }
        val subst = typeArgumentMapOf(typeDef, typeArgs)
        return constructors.firstNotNullOfOrNull { c -> c.parameters.firstOrNull { it.name.value == name } }?.typeInstance?.withTypeArguments(subst)
            ?: typeDef.type(if (subst.isEmpty()) emptyList() else typeArgs.map { it.asTypeArgument }).allResolvedProperty.firstOrNull { it.name.value == name }?.typeInstance
    }

    /** true if parameter [index] of method [methodName] of [obj] has a nullable type; not found counts as not nullable */
    private fun methodParameterIsNullable(obj: TypedObject, methodName: MethodName, index: Int): Boolean =
        obj.type.allResolvedMethod.firstOrNull { it.name == methodName }?.parameters?.getOrNull(index)?.typeInstance?.isNullable ?: false

    // --- issues per evaluation (A3, 22 Dec 2026) ---

    /**
     * An interpreter like this one over [objectGraph] (e.g. a front of this one's object graph, see [withIssues]).
     * A subclass that adds behaviour should override this to make an interpreter of its own class.
     */
    protected open fun forObjectGraph(objectGraph: ObjectGraphAccessorMutator): ExpressionsInterpreterOverTypedObjectCombined {
        val refIsValue = this.referenceOfOtherPropertyIsValue
        val unresolvedFails = this.unresolvedReferenceReadFails
        val copy = object : ExpressionsInterpreterOverTypedObjectCombined(objectGraph, customFunctions, otherTypesDomains, traceListener) {
            override val referenceOfOtherPropertyIsValue: Boolean = refIsValue
            override val unresolvedReferenceReadFails: Boolean = unresolvedFails
        }
        copy.typeLookup = this.typeLookup
        copy.errorsRaisedCount = this.errorsRaisedCount
        return copy
    }

    /**
     * FR2 (David 24 Dec 2026): if not null, how many ERRORs have been raised so far that an evaluation by this interpreter can raise,
     * given by a user that knows more holders than this interpreter's own, e.g. those of the accessors of other object graphs
     * whose objects are read (the m2m interpreter). Null counts the ERRORs of this interpreter's holder.
     */
    var errorsRaisedCount: (() -> Int)? = null

    private fun errorsRaised(): Int = errorsRaisedCount?.invoke() ?: issues.raisedCount(LanguageIssueKind.ERROR)

    /**
     * An interpreter like this one over a front of its object graph that reports to [issues] (A2, A3):
     * the issues it raises, and those of the reads it makes, go to [issues] only. Its per-call state (e.g. the depth of nested evaluations) is its own.
     */
    open fun withIssues(issues: IssueHolder): ExpressionsInterpreterOverTypedObjectCombined = forObjectGraph(objectGraph.withIssues(issues))

    /** [evc] with the values typed by this interpreter's object graph, or by another front of it, re-typed by [front], so that reads on them report to the front */
    private fun retypedFor(front: ObjectGraphAccessorMutator, evc: EvaluationContext): EvaluationContext =
        EvaluationContext.of(
            evc.namedValues.mapValues { (_, v) ->
                when {
                    v is TypedLambda -> v
                    v.accessor === front -> v
                    front.isFrontOfSameGraph(v.accessor) -> front.typedAs(v.self, v.type)
                    else -> v
                }
            },
            evc.parent?.let { retypedFor(front, it) }
        ).withKeptOf(evc)

    /** the value of [expression] and the issues raised by this evaluation, and only those (A3) */
    fun evaluateStrWithIssues(evc: EvaluationContext, expression: String): EvaluationResult =
        evaluateExpressionWithIssues(evc, parseExpression(expression))

    /** as [evaluateStrWithIssues], for an expression parsed once (e.g. evaluated on many objects) */
    fun evaluateExpressionWithIssues(evc: EvaluationContext, expression: Expression): EvaluationResult {
        val holder = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val call = withIssues(holder)
        val value = call.evaluateExpression(retypedFor(call.objectGraph, evc), expression)
        return EvaluationResult(value, holder)
    }

    /** as [evaluateStrWithIssues], suspending */
    suspend fun evaluateStrWithIssuesSuspend(evc: EvaluationContext, expression: String): EvaluationResult =
        evaluateExpressionWithIssuesSuspend(evc, parseExpression(expression))

    /** as [evaluateExpressionWithIssues], suspending */
    suspend fun evaluateExpressionWithIssuesSuspend(evc: EvaluationContext, expression: Expression): EvaluationResult {
        val holder = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val call = withIssues(holder)
        val value = call.evaluateExpressionSuspend(retypedFor(call.objectGraph, evc), expression)
        return EvaluationResult(value, holder)
    }

    private fun expressionStep(evc: EvaluationContext, expression: Expression) =
        TraceStep(TraceStepKind.EXPRESSION, expression, evc.self, evc.allVisibleNamedValues()) {
            expression.asString().replace(Regex("\\s+"), " ").trim()
        }

    private fun navigationPartStep(evc: EvaluationContext, from: TypedObject, part: NavigationPart) =
        TraceStep(TraceStepKind.EXPRESSION, part, from, evc.allVisibleNamedValues()) {
            part.asString().replace(Regex("\\s+"), " ").trim()
        }

    // --- Non-suspending API ---

    /**
     * if more than one value is to be passed in as an 'evaluation-context'
     * self can contain a 'tuple' of all the necessary named values
     */
    fun evaluateStr(evc: EvaluationContext, expression: String): TypedObject =
        this.evaluateExpression(evc, parseExpression(expression))

    /**
     * if more than one value is to be passed in as an 'evaluation-context'
     * self can contain a 'tuple' of all the necessary named values
     */
    open fun evaluateExpression(evc: EvaluationContext, expression: Expression): TypedObject = withIssueContext(evc, expression) {
        // the types do not change during an evaluation, so type lookups are cached (nested evaluations share the cache)
        objectGraph.withTypeCache {
            traceListener.traceStep({ expressionStep(evc, expression) }, { it }) { _ ->
                when (expression) {
                    is RootExpression -> this.evaluateRootExpression(evc, expression)
                    is LiteralExpression -> this.evaluateLiteralExpression(expression)
                    is CreateObjectExpression -> this.evaluateCreateObject(evc, expression)
                    is FunctionCall -> this.evaluateFunctionCall(evc, expression)
                    is CreateTupleExpression -> this.evaluateCreateTuple(evc, expression)
                    is OnExpression -> evaluateExpression(evc, expression.expression).also { self -> propertyAssignmentBlock(evc, self, expression.propertyAssignments, modifiesExisting = true) }
                    is NavigationExpression -> this.evaluateNavigation(evc, expression)
                    is LambdaExpression -> this.evaluateLambda(evc, expression)
                    is WithExpression -> this.evaluateWith(evc, expression)
                    is WhenExpression -> this.evaluateWhen(evc, expression)
                    is TernaryConditionExpression -> this.evaluateTernaryCondition(evc, expression)
                    is InfixExpression -> this.evaluateInfix(evc, expression)
                    is PrefixExpression -> this.evaluatePrefix(evc, expression)
                    is CastExpression -> this.evaluateCast(evc, expression)
                    is TypeTestExpression -> this.evaluateTypeTest(evc, expression)
                    is TypeLiteralExpression -> this.evaluateTypeLiteral(expression)
                    is GroupExpression -> this.evaluateGroup(evc, expression)
                    is StatementBlockExpression -> this.evaluateStatementBlockExpression(evc, expression)
                    else -> error("Subtype of Expression not handled in evaluateExpression '${expression::class.simpleName}'")
                }
            }
        }
    }

    /**
     * Only construct the object, do not execute the property assignment block.
     * Separation of construct and setProperties needed for M2m interpreter
     */
    fun constructObject(evc: EvaluationContext, expression: CreateObjectExpression): TypedObject =
        constructObjectInternal(evc, expression, { c, x -> evaluateExpression(c, x) }) { tn, args, targs -> objectGraph.createStructureValue(tn, args, targs) }

    /**
     * Execute a property assignment block for self.
     * Separation of construct and setProperties needed for M2m interpreter.
     * [modifiesExisting]: self was made before, by another rule of the run (an asm-transform modify rule or modify clause), see [propertyAssignmentBlockInternal]
     */
    fun propertyAssignmentBlock(evc: EvaluationContext, self: TypedObject, propertyAssignments: List<VariableAssignmentStatement>, modifiesExisting: Boolean = false) =
        propertyAssignmentBlockInternal(evc, self, propertyAssignments, modifiesExisting, { c, x -> evaluateExpression(c, x) }) { o, n, v -> o.setProperty(n, v) }

    protected open fun evaluateFunctionCall(evc: EvaluationContext, expression: FunctionCall): TypedObject =
        evaluateFunctionCallInternal(evc, expression, { c, x -> evaluateExpression(c, x) }) { f, a, r -> objectGraph.callFunction(f, a, r) }

    private fun evaluateRootExpression(evc: EvaluationContext, expression: RootExpression): TypedObject =
        evaluateRootExpressionInternal(evc, expression) { o, n, r -> if (r) propertyAsReference(o, n) else failIfHoldsFailedValue(n, o.getProperty(n)) }

    private fun evaluateNavigation(evc: EvaluationContext, expression: NavigationExpression): TypedObject =
        evaluateNavigationInternal(evc, expression, { c, x -> evaluateExpression(c, x) }, { o, n, r -> if (r) propertyAsReference(o, n) else failIfHoldsFailedValue(n, o.getProperty(n)) }) { o, n, a -> o.executeMethod(n, a) }

    private fun evaluateTernaryCondition(evc: EvaluationContext, expression: TernaryConditionExpression): TypedObject =
        evaluateTernaryConditionInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    private fun evaluateInfix(evc: EvaluationContext, expression: InfixExpression): TypedObject =
        evaluateInfixInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    private fun evaluatePrefix(evc: EvaluationContext, expression: PrefixExpression): TypedObject =
        evaluatePrefixOperator(expression.operator, evaluateExpression(evc, expression.expression))

    private fun evaluateWith(evc: EvaluationContext, expression: WithExpression): TypedObject =
        evaluateWithInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    private fun evaluateWhen(evc: EvaluationContext, expression: WhenExpression): TypedObject =
        evaluateWhenInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    // the body of the lambda is captured by createLambdaValue, so it cannot share an inline body
    private fun evaluateLambda(evc: EvaluationContext, expression: LambdaExpression): TypedObject {
        val lambda = objectGraph.createLambdaValue { it ->
            val newEvc = evc.childNoCopy(lambdaBindings(expression, it)) // a new map for each call, held by nothing else
            evaluateExpression(newEvc, expression.expression)
        }
        return lambda
    }

    private fun evaluateCast(evc: EvaluationContext, expression: CastExpression): TypedObject =
        evaluateCastInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    private fun evaluateTypeTest(evc: EvaluationContext, expression: TypeTestExpression): TypedObject =
        evaluateTypeTestInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    private fun evaluateGroup(evc: EvaluationContext, expression: GroupExpression): TypedObject =
        evaluateExpression(evc, expression.expression)

    private fun evaluateStatementBlockExpression(evc: EvaluationContext, expression: StatementBlockExpression): TypedObject =
        evaluateStatementBlockExpressionInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    private fun evaluateCreateTuple(evc: EvaluationContext, expression: CreateTupleExpression): TypedObject =
        evaluateCreateTupleInternal(evc, expression) { c, x -> evaluateExpression(c, x) }

    private fun evaluateCreateObject(evc: EvaluationContext, expression: CreateObjectExpression): TypedObject =
        constructObject(evc, expression).also { self ->
            propertyAssignmentBlock(evc, self, expression.propertyAssignments)
            // identity design v5.1 (E-New): the identity is computed when the constructor, initialisers and block have run
            if (objectGraph.isNothing(self).not()) objectGraph.objectConstructed(self.self)
        }

    // --- Suspending API ---

    /**
     * if more than one value is to be passed in as an 'evaluation-context'
     * self can contain a 'tuple' of all the necessary named values
     */
    suspend fun evaluateStrSuspend(evc: EvaluationContext, expression: String): TypedObject =
        this.evaluateExpressionSuspend(evc, parseExpression(expression))

    /**
     * if more than one value is to be passed in as an 'evaluation-context'
     * self can contain a 'tuple' of all the necessary named values
     */
    open suspend fun evaluateExpressionSuspend(evc: EvaluationContext, expression: Expression): TypedObject = withIssueContext(evc, expression) {
        // the types do not change during an evaluation, so type lookups are cached (nested evaluations share the cache)
        objectGraph.withTypeCache {
            traceListener.traceStep({ expressionStep(evc, expression) }, { it }) { _ ->
                when (expression) {
                    is RootExpression -> this.evaluateRootExpressionSuspend(evc, expression)
                    is LiteralExpression -> this.evaluateLiteralExpression(expression)
                    is CreateObjectExpression -> this.evaluateCreateObjectSuspend(evc, expression)
                    is FunctionCall -> this.evaluateFunctionCallSuspend(evc, expression)
                    is CreateTupleExpression -> this.evaluateCreateTupleSuspend(evc, expression)
                    is OnExpression -> evaluateExpressionSuspend(evc, expression.expression).also { self -> propertyAssignmentBlockSuspend(evc, self, expression.propertyAssignments, modifiesExisting = true) }
                    is NavigationExpression -> this.evaluateNavigationSuspend(evc, expression)
                    is LambdaExpression -> this.evaluateLambdaSuspend(evc, expression)
                    is WithExpression -> this.evaluateWithSuspend(evc, expression)
                    is WhenExpression -> this.evaluateWhenSuspend(evc, expression)
                    is TernaryConditionExpression -> this.evaluateTernaryConditionSuspend(evc, expression)
                    is InfixExpression -> this.evaluateInfixSuspend(evc, expression)
                    is PrefixExpression -> this.evaluatePrefixSuspend(evc, expression)
                    is CastExpression -> this.evaluateCastSuspend(evc, expression)
                    is TypeTestExpression -> this.evaluateTypeTestSuspend(evc, expression)
                    is TypeLiteralExpression -> this.evaluateTypeLiteral(expression)
                    is GroupExpression -> this.evaluateGroupSuspend(evc, expression)
                    is StatementBlockExpression -> this.evaluateStatementBlockExpressionSuspend(evc, expression)
                    else -> error("Subtype of Expression not handled in evaluateExpressionSuspend '${expression::class.simpleName}'")
                }
            }
        }
    }

    /**
     * Only construct the object, do not execute the property assignment block.
     * Separation of construct and setProperties needed for M2m interpreter
     */
    suspend fun constructObjectSuspend(evc: EvaluationContext, expression: CreateObjectExpression): TypedObject =
        constructObjectInternal(evc, expression, { c, x -> evaluateExpressionSuspend(c, x) }) { tn, args, targs -> objectGraph.createStructureValueSuspend(tn, args, targs) }

    /**
     * Execute a property assignment block for self.
     * Separation of construct and setProperties needed for M2m interpreter, see [propertyAssignmentBlock]
     */
    suspend fun propertyAssignmentBlockSuspend(evc: EvaluationContext, self: TypedObject, propertyAssignments: List<VariableAssignmentStatement>, modifiesExisting: Boolean = false) =
        propertyAssignmentBlockInternal(evc, self, propertyAssignments, modifiesExisting, { c, x -> evaluateExpressionSuspend(c, x) }) { o, n, v -> o.setPropertySuspend(n, v) }

    protected open suspend fun evaluateFunctionCallSuspend(evc: EvaluationContext, expression: FunctionCall): TypedObject =
        evaluateFunctionCallInternal(evc, expression, { c, x -> evaluateExpressionSuspend(c, x) }) { f, a, r -> objectGraph.callFunctionSuspend(f, a, r) }

    private suspend fun evaluateRootExpressionSuspend(evc: EvaluationContext, expression: RootExpression): TypedObject =
        evaluateRootExpressionInternal(evc, expression) { o, n, r -> if (r) propertyAsReferenceSuspend(o, n) else o.getPropertySuspend(n) }

    private suspend fun evaluateNavigationSuspend(evc: EvaluationContext, expression: NavigationExpression): TypedObject =
        evaluateNavigationInternal(evc, expression, { c, x -> evaluateExpressionSuspend(c, x) }, { o, n, r -> if (r) propertyAsReferenceSuspend(o, n) else o.getPropertySuspend(n) }) { o, n, a -> o.executeMethodSuspend(n, a) }

    private suspend fun evaluateTernaryConditionSuspend(evc: EvaluationContext, expression: TernaryConditionExpression): TypedObject =
        evaluateTernaryConditionInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    private suspend fun evaluateInfixSuspend(evc: EvaluationContext, expression: InfixExpression): TypedObject =
        evaluateInfixInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    private suspend fun evaluatePrefixSuspend(evc: EvaluationContext, expression: PrefixExpression): TypedObject =
        evaluatePrefixOperator(expression.operator, evaluateExpressionSuspend(evc, expression.expression))

    private suspend fun evaluateWithSuspend(evc: EvaluationContext, expression: WithExpression): TypedObject =
        evaluateWithInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    private suspend fun evaluateWhenSuspend(evc: EvaluationContext, expression: WhenExpression): TypedObject =
        evaluateWhenInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    // the body of the lambda is captured by createLambdaValueSuspend, so it cannot share an inline body
    private suspend fun evaluateLambdaSuspend(evc: EvaluationContext, expression: LambdaExpression): TypedObject {
        val lambda = objectGraph.createLambdaValueSuspend { it ->
            val newEvc = evc.childNoCopy(lambdaBindings(expression, it)) // a new map for each call, held by nothing else
            evaluateExpressionSuspend(newEvc, expression.expression)
        }
        return lambda
    }

    private suspend fun evaluateCastSuspend(evc: EvaluationContext, expression: CastExpression): TypedObject =
        evaluateCastInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    private suspend fun evaluateTypeTestSuspend(evc: EvaluationContext, expression: TypeTestExpression): TypedObject =
        evaluateTypeTestInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    private suspend fun evaluateGroupSuspend(evc: EvaluationContext, expression: GroupExpression): TypedObject =
        evaluateExpressionSuspend(evc, expression.expression)

    private suspend fun evaluateStatementBlockExpressionSuspend(evc: EvaluationContext, expression: StatementBlockExpression): TypedObject =
        evaluateStatementBlockExpressionInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    private suspend fun evaluateCreateTupleSuspend(evc: EvaluationContext, expression: CreateTupleExpression): TypedObject =
        evaluateCreateTupleInternal(evc, expression) { c, x -> evaluateExpressionSuspend(c, x) }

    private suspend fun evaluateCreateObjectSuspend(evc: EvaluationContext, expression: CreateObjectExpression): TypedObject =
        constructObjectSuspend(evc, expression).also { self ->
            propertyAssignmentBlockSuspend(evc, self, expression.propertyAssignments)
            // identity design v5.1 (E-New): the identity is computed when the constructor, initialisers and block have run
            if (objectGraph.isNothing(self).not()) objectGraph.objectConstructed(self.self)
        }

    // --- Shared, not dependent on suspend ---

    private fun parseExpression(expression: String): Expression {
        val result = Agl.registry.agl.expressions.processor!!.process(expression)
        check(result.allIssues.errors.isEmpty()) { result.allIssues.toString() }
        return result.asm!!
    }

    private fun evaluateLiteralExpression(expression: LiteralExpression): TypedObject =
        objectGraph.createPrimitiveValue(expression.qualifiedTypeName, expression.value)

    fun evaluateTypeReference(typeReference: TypeReference): TypeInstance = evaluateTypeReference(typeReference, null)

    /**
     * Looks up the type in 'preferredTypesDomain' (if given), then in the types domain of the objectGraph, then in 'otherTypesDomains'.
     * For 'is' and 'as' the preferred one is the types domain of the object tested or cast.
     */
    fun evaluateTypeReference(typeReference: TypeReference, preferredTypesDomain: TypesDomain?): TypeInstance = when (typeReference) {
        // union types design (David 26 Dec 2026): the normalised union of the alternatives
        is UnionTypeReference -> unionTypeOf(typeReference, typeReference.alternatives.map { evaluateTypeReference(it, preferredTypesDomain) })
        is NamedTypeReference -> boundTypeParameterOrNull(typeReference) ?: run {
            val domains = (listOfNotNull(preferredTypesDomain, typesDomain) + otherTypesDomains).distinct()
            val decl = typeLookup?.invoke(typeReference.typeName)
                ?: domains.firstNotNullOfOrNull { it.findFirstDefinitionByPossiblyQualifiedNameOrNull(typeReference.typeName) }
            when (decl) {
                null -> {
                    // EC3: an issue, not an exception; evaluation goes on with 'Any'
                    issueError(typeReference, ExpressionsIssues.EXP_004_TYPE_NOT_FOUND, "Type not found ${typeReference.typeName.value}, using 'Any'")
                    StdLibDefault.AnyType.resolvedDefinition.type(emptyList(), typeReference.isNullable)
                }

                else -> {
                    val targs = typeReference.typeArguments.map { evaluateTypeReference(it, preferredTypesDomain).asTypeArgument }
                    decl.type(targs, typeReference.isNullable)
                }
            }
        }

        // DP43a: a tuple type written with its fields
        is TupleTypeReference -> StdLibDefault.TupleType.typeTuple(
            typeReference.field.map { f -> TypeArgumentNamedSimple(PropertyName(f.name), evaluateTypeReference(f.typeRef, preferredTypesDomain), f.characteristics) },
            typeReference.isNullable
        )

        else -> error("Unsupported TypeReference ${typeReference::class.simpleName}")
    }

    /**
     * U3 (expressions-core 'Defaults'): while a default is evaluated, the type parameters of the declaration that gives it stand for the
     * type arguments of the creation; innermost binding only, as a default sees only its own declaration's type parameters
     */
    private val _typeParameterBinding = ArrayDeque<Map<String, TypeInstance>>()

    private inline fun <R> withTypeParameterBinding(binding: Map<TypeParameter, TypeInstance>, body: () -> R): R {
        _typeParameterBinding.addLast(binding.entries.associate { (tp, ti) -> Pair(tp.name.value, ti) })
        try {
            return body()
        } finally {
            _typeParameterBinding.removeLast()
        }
    }

    /** the type argument bound to the type parameter named by [typeReference] (a simple name with no type arguments), or null */
    private fun boundTypeParameterOrNull(typeReference: NamedTypeReference): TypeInstance? {
        val binding = _typeParameterBinding.lastOrNull() ?: return null
        if (typeReference.typeArguments.isNotEmpty()) return null
        val bound = binding[typeReference.typeName.value] ?: return null
        return if (typeReference.isNullable) bound.nullable() else bound
    }

    /** the parsed default values of parameters, by their text */
    private val _parsedDefaults = mutableMapOf<String, Expression>()

    private fun parsedDefault(default: String): Expression = _parsedDefaults.getOrPut(default) { parseExpression(default) }

    /** the normalised union of [alternatives] (the types of the alternatives of [typeReference]), nullable if [typeReference] is */
    private fun unionTypeOf(typeReference: UnionTypeReference, alternatives: List<TypeInstance>): TypeInstance {
        val ns = alternatives.firstOrNull()?.namespace ?: StdLibDefault.AnyType.namespace
        val u = UnionTypes.unionOf(ns, alternatives)
        return if (typeReference.isNullable) u.nullable() else u
    }

    /** as [evaluateTypeReference], but null if the type (or a type argument) is not found */
    protected fun evaluateTypeReferenceOrNull(typeReference: TypeReference, preferredTypesDomain: TypesDomain?): TypeInstance? = when (typeReference) {
        is UnionTypeReference -> unionTypeOf(typeReference, typeReference.alternatives.map { evaluateTypeReferenceOrNull(it, preferredTypesDomain) ?: return null })
        is NamedTypeReference -> boundTypeParameterOrNull(typeReference) ?: run {
            val domains = (listOfNotNull(preferredTypesDomain, typesDomain) + otherTypesDomains).distinct()
            val decl = typeLookup?.invoke(typeReference.typeName)
                ?: domains.firstNotNullOfOrNull { it.findFirstDefinitionByPossiblyQualifiedNameOrNull(typeReference.typeName) }
                ?: return null
            val targs = typeReference.typeArguments.map { evaluateTypeReferenceOrNull(it, preferredTypesDomain)?.asTypeArgument ?: return null }
            decl.type(targs, typeReference.isNullable)
        }

        is TupleTypeReference -> StdLibDefault.TupleType.typeTuple(
            typeReference.field.map { f -> TypeArgumentNamedSimple(PropertyName(f.name), evaluateTypeReferenceOrNull(f.typeRef, preferredTypesDomain) ?: return null, f.characteristics) },
            typeReference.isNullable
        )

        else -> null
    }

    /** qualified name with the type arguments, e.g. 'std.List<std.Any>' */
    private fun qualifiedSignature(t: TypeInstance): String = t.qualifiedTypeName.value + when {
        t.typeArguments.isEmpty() -> ""
        else -> t.typeArguments.joinToString(prefix = "<", postfix = ">") { qualifiedSignature(it.type) }
    } + if (t.isNullable) "?" else ""

    /**
     * NC6 (a), EP56: true if the value 'obj' conforms to 'tgtType', looking into the value where its run-time type does not say
     * what its type arguments are (e.g. a List or Map created as List<Any> / Map<Any, Any>):
     * the type (without arguments) of 'obj' must conform to that of 'tgtType', then for the type arguments of 'tgtType'
     * - Pair<F, S>: 'first' conforms to F and 'second' to S,
     * - ListSeparated<E, I, S>: each item conforms to I, each separator to S, each element to E,
     * - Map<K, V>: each entry (a Pair<K, V>) conforms,
     * - any other collection C<T>: each element conforms to T,
     * recursively; \$nothing conforms only to a nullable type. A value whose run-time type already conforms is not looked into.
     */
    private fun valueConformsTo(obj: TypedObject, tgtType: TypeInstance): Boolean {
        if (objectGraph.isNothing(obj)) return tgtType.isNullable
        if (obj.type.conformsTo(tgtType)) return true
        val tgtDecl = tgtType.resolvedDefinitionOrNull ?: return false
        // a value of a union type is a value of one of its alternatives
        if (tgtDecl is UnionType) return tgtDecl.alternatives.any { valueConformsTo(obj, it) }
        val objDecl = obj.type.resolvedDefinitionOrNull ?: return false
        if (tgtDecl is TupleType) {
            // V-Tuple (Part I): the same fields, each field's value typed by the field's type (a field marked 'ref' must be marked in the value too)
            if (objDecl !is TupleType) return false
            val tgtArgs = (tgtType as? TupleTypeInstance)?.typeArguments ?: return false
            val objArgs = (obj.type as? TupleTypeInstance)?.typeArguments ?: return false
            if (objArgs.map { it.name }.toSet() != tgtArgs.map { it.name }.toSet()) return false
            return tgtArgs.all { ta ->
                when {
                    ta.isReference -> objArgs.first { it.name == ta.name }.let { it.isReference && it.type.conformsTo(ta.type) }
                    else -> valueConformsTo(obj.getProperty(ta.name.value), ta.type)
                }
            }
        }
        if (objDecl.conformsTo(tgtDecl).not()) return false
        val tArgs = tgtType.typeArguments.map { it.type }
        if (tArgs.isEmpty()) return true
        fun allElements(coll: TypedObject, elementType: TypeInstance): Boolean {
            var all = true
            coll.forEachIndexed { _, el -> if (all) all = valueConformsTo(el, elementType) }
            return all
        }
        return when {
            tgtDecl == StdLibDefault.Pair && 2 == tArgs.size ->
                valueConformsTo(obj.getProperty("first"), tArgs[0]) && valueConformsTo(obj.getProperty("second"), tArgs[1])

            tgtDecl == StdLibDefault.ListSeparated && 3 == tArgs.size ->
                allElements(obj.getProperty("items"), tArgs[1]) && allElements(obj.getProperty("separators"), tArgs[2]) && allElements(obj, tArgs[0])

            tgtDecl == StdLibDefault.Map && 2 == tArgs.size ->
                allElements(obj, StdLibDefault.Pair.type(listOf(tArgs[0].asTypeArgument, tArgs[1].asTypeArgument)))

            tgtDecl is CollectionType && 1 == tArgs.size -> allElements(obj, tArgs[0])
            // David 30 Dec 2026: an object whose run-time type does not say its type arguments (a Kotlin object, e.g. a std Ambiguity) fits when
            // each stored property whose declared type uses a type parameter holds a value that fits that type under the arguments of 'tgtType'
            obj.type.typeArguments.isEmpty() && objDecl == tgtDecl && objDecl is StructuredType ->
                resolvedPropertiesOf(tgtType).values
                    .filter { it.isDerived.not() && isFullyResolved(it.original.typeInstance).not() }
                    .all { valueConformsTo(obj.getProperty(it.name.value), it.typeInstance) }

            else -> false
        }
    }

    private fun castListElement(obj: TypedObject, elem: TypedObject): TypedObject {
        val listElementType = obj.type.typeArguments.getOrNull(0)?.type
            ?: StdLibDefault.AnyType
        return when {
            objectGraph.nothing() == elem -> objectGraph.nothing()
            else -> {
                val elemType = typesDomain.findTypeByQualifiedNameOrNull(elem.type.qualifiedTypeName)?.type(elem.type.typeArguments)
                when {
                    null == elemType -> {
                        issues.error(null, ExpressionsIssues.EXP_107_ELEMENT_TYPE_NOT_FOUND, "Cannot find type '${elem.type.qualifiedTypeName}' of List element '$elem'")
                        objectGraph.cast(elem, listElementType)
                    }

                    elemType.resolvedDefinition is TupleType -> objectGraph.cast(elem, elemType)
                    elemType.conformsTo(listElementType) -> objectGraph.cast(elem, elemType)
                    else -> {
                        issues.error(
                            null, ExpressionsIssues.EXP_108_LIST_ELEMENT_TYPE,
                            "List element '$elem' of type '${elem.type.qualifiedTypeName}' does not conform to the expected List element type of '${listElementType}'"
                        )
                        objectGraph.cast(elem, elemType)
                    }
                }
            }
        }
    }

    private fun castMapElement(elem: TypedObject, valueType: TypeInstance): TypedObject {
        return when {
            objectGraph.nothing() == elem -> objectGraph.nothing()
            else -> {
                val elemType = typesDomain.findTypeByQualifiedNameOrNull(elem.type.qualifiedTypeName)?.type(elem.type.typeArguments)
                when {
                    null == elemType -> {
                        issues.error(null, ExpressionsIssues.EXP_107_ELEMENT_TYPE_NOT_FOUND, "Cannot find type '${elem.type.qualifiedTypeName}' of Map element '$elem'")
                        objectGraph.cast(elem, valueType)
                    }

                    elemType.resolvedDefinition is TupleType -> objectGraph.cast(elem, elemType)
                    elemType.conformsTo(valueType) -> objectGraph.cast(elem, elemType)
                    else -> {
                        issues.warn(
                            null, ExpressionsIssues.EXP_109_MAP_VALUE_TYPE,
                            "Map element '$elem' does not conform to the expected Map element value type of '${valueType}', using '$elemType'."
                        )
                        objectGraph.cast(elem, elemType)
                    }
                }
            }
        }
    }

    /**
     * Collection + Collection (A23, B17, David 28 Dec 2026): the elements of lhs then those of rhs, as a collection of the kind of lhs:
     * an OrderedSet or a Set keeps the distinct elements (by agl value equality, C10a), a Bag or a List (also for a ListSeparated) all of them.
     * Elements are kept as they are (each keeps its own type and accessor-mutator).
     */
    private fun collectionPlus(lhs: TypedObject, rhs: TypedObject): TypedObject {
        val elements = mutableListOf<TypedObject>()
        lhs.forEachIndexed { _, el -> elements.add(el) }
        rhs.forEachIndexed { _, el -> elements.add(el) }
        val lhsElType = lhs.type.typeArguments.getOrNull(0)?.type
        val rhsElType = rhs.type.typeArguments.getOrNull(0)?.type
        val elType = when {
            null != lhsElType && lhsElType == rhsElType -> lhsElType
            else -> StdLibDefault.AnyType
        }
        val colType = when (lhs.type.resolvedDefinition) {
            StdLibDefault.OrderedSet -> StdLibDefault.OrderedSet
            StdLibDefault.Bag -> StdLibDefault.Bag
            else -> when {
                lhs.type.resolvedDefinition.conformsTo(StdLibDefault.Set) -> StdLibDefault.Set
                else -> StdLibDefault.List
            }
        }
        return objectGraph.createCollection(colType.type(listOf(elType.asTypeArgument)), elements)
    }

    private fun isNumberZero(v: TypedObject): Boolean = isNumber(v) && 0.0 == (objectGraph.untyped(v) as Number).toDouble()
    private fun isNumberOneOrMinusOne(v: TypedObject): Boolean = isNumber(v) && (objectGraph.untyped(v) as Number).toDouble().let { 1.0 == it || -1.0 == it }

    /** A30: Integer or Real for a static operand type Integer(?) or Real(?), else null (Nothing, or not known: the operand could have had any value) */
    private fun numberKindOf(t: TypeInstance?): TypeInstance? = when {
        null == t || StdLibDefault.NothingType == t || null == t.resolvedDefinitionOrNull -> null
        t.notNullable().conformsTo(StdLibDefault.Integer) -> StdLibDefault.Integer
        t.notNullable().conformsTo(StdLibDefault.Real) -> StdLibDefault.Real
        else -> null
    }

    /**
     * A30: the zero of the result for an absent operand of number kind [kind] with the number [other]: Integer 0 for two Integers; otherwise \$nothing,
     * because the result would not be the same value for every value the operand could have had: with a Real in it, 0.0 and -0.0 differ as values
     * (Q31, David 2 January 2027: an absent Real? operand gives \$nothing, also in 'x * 0'); \$nothing also if [kind] is not known
     */
    private fun zeroFor(kind: TypeInstance?, other: TypedObject): TypedObject = when {
        StdLibDefault.Integer == kind && other.type.conformsTo(StdLibDefault.Integer) -> objectGraph.createPrimitiveValue(StdLibDefault.Integer.qualifiedTypeName, 0L)
        else -> objectGraph.nothing()
    }

    private fun isNumber(v: TypedObject): Boolean = v.type.conformsTo(StdLibDefault.Integer) || v.type.conformsTo(StdLibDefault.Real)

    private fun isBooleanOrNothing(v: TypedObject): Boolean = objectGraph.isNothing(v) || v.type.conformsTo(StdLibDefault.Boolean)

    /**
     * '==' (A8, A19, C10a; B25-E 6b-f, David 28 Dec 2026): the one agl equality [AglValueEquality], on the runtime types of the values
     * (never the static type after a cast, so '(a as Super) == a' for the same object): values by value, `value` objects by their properties,
     * `data` objects with `idn` properties by their `idn` values, other objects only to themselves.
     */
    private fun valuesEqual(lhs: TypedObject, rhs: TypedObject): Boolean = AglValueEquality.equal(lhs, rhs)

    /**
     * EP46: 'not' on a Boolean, '-' on an Integer or Real.
     * $nothing gives $nothing (EP4/EP7: 'not $nothing' is unknown); any other type is an ERROR and gives $nothing (EP12).
     */
    private fun evaluatePrefixOperator(op: String, value: TypedObject): TypedObject = when {
        objectGraph.isNothing(value) -> objectGraph.nothing()
        PrefixExpressionDefault.NOT == op && value.type.conformsTo(StdLibDefault.Boolean) ->
            objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, (objectGraph.untyped(value) as Boolean).not())

        PrefixExpressionDefault.MINUS == op && value.type.conformsTo(StdLibDefault.Integer) ->
            integerResult("-", AglIntegerArithmetic.negate(objectGraph.untyped(value) as Long))

        PrefixExpressionDefault.MINUS == op && value.type.conformsTo(StdLibDefault.Real) ->
            objectGraph.createPrimitiveValue(StdLibDefault.Real.qualifiedTypeName, -(objectGraph.untyped(value) as Double))

        else -> {
            issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for type '${value.type.qualifiedTypeName}'")
            objectGraph.nothing()
        }
    }

    //TODO: add operator functions to StdLib
    private fun evaluateInfixOperator(lhs: TypedObject, op: String, rhs: TypedObject, staticTypes: Pair<TypeInstance, TypeInstance>? = null): TypedObject = when (op) {
        // logical
        "and" -> when {
            // both nothing -> nothing
            objectGraph.isNothing(lhs) && objectGraph.isNothing(rhs) -> objectGraph.nothing()
            // either false -> false
            lhs.type.conformsTo(StdLibDefault.Boolean) && (objectGraph.valueOf(lhs) as Boolean).not() -> lhs
            rhs.type.conformsTo(StdLibDefault.Boolean) && (objectGraph.valueOf(rhs) as Boolean).not() -> rhs
            // both boolean -> lhs && rhs
            lhs.type.conformsTo(StdLibDefault.Boolean) && rhs.type.conformsTo(StdLibDefault.Boolean) -> {
                val lhsv = objectGraph.valueOf(lhs) as Boolean
                val rhsv = objectGraph.valueOf(rhs) as Boolean
                objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, lhsv && rhsv)
            }

            // three-valued (EP4): $nothing is unknown, so true and $nothing -> $nothing
            isBooleanOrNothing(lhs) && isBooleanOrNothing(rhs) -> objectGraph.nothing()

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        "or" -> when {
            // both nothing -> nothing
            objectGraph.isNothing(lhs) && objectGraph.isNothing(rhs) -> objectGraph.nothing()
            // either true -> true
            lhs.type.conformsTo(StdLibDefault.Boolean) && (objectGraph.valueOf(lhs) as Boolean) -> lhs
            rhs.type.conformsTo(StdLibDefault.Boolean) && (objectGraph.valueOf(rhs) as Boolean) -> rhs
            // both boolean -> lhs || rhs
            lhs.type.conformsTo(StdLibDefault.Boolean) && rhs.type.conformsTo(StdLibDefault.Boolean) -> {
                val lhsv = objectGraph.valueOf(lhs) as Boolean
                val rhsv = objectGraph.valueOf(rhs) as Boolean
                objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, lhsv || rhsv)
            }

            // three-valued (EP4): $nothing is unknown, so false or $nothing -> $nothing
            isBooleanOrNothing(lhs) && isBooleanOrNothing(rhs) -> objectGraph.nothing()

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        "xor" -> when {
            // both nothing -> nothing
            objectGraph.isNothing(lhs) && objectGraph.isNothing(rhs) -> objectGraph.nothing()
            // both boolean -> lhs xor rhs
            lhs.type.conformsTo(StdLibDefault.Boolean) && rhs.type.conformsTo(StdLibDefault.Boolean) -> {
                val lhsv = objectGraph.valueOf(lhs) as Boolean
                val rhsv = objectGraph.valueOf(rhs) as Boolean
                objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, lhsv xor rhsv)
            }

            // three-valued (EP4): $nothing is unknown, so x xor $nothing -> $nothing
            isBooleanOrNothing(lhs) && isBooleanOrNothing(rhs) -> objectGraph.nothing()

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        // comparison
        "==" -> objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, valuesEqual(lhs, rhs))
        "!=" -> objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, valuesEqual(lhs, rhs).not())

        // EP7: an absent operand gives a result only if it is the same for every value the operand could have
        "<", "<=", ">", ">=" -> when {
            objectGraph.isNothing(lhs) || objectGraph.isNothing(rhs) -> objectGraph.nothing()
            else -> evaluateComparisonOperator(objectGraph, lhs, op, rhs)
        }

        // arithmetic
        "/" -> when {
            objectGraph.isNothing(lhs) || objectGraph.isNothing(rhs) -> objectGraph.nothing() // EP7
            lhs.type.conformsTo(StdLibDefault.Integer) && rhs.type.conformsTo(StdLibDefault.Integer) -> {
                val lhsv = objectGraph.valueOf(lhs) as Long
                val rhsv = objectGraph.valueOf(rhs) as Long
                when (rhsv) {
                    // Q6 (David 25 Dec 2026): a partial operation outside its domain fails the evaluation, as a failed 'as' (Q4)
                    0L -> failEvaluation(null, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO, "Division by zero in '/'")

                    else -> integerResult("/", AglIntegerArithmetic.divide(lhsv, rhsv))
                }
            }

            // EP6: an Integer is promoted to Real
            isNumber(lhs) && isNumber(rhs) -> {
                val lhsv = (objectGraph.untyped(lhs) as Number).toDouble()
                val rhsv = (objectGraph.untyped(rhs) as Number).toDouble()
                realResult("/", lhsv / rhsv, rhsv)
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        "*" -> when {
            // EP7, A30 (David 28 Dec 2026): 0 * x is 0 for every Integer x, so an absent operand gives 0 when its static type is Integer? and the
            // other is an Integer 0; with a Real the result could be 0.0 or -0.0 (Q31), and without a static type it could be anything: \$nothing
            objectGraph.isNothing(lhs) && isNumberZero(rhs) -> zeroFor(numberKindOf(staticTypes?.first), rhs)
            objectGraph.isNothing(rhs) && isNumberZero(lhs) -> zeroFor(numberKindOf(staticTypes?.second), lhs)
            objectGraph.isNothing(lhs) || objectGraph.isNothing(rhs) -> objectGraph.nothing()
            lhs.type.conformsTo(StdLibDefault.Integer) && rhs.type.conformsTo(StdLibDefault.Integer) -> {
                val lhsv = objectGraph.untyped(lhs) as Long
                val rhsv = objectGraph.untyped(rhs) as Long
                integerResult("*", AglIntegerArithmetic.multiply(lhsv, rhsv))
            }

            // EP6: an Integer is promoted to Real
            isNumber(lhs) && isNumber(rhs) -> {
                val lhsv = (objectGraph.untyped(lhs) as Number).toDouble()
                val rhsv = (objectGraph.untyped(rhs) as Number).toDouble()
                realResult("*", lhsv * rhsv, rhsv)
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        "%" -> when {
            // EP7, A30 (David 28 Dec 2026): x % 1 and x % -1 are 0 for every Integer x, but not for every Real x (2.5 % 1 is 0.5),
            // so an absent left operand gives 0 only when its static type is Integer?
            objectGraph.isNothing(lhs) && isNumberOneOrMinusOne(rhs) && StdLibDefault.Integer == numberKindOf(staticTypes?.first) -> zeroFor(StdLibDefault.Integer, rhs)
            objectGraph.isNothing(lhs) || objectGraph.isNothing(rhs) -> objectGraph.nothing()
            lhs.type.conformsTo(StdLibDefault.Integer) && rhs.type.conformsTo(StdLibDefault.Integer) -> {
                val lhsv = objectGraph.untyped(lhs) as Long
                val rhsv = objectGraph.untyped(rhs) as Long
                when (rhsv) {
                    // Q6 (David 25 Dec 2026): a partial operation outside its domain fails the evaluation, as a failed 'as' (Q4)
                    0L -> failEvaluation(null, ExpressionsIssues.EXP_102_DIVISION_BY_ZERO, "Division by zero in '%'")

                    else -> objectGraph.createPrimitiveValue(StdLibDefault.Integer.qualifiedTypeName, lhsv % rhsv)
                }
            }

            // EP6: an Integer is promoted to Real
            isNumber(lhs) && isNumber(rhs) -> {
                val lhsv = (objectGraph.untyped(lhs) as Number).toDouble()
                val rhsv = (objectGraph.untyped(rhs) as Number).toDouble()
                realResult("%", lhsv % rhsv, rhsv)
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        "+" -> when {
            objectGraph.isNothing(lhs) || objectGraph.isNothing(rhs) -> objectGraph.nothing() // EP7
            lhs.type.resolvedDefinition.conformsTo(StdLibDefault.Collection) && rhs.type.resolvedDefinition.conformsTo(StdLibDefault.Collection) -> collectionPlus(lhs, rhs)
            lhs.type.conformsTo(StdLibDefault.String) -> when {
                rhs.type.conformsTo(StdLibDefault.String) -> {
                    val lhsv = objectGraph.untyped(lhs) as String
                    val rhsv = objectGraph.untyped(rhs) as String
                    objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, lhsv + rhsv)
                }

                else -> {
                    val lhsv = objectGraph.untyped(lhs) as String
                    val rhsv = objectGraph.untyped(rhs).let { v ->
                        // BT1: a Kotlin enum constant is its literal
                        val td = rhs.type.resolvedDefinition
                        when {
                            v is Enum<*> && td is EnumType -> td.literalOfImplementationName(v.name)
                            v is AsmEnumLiteral -> v.literal // EP61
                            else -> v.toString()
                        }
                    }
                    objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, lhsv + rhsv)
                }
            }

            lhs.type.conformsTo(StdLibDefault.Integer) && rhs.type.conformsTo(StdLibDefault.Integer) -> {
                val lhsv = objectGraph.untyped(lhs) as Long
                val rhsv = objectGraph.untyped(rhs) as Long
                integerResult("+", AglIntegerArithmetic.add(lhsv, rhsv))
            }

            // EP6: an Integer is promoted to Real
            isNumber(lhs) && isNumber(rhs) -> {
                val lhsv = (objectGraph.untyped(lhs) as Number).toDouble()
                val rhsv = (objectGraph.untyped(rhs) as Number).toDouble()
                realResult("+", lhsv + rhsv, rhsv)
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        "-" -> when {
            objectGraph.isNothing(lhs) || objectGraph.isNothing(rhs) -> objectGraph.nothing() // EP7
            // EP10: a - b is the String x with x + b == a (b removed from the end of a), $nothing if b is not a suffix of a
            lhs.type.conformsTo(StdLibDefault.String) && rhs.type.conformsTo(StdLibDefault.String) -> {
                val lhsv = objectGraph.untyped(lhs) as String
                val rhsv = objectGraph.untyped(rhs) as String
                when {
                    lhsv.endsWith(rhsv) -> objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, lhsv.substring(0, lhsv.length - rhsv.length))
                    else -> {
                        issues.warn(null, ExpressionsIssues.EXP_111_NOT_A_SUFFIX, "'$rhsv' is not a suffix of '$lhsv'") // EP12: out of domain
                        objectGraph.nothing()
                    }
                }
            }

            lhs.type.conformsTo(StdLibDefault.Integer) && rhs.type.conformsTo(StdLibDefault.Integer) -> {
                val lhsv = objectGraph.untyped(lhs) as Long
                val rhsv = objectGraph.untyped(rhs) as Long
                integerResult("-", AglIntegerArithmetic.subtract(lhsv, rhsv))
            }

            // EP6: an Integer is promoted to Real
            isNumber(lhs) && isNumber(rhs) -> {
                val lhsv = (objectGraph.untyped(lhs) as Number).toDouble()
                val rhsv = (objectGraph.untyped(rhs) as Number).toDouble()
                realResult("-", lhsv - rhsv, rhsv)
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
                objectGraph.nothing()
            }
        }

        else -> {
            issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
            objectGraph.nothing()
        }
    }

    // --- Internal, shared by both APIs ---

    private inline fun evaluateRootExpressionInternal(
        evc: EvaluationContext,
        expression: RootExpression,
        getProperty: (obj: TypedObject, name: String, asReference: Boolean) -> TypedObject
    ): TypedObject {
        return when {
            expression.isNothing -> objectGraph.nothing()
            expression.isSelf -> {
                //_issues.error(null, null, "evaluation of 'self' only works if self is a String, got an object of type '${self::class.simpleName}'")
                // EC3: an issue, not an exception
                evc.self
                    ?: issueErrorReturnNothing(expression, ExpressionsIssues.EXP_112_NO_SELF, "No '\$self' value is defined")
            }

            expression.name.startsWith("\$") -> {
                // special value: the name must exist as a property of the self which must be a tuple
                val name = expression.name
                evc.getOrInParent(name)
                    ?: evc.self?.let { evaluatePropertyNameInternal(it, PropertyName(name), expression.asReference, getProperty) }
                    ?: issueErrorReturnNothing(expression, ExpressionsIssues.EXP_113_NO_SPECIAL_VALUE, $$"Evaluation Context does not contain special value '$$name' and there is no '$self' object with that property name") // EC3
            }

            else -> evc.getOrInParent(expression.name)
                // E-Kept (K4): a property of '\$self' tested by a narrowing condition reads the value tested
                ?: (if (expression.asReference) null else evc.keptOrNull(expression.name, expression.name))
                ?: evc.self?.let { evaluatePropertyNameInternal(it, PropertyName(expression.name), expression.asReference, getProperty) }
                ?: let {
                    issues.warn(null, ExpressionsIssues.EXP_114_NO_ROOT_VALUE, $$"Evaluation Context does not contain root expression '$${expression.name}' and there is no '$self' object with that property name")
                    objectGraph.nothing()
                }
        }
    }

    private inline fun evaluateFunctionCallInternal(
        evc: EvaluationContext,
        expression: FunctionCall,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject,
        callFunction: (function: FunctionDefinitionFloating, args: List<TypedObject>, typeReferenceResolver: (TypeReference) -> TypeInstance) -> TypedObject
    ): TypedObject {
        val funcName = expression.possiblyQualifiedName.value
        val funcDefinition = customFunctions?.findOwnedDeclarationOrNull(funcName)
            ?: objectGraph.functionLib.findOwnedDeclarationOrNull(funcName)
        val argValues = expression.arguments.mapIndexed { i, a ->
            catchFailureIf({ true == funcDefinition?.parameters?.getOrNull(i)?.typeRef?.isNullable }) {
                withExpectedTupleType(a, { funcDefinition?.parameters?.getOrNull(i)?.typeRef?.let { evaluateTypeReferenceOrNull(it, null) } }) { eval(evc, a) }
            }
        }
        // RQ4: 'typeNamed' needs the types domains of the evaluation, so the interpreter evaluates it
        if (null == customFunctions?.findOwnedDeclarationOrNull(funcName) && ExpressionTypeResolver.FUNCTION_TYPE_NAMED == funcName) {
            return evaluateTypeNamed(expression, argValues)
        }
        val result = funcDefinition?.let {
            callFunction(funcDefinition, argValues) { tr -> evaluateTypeReference(tr) }
        } ?: run {
            issueErrorReturnNothing(null, ExpressionsIssues.EXP_030_FUNCTION_NOT_FOUND, "No function named '${funcName}' was declared.")
            objectGraph.nothing()
        }
        return result
    }

    /**
     * the value of a special property ('.\$name') of 'obj', given by the user of the interpreter (e.g. '.\$owner' in references),
     * null if it is not a special property, then it is an ordinary property of 'obj'
     */
    protected open fun evaluateSpecialProperty(obj: TypedObject, name: String): TypedObject? = null

    /** called after each read of property 'name' of 'obj' (not '\$nothing'), with the value read; e.g. to observe which properties an evaluation reads */
    protected open fun onPropertyRead(obj: TypedObject, name: String, value: TypedObject) {}

    /**
     * the value of '.\$type': the runtime type of 'obj' (a value of type 'std.Type'),
     * found from the object itself by its own accessor-mutator, not the type it was cast to or declared as.
     * The type of 'obj' is kept when it has the same definition, so that type arguments (e.g. of a List) are kept.
     */
    /** RQ4 (David 23 Dec 2026): 'T.\$self' is the type T, a 'std.Type' (T looked up as for 'as T') */
    private fun evaluateTypeLiteral(expression: TypeLiteralExpression): TypedObject =
        objectGraph.typedAs(evaluateTypeReference(expression.targetType), StdLibDefault.Type.type())

    /** RQ4 (David 23 Dec 2026): 'typeNamed(name)', the type named by [name] (looked up as for 'as T'), '\$nothing' with a WARNING if there is none */
    private fun evaluateTypeNamed(expression: FunctionCall, args: List<TypedObject>): TypedObject {
        val text = args.singleOrNull()?.self as? String
        val tr = text?.let { typeReferenceFromStringOrNull(it) }
        val ti = tr?.let { evaluateTypeReferenceOrNull(it, null) }
        return when (ti) {
            null -> {
                issueWarn(expression, ExpressionsIssues.EXP_121_TYPE_NAMED_NOT_FOUND, "'${ExpressionTypeResolver.FUNCTION_TYPE_NAMED}': no type named '${text ?: args.singleOrNull()?.self}', the value is '\$nothing'")
                objectGraph.nothing()
            }
            else -> objectGraph.typedAs(ti, StdLibDefault.Type.type())
        }
    }

    /** identity design v5.1: the identity of [obj] if it has one (rules 2-4), null if it has none (yet) or no identity is computed here */
    private fun knownIdentityOrNull(obj: TypedObject): ObjectIdentity.Known? = when {
        objectGraph.isNothing(obj) -> null
        else -> (obj.accessor as? ObjectGraphAccessorMutator ?: objectGraph).objectIdentityOf(obj.self) as? ObjectIdentity.Known
    }

    /** a part of an identity as an agl value: a List as a List, other values (Strings, numbers, qualified identities, objects) as they are */
    private fun identityPartValue(v: Any?): TypedObject = when (v) {
        null, Unit -> objectGraph.nothing()
        is List<*> -> objectGraph.createCollection(StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument)), v.map { identityPartValue(it) })
        else -> objectGraph.toTypedObject(v, StdLibDefault.AnyType)
    }

    /** rule 2: '.\$identity', always a List, or \$nothing when the object has no identity (yet) */
    private fun evaluateIdentityOf(obj: TypedObject): TypedObject = when (val id = knownIdentityOrNull(obj)) {
        null -> objectGraph.nothing()
        else -> identityPartValue(id.identity)
    }

    /** rule 6: '.\$qualifiedIdentity', compared exactly by '==', or \$nothing */
    private fun evaluateQualifiedIdentityOf(obj: TypedObject): TypedObject = when (val id = knownIdentityOrNull(obj)) {
        null -> objectGraph.nothing()
        else -> objectGraph.toTypedObject(id.qualified, StdLibDefault.AnyType)
    }

    /** rule 6: '.\$qualifiedPath', the qualified identity as names (a parent without identity as '<TypeName>'), for display; or \$nothing */
    private fun evaluateQualifiedPathOf(obj: TypedObject): TypedObject = when (val id = knownIdentityOrNull(obj)) {
        null -> objectGraph.nothing()
        else -> objectGraph.createCollection(
            StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)),
            id.qualified.path { o -> objectGraph.typeFor(o, StdLibDefault.AnyType).typeName.value }.map { objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, it) }
        )
    }

    private fun evaluateRuntimeTypeOf(obj: TypedObject): TypedObject = when {
        objectGraph.isNothing(obj) -> {
            // EP25 (David 2026-11-30): \$nothing propagates through navigation with no issue
            objectGraph.nothing()
        }

        else -> {
            val found = obj.accessor.typeFor(obj.self, obj.type)
            val runtimeType = when {
                found.resolvedDefinitionOrNull == obj.type.resolvedDefinitionOrNull -> obj.type
                else -> found
            }
            objectGraph.typedAs(runtimeType, StdLibDefault.Type.type())
        }
    }

    private inline fun evaluateNavigationInternal(
        evc: EvaluationContext,
        expression: NavigationExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject,
        getProperty: (obj: TypedObject, name: String, asReference: Boolean) -> TypedObject,
        executeMethod: (obj: TypedObject, name: String, args: List<TypedObject>) -> TypedObject
    ): TypedObject {
        // start should be a RootExpression or LiteralExpression
        val st = expression.start
        // E-Kept (K4): a navigation, or a prefix of it, tested by an enclosing narrowing condition reads the value tested
        val kept = if (evc.mayHaveKept) keptPrefixOrNull(evc, expression) else null
        // 'Kind.literal': an enum literal, the rest of the navigation continues from it
        val enumStart = if (null == kept) enumLiteralStartOrNull(evc, expression) else null
        val start = kept?.first ?: enumStart?.first ?: eval(evc, st)
        val parts = kept?.let { expression.parts.drop(it.second) } ?: enumStart?.let { expression.parts.drop(it.second) } ?: expression.parts
        val result = parts.fold(start) { acc, it ->
            // each part is a step, its 'self' is the value navigated from
            traceListener.traceStep({ navigationPartStep(evc, acc, it) }, { r -> r }) { _ ->
                when (it) {
                    is PropertyCall -> when {
                        it.propertyName == PropertyCallDefault.TYPE -> evaluateRuntimeTypeOf(acc)
                        it.propertyName == PropertyCallDefault.IDENTITY -> evaluateIdentityOf(acc)
                        it.propertyName == PropertyCallDefault.QUALIFIED_IDENTITY -> evaluateQualifiedIdentityOf(acc)
                        it.propertyName == PropertyCallDefault.QUALIFIED_PATH -> evaluateQualifiedPathOf(acc)
                        it.propertyName.startsWith("\$") -> evaluateSpecialProperty(acc, it.propertyName) ?: evaluatePropertyNameInternal(acc, PropertyName(it.propertyName), it.asReference, getProperty)
                        else -> evaluatePropertyNameInternal(acc, PropertyName(it.propertyName), it.asReference, getProperty)
                    }
                    is MethodCall -> when {
                        METHOD_TO_ENUM == it.methodName && it.typeArguments.isNotEmpty() -> evaluateToEnum(acc, it.typeArguments[0])
                        else -> evaluateMethodCallInternal(evc, acc, MethodName(it.methodName), it.arguments, eval, executeMethod)
                    }
                    is IndexOperation -> evaluateIndexOperationInternal(evc, acc, it.indices, eval)
                    else -> error("should not happen")
                }
            }
        }
        return result
    }

    private inline fun evaluatePropertyNameInternal(
        obj: TypedObject,
        propertyName: PropertyName,
        asReference: Boolean,
        getProperty: (obj: TypedObject, name: String, asReference: Boolean) -> TypedObject
    ): TypedObject {
        return when {
            objectGraph.isNothing(obj) -> {
                // EP25 (David 2026-11-30): \$nothing propagates through navigation with no issue
                objectGraph.nothing()
            }

            else -> {
                failIfFirstOrLastOfEmpty(obj, propertyName)
                val errorsBefore = errorsRaised()
                val value = getProperty(obj, propertyName.value, asReference)
                if (asReference.not() && objectGraph.isNothing(value)) failIfNonNullablePropertyGaveNothing(obj, propertyName, errorsBefore)
                if (asReference.not() && unresolvedReferenceReadFails) failIfUnresolvedElement(obj, propertyName, value)
                if (asReference.not() && unresolvedReferenceReadFails) failIfUnresolvedTupleField(obj, propertyName, value)
                value.also { onPropertyRead(obj, propertyName.value, it) }
            }
        }
    }

    /**
     * Q4 (David 25 Dec 2026): a non-nullable property never holds \$nothing. A read that gives \$nothing for one fails the evaluation:
     * a 'ref' property whose reference is not resolved (only if [unresolvedReferenceReadFails]), or any other property whose value is absent
     * (e.g. a Kotlin accessor that gives null). The ERROR is the read's own if it raised one (e.g. its accessor failed).
     */
    private fun failIfNonNullablePropertyGaveNothing(obj: TypedObject, propertyName: PropertyName, errorsBefore: Int) {
        val prop = objectGraph.findAllResolvedPropertyOrNull(obj.type, propertyName) ?: return
        val declaredType = prop.original.typeInstance
        when {
            declaredType.isNullable -> return
            // an unset collection reads as an empty one, a \$nothing is from a failed read, which is reported
            declaredType.resolvedDefinitionOrNull is CollectionType -> return
            prop.isReference && unresolvedReferenceReadFails.not() -> return
        }
        val typeName = obj.type.resolvedDefinitionOrNull?.qualifiedName?.value ?: obj.type.signature(null, 0)
        when {
            errorsRaised() > errorsBefore -> throw EvaluationFailedException("Reading property '${propertyName.value}' of '$typeName' failed")
            prop.isReference -> failEvaluation(
                null, ExpressionsIssues.EXP_105_UNRESOLVED_REFERENCE,
                "The reference of property '${propertyName.value}' of '$typeName' is not resolved, and its type '${declaredType.signature(null, 0)}' is not nullable",
                "Read '&${propertyName.value}' for the reference itself, or check '&${propertyName.value}.value != \$nothing' first (see 'References' in the expressions documentation)."
            )
            else -> failEvaluation(
                null, ExpressionsIssues.EXP_106_NO_VALUE,
                "Property '${propertyName.value}' of '$typeName' has no value, and its type '${declaredType.signature(null, 0)}' is not nullable"
            )
        }
    }

    /**
     * DP7a (David 28 Dec 2026): after resolution, an element of a 'ref' collection whose reference is not resolved fails the read,
     * unless the element type is nullable, then it reads as \$nothing. Before or during resolution it reads as \$nothing (DP16a).
     */
    private fun failIfUnresolvedElement(obj: TypedObject, propertyName: PropertyName, value: TypedObject) {
        if (objectGraph.isNothing(value)) return
        val prop = objectGraph.findAllResolvedPropertyOrNull(obj.type, propertyName) ?: return
        if (prop.isReference.not()) return
        val written = prop.original.typeInstance
        // DP28 T4: of a union, the collection alternatives that the stored value fits; an unresolved element is \$nothing if one of them allows it
        val declaredTypes = when (written.resolvedDefinitionOrNull) {
            is UnionType -> {
                val vd = value.type.resolvedDefinitionOrNull
                UnionTypes.normalise(listOf(written)).first.filter { a ->
                    val ad = a.resolvedDefinitionOrNull
                    ad is CollectionType && null != vd && (vd == ad || vd.conformsTo(ad))
                }
            }

            else -> listOf(written)
        }
        val declaredType = declaredTypes.firstOrNull() ?: return
        val cd = declaredType.resolvedDefinitionOrNull as? CollectionType ?: return
        // DP13a: the values of a ref Map are its references
        val isMap = cd.conformsTo(StdLibDefault.Map)
        fun elementTypeOf(t: TypeInstance) = (if (isMap) t.typeArguments.getOrNull(1) else t.typeArguments.firstOrNull())?.type
        val elementType = elementTypeOf(declaredType) ?: return
        if (declaredTypes.any { elementTypeOf(it)?.isNullable != false }) return
        var unresolved = false
        when {
            isMap -> (value.self as? Map<*, *>)?.values?.forEach { v -> if (Unit == v || (v is TypedObject && objectGraph.isNothing(v))) unresolved = true }
            else -> objectGraph.forEachIndexed(value) { _, el -> if (objectGraph.isNothing(el)) unresolved = true }
        }
        if (unresolved) {
            val typeName = obj.type.resolvedDefinitionOrNull?.qualifiedName?.value ?: obj.type.signature(null, 0)
            failEvaluation(
                null, ExpressionsIssues.EXP_105_UNRESOLVED_REFERENCE,
                "An element of property '${propertyName.value}' of '$typeName' is a reference that is not resolved, and the element type '${elementType.signature(null, 0)}' is not nullable",
                "Read '&${propertyName.value}' for the references themselves, or '&${propertyName.value}.resolved()' for the resolved elements only (see 'References' in the expressions documentation)."
            )
        }
    }

    /**
     * DP33a, as DP7a and Q4: after resolution, reading a field marked 'ref' of a tuple fails if its reference (or an element's) is not resolved,
     * unless the field type (or element type) is nullable.
     */
    private fun failIfUnresolvedTupleField(obj: TypedObject, propertyName: PropertyName, value: TypedObject) {
        val t = obj.self as? AsmStructureSimple ?: return
        if (PropertyValueName(propertyName.value) !in t.markedFields) return
        val field = obj.type.typeArguments.firstOrNull { it is TypeArgumentNamed && it.name.value == propertyName.value }?.type ?: return
        val unresolvedIn: String? = when {
            objectGraph.isNothing(value) -> if (field.isNullable) null else field.signature(null, 0)
            field.resolvedDefinitionOrNull is CollectionType -> {
                val el = field.typeArguments.lastOrNull()?.type
                var unresolved = false
                if (null != el && el.isNullable.not()) objectGraph.forEachIndexed(value) { _, e -> if (objectGraph.isNothing(e)) unresolved = true }
                if (unresolved) "element type '${el?.signature(null, 0)}'" else null
            }

            else -> null
        }
        if (null != unresolvedIn) {
            failEvaluation(
                null, ExpressionsIssues.EXP_105_UNRESOLVED_REFERENCE,
                "Field '${propertyName.value}' of the tuple is marked 'ref' and its reference is not resolved, and its type ($unresolvedIn) is not nullable",
                "Read '&${propertyName.value}' for the reference itself (see 'Tuples' in the expressions documentation)."
            )
        }
    }

    /** the number of elements of a collection value, null if it is not one */
    private fun elementCountOrNull(obj: TypedObject): Int? = when (val v = obj.self) {
        is AsmCollection -> v.elements.size
        is Map<*, *> -> v.size
        is Collection<*> -> v.size
        else -> null
    }

    /** Q6 (David 25 Dec 2026): index [index] of the List [obj] that is out of range fails the evaluation */
    private fun failIfIndexOutOfRange(obj: TypedObject, index: Long) {
        val size = elementCountOrNull(obj) ?: return
        if (index < 0 || index >= size) {
            failEvaluation(null, ExpressionsIssues.EXP_103_INDEX_OUT_OF_RANGE, "Index $index is out of range for a List of size $size")
        }
    }

    /** Q6 (David 25 Dec 2026): 'first' or 'last' of an empty List or OrderedSet fails the evaluation */
    private fun failIfFirstOrLastOfEmpty(obj: TypedObject, propertyName: PropertyName) {
        if (propertyName.value != "first" && propertyName.value != "last") return
        val def = obj.type.resolvedDefinitionOrNull ?: return
        if (def != StdLibDefault.List && def != StdLibDefault.OrderedSet) return
        if (0 == elementCountOrNull(obj)) {
            failEvaluation(null, ExpressionsIssues.EXP_104_EMPTY_COLLECTION, "'${propertyName.value}' of an empty ${def.name.value}",
                "Check 'isEmpty' first, e.g. 'l.isEmpty ? \$nothing : l.${propertyName.value}' for a nullable result (see 'Partial operations' in the expressions documentation)."
            )
        }
    }

    /**
     * 'Kind.literal' or 'a.b.Kind.literal' (David 2026-12-10): the literal and the number of navigation parts it uses, if the start of
     * 'expression' names an enum type (as ExpressionTypeResolver.enumLiteralStartOrNull); a variable or a property of '\$self' with the root name wins.
     * An unknown literal gives \$nothing with an ERROR (the type resolver reports it statically).
     */
    private fun enumLiteralStartOrNull(evc: EvaluationContext, expression: NavigationExpression): Pair<TypedObject, Int>? {
        val st = expression.start as? RootExpression ?: return null
        if (st.asReference || st.isNothing || st.isSelf || st.name.startsWith("$")) return null
        if (null != evc.getOrInParent(st.name)) return null
        val self = evc.self
        if (null != self && hasPropertyNamed(self, st.name)) return null
        val names = mutableListOf(st.name)
        for ((i, p) in expression.parts.withIndex()) {
            if (p !is PropertyCall || p.asReference || p.propertyName.startsWith("$")) return null
            val pqn = names.joinToString(".").asPossiblyQualifiedName
            val td = typeLookup?.invoke(pqn)
                ?: (listOf(typesDomain) + otherTypesDomains).distinct().firstNotNullOfOrNull { it.findFirstDefinitionByPossiblyQualifiedNameOrNull(pqn) }
            if (td is EnumType) {
                return when {
                    p.propertyName in td.literals -> Pair(objectGraph.createEnumValue(td, p.propertyName), i + 1)
                    else -> {
                        issues.error(null, ExpressionsIssues.EXP_003_NO_ENUM_LITERAL, "Enum type '${td.qualifiedName.value}' has no literal '${p.propertyName}'")
                        Pair(objectGraph.nothing(), i + 1)
                    }
                }
            }
            names.add(p.propertyName)
        }
        return null
    }

    /** true if 'obj' (the '\$self' of an evaluation) has a property 'name': declared by its type, or held by it (a tuple, an AsmStructure) */
    private fun hasPropertyNamed(obj: TypedObject, name: String): Boolean = when {
        objectGraph.isNothing(obj) -> false
        (obj.type.resolvedDefinitionOrNull as? StructuredType)?.let { null != objectGraph.findAllResolvedPropertyOrNull(obj.type, PropertyName(name)) } == true -> true
        else -> when (val o = obj.self) {
            is Map<*, *> -> o.containsKey(name)
            is AsmStructure -> o.property.containsKey(PropertyValueName(name))
            else -> false
        }
    }

    /** EP45 's.toEnum<E>()': the literal of enum type E named by the String 's', \$nothing with a WARNING if E has no such literal */
    private fun evaluateToEnum(obj: TypedObject, typeArgument: TypeReference): TypedObject {
        if (objectGraph.isNothing(obj)) return objectGraph.nothing() // EP25
        val enumType = evaluateTypeReferenceOrNull(typeArgument, null)?.resolvedDefinitionOrNull as? EnumType
        val name = objectGraph.valueOf(obj)
        return when {
            null == enumType -> {
                issues.error(null, ExpressionsIssues.EXP_016_TO_ENUM_NOT_ENUM_TYPE, "The type argument of '$METHOD_TO_ENUM' must be an enum type, '${typeArgument.asWritten}' is not")
                objectGraph.nothing()
            }

            name !is String -> {
                issues.error(null, ExpressionsIssues.EXP_008_TO_ENUM_NOT_ON_STRING, "'$METHOD_TO_ENUM' is a method of String, not of '${obj.type.typeName.value}'")
                objectGraph.nothing()
            }

            name !in enumType.literals -> {
                issues.warn(null, ExpressionsIssues.EXP_115_TO_ENUM_NO_LITERAL, "Enum type '${enumType.name.value}' has no literal '$name'") // EP12: out of domain
                objectGraph.nothing()
            }

            else -> objectGraph.createEnumValue(enumType, name)
        }
    }

    private inline fun evaluateMethodCallInternal(
        evc: EvaluationContext,
        obj: TypedObject,
        methodName: MethodName,
        args: List<Expression>,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject,
        executeMethod: (obj: TypedObject, name: String, args: List<TypedObject>) -> TypedObject
    ): TypedObject {
        return when {
            objectGraph.isNothing(obj) -> {
                // EP25 (David 2026-11-30): \$nothing propagates through navigation with no issue
                objectGraph.nothing()
            }

            else -> {
                val argValues = args.mapIndexed { i, a ->
                    catchFailureIf({ methodParameterIsNullable(obj, methodName, i) }) {
                        withExpectedTupleType(a, { obj.type.allResolvedMethod.firstOrNull { it.name == methodName }?.parameters?.getOrNull(i)?.typeInstance }) { eval(evc, a) }
                    }
                }
                // DP80a: a predicate only asks ('filter', 'count' with a lambda)
                when {
                    methodName.value in PREDICATE_METHODS && args.any { it is LambdaExpression } -> objectGraph.whileAsking { executeMethod(obj, methodName.value, argValues) }
                    else -> executeMethod(obj, methodName.value, argValues)
                }
            }
        }
    }

    private inline fun evaluateIndexOperationInternal(
        evc: EvaluationContext,
        obj: TypedObject,
        indices: List<Expression>,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        return when {
            // EP25 (David 2026-11-30): \$nothing propagates through navigation with no issue
            objectGraph.isNothing(obj) -> objectGraph.nothing()
            obj.type.resolvedDefinition.conformsTo(StdLibDefault.List) -> when (indices.size) {
                1 -> {
                    val idx = eval(evc, indices[0])
                    evaluateIndexOperationOnList(obj, idx)
                }

                else -> {
                    issues.error(null, ExpressionsIssues.EXP_116_INDEX_COUNT, "Only one index value should be used for Lists")
                    objectGraph.nothing()
                }
            }

            obj.type.resolvedDefinition.conformsTo(StdLibDefault.Map) -> when (indices.size) {
                1 -> {
                    val idx = eval(evc, indices[0])
                    evaluateIndexOperationOnMap(obj, idx)
                }

                else -> {
                    issues.error(null, ExpressionsIssues.EXP_116_INDEX_COUNT, "Only one index value should be used for Maps")
                    objectGraph.nothing()
                }
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_117_NOT_INDEXABLE, "Index operation on non List value is not possible: '${obj.asString()}'")
                objectGraph.nothing()
            }
        }
    }

    private fun evaluateIndexOperationOnList(obj: TypedObject, idx: TypedObject): TypedObject {
        return when {
            idx.type.conformsTo(StdLibDefault.Integer) -> {
                val i = objectGraph.valueOf(idx) as Long
                failIfIndexOutOfRange(obj, i)
                val elem = failIfFailedValue(objectGraph.getFromListWithIndex(obj, i.toInt()))
                castListElement(obj, elem)
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_118_INDEX_NOT_INTEGER, "Index value must evaluate to an Integer for Lists")
                objectGraph.nothing()
            }
        }
    }

    private fun evaluateIndexOperationOnMap(obj: TypedObject, idx: TypedObject): TypedObject {
        val keyType = obj.type.typeArguments.getOrNull(0)?.type
        val valueType = obj.type.typeArguments.getOrNull(1)?.type
        return when {
            null == keyType -> {
                issues.error(null, ExpressionsIssues.EXP_119_MAP_TYPE_NOT_FOUND, "Key type not found for object with type '${obj.type.signature(null, 0)}'")
                objectGraph.nothing()
            }

            null == valueType -> {
                issues.error(null, ExpressionsIssues.EXP_119_MAP_TYPE_NOT_FOUND, "Value type not found for object with type '${obj.type.signature(null, 0)}'")
                objectGraph.nothing()
            }

            idx.type.conformsTo(keyType) -> {
                // C11 (David 28 Dec 2026): 'm[k]' for a key the Map does not have fails the evaluation (Q6), 'm.getOrNothing(k)' gives \$nothing;
                // the key is found by agl value equality (C10a: 1 and 1.0 are the same key)
                val map = obj.self as? Map<*, *>
                if (null != map && null == aglMapEntryOrNull(map, idx)) {
                    failEvaluation(null, ExpressionsIssues.EXP_126_MAP_KEY_MISSING, "The Map has no key '${idx.self}'")
                }
                val elem = objectGraph.getFromMapWithKey(obj, idx)
                castMapElement(elem, valueType)
            }

            else -> {
                issues.error(null, ExpressionsIssues.EXP_017_MAP_KEY_TYPE, "Index value of type '${idx.type.signature(null, 0)}' does not conform to the Map key type '${keyType.signature(null, 0)}'")
                objectGraph.nothing()
            }
        }
    }

    private inline fun evaluateTernaryConditionInternal(
        evc: EvaluationContext,
        expression: TernaryConditionExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        val condValue = eval(evc, expression.condition)
        return when (condValue.type) {
            StdLibDefault.Boolean -> {
                if (objectGraph.valueOf(condValue) as Boolean) {
                    eval(evc, expression.trueExpression)
                } else {
                    eval(evc, expression.falseExpression)
                }
            }

            else -> issueErrorReturnNothing(
                expression.condition, ExpressionsIssues.EXP_120_CONDITION_VALUE_NOT_BOOLEAN,
                "Conditions/Options in a ternary condition expression must result in a Boolean value: '${expression.condition}' is of type '${condValue.type}' = ${condValue.self}"
            )
        }
    }

    private inline fun evaluateInfixInternal(
        evc: EvaluationContext,
        expression: InfixExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        // operator precedence is semantic, the ASM keeps the chain as written
        val grouped = expression.groupedByPrecedence
        if (grouped !== expression) return eval(evc, grouped)
        // E-And (K4, DP49.3): the right operand of 'and' reads the values kept by the narrowing conditions to its left
        if (expression.operators.all { "and" == it }) return evaluateConditionInternal(evc, expression, eval).first
        var result = eval(evc, expression.expressions.first())
        for (i in expression.operators.indices) {
            val op = expression.operators[i]
            // A6 (David 28 Dec 2026): 'false and e' is false and 'true or e' is true without evaluating e;
            // a \$nothing left operand does not decide, so e is still evaluated (EP4)
            if (leftOperandDecides(result, op)) continue
            val rhsExpr = expression.expressions[i + 1]
            val rhs = eval(evc, rhsExpr)
            result = evaluateInfixOperator(result, op, rhs, (expression as? InfixExpressionDefault)?.staticOperandTypesOrNull(i))
        }
        return result
    }

    /** A6: true if the value [lhs] of the left operand of [op] decides its result ('false and', 'true or') */
    private fun leftOperandDecides(lhs: TypedObject, op: String): Boolean = when (op) {
        "and" -> lhs.type.conformsTo(StdLibDefault.Boolean) && false == objectGraph.valueOf(lhs)
        "or" -> lhs.type.conformsTo(StdLibDefault.Boolean) && true == objectGraph.valueOf(lhs)
        else -> false
    }

    private inline fun evaluateWithInternal(
        evc: EvaluationContext,
        expression: WithExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        val newSelf = eval(evc, expression.withContext)
        return when {
            objectGraph.nothing() == newSelf -> newSelf
            else -> {
                val newEvc = evc.childNoCopy(mapOf(RootExpressionDefault.SELF.name to newSelf))
                val result = eval(newEvc, expression.expression)
                result
            }
        }
    }

    private inline fun evaluateWhenInternal(
        evc: EvaluationContext,
        expression: WhenExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        // EP52: 'when (subject) { v -> r ... }': the subject is evaluated once, an option matches when its value '==' the subject
        val subject = expression.subject?.let { eval(evc, it) }
        for (opt in expression.options) {
            // E-WhenT (K4, DP49.3): the option reads the values kept by its condition
            var kept: Map<String, TypedObject> = emptyMap()
            // DP80a: a condition only asks
            val condValue = objectGraph.whileAsking {
                when (subject) {
                    null -> evaluateConditionInternal(evc, opt.condition, eval).let { kept = it.second; it.first }
                    else -> evaluateInfixOperator(subject, "==", eval(evc, opt.condition))
                }
            }
            if (null != subject && condValue.type != StdLibDefault.Boolean) continue // e.g. \$nothing: no match
            when (condValue.type) {
                StdLibDefault.Boolean -> {
                    if (objectGraph.valueOf(condValue) as Boolean) {
                        val result = eval(evc.childKept(kept), opt.expression)
                        return result // return after first condition found that is true
                    } else {
                        //condition not true
                    }
                }

                else -> return issueErrorReturnNothing(
                    opt.condition, ExpressionsIssues.EXP_120_CONDITION_VALUE_NOT_BOOLEAN,
                    "Conditions/Options in a when expression must result in a Boolean value: '${opt.condition}' is of type '${condValue.type}' = ${condValue.self}"
                )
            }
        }
        return eval(evc, expression.elseOption.expression)
    }

    private inline fun evaluateCastInternal(
        evc: EvaluationContext,
        expression: CastExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        //TODO: do we need a type check? or can we assume it is already done in semantic analysis!
        val exprResult = eval(evc, expression.expression)
        val tgtType = evaluateTypeReferenceOrNull(expression.targetType, exprResult.accessor.typesDomain)
            ?: return issueErrorReturnNothing(expression, ExpressionsIssues.EXP_004_TYPE_NOT_FOUND, "Type not found ${expression.targetType.asWritten}")
        // EP12: 'e as T' is defined only when 'e is T'; otherwise the value is out of the domain of the cast: $nothing with a warning.
        // 'e as? T' gives $nothing with no warning, for a cast that is expected to fail for some values (e.g. a choice of alternatives)
        return when {
            // A7b (David 28 Dec 2026): 'e as T' succeeds exactly when 'e is T': \$nothing is a T only when T is nullable,
            // otherwise it is a failed cast; 'as? T' gives \$nothing
            objectGraph.isNothing(exprResult) -> when {
                tgtType.isNullable || expression.isSafe -> exprResult
                else -> failEvaluation(
                    expression, ExpressionsIssues.EXP_101_CAST_FAILED,
                    "Cannot cast \$nothing to '${qualifiedSignature(tgtType)}', it is not nullable",
                    "Use 'as ${expression.targetType.asWritten.let { if (it.contains('|')) "($it)?" else "$it?" }}' where the value may be \$nothing (a value of another type is still an error), or 'as? ${expression.targetType.asWritten}' (see 'Failed casts' in the expressions documentation)."
                )
            }
            // a value cast to a union keeps its own (more precise) type: a union type has no properties of its own
            tgtType.resolvedDefinitionOrNull is UnionType && valueConformsTo(exprResult, tgtType) -> exprResult
            exprResult.type.conformsTo(tgtType) -> objectGraph.cast(exprResult, tgtType)
            // NC6 (a): the type of a collection at run time may not say what its elements are (e.g. List<Any>),
            // so 'c as List<T>' is defined when c is a List and every element is a T
            valueConformsTo(exprResult, tgtType) -> objectGraph.cast(exprResult, tgtType)
            expression.isSafe -> objectGraph.nothing()
            // Q4 (David 25 Dec 2026): a failed 'as' is an ERROR, the evaluation fails up to the nearest catch point (catchFailureIf)
            else -> failEvaluation(
                expression, ExpressionsIssues.EXP_101_CAST_FAILED,
                "Cannot cast a value of type '${qualifiedSignature(exprResult.type)}' to '${qualifiedSignature(tgtType)}'"
            )
        }
    }

    private inline fun evaluateTypeTestInternal(
        evc: EvaluationContext,
        expression: TypeTestExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        //TODO: do we need a type check? or can we assume it is already done in semantic analysis!
        val exprResult = eval(evc, expression.expression)
        return typeTestOf(expression, exprResult)
    }

    /** the value of the type test [expression] ('e is T') where e has the value [exprResult] */
    private fun typeTestOf(expression: TypeTestExpression, exprResult: TypedObject): TypedObject {
        val tgtType = evaluateTypeReferenceOrNull(expression.targetType, exprResult.accessor.typesDomain)
            ?: return issueErrorReturnNothing(expression, ExpressionsIssues.EXP_004_TYPE_NOT_FOUND, "Type not found ${expression.targetType.asWritten}")
        // EP56: the same check as 'as' (looking into collections, Maps, Pairs whose run-time type arguments are not precise)
        val res = exprResult.type.conformsTo(tgtType) || (objectGraph.isNothing(exprResult).not() && valueConformsTo(exprResult, tgtType))
        return objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, res)
    }

    /**
     * Kept values (Part II, round-4 recheck K4, M5, N6; DP49.3, David 29 Dec 2026): the value of the condition [condition] and the values it keeps,
     * by navigation (see [EvaluationContext.keptOrNull]). The condition is taken as its operands of 'and' (in groups too), left to right:
     * - 'X is T' and 'X != \$nothing' (or '\$nothing != X'), X a navigation that reads a property (see [keptKeyOrNull]), keep the value of X they tested
     *   when they are true; each later operand is evaluated with the values kept before it (E-And);
     * - 'and' stops at the first false operand (A6), the result is then false and keeps nothing; otherwise it is the three-valued 'and' of the operands,
     *   and keeps the values of all of them (also when it is \$nothing);
     * - any other condition is evaluated as usual and keeps nothing.
     */
    private inline fun evaluateConditionInternal(
        evc: EvaluationContext,
        condition: Expression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): Pair<TypedObject, Map<String, TypedObject>> {
        val conjuncts = conjunctsOf(condition)
        var kept: Map<String, TypedObject> = emptyMap()
        var result: TypedObject? = null
        for (c in conjuncts) {
            val cEvc = evc.childKept(kept)
            val test = narrowingTestOrNull(c)
            val (value, entry) = when (test) {
                null -> Pair(eval(cEvc, c), null)
                else -> {
                    val v = eval(cEvc, test)
                    val b = when (c) {
                        is TypeTestExpression -> typeTestOf(c, v)
                        else -> objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, objectGraph.isNothing(v).not())
                    }
                    val key = keptKeyOrNull(cEvc, test)
                    Pair(b, if (null != key && true == (b.takeIf { it.type == StdLibDefault.Boolean }?.let { objectGraph.valueOf(it) })) Pair(key, v) else null)
                }
            }
            result = when (result) {
                null -> value
                else -> evaluateInfixOperator(result, "and", value, null)
            }
            if (leftOperandDecides(result, "and")) return Pair(result, emptyMap())
            if (null != entry) kept = kept + entry
        }
        return Pair(result ?: objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, true), kept)
    }

    /** the operands of 'and' in [condition], in groups too, left to right; [condition] itself if it is not an 'and' */
    private fun conjunctsOf(condition: Expression): List<Expression> = when (condition) {
        is GroupExpression -> conjunctsOf(condition.expression)
        is InfixExpression -> {
            val grouped = condition.groupedByPrecedence
            when {
                grouped !== condition -> conjunctsOf(grouped)
                condition.operators.isNotEmpty() && condition.operators.all { "and" == it } -> condition.expressions.flatMap { conjunctsOf(it) }
                else -> listOf(condition)
            }
        }

        else -> listOf(condition)
    }

    /** X, if [condition] is a narrowing test 'X is T', 'X != \$nothing' or '\$nothing != X' (Part II, IS1, DP49.3), else null */
    private fun narrowingTestOrNull(condition: Expression): Expression? {
        fun isNothing(e: Expression) = e is RootExpression && e.isNothing
        return when (condition) {
            is TypeTestExpression -> condition.expression
            is InfixExpression -> when {
                condition.groupedByPrecedence !== condition -> null
                1 != condition.operators.size || "!=" != condition.operators[0] -> null
                isNothing(condition.expressions[1]) && isNothing(condition.expressions[0]).not() -> condition.expressions[0]
                isNothing(condition.expressions[0]) && isNothing(condition.expressions[1]).not() -> condition.expressions[1]
                else -> null
            }

            else -> null
        }
    }

    /**
     * the key by which the value of [x], tested by a narrowing condition, is kept, or null if none is kept (N6): a bare name that is
     * a property of '\$self' (not a variable), or a navigation from a name through properties and literal indexes that reads at least
     * one property (e.g. 'o.s', '\$self.p', 'child[2].name'); not a plain variable, '\$self', a reference ('&p') or only a name with indexes ('child[1]')
     */
    private fun keptKeyOrNull(evc: EvaluationContext, x: Expression): String? = when (x) {
        is RootExpression -> when {
            x.isNothing || x.isSelf || x.asReference || x.name.startsWith("\$") -> null
            null != evc.getOrInParent(x.name) -> null
            else -> x.name
        }

        is NavigationExpression -> {
            val st = x.start as? RootExpression
            val ok = null != st && st.isNothing.not() && st.asReference.not()
                    && x.parts.all { (it is PropertyCall && it.asReference.not()) || (it is IndexOperation && it.indices.all { i -> i is LiteralExpression }) }
                    && x.parts.any { it is PropertyCall }
            if (ok) (x as? NavigationExpressionDefault)?.prefixKeys?.last() ?: x.asString() else null
        }

        else -> null
    }

    /** the kept value of the longest prefix of [nav] (with at least one part) that has one, and the number of parts it stands for, or null (E-Kept) */
    private fun keptPrefixOrNull(evc: EvaluationContext, nav: NavigationExpression): Pair<TypedObject, Int>? {
        val root = (nav.start as? RootExpression)?.name ?: return null
        val keys = (nav as? NavigationExpressionDefault)?.prefixKeys ?: (1..nav.parts.size).map { NavigationExpressionDefault(nav.start, nav.parts.take(it)).asString() }
        for (n in nav.parts.size downTo 1) {
            evc.keptOrNull(keys[n - 1], root)?.let { return Pair(it, n) }
        }
        return null
    }

    private inline fun evaluateStatementBlockExpressionInternal(
        evc: EvaluationContext,
        expression: StatementBlockExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        val newEvc = evc.child(emptyMap())
        // EP42 (David 2026-12-06): expressions do not modify anything, each assignment defines a variable of the block
        // (one with the name of a property of self shadows it in the block, '\$self.p' is the property)
        for (ass in expression.assignment) {
            // Q4: 'x: T? := e' is a catch point
            val rhsValue = catchFailureIf({ true == ass.variable.typeRef?.isNullable }) {
                withExpectedTupleType(ass.rhs, { ass.variable.typeRef?.let { evaluateTypeReferenceOrNull(it, null) } }) { eval(newEvc, ass.rhs) }
            }
            newEvc.setNamedValue(ass.variable.name, rhsValue)
        }
        val result = eval(newEvc, expression.expression)
        return result
    }

    // mutation
    private inline fun evaluateCreateTupleInternal(
        evc: EvaluationContext,
        expression: CreateTupleExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        // C8b/C8c (David 28 Dec 2026): a field is a catch point when its type, declared ('tuple { x: T? := e }') or given by the expected tuple type, is nullable;
        // DP33a: the type resolver records the tuple type the literal is built against (of a union, the alternative that accepts it)
        val expected = (expression as? CreateTupleExpressionDefault)?.expectedTupleTypeOrNull
            ?: _expectedTupleType.lastOrNull()?.takeIf { it.first === expression }?.second
        // DP15 B4 (David 28 Dec 2026): a tuple literal checked against a nullable tuple type is itself a catch point
        return catchFailureIf({ true == expected?.isNullable }) { evaluateCreateTupleFields(evc, expression, expected, eval) }
    }

    private inline fun evaluateCreateTupleFields(
        evc: EvaluationContext,
        expression: CreateTupleExpression,
        expected: TupleTypeInstance?,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject
    ): TypedObject {
        val marked = mutableSetOf<String>()
        val types = mutableMapOf<String, TypeInstance>()
        val props = expression.propertyAssignments.associate {
            val declaredRef = it.variable.typeRef
            val expectedField = expected?.typeArguments?.firstOrNull { f -> f.name.value == it.variable.name }
            val fieldType by lazy {
                when {
                    null != declaredRef -> evaluateTypeReferenceOrNull(declaredRef, null)
                    else -> expectedField?.type
                }
            }
            val isMarked = true == expectedField?.characteristics?.contains(PropertyCharacteristic.REFERENCE)
            val value = catchFailureIf({ declaredRef?.isNullable ?: (true == fieldType?.isNullable) }) {
                when {
                    it.isReference -> eval(evc, it.rhs)
                    else -> withExpectedTupleType(it.rhs, { fieldType }) { eval(evc, it.rhs) }
                }
            }
            val name = it.variable.name
            val stored = when {
                // E-TupleM (DP33a): a field marked 'ref' holds the stored form, a reference (as a 'ref' property, Part I's store)
                isMarked -> {
                    marked.add(name)
                    val tau = fieldType ?: StdLibDefault.AnyType
                    types[name] = tau
                    markedFieldValue(value, tau)
                }
                // '&a := r' with a reference and no expected type: a marked field, the reference's recorded type is the referred type
                it.isReference && null == expectedField && value.self is net.akehurst.kotlinx.utils.Reference<*, *> -> {
                    marked.add(name)
                    types[name] = value.type.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                    value
                }

                else -> {
                    types[name] = value.type
                    value
                }
            }
            Pair(name, stored)
        }
        val tuple = objectGraph.createTupleValueWithTypes(types, props, markedFields = marked)
        return tuple
    }

    /**
     * E-TupleM (DP33a): [value] given to a tuple field marked 'ref' of referred type [tau], as stored: an object becomes a reference resolved to it
     * (recording the object's runtime type, DP32.2a), a name (String or List<String>) or ReferenceKey an unresolved reference recording [tau] (C5),
     * a reference is kept; for a collection type each element; \$nothing stays \$nothing
     */
    private fun markedFieldValue(value: TypedObject, tau: TypeInstance): TypedObject {
        if (objectGraph.isNothing(value)) return value
        val td = tau.resolvedDefinitionOrNull
        if (td is CollectionType && value.self !is String) {
            val et = (if (td == StdLibDefault.Map) tau.typeArguments.getOrNull(1) else tau.typeArguments.firstOrNull())?.type ?: StdLibDefault.AnyType
            val refs = mutableListOf<TypedObject>()
            objectGraph.forEachIndexed(value) { _, el -> refs.add(markedFieldValue(el, et)) }
            return objectGraph.createCollection(StdLibDefault.List.type(listOf(StdLibDefault.Reference.type(listOf(et.notNullable().asTypeArgument)).asTypeArgument)), refs)
        }
        val refType = StdLibDefault.Reference.type(listOf(tau.notNullable().asTypeArgument))
        val referred = (td as? net.akehurst.language.types.api.StructuredType)?.qualifiedName
        val v = objectGraph.untyped(value)
        val ref: Any = when (v) {
            is net.akehurst.kotlinx.utils.Reference<*, *> -> v
            is AsmStructure -> AsmReferenceSimple.toStructure(v)
            is String -> AsmReferenceSimple(v, null).also { it.targetTypeName = referred }
            is ReferenceKey -> AsmReferenceSimple(v, null).also { it.targetTypeName = referred }
            is List<*> -> if (v.isNotEmpty() && v.all { it is String }) {
                @Suppress("UNCHECKED_CAST") // all elements are Strings
                val parts = v as List<String>
                AsmReferenceSimple(ReferenceKey(parts), null, parts).also { it.targetTypeName = referred }
            } else v
            // an object of a Kotlin class: a kotlinx reference resolved to it (D9a)
            else -> net.akehurst.kotlinx.utils.ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(emptyList()), v)
        }
        return objectGraph.typedAs(ref, refType)
    }

    private inline fun constructObjectInternal(
        evc: EvaluationContext,
        expression: CreateObjectExpression,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject,
        createStructureValue: (possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>, typeArguments: List<TypeInstance>) -> TypedObject
    ): TypedObject {
        val typeDef = typeLookup?.invoke(expression.possiblyQualifiedTypeName)
            ?: typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(expression.possiblyQualifiedTypeName)
        return when (typeDef) {
            null -> issueErrorReturnNothing(expression, ExpressionsIssues.EXP_004_TYPE_NOT_FOUND, "Type not found ${expression.possiblyQualifiedTypeName}")
            // VN5, N2: the value notation of a reference, '&{ 'scope:/a/b' : T }' (a ReferenceLiteralExpression) or 'Reference<T>() { locator := 'scope:/a/b' }':
            // an unresolved reference, its block sets the locator
            StdLibDefault.Reference -> {
                val tArgs = expression.typeArguments.map { evaluateTypeReferenceOrNull(it, null)?.asTypeArgument ?: StdLibDefault.AnyType.asTypeArgument }
                    .ifEmpty { listOf(StdLibDefault.AnyType.asTypeArgument) }
                // the T written is kept, so an unresolved reference prints it again ('&{ 'scope:a/b' : T }')
                val ref = AsmReferenceSimple(ReferenceKey(emptyList()), null).also { r ->
                    r.targetTypeName = tArgs[0].type.takeIf { it != StdLibDefault.AnyType }?.qualifiedTypeName
                }
                objectGraph.typedAs(ref, StdLibDefault.Reference.type(tArgs))
            }
            is DataType, is ValueType -> {
                val errorsBefore = errorsRaised()
                // DP32.8: the type arguments written in the creation ('Box<Integer?>(...)'), put into the parameter types
                val typeArgs by lazy {
                    expression.typeArguments.map { evaluateTypeReferenceOrNull(it, null) ?: return@lazy emptyList() }
                }
                val args = expression.constructorArguments.map { ca ->
                    // Q4: an argument for a nullable parameter is a catch point
                    catchFailureIf({ constructorArgumentIsNullable(typeDef, ca.variable.name, typeArgs) }) {
                        withExpectedTupleType(ca.rhs, { constructorArgumentType(typeDef, ca.variable.name, typeArgs) }) { eval(evc, ca.rhs) }
                    }
                        .also { valueForCreatedObject(ca.rhs, it, expression, ca.variable.name) }
                }
                // FR2 (David 24 Dec 2026): an argument that is \$nothing because its evaluation raised an ERROR (e.g. a property that could not be read)
                // gives no second ERROR when no constructor fits, the first one reports the cause
                val argumentFailed = args.any { it.isNothing } && errorsRaised() > errorsBefore
                val (constructor, constructorArgs) = constructorArgumentsFor(
                    expression, typeDef, expression.constructorArguments.map { it.variable.name }, args, expression.constructorArguments.map { it.isReference },
                    reportNotFound = argumentFailed.not(), typeArgs = typeArgs
                ) ?: return objectGraph.nothing() // EC3: the issue is already reported
                // E-New, 'Defaults' (David 30 Dec 2026: agl evaluates left-out defaults at creation, for every kind of object): each parameter of the
                // chosen constructor that is left out gets its default, evaluated after the given arguments, in parameter order, with no variables and
                // no '\$self', under the creation's type arguments (U3); a nullable parameter type (after the type arguments are put in) is a catch point (DP32.8)
                val subst = typeArgumentMapOf(typeDef, typeArgs)
                val allArgs = constructorArgs.toMutableMap()
                constructor?.parameters?.forEach { p ->
                    val default = p.defaultValue
                    if (null != default && p.name.value !in constructorArgs) {
                        allArgs[p.name.value] = withTypeParameterBinding(subst) {
                            catchFailureIf({ p.typeInstance.withTypeArguments(subst).isNullable }) { eval(EvaluationContext.of(emptyMap()), parsedDefault(default)) }
                        }
                    }
                }
                // the qualified name of the type found, so the object graph makes an object of that type (EP49)
                val byReflection = objectGraph as? ObjectGraphAccessorMutatorByReflection
                byReflection?.initialisersRunByCaller = true
                val created = createStructureValue(typeDef.qualifiedName, allArgs, typeArgs)
                byReflection?.initialisersRunByCaller = false
                // E-New, issue #84 (W15 ii, TE2-TE4, K2, A4): an object made by agl gets its initialisers, supertypes first, each evaluated with the
                // arguments (given and defaults) and the properties initialised before it, no '\$self', under the creation's type arguments as seen by the
                // declaring type; a Kotlin constructor does its own (TE7)
                if (typeDef is StructuredType && created.self is net.akehurst.language.asm.api.AsmStructure) {
                    val order = net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOrder(typeDef)
                    if (order.isNotEmpty()) {
                        val createdType = typeDef.type(typeArgs.map { it.asTypeArgument })
                        val env = allArgs.toMutableMap()
                        for ((name, decl) in order) {
                            val e = net.akehurst.language.types.processor.TypesDefiningExpressions.parse(decl.initialiser!!) ?: continue
                            val owner = decl.owner
                            val binding = when {
                                owner == typeDef -> subst
                                owner.typeParameters.isEmpty() || typeArgs.isEmpty() -> emptyMap()
                                else -> createdType.viewsAsSupertype(owner).firstOrNull()?.let { v -> owner.typeParameters.zip(v.typeArguments.map { it.type }).toMap() } ?: emptyMap()
                            }
                            val v = withTypeParameterBinding(binding) { eval(EvaluationContext.of(env.toMap()), e) }
                            env[name] = v
                            objectGraph.setProperty(created, name, v)
                        }
                    }
                }
                // E-New (Part II, recheck R2): then the opposites of the new object's ends
                // DP80a: refused while the expression only asks (the ERROR is given): the creation fails, nothing is changed
                if (typeDef is StructuredType && false == byReflection?.writeOppositesOfNew(typeDef, created.self)) throw EvaluationFailedException("end write refused while asking")
                created
            }

            else -> issueErrorReturnNothing(expression, ExpressionsIssues.EXP_122_NOT_CREATABLE, "Cannot create an object of type '${typeDef.qualifiedName.value}', it is not a data type or value type")
        }
    }

    /**
     * Chooses the declared constructor of typeDef for the given constructor arguments,
     * first by parameter name, otherwise by position.
     * Returns the arguments keyed by parameter name.
     * With no arguments: a declared 0 parameter constructor is required, unless the type declares no constructors.
     * A parameter with a default value may be left out (MA5); E-New evaluates its default (see [constructObjectInternal]).
     * Returns the constructor chosen (null if the type declares none) with the arguments given.
     */
    private fun constructorArgumentsFor(
        expression: CreateObjectExpression,
        typeDef: TypeDefinition,
        argNames: List<String>,
        args: List<TypedObject>,
        argIsReference: List<Boolean> = argNames.map { false },
        reportNotFound: Boolean = true,
        typeArgs: List<TypeInstance> = emptyList()
    ): Pair<ConstructorDefinition?, Map<String, TypedObject>>? {
        // DP32.8: parameter types with the creation's type arguments put in
        val subst = typeArgumentMapOf(typeDef, typeArgs)
        // RQ3 (David 23 Dec 2026): '&p := e' for a parameter that defines a 'ref' property gives its reference (a name or a reference),
        // so e need not conform to the property type; as the type resolver checks it (referenceAssignmentIssueOrNull)
        val isRefByName = argNames.zip(argIsReference).toMap()
        val conforms = { a: TypedObject, p: net.akehurst.language.types.api.ParameterDeclaration ->
            val pd = p.property
            when {
                true == isRefByName[p.name.value] && null != pd && pd.isReference ->
                    null == ExpressionTypeResolver.referenceAssignmentIssueOrNull(true, a.type, pd, typeDef.qualifiedName.value)
                else -> constructorArgumentConforms(a.type, p.typeInstance.withTypeArguments(subst))
            }
        }
        val constructors = when (typeDef) {
            is DataType -> typeDef.constructors
            is ValueType -> typeDef.constructors
            else -> emptyList()
        }
        val declared = { constructors.joinToString { c -> "(${c.parameters.joinToString { p -> "${p.name.value}: ${p.typeInstance.signature(null, 0)}" }})" } }
        // Q26 (David 2 January 2027, Part II 'Which constructor'): the constructor is the one whose parameter names include every argument name
        // written and whose parameters without a default are all written, as the type resolver chose it; it does not depend on the argument types
        // or values, nor on the order of declaration (the type resolver reports none or several statically; here they fail the creation)
        if (constructors.isEmpty()) {
            return if (args.isEmpty()) Pair(null, emptyMap()) else {
                if (reportNotFound) issueError(expression, ExpressionsIssues.EXP_123_CONSTRUCTOR_NOT_FOUND, "Type '${typeDef.qualifiedName.value}' declares no constructor, so it takes no arguments (${argNames.joinToString()})")
                null
            }
        }
        val argsByName = argNames.zip(args).toMap()
        val fitting = constructors.filter { cons ->
            argsByName.keys.all { n -> cons.parameters.any { it.name.value == n } } && cons.parameters.all { p -> argsByName.containsKey(p.name.value) || null != p.defaultValue }
        }
        val chosen = fitting.singleOrNull() ?: run {
            if (reportNotFound) issueError(
                expression, ExpressionsIssues.EXP_123_CONSTRUCTOR_NOT_FOUND,
                when {
                    fitting.isEmpty() -> "Constructor not found for '${typeDef.qualifiedName.value}' with arguments (${argNames.zip(args).joinToString { (n, a) -> "$n: ${a.type.signature(null, 0)}" }}), declared constructors are: ${declared()}"
                    else -> "${fitting.size} constructors of '${typeDef.qualifiedName.value}' take the arguments (${argNames.joinToString()}), declared constructors are: ${declared()}"
                }
            )
            return null
        }
        chosen.parameters.firstOrNull { p -> argsByName[p.name.value]?.let { a -> conforms(a, p).not() } ?: false }?.let { p ->
            if (reportNotFound) issueError(
                expression, ExpressionsIssues.EXP_123_CONSTRUCTOR_NOT_FOUND,
                "Constructor argument '${p.name.value}' of '${typeDef.qualifiedName.value}' has type '${p.typeInstance.withTypeArguments(subst).signature(null, 0)}' but the value has type '${argsByName[p.name.value]!!.type.signature(null, 0)}'"
            )
            return null
        }
        return Pair(chosen, chosen.parameters.filter { argsByName.containsKey(it.name.value) }.associate { p -> Pair(p.name.value, argsByName[p.name.value]!!) })
    }

    /**
     * conformsTo is covariant in the type arguments,
     * in addition, if either type has no type arguments (e.g. parameter type 'List'), only the type definitions are compared
     */
    /**
     * EP77 (David 2026-12-22): a collection argument is matched on its collection type only (e.g. List with List),
     * not on its element types: a collection created in an expression does not know its element type at run time (E8),
     * the element types are checked statically.
     */
    private fun constructorArgumentConforms(argType: TypeInstance, paramType: TypeInstance): Boolean = when {
        // a type parameter with no type argument given: any value fits (the argument is checked statically)
        null == paramType.resolvedDefinitionOrNull -> true
        argType.conformsTo(paramType) -> true
        argType.resolvedDefinition is CollectionType && paramType.resolvedDefinition is CollectionType -> argType.resolvedDefinition.conformsTo(paramType.resolvedDefinition)
        argType.typeArguments.isEmpty() || paramType.typeArguments.isEmpty() -> argType.resolvedDefinition.conformsTo(paramType.resolvedDefinition)
        else -> false
    }

    /**
     * Sets the properties of [self] by [propertyAssignments], each value evaluated by [eval] and stored by [setProperty].
     * Before it is stored, the assignment is checked against the declaration of the property in the run-time type of [self]
     * (Part I Q5, Part IV L2 and P4; findings F6, F7), see [storeIssueOrNull]: if it fails, an ERROR, and the property is not set
     * (the object is unchanged by that assignment); the other assignments are still made.
     * [modifiesExisting]: self was made before, by another rule of the same run (an asm-transform modify rule or modify clause),
     * so its type may be a subtype of the one the assignments were checked against statically.
     */
    private inline fun propertyAssignmentBlockInternal(
        evc: EvaluationContext,
        self: TypedObject,
        propertyAssignments: List<VariableAssignmentStatement>,
        modifiesExisting: Boolean,
        eval: (evc: EvaluationContext, expression: Expression) -> TypedObject,
        setProperty: (obj: TypedObject, name: String, value: TypedObject) -> Unit
    ) {
        when {
            objectGraph.isNothing(self) -> Unit // no object was created (an error issue is given), so no properties to set
            else -> {
                val runtimeType = runtimeTypeOf(self)
                propertyAssignments.forEach {
                    val value = assignedValueInternal(evc, self, it, eval)
                    storeAssignedValueInternal(runtimeType, self, it, value, modifiesExisting, setProperty)
                }
            }
        }
    }

    /** the value of the assignment [ass] to a property of [self], evaluated by [eval] (Q4: setting a nullable property is a catch point) */
    private inline fun assignedValueInternal(evc: EvaluationContext, self: TypedObject, ass: VariableAssignmentStatement, eval: (evc: EvaluationContext, expression: Expression) -> TypedObject): TypedObject =
        catchFailureIf({ propertyIsNullable(self.type, ass.variable.name) }) {
            withExpectedTupleType(ass.rhs, { self.type.allResolvedProperty.firstOrNull { p -> p.name.value == ass.variable.name }?.typeInstance }) { eval(evc, ass.rhs) }
        }

    /** stores [value], the value of the assignment [ass], in [self] by [setProperty] if the store check allows it, else an ERROR (see [storeIssueOrNull]) */
    private inline fun storeAssignedValueInternal(
        runtimeType: TypeInstance, self: TypedObject, ass: VariableAssignmentStatement, value: TypedObject, modifiesExisting: Boolean,
        setProperty: (obj: TypedObject, name: String, value: TypedObject) -> Unit
    ) {
        val issue = storeIssueOrNull(runtimeType, ass, value, modifiesExisting)
        if (null == issue) {
            valueForCreatedObject(ass.rhs, value, self, ass.variable.name)
            setProperty(self, ass.variable.name, value)
        } else {
            issueError(ass, issue.first, issue.second)
        }
    }

    /**
     * One assignment of a property assignment block, in two parts, for an m2m run that sets a value later (value lookups, DP110a):
     * the value of [ass] for [self], evaluated as [propertyAssignmentBlock] does
     */
    fun assignedValue(evc: EvaluationContext, self: TypedObject, ass: VariableAssignmentStatement): TypedObject =
        assignedValueInternal(evc, self, ass) { c, x -> evaluateExpression(c, x) }

    /** see [assignedValue]: stores [value], the value of [ass], in [self] as [propertyAssignmentBlock] does (store check, then set) */
    fun storeAssignedValue(self: TypedObject, ass: VariableAssignmentStatement, value: TypedObject) {
        if (objectGraph.isNothing(self)) return
        storeAssignedValueInternal(runtimeTypeOf(self), self, ass, value, false) { o, n, v -> o.setProperty(n, v) }
    }

    suspend fun assignedValueSuspend(evc: EvaluationContext, self: TypedObject, ass: VariableAssignmentStatement): TypedObject =
        assignedValueInternal(evc, self, ass) { c, x -> evaluateExpressionSuspend(c, x) }

    suspend fun storeAssignedValueSuspend(self: TypedObject, ass: VariableAssignmentStatement, value: TypedObject) {
        if (objectGraph.isNothing(self)) return
        storeAssignedValueInternal(runtimeTypeOf(self), self, ass, value, false) { o, n, v -> o.setPropertySuspend(n, v) }
    }

    /**
     * the run-time type of [obj]: the type its value has in the object graph, or the type [obj] carries when that is
     * of the same definition (it may give the type arguments the object was created with)
     */
    private fun runtimeTypeOf(obj: TypedObject): TypeInstance {
        val rt = objectGraph.typeFor(objectGraph.untyped(obj), obj.type)
        return when {
            rt.resolvedDefinitionOrNull == obj.type.resolvedDefinitionOrNull -> obj.type
            else -> rt
        }
    }

    /**
     * The check of the assignment [ass] of [value] to an object whose run-time type is [runtimeType] (findings F6, F7), the ERROR and its message, or null if it may be stored.
     * - [modifiesExisting] (Part IV L2): the run-time declaration of the property must not be derived or 'idn', nor a property of a value type
     *   (a subtype may redefine a stored 'val' as derived; static checks see only the type named in the modify rule or clause).
     * - the store check (Part I Q5, Part IV P4): the value must fit the type of the property in [runtimeType], with its type arguments
     *   (a subtype may redefine a 'val' with a narrower type, W6: 'data A { val p: Any }', 'data B : A { val p: String }', 'modify (x) { u: A -> p := 1 }' on a B).
     *   Not checked: '&p := e' (the reference of a 'ref' property, stored as given), a property derived from a grammar (it may be given a name,
     *   EP36/EP43), and a property type with type parameters the run-time type does not give.
     */
    private fun storeIssueOrNull(runtimeType: TypeInstance, ass: VariableAssignmentStatement, value: TypedObject, modifiesExisting: Boolean): Pair<LanguageIssueDefinition, String>? {
        val name = ass.variable.name
        val pd = resolvedPropertiesOf(runtimeType)[name] ?: return null // not a property: reported statically
        val owner = qualifiedSignature(runtimeType)
        if (modifiesExisting) {
            val why = when {
                pd.isDerived -> "derived"
                pd.isIdentity -> "'idn'"
                // issue #84 (TE5, W15 iv): an initialised 'val' is set by its initialiser only
                pd.isReadOnly && null != net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOf(pd) -> "a 'val' with an initialiser"
                runtimeType.resolvedDefinitionOrNull is ValueType -> "a property of a value type"
                else -> null
            }
            if (null != why) return Pair(ExpressionsIssues.EXP_149_PROPERTY_NOT_SETTABLE, "Property '$name' of the object being modified, a '$owner', is $why, it cannot be set; the object is unchanged")
        }
        return when {
            ass.isReference -> null
            "true" == pd.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR] -> null
            isFullyResolved(pd.typeInstance).not() -> null
            valueConformsTo(value, pd.typeInstance) -> null
            else -> Pair(
                ExpressionsIssues.EXP_150_STORE_CHECK,
                "The value of type '${qualifiedSignature(value.type)}' does not fit property '$name' of type '${qualifiedSignature(pd.typeInstance)}' of the object, a '$owner'; the property is not set"
            )
        }
    }

    // the resolved properties of each run-time type met by [storeIssueOrNull], by name: computing them is costly for types with many properties
    // (an immutable map replaced as a whole, so a read from another thread sees either the old or the new map)
    // (keyed by the definition too: a type instance written with a simple name is equal to another of that name in another namespace)
    private var _resolvedPropertiesByType: Map<Pair<TypeDefinition, TypeInstance>, Map<String, PropertyDeclarationResolved>> = emptyMap()

    private fun resolvedPropertiesOf(type: TypeInstance): Map<String, PropertyDeclarationResolved> {
        val def = type.resolvedDefinitionOrNull ?: return type.allResolvedProperty.associateBy { it.name.value }
        val key = Pair(def, type)
        return _resolvedPropertiesByType[key] ?: type.allResolvedProperty.associateBy { it.name.value }.also { _resolvedPropertiesByType = _resolvedPropertiesByType + (key to it) }
    }

    /** true if [t] and its type arguments are resolved, at any depth (no type parameter left) */
    private fun isFullyResolved(t: TypeInstance): Boolean = null != t.resolvedDefinitionOrNull && t.typeArguments.all { isFullyResolved(it.type) }
}

/**
 * The parameter name a lambda binds its argument to: the declared parameter, or 'it' if there is none.
 */
internal fun lambdaParameterName(expression: LambdaExpression): String =
    expression.variables.firstOrNull() ?: "it"

/**
 * The values a lambda binds its parameters to. A lambda with one parameter (or none, 'it') binds it to its argument.
 * A lambda with more than one parameter, e.g. '{ el, acc -> ... }' as given to List.foldRight, is invoked with one argument,
 * the list of the values of its parameters, in order.
 */
internal fun lambdaBindings(expression: LambdaExpression, arg: TypedObject): Map<String, TypedObject> = when {
    expression.variables.size <= 1 -> mapOf(lambdaParameterName(expression) to arg)
    else -> {
        val values = mutableListOf<TypedObject>()
        arg.forEachIndexed { _, v -> values.add(v) }
        check(values.size == expression.variables.size) { "Lambda with parameters ${expression.variables} is given ${values.size} values" }
        expression.variables.zip(values).toMap()
    }
}

/**
 * The comparison operators '<', '<=', '>', '>=' on Integer and Real values (an Integer is compared with a Real as a Real),
 * on String values (lexicographic, as Kotlin String.compareTo), and on Timestamp values (earlier is less).
 */
internal fun evaluateComparisonOperator(objectGraph: ObjectGraphAccessorMutatorCommon, lhs: TypedObject, op: String, rhs: TypedObject): TypedObject {
    val isNumber = { o: TypedObject -> o.type.conformsTo(StdLibDefault.Integer) || o.type.conformsTo(StdLibDefault.Real) }
    val isString = { o: TypedObject -> o.type.conformsTo(StdLibDefault.String) }
    val isTimestamp = { o: TypedObject -> o.type.conformsTo(StdLibDefault.Timestamp) }
    return when {
        (isNumber(lhs) && isNumber(rhs)) || (isString(lhs) && isString(rhs)) || (isTimestamp(lhs) && isTimestamp(rhs)) -> {
            val lhsv = objectGraph.untyped(lhs)
            val rhsv = objectGraph.untyped(rhs)
            val cmp = when {
                lhsv is String && rhsv is String -> lhsv.compareTo(rhsv)
                lhsv is Long && rhsv is Long -> lhsv.compareTo(rhsv)
                lhsv is Instant && rhsv is Instant -> lhsv.compareTo(rhsv)
                else -> (lhsv as Number).toDouble().compareTo((rhsv as Number).toDouble())
            }
            val res = when (op) {
                "<" -> cmp < 0
                "<=" -> cmp <= 0
                ">" -> cmp > 0
                ">=" -> cmp >= 0
                else -> error("Not a comparison operator '$op'")
            }
            objectGraph.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, res)
        }

        else -> {
            objectGraph.issues.error(null, ExpressionsIssues.EXP_110_OPERATOR_VALUE_TYPES, "'$op' not supported for types '${lhs.type.qualifiedTypeName}' and '${rhs.type.qualifiedTypeName}'")
            objectGraph.nothing()
        }
    }
}

/**
 * Q4 (David 25 Dec 2026, failed casts propagate as an exception internal to the interpreter, David 26 Dec 2026):
 * an evaluation failed (e.g. a failed 'as'); its ERROR issue is already reported.
 * It is caught by the interpreter at the nearest catch point (a position whose static expected type is nullable, the value is then \$nothing)
 * or at the outermost evaluation, so it never leaves the interpreter.
 */
internal class EvaluationFailedException(message: String) : RuntimeException(message)

/** DP80a: the std methods whose lambda is a predicate, evaluated as an expression that only asks */
private val PREDICATE_METHODS = setOf(METHOD_FILTER, METHOD_COUNT)

/**
 * The error value ε of an evaluation that failed with no catch point, kept where a later evaluation may read it (e.g. the value of a parse node
 * whose transform rule failed, Part IV, Def. Evaluation). Reading it fails that evaluation too, silently: one error per failure (David 31 Dec 2026).
 */
internal object EvaluationFailure {
    override fun toString(): String = "<failed>"
}
