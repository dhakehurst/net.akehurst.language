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

import net.akehurst.language.asm.api.AsmEnumLiteral
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.Bag
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.kotlinx.collections.toOrderedSet
import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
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
import net.akehurst.language.objectgraph.api.ObjectMapping
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.AssociationEnd
import net.akehurst.language.types.api.TypesAssociation
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.MethodDefinitionResolved
import net.akehurst.language.types.api.PropertyDeclaration
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeArgumentNamedSimple
import kotlin.reflect.KMutableProperty1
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
 * [constructorArgs] in the order of the parameters of [constructor], or as given if it is null;
 * a nothing value arrives as Unit (see nothing()), a nullable parameter is given null for it
 */
internal fun orderedConstructorArgs(constructor: ConstructorDefinition?, constructorArgs: Map<String, Any>): List<Any?> = when (constructor) {
    null -> constructorArgs.values.toList()
    else -> constructor.parameters.map { p ->
        val arg = constructorArgs[p.name.value]!!
        if (Unit == arg && p.typeInstance.isNullable) null else arg
    }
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
    private val typeOfQualifiedNameOrNull: (qualifiedName: QualifiedName) -> TypeInstance?
) : ObjectMapping {
    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> = when (obj) {
        is AsmStructure -> typeOfQualifiedNameOrNull(obj.qualifiedTypeName)?.let { Mapped.Handled(it) } ?: Mapped.NotMine
        else -> Mapped.NotMine
    }
}

/**
 * The bindings given with the types builder (stored on the declarations): constructor executions,
 * property accessors and mutators, and untyped method executions.
 * A property with an accessor is handled even if the accessor gives null (the value is then not set).
 * A suspending call uses the suspend binding, else the sync one; a sync call with only a suspend binding
 * is handled with [nothingWithError] (an issue, and \$nothing as value) (D11).
 * A property binding applies only to Kotlin objects (D8): for an AsmStructure (or AsmReference) the next mapping is asked,
 * which reads or writes its stored value.
 */
