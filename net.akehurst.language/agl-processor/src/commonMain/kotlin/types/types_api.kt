/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.types.api

import kotlin.jvm.JvmExposeBoxed
import kotlin.jvm.JvmInline

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.PublicValueType
import kotlin.reflect.KClass

interface TypesDomain : Domain<TypesNamespace, TypeDefinition> {

    val AnyType: TypeDefinition
    val NothingType: TypeDefinition

    fun resolveImports()

    fun findNamespaceOrCreate(qualifiedName: QualifiedName, imports: List<Import>): TypesNamespace

    fun findTypeByQualifiedNameOrNull(qualifiedName: QualifiedName): TypeDefinition?

    fun findFirstTypeForKClassOrNull(kclass: KClass<out Any>): TypeDefinition?

    fun addAllNamespaceAndResolveImports(namespaces: Iterable<TypesNamespace>)

    // --- DefinitionBlock ---
    override fun findNamespaceOrNull(qualifiedName: QualifiedName): TypesNamespace?

    /** adds the namespaces of [other] to this domain; returns this domain */
    override fun merge(other: Domain<TypesNamespace, TypeDefinition>): TypesDomain

    /**
     * find a property, owned by an association in this domain (AssociationEnd.ownedByAssociation),
     * whose owner is the given type or one of its supertypes.
     */
    fun findAssociationOwnedPropertyOrNull(type: TypeInstance, propertyName: PropertyName): PropertyDeclarationResolved?

    /**
     * as findAssociationOwnedPropertyOrNull, but also gives the association and the end that the property navigates to.
     * The values of such properties are links, stored outside the objects (see ExternalGetter.getLinkEnd).
     */
    fun findAssociationOwnedEndOrNull(type: TypeInstance, propertyName: PropertyName): AssociationOwnedEnd?

}

/** a property owned by an association: navigating it from an object at the other end gives the object(s) at 'end' */
data class AssociationOwnedEnd(
    val association: TypesAssociation,
    val end: AssociationEnd,
    val property: PropertyDeclarationResolved
)

data class AssociationEnd(
    val endName: PropertyName,
    val endType: DataType,
    val isNullable: Boolean,
    val collectionTypeName: PossiblyQualifiedName?,
    val characteristics: Set<PropertyCharacteristic>,
    val navigable: Boolean,
    /**
     * false (default): the property for this end is added to the type at the other end.
     * true: the property for this end is owned by the association, and the type at the other end is not changed.
     */
    val ownedByAssociation: Boolean = false,
) {
    var byEvaluation: ((PropertyDeclaration) -> ((Any) -> Any?)?)? = null
    var byEvaluationSuspend: ((PropertyDeclaration) -> (suspend (Any) -> Any?)?)? = null
}

/**
 * An association between DataTypes, created by TypesNamespace.findOwnedAssociationForEndOrCreate.
 */
interface TypesAssociation {
    val namespace: TypesNamespace
    val end: List<AssociationEnd>

    /** all properties created for the ends */
    val property: List<PropertyDeclaration>

    /** the properties for ends that are ownedByAssociation; these are not added to their owner types */
    val ownedProperty: List<PropertyDeclaration>
}

interface TypesNamespace : Namespace<TypeDefinition> {

    val ownedTypes: Collection<TypeDefinition>

    val singletonType: Set<SingletonType>

    val primitiveType: Set<PrimitiveType>

    val valueType: Set<ValueType>

    val enumType: Set<EnumType>

    val collectionType: Set<CollectionType>

    val interfaceType: Set<InterfaceType>

    val dataType: Set<DataType>

    fun isImported(qualifiedNamespaceName: QualifiedName): Boolean

    /**
     * find type in this namespace with given name
     */
    fun findOwnedTypeOrNull(typeName: SimpleName): TypeDefinition?

    /**
     * find type in this namespace OR imports with given name
     */
    fun findVisibleTypeByPossiblyQualifiedNameOrNull(qualifiedOrImportedTypeName: PossiblyQualifiedName): TypeDefinition?
    fun findOwnedUnnamedSupertypeTypeForSubtypeOrNull(subtypes: List<TypeInstance>): UnionType?

    @Deprecated("No longer needed")
    fun findOwnedTupleTypeByIdOrNull(id: Int): TupleType?

