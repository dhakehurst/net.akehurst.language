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

import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmEnumLiteral
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.Bag
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.kotlinx.collections.toOrderedSet
import net.akehurst.kotlinx.collections.toBag
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.kotlinx.reflect.ObjectReflection
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.reflect.reflect
import net.akehurst.language.asm.api.AsmList
import net.akehurst.language.asm.api.AsmListSeparated
import net.akehurst.language.asm.api.AsmPrimitive
import net.akehurst.language.asm.simple.isStdString
import net.akehurst.language.types.api.CollectionType
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.UnionType
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.AsmValue
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.api.ReferenceLocator
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.asm.simple.raw
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.ConstructorDefinition
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.ValueType
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.objectgraph.api.ExternalGetter
import net.akehurst.language.objectgraph.api.Mapped
import net.akehurst.language.objectgraph.api.MappedIssue
import net.akehurst.language.objectgraph.api.first
import net.akehurst.language.objectgraph.api.ObjectMapping
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.AssociationEnd
import net.akehurst.language.types.api.TypesAssociation
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.api.ReferenceExpressionProperty
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.agl.simple.ScopeCreator
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.reference.api.Identifiable
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.objectgraph.api.TargetIdentity
import net.akehurst.language.types.api.MethodDefinitionResolved
import net.akehurst.language.types.api.PropertyDeclaration
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeArgumentNamedSimple
import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.types.api.TupleTypeInstance
import net.akehurst.language.types.api.TypeArgumentNamed
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.asm.simple.AsmListSimple
import kotlin.reflect.KMutableProperty1
import kotlin.coroutines.cancellation.CancellationException
import net.akehurst.kotlinx.reflect.isSuspend
import kotlin.time.Instant

/*
 * The mappings an ObjectGraphAccessorMutatorByReflection is made of (mapping redesign, stages S2 to S4).
 * In order: std values, the bindings given with the types builder, the ExternalGetter, and reflection for method calls.
 */

/**
 * The constructor of [typeDef] whose parameters are the names of [constructorArgs] (R16), null if none is declared.
 */
internal fun constructorMatchingByName(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): ConstructorDefinition? {
    val constructors = when (typeDef) {
        is DataType -> typeDef.constructors
        is ValueType -> typeDef.constructors
        else -> emptyList()
    }
    return constructors.firstOrNull { con ->
        con.parameters.size == constructorArgs.size && con.parameters.all { p -> constructorArgs.containsKey(p.name.value) }
        //TODO: check that each argument conforms to its parameter type
    }
}

/**
 * [constructorArgs] in the order of the parameters of [constructor], or as given if it is null,
 * each as given to Kotlin code (see [nothingAsNullForKotlin]): \$nothing (Unit) is given as null, also inside collections
 */
internal fun orderedConstructorArgs(constructor: ConstructorDefinition?, constructorArgs: Map<String, Any>): List<Any?> = when (constructor) {
    null -> constructorArgs.values.map { nothingAsNullForKotlin(it) }
    else -> constructor.parameters.map { p ->
        val arg = constructorArgs[p.name.value]!!
        when {
            // an argument for a 'ref' property is given as the Kotlin class holds it (kotlinHoldsReference)
            true == p.property?.isReference -> nothingAsNullForKotlin(refBoundValue(p.typeInstance, true, p.property!!.kotlinHoldsReference, arg))
            else -> nothingAsNullForKotlin(arg)
        }
    }
}

/** constructor arguments from Kotlin code (an ExternalGetter's caller) as agl values: a null argument is \$nothing (Unit) */
internal fun nullAsNothing(constructorArgs: Map<String, Any?>): Map<String, Any> = constructorArgs.mapValues { it.value ?: Unit }

/** true if [value] is \$nothing (Unit) or holds it, looking into collections, maps and pairs */
private fun holdsNothing(value: Any?): Boolean = when (value) {
    Unit -> true
    is Map<*, *> -> value.entries.any { holdsNothing(it.key) || holdsNothing(it.value) }
    is Collection<*> -> value.any { holdsNothing(it) }
    is Pair<*, *> -> holdsNothing(value.first) || holdsNothing(value.second)
    else -> false
}

/**
 * [value] as given to Kotlin code (a constructor, a mutator, a setter by reflection, a method or function that is not std):
 * \$nothing, which is Unit inside agl, is given as null (NK1, David 27 Dec 2026; for properties 23 Dec, for collection elements CT1 24 Dec),
 * also inside collections, maps and pairs. The kind of collection is kept; a value that holds no \$nothing is given as it is (the same object).
 * A declared type that cannot hold \$nothing is checked before, see [nothingNotAllowed].
 */
internal fun nothingAsNullForKotlin(value: Any?): Any? = when {
    !holdsNothing(value) -> value
    Unit == value -> null
    value is ListSeparated<*, *, *> -> value.map { nothingAsNullForKotlin(it) }.toSeparatedList<Any?, Any?, Any?>()
    value is OrderedSet<*> -> value.map { nothingAsNullForKotlin(it) }.toOrderedSet()
    value is Set<*> -> value.mapTo(LinkedHashSet()) { nothingAsNullForKotlin(it) }
    value is Bag<*> -> value.map { nothingAsNullForKotlin(it) }.toBag()
    value is Collection<*> -> value.map { nothingAsNullForKotlin(it) }
    value is Map<*, *> -> value.entries.associate { Pair(nothingAsNullForKotlin(it.key), nothingAsNullForKotlin(it.value)) }
    value is Pair<*, *> -> Pair(nothingAsNullForKotlin(value.first), nothingAsNullForKotlin(value.second))
    else -> value
}

/**
 * \$nothing given to Kotlin where [declaredType] cannot hold it: an ERROR, nothing is given to Kotlin.
 * A non-nullable type itself (the value is \$nothing or null), or a non-nullable element type (also of maps, pairs and nested collections)
 * that a \$nothing element is given to (David 23 Dec 2026, CT1 24 Dec 2026, NK1 27 Dec 2026). [what] names the place, e.g. "Property 'p' of 'T'".
 */
internal fun nothingNotAllowed(declaredType: TypeInstance, value: Any?, what: () -> String): Mapped.Failed? = when {
    null == value || Unit == value -> when {
        declaredType.isNullable -> null
        // DP32.8: a type parameter's type argument is not known here; the interpreter's catch point for the argument has decided it (a nullable type argument)
        declaredType is net.akehurst.language.types.asm.TypeParameterReference -> null
        else -> Mapped.Failed("${what()} is not nullable, it cannot be set to \$nothing. Declare it nullable if it may be absent (see '\$nothing and Kotlin null' in the expressions documentation).")
    }

    else -> nonNullableElementTypeHoldingNothing(declaredType, value)?.let { elementType ->
        Mapped.Failed("${what()} has elements of type '${elementType.signature(null, 0)}', which is not nullable, it cannot hold \$nothing. Declare the element type nullable if it may be absent (see '\$nothing and Kotlin null' in the expressions documentation).")
    }
}

/** the first non-nullable element type of [declaredType] (a collection, map or pair type) that is given a \$nothing element in [value], null if none */
private fun nonNullableElementTypeHoldingNothing(declaredType: TypeInstance, value: Any?): TypeInstance? {
    val args = declaredType.typeArguments.map { it.type }
    val element = { t: TypeInstance, v: Any? ->
        when (v) {
            // as for the type itself (DP32.8): a type parameter's type argument is not known here, the static check has decided it
            Unit -> if (t.isNullable || t is net.akehurst.language.types.asm.TypeParameterReference) null else t
            else -> nonNullableElementTypeHoldingNothing(t, v)
        }
    }
    return when {
        value is Map<*, *> && args.size >= 2 -> value.entries.firstNotNullOfOrNull { element(args[0], it.key) ?: element(args[1], it.value) }
        value is Collection<*> && args.isNotEmpty() -> value.firstNotNullOfOrNull { element(args[0], it) }
        value is Pair<*, *> && args.size >= 2 -> element(args[0], value.first) ?: element(args[1], value.second)
        else -> null
    }
}

/** the first argument of [constructor] that holds \$nothing its declared type cannot hold, as a failure */
internal fun nothingInConstructorArgs(typeDef: TypeDefinition, constructor: ConstructorDefinition?, constructorArgs: Map<String, Any>): Mapped.Failed? =
    constructor?.parameters?.firstNotNullOfOrNull { p ->
        constructorArgs[p.name.value]?.let { arg ->
            nothingNotAllowed(p.typeInstance, arg) { "Constructor parameter '${p.name.value}' of '${typeDef.qualifiedName.value}'" }
        }
    }

/**
 * the value for a 'ref' property of a Kotlin object, as its Kotlin class holds it, on every path
 * (binding mutator, KProperty binding, reflection setter, constructor argument).
 * 'ref' means only that the target is not owned; how the Kotlin class stores it is part of the Kotlin binding (David 23 Dec 2026):
 * - [kotlinHoldsReference] true: a kotlinx Reference: a name (String or List<String>) or an AsmReference as an unresolved Reference,
 *   an object as a Reference resolved to it (CN4);
 * - false (the default): the target object: a resolved Reference gives its target; a name or an unresolved Reference,
 *   which has no object yet, is given as an unresolved kotlinx Reference (EP27: the binding's owner may resolve names itself).
 * [declaredType] is the declared type of the property; [isReference] whether it is 'ref'.
 */
internal fun refBoundValue(declaredType: TypeInstance, isReference: Boolean, kotlinHoldsReference: Boolean, value: Any?): Any? {
    if (!isReference) return value
    val kind = refValueKind(declaredType)
    // a 'ref' property declared String holds the name itself
    if (RefValueKind.NAME == kind) return value
    // names are turned into references only for a property declared with the referred type; an object always is (CN4)
    val namesToo = RefValueKind.TARGET == kind
    // a collection reference property: each name, or '&' copy, is an unresolved kotlinx reference
    val bound: (Any?) -> Any? = if (kotlinHoldsReference) { v -> boundReference(v, namesToo) } else { v -> boundObject(v, namesToo) }
    if (declaredType.resolvedDefinitionOrNull is CollectionType) {
        return when (value) {
            is OrderedSet<*> -> value.map(bound).toOrderedSet()
            is Set<*> -> value.mapTo(LinkedHashSet(), bound)
            is Collection<*> -> value.map(bound)
            else -> value
        }
    }
    return bound(value)
}