class BuilderBindingMapping(
    private val nothingWithError: (message: String) -> Any?
) : ObjectMapping {

    private fun isAsm(obj: Any) = obj is AsmStructure || obj is AsmReference

    private fun suspendOnly(what: String, owner: String) =
        nothingWithError("$what of '$owner' has only a suspend binding, it cannot be used by a non-suspending call, using value \$nothing.")

    override fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs) ?: return Mapped.NotMine
        return when {
            null != con.execution -> Mapped.Handled(con.execution!!.invoke(orderedConstructorArgs(con, constructorArgs)))
            null != con.executionSuspend -> Mapped.Handled(suspendOnly("Constructor", typeDef.qualifiedName.value))
            else -> Mapped.NotMine
        }
    }

    override suspend fun createSuspend(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs) ?: return Mapped.NotMine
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
            null != decl.executionSuspend || null != decl.executionTypedSuspend -> Mapped.Handled(suspendOnly("Method '$methodName'", typeDef?.qualifiedName?.value ?: ""))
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
            null != decl.accessorSuspend -> Mapped.Handled(suspendOnly("Property '$propertyName'", typeDef?.qualifiedName?.value ?: ""))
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
        return when {
            isNothing(value) && hasMutator(decl) -> Mapped.Handled(Unit) // \$nothing = not set: the property keeps its default
            setByKProperty(obj, decl, boundValue(property, isReference, value)) -> Mapped.Handled(Unit)
            null != decl.mutator -> {
                decl.mutator!!.invoke(obj, boundValue(property, isReference, value))
                Mapped.Handled(Unit)
            }
            null != decl.mutatorSuspend -> {
                nothingWithError("Property '$propertyName' of '${typeDef?.qualifiedName?.value ?: ""}' has only a suspend binding, it cannot be set by a non-suspending call.")
                Mapped.Handled(Unit)
            }
            else -> Mapped.NotMine
        }
    }

    override suspend fun setPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> {
        if (isAsm(obj)) return Mapped.NotMine
        val decl = property?.original ?: return Mapped.NotMine
        return when {
            isNothing(value) && hasMutator(decl) -> Mapped.Handled(Unit) // \$nothing = not set: the property keeps its default
            setByKProperty(obj, decl, boundValue(property, isReference, value)) -> Mapped.Handled(Unit)
            // a property may have only a non-suspend mutator
            null != decl.mutator || null != decl.mutatorSuspend -> {
                val v = boundValue(property, isReference, value)
                decl.mutatorSuspend?.invoke(obj, v) ?: decl.mutator?.invoke(obj, v)
                Mapped.Handled(Unit)
            }
            else -> Mapped.NotMine
        }
    }

    /**
     * The value given to the binding of [property] (EP27 for Kotlin objects):
     * a name (String or List<String>) given to a reference property declared with the referred type is an unresolved kotlinx reference,
     * as is a reference copied with '&'; the binding's owner resolves it (agl resolves references only in AsmStructures).
     */
    private fun boundValue(property: PropertyDeclarationResolved, isReference: Boolean, value: Any?): Any? {
        if (!isReference && !property.isReference) return value
        if (RefValueKind.TARGET != refValueKind(property.typeInstance)) return value
        // a collection reference property: each name, or '&' copy, is an unresolved kotlinx reference
        if (property.typeInstance.resolvedDefinitionOrNull is CollectionType) {
            return when (value) {
                is OrderedSet<*> -> value.map { boundReference(it) }.toOrderedSet()
                is Set<*> -> value.mapTo(LinkedHashSet()) { boundReference(it) }
                is Collection<*> -> value.map { boundReference(it) }
                else -> value
            }
        }
        return boundReference(value)
    }

    /** a name (String or List<String>) or an AsmReference as an unresolved kotlinx reference, anything else unchanged */
    private fun boundReference(value: Any?): Any? {
        return when {
            value is AsmReference -> ResolvableReferenceDefault<List<String>, Any>(value.reference)
            value is String -> ResolvableReferenceDefault<List<String>, Any>(listOf(value))
            value is AsmPrimitive && value.isStdString -> ResolvableReferenceDefault<List<String>, Any>(listOf(value.value as String))
            value is List<*> && value.isNotEmpty() && value.all { it is String } -> @Suppress("UNCHECKED_CAST") ResolvableReferenceDefault<List<String>, Any>(value as List<String>)
            else -> value
        }
    }

    /** \$nothing (Unit, or null) is not given to a mutator: a property given \$nothing is not set, so it keeps its default value */
    private fun isNothing(value: Any?) = null == value || Unit == value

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

/** NAME if 'declared' is String or a collection of String, TARGET if it is (a collection of) a structured type, otherwise UNKNOWN */
internal fun refValueKind(declared: TypeInstance?): RefValueKind {
    if (null == declared) return RefValueKind.UNKNOWN
    val td = declared.resolvedDefinitionOrNull ?: return RefValueKind.UNKNOWN
    val elTd = when (td) {
        is CollectionType -> declared.typeArguments.firstOrNull()?.type?.resolvedDefinitionOrNull ?: return RefValueKind.UNKNOWN
        else -> td
    }
    return when {
        elTd == StdLibDefault.String.resolvedDefinition -> RefValueKind.NAME
        elTd is StructuredType || elTd is UnionType -> RefValueKind.TARGET
        else -> RefValueKind.UNKNOWN
    }
}

/**
 * The ExternalGetter of the accessor-mutator: always handles, it is the last mapping (to be replaced by the reflection and AsmSimple mappings, D7).
 */