    fun findOwnedSingletonTypeOrNull(typeName: SimpleName): SingletonType?
    fun findOwnedPrimitiveTypeOrNull(typeName: SimpleName): PrimitiveType?
    fun findOwnedEnumTypeOrNull(typeName: SimpleName): EnumType?
    fun findOwnedValueTypeOrNull(typeName: SimpleName): ValueType?
    fun findOwnedInterfaceTypeOrNull(typeName: SimpleName): InterfaceType?
    fun findOwnedDataTypeOrNull(typeName: SimpleName): DataType?
    fun findOwnedCollectionTypeOrNull(typeName: SimpleName): CollectionType?
    fun findOwnedUnionTypeOrNull(typeName: SimpleName): UnionType?

    fun createOwnedDataTypeNamed(typeName: SimpleName): DataType

    fun findOwnedSingletonTypeOrCreate(typeName: SimpleName): SingletonType
    fun findOwnedPrimitiveTypeOrCreate(typeName: SimpleName): PrimitiveType
    fun findOwnedEnumTypeOrCreate(typeName: SimpleName, literals: List<String>): EnumType
    fun findOwnedValueTypeOrCreate(typeName: SimpleName): ValueType
    fun findOwnedInterfaceTypeOrCreate(typeName: SimpleName): InterfaceType
    fun findOwnedDataTypeOrCreate(typeName: SimpleName): DataType
    fun findOwnedCollectionTypeOrCreate(typeName: SimpleName, typeParameters: List<TypeParameter>): CollectionType
    fun findOwnedUnionTypeOrCreate(typeName: SimpleName, ifCreate: (UnionType) -> Unit): UnionType

    /**
     * creates properties in the types of each end that point to each other
     * ends must be 'DataType' types
     * TODO: support directionality and
     */
    fun findOwnedAssociationForEndOrCreate(ends: List<AssociationEnd>): List<PropertyDeclaration>

    /** the associations created in this namespace */
    val association: List<TypesAssociation>

    fun createTypeInstance(
        contextQualifiedTypeName: QualifiedName?, qualifiedOrImportedTypeName: PossiblyQualifiedName, typeArguments: List<TypeArgument> = emptyList(), isNullable: Boolean = false
    ): TypeInstance

    fun createTupleTypeInstance(typeArguments: List<TypeArgumentNamed>, nullable: Boolean): TupleTypeInstance
    //fun createUnnamedSupertypeTypeInstance(declaration: UnionType, typeArguments: List<TypeArgument>, nullable: Boolean): TypeInstance

    fun createTupleType(): TupleType

    /**
     * clone the namespace but not the content
     */
    fun findInOrCloneTo(other: TypesDomain): TypesNamespace

}

interface TypeParameter {
    /**
     * name for the type TypeParameter
     */
    val name: SimpleName

    fun clone(): TypeParameter
}

interface TypeArgument {
    val type: TypeInstance
    fun conformsTo(other: TypeArgument): Boolean
    fun signature(context: TypesNamespace?, currentDepth: Int): String
    fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance

    fun findInOrCloneTo(other: TypesDomain): TypeArgument
}

interface TypeInstance {
    val namespace: TypesNamespace

    val typeArguments: List<TypeArgument>

    val isNullable: Boolean

    /**
     * the name of the TypeDeclaration, if it is resolvable,
     * or the name the instance refers to (e.g. a type parameter)
     */
    val typeName: SimpleName

    val qualifiedTypeName: QualifiedName

    val isNothing: Boolean
    val isPrimitive: Boolean
    val isCollection: Boolean

    /**
     * true if a value of this type can be, or contain, an object with identity (an instance of a data or interface type),
     * i.e. a property of this type may (and should) say whether it owns ('cmp') or refers to ('ref') such objects (TP4/TP5, David 18 Dec 2026).
     *  - primitive, enum, value and singleton types: false (values, no identity)
     *  - tuple types: false (each tuple field says 'cmp'/'ref' itself)
     *  - collection types: if any type argument can
     *  - union types: if any alternative can (or if it has no alternatives yet)
     *  - Any, a type parameter, or an unresolved type: true
     *  - Nothing: false
     */
    val canHoldObject: Boolean

