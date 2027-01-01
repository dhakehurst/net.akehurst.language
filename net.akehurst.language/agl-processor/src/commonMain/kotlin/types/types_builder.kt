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

package net.akehurst.language.types.builder

import net.akehurst.language.base.api.*
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.*
import kotlin.jvm.JvmOverloads
import kotlin.reflect.KClass

@DslMarker
annotation class TypeModelDslMarker

@JvmOverloads //ensure the Java has overloads using the default values
fun typesDomain(
    name: String,
    resolveImports: Boolean,
    namespaces: List<TypesNamespace> = listOf(StdLibDefault),
    init: TypeDomainBuilder.() -> Unit
): TypesDomain {
    val b = TypeDomainBuilder(SimpleName(name), resolveImports, namespaces)
    b.init()
    val m = b.build()
    return m
}

private fun String.asTypeParameterReferenceOrNewTypeInstance(namespace: TypesNamespace, typeDef: TypeDefinition?, typeArgs: List<TypeArgument> = emptyList(), nullable: Boolean = false): TypeInstance {
    val pqn = this.asPossiblyQualifiedName
    return when (pqn) {
        is QualifiedName -> namespace.createTypeInstance(typeDef?.qualifiedName, pqn, typeArgs, nullable)
        is SimpleName -> {
            val tp = typeDef?.typeParameters?.firstOrNull { it.name == pqn }
            when {
                null == tp || null == typeDef -> namespace.createTypeInstance(typeDef?.qualifiedName, pqn, typeArgs, nullable)
                else -> TypeParameterReference(typeDef, tp.name, nullable)
            }
        }
    }
}

@TypeModelDslMarker
class TypeDomainBuilder(
    val name: SimpleName,
    private val resolveImports: Boolean,
    val namespaces: List<TypesNamespace>
) {
    val _domain = TypesDomainSimple(name).also { m ->
        namespaces.forEach {
            m.addNamespace(it)
        }
    }
    private val _assocBuilders = mutableListOf<AssociationBuilder>()

    @JvmOverloads //ensure the Java has overloads using the default values
    fun namespace(qualifiedName: String, imports: List<String> = listOf(StdLibDefault.qualifiedName.value), init: TypeNamespaceBuilder.() -> Unit): TypesNamespace {
        val b = TypeNamespaceBuilder(QualifiedName(qualifiedName), imports.map { Import(it) })
        b.init()
        val (ns, assocBuilders) = b.build()
        _domain.addNamespace(ns)
        _assocBuilders.addAll(assocBuilders)
        return ns
    }

    fun build(): TypesDomain {
        if (resolveImports) {
            _domain.resolveImports()
        }
        _assocBuilders.forEach {
            it.build()
        }
        finaliseBuilderComposite(_domain)
        return _domain
    }
}

internal const val META_INFO_BUILDER_COMPOSITE = "agl.builder.composite"

/**
 * a property made by the builder's [StructuredTypeBuilder.property], or generated (e.g. from a grammar or a transform), is 'cmp'
 * if its type can hold an object with identity, and neither 'cmp' nor 'ref' if its type holds a value (TP4, David 18 Dec 2026)
 * or can hold anything, e.g. Any or a type parameter (TP20 d, David 23 Dec 2026); a 'ref' is kept.
 * Decided once the domain is built, when the types resolve (a union's alternatives, e.g., may be added later).
 * The fields of a tuple type are decided the same way, in such a property's type and in the alternatives of the domain's unions (TP21 a).
 */
fun finaliseBuilderComposite(domain: TypesDomain) {
    domain.namespace.filter { it !== StdLibDefault }.forEach { ns ->
        ns.ownedTypes.forEach { td ->
            when (td) {
                is StructuredType -> td.property.forEach { p ->
                    val pd = p as? PropertyDeclarationStored
                    // the mark is kept: the domain may be finalised again once more types are added (e.g. by the transform's semantic analysis)
                    if (null != pd && pd.metaInfo.containsKey(META_INFO_BUILDER_COMPOSITE)) finaliseGeneratedComposite(pd)
                }

                is UnionType -> td.alternatives.toList().forEachIndexed { i, alt ->
                    val fin = withFinalisedTupleFields(alt)
                    if (fin !== alt) td.replaceAlternative(i, fin)
                }

                else -> Unit
            }
        }
    }
}

/** 'cmp' on a generated property [pd] (and its tuple fields) if its type can hold an object with identity, see [finaliseBuilderComposite] */
fun finaliseGeneratedComposite(pd: PropertyDeclarationStored) {
    val ti = pd.typeInstance
    when {
        ti.canHoldObject.not() || ti.canHoldAnything -> pd.removeCompositeReference()
        pd.isReference.not() -> pd.makeComposite()
    }
    val fin = withFinalisedTupleFields(ti)
    if (fin !== ti) pd.replaceTypeInstance(fin)
}

/** [ti] with each tuple field that is not 'ref' made 'cmp' if its type can hold an object with identity (else unmarked), also in type arguments; [ti] itself if nothing changes */
internal fun withFinalisedTupleFields(ti: TypeInstance): TypeInstance = when (ti) {
    is TupleTypeInstanceSimple -> {
        val fields = ti.typeArguments.map { ta ->
            val ft = withFinalisedTupleFields(ta.type)
            val chrs = when {
                ta.isReference && ft.canHoldObject && ft.canHoldAnything.not() -> ta.characteristics
                else -> compositeIfCanHoldObject(ft)
            }
            if (ft === ta.type && chrs == ta.characteristics) ta else TypeArgumentNamedSimple(ta.name, ft, chrs)
        }
        if (fields.indices.all { fields[it] === ti.typeArguments[it] }) ti else TupleTypeInstanceSimple(ti.namespace, fields, ti.isNullable)
    }

    is TypeInstanceSimple -> {
        val args = ti.typeArguments.map { ta ->
            val t = withFinalisedTupleFields(ta.type)
            if (t === ta.type) ta else TypeArgumentSimple(t)
        }
        if (args.indices.all { args[it] === ti.typeArguments[it] }) ti
        else TypeInstanceSimple(ti.contextQualifiedTypeName, ti.namespace, ti.qualifiedOrImportedTypeName, args, ti.isNullable)
    }

    else -> ti
}