class ExternalGetterMapping(
    val externalGetter: ExternalGetter
) : ObjectMapping {

    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> = Mapped.Handled(externalGetter.typeFor(obj, ifNotFound))

    override fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> =
        Mapped.Handled(externalGetter.createStructure(typeDef.qualifiedName, constructorArgs))

    override suspend fun createSuspend(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> =
        Mapped.Handled(externalGetter.createStructureSuspend(typeDef.qualifiedName, constructorArgs))

    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> =
        Mapped.Handled(externalGetter.getProperty(obj, propertyName))

    override suspend fun getPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> =
        Mapped.Handled(externalGetter.getPropertySuspend(obj, propertyName))

    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> =
        Mapped.Handled(externalGetter.setProperty(obj, propertyName, isReference, value))

    override suspend fun setPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> =
        Mapped.Handled(externalGetter.setPropertySuspend(obj, propertyName, isReference, value))

    // the ExternalGetter holds the links (as before S6)
    override fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Mapped<Any?> = Mapped.Handled(externalGetter.getLinkEnd(association, end, obj))
    override suspend fun getLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any): Mapped<Any?> = Mapped.Handled(externalGetter.getLinkEndSuspend(association, end, obj))
    override fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?): Mapped<Unit> = Mapped.Handled(externalGetter.setLinkEnd(association, end, obj, value))
    override suspend fun setLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?): Mapped<Unit> =
        Mapped.Handled(externalGetter.setLinkEndSuspend(association, end, obj, value))
}

/**
 * The policy of an accessor-mutator made with an [externalGetter] (as before S6):
 * the ExternalGetter, then reflection for method calls on Kotlin objects (the ExternalGetter handles every other request).
 */
fun ObjectMappingPolicy.Companion.ofExternalGetter(typesDomain: TypesDomain, issues: IssueHolder, externalGetter: ExternalGetter): ObjectMappingPolicy =
    ObjectMappingPolicy(listOf(ExternalGetterMapping(externalGetter), ReflectionMapping(typesDomain, issues)))

/**
 * AsmStructures only (D9 default for the analysers, asm_builder and FormatterOverAsmSimple, R24): every structure created is an AsmStructure,
 * given the identity found with [crossReferenceDomain] (if any); std values are Kotlin values (R25).
 */
fun ObjectMappingPolicy.Companion.asmSimple(typesDomain: TypesDomain, crossReferenceDomain: CrossReferenceDomain?, issues: IssueHolder, locationMap: LocationMap): ObjectMappingPolicy =
    ObjectMappingPolicy(listOf(AsmSimpleMapping(typesDomain, crossReferenceDomain, issues, locationMap)))

/**
 * Kotlin objects by reflection, with AsmStructures for types that have no class (D9 default for formatters over Kotlin objects,
 * completion, generators and m2m targets); [packageRules] as for [ReflectionMapping] (D3).
 */
fun ObjectMappingPolicy.Companion.reflection(typesDomain: TypesDomain, issues: IssueHolder, packageRules: List<Pair<String, String>> = emptyList()): ObjectMappingPolicy =
    ObjectMappingPolicy(listOf(ReflectionMapping(typesDomain, issues, packageRules), AsmSimpleMapping(typesDomain)))

/**
 * Objects that are AsmStructures (D8, R23): their type by name, their stored property values, and new AsmStructures.
 * [create] always handles, so it is the last mapping asked to create a structure.
 */
const val REFERENCE_PROPERTY_REFERENCE = "reference"
const val REFERENCE_PROPERTY_VALUE = "value"

