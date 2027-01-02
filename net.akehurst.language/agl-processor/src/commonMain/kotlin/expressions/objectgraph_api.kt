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

package net.akehurst.language.objectgraph.api

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.api.FunctionDefinition
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.types.api.*

interface TypedObject {
    val accessor: ObjectGraphAccessorMutatorCommon
    val self: Any
    val type: TypeInstance

    val untyped: Any
    val isNothing: Boolean

    fun getProperty(name: String): TypedObject
    suspend fun getPropertySuspend(name: String): TypedObject

    fun setProperty(name: String, value: TypedObject)
    suspend fun setPropertySuspend(name: String, value: TypedObject)

    fun executeMethod(name: String, argValues: List<TypedObject>): TypedObject
    suspend fun executeMethodSuspend(name: String, argValues: List<TypedObject>): TypedObject

    fun forEachIndexed(body: (index: Int, value: TypedObject) -> Unit)

    fun asString(indent: Indent = Indent()): String
}

/**
 * A lambda value (type std.Lambda) that can be invoked with a typed value, giving a typed value,
 * as used by typed method executions (MethodDefinition.executionTyped), so that values keep their own type and accessor-mutator.
 * 'self' is the untyped lambda, as used by untyped executions.
 */
interface TypedLambda : TypedObject {
    fun invokeTyped(arg: TypedObject): TypedObject
    suspend fun invokeTypedSuspend(arg: TypedObject): TypedObject
}

class EvaluationContext private constructor(
    val parent: EvaluationContext?,
    initialNamedValues: Map<String, TypedObject>,
    copy: Boolean
) {
    /** the given named values are copied, so later changes to that map are not seen by this context */
    constructor(parent: EvaluationContext?, initialNamedValues: Map<String, TypedObject>) : this(parent, initialNamedValues, true)

    companion object {
        fun of(namedValues: Map<String, TypedObject>, parent: EvaluationContext? = null) = EvaluationContext(parent, namedValues)

        /**
         * as [of], but the given map is used as it is, not copied (it is copied when a value is first set, see [setNamedValue]).
         * Only for a map that nothing else holds or changes, e.g. the bindings the interpreter makes for one lambda call.
         */
        internal fun ofNoCopy(namedValues: Map<String, TypedObject>, parent: EvaluationContext? = null) = EvaluationContext(parent, namedValues, false)
        fun ofSelf(
            self: TypedObject,
            namedValues: Map<String, TypedObject> = emptyMap(),
            parent: EvaluationContext? = null
        ): EvaluationContext {
            val env = namedValues.toMutableMap()
            env[RootExpressionDefault.SELF.name] = self
            return of(env, parent = parent)
        }
    }

    // copy-on-write: a context made by ofNoCopy holds the given map until a value is first set
    private var _namedValues: Map<String, TypedObject> = if (copy) initialNamedValues.toMutableMap() else initialNamedValues
    private var _namedValuesOwned: Boolean = copy

    val namedValues: Map<String, TypedObject> get() = _namedValues
    val self get() = getOrInParent(RootExpressionDefault.SELF.name)

    fun getOrInParent(name: String): TypedObject? =
        namedValues[name]
            ?: parent?.getOrInParent(name)

    fun hasValue(name: String): Boolean = (null != getOrInParent(name))

    fun child(namedValues: Map<String, TypedObject> = emptyMap()) = of(namedValues, this)

    /** as [child], without copying [namedValues], see [ofNoCopy] */
    internal fun childNoCopy(namedValues: Map<String, TypedObject>) = ofNoCopy(namedValues, this)

    fun childSelf(self: TypedObject, namedValues: Map<String, TypedObject> = emptyMap()) = ofSelf(self, namedValues, parent = this)

    fun setNamedValue(name: String, value: TypedObject): EvaluationContext {
        if (_namedValuesOwned.not()) {
            _namedValues = _namedValues.toMutableMap()
            _namedValuesOwned = true
        }
        (_namedValues as MutableMap)[name] = value
        return this
    }

    /**
     * Kept values (Part II, round-4 recheck K4, M5, N6; DP49.3): the values that conditions narrowing a navigation ('X is T', 'X != \$nothing')
     * tested, by the navigation as written ('o.s', 'child[2].name'), for the scope they narrow, see [childKept] and [keptOrNull]
     */
    private var _kept: Map<String, TypedObject> = emptyMap()

    /** true if this context or one of its parents holds kept values (so a navigation need look for them only then) */
    internal var mayHaveKept: Boolean = parent?.mayHaveKept ?: false
        private set

    /** a child of this context that holds the kept values [entries] (this context itself if there are none) */
    internal fun childKept(entries: Map<String, TypedObject>): EvaluationContext = when {
        entries.isEmpty() -> this
        else -> EvaluationContext(this, emptyMap(), false).also {
            it._kept = entries
            it.mayHaveKept = true
        }
    }

    /**
     * the value kept for the navigation [key] whose root name is [rootName], or null: an entry ends where its root name is bound again
     * (a block variable or lambda parameter, in a context between this one and the one that holds the entry) and where '\$self' changes
     * (a context that binds '\$self': 'with', a function body)
     */
    internal fun keptOrNull(key: String, rootName: String): TypedObject? {
        if (mayHaveKept.not()) return null
        var c: EvaluationContext? = this
        while (null != c) {
            c._kept[key]?.let { return it }
            if (c._namedValues.containsKey(RootExpressionDefault.SELF.name) || c._namedValues.containsKey(rootName)) return null
            c = c.parent
        }
        return null
    }

    /** this context with the kept values of [other] (a copy of it, e.g. with its values typed by another front of the object graph) */
    internal fun withKeptOf(other: EvaluationContext): EvaluationContext {
        if (other._kept.isNotEmpty()) {
            _kept = other._kept
            mayHaveKept = true
        }
        return this
    }

    override fun toString(): String {
        val sb = StringBuilder()
        this.parent?.let {
            sb.append(it.toString())
            sb.append("----------\n")
        } ?: run {
            sb.append("\n")
        }
        this.namedValues.forEach {
            sb.append("  ")
            sb.append(it.key)
            sb.append(" := ")
            sb.append(it.value.toString())
            sb.append("\n")
        }
        return sb.toString()
    }
}