/**
 * for a 'ref' property whose Kotlin class holds the target object: a Reference resolved to a target gives the target,
 * an object is given as itself, a name or an unresolved reference as an unresolved kotlinx reference (see [boundReference])
 */
private fun boundObject(value: Any?, namesToo: Boolean): Any? = when {
    null == value || Unit == value -> value
    value is Reference<*, *> -> resolvedTargetOrNull(value) ?: boundReference(value, namesToo)
    else -> when (val r = boundReference(value, namesToo)) {
        is ReferenceToObject -> value
        else -> r
    }
}

/** the target [ref] is resolved to, or null if it is not (yet) resolved */
private fun resolvedTargetOrNull(ref: Reference<*, *>): Any? = try {
    ref.resolved
} catch (_: Exception) {
    null
}

/**
 * a name (String or List<String>) or an AsmReference as an unresolved kotlinx reference (if [namesToo]),
 * an object (not a name, not a reference) as a reference resolved to it (CN4, David 17 Dec 2026: a 'ref' property holds a reference),
 * anything else unchanged
 */
private fun boundReference(value: Any?, namesToo: Boolean): Any? {
    return when {
        null == value || Unit == value -> value
        value is Reference<*, *> && value !is AsmReference -> value
        // RQ10 (David 23 Dec 2026): every key agl builds is a ReferenceKey
        value is AsmReference -> if (namesToo) ResolvableReferenceDefault<ReferenceKey, Any>(value.reference) else value
        value is ReferenceKey -> if (namesToo) ResolvableReferenceDefault<ReferenceKey, Any>(value) else value
        value is String -> if (namesToo) ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf(value))) else value
        value is AsmPrimitive && value.isStdString -> if (namesToo) ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf(value.value as String))) else value
        value is List<*> && value.isNotEmpty() && value.all { it is String } ->
            if (namesToo) @Suppress("UNCHECKED_CAST") ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(value as List<String>)) else value
        isObject(value) -> ReferenceToObject(value)
        else -> value
    }
}

/** BT2, UP2: the message of an ERROR for reading property [propertyName] of [obj] that threw [e] (by a bound accessor or by reflection) */
internal fun readingPropertyFailedMessage(obj: Any, propertyName: String, e: Throwable): String =
    "Reading property '$propertyName' of '${if (obj is AsmStructure) obj.typeName.value else obj::class.simpleName}' failed: ${e::class.simpleName}: ${e.message}."

/** an object that can be referred to: not a primitive value, a collection or a map */
private fun isObject(value: Any): Boolean = when (value) {
    is String, is Number, is Boolean, is Char, is Enum<*> -> false
    is Collection<*>, is Map<*, *>, is AsmCollection -> false
    is AsmPrimitive, is AsmEnumLiteral -> false
    else -> true
}


/**
 * The std types of plain Kotlin values (Boolean, numbers, String, collections, ...).
 * [typeFor] types the parts of a Pair or Map.
 */
class StdMapping(
    private val typeFor: (obj: Any?, ifNotFound: TypeInstance) -> TypeInstance
) : ObjectMapping {

    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> {
        val t = when (obj) {
            is Boolean -> StdLibDefault.Boolean
            is Byte,
            is Short,
            is Int,
            is Long -> StdLibDefault.Integer

            is Char,
            is String -> StdLibDefault.String

            is Float,
            is Double -> StdLibDefault.Real

            is Instant -> StdLibDefault.Timestamp
            is ByteArray -> StdLibDefault.Binary
            is Throwable -> StdLibDefault.Exception
            is Pair<*, *> -> {
                val fstType = typeFor(obj.first, StdLibDefault.AnyType)
                val sndType = typeFor(obj.second, StdLibDefault.AnyType)
                StdLibDefault.Pair.type(listOf(fstType.asTypeArgument, sndType.asTypeArgument))
            }

            is OrderedSet<*> -> StdLibDefault.OrderedSet.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            is Bag<*> -> StdLibDefault.Bag.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            is ListSeparated<*, *, *> -> StdLibDefault.ListSeparated.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
            is Array<*> -> StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            is List<*> -> StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            is Set<*> -> StdLibDefault.Set.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            is Map<*, *> -> {
                val me = obj.entries.firstOrNull()
                when (me) {
                    null -> StdLibDefault.Map.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
                    else -> when (me.key) {
                        is String -> {
                            val ttargs = obj.map { (k, v) -> TypeArgumentNamedSimple(PropertyName(k as String), typeFor(v, ifNotFound)) }
                            StdLibDefault.TupleType.type(ttargs)
                        }

                        else -> StdLibDefault.Map.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
                    }
                }
            }

            is Iterator<*> -> StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument))
            is Function<*> -> StdLibDefault.Lambda
            else -> null
        }
        return t?.let { Mapped.Handled(it) } ?: Mapped.NotMine
    }
}

/**
 * The type of an AsmStructure, by its qualified type name, looked up with [typeOfQualifiedNameOrNull] (cached by the accessor-mutator).
 * Not handled if the name is not found, the next mapping is asked.
 */
class AsmStructureTypeMapping(
    private val typeOfQualifiedNameOrNull: (qualifiedName: QualifiedName) -> TypeInstance?,
    /** the type of a field value of a tuple */
    private val typeOfValue: (value: Any?) -> TypeInstance
) : ObjectMapping {
    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> = when (obj) {
        // V-Tuple (Part I): a tuple value has the tuple type of its fields, not the bare 'TupleType' its qualified name gives
        is AsmStructure if obj.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName -> Mapped.Handled(tupleTypeOfValue(obj))
        is AsmStructure -> typeOfQualifiedNameOrNull(obj.qualifiedTypeName)?.let { Mapped.Handled(runtimeTypeOfStructure(it, obj)) } ?: Mapped.NotMine
        else -> Mapped.NotMine
    }

    /** the type of tuple value [obj] from its fields: a field marked 'ref' (DP33a) has the type the reference records, the others the type of their value */
    private fun tupleTypeOfValue(obj: AsmStructure): TypeInstance {
        val marked = (obj as? AsmStructureSimple)?.markedFields ?: emptySet()
        val tArgs = obj.property.values.map { p ->
            val isMarked = p.name in marked
            val vt = typeOfValue(p.value)
            val ft = when {
                isMarked && vt.resolvedDefinitionOrNull == StdLibDefault.Reference -> vt.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                else -> vt
            }
            TypeArgumentNamedSimple(PropertyName(p.name.value), ft, if (isMarked) setOf(PropertyCharacteristic.REFERENCE) else emptySet())
        }
        return StdLibDefault.TupleType.typeTuple(tArgs)
    }
}

/**
 * the run-time type of the structure [obj], whose type without arguments is [type]: with the type arguments of its creation
 * (Part II E-New, David 30 Dec 2026: agl objects keep their type arguments); [type] if it has none
 */
internal fun runtimeTypeOfStructure(type: TypeInstance, obj: AsmStructure): TypeInstance {
    val td = type.resolvedDefinitionOrNull ?: return type
    return when {
        obj.typeArguments.isEmpty() || obj.typeArguments.size != td.typeParameters.size -> type
        else -> td.type(obj.typeArguments.map { it.asTypeArgument }, type.isNullable)
    }
}

/**
 * The bindings given with the types builder (stored on the declarations): constructor executions,
 * property accessors and mutators, and untyped method executions.
 * A property with an accessor is handled even if the accessor gives null (the value is then not set).
 * A suspending call uses the suspend binding, else the sync one; a sync call with only a suspend binding
 * fails (an error, and \$nothing as value) (D11).
 * A property binding applies only to Kotlin objects (D8): for an AsmStructure (or AsmReference) the next mapping is asked,
 * which reads or writes its stored value.
 */
class BuilderBindingMapping : ObjectMapping {

    private fun isAsm(obj: Any) = obj is AsmStructure || obj is AsmReference

    private fun suspendOnly(what: String, owner: String) =
        Mapped.Failed("$what of '$owner' has only a suspend binding, it cannot be used by a non-suspending call.")