@TypeModelDslMarker
open class TypeNamespaceBuilder(
    val qualifiedName: QualifiedName,
    imports: List<Import>,
    open val _namespace: TypesNamespaceAbstract = TypesNamespaceSimple(qualifiedName, import = imports) //TODO: open for GrammarTypeNamespaceBuilder, remove open when GrammarTypeNamespaceBuilder is gone
) {

    //protected open val _namespace = TypesNamespaceSimple(qualifiedName, import = imports)
    private val _typeReferences = mutableListOf<TypeInstanceArgBuilder>()
    private val _assocBuilders = mutableListOf<AssociationBuilder>()

    fun imports(vararg imports: String) {
        imports.forEach { _namespace.addImport(Import(it)) }
    }

    internal fun special(typeName: String, implementation: KClass<*>? = null) {
        _namespace.findOwnedSpecialTypeOrCreate(SimpleName(typeName))
            .also { (it as TypeDefinitionSimpleAbstract).implementation = implementation }
    }

    @JvmOverloads //ensure the Java has overloads using the default values
    fun singleton(typeName: String, implementation: KClass<*>? = null): SingletonType =
        _namespace.findOwnedSingletonTypeOrCreate(SimpleName(typeName))
            .also { (it as TypeDefinitionSimpleAbstract).implementation = implementation }

    @JvmOverloads //ensure the Java has overloads using the default values
    fun primitive(typeName: String, implementation: KClass<*>? = null, init: PrimitiveTypeBuilder.() -> Unit = {}): PrimitiveType {
        val bldr = PrimitiveTypeBuilder(_namespace, _typeReferences, SimpleName(typeName))
        bldr.init()
        return bldr.build().also {
            (it as TypeDefinitionSimpleAbstract).implementation = implementation
        }
    }

    @JvmOverloads //ensure the Java has overloads using the default values
    fun value(typeName: String, implementation: KClass<*>? = null, init: ValueTypeBuilder.() -> Unit = {}) {
        val b = ValueTypeBuilder(_namespace, _typeReferences, SimpleName(typeName))
        b.init()
        b.build().also { (it as TypeDefinitionSimpleAbstract).implementation = implementation }
    }

    @JvmOverloads //ensure the Java has overloads using the default values
    fun interface_(typeName: String, implementation: KClass<*>? = null, init: InterfaceTypeBuilder.() -> Unit = {}): InterfaceType {
        val b = InterfaceTypeBuilder(_namespace, _typeReferences, SimpleName(typeName))
        b.init()
        return b.build().also { (it as TypeDefinitionSimpleAbstract).implementation = implementation }
    }

    @JvmOverloads //ensure the Java has overloads using the default values
    /**
     * an enum type; [implementation] binds it to a Kotlin enum class, [literalImplementation] gives the Kotlin constant
     * of each literal whose constant has another name (BT1, e.g. 'in' -> 'in_')
     */
    fun enum(
        typeName: String, literals: List<String>, implementation: KClass<*>? = null, literalImplementation: Map<String, String> = emptyMap(),
        init: EnumTypeBuilder.() -> Unit = {}
    ): EnumType {
        val b = EnumTypeBuilder(_namespace, SimpleName(typeName), literals)
        b.init()
        return b.build().also {
            when (implementation) {
                null -> check(literalImplementation.isEmpty()) { "Enum type '$typeName': a literal implementation map needs an implementation class" }
                else -> (it as EnumTypeSimple).setImplementation(implementation, literalImplementation)
            }
        }
//        _namespace.findOwnedEnumTypeOrCreate(SimpleName(typeName), literals)
//            .also { (it as TypeDefinitionSimpleAbstract).implementation = implementation }
    }

    @JvmOverloads //ensure the Java has overloads using the default values
    fun collection(typeName: String, typeParams: List<String>, implementation: KClass<*>? = null, init: CollectionTypeBuilder.() -> Unit = {}): CollectionType {
        val tParams = typeParams.map { tp -> TypeParameterSimple(SimpleName(tp)) }
        val b = CollectionTypeBuilder(_namespace, _typeReferences, SimpleName(typeName), tParams)
        b.init()
        return b.build().also {
            (it as TypeDefinitionSimpleAbstract).implementation = implementation
        }
//        _namespace.findOwnedCollectionTypeOrCreate(SimpleName(typeName)).also {
//            (it as TypeDefinitionSimpleAbstract).implementation = implementation
//            (it.typeParameters as MutableList).addAll(typeParams.map { tp -> TypeParameterSimple(SimpleName(tp)) })
//        }
    }

    /**
     * create a list type of the indicated typeName
     * if typeName is not already defined, it will be defined as an DataType
     */
    /*
        fun listTypeOf(elementTypeName: String): TypeInstance {
            return collectionTypeOf(SimpleTypeModelStdLib.List.name, elementTypeName)
        }

        fun listSeparatedType(itemType: TypeDefinition, separatorType: TypeDefinition): TypeInstance {
            val collType = SimpleTypeModelStdLib.ListSeparated
            return collectionType(collType, listOf(itemType.instance(), separatorType.instance()))
        }

        fun listSeparatedTypeOf(itemTypeName: String, separatorTypeName: String): TypeInstance {
            val collType = SimpleTypeModelStdLib.ListSeparated
            val itemType = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(itemTypeName) ?: _namespace.findOrCreateElementTypeNamed(itemTypeName)
            val separatorType = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(separatorTypeName) ?: _namespace.findOrCreateElementTypeNamed(separatorTypeName)
            return collectionType(collType, listOf(itemType.instance(), separatorType.instance()))
        }
    */

    @JvmOverloads //ensure the Java has overloads using the default values
    fun data(typeName: String, implementation: KClass<*>? = null, init: DataTypeBuilder.() -> Unit = {}): DataType {
        val b = DataTypeBuilder(_namespace, _typeReferences, SimpleName(typeName))
        b.init()
        val et = b.build().also { (it as TypeDefinitionSimpleAbstract).implementation = implementation }
        return et
    }

    fun union(typeName: String, init: SubtypeListBuilder.() -> Unit): UnionType {
        val b = SubtypeListBuilder(_namespace, _typeReferences)
        b.init()
        val stu = b.build()
        val t = _namespace.findOwnedUnionTypeOrCreate(SimpleName(typeName)) { _ -> }
        stu.forEach { t.addAlternative(it) }
        return t
    }

    fun association(init: AssociationBuilder.() -> Unit) {
        val b = AssociationBuilder(_namespace, _typeReferences)
        b.init()
        _assocBuilders.add(b)
    }

    open fun build(): Pair<TypesNamespace, List<AssociationBuilder>> {
        return Pair(_namespace, _assocBuilders)
    }
}

@TypeModelDslMarker
class AssociationBuilder(
    protected val _namespace: TypesNamespace,
    protected val _typeReferences: MutableList<TypeInstanceArgBuilder>
) {

    companion object {
        data class AssocEnd(
            val endTypeName: String,
            val characteristics: Set<PropertyCharacteristic>,
            val endName: String,
            val isNullable: Boolean,
            val collectionTypeName: String?,
            val byEvaluation: ((PropertyDeclaration) -> ((Any) -> Any?)?)? = null,
            val byEvaluationSuspend: ((PropertyDeclaration) -> (suspend (Any) -> Any?)?)? = null,
            val ownedByAssociation: Boolean = false
        )
    }

    val CMP = PropertyCharacteristic.COMPOSITE
    val REF = PropertyCharacteristic.REFERENCE
    val VAL = PropertyCharacteristic.READ_ONLY
    val VAR = PropertyCharacteristic.READ_WRITE
    val STR = PropertyCharacteristic.STORED
    val DER = PropertyCharacteristic.DERIVED

    private val _ends = mutableListOf<AssocEnd>()

    fun end(
        possiblyQualifiedTypeName: String,
        characteristics: Set<PropertyCharacteristic>,
        endName: String,
        isNullable: Boolean = false,
        collectionTypeName: String? = null,
        byEvaluation: ((PropertyDeclaration) -> ((Any) -> Any?)?)? = null,
        ownedByAssociation: Boolean = false
    ) {
        _ends.add(AssocEnd(possiblyQualifiedTypeName, characteristics, endName, isNullable, collectionTypeName, byEvaluation, ownedByAssociation = ownedByAssociation))
    }

    fun endSuspend(
        possiblyQualifiedTypeName: String,
        characteristics: Set<PropertyCharacteristic>,
        endName: String,
        isNullable: Boolean = false,
        collectionTypeName: String? = null,
        byEvaluation: ((PropertyDeclaration) -> (suspend (Any) -> Any?)?)? = null,
        ownedByAssociation: Boolean = false
    ) {
        _ends.add(AssocEnd(possiblyQualifiedTypeName, characteristics, endName, isNullable, collectionTypeName, byEvaluationSuspend = byEvaluation, ownedByAssociation = ownedByAssociation))
    }

    fun build(): List<PropertyDeclaration> {
        val assocEnds = mutableListOf<AssociationEnd>()
        for (i in _ends.indices) {
            val thisEnd = _ends[i]
            val endName = PropertyName(thisEnd.endName)
            val endType = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(thisEnd.endTypeName.asPossiblyQualifiedName) as DataType?
                ?: error("The Association end '${thisEnd.endTypeName}' is not defined")
            val isNullable = thisEnd.isNullable
            val collectionTypeName = thisEnd.collectionTypeName?.asPossiblyQualifiedName
            val characteristics = thisEnd.characteristics
            val navigable = true //TODO
            val ae = AssociationEnd(endName, endType, isNullable, collectionTypeName, characteristics, navigable, thisEnd.ownedByAssociation)
            ae.byEvaluation = thisEnd.byEvaluation
            ae.byEvaluationSuspend = thisEnd.byEvaluationSuspend
            assocEnds.add(ae)
        }
        val props = _namespace.findOwnedAssociationForEndOrCreate(assocEnds)
        return props
    }
}

