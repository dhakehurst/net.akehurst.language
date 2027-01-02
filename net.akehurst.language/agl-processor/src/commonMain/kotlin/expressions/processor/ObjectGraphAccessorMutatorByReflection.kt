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

package net.akehurst.language.expressions.processor

import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.reference.asm.IdentityDefinitions
import net.akehurst.language.reference.asm.CrossReferenceLookup
import net.akehurst.language.reference.asm.ObjectIdentities
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.types.asm.parameterHasDefault
import net.akehurst.kotlinx.utils.ReferenceKey
import kotlin.reflect.KProperty
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolvableReference
import kotlin.coroutines.cancellation.CancellationException
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.kotlinx.collections.toOrderedSet
import net.akehurst.kotlinx.collections.toMutableOrderedSet
import net.akehurst.kotlinx.collections.toMutableBag
import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.kotlinx.reflect.reflect
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.agl.simple.IdentityMap
import net.akehurst.language.asm.api.AsmList
import net.akehurst.language.asm.api.AsmNothing
import net.akehurst.language.asm.api.AsmPrimitive
import net.akehurst.language.asm.simple.isStdString
import net.akehurst.language.asm.api.AsmListSeparated
import net.akehurst.language.asm.simple.AsmListSimple
import net.akehurst.language.asm.simple.AsmListSeparatedSimple
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.AsmValue
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.api.ReferenceLocator
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.asm.simple.raw
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.kotlinx.collections.transitiveClosure
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.*
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.*
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.jvm.JvmOverloads
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty
import kotlin.reflect.KMutableProperty0
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.time.Instant

/**
 * Kotlin objects by reflection, with AsmStructures for types that have no class (mapping redesign S3):
 * made of an [AsmSimpleMapping] and a [ReflectionMapping], asked in that order (D7, D8).
 * Association link ends are held in a link store.
 */
class ExternalGetterByReflection(
    val typesDomain: TypesDomain,
    /** pairs of (types namespace, Kotlin package), see [ReflectionMapping] (D3) */
    packageRules: List<Pair<String, String>> = emptyList()
) : ExternalGetter {

    val asmSimpleMapping = AsmSimpleMapping(typesDomain)
    val reflectionMapping = ReflectionMapping(typesDomain, packageRules)
    val mappingPolicy = ObjectMappingPolicy(listOf(asmSimpleMapping, reflectionMapping))

    /**
     * the value of a handled answer; a failed one is thrown (as an IllegalStateException), as an ExternalGetter has no issues:
     * an accessor-mutator reports it as an ERROR (BT2). Used by an accessor-mutator, its mappings are asked directly (see [ExternalGetterMapping]),
     * which gives it their issues.
     */
    private fun <T> valueOf(r: Mapped<T>, ifNotMine: () -> T): T = when (r) {
        is Mapped.Handled -> r.value
        is Mapped.Failed -> throw IllegalStateException(r.message, r.cause)
        Mapped.NotMine -> ifNotMine()
    }

    override fun typeFor(obj: Any, ifNotFound: TypeInstance): TypeInstance =
        valueOf(mappingPolicy.first { it.typeOf(obj, ifNotFound) }) { ifNotFound }

    /** by reflection, else (a DataType with no class) an AsmStructure */
    override fun createStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any? {
        val typeDef = typesDomain.findTypeByQualifiedNameOrNull(qualifiedName) ?: error("Type Definition for '${qualifiedName.value}' not found.")
        val args = nullAsNothing(constructorArgs)
        return valueOf(reflectionMapping.create(typeDef, args)) { (asmSimpleMapping.create(typeDef, args) as Mapped.Handled).value }
    }

    override fun getProperty(obj: Any, propertyName: String): Any? =
        valueOf(mappingPolicy.first { it.getProperty(obj, null, null, propertyName) }) { null } // not mine: not reached, reflection handles every non Asm object

    override fun setProperty(obj: Any, propertyName: String, isReference: Boolean, value: Any?) {
        valueOf(mappingPolicy.first { it.setProperty(obj, null, null, propertyName, isReference, value) }) { }
    }

    /** may be overridden to create object from suspending source */
    override suspend fun createStructureSuspend(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any? =
        createStructure(qualifiedName, constructorArgs)

    /** may be overridden to get property from suspending source */
    override suspend fun getPropertySuspend(obj: Any, propertyName: String): Any? =
        getProperty(obj, propertyName)

    private val _links = AssociationLinkStore()

    override fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Any? = _links.get(association, end, obj)
    override fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) = _links.set(association, end, obj, value)

    /** may be overridden to set property on suspending source */
    override suspend fun setPropertySuspend(obj: Any, propertyName: String, isReference: Boolean, value: Any?) =
        setProperty(obj, propertyName, isReference, value)
}

/**
 * An accessor-mutator over AsmStructures (D9 default for the analysers, asm_builder and FormatterOverAsmSimple):
 * the [ObjectMappingPolicy.Companion.asmSimple] policy, or, if an [externalGetter] is given, that ExternalGetter (as before S6).
 */
fun objectGraphSimpleAsm(
    typesDomain: TypesDomain,
    crossRefs: CrossReferenceDomain?,
    issues: IssueHolder,
    locationMap: LocationMap,
    externalGetter: ExternalGetter? = null,
    functionLib: FunctionLib = StdFunctionLib
): ObjectGraphAccessorMutatorByReflection = when (externalGetter) {
    null -> ObjectGraphAccessorMutatorByReflection(typesDomain, issues, locationMap, ObjectMappingPolicy.asmSimple(typesDomain, crossRefs, locationMap), functionLib, crossRefs)
    else -> ObjectGraphAccessorMutatorByReflection(typesDomain, issues, locationMap, externalGetter, functionLib, crossRefs)
}

/**
 * Accesses and mutates objects through a chain of mappings (mapping redesign):
 * std values, AsmStructure types by name and the bindings given with the types builder (also those of the std types) come first,
 * then the mappings of the [mappingPolicy] (S6-Q1).
 * Association-owned ends are held in this accessor-mutator's own link store, unless a mapping handles them (R7).
 */