    override fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs) ?: return Mapped.NotMine
        nothingInConstructorArgs(typeDef, con, constructorArgs)?.let { return it }
        return when {
            null != con.execution -> Mapped.Handled(con.execution!!.invoke(orderedConstructorArgs(con, constructorArgs)))
            null != con.executionSuspend -> suspendOnly("Constructor", typeDef.qualifiedName.value)
            else -> Mapped.NotMine
        }
    }

    override suspend fun createSuspend(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs) ?: return Mapped.NotMine
        nothingInConstructorArgs(typeDef, con, constructorArgs)?.let { return it }
        val execSuspend = con.executionSuspend
        return when {
            null != execSuspend -> Mapped.Handled(execSuspend.invoke(orderedConstructorArgs(con, constructorArgs)))
            null != con.execution -> Mapped.Handled(con.execution!!.invoke(orderedConstructorArgs(con, constructorArgs)))
            else -> Mapped.NotMine
        }
    }

    override fun callMethod(obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>): Mapped<Any?> {
        val decl = method?.original ?: return Mapped.NotMine
        return when {
            null != decl.execution -> Mapped.Handled(decl.execution!!.invoke(obj, args))
            null != decl.executionSuspend || null != decl.executionTypedSuspend -> suspendOnly("Method '$methodName'", typeDef?.qualifiedName?.value ?: "")
            else -> Mapped.NotMine
        }
    }

    override suspend fun callMethodSuspend(obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>): Mapped<Any?> {
        val decl = method?.original ?: return Mapped.NotMine
        // a method may have only a non-suspend execution (e.g. std Collection.contains)
        val execSuspend = decl.executionSuspend
        return when {
            null != execSuspend -> Mapped.Handled(execSuspend.invoke(obj, args))
            null != decl.execution -> Mapped.Handled(decl.execution!!.invoke(obj, args))
            else -> Mapped.NotMine
        }
    }

    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> {
        if (isAsm(obj)) return Mapped.NotMine
        val decl = property?.original ?: return Mapped.NotMine
        return when {
            null != decl.accessor -> Mapped.Handled(decl.accessor!!.invoke(obj))
            null != decl.accessorSuspend -> suspendOnly("Property '$propertyName'", typeDef?.qualifiedName?.value ?: "")
            else -> Mapped.NotMine
        }
    }

    override suspend fun getPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> {
        if (isAsm(obj)) return Mapped.NotMine
        val decl = property?.original ?: return Mapped.NotMine
        return when {
            null != decl.accessor || null != decl.accessorSuspend -> Mapped.Handled(decl.accessorSuspend?.invoke(obj) ?: decl.accessor?.invoke(obj))
            else -> Mapped.NotMine
        }
    }

    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> {
        if (isAsm(obj)) return Mapped.NotMine
        val decl = property?.original ?: return Mapped.NotMine
        if (!hasMutator(decl)) return Mapped.NotMine
        nothingNotAllowed(property.typeInstance, value) { "Property '$propertyName' of '${typeDef?.qualifiedName?.value ?: ""}'" }?.let { return it }
        // \$nothing is given to the mutator as null, the binding decides what null means (David 23 Dec 2026)
        val v = nothingAsNullForKotlin(refBoundValue(property.typeInstance, isReference || property.isReference, property.kotlinHoldsReference, value))
        return when {
            null == decl.mutator && null != decl.mutatorSuspend && !isKMutable(decl) ->
                Mapped.Failed("Property '$propertyName' of '${typeDef?.qualifiedName?.value ?: ""}' has only a suspend binding, it cannot be set by a non-suspending call.")

            else -> mutated(typeDef, propertyName) {
                if (!setByKProperty(obj, decl, v)) decl.mutator!!.invoke(obj, v)
            }
        }
    }

    override suspend fun setPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> {
        if (isAsm(obj)) return Mapped.NotMine
        val decl = property?.original ?: return Mapped.NotMine
        if (!hasMutator(decl)) return Mapped.NotMine
        nothingNotAllowed(property.typeInstance, value) { "Property '$propertyName' of '${typeDef?.qualifiedName?.value ?: ""}'" }?.let { return it }
        // \$nothing is given to the mutator as null, the binding decides what null means (David 23 Dec 2026)
        val v = nothingAsNullForKotlin(refBoundValue(property.typeInstance, isReference || property.isReference, property.kotlinHoldsReference, value))
        return try {
            when {
                setByKProperty(obj, decl, v) -> Unit
                // a property may have only a non-suspend mutator
                else -> decl.mutatorSuspend?.invoke(obj, v) ?: decl.mutator?.invoke(obj, v)
            }
            Mapped.Handled(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            mutatorFailed(typeDef, propertyName, e)
        }
    }

    /** an exception from a bound mutator is an ERROR (as BT2 for accessors), the exception is the issue's data */
    private inline fun mutated(typeDef: TypeDefinition?, propertyName: String, mutate: () -> Unit): Mapped<Unit> = try {
        mutate()
        Mapped.Handled(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        mutatorFailed(typeDef, propertyName, e)
    }

    private fun mutatorFailed(typeDef: TypeDefinition?, propertyName: String, e: Throwable): Mapped<Unit> =
        Mapped.Failed("Setting property '$propertyName' of '${typeDef?.qualifiedName?.value ?: ""}' failed: ${e::class.simpleName}: ${e.message}.", e)

    private fun isKMutable(decl: PropertyDeclaration) = decl.accessor is KMutableProperty1<*, *> || decl.accessorSuspend is KMutableProperty1<*, *>

    private fun hasMutator(decl: PropertyDeclaration) =
        null != decl.mutator || null != decl.mutatorSuspend || decl.accessor is KMutableProperty1<*, *> || decl.accessorSuspend is KMutableProperty1<*, *>

    /** an accessor that is a mutable Kotlin property also sets */
    @Suppress("UNCHECKED_CAST")
    private fun setByKProperty(obj: Any, decl: PropertyDeclaration, value: Any?): Boolean = when {
        decl.accessor is KMutableProperty1<*, *> -> {
            (decl.accessor as KMutableProperty1<Any, Any?>).set(obj, value); true
        }

        decl.accessorSuspend is KMutableProperty1<*, *> -> {
            (decl.accessorSuspend as KMutableProperty1<Any, Any?>).set(obj, value); true
        }

        else -> false
    }
}

internal enum class RefValueKind { NAME, TARGET, UNKNOWN }

/**
 * NAME if 'declared' is String or a collection of String, TARGET if it is (a collection of) a structured type or a union of only types that can hold objects,
 * otherwise UNKNOWN. A mixed union (e.g. String | B) is UNKNOWN: a String given to it is a value, not a name to resolve (TP20 d, David 23 Dec 2026).
 */
internal fun refValueKind(declared: TypeInstance?): RefValueKind {
    if (null == declared) return RefValueKind.UNKNOWN
    val td = declared.resolvedDefinitionOrNull ?: return RefValueKind.UNKNOWN
    val elTi = when (td) {
        is CollectionType -> declared.typeArguments.firstOrNull()?.type ?: return RefValueKind.UNKNOWN
        else -> declared
    }
    val elTd = elTi.resolvedDefinitionOrNull ?: return RefValueKind.UNKNOWN
    return when {
        elTd == StdLibDefault.String.resolvedDefinition -> RefValueKind.NAME
        elTd is StructuredType -> RefValueKind.TARGET
        elTd is UnionType -> if (elTd.alternatives.all { it.canHoldObject && it.canHoldAnything.not() }) RefValueKind.TARGET else RefValueKind.UNKNOWN
        else -> RefValueKind.UNKNOWN
    }
}

/**
 * The ExternalGetter of the accessor-mutator: always handles, it is the last mapping (to be replaced by the reflection and AsmSimple mappings, D7).
 */
class ExternalGetterMapping(
    val externalGetter: ExternalGetter
) : ObjectMapping {

    /** an ExternalGetterByReflection is asked through its mappings, so that their issues (and failures) are given to the accessor-mutator (A1) */
    private val byReflection = externalGetter as? ExternalGetterByReflection

    /** an ExternalGetterAsmSimple is asked through its 'mapped' functions, for the same reason */
    private val asmSimple = externalGetter as? ExternalGetterAsmSimple

    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> = when (byReflection) {
        null -> asmSimple?.typeForMapped(obj, ifNotFound) ?: Mapped.Handled(externalGetter.typeFor(obj, ifNotFound))
        else -> when (val r = byReflection.mappingPolicy.first { it.typeOf(obj, ifNotFound) }) {
            Mapped.NotMine -> Mapped.Handled(ifNotFound, listOf(MappedIssue.warning("ExternalGetterByReflection cannot get type for ${obj::class.simpleName}, using '${ifNotFound.typeName.value}'")))
            else -> r
        }
    }

    override fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> = when (byReflection) {
        // an application's ExternalGetter is Kotlin code: \$nothing is given to it as null (NK3, David 27 Dec 2026)
        null -> asmSimple?.createStructureMapped(typeDef.qualifiedName, constructorArgs) ?: Mapped.Handled(externalGetter.createStructure(typeDef.qualifiedName, constructorArgs.mapValues { nothingAsNullForKotlin(it.value) }))
        else -> when (val r = byReflection.reflectionMapping.create(typeDef, constructorArgs)) {
            Mapped.NotMine -> byReflection.asmSimpleMapping.create(typeDef, constructorArgs)
            else -> r
        }
    }

    // an ExternalGetterByReflection creates nothing from a suspending source, it is asked as [create], so that a failure is reported, not thrown (A1)
    override suspend fun createSuspend(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> = when (byReflection) {
        null -> asmSimple?.createStructureMapped(typeDef.qualifiedName, constructorArgs) ?: Mapped.Handled(externalGetter.createStructureSuspend(typeDef.qualifiedName, constructorArgs.mapValues { nothingAsNullForKotlin(it.value) }))
        else -> create(typeDef, constructorArgs)
    }

    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (byReflection) {
        null -> asmSimple?.getPropertyMapped(obj, propertyName)?.let { if (it is Mapped.NotMine) Mapped.Handled(null) else it } ?: Mapped.Handled(externalGetter.getProperty(obj, propertyName))
        // not handled (a Kotlin object that has no property of that name) is passed on, so that the accessor-mutator reports it (EP14, UP1)
        else -> byReflection.mappingPolicy.first { it.getProperty(obj, null, null, propertyName) }
    }

    override suspend fun getPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (byReflection) {
        null -> when (asmSimple) {
            null -> Mapped.Handled(externalGetter.getPropertySuspend(obj, propertyName))
            else -> getProperty(obj, typeDef, property, propertyName)
        }
        else -> getProperty(obj, typeDef, property, propertyName)
    }

    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> = when (byReflection) {
        null -> when (asmSimple) {
            // an application's ExternalGetter is Kotlin code: \$nothing is given to it as null (NK1, David 27 Dec 2026)
            null -> Mapped.Handled(externalGetter.setProperty(obj, propertyName, isReference, nothingAsNullForKotlin(value)))
            else -> when (val r = asmSimple.setPropertyMapped(obj, propertyName, isReference, value)) {
                Mapped.NotMine -> Mapped.Handled(externalGetter.setProperty(obj, propertyName, isReference, nothingAsNullForKotlin(value))) // as before: not an ASM object is not settable
                else -> r
            }
        }
        else -> when (val r = byReflection.mappingPolicy.first { it.setProperty(obj, null, null, propertyName, isReference, value) }) {
            Mapped.NotMine -> Mapped.Handled(Unit)
            else -> r
        }
    }

    override suspend fun setPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> = when (byReflection) {
        null -> when (asmSimple) {
            null -> Mapped.Handled(externalGetter.setPropertySuspend(obj, propertyName, isReference, nothingAsNullForKotlin(value)))
            else -> setProperty(obj, typeDef, property, propertyName, isReference, value)
        }
        else -> setProperty(obj, typeDef, property, propertyName, isReference, value)
    }

    // the ExternalGetter holds the links (as before S6)
    override fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Mapped<Any?> = Mapped.Handled(externalGetter.getLinkEnd(association, end, obj))
    override suspend fun getLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any): Mapped<Any?> = Mapped.Handled(externalGetter.getLinkEndSuspend(association, end, obj))
    // links are given to the ExternalGetter as Kotlin values: \$nothing is null (NK3, David 27 Dec 2026); a null link end reads as \$nothing
    override fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?): Mapped<Unit> = Mapped.Handled(externalGetter.setLinkEnd(association, end, obj, nothingAsNullForKotlin(value)))
    override suspend fun setLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?): Mapped<Unit> =
        Mapped.Handled(externalGetter.setLinkEndSuspend(association, end, obj, nothingAsNullForKotlin(value)))

    override fun objectGraphComplete(roots: List<Any>): Mapped<Unit> = asmSimple?.objectGraphCompleteMapped(roots) ?: Mapped.Handled(externalGetter.objectGraphComplete(roots))
}