class AsmSimpleMapping(
    val typesDomain: TypesDomain,
    /** if given, a created AsmStructure is given the identity (semanticQualifiedPath) its identifying expression gives in the root scope */
    val crossReferenceDomain: CrossReferenceDomain? = null,
    val issues: IssueHolder = IssueHolder(LanguageProcessorPhase.INTERPRET),
    val locationMap: LocationMap = LocationMapDefault()
) : ObjectMapping {

    // evaluates identifying expressions, over AsmStructures without identities
    private val _interpreter by lazy {
        ExpressionsInterpreterOverTypedObjectCombined(
            ObjectGraphAccessorMutatorByReflection(typesDomain, issues, locationMap, ObjectMappingPolicy(listOf(AsmSimpleMapping(typesDomain, null, issues, locationMap))))
        )
    }

    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> {
        val td = when (obj) {
            is AsmStructure -> typesDomain.findByQualifiedNameOrNull(obj.qualifiedTypeName)
            // EP61: an enum literal carries its enum type
            is AsmEnumLiteral -> typesDomain.findByQualifiedNameOrNull(obj.qualifiedTypeName)
            // a reference itself ('a.&b') is a std Reference of the type of the element it refers to (Any until resolved)
            is AsmReference -> {
                val refTo = obj.value?.qualifiedTypeName?.let { typesDomain.findByQualifiedNameOrNull(it) }?.type() ?: StdLibDefault.AnyType
                return Mapped.Handled(StdLibDefault.Reference.type(listOf(refTo.asTypeArgument)))
            }
            // a kotlinx reference (e.g. held by a Kotlin object, EP27): a std Reference
            is Reference<*, *> -> {
                val refTo = (obj.resolved as? AsmStructure)?.qualifiedTypeName?.let { typesDomain.findByQualifiedNameOrNull(it) }?.type() ?: StdLibDefault.AnyType
                return Mapped.Handled(StdLibDefault.Reference.type(listOf(refTo.asTypeArgument)))
            }
            else -> return Mapped.NotMine
        }
        return td?.let { Mapped.Handled(it.type()) } ?: Mapped.NotMine
    }

    override fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val obj = AsmStructureSimple(typeDef.qualifiedName)
        val objType = typeDef.type()
        constructorArgs.forEach { (k, v) ->
            // a constructor argument for a reference property is stored as a reference (as setProperty does),
            // when the referred object has a semantic identity
            val declared = objType.allResolvedProperty[PropertyName(k)]
            val isReference = declared?.isReference ?: false
            val value = when {
                // EP58: an object with no semantic path yet (e.g. a back reference made by a transform) gets one when semantic analysis gives it
                isReference && v is AsmStructure -> v.semanticQualifiedPath?.let { AsmReferenceSimple(it, v) } ?: AsmReferenceSimple.toStructure(v)
                isReference -> referenceValueFor(v, declared?.typeInstance) ?: v
                else -> v
            }
            obj.setProperty(PropertyValueName(k), value)
        }
        crossReferenceDomain?.let {
            val id = SemanticAnalyserSimple.identifyingValueInFor(_interpreter, it, CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME, obj)
            when (id) {
                is String -> obj.semanticQualifiedPath = listOf(id) //TODO: list of string returned from identifyingValueInFor
            }
        }
        return Mapped.Handled(obj)
    }

    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (obj) {
        is AsmStructure -> Mapped.Handled(storedValue(obj.getPropertyOrNull(PropertyValueName(propertyName)), property?.typeInstance ?: declaredTypeOf(obj, propertyName)))
        // a reference itself ('a.&b'), the properties of std Reference: its name parts and the element it refers to (\$nothing until resolved)
        is AsmReference -> when (propertyName) {
            REFERENCE_PROPERTY_REFERENCE -> Mapped.Handled(obj.reference)
            REFERENCE_PROPERTY_VALUE -> Mapped.Handled(obj.value ?: Unit)
            else -> Mapped.NotMine
        }

        else -> Mapped.NotMine
    }

    /**
     * EP27 (David 2026-12-01): the value stored in a single-valued reference property (declared type 'declared') when 'value' is assigned to it:
     * a copy of an assigned reference ('a.&b': the same name parts, and the referred element if resolved),
     * or, when declared with the referred type (not a name type, e.g. 'ref id: String'), an unresolved reference with the parts of an assigned name
     * (String or List<String>); otherwise null (stored as it is)
     */
    private fun referenceValueFor(value: Any?, declared: TypeInstance?): AsmReference? = when {
        declared?.resolvedDefinitionOrNull is CollectionType -> null
        value is AsmReferenceSimple && value.pathFromValue && null != value.value -> AsmReferenceSimple.toStructure(value.value!!)
        value is AsmReference -> AsmReferenceSimple(value.reference, value.value, value.written)
        RefValueKind.TARGET != refValueKind(declared) -> null
        value is String -> AsmReferenceSimple(value, null)
        value is List<*> && value.isNotEmpty() && value.all { it is String } -> @Suppress("UNCHECKED_CAST") (value as List<String>).let { AsmReferenceSimple(it, null, it) }
        value is AsmPrimitive && value.isStdString -> AsmReferenceSimple(value.value as String, null)
        else -> null
    }

    /** the declared type of property 'propertyName' of the type of 'obj' (when the caller does not give the property, e.g. through an ExternalGetter) */
    private fun declaredTypeOf(obj: AsmStructure, propertyName: String): TypeInstance? =
        typesDomain.findByQualifiedNameOrNull(obj.qualifiedTypeName)?.type()?.allResolvedProperty?.get(PropertyName(propertyName))?.typeInstance

    /**
     * the value of a property, of its declared type 'declared' (EP26, David 2026-12-01): the value does not depend on whether a reference is resolved yet.
     * A reference property declared with a name type (String or a collection of String, e.g. the types derived from a grammar) gives the name as written;
     * one declared with the referred type (e.g. 'ref general: Type') gives the referred element, \$nothing until it is resolved.
     * With no declared type (property not found) a reference gives the referred element.
     */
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
                    else -> v.elements.mapNotNull { el -> if (el is AsmReference) el.value else el.raw }
                }
                // a reference not yet converted, declared with the referred type: not a value of that type
                RefValueKind.TARGET == kind && v.elements.isNotEmpty() && v.elements.all { it is AsmPrimitive && it.isStdString } -> when {
                    declared?.resolvedDefinition is CollectionType -> emptyList<Any>()
                    else -> Unit
                }

                else -> v.raw
            }

            // a reference not yet converted (the name as written), declared with the referred type: \$nothing until it is resolved
            is String -> when (kind) {
                RefValueKind.TARGET -> Unit
                else -> v
            }

            is List<*> -> when {
                RefValueKind.TARGET == kind && v.isNotEmpty() && v.all { it is String } -> when {
                    declared?.resolvedDefinition is CollectionType -> emptyList<Any>()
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
        val target = when (obj) {
            is AsmStructure -> obj
            is AsmReference -> obj.value ?: return Mapped.Handled(Unit)
            else -> return Mapped.NotMine
        }
        val declared = property ?: target.qualifiedTypeName.let { typesDomain.findByQualifiedNameOrNull(it) }?.type()?.allResolvedProperty?.get(PropertyName(propertyName))
        val isRef = isReference || true == declared?.isReference
        val refValue = if (isRef) referenceValueFor(value, declared?.typeInstance) else null
        val v = when {
            null != refValue -> refValue
            null == value -> Unit
            value is AsmValue -> value.raw
            else -> value
        }
        val v2 = when {
            isRef && v is AsmStructure -> {
                val path = v.semanticQualifiedPath
                // EP58: an object with no semantic path yet (e.g. a back reference made by a transform) gets one when semantic analysis gives it
                path?.let { AsmReferenceSimple(it, v) } ?: AsmReferenceSimple.toStructure(v)
            }

            else -> v
        }
        target.setProperty(PropertyValueName(propertyName), v2)
        return Mapped.Handled(Unit)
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
    val issues: IssueHolder,
    /** pairs of (types namespace, Kotlin package): the classes of the types in a namespace are in the package (D3) */
    val packageRules: List<Pair<String, String>> = emptyList(),
    /** reports [message] as an error and gives the \$nothing value (Unit, as the accessor-mutator types it) */
    private val nothingWithError: (message: String) -> Any? = { message -> issues.error(null, message); Unit }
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
        val td = _typeByClass[obj::class] ?: typeForByClass(obj)?.also { _typeByClass = _typeByClass + Pair(obj::class, it) }
        return td?.let { Mapped.Handled(it.type()) } ?: Mapped.NotMine
    }

    // match by declared implementation class first, as simple names can be the same in different namespaces
    private fun typeForByClass(obj: Any): TypeDefinition? =
        mostSpecificTypeByImplementation(obj)
            ?: typeByQualifiedClassName(obj)
            ?: typeBySimpleName(obj)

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
        return typesDomain.findByQualifiedNameOrNull(QualifiedName(typeName(cn)))
    }

    private fun typeBySimpleName(obj: Any): TypeDefinition? {
        val sn = obj::class.simpleName ?: return null
        val all = typesDomain.allDefinitions.filter { it.name == SimpleName(sn) }
        if (all.size > 1) {
            issues.warn(null, "Type of an object of class '$sn' is found by its simple name, which several types have (${all.joinToString { it.qualifiedName.value }}), using '${all.first().qualifiedName.value}'")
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
            null != con.executionSuspend -> Mapped.Handled(
                nothingWithError("Constructor of '${typeDef.qualifiedName.value}' has only a suspend binding, it cannot be used by a non-suspending call, using value \$nothing.")
            )
            else -> null
        }
    }

    override suspend fun createSuspend(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs)
        val execSuspend = con?.executionSuspend
        return when {
            null != execSuspend -> Mapped.Handled(execSuspend.invoke(orderedConstructorArgs(con, constructorArgs)))
            else -> create(typeDef, constructorArgs)
        }
    }

    private inline fun createWith(typeDef: TypeDefinition, constructorArgs: Map<String, Any>, execution: (ConstructorDefinition) -> Mapped<Any?>?): Mapped<Any?> {
        val con = constructorMatchingByName(typeDef, constructorArgs)
        con?.let { execution(it) }?.let { return it }
        val args = orderedConstructorArgs(con, constructorArgs)
        return when (typeDef) {
            is DataType -> classOrNull(typeDef)?.let { cls -> Mapped.Handled(construct(typeDef, { cls }, *args.toTypedArray())) }
                ?: Mapped.NotMine

            is ValueType -> Mapped.Handled(
                construct(typeDef, { typeDef.implementation ?: KotlinxReflect.classForName(className(typeDef.qualifiedName)) }, args.first())
            )

            else -> error("Unsupported subtype of StructuredType: '${typeDef::class.simpleName}'")
        }
    }

    private fun classOrNull(typeDef: TypeDefinition): KClass<*>? =
        typeDef.implementation ?: runCatching { KotlinxReflect.classForName(className(typeDef.qualifiedName)) }.getOrNull()

    private fun construct(typeDef: TypeDefinition, cls: () -> KClass<*>, vararg constructorArgs: Any?): Any {
        try {
            return cls().reflect().construct(*constructorArgs)
        } catch (t: Throwable) {
            t.printStackTrace()
            error("Unable to construct ${typeDef.name} from ${constructorArgs.toList()} due to ${t.message ?: "Unknown"}")
        }
    }

    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (obj) {
        is Unit -> Mapped.Handled(null)
        is AsmStructure, is AsmReference -> Mapped.NotMine
        else -> try {
            Mapped.Handled(obj.reflect().getProperty(propertyName))
        } catch (t: Throwable) {
            issues.error(null, "Unable to evaluate property '$propertyName': ${t.message}")
            Mapped.Handled(null)
        }
    }

    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> = when (obj) {
        is Unit -> Mapped.Handled(Unit) // do nothing
        is AsmStructure, is AsmReference -> Mapped.NotMine
        else -> {
            try {
                obj.reflect().setProperty(propertyName, value)
            } catch (t: Throwable) {
                issues.error(null, "Could not set property $propertyName to $value")
            }
            Mapped.Handled(Unit)
        }
    }

    /**
     * A method of a Kotlin object, by name; not handled if the object has no member function of that name.
     * A non-suspending call of a suspend function is handled with an issue and \$nothing (D11).
     */
    override fun callMethod(obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>): Mapped<Any?> {
        val fns = memberFunctions(obj, methodName) ?: return Mapped.NotMine
        return when {
            fns.all { it.isSuspend() } -> Mapped.Handled(
                nothingWithError("Method '$methodName' of '${obj::class.simpleName}' is a suspend function, it cannot be used by a non-suspending call, using value \$nothing.")
            )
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