@TypeModelDslMarker
abstract class StructuredTypeBuilder(
    protected val _namespace: TypesNamespace,
    protected val _typeReferences: MutableList<TypeInstanceArgBuilder>
) {
    protected abstract val _structuredType: StructuredType

    val CON = PropertyCharacteristic.CONSTRUCTOR
    val IDY = PropertyCharacteristic.IDENTITY

    val CMP = PropertyCharacteristic.COMPOSITE
    val REF = PropertyCharacteristic.REFERENCE
    val VAL = PropertyCharacteristic.READ_ONLY
    val VAR = PropertyCharacteristic.READ_WRITE
    val STR = PropertyCharacteristic.STORED
    val DER = PropertyCharacteristic.DERIVED

    @JvmOverloads //ensure the Java has overloads using the default values
    fun <T : Any, V> propertyOfWithBinding(
        characteristics: Set<PropertyCharacteristic>,
        propertyName: String,
        typeName: String,
        isNullable: Boolean = false,
        accessor: ((self: T) -> V)? = null,
        mutator: ((self: T, value: V?) -> Unit)? = null,
        accessorSuspend: (suspend (self: T) -> V?)? = null,
        mutatorSuspend: (suspend (self: T, value: V?) -> Unit)? = null,
        kotlinHoldsReference: Boolean = false,
        init: TypeArgumentBuilder.() -> Unit = {}
    ): PropertyDeclaration {
        val tab = TypeArgumentBuilder(_structuredType, _namespace)
        tab.init()
        val targs = tab.build()
        //val ti = _namespace.createTypeInstance(_structuredType.qualifiedName, typeName.asPossiblyQualifiedName, targs, isNullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _structuredType, targs, isNullable)
        return _structuredType.appendPropertyStored(PropertyName(propertyName), ti, characteristics).also {
            (it as PropertyDeclarationStored).accessor = accessor as ((self: Any) -> Any?)?
            (it as PropertyDeclarationStored).mutator = mutator as ((self: Any, value: Any?) -> Unit)?
            (it as PropertyDeclarationStored).accessorSuspend = accessorSuspend as (suspend (self: Any) -> Any?)?
            (it as PropertyDeclarationStored).mutatorSuspend = mutatorSuspend as (suspend (self: Any, value:Any?) -> Unit)?
            setKotlinHoldsReference(it, kotlinHoldsReference)
        }
    }

    fun propertyOf(
        characteristics: Set<PropertyCharacteristic>,
        propertyName: String,
        typeName: String,
        isNullable: Boolean = false,
        kotlinHoldsReference: Boolean = false,
        init: TypeArgumentBuilder.() -> Unit = {}
    ): PropertyDeclaration = propertyOfWithBinding<Any,Any>(
        characteristics, propertyName, typeName, isNullable,
        null,null,null,null,
        kotlinHoldsReference = kotlinHoldsReference,
        init = init
    )

    fun <T : Any, V> propertyPrimitive(
        propertyName: String,
        typeName: String,
        isNullable: Boolean = false,
        description: String = "",
        accessor: ((self: T) -> V),
        init: TypeArgumentBuilder.() -> Unit = {}
    ): PropertyDeclaration {
        val tab = TypeArgumentBuilder(_structuredType, _namespace)
        tab.init()
        val targs = tab.build()
        //val ti = _namespace.createTypeInstance(_structuredType.qualifiedName, typeName.asPossiblyQualifiedName, targs, isNullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _structuredType, targs, isNullable)
        return _structuredType.appendPropertyPrimitive(PropertyName(propertyName), ti, description).also {
            (it as PropertyDeclarationPrimitive).accessor = accessor as ((self: Any) -> Any?)?
        }
    }

    fun <T : Any, V> propertyPrimitiveSuspend(
        propertyName: String,
        typeName: String,
        isNullable: Boolean = false,
        description: String = "",
        accessor: (suspend (self: T) -> V)? = null,
        init: TypeArgumentBuilder.() -> Unit = {}
    ): PropertyDeclaration {
        val tab = TypeArgumentBuilder(_structuredType, _namespace)
        tab.init()
        val targs = tab.build()
        //val ti = _namespace.createTypeInstance(_structuredType.qualifiedName, typeName.asPossiblyQualifiedName, targs, isNullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _structuredType, targs, isNullable)
        return _structuredType.appendPropertyPrimitive(PropertyName(propertyName), ti, description).also {
            (it as PropertyDeclarationPrimitive).accessorSuspend = accessor as (suspend (self: Any) -> Any?)?
        }
    }

    fun propertyPrimitiveType(propertyName: String, typeName: String, isNullable: Boolean): PropertyDeclaration =
        property(propertyName, this._namespace.createTypeInstance(_structuredType.qualifiedName, typeName.asPossiblyQualifiedName, emptyList(), isNullable))

    fun propertyListTypeOf(propertyName: String, dataTypeName: String, nullable: Boolean): PropertyDeclaration =
        propertyListType(propertyName, nullable) {
            ref(dataTypeName)
        }

    fun propertyListType(propertyName: String, isNullable: Boolean, init: TypeInstanceArgBuilder.() -> Unit): PropertyDeclaration {
        val collType = StdLibDefault.List.qualifiedName
        val tb = TypeInstanceArgBuilder(this._structuredType, this._namespace, collType, isNullable, _typeReferences)
        tb.init()
        _typeReferences.add(tb)
        val tu = tb.build()
        return property(propertyName, tu)
    }

    // ListSeparated
    fun propertyListSeparatedTypeOf(propertyName: String, itemTypeName: String, separatorTypeName: String, isNullable: Boolean): PropertyDeclaration {
        val itemType = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(itemTypeName.asPossiblyQualifiedName) ?: _namespace.findOwnedDataTypeOrCreate(SimpleName(itemTypeName))
        val separatorType = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(separatorTypeName.asPossiblyQualifiedName) ?: _namespace.findOwnedDataTypeOrCreate(SimpleName(separatorTypeName))
        val collType = StdLibDefault.ListSeparated
        // ListSeparated<E, I, S>, E the join of the item and separator types
        val propType = collType.type(listOf(itemType.type().join(separatorType.type()).asTypeArgument, itemType.type().asTypeArgument, separatorType.type().asTypeArgument), isNullable)
        return property(propertyName, propType)
    }

    fun propertyListSeparatedType(propertyName: String, isNullable: Boolean, init: TypeInstanceArgBuilder.() -> Unit): PropertyDeclaration {
        val collType = StdLibDefault.ListSeparated.qualifiedName
        val tb = TypeInstanceArgBuilder(this._structuredType, this._namespace, collType, isNullable, _typeReferences)
        tb.init()
        _typeReferences.add(tb)
        val tu = tb.build()
        return property(propertyName, tu)

        // val propType = collType.type(listOf(itemType.type().asTypeArgument, separatorType.type().asTypeArgument), isNullable)
        // return property(propertyName, propType)
    }

    // Tuple
    fun propertyListOfTupleType(propertyName: String, isNullable: Boolean, init: TypeInstanceArgNamedBuilder.() -> Unit = {}): PropertyDeclaration {
        val tt = StdLibDefault.TupleType
        val b = TypeInstanceArgNamedBuilder(this._structuredType, this._namespace, tt, isNullable, _typeReferences)
        b.init()
        val tti = b.build()
        val collType = StdLibDefault.List
        val t = collType.type(listOf(tti.asTypeArgument))
        return property(propertyName, t)
    }

    fun propertyTupleType(propertyName: String, isNullable: Boolean, init: TypeInstanceArgNamedBuilder.() -> Unit): PropertyDeclaration {
        val tt = StdLibDefault.TupleType
        val b = TypeInstanceArgNamedBuilder(this._structuredType, this._namespace, tt, isNullable, _typeReferences)
        b.init()
        val tti = b.build()
        return property(propertyName, tti)
    }

    /*
        fun propertyUnionType(propertyName: String,  typeName: String, isNullable: Boolean, init: SubtypeListBuilder.() -> Unit): PropertyDeclaration {
            val b = SubtypeListBuilder(_namespace, _typeReferences)
            b.init()
            val stu = b.build()
            val t = _namespace.findOwnedOrCreateUnionType(SimpleName(typeName))
            stu.forEach { t.addAlternative(it) }
            return property(propertyName, t.type(emptyList(), isNullable))
        }
    */
    fun propertyDataTypeOf(propertyName: String, typeName: String, isNullable: Boolean): PropertyDeclaration {
        val pqn = typeName.asPossiblyQualifiedName
        val t = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(pqn)
            ?: _namespace.findOwnedDataTypeOrCreate(pqn.simpleName)
        val ti = t.type(isNullable = isNullable)  //_namespace.createTypeInstance(null, elementTypeName.asPossiblyQualifiedName, emptyList(), isNullable)
        return property(propertyName, ti)
    }

    fun propertyUnionTypeOf(propertyName: String, typeName: String, isNullable: Boolean): PropertyDeclaration {
        val pqn = typeName.asPossiblyQualifiedName
        val t = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(pqn)
            ?: _namespace.findOwnedUnionTypeOrCreate(pqn.simpleName) { ut ->
                // alternatives added later!
            }
        val ti = t.type(isNullable = isNullable)  //_namespace.createTypeInstance(null, elementTypeName.asPossiblyQualifiedName, emptyList(), isNullable)
        return property(propertyName, ti)
    }

    fun propertyByEvaluation(
        propertyName: String,
        typeName: String,
        isNullable: Boolean = false,
        description: String = "",
        typeArguments: TypeArgumentBuilder.() -> Unit = {}
    ): PropertyDeclaration {
        val tab = TypeArgumentBuilder(_structuredType, _namespace)
        tab.typeArguments()
        val btargs = tab.build()
        val targs = btargs
        //val ti = _namespace.createTypeInstance(_structuredType.qualifiedName, typeName.asPossiblyQualifiedName, targs, isNullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _structuredType, targs, isNullable)
        return _structuredType.appendPropertyPrimitive(PropertyName(propertyName), ti, description)
    }

    /**
     * a stored property that owns the objects it holds ('cmp'); 'cmp' is removed when the domain is built
     * if the type cannot hold an object with identity (a value, TP4), see [finaliseBuilderComposite]
     * (the type may not resolve yet, e.g. std is imported when the domain is built)
     */
    // as the properties of the types generated from a grammar: 'cmp' if the type can hold an object (see finaliseBuilderComposite), and 'var'
    fun property(propertyName: String, typeUse: TypeInstance): PropertyDeclaration {
        val characteristics = setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.READ_WRITE)
        return _structuredType.appendPropertyStored(PropertyName(propertyName), typeUse, characteristics).also {
            (it as? PropertyDeclarationAbstract)?.metaInfo?.set(META_INFO_BUILDER_COMPOSITE, "true")
        }
    }

    fun methodPrimitive(
        methodName: String,
        returnTypeName: String,
        isNullable: Boolean = false,
        //returnTypeTypeArguments: TypeArgumentBuilder.() -> Unit = {},
        init: MethodParameterBuilder.() -> Unit = {}
    ): MethodDefinitionPrimitive {
        val pb = MethodParameterBuilder(_namespace, _structuredType, methodName, returnTypeName, isNullable)
        pb.init()
        return pb.build()
    }

    fun methodPrimitiveSuspend(
        methodName: String,
        returnTypeName: String,
        isNullable: Boolean = false,
        //returnTypeTypeArguments: TypeArgumentBuilder.() -> Unit = {},
        init: MethodParameterBuilder.() -> Unit = {}
    ): MethodDefinitionPrimitive {
        val bldr = MethodParameterBuilder(_namespace, _structuredType, methodName, returnTypeName, isNullable)
        bldr.init()
        return bldr.build()
    }
}