/**
 * The policy of an accessor-mutator made with an [externalGetter] (as before S6):
 * the ExternalGetter, then reflection for method calls on Kotlin objects (the ExternalGetter handles every other request).
 */
fun ObjectMappingPolicy.Companion.ofExternalGetter(typesDomain: TypesDomain, externalGetter: ExternalGetter): ObjectMappingPolicy =
    ObjectMappingPolicy(listOf(ExternalGetterMapping(externalGetter), ReflectionMapping(typesDomain)))

/**
 * AsmStructures only (D9 default for the analysers, asm_builder and FormatterOverAsmSimple, R24): every structure created is an AsmStructure,
 * given the identity found with [crossReferenceDomain] (if any); std values are Kotlin values (R25).
 */
fun ObjectMappingPolicy.Companion.asmSimple(typesDomain: TypesDomain, crossReferenceDomain: CrossReferenceDomain?, locationMap: LocationMap): ObjectMappingPolicy =
    ObjectMappingPolicy(listOf(AsmSimpleMapping(typesDomain, crossReferenceDomain, locationMap)))

/**
 * Kotlin objects by reflection, with AsmStructures for types that have no class (D9 default for formatters over Kotlin objects,
 * completion, generators and m2m targets); [packageRules] as for [ReflectionMapping] (D3).
 */
fun ObjectMappingPolicy.Companion.reflection(typesDomain: TypesDomain, packageRules: List<Pair<String, String>> = emptyList()): ObjectMappingPolicy =
    ObjectMappingPolicy(listOf(ReflectionMapping(typesDomain, packageRules), AsmSimpleMapping(typesDomain)))

/**
 * Objects that are AsmStructures (D8, R23): their type by name, their stored property values, and new AsmStructures.
 * [create] always handles, so it is the last mapping asked to create a structure.
 */
const val REFERENCE_PROPERTY_REFERENCE = "reference"

const val REFERENCE_PROPERTY_VALUE = "value"
const val REFERENCE_PROPERTY_LOCATOR = "locator"