    /**
     * true if a value of this type may be a value or an object with identity, and the type says nothing about which:
     * Any, a type parameter (type parameters have no bounds), or a collection (or union) with such a type argument (alternative).
     * 'cmp'/'ref' on it cannot be checked, so they are an ERROR (TP20 d, David 23 Dec 2026);
     * a stored property of such a type is left unmarked and is treated as 'cmp' (see [PropertyDeclaration.isComposite]).
     * A mixed union (e.g. String | B) lists its alternatives, so it is not such a type; it may be 'cmp' (applied to the objects it holds) but not 'ref' (EP79).
     * An unresolved type: false (reported elsewhere).
     */
    val canHoldAnything: Boolean

    /**
     * {derived} type is resolved via the namespace
     */
    val resolvedDefinition: TypeDefinition

    val resolvedDefinitionOrNull: TypeDefinition?

    /**
     * properties from this type, and all supertypes, with type parameters resolved;
     * supertype properties first, a property of a subtype hides one of a supertype with the same name
     */
    val allResolvedProperty: List<PropertyDeclarationResolved>

    /** methods from this type, and all supertypes, with type parameters resolved (overriding as [allResolvedProperty]) */
    val allResolvedMethod: List<MethodDefinitionResolved>

    fun findAllResolvedPropertyOrNull(name: PropertyName): PropertyDeclarationResolved?

    fun findAllResolvedMethodOrNull(name: MethodName): MethodDefinitionResolved?

    val asTypeArgument: TypeArgument

    fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance

    fun notNullable(): TypeInstance
    fun nullable(): TypeInstance

    fun signature(context: TypesNamespace?, currentDepth: Int): String

    /**
     * true if
     *  - this == other
     *  - other == Any (all types conformTo Any)
     *  - this.resolvedDeclaration conformsTo other.resolvedDeclaration
     *    && all this.typeArguments conformTo other.typeArguments
     */
    fun conformsTo(other: TypeInstance): Boolean

    /**
     * the join (least upper bound) of this and [other], used by all agl DSLs: their normalised union (union types are structural),
     * for two collections of the same kind the collection of the joins of the type arguments (List<A>, List<B> gives List<A | B>)
     */
    fun join(other: TypeInstance): TypeInstance
    fun possiblyQualifiedNameInContext(context: TypesNamespace): Any

    fun findInOrCloneTo(other: TypesDomain): TypeInstance
}

interface TypeArgumentNamed : TypeArgument {
    val name: PropertyName

    /**
     * a tuple field owns ([PropertyCharacteristic.COMPOSITE]) or refers to ([PropertyCharacteristic.REFERENCE]) the objects it holds (TP5 b, David 18 Dec 2026),
     * empty when the field's type cannot hold an object with identity (see [TypeInstance.canHoldObject])
     */
    val characteristics: Set<PropertyCharacteristic>
    /** says 'cmp', or is unmarked with a type that can hold anything (Any, a type parameter), treated as 'cmp' (TP20 d) */
    val isComposite: Boolean get() = characteristics.contains(PropertyCharacteristic.COMPOSITE) || (isReference.not() && type.canHoldAnything)
    val isReference: Boolean get() = characteristics.contains(PropertyCharacteristic.REFERENCE)

    override fun findInOrCloneTo(other: TypesDomain): TypeArgumentNamed
}

interface TupleTypeInstance : TypeInstance {
    override val typeArguments: List<TypeArgumentNamed>
}

interface TypeDefinition : Definition<TypeDefinition> {
    override val namespace: TypesNamespace

    val supertypes: List<TypeInstance>
    val subtypes: List<TypeInstance>

    val typeParameters: List<TypeParameter>

    val property: List<PropertyDeclaration>
    val method: List<MethodDefinition>

    /**
     * transitive closure of supertypes
     */
    val allSuperTypes: List<TypeInstance>

    /**
     * all properties from this and transitive closure of supertypes;
     * supertype properties first, a property of this type hides one of a supertype with the same name
     */
    val allProperty: List<PropertyDeclaration>

    /**
     * all methods from this and transitive closure of supertypes (overriding as [allProperty])
     */
    val allMethod: List<MethodDefinition>

    /**
     * information about this type
     */
    val metaInfo: Map<String, String>

    // to assist execution by reflection without having MPP reflection support
    val implementation: KClass<*>?

    fun signature(context: TypesNamespace?, currentDepth: Int = 0): String

    fun type(typeArguments: List<TypeArgument> = emptyList(), isNullable: Boolean = false): TypeInstance

