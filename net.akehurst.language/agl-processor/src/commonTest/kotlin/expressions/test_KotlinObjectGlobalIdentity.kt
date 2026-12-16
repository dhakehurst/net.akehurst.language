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

import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * ID2 (David 15 Dec 2026): a Kotlin object stores no identity, its declared global identity ('globally-identify') is evaluated whenever it is needed.
 */
class test_KotlinObjectGlobalIdentity {

    private companion object {
        class Thing(val owner: String, val name: String) {
            // derived, computed by the object itself
            val qualifiedName: List<String> get() = listOf(owner, name)
        }

        class Other(val name: String)

        val RO = PropertyCharacteristic.READ_ONLY

        val types = typesDomain("Test", true) {
            namespace("k") {
                data("Thing") {
                    constructor_ {
                        parameter(setOf(), "owner", "String")
                        parameter(setOf(), "name", "String")
                        execution { args -> Thing(args[0] as String, args[1] as String) }
                    }
                    propertyOf(setOf(RO, PropertyCharacteristic.DERIVED), "qualifiedName", "List") { typeArgument("String") }
                }
                data("Other") {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        execution { args -> Other(args[0] as String) }
                    }
                }
            }
        }

        val crossRefs = crossReferenceDomain("Test") {
            declarationsFor("k") {
                globallyIdentify("Thing", "qualifiedName")
            }
        }
    }

    private val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)

    @Test
    fun declared_identity_is_evaluated_on_the_object() {
        val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), crossReferenceDomain = crossRefs)
        val t = og.toTypedObject(Thing("p", "a"), StdLibDefault.AnyType)
        assertEquals(listOf("p", "a"), og.globalIdentityOf(t))
    }

    @Test
    fun distinct_objects_with_the_same_declared_identity() {
        val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), crossReferenceDomain = crossRefs)
        val t1 = og.toTypedObject(Thing("p", "a"), StdLibDefault.AnyType)
        val t2 = og.toTypedObject(Thing("p", "a"), StdLibDefault.AnyType)
        assertEquals(og.globalIdentityOf(t1), og.globalIdentityOf(t2))
    }

    @Test
    fun no_declared_identity() {
        val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), crossReferenceDomain = crossRefs)
        assertNull(og.globalIdentityOf(og.toTypedObject(Other("x"), StdLibDefault.AnyType)))
    }

    @Test
    fun no_references_definition() {
        val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        assertNull(og.globalIdentityOf(og.toTypedObject(Thing("p", "a"), StdLibDefault.AnyType)))
    }
}
