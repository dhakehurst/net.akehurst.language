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

import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.asm.simple.AsmEnumLiteralSimple
import net.akehurst.kotlinx.collections.Bag
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.kotlinx.collections.toBag
import net.akehurst.kotlinx.collections.toOrderedSet
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmStructurePropertySimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.agl.util.ReentrantLockCommon
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.*
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.*
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.time.Instant

private class TypedObjectAny(
    override val accessor: ObjectGraphAccessorMutator,
    override val type: TypeInstance,
    override val self: Any
) : TypedObject {

    override val untyped: Any get() = accessor.untyped(this)
    override val isNothing: Boolean get() = accessor.isNothing(this)

    override fun getProperty(name: String) = accessor.getProperty(this, name)
    override suspend fun getPropertySuspend(name: String) = accessor.getPropertySuspend(this, name)

    override fun setProperty(name: String, value: TypedObject) = accessor.setProperty(this, name, value)
    override suspend fun setPropertySuspend(name: String, value: TypedObject) = accessor.setPropertySuspend(this, name, value)

    override fun executeMethod(name: String, argValues: List<TypedObject>) = accessor.executeMethod(this, name, argValues)
    override suspend fun executeMethodSuspend(name: String, argValues: List<TypedObject>) = accessor.executeMethodSuspend(this, name, argValues)

    override fun forEachIndexed(body: (index: Int, value: TypedObject) -> Unit) {
        accessor.forEachIndexed(this, body)
    }

    override fun asString(indent: Indent): String = "$indent$self"

    // K3 (David 28 Dec 2026): Kotlin equals/hashCode of the wrapper are agl's '==' (AglValueEquality), using the runtime type of the wrapped value,
    // so that Kotlin Sets and Maps of TypedObjects merge elements as agl does (1 and 1.0 are the same; objects by idn or the same object)
    override fun hashCode(): Int = AglValueEquality.hash(this)
    override fun equals(other: Any?): Boolean = when {
        other !is TypedObject -> false
        else -> AglValueEquality.equal(this, other)
    }

    override fun toString(): String = "$self : ${type.qualifiedTypeName}"
}

/** a lambda value, see [TypedLambda] */
internal class TypedLambdaAny(
    override val accessor: ObjectGraphAccessorMutator,
    override val type: TypeInstance,
    override val self: Any,
    private val typed: ((TypedObject) -> TypedObject)?,
    private val typedSuspend: (suspend (TypedObject) -> TypedObject)?
) : TypedLambda {

    override val untyped: Any get() = accessor.untyped(this)
    override val isNothing: Boolean get() = false

    override fun invokeTyped(arg: TypedObject): TypedObject =
        typed?.invoke(arg) ?: error("Lambda can only be invoked from suspending evaluation")

    override suspend fun invokeTypedSuspend(arg: TypedObject): TypedObject = when {
        null != typedSuspend -> typedSuspend.invoke(arg)
        else -> invokeTyped(arg)
    }

    override fun getProperty(name: String) = accessor.getProperty(this, name)
    override suspend fun getPropertySuspend(name: String) = accessor.getPropertySuspend(this, name)
    override fun setProperty(name: String, value: TypedObject) = accessor.setProperty(this, name, value)
    override suspend fun setPropertySuspend(name: String, value: TypedObject) = accessor.setPropertySuspend(this, name, value)
    override fun executeMethod(name: String, argValues: List<TypedObject>) = accessor.executeMethod(this, name, argValues)
    override suspend fun executeMethodSuspend(name: String, argValues: List<TypedObject>) = accessor.executeMethodSuspend(this, name, argValues)
    override fun forEachIndexed(body: (index: Int, value: TypedObject) -> Unit) = accessor.forEachIndexed(this, body)
    override fun asString(indent: Indent): String = "$indent$self"

    override fun hashCode(): Int = self.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is TypedObject -> false
        else -> self == other.self
    }

    override fun toString(): String = "$self : ${type.qualifiedTypeName}"
}

class ObjectGraphAny(
    override val nodes: Set<TypedObject>,
    override val edges: Set<ObjectGraphEdge>
) : ObjectGraph {

}

data class ObjectGraphEdgeAny(
    override val source: TypedObject,
    override val target: TypedObject,
    override val property: PropertyDeclaration
) : ObjectGraphEdge