/*
@TypeModelDslMarker
class TupleTypeBuilder(
    protected val _namespace: TypeNamespace,
    protected val _typeReferences: MutableList<TypeInstanceArgBuilder>
) {

    fun propertyPrimitiveType(propertyName: String, typeName: String, isNullable: Boolean): PropertyDeclaration =
        property(propertyName, this._namespace.createTypeInstance(_structuredType, typeName.asPossiblyQualifiedName, emptyList(), isNullable))


    fun build(): TupleType {
        return _structuredType
    }
}
*/

@TypeModelDslMarker
class PrimitiveTypeBuilder(
    private val _namespace: TypesNamespace,
    private val _typeReferences: MutableList<TypeInstanceArgBuilder>,
    _name: SimpleName
) {

    private val _type = _namespace.findOwnedPrimitiveTypeOrCreate(_name)

    // a primitive type has no supertypes (TD4 b, David 2026-12-01): semantically complex, not needed, and not in the types DSL

    //TODO
    /*
    fun constructor_(init: ConstructorBuilder.() -> Unit) {
        val b = ConstructorBuilder(_namespace, _type, _typeReferences)
        b.init()
        val info = b.build()

        (_type as PrimitiveTypeSimple).addConstructor(info.parameters)
    }
*/
    fun derivedPropertyOf(
        propertyName: String,
        typeName: String,
        isNullable: Boolean = false,
        accessor: ((self: Any?) -> Any?)? = null,
        init: TypeArgumentBuilder.() -> Unit = {}
    ): PropertyDeclaration {
        val tab = TypeArgumentBuilder(_type, _namespace)
        tab.init()
        val targs = tab.build()
        //val ti = _namespace.createTypeInstance(_type.qualifiedName, typeName.asPossiblyQualifiedName, targs, isNullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _type, targs, isNullable)
        return _type.appendPropertyDerived(PropertyName(propertyName), ti, "", "").also {
            (it as PropertyDeclarationDerived).accessor = accessor
        }
    }

    fun derivedPropertyOfSuspend(
        propertyName: String,
        typeName: String,
        isNullable: Boolean = false,
        accessor: (suspend (self: Any?) -> Any?)? = null,
        init: TypeArgumentBuilder.() -> Unit = {}
    ): PropertyDeclaration {
        val tab = TypeArgumentBuilder(_type, _namespace)
        tab.init()
        val targs = tab.build()
        // val ti = _namespace.createTypeInstance(_type.qualifiedName, typeName.asPossiblyQualifiedName, targs, isNullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _type, targs, isNullable)
        return _type.appendPropertyDerived(PropertyName(propertyName), ti, "", "").also {
            (it as PropertyDeclarationDerived).accessorSuspend = accessor
        }
    }

    fun methodPrimitive(
        methodName: String,
        returnTypeName: String,
        isNullable: Boolean = false,
        // returnTypeTypeArguments: TypeArgumentBuilder.() -> Unit = {},
        init: MethodParameterBuilder.() -> Unit = {}
    ): MethodDefinitionPrimitive {
        val pb = MethodParameterBuilder(_namespace, _type, methodName, returnTypeName, isNullable)
        pb.init()
        return pb.build()
    }

    fun methodPrimitiveSuspend(
        methodName: String,
        returnTypeName: String,
        isNullable: Boolean = false,
        // returnTypeTypeArguments: TypeArgumentBuilder.() -> Unit = {},
        init: MethodParameterBuilder.() -> Unit = {}
    ): MethodDefinitionPrimitive {
        val bldr = MethodParameterBuilder(_namespace, _type, methodName, returnTypeName, isNullable)
        bldr.init()
        return bldr.build()
    }

    fun build(): PrimitiveType {
        return _type
    }

}