class AsmSimpleMapping(
    val typesDomain: TypesDomain,
    /**
     * if given, a created AsmStructure is given its identity (semanticQualifiedPath) as semantic analysis gives it (see [ScopedIdentities]):
     * its local identities are evaluated when it is constructed, its global identity when it is given a container
     */
    val crossReferenceDomain: CrossReferenceDomain? = null,
    val locationMap: LocationMap = LocationMapDefault()
) : ObjectMapping {

    // evaluates identifying expressions, over AsmStructures without identities
    private val _interpreter by lazy {
        ExpressionsInterpreterOverTypedObjectCombined(
            // its issues are not kept here: each evaluation gets its own (see ScopedIdentities)
            ObjectGraphAccessorMutatorByReflection(typesDomain, IssueHolder(LanguageProcessorPhase.INTERPRET), locationMap, ObjectMappingPolicy(listOf(AsmSimpleMapping(typesDomain, null, locationMap))))
        )
    }

    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> {
        val td = when (obj) {
            is AsmStructure -> typesDomain.findTypeByQualifiedNameOrNull(obj.qualifiedTypeName)
            // EP61: an enum literal carries its enum type
            is AsmEnumLiteral -> typesDomain.findTypeByQualifiedNameOrNull(obj.qualifiedTypeName)
            // a reference itself ('a.&b') is a std Reference of the type of the element it refers to (Any until resolved)
            is AsmReference -> {
                val refTo = obj.value?.qualifiedTypeName?.let { typesDomain.findTypeByQualifiedNameOrNull(it) }?.type() ?: StdLibDefault.AnyType
                return Mapped.Handled(StdLibDefault.Reference.type(listOf(refTo.asTypeArgument)))
            }
            // a kotlinx reference (e.g. held by a Kotlin object, EP27): a std Reference
            is Reference<*, *> -> {
                val refTo = (obj.resolved as? AsmStructure)?.qualifiedTypeName?.let { typesDomain.findTypeByQualifiedNameOrNull(it) }?.type() ?: StdLibDefault.AnyType
                return Mapped.Handled(StdLibDefault.Reference.type(listOf(refTo.asTypeArgument)))
            }
            else -> return Mapped.NotMine
        }
        return td?.let { Mapped.Handled(if (obj is AsmStructure) runtimeTypeOfStructure(it.type(), obj) else it.type()) } ?: Mapped.NotMine
    }

    /** the identities of the AsmStructures created by this mapping (only if a [crossReferenceDomain] is given) */
    private val _identities by lazy { crossReferenceDomain?.let { ScopedIdentities(typesDomain, it, _interpreter) } }

    override fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val obj = AsmStructureSimple(typeDef.qualifiedName)
        val objType = typeDef.type()
        val contained = mutableListOf<Any>()
        constructorArgs.forEach { (k, v) ->
            // a constructor argument for a reference property is stored as a reference (as setProperty does)
            val declared = objType.findAllResolvedPropertyOrNull(PropertyName(k))
            val isReference = declared?.isReference ?: false
            val value = when {
                // EP58, ID1: a reference to a structure follows the structure's identity, also one that it is given later
                isReference && v is AsmStructure -> generatedReferenceTo(typeDef.qualifiedName, k, v)
                isReference -> referenceValueFor(v, declared?.typeInstance) ?: v
                // DP33a: a tuple is stored as it is, its marked fields already hold references
                else -> v.also { contained.add(it) }
            }
            obj.setProperty(PropertyValueName(k), value)
        }
        val issues = mutableListOf<MappedIssue>()
        _identities?.let { ids ->
            ids.constructed(obj, issues)
            contained.forEach { ids.contained(obj, it, issues) }
        }
        return Mapped.Handled(obj, issues)
    }

    /** owner type and property name -> how the text of a reference generated for that property is computed from its target (I5) */
    private val _generatedReferenceText = mutableMapOf<Pair<QualifiedName, String>, Pair<(AsmStructure) -> List<String>?, Boolean>>()

    /**
     * I5 (David 15 Dec 2026): a reference to [target] generated for property [propertyName] of an object of type [ownerType] has as its text
     * the identifier its property is resolved by: the declared global identity of the target for a property that 'refers-to T' where T is looked up through the identity index (rule 9)
     * (no declared global identity: an error when the object graph is complete, I11), otherwise the absolute scope path of the target,
     * with the 'global-prefix' first when the references definition declares one (so it is looked up from the root scope).
     * A property with several 'refers-to' (a 'when') is by global identity only if all of them are.
     */
    private fun generatedReferenceTo(ownerType: QualifiedName, propertyName: String, target: AsmStructure): AsmReferenceSimple {
        val (pathOf, byGlobalIdentity) = _generatedReferenceText.getOrPut(Pair(ownerType, propertyName)) {
            val crd = crossReferenceDomain
            val exprs = crd?.referencesFor(typesDomain, ownerType)?.flatMap { it.candidates }?.filterIsInstance<ReferenceExpressionProperty>()
                ?.filter { re -> re.referringPropertyPath.parts.isEmpty() && (re.referringPropertyPath.start as? RootExpression)?.name == propertyName }
                ?: emptyList()
            when {
                null == crd -> Pair(AsmReferenceSimple.SCOPE_PATH, false)
                exprs.isNotEmpty() && exprs.all { re -> null == re.identifiedBy && re.refersToTypeDefinition.isNotEmpty() && re.refersToTypeDefinition.all { crd.isLookedUpByIdentityIndex(typesDomain, it.qualifiedName) } } -> Pair({ t: AsmStructure -> _identities?.declaredGlobalIdentityOf(t) }, true)
                else -> when (val prefix = exprs.firstNotNullOfOrNull { crd.globalPrefixFor(typesDomain, it) }) {
                    null -> Pair(AsmReferenceSimple.SCOPE_PATH, false)
                    else -> Pair({ t: AsmStructure -> AsmReferenceSimple.SCOPE_PATH(t)?.let { listOf(prefix) + it } }, false)
                }
            }
        }
        // I12: the locator says the kind; by names it is the absolute scope path (the '/' makes a 'global-prefix' unnecessary)
        val locatorOf: (AsmStructure) -> ReferenceLocator? = when {
            byGlobalIdentity -> { t -> pathOf(t)?.let { ReferenceLocator(ReferenceLocator.Kind.GLOBAL, true, it) } }
            else -> AsmReferenceSimple.SCOPE_LOCATOR
        }
        val ref = AsmReferenceSimple.toStructure(target, pathOf, locatorOf)
        if (byGlobalIdentity) _identities?.generatedByGlobalIdentity(ref)
        return ref
    }

    /**
     * DP12 (David 28 Dec 2026): this mapping implements every data and value type (as AsmStructures); a constructor parameter
     * without characteristics sets no property; unless an initialiser of the type or a supertype reads it (issue #84, W15), it is not used: a WARNING
     */
    override fun checkImplementation(typeDef: TypeDefinition): Mapped<Unit> {
        val constructors = when (typeDef) {
            is DataType -> typeDef.constructors
            is ValueType -> typeDef.constructors
            else -> return Mapped.NotMine
        }
        val E = net.akehurst.language.types.processor.TypesDefiningExpressions
        val order = E.initialiserOrder(typeDef)
        val readByInitialisers = order.flatMap { (_, d) -> d.initialiser?.let { E.parse(it) }?.let { E.sameObjectReads(it) } ?: emptySet() }.toSet()
        val issues = constructors.filter { null == it.execution && null == it.executionSuspend }.flatMap { c ->
            c.parameters.filter { null == it.property && it.name.value !in readByInitialisers }.map { p ->
                MappedIssue(
                    LanguageIssueKind.WARNING,
                    "Constructor parameter '${p.name.value}' of '${typeDef.name.value}' is not marked 'val' or 'var', so it sets no property, no initialiser reads it, and the type has no Kotlin class to use it",
                    definition = net.akehurst.language.types.processor.TypesIssues.TYP_034_UNUSED_CONSTRUCTOR_PARAMETER
                )
            }
        }
        return Mapped.Handled(Unit, issues.distinctBy { it.message })
    }

    override fun objectGraphComplete(roots: List<Any>): Mapped<Unit> {
        val issues = mutableListOf<MappedIssue>()
        _identities?.complete(roots, issues)
        return Mapped.Handled(Unit, issues)
    }

    override fun existingGraph(roots: List<Any>): Mapped<Unit> {
        _identities?.existingGraph(roots)
        return Mapped.Handled(Unit)
    }

    override fun containedIn(obj: Any, container: Any): Mapped<Unit> = when {
        obj !is AsmStructure || container !is AsmStructure -> Mapped.NotMine
        else -> {
            _identities?.containedIn(obj, container)
            Mapped.Handled(Unit)
        }
    }

    override fun identityOf(obj: Any): Mapped<TargetIdentity> = when {
        obj !is AsmStructure -> Mapped.NotMine
        else -> Mapped.Handled(_identities?.identityOf(obj) ?: TargetIdentity.None)
    }

    override fun identityAsIfAt(typeDef: TypeDefinition, constructorArgs: Map<String, Any>, container: Any?): Mapped<TargetIdentity> = when {
        // the structures this mapping makes: those of a type defined in its types domain
        typeDef !is StructuredType || (null != container && container !is AsmStructure) -> Mapped.NotMine
        typesDomain.findTypeByQualifiedNameOrNull(typeDef.qualifiedName) == null -> Mapped.NotMine
        else -> Mapped.Handled(_identities?.identityAsIfAt(typeDef.qualifiedName, constructorArgs, container as AsmStructure?) ?: TargetIdentity.None)
    }

    // TODO #84 a derived property of an AsmStructure is not computed (only stored values are read)
    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (obj) {
        is AsmStructure -> Mapped.Handled(storedValue(obj.getPropertyOrNull(PropertyValueName(propertyName)), property?.typeInstance ?: declaredTypeOf(obj, propertyName)))
        // a reference itself ('a.&b'), the properties of std Reference: its name parts and the element it refers to (\$nothing until resolved)
        is AsmReference -> when (propertyName) {
            REFERENCE_PROPERTY_REFERENCE -> Mapped.Handled(obj.reference)
            REFERENCE_PROPERTY_VALUE -> Mapped.Handled(obj.value ?: Unit)
            REFERENCE_PROPERTY_LOCATOR -> Mapped.Handled(obj.locator.asString())
            else -> Mapped.NotMine
        }

        else -> Mapped.NotMine
    }

    /**
     * EP27 (David 2026-12-01): the value stored in a single-valued reference property (declared type 'declared') when 'value' is assigned to it:
     * a copy of an assigned reference ('a.&b': the same name parts, and the referred element if resolved),
     * or, when declared with the referred type (not a name type such as String or List<String>), an unresolved reference with the parts of an assigned name
     * (String or List<String>); otherwise null (stored as it is)
     */
    private fun referenceValueFor(value: Any?, declared: TypeInstance?): AsmReference? = when {
        declared?.resolvedDefinitionOrNull is CollectionType -> null
        value is AsmReferenceSimple && value.pathFromValue && null != value.value -> AsmReferenceSimple.toStructure(value.value!!, value.pathOfTarget!!, value.locatorOfTarget ?: AsmReferenceSimple.SCOPE_LOCATOR)
        value is AsmReference -> AsmReferenceSimple(value.reference, value.value, value.written)
        RefValueKind.TARGET != refValueKind(declared) -> null
        value is String -> AsmReferenceSimple(value, null)
        value is List<*> && value.isNotEmpty() && value.all { it is String } -> @Suppress("UNCHECKED_CAST") (value as List<String>).let { AsmReferenceSimple(ReferenceKey(it), null, it) }
        value is AsmPrimitive && value.isStdString -> AsmReferenceSimple(value.value as String, null)
        else -> null
    }

    /** the declared type of property 'propertyName' of the type of 'obj' (when the caller does not give the property, e.g. through an ExternalGetter) */
    private fun declaredTypeOf(obj: AsmStructure, propertyName: String): TypeInstance? =
        typesDomain.findTypeByQualifiedNameOrNull(obj.qualifiedTypeName)?.type()?.findAllResolvedPropertyOrNull(PropertyName(propertyName))?.typeInstance

    /**
     * the value of a property, of its declared type 'declared' (EP26, David 2026-12-01): the value does not depend on whether a reference is resolved yet.
     * A reference property declared with a name type (String or a collection of String, e.g. the types derived from a grammar) gives the name as written;
     * one declared with the referred type (e.g. 'ref general: Type') gives the referred element, \$nothing until it is resolved.
     * With no declared type (property not found) a reference gives the referred element.
     */
    /** DP9.5, DP15 C4 (David 28 Dec 2026): the targets read from a ref Set or OrderedSet merge elements equal by agl '==' (the first is kept) */
    private fun ofDeclaredKind(targets: List<Any?>, declared: TypeInstance?): Any = when (declared?.qualifiedTypeName) {
        StdLibDefault.OrderedSet.qualifiedName -> targets.aglDistinct().toOrderedSet()
        StdLibDefault.Set.qualifiedName -> targets.aglDistinct().toCollection(LinkedHashSet())
        else -> targets
    }

    private fun storedValue(v: Any?, declared: TypeInstance?): Any? {
        val kind = refValueKind(declared)
        return when (v) {
            is AsmStructure -> v
            is AsmReference -> when (kind) {
                RefValueKind.NAME -> v.written
                else -> v.resolvedOrSelf()
            }

            is AsmList -> when {
                v is AsmListSeparated -> v.raw
                v.elements.any { it is AsmReference } -> when (kind) {
                    RefValueKind.NAME -> v.elements.map { el -> if (el is AsmReference) el.written else el.raw }
                    // DP7a, DP16a: an unresolved element reads as \$nothing (the interpreter fails the read after resolution unless the element type is nullable)
                    else -> ofDeclaredKind(v.elements.map { el -> if (el is AsmReference) (el.value ?: Unit) else el.raw }, declared)
                }
                // references not yet converted, declared with the referred type: each is unresolved, \$nothing (DP16a)
                RefValueKind.TARGET == kind && v.elements.isNotEmpty() && v.elements.all { it is AsmPrimitive && it.isStdString } -> when {
                    declared?.resolvedDefinition is CollectionType -> ofDeclaredKind(v.elements.map { Unit }, declared)
                    else -> Unit
                }

                else -> v.raw
            }

            // DP13a (David 28 Dec 2026): a ref Map holds references as its values; they read as their targets, an unresolved one as \$nothing
            is Map<*, *> -> when {
                RefValueKind.TARGET == kind && v.values.any { it is AsmReference } ->
                    v.entries.associateTo(LinkedHashMap()) { (k, e) -> Pair(k, if (e is AsmReference) (e.value ?: Unit) else e) }
                else -> v
            }

            // a reference not yet converted (the name as written), declared with the referred type: \$nothing until it is resolved
            is String -> when (kind) {
                RefValueKind.TARGET -> Unit
                else -> v
            }

            is List<*> -> when {
                RefValueKind.TARGET == kind && v.isNotEmpty() && v.all { it is String } -> when {
                    declared?.resolvedDefinition is CollectionType -> ofDeclaredKind(v.map { Unit }, declared)
                    else -> Unit
                }

                else -> v
            }

            is AsmPrimitive -> when {
                RefValueKind.TARGET == kind && v.isStdString -> Unit
                else -> v.raw
            }

            else -> v?.raw
        }
    }

    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> {
        // N2: 'Reference<T>() { locator := 'scope:/a/b' }' (the value notation of a reference) sets the locator of the reference
        if (obj is AsmReferenceSimple && REFERENCE_PROPERTY_LOCATOR == propertyName) {
            val text = (value as? AsmPrimitive)?.value as? String ?: value as? String
            return ReferenceLocator.parse(text ?: "").fold(
                onSuccess = { obj.setLocator(it); Mapped.Handled(Unit) },
                onFailure = { Mapped.Failed(it.message ?: "Invalid reference locator '$text'", it) }
            )
        }
        val target = when (obj) {
            is AsmStructure -> obj
            is AsmReference -> obj.value ?: return Mapped.Handled(Unit)
            else -> return Mapped.NotMine
        }
        val declared = property ?: target.qualifiedTypeName.let { typesDomain.findTypeByQualifiedNameOrNull(it) }?.type()?.findAllResolvedPropertyOrNull(PropertyName(propertyName))
        val isRef = isReference || true == declared?.isReference
        val refValue = if (isRef) referenceValueFor(value, declared?.typeInstance) else null
        val v = when {
            null != refValue -> refValue
            null == value -> Unit
            value is AsmValue -> value.raw
            else -> value
        }
        val v2 = when {
            // EP58, ID1: a reference to a structure follows the structure's identity, also one that it is given later
            isRef && v is AsmStructure -> generatedReferenceTo(target.qualifiedTypeName, propertyName, v)
            else -> v
        }
        target.setProperty(PropertyValueName(propertyName), v2)
        val issues = mutableListOf<MappedIssue>()
        if (isRef.not()) _identities?.contained(target, v2, issues)
        return Mapped.Handled(Unit, issues)
    }
}

/**
 * Kotlin objects by reflection (kotlinx-reflect, D3, D7).
 * Typing an object: the type whose implementation class it is an instance of (most specific), then its qualified class name
 * with the [packageRules] reversed (where Kotlin gives it: JVM, or a class registered with kotlinx-reflect), then its simple name;
 * if several types have that simple name the first is used, with a warning (D1).
 * Creating: a constructor execution, else the implementation class, or the class named '<namespace>.<name>' with the [packageRules] applied.
 * Properties: read and written by name.
 */