/**
 * The value of an evaluation and the issues raised by that evaluation, and only those (A3, 22 Dec 2026),
 * see ExpressionsInterpreterOverTypedObjectCombined.evaluateStrWithIssues
 */
class EvaluationResult(
    val value: TypedObject,
    val issues: IssueCollection<LanguageIssue>
) {
    override fun toString(): String = "EvaluationResult(value=$value, issues=$issues)"
}

interface ObjectGraph {
    val nodes: Set<TypedObject>
    val edges: Set<ObjectGraphEdge>
}

interface ObjectGraphEdge {
    val source: TypedObject
    val target: TypedObject
    val property: PropertyDeclaration
}

interface ObjectGraphAccessorMutatorCommon {
    val issues: IssueHolder
    val locationMap: LocationMap
    var typesDomain: TypesDomain
    val createdStructuresByType: Map<TypeInstance, List<Any>>

    /** forget the structures recorded in [createdStructuresByType], e.g. at the start of a new syntax analysis, so they do not accumulate over all the sentences processed */
    fun clearCreatedStructures() {}

    fun typeFor(obj: Any?, ifNotFound: TypeInstance): TypeInstance
    fun toTypedObject(obj: Any?, ifNotFound: TypeInstance): TypedObject
    fun untyped(typedObj: TypedObject): Any
    fun typedAs(obj: Any, type: TypeInstance): TypedObject

    fun isNothing(obj: TypedObject): Boolean
    fun equalTo(lhs: TypedObject, rhs: TypedObject): Boolean

    fun nothing(): TypedObject
    fun any(value: Any): TypedObject

    /**
     * kotlin value of value (as opposed to untyped which returns something of type SelfType)
     */
    fun valueOf(value: TypedObject): Any