@TypeModelDslMarker
class ValueTypeBuilder(
    _namespace: TypesNamespace,
    _typeReferences: MutableList<TypeInstanceArgBuilder>,
    _name: SimpleName
) : StructuredTypeBuilder(_namespace, _typeReferences) {

    private val _type = _namespace.findOwnedValueTypeOrCreate(_name) as ValueType
    override val _structuredType: StructuredType get() = _type

    /*
    fun supertypes(vararg superTypes: String) {
        superTypes.forEach {
            val pqn = it.asPossiblyQualifiedName
            val ti = _namespace.createTypeInstance(_type, pqn, emptyList(), false)
            _type.addSupertype(ti)
        }
    }
*/
    fun supertype(typeDeclarationName: String, init: TypeInstanceArgBuilder.() -> Unit = {}) {
        val pqn = typeDeclarationName.asPossiblyQualifiedName
        val tb = TypeInstanceArgBuilder(this._structuredType, this._namespace, pqn, false, _typeReferences)
        tb.init()
        val ti = tb.build()
        _type.addSupertype(ti)
    }

    fun constructor_(init: ConstructorBuilder.() -> Unit) {
        val b = ConstructorBuilder(_namespace, _type, _typeReferences)
        b.init()
        val info = b.build()
        (_type as ValueTypeSimple).addConstructor(info.parameters).also {
            (it as ConstructorDefinitionSimple).execution = info.execution
            (it as ConstructorDefinitionSimple).executionSuspend = info.executionSuspend
        }
    }

    fun build(): ValueType {
        return _type
    }

}

@TypeModelDslMarker
class InterfaceTypeBuilder(
    _namespace: TypesNamespace,
    _typeReferences: MutableList<TypeInstanceArgBuilder>,
    _name: SimpleName
) : StructuredTypeBuilder(_namespace, _typeReferences) {

    private val _type = _namespace.findOwnedInterfaceTypeOrCreate(_name) as InterfaceType
    override val _structuredType: StructuredType get() = _type

    fun typeParameters(vararg parameters: String) {
        (_type.typeParameters as MutableList).addAll(parameters.map { TypeParameterSimple(SimpleName(it)) })
    }

    /** W17: make it a value interface ('value interface N') */
    fun isValue(value: Boolean = true) {
        _type.isValue = value
    }

    /*
        fun supertypes(vararg superTypes: String) {
            superTypes.forEach {
                val pqn = it.asPossiblyQualifiedName
                val ti = _namespace.createTypeInstance(_type, pqn, emptyList(), false)
                _type.addSupertype(ti)
            }
        }
    */
    fun supertype(typeDeclarationName: String, init: TypeInstanceArgBuilder.() -> Unit = {}) {
        val pqn = typeDeclarationName.asPossiblyQualifiedName
        val tb = TypeInstanceArgBuilder(this._structuredType, this._namespace, pqn, false, _typeReferences)
        tb.init()
        val ti = tb.build()
        _type.addSupertype(ti)
    }

    fun subtypes(vararg elementTypeName: String) {
        elementTypeName.forEach {
            val pqn = it.asPossiblyQualifiedName
            val ti = _namespace.createTypeInstance(_type.qualifiedName, pqn, emptyList(), false)
            _type.addSubtype(ti)
            val supType = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(_type.qualifiedName)!!.type()
            (_namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(pqn) as DataType?)?.addSupertype(supType)
        }
    }

    fun build(): InterfaceType {
        return _type
    }

}

@TypeModelDslMarker
class EnumTypeBuilder(
    _namespace: TypesNamespace,
    _name: SimpleName,
    _literals: List<String>
) {
    private val _type = _namespace.findOwnedEnumTypeOrCreate(_name, _literals) as EnumType

    fun build(): EnumType {
        return _type
    }
}

@TypeModelDslMarker
class CollectionTypeBuilder(
    _namespace: TypesNamespace,
    _typeReferences: MutableList<TypeInstanceArgBuilder>,
    _name: SimpleName,
    _typeParams: List<TypeParameter>
) : StructuredTypeBuilder(_namespace, _typeReferences) {

    private val _type = _namespace.findOwnedCollectionTypeOrCreate(_name, _typeParams)
    override val _structuredType: StructuredType get() = _type

    fun typeParameters(vararg parameters: String) {
        (_type.typeParameters as MutableList).addAll(parameters.map { TypeParameterSimple(SimpleName(it)) })
    }

    fun supertypes(vararg superTypes: String) {
        superTypes.forEach {
            val pqn = it.asPossiblyQualifiedName
            val ti = _namespace.createTypeInstance(_type.qualifiedName, pqn, emptyList(), false)
            _type.addSupertype(ti)
        }
    }

    fun supertype(typeDeclarationName: String, init: TypeInstanceArgBuilder.() -> Unit = {}) {
        val pqn = typeDeclarationName.asPossiblyQualifiedName
        val tb = TypeInstanceArgBuilder(this._structuredType, this._namespace, pqn, false, _typeReferences)
        tb.init()
        val ti = tb.build()
        _type.addSupertype(ti)
    }

    fun constructor_(init: ConstructorBuilder.() -> Unit) {
        val b = ConstructorBuilder(_namespace, _type, _typeReferences)
        b.init()
        val info = b.build()
        (_type as DataTypeSimple).addConstructor(info.parameters).also {
            (it as ConstructorDefinitionSimple).execution = info.execution
            (it as ConstructorDefinitionSimple).executionSuspend = info.executionSuspend
        }
    }

    fun build(): CollectionType {
        return _type
    }
}

