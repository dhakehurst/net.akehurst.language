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

import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.kotlinx.reflect.reflect
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asm.api.AsmList
import net.akehurst.language.asm.api.AsmListSeparated
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.AsmValue
import net.akehurst.language.asm.api.PropertyValueName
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

class StdLibPrimitiveExecutionsForReflection(
    val issues: IssueHolder = IssueHolder(LanguageProcessorPhase.INTERPRET)
) : PrimitiveExecutor {

    private val _property = mutableMapOf<TypeDefinition, MutableMap<PropertyDeclaration, ((Any, PropertyDeclaration) -> Any?)>>(
        StdLibDefault.Collection to mutableMapOf(
            StdLibDefault.Collection.findAllPropertyOrNull(PropertyName("size"))!! to { self, prop ->
                check(self is Collection<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.size.toLong()
            },
            StdLibDefault.Collection.findAllPropertyOrNull(PropertyName("isEmpty"))!! to { self, prop ->
                check(self is Collection<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.isEmpty()
            },
            StdLibDefault.Collection.findAllPropertyOrNull(PropertyName("isNotEmpty"))!! to { self, prop ->
                check(self is Collection<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.isNotEmpty()
            },
            StdLibDefault.Collection.findAllPropertyOrNull(PropertyName("asMap"))!! to { self, prop ->
                check(self is Collection<*>) { "Method '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.associate {
                    val el = when (it) {
                        is TypedObject -> it.self
                        else -> it
                    }
                    when (el) {
                        is Pair<*, *> -> el
                        is Map<*, *> -> when {
                            el.containsKey("key") && el.containsKey("value") -> Pair(el["key"], el["value"])
                            else -> error("To convert a Collection<Map> via 'asMap' there must be a 'key' and a 'value' entry")
                        }

                        else -> error("To convert a Collection via 'asMap' the elements must be either Pairs or Maps with key and value entries")
                    }
                }
            },
        ),
        StdLibDefault.List to mutableMapOf(
            StdLibDefault.List.findAllPropertyOrNull(PropertyName("first"))!! to { self, prop ->
                check(self is List<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.first() as Any
            },
            StdLibDefault.List.findAllPropertyOrNull(PropertyName("last"))!! to { self, prop ->
                check(self is List<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.last() as Any
            },
            StdLibDefault.List.findAllPropertyOrNull(PropertyName("back"))!! to { self, prop ->
                check(self is List<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.drop(1)
            },
            StdLibDefault.List.findAllPropertyOrNull(PropertyName("front"))!! to { self, prop ->
                check(self is List<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.dropLast(1)
            },
            StdLibDefault.List.findAllPropertyOrNull(PropertyName("join"))!! to { self, prop ->
                check(self is List<*>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.joinToString(separator = "") {
                    when (it) {
                        is TypedObject -> it.self.toString()
                        else -> it.toString()
                    }
                }
            },
        ),
        StdLibDefault.ListSeparated to mutableMapOf(
            StdLibDefault.ListSeparated.findAllPropertyOrNull(PropertyName("items"))!! to { self, prop ->
                check(self is ListSeparated<*, *, *>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.items
            },
            StdLibDefault.ListSeparated.findAllPropertyOrNull(PropertyName("separators"))!! to { self, prop ->
                check(self is ListSeparated<*, *, *>) { "Property '${prop.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.separators
            },
        )
    )

    private val _method = mutableMapOf<TypeDefinition, MutableMap<MethodDefinition, ((Any, MethodDefinition, List<*>) -> Any?)>>(
        StdLibDefault.String.resolvedDefinition to mutableMapOf(
            StdLibDefault.String.resolvedDefinition.findAllMethodOrNull(MethodName("toBoolean"))!! to { self, meth, args ->
                check(self is String) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.toBooleanStrictOrNull() ?: Unit
            },
            StdLibDefault.String.resolvedDefinition.findAllMethodOrNull(MethodName("toInteger"))!! to { self, meth, args ->
                check(self is String) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.toLongOrNull() ?: Unit
            },
            StdLibDefault.String.resolvedDefinition.findAllMethodOrNull(MethodName("toReal"))!! to { self, meth, args ->
                check(self is String) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                self.toDoubleOrNull() ?: Unit
            },
            StdLibDefault.String.resolvedDefinition.findAllMethodOrNull(MethodName("removeSurrounding"))!! to { self, meth, args ->
                check(self is String) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                val arg1 = args[0] as String
                self.removeSurrounding(arg1)
            }
        ),

        StdLibDefault.Collection to mutableMapOf(
            StdLibDefault.Collection.findAllMethodOrNull(MethodName("contains"))!! to { self, meth, args ->
                check(self is Collection<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' has wrong number of argument, expecting 1, received ${args.size}" }
                //check(args[0].self is Long) { "Method '${meth.name}' takes an ${StdLibDefault.Integer.qualifiedTypeName} as its argument, received ${args[0].type.qualifiedTypeName}" }
                //check(StdLibDefault.AnyType.qualifiedTypeName == args[0].type.qualifiedTypeName) { "Method '${meth.name}' takes an ${StdLibDefault.AnyType.qualifiedTypeName} as its argument, received ${args[0].type.qualifiedTypeName}" }
                val element = args[0]
                self.contains(element)
            },
            StdLibDefault.Collection.findAllMethodOrNull(MethodName("intersect"))!! to { self, meth, args ->
                check(self is Collection<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' has wrong number of argument, expecting 1, received ${args.size}" }
                check(args[0] is Collection<*>) { "Method '${meth.name}' takes an '${StdLibDefault.Collection.qualifiedName.value}' as its argument, received '${args[0]?.let { it::class.simpleName }}'." }
                //check(StdLibDefault.Integer.qualifiedTypeName == args[0].type.qualifiedTypeName) { "Method '${meth.name}' takes an ${StdLibDefault.Integer.qualifiedTypeName} as its argument, received ${args[0].type.qualifiedTypeName}" }
                val other = (args[0] as Collection<*>)
                self.intersect(other.toSet())
            },
            StdLibDefault.Collection.findAllMethodOrNull(MethodName("map"))!! to { self, meth, args ->
                check(self is Collection<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' takes 1 lambda argument got ${args.size} arguments." }
                check(args[0] is Function1<*, *>) { "Method '${meth.name}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                val lambda = args[0] as Function1<Any, *>
                (self as Collection<Any>).map {
                    lambda.invoke(it)
                }
            },
            StdLibDefault.Collection.findAllMethodOrNull(MethodName("filter"))!! to { self, meth, args ->
                check(self is Collection<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' takes 1 lambda argument got ${args.size} arguments." }
                check(args[0] is Function1<*, *>) { "Method '${meth.name}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                val lambda = args[0] as Function1<Any, Boolean>
                (self as Collection<Any>).filter {
                    lambda.invoke(it)
                }
            }
        ),

        StdLibDefault.List to mutableMapOf(
            StdLibDefault.List.findAllMethodOrNull(MethodName("get"))!! to { self, meth, args ->
                check(self is List<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' has wrong number of argument, expecting 1, received ${args.size}" }
                check(args[0] is Long) { "Method '${meth.name}' takes an ${StdLibDefault.Integer.qualifiedTypeName} as its argument, received ${args[0]?.let { it::class.simpleName }}" }
//                check(StdLibDefault.Integer.qualifiedTypeName == args[0].qualifiedTypeName) { "Method '${meth.name}' takes an ${StdLibDefault.Integer.qualifiedTypeName} as its argument, received ${args[0].type.qualifiedTypeName}" }
                val idx = args[0] as Long
                self[idx.toInt()] as Any
            },
            StdLibDefault.List.findAllMethodOrNull(MethodName("separate"))!! to { self, meth, args ->
                check(self is List<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(0 == args.size) { "Method '${meth.name}' has wrong number of argument, expecting 0, received ${args.size}" }
                self.toSeparatedList()
            },
            StdLibDefault.List.findAllMethodOrNull(MethodName("transitiveClosure"))!! to { self, meth, args ->
                check(self is List<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' takes 1 lambda argument got ${args.size} arguments." }
                // Lambda has extra paramter for coroutine (becasue it is a suspend function)
                check(args[0] is Function1<*, *>) { "Method '${meth.name}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                val lambda: (Any) -> List<Any> = args[0] as (Any) -> List<Any>
                (self as List<Any>).transitiveClosure {
                    //val args = mapOf("it" to it)
                    lambda.invoke(it)
                }
            },
        ),
    )

    private val _methodSuspend = mutableMapOf<TypeDefinition, MutableMap<MethodDefinition, (suspend (Any, MethodDefinition, List<*>) -> Any?)>>(
        StdLibDefault.Collection to mutableMapOf(
            StdLibDefault.Collection.findAllMethodOrNull(MethodName("map"))!! to { self, meth, args ->
                check(self is Collection<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' takes 1 lambda argument got ${args.size} arguments." }
                check(args[0] is Function2<*, *, *>) { "Method '${meth.name}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                val lambda: suspend (Any) -> Any = args[0] as suspend (Any) -> Any
                (self as Collection<Any>).map {
                    lambda.invoke(it)
                }
            },
            StdLibDefault.Collection.findAllMethodOrNull(MethodName("filter"))!! to { self, meth, args ->
                check(self is Collection<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' takes 1 lambda argument got ${args.size} arguments." }
                check(args[0] is Function2<*, *, *>) { "Method '${meth.name}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                val lambda: suspend (Any) -> Boolean = args[0] as suspend (Any) -> Boolean
                (self as Collection<Any>).filter {
                    lambda.invoke(it)
                }
            }
        ),

        StdLibDefault.List to mutableMapOf(
            StdLibDefault.List.findAllMethodOrNull(MethodName("transitiveClosure"))!! to { self, meth, args ->
                check(self is List<*>) { "Method '${meth.name}' is not applicable to '${self::class.simpleName}' objects." }
                check(1 == args.size) { "Method '${meth.name}' takes 1 lambda argument got ${args.size} arguments." }
                // Lambda has extra paramter for coroutine (becasue it is a suspend function)
                check(args[0] is Function2<*, *, *>) { "Method '${meth.name}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                val lambda: suspend (Any) -> List<Any> = args[0] as suspend (Any) -> List<Any>
                (self as List<Any>).transitiveClosure {
                    //val args = mapOf("it" to it)
                    lambda.invoke(it)
                }
            },
        ),
    )


    override fun propertyValue(obj: Any, typeDef: TypeDefinition, property: PropertyDeclaration): ExecutionResult? =
        propertyValueDirectOrSuperType(obj, typeDef, property)

    override fun methodCall(obj: Any, typeDef: TypeDefinition, method: MethodDefinition, args: List<*>) =
        methodDirectOrSuperType(obj, typeDef, method, args)

    override fun functionCall(functionName: String, args: List<*>): ExecutionResult? {
        return when (functionName) {
//            "Pair" -> {
//                check(2 == args.size) { "The Pair function only takes 2 arguments." }
//                ExecutionResult(Pair(args[0], args[1]))
//            }
//
//            "Set" -> ExecutionResult(args.toSet())
//            "List" -> ExecutionResult(args)
            else -> error("StdLibPrimitiveExecutionsForReflection, unsupported function '$functionName'")
        }
    }

    fun <S> addPropertyExecution1(property: PropertyDeclaration, exec: KProperty1<S, Any?>) {
        addPropertyExecution2(property) { obj, pd -> exec.get(obj as S) }
    }

    fun addPropertyExecution2(property: PropertyDeclaration, execution: (Any, PropertyDeclaration) -> Any?) {
        var typeMap = this._property[property.owner]
        if (null == typeMap) {
            typeMap = mutableMapOf()
            this._property[property.owner] = typeMap
        }
        typeMap[property] = execution
    }

    /** returns null if execution is not found for the given property on the typeDef or its supertypes */
    private fun propertyValueDirectOrSuperType(obj: Any, typeDef: TypeDefinition, property: PropertyDeclaration): ExecutionResult? {
        val result = propertyValueDirect(obj, typeDef, property)
        return if (null != result) {
            result
        } else {
            // try supertypes
            typeDef.supertypes.firstNotNullOfOrNull { superType -> propertyValueDirectOrSuperType(obj, superType.resolvedDefinition, property) }
        }
    }

    /** returns null if execution is not found for the given property on the typeDef */
    private fun propertyValueDirect(obj: Any, typeDef: TypeDefinition, property: PropertyDeclaration): ExecutionResult? {
        val propExec = property.accessor
        return when {
            null == propExec -> {
                val typeProps = this._property[typeDef]
                typeProps?.let {
                    val propExec = typeProps[property]
                    propExec?.let {
                        val v = propExec.invoke(obj, property)
                        ExecutionResult(v)
                    }
                }
            }

            propExec !is KProperty1<*, *> -> {
                issues.error(null, "'$property' is not a KProperty1<*,*>, cannot get it")
                null
            }

            else -> try {
                ExecutionResult((propExec as KProperty1<Any, Any?>).get(obj))
            } catch (t: Throwable) {
                issues.error(null, t.message ?: "Error while invoking property execution", t)
                null
            }
        }
    }

    private fun methodDirectOrSuperType(obj: Any, typeDef: TypeDefinition, method: MethodDefinition, args: List<*>): ExecutionResult? {
        val result = methodDirect(obj, typeDef, method, args)
        return if (null != result) {
            result
        } else {
            // try supertypes
            typeDef.supertypes.firstNotNullOfOrNull { superType -> methodDirectOrSuperType(obj, superType.resolvedDefinition, method, args) }
        }
    }

    private fun methodDirect(obj: Any, typeDef: TypeDefinition, method: MethodDefinition, args: List<*>): ExecutionResult? {
        val typeMeths = this._method[typeDef]
        return typeMeths?.let {
            val methExec = typeMeths[method]
            methExec?.let {
                val v = methExec.invoke(obj, method, args)
                ExecutionResult(v)
            }
        }
    }

    override suspend fun methodCallSuspend(obj: Any, typeDef: TypeDefinition, method: MethodDefinition, args: List<*>) =
        methodDirectOrSuperTypeSuspend(obj, typeDef, method, args) ?: methodDirectOrSuperType(obj, typeDef, method, args)

    private suspend fun methodDirectOrSuperTypeSuspend(obj: Any, typeDef: TypeDefinition, method: MethodDefinition, args: List<*>): ExecutionResult? {
        val result = methodDirectSuspend(obj, typeDef, method, args)
        return if (null != result) {
            result
        } else {
            // try supertypes
            typeDef.supertypes.firstNotNullOfOrNull { superType -> methodDirectOrSuperTypeSuspend(obj, superType.resolvedDefinition, method, args) }
        }
    }

    private suspend fun methodDirectSuspend(obj: Any, typeDef: TypeDefinition, method: MethodDefinition, args: List<*>): ExecutionResult? {
        val typeMeths = this._methodSuspend[typeDef]
        return typeMeths?.let {
            val methExec = typeMeths[method]
            methExec?.let {
                val v = methExec.invoke(obj, method, args)
                ExecutionResult(v)
            }
        }
    }

}

class ExternalGetterByReflection(
    val typesDomain: TypesDomain,
    val issues: IssueHolder,
) : ExternalGetter {
    /**
     * type found for objects of a class (only found ones are cached, a type may be added to the domain later).
     * Replaced, never changed, so it can be read while another thread adds to it (an entry may then be lost, and found again).
     */
    private var _typeByClass: Map<KClass<*>, TypeDefinition> = emptyMap()

    override fun typeFor(obj: Any, ifNotFound: TypeInstance): TypeInstance {
        val tp = when (obj) {
            // fallback objects created when no implementation class exists
            is AsmStructure -> typesDomain.findByQualifiedNameOrNull(obj.qualifiedTypeName)
            is AsmReference -> obj.value?.qualifiedTypeName?.let { typesDomain.findByQualifiedNameOrNull(it) }
            else -> _typeByClass[obj::class] ?: typeForByClass(obj)?.also { _typeByClass = _typeByClass + Pair(obj::class, it) }
        }
        return when (tp) {
            null -> {
                issues.warn(null, "ExternalGetterByReflection cannot get type for ${obj::class.simpleName}, using '${ifNotFound.typeName.value}'")
                ifNotFound
            }

            else -> tp.type()
        }
    }

    // match by declared implementation class first, as simple names can be the same in different namespaces
    private fun typeForByClass(obj: Any): TypeDefinition? =
        mostSpecificTypeByImplementation(obj)
            ?: typesDomain.findFirstDefinitionByNameOrNull(SimpleName(obj::class.simpleName!!)) //TODO: use qualified name when kotlin-common supports it

    override fun createStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any>): Any? {
        val typeDef = typesDomain.findByQualifiedNameOrNull(qualifiedName)
        return when (typeDef) {
            null -> error("Type Definition for '${qualifiedName.value}' not found.")
            is DataType -> tryCreateFromConstructor(typeDef.constructors, constructorArgs)
                ?: when {
                    hasImplementationClass(typeDef) -> typeDef.constructDataType(*(constructorArgs.values.toTypedArray<Any>()))
                    else -> createAsmStructure(qualifiedName, constructorArgs)
                }
            is ValueType -> tryCreateFromConstructor(typeDef.constructors, constructorArgs) ?: typeDef.constructValueType(constructorArgs.values.first())

            else -> error("Unsupported subtype of StructuredType: '${typeDef::class.simpleName}'")
        }
    }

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

    private fun hasImplementationClass(typeDef: TypeDefinition): Boolean =
        null != typeDef.implementation || null != runCatching { KotlinxReflect.classForName(typeDef.qualifiedName.value) }.getOrNull()

    /** Used when there is no implementation class for the type, so it cannot be constructed by reflection. */
    private fun createAsmStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any>): AsmStructure {
        val obj = AsmStructureSimple(qualifiedName)
        constructorArgs.forEach { (k, v) ->
            obj.setProperty(PropertyValueName(k), v, obj.property.size)
        }
        return obj
    }

    private fun tryCreateFromConstructor(
        constructors: List<ConstructorDefinition>,
        constructorArgs: Map<String, Any>
    ): Any? {
        val matchingConstructor = constructors.firstOrNull { con ->
            when {
                con.parameters.size != constructorArgs.size -> false
                else -> {
                    for (p in con.parameters) {
                        val arg = constructorArgs[p.name.value]
                        if (null == arg) {
                            return@firstOrNull false
                        }
//TODO                        if (arg.type.conformsTo(p.typeInstance).not()) {
//                            return@firstOrNull false
//                        }
                    }
                    true
                }
            }
        }
        val obj = when {
            null != matchingConstructor -> when {
                null != matchingConstructor.execution -> {
                    // a nothing value arrives as Unit (see nothing()); a nullable parameter is given null for it
                    val args = matchingConstructor.parameters.map { p ->
                        val arg = constructorArgs[p.name.value]!!
                        if (Unit == arg && p.typeInstance.isNullable) null else arg
                    }
                    matchingConstructor.execution!!.invoke(args)
                }
                //TODO
//                null != matchingConstructor.executionSuspend->{
//                    val args = matchingConstructor.parameters.map { p -> constructorArgs[p.name.value]!!.untyped }
//                    matchingConstructor.executionSuspend!!.invoke(args)
//                }
                else -> null
            }

            else -> null
        }
        return obj
    }

    override fun getProperty(obj: Any, propertyName: String): Any? {
        return when (obj) {
            is Unit -> null
            is AsmStructure -> {
                val v = obj.getPropertyOrNull(PropertyValueName(propertyName))
                when (v) {
                    is AsmStructure -> v
                    is AsmReference -> v.resolvedOrSelf()
                    is AsmList -> v.referredOrRaw()
                    else -> v?.raw
                }
            }

            is AsmReference -> obj.value?.let {
                val v = it.property[PropertyValueName(propertyName)]?.value
                when (v) {
                    is AsmStructure -> v
                    is AsmReference -> v.resolvedOrSelf()
                    is AsmList -> v.referredOrRaw()
                    else -> v?.raw
                }
            }

            else -> try {
                obj.reflect().getProperty(propertyName)
            } catch (t: Throwable) {
                issues.error(null, "Unable to evaluate property '$propertyName': ${t.message}")
                null
            }
        }
    }

    override fun setProperty(obj: Any, propertyName: String, isReference: Boolean, value: Any?) {
        when (obj) {
            is Unit -> Unit // do nothin
            is AsmStructure -> {
                val v = when {
                    null == value -> Unit
                    value is AsmValue -> value.raw
                    else -> value //AsmAnySimple(value)
                }
                val v2 = when {
                    isReference && v is AsmStructure -> {
                        val refStr = v.semanticQualifiedPath?.joinToString(separator = ".")
                        refStr?.let { AsmReferenceSimple(refStr, v) } ?: error("Cannot create reference for ${v} it has no semanticQualifiedPath")
                    }

                    else -> v
                }
                val nextIndex = (obj.property.maxOfOrNull { it.value.index } ?: -1) + 1 //TODO: MAXINT
                obj.setProperty(PropertyValueName(propertyName), v2, nextIndex)
            }

            is AsmReference -> obj.value?.let { refrd ->
                val v = when {
                    null == value -> Unit
                    value is AsmValue -> value.raw
                    else -> value //AsmAnySimple(value)
                }
                val v2 = when {
                    isReference && v is AsmStructure -> {
                        val refStr = v.semanticQualifiedPath?.joinToString(separator = ".")
                        refStr?.let { AsmReferenceSimple(refStr, v) } ?: error("Cannot create reference for ${v} it has no semanticQualifiedPath")
                    }

                    else -> v
                }
                val nextIndex = (refrd.property.maxOfOrNull { it.value.index } ?: -1) + 1 //TODO: MAXINT
                refrd.setProperty(PropertyValueName(propertyName), v2, nextIndex)
            }

            else -> try {
                obj.reflect().setProperty(propertyName, value)
            } catch (t: Throwable) {
                issues.error(null, "Could not set property $propertyName to $value")
            }
        }

    }

    /** may be overridden to create object from suspending source */
    override suspend fun createStructureSuspend(qualifiedName: QualifiedName, constructorArgs: Map<String, Any>): Any? =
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

fun objectGraphSimpleAsm(
    typesDomain: TypesDomain,
    crossRefs: CrossReferenceDomain?,
    issues: IssueHolder,
    locationMap: LocationMap,
    externalGetter: ExternalGetter = ExternalGetterAsmSimple(typesDomain, crossReferenceDomain = crossRefs, issues, locationMap),
    primitiveExecutor: PrimitiveExecutor = StdLibPrimitiveExecutionsForReflection(),
    functionLib: FunctionLib = StdFunctionLib
) = ObjectGraphAccessorMutatorByReflection(typesDomain, issues, locationMap, externalGetter, primitiveExecutor, functionLib)

open class ObjectGraphAccessorMutatorByReflection
@JvmOverloads //ensure the Java has overloads using the default values
constructor(
    typesDomain: TypesDomain,
    issues: IssueHolder,
    locationMap: LocationMap,
    override val externalGetter: ExternalGetter = ExternalGetterByReflection(typesDomain, issues),
    override val primitiveExecutor: PrimitiveExecutor = StdLibPrimitiveExecutionsForReflection(),
    override val functionLib: FunctionLib = StdFunctionLib
) : ObjectGraphAccessorMutatorCommonByReflectionAbstract<Any>(typesDomain, issues, locationMap), ObjectGraphAccessorMutator {

    override fun typeFor(obj: Any?, ifNotFound: TypeInstance): TypeInstance {
        return when (obj) {
            null -> StdLibDefault.NothingType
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
            // looked up by name, cached while in a run; if not found the external getter gives ifNotFound (with its issue)
            is AsmStructure -> typeOfQualifiedNameOrNull(obj.qualifiedTypeName) ?: externalGetter.typeFor(obj, ifNotFound)
            else -> externalGetter.typeFor(obj, ifNotFound)//typesDomain.findFirstTypeFor(obj::class)?.type() ?: externalGetter.typeFor(obj, ifNotFound)
        }
    }

    override fun createLambdaValue(lambda: (it: TypedObject) -> TypedObject): TypedObject {
        val lambdaType = StdLibDefault.Lambda //TODO: typeargs like tuple
        val lmb: (Any) -> Any = { it: Any -> untyped(lambda.invoke(toTypedObject(it, StdLibDefault.AnyType))) }
        return TypedLambdaAny(this, lambdaType, lmb, lambda, null)
    }

    override fun executeMethod(tobj: TypedObject, methodName: String, args: List<TypedObject>): TypedObject =
        executeMethodInternal(tobj, methodName, args, { decl -> null != decl.executionTyped }, { decl, o, a -> decl.executionTyped!!.invoke(o, a) }) { obj, decl, args ->
            decl.execution?.invoke(obj, args)
        }

    override fun callFunction(function: FunctionDefinitionFloating, args: List<TypedObject>, typeReferenceResolver: (TypeReference) -> TypeInstance): TypedObject =
        callFunctionInternal(function, args, typeReferenceResolver) { decl, args ->
            decl.execution?.invoke(args)
        }

    override fun createStructureValue(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>): TypedObject =
        createStructureValueInternal(possiblyQualifiedTypeName, constructorArgs) { tqn, args ->
            externalGetter.createStructure(tqn, args)
        }

    /**
     * when {
     *   type is TupleType -> property from tuple or $nothing
     *   type does not have resolved property -> try reflection
     *   type has resolved property -> try primitiveExecutor or reflection if executor fails
     * }
     */
    override fun getProperty(tobj: TypedObject, propertyName: String): TypedObject =
        getPropertyInternal(tobj, propertyName, externalGetter::getProperty, externalGetter::getLinkEnd) { obj, decl ->
            decl.accessor?.invoke(obj)
        }

    override fun getPropertyAsReference(tobj: TypedObject, propertyName: String): TypedObject {
        val obj = untyped(tobj)
        val v = when (obj) {
            is AsmStructure -> obj.getPropertyOrNull(PropertyValueName(propertyName))
            is AsmReference -> obj.value?.getPropertyOrNull(PropertyValueName(propertyName))
            else -> null
        }
        return when {
            v is AsmReference -> toTypedObject(v, allResolvedPropertyOf(tobj.type)[PropertyName(propertyName)]?.typeInstance ?: StdLibDefault.AnyType)
            // a list that holds references: the references themselves
            v is AsmList && v !is AsmListSeparated && v.elements.any { it is AsmReference } -> {
                val listType = allResolvedPropertyOf(tobj.type)[PropertyName(propertyName)]?.typeInstance ?: StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument))
                createCollection(listType, v.elements.map { toTypedObject(it, listType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType) })
            }
            else -> getProperty(tobj, propertyName)
        }
    }

    override fun setProperty(tobj: TypedObject, propertyName: String, value: TypedObject) =
        setPropertyInternal(tobj, propertyName, value, { o, n, r, v ->
            externalGetter.setProperty(o, n, r, v)
        }, externalGetter::setLinkEnd) { obj, decl, value ->
            decl.mutator?.invoke(obj,value)
        }

    // --- Suspend ---
    override suspend fun createLambdaValueSuspend(lambda: suspend (it: TypedObject) -> TypedObject): TypedObject {
        val lambdaType = StdLibDefault.Lambda //TODO: typeargs like tuple
        val lmb: suspend (Any) -> Any = { it: Any -> untyped(lambda.invoke(toTypedObject(it, StdLibDefault.AnyType))) }
        return TypedLambdaAny(this, lambdaType, lmb, null, lambda)
    }

    override suspend fun createStructureValueSuspend(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArgs: Map<String, TypedObject>): TypedObject =
        createStructureValueInternal(possiblyQualifiedTypeName, constructorArgs) { tqn, args ->
            externalGetter.createStructureSuspend(tqn, args)
        }

    override suspend fun getPropertySuspend(tobj: TypedObject, propertyName: String): TypedObject =
        getPropertyInternal(tobj, propertyName, { o, n -> externalGetter.getPropertySuspend(o, n) }, { a, e, o -> externalGetter.getLinkEndSuspend(a, e, o) }) { obj, decl ->
            decl.accessorSuspend?.invoke(obj) ?: decl.accessor?.invoke(obj)
        }

    override suspend fun setPropertySuspend(tobj: TypedObject, propertyName: String, value: TypedObject) =
        setPropertyInternal(tobj, propertyName, value, { o, n, r, v ->
            externalGetter.setPropertySuspend(o, n, r, v)
        }, { a, e, o, v -> externalGetter.setLinkEndSuspend(a, e, o, v) }) { obj, decl, value ->
            // a property may have only a non-suspend mutator
            decl.mutatorSuspend?.invoke(obj, value) ?: decl.mutator?.invoke(obj, value)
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
        ) { obj, decl, args ->
            // a method may have only a non-suspend execution (e.g. std Collection.contains)
            val execSuspend = decl.executionSuspend
            when {
                null != execSuspend -> execSuspend.invoke(obj, args)
                else -> decl.execution?.invoke(obj, args)
            }
        }

    override suspend fun callFunctionSuspend(function: FunctionDefinitionFloating, args: List<TypedObject>, typeReferenceResolver: (TypeReference) -> TypeInstance): TypedObject =
        callFunctionInternal(function, args, typeReferenceResolver) { decl, args ->
            decl.executionSuspend?.invoke(args) ?: decl.execution?.invoke(args)
        }

    // --- Internal ---
    private inline fun createStructureValueInternal(
        possiblyQualifiedTypeName: PossiblyQualifiedName,
        constructorArgs: Map<String, TypedObject>,
        externalCreateStructure: (tqn: QualifiedName, args: Map<String, Any>) -> Any?
    ): TypedObject {
        val typeDef = typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(possiblyQualifiedTypeName)
            ?: error("Cannot createStructureValue, no type found for '$possiblyQualifiedTypeName'")

        // tuples should not be added to the list of structures
        if (typeDef is TupleType) {
            return createTupleValue(constructorArgs)
        }

        val obj = when (typeDef) {
            is SingletonType -> typeDef.objectInstance()
            is StructuredType -> externalCreateStructure(
                typeDef.qualifiedName,
                // plain values (deep unwrap, as for method and function arguments), e.g. a List argument is not a List<TypedObject>
                constructorArgs.map { (k, v) -> Pair(k, untyped(v)) }.toMap()
            ) ?: issueErrorReturnNothing(null, "Creating Structure '${typeDef.qualifiedName.value}' results in null, using value \$nothing.")

            is InterfaceType -> error("Should not create an instance of an InterfaceType")
            is CollectionType -> error("use 'createCollection' for CollectionType")
            is SpecialType -> error("Should not create an instance of a SpecialType")
            is PrimitiveType -> error("use 'createPrimitiveValue' for PrimitiveType")
            is EnumType -> error("use '??' for EnumType")
            is TupleType -> error("should never happen")
            is UnionType -> error("Should not create an instance of a UnionType")
            else -> error("Unsupported subtype of TypeDefinition: '${typeDef::class.simpleName}'")
        }
        val type = typeDef.type()
        addCreatedStructure(type, obj)
        return when {
            obj is TypedObject -> obj
            else -> typedAs(obj, type)
        }
    }

    private inline fun getPropertyInternal(
        tobj: TypedObject,
        propertyName: String,
        externalPropertyAccessor: (obj: Any, name: String) -> Any?,
        linkEndAccessor: (association: TypesAssociation, end: AssociationEnd, obj: Any) -> Any?,
        propertyExecution: (obj: Any, decl: PropertyDeclaration) -> Any?
    ): TypedObject {
        return when {
            StdLibDefault.TupleType == resolvedDefinitionOf(tobj.type) -> {
                val obj = untyped(tobj)
                when (obj) {
                    is Map<*, *> -> {
                        val value = (obj as Map<String, Any>)[propertyName]
                        value?.let { toTypedObject(it, StdLibDefault.AnyType) } ?: issueWarningReturnNothing(
                            null,
                            "Executing property '$propertyName' on Tuple results in null, using value \$nothing."
                        )
                    }

                    is AsmStructure -> {
                        val propType = tobj.type.typeArguments.firstOrNull { ta -> ta is TypeArgumentNamed && ta.name.value == propertyName }?.type ?: StdLibDefault.AnyType
                        val pv = obj.getPropertyOrNull(PropertyValueName(propertyName))
                        pv?.let { toTypedObject(it.resolvedOrSelf(), propType) }
                            ?: issueErrorReturnNothing(null, "Property '$propertyName' on Tuple not found, using value \$nothing.")
                    }

                    else -> issueErrorReturnNothing(null, "Executing property '$propertyName' on Tuple, expected a Map, got '${obj::class.simpleName}', using value \$nothing.")
                }
            }

            else -> {
                //TODO: bit mixed up with External and Primitive Accessors - don't think we need both.
                val typeProp = allResolvedPropertyOf(tobj.type)[PropertyName(propertyName)]
                // a property owned by an association is a link end; its value is not held by the object
                val linkEnd = if (null == typeProp) typesDomain.findAssociationOwnedEndOrNull(tobj.type, PropertyName(propertyName)) else null
                val propRes = typeProp ?: linkEnd?.property
                when {
                    null != linkEnd -> {
                        val value = linkEndAccessor(linkEnd.association, linkEnd.end, untyped(tobj))
                        value?.let { toTypedObject(it, linkEnd.property.typeInstance) } ?: nothing()
                    }
                    else -> when (propRes) {
                    null -> {
                        val obj = untyped(tobj)
                        val errorsBefore = issues.errors.size
                        val value = externalPropertyAccessor(obj, propertyName) //externalGetter.getProperty(obj, propertyName)
                        value?.let { toTypedObject(value, StdLibDefault.AnyType) }
                            ?: when {
                                // the object has the property, its value is absent
                                hasPropertyNamed(obj, propertyName) -> nothing()
                                // the accessor has already reported the error
                                issues.errors.size > errorsBefore -> nothing()
                                // EP14: neither the type nor the object has the property: a type error
                                else -> issueErrorReturnNothing(null, "Property '$propertyName' not found on '${if (obj is AsmStructure) obj.typeName.value else obj::class.simpleName}', using value \$nothing.")
                            }
                    }

                    else -> {
                        val propResOriginal = propRes.original
                        val obj = untyped(tobj)
                        when {
                            (null != propResOriginal.accessor) -> {
                                val value = propertyExecution(obj, propResOriginal)
                                value?.let { toTypedObject(value, propRes.typeInstance) }
                                    ?: unsetPropertyValue(obj, propertyName, propRes, propResOriginal)
                            }

                            (null != propResOriginal.accessorSuspend) -> {
                                val value = propertyExecution(obj, propResOriginal)
                                value?.let { toTypedObject(value, propRes.typeInstance) }
                                    ?: unsetPropertyValue(obj, propertyName, propRes, propResOriginal)
                            }

                            else -> {
                                val type = resolvedDefinitionOf(tobj.type)
                                val execResult = primitiveExecutor.propertyValue(obj, type, propResOriginal)
                                when (execResult) {
                                    null -> {
                                        val value = externalPropertyAccessor(obj, propertyName) //externalGetter.getProperty(obj, propertyName)
                                        value?.let { toTypedObject(value, propRes.typeInstance) }
                                            ?: unsetPropertyValue(obj, propertyName, propRes, propResOriginal)
                                    }

                                    else -> toTypedObject(execResult.value, propRes.typeInstance)
                                }
                            }
                        }
                    }
                }
                    }
            }
        }
    }

    private fun hasPropertyNamed(obj: Any, propertyName: String): Boolean = when (obj) {
        is AsmStructure -> obj.property.containsKey(PropertyValueName(propertyName))
        is Map<*, *> -> obj.containsKey(propertyName)
        else -> obj.reflect().allPropertyNames.contains(propertyName)
    }

    /**
     * The value of a property that is not set: \$nothing if the property is nullable, an empty collection if its type is a collection
     * (a collection property, e.g. of multiplicity 0..* in a metamodel, that is not set has no elements), otherwise an error.
     * The empty collection is made as a value set by an asm-transform is (a list, also for a Set or OrderedSet property), so that it
     * is used in the same way.
     */
    private fun unsetPropertyValue(obj: Any, propertyName: String, propRes: PropertyDeclaration, propResOriginal: PropertyDeclaration): TypedObject {
        val type = propRes.typeInstance
        return when {
            propResOriginal.typeInstance.isNullable -> nothing()
            type.resolvedDefinitionOrNull is CollectionType -> when (type.qualifiedTypeName) {
                StdLibDefault.Map.qualifiedName -> toTypedObject(emptyMap<Any, Any>(), type)
                StdLibDefault.ListSeparated.qualifiedName -> toTypedObject(emptyList<Any>().toSeparatedList<Any, Any, Any>(), type)
                else -> toTypedObject(emptyList<Any>(), type)
            }

            else -> issueErrorReturnNothing(null, "Executing property '$propertyName' on '${if (obj is AsmStructure) obj.typeName.value else obj::class.simpleName}' results in null, using value \$nothing.")
        }
    }

    private inline fun setPropertyInternal(
        tobj: TypedObject,
        propertyName: String,
        value: TypedObject,
        externalPropertyMutator: (obj: Any, name: String, isReference: Boolean, value: Any?) -> Unit,
        linkEndMutator: (association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) -> Unit,
        propertyMutation: (obj: Any, decl: PropertyDeclaration,value: Any?) -> Unit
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
                val propRes = allResolvedPropertyOf(tobj.type)[PropertyName(propertyName)]
                // a property owned by an association is a link end; its value is not held by the object
                val linkEnd = if (null == propRes) typesDomain.findAssociationOwnedEndOrNull(tobj.type, PropertyName(propertyName)) else null
                val r = propRes?.isReference ?: false
                when {
                    null != linkEnd -> {
                        val uv = if (resolvedDefinitionOf(value.type) == StdLibDefault.NothingType.resolvedDefinition) null else untyped(value)
                        linkEndMutator(linkEnd.association, linkEnd.end, untyped(tobj), uv)
                    }
                    else -> when (propRes) {
                    null -> {
                        val obj = untyped(tobj)
                        val uv = untyped(value)
                        externalPropertyMutator.invoke(obj, propertyName, r, uv)
                    }
                    else -> {
                        val propResOriginal = propRes.original
                        val obj = untyped(tobj)
                        when {
                            propResOriginal.accessor is KMutableProperty1<*, *> -> {
                                (propResOriginal.accessor as KMutableProperty1<Any, Any>).set(obj, value.untyped)
                            }
                            propResOriginal.accessorSuspend is KMutableProperty1<*, *> -> {
                                (propResOriginal.accessorSuspend as KMutableProperty1<Any, Any>).set(obj, value.untyped)
                            }
                            (null != propResOriginal.mutator) -> {
                                propertyMutation.invoke(obj, propResOriginal, value.untyped)
                            }
                            (null != propResOriginal.mutatorSuspend) -> {
                                propertyMutation.invoke(obj, propResOriginal, value.untyped)
                            }
                            //TODO suspend !
                            else -> {
                                val type = resolvedDefinitionOf(tobj.type)
                                val execResult = primitiveExecutor.propertyValue(obj, type, propResOriginal)
                                when (execResult) {
                                    null -> {
                                        val obj = untyped(tobj)
                                        val uv = untyped(value)
                                        externalPropertyMutator(obj, propertyName,r, uv) //externalGetter.getProperty(obj, propertyName)
                                    }

                                    else -> toTypedObject(execResult.value, propRes.typeInstance)
                                }
                            }
                        }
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
        methodExecution: (obj: Any, decl: MethodDefinition, args: List<*>) -> Any?
    ): TypedObject {
        val methRes = allResolvedMethodOf(tobj.type)[MethodName(methodName)]
        val argIssue = methRes?.let { checkMethodArguments(it, args) }
        return when {
            null != argIssue -> issueErrorReturnNothing(null, argIssue)
            // typed values are passed as they are, and the result is not re-typed
            null != methRes && hasTypedExecution(methRes.original) -> typedExecution(methRes.original, tobj, args)
            else -> executeMethodUntypedInternal(tobj, methRes, methodName, args, methodExecution)
        }
    }

    /**
     * null if 'args' fit the parameters of 'meth' (count, and a lambda where a Lambda is declared),
     * otherwise the message of the error.
     */
    private fun checkMethodArguments(meth: MethodDefinitionResolved, args: List<TypedObject>): String? {
        val required = meth.parameters.count { null == it.defaultValue }
        return when {
            args.size < required || args.size > meth.parameters.size ->
                "Method '${meth.name.value}' takes ${meth.parameters.size} argument(s), got ${args.size}, using value \$nothing."

            else -> meth.parameters.zip(args).firstNotNullOfOrNull { (p, a) ->
                when {
                    // TODO: std methods declare lambda parameters as type 'Lambda', which does not resolve (the std type is 'LambdaType'), so compare by name
                    isLambdaParameter(p) && a !is TypedLambda && a.self !is Function<*> ->
                        "Method '${meth.name.value}' argument '${p.name.value}' must be a lambda, got a value of type '${a.type.qualifiedTypeName.value}', using value \$nothing."

                    else -> null
                }
            }
        }
    }

    private fun isLambdaParameter(p: ParameterDeclaration): Boolean =
        p.typeInstance.typeName.value == "Lambda" || p.typeInstance.resolvedDefinitionOrNull == StdLibDefault.Lambda.resolvedDefinitionOrNull

    private inline fun executeMethodUntypedInternal(
        tobj: TypedObject,
        methRes: MethodDefinitionResolved?,
        methodName: String,
        args: List<TypedObject>,
        methodExecution: (obj: Any, decl: MethodDefinition, args: List<*>) -> Any?
    ): TypedObject {
        return when (methRes) {
            null -> {
                val obj = untyped(tobj)
                val arguments = args.map { untyped(it) }.toTypedArray()
                if (obj.reflect().kclass.reflect().allMemberFunctions.none { it.name == methodName }) {
                    return issueErrorReturnNothing(null, "Method '$methodName' not found on '${obj::class.simpleName}', using value \$nothing.") // EP14: a type error
                }
                val value = obj.reflect().call(methodName, *arguments)
                value?.let { toTypedObject(it, StdLibDefault.AnyType) }
                // could be validly null
                    ?: issueWarningReturnNothing(
                        null,
                        "Calling method '$methodName' on '${obj::class.simpleName}' results in null, using value \$nothing."
                    )
            }

            else -> {
                val typeDef = resolvedDefinitionOf(tobj.type)
                val arguments = args.map { untyped(it) }
                val obj = untyped(tobj)
                val methResOriginal = methRes.original
                when {
                    (null != methResOriginal.execution) -> {
                        val value = methodExecution.invoke(obj, methResOriginal, arguments)
                        value?.let { toTypedObject(value, methRes.returnType) }
                            ?: when {
                                methResOriginal.returnType.isNullable -> nothing()
                                else -> issueErrorReturnNothing(
                                    null,
                                    "Calling method '$methodName' on '${obj::class.simpleName}' results in null, using value \$nothing."
                                )
                            }
                    }

                    (null != methResOriginal.executionSuspend) -> {
                        val value = methodExecution.invoke(obj, methResOriginal, arguments)
                        value?.let { toTypedObject(value, methRes.returnType) }
                            ?: when {
                                methResOriginal.returnType.isNullable -> nothing()
                                else -> issueErrorReturnNothing(
                                    null,
                                    "Calling method '$methodName' on '${obj::class.simpleName}' results in null, using value \$nothing."
                                )
                            }
                    }

                    else -> {
                        val execResult = primitiveExecutor.methodCall(obj, typeDef, methResOriginal, arguments)
                        // val execResult = primitiveExecute(obj, typeDef, meth.original, arguments)//primitiveExecutor.methodCall(untyped(tobj), type, meth.original, arguments)
                        when (execResult) {
                            null -> when (methResOriginal) {
                                is MethodDefinitionDerived -> TODO()
                                // should have found execution if there is one
                                is MethodDefinitionPrimitive -> when {
                                    methResOriginal.returnType.isNullable -> nothing()
                                    else -> issueErrorReturnNothing(
                                        null,
                                        "using StdLibPrimitiveExecutionsForReflection not found for method '${methResOriginal}', using value \$nothing."
                                    )
                                }

                                else -> error("Subtype of MethodDeclaration not handled: '${this::class.simpleName}'")
                            }

                            else -> toTypedObject(execResult.value, methRes.returnType)
                        }
                    }
                }
            }
        }
    }

    private inline fun callFunctionInternal(
        function: FunctionDefinitionFloating,
        args: List<TypedObject>,
        typeReferenceResolver: (TypeReference) -> TypeInstance,
        functionExecution: (decl: FunctionDefinitionFloating, args: List<*>) -> Any?
    ): TypedObject {

        val arguments = args.map { untyped(it) }
        val returnType = function.returnTypeReference?.let { typeReferenceResolver.invoke(it) } ?: StdLibDefault.AnyType
        return when {
            (null != function.execution) -> {
                val value = functionExecution.invoke(function, arguments)
                value?.let { toTypedObject(value, returnType) } ?: issueErrorReturnNothing(null, "Executing function '${function.name.value}' results in null, using value \$nothing.")
            }

            (null != function.executionSuspend) -> {
                val value = functionExecution.invoke(function, arguments)
                value?.let { toTypedObject(value, returnType) } ?: issueErrorReturnNothing(null, "Executing function '${function.name.value}' results in null, using value \$nothing.")
            }

            else -> {
                val execResult = primitiveExecutor.functionCall(function.name.value, arguments)
                when (execResult) {
                    null -> error("Function '${function.name.value}' not executed.")
                    else -> toTypedObject(execResult.value, returnType)
                }
            }
        }
    }
}
