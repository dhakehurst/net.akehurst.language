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

import kotlinx.coroutines.test.runTest
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.ReferenceToObject
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins how ObjectGraphAccessorMutatorByReflection uses the bindings given with the types builder today
 * (stage S0 of the mapping redesign): implementation classes, constructor and method executions,
 * property accessors and mutators (sync and suspend), typing of Kotlin objects, AsmStructures for types without a class,
 * mixed graphs of Kotlin objects and AsmStructures, and association-owned ends held outside the objects.
 * A later stage that changes one of these on purpose updates the test, with the decision that changed it.
 */
class test_ObjectGraphBindings_characterisation {

    private companion object {
        // implementation classes
        class Person(val name: String) {
            var age: Long = 0 // std Integer values are Long
            var friend: Any? = null
            fun greet(other: String) = "hello $other from $name"
        }

        class Counter(val start: Long) {
            var count: Long = start
        }

        open class Animal(val name: String)
        class Dog(name: String) : Animal(name)

        // same simple name as a type in another namespace
        class Thing(val id: String)

        val types: TypesDomain = typesDomain("Test", true) {
            namespace("test.model") {
                data("Person", Person::class) {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "name", "String")
                    propertyOf(setOf(VAR, CMP, STR), "age", "Integer")
                    propertyOfWithBinding<Person, String>(setOf(VAL, CMP, DER), "shout", "String", accessor = { p -> p.name.uppercase() })
                    propertyOfWithBinding<Person, Any?>(setOf(VAR, REF, STR), "friend", "Any", isNullable = true,
                        accessor = { p -> p.friend }, mutator = { p, v -> p.friend = v })
                    methodPrimitive("greet", "String") {
                        parameter("other", "String")
                        execution { self, args -> (self as Person).greet(args[0] as String) }
                    }
                    methodPrimitive("greetTyped", "String") {
                        parameter("other", "String")
                        executionTyped { self, args -> self.accessor.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "typed " + (args[0].self as String)) }
                    }
                }
                data("Counter") {
                    constructor_ {
                        parameter(setOf(), "start", "Integer")
                        execution { args -> Counter((args[0] as Number).toLong()) }
                    }
                    propertyOfWithBinding<Counter, Long>(setOf(VAR, CMP, STR), "count", "Integer",
                        accessorSuspend = { c -> c.count }, mutatorSuspend = { c, v -> c.count = v!! })
                }
                data("Animal", Animal::class) {
                    propertyOf(setOf(VAL, CMP, STR), "name", "String")
                }
                data("Dog", Dog::class) {
                    supertype("Animal")
                }
                // no implementation class and no constructor execution
                data("Note") {
                    propertyOf(setOf(VAR, CMP, STR), "text", "String")
                    propertyOf(setOf(VAR, REF, STR), "about", "Person", isNullable = true)
                }
                data("Thing") {
                    propertyOf(setOf(VAL, CMP, STR), "id", "String")
                }
                data("Owner")
                data("Owned")
                association {
                    end("Owner", setOf(REF, VAR), "owner", isNullable = true, ownedByAssociation = true)
                    end("Owned", setOf(REF, VAR), "owned", isNullable = true, ownedByAssociation = true)
                }
            }
            namespace("test.other") {
                data("Thing") {
                    propertyOf(setOf(VAL, CMP, STR), "id", "String")
                }
            }
        }

        fun qn(n: String) = QualifiedName("test.model.$n")
    }

    private val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
    private val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())

    private fun str(v: String) = og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v)
    private fun int(v: Int) = og.createPrimitiveValue(StdLibDefault.Integer.qualifiedTypeName, v.toLong())
    private fun type(n: String) = types.findByQualifiedNameOrNull(qn(n))!!.type()
    private fun assertNoIssues() = assertTrue(issues.all.isEmpty(), issues.toString())

    // --- creation ---

    @Test
    fun create_implementationClass_byReflection() {
        val p = og.createStructureValue(qn("Person"), mapOf("name" to str("ann")))
        assertIs<Person>(p.self)
        assertEquals("ann", (p.self as Person).name)
        assertEquals(qn("Person"), p.type.qualifiedTypeName)
        assertNoIssues()
    }

    @Test
    fun create_constructorExecution() {
        val c = og.createStructureValue(qn("Counter"), mapOf("start" to int(3)))
        assertIs<Counter>(c.self)
        assertEquals(3L, (c.self as Counter).count)
        assertNoIssues()
    }

    @Test
    fun create_noClass_givesAsmStructure() {
        val n = og.createStructureValue(qn("Note"), emptyMap())
        assertIs<AsmStructure>(n.self)
        assertEquals(qn("Note"), (n.self as AsmStructure).qualifiedTypeName)
        assertNoIssues()
    }

    // --- properties of Kotlin objects ---

    @Test
    fun getProperty_noBinding_byReflection() {
        val p = og.toTypedObject(Person("bob"), type("Person"))
        assertEquals("bob", og.getProperty(p, "name").self)
        assertNoIssues()
    }

    @Test
    fun setProperty_noBinding_byReflection() {
        val person = Person("bob")
        val p = og.toTypedObject(person, type("Person"))
        og.setProperty(p, "age", int(42))
        assertEquals(42L, person.age)
        assertNoIssues()
    }

    @Test
    fun getProperty_accessorBinding() {
        val p = og.toTypedObject(Person("bob"), type("Person"))
        val v = og.getProperty(p, "shout")
        assertEquals("BOB", v.self)
        assertEquals(StdLibDefault.String.qualifiedTypeName, v.type.qualifiedTypeName)
        assertNoIssues()
    }

    @Test
    fun setProperty_mutatorBinding() {
        val person = Person("bob")
        val friend = Person("cat")
        og.setProperty(og.toTypedObject(person, type("Person")), "friend", og.toTypedObject(friend, type("Person")))
        // CN4 (David 17 Dec 2026): an object given to a 'ref' property is stored as a reference resolved to it
        val ref = assertIs<ReferenceToObject>(person.friend)
        assertSame(friend, ref.resolved)
        assertSame(friend, og.getProperty(og.toTypedObject(person, type("Person")), "friend").self)
        assertSame(ref, og.getPropertyAsReference(og.toTypedObject(person, type("Person")), "friend").self)
        assertNoIssues()
    }

    @Test
    fun refProperty_emptyReference_isUnset() {
        // CN5 (David 17 Dec 2026): a reference object with no key and no target is an unset property
        val person = Person("bob")
        person.friend = ResolvableReferenceDefault<List<String>, Any>(null)
        val p = og.toTypedObject(person, type("Person"))
        assertEquals(StdLibDefault.NothingType.qualifiedTypeName, og.getPropertyAsReference(p, "friend").type.qualifiedTypeName)
        assertEquals(StdLibDefault.NothingType.qualifiedTypeName, og.getProperty(p, "friend").type.qualifiedTypeName)
        assertNoIssues()
    }

    @Test
    fun suspendBindings_usedBySuspendCalls() = runTest {
        val counter = Counter(1L)
        val c = og.toTypedObject(counter, type("Counter"))
        assertEquals(1L, og.getPropertySuspend(c, "count").self)
        og.setPropertySuspend(c, "count", int(5))
        assertEquals(5L, counter.count)
        assertNoIssues()
    }

    @Test
    fun suspendOnlyAccessor_syncGet_givesNothingWithError() {
        // a sync read of a property with only a suspend accessor gives $nothing and an error issue saying so (S4, D11)
        val c = og.toTypedObject(Counter(1L), type("Counter"))
        val v = og.getProperty(c, "count")
        assertTrue(og.isNothing(v))
        assertEquals(
            listOf("Property 'count' of 'test.model.Counter' has only a suspend binding, it cannot be used by a non-suspending call, using value \$nothing."),
            issues.errors.map { it.message })
    }

    // --- methods ---

    @Test
    fun method_untypedExecution() {
        val p = og.toTypedObject(Person("bob"), type("Person"))
        assertEquals("hello ann from bob", og.executeMethod(p, "greet", listOf(str("ann"))).self)
        assertNoIssues()
    }

    @Test
    fun method_typedExecution() {
        val p = og.toTypedObject(Person("bob"), type("Person"))
        assertEquals("typed ann", og.executeMethod(p, "greetTyped", listOf(str("ann"))).self)
        assertNoIssues()
    }

    // --- typing of Kotlin objects ---

    @Test
    fun typeFor_byImplementationClass_mostSpecific() {
        assertEquals(qn("Dog"), og.typeFor(Dog("rex"), StdLibDefault.AnyType).qualifiedTypeName)
        assertEquals(qn("Animal"), og.typeFor(Animal("generic"), StdLibDefault.AnyType).qualifiedTypeName)
        assertNoIssues()
    }

    @Test
    fun typeFor_bySimpleName_firstFound() {
        // no implementation class: found by simple name, the first type with that name;
        // several types have that name, so a warning says which is used (S3, D1)
        assertEquals(qn("Thing"), og.typeFor(Thing("t"), StdLibDefault.AnyType).qualifiedTypeName)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertTrue(issues.warnings.any { it.message.contains("which several types have") && it.message.contains("using 'test.model.Thing'") }, issues.toString())
    }

    @Test
    fun typeFor_unknownClass_warningAndIfNotFound() {
        class Unknown
        assertEquals(StdLibDefault.AnyType, og.typeFor(Unknown(), StdLibDefault.AnyType))
        assertTrue(issues.warnings.any { it.message.contains("cannot get type for Unknown") }, issues.toString())
    }

    @Test
    fun typeFor_asmStructure_byItsTypeName() {
        assertEquals(qn("Note"), og.typeFor(AsmStructureSimple(qn("Note")), StdLibDefault.AnyType).qualifiedTypeName)
        assertNoIssues()
    }

    // --- AsmStructures and mixed graphs ---

    @Test
    fun asmStructure_setAndGet() {
        val n = og.createStructureValue(qn("Note"), emptyMap())
        og.setProperty(n, "text", str("hi"))
        assertEquals("hi", og.getProperty(n, "text").self)
        assertNoIssues()
    }

    @Test
    fun mixedGraph_asmStructureReferringToKotlinObject() {
        val n = og.createStructureValue(qn("Note"), emptyMap())
        val person = Person("bob")
        (n.self as AsmStructure).setProperty(PropertyValueName("about"), person)
        val about = og.getProperty(n, "about")
        assertSame(person, about.self)
        assertEquals(qn("Person"), about.type.qualifiedTypeName)
        assertEquals("bob", og.getProperty(about, "name").self)
        assertNoIssues()
    }

    @Test
    fun mixedGraph_kotlinObjectReferringToAsmStructure() {
        val person = Person("bob")
        val n = og.createStructureValue(qn("Note"), emptyMap())
        og.setProperty(n, "text", str("hi"))
        // a 'ref' property of a Kotlin object holds a kotlinx Reference; reading it gives the referred object (David 17 Dec 2026)
        person.friend = ResolvableReferenceDefault<List<String>, Any>(listOf("n")).also { it.resolved = n.self }
        val friend = og.getProperty(og.toTypedObject(person, type("Person")), "friend")
        assertSame(n.self, friend.self)
        assertEquals("hi", og.getProperty(og.toTypedObject(friend.self, StdLibDefault.AnyType), "text").self)
        assertNoIssues()
    }

    // --- association-owned ends ---

    @Test
    fun associationOwnedEnd_heldOutsideTheObjects() {
        val owner = og.createStructureValue(qn("Owner"), emptyMap())
        val owned = og.createStructureValue(qn("Owned"), emptyMap())
        // the end 'owned' is a property of Owner, and 'owner' of Owned
        og.setProperty(owner, "owned", owned)
        assertSame(owned.self, og.getProperty(owner, "owned").self)
        // not stored in the object itself
        assertTrue((owner.self as AsmStructure).property.isEmpty(), (owner.self as AsmStructure).property.toString())
        assertNoIssues()
    }

    @Test
    fun associationOwnedEnd_notShared_betweenAccessorMutators() {
        val owner = og.createStructureValue(qn("Owner"), emptyMap())
        val owned = og.createStructureValue(qn("Owned"), emptyMap())
        og.setProperty(owner, "owned", owned)
        val og2 = ObjectGraphAccessorMutatorByReflection(types, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        assertTrue(og2.isNothing(og2.getProperty(og2.toTypedObject(owner.self, type("Owner")), "owned")))
    }

    // --- objectGraphSimpleAsm ---

    @Test
    fun simpleAsm_createsAsmStructure_evenWithImplementationClass() {
        val asm = objectGraphSimpleAsm(types, null, issues, LocationMapDefault())
        val p = asm.createStructureValue(qn("Person"), mapOf("name" to str("ann")))
        assertIs<AsmStructure>(p.self)
        assertEquals("ann", asm.getProperty(p, "name").self)
    }
}