@TypeModelDslMarker
class DataTypeBuilder(
    _namespace: TypesNamespace,
    _typeReferences: MutableList<TypeInstanceArgBuilder>,
    _name: SimpleName
) : StructuredTypeBuilder(_namespace, _typeReferences) {

    private val _type = _namespace.findOwnedDataTypeOrCreate(_name) as DataType
    override val _structuredType: StructuredType get() = _type

    fun typeParameters(vararg parameters: String) {
        (_type.typeParameters as MutableList).addAll(parameters.map { TypeParameterSimple(SimpleName(it)) })
    }

    fun supertypes(vararg superTypes: String) {
        superTypes.forEach {
            val pqn = it.asPossiblyQualifiedName
            val ti = _namespace.createTypeInstance(_type.qualifiedName, pqn, emptyList(), false)
            _type.addSupertype(ti)
        }
    }

    fun supertype(typeDeclarationName: String, init: TypeInstanceArgBuilder.() -> Unit = {}) {
        val pqn = typeDeclarationName.asPossiblyQualifiedName
        val tb = TypeInstanceArgBuilder(this._structuredType, this._namespace, pqn, false, _typeReferences)
        tb.init()
        val ti = tb.build()
        _type.addSupertype(ti)
    }

    fun subtypes(vararg elementTypeName: String) {
        elementTypeName.forEach {
            val pqn = it.asPossiblyQualifiedName
            val ti = _namespace.createTypeInstance(_type.qualifiedName, pqn, emptyList(), false)
            _type.addSubtype(ti)
        }
    }

    fun constructor_(init: ConstructorBuilder.() -> Unit) {
        val b = ConstructorBuilder(_namespace, _type, _typeReferences)
        b.init()
        val info = b.build()
        (_type as DataTypeSimple).addConstructor(info.parameters).also {
            (it as ConstructorDefinitionSimple).execution = info.execution
            (it as ConstructorDefinitionSimple).executionSuspend = info.executionSuspend
        }
    }

    fun build(): DataType {
        return _type
    }

}

@TypeModelDslMarker
class ConstructorBuilder(
    val _namespace: TypesNamespace,
    private val _type: TypeDefinition,
    private val _typeReferences: MutableList<TypeInstanceArgBuilder>
) {
    companion object {
        class ConstructorInfo(
            val parameters: List<ParameterDeclaration>,
            val execution: ((args: List<*>) -> Any?)?,
            val executionSuspend: (suspend (args: List<*>) -> Any?)?
        )
    }

    val CMP = PropertyCharacteristic.COMPOSITE
    val REF = PropertyCharacteristic.REFERENCE
    val VAL = PropertyCharacteristic.READ_ONLY
    val VAR = PropertyCharacteristic.READ_WRITE
    val DER = PropertyCharacteristic.DERIVED
    val STR = PropertyCharacteristic.STORED

    private val _paramList = mutableListOf<ParameterDeclaration>()
    private var _execution: ((args: List<*>) -> Any?)? = null
    private var _executionSuspend: (suspend (args: List<*>) -> Any?)? = null

    fun <T:Any, V> parameter(
        characteristic: Set<PropertyCharacteristic>, name: String, typeName: String, nullable: Boolean = false,
        accessor: ((self: T) -> V)? = null,
        mutator: ((self: T, value: V) -> Unit)? = null,
        defaultValue: String? = null,
        kotlinHoldsReference: Boolean = false,
        typeArguments: TypeArgumentBuilder.() -> Unit = {}
    ) {
        val tab = TypeArgumentBuilder(_type, _namespace)
        tab.typeArguments()
        val targs = tab.build()
        //val ty = _namespace.createTypeInstance(_type.qualifiedName, typeName.asPossiblyQualifiedName, targs, nullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _type, targs, nullable)
        val prop = when {
            characteristic.isEmpty() -> null
            else -> when (_type) {
                is DataType, is ValueType -> {
                    // several constructors may set the same property
                    val (existing, conflict) = _type.existingConstructorPropertyOrConflict(PropertyName(name), ti, characteristic)
                    if (null != conflict) error(conflict)
                    existing ?: _type.appendPropertyStored(
                        PropertyName(name),
                        ti,
                        characteristic + PropertyCharacteristic.CONSTRUCTOR,
                        accessor = accessor as ((Any)->Any?)?,
                        mutator = mutator as ((Any, Any?)->Unit)?
                    )
                }
                else -> null
            }
        }
        when {
            null != prop -> setKotlinHoldsReference(prop, kotlinHoldsReference)
            kotlinHoldsReference -> error("Parameter '$name' of '${_type.name.value}': kotlinHoldsReference is only for a parameter that defines a 'ref' property")
        }
        _paramList.add(ParameterDefinitionSimple(TmParameterName(name), ti, defaultValue, prop))
    }
    /** [defaultValue] (an agl expression) is used when an object is created without this argument */
    fun parameter(
        characteristic: Set<PropertyCharacteristic>, name: String, typeName: String, nullable: Boolean = false, defaultValue: String? = null,
        kotlinHoldsReference: Boolean = false,
        typeArguments: TypeArgumentBuilder.() -> Unit = {}
    ) = parameter<Any,Any>(characteristic,name, typeName, nullable,null,null,defaultValue, kotlinHoldsReference, typeArguments)

    fun execution(value: (args: List<*>) -> Any?) {
        _execution = value
    }

    fun executionSuspend(value: suspend (args: List<*>) -> Any?) {
        _executionSuspend = value
    }

    fun build() = ConstructorInfo(_paramList, _execution, _executionSuspend)
}