    // would like to use Long as index to be compatible with Integer implemented as Long - but index in underlying kotlin is always an Int
    fun getFromListWithIndex(tobj: TypedObject, index: Int): TypedObject
    fun getFromMapWithKey(tobj: TypedObject, key: TypedObject): TypedObject
    fun forEachIndexed(tobj: TypedObject, body: (index: Int, value: TypedObject) -> Unit)

    fun callFunction(function: FunctionDefinitionFloating, args: List<TypedObject>, typeReferenceResolver: (TypeReference) -> TypeInstance): TypedObject
    fun cast(tobj: TypedObject, newType: TypeInstance): TypedObject

    fun createPrimitiveValue(qualifiedTypeName: QualifiedName, value: Any): TypedObject

    /** the value of literal [literal] of enum type [type] (EP45 'toEnum'); by default the name of the literal, typed by the enum type */
    fun createEnumValue(type: EnumType, literal: String): TypedObject = typedAs(literal, type.type())

    /** [keepTypedValues]: store the given TypedObjects as they are (for values that are not part of the ASM, e.g. parse-node tuples), so that each keeps its type */
    /** [markedFields]: the fields marked 'ref' (DP33a), whose values are references and whose type arguments are the referred types */
    fun createTupleValueWithTypes(typeArgs: Map<String, TypeInstance>, args: Map<String, Any>, keepTypedValues: Boolean = false, markedFields: Set<String> = emptySet()): TypedObject
    fun createTupleValue(args: Map<String, TypedObject>): TypedObject
    fun createCollection(collectionType: TypeInstance, collection: Iterable<TypedObject>): TypedObject
    fun createCollectionFromQualifiedName(qualifiedTypeName: QualifiedName, collection: Iterable<TypedObject>): TypedObject
    fun collectionConcatination(collection1: TypedObject, collection2: TypedObject, elementType: TypeInstance): TypedObject
    fun collectionUnion(collection1: TypedObject, collection2: TypedObject, elementType: TypeInstance): TypedObject

    fun getCompositeGraphFrom(resultGraphIdentity: String, roots: List<TypedObject>): ObjectGraph
}

/**
 * Access to objects that an application implements itself. Values given to it and taken from it are Kotlin values:
 * \$nothing is null, also inside collections, maps and pairs (NK1, NK3, David 27 Dec 2026).
 */
interface ExternalGetter {
    fun typeFor(obj: Any, ifNotFound: TypeInstance): TypeInstance
    fun createStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any?
    fun getProperty(obj: Any, propertyName: String): Any?
    fun setProperty(obj: Any, propertyName: String, isReference: Boolean, value: Any?)

    suspend fun createStructureSuspend(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any?
    suspend fun getPropertySuspend(obj: Any, propertyName: String): Any?
    suspend fun setPropertySuspend(obj: Any, propertyName: String, isReference: Boolean, value: Any?)

    /**
     * The value of a property owned by an association (AssociationEnd.ownedByAssociation): the object(s) linked to 'obj' at 'end'.
     * A list if 'end' is a collection, otherwise the object or null.
     * Links are stored outside the objects, keyed by the objects at their ends (using equals/hashCode).
     */
    fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Any?

    /**
     * Sets the links of 'obj' at 'end' to 'value' (a list if 'end' is a collection), replacing its previous links at that end.
     * The opposite end then navigates back to 'obj'.
     */
    fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?)

    suspend fun getLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any): Any? = getLinkEnd(association, end, obj)
    suspend fun setLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) = setLinkEnd(association, end, obj, value)

    /** see [ObjectGraphAccessorMutator.objectGraphComplete]; by default nothing is done */
    fun objectGraphComplete(roots: List<Any>) {}
}

interface FunctionLib {
    val declaration: List<FunctionDefinitionFloating>

    fun findOwnedDeclarationOrNull(functionName: String): FunctionDefinitionFloating?
}

interface ObjectGraphAccessorMutator : ObjectGraphAccessorMutatorCommon {
    val externalGetter: ExternalGetter
    val functionLib: FunctionLib