    /**
     * true if
     *  - this == other
     *  - other == Any (all types conformTo Any)
     *  - other is Union && this conformsTo one of the alternatives
     *  - one of this.supertypes conformsTo other
     */
    fun conformsTo(other: TypeDefinition): Boolean

    fun findOwnedPropertyOrNull(name: PropertyName): PropertyDeclaration?
    fun findAllPropertyOrNull(name: PropertyName): PropertyDeclaration?
    fun findOwnedMethodOrNull(name: MethodName): MethodDefinition?
    fun findAllMethodOrNull(name: MethodName): MethodDefinition?

    fun asStringInContext(context: TypesNamespace): String

    fun addTypeParameter(name: TypeParameter)

    @Deprecated("Create a TypeInstance and use addSupertype(TypeInstance). This (deprecated) method does not add TypeArgs to the supertype.")
    fun addSupertype_dep(qualifiedTypeName: PossiblyQualifiedName, typeArgNames: List<PossiblyQualifiedName>)

    fun addSupertype(typeInstance: TypeInstance)
    fun appendPropertyPrimitive(name: PropertyName, typeInstance: TypeInstance, description: String): PropertyDeclaration
    /** [isIdentity]: an 'idn' derived property (W9 b, c) */
    fun appendPropertyDerived(name: PropertyName, typeInstance: TypeInstance, description: String, expression: String, isIdentity: Boolean = false): PropertyDeclaration
    fun appendMethodPrimitive(
        name: MethodName,
        parameters: List<ParameterDeclaration>,
        returnType: TypeInstance,
        description: String
    ): MethodDefinitionPrimitive

    fun appendMethodDerived(name: MethodName, parameters: List<ParameterDeclaration>, typeInstance: TypeInstance, description: String, body: String): MethodDefinitionDerived

    fun findInOrCloneTo(other: TypesDomain): TypeDefinition
}

interface SpecialType : TypeDefinition {}

interface SingletonType : TypeDefinition {
}

interface PrimitiveType : TypeDefinition {
}

interface EnumType : TypeDefinition {
    val literals: List<String>

    /**
     * BT1 (David 11 Dec 2026): for an enum type bound to a Kotlin enum class ([implementation]),
     * the name of the Kotlin constant of each literal whose constant has a different name (e.g. 'in' -> 'in_').
     * A literal not in this map is the Kotlin constant of the same name.
     */
    val literalImplementation: Map<String, String>

    /** the name of the Kotlin constant of [literal] (BT1) */
    fun implementationNameOf(literal: String): String = literalImplementation[literal] ?: literal

    /** the literal whose Kotlin constant is named [implementationName] (BT1) */
    fun literalOfImplementationName(implementationName: String): String =
        literalImplementation.entries.firstOrNull { it.value == implementationName }?.key ?: implementationName
}

interface StructuredType : TypeDefinition {

    fun propertiesWithCharacteristic(chr: PropertyCharacteristic): List<PropertyDeclaration>

    /**
     * append a stored property, after the existing ones
     */
    fun appendPropertyStored(
        name: PropertyName, typeInstance: TypeInstance, characteristics: Set<PropertyCharacteristic>,
        accessor: ((self: Any) -> Any?)? = null,
        mutator: ((self: Any, value: Any?) -> Unit)? = null
    ): PropertyDeclaration

    override fun findInOrCloneTo(other: TypesDomain): StructuredType
}

//interface TypeParameterVarArg : TypeParameter

interface TupleType : TypeDefinition {

    //override val typeParameters: List<NamedTypeParameter>

    override fun type(typeArguments: List<TypeArgument>, isNullable: Boolean): TupleTypeInstance

    fun typeTuple(typeArguments: List<TypeArgumentNamed>, nullable: Boolean = false): TupleTypeInstance

    // @KompositeProperty
    // val entries: List<Pair<PropertyName, TypeInstance>>

    /**
     * The compares two Tuple types by checking for the same name:Type of all entries.
     * The 'equals' method compares the namespace and id of the TupleType.
     */
    fun equalTo(other: TupleType): Boolean
}

interface ValueType : StructuredType {
    val constructors: List<ConstructorDefinition>
    val valueProperty: PropertyDeclaration

    fun addConstructor(parameters: List<ParameterDeclaration>): ConstructorDefinition
}

interface InterfaceType : StructuredType {
    override val subtypes: List<TypeInstance>