@TypeModelDslMarker
class TypeInstanceArgBuilder(
    val context: TypeDefinition?,
    val _namespace: TypesNamespace,
    val possiblyQualifiedName: PossiblyQualifiedName,
    val nullable: Boolean,
    protected val _typeReferences: MutableList<TypeInstanceArgBuilder>
) {
    private val _args = mutableListOf<TypeArgument>()

    fun ref(possiblyQualifiedTypeDeclarationName: String, isNullable: Boolean = false, init: TypeInstanceArgBuilder.() -> Unit = {}) {
        val pqn = possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName
        val tb = TypeInstanceArgBuilder(context, _namespace, pqn, isNullable, _typeReferences)
        tb.init()
        val ti = tb.build()

//        val ti = when (pqn) {
//            is QualifiedName -> _namespace.createTypeInstance(context?.qualifiedName, possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName, emptyList(), nullable)
//            is SimpleName -> {
//                val tp = context?.typeParameters?.firstOrNull { it.name == pqn }
//                when {
//                    null == tp || null == context -> _namespace.createTypeInstance(context?.qualifiedName, possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName, emptyList(), nullable)
//                    else -> TypeParameterReference(context, tp.name)
//                }
//            }
//        }
        _args.add(ti.asTypeArgument)
    }

    /** a type argument that is a tuple type, e.g. tupleType { typeRef("id", "String", false) } for 'TupleType<id:String>' */
    fun tupleType(isNullable: Boolean = false, init: TypeInstanceArgNamedBuilder.() -> Unit) {
        val b = TypeInstanceArgNamedBuilder(context, _namespace, StdLibDefault.TupleType, isNullable, _typeReferences)
        b.init()
        _args.add(b.build().asTypeArgument)
    }

    /** a type argument that is the union of the alternatives given by [init], e.g. unionType(true) { typeRef("String"); tupleType { .. } } for '(String | TupleType<..>)?' */
    fun unionType(isNullable: Boolean = false, init: SubtypeListBuilder.() -> Unit) {
        val b = SubtypeListBuilder(_namespace, _typeReferences)
        b.init()
        _args.add(UnionTypeInstance(_namespace, b.build(), isNullable).asTypeArgument)
    }

    /** a type argument that is the union of the named types, e.g. union("A", "String") for 'A | String' (union types design, David 26 Dec 2026) */
    fun union(vararg alternativeTypeNames: String, nullable: Boolean = false) {
        val alts = alternativeTypeNames.map { TypeInstanceArgBuilder(context, _namespace, it.asPossiblyQualifiedName, false, _typeReferences).build() }
        _args.add(UnionTypeInstance(_namespace, alts, nullable).asTypeArgument)
    }

    /*
        fun unnamedSuperTypeOf(vararg subtypeNames: String) {
            val subtypes = subtypeNames.map { _namespace.createTypeInstance(context, it.asPossiblyQualifiedName, emptyList(), false) }
            val t = _namespace.findOwnedOrCreateUnionType(subtypes)
            _args.add(t.type(emptyList(), nullable).asTypeArgument)
        }

        fun unnamedSuperTypeOf(init: SubtypeListBuilder.() -> Unit) {
            val b = SubtypeListBuilder(_namespace, _typeReferences)
            b.init()
            val stu = b.build()
            val t = _namespace.findOwnedOrCreateUnionType(stu)
            _args.add(t.type(emptyList(), nullable).asTypeArgument)
        }
    */
    fun build(): TypeInstance {
        return when (possiblyQualifiedName) {
            is QualifiedName -> _namespace.createTypeInstance(context?.qualifiedName, possiblyQualifiedName, _args, nullable)
            is SimpleName -> {
                val tp = context?.typeParameters?.firstOrNull { it.name == possiblyQualifiedName }
                when {
                    null == tp -> _namespace.createTypeInstance(context?.qualifiedName, possiblyQualifiedName, _args, nullable)
                    else -> TypeParameterReference(context, tp.name, nullable)
                }
            }
        }

        //       return _namespace.createTypeInstance(context?.qualifiedName, this.possiblyQualifiedName, _args, nullable)
//        return type.type(_args, false)
    }
}

@TypeModelDslMarker
class TypeInstanceArgNamedBuilder(
    val context: TypeDefinition?,
    val _namespace: TypesNamespace,
    val type: TypeDefinition,
    val instanceIsNullable: Boolean,
    protected val _typeReferences: MutableList<TypeInstanceArgBuilder>
) {
    private val _args = mutableListOf<TypeArgumentNamed>()

    val CMP = PropertyCharacteristic.COMPOSITE
    val REF = PropertyCharacteristic.REFERENCE

    /** a tuple field [name] of type [typeName], [characteristics] 'cmp' or 'ref' if it holds objects with identity (TP5 b) */
    fun typeRef(name: String, typeName: String, isNullable: Boolean, characteristics: Set<PropertyCharacteristic> = emptySet()) {
        val t = _namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(typeName.asPossiblyQualifiedName)?.type(emptyList(), isNullable)
            ?: _namespace.createTypeInstance(context?.qualifiedName, typeName.asPossiblyQualifiedName, emptyList(), isNullable)
        val ta = TypeArgumentNamedSimple(PropertyName(name), t, characteristics)
        _args.add(ta)
    }

    /*
        fun unnamedSuperTypeOf(name: String, isNullable: Boolean, init: SubtypeListBuilder.() -> Unit) {
            val b = SubtypeListBuilder(_namespace, _typeReferences)
            b.init()
            val stu = b.build()
            val t = _namespace.findOwnedOrCreateUnionType(stu).type(emptyList(), isNullable)
            val ta = TypeArgumentNamedSimple(PropertyName(name), t)
            _args.add(ta)
        }
    */
    fun tupleType(name: String, isNullable: Boolean, init: TypeInstanceArgNamedBuilder.() -> Unit) {
        val tt = StdLibDefault.TupleType
        val b = TypeInstanceArgNamedBuilder(context, this._namespace, tt, isNullable, _typeReferences)
        b.init()
        val tti = b.build()
        val ta = TypeArgumentNamedSimple(PropertyName(name), tti)
        _args.add(ta)
    }

    fun build(): TypeInstance {
        return type.type(_args, instanceIsNullable)
    }
}

@TypeModelDslMarker
class TypeArgumentBuilder(
    private val _context: TypeDefinition?,
    private val _namespace: TypesNamespace
) {
    private val list = mutableListOf<TypeArgument>()
    fun typeArgument(possiblyQualifiedTypeDeclarationName: String, nullable: Boolean = false, typeArguments: TypeArgumentBuilder.() -> Unit = {}) {
        val tab = TypeArgumentBuilder(_context, _namespace)
        tab.typeArguments()
        val typeArgs = tab.build()
        //val tref = _namespace.createTypeInstance(_context, qualifiedTypeName.asPossiblyQualifiedName, typeArgs, false)

        val ti = possiblyQualifiedTypeDeclarationName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _context, typeArgs, nullable)

//        val pqn = possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName
//        val ti = when (pqn) {
//            is QualifiedName -> _namespace.createTypeInstance(_context?.qualifiedName, possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName, typeArgs, nullable)
//            is SimpleName -> {
//                val tp = _context?.typeParameters?.firstOrNull { it.name == pqn }
//                when {
//                    null == tp || null == _context -> _namespace.createTypeInstance(_context?.qualifiedName, possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName, typeArgs, nullable)
//                    else -> TypeParameterReference(_context, tp.name)
//                }
//            }
//        }
        list.add(ti.asTypeArgument)
    }

    /** the union type of the named types, e.g. unionTypeArgument("A", "String") for 'A | String' (union types design, David 26 Dec 2026) */
    fun unionTypeArgument(vararg alternativeTypeNames: String, nullable: Boolean = false) {
        val alts = alternativeTypeNames.map { it.asTypeParameterReferenceOrNewTypeInstance(_namespace, _context, emptyList(), false) }
        list.add(UnionTypeInstance(_namespace, alts, nullable).asTypeArgument)
    }

    fun build(): List<TypeArgument> {
        return list
    }
}