class ReflectionMapping(
    val typesDomain: TypesDomain,
    /** pairs of (types namespace, Kotlin package): the classes of the types in a namespace are in the package (D3) */
    val packageRules: List<Pair<String, String>> = emptyList()
) : ObjectMapping {

    /**
     * type found for objects of a class (only found ones are cached, a type may be added to the domain later).
     * Replaced, never changed, so it can be read while another thread adds to it (an entry may then be lost, and found again).
     */
    private var _typeByClass: Map<KClass<*>, TypeDefinition> = emptyMap()

    /** the Kotlin class name for the type named [qualifiedName] */
    fun className(qualifiedName: QualifiedName): String {
        val ns = qualifiedName.front.value
        val rule = packageRules.firstOrNull { it.first == ns }
        return rule?.let { "${it.second}.${qualifiedName.last.value}" } ?: qualifiedName.value
    }

    /** the qualified type name for the Kotlin class named [className] */
    fun typeName(className: String): String {
        val pkg = className.substringBeforeLast('.', "")
        val rule = packageRules.firstOrNull { it.second == pkg }
        return rule?.let { "${it.first}.${className.substringAfterLast('.')}" } ?: className
    }

    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> {
        if (obj is AsmStructure || obj is AsmReference) return Mapped.NotMine
        _typeByClass[obj::class]?.let { return Mapped.Handled(it.type()) }
        val warnings = mutableListOf<MappedIssue>()
        val td = typeForByClass(obj, warnings)?.also { _typeByClass = _typeByClass + Pair(obj::class, it) }
        return td?.let { Mapped.Handled(it.type(), warnings) } ?: Mapped.NotMine
    }

    // match by declared implementation class first, as simple names can be the same in different namespaces
    private fun typeForByClass(obj: Any, warnings: MutableList<MappedIssue>): TypeDefinition? =
        mostSpecificTypeByImplementation(obj)
            ?: typeByQualifiedClassName(obj)
            ?: typeBySimpleName(obj, warnings)

    /**
     * Finds a type whose 'implementation' class the object is an instance of
     * (e.g. obj is FileHandleJVM, type 'FileHandle' has implementation = FileHandle::class).
     * If several match, prefer the most specific (one that no other match conforms to).
     */
    private fun mostSpecificTypeByImplementation(obj: Any): TypeDefinition? {
        // std.Any has implementation kotlin.Any, which matches every object, so it is not a useful candidate
        val candidates = typesDomain.allDefinitions.filter { it.implementation != Any::class && it.implementation?.isInstance(obj) == true }
        return candidates.firstOrNull { c -> candidates.none { o -> o !== c && o.conformsTo(c) } }
            ?: candidates.firstOrNull()
    }

    // KClass.qualifiedName is not available on JS (D1): kotlinx-reflect gives it on JVM, and for registered classes elsewhere
    private fun typeByQualifiedClassName(obj: Any): TypeDefinition? {
        val cn = runCatching { obj::class.reflect().qualifiedName }.getOrNull() ?: return null
        return typesDomain.findTypeByQualifiedNameOrNull(QualifiedName(typeName(cn)))
    }

    private fun typeBySimpleName(obj: Any, warnings: MutableList<MappedIssue>): TypeDefinition? {
        val sn = obj::class.simpleName ?: return null
        val all = typesDomain.allDefinitions.filter { it.name == SimpleName(sn) }
        if (all.size > 1) {
            warnings.add(MappedIssue.warning("Type of an object of class '$sn' is found by its simple name, which several types have (${all.joinToString { it.qualifiedName.value }}), using '${all.first().qualifiedName.value}'"))
        }
        return all.firstOrNull()
    }

    /**
     * A constructor execution (as the builder binding mapping, for an ExternalGetterByReflection used on its own),
     * else the class, given the arguments in the order of the declared constructor whose parameters they name (R16),
     * otherwise in the order given.
     */
    override fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> = createWith(typeDef, constructorArgs) { con ->
        when {
            null != con.execution -> Mapped.Handled(con.execution!!.invoke(orderedConstructorArgs(con, constructorArgs)))
            null != con.executionSuspend ->
                Mapped.Failed("Constructor of '${typeDef.qualifiedName.value}' has only a suspend binding, it cannot be used by a non-suspending call.")
            else -> null
        }
    }

    override suspend fun createSuspend(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs)
        nothingInConstructorArgs(typeDef, con, constructorArgs)?.let { return it }
        val execSuspend = con?.executionSuspend
        return when {
            null != execSuspend -> Mapped.Handled(execSuspend.invoke(orderedConstructorArgs(con, constructorArgs)))
            else -> create(typeDef, constructorArgs)
        }
    }

    private inline fun createWith(typeDef: TypeDefinition, constructorArgs: Map<String, Any>, execution: (ConstructorDefinition) -> Mapped<Any?>?): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs)
        nothingInConstructorArgs(typeDef, con, constructorArgs)?.let { return it }
        con?.let { execution(it) }?.let { return it }
        val args = orderedConstructorArgs(con, constructorArgs)
        return when (typeDef) {
            is DataType -> classOrNull(typeDef)?.let { cls -> construct(typeDef, { cls }, *args.toTypedArray()) }
                ?: Mapped.NotMine

            is ValueType -> construct(typeDef, { typeDef.implementation ?: KotlinxReflect.classForName(className(typeDef.qualifiedName)) }, args.first())

            else -> error("Unsupported subtype of StructuredType: '${typeDef::class.simpleName}'")
        }
    }

    private fun classOrNull(typeDef: TypeDefinition): KClass<*>? =
        typeDef.implementation ?: runCatching { KotlinxReflect.classForName(className(typeDef.qualifiedName)) }.getOrNull()

    /**
     * W12 (DP6b, David 28 Dec 2026): a type with a Kotlin class is implemented by it; each method it declares (without an execution
     * given with the types builder) must have a function of that name in the class whose parameters are exactly the declared ones.
     * Where the platform cannot tell the functions of a class (a class not registered with kotlinx-reflect outside the JVM), nothing is checked.
     */
    override fun checkImplementation(typeDef: TypeDefinition): Mapped<Unit> {
        if (typeDef !is StructuredType) return Mapped.NotMine
        val cls = classOrNull(typeDef) ?: return Mapped.NotMine
        val issues = typeDef.method.filter { null == it.execution && null == it.executionSuspend }.mapNotNull { m ->
            val candidates = kotlinFunctionParameterClasses(cls, m.name.value) ?: return@mapNotNull null
            val declared = m.parameters.map { kotlinClassOf(it.typeInstance) }
            val sig = m.parameters.joinToString { "${it.name.value}: ${it.typeInstance.signature(typeDef.namespace, 0)}" }
            val fits = candidates.any { c -> c.size == declared.size && c.zip(declared).all { (k, d) -> null == k || null == d || k == d } }
            when {
                fits -> null
                candidates.isEmpty() -> MappedIssue.error(
                    "Method '${m.name.value}($sig)' of '${typeDef.name.value}' has no function '${m.name.value}' in its Kotlin class '${cls.simpleName}'"
                ).copy(definition = net.akehurst.language.types.processor.TypesIssues.TYP_035_METHOD_NOT_IMPLEMENTED)
                else -> MappedIssue.error(
                    "Method '${m.name.value}($sig)' of '${typeDef.name.value}': no function '${m.name.value}' of its Kotlin class '${cls.simpleName}' has exactly these parameters"
                ).copy(definition = net.akehurst.language.types.processor.TypesIssues.TYP_035_METHOD_NOT_IMPLEMENTED)
            }
        }
        return Mapped.Handled(Unit, issues)
    }

    /** the Kotlin class a value of declared type [t] has, null if it is not one known class (then it is not compared) */
    private fun kotlinClassOf(t: TypeInstance): KClass<*>? {
        val d = t.resolvedDefinitionOrNull ?: return null
        return when (d) {
            StdLibDefault.String.resolvedDefinition -> String::class
            StdLibDefault.Integer.resolvedDefinition -> Long::class
            StdLibDefault.Real.resolvedDefinition -> Double::class
            StdLibDefault.Boolean.resolvedDefinition -> Boolean::class
            StdLibDefault.List -> List::class
            StdLibDefault.Set -> Set::class
            StdLibDefault.Map -> Map::class
            StdLibDefault.Collection -> Collection::class
            is StructuredType -> classOrNull(d)
            else -> null
        }
    }

    /** a failure to construct (e.g. arguments that do not fit the constructor) is a failed answer, reported by the accessor-mutator (EH, A1) */
    private fun construct(typeDef: TypeDefinition, cls: () -> KClass<*>, vararg constructorArgs: Any?): Mapped<Any?> = try {
        Mapped.Handled(cls().reflect().construct(*constructorArgs))
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Mapped.Failed("Unable to construct ${typeDef.name} from ${constructorArgs.toList()} due to ${t.message ?: "Unknown"}", t)
    }

    /**
     * The value of property [propertyName] of the Kotlin object [obj].
     * Not handled if the object has no property of that name: the accessor-mutator then reports a type error, without data (EP14, UP1).
     * A property whose getter throws is a failed answer, with the exception as data (BT2, UP2).
     */
    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (obj) {
        is Unit -> Mapped.Handled(null)
        is AsmStructure, is AsmReference -> Mapped.NotMine
        else -> try {
            Mapped.Handled(obj.reflect().getProperty(propertyName))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // kotlinx reflection reports an unknown name with the same exception class a getter may throw, so the name is checked
            when {
                obj.reflect().allPropertyNames.contains(propertyName) -> Mapped.Failed(readingPropertyFailedMessage(obj, propertyName, t), t)
                else -> Mapped.NotMine
            }
        }
    }

    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> = when (obj) {
        is Unit -> Mapped.Handled(Unit) // do nothing
        is AsmStructure, is AsmReference -> Mapped.NotMine
        else -> {
            val failed = property?.let { p -> nothingNotAllowed(p.typeInstance, value) { "Property '$propertyName' of '${typeDef?.qualifiedName?.value ?: ""}'" } }
            if (null != failed) {
                failed
            } else {
                // a 'ref' property set by reflection is given as its Kotlin class holds it (kotlinHoldsReference);
                // \$nothing is set as null (NK1, David 27 Dec 2026), also inside collections
                val v = nothingAsNullForKotlin(property?.let { refBoundValue(it.typeInstance, isReference || it.isReference, it.kotlinHoldsReference, value) } ?: value)
                val reflect = obj.reflect()
                val set = runCatching { reflect.setProperty(propertyName, v) }.isSuccess
                        || setContentOfCollection(reflect, propertyName, v)
                if (set) Mapped.Handled(Unit) else Mapped.Failed("Could not set property $propertyName to $value")
            }
        }
    }

    /**
     * A property that cannot be set (e.g. 'val x = mutableListOf()') but holds a mutable collection or map
     * is given the value by replacing its content: cleared, then the elements (or entries) of [value] added.
     * A map is also given the pairs of a collection of pairs (a map is a set of pairs).
     * A collection that already holds the elements of [value] (the same objects, in order) is left as it is.
     * False if the property does not hold a mutable collection or map that fits [value]
     * (on JVM every java.util collection 'is' a MutableCollection, an unmodifiable one throws when changed: also false).
     */
    @Suppress("UNCHECKED_CAST")
    private fun setContentOfCollection(reflect: ObjectReflection<Any>, propertyName: String, value: Any?): Boolean = runCatching {
        val existing = reflect.getProperty(propertyName)
        when {
            // already holds these elements (the same objects, in the same order), e.g. a derived list the elements add themselves to: nothing to change
            existing is Collection<*> && value is Iterable<*> && existing.toList().let { ex -> val v = value.toList(); ex.size == v.size && ex.indices.all { ex[it] === v[it] } } -> true

            existing is MutableCollection<*> && value is Iterable<*> -> {
                val elements = value.toList() // before clearing, in case value is the existing collection
                (existing as MutableCollection<Any?>).clear()
                existing.addAll(elements)
                true
            }

            existing is MutableMap<*, *> && value is Map<*, *> -> {
                val entries = value.toMap()
                (existing as MutableMap<Any?, Any?>).clear()
                existing.putAll(entries)
                true
            }

            existing is MutableMap<*, *> && value is Iterable<*> && value.all { it is Pair<*, *> } -> {
                val entries = (value as Iterable<Pair<Any?, Any?>>).toList()
                (existing as MutableMap<Any?, Any?>).clear()
                existing.putAll(entries)
                true
            }

            else -> false
        }
    }.getOrElse { false }

    /**
     * A method of a Kotlin object, by name; not handled if the object has no member function of that name.
     * A non-suspending call of a suspend function is handled with an issue and \$nothing (D11).
     */
    override fun callMethod(obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>): Mapped<Any?> {
        val fns = memberFunctions(obj, methodName) ?: return Mapped.NotMine
        return when {
            fns.all { it.isSuspend() } ->
                Mapped.Failed("Method '$methodName' of '${obj::class.simpleName}' is a suspend function, it cannot be used by a non-suspending call.")
            else -> Mapped.Handled(obj.reflect().call(methodName, *args.toTypedArray()))
        }
    }

    override suspend fun callMethodSuspend(obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>): Mapped<Any?> {
        val fns = memberFunctions(obj, methodName) ?: return Mapped.NotMine
        return when {
            fns.any { it.isSuspend() } -> Mapped.Handled(obj.reflect().callSuspend(methodName, *args.toTypedArray()))
            else -> Mapped.Handled(obj.reflect().call(methodName, *args.toTypedArray()))
        }
    }

    /** the member functions of [obj] named [methodName], null if none (or [obj] is an AsmStructure) */
    private fun memberFunctions(obj: Any, methodName: String): List<KFunction<*>>? {
        if (obj is AsmStructure || obj is AsmReference) return null
        return obj.reflect().kclass.reflect().allMemberFunctions.filter { it.name == methodName }.ifEmpty { null }
    }
}