    /**
     * A new front of this accessor-mutator that reports to [issues] (A2, 22 Dec 2026): it shares everything else
     * (types, mappings, association link store, location map, created structures), so links made through it are the same links.
     * Each TypedObject a front makes reports to that front; re-type an existing object with `front.toTypedObject(obj.self, obj.type)`.
     * Used for the issues of one call: a holder per call, so that concurrent calls do not see each other's issues.
     */
    fun withIssues(issues: IssueHolder): ObjectGraphAccessorMutator

    /** true if [other] is this accessor-mutator or a front of the same object graph (made with [withIssues] from the same one) */
    fun isFrontOfSameGraph(other: ObjectGraphAccessorMutatorCommon): Boolean = this === other

    /**
     * Start of a run (an expression evaluation or an m2m transformation) during which the types do not change,
     * so lookups on types (e.g. the resolved properties and methods of a type) may be cached until the matching [endTypeCache].
     * Runs may be nested, the cache is dropped when the outermost run ends. The types may change between runs.
     * Use [withTypeCache]. By default nothing is cached.
     */
    fun beginTypeCache() {}

    /** end of a run started by [beginTypeCache] */
    fun endTypeCache() {}

    /**
     * DP81a (an ERROR undoes end writes): starts a part of an evaluation (up to a catch point, or the whole evaluation) whose
     * two-way writes of association ends are recorded, and returns a mark for [endEndWriteJournal]. Parts may be nested;
     * the record is dropped when the outermost part ends. By default nothing is recorded.
     */
    fun beginEndWriteJournal(): Int = 0

    /** end of a part started by [beginEndWriteJournal] with [mark]; if [undo], the end writes made since [mark] are undone */
    fun endEndWriteJournal(mark: Int, undo: Boolean) {}

    /**
     * DP112b: the number of the last outermost expression evaluation (the outermost part of [beginEndWriteJournal]) made through this
     * accessor-mutator (any of its fronts), 0 if none; an m2m run gives it to [storingResultOf] for the write that stores that evaluation's result
     */
    val lastEvaluation: Long get() = 0L

    /**
     * DP112b: the writes made until [endStoringResultOf] store the result of the expression evaluation [evaluation] (from [lastEvaluation])
     * directly; in an m2m run a part may move in them as inside the evaluation. 0: they store no evaluation's result. Returns a mark for
     * [endStoringResultOf].
     */
    fun beginStoringResultOf(evaluation: Long): Long = 0L

    /** DP112b: the end of the writes started by [beginStoringResultOf], which gave [mark] */
    fun endStoringResultOf(mark: Long) {}

    /**
     * DP80a, Q27 (Part II 'Asking does not change the model'): an expression that only asks begins (a derivation, a key, a condition, a predicate,
     * an m2m source template or check); until [endAsking] with the returned mark, an association-end write that would change an object which
     * existed before the outermost asking began is an ERROR, with nothing changed. Nested calls keep the outermost beginning.
     */
    fun beginAsking(): Long = -1L

    /** DP80a: ends the asking begun by the [beginAsking] that returned [mark] */
    fun endAsking(mark: Long) {}

    /**
     * End of a step (Part I, Def. Domains; GL10: processing one sentence, or one m2m check or enforce run), after resolution and m2m deletion:
     * the tests of the end of a step are made on what this accessor-mutator wrote during the step (DP78a: a non-nullable single-valued
     * association end that the step emptied, or that is on an object the step built, and that is still empty, is an ERROR), and the step's
     * record is dropped. The ERRORs go to [issues]. The objects reached from [roots] are in the domain: their owned places count
     * in later steps (Part I, places that count). By default nothing is done.
     */
    fun endOfStep(issues: IssueHolder, roots: List<Any> = emptyList()) {}

    /**
     * Start of a step (Part I, Def. Domains): the objects built from now until [endOfStep] are built in this step, so their owned places count;
     * the objects reached from [roots] (the domains the step works on) are in a domain. [movesOnlyWithinEvaluation] is true for an m2m run,
     * where an object moves out of a temporary only inside the expression evaluation that built both (DP112b). By default nothing is done.
     */
    fun beginStep(roots: List<Any> = emptyList(), movesOnlyWithinEvaluation: Boolean = false) {}

