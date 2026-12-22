/**
 * Copyright (C) 2019 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.kotlinx.komposite.common

import net.akehurst.kotlinx.komposite.api.KompositeException
import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.OptionHolder
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.expressions.processor.objectInstance
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimpleAbstract
import net.akehurst.language.types.builder.typesDomain
import kotlin.reflect.KClass

class DatatypeRegistry : TypesDomainSimpleAbstract() {

    companion object {
        const val LOOKUP_DEFINITION_OF_SINGLETON_NAMESPACE = "DefinitionOfSingletonNamespace"
        val KOTLIN_STD_STRING = """
            namespace kotlin {
                primitive Boolean
                primitive Byte
                primitive Short
                primitive Int
                primitive Long
                primitive Float
                primitive Double
                primitive String
            }
            namespace kotlin.collections {
                collection Array<E>
                collection Collection<E>
                collection List<E>
                collection Set<E>
                collection Map<K,V>
                collection EmptySet
            }
        """.trimIndent()

        val KOTLIN_STD_MODEL = typesDomain("kotlin-std",false, emptyList()) {
            namespace("kotlin", emptyList()) {
                primitive("Boolean")
                primitive("Byte")
                primitive("Short")
                primitive("Int")
                primitive("Long")
                primitive("Float")
                primitive("Double")
                primitive("String")
//                data("Pair") {
//                    constructor_ {
//                        parameter("first", "Any", false)
//                        parameter("second", "Any", false)
//                    }
//                }
                data("Any") {

                }
            }
            namespace("kotlin.collections", emptyList()) {
                collection("Array", listOf("E"))
                collection("Collection", listOf("E"))
                collection("List", listOf("E")) { supertype("Collection") }
                collection("Set", listOf("E")){ supertype("Collection") }
                collection("Map", listOf("K", "V"))
                collection("EmptySet", emptyList()){ supertype("Set") }
                collection("EmptyList", emptyList()){ supertype("List") }
                //TODO: need a java -> kotlin name mapping really, this is class java.util.SingletonList
                collection("SingletonList", emptyList()){ supertype("List") }
                collection("HashSet", emptyList()){ supertype("Set") }
                collection("LinkedHashSet", emptyList()){ supertype("Set") }
            }
        }
        //val TypeDeclaration.isKotlinArray get() = this.qualifiedName.value=="kotlin.collections.Array"
        //val TypeDeclaration.isKotlinList get() = this.qualifiedName.value=="kotlin.collections.List"
        //val TypeDeclaration.isKotlinSet get() = this.qualifiedName.value=="kotlin.collections.Set"
        //val TypeDeclaration.isKotlinMap get() = this.qualifiedName.value=="kotlin.collections.Map"

        val JAVA_STD = """
            namespace java.lang {
                primitive Boolean
                primitive Integer
                primitive Long
                primitive Float
                primitive Double
                primitive String
            }
    
            namespace java.util {
                collection Array<T>
				collection Collection<T>
				collection List<T>
                collection Set<T>
                collection Map<K,V>
            }
        """.trimIndent()

        val KOTLIN_TO_AGL = mapOf(
            "kotlin.Any" to StdLibDefault.AnyType.qualifiedTypeName.value,
            "kotlin.Unit" to StdLibDefault.NothingType.qualifiedTypeName.value,
            "kotlin.Boolean" to StdLibDefault.Boolean.qualifiedTypeName.value,
            "kotlin.String" to StdLibDefault.String.qualifiedTypeName.value,
            "kotlin.Int" to StdLibDefault.Integer.qualifiedTypeName.value,
            "kotlin.Double" to StdLibDefault.Real.qualifiedTypeName.value,
            "kotlin.Float" to StdLibDefault.Real.qualifiedTypeName.value,
            "kotlin.Pair" to StdLibDefault.Pair.qualifiedName.value,
            "kotlin.collections.Collection" to StdLibDefault.Collection.qualifiedName.value,
            "kotlin.collections.List" to StdLibDefault.List.qualifiedName.value,
            "kotlin.collections.Set" to StdLibDefault.Set.qualifiedName.value,
            "java.util.HashSet" to StdLibDefault.Set.qualifiedName.value,
            "java.util.LinkedHashSet" to StdLibDefault.Set.qualifiedName.value,
            "net.akehurst.language.collections.OrderedSet" to StdLibDefault.OrderedSet.qualifiedName.value,
            "net.akehurst.kotlinx.collections.Bag" to StdLibDefault.Bag.qualifiedName.value,
            "kotlin.collections.Map" to StdLibDefault.Map.qualifiedName.value,
            "java.util.HashMap" to StdLibDefault.Map.qualifiedName.value,
            "java.util.LinkedHashMap" to StdLibDefault.Map.qualifiedName.value,
            "java.lang.Exception" to StdLibDefault.Exception.qualifiedTypeName.value,
            "java.lang.RuntimeException" to StdLibDefault.Exception.qualifiedTypeName.value,
            "kotlin.Throwable" to StdLibDefault.Exception.qualifiedTypeName.value,
            "kotlin.Function1" to StdLibDefault.Lambda.qualifiedTypeName.value,
            "kotlin.Function2" to StdLibDefault.Lambda.qualifiedTypeName.value,
            "kotlin.Function3" to StdLibDefault.Lambda.qualifiedTypeName.value,
            "kotlin.Function4" to StdLibDefault.Lambda.qualifiedTypeName.value,
            "kotlin.Function5" to StdLibDefault.Lambda.qualifiedTypeName.value,
            "kotlin.Function6" to StdLibDefault.Lambda.qualifiedTypeName.value,
            // to handle lack of qualified names
            "Any" to StdLibDefault.AnyType.qualifiedTypeName.value,
            "Unit" to StdLibDefault.NothingType.qualifiedTypeName.value,
            "Boolean" to StdLibDefault.Boolean.qualifiedTypeName.value,
            "String" to StdLibDefault.String.qualifiedTypeName.value,
            "Int" to StdLibDefault.Integer.qualifiedTypeName.value,
            "Double" to StdLibDefault.Real.qualifiedTypeName.value,
            "Float" to StdLibDefault.Real.qualifiedTypeName.value,
            "Pair" to StdLibDefault.Pair.qualifiedName.value,
        )
    }

    override val name: SimpleName = SimpleName("registry")
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap())

    private val _primitiveMappers = mutableMapOf<KClass<*>, PrimitiveMapper<*, *>>()
    private val _lookupMappers = mutableMapOf<String, LookupMapper>()

    /**
     * An object for which lookup.toKey gives a key is not walked (written) by value,
     * it is written as (lookup.name, key) and found again, when read, by lookup.fromKey(key).
     * e.g. so that a definition owned by a singleton is found in that singleton rather than constructed again.
     */
    fun registerLookup(lookup: LookupMapper) {
        this._lookupMappers[lookup.name] = lookup
    }

    /** the (lookup name, key) for the value, if a registered lookup gives a key for it */
    fun lookupKeyFor(value: Any): Pair<String, String>? {
        for (lu in _lookupMappers.values) {
            val key = lu.toKey(value)
            if (null != key) return Pair(lu.name, key)
        }
        return null
    }

    fun lookupValueFor(lookupName: String, key: String): Any {
        val lu = _lookupMappers[lookupName] ?: throw KompositeException("No lookup registered with name '$lookupName'")
        return lu.fromKey(key) ?: throw KompositeException("Lookup '$lookupName' found nothing for key '$key'")
    }

    /**
     * Type definitions owned by a namespace that is a registered singleton (e.g. StdLibDefault)
     * are written by name, and looked up in that singleton when read.
     */
    fun registerLookupForDefinitionsOfSingletonNamespaces() {
        registerLookup(LookupMapper(
            name = LOOKUP_DEFINITION_OF_SINGLETON_NAMESPACE,
            toKey = { value ->
                when (value) {
                    is TypeDefinition -> {
                        val ns = value.namespace
                        val st = this.findTypeDeclarationByKClass(ns::class)
                        when (st) {
                            is SingletonType -> "${st.qualifiedName.value}#${value.name.value}"
                            else -> null
                        }
                    }

                    else -> null
                }
            },
            fromKey = { key ->
                val stName = QualifiedName(key.substringBefore("#"))
                val defName = SimpleName(key.substringAfter("#"))
                val st = this.findTypeByQualifiedNameOrNull(stName) as? SingletonType ?: throw KompositeException("Cannot find SingletonType '${stName.value}'")
                val ns = st.objectInstance() as? TypesNamespace ?: throw KompositeException("Singleton '${stName.value}' is not a TypesNamespace")
                ns.findOwnedDefinitionOrNull(defName)
            }
        ))
    }

    fun registerPrimitiveMapper(mapper: PrimitiveMapper<*, *>) {
        this._primitiveMappers[mapper.primitiveKlass] = mapper
    }

    fun registerFromAglTypesString(kompositeModel: String, primitiveMappers: Map<KClass<*>, PrimitiveMapper<*, *>>) {
        try {
            val result = Agl.registry.agl.types.processor!!.process(kompositeModel)
            if (null == result.asm) {
                throw KompositeException("Error processing config string", result.allIssues.errors, null)
            } else {
                this.registerFromTypeModel(result.asm!!, primitiveMappers)
            }
        } catch (e: KompositeException) {
            throw e
        } catch (e: Exception) {
            throw KompositeException("Error trying to register datatypes from config string - ${e.message}", e)
        }
    }

    fun registerFromTypeModel(typesDomain: TypesDomain, primitiveMappers: Map<KClass<*>, PrimitiveMapper<*, *>>) {
        this._primitiveMappers.putAll(primitiveMappers)
        typesDomain.namespace.forEach {
                this.addNamespace(it)
        }
    }

    fun findTypeDeclarationByKClass(cls: KClass<*>): TypeDefinition? {
        //TODO: use qualified name when possible (i.e. when JS reflection supports qualified names)
        //val qname = cls.qualifiedName ?: error("class does not have a qualifiedName!")
        //return this.findTypeByQualifiedNameOrNull(QualifiedName( qname))

        //TODO: use KOTLIN_TO_AGL name mapping
        val qname = cls.simpleName ?: error("class does not have a simple name!")
        return this.findTypeDeclarationByImplementationOrNull(cls)
            ?: this.findFirstDefinitionOrNull(SimpleName( qname))
    }

    /**
     * The type whose implementation is exactly [cls]. A type need not have the name of its class,
     * e.g. agl's own types are named by the Kotlin interface and implemented by its class (OptionHolder, OptionHolderDefault).
     */
    fun findTypeDeclarationByImplementationOrNull(cls: KClass<*>): TypeDefinition? =
        this.allDefinitions.firstOrNull { it.implementation == cls }

    private fun typeDeclarationOf(value: Any): TypeDefinition? =
        this.findTypeDeclarationByImplementationOrNull(value::class)
            ?: this.findFirstDefinitionOrNull(SimpleName(value::class.simpleName!!))

    fun findPrimitiveMapperByKClass(cls: KClass<*>): PrimitiveMapper<*, *>? {
        return this._primitiveMappers[cls]
    }

    fun findPrimitiveMapperBySimpleName(clsName: String): PrimitiveMapper<*, *>? {
        return this._primitiveMappers.values.firstOrNull {
            it.primitiveKlass.simpleName == clsName //FIXME: use qualified name when JS supports it!
        }
    }

    /**
     * Kotlin values that are agl special values, e.g. kotlin.Unit is the agl value nothing (ObjectGraphAccessorMutator.nothing())
     */
    fun specialTypeFor(value: Any): SpecialType? = when (value) {
        Unit -> StdLibDefault.NothingType.resolvedDefinition as SpecialType
        else -> null
    }

    fun isSpecial(value: Any): Boolean = null != specialTypeFor(value)

    /** the value of a special type, e.g. std.Nothing is kotlin.Unit */
    fun specialValueFor(type: TypeDefinition): Any = when (type.qualifiedName) {
        StdLibDefault.NothingType.resolvedDefinition.qualifiedName -> Unit
        else -> throw KompositeException("No value is known for the special type '${type.qualifiedName.value}'")
    }

    /** find an agl type (e.g. from KOTLIN_TO_AGL) by its qualified name, in this registry or in the agl std lib */
    fun findAglTypeOrNull(qualifiedName: QualifiedName): TypeDefinition? =
        this.findTypeByQualifiedNameOrNull(qualifiedName)
            ?: if (qualifiedName.front == StdLibDefault.qualifiedName) StdLibDefault.findOwnedTypeOrNull(qualifiedName.last) else null

    fun isSingleton(value: Any): Boolean {
        return this.typeDeclarationOf(value) is SingletonType
    }

    fun isPrimitive(value: Any): Boolean {
        return this.typeDeclarationOf(value) is PrimitiveType
    }

    fun isEnum(value: Any): Boolean {
        return this.typeDeclarationOf(value) is EnumType
    }

    fun isCollection(value: Any): Boolean {
        //TODO: use type hierachy so we can e.g. register List rather than ArrayList
        return when (value) {
            is List<*> -> this.findFirstDefinitionOrNull(SimpleName("List")) is CollectionType
            is Set<*> -> this.findFirstDefinitionOrNull(SimpleName("Set")) is CollectionType
            is Map<*, *> -> this.findFirstDefinitionOrNull(SimpleName("Map")) is CollectionType
            is Collection<*> -> this.findFirstDefinitionOrNull(SimpleName("Collection")) is CollectionType
            is Array<*> -> this.findFirstDefinitionOrNull(SimpleName("Array")) is CollectionType
            else -> this.typeDeclarationOf(value) is CollectionType
        }
    }

    fun isDatatype(value: Any): Boolean {
        return this.typeDeclarationOf(value) is DataType
    }

    fun findCollectionTypeFor(value: Any): CollectionType? {
        //TODO: use qualified name when possible
        return when (value) {
            is List<*> -> this.findFirstDefinitionOrNull(SimpleName("List")) as CollectionType?
            is Set<*> -> this.findFirstDefinitionOrNull(SimpleName("Set")) as CollectionType?
            is Map<*, *> -> this.findFirstDefinitionOrNull(SimpleName("Map")) as CollectionType?
            is Collection<*> -> this.findFirstDefinitionOrNull(SimpleName("Collection")) as CollectionType?
            is Array<*> -> this.findFirstDefinitionOrNull(SimpleName("Array")) as CollectionType?
            else -> this.typeDeclarationOf(value) as CollectionType?
        }
    }

    fun checkPublicAndReflectable() : List<String> {
        val issues = mutableListOf<String>()
        for (ns in super.namespace) {
            when(ns.qualifiedName.value) {
                "kotlin" -> Unit //don't check kotlin namespace
                else -> {
                    for (t in ns.dataType) {
                        when {
                            //cls.reflect().exists -> Unit //OK
                            KotlinxReflect.registeredClasses.containsKey(t.qualifiedName.value) -> Unit // OK gegistered
                            else -> issues.add("Type '${t.qualifiedName}' is not registered with kotlinxReflect")
                        }
                    }
                }
            }
        }
        return issues
    }
}