/**
 * The identities (semanticQualifiedPath) of AsmStructures created outside semantic analysis, e.g. by an m2m transform (ID1, David 15 Dec 2026).
 * There is one identity, the same as semantic analysis gives (ScopeCreator):
 * - the local identity: when a structure is constructed, every 'identify' that can apply to its type is evaluated (the scope it will be in is not known yet);
 *   if its type has 'identify' declarations and none gives a value, that is an error
 * - the global identity: the local identities of the scope-owning structures that contain it (outermost first), then its own local identity
 *   for the scope it is in (the 'identify' for the type of the innermost scope owner, or a top-level one);
 *   containers whose type defines no scope are skipped; a structure with no container is in the root scope.
 * The global identity is set when a structure is constructed (as if in the root scope) and again when it is given a container (a composite property),
 * and passed down to the structures it contains. [complete] sets them all again from the roots and reports structures with the same identity.
 */
internal class ScopedIdentities(
    val typesDomain: TypesDomain,
    val crossReferenceDomain: CrossReferenceDomain,
    val interpreter: ExpressionsInterpreterOverTypedObjectCombined
) {
    /**
     * the result of [evaluate] with an interpreter that has issues of its own (A1): its errors and warnings are added to [report]
     * unless [keep] is false for the result (an 'identify' that does not apply gives no value, and its issues are not wanted);
     * with no [report] (an identity computed later, e.g. the text of a generated reference) they are not kept
     */
    private fun <T> evaluating(report: MutableList<MappedIssue>?, keep: (T) -> Boolean = { true }, evaluate: (ExpressionsInterpreterOverTypedObjectCombined) -> T): T {
        val holder = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val result = evaluate(interpreter.withIssues(holder))
        if (null != report && keep(result)) holder.forEach { report.add(MappedIssue(it.kind, it.message, it.data)) }
        return result
    }

    private class Local(val values: Map<String, Any>)

    /** the local identities of each structure, by the text of the 'identify' declaration */
    private val _local = mutableMapOf<AsmStructure, Local>()

    /** the container of each structure given one */
    private val _container = mutableMapOf<AsmStructure, AsmStructure>()

    /** names of anonymous scopes (unnamed scope owners), as ScopeCreator: '\$anonymous' and a number counted in the enclosing scope */
    private val _anonymousName = mutableMapOf<AsmStructure, String>()
    private val _anonymousCount = mutableMapOf<List<String>, Int>()

    /** structures whose identity is declared ('globally-identify'), not deduced */
    private val _declared = mutableSetOf<AsmStructure>()

    private fun keyOf(identifiable: Identifiable): String = identifiable.identifiedByAlternatives.joinToString(separator = " | ") { it.asString() }

    /** references generated by global identity (I5), checked when the graph is complete */
    private val _generatedByGlobalIdentity = mutableListOf<AsmReferenceSimple>()

    /** [ref] is a generated reference whose text is the declared global identity of its target */
    fun generatedByGlobalIdentity(ref: AsmReferenceSimple) {
        _generatedByGlobalIdentity.add(ref)
    }

    /**
     * the declared global identity ('globally-identify') of [el], null if it has none: the one last evaluated if it had a value,
     * else evaluated now (e.g. a structure of a parsed sentence)
     */
    fun declaredGlobalIdentityOf(el: AsmStructure): List<String>? {
        val gid = crossReferenceDomain.globalIdentifyingExpressionFor(typesDomain, el.qualifiedTypeName).singleOrNull ?: return null
        return when {
            el in _declared -> el.semanticQualifiedPath
            else -> evaluating(null) { SemanticAnalyserSimple.globalIdentityOf(it, gid, el).getOrNull() }
        }
    }

    /** [obj] is constructed: its local identities, and its global identity as if in the root scope */
    fun constructed(obj: AsmStructure, report: MutableList<MappedIssue>) {
        val identifiables = crossReferenceDomain.allIdentifiablesFor(typesDomain, obj.qualifiedTypeName)
        val values = localIdentitiesOf(obj, report, identifiables)
        _local[obj] = Local(values)
        if (identifiables.isNotEmpty() && values.isEmpty()) {
            report.add(MappedIssue.error("'${obj.qualifiedTypeName.value}' has no identity after construction: none of its identifying expressions (${identifiables.joinToString { keyOf(it) }}) has a value."))
        }
        updateFrom(obj, report)
    }

    /**
     * the value of each 'identify' that can apply to [obj] (by the text of its declaration).
     * An 'identify' for another scope often has no value for the structure (e.g. a property it does not have): no issues for one without a value.
     */
    private fun localIdentitiesOf(
        obj: AsmStructure,
        report: MutableList<MappedIssue>?,
        identifiables: List<Identifiable> = crossReferenceDomain.allIdentifiablesFor(typesDomain, obj.qualifiedTypeName)
    ): Map<String, Any> {
        return identifiables.mapNotNull { id ->
            val v = evaluating(report, { it != null }) { SemanticAnalyserSimple.identifyingValueOfIdentifiable(it, id, obj) }
            v?.let { Pair(keyOf(id), it) }
        }.toMap()
    }

    /** [value] (a structure, or a collection or map of them) is set in a composite property of [container] */
    fun contained(container: AsmStructure, value: Any?, report: MutableList<MappedIssue>) {
        structuresIn(value).forEach { el ->
            _container[el] = container
            updateFrom(el, report)
        }
    }

    /** the structures reached from [roots] are complete: their identities are set again from the roots, and duplicates are reported */
    fun complete(roots: List<Any>, report: MutableList<MappedIssue>) {
        _anonymousName.clear()
        _anonymousCount.clear()
        val seen = mutableMapOf<List<String>, MutableList<AsmStructure>>()
        roots.filterIsInstance<AsmStructure>().forEach { root ->
            _container.remove(root)
            walk(root, report) { el -> el.semanticQualifiedPath?.let { seen.getOrPut(it) { mutableListOf() }.add(el) } }
        }
        // 'globally-identify': an ambiguous declaration is reported once the graph is complete. No value is not an error (I11, David 15 Dec 2026,
        // replaces GI5): the object keeps its deduced identity, or none; it is an error only where a global identity is needed
        visitedAll(roots).forEach { el ->
            val match = crossReferenceDomain.globalIdentifyingExpressionFor(typesDomain, el.qualifiedTypeName)
            if (match.isAmbiguous) report.add(
                MappedIssue.error("The global identity of '${el.qualifiedTypeName.value}' is ambiguous, more than one 'globally-identify' applies: ${match.candidates.joinToString { "'${it.asString()}'" }}")
            )
        }
        // I11: a global identity is needed for the target of a reference generated by global identity (I5)
        _generatedByGlobalIdentity.forEach { ref ->
            val t = ref.resolved
            if (null != t && null == declaredGlobalIdentityOf(t)) report.add(
                MappedIssue.error("'${t.qualifiedTypeName.value}' has no global identity ('globally-identify'), but a reference to it is looked up by global identity.")
            )
        }
        // duplicates: deduced identities of conforming types (as duplicate definitions in a scope), and a declared identity that is any other identity (GI6)
        seen.forEach { (path, els) ->
            els.forEachIndexed { i, el ->
                val earlier = els.subList(0, i).firstOrNull { other -> el in _declared || other in _declared || conforms(other, el) || conforms(el, other) }
                if (null != earlier) report.add(MappedIssue.error("'${el.qualifiedTypeName.value}' has the same identity ${path.joinToString(prefix = "[", postfix = "]")} as another '${earlier.qualifiedTypeName.value}'."))
            }
        }
    }

    private fun visitedAll(roots: List<Any>): List<AsmStructure> {
        val visited = linkedSetOf<AsmStructure>()
        fun visit(el: AsmStructure) {
            if (visited.add(el)) el.children.filterIsInstance<AsmStructure>().forEach { visit(it) }
        }
        roots.filterIsInstance<AsmStructure>().forEach { visit(it) }
        return visited.toList()
    }

    private fun walk(el: AsmStructure, report: MutableList<MappedIssue>, visited: MutableSet<AsmStructure> = mutableSetOf(), visit: (AsmStructure) -> Unit) {
        if (visited.add(el).not()) return
        updateOne(el, report)
        visit(el)
        el.children.filterIsInstance<AsmStructure>().forEach { ch ->
            _container[ch] = el
            walk(ch, report, visited, visit)
        }
    }

    private fun conforms(a: AsmStructure, b: AsmStructure): Boolean {
        val ta = typesDomain.findTypeByQualifiedNameOrNull(a.qualifiedTypeName) ?: return a.qualifiedTypeName == b.qualifiedTypeName
        val tb = typesDomain.findTypeByQualifiedNameOrNull(b.qualifiedTypeName) ?: return a.qualifiedTypeName == b.qualifiedTypeName
        return ta.conformsTo(tb)
    }

    private fun structuresIn(value: Any?): List<AsmStructure> = when (value) {
        is AsmStructure -> listOf(value)
        is Collection<*> -> value.filterIsInstance<AsmStructure>()
        is Map<*, *> -> value.values.filterIsInstance<AsmStructure>()
        else -> emptyList()
    }

    /** sets the global identity of [el], then of the structures it contains */
    private fun updateFrom(el: AsmStructure, report: MutableList<MappedIssue>, visited: MutableSet<AsmStructure> = mutableSetOf()) {
        if (visited.add(el).not()) return
        updateOne(el, report)
        el.children.filterIsInstance<AsmStructure>().forEach { ch ->
            _container[ch] = el
            updateFrom(ch, report, visited)
        }
    }

    private fun updateOne(el: AsmStructure, report: MutableList<MappedIssue>) {
        // the innermost container whose type defines a scope owns the scope 'el' is in, none: the root scope
        var owner = _container[el]
        while (null != owner && crossReferenceDomain.isScopeDefinedFor(typesDomain, owner.qualifiedTypeName).not()) owner = _container[owner]
        val scopePath: List<String> = when {
            null == owner -> emptyList()
            null != owner.semanticScopePath -> owner.semanticScopePath!!
            // the outermost structure owns the root scope (as the root element of a sentence)
            null == _container[owner] -> emptyList()
            // an unnamed scope owner: an anonymous scope of its own
            else -> {
                val outer = scopePathOf(owner)
                val anon = _anonymousName.getOrPut(owner) {
                    val n = _anonymousCount.getOrElse(outer) { 0 }
                    _anonymousCount[outer] = n + 1
                    "${ScopeCreator.ANONYMOUS_SCOPE_PREFIX}$n"
                }
                outer + anon
            }
        }
        val scopeType = owner?.qualifiedTypeName ?: CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME
        val match = crossReferenceDomain.identifyingExpressionFor(typesDomain, scopeType, el.qualifiedTypeName).singleOrNull
        // a structure not constructed here (e.g. from a parsed sentence, given to the transform) is complete: its local identities are evaluated when first needed
        val local = match?.let { _local.getOrPut(el) { Local(localIdentitiesOf(el, report)) }.values[keyOf(it)] }
        val inScope = match?.let { evaluating(report) { SemanticAnalyserSimple.inScopePathFor(it, crossReferenceDomain, scopeType, el) } } ?: emptyList()
        val deduced = when (local) {
            is String -> scopePath + inScope + local
            is List<*> -> scopePath + inScope + local.map { it as String }
            else -> null
        }
        // the deduced identity is where the structure is found by name (its scope path), as ScopeCreator
        el.semanticScopePath = deduced
        // 'globally-identify' (GI1, GI7): a declared identity replaces the deduced one as the identity, it is evaluated as soon as the structure is
        // constructed or contained (it often needs the containment), no value yet: the deduced identity, the error is given by 'complete'
        val gid = crossReferenceDomain.globalIdentifyingExpressionFor(typesDomain, el.qualifiedTypeName).singleOrNull
        val declared = gid?.let { g ->
            evaluating(report, { it != null }) { SemanticAnalyserSimple.globalIdentityOf(it, g, el).getOrNull() }
        }
        if (null != declared) _declared.add(el) else _declared.remove(el)
        el.semanticQualifiedPath = declared ?: deduced
    }

    // --- #93: identities for finding an existing partner (Part III, "Finding the partner by a references identity") ---

    /** the structures reached from [roots] are an existing graph: their containers are recorded (nothing else is changed or reported) */
    fun existingGraph(roots: List<Any>) {
        val visited = mutableSetOf<AsmStructure>()
        fun visit(el: AsmStructure) {
            if (visited.add(el).not()) return
            el.children.filterIsInstance<AsmStructure>().forEach { ch ->
                if (null == _container[ch]) _container[ch] = el
                visit(ch)
            }
        }
        roots.filterIsInstance<AsmStructure>().forEach { visit(it) }
    }

    /** [el] is held by [container] through a composite association end (a link, not one of [container]'s children) */
    fun containedIn(el: AsmStructure, container: AsmStructure) {
        if (null == _container[el]) _container[el] = container
    }

    /** the identity of the existing structure [el] at the place it is in */
    fun identityOf(el: AsmStructure): TargetIdentity = identityAt(el, _container[el], null)

    /**
     * the identity a structure of type [typeName] made with [constructorArgs] would have if contained in [container] (null: the root scope).
     * A structure is made for it here, but it is not recorded anywhere and nothing refers to it, so making it changes nothing.
     */
    fun identityAsIfAt(typeName: QualifiedName, constructorArgs: Map<String, Any>, container: AsmStructure?): TargetIdentity {
        val candidate = AsmStructureSimple(typeName)
        constructorArgs.forEach { (k, v) -> candidate.setProperty(PropertyValueName(k), v) }
        val identifiables = crossReferenceDomain.allIdentifiablesFor(typesDomain, typeName)
        val local = localIdentitiesOf(candidate, null, identifiables)
        return identityAt(candidate, container, local)
    }

    /**
     * the identity of [el] when in [container]: a declared identity ('globally-identify') if its type has one, else the anchor (nearest enclosing unnamed
     * scope owner, or the root) and the names from there; [candidateLocal] are the local identities of a structure that is not recorded
     */
    private fun identityAt(el: AsmStructure, container: AsmStructure?, candidateLocal: Map<String, Any>?, declaredFirst: Boolean = true): TargetIdentity {
        val gid = if (declaredFirst) crossReferenceDomain.globalIdentifyingExpressionFor(typesDomain, el.qualifiedTypeName).singleOrNull else null
        if (null != gid) {
            // a declared identity is unique in the whole model; one that reads the container is computed only for a contained structure (A4)
            val declared = when {
                null == candidateLocal -> declaredGlobalIdentityOf(el)
                else -> evaluating(null) { SemanticAnalyserSimple.globalIdentityOf(it, gid, el).getOrNull() }
            }
            return declared?.let { TargetIdentity.Known(true, null, it) }
                ?: TargetIdentity.NotKnown("the global identity ('globally-identify') of '${el.qualifiedTypeName.value}' has no value here")
        }
        val identifiables = crossReferenceDomain.allIdentifiablesFor(typesDomain, el.qualifiedTypeName)
        if (identifiables.isEmpty()) return TargetIdentity.None
        val owner = scopeOwnerFrom(container)
        val scopeType = owner?.qualifiedTypeName ?: CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME
        val match = crossReferenceDomain.identifyingExpressionFor(typesDomain, scopeType, el.qualifiedTypeName).singleOrNull ?: return TargetIdentity.None
        val localValues = candidateLocal ?: _local.getOrPut(el) { Local(localIdentitiesOf(el, null)) }.values
        val localNames = when (val local = localValues[keyOf(match)]) {
            is String -> listOf(local)
            is List<*> -> local.map { it as String }
            // an existing structure with no value has no identity in this scope; a candidate's is not known (it must have one after construction)
            else -> return if (null == candidateLocal) TargetIdentity.None else TargetIdentity.NotKnown("'${el.qualifiedTypeName.value}' has no identity after construction")
        }
        val inScope = evaluating(null) { SemanticAnalyserSimple.inScopePathFor(it, crossReferenceDomain, scopeType, el) }
        return when (val ownerId = anchorAndNamesOf(owner)) {
            null -> TargetIdentity.NotKnown("the scope owner of '${el.qualifiedTypeName.value}' has no identity")
            else -> TargetIdentity.Known(false, ownerId.first, ownerId.second + (inScope ?: emptyList()) + localNames)
        }
    }

    /** the innermost structure from [start] up (itself included) whose type defines a scope, null if none (the root scope) */
    private fun scopeOwnerFrom(start: AsmStructure?): AsmStructure? {
        var owner = start
        while (null != owner && crossReferenceDomain.isScopeDefinedFor(typesDomain, owner.qualifiedTypeName).not()) owner = _container[owner]
        return owner
    }

    /**
     * the anchor and names of the scope that [owner] owns: none and no names for the root scope (no owner, or an outermost owner, as a sentence root);
     * an unnamed owner is the anchor itself; a named one adds its local name to the anchor and names of its own scope; null if not known
     */
    private fun anchorAndNamesOf(owner: AsmStructure?): Pair<AsmStructure?, List<String>>? {
        if (null == owner || null == _container[owner]) return Pair(null, emptyList())
        // the names of a scope are the deduced identity of its owner (its semanticScopePath), also when the owner has a declared identity
        return when (val id = identityAt(owner, _container[owner], null, declaredFirst = false)) {
            is TargetIdentity.Known -> Pair(id.anchor as AsmStructure?, id.names)

            TargetIdentity.None -> Pair(owner, emptyList())
            is TargetIdentity.NotKnown -> null
        }
    }

    /** the path of the scope that [el] is in, as for its global identity, without its own name */
    private fun scopePathOf(el: AsmStructure): List<String> {
        var owner = _container[el]
        while (null != owner && crossReferenceDomain.isScopeDefinedFor(typesDomain, owner.qualifiedTypeName).not()) owner = _container[owner]
        return when {
            null == owner -> emptyList()
            else -> owner.semanticScopePath ?: if (null == _container[owner]) emptyList() else scopePathOf(owner) + (_anonymousName[owner] ?: "")
        }
    }
}