    /**
     * Value lookups (Part I W14, David 1 January 2027): the search that reading a lookup property ('drv q: T? = lookup(c, n)') uses.
     * Resolution installs it when it starts (the search then runs on the model as it is before this step's links) and it stays for later reads;
     * [search] null removes it. Without a search (before resolution) a lookup property reads as \$nothing. By default nothing is done.
     */
    fun installValueLookupSearch(search: ValueLookupSearch?) {}

    /**
     * Value lookups (DP105a): the domain that lookups read within [body] search, given by its roots, e.g. the domain of an m2m template.
     * Outside any such call a lookup searches the domain of the step ([beginStep]'s roots). By default [body] is run as it is.
     */
    fun <T> withValueLookupDomain(roots: List<Any>, body: () -> T): T = body()

    /** as [withValueLookupDomain], for callers that cannot pass a body: [exitValueLookupDomain] must follow (try/finally). By default nothing is done. */
    fun enterValueLookupDomain(roots: List<Any>) {}

    /** ends the domain given by the last [enterValueLookupDomain]. By default nothing is done. */
    fun exitValueLookupDomain() {}

    /**
     * Value lookups (DP106a): how many times a lookup property has been read through this accessor-mutator (and its fronts), found or not, with or
     * without a search installed; an m2m partner search compares it before and after computing an identity, to know whether the identity reads a
     * lookup of the target. By default 0 (no lookups are read).
     */
    val lookupReadCount: Long get() = 0

    /**
     * Value lookups (DP109a): runs [body] and gives, with its result, the types of the lookup properties read within it through this
     * accessor-mutator (and its fronts), one entry per read, found or not; an m2m run uses it to know what such a read searches for.
     * By default [body] is run and no types are given.
     */
    fun <T> recordingLookupReads(body: () -> T): Pair<T, List<TypeInstance>> = Pair(body(), emptyList())

    /** as [recordingLookupReads], for callers that cannot pass a body: gives a mark for [endRecordingLookupReads] (try/finally). By default null. */
    fun beginRecordingLookupReads(): Any? = null

    /** ends the recording begun by [beginRecordingLookupReads] with [mark]: the types of the lookups read since. By default none. */
    fun endRecordingLookupReads(mark: Any?): List<TypeInstance> = emptyList()

    /**
     * Value lookups (DP110a, S10): marks (or, with [pending] false, unmarks) property [propertyName] of [obj] as one whose value waits for a
     * lookup: until it is set it is not yet known, and each read of it through this accessor-mutator (and its fronts) counts in
     * [pendingReadCount], so that an m2m run can make the reader wait. By default nothing is done.
     */
    fun markPendingProperty(obj: TypedObject, propertyName: String, pending: Boolean) {}

    /**
     * DP99a, DP115a, DP114 review A9 (m2m, David 1 January 2027): marks (or, with [replaced] false, unmarks) [obj] as an object being replaced.
     * While marked, a write that would put it, or anything under it (as it is when marked), at another owned place is refused with an ERROR (EXP-162),
     * and a lookup does not find them. By default nothing is done.
     */
    fun markReplaced(obj: TypedObject, replaced: Boolean) {}

    /** DP114 review A9: whether [obj] is marked by [markReplaced], or was under a marked object when it was marked. By default false. */
    fun isUnderReplaced(obj: TypedObject): Boolean = false

    /** Value lookups (DP110a, S10): how many times a property marked by [markPendingProperty] has been read. By default 0. */
    val pendingReadCount: Long get() = 0

    /** type.allResolvedProperty, cached while in a run (see [beginTypeCache]) */
    fun allResolvedPropertyOf(type: TypeInstance): List<PropertyDeclarationResolved> = type.allResolvedProperty

    /** type.findAllResolvedPropertyOrNull(name), cached while in a run (see [beginTypeCache]) */
    fun findAllResolvedPropertyOrNull(type: TypeInstance, name: PropertyName): PropertyDeclarationResolved? = type.findAllResolvedPropertyOrNull(name)