/**
 * What the fronts of one object graph share (A2, 22 Dec 2026): the types, the location map and the structures created.
 * Each front ([ObjectGraphAccessorMutatorCommonByReflectionAbstract]) has its own issues and its own per-call state.
 */
class ObjectGraphSharedState<StructureType : Any>(
    typesDomain: TypesDomain,
    val locationMap: LocationMap
) {
    private val _lock = ReentrantLockCommon()

    /** counts changes of [typesDomain], so that a front knows its cached type lookups are no longer valid */
    var typesVersion: Int = 0
        private set

    var typesDomain: TypesDomain = typesDomain
        set(value) {
            field = value
            typesVersion++
        }

    val createdStructuresByType = mutableMapOf<TypeInstance, List<StructureType>>()

    fun addCreatedStructure(type: TypeInstance, obj: StructureType) = _lock.withLock {
        val list = createdStructuresByType[type]
        if (null == list) {
            createdStructuresByType[type] = mutableListOf(obj)
        } else {
            (list as MutableList).add(obj)
        }
    }

    fun clearCreatedStructures() = _lock.withLock { createdStructuresByType.clear() }
}

/**
 * A front of an object graph (A2, 22 Dec 2026): it owns [issues], and the state of its own calls (e.g. its type lookups cached for a run);
 * the rest, [sharedState], is shared by all the fronts made with [withIssues].
 */