@TypeModelDslMarker
class SubtypeListBuilder(
    val _namespace: TypesNamespace,
    private val _typeReferences: MutableList<TypeInstanceArgBuilder>
) {

    val _subtypeList = mutableListOf<TypeInstance>()

    fun typeRef(typeName: String, isNullable: Boolean = false) {
        val pqn = typeName.asPossiblyQualifiedName
        val ti = //_namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(pqn)?.type() ?:
            _namespace.createTypeInstance(null, pqn, emptyList(), isNullable)
        _subtypeList.add(ti)
    }

    fun listType(isNullable: Boolean = false, init: TypeInstanceArgBuilder.() -> Unit) {
        val collType = StdLibDefault.List.qualifiedName
        val tb = TypeInstanceArgBuilder(null, this._namespace, collType, isNullable, _typeReferences)
        tb.init()
        _typeReferences.add(tb)
        val tu = tb.build()
        _subtypeList.add(tu)
    }

    fun listSeparatedType(isNullable: Boolean = false, init: TypeInstanceArgBuilder.() -> Unit) {
        val collType = StdLibDefault.ListSeparated.qualifiedName
        val tb = TypeInstanceArgBuilder(null, this._namespace, collType, isNullable, _typeReferences)
        tb.init()
        _typeReferences.add(tb)
        val tu = tb.build()
        _subtypeList.add(tu)
    }

    fun tupleType(isNullable: Boolean = false, init: TypeInstanceArgNamedBuilder.() -> Unit) {
        val tt = StdLibDefault.TupleType
        val b = TypeInstanceArgNamedBuilder(null, this._namespace, tt, isNullable, _typeReferences)
        b.init()
        val tti = b.build()
        _subtypeList.add(tti)
    }

    /*
        fun unionTypeOf(vararg subtypeNames: String) {
            val sts = subtypeNames.map { _namespace.findOwnedDataTypeOrCreate(SimpleName(it))!! }
            val t = _namespace.findOwnedOrCreateUnionType(sts.map { it.type() })
            _subtypeList.add(t.type())
        }

        fun unnamedSuperType(isNullable: Boolean = false, init: SubtypeListBuilder.() -> Unit) {
            val b = SubtypeListBuilder(_namespace, _typeReferences)
            b.init()
            val stu = b.build()
            val t = _namespace.findOwnedOrCreateUnionType(stu)
            _subtypeList.add(t.type(emptyList(), isNullable))
        }
    */
    fun build(): List<TypeInstance> = _subtypeList
}

@TypeModelDslMarker
class MethodParameterBuilder(
    val _namespace: TypesNamespace,
    private val _type: TypeDefinition,
    val methodName: String,
    private val _returnTypeName: String,
    private val _returnTypeIsNullable: Boolean
) {
    private var _description: String = ""
    private val _returnTypeArgs = mutableListOf<TypeArgument>()
    private val _paramList = mutableListOf<ParameterDeclaration>()
    private var _execution: ((self: Any, args: List<*>) -> Any?)? = null
    private var _executionSuspend: (suspend (self: Any, args: List<*>) -> Any?)? = null
    private var _executionTyped: ((self: TypedObject, args: List<TypedObject>) -> TypedObject)? = null
    private var _executionTypedSuspend: (suspend (self: TypedObject, args: List<TypedObject>) -> TypedObject)? = null

    fun returnTypeArgument(possiblyQualifiedTypeDeclarationName: String, nullable: Boolean = false, typeArguments: TypeArgumentBuilder.() -> Unit = {}) {
        val tab = TypeArgumentBuilder(_type, _namespace)
        tab.typeArguments()
        val typeArgs = tab.build()
        //val tref = _namespace.createTypeInstance(_context, qualifiedTypeName.asPossiblyQualifiedName, typeArgs, false)

        val ti = possiblyQualifiedTypeDeclarationName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _type, typeArgs, nullable)
//        val pqn = possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName
//        val ti = when (pqn) {
//            is QualifiedName -> _namespace.createTypeInstance(_type?.qualifiedName, possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName, typeArgs, nullable)
//            is SimpleName -> {
//                val tp = _type?.typeParameters?.firstOrNull { it.name == pqn }
//                when {
//                    null == tp || null == _type -> _namespace.createTypeInstance(_type?.qualifiedName, possiblyQualifiedTypeDeclarationName.asPossiblyQualifiedName, typeArgs, nullable)
//                    else -> TypeParameterReference(_type, tp.name)
//                }
//            }
//        }
        _returnTypeArgs.add(ti.asTypeArgument)
    }

    /** [defaultValue] not null makes the parameter optional (the argument may be left out) */
    fun parameter(name: String, typeName: String, nullable: Boolean = false, defaultValue: String? = null, typeArguments: TypeArgumentBuilder.() -> Unit = {}) {
        val tab = TypeArgumentBuilder(_type, _namespace)
        tab.typeArguments()
        val targs = tab.build()
        //val ty = _namespace.createTypeInstance(_type.qualifiedName, typeName.asPossiblyQualifiedName, targs, nullable)
        val ti = typeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _type, targs, nullable)
        _paramList.add(ParameterDefinitionSimple(TmParameterName(name), ti, defaultValue))
    }

    fun description(value: String) {
        _description = value
    }

    fun execution(value: (self: Any, args: List<*>) -> Any?) {
        _execution = value
    }

    fun executionSuspend(value: suspend (self: Any, args: List<*>) -> Any?) {
        _executionSuspend = value
    }

    /** see [MethodDefinition.executionTyped] */
    fun executionTyped(value: (self: TypedObject, args: List<TypedObject>) -> TypedObject) {
        _executionTyped = value
    }

    /** see [MethodDefinition.executionTypedSuspend] */
    fun executionTypedSuspend(value: suspend (self: TypedObject, args: List<TypedObject>) -> TypedObject) {
        _executionTypedSuspend = value
    }

    fun build(): MethodDefinitionPrimitive {
        val rti = _returnTypeName.asTypeParameterReferenceOrNewTypeInstance(_namespace, _type, _returnTypeArgs, _returnTypeIsNullable)
//        val ti = _namespace.createTypeInstance(
//            _type.qualifiedName,
//            _returnTypeName.asPossiblyQualifiedName,
//            _returnTypeArgs,
//            _returnTypeIsNullable
//        )

        return _type.appendMethodPrimitive(
            MethodName(methodName),
            _paramList,
            rti,
            _description
        ).also {
            (it as MethodDefinitionAbstract).execution = _execution
            (it as MethodDefinitionAbstract).executionSuspend = _executionSuspend
            (it as MethodDefinitionAbstract).executionTyped = _executionTyped
            (it as MethodDefinitionAbstract).executionTypedSuspend = _executionTypedSuspend
        }
    }
}

/**
 * sets the Kotlin binding's [PropertyDeclaration.kotlinHoldsReference] of [property]: only a 'ref' property may hold a Reference;
 * a property set by several constructors keeps the setting once given
 */
internal fun setKotlinHoldsReference(property: PropertyDeclaration, kotlinHoldsReference: Boolean) {
    val pd = property as? PropertyDeclarationStored ?: return
    if (kotlinHoldsReference.not()) return
    if (pd.isReference.not()) error("Property '${pd.owner.name.value}.${pd.name.value}': kotlinHoldsReference is only for a 'ref' property")
    pd.kotlinHoldsReference = true
}