    fun createLambdaValue(lambda: (it: TypedObject) -> TypedObject): TypedObject

    /**
     * creates an object of the named type; [typeArguments] are those written in the creation ('Box<Integer>() { }'), kept by an object created
     * as an AsmStructure, whose run-time type then has them (David 30 Dec 2026); a Kotlin object's type arguments are not known
     */
    fun createStructureValue(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>, typeArguments: List<TypeInstance> = emptyList()): TypedObject

    /**
     * value of the given PropertyDeclaration or Nothing if no such property exists
     */
    fun getProperty(tobj: TypedObject, propertyName: String): TypedObject

    /**
     * as [getProperty], but a reference property gives the reference itself, not the element it refers to ('.&name' in expressions).
     * An object graph without references gives the same value as [getProperty].
     */
    fun getPropertyAsReference(tobj: TypedObject, propertyName: String): TypedObject = getProperty(tobj, propertyName)

    fun executeMethod(tobj: TypedObject, methodName: String, args: List<TypedObject>): TypedObject

    fun setProperty(tobj: TypedObject, propertyName: String, value: TypedObject)

    /**
     * the objects reached from [roots] (by their composite properties) are complete, e.g. at the end of an m2m transformation that created them,
     * so that what depends on the whole graph can be finished (e.g. the identities of created AsmStructures, given by their scopes).
     * By default nothing is done.
     */
    fun objectGraphComplete(roots: List<TypedObject>) {}

    /**
     * the global identity of [obj], if it has one: the stored identity of an AsmStructure (semanticQualifiedPath),
     * else the value of the 'globally-identify' for its type, evaluated now (ID2, David 15 Dec 2026), if this accessor-mutator knows the references definition.
     * By default none.
     */
    fun globalIdentityOf(obj: TypedObject): List<String>? = null

    /**
     * identity design v5.1 rules 2-4: the identity of [obj] (kept with an AsmStructure, else computed now), from the identity definitions of the
     * types and the references definition this accessor-mutator knows; null if this accessor-mutator does not compute identities
     */
    fun objectIdentityOf(obj: Any): net.akehurst.language.reference.asm.ObjectIdentity? = null

    /**
     * identity design v5.1 rule 11 (m2m stage E): computes identities (rules 2, 3, 6) from the identity definitions this accessor-mutator knows, with the
     * owners given by [ownerOf], on the objects as they are now (identities kept with AsmStructures are not used); null if this accessor-mutator does
     * not compute identities. [keep]: what is computed is kept with the AsmStructures (and read from them), for the end of an m2m run (rule 10 (ii))
     */
    fun identitiesWithOwners(ownerOf: (Any) -> Any?, keep: Boolean = false): net.akehurst.language.reference.asm.ObjectIdentities? = null

    /**
     * identity design v5.1 (Part I 'Keys'): [obj] has been built (its constructor, initialisers and creation block have run), so its identity is computed
     * and kept with it, if this accessor-mutator knows the references definition; from then on a write of a property its identity reads is an ERROR.
     * By default nothing is done.
     */
    fun objectConstructed(obj: Any) {}

    /** #93: the objects reached from [roots] are an existing graph given to a transform (see [ObjectMapping.existingGraph]). By default nothing is done. */
    fun existingGraph(roots: List<TypedObject>) {}

    /** #93: [obj] is held by [container] through a composite association end (see [ObjectMapping.containedIn]). By default nothing is done. */
    fun containedIn(obj: TypedObject, container: TypedObject) {}

    /** #93: the identity of the existing object [obj] from the references definition. By default none (no references definition is known). */
    fun identityOf(obj: TypedObject): TargetIdentity = TargetIdentity.None

    /**
     * #93: the identity an object of type [type], made with [constructorArgs], would have if contained in [container] (null: the root scope),
     * computed without making it. By default none.
     */
    fun identityAsIfAt(type: TypeInstance, constructorArgs: Map<String, TypedObject>, container: TypedObject?): TargetIdentity = TargetIdentity.None

