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

import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.objectgraph.api.ExternalGetter
import net.akehurst.language.objectgraph.api.Mapped
import net.akehurst.language.objectgraph.api.ObjectMapping
import net.akehurst.language.objectgraph.api.PrimitiveExecutor
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.PropertyDeclaration
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeArgumentNamedSimple
import kotlin.reflect.KMutableProperty1
import kotlin.time.Instant

/*
 * The mappings an ObjectGraphAccessorMutatorByReflection is made of (mapping redesign, stage S2).
 * They do what the accessor-mutator did before, in the same order: std values, the bindings given with the types builder,
 * the PrimitiveExecutor, then the ExternalGetter. Later stages replace the last two (D5, D7).
 */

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
 * The property accessors and mutators given with the types builder (stored on the property declarations).
 * A property with an accessor is handled even if the accessor gives null (the value is then not set);
 * a sync read of a property with only a suspend accessor gives null (D11 will change this).
 */
class BuilderBindingMapping : ObjectMapping {

    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> {
        val decl = property?.original ?: return Mapped.NotMine
        return when {
            null != decl.accessor -> Mapped.Handled(decl.accessor!!.invoke(obj))
            null != decl.accessorSuspend -> Mapped.Handled(null)
            else -> Mapped.NotMine
        }
    }

    override suspend fun getPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> {
        val decl = property?.original ?: return Mapped.NotMine
        return when {
            null != decl.accessor || null != decl.accessorSuspend -> Mapped.Handled(decl.accessorSuspend?.invoke(obj) ?: decl.accessor?.invoke(obj))
            else -> Mapped.NotMine
        }
    }

    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> {
        val decl = property?.original ?: return Mapped.NotMine
        return when {
            setByKProperty(obj, decl, value) -> Mapped.Handled(Unit)
            null != decl.mutator -> {
                decl.mutator!!.invoke(obj, value)
                Mapped.Handled(Unit)
            }
            null != decl.mutatorSuspend -> Mapped.Handled(Unit) // a sync set with only a suspend mutator does nothing
            else -> Mapped.NotMine
        }
    }

    override suspend fun setPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> {
        val decl = property?.original ?: return Mapped.NotMine
        return when {
            setByKProperty(obj, decl, value) -> Mapped.Handled(Unit)
            // a property may have only a non-suspend mutator
            null != decl.mutator || null != decl.mutatorSuspend -> {
                decl.mutatorSuspend?.invoke(obj, value) ?: decl.mutator?.invoke(obj, value)
                Mapped.Handled(Unit)
            }
            else -> Mapped.NotMine
        }
    }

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

/**
 * The PrimitiveExecutor of the accessor-mutator, for properties of types that declare them (to go, D5).
 * [typed] types a value it gives, as the accessor-mutator did; a handled value is a TypedObject.
 */
class PrimitiveExecutorMapping(
    val primitiveExecutor: PrimitiveExecutor,
    private val typed: (value: Any?, type: TypeInstance) -> TypedObject
) : ObjectMapping {

    override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> {
        if (null == property || null == typeDef) return Mapped.NotMine
        val r = primitiveExecutor.propertyValue(obj, typeDef, property.original) ?: return Mapped.NotMine
        return Mapped.Handled(typed(r.value, property.typeInstance))
    }

    // as before: a property the executor gives a value for is not set
    override fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> {
        if (null == property || null == typeDef) return Mapped.NotMine
        return when (primitiveExecutor.propertyValue(obj, typeDef, property.original)) {
            null -> Mapped.NotMine
            else -> Mapped.Handled(Unit)
        }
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
}
