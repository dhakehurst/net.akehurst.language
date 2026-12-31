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

package net.akehurst.language.expressions.processor.mappingtest

import net.akehurst.kotlinx.utils.ReferenceKey
import kotlinx.coroutines.test.runTest
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.ExternalGetterByReflection
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

// top level classes, so their qualified names are '<package>.<name>'
class Item(val id: String)
class Person(val name: String) {
    var nick: String = ""
    var friend: Any? = null
    var colleague: List<Any?> = emptyList()
    var title: String? = null
    var boss: Any? = null
    var motto: String = ""
    fun hello(other: String) = "hello $other from $name"
    suspend fun helloLater(other: String) = "later $other from $name"
}

class Range(val low: Long, val high: Long)

class Box(val content: String) {
    var label: String = ""
}

/**
 * The reflection and AsmSimple mappings (mapping redesign S3): typing by qualified class name with package rules (D3),
 * the warning for a simple name several types have (D1), and builder bindings not applied to AsmStructures (D8).
 */
class test_ObjectMappings {

    private companion object {
        const val PKG = "net.akehurst.language.expressions.processor.mappingtest"

        val types: TypesDomain = typesDomain("Test", true) {
            namespace("test.a") {
                data("Item") {
                    propertyOf(setOf(VAL, STR), "id", "String")
                }
                data("Person", Person::class) {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                    }
                    propertyOf(setOf(VAL, STR), "name", "String")
                    propertyOfWithBinding<Person, String>(setOf(VAL, DER), "shout", "String", accessor = { p -> p.name.uppercase() })
                    propertyOfWithBinding<Person, String>(setOf(VAR, STR), "nick", "String",
                        accessor = { p -> p.nick }, mutator = { p, v -> p.nick = v!! })
                    // a reference property bound to a Kotlin property that holds a kotlinx reference (EP27 for Kotlin objects)
                    propertyOfWithBinding<Person, Any?>(setOf(VAR, REF, STR), "friend", "Person", isNullable = true,
                        accessor = { p -> p.friend }, mutator = { p, v -> p.friend = v })
                    // a nullable property whose mutator refuses null (throws)
                    propertyOfWithBinding<Person, String>(setOf(VAR, STR), "motto", "String", isNullable = true,
                        accessor = { p -> p.motto }, mutator = { p, v -> p.motto = v ?: error("motto must not be null") })
                    // BT2: non-nullable properties that are not set yet: the accessor gives null, or throws
                    propertyOfWithBinding<Person, String?>(setOf(VAR, STR), "title", "String", accessor = { p -> p.title })
                    propertyOfWithBinding<Person, Any>(setOf(VAR, REF, STR), "boss", "Person", accessor = { p -> p.boss ?: error("Property boss is not optional, therefore it must be set") })
                    // a collection reference property: each name becomes a kotlinx reference
                    propertyOfWithBinding<Person, List<Any?>>(setOf(VAR, REF, STR), "colleague", "List",
                        accessor = { p -> p.colleague }, mutator = { p, v -> p.colleague = v ?: emptyList() }) {
                        typeArgument("Person")
                    }
                    // declared, without an execution: called by reflection
                    methodPrimitive("hello", "String") {
                        parameter("other", "String")
                    }
                }
            }
            namespace("test.c") {
                // no constructor execution: the class is constructed by reflection, with the arguments in the declared order
                data("Range", Range::class) {
                    constructor_ {
                        parameter(setOf(), "low", "Integer")
                        parameter(setOf(), "high", "Integer")
                    }
                    propertyOf(setOf(VAL, STR), "low", "Integer")
                    propertyOf(setOf(VAL, STR), "high", "Integer")
                }
                // only suspend bindings
                data("Box") {
                    constructor_ {
                        parameter(setOf(), "content", "String")
                        executionSuspend { args -> Box(args[0] as String) }
                    }
                    propertyOf(setOf(VAL, STR), "content", "String")
                    propertyOfWithBinding<Box, String>(setOf(VAR, STR), "label", "String",
                        accessorSuspend = { b -> b.label }, mutatorSuspend = { b, v -> b.label = v!! })
                    methodPrimitive("describe", "String") {
                        executionSuspend { self, _ -> "box of " + (self as Box).content }
                    }
                }
            }
            namespace("test.b") {
                data("Item") {
                    propertyOf(setOf(VAL, STR), "id", "String")
                }
            }
        }
    }

    private val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
    private fun str(og: ObjectGraphAccessorMutatorByReflection, v: String) = og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v)

    private fun ogWithRules(vararg rules: Pair<String, String>) =
        ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), ExternalGetterByReflection(types, rules.toList()))

    // --- D1 ---

    @Test
    fun typeFor_simpleNameOfSeveralTypes_warnsAndUsesFirst() {
        val og = ogWithRules()
        assertEquals(QualifiedName("test.a.Item"), og.typeFor(Item("i"), StdLibDefault.AnyType).qualifiedTypeName)
        assertTrue(issues.warnings.any { it.message.contains("which several types have (test.a.Item, test.b.Item)") }, issues.toString())
    }

    // --- D3 ---

    @Test
    fun typeFor_qualifiedClassName_byPackageRule() {
        val og = ogWithRules("test.b" to PKG)
        assertEquals(QualifiedName("test.b.Item"), og.typeFor(Item("i"), StdLibDefault.AnyType).qualifiedTypeName)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    @Test
    fun create_classNamedByPackageRule() {
        // classes are found by name only if registered with kotlinx-reflect (on every platform)
        KotlinxReflect.registerClass("$PKG.Item", Item::class)
        val og = ogWithRules("test.b" to PKG)
        val item = og.createStructureValue(QualifiedName("test.b.Item"), mapOf("id" to str(og, "x")))
        assertIs<Item>(item.self)
        assertEquals("x", og.getProperty(item, "id").self)
        assertEquals(QualifiedName("test.b.Item"), item.type.qualifiedTypeName)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    @Test
    fun create_noRule_noClass_givesAsmStructure() {
        val og = ogWithRules()
        val item = og.createStructureValue(QualifiedName("test.b.Item"), mapOf("id" to str(og, "x")))
        assertIs<AsmStructure>(item.self)
        assertEquals("x", og.getProperty(item, "id").self)
    }

    // --- D8 ---

    @Test
    fun simpleAsm_boundAccessor_readsStoredValue() {
        // the accessor is for Person objects, an AsmStructure of type Person has its own stored values
        val asm = objectGraphSimpleAsm(types, null, issues, LocationMapDefault())
        val p = asm.createStructureValue(QualifiedName("test.a.Person"), mapOf("name" to asm.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "ann")))
        assertIs<AsmStructure>(p.self)
        // before S3 the accessor was called with the AsmStructure, a ClassCastException
        assertTrue(asm.isNothing(asm.getProperty(p, "shout")))
        // a derived property without a derivation read on an AsmStructure: nothing implements it (issue #84, TE8, EXP-152)
        assertEquals(listOf("Derived property 'shout' of 'Person' has no derivation, and the object is not a Kotlin object that implements it"), issues.errors.map { it.message })
    }

    @Test
    fun simpleAsm_boundMutator_setsStoredValue() {
        val asm = objectGraphSimpleAsm(types, null, issues, LocationMapDefault())
        val str = { v: String -> asm.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v) }
        val p = asm.createStructureValue(QualifiedName("test.a.Person"), mapOf("name" to str("ann")))
        asm.setProperty(p, "nick", str("annie"))
        assertEquals("annie", asm.getProperty(p, "nick").self)
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun reflection_boundAccessor_stillUsedForKotlinObjects() {
        val og = ogWithRules()
        val p = og.createStructureValue(QualifiedName("test.a.Person"), mapOf("name" to str(og, "ann")))
        assertIs<Person>(p.self)
        assertEquals("ANN", og.getProperty(p, "shout").self)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    // --- S4: creation (R16, D11) ---

    private fun int(og: ObjectGraphAccessorMutatorByReflection, v: Long) = og.createPrimitiveValue(StdLibDefault.Integer.qualifiedTypeName, v)

    @Test
    fun create_byReflection_argumentsByName() {
        val og = ogWithRules()
        // given in the other order than declared
        val r = og.createStructureValue(QualifiedName("test.c.Range"), linkedMapOf("high" to int(og, 9), "low" to int(og, 1)))
        val range = assertIs<Range>(r.self)
        assertEquals(1L, range.low)
        assertEquals(9L, range.high)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    @Test
    fun create_suspendCall_usesExecutionSuspend() = runTest {
        val og = ogWithRules()
        val b = og.createStructureValueSuspend(QualifiedName("test.c.Box"), mapOf("content" to str(og, "toys")))
        assertEquals("toys", assertIs<Box>(b.self).content)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    @Test
    fun create_syncCall_onlyExecutionSuspend_givesErrorAndNothing() {
        val og = ogWithRules()
        val b = og.createStructureValue(QualifiedName("test.c.Box"), mapOf("content" to str(og, "toys")))
        assertTrue(og.isNothing(b))
        assertEquals(
            listOf("Constructor of 'test.c.Box' has only a suspend binding, it cannot be used by a non-suspending call."),
            issues.errors.map { it.message })
    }

    // --- S4: properties (D11) ---

    @Test
    fun property_syncCalls_onlySuspendBindings_giveErrors() {
        val og = ogWithRules()
        val b = og.toTypedObject(Box("toys").also { it.label = "L" }, og.typeFor(Box(""), StdLibDefault.AnyType))
        assertTrue(og.isNothing(og.getProperty(b, "label")))
        og.setProperty(b, "label", str(og, "M"))
        assertEquals("L", (b.self as Box).label)
        assertEquals(
            listOf(
                "Property 'label' of 'test.c.Box' has only a suspend binding, it cannot be used by a non-suspending call.",
                "Property 'label' of 'test.c.Box' has only a suspend binding, it cannot be set by a non-suspending call."
            ),
            issues.errors.map { it.message })
    }

    @Test
    fun property_boundMutator_nothingValue_nullable_givesNullToMutator() = runTest {
        // David 23 Dec 2026: \$nothing reaches the mutator as null, the binding decides what null means (e.g. clear a link)
        val og = ogWithRules()
        val p = person(og)
        val bob = Person("bob")
        (p.self as Person).friend = bob
        og.setProperty(p, "friend", og.nothing())
        assertEquals(null, (p.self as Person).friend)
        (p.self as Person).friend = bob
        og.setPropertySuspend(p, "friend", og.nothing())
        assertEquals(null, (p.self as Person).friend)
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    // the issues are a set, so the non-suspending and the suspending call are tested separately

    @Test
    fun property_boundMutator_nothingValue_notNullable_isError() = nothingNotNullable { og, p -> og.setProperty(p, "nick", og.nothing()) }

    @Test
    fun property_boundMutator_nothingValue_notNullable_isError_suspend() = nothingNotNullable { og, p -> og.setPropertySuspend(p, "nick", og.nothing()) }

    private fun nothingNotNullable(set: suspend (ObjectGraphAccessorMutatorByReflection, TypedObject) -> Unit) = runTest {
        val og = ogWithRules()
        val p = person(og)
        (p.self as Person).nick = "default"
        set(og, p)
        assertEquals("default", (p.self as Person).nick)
        assertEquals(listOf("Property 'nick' of 'test.a.Person' is not nullable, it cannot be set to \$nothing. Declare it nullable if it may be absent (see '\$nothing and Kotlin null' in the expressions documentation)."), issues.errors.map { it.message })
    }

    @Test
    fun property_boundMutator_throws_isError() = mutatorThrows { og, p -> og.setProperty(p, "motto", og.nothing()) }

    @Test
    fun property_boundMutator_throws_isError_suspend() = mutatorThrows { og, p -> og.setPropertySuspend(p, "motto", og.nothing()) }

    private fun mutatorThrows(set: suspend (ObjectGraphAccessorMutatorByReflection, TypedObject) -> Unit) = runTest {
        val og = ogWithRules()
        val p = person(og)
        (p.self as Person).motto = "carpe diem"
        set(og, p)
        assertEquals("carpe diem", (p.self as Person).motto)
        assertEquals(listOf("Setting property 'motto' of 'test.a.Person' failed: IllegalStateException: motto must not be null."), issues.errors.map { it.message })
    }

    @Test
    fun property_boundRefProperty_nameValue_givesUnresolvedKotlinxReference() {
        val og = ogWithRules()
        val p = person(og)
        og.setProperty(p, "friend", str(og, "bob"))
        val ref = (p.self as Person).friend
        assertIs<ResolvableReferenceDefault<*, *>>(ref)
        assertEquals(ReferenceKey(listOf("bob")), ref.reference)
        assertEquals(null, ref.resolved)
        // unresolved: the referred element is \$nothing, '&' gives the reference
        assertTrue(og.isNothing(og.getProperty(p, "friend")))
        val r = og.getPropertyAsReference(p, "friend")
        assertEquals(ReferenceKey(listOf("bob")), og.getProperty(r, "reference").self)
        // resolved by the owner of the Kotlin objects
        val bob = Person("bob")
        @Suppress("UNCHECKED_CAST")
        (ref as ResolvableReferenceDefault<ReferenceKey, Any>).resolved = bob
        assertEquals(bob, og.getProperty(p, "friend").self)
        assertEquals(bob, og.getProperty(r, "value").self)
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun property_boundCollectionRefProperty_nameValues_giveUnresolvedKotlinxReferences() {
        val og = ogWithRules()
        val p = person(og)
        val names = og.createCollection(
            StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument)),
            listOf(og.toTypedObject(listOf("P", "bob"), StdLibDefault.AnyType), str(og, "sue"))
        )
        og.setProperty(p, "colleague", names)
        val refs = (p.self as Person).colleague
        assertEquals(2, refs.size)
        refs.forEach { assertIs<ResolvableReferenceDefault<*, *>>(it) }
        assertEquals(listOf(ReferenceKey(listOf("P", "bob")), ReferenceKey(listOf("sue"))), refs.map { (it as ResolvableReferenceDefault<*, *>).reference })
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun property_boundAccessor_null_isNothing_noIssue() {
        val og = ogWithRules()
        val p = person(og)
        assertTrue(og.isNothing(og.getProperty(p, "title")))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun property_boundAccessor_exception_isError_andNothing() {
        val og = ogWithRules()
        val p = person(og)
        assertTrue(og.isNothing(og.getProperty(p, "boss")))
        assertEquals(1, issues.errors.size, issues.toString())
        assertTrue(issues.errors.first().message.contains("not optional"), issues.toString())
    }

    @Test
    fun property_boundAccessor_exception_asReference_isError_andNothing() {
        val og = ogWithRules()
        val p = person(og)
        assertTrue(og.isNothing(og.getPropertyAsReference(p, "boss")))
        assertEquals(1, issues.errors.size, issues.toString())
        assertTrue(issues.errors.first().message.contains("not optional"), issues.toString())
    }

    // --- S4: methods (call order, D11) ---

    private fun person(og: ObjectGraphAccessorMutatorByReflection) = og.toTypedObject(Person("ann"), og.typeFor(Person(""), StdLibDefault.AnyType))

    @Test
    fun method_declaredWithoutExecution_calledByReflection() {
        val og = ogWithRules()
        assertEquals("hello bob from ann", og.executeMethod(person(og), "hello", listOf(str(og, "bob"))).self)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    @Test
    fun method_notDeclared_calledByReflection() = runTest {
        val og = ogWithRules()
        assertEquals("later bob from ann", og.executeMethodSuspend(person(og), "helloLater", listOf(str(og, "bob"))).self)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }

    @Test
    fun method_notDeclared_suspendFunction_syncCall_givesErrorAndNothing() {
        val og = ogWithRules()
        assertTrue(og.isNothing(og.executeMethod(person(og), "helloLater", listOf(str(og, "bob")))))
        assertEquals(
            listOf("Method 'helloLater' of 'Person' is a suspend function, it cannot be used by a non-suspending call."),
            issues.errors.map { it.message })
    }

    @Test
    fun method_onlyExecutionSuspend_suspendCallUsesIt_syncCallGivesError() = runTest {
        val og = ogWithRules()
        val b = og.toTypedObject(Box("toys"), og.typeFor(Box(""), StdLibDefault.AnyType))
        assertEquals("box of toys", og.executeMethodSuspend(b, "describe", emptyList()).self)
        assertTrue(issues.all.isEmpty(), issues.toString())
        assertTrue(og.isNothing(og.executeMethod(b, "describe", emptyList())))
        assertEquals(
            listOf("Method 'describe' of 'test.c.Box' has only a suspend binding, it cannot be used by a non-suspending call."),
            issues.errors.map { it.message })
    }

    @Test
    fun method_onAsmStructure_notDeclared_notCalledByReflection() {
        val asm = objectGraphSimpleAsm(types, null, issues, LocationMapDefault())
        val p = asm.createStructureValue(QualifiedName("test.a.Person"), mapOf("name" to asm.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "ann")))
        // AsmStructureSimple has a Kotlin member 'getProperty', it is not a method of the type
        assertTrue(asm.isNothing(asm.executeMethod(p, "getProperty", listOf(asm.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "name")))))
        // EP14: an unknown method is a type error
        assertTrue(issues.errors.any { it.message.contains("Method 'getProperty' not found") }, issues.toString())
    }

    // --- S5: std properties and methods come from the std type bindings, there is no PrimitiveExecutor ---

    @Test
    fun std_propertiesAndMethods_withoutPrimitiveExecutor() = runTest {
        val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val list = og.toTypedObject(listOf("a", "b"), og.typeFor(listOf("a"), StdLibDefault.AnyType))
        assertEquals(2L, og.getProperty(list, "size").self)
        assertEquals("a", og.getProperty(list, "first").self)
        assertEquals("ab", og.getProperty(list, "join").self)
        assertEquals("b", og.executeMethod(list, "getOrNothing", listOf(int(og, 1))).self)
        assertEquals("b", og.executeMethodSuspend(list, "getOrNothing", listOf(int(og, 1))).self)
        assertEquals(true, og.executeMethod(list, "contains", listOf(str(og, "a"))).self)
        assertEquals(42L, og.executeMethod(str(og, "42"), "toInteger", emptyList()).self)
        assertTrue(issues.all.isEmpty(), issues.toString())
    }
}