    suspend fun createLambdaValueSuspend(lambda: suspend (it: TypedObject) -> TypedObject): TypedObject
    suspend fun createStructureValueSuspend(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>, typeArguments: List<TypeInstance> = emptyList()): TypedObject
    suspend fun getPropertySuspend(tobj: TypedObject, propertyName: String): TypedObject
    suspend fun getPropertyAsReferenceSuspend(tobj: TypedObject, propertyName: String): TypedObject = getPropertyAsReference(tobj, propertyName)
    suspend fun setPropertySuspend(tobj: TypedObject, propertyName: String, value: TypedObject)
    suspend fun executeMethodSuspend(tobj: TypedObject, methodName: String, args: List<TypedObject>): TypedObject
    suspend fun callFunctionSuspend(function: FunctionDefinitionFloating, args: List<TypedObject>, typeReferenceResolver: (TypeReference) -> TypeInstance): TypedObject

}

/*
interface ObjectGraphAccessorMutator : ObjectGraphAccessorMutatorCommon {
    val primitiveExecutor: PrimitiveExecutorSuspending
    val externalGetter: ExternalGetterSuspending

    fun createLambdaValue(lambda: suspend (it: TypedObject) -> TypedObject): TypedObject

    suspend fun createStructureValue(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>): TypedObject

    /**
     * value of the given PropertyDeclaration or Nothing if no such property exists
     */
    suspend fun getProperty(tobj: TypedObject, propertyName: String): TypedObject

    suspend fun executeMethod(tobj: TypedObject, methodName: String, args: List<TypedObject>): TypedObject

    suspend fun setProperty(tobj: TypedObject, propertyName: String, value: TypedObject)

}
*/

/** runs [block] as one run of [ObjectGraphAccessorMutator.beginTypeCache] .. [ObjectGraphAccessorMutator.endTypeCache] (inline, so [block] may suspend) */
inline fun <T> ObjectGraphAccessorMutator.withTypeCache(block: () -> T): T {
    beginTypeCache()
    try {
        return block()
    } finally {
        endTypeCache()
    }
}

/** as [withTypeCache] for several accessor-mutators (e.g. one per domain of an m2m transformation) */
inline fun <T> Collection<ObjectGraphAccessorMutator>.withTypeCache(block: () -> T): T {
    val ams = this.toList()
    ams.forEach { it.beginTypeCache() }
    try {
        return block()
    } finally {
        ams.forEach { it.endTypeCache() }
    }
}

/**
 * Value lookups (Part I W14, value lookups, David 1 January 2027): the search of a lookup property 'drv q: T? = lookup(c, n)'.
 * It gives the objects of type [type] that a reference with text [name] would find, standing in the object that [context] names,
 * in the domain given by [domainRoots] (identity rule 9).
 */
/**
 * Value lookups (DP105a): the roots of a domain given to [ObjectGraphAccessorMutator.withValueLookupDomain] as untyped objects, kept as given (not copied),
 * so that a domain that grows while the lookups run (the target of an m2m run) is searched as it is at each read
 */
interface UntypedDomainRoots : List<Any>

fun interface ValueLookupSearch {
    fun search(context: Any, name: Any, type: TypeInstance, domainRoots: List<Any>): ValueLookupResult
}

/**
 * The answer of a [ValueLookupSearch]:
 * [found] every object that matches (empty: nothing found; several: the rule 9 ERROR), [contextObjects] every object that the context names,
 * [domainRoots] the domain searched, [problem] an error of the search itself (e.g. in a refers-to expression it evaluates), which is the error of the read.
 */
class ValueLookupResult(
    val found: List<Any>,
    val contextObjects: List<Any>,
    val domainRoots: List<Any>,
    val problem: String? = null
)

/** DP80a: [body] evaluated as an expression that only asks (see [ObjectGraphAccessorMutator.beginAsking]) */
inline fun <T> ObjectGraphAccessorMutator.whileAsking(body: () -> T): T {
    val mark = beginAsking()
    try {
        return body()
    } finally {
        endAsking(mark)
    }
}