abstract class ObjectGraphAccessorMutatorCommonByReflectionAbstract<StructureType : Any>(
    protected val sharedState: ObjectGraphSharedState<StructureType>,
    override val issues: IssueHolder
) : ObjectGraphAccessorMutator {

    constructor(typesDomain: TypesDomain, issues: IssueHolder, locationMap: LocationMap) : this(ObjectGraphSharedState(typesDomain, locationMap), issues)

    override fun isFrontOfSameGraph(other: ObjectGraphAccessorMutatorCommon): Boolean =
        this === other || (other is ObjectGraphAccessorMutatorCommonByReflectionAbstract<*> && other.sharedState === this.sharedState)

    override val locationMap: LocationMap get() = sharedState.locationMap

    override var typesDomain: TypesDomain
        get() = sharedState.typesDomain
        set(value) {
            // the types changed, cached lookups are no longer valid (checked by each front, see [typeCache])
            sharedState.typesDomain = value
        }

    // --- type lookups cached for a run, see beginTypeCache; per front, as a TypeCache is not safe for use by several threads ---
    private var _typeCacheDepth = 0
    private var _typeCacheOrNull: TypeCache? = null
    private var _typeCacheVersion = 0

    /** the type lookups cached for the current run of this front, null if not in a run */
    private val _typeCache: TypeCache?
        get() {
            val tc = _typeCacheOrNull ?: return null
            return when (_typeCacheVersion) {
                sharedState.typesVersion -> tc
                else -> TypeCache().also {
                    _typeCacheOrNull = it
                    _typeCacheVersion = sharedState.typesVersion
                }
            }
        }

    override fun beginTypeCache() {
        if (0 == _typeCacheDepth) {
            _typeCacheOrNull = TypeCache()
            _typeCacheVersion = sharedState.typesVersion
        }
        _typeCacheDepth++
    }

    override fun endTypeCache() {
        if (0 < _typeCacheDepth) {
            _typeCacheDepth--
            if (0 == _typeCacheDepth) _typeCacheOrNull = null
        }
    }

    /** type.resolvedDefinitionOrNull, cached while in a run (see beginTypeCache) */
    protected fun resolvedDefinitionOrNullOf(type: TypeInstance): TypeDefinition? =
        when (val tc = _typeCache) {
            null -> type.resolvedDefinitionOrNull
            else -> tc.resolvedDefinitionOrNull(type)
        }

    /** type.resolvedDefinition (an error if it does not resolve), cached while in a run (see beginTypeCache) */
    protected fun resolvedDefinitionOf(type: TypeInstance): TypeDefinition =
        resolvedDefinitionOrNullOf(type) ?: type.resolvedDefinition

    /** typesDomain.findTypeByQualifiedNameOrNull(qualifiedName)?.type(), cached while in a run (see beginTypeCache) */
    protected fun typeOfQualifiedNameOrNull(qualifiedName: QualifiedName): TypeInstance? =
        when (val tc = _typeCache) {
            null -> typesDomain.findTypeByQualifiedNameOrNull(qualifiedName)?.type()
            else -> tc.typeByQualifiedNameOrNull(qualifiedName) { typesDomain.findTypeByQualifiedNameOrNull(it)?.type() }
        }

    /** type.allResolvedProperty, cached while in a run (see beginTypeCache) */
    override fun allResolvedPropertyOf(type: TypeInstance): List<PropertyDeclarationResolved> =
        _typeCache?.allResolvedProperty(type)?.list ?: type.allResolvedProperty

    override fun findAllResolvedPropertyOrNull(type: TypeInstance, name: PropertyName): PropertyDeclarationResolved? =
        when (val tc = _typeCache) {
            null -> type.findAllResolvedPropertyOrNull(name)
            else -> tc.allResolvedProperty(type).byName[name]
        }

    /** type.findAllResolvedMethodOrNull(name), cached while in a run (see beginTypeCache) */
    protected fun findAllResolvedMethodOrNull(type: TypeInstance, name: MethodName): MethodDefinitionResolved? =
        when (val tc = _typeCache) {
            null -> type.findAllResolvedMethodOrNull(name)
            else -> tc.allResolvedMethod(type).byName[name]
        }

    override val createdStructuresByType: Map<TypeInstance, List<StructureType>> get() = sharedState.createdStructuresByType

    override fun clearCreatedStructures() {
        sharedState.clearCreatedStructures()
    }

    fun issueError(obj: Any?, definition: LanguageIssueDefinition, message: String, data: Any? = null) {
        val loc = obj?.let { locationMap[obj] }
        issues.error(loc, definition, message, data = data)
    }

    fun issueErrorReturnNothing(obj: Any?, definition: LanguageIssueDefinition, message: String, data: Any? = null): TypedObject {
        issueError(obj, definition, message, data)
        return nothing()
    }

    fun issueWarningReturnNothing(obj: Any?, definition: LanguageIssueDefinition, message: String): TypedObject {
        val loc = obj?.let { locationMap[obj] }
        issues.warn(loc, definition, message)
        return nothing()
    }

    fun untypedAny(possiblyTypedObject: Any?): Any {
        return when (possiblyTypedObject) {
            null -> Unit
            is TypedObject -> untyped(possiblyTypedObject as TypedObject)
            is ListSeparated<*,*,*> -> possiblyTypedObject.map { untypedAny(it) }.toSeparatedList()
            is LazyTypedList -> untypedLazyList(possiblyTypedObject)
            is List<*> -> possiblyTypedObject.map { untypedAny(it) }
            is OrderedSet<*> -> possiblyTypedObject.map { untypedAny(it) }.toOrderedSet()
            is Bag<*> -> possiblyTypedObject.map { untypedAny(it) }.toBag()
            is Set<*> -> possiblyTypedObject.map { untypedAny(it) }.toSet()
            is Map<*, *> -> possiblyTypedObject.entries.associate { Pair(untypedAny(it.key), untypedAny(it.value)) }
            else -> possiblyTypedObject
        }
    }

    /**
     * untyped of a lazily typed List, without typing the elements not yet read.
     * The result is the same as untyping each typed element (untypedAny(toTypedObject(el))):
     * primitives are normalised as toTypedObject does (Byte/Short/Int to Long, Float to Double, Char to String),
     * values that toTypedObject converts in other ways (collections, maps, pairs, ...) are typed first, as before.
     * Note: an element whose type is not found is no longer reported (warning from typeFor) unless it is read.
     */
    private fun untypedLazyList(list: LazyTypedList): List<Any?> = list.mapTypedOrRaw({ untyped(it) }) { index, raw ->
        when (raw) {
            null, Unit -> Unit
            is TypedObject -> untyped(raw)
            is Boolean, is Long, is Double, is String -> raw
            is Byte -> raw.toLong()
            is Short -> raw.toLong()
            is Int -> raw.toLong()
            is Float -> raw.toDouble()
            is Char -> raw.toString()
            is Iterable<*>, is Map<*, *>, is Pair<*, *>, is Array<*>, is Iterator<*>, is Function<*> -> untyped(list[index])
            else -> raw // toTypedObject gives typedAs(raw, ..) and untypedAny(raw) is raw
        }
    }

    override fun toTypedObject(obj: Any?, ifNotFound: TypeInstance): TypedObject = when {
        null == obj -> nothing()
        Unit == obj -> nothing()
        obj is TypedObject -> obj as TypedObject
        // D9a: a tuple value has the tuple type it was stored at (it keeps its marks), not the bare 'TupleType'
        obj is AsmStructure && obj.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName -> typedAs(obj, tupleTypeAt(obj, ifNotFound))
        obj is AsmStructure -> typedAs(obj, typeOfQualifiedNameOrNull(obj.qualifiedTypeName)?.let { runtimeTypeOfStructure(it, obj) } ?: ifNotFound)
        else -> when (obj) {
            is Boolean -> typedAs(obj, StdLibDefault.Boolean)
            is Byte -> typedAs(obj.toLong(), StdLibDefault.Integer)
            is Short -> typedAs(obj.toLong(), StdLibDefault.Integer)
            is Int -> typedAs(obj.toLong(), StdLibDefault.Integer)
            is Long -> typedAs(obj, StdLibDefault.Integer)
            is Float -> typedAs(obj.toDouble(), StdLibDefault.Real)
            is Double -> typedAs(obj, StdLibDefault.Real)
            is Char -> typedAs(obj.toString(), StdLibDefault.String) //TODO: do we need an explicit Char type ?
            is String -> typedAs(obj, StdLibDefault.String)
            is Instant -> typedAs(obj, StdLibDefault.Timestamp)
            is ByteArray -> typedAs(obj, StdLibDefault.Binary)
            is Throwable -> typedAs(obj, StdLibDefault.Exception)
            is Pair<*, *> -> {
                val ifFstTypeNotFound = when {
                    StdLibDefault.Pair == ifNotFound.resolvedDefinition && 0 < ifNotFound.typeArguments.size -> ifNotFound.typeArguments[0].type
                    else -> StdLibDefault.AnyType
                }
                val ifSndTypeNotFound = when {
                    StdLibDefault.Pair == ifNotFound.resolvedDefinition && 1 < ifNotFound.typeArguments.size -> ifNotFound.typeArguments[1].type
                    else -> StdLibDefault.AnyType
                }
                val fst = toTypedObject(obj.first, ifFstTypeNotFound)
                val snd = toTypedObject(obj.second, ifSndTypeNotFound)
                when {
                    StdLibDefault.Pair == ifNotFound.resolvedDefinition -> typedAs(obj, ifNotFound)
                    else -> typedAs(Pair(fst, snd), typeFor(obj, ifNotFound))
                }
            }

            is OrderedSet<*> -> toTypedCollection(obj.toList(), StdLibDefault.OrderedSet, ifNotFound) { it.toOrderedSet() }
            is Bag<*> -> toTypedCollection(obj, StdLibDefault.Bag, ifNotFound) { it.toBag() }
            is ListSeparated<*, *, *> -> toTypedCollection(obj.toSeparatedList(), StdLibDefault.ListSeparated, ifNotFound) { it.toList() }
            is Array<*> -> toTypedList(obj.toList(), ifNotFound)
            //TODO: special array types IntArray, LongArray, etc
            is List<*> -> toTypedList(obj, ifNotFound)
            is Set<*> -> toTypedCollection(obj, StdLibDefault.Set, ifNotFound) { it.toSet() }

            is Map<*, *> -> {
                val ifKeyTypeNotFound = when {
                    StdLibDefault.Map == ifNotFound.resolvedDefinition && 0 < ifNotFound.typeArguments.size -> ifNotFound.typeArguments[0].type
                    else -> StdLibDefault.AnyType
                }
                val ifValueTypeNotFound = when {
                    StdLibDefault.Map == ifNotFound.resolvedDefinition && 1 < ifNotFound.typeArguments.size -> ifNotFound.typeArguments[1].type
                    else -> StdLibDefault.AnyType
                }
                val entries = obj.map { (k, v) ->
                    val key = toTypedObject(k, ifKeyTypeNotFound)
                    val value = toTypedObject(v, ifValueTypeNotFound)
                    val p = Pair(key, value)
                    typedAs(p, StdLibDefault.Pair.type(listOf(key.type.asTypeArgument, value.type.asTypeArgument)))
                }
                when {
                    StdLibDefault.Map == ifNotFound.resolvedDefinition -> createCollection(ifNotFound, entries)
                    else -> createCollection(StdLibDefault.Map.type(listOf(ifKeyTypeNotFound.asTypeArgument, ifValueTypeNotFound.asTypeArgument)), entries)
                }
            }

            is Iterator<*> -> toTypedList(obj.asSequence().toList(), ifNotFound)
            is Function<*> -> typedAs(obj, StdLibDefault.Lambda)
            else -> typedAs(obj, typeFor(obj, ifNotFound))
        }
    }

    override fun untyped(typedObj: TypedObject): Any = untypedAny(typedObj.self)

    override fun typedAs(obj: Any, type: TypeInstance): TypedObject =
        TypedObjectAny(this, type, obj)

    // an enum type bound to a Kotlin enum class gives the Kotlin enum value (BT1: of the constant mapped to the literal),
    // otherwise an AsmEnumLiteral, which carries its enum type (EP61)
    override fun createEnumValue(type: EnumType, literal: String): TypedObject {
        val value: Any = type.implementation?.let { type.valueOf<Nothing>(type.implementationNameOf(literal)) } ?: AsmEnumLiteralSimple(type.qualifiedName, literal)
        return typedAs(value, type.type())
    }

    override fun isNothing(obj: TypedObject): Boolean = obj.self == Unit
    override fun equalTo(lhs: TypedObject, rhs: TypedObject): Boolean {
        val lhsResolved = when (lhs.self) {
            is AsmReference -> (lhs.self as AsmReference).value ?: lhs.self
            else -> lhs.self
        }
        val rhsResolved = when (rhs.self) {
            is AsmReference -> (rhs.self as AsmReference).value ?: rhs.self
            else -> rhs.self
        }
        // one equality (B25-E 6b-f): agl's '=='; a resolved AsmReference stands for the object it refers to, as reading the property gives it
        return when {
            lhsResolved === lhs.self && rhsResolved === rhs.self -> AglValueEquality.equal(lhs, rhs)
            else -> AglValueEquality.equalIn(this, if (lhsResolved === lhs.self) lhs else lhsResolved, if (rhsResolved === rhs.self) rhs else rhsResolved)
        }
    }

    // TODO #95 a private marker for \$nothing instead of Unit
    override fun nothing(): TypedObject = typedAs(Unit, StdLibDefault.NothingType)
    override fun any(value: Any): TypedObject = typedAs(value, StdLibDefault.AnyType)

    override fun createPrimitiveValue(qualifiedTypeName: QualifiedName, value: Any) = toTypedObject(value, StdLibDefault.AnyType)

    override fun createTupleValue(args: Map<String, TypedObject>): TypedObject {
        val typeArgs = args.entries.associate { (k,v) -> k to v.type }
        return createTupleValueWithTypes(typeArgs, args)
    }

    /**
     * like [untypedAny], except that a TypedObject whose plain value has a type (by [typeFor]) that does not conform to the TypedObject's type
     * stays a TypedObject (its type is not in the value itself, e.g. an enum literal over AsmSimple is the name of the literal);
     * the elements of a List are treated the same way. A value cast to a supertype (e.g. 'as Any') gives its plain value, so its own type is used.
     */
    private fun untypedUnlessTypeLost(possiblyTypedObject: Any?): Any = when (possiblyTypedObject) {
        is TypedObject -> when (val self = possiblyTypedObject.self) {
            is ListSeparated<*, *, *> -> self.map { untypedUnlessTypeLost(it) }.toSeparatedList()
            is LazyTypedList -> untypedAny(possiblyTypedObject)
            is List<*> -> self.map { untypedUnlessTypeLost(it) }
            else -> {
                val plain = untypedAny(possiblyTypedObject)
                when {
                    Unit == plain -> plain
                    typeFor(plain, StdLibDefault.AnyType).conformsTo(possiblyTypedObject.type) -> plain
                    else -> possiblyTypedObject
                }
            }
        }

        is ListSeparated<*, *, *> -> possiblyTypedObject.map { untypedUnlessTypeLost(it) }.toSeparatedList()
        is LazyTypedList -> untypedAny(possiblyTypedObject)
        is List<*> -> possiblyTypedObject.map { untypedUnlessTypeLost(it) }
        else -> untypedAny(possiblyTypedObject)
    }

    /**
     * the type of tuple value [obj] read at type [declared]: the tuple type (or tuple alternative of a union) with the value's field names,
     * else, as for other structures, the type named by the value
     */
    private fun tupleTypeAt(obj: AsmStructure, declared: TypeInstance): TypeInstance {
        val names = obj.property.keys.map { it.value }.toSet()
        val alts = when (declared.resolvedDefinitionOrNull) {
            is UnionType -> net.akehurst.language.types.asm.UnionTypes.normalise(listOf(declared)).first
            else -> listOf(declared)
        }
        alts.firstOrNull { a -> a.resolvedDefinitionOrNull == StdLibDefault.TupleType && a.typeArguments.mapNotNull { (it as? TypeArgumentNamed)?.name?.value }.toSet() == names }
            ?.let { return it.notNullable() }
        return typeFor(obj, declared) // V-Tuple: the tuple type of its fields (AsmStructureTypeMapping)
    }

    override fun createTupleValueWithTypes(typeArgs: Map<String, TypeInstance>, args: Map<String, Any>, keepTypedValues: Boolean, markedFields: Set<String>): TypedObject {
        // DP33a, D9a: a tuple value keeps its marks, in its type and in the value
        val tArgs = typeArgs.map { (k, v) -> TypeArgumentNamedSimple(PropertyName(k), v, if (k in markedFields) setOf(PropertyCharacteristic.REFERENCE) else emptySet()) }
        val type = StdLibDefault.TupleType.type(tArgs)
        val obj = AsmStructureSimple(type.qualifiedTypeName)
        // store plain values (as setProperty does), so that walkers over the ASM (scopes, references) see the tuple's content;
        // asked to keep types (a parse-node tuple, not part of the ASM), a value whose own type would not give back its type stays typed
        // (e.g. an enum literal over AsmSimple, which is a String)
        val asmPv = args.entries.map { (k, v) -> AsmStructurePropertySimple(PropertyValueName(k), if (keepTypedValues) untypedUnlessTypeLost(v) else untypedAny(v)) }
        obj.addAllProperty(asmPv)
        obj.markedFields = markedFields.map { PropertyValueName(it) }.toSet()
        return typedAs(obj, type)
    }

    // The elements of the created List/Set (and Map keys/values) are the TypedObjects themselves, not plain values,
    // which keeps the type of elements from another domain (see forEachIndexed).
    // Values passed to external code (constructor, method and function executions, setProperty) are unwrapped with 'untyped' (E8, David 2026-11-24).
    override fun createCollection(collectionType: TypeInstance, collection: Iterable<TypedObject>): TypedObject {
        return when (collectionType.qualifiedTypeName) {
            StdLibDefault.List.qualifiedName -> {
                val elTypeArg = collectionType.typeArguments.firstOrNull()
                /* this computes the 'real' list type, but it is expensive !
               val elType = when (elTypeArg) {
                    null -> {
                        val first = collection.firstOrNull()
                        when (first) {
                            null -> StdLibDefault.AnyType
                            else -> collection
                                .runningFold(first.type) { acc, it -> acc.join(it.type) }
                                .takeWhile { it != StdLibDefault.AnyType }
                                .last()
                        }
                    }

                    else -> elTypeArg.type
                }*/
                val type = StdLibDefault.List.type(listOf(elTypeArg ?: StdLibDefault.AnyType.asTypeArgument))
                typedAs(collection.toList(), type)
            }

            StdLibDefault.ListSeparated.qualifiedName -> {
                val list = collection.toList()
                // ListSeparated<E, I, S>: element, item and separator types
                val typeArgs = (0..2).map { collectionType.typeArguments.getOrNull(it)?.type ?: StdLibDefault.AnyType }
                typedAs(list.toSeparatedList(), StdLibDefault.ListSeparated.type(typeArgs.map { it.asTypeArgument }))
            }

            StdLibDefault.OrderedSet.qualifiedName -> {
                val elType = collectionType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                val type = StdLibDefault.OrderedSet.type(listOf(elType.asTypeArgument))
                val els = collection.toList()
                clashIn(els)?.let { return clashNothing(collectionType, it) }
                typedAs(els.toOrderedSet(), type)
            }

            StdLibDefault.Set.qualifiedName -> {
                val elType = collectionType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                val type = StdLibDefault.Set.type(listOf(elType.asTypeArgument))
                val els = collection.toList()
                clashIn(els)?.let { return clashNothing(collectionType, it) }
                typedAs(els.toSet(), type)
            }

            // Collection is abstract: a value asked for as a Collection is made as a Bag (unordered, keeps duplicates)
            StdLibDefault.Bag.qualifiedName, StdLibDefault.Collection.qualifiedName -> {
                val elType = collectionType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                val type = StdLibDefault.Bag.type(listOf(elType.asTypeArgument))
                typedAs(collection.toBag(), type)
            }

            StdLibDefault.Map.qualifiedName -> {
                val keyType = collectionType.typeArguments.getOrNull(0)?.type ?: StdLibDefault.AnyType
                val valType = collectionType.typeArguments.getOrNull(1)?.type ?: StdLibDefault.AnyType
                val pairs = collection.map { it.self as Pair<Any, Any> }
                clashIn(pairs.map { it.first })?.let { return clashNothing(collectionType, it) }
                val map = pairs.toMap()
                typedAs(map, StdLibDefault.Map.type(listOf(keyType.asTypeArgument, valType.asTypeArgument)))
            }

            else -> error("Unsupported collection type: '${collectionType.qualifiedTypeName.value}'")
        }
    }

    // identity design v5.1 rule 5 (no silent loss): building a Set, OrderedSet or the keys of a Map may merge only values that do not clash
    private fun clashIn(values: List<Any?>): String? = try {
        values.aglDistinctIn(this)
        null
    } catch (e: AglValueClashException) {
        e.message ?: "clash"
    }

    private fun clashNothing(collectionType: TypeInstance, message: String): TypedObject =
        issueErrorReturnNothing(null, ExpressionsIssues.EXP_161_EQUAL_OBJECTS_MERGED, "Creating a '${collectionType.qualifiedTypeName.value}': $message.")

    override fun createCollectionFromQualifiedName(qualifiedTypeName: QualifiedName, collection: Iterable<TypedObject>): TypedObject {
        val colType = when (qualifiedTypeName) {
            StdLibDefault.List.qualifiedName -> StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            StdLibDefault.ListSeparated.qualifiedName -> StdLibDefault.ListSeparated.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
            StdLibDefault.Set.qualifiedName -> StdLibDefault.Set.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            StdLibDefault.OrderedSet.qualifiedName -> StdLibDefault.OrderedSet.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            StdLibDefault.Bag.qualifiedName, StdLibDefault.Collection.qualifiedName -> StdLibDefault.Bag.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            StdLibDefault.Map.qualifiedName -> StdLibDefault.Map.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
            else -> error("Unsupported collection type: '${qualifiedTypeName.value}'")
        }
        return createCollection(colType, collection)
    }

    override fun valueOf(value: TypedObject): Any = untyped(value)

    override fun getFromListWithIndex(tobj: TypedObject, index: Int): TypedObject {
        val self = tobj.self // elements that are TypedObjects are kept, see forEachIndexed
        return when (self) {
            is List<*> -> {
                val el = self.getOrNull(index.toInt())
                when (el) {
                    null -> issueWarningReturnNothing(null, ExpressionsIssues.EXP_147_LIST_INDEX_OUT_OF_DOMAIN, "In getFromListWithIndex argument index '$index' out of range") // EP12: out of domain

                    else -> toTypedObject(el, StdLibDefault.AnyType)
                }
            }

            else -> {
                issueError(null, ExpressionsIssues.EXP_146_COLLECTION_OPERATION, "getFromListWithIndex not supported on type '${tobj.type.typeName}'")
                nothing()
            }
        }
    }

    override fun getFromMapWithKey(tobj: TypedObject, key: TypedObject): TypedObject {
        val self = tobj.self // keys that are TypedObjects are kept
        return when (self) {
            is Map<*, *> -> {
                // C10a: the key found by agl value equality (1 and 1.0 are the same key)
                val el = aglMapEntryOrNull(self, key)?.value
                when (el) {
                    null -> nothing()
                    else -> toTypedObject(el, StdLibDefault.AnyType)
                }
            }

            else -> {
                issueError(null, ExpressionsIssues.EXP_146_COLLECTION_OPERATION, "getFromMapWithKey not supported on type '${tobj.type.typeName}'")
                nothing()
            }
        }
    }

    override fun forEachIndexed(tobj: TypedObject, body: (index: Int, value: TypedObject) -> Unit) {
        // not 'untyped(tobj)', which would unwrap elements that are TypedObjects, which are then re-typed by this accessor-mutator,
        // that may not know their type (e.g. elements from another domain)
        val self = tobj.self
        when (self) {
            is Collection<*> -> self.forEachIndexed { index, el -> body(index, toTypedObject(el, StdLibDefault.AnyType)) }
            // a Map is a Collection of Pairs (AG1): each entry as a Pair<K, V>, K and V the types of its key and value
            is Map<*, *> -> self.entries.forEachIndexed { index, el ->
                val key = toTypedObject(el.key, tobj.type.typeArguments.getOrNull(0)?.type ?: StdLibDefault.AnyType)
                val value = toTypedObject(el.value, tobj.type.typeArguments.getOrNull(1)?.type ?: StdLibDefault.AnyType)
                body(index, typedAs(Pair(key, value), StdLibDefault.Pair.type(listOf(key.type.asTypeArgument, value.type.asTypeArgument))))
            }
            else -> {
                issueError(null, ExpressionsIssues.EXP_146_COLLECTION_OPERATION, "forEachIndexed not supported on type '${tobj.type.typeName}'")
                nothing()
            }
        }
    }

    override fun collectionConcatination(collection1: TypedObject, collection2: TypedObject, elementType: TypeInstance): TypedObject {
        //TODO: this is inefficient
        val col1 = untyped(collection1) as Iterable<Any>
        val col2 = untyped(collection2) as Iterable<Any>
        val untypedConcat = col1 + col2
        val union = toTypedObject(untypedConcat, StdLibDefault.Collection.type(listOf(elementType.asTypeArgument)))
        return union
    }

    override fun collectionUnion(collection1: TypedObject, collection2: TypedObject, elementType: TypeInstance): TypedObject {
        //TODO: this is inefficient
        val col1Untyped = untyped(collection1)
        val col1 = col1Untyped as Iterable<Any>
        val col2 = untyped(collection2) as Iterable<Any>
        val untypedUnion = when (col1) {
            is List<*> -> col1.union(col2).toList()
            else -> col1.union(col2)
        }
        val union = toTypedObject(untypedUnion, StdLibDefault.Collection.type(listOf(elementType.asTypeArgument)))
        return union
    }

    override fun cast(tobj: TypedObject, newType: TypeInstance): TypedObject {
        return typedAs(tobj.self, newType)
    }

    protected fun addCreatedStructure(type: TypeInstance, obj: StructureType) {
        sharedState.addCreatedStructure(type, obj)
    }

    override fun getCompositeGraphFrom(resultGraphIdentity: String, roots: List<TypedObject>): ObjectGraph {
        val nodes = mutableSetOf<TypedObject>()
        val edges = mutableSetOf<ObjectGraphEdge>()

        TODO("Needs a Komposite walker!")
        return ObjectGraphAny(nodes, edges)
    }

    /**
     * A List is typed lazily: each element is typed (toTypedObject) when it is first read, not all of them here (agreed 2026-11-13).
     * The element type used if an element's type is not found, and the List type, are as for toTypedCollection/createCollection.
     * A LazyTypedList (read-only) is not wrapped again.
     * Sets, OrderedSets, ListSeparated and Maps are still typed eagerly.
     */
    private fun toTypedList(obj: List<*>, ifNotFound: TypeInstance): TypedObject {
        val ifElementTypeNotFound = when {
            StdLibDefault.List == ifNotFound.resolvedDefinition && 0 < ifNotFound.typeArguments.size -> ifNotFound.typeArguments[0].type
            else -> StdLibDefault.AnyType
        }
        val type = when {
            StdLibDefault.List == ifNotFound.resolvedDefinition -> StdLibDefault.List.type(listOf(ifNotFound.typeArguments.firstOrNull() ?: StdLibDefault.AnyType.asTypeArgument))
            else -> StdLibDefault.List.type(listOf(ifElementTypeNotFound.asTypeArgument))
        }
        val elements = when (obj) {
            is LazyTypedList -> obj
            // a copy, as before, so a later change to the original list (e.g. a mutable property value) does not change this value
            else -> LazyTypedList(obj.toList()) { toTypedObject(it, ifElementTypeNotFound) }
        }
        return typedAs(elements, type)
    }

    private fun toTypedCollection(obj: Iterable<*>, baseCollType: TypeDefinition, ifNotFound: TypeInstance, func: (Iterable<TypedObject>) -> Iterable<TypedObject>): TypedObject {
        val ifElementTypeNotFound = when {
            baseCollType == ifNotFound.resolvedDefinition && 0 < ifNotFound.typeArguments.size -> ifNotFound.typeArguments[0].type
            else -> StdLibDefault.AnyType
        }
        val els = obj.map { toTypedObject(it, ifElementTypeNotFound) }
        val elements = func.invoke(els)
        return when {
            baseCollType == ifNotFound.resolvedDefinition -> createCollection(ifNotFound, elements)
            else -> createCollection(baseCollType.type(listOf(ifElementTypeNotFound.asTypeArgument)), elements)
        }
    }
}