    /**
     * W17 (David 1 January 2027): a value interface ('value interface N'): only value types and value interfaces are below it,
     * so every object it types is a value; its properties hold only values
     */
    var isValue: Boolean

    fun addSubtype(typeInstance: TypeInstance)
}

interface DataType : StructuredType {

    // List rather than Set or OrderedSet because same type can appear more than once, and the 'option' index in the SPPT indicates which
    override val subtypes: List<TypeInstance>

    val constructors: List<ConstructorDefinition>

    @Deprecated("Create a TypeInstance and use addSubtype(TypeInstance)")
    fun addSubtype_dep(qualifiedTypeName: PossiblyQualifiedName)

    fun addSubtype(typeInstance: TypeInstance)
    fun addConstructor(parameters: List<ParameterDeclaration>): ConstructorDefinition
}

interface UnionType : TypeDefinition {

    /**
     * the members of the union, in order.
     * Members are not indexed by the 'option' of a choice in the SPPT: a union made for a choice rule has distinct members,
     * the transformation rule of the choice rule maps each option to its member (AsmTransformationRule.unionMemberIndexByOption).
     */
    val alternatives: List<TypeInstance>

    fun addAlternative(value: TypeInstance)

    /** replace the alternative at 'index' */
    fun replaceAlternative(index: Int, value: TypeInstance)

    /** replace all the alternatives with [value] */
    fun setAlternatives(value: List<TypeInstance>)

    override fun findInOrCloneTo(other: TypesDomain): UnionType
}

interface CollectionType : StructuredType {
    val isStdList: Boolean
    val isStdSet: Boolean
    val isStdMap: Boolean
}

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class PropertyName @JvmExposeBoxed constructor(override val value: String) : PublicValueType {
    override fun toString(): String = value
}

interface PropertyDeclaration {
    val owner: TypeDefinition
    val name: PropertyName

    val typeInstance: TypeInstance
    val characteristics: Set<PropertyCharacteristic>
    val description: String

    val opposite: List<PropertyDeclaration>

    /**
     * information about this property
     */
    val metaInfo: Map<String, String>

    val isReference: Boolean

    /**
     * the property owns the objects it holds: it says 'cmp', or it is a stored property left unmarked
     * whose type can hold anything ([TypeInstance.canHoldAnything], e.g. Any or a type parameter),
     * which is treated as 'cmp' (TP20 d / TP21 a, David 23 Dec 2026).
     * Whether 'cmp' was written is in [characteristics].
     */
    val isComposite: Boolean

    /*
     * a primary constructor parameter
     */
    val isConstructor: Boolean

    /**
     * value is considered to be part of the identity of the owning object,
     * unless otherwise indicated, the parameter is assumed to be a constructor parameter
     * must be read-only
     */
    val isIdentity: Boolean

    val isReadOnly: Boolean
    val isReadWrite: Boolean

    val isStored: Boolean
    val isDerived: Boolean
    val isPrimitive: Boolean

    // to assist execution by reflection without having MPP reflection support
    val accessor: ((self: Any) -> Any?)?
    val accessorSuspend: (suspend (self: Any) -> Any?)?

    val mutator: ((self: Any, value: Any?) -> Any?)?
    val mutatorSuspend: (suspend (self: Any, value: Any?) -> Any?)?

    /**
     * part of the Kotlin binding, not of the type: for a 'ref' property of a Kotlin-backed object,
     * true if the Kotlin class holds a kotlinx Reference to the target, false (the default) if it holds the target object itself.
     * The Kotlin accessor-mutator converts to it on every path (constructor argument, setter, mutator).
     * 'ref' itself means only that the target is not owned (David 23 Dec 2026).
     */
    val kotlinHoldsReference: Boolean get() = false

    fun resolved(typeArguments: Map<TypeParameter, TypeInstance>): PropertyDeclarationResolved

    fun findInOrCloneTo(other: TypesDomain): PropertyDeclaration
}

/**
 * a stored property whose type cannot hold an object with identity: it holds a value,
 * which is neither owned ('cmp') nor referred to ('ref') (TP4, David 18 Dec 2026)
 */
val PropertyDeclaration.holdsValue: Boolean get() = isComposite.not() && isReference.not() && isStored && typeInstance.canHoldObject.not()

interface PropertyDeclarationResolved : PropertyDeclaration {
    val original: PropertyDeclaration
}

enum class PropertyCharacteristic {
    /**
     * value is a reference to an object of the given type
     */
    REFERENCE,

