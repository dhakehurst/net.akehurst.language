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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference

import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ID2 (David 15 Dec 2026): a Kotlin object stores no identity, its declared global identity ('globally-identify') is evaluated when needed.
 * Equality decision 6b-f with R2 (David 28 Dec 2026): a table row is compared with '==' and an object the row builds is read as a template
 * (its type and the properties it gives must match), so the declared global identity does not decide the match (it can be compared with '\$identity'
 * or '\$qualifiedIdentity'; 'sameIdentityAs' is gone, identity design v5.1). So a row whose object differs in a property it gives does not match, with or
 * without the declared identity.
 */
class test_m2mTransform_kotlinObjectIdentity {

    private companion object {
        // not a data class: equal only to itself
        class Thing(val owner: String, val name: String, val note: String) {
            // derived, computed by the object itself
            val qualifiedName: List<String> get() = listOf(owner, name)
        }

        val things = typesDomain("Things", true) {
            namespace("k") {
                data("Thing") {
                    constructor_ {
                        parameter(setOf(), "owner", "String")
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "note", "String")
                        execution { args -> Thing(args[0] as String, args[1] as String, args[2] as String) }
                    }
                    propertyOf(setOf(VAL, STR), "owner", "String")
                    propertyOf(setOf(VAL, STR), "name", "String")
                    propertyOf(setOf(VAL, STR), "note", "String")
                    propertyOf(setOf(VAL, DER), "qualifiedName", "List") { typeArgument("String") }
                }
            }
        }

        val labels = typesDomain("Labels", true) {
            namespace("l") { }
        }

        val thingRefs = crossReferenceDomain("Things") {
            declarationsFor("k") {
                globallyIdentify("Thing", "qualifiedName")
            }
        }

        val text = """
            namespace example
            transform ThingLabel(s:Things, d:Labels) {
                top table Label {
                    domain s :Thing   domain d :String
                    values Thing(owner := 'p', name := 'a', note := 'row') {} to 'pa'
                    values Thing(owner := 'p', name := 'b', note := 'row') {} to 'pb'
                    values Thing(owner := 'p', name := 'c', note := 'source') {} to 'pc'
                }
            }
        """.trimIndent()

        fun run(source: Thing, srcRefs: CrossReferenceDomain?): M2MTransformResult {
            val ogS = ObjectGraphAccessorMutatorByReflection(things, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault(), crossReferenceDomain = srcRefs)
            val ogD = ObjectGraphAccessorMutatorByReflection(labels, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            return Agl.transform(
                M2mTransformString(text),
                typeDomains = mapOf(DomainReference("s") to things, DomainReference("d") to labels),
                accessorMutators = mapOf(things.name to ogS, labels.name to ogD),
                domains = mapOf(DomainReference("s") to listOf(ogS.toTypedObject(source, things.findTypeByQualifiedNameOrNull(QualifiedName("k.Thing"))!!.type()))),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference("d")
            )
        }
    }

    @Test
    fun row_does_not_match_by_declared_global_identity() {
        // before 6b-f the declared global identity made the 'pb' row match
        val res = run(Thing("p", "b", "source"), thingRefs)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(emptyList(), res.targets.map { it.self.toString() })
    }

    @Test
    fun row_matches_as_template() {
        // R2: the row's object gives every property, all equal: it matches though it is another Kotlin object
        val res = run(Thing("p", "c", "source"), null)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf("pc"), res.targets.map { it.self.toString() })
    }

    @Test
    fun no_row_matches_without_declared_global_identity() {
        val res = run(Thing("p", "b", "source"), null)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(emptyList(), res.targets.map { it.self.toString() })
    }

    @Test
    fun no_row_matches_a_different_identity() {
        val res = run(Thing("q", "b", "source"), thingRefs)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(emptyList(), res.targets.map { it.self.toString() })
    }
}