open class ObjectGraphAccessorMutatorByReflection protected constructor(
    /** shared by all the fronts made with [withIssues] (A2) */
    protected val core: Core,
    issues: IssueHolder
) : ObjectGraphAccessorMutatorCommonByReflectionAbstract<Any>(core.sharedState, issues), ObjectGraphAccessorMutator {

    /**
     * What all the fronts of this accessor-mutator share (A2, 22 Dec 2026): the types, location map and created structures ([sharedState]),
     * the mapping policy, the function library, the references definition, the ExternalGetter (if any) and the association link store.
     * A mapping holds no issues (A1), so the mappings are shared too.
     */
    class Core(
        val sharedState: ObjectGraphSharedState<Any>,
        val mappingPolicy: ObjectMappingPolicy,
        val functionLib: FunctionLib,
        val crossReferenceDomain: CrossReferenceDomain?,
        val externalGetter: ExternalGetter?
    ) {
        /** association-owned ends not handled by a mapping (R7) */
        internal val links = AssociationLinkStore()

        /** identity design v5.1 rule 1: the identity definitions of the types, from the references definition if known, else only 'idn' properties */
        internal val identityDefinitions: IdentityDefinitions by lazy {
            when (val crd = crossReferenceDomain) {
                null -> IdentityDefinitions(emptyList())
                else -> CrossReferenceLookup(crd, sharedState.typesDomain).identityDefinitions
            }
        }

        /**
         * Part I, moving out of a temporary (review A8): the properties that any identity definition of the domain reads, by declaration,
         * through any path (the definition thread, 1 Jan 2027: not only the owner's own identity definition)
         */
        internal val identityReadPlaces: net.akehurst.language.reference.asm.IdentityReadPlaces by lazy {
            val defs = mutableListOf<net.akehurst.language.reference.asm.IdentityDefinition>()
            sharedState.typesDomain.allDefinitions.forEach { td ->
                if (td is StructuredType) identityDefinitions.definitionFor(td)?.let { d -> if (defs.none { it === d }) defs.add(d) }
            }
            net.akehurst.language.reference.asm.IdentityReadPlaces(defs)
        }

        /** computes identities (rules 2, 3, 6), made by the first front that asks, reading quietly (a failure gives no identity) */
        internal var objectIdentities: ObjectIdentities? = null

        /** as [objectIdentities], keeping what it computes with the AsmStructures, for [objectConstructed] */
        internal var objectIdentitiesKept: ObjectIdentities? = null
        internal val builderBindingMapping = BuilderBindingMapping()

        /** DP78a: the required single ends emptied in the current step, or on objects built in it, tested by [endOfStep] */
        internal val stepRequiredEnds = mutableListOf<Pair<Any, EndOfAssociation>>()

        /** the owned places that have held an object that is not an AsmStructure (an AsmStructure keeps its own) */
        internal val ownerPlaces = IdentityMap<Any, List<Pair<Any, String>>>()

        /** the current step (0: no step is running), see [beginStep] */
        internal var currentStep: Long = 0

        /** for objects that are not AsmStructures: the step that built them, and those found in a domain */
        internal val builtInStep = IdentityMap<Any, Long>()
        internal val inDomain = net.akehurst.language.agl.simple.IdentitySet<Any>()

        /** value lookups (W14): the search installed by resolution, null before it */
        internal var valueLookupSearch: net.akehurst.language.objectgraph.api.ValueLookupSearch? = null

        /** the roots of the current step's domain ([beginStep]); the domain a lookup searches outside [withValueLookupDomain] */
        internal var stepRoots: List<Any> = emptyList()

        /** DP105a: the domains given by [withValueLookupDomain], innermost last */
        internal val lookupDomains = mutableListOf<List<Any>>()

        /** E-PropD's set R for lookups: the (value, lookup property) pairs being read, re-entry tested by == (value equality) */
        internal val lookupsBeingRead = mutableListOf<Pair<Any, String>>()

        /** DP106a: the number of lookup property reads so far ([lookupReadCount]) */
        internal var lookupReads: Long = 0

        /** DP109a: the types of the lookup properties read while [recordingLookupReads] runs, null outside it */
        internal var lookupReadLog: MutableList<TypeInstance>? = null

        /** DP110a, S10: the properties whose value waits for a lookup ([markPendingProperty]), by object (identity) */
        internal val pendingProperties = net.akehurst.language.agl.simple.IdentityMap<Any, MutableSet<String>>()

        /** DP115a, A9: the objects being replaced ([markReplaced]), each with the objects under it when it was marked (itself included) */
        internal val replacedSubtrees = net.akehurst.language.agl.simple.IdentityMap<Any, List<Any>>()

        /** DP115a, A9: all objects of [replacedSubtrees], each with the number of marked subtrees it is in */
        internal val underReplaced = net.akehurst.language.agl.simple.IdentityMap<Any, Int>()

        /** DP110a, S10: the number of reads of pending properties so far ([pendingReadCount]) */
        internal var pendingReads: Long = 0

        /** DP113a: the take-outs of implicit moves made in the current step, tested by [endOfStep]; an undo (DP81a) removes its own */
        internal val stepTakeOuts = mutableListOf<TakeOut>()

        /** DP81a with implicit moves: the order in which the objects of the current step were built, to find those built in a caught part */
        internal var allocationCount: Long = 0

        /** DP80a: while an expression only asks, the allocation count when the outermost asking expression began (objects up to it existed before), else -1 */
        internal var askingSince: Long = -1
        internal val allocation = IdentityMap<Any, Long>()

        /** DP112b: an m2m run, where an object moves only inside the expression evaluation that built it and its old owner ([beginStep]) */
        internal var movesOnlyWithinEvaluation = false

        /** DP112b: the expression evaluations of the current step are counted; an object built by one records its number (0: built by none) */
        internal var evaluationCount: Long = 0

        /**
         * DP112b: the outermost expression evaluation running, shared by all fronts (m2m writes may come through any front of the call;
         * the units of an m2m run do not interleave), its depth, and the evaluation whose result the write being made stores ([beginStoringResultOf])
         */
        internal var currentEvaluation: Long = 0
        internal var evaluationDepth: Int = 0
        internal var storingEvaluation: Long = 0
        internal val builtInEvaluation = IdentityMap<Any, Long>()

        /** DP112b: the objects built by an evaluation that an object it did not build can reach */
        internal val reachedFromOutside = net.akehurst.language.agl.simple.IdentitySet<Any>()
    }

    private companion object {
        /** steps are numbered over all accessor-mutators, so that an object built in one step is told apart from those of another */
        private var lastStep: Long = 0
    }

    constructor(
        typesDomain: TypesDomain,
        issues: IssueHolder,
        locationMap: LocationMap,
        mappingPolicy: ObjectMappingPolicy,
        functionLib: FunctionLib = StdFunctionLib,
        /** the references definition of the objects, for their declared global identities ('globally-identify') */
        crossReferenceDomain: CrossReferenceDomain? = null
    ) : this(Core(ObjectGraphSharedState(typesDomain, locationMap), mappingPolicy, functionLib, crossReferenceDomain, null), issues)

    /**
     * Over an [externalGetter] (as before S6): the ExternalGetter handles every request but method calls,
     * which reflection handles for Kotlin objects; association-owned ends are held by the ExternalGetter.
     */
    @JvmOverloads //ensure the Java has overloads using the default values
    constructor(
        typesDomain: TypesDomain,
        issues: IssueHolder,
        locationMap: LocationMap,
        externalGetter: ExternalGetter = ExternalGetterByReflection(typesDomain),
        functionLib: FunctionLib = StdFunctionLib,
        crossReferenceDomain: CrossReferenceDomain? = null
    ) : this(
        Core(ObjectGraphSharedState(typesDomain, locationMap), ObjectMappingPolicy.ofExternalGetter(typesDomain, externalGetter), functionLib, crossReferenceDomain, externalGetter),
        issues
    )

    val mappingPolicy: ObjectMappingPolicy get() = core.mappingPolicy
    override val functionLib: FunctionLib get() = core.functionLib
    val crossReferenceDomain: CrossReferenceDomain? get() = core.crossReferenceDomain

    /**
     * A new front over the same [core] that reports to [issues] (A2). A subclass that adds behaviour should override this to make a front of its own class.
     */
    override fun withIssues(issues: IssueHolder): ObjectGraphAccessorMutator = ObjectGraphAccessorMutatorByReflection(core, issues)

    /**
     * the answer of a mapping, with its issues reported to this front's issues: a failed answer is reported as an ERROR
     * (its cause as the issue's data) and is handled with [failedValue] (Unit, the value \$nothing, for a value) (A1)
     */
    private fun <T> reported(obj: Any?, answer: Mapped<T>, failedValue: T): Mapped<T> = when (answer) {
        is Mapped.Handled -> {
            if (answer.issues.isNotEmpty()) {
                val loc = obj?.let { locationMap[it] }
                answer.issues.forEach { issues.raise(it.kind, loc, null, it.message, data = it.data) }
            }
            answer
        }

        is Mapped.Failed -> {
            issueError(obj, ExpressionsIssues.EXP_130_MAPPING_FAILED, answer.message, answer.cause)
            Mapped.Handled(failedValue)
        }

        Mapped.NotMine -> answer
    }

    /** asks the [chain], see [reported] */
    private inline fun ask(obj: Any?, request: (mapping: ObjectMapping) -> Mapped<Any?>): Mapped<Any?> = reported(obj, chain.first(request), Unit)
    private suspend inline fun askSuspend(obj: Any?, crossinline request: suspend (mapping: ObjectMapping) -> Mapped<Any?>): Mapped<Any?> =
        reported(obj, chain.firstSuspend { request(it) }, Unit)

    private inline fun askUnit(obj: Any?, request: (mapping: ObjectMapping) -> Mapped<Unit>): Mapped<Unit> = reported(obj, chain.first(request), Unit)
    private suspend inline fun askUnitSuspend(obj: Any?, crossinline request: suspend (mapping: ObjectMapping) -> Mapped<Unit>): Mapped<Unit> =
        reported(obj, chain.firstSuspend { request(it) }, Unit)

    private val _identityInterpreter by lazy { ExpressionsInterpreterOverTypedObjectCombined(this) }

    // --- issue #84: defining expressions on objects created by agl (AsmStructures); a Kotlin object uses its Kotlin implementation (TE7) ---
    private val _definingInterpreter by lazy { ExpressionsInterpreterOverTypedObjectCombined(this) }

    /** TE6, TE10a, E-PropD/E-Call's set R: the (object, member) pairs being read, a derived property by name, a parameterless method as 'name()' */
    private val _membersBeingRead = mutableListOf<Pair<Any, String>>()

    private fun withMemberRead(obj: AsmStructure, member: String, body: () -> TypedObject): TypedObject {
        if (_membersBeingRead.any { it.first === obj && it.second == member }) return issueErrorReturnNothing(
            null, ExpressionsIssues.EXP_153_MEMBER_REENTERED,
            "Reading '$member' of '${obj.typeName.value}'  leads back to reading it again on the same object"
        )
        _membersBeingRead.add(Pair(obj, member))
        try {
            return body()
        } finally {
            _membersBeingRead.removeAt(_membersBeingRead.lastIndex)
        }
    }

    /**
     * TE6, TE8: a derived property read on an AsmStructure: its derivation (of the object's run-time declaration) evaluated on the object, each time.
     * Without a derivation: a run-time ERROR, unless the structure holds a value of that name (set by whoever built it), which is read as before.
     */
    private fun derivedOnAglObject(tobj: TypedObject, obj: AsmStructure, property: PropertyDeclarationResolved, propertyName: String): TypedObject? {
        val derivation = net.akehurst.language.types.processor.TypesDefiningExpressions.derivationOf(property)
        return when {
            null != derivation -> {
                val e = net.akehurst.language.types.processor.TypesDefiningExpressions.parse(derivation)
                    ?: return issueErrorReturnNothing(null, ExpressionsIssues.EXP_152_DERIVED_WITHOUT_DERIVATION, "The derivation of '$propertyName' does not parse: '$derivation'")
                // DP80a: a derivation only asks
                withMemberRead(obj, propertyName) { whileAsking { _definingInterpreter.evaluateExpression(EvaluationContext.ofSelf(tobj), e) } }
            }
            obj.property.containsKey(PropertyValueName(propertyName)) -> null
            else -> issueErrorReturnNothing(
                null, ExpressionsIssues.EXP_152_DERIVED_WITHOUT_DERIVATION,
                "Derived property '$propertyName' of '${obj.typeName.value}' has no derivation, and the object is not a Kotlin object that implements it"
            )
        }
    }

    /** TE9, TE10a: the body of a method called on an AsmStructure, evaluated with '\$self' and the arguments (left-out ones take their defaults, DP32.10a) */
    private fun bodyOnAglObject(tobj: TypedObject, obj: AsmStructure, method: MethodDefinitionResolved, body: String, args: List<TypedObject>): TypedObject {
        val e = net.akehurst.language.types.processor.TypesDefiningExpressions.parse(body)
            ?: return issueErrorReturnNothing(null, ExpressionsIssues.EXP_151_METHOD_WITHOUT_BODY, "The body of method '${method.name.value}' does not parse: '$body'")
        val params = method.original.parameters
        val values = params.mapIndexedNotNull { i, p ->
            val v = args.getOrNull(i) ?: method.original.firstDeclarationsOfDefault(i).firstOrNull()?.parameters?.get(i)?.defaultValue?.let { d ->
                _definingInterpreter.evaluateStr(EvaluationContext.of(emptyMap()), d)
            }
            v?.let { Pair(p.name.value, it) }
        }.toMap()
        val ctx = EvaluationContext.ofSelf(tobj, values)
        return when {
            params.isEmpty() -> withMemberRead(obj, "${method.name.value}()") { _definingInterpreter.evaluateExpression(ctx, e) }
            else -> _definingInterpreter.evaluateExpression(ctx, e)
        }
    }

    /**
     * W15 (ii), TE2-TE4, K2: the initialisers of a created AsmStructure, supertypes first, each evaluated with the constructor arguments and the
     * properties initialised before it (no '\$self'), then set on the object
     */
    /**
     * set by the interpreter's E-New just before it asks for an object to be created: it runs the initialisers itself (in its own evaluation,
     * so a failure reaches the creation's catch point, under the creation's type arguments, A4); read and cleared by the next creation
     */
    internal var initialisersRunByCaller: Boolean = false

    /**
     * issue #84, DP121a (Part III "Initialised val"): the values the initialisers of [typeDef] (supertypes first) give for the constructor values [args],
     * without building an object; an initialised property that [args] already gives (a template's value, for an identity) keeps that value.
     * Used to compute the identity an object would have before it is built.
     */
    fun initialiserValuesFor(typeDef: TypeDefinition, args: Map<String, TypedObject>): Map<String, TypedObject> {
        val order = net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOrder(typeDef)
        if (order.isEmpty()) return emptyMap()
        val env = args.toMutableMap()
        val result = mutableMapOf<String, TypedObject>()
        order.forEach { (name, decl) ->
            val v = args[name] ?: run {
                val e = net.akehurst.language.types.processor.TypesDefiningExpressions.parse(decl.initialiser!!) ?: return@forEach
                _definingInterpreter.evaluateExpression(EvaluationContext.of(env), e)
            }
            env[name] = v
            result[name] = v
        }
        return result
    }

    private fun runInitialisers(typeDef: TypeDefinition, created: TypedObject, args: Map<String, TypedObject>) {
        val order = net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOrder(typeDef)
        if (order.isEmpty()) return
        val env = args.toMutableMap()
        order.forEach { (name, decl) ->
            val e = net.akehurst.language.types.processor.TypesDefiningExpressions.parse(decl.initialiser!!) ?: return@forEach
            val v = _definingInterpreter.evaluateExpression(EvaluationContext.of(env), e)
            env[name] = v
            setProperty(created, name, v)
        }
    }

    /** ID2 (David 15 Dec 2026): an object other than an AsmStructure stores no identity, its declared global identity is evaluated whenever needed */
    override fun globalIdentityOf(obj: TypedObject): List<String>? {
        val self = obj.self.let { if (it is AsmReference) it.value ?: it else it }
        return when (self) {
            is AsmStructure -> self.semanticQualifiedPath
            is AsmValue -> null
            else -> {
                val crd = crossReferenceDomain ?: return null
                val qn = obj.type.qualifiedTypeName
                val gid = crd.globalIdentifyingExpressionFor(typesDomain, qn).singleOrNull ?: return null
                SemanticAnalyserSimple.globalIdentityOfObject(_identityInterpreter, gid, obj).getOrNull()
            }
        }
    }

    /** identity design v5.1: the identity of [obj], kept with an AsmStructure, else computed now (held objects first) */
    override fun objectIdentityOf(obj: Any): ObjectIdentity {
        val identities = core.objectIdentities ?: ObjectIdentities(core.identityDefinitions, withIssues(IssueHolder(LanguageProcessorPhase.ALL))).also { core.objectIdentities = it }
        return identities.identityOf(obj, ObjectIdentities.Moment.END_OF_STEP)
    }

    override fun identitiesWithOwners(ownerOf: (Any) -> Any?, keep: Boolean): ObjectIdentities {
        val lookup = crossReferenceDomain?.let { CrossReferenceLookup(it, typesDomain) }
        return ObjectIdentities(
            core.identityDefinitions, withIssues(IssueHolder(LanguageProcessorPhase.ALL)),
            ownerOf = ownerOf,
            hasDeclaredScope = { t -> true == lookup?.isScopeDefinedFor(t.qualifiedName) },
            keep = keep,
            useKept = keep
        )
    }

    /** only with a references definition: without one the identity lines are not known, so nothing is kept (the identity is computed when needed) */
    override fun objectConstructed(obj: Any) {
        if (null == crossReferenceDomain || obj !is AsmStructureSimple) return
        val identities = core.objectIdentitiesKept
            ?: ObjectIdentities(core.identityDefinitions, withIssues(IssueHolder(LanguageProcessorPhase.ALL)), keep = true).also { core.objectIdentitiesKept = it }
        identities.computeAndKeep(obj, ObjectIdentities.Moment.CONSTRUCTION)
    }

    /** rule 3: true (and an ERROR) if [propertyName] is read by the identity of the object, which was built and has its identity kept */
    private fun identityPropertyWriteRefused(tobj: TypedObject, propertyName: String): Boolean {
        val o = untyped(tobj) as? AsmStructureSimple ?: return false
        val kept = o.objectIdentity ?: return false
        val def = (kept as? ObjectIdentity.Known)?.definition
            ?: typeFor(o, StdLibDefault.AnyType).resolvedDefinitionOrNull?.let { core.identityDefinitions.definitionFor(it) }
            ?: return false
        if (propertyName !in def.readProperties) return false
        issueError(
            o, ExpressionsIssues.EXP_160_IDENTITY_PROPERTY_WRITTEN,
            "Property '$propertyName' of '${o.qualifiedTypeName.value}' is read by its identity ('$def'), it cannot be written after the object is built"
        )
        return true
    }

    override fun existingGraph(roots: List<TypedObject>) {
        val untypedRoots = roots.map { untyped(it) }
        chain.mappings.forEach { reported(null, it.existingGraph(untypedRoots), Unit) }
    }

    override fun containedIn(obj: TypedObject, container: TypedObject) {
        val o = untyped(obj)
        val c = untyped(container)
        chain.mappings.forEach { reported(null, it.containedIn(o, c), Unit) }
    }

    /**
     * #93: asks the chain; an object no mapping knows the identity of has the declared global identity, if its type has one with a value,
     * else none if its type has no 'identify' at all, else its identity is not known (its owner cannot be found)
     */
    override fun identityOf(obj: TypedObject): TargetIdentity {
        val self = untyped(obj).let { if (it is AsmReference) it.value ?: it else it }
        return when (val r = chain.first { it.identityOf(self) }) {
            is Mapped.Handled -> r.value
            else -> identityByDeclarationOnly(obj.type.qualifiedTypeName) { globalIdentityOf(obj) }
        }
    }

    override fun identityAsIfAt(type: TypeInstance, constructorArgs: Map<String, TypedObject>, container: TypedObject?): TargetIdentity {
        val td = type.resolvedDefinitionOrNull ?: return TargetIdentity.NotKnown("type '${type.typeName.value}' is not resolved")
        val args = constructorArgs.mapValues { (_, v) -> untyped(v) }
        return when (val r = chain.first { it.identityAsIfAt(td, args, container?.let { c -> untyped(c) }) }) {
            is Mapped.Handled -> r.value
            else -> identityByDeclarationOnly(td.qualifiedName) { null }
        }
    }

    private inline fun identityByDeclarationOnly(qn: QualifiedName, declared: () -> List<String>?): TargetIdentity {
        val crd = crossReferenceDomain ?: return TargetIdentity.None
        return when {
            crd.globalIdentifyingExpressionFor(typesDomain, qn).singleOrNull != null -> declared()?.let { TargetIdentity.Known(true, null, it) }
                ?: TargetIdentity.NotKnown("the global identity of '${qn.value}' has no value here")

            crd.allIdentifiablesFor(typesDomain, qn).isEmpty() -> TargetIdentity.None
            else -> TargetIdentity.NotKnown("the owner of a '${qn.value}' cannot be found, so its scoped identity is not known")
        }
    }

    /** the ExternalGetter this accessor-mutator was made with, else one that asks this accessor-mutator's chain (S7) */
    override val externalGetter: ExternalGetter by lazy { core.externalGetter ?: ExternalGetterOverChain() }

    /** an ExternalGetter that asks the chain of this accessor-mutator, for code that uses the ExternalGetter of an accessor-mutator */
    private inner class ExternalGetterOverChain : ExternalGetter {
        override fun typeFor(obj: Any, ifNotFound: TypeInstance): TypeInstance = this@ObjectGraphAccessorMutatorByReflection.typeFor(obj, ifNotFound)

        override fun createStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any? {
            val td = typesDomain.findTypeByQualifiedNameOrNull(qualifiedName) ?: error("Type Definition for '${qualifiedName.value}' not found.")
            return (ask(null) { it.create(td, nullAsNothing(constructorArgs)) } as? Mapped.Handled)?.value
        }

        override suspend fun createStructureSuspend(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any? {
            val td = typesDomain.findTypeByQualifiedNameOrNull(qualifiedName) ?: error("Type Definition for '${qualifiedName.value}' not found.")
            return (askSuspend(null) { it.createSuspend(td, nullAsNothing(constructorArgs)) } as? Mapped.Handled)?.value
        }

        override fun getProperty(obj: Any, propertyName: String): Any? = (ask(obj) { it.getProperty(obj, null, null, propertyName) } as? Mapped.Handled)?.value
        override suspend fun getPropertySuspend(obj: Any, propertyName: String): Any? = (askSuspend(obj) { it.getPropertySuspend(obj, null, null, propertyName) } as? Mapped.Handled)?.value

        override fun setProperty(obj: Any, propertyName: String, isReference: Boolean, value: Any?) {
            askUnit(obj) { it.setProperty(obj, null, null, propertyName, isReference, value) }
        }

        override suspend fun setPropertySuspend(obj: Any, propertyName: String, isReference: Boolean, value: Any?) {
            askUnitSuspend(obj) { it.setPropertySuspend(obj, null, null, propertyName, isReference, value) }
        }

        override fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Any? = linkEnd(association, end, obj)
        override fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) = this@ObjectGraphAccessorMutatorByReflection.setLinkEnd(association, end, obj, value)
    }

    /** association-owned ends not handled by a mapping (R7), shared by all fronts */
    private val _links get() = core.links

    /** every mapping of the chain is told (see [ObjectMapping.objectGraphComplete]); the issues it gives are reported */
    override fun objectGraphComplete(roots: List<TypedObject>) {
        val untypedRoots = roots.map { untyped(it) }
        chain.mappings.forEach { reported(null, it.objectGraphComplete(untypedRoots), Unit) }
    }

    /** the whole chain: the mappings every accessor-mutator asks first, then those of the [mappingPolicy] */
    internal val chain: ObjectMappingPolicy by lazy {
        ObjectMappingPolicy(
            listOf(
                StdMapping { o, nf -> typeFor(o, nf) },
                AsmStructureTypeMapping({ qn -> typeOfQualifiedNameOrNull(qn) }, { v -> typeFor(v, StdLibDefault.AnyType) }),
                core.builderBindingMapping
            ) + mappingPolicy.mappings
        )
    }

    private fun linkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Any? =
        when (val r = ask(obj) { it.getLinkEnd(association, end, obj) }) {
            is Mapped.Handled -> r.value
            else -> _links.get(association, end, obj)
        }

    private fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) {
        if (askUnit(obj) { it.setLinkEnd(association, end, obj, value) } is Mapped.NotMine) _links.set(association, end, obj, value)
    }

    private suspend fun linkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any): Any? =
        when (val r = askSuspend(obj) { it.getLinkEndSuspend(association, end, obj) }) {
            is Mapped.Handled -> r.value
            else -> _links.get(association, end, obj)
        }

    private suspend fun setLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) {
        if (askUnitSuspend(obj) { it.setLinkEndSuspend(association, end, obj, value) } is Mapped.NotMine) _links.set(association, end, obj, value)
    }

    override fun typeFor(obj: Any?, ifNotFound: TypeInstance): TypeInstance = when (obj) {
        null -> StdLibDefault.NothingType
        // a value that is already typed, e.g. the key or value of a Pair made by the interpreter (created collections keep TypedObjects, E8)
        is TypedObject -> obj.type
        else -> when (val r = reported(obj, chain.first { it.typeOf(obj, ifNotFound) }, ifNotFound)) {
            is Mapped.Handled -> r.value
            else -> ifNotFound
        }
    }

    override fun createLambdaValue(lambda: (it: TypedObject) -> TypedObject): TypedObject {
        val lambdaType = StdLibDefault.Lambda //TODO: typeargs like tuple
        val lmb: (Any) -> Any = { it: Any -> untyped(lambda.invoke(toTypedObject(it, StdLibDefault.AnyType))) }
        return TypedLambdaAny(this, lambdaType, lmb, lambda, null)
    }

    override fun executeMethod(tobj: TypedObject, methodName: String, args: List<TypedObject>): TypedObject =
        executeMethodInternal(tobj, methodName, args, { decl -> null != decl.executionTyped }, { decl, o, a -> decl.executionTyped!!.invoke(o, a) }) { obj, td, m, n, a ->
            ask(obj) { it.callMethod(obj, td, m, n, a) }
        }

    override fun callFunction(function: FunctionDefinitionFloating, args: List<TypedObject>, typeReferenceResolver: (TypeReference) -> TypeInstance): TypedObject =
        callFunctionInternal(function, args, typeReferenceResolver) { decl, args ->
            when {
                null != decl.execution -> decl.execution!!.invoke(args)
                // D11
                else -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_131_SUSPEND_BINDING, "Function '${decl.name.value}' has only a suspend binding, it cannot be used by a non-suspending call.")
            }
        }

    override fun createStructureValue(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>, typeArguments: List<TypeInstance>): TypedObject =
        createStructureValueInternal(possiblyQualifiedTypeName, constructorArgs, typeArguments) { td, args ->
            ask(null) { it.create(td, args) }
        }

    /**
     * when {
     *   type is TupleType -> property from tuple or $nothing
     *   type does not have resolved property -> try reflection
     *   type has resolved property -> try the mappings (bindings, then the ExternalGetter)
     * }
     */
    override fun getProperty(tobj: TypedObject, propertyName: String): TypedObject =
        getPropertyInternal(tobj, propertyName, ::linkEnd) { obj, td, p, n ->
            ask(obj) { it.getProperty(obj, td, p, n) }
        }

    override fun getPropertyAsReference(tobj: TypedObject, propertyName: String): TypedObject {
        val obj = untyped(tobj)
        // E-RefT (DP33a): 't.&a' is the reference held by the marked field 'a' of a tuple (a List of them for a collection field)
        if (obj is AsmStructureSimple && StdLibDefault.TupleType == resolvedDefinitionOf(tobj.type)) {
            val pv = obj.getPropertyOrNull(PropertyValueName(propertyName))
            val field = tobj.type.typeArguments.firstOrNull { ta -> ta is TypeArgumentNamed && ta.name.value == propertyName }?.type ?: StdLibDefault.AnyType
            return when {
                PropertyValueName(propertyName) !in obj.markedFields || null == pv || Unit == pv -> nothing() // the type resolver reports '&' on a field that is not marked
                pv is AsmList || pv is List<*> -> {
                    val el = field.typeArguments.lastOrNull()?.type ?: StdLibDefault.AnyType
                    val elRefType = referenceTypeFor(el)
                    val els = if (pv is AsmList) pv.elements else (pv as List<*>).filterNotNull()
                    createCollection(StdLibDefault.List.type(listOf(elRefType.asTypeArgument)), els.map { toTypedObject(it, elRefType) })
                }

                else -> toTypedObject(pv, referenceTypeFor(field))
            }
        }
        val declared = findAllResolvedPropertyOrNull(tobj.type, PropertyName(propertyName))
        // a Kotlin object whose property holds a kotlinx reference: the reference itself
        if (obj !is AsmStructure && obj !is AsmReference && obj !is Reference<*, *> && true == declared?.isReference) {
            val typeDef = resolvedDefinitionOrNullOf(tobj.type) ?: tobj.type.resolvedDefinitionOrNull
            val read = try {
                ask(obj) { it.getProperty(obj, typeDef, declared, propertyName) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                return accessorFailed(obj, propertyName, e) // BT2
            }
            // no mapping handles it: the object has no property of that name (UP1)
            if (Mapped.NotMine == read) return notOnClass(obj, typeDef, propertyName)
            // a kotlinx ReferenceHolder: read as a reference, unset as null (David 18 Dec 2026)
            // a failed read is reported, it gives \$nothing (Unit)
            val raw = holderAsReference((read as? Mapped.Handled)?.value)
            if (Unit == raw) return nothing()
            if (raw is Reference<*, *>) return when {
                raw.isEmptyReference() -> nothing() // CN5: unset
                else -> toTypedObject(raw, referenceTypeFor(declared.typeInstance))
            }
            notAReference(obj, declared, propertyName, raw)?.let { return it }
            // CN6: a collection of references: the references themselves, in a collection of the declared kind
            // (a target held directly, TP12, as a reference resolved to it)
            val collType = declared.typeInstance.resolvedDefinitionOrNull
            if (raw is Collection<*> && collType is CollectionType) {
                val elRefType = referenceTypeFor(declared.typeInstance.typeArguments.firstOrNull()?.type)
                val refs = when (raw) {
                    is OrderedSet<*> -> raw.map { referenceToHeld(it) }.toOrderedSet()
                    is Set<*> -> raw.mapTo(LinkedHashSet()) { referenceToHeld(it) }
                    else -> raw.map { referenceToHeld(it) }
                }
                return toTypedObject(refs, collType.type(listOf(elRefType.asTypeArgument)))
            }
            // TP12: a target held directly, as a reference resolved to it
            if (null != raw) return toTypedObject(referenceToHeld(raw)!!, referenceTypeFor(declared.typeInstance))
        }
        // a reference itself ('a.&b.&c'): its own properties, as without '&'
        if (obj !is AsmStructure) return getProperty(tobj, propertyName)
        val v = obj.getPropertyOrNull(PropertyValueName(propertyName))
        val declaredRef = true == declared?.isReference
        return when {
            // '&' on a property not declared 'ref': \$nothing (EP35, the type resolver reports the error)
            null != declared && declaredRef.not() -> nothing()
            v is AsmReference -> toTypedObject(v, referenceTypeFor(declared?.typeInstance))
            // a list that holds references: the references themselves
            v is AsmList && v !is AsmListSeparated && v.elements.any { it is AsmReference } -> {
                val elRefType = referenceTypeFor(declared?.typeInstance?.typeArguments?.firstOrNull()?.type)
                createCollection(StdLibDefault.List.type(listOf(elRefType.asTypeArgument)), v.elements.map { toTypedObject(it, elRefType) })
            }
            // a name the resolver has not converted to a reference (yet)
            null != unconvertedName(v) -> {
                val name = unconvertedName(v)!!
                when {
                    // in a property declared 'ref': an unresolved reference (a List of them for a collection property)
                    declaredRef && name is String -> toTypedObject(AsmReferenceSimple(name, null), referenceTypeFor(declared.typeInstance))
                    declaredRef && declared.typeInstance.resolvedDefinitionOrNull is CollectionType -> {
                        val elRefType = referenceTypeFor(declared.typeInstance.typeArguments.firstOrNull()?.type)
                        createCollection(StdLibDefault.List.type(listOf(elRefType.asTypeArgument)), (name as List<*>).map { toTypedObject(AsmReferenceSimple(it as String, null), elRefType) })
                    }

                    declaredRef -> {
                        @Suppress("UNCHECKED_CAST")
                        val parts = name as List<String>
                        toTypedObject(AsmReferenceSimple(ReferenceKey(parts), null, parts), referenceTypeFor(declared.typeInstance))
                    }
                    // in a property not declared 'ref' (e.g. the types derived from a grammar): the name as written
                    name is String -> toTypedObject(name, StdLibDefault.String)
                    else -> toTypedObject(name, StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)))
                }
            }

            else -> getProperty(tobj, propertyName)
        }
    }

    /** DP33a: the value of a tuple field marked 'ref' as read: a reference is its referred object (\$nothing, Unit, while unresolved), a collection element by element */
    private fun followMarked(v: Any?): Any = when (v) {
        is AsmReference -> v.value ?: Unit
        is Reference<*, *> -> v.resolved ?: Unit
        is AsmList -> v.elements.map { followMarked(it) }
        is Set<*> -> v.mapTo(LinkedHashSet()) { followMarked(it) }
        is List<*> -> v.map { followMarked(it) }
        null -> Unit
        else -> v
    }

    /** a String or List<String> value (raw or as Asm values), that is a name not (yet) converted to a reference, otherwise null */
    private fun unconvertedName(v: Any?): Any? = when {
        v is String -> v
        v is AsmPrimitive && v.isStdString -> v.value as String
        v is List<*> && v.isNotEmpty() && v.all { it is String } -> v
        v is AsmList && v !is AsmListSeparated && v.elements.isNotEmpty() && v.elements.all { (it as? AsmValue)?.isStdString == true } -> v.elements.map { (it as AsmPrimitive).value as String }
        else -> null
    }

    /** std Reference<T>, T is 'refTo' if it is a structured or union type, otherwise Any */
    private fun referenceTypeFor(refTo: TypeInstance?): TypeInstance {
        val t = when (refTo?.resolvedDefinitionOrNull) {
            is StructuredType, is UnionType -> refTo
            else -> StdLibDefault.AnyType
        }
        return StdLibDefault.Reference.type(listOf(t.asTypeArgument))
    }

    override fun setProperty(tobj: TypedObject, propertyName: String, value: TypedObject) {
        if (identityPropertyWriteRefused(tobj, propertyName)) return
        val end = associationEndOrNull(tobj, propertyName)
        when (end) {
            null -> setPropertyInternal(tobj, propertyName, value, ::setLinkEnd) { obj, td, p, n, r, v ->
                askUnit(obj) { it.setProperty(obj, td, p, n, r, v) }
            }

            else -> setAssociationEnd(tobj, end, value)
        }
    }

    // --- association ends: the two-way write (DP69a, DP70) ---

    private var _associationEndCache = mapOf<Pair<QualifiedName, String>, EndOfAssociation?>()

    /** the association end that [propertyName] of [tobj] is for, or null */
    private fun associationEndOrNull(tobj: TypedObject, propertyName: String): EndOfAssociation? {
        val td = resolvedDefinitionOrNullOf(tobj.type) ?: tobj.type.resolvedDefinitionOrNull ?: return null
        if (td !is StructuredType || td is TupleType) return null
        val key = Pair(td.qualifiedName, propertyName)
        return if (_associationEndCache.containsKey(key)) _associationEndCache[key] else {
            val e = EndOfAssociation.findOrNull(typesDomain, td, propertyName)
            _associationEndCache = _associationEndCache + (key to e)
            e
        }
    }

    /** the ends without 'owned' whose property a [td] object has (set by its constructor, initialisers or a creation block) */
    private fun classOwnedEndsOf(td: StructuredType): List<EndOfAssociation> {
        _classOwnedEndsCache[td.qualifiedName]?.let { return it }
        val hasAssociations = typesDomain.namespace.any { it.association.isNotEmpty() }
        val ends = when {
            hasAssociations.not() -> emptyList()
            else -> td.allProperty.mapNotNull { p -> EndOfAssociation.findOrNull(typesDomain, td, p.name.value)?.takeIf { it.isOwnedByAssociation.not() } }
        }
        _classOwnedEndsCache = _classOwnedEndsCache + (td.qualifiedName to ends)
        return ends
    }

    private var _classOwnedEndsCache = mapOf<QualifiedName, List<EndOfAssociation>>()

    /** reads and writes an end's stored value: association-owned ends in the link store, others as properties (names are kept) */
    private val associationEndStore = object : AssociationEndStore {
        override fun read(holder: Any, end: EndOfAssociation): Any? = when {
            end.isOwnedByAssociation -> linkEnd(end.association, end.end, holder)
            holder is AsmStructure -> holder.getPropertyOrNull(PropertyValueName(end.name))
            else -> {
                val type = typeFor(holder, StdLibDefault.AnyType)
                val p = findAllResolvedPropertyOrNull(type, PropertyName(end.name))
                (ask(holder) { it.getProperty(holder, type.resolvedDefinitionOrNull, p, end.name) } as? Mapped.Handled)?.value
            }
        }

        override fun write(holder: Any, end: EndOfAssociation, value: Any?) {
            when {
                end.isOwnedByAssociation -> setLinkEnd(end.association, end.end, holder, value)
                else -> {
                    val type = typeFor(holder, StdLibDefault.AnyType)
                    val p = findAllResolvedPropertyOrNull(type, PropertyName(end.name))
                    val isRef = p?.isReference ?: false
                    when {
                        // an agl object holds a 'ref' collection as parsing makes it: references, each resolved to its object (DP32.2a)
                        isRef && holder is AsmStructure && value is Collection<*> -> holder.setProperty(
                            PropertyValueName(end.name),
                            net.akehurst.language.asm.simple.AsmListSimple(value.filterNotNull().map { el -> if (el is AsmStructure) AsmReferenceSimple.toStructure(el) else el })
                        )

                        // and a single 'ref' value as a reference resolved to its object
                        isRef && holder is AsmStructure && value is AsmStructure -> holder.setProperty(PropertyValueName(end.name), AsmReferenceSimple.toStructure(value))

                        else -> askUnit(holder) { it.setProperty(holder, type.resolvedDefinitionOrNull, p, end.name, isRef, value ?: Unit) }
                    }
                }
            }
        }
    }

    private fun setAssociationEnd(tobj: TypedObject, end: EndOfAssociation, value: TypedObject) {
        val v = if (resolvedDefinitionOf(value.type) == StdLibDefault.NothingType.resolvedDefinition) null else untyped(value)
        setAssociationEndStored(tobj, end, v)
    }

    /** the two-way write of [end] of [tobj] to [v], in stored form (null for none); false if it was refused (EXP-155, EXP-156) */
    private fun setAssociationEndStored(tobj: TypedObject, end: EndOfAssociation, v: Any?): Boolean {
        val holder = untyped(tobj)
        val writes = AssociationTwoWay.plan(associationEndStore, holder, end, v)
        // W16 (c): an end that a key reads is set only by the constructor; one write is all or nothing
        val refused = writes.firstOrNull { w ->
            w.end.isOwnedByAssociation.not() && w.end.name in keyReadPropertiesOf(w.holder)
                    && AssociationTwoWay.sameObjects(associationEndStore.read(w.holder, w.end), w.value).not()
        }
        if (null != refused) {
            val how = if (refused === writes.first()) "" else ", as the opposite of '${end.name}'"
            issues.error(
                null, ExpressionsIssues.EXP_155_END_READ_BY_KEY,
                "Setting '${end.name}' of '${typeNameForIssue(tobj)}' would change the association end '${refused.end.name}' of '${typeFor(refused.holder, StdLibDefault.AnyType).typeName.value}'$how, which its key reads: nothing is set"
            )
            return false
        }
        // DP80a, Q27: while an expression only asks, no end write may change an object that existed before the asking began
        // the ERROR is given; the asking evaluation fails (Part II: the result is an error), with nothing changed
        if (refusedWhileAsking(writes, "Setting '${end.name}' of '${typeNameForIssue(tobj)}'")) throw EvaluationFailedException("end write refused while asking")
        // G1: no object may come to own itself; owned at most once
        val placements = writes.filter { it.end.isComposite }.map { w -> OwnedPlacement(w.holder, w.end.name, AssociationTwoWay.objectsIn(w.value)) }
        placements.forEach { pl ->
            ownedByItselfOrNull(pl.owner, pl.children)?.let { child ->
                issueOwnsItself(pl.owner, pl.place, child)
                return false
            }
        }
        // DP115a, Part III Z5: an object being replaced, or under one, is not given another owned place
        placedWhileReplacedOrNull(placements)?.let { (child, pl) ->
            issuePlacedWhileReplaced(child, pl)
            return false
        }
        // DP112b, Part III Z5: in an m2m run, a move through one association by the unlink also happens only inside one expression evaluation
        if (core.movesOnlyWithinEvaluation) writes.filter { it.end.isComposite }.forEach { w ->
            val after = AssociationTwoWay.objectsIn(w.value)
            AssociationTwoWay.objectsIn(associationEndStore.read(w.holder, w.end)).filter { b -> after.none { it === b } }.forEach { moved ->
                val to = placements.firstOrNull { pl -> pl.owner !== w.holder && pl.children.any { it === moved } }
                if (null != to && movesWithinEvaluation(w.holder, moved).not()) {
                    issueOwnedTwice(to.owner, to.place, moved, Pair(w.holder, w.end.name), "in an m2m run an object moves only inside the expression evaluation that built it and its owner")
                    return false
                }
            }
        }
        // Part I, moving out of a temporary: the objects placed are taken out of temporaries first, then the result is tested
        val takeOuts = when (val moves = takeOutFor(placements)) {
            is Moves.Refused -> {
                val pl = placements.first { p -> p.children.any { it === moves.child } }
                issueOwnedTwice(pl.owner, pl.place, moves.child, Pair(moves.owner, moves.place), moves.reason)
                return false
            }

            is Moves.Made -> moves.takeOuts
        }
        ownedElsewhereOrNull(placements)?.let { (child, other) ->
            restoreTakeOuts(takeOuts)
            val pl = placements.first { p -> p.children.any { it === child } }
            issueOwnedTwiceFound(pl.owner, pl.place, child, other)
            return false
        }
        AssociationTwoWay.apply(associationEndStore, writes, _endWriteJournal)
        writes.forEach { w -> noteReach(w.holder, AssociationTwoWay.objectsIn(w.value)) }
        keepTakeOuts(takeOuts)
        placements.forEach { recordOwnerPlaces(it.owner, it.place, it.children) }
        // DP78a: a required single end that this write emptied is tested at the end of the step
        writes.forEach { w -> if (w.end.isRequiredSingle && AssociationTwoWay.objectsIn(w.value).isEmpty()) core.stepRequiredEnds.add(Pair(w.holder, w.end)) }
        return true
    }

    /**
     * DP89a (m2m deletion): the objects that the association end [propertyName] of [tobj] links it to, each with true if it is held by a name
     * written on [tobj] (a parsed reference at a class-owned end; a reference made from its target by a write is not one); null if
     * [propertyName] is not an association end
     */
    internal fun linksAt(tobj: TypedObject, propertyName: String): List<Pair<Any, Boolean>>? {
        val end = associationEndOrNull(tobj, propertyName) ?: return null
        val stored = associationEndStore.read(untyped(tobj), end)
        return AssociationTwoWay.elementsOf(stored).mapNotNull { el ->
            val target = AssociationTwoWay.targetOf(el) ?: return@mapNotNull null
            val written = end.isOwnedByAssociation.not() && when (el) {
                is AsmReferenceSimple -> el.pathFromValue.not()
                is AsmReference, is Reference<*, *> -> true
                else -> false
            }
            Pair(target, written)
        }
    }

    /**
     * DP116a (m2m undo of a replacement): the elements the association end [propertyName] of [tobj] holds, in their stored form (a reference with
     * its text, or the object), in order; null if it is not an end
     */
    internal fun endElementsAt(tobj: TypedObject, propertyName: String): List<Any?>? {
        val end = associationEndOrNull(tobj, propertyName) ?: return null
        return AssociationTwoWay.elementsOf(associationEndStore.read(untyped(tobj), end))
    }

    /** DP116a: true if [propertyName] of [tobj] is a single-valued association end, false if a many-valued one, null if it is not an end */
    internal fun isSingleEnd(tobj: TypedObject, propertyName: String): Boolean? = associationEndOrNull(tobj, propertyName)?.isMany?.not()

    /**
     * DP116a (David 1 January 2027): gives back the link of [tobj] to [target] at the end [propertyName]: [element] (its stored form, a reference with
     * its text or the object) is put back at [index] (at most the end; a single end holds it alone), and, by the two-way write, [tobj] at the opposite
     * end of [target], there at [targetIndex] (at most the end). Made with the tests of a write (owned at most once, nothing owns itself, DP83a, an end
     * read by a key); not made for a 'val' end. False if it is not made (the reason is then an issue of this accessor-mutator, or the 'val' end).
     */
    internal fun giveLinkBack(tobj: TypedObject, propertyName: String, element: Any, target: Any, index: Int, targetIndex: Int): Boolean {
        val end = associationEndOrNull(tobj, propertyName) ?: return false
        val holder = untyped(tobj)
        if (PropertyCharacteristic.READ_ONLY in end.end.characteristics || PropertyCharacteristic.READ_ONLY in end.opposite.characteristics) return false
        val els = AssociationTwoWay.elementsOf(associationEndStore.read(holder, end)).toMutableList()
        val value: Any? = when {
            end.isMany -> {
                els.add(index.coerceIn(0, els.size), element)
                AssociationTwoWay.ofKind(end, els)
            }

            else -> element
        }
        if (setAssociationEndStored(tobj, end, value).not()) return false
        // the opposite end of [target]: [tobj] at its old position (same elements, order only)
        val opp = end.oppositeEnd
        if (opp.isMany) {
            val oppEls = AssociationTwoWay.elementsOf(associationEndStore.read(target, opp)).toMutableList()
            val at = oppEls.indexOfFirst { AssociationTwoWay.targetOf(it) === holder }
            if (at >= 0) {
                val e = oppEls.removeAt(at)
                oppEls.add(targetIndex.coerceIn(0, oppEls.size), e)
                associationEndStore.write(target, opp, AssociationTwoWay.ofKind(opp, oppEls))
            }
        }
        return true
    }

    /** DP89a: true if [propertyName] of [tobj] is an association end that its key reads (W16 (c)) */
    internal fun isEndReadByKey(tobj: TypedObject, propertyName: String): Boolean =
        null != associationEndOrNull(tobj, propertyName) && isReadByKey(untyped(tobj), propertyName)

    /**
     * DP89a (m2m deletion): unlinks [target] from the association end [propertyName] of [tobj] on both sides (the two-way write, recorded by
     * the end-write journal, DP81a); the other entries keep their stored form. False if it is not an end or the write was refused.
     */
    internal fun unlink(tobj: TypedObject, propertyName: String, target: Any): Boolean {
        val end = associationEndOrNull(tobj, propertyName) ?: return false
        val stored = associationEndStore.read(untyped(tobj), end)
        return setAssociationEndStored(tobj, end, AssociationTwoWay.without(stored, target, end))
    }


    override fun clearCreatedStructures() {
        super<ObjectGraphAccessorMutatorCommonByReflectionAbstract>.clearCreatedStructures()
        core.stepRequiredEnds.clear()
    }

    override fun beginStep(roots: List<Any>, movesOnlyWithinEvaluation: Boolean) {
        core.currentStep = ++lastStep
        core.movesOnlyWithinEvaluation = movesOnlyWithinEvaluation
        core.stepRoots = roots as? net.akehurst.language.objectgraph.api.UntypedDomainRoots ?: roots.map { if (it is TypedObject) untyped(it) else it }
        markInDomain(roots)
    }

    /** the objects reached from [roots] over owned places are in a domain */
    private fun markInDomain(roots: List<Any>) {
        val todo = ArrayDeque<Any>().also { q -> roots.forEach { q.add(if (it is TypedObject) untyped(it) else it) } }
        val visited = net.akehurst.language.agl.simple.IdentitySet<Any>()
        while (todo.isNotEmpty()) {
            val x = todo.removeFirst()
            if (visited.add(x)) {
                when (x) {
                    is AsmStructureSimple -> x.inDomain = true
                    else -> core.inDomain.add(x)
                }
                todo.addAll(ownedChildrenOf(x))
            }
        }
    }

    private fun builtInStepOf(obj: Any): Long = when (obj) {
        is AsmStructureSimple -> obj.builtInStep
        else -> core.builtInStep[obj] ?: 0
    }

    private fun isInDomain(obj: Any): Boolean = when (obj) {
        is AsmStructureSimple -> obj.inDomain
        else -> core.inDomain.contains(obj)
    }

    /** Part I, places that count: the owned places of [owner] count if it was built in the current step or is in a domain */
    private fun placesCount(owner: Any): Boolean = (0L != core.currentStep && builtInStepOf(owner) == core.currentStep) || isInDomain(owner)

    override fun endOfStep(issues: IssueHolder, roots: List<Any>) {
        markInDomain(roots)
        core.currentStep = 0
        val tested = IdentityMap<Any, MutableList<String>>()
        core.stepRequiredEnds.forEach { (holder, end) ->
            val done = tested.getOrPut(holder) { mutableListOf() }
            if (done.contains(end.name).not()) {
                done.add(end.name)
                // a name that is not resolved is reported by the resolution (V4), so it counts as holding
                val (objects, holdsName) = objectsAtEnd(holder, end)
                if (objects.isEmpty() && holdsName.not()) {
                    issues.error(
                        locationMap[holder], ExpressionsIssues.EXP_157_REQUIRED_END_EMPTY,
                        "The association end '${end.name}' of the '${typeFor(holder, StdLibDefault.AnyType).typeName.value}' holds no object at the end of the step, but it is not nullable"
                    )
                }
            }
        }
        core.stepRequiredEnds.clear()
        // DP113a: after DP78a's test
        reportPartsMovedAway(issues)
        core.allocation.clear()
        core.allocationCount = 0
        core.builtInEvaluation.clear()
        core.reachedFromOutside.clear()
        core.movesOnlyWithinEvaluation = false
        reportLookupsFindingNothing(issues, roots.ifEmpty { core.stepRoots })
    }

    // --- value lookups (Part I W14 "Lookup properties", David 1 January 2027) ---

    override val lookupReadCount: Long get() = core.lookupReads

    override fun <T> recordingLookupReads(body: () -> T): Pair<T, List<TypeInstance>> {
        val outer = core.lookupReadLog
        val log = mutableListOf<TypeInstance>()
        core.lookupReadLog = log
        try {
            val r = body()
            return Pair(r, log)
        } finally {
            outer?.addAll(log)
            core.lookupReadLog = outer
        }
    }

    override fun beginRecordingLookupReads(): Any? {
        val outer = core.lookupReadLog
        core.lookupReadLog = mutableListOf()
        return Pair(outer, core.lookupReadLog)
    }

    @Suppress("UNCHECKED_CAST")
    override fun endRecordingLookupReads(mark: Any?): List<TypeInstance> {
        val (outer, log) = mark as Pair<MutableList<TypeInstance>?, MutableList<TypeInstance>>
        outer?.addAll(log)
        core.lookupReadLog = outer
        return log
    }

    override fun markPendingProperty(obj: TypedObject, propertyName: String, pending: Boolean) {
        val o = untyped(obj)
        if (pending) {
            (core.pendingProperties[o] ?: mutableSetOf<String>().also { core.pendingProperties[o] = it }).add(propertyName)
        } else {
            core.pendingProperties[o]?.let { s -> s.remove(propertyName); if (s.isEmpty()) core.pendingProperties.remove(o) }
        }
    }

    override val pendingReadCount: Long get() = core.pendingReads

    override fun markReplaced(obj: TypedObject, replaced: Boolean) {
        val o = untyped(obj)
        if (replaced) {
            val subtree = mutableListOf<Any>()
            val seen = net.akehurst.language.agl.simple.IdentitySet<Any>()
            val todo = ArrayDeque<Any>().also { it.add(o) }
            while (todo.isNotEmpty()) {
                val x = todo.removeFirst()
                if (seen.add(x)) {
                    subtree.add(x)
                    todo.addAll(ownedChildrenOf(x))
                }
            }
            core.replacedSubtrees.remove(o)?.forEach { x -> uncount(x) }
            core.replacedSubtrees[o] = subtree
            subtree.forEach { x -> core.underReplaced[x] = (core.underReplaced[x] ?: 0) + 1 }
        } else {
            core.replacedSubtrees.remove(o)?.forEach { x -> uncount(x) }
        }
    }

    private fun uncount(x: Any) {
        val n = (core.underReplaced[x] ?: 0) - 1
        if (n <= 0) core.underReplaced.remove(x) else core.underReplaced[x] = n
    }

    override fun isUnderReplaced(obj: TypedObject): Boolean = core.underReplaced.size > 0 && null != core.underReplaced[untyped(obj)]

    /**
     * DP115a (Part III, Z5): of [placements], the first object that is being replaced, or was under one when it was marked, and that the write would
     * put at an owned place that does not hold it now, with the placement; null if there is none
     */
    private fun placedWhileReplacedOrNull(placements: List<OwnedPlacement>): Pair<Any, OwnedPlacement>? {
        if (core.underReplaced.size == 0) return null
        placements.forEach { pl ->
            pl.children.forEach { c -> if (null != core.underReplaced[c] && holdsNow(pl.owner, pl.place, c).not()) return Pair(c, pl) }
        }
        return null
    }

    private fun issuePlacedWhileReplaced(child: Any, pl: OwnedPlacement) {
        val ownerType = typeFor(pl.owner, StdLibDefault.AnyType).typeName.value
        val childType = typeFor(child, StdLibDefault.AnyType).typeName.value
        val what = if (null != core.replacedSubtrees[child]) "is being replaced" else "is under an object that is being replaced"
        issues.error(
            locationMap[pl.owner], ExpressionsIssues.EXP_162_PLACED_WHILE_REPLACED,
            "The '$childType' $what, so it cannot be put in '${pl.place}' of the '$ownerType': nothing is set"
        )
    }

    override fun installValueLookupSearch(search: net.akehurst.language.objectgraph.api.ValueLookupSearch?) {
        core.valueLookupSearch = search
    }

    override fun enterValueLookupDomain(roots: List<Any>) {
        core.lookupDomains.add(roots as? net.akehurst.language.objectgraph.api.UntypedDomainRoots ?: roots.map { if (it is TypedObject) untyped(it) else it })
    }

    override fun exitValueLookupDomain() {
        core.lookupDomains.removeAt(core.lookupDomains.lastIndex)
    }

    override fun <T> withValueLookupDomain(roots: List<Any>, body: () -> T): T {
        core.lookupDomains.add(roots as? net.akehurst.language.objectgraph.api.UntypedDomainRoots ?: roots.map { if (it is TypedObject) untyped(it) else it })
        try {
            return body()
        } finally {
            core.lookupDomains.removeAt(core.lookupDomains.lastIndex)
        }
    }

    /** DP105a: the domain a lookup read now searches: the innermost one given by [withValueLookupDomain], else the step's */
    private val lookupDomainRoots: List<Any> get() = core.lookupDomains.lastOrNull() ?: core.stepRoots

    /**
     * the answer of lookup property [property] of value [value] in the domain [domainRoots], null if it cannot be looked up:
     * no search is installed (before resolution), or the context or the name is $nothing
     */
    internal fun lookupOf(value: TypedObject, property: PropertyDeclaration, domainRoots: List<Any>): net.akehurst.language.objectgraph.api.ValueLookupResult? {
        val search = core.valueLookupSearch ?: return null
        val form = net.akehurst.language.types.processor.ValueLookup.formOf(property) ?: return null
        val c = untyped(getProperty(value, form.contextProperty))
        val n = untyped(getProperty(value, form.nameProperty))
        if (Unit == c || Unit == n) return null
        return search.search(c, n, property.typeInstance.notNullable(), domainRoots)
    }

    /**
     * Part II, reading lookup property [property] of value [tobj]: the object found; $nothing before resolution or when nothing is found
     * (rule 10 reports that at the end of the step); several found, the context naming several, or an error of the search, is an ERROR of the read.
     * The read runs with (value, property) in R: reading it again during its own search is an error (EXP-153).
     */
    private fun lookupRead(tobj: TypedObject, property: PropertyDeclaration, propertyName: String): TypedObject {
        val value = untyped(tobj)
        core.lookupReads++
        core.lookupReadLog?.add(property.typeInstance.notNullable())
        val what = "lookup '$propertyName' of '${tobj.type.typeName.value}'"
        if (core.lookupsBeingRead.any { it.second == propertyName && it.first == value }) return issueErrorReturnNothing(
            null, ExpressionsIssues.EXP_153_MEMBER_REENTERED, "Reading $what leads back to reading it again on the same value"
        )
        core.lookupsBeingRead.add(Pair(value, propertyName))
        try {
            val r = lookupOf(tobj, property, lookupDomainRoots)?.let { r ->
                // DP114 review A9: an object being replaced, or under one, is not found
                if (core.underReplaced.size == 0 || r.found.none { null != core.underReplaced[it] }) r
                else net.akehurst.language.objectgraph.api.ValueLookupResult(r.found.filterNot { null != core.underReplaced[it] }, r.contextObjects, r.domainRoots, r.problem)
            } ?: return nothing()
            val several = net.akehurst.language.reference.processor.ReferencesIssues.REF_059_LOOKUP_FINDS_SEVERAL
            return when {
                null != r.problem -> issueErrorReturnNothing(null, several, "The search of $what fails: ${r.problem}")
                r.contextObjects.size > 1 -> issueErrorReturnNothing(null, several, "The context of $what names ${r.contextObjects.size} objects")
                r.found.size > 1 -> issueErrorReturnNothing(null, several, "The $what finds ${r.found.size} objects")
                r.found.isEmpty() -> nothing()
                else -> toTypedObject(r.found[0], property.typeInstance)
            }
        } finally {
            core.lookupsBeingRead.removeAt(core.lookupsBeingRead.lastIndex)
        }
    }

    private fun isPlainValue(x: Any?) = null == x || Unit == x || x is AsmPrimitive || x is String || x is Number || x is Boolean || x is net.akehurst.language.asm.api.AsmNothing

    /**
     * Identity rule 10 (i), value lookups: at the end of a step every lookup property of a value held in the domain is looked up;
     * one that finds nothing is an ERROR (REF-058), once per place (holding object, property, index). Only once a search is installed.
     */
    internal fun reportLookupsFindingNothingIn(issues: IssueHolder, roots: List<Any>) = reportLookupsFindingNothing(issues, roots)

    private fun reportLookupsFindingNothing(issues: IssueHolder, roots: List<Any>) {
        if (null == core.valueLookupSearch || roots.isEmpty()) return
        val domainRoots = roots.map { if (it is TypedObject) untyped(it) else it }
        val visited = net.akehurst.language.agl.simple.IdentitySet<Any>()
        val todo = ArrayDeque<Any>().also { q -> domainRoots.forEach { q.add(it) } }
        // the values held at [place] of [holder] (directly, or in a collection with the index), and the values they hold
        fun valuesAt(holder: Any, place: String, v: Any?, index: Int?) {
            when {
                isPlainValue(v) -> Unit
                v is Map<*, *> -> v.entries.forEachIndexed { i, e -> valuesAt(holder, place, e.key, i); valuesAt(holder, place, e.value, i) }
                v is Collection<*> -> v.forEachIndexed { i, e -> valuesAt(holder, place, e, i) }
                v is net.akehurst.language.asm.api.AsmCollection -> v.elements.forEachIndexed { i, e -> valuesAt(holder, place, e, i) }
                v is net.akehurst.language.asm.api.AsmReference || v is net.akehurst.language.asm.api.AsmEnumLiteral -> Unit
                else -> {
                    val type = typeFor(v!!, StdLibDefault.AnyType)
                    val vt = type.resolvedDefinitionOrNull as? ValueType ?: return
                    val tv = toTypedObject(v, type)
                    vt.allProperty.filter { it.isDerived && net.akehurst.language.types.processor.ValueLookup.isLookupProperty(it) }.forEach { lp ->
                        val r = lookupOf(tv, lp, domainRoots)
                        if (null != r && r.found.isEmpty() && null == r.problem) {
                            val at = if (null == index) "'$place'" else "'$place' [$index]"
                            issues.error(
                                locationMap[holder], net.akehurst.language.reference.processor.ReferencesIssues.REF_058_LOOKUP_FINDS_NOTHING,
                                "Lookup '${lp.name.value}' of the '${vt.name.value}' at $at of the '${typeFor(holder, StdLibDefault.AnyType).typeName.value}' finds nothing"
                            )
                        }
                    }
                    storedValuesOf(v).forEach { (n, x) -> valuesAt(holder, "$place.$n", x, null) }
                }
            }
        }
        while (todo.isNotEmpty()) {
            val x = todo.removeFirst()
            if (isPlainValue(x) || visited.add(x).not()) continue
            storedValuesOf(x).forEach { (name, v) -> valuesAt(x, name, v, null) }
            todo.addAll(ownedChildrenOf(x))
        }
    }

    /** the stored properties of [obj] with their values (none for an object without a structured type, or a tuple) */
    private fun storedValuesOf(obj: Any): List<Pair<String, Any?>> {
        val type = typeFor(obj, StdLibDefault.AnyType)
        val td = type.resolvedDefinitionOrNull as? StructuredType ?: return emptyList()
        if (td is TupleType) return emptyList()
        return td.allProperty.filter { it.isStored }.map { p ->
            val v = when (obj) {
                is AsmStructure -> obj.getPropertyOrNull(PropertyValueName(p.name.value))
                else -> (ask(obj) { it.getProperty(obj, td, findAllResolvedPropertyOrNull(type, p.name), p.name.value) } as? Mapped.Handled)?.value
            }
            Pair(p.name.value, v)
        }
    }

    /** W16 (c): true if the key of [holder] reads its property [endName] */
    internal fun isReadByKey(holder: Any, endName: String): Boolean = endName in keyReadPropertiesOf(holder)

    /** the objects [holder] holds at [end], and true if it also holds a name that is not resolved (or failed) there */
    internal fun objectsAtEnd(holder: Any, end: EndOfAssociation): Pair<List<Any>, Boolean> {
        val stored = associationEndStore.read(holder, end)
        val elements = AssociationTwoWay.elementsOf(stored)
        val objects = elements.mapNotNull { AssociationTwoWay.targetOf(it) }
        return Pair(objects, objects.size < elements.count { null != it && Unit != it && it !is net.akehurst.language.asm.api.AsmNothing })
    }

    /** the names held at [end] of [holder] that are not resolved (elements that are not null, Unit or \$nothing and refer to no object) */
    internal fun unresolvedNamesAtEnd(holder: Any, end: EndOfAssociation): List<Any> =
        AssociationTwoWay.elementsOf(associationEndStore.read(holder, end))
            .filter { null != it && Unit != it && it !is net.akehurst.language.asm.api.AsmNothing && null == AssociationTwoWay.targetOf(it) }
            .map { it!! }

    /**
     * Resolution with ends (DP75a): [holder]'s own reference at [end] now refers to [target]; adds [holder] to the opposite end of [target]
     * (at the end of a List or OrderedSet, DP77a), where it is not already
     */
    internal fun linkOppositeByResolution(holder: Any, end: EndOfAssociation, target: Any) {
        val opp = end.oppositeEnd
        val stored = associationEndStore.read(target, opp)
        if (AssociationTwoWay.objectsIn(stored).none { it === holder }) associationEndStore.write(target, opp, AssociationTwoWay.with(stored, holder, opp))
    }

    // --- DP82a: replacing or dropping a sentence releases its old objects (Part I, Def. Domains) ---

    /** what [releaseOldObjects] did */
    class Release(
        /** by sentence, the remaining objects whose references became unresolved, or that lost an entry or a link (in the order found) */
        val touched: List<Pair<Any, List<Any>>>,
        /** the remaining objects that held an old object at a place that cannot be left empty: they hold a failed reference (reported) */
        val failed: List<Pair<Any, String>>
    )

    /** the association-owned ends of [td] (those stored outside the objects) */
    private fun associationOwnedEndsOf(td: StructuredType): List<EndOfAssociation> =
        typesDomain.namespace.flatMap { it.association }.filter { 2 == it.end.size }.flatMap { a -> a.end.map { it.endName.value } }.distinct()
            .mapNotNull { n -> EndOfAssociation.findOrNull(typesDomain, td, n)?.takeIf { it.isOwnedByAssociation } }

    /**
     * DP82a (David 31 December 2026): the old objects of a sentence parsed again or dropped ([oldRoots] and the objects they own) are released by every
     * remaining object (reached from [remainingRoots] by ownership): a reference with text to an old object is made unresolved again (keeping its
     * text); an old object held without text (a link entry, or a direct write at a 'ref' or 'cmp' place) is removed where the entry can be left out,
     * otherwise the place holds a failed reference (here: it is unset, and reported by the caller); an association-owned end is unlinked.
     * Both sides of a link together: an old object's end releases the remaining objects it holds, by the same kinds (its names are made unresolved,
     * and are never resolved again, review drop-P3 D1). The old objects release the remaining objects they own (their owned places that hold one
     * are emptied). No ERROR for the release itself. [remainingRootsBySentence]: the roots of each sentence that remains, by sentence.
     */
    fun releaseOldObjects(oldRoots: List<Any>, remainingRootsBySentence: List<Pair<Any, List<Any>>>): Release {
        /** adds to [into] every object owned from [roots] (the roots included) that is not in [stop], with [tag] */
        fun <V : Any> ownedClosure(roots: List<Any>, tag: V, into: IdentityMap<Any, V>, stop: IdentityMap<Any, *>?) {
            val todo = ArrayDeque<Any>()
            roots.forEach { r -> AssociationTwoWay.objectsIn(r).forEach { todo.add(it) } }
            while (todo.isNotEmpty()) {
                val x = todo.removeFirst()
                if (isPlainValue(x) || into.containsKey(x) || (null != stop && stop.containsKey(x))) continue
                into[x] = tag
                todo.addAll(ownedChildrenOf(x))
            }
        }
        // the objects that remain, each with its sentence; then the old objects: reached from the old roots without passing through one that remains
        val remaining = IdentityMap<Any, Any>()
        remainingRootsBySentence.forEach { (sentence, roots) -> ownedClosure(roots, sentence, remaining, null) }
        val old = IdentityMap<Any, Unit>()
        ownedClosure(oldRoots, Unit, old, remaining)
        if (0 == old.size) return Release(emptyList(), emptyList())
        fun isOld(o: Any?): Boolean = null != o && null != old[o]
        val touched = IdentityMap<Any, Any>()
        val failed = mutableListOf<Pair<Any, String>>()
        fun touch(h: Any) { if (touched.containsKey(h).not()) touched[h] = remaining[h]!! }

        /** [v] with every object that [isGone] holds released: (changed, the new value or null if the place is to be emptied, unused) */
        fun released(v: Any?, isGone: (Any?) -> Boolean): Triple<Boolean, Any?, Boolean> {
            return when {
                null == v || Unit == v || v is AsmNothing -> Triple(false, v, false)
                v is AsmReference || v is Reference<*, *> -> when {
                    isGone(AssociationTwoWay.targetOf(v)) -> when {
                        // a reference made from its target by a write has no text: it goes like a direct object
                        v is AsmReferenceSimple && v.pathFromValue -> Triple(true, null, false)
                        // a reference with text is made unresolved again, keeping its text and recorded type
                        v is ResolvableReference<*, *> -> { v.resetResolution(); Triple(true, v, false) }
                        else -> Triple(true, null, false)
                    }
                    else -> Triple(false, v, false)
                }

                isGone(v) -> Triple(true, null, false)
                isTupleValue(v) -> if ((v as AsmStructure).propertyOrdered.any { holdsOld(it.value, isGone) }) Triple(true, null, false) else Triple(false, v, false)
                v is Map<*, *> -> {
                    var changed = false
                    val m = LinkedHashMap<Any?, Any?>()
                    v.entries.forEach { (k, x) ->
                        val rk = released(k, isGone)
                        val rx = released(x, isGone)
                        when {
                            rk.first && null == rk.second -> changed = true // a key holding an old object: the entry goes
                            rx.first && null == rx.second -> changed = true
                            else -> { if (rk.first || rx.first) changed = true; m[rk.second] = rx.second }
                        }
                    }
                    if (changed) Triple(true, m, false) else Triple(false, v, false)
                }

                v is AsmListSeparated || v is ListSeparated<*, *, *> -> {
                    val els = AssociationTwoWay.elementsOf(v)
                    val rs = els.map { released(it, isGone) } // each once: a reference with text is reset in place
                    val gone = rs.indices.filter { rs[it].first && null == rs[it].second }.toSet()
                    when {
                        gone.isEmpty() -> Triple(rs.any { it.first }, v, false)
                        // a separator that goes leaves no well-formed value: the property is unset
                        gone.any { 1 == it % 2 } -> Triple(true, null, false)
                        else -> {
                            // the items kept, each followed by the separator after it, except the last
                            val kept = els.indices.filter { 0 == it % 2 && it !in gone }
                            val out = kept.flatMapIndexed { n, k -> if (n < kept.size - 1) listOf(rs[k].second, els[k + 1]) else listOf(rs[k].second) }
                            Triple(true, sameKindAs(v, out), false)
                        }
                    }
                }

                v is AsmList || v is Collection<*> -> {
                    val rs = AssociationTwoWay.elementsOf(v).map { e -> Pair(e, released(e, isGone)) }
                    if (rs.none { it.second.first }) Triple(false, v, false)
                    else Triple(true, sameKindAs(v, rs.filterNot { it.second.first && null == it.second.second }.map { it.second.second }), false)
                }

                else -> Triple(false, v, false)
            }
        }

        fun isRemaining(o: Any?): Boolean = null != o && null != remaining[o]

        /** releases at [h]'s stored [places] the objects that [isGone] holds; true if anything changed */
        fun releaseAt(h: Any, td: StructuredType, places: List<PropertyDeclaration>, isGone: (Any?) -> Boolean, report: Boolean): Boolean {
            var any = false
            places.forEach { p ->
                val name = p.name.value
                val stored = storedValueAt(h, td, name) ?: return@forEach
                val (changed, nv, _) = released(stored, isGone)
                if (changed.not()) return@forEach
                any = true
                if (nv === stored) return@forEach // references with text reset in place
                writeOwnedPlace(h, td, name, nv)
                val end = classOwnedEndsOf(td).firstOrNull { it.name == name }
                when {
                    null != nv -> Unit
                    null != end -> if (end.isRequiredSingle && 0L != core.currentStep) core.stepRequiredEnds.add(Pair(h, end))
                    p.typeInstance.isNullable || p.typeInstance.isCollection -> Unit
                    report -> failed.add(Pair(h, name))
                }
            }
            return any
        }

        /** unlinks at [h]'s association-owned ends the objects that [isGone] holds; true if anything changed */
        fun unlinkAt(h: Any, td: StructuredType, isGone: (Any?) -> Boolean): Boolean {
            var any = false
            associationOwnedEndsOf(td).forEach { end ->
                val stored = associationEndStore.read(h, end)
                val held = AssociationTwoWay.objectsIn(stored).filter { isGone(it) }
                if (held.isEmpty()) return@forEach
                any = true
                var v = stored
                held.forEach { o -> v = AssociationTwoWay.without(v, o, end) }
                associationEndStore.write(h, end, v)
                if (end.isRequiredSingle && 0L != core.currentStep) core.stepRequiredEnds.add(Pair(h, end))
            }
            return any
        }

        // every remaining object releases the old objects: stored properties (class-owned ends among them) and association-owned ends
        remaining.entries.map { it.first }.forEach { r ->
            val td = typeFor(r, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return@forEach
            if (td is TupleType) return@forEach
            val a = releaseAt(r, td, td.allProperty.filter { it.isStored }, ::isOld, true)
            val b = unlinkAt(r, td, ::isOld)
            if (a || b) touch(r)
        }
        // both sides of a link together: the old objects' ends release the remaining objects, each entry by its own kind (a name is made
        // unresolved, it is never resolved again, review drop-P3 D1); nothing is reported for an old object
        old.entries.map { it.first }.forEach { o ->
            val td = typeFor(o, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return@forEach
            if (td is TupleType) return@forEach
            releaseAt(o, td, classOwnedEndsOf(td).mapNotNull { e -> td.findAllPropertyOrNull(PropertyName(e.name)) }, ::isRemaining, false)
            unlinkAt(o, td, ::isRemaining)
        }
        // the old objects release the remaining objects they own (their owned places are emptied, the step's resolution may give them a new owner)
        old.entries.map { it.first }.forEach { o ->
            val td = typeFor(o, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return@forEach
            compositePropertiesOf(td).forEach { place -> ownedAt(o, td, place).filter { isRemaining(it) }.forEach { c -> emptyOf(o, place, c) } }
        }
        return Release(touched.entries.groupBy({ it.second }, { it.first }).toList(), failed)
    }

    private fun holdsOld(v: Any?, isOld: (Any?) -> Boolean): Boolean {
        val t = AssociationTwoWay.targetOf(v) ?: return false
        return when {
            isOld(t) -> true
            isTupleValue(t) -> (t as AsmStructure).propertyOrdered.any { holdsOld(it.value, isOld) }
            t is Map<*, *> -> t.entries.any { (k, x) -> holdsOld(k, isOld) || holdsOld(x, isOld) }
            t is AsmList || t is Collection<*> -> AssociationTwoWay.elementsOf(t).any { holdsOld(it, isOld) }
            else -> false
        }
    }

    /** DP81a: this front's record of end writes (a front serves one call, A2) */
    private val _endWriteJournal = EndWriteJournal()

    /** DP81a: the take-outs of implicit moves made during the recorded parts, and the marks of the parts (take-outs, objects built before) */
    private val _takeOutJournal = mutableListOf<TakeOut>()
    private val _takeOutMarks = ArrayDeque<Pair<Int, Long>>()
    private var _journalDepth = 0

    /** DP112b: the last outermost expression evaluation (through any front of this accessor-mutator; the units of an m2m run do not interleave) */
    override val lastEvaluation: Long get() = core.currentEvaluation

    override fun beginStoringResultOf(evaluation: Long): Long {
        val before = core.storingEvaluation
        core.storingEvaluation = evaluation
        return before
    }

    override fun endStoringResultOf(mark: Long) {
        core.storingEvaluation = mark
    }

    override fun beginEndWriteJournal(): Int {
        // the outermost part is one expression evaluation (DP112b)
        if (0 == core.evaluationDepth) {
            core.currentEvaluation = ++core.evaluationCount
        }
        core.evaluationDepth++
        _journalDepth++
        _takeOutMarks.addLast(Pair(_takeOutJournal.size, core.allocationCount))
        return _endWriteJournal.begin()
    }

    override fun endEndWriteJournal(mark: Int, undo: Boolean) {
        val (takeOutMark, allocationMark) = _takeOutMarks.removeLast()
        // Q28: only links that reach an object that existed before the part are undone; links between two objects built meanwhile stay
        _endWriteJournal.end(mark, undo, associationEndStore) { o -> (core.allocation[o] ?: 0L) > allocationMark }
        if (undo) undoTakeOuts(takeOutMark, allocationMark)
        _journalDepth--
        core.evaluationDepth--
        if (0 == _journalDepth) _takeOutJournal.clear()
    }


    /**
     * DP81a with implicit moves: the take-outs made since [mark] are undone, latest first (those at ends by the end journal), and their records
     * dropped (DP113a); an object that a take-out is undone for is afterwards held only at the place where it stood before the first of them:
     * every other owned place of an object built in the caught part (after [allocationMark]) that holds it is emptied (review A3)
     */
    private fun undoTakeOuts(mark: Int, allocationMark: Long) {
        val undone = mutableListOf<TakeOut>()
        while (_takeOutJournal.size > mark) {
            val t = _takeOutJournal.removeAt(_takeOutJournal.lastIndex)
            t.undoWrite?.invoke()
            if (t.byEnd.not()) t.restore()
            core.stepTakeOuts.removeAll { it === t }
            undone.add(t)
        }
        val children = mutableListOf<Any>()
        undone.forEach { t -> if (children.none { it === t.child }) children.add(t.child) }
        children.forEach { c ->
            val first = undone.last { it.child === c }
            ownerPlacesOf(c).filter { (o, p) -> (o === first.owner && p == first.place).not() && (core.allocation[o] ?: 0L) > allocationMark && holdsNow(o, p, c) }
                .forEach { (o, p) -> emptyOf(o, p, c) }
            setOwnerPlacesOf(c, listOf(Pair(first.owner, first.place)))
        }
    }

    /** takes [child] out of the owned place ([owner], [place]) without any test or record (an undo) */
    private fun emptyOf(owner: Any, place: String, child: Any) {
        val td = typeFor(owner, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return
        val end = EndOfAssociation.findOrNull(typesDomain, td, place)
        if (null != end) {
            AssociationTwoWay.apply(associationEndStore, AssociationTwoWay.plan(associationEndStore, owner, end, AssociationTwoWay.without(associationEndStore.read(owner, end), child, end)))
        } else {
            val stored = storedValueAt(owner, td, place) ?: return
            when (val w = withoutObject(stored, child)) {
                is Without.Unset -> writeOwnedPlace(owner, td, place, null)
                is Without.Value -> writeOwnedPlace(owner, td, place, w.value)
                is Without.Refused -> Unit
            }
        }
    }

    /**
     * G1 (nothing owns itself): one of [children] that is [owner] itself or owns [owner], directly or through other objects,
     * by 'cmp' properties or 'cmp' ends; null if there is none
     */
    private fun ownedByItselfOrNull(owner: Any, children: List<Any>): Any? = children.firstOrNull { c ->
        val visited = IdentityMap<Any, Unit>()
        val todo = ArrayDeque<Any>().also { it.add(c) }
        var found = false
        while (todo.isNotEmpty() && found.not()) {
            val x = todo.removeFirst()
            when {
                x === owner -> found = true
                null != visited[x] -> Unit
                else -> {
                    visited[x] = Unit
                    todo.addAll(ownedChildrenOf(x))
                }
            }
        }
        found
    }

    /** the objects that [obj] owns directly: those held by its 'cmp' properties and 'cmp' ends */
    private fun ownedChildrenOf(obj: Any): List<Any> {
        if (obj is AsmPrimitive || obj is String || obj is Number || obj is Boolean) return emptyList()
        val td = typeFor(obj, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return emptyList()
        if (td is TupleType) return emptyList()
        return compositePropertiesOf(td).flatMap { name -> ownedAt(obj, td, name) }
    }

    /** the objects that [obj] holds at its owned place [name] (a 'cmp' property or a 'cmp' end) */
    private fun ownedAt(obj: Any, td: StructuredType, name: String): List<Any> {
        val place = placeOf(td, name)
        val end = place.end
        val stored = when {
            null != end -> associationEndStore.read(obj, end)
            obj is AsmStructure -> obj.getPropertyOrNull(PropertyValueName(name))
            else -> {
                val type = typeFor(obj, StdLibDefault.AnyType)
                val p = findAllResolvedPropertyOrNull(type, PropertyName(name))
                (ask(obj) { it.getProperty(obj, type.resolvedDefinitionOrNull, p, name) } as? Mapped.Handled)?.value
            }
        }
        if (null != end) return AssociationTwoWay.objectsIn(stored).filterNot { isPlainValue(it) }
        val p = place.property
        // a place that is not an owned property (e.g. read for reachability, DP112b) gives every object it holds
        return if (null == p || place.owned.not()) AssociationTwoWay.objectsIn(stored).filterNot { isPlainValue(it) }
        else ownedObjectsIn(stored, p.typeInstance, p.isComposite)
    }

    /** what [ownedAt] needs to know of a place, found once per type and name (the ownership checks walk the owned objects on every write) */
    private class PlaceInfo(val end: EndOfAssociation?, val property: PropertyDeclaration?, val owned: Boolean)

    private val _placeInfoCache = HashMap<Pair<QualifiedName, String>, PlaceInfo>()

    private fun placeOf(td: StructuredType, name: String): PlaceInfo = _placeInfoCache.getOrPut(Pair(td.qualifiedName, name)) {
        val p = td.findAllPropertyOrNull(PropertyName(name))
        PlaceInfo(EndOfAssociation.findOrNull(typesDomain, td, name), p, null != p && (p.isComposite || holdsCmpTupleField(p.typeInstance)))
    }

    // --- 'cmp' tuple fields are owned places (Part I, moving out of a temporary; the definition thread 1 Jan 2027) ---

    private fun isTupleValue(v: Any?): Boolean = v is AsmStructure && v.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName

    /** the tuple types written at any depth of [ti]: itself, in type arguments (collections, tuple fields) and in written union alternatives */
    private fun tupleTypesIn(ti: TypeInstance, seen: MutableSet<TypeInstance> = mutableSetOf()): List<TupleTypeInstance> {
        if (seen.add(ti).not()) return emptyList()
        return when (ti) {
            is TupleTypeInstance -> listOf(ti) + ti.typeArguments.flatMap { tupleTypesIn(it.type, seen) }
            is net.akehurst.language.types.asm.UnionTypeInstance -> ti.writtenAlternatives.flatMap { tupleTypesIn(it, seen) }
            else -> ti.typeArguments.flatMap { tupleTypesIn(it.type, seen) }
        }
    }

    private val _holdsCmpTupleFieldCache = HashMap<TypeInstance, Boolean>()

    /** true if a tuple type at any depth of [ti] has a field marked 'cmp' */
    private fun holdsCmpTupleField(ti: TypeInstance): Boolean = _holdsCmpTupleFieldCache[ti] ?: tupleTypesIn(ti)
        .any { tt -> tt.typeArguments.any { f -> (f as? TypeArgumentNamed)?.characteristics?.contains(PropertyCharacteristic.COMPOSITE) == true } }
        .also { _holdsCmpTupleFieldCache[ti] = it }

    /**
     * the objects that the value [stored] of an owned place of static type [ti] owns: with [cmp] every object it holds (in collections at any depth,
     * and in every field of the tuples it holds, the 'cmp' shorthand on a tuple-typed property), otherwise those in the fields marked 'cmp'
     * of the tuples it holds; a tuple's type is the tuple type of [ti] with the same field names
     */
    private fun ownedObjectsIn(stored: Any?, ti: TypeInstance, cmp: Boolean): List<Any> {
        val result = mutableListOf<Any>()
        val tuples by lazy { tupleTypesIn(ti) }
        fun walk(v: Any?, cmpHere: Boolean) {
            val t = AssociationTwoWay.targetOf(v) ?: return
            when {
                isTupleValue(t) -> {
                    val tv = t as AsmStructure
                    val names = tv.propertyOrdered.map { it.name.value }.toSet()
                    val tt = tuples.firstOrNull { tt -> tt.typeArguments.mapNotNull { (it as? TypeArgumentNamed)?.name?.value }.toSet() == names }
                    tv.propertyOrdered.forEach { fp ->
                        val f = tt?.typeArguments?.firstOrNull { (it as? TypeArgumentNamed)?.name?.value == fp.name.value } as? TypeArgumentNamed
                        walk(fp.value, cmpHere || f?.characteristics?.contains(PropertyCharacteristic.COMPOSITE) == true)
                    }
                }

                t is Map<*, *> -> t.entries.forEach { (k, x) -> walk(k, cmpHere); walk(x, cmpHere) }
                t is AsmList || t is Collection<*> -> AssociationTwoWay.elementsOf(t).forEach { walk(it, cmpHere) }
                isPlainValue(t) -> Unit
                cmpHere -> result.add(t)
            }
        }
        walk(stored, cmp)
        return result
    }

    /** true if [v] is [child], or holds it in a tuple field or a nested collection, at any depth */
    private fun holdsAtAnyDepth(v: Any?, child: Any): Boolean {
        val t = AssociationTwoWay.targetOf(v) ?: return false
        return when {
            t === child -> true
            isTupleValue(t) -> (t as AsmStructure).propertyOrdered.any { holdsAtAnyDepth(it.value, child) }
            t is Map<*, *> -> t.entries.any { (k, x) -> holdsAtAnyDepth(k, child) || holdsAtAnyDepth(x, child) }
            t is AsmList || t is Collection<*> -> AssociationTwoWay.elementsOf(t).any { holdsAtAnyDepth(it, child) }
            else -> false
        }
    }

    /** [children] are to stand at the owned place [place] of [owner] */
    private class OwnedPlacement(val owner: Any, val place: String, val children: List<Any>)

    private fun ownerPlacesOf(obj: Any): List<Pair<Any, String>> = when (obj) {
        is AsmStructureSimple -> obj.ownerPlaces
        else -> core.ownerPlaces[obj] ?: emptyList()
    }

    private fun setOwnerPlacesOf(obj: Any, places: List<Pair<Any, String>>) {
        when (obj) {
            is AsmStructureSimple -> obj.ownerPlaces = places
            else -> if (places.isEmpty()) core.ownerPlaces.remove(obj) else core.ownerPlaces[obj] = places
        }
    }

    /** true if the owned place ([owner], [place]) holds [child] now */
    private fun holdsNow(owner: Any, place: String, child: Any): Boolean {
        val td = typeFor(owner, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return false
        return ownedAt(owner, td, place).any { it === child }
    }

    /**
     * Owned at most once (Part I, Def. Domains, places that count): after [placements] (which replace what their places hold),
     * an object that would stand at two owned places, or twice at one, with the owned place it already stands at; null if there is none.
     * The places an object has stood at are recorded as it is placed; a recorded place that no longer holds it does not count.
     */
    private fun ownedElsewhereOrNull(placements: List<OwnedPlacement>): Pair<Any, Pair<Any, String>>? {
        fun isReplaced(owner: Any, place: String) = placements.any { it.owner === owner && it.place == place }
        val placed = IdentityMap<Any, OwnedPlacement>()
        placements.filter { placesCount(it.owner) }.forEach { pl ->
            pl.children.forEach { c ->
                placed[c]?.let { first -> return Pair(c, Pair(first.owner, first.place)) }
                placed[c] = pl
                ownerPlacesOf(c).firstOrNull { (o, p) -> isReplaced(o, p).not() && placesCount(o) && holdsNow(o, p, c) }?.let { return Pair(c, it) }
            }
        }
        return null
    }

    /** after a write of [children] at the owned place ([owner], [place]): the places each child stands at, the ones that no longer hold it dropped */
    private fun recordOwnerPlaces(owner: Any, place: String, children: List<Any>) {
        children.forEach { c ->
            val kept = ownerPlacesOf(c).filter { (o, p) -> (o === owner && p == place).not() && holdsNow(o, p, c) }
            setOwnerPlacesOf(c, kept + Pair(owner, place))
        }
    }

    private fun issueOwnedTwice(owner: Any, propertyName: String, child: Any, other: Pair<Any, String>, reason: String? = null) {
        val ownerType = typeFor(owner, StdLibDefault.AnyType).typeName.value
        val childType = typeFor(child, StdLibDefault.AnyType).typeName.value
        val otherType = typeFor(other.first, StdLibDefault.AnyType).typeName.value
        val where = if (other.first === owner && other.second == propertyName) "twice in '$propertyName' of the '$ownerType'" else "in '$propertyName' of the '$ownerType' and in '${other.second}' of the '$otherType'"
        issues.error(
            locationMap[owner], ExpressionsIssues.EXP_158_OWNED_TWICE,
            "The '$childType' would be owned $where: nothing is set" + (reason?.let { " (it is not taken out of '${other.second}': $it)" } ?: "")
        )
    }

    /** EXP-158 for the object [child] found owned elsewhere by [ownedElsewhereOrNull], with the reason it did not move out of its other place */
    private fun issueOwnedTwiceFound(owner: Any, propertyName: String, child: Any, other: Pair<Any, String>) {
        val atOtherPlace = (other.first === owner && other.second == propertyName).not()
        issueOwnedTwice(owner, propertyName, child, other, if (atOtherPlace) whyNotMovable(other.first, other.second, child) else null)
    }

    // --- implicit move out of a temporary (Part I, DP90a as changed by David 1 January 2027, 15:15 CET; DP112b; DP113a) ---

    /** the outcome of [takeOutFor]: the take-outs made, or the one that cannot be made (none is then made) */
    private sealed class Moves {
        class Made(val takeOuts: List<TakeOut>) : Moves()
        class Refused(val child: Any, val owner: Any, val place: String, val reason: String) : Moves()
    }

    /** a new value of an owned place without one object: unset, a new value, or no well-formed value (the reason) */
    private sealed class Without {
        object Unset : Without()
        class Value(val value: Any) : Without()
        class Refused(val reason: String) : Without()
    }

    private var _identityReadPropertiesCache = mapOf<QualifiedName, Set<String>>()

    /** A8: the properties of [holder]'s type that an identity definition reads (decided by declaration): its key, and its identity definition */
    private fun identityReadPropertiesOf(holder: Any): Set<String> {
        val td = typeFor(holder, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return emptySet()
        _identityReadPropertiesCache[td.qualifiedName]?.let { return it }
        val result = keyReadPropertiesOf(holder) + (core.identityDefinitions.definitionFor(td)?.readProperties ?: emptySet())
        _identityReadPropertiesCache = _identityReadPropertiesCache + (td.qualifiedName to result)
        return result
    }

    /** A8: true if any identity definition of the domain reads [place] of [owner] (by declaration, through any path, subtypes included) */
    private fun identityReadsPlace(owner: Any, place: String): Boolean {
        val td = typeFor(owner, StdLibDefault.AnyType).resolvedDefinitionOrNull ?: return false
        return core.identityReadPlaces.isRead(td, place)
    }

    /** the number of the expression evaluation that a write made now belongs to (DP112b), 0 if none */
    private fun evaluationOfWrite(): Long = when {
        0L != core.storingEvaluation -> core.storingEvaluation
        0 < core.evaluationDepth -> core.currentEvaluation
        else -> 0
    }

    /**
     * DP112b: in an m2m run, [child] moves out of [owner] only inside one expression evaluation: both were built by the evaluation that makes
     * the write (or whose result it stores directly), and no object that this evaluation did not build can reach either
     */
    private fun movesWithinEvaluation(owner: Any, child: Any): Boolean {
        val e = evaluationOfWrite()
        return 0L != e && e == core.builtInEvaluation[owner] && e == core.builtInEvaluation[child]
                && core.reachedFromOutside.contains(owner).not() && core.reachedFromOutside.contains(child).not()
    }

    /** null if [child] may be taken out of the owned place ([owner], [place]) by an implicit move, otherwise the reason it may not */
    private fun whyNotMovable(owner: Any, place: String, child: Any): String? {
        val ownerType = typeFor(owner, StdLibDefault.AnyType).typeName.value
        return when {
            0L == core.currentStep || builtInStepOf(owner) != core.currentStep -> "the '$ownerType' is not a temporary built in this step, so it keeps its part"
            place in identityReadPropertiesOf(owner) || identityReadsPlace(owner, place) -> "an identity reads '$place' of the '$ownerType', so it cannot give up its part"
            core.movesOnlyWithinEvaluation && movesWithinEvaluation(owner, child).not() ->
                "in an m2m run an object moves out of a temporary only inside the expression evaluation that built both"
            else -> null
        }
    }

    /** the value that the owned place ([owner], [place]) holds, as stored (not an association end) */
    private fun storedValueAt(owner: Any, td: StructuredType, place: String): Any? = when (owner) {
        is AsmStructure -> owner.getPropertyOrNull(PropertyValueName(place))
        else -> {
            val type = typeFor(owner, StdLibDefault.AnyType)
            val p = findAllResolvedPropertyOrNull(type, PropertyName(place))
            (ask(owner) { it.getProperty(owner, td, p, place) } as? Mapped.Handled)?.value
        }
    }

    /** [elements] in a collection of the same kind as [like] (mutable, so that a Kotlin property may hold it) */
    private fun sameKindAs(like: Any, elements: List<Any?>): Any = when (like) {
        is AsmListSeparated -> AsmListSeparatedSimple(elements.filterNotNull().toSeparatedList<Any, Any, Any>())
        is AsmList -> AsmListSimple(elements.filterNotNull())
        is ListSeparated<*, *, *> -> elements.toSeparatedList<Any?, Any?, Any?>()
        is OrderedSet<*> -> elements.toMutableOrderedSet()
        is net.akehurst.kotlinx.collections.Bag<*> -> elements.toMutableBag()
        is Set<*> -> elements.toCollection(LinkedHashSet())
        else -> elements.toMutableList()
    }

    /**
     * [stored] without [child], found by object (not by '=='): a single place is unset; from a collection the element goes; from a Map its entry;
     * from a ListSeparated the item with the separator after it (before it, if it is the last item); a separator, or the last alternative of
     * an Ambiguity, cannot go
     */
    private fun withoutObject(stored: Any, child: Any): Without = when {
        // at a 'cmp' tuple field the tuple goes where its entry can be left out, otherwise the property holding it is unset (recheck K9)
        isTupleValue(stored) -> if (holdsAtAnyDepth(stored, child)) Without.Unset else Without.Value(stored)
        else -> withoutObjectIn(stored, child)
    }

    /** an element that holds [child]: [child] itself, a tuple holding it (the tuple goes), or a nested collection (it gets a new value) */
    private fun elementWithout(el: Any?, child: Any): Pair<Boolean, Any?> {
        val t = AssociationTwoWay.targetOf(el)
        return when {
            t === child -> Pair(true, null)
            null != t && isTupleValue(t) && holdsAtAnyDepth(t, child) -> Pair(true, null)
            null != t && (t is AsmList || t is Collection<*>) && t !is Map<*, *> && holdsAtAnyDepth(t, child) -> when (val w = withoutObjectIn(t, child)) {
                is Without.Value -> Pair(false, w.value)
                else -> Pair(false, el)
            }
            else -> Pair(false, el)
        }
    }

    private fun withoutObjectIn(stored: Any, child: Any): Without = when (stored) {
        is net.akehurst.language.types.asm.Ambiguity<*> -> {
            val rest = stored.alternative.filter { AssociationTwoWay.targetOf(it) !== child }
            if (rest.isEmpty()) Without.Refused("it is the last alternative of an Ambiguity") else Without.Value(net.akehurst.language.types.asm.Ambiguity(rest))
        }

        // an entry whose key holds the object goes whole (a key is not changed); a value that is it or a tuple holding it takes its entry with it,
        // a collection value gets a new value
        is Map<*, *> -> Without.Value(stored.entries.mapNotNull { (k, v) ->
            when {
                holdsAtAnyDepth(k, child) -> null
                else -> elementWithout(v, child).let { (goes, nv) -> if (goes) null else Pair(k, nv) }
            }
        }.associateTo(LinkedHashMap<Any?, Any?>()) { it })

        is AsmListSeparated, is ListSeparated<*, *, *> -> {
            val elements = AssociationTwoWay.elementsOf(stored)
            val i = elements.indexOfFirst { elementWithout(it, child).first }
            when {
                i < 0 -> Without.Value(sameKindAs(stored, elements))
                1 == i % 2 -> Without.Refused("it is a separator of a ListSeparated")
                i + 1 < elements.size -> Without.Value(sameKindAs(stored, elements.filterIndexed { j, _ -> j != i && j != i + 1 }))
                else -> Without.Value(sameKindAs(stored, elements.filterIndexed { j, _ -> j != i && j != i - 1 }))
            }
        }

        is AsmList, is Collection<*> -> Without.Value(sameKindAs(stored, AssociationTwoWay.elementsOf(stored).map { el -> elementWithout(el, child) }
            .filterNot { it.first }.map { it.second }))
        else -> if (AssociationTwoWay.targetOf(stored) === child) Without.Unset else Without.Value(stored)
    }

    /**
     * takes [child] out of the owned place ([owner], [place]) for it to stand at ([newOwner], [newPlace]): the take-out, or the reason it cannot
     * be made (a Kotlin-bound place that cannot be unset, a separator, the last alternative of an Ambiguity)
     */
    private fun takeOutOf(owner: Any, place: String, child: Any, newOwner: Any, newPlace: String): Any {
        val td = typeFor(owner, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return "the type of its owner is not known"
        val end = EndOfAssociation.findOrNull(typesDomain, td, place)
        if (null != end) {
            // at a 'cmp' end the link is removed at both ends (two-way write, journalled for DP81a)
            val writes = AssociationTwoWay.plan(associationEndStore, owner, end, AssociationTwoWay.without(associationEndStore.read(owner, end), child, end))
            val before = writes.map { w -> Triple(w.holder, w.end, associationEndStore.read(w.holder, w.end)) }
            AssociationTwoWay.apply(associationEndStore, writes, _endWriteJournal)
            writes.forEach { w -> if (w.end.isRequiredSingle && AssociationTwoWay.objectsIn(w.value).isEmpty()) core.stepRequiredEnds.add(Pair(w.holder, w.end)) }
            return TakeOut(child, owner, place, newOwner, newPlace, end.isMany.not(), true) {
                before.asReversed().forEach { (h, e, v) -> associationEndStore.write(h, e, v) }
            }
        }
        val stored = storedValueAt(owner, td, place) ?: return "its place holds nothing"
        val kept = sameKindOrSelf(stored)
        val ownedBefore = ownedAt(owner, td, place)
        // recheck K9: other parts that go with a removed tuple are lost with it (DP113a reports them too)
        fun withLost(t: TakeOut): TakeOut {
            val after = ownedAt(owner, td, place)
            t.lost = ownedBefore.filter { o -> o !== child && after.none { it === o } }
            return t
        }
        return when (val w = withoutObject(stored, child)) {
            is Without.Refused -> w.reason
            is Without.Unset -> writeOwnedPlace(owner, td, place, null)?.let { "its place cannot be unset: $it" }
                ?: withLost(TakeOut(child, owner, place, newOwner, newPlace, true, false) { writeOwnedPlace(owner, td, place, kept) })

            is Without.Value -> writeOwnedPlace(owner, td, place, w.value)?.let { "its place cannot be changed: $it" }
                ?: withLost(TakeOut(child, owner, place, newOwner, newPlace, false, false) { writeOwnedPlace(owner, td, place, kept) })
        }
    }

    /** a copy of a collection [stored] (a Kotlin property may change the collection it holds in place), otherwise [stored] itself */
    private fun sameKindOrSelf(stored: Any): Any = when (stored) {
        is AsmList, is Collection<*> -> sameKindAs(stored, AssociationTwoWay.elementsOf(stored))
        is Map<*, *> -> stored.entries.associateTo(LinkedHashMap<Any?, Any?>()) { it.key to it.value }
        else -> stored
    }

    /** writes [value] (null: unset) at the owned place ([owner], [place]) without any test; null, or why the place cannot be written */
    private fun writeOwnedPlace(owner: Any, td: StructuredType, place: String, value: Any?): String? = when (owner) {
        is AsmStructureSimple -> {
            if (null == value) owner.unsetProperty(PropertyValueName(place)) else owner.setProperty(PropertyValueName(place), value)
            null
        }

        else -> {
            val p = findAllResolvedPropertyOrNull(typeFor(owner, StdLibDefault.AnyType), PropertyName(place))
            when (val r = chain.first { it.setProperty(owner, td, p, place, false, value) }) {
                is Mapped.Handled -> r.issues.filter { it.kind == net.akehurst.language.issues.api.LanguageIssueKind.ERROR }.takeIf { it.isNotEmpty() }?.joinToString { it.message }
                is Mapped.Failed -> r.message
                else -> "no mapping can set it"
            }
        }
    }

    /**
     * Part I, moving out of a temporary: each object that [placements] put at an owned place, and that another owned place Q that counts would
     * still hold after the write's own changes, is taken out of Q first if it may move ([whyNotMovable]). All take-outs are made, or none.
     * An object that may not move is left where it is, for [ownedElsewhereOrNull] to find. Where one write takes several objects out of one
     * ListSeparated, its items go first, each with its separator.
     */
    private fun takeOutFor(placements: List<OwnedPlacement>): Moves {
        if (0L == core.currentStep) return Moves.Made(emptyList())
        fun isReplaced(owner: Any, place: String) = placements.any { it.owner === owner && it.place == place }
        class Candidate(val child: Any, val owner: Any, val place: String, val newOwner: Any, val newPlace: String)

        val candidates = placements.flatMap { pl ->
            pl.children.flatMap { c ->
                ownerPlacesOf(c).filter { (o, p) -> isReplaced(o, p).not() && placesCount(o) && holdsNow(o, p, c) && null == whyNotMovable(o, p, c) }
                    .map { (o, p) -> Candidate(c, o, p, pl.owner, pl.place) }
            }
        }
        if (candidates.isEmpty()) return Moves.Made(emptyList())
        fun isSeparator(cd: Candidate): Boolean {
            val td = typeFor(cd.owner, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return false
            val stored = storedValueAt(cd.owner, td, cd.place)
            return (stored is AsmListSeparated || stored is ListSeparated<*, *, *>) && 1 == AssociationTwoWay.elementsOf(stored).indexOfFirst { AssociationTwoWay.targetOf(it) === cd.child } % 2
        }

        val done = mutableListOf<TakeOut>()
        candidates.sortedBy { if (isSeparator(it)) 1 else 0 }.forEach { cd ->
            // an earlier take-out of this write may have taken it already (a separator with its item)
            if (holdsNow(cd.owner, cd.place, cd.child)) {
                when (val t = takeOutOf(cd.owner, cd.place, cd.child, cd.newOwner, cd.newPlace)) {
                    is TakeOut -> done.add(t)
                    else -> {
                        done.asReversed().forEach { it.restore() }
                        return Moves.Refused(cd.child, cd.owner, cd.place, t as String)
                    }
                }
            }
        }
        return Moves.Made(done)
    }

    /** the write is refused after [takeOuts] were made: they are undone */
    private fun restoreTakeOuts(takeOuts: List<TakeOut>) = takeOuts.asReversed().forEach { it.restore() }

    /** the write with [takeOuts] is made: each is recorded for DP113a and for an undo (DP81a) */
    private fun keepTakeOuts(takeOuts: List<TakeOut>) {
        takeOuts.forEach { t ->
            core.stepTakeOuts.add(t)
            _takeOutJournal.add(t)
            setOwnerPlacesOf(t.child, ownerPlacesOf(t.child).filter { (o, p) -> (o === t.owner && p == t.place).not() })
        }
    }

    /** DP112b: a write of [values] into [holder] in an m2m run: the objects built by an evaluation that the write lets an object it did not build reach */
    private fun noteReach(holder: Any, values: List<Any>) {
        if (core.movesOnlyWithinEvaluation.not()) return
        val h = core.builtInEvaluation[holder] ?: 0L
        val holderReachedFromOutside = core.reachedFromOutside.contains(holder)
        values.forEach { v ->
            val e = core.builtInEvaluation[v] ?: 0L
            if (0L != e && (h != e || holderReachedFromOutside)) markReachedFromOutside(v)
        }
    }

    private fun markReachedFromOutside(obj: Any) {
        val todo = ArrayDeque<Any>().also { it.add(obj) }
        while (todo.isNotEmpty()) {
            val x = todo.removeFirst()
            if (0L != (core.builtInEvaluation[x] ?: 0L) && core.reachedFromOutside.add(x)) todo.addAll(storedObjectsOf(x))
        }
    }

    /** the objects that [obj] holds in its stored properties and ends, followed through resolved references */
    private fun storedObjectsOf(obj: Any): List<Any> {
        if (obj is AsmPrimitive || obj is String || obj is Number || obj is Boolean) return emptyList()
        val td = typeFor(obj, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return emptyList()
        val props = td.allProperty.filter { it.isStored }.map { it.name.value } + classOwnedEndsOf(td).map { it.name }
        return props.distinct().flatMap { name -> ownedAt(obj, td, name) }
    }

    /**
     * DP113a: at the end of the step, a take-out whose old owner is in the result is an ERROR naming the object, the place, the part and its
     * new owner; not where the single place was assigned again, nor where the collection holds the same object again
     */
    private fun reportPartsMovedAway(issues: IssueHolder) {
        core.stepTakeOuts.forEach { t ->
            val td = typeFor(t.owner, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType
            val owner = t.owner
            val assignedAgain = null != td && when {
                t.single -> ownedAt(owner, td, t.place).isNotEmpty() || (owner is AsmStructure && null != owner.getPropertyOrNull(PropertyValueName(t.place)))
                else -> holdsNow(t.owner, t.place, t.child)
            }
            if (isInDomain(t.owner) && assignedAgain.not()) {
                val ownerType = typeFor(t.owner, StdLibDefault.AnyType).typeName.value
                val childType = typeFor(t.child, StdLibDefault.AnyType).typeName.value
                val newOwnerType = typeFor(t.newOwner, StdLibDefault.AnyType).typeName.value
                issues.error(
                    locationMap[t.owner] ?: locationMap[t.newOwner], ExpressionsIssues.EXP_159_PART_MOVED_AWAY,
                    "The '$childType' was taken out of '${t.place}' of the '$ownerType' to stand in '${t.newPlace}' of the '$newOwnerType', but the '$ownerType' is kept in the result"
                )
            }
            // recheck K9: other parts lost with the tuple, unless the place holds them again
            if (isInDomain(t.owner) && null != td) t.lost.filter { lp -> holdsNow(t.owner, t.place, lp).not() }.forEach { lp ->
                val ownerType = typeFor(t.owner, StdLibDefault.AnyType).typeName.value
                val childType = typeFor(t.child, StdLibDefault.AnyType).typeName.value
                val lostType = typeFor(lp, StdLibDefault.AnyType).typeName.value
                issues.error(
                    locationMap[t.owner] ?: locationMap[t.newOwner], ExpressionsIssues.EXP_159_PART_MOVED_AWAY,
                    "The '$lostType' was lost from '${t.place}' of the '$ownerType' with the tuple that held the '$childType' taken out of it, but the '$ownerType' is kept in the result"
                )
            }
        }
        core.stepTakeOuts.clear()
    }

    private var _compositePropertiesCache = mapOf<QualifiedName, List<String>>()

    /** the stored 'cmp' properties of [td], with its 'cmp' association-owned ends */
    private fun compositePropertiesOf(td: StructuredType): List<String> {
        _compositePropertiesCache[td.qualifiedName]?.let { return it }
        val props = td.allProperty.filter { it.isStored && (it.isComposite || holdsCmpTupleField(it.typeInstance)) }.map { it.name.value }
        val ownedEnds = typesDomain.namespace.flatMap { it.association }.flatMap { a -> a.ownedProperty.map { it.name.value } }.distinct().mapNotNull { n ->
            EndOfAssociation.findOrNull(typesDomain, td, n)?.takeIf { it.isOwnedByAssociation && it.isComposite }?.name
        }
        val result = (props + ownedEnds).distinct()
        _compositePropertiesCache = _compositePropertiesCache + (td.qualifiedName to result)
        return result
    }

    private fun issueOwnsItself(owner: Any, propertyName: String, child: Any) {
        val ownerType = typeFor(owner, StdLibDefault.AnyType).typeName.value
        val how = if (child === owner) "itself" else "an object that owns it"
        issues.error(
            null, ExpressionsIssues.EXP_156_OWNS_ITSELF,
            "Setting '$propertyName' of '$ownerType' would make it own $how: nothing is set"
        )
    }

    private var _keyReadPropertiesCache = mapOf<QualifiedName, Set<String>>()

    /** the properties of [holder]'s type that its key reads: its 'idn' properties and what their derivations read on the same object */
    private fun keyReadPropertiesOf(holder: Any): Set<String> {
        val td = typeFor(holder, StdLibDefault.AnyType).resolvedDefinitionOrNull as? StructuredType ?: return emptySet()
        _keyReadPropertiesCache[td.qualifiedName]?.let { return it }
        val e = net.akehurst.language.types.processor.TypesDefiningExpressions
        val result = td.allProperty.filter { it.isIdentity }.flatMap { p ->
            listOf(p.name.value) + (e.derivationOf(p)?.let { e.parse(it) }?.let { e.sameObjectReads(it) } ?: emptySet())
        }.toSet()
        _keyReadPropertiesCache = _keyReadPropertiesCache + (td.qualifiedName to result)
        return result
    }

    /**
     * E-New: a new object's ends were set without their opposites; writes the opposites (Part II, E-New). False if a write is refused because
     * an expression only asks (DP80a): then nothing is changed (the new object's end is emptied again) and the creation fails
     */
    internal fun writeOppositesOfNew(td: StructuredType, obj: Any): Boolean {
        // DP78a: the required single ends of a built object are tested at the end of the step
        classOwnedEndsOf(td).forEach { end -> if (end.isRequiredSingle) core.stepRequiredEnds.add(Pair(obj, end)) }
        // DP80a: all or nothing over the new object's ends
        if (0L <= core.askingSince) {
            val all = classOwnedEndsOf(td).flatMap { end ->
                val stored = associationEndStore.read(obj, end)
                if (AssociationTwoWay.objectsIn(stored).isEmpty()) emptyList() else AssociationTwoWay.plan(associationEndStore, obj, end, stored, old = emptyList()).drop(1)
            }
            if (refusedWhileAsking(all, "Creating a '${td.name.value}'")) {
                classOwnedEndsOf(td).forEach { end -> associationEndStore.write(obj, end, AssociationTwoWay.emptyOf(end)) }
                return false
            }
        }
        classOwnedEndsOf(td).forEach { end ->
            val stored = associationEndStore.read(obj, end)
            if (AssociationTwoWay.objectsIn(stored).isNotEmpty()) {
                val writes = AssociationTwoWay.plan(associationEndStore, obj, end, stored, old = emptyList())
                // DP81a: undoing leaves the new object holding no link to an object that existed before
                _endWriteJournal.record(obj, end, AssociationTwoWay.emptyOf(end))
                AssociationTwoWay.apply(associationEndStore, writes.drop(1), _endWriteJournal)
                writes.filter { it.end.isComposite }.forEach { w -> recordOwnerPlaces(w.holder, w.end.name, AssociationTwoWay.objectsIn(w.value)) }
            }
        }
        return true
    }

    // --- DP80a, Q27: asking does not change the model ---

    override fun beginAsking(): Long {
        val before = core.askingSince
        if (before < 0L) core.askingSince = core.allocationCount
        return before
    }

    override fun endAsking(mark: Long) {
        core.askingSince = mark
    }

    /**
     * DP80a (David 31 December 2026), Q27 (2 January 2027): while an expression only asks, an association-end write that would change an object
     * which existed before that asking expression began is an ERROR, with nothing changed (also one that a std or bound Kotlin implementation makes
     * through this accessor); links only between objects built during the asking are allowed. True (and reported) if [writes] are refused.
     */
    private fun refusedWhileAsking(writes: List<EndWrite>, what: String): Boolean {
        val mark = core.askingSince
        if (mark < 0L) return false
        val changed = writes.firstOrNull { w ->
            (core.allocation[w.holder] ?: 0L) <= mark && AssociationTwoWay.sameObjects(associationEndStore.read(w.holder, w.end), w.value).not()
        } ?: return false
        issues.error(
            null, ExpressionsIssues.EXP_163_CHANGED_WHILE_ASKING,
            "$what would change the association end '${changed.end.name}' of a '${typeFor(changed.holder, StdLibDefault.AnyType).typeName.value}' that existed before, while the expression only asks: nothing is changed"
        )
        return true
    }

    // --- Suspend ---
    override suspend fun createLambdaValueSuspend(lambda: suspend (it: TypedObject) -> TypedObject): TypedObject {
        val lambdaType = StdLibDefault.Lambda //TODO: typeargs like tuple
        val lmb: suspend (Any) -> Any = { it: Any -> untyped(lambda.invoke(toTypedObject(it, StdLibDefault.AnyType))) }
        return TypedLambdaAny(this, lambdaType, lmb, null, lambda)
    }

    override suspend fun createStructureValueSuspend(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>, typeArguments: List<TypeInstance>): TypedObject =
        createStructureValueInternal(possiblyQualifiedTypeName, constructorArgs, typeArguments) { td, args ->
            askSuspend(null) { it.createSuspend(td, args) }
        }

    override suspend fun getPropertySuspend(tobj: TypedObject, propertyName: String): TypedObject =
        getPropertyInternal(tobj, propertyName, { a, e, o -> linkEndSuspend(a, e, o) }) { obj, td, p, n ->
            askSuspend(obj) { it.getPropertySuspend(obj, td, p, n) }
        }

    override suspend fun setPropertySuspend(tobj: TypedObject, propertyName: String, value: TypedObject) =
        if (identityPropertyWriteRefused(tobj, propertyName)) Unit else
        // an association end is written by the non-suspending two-way write (its opposites are other objects' properties)
        if (null != associationEndOrNull(tobj, propertyName)) setProperty(tobj, propertyName, value) else setPropertyInternal(tobj, propertyName, value, { a, e, o, v -> setLinkEndSuspend(a, e, o, v) }) { obj, td, p, n, r, v ->
            askUnitSuspend(obj) { it.setPropertySuspend(obj, td, p, n, r, v) }
        }


    override suspend fun executeMethodSuspend(tobj: TypedObject, methodName: String, args: List<TypedObject>): TypedObject =
        executeMethodInternal(
            tobj, methodName, args,
            { decl -> null != decl.executionTypedSuspend || null != decl.executionTyped },
            { decl, o, a ->
                val typedSuspend = decl.executionTypedSuspend
                when {
                    null != typedSuspend -> typedSuspend.invoke(o, a)
                    else -> decl.executionTyped!!.invoke(o, a)
                }
            }
        ) { obj, td, m, n, a ->
            askSuspend(obj) { it.callMethodSuspend(obj, td, m, n, a) }
        }

    override suspend fun callFunctionSuspend(function: FunctionDefinitionFloating, args: List<TypedObject>, typeReferenceResolver: (TypeReference) -> TypeInstance): TypedObject =
        callFunctionInternal(function, args, typeReferenceResolver) { decl, args ->
            decl.executionSuspend?.invoke(args) ?: decl.execution?.invoke(args)
        }

    // --- Internal ---
    /**
     * the default values of the constructor parameters not given (by name) in [given] (MA5, David 2026-12-21):
     * none if a constructor has exactly the given parameters, else those of the first constructor
     * whose parameters include all given ones and whose other parameters all have a default value.
     * A default value is an agl expression, evaluated with no variables.
     */
    private fun defaultConstructorArgs(typeDef: TypeDefinition, given: Set<String>): Map<String, TypedObject> {
        val constructors = when (typeDef) {
            is DataType -> typeDef.constructors
            is ValueType -> typeDef.constructors
            else -> emptyList()
        }
        if (constructors.any { c -> c.parameters.size == given.size && c.parameters.all { it.name.value in given } }) return emptyMap()
        val con = constructors.firstOrNull { c ->
            val names = c.parameters.map { it.name.value }.toSet()
            names.containsAll(given) && c.parameters.all { it.name.value in given || null != it.defaultValue }
        } ?: return emptyMap()
        return con.parameters.filter { it.name.value !in given }.associate { p ->
            Pair(p.name.value, ExpressionsInterpreterOverTypedObjectCombined(this).evaluateStr(EvaluationContext.of(emptyMap()), p.defaultValue!!))
        }
    }

    private inline fun createStructureValueInternal(
        possiblyQualifiedTypeName: PossiblyQualifiedName,
        constructorArgs: Map<String, TypedObject>,
        typeArguments: List<TypeInstance>,
        create: (typeDef: TypeDefinition, args: Map<String, Any>) -> Mapped<Any?>
    ): TypedObject {
        val byCaller = initialisersRunByCaller
        initialisersRunByCaller = false
        val typeDef = typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(possiblyQualifiedTypeName)
            ?: error("Cannot createStructureValue, no type found for '$possiblyQualifiedTypeName'")

        // tuples should not be added to the list of structures
        if (typeDef is TupleType) {
            return createTupleValue(constructorArgs)
        }

        var allArgs: Map<String, TypedObject> = constructorArgs
        val obj = when (typeDef) {
            is SingletonType -> typeDef.objectInstance()
            is StructuredType -> {
                allArgs = constructorArgs + defaultConstructorArgs(typeDef, constructorArgs.keys)
                val v = (create(
                    typeDef,
                    // plain values (deep unwrap, as for method and function arguments), e.g. a List argument is not a List<TypedObject>
                    allArgs.map { (k, v) -> Pair(k, untyped(v)) }.toMap()
                ) as? Mapped.Handled)?.value
                when {
                    null == v -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_132_CREATED_NULL, "Creating Structure '${typeDef.qualifiedName.value}' results in null.")
                    // \$nothing, from a mapping that reported why
                    Unit == v -> return nothing()
                    else -> v
                }
            }

            is InterfaceType -> error("Should not create an instance of an InterfaceType")
            is CollectionType -> error("use 'createCollection' for CollectionType")
            is SpecialType -> error("Should not create an instance of a SpecialType")
            is PrimitiveType -> error("use 'createPrimitiveValue' for PrimitiveType")
            is EnumType -> error("use '??' for EnumType")
            is TupleType -> error("should never happen")
            is UnionType -> error("Should not create an instance of a UnionType")
            else -> error("Unsupported subtype of TypeDefinition: '${typeDef::class.simpleName}'")
        }
        // DP80a: an object built while an expression only asks, outside a step, is known as new to that asking expression
        if (0L == core.currentStep && 0L <= core.askingSince) core.allocation[obj] = ++core.allocationCount
        // the object is built in the current step (Part I, places that count)
        if (0L != core.currentStep) {
            when (obj) {
                is AsmStructureSimple -> obj.builtInStep = core.currentStep
                else -> core.builtInStep[obj] = core.currentStep
            }
            core.allocation[obj] = ++core.allocationCount
            // DP112b: in an m2m run, an object built by an expression evaluation records which one (a target template's object is built by none)
            if (core.movesOnlyWithinEvaluation && 0 < core.evaluationDepth) core.builtInEvaluation[obj] = core.currentEvaluation
        }
        // owned at most once: the objects the constructor puts at the new object's owned places (its 'cmp' properties) have no other owner
        if (typeDef is StructuredType && typeDef !is TupleType) {
            val placements = compositePropertiesOf(typeDef).filter { null == EndOfAssociation.findOrNull(typesDomain, typeDef, it) }
                .map { n -> OwnedPlacement(obj, n, ownedAt(obj, typeDef, n)) }
            val itself = placements.firstNotNullOfOrNull { pl -> pl.children.firstOrNull { it === obj }?.let { pl } }
            if (null != itself) {
                issueOwnsItself(obj, itself.place, obj)
                return nothing()
            }
            // DP115a, Part III Z5: an object being replaced, or under one, is not given another owned place
            placedWhileReplacedOrNull(placements)?.let { (child, pl) ->
                issuePlacedWhileReplaced(child, pl)
                return nothing()
            }
            // Part I, moving out of a temporary: the objects the constructor places are taken out of temporaries first, then the result is tested
            val takeOuts = when (val moves = takeOutFor(placements)) {
                is Moves.Refused -> {
                    issueOwnedTwice(obj, placements.first { p -> p.children.any { it === moves.child } }.place, moves.child, Pair(moves.owner, moves.place), moves.reason)
                    return nothing()
                }

                is Moves.Made -> moves.takeOuts
            }
            ownedElsewhereOrNull(placements)?.let { (child, other) ->
                restoreTakeOuts(takeOuts)
                issueOwnedTwiceFound(obj, placements.first { p -> p.children.any { it === child } }.place, child, other)
                return nothing()
            }
            keepTakeOuts(takeOuts)
            placements.forEach { recordOwnerPlaces(it.owner, it.place, it.children) }
        }
        if (core.movesOnlyWithinEvaluation && typeDef is StructuredType) noteReach(obj, storedObjectsOf(obj))
        // David 30 Dec 2026: an AsmStructure keeps the type arguments of its creation, its run-time type has them; a Kotlin object's are not known
        val keepsTypeArguments = obj is AsmStructureSimple && typeArguments.isNotEmpty() && typeArguments.size == typeDef.typeParameters.size
        if (keepsTypeArguments) (obj as AsmStructureSimple).typeArguments = typeArguments
        val type = if (keepsTypeArguments) typeDef.type(typeArguments.map { it.asTypeArgument }) else typeDef.type()
        addCreatedStructure(type, obj)
        val created = when {
            obj is TypedObject -> obj
            else -> typedAs(obj, type)
        }
        // issue #84 (TE2, TE7): an object created by agl runs the initialisers; a Kotlin constructor does its own
        // (a creation that does not come through the interpreter's E-New, e.g. an m2m template or an API call)
        if (byCaller.not() && typeDef is StructuredType && untyped(created) is AsmStructure) runInitialisers(typeDef, created, allArgs)
        // E-New: the opposites of the new object's ends, after its initialisers (the interpreter's E-New calls [writeOppositesOfNew] itself)
        if (byCaller.not() && typeDef is StructuredType) writeOppositesOfNew(typeDef, untyped(created))
        return created
    }

    /**
     * true if [tobj] is a collection (or Map) and [property] is declared (in std) with a type parameter of the collection as its type,
     * or as a collection of type parameters: its value is made of the collection's own elements, keys or values, it does not look into them.
     */
    private fun givesElements(tobj: TypedObject, property: PropertyDeclarationResolved): Boolean {
        val self = tobj.self
        if (self !is Collection<*> && self !is Map<*, *>) return false
        val declared = property.original.typeInstance
        return when {
            declared is TypeParameterReference -> true
            declared.resolvedDefinitionOrNull is CollectionType -> declared.typeArguments.isNotEmpty() && declared.typeArguments.all { it.type is TypeParameterReference }
            else -> false
        }
    }

    private inline fun getPropertyInternal(
        tobj: TypedObject,
        propertyName: String,
        linkEndAccessor: (association: TypesAssociation, end: AssociationEnd, obj: Any) -> Any?,
        get: (obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String) -> Mapped<Any?>
    ): TypedObject {
        // DP110a, S10: a property whose value waits for a lookup is not yet known; the read is counted so that the reader can wait
        if (core.pendingProperties.size > 0 && core.pendingProperties[untyped(tobj)]?.contains(propertyName) == true) core.pendingReads++
        return when {
            StdLibDefault.TupleType == resolvedDefinitionOf(tobj.type) -> {
                val obj = untyped(tobj)
                when (obj) {
                    // D9a (David 29 Dec 2026): a Kotlin Map has no marks, so it can't be a tuple whose type has fields marked 'ref'
                    is Map<*, *> if tobj.type.typeArguments.any { ta -> ta is TypeArgumentNamed && ta.characteristics.contains(PropertyCharacteristic.REFERENCE) } -> issueErrorReturnNothing(
                        null, ExpressionsIssues.EXP_148_TUPLE_WITHOUT_MARKS,
                        "The tuple type '${tobj.type.signature(null, 0)}' has fields marked 'ref', but the tuple value is a Kotlin Map, which has no marks"
                    )

                    is Map<*, *> -> {
                        val value = (obj as Map<String, Any>)[propertyName]
                        value?.let { toTypedObject(it, StdLibDefault.AnyType) } ?: issueWarningReturnNothing(
                            null, ExpressionsIssues.EXP_135_PROPERTY_NULL,
                            "Executing property '$propertyName' on Tuple results in null."
                        )
                    }

                    is AsmStructure -> {
                        val field = tobj.type.typeArguments.firstOrNull { ta -> ta is TypeArgumentNamed && ta.name.value == propertyName } as TypeArgumentNamed?
                        val propType = field?.type ?: StdLibDefault.AnyType
                        val pv = obj.getPropertyOrNull(PropertyValueName(propertyName))
                        val valueMarked = PropertyValueName(propertyName) in ((obj as? AsmStructureSimple)?.markedFields ?: emptySet())
                        when {
                            null == pv -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_133_PROPERTY_NOT_FOUND, "Property '$propertyName' on Tuple not found.")
                            // D9a (David 29 Dec 2026): a tuple whose type marks the field but whose value does not (e.g. built by Kotlin code without the marks)
                            true == field?.characteristics?.contains(PropertyCharacteristic.REFERENCE) && valueMarked.not() && Unit != pv -> issueErrorReturnNothing(
                                null, ExpressionsIssues.EXP_148_TUPLE_WITHOUT_MARKS,
                                "Field '$propertyName' of the tuple is marked 'ref' in its type '${tobj.type.signature(null, 0)}', but the tuple value does not hold it as a marked field"
                            )
                            // E-PropTM (DP33a): a field marked 'ref' in the value is followed: the referred object, \$nothing while unresolved (also per element)
                            valueMarked -> toTypedObject(followMarked(pv), propType)
                            else -> toTypedObject(pv, propType)
                        }
                    }

                    else -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_134_TUPLE_NOT_A_MAP, "Executing property '$propertyName' on Tuple, expected a Map, got '${obj::class.simpleName}'.")
                }
            }

            else -> {
                //TODO: bit mixed up with External and Primitive Accessors - don't think we need both.
                val typeProp = findAllResolvedPropertyOrNull(tobj.type, PropertyName(propertyName))
                // a property owned by an association is a link end; its value is not held by the object
                val linkEnd = if (null == typeProp) typesDomain.findAssociationOwnedEndOrNull(tobj.type, PropertyName(propertyName)) else null
                val propRes = typeProp ?: linkEnd?.property
                // W14: a lookup property is found, not read (also on a Kotlin-bound value type, whose getter must agree, TE7)
                if (null != propRes && propRes.isDerived && net.akehurst.language.types.processor.ValueLookup.isLookupProperty(propRes)) return lookupRead(tobj, propRes, propertyName)
                when {
                    null != linkEnd -> {
                        val value = linkEndAccessor(linkEnd.association, linkEnd.end, untyped(tobj))
                        value?.let { toTypedObject(it, linkEnd.property.typeInstance) } ?: nothing()
                    }
                    else -> {
                        // a property of a collection that gives (some of) its elements ('first', 'last', 'front', 'back', 'keys', 'values', ...)
                        // reads them from the collection as it is, so that elements that are TypedObjects keep their type (not re-typed by this
                        // accessor-mutator, which may not know them, e.g. objects of a mapping policy) (David 23 Dec 2026)
                        val obj = if (null != propRes && givesElements(tobj, propRes)) tobj.self else untyped(tobj)
                        // a kotlinx reference (e.g. held by a Kotlin object, EP27): the properties of std Reference;
                        // other properties of an object that is also a Reference (e.g. a DefinitionReference, TP18) are read from the object as declared in its type
                        val isStdReferenceProperty = propertyName == REFERENCE_PROPERTY_REFERENCE || propertyName == REFERENCE_PROPERTY_VALUE || propertyName == REFERENCE_PROPERTY_LOCATOR
                        if (obj is Reference<*, *> && obj !is AsmReference && (isStdReferenceProperty || null == typeProp)) {
                            return when (propertyName) {
                                // RQ10, RP6 (David 24 Dec 2026): the key, a std ReferenceKey
                                REFERENCE_PROPERTY_REFERENCE -> obj.reference?.let { k -> toTypedObject(k, propRes?.typeInstance ?: StdLibDefault.AnyType) } ?: nothing()
                                REFERENCE_PROPERTY_VALUE -> obj.resolved?.let { toTypedObject(it, propRes?.typeInstance ?: StdLibDefault.AnyType) } ?: nothing()
                                // the key of a kotlinx reference is the name as written: a relative 'scope:' locator
                                REFERENCE_PROPERTY_LOCATOR -> (obj.reference.let { k -> if (k is ReferenceKey) k.part else k } as? List<*>)?.takeIf { l -> l.isNotEmpty() && l.all { it is String } }
                                    ?.let { l -> toTypedObject(ReferenceLocator(ReferenceLocator.Kind.SCOPE, false, l.map { it as String }).asString(), StdLibDefault.String) } ?: nothing()
                                else -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_133_PROPERTY_NOT_FOUND, "Property '$propertyName' not found on a Reference.")
                            }
                        }
                        // issue #84: a derived property of an object created by agl
                        if (obj is AsmStructure && null != typeProp && typeProp.isDerived) derivedOnAglObject(tobj, obj, typeProp, propertyName)?.let { return it }
                        val typeDef = propRes?.let { resolvedDefinitionOrNullOf(tobj.type) ?: tobj.type.resolvedDefinitionOrNull }
                        // BT2: an exception from a bound accessor is an ERROR, the read gives \$nothing
                        val read = try {
                            get(obj, typeDef, propRes, propertyName)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            return accessorFailed(obj, propertyName, e)
                        }
                        // no mapping handles it: an object that has no property of that name (EP14, UP1)
                        if (Mapped.NotMine == read && obj !is AsmStructure) return when (propRes) {
                            null -> propertyNotFound(obj, propertyName)
                            else -> notOnClass(obj, typeDef ?: resolvedDefinitionOrNullOf(tobj.type), propertyName)
                        }
                        // a kotlinx ReferenceHolder: read as a reference, unset as null (David 18 Dec 2026)
                        val rawValue = holderAsReference((read as? Mapped.Handled)?.value)
                        // a failed read is reported, it gives \$nothing (Unit)
                        if (Unit == rawValue) return nothing()
                        if (null != propRes) notAReference(obj, propRes, propertyName, rawValue)?.let { return it }
                        val value = try { rawValue.let { v ->
                            // a Kotlin object's property that holds a kotlinx reference reads as the declared type gives it (EP26)
                            when {
                                v is Reference<*, *> && v !is AsmReference && obj !is AsmStructure -> when (refValueKind(propRes?.typeInstance)) {
                                    RefValueKind.NAME -> v.reference.let { k -> if (k is ReferenceKey) k.part else k }.let { r -> if (r is List<*> && r.size == 1 && propRes?.typeInstance?.resolvedDefinitionOrNull !is CollectionType) r.first() else r }
                                    else -> v.resolved
                                }
                                // CN6/CN7 (David 17 Dec 2026): a collection of kotlinx references reads as the collection of their targets,
                                // of the declared kind; an unresolved (or empty) one is \$nothing; '&p' gives the references themselves
                                v is Collection<*> && obj !is AsmStructure && true == propRes?.isReference && v.any { it is Reference<*, *> && it !is AsmReference } ->
                                    targetsOf(v, refValueKind(propRes.typeInstance))
                                else -> v
                            }
                        }.let { v -> if (obj is AsmStructure && mayHoldSet(propRes?.typeInstance)) readMerged(v) else v }
                        } catch (e: AglValueClashException) {
                            return accessorFailed(obj, propertyName, e)
                        }
                        // R1 (B25-E, David 28 Dec 2026): a Kotlin Set or Map read from a Kotlin object must not hold two elements (keys) equal by agl's '=='
                        if (obj !is AsmStructure) kotlinCollectionMergedByAgl(value)?.let { (a, b) ->
                            return issueErrorReturnNothing(
                                null, ExpressionsIssues.EXP_127_KOTLIN_COLLECTION_MERGED_ON_READ,
                                "The value of property '$propertyName' read from '${obj::class.simpleName}' holds '$a' and '$b', which are equal by agl '==' but not by Kotlin equals"
                            )
                        }
                        when (propRes) {
                            null -> value?.let { toTypedObject(value, StdLibDefault.AnyType) }
                                ?: when {
                                    // the object has the property, its value is absent
                                    hasPropertyNamed(obj, propertyName) -> nothing()
                                    // EP14: neither the type nor the object has the property: a type error
                                    else -> propertyNotFound(obj, propertyName)
                                }

                            else -> value?.let { toTypedObject(value, propRes.typeInstance) }
                                ?: unsetPropertyValue(obj, propertyName, propRes, propRes.original)
                        }
                    }
                }
            }
        }
    }

    /**
     * DP98a, DP104a, DP92a (identity rule 5): a stored Set or OrderedSet, at any depth of a property's value, is never merged when stored or
     * resolved; reading it merges: values '==' without a clash are given once, the first kept, and a clash (two different '==' objects)
     * throws [AglValueClashException] (the read is the ERROR EXP-161). [v] itself if nothing merges.
     * A tuple is only checked: its fields are read when they are accessed.
     */
    private fun readMerged(v: Any?): Any? = when (v) {
        is OrderedSet<*> -> readMergedSet(v).let { l -> if (null == l) v else l.toOrderedSet() }
        is Set<*> -> readMergedSet(v).let { l -> if (null == l) v else l.toCollection(LinkedHashSet()) }
        is ListSeparated<*, *, *> -> v.also { it.forEach { e -> readMerged(e) } }
        is List<*> -> {
            val inner = v.map { readMerged(it) }
            if (inner.indices.all { inner[it] === v[it] }) v else inner
        }

        is AsmStructure -> v.also { if (v.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName) v.propertyOrdered.forEach { p -> readMerged(p.value) } }
        else -> v
    }

    /** the elements of [v] read merged, or null if they are [v]'s own elements */
    private fun readMergedSet(v: Set<*>): List<Any?>? {
        val inner = v.map { readMerged(it) }
        val distinct = inner.aglDistinctIn(this)
        return if (distinct.size == v.size && inner.indices.all { inner[it] === v.elementAt(it) }) null else distinct
    }

    /** false only if a value of type [t] cannot hold a Set or OrderedSet at any depth that [readMerged] looks into */
    private fun mayHoldSet(t: TypeInstance?): Boolean = when (val def = t?.resolvedDefinitionOrNull) {
        null -> true
        is CollectionType -> when (t.qualifiedTypeName) {
            StdLibDefault.Set.qualifiedName, StdLibDefault.OrderedSet.qualifiedName -> true
            else -> t.typeArguments.any { mayHoldSet(it.type) }
        }

        is TupleType -> t.typeArguments.any { mayHoldSet(it.type) }
        is StructuredType, is PrimitiveType, is EnumType, is SingletonType -> false
        else -> true
    }

    /** R1: two elements (or keys) of a Kotlin Set or Map that agl's '==' finds equal, null if there are none (or [value] is not a Set or Map) */
    private fun kotlinCollectionMergedByAgl(value: Any?): Pair<Any?, Any?>? {
        val elements: Collection<*> = when (value) {
            is Set<*> -> value
            is Map<*, *> -> value.keys
            else -> return null
        }
        if (elements.size < 2) return null
        val seen = HashMap<AglValueKey, Any?>()
        for (e in elements) {
            val k = AglValueKey(e, this)
            if (seen.containsKey(k)) return Pair(seen[k], e)
            seen[k] = e
        }
        return null
    }

    /** R1: an element (or key) of the agl Set or Map [value] that its Kotlin form [kotlinValue] merged with another, null if none was merged */
    private fun mergedByKotlinOnStore(value: TypedObject, kotlinValue: Any?): Any? {
        val aglElements: Collection<*> = when (val v = value.self) {
            is Set<*> -> v
            is Map<*, *> -> v.keys
            else -> return null
        }
        val kotlinSize = when (kotlinValue) {
            is Set<*> -> kotlinValue.size
            is Map<*, *> -> kotlinValue.size
            else -> return null
        }
        if (kotlinSize >= aglElements.size) return null
        val seen = HashSet<Any?>()
        return aglElements.firstOrNull { e -> seen.add(untypedAny(e)).not() }
    }

    private fun hasPropertyNamed(obj: Any, propertyName: String): Boolean = when (obj) {
        is AsmStructure -> obj.property.containsKey(PropertyValueName(propertyName))
        is Map<*, *> -> obj.containsKey(propertyName)
        else -> obj.reflect().allPropertyNames.contains(propertyName)
    }

    /**
     * The value of a property that is not set: \$nothing if the property is nullable, an empty collection if its type is a collection
     * (a collection property, e.g. of multiplicity 0..* in a metamodel, that is not set has no elements), otherwise an error.
     * DP10a (David 28 Dec 2026): the empty value is of the declared kind (a Set for Set, an OrderedSet for OrderedSet, a Bag for Bag and for
     * the abstract Collection, a Map for Map, a ListSeparated for ListSeparated, otherwise a List).
     */
    private fun unsetPropertyValue(obj: Any, propertyName: String, propRes: PropertyDeclaration, propResOriginal: PropertyDeclaration): TypedObject {
        val type = propRes.typeInstance
        return when {
            propResOriginal.typeInstance.isNullable -> nothing()
            type.resolvedDefinitionOrNull is CollectionType -> when (type.qualifiedTypeName) {
                StdLibDefault.Map.qualifiedName -> toTypedObject(emptyMap<Any, Any>(), type)
                StdLibDefault.ListSeparated.qualifiedName -> toTypedObject(emptyList<Any>().toSeparatedList<Any, Any, Any>(), type)
                StdLibDefault.OrderedSet.qualifiedName -> toTypedObject(net.akehurst.kotlinx.collections.orderedSetOf<Any>(), type)
                StdLibDefault.Set.qualifiedName -> toTypedObject(LinkedHashSet<Any>(), type)
                StdLibDefault.Bag.qualifiedName, StdLibDefault.Collection.qualifiedName -> toTypedObject(net.akehurst.kotlinx.collections.emptyBag<Any>(), type)
                else -> toTypedObject(emptyList<Any>(), type)
            }

            // BT2 (David 11 Dec 2026): a Kotlin object's property that is not set (its accessor gives null) is \$nothing, as for an AsmStructure
            obj !is AsmStructure -> nothing()
            else -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_135_PROPERTY_NULL, "Executing property '$propertyName' on '${(obj as AsmStructure).typeName.value}' results in null.")
        }
    }

    /** CN6/CN7: the targets of the kotlinx references in [refs] (\$nothing for one that is not resolved), in a collection of the same kind */
    private fun targetsOf(refs: Collection<*>, kind: RefValueKind): Collection<Any?> {
        val targets = refs.map { e ->
            when {
                e is Reference<*, *> && e !is AsmReference -> when (kind) {
                    RefValueKind.NAME -> e.reference.let { k -> if (k is ReferenceKey) k.part else k }.let { r -> if (r is List<*> && r.size == 1) r.first() else r } ?: Unit
                    else -> e.resolved ?: Unit
                }
                else -> e
            }
        }
        // DP9.5, DP15 C4 (David 28 Dec 2026): reading a ref Set merges targets that are equal by agl '==', the first is kept
        return when (refs) {
            is OrderedSet<*> -> targets.aglDistinct().toOrderedSet()
            is Set<*> -> targets.aglDistinct().toCollection(LinkedHashSet())
            else -> targets
        }
    }

    /**
     * TP12 (David 18 Dec 2026): a property declared 'ref' of a Kotlin object is not owned by it.
     * How its Kotlin class stores it is part of the Kotlin binding (kotlinHoldsReference, David 23 Dec 2026): the value read is
     * a kotlinx Reference (or holder; a collection of these for a collection property) or the target object itself.
     * A Reference reads as its resolved value by 'x.p' and as itself by 'x.&p' (David 17 Dec 2026), a target object as itself by 'x.p'
     * and as a reference resolved to it by 'x.&p'.
     * If the value is neither a Reference nor of the declared type: an ERROR, the value is \$nothing; otherwise null.
     * null (an unset reference) is not an error.
     */
    private fun notAReference(obj: Any, declared: PropertyDeclaration, propertyName: String, raw: Any?): TypedObject? {
        if (null == raw || declared.isReference.not()) return null
        if (obj is AsmStructure || obj is AsmReference || obj is Reference<*, *> || obj is Map<*, *>) return null
        val isCollection = declared.typeInstance.resolvedDefinitionOrNull is CollectionType
        val targetType = if (isCollection) declared.typeInstance.typeArguments.firstOrNull()?.type else declared.typeInstance
        val ok: (Any) -> Boolean = { v -> v is Reference<*, *> || isTargetOf(v, targetType) }
        val bad = when {
            raw is Reference<*, *> -> null
            isCollection && raw is Iterable<*> -> raw.firstOrNull { null != it && ok(it).not() }
            else -> raw.takeUnless(ok)
        } ?: return null
        val tn = targetType?.signature(null, 0) ?: "Any"
        return issueErrorReturnNothing(
            null, ExpressionsIssues.EXP_136_REF_PROPERTY_VALUE,
            "Property '$propertyName' of '${obj::class.simpleName}' is declared 'ref' to '$tn', its value must be a '$tn' or a kotlinx Reference to one, got '${bad::class.simpleName}'."
        )
    }

    /** true if [value] (not a Reference) can be the target of a 'ref' property declared with [targetType] (no declared type: anything can) */
    private fun isTargetOf(value: Any, targetType: TypeInstance?): Boolean = when {
        null == targetType -> true
        // a value whose class has no type (e.g. a ReferenceKey) is not a target: Nothing would conform to every type
        else -> typeFor(value, StdLibDefault.NothingType).let { t -> t != StdLibDefault.NothingType && t.conformsTo(targetType) }
    }

    /** the reference for 'x.&p' of a 'ref' property that holds its target directly: a reference resolved to it (TP12) */
    private fun referenceToHeld(value: Any?): Any? = when (value) {
        null, is Reference<*, *> -> value
        else -> ReferenceToObject(value)
    }

    /** BT2: reading [propertyName] of [obj] threw [e]: an ERROR, the value is \$nothing */
    /** BT2: an exception from a bound accessor is an ERROR, the read gives \$nothing; the exception is the issue's data (A4) */
    /**
     * identity rule 10 (iv): the (object, property) pairs whose reading through this accessor gave the clash ERROR EXP-161, so that the end of the
     * step reports a stored Set only once; cleared by the one that owns the step ([clearClashesReportedOnRead])
     */
    private val _clashesReportedOnRead = IdentityMap<Any, MutableSet<String>>()

    fun clashReportedOnRead(obj: Any, propertyName: String): Boolean = true == _clashesReportedOnRead[obj]?.contains(propertyName)
    fun clearClashesReportedOnRead() = _clashesReportedOnRead.clear()

    private fun accessorFailed(obj: Any, propertyName: String, e: Throwable): TypedObject =
        if (e is AglValueClashException) {
            _clashesReportedOnRead.getOrPut(obj) { mutableSetOf() }.add(propertyName)
            issueErrorReturnNothing(null, ExpressionsIssues.EXP_161_EQUAL_OBJECTS_MERGED, "Reading property '$propertyName': ${e.message}.")
        } else issueErrorReturnNothing(null, ExpressionsIssues.EXP_137_PROPERTY_READ_FAILED, readingPropertyFailedMessage(obj, propertyName, e), e)

    /** EP14: neither the type nor the object has property [propertyName]: a type error, without data, the value is \$nothing */
    private fun propertyNotFound(obj: Any, propertyName: String): TypedObject =
        issueErrorReturnNothing(null, ExpressionsIssues.EXP_133_PROPERTY_NOT_FOUND, "Property '$propertyName' not found on '${if (obj is AsmStructure) obj.typeName.value else obj::class.simpleName}'.")

    /** UP1 (David 24 Dec 2026): the type declares [propertyName], the Kotlin object [obj] has no property of that name: an ERROR without data, the value is \$nothing */
    private fun notOnClass(obj: Any, typeDef: TypeDefinition?, propertyName: String): TypedObject =
        issueErrorReturnNothing(null, ExpressionsIssues.EXP_138_PROPERTY_NOT_ON_CLASS, "Property '$propertyName' of '${typeDef?.name?.value ?: ""}' is not on class '${obj::class.simpleName}'.")

    private inline fun setPropertyInternal(
        tobj: TypedObject,
        propertyName: String,
        value: TypedObject,
        linkEndMutator: (association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) -> Unit,
        set: (obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?) -> Mapped<Unit>
    ) {
        when {
            StdLibDefault.TupleType == resolvedDefinitionOf(tobj.type) -> {
                when (tobj.self) {
                    is MutableMap<*, *> -> {
                        (tobj.self as MutableMap<String, Any>)[propertyName] = untyped(value)
                    }
                }
            }

            else -> {
                //TODO: bit mixed up with External and Primitive Accessors/Mutators - don't think we need both.
                val propRes = findAllResolvedPropertyOrNull(tobj.type, PropertyName(propertyName))
                // a property owned by an association is a link end; its value is not held by the object
                val linkEnd = if (null == propRes) typesDomain.findAssociationOwnedEndOrNull(tobj.type, PropertyName(propertyName)) else null
                val r = propRes?.isReference ?: false
                when {
                    null != linkEnd -> {
                        val uv = if (resolvedDefinitionOf(value.type) == StdLibDefault.NothingType.resolvedDefinition) null else untyped(value)
                        linkEndMutator(linkEnd.association, linkEnd.end, untyped(tobj), uv)
                    }
                    else -> {
                        val obj = untyped(tobj)
                        val typeDef = propRes?.let { resolvedDefinitionOrNullOf(tobj.type) ?: tobj.type.resolvedDefinitionOrNull }
                        val uv = untyped(value)
                        // R1 (B25-E, David 28 Dec 2026): storing an agl collection into a Kotlin Set or Map must not merge elements (keys) that agl keeps apart
                        if (obj !is AsmStructure) mergedByKotlinOnStore(value, uv)?.let { merged ->
                            issues.error(
                                null, ExpressionsIssues.EXP_128_KOTLIN_COLLECTION_MERGED_ON_STORE,
                                "Setting property '$propertyName' of '${obj::class.simpleName}': the Kotlin collection merges '$merged' with an element that is not equal to it by agl '=='"
                            )
                            return
                        }
                        // G1: no object may come to own itself; owned at most once
                        // a 'cmp' property, or one whose tuples have fields marked 'cmp' (owned places, Part I)
                        val isOwnedPlace = true == propRes?.let { it.isStored && (it.isComposite || holdsCmpTupleField(it.typeInstance)) }
                        val children = if (isOwnedPlace) ownedObjectsIn(uv, propRes!!.typeInstance, propRes.isComposite) else emptyList()
                        var takeOuts = emptyList<TakeOut>()
                        if (isOwnedPlace) {
                            ownedByItselfOrNull(obj, children)?.let { child ->
                                issueOwnsItself(obj, propertyName, child)
                                return
                            }
                            val placement = listOf(OwnedPlacement(obj, propertyName, children))
                            // DP115a, Part III Z5: an object being replaced, or under one, is not given another owned place
                            placedWhileReplacedOrNull(placement)?.let { (child, pl) ->
                                issuePlacedWhileReplaced(child, pl)
                                return
                            }
                            // Part I, moving out of a temporary: the objects placed are taken out of temporaries first, then the result is tested
                            when (val moves = takeOutFor(placement)) {
                                is Moves.Refused -> {
                                    issueOwnedTwice(obj, propertyName, moves.child, Pair(moves.owner, moves.place), moves.reason)
                                    return
                                }

                                is Moves.Made -> takeOuts = moves.takeOuts
                            }
                            ownedElsewhereOrNull(placement)?.let { (child, other) ->
                                restoreTakeOuts(takeOuts)
                                issueOwnedTwiceFound(obj, propertyName, child, other)
                                return
                            }
                        }
                        // DP81a: a write that made take-outs is undone with them, also in an object built before the caught part
                        val sTd = typeDef as? StructuredType
                        val before = if (takeOuts.isNotEmpty() && null != sTd) storedValueAt(obj, sTd, propertyName)?.let { sameKindOrSelf(it) } else null
                        val written = set(obj, typeDef, propRes, propertyName, r, uv)
                        if (written !is Mapped.Handled) {
                            restoreTakeOuts(takeOuts)
                            return
                        }
                        if (takeOuts.isNotEmpty() && null != sTd) takeOuts.last().undoWrite = { writeOwnedPlace(obj, sTd, propertyName, before) }
                        noteReach(obj, AssociationTwoWay.objectsIn(uv))
                        if (isOwnedPlace) {
                            keepTakeOuts(takeOuts)
                            recordOwnerPlaces(obj, propertyName, children)
                        }
                    }
                }
            }
        }
    }

    private inline fun executeMethodInternal(
        tobj: TypedObject,
        methodName: String,
        args: List<TypedObject>,
        hasTypedExecution: (decl: MethodDefinition) -> Boolean,
        typedExecution: (decl: MethodDefinition, tobj: TypedObject, args: List<TypedObject>) -> TypedObject,
        call: (obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>) -> Mapped<Any?>
    ): TypedObject {
        val methRes = findAllResolvedMethodOrNull(tobj.type, MethodName(methodName))
        val argIssue = methRes?.let { checkMethodArguments(it, args) }
        return try {
            when {
                null != argIssue -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_139_METHOD_ARGUMENTS, argIssue)
                // issue #84 (TE9): a method with a body on an object created by agl
                null != methRes && untyped(tobj) is AsmStructure && null != net.akehurst.language.types.processor.TypesDefiningExpressions.bodyOf(methRes) ->
                    bodyOnAglObject(tobj, untyped(tobj) as AsmStructure, methRes, net.akehurst.language.types.processor.TypesDefiningExpressions.bodyOf(methRes)!!, args)
                // typed values are passed as they are, and the result is not re-typed
                null != methRes && hasTypedExecution(methRes.original) -> typedExecution(methRes.original, tobj, args)
                else -> executeMethodUntypedInternal(tobj, methRes, methodName, args, call)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: EvaluationFailedException) {
            throw e // Q4: an evaluation in a lambda the method was given failed, its ERROR is reported, it goes on to the interpreter's catch point
        } catch (e: AglValueClashException) {
            issueErrorReturnNothing(null, ExpressionsIssues.EXP_161_EQUAL_OBJECTS_MERGED, "Calling method '$methodName' on '${typeNameForIssue(tobj)}': ${e.message}.")
        } catch (e: Throwable) {
            // as BT2 for a property read: an exception from the method (e.g. a std-lib List.get out of range) is an ERROR, the value is \$nothing
            issueErrorReturnNothing(null, ExpressionsIssues.EXP_140_METHOD_CALL_FAILED, "Calling method '$methodName' on '${typeNameForIssue(tobj)}' failed: ${e::class.simpleName}: ${e.message}.", e)
        }
    }

    private fun typeNameForIssue(tobj: TypedObject): String = tobj.self.let { if (it is AsmStructure) it.typeName.value else tobj.type.typeName.value }

    /**
     * null if 'args' fit the parameters of 'meth' (count, and a lambda where a Lambda is declared),
     * otherwise the message of the error.
     */
    private fun checkMethodArguments(meth: MethodDefinitionResolved, args: List<TypedObject>): String? {
        // DP32.10a: a redefinition inherits the default of the first declaration
        val required = meth.parameters.indices.count { meth.parameterHasDefault(it).not() }
        return when {
            args.size < required || args.size > meth.parameters.size ->
                "Method '${meth.name.value}' takes ${meth.parameters.size} argument(s), got ${args.size}."

            else -> meth.parameters.zip(args).firstNotNullOfOrNull { (p, a) ->
                when {
                    // TODO: std methods declare lambda parameters as type 'Lambda', which does not resolve (the std type is 'LambdaType'), so compare by name
                    isLambdaParameter(p) && a !is TypedLambda && a.self !is Function<*> ->
                        "Method '${meth.name.value}' argument '${p.name.value}' must be a lambda, got a value of type '${a.type.qualifiedTypeName.value}'."

                    else -> null
                }
            }
        }
    }

    private fun isLambdaParameter(p: ParameterDeclaration): Boolean =
        p.typeInstance.typeName.value == "Lambda" || p.typeInstance.resolvedDefinitionOrNull == StdLibDefault.Lambda.resolvedDefinitionOrNull

    /**
     * Method call order (S4): a typed execution (in [executeMethodInternal]), then the mappings: an untyped execution,
     * then reflection by name for a Kotlin object.
     */
    /**
     * an argument of a method of [receiver] as given to the method: a method of a type that is not std is Kotlin code,
     * \$nothing is given to it as null (NK1, David 27 Dec 2026); std methods work on agl values, where \$nothing is Unit (e.g. 'contains')
     */
    private fun argumentForMethodOf(receiver: TypedObject, argument: Any): Any? {
        val def = resolvedDefinitionOrNullOf(receiver.type) ?: receiver.type.resolvedDefinitionOrNull
        val isStd = null != def && def.namespace.qualifiedName == StdLibDefault.qualifiedName && def != StdLibDefault.AnyType.resolvedDefinition
        return if (isStd) argument else nothingAsNullForKotlin(argument)
    }

    private inline fun executeMethodUntypedInternal(
        tobj: TypedObject,
        methRes: MethodDefinitionResolved?,
        methodName: String,
        args: List<TypedObject>,
        call: (obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>) -> Mapped<Any?>
    ): TypedObject {
        val obj = untyped(tobj)
        val arguments = args.map { argumentForMethodOf(tobj, untyped(it)) }
        val typeDef = methRes?.let { resolvedDefinitionOf(tobj.type) }
        val r = call(obj, typeDef, methRes, methodName, arguments)
        return when (methRes) {
            null -> when (r) {
                // a failed answer is already reported (see [reported])
                is Mapped.Failed -> nothing()
                Mapped.NotMine -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_141_METHOD_NOT_FOUND, "Method '$methodName' not found on '${obj::class.simpleName}'.") // EP14: a type error
                is Mapped.Handled -> r.value?.let { toTypedObject(it, StdLibDefault.AnyType) }
                // could be validly null
                    ?: issueWarningReturnNothing(null, ExpressionsIssues.EXP_142_METHOD_NULL, "Calling method '$methodName' on '${obj::class.simpleName}' results in null.")
            }

            else -> {
                val methResOriginal = methRes.original
                when (r) {
                    is Mapped.Failed -> nothing()
                    is Mapped.Handled -> r.value?.let { toTypedObject(it, methRes.returnType) }
                        ?: when {
                            methResOriginal.returnType.isNullable -> nothing()
                            else -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_142_METHOD_NULL, "Calling method '$methodName' on '${obj::class.simpleName}' results in null.")
                        }

                    Mapped.NotMine -> when {
                        // issue #84 (TE9, round-4 B6): an object created by agl has no other implementation of a method without a body
                        obj is AsmStructure && null == net.akehurst.language.types.processor.TypesDefiningExpressions.bodyOf(methResOriginal) -> issueErrorReturnNothing(
                            null, ExpressionsIssues.EXP_151_METHOD_WITHOUT_BODY,
                            "Method '$methodName' of '${obj.typeName.value}' has no body, and the object is not a Kotlin object that implements it"
                        )
                        // TE7: a Kotlin object uses its Kotlin implementation, the body is not used
                        methResOriginal is MethodDefinitionDerived || methResOriginal is MethodDefinitionPrimitive -> when {
                            methResOriginal.returnType.isNullable -> nothing()
                            else -> issueErrorReturnNothing(null, ExpressionsIssues.EXP_143_NO_METHOD_EXECUTION, "No execution found for method '${methResOriginal}'.")
                        }

                        else -> error("Subtype of MethodDeclaration not handled: '${this::class.simpleName}'")
                    }
                }
            }
        }
    }

    /**
     * List(..), Set(..), OrderedSet(..) and Bag(..) of the std function library keep their arguments as they are
     * (each keeps its own type and accessor-mutator, as the elements of other created collections, see createCollection),
     * the element type is the common supertype of the argument types, as the type resolver gives it ('\$nothing' arguments do not contribute).
     * Null for any other function.
     */
    private fun stdCollectionConstructionOrNull(function: FunctionDefinitionFloating, args: List<TypedObject>): TypedObject? {
        if (function !== StdFunctionLib.findOwnedDeclarationOrNull(function.name.value)) return null
        val collectionType = when (function.name.value) {
            "List" -> StdLibDefault.List
            "Set" -> StdLibDefault.Set
            "OrderedSet" -> StdLibDefault.OrderedSet
            "Bag" -> StdLibDefault.Bag
            else -> return null
        }
        val argTypes = args.map { it.type }
        val notNothing = argTypes.filter { it != StdLibDefault.NothingType }.ifEmpty { argTypes }
        val elementType = when {
            notNothing.isEmpty() -> StdLibDefault.AnyType
            else -> notNothing.reduce { acc, t -> if (acc == t) acc else acc.join(t) }
        }
        return createCollection(collectionType.type(listOf(elementType.asTypeArgument)), args)
    }

    private inline fun callFunctionInternal(
        function: FunctionDefinitionFloating,
        args: List<TypedObject>,
        typeReferenceResolver: (TypeReference) -> TypeInstance,
        functionExecution: (decl: FunctionDefinitionFloating, args: List<*>) -> Any?
    ): TypedObject {
        stdCollectionConstructionOrNull(function, args)?.let { return it }
        // a function that is not std is Kotlin code: \$nothing is given to it as null (NK1, David 27 Dec 2026);
        // std functions work on agl values, where \$nothing is Unit (e.g. List(a, \$nothing))
        val isStd = StdFunctionLib.findOwnedDeclarationOrNull(function.name.value) === function
        val arguments = args.map { untyped(it).let { a -> if (isStd) a else nothingAsNullForKotlin(a) } }
        val returnType = function.returnTypeReference?.let { typeReferenceResolver.invoke(it) } ?: StdLibDefault.AnyType
        check(null != function.execution || null != function.executionSuspend) { "Function '${function.name.value}' has no execution." }
        return try {
            callFunctionExecution(function, arguments, returnType, functionExecution)
        } catch (e: CancellationException) {
            throw e
        } catch (e: EvaluationFailedException) {
            throw e // Q4: an evaluation in a lambda the method was given failed, its ERROR is reported, it goes on to the interpreter's catch point
        } catch (e: AglValueClashException) {
            issueErrorReturnNothing(null, ExpressionsIssues.EXP_161_EQUAL_OBJECTS_MERGED, "Executing function '${function.name.value}': ${e.message}.")
        } catch (e: Throwable) {
            // as for a method: an exception from the function is an ERROR, the value is \$nothing
            issueErrorReturnNothing(null, ExpressionsIssues.EXP_144_FUNCTION_CALL_FAILED, "Executing function '${function.name.value}' failed: ${e::class.simpleName}: ${e.message}.", e)
        }
    }

    private inline fun callFunctionExecution(
        function: FunctionDefinitionFloating,
        arguments: List<Any?>,
        returnType: TypeInstance,
        functionExecution: (decl: FunctionDefinitionFloating, args: List<*>) -> Any?
    ): TypedObject {
        return when {
            (null != function.execution) -> {
                val value = functionExecution.invoke(function, arguments)
                value?.let { toTypedObject(value, returnType) } ?: issueErrorReturnNothing(null, ExpressionsIssues.EXP_145_FUNCTION_NULL, "Executing function '${function.name.value}' results in null.")
            }

            else -> { // executionSuspend, checked by the caller
                val value = functionExecution.invoke(function, arguments)
                value?.let { toTypedObject(value, returnType) } ?: issueErrorReturnNothing(null, ExpressionsIssues.EXP_145_FUNCTION_NULL, "Executing function '${function.name.value}' results in null.")
            }
        }
    }
}

/** DP113a, DP81a: one object taken out of the owned place ([owner], [place]) by an implicit move, to stand at ([newOwner], [newPlace]) */
internal class TakeOut(
    val child: Any,
    val owner: Any,
    val place: String,
    val newOwner: Any,
    val newPlace: String,
    /** the place is single-valued: it was left unset */
    val single: Boolean,
    /** the place is an association end: its two-way write is in the journal of end writes */
    val byEnd: Boolean,
    /** puts the place back as it was before the take-out */
    val restore: () -> Unit
) {
    /**
     * DP81a (the definition thread, 1 Jan 2027): the take-out is part of the write, all or nothing, so an undo also puts back the written place
     * P (whoever owns P, older objects included); set on the last take-out of a property write, so that it runs before the take-outs are restored
     */
    var undoWrite: (() -> Unit)? = null

    /** recheck K9: the other parts lost with a tuple that the take-out removed (DP113a reports them too) */
    var lost: List<Any> = emptyList()
}