    /**
     * value is a composite part of instanceof owning type,
     * deletion of owning type will result in deletion of this value,
     * instance of the owning type is notionally the 'owner' of this value
     */
    COMPOSITE,

    /**
     * value is considered to be part of the identity of the owning object,
     * unless otherwise indicated, the parameter is assumed to be a constructor parameter
     */
    READ_ONLY,

    /**
     * property can be written and read
     */
    READ_WRITE,

    /**
     * property is stores a value
     */
    STORED,

    /**
     * property is derived, calculated by given expression, not stored
     */
    DERIVED,

    /**
     * property is primitive, with built-in calculation, not stored
     */
    PRIMITIVE,

    /**
     * property is a constructor parameter
     */
    CONSTRUCTOR,

    /**
     * property is a constructor parameter
     */
    IDENTITY
    ;

    fun asString(indent: Indent = Indent()) = when (this) {
        PropertyCharacteristic.READ_ONLY -> "val"
        PropertyCharacteristic.READ_WRITE -> "var"
        PropertyCharacteristic.REFERENCE -> "ref"
        PropertyCharacteristic.COMPOSITE -> "cmp"
        PropertyCharacteristic.STORED -> "str"
        PropertyCharacteristic.DERIVED -> "drv"
        PropertyCharacteristic.PRIMITIVE -> "prm"
        PropertyCharacteristic.CONSTRUCTOR -> "cns"
        PropertyCharacteristic.IDENTITY -> "idn"
    }
}

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class MethodName @JvmExposeBoxed constructor(override val value: String) : PublicValueType

interface MethodDefinition {
    val owner: TypeDefinition
    val name: MethodName

    //TODO: Method TypeArgs
    val parameters: List<ParameterDeclaration>
    val returnType: TypeInstance
    val description: String

    // to assist execution by reflection without having MPP reflection support
    val execution: ((self: Any, args: List<*>) -> Any?)?
    val executionSuspend: (suspend (self: Any, args: List<*>) -> Any?)?

    /**
     * An execution over typed values: self and args are not untyped and the result is not re-typed,
     * so elements of collections keep their own type (and accessor-mutator).
     * A lambda argument is a [net.akehurst.language.objectgraph.api.TypedLambda].
     * If given, used in preference to [execution].
     */
    val executionTyped: ((self: net.akehurst.language.objectgraph.api.TypedObject, args: List<net.akehurst.language.objectgraph.api.TypedObject>) -> net.akehurst.language.objectgraph.api.TypedObject)? get() = null

    /** as [executionTyped], for suspending evaluation; if not given, [executionTyped] is used */
    val executionTypedSuspend: (suspend (self: net.akehurst.language.objectgraph.api.TypedObject, args: List<net.akehurst.language.objectgraph.api.TypedObject>) -> net.akehurst.language.objectgraph.api.TypedObject)? get() = null

    fun resolved(typeArguments: Map<TypeParameter, TypeInstance>): MethodDefinitionResolved
    fun findInOrCloneTo(other: TypesDomain): MethodDefinition
}

interface MethodDefinitionPrimitive : MethodDefinition
interface MethodDefinitionDerived : MethodDefinition
interface MethodDefinitionResolved : MethodDefinition {
    val original: MethodDefinition
}

interface ConstructorDefinition {
    val owner: TypeDefinition
    val parameters: List<ParameterDeclaration>

    // to assist execution by reflection without having MPP reflection support
    val execution: ((args: List<*>) -> Any?)?
    val executionSuspend: (suspend (args: List<*>) -> Any?)?

    fun findInOrCloneTo(other: TypesDomain): ConstructorDefinition
}

// ParameterName clashes with kotlin.ParameterName
// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class TmParameterName @JvmExposeBoxed constructor(override val value: String) : PublicValueType

interface ParameterDeclaration {
    val name: TmParameterName
    val typeInstance: TypeInstance
    val defaultValue: String?

    /** the property that this (constructor) parameter sets, if any; several constructors may set the same property */
    val property: PropertyDeclaration?

    fun findInOrCloneTo(other: TypesDomain): ParameterDeclaration
}

/** W17: true for a value type or a value interface, whose objects are values (no identity, compared by their stored properties) */
val TypeDefinition.isValueKind: Boolean get() = this is ValueType || (this is InterfaceType && this.isValue)
