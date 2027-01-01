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
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ID1 (David 15 Dec 2026): the identity (semanticQualifiedPath) of AsmStructures created through an accessor-mutator (e.g. by an m2m transform)
 * is the one semantic analysis gives: the local identities of the scope-owning containers, then the structure's own local identity
 * for the scope it is in. Local identities are evaluated when a structure is constructed, the global identity when it is given a container.
 */
class test_CreatedObjectIdentity {

    private companion object {
        val CMP = PropertyCharacteristic.COMPOSITE
        val REF = PropertyCharacteristic.REFERENCE
        val VAR = PropertyCharacteristic.READ_WRITE

        val types = typesDomain("Test", true) {
            namespace("t") {
                data("Outer") {
                    constructor_ { parameter(setOf(), "name", "String") }
                    propertyOf(setOf(CMP, VAR), "group", "List") { typeArgument("Group") }
                }
                data("Group") {
                    constructor_ { parameter(setOf(), "name", "String") }
                    propertyOf(setOf(CMP, VAR), "member", "List") { typeArgument("Item") }
                    propertyOf(setOf(CMP, VAR), "wrapper", "Wrapper", true)
                }
                // a container that defines no scope
                data("Wrapper") {
                    propertyOf(setOf(CMP, VAR), "inner", "List") { typeArgument("Item") }
                }
                data("Item") {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "code", "String")
                    }
                    propertyOf(setOf(REF, VAR), "group", "Group", true)
                }
                // 'globally-identify' (GI7): a Cls has a declared global identity, its 'id' (set after construction)
                data("Pkg") {
                    constructor_ { parameter(setOf(), "name", "String") }
                    propertyOf(setOf(CMP, VAR), "cls", "List") { typeArgument("Cls") }
                }
                data("Cls") {
                    constructor_ { parameter(setOf(), "name", "String") }
                    propertyOf(setOf(CMP, VAR), "id", "List", true) { typeArgument("String") }
                }
                // identity design rule 9: a type whose identity is a 'globally-identify' (and has no 'refer-to' line) is looked up through the identity index
                data("GCls") {
                    supertype("Cls")
                    constructor_ { parameter(setOf(), "name", "String") }
                }
                // I5: references generated for a property by names (scope path) and by global identity
                data("Use") {
                    constructor_ { parameter(setOf(), "name", "String") }
                    propertyOf(setOf(REF, VAR), "byName", "Cls", true)
                    propertyOf(setOf(REF, VAR), "byGid", "GCls", true)
                }
                data("Qual") {
                    constructor_ {
                        parameter(setOf(), "p", "String")
                        parameter(setOf(), "q", "String")
                    }
                }
            }
        }

        val crossRefs = crossReferenceDomain("Test") {
            declarationsFor("t") {
                identify("Outer", "name")
                identify("Group", "name")
                // an Item is identified by its code in the root scope, by its name in a Group
                identify("Item", "code")
                identify("Qual", "List(p, q)")
                identify("Pkg", "name")
                identify("Cls", "name")
                globallyIdentify("GCls", "id")
                identify("Use", "name")
                globalPrefix("_g")
                reference("Use") {
                    property("byName", listOf("Cls"), null)
                    property("byGid", listOf("GCls"), null)
                }
                scope("Pkg") {
                    identify("Cls", "name")
                }
                scope("Outer") {
                    identify("Group", "name")
                }
                scope("Group") {
                    identify("Item", "name")
                }
            }
        }
    }

    private val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
    private val og = objectGraphSimpleAsm(types, crossRefs, issues, LocationMapDefault())

    private fun str(v: String) = og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v)
    private fun list(vararg els: TypedObject) = og.createCollection(StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument)), els.toList())
    private fun outer(name: String) = og.createStructureValue(QualifiedName("t.Outer"), mapOf("name" to str(name)))
    private fun group(name: String) = og.createStructureValue(QualifiedName("t.Group"), mapOf("name" to str(name)))
    private fun item(name: String, code: String) = og.createStructureValue(QualifiedName("t.Item"), mapOf("name" to str(name), "code" to str(code)))
    private fun pkg(name: String) = og.createStructureValue(QualifiedName("t.Pkg"), mapOf("name" to str(name)))
    private fun cls(name: String) = og.createStructureValue(QualifiedName("t.Cls"), mapOf("name" to str(name)))
    private fun gcls(name: String) = og.createStructureValue(QualifiedName("t.GCls"), mapOf("name" to str(name)))
    private fun path(o: TypedObject) = (o.self as AsmStructure).semanticQualifiedPath
    private fun scopePath(o: TypedObject) = (o.self as AsmStructure).semanticScopePath

    @Test
    fun root_object_is_identified_in_the_root_scope() {
        val g = group("g1")
        assertEquals(listOf("g1"), path(g))
        val i = item("a", "c1")
        assertEquals(listOf("c1"), path(i))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun contained_object_is_identified_in_the_scope_of_its_container() {
        val g = group("g1")
        val i = item("a", "c1")
        og.setProperty(g, "member", list(i))
        assertEquals(listOf("g1", "a"), path(i))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun container_that_defines_no_scope_is_skipped() {
        val g = group("g1")
        val w = og.createStructureValue(QualifiedName("t.Wrapper"), emptyMap())
        val i = item("a", "c1")
        og.setProperty(g, "wrapper", w)
        og.setProperty(w, "inner", list(i))
        assertEquals(listOf("g1", "a"), path(i))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun contents_given_before_their_container_is_contained() {
        val o = outer("o1")
        val g = group("g1")
        val w = og.createStructureValue(QualifiedName("t.Wrapper"), emptyMap())
        val i = item("a", "c1")
        og.setProperty(w, "inner", list(i))
        og.setProperty(g, "wrapper", w)
        assertEquals(listOf("g1", "a"), path(i))
        og.setProperty(o, "group", list(g))
        assertEquals(listOf("o1", "g1"), path(g))
        assertEquals(listOf("o1", "g1", "a"), path(i))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun moved_object_follows_its_container() {
        val g1 = group("g1")
        val g2 = group("g2")
        val i = item("a", "c1")
        og.setProperty(g1, "member", list(i))
        assertEquals(listOf("g1", "a"), path(i))
        og.setProperty(g1, "member", list())
        og.setProperty(g2, "member", list(i))
        assertEquals(listOf("g2", "a"), path(i))
    }

    @Test
    fun reference_follows_the_identity_of_the_referred_object() {
        val o = outer("o1")
        val g = group("g1")
        val i = item("a", "c1")
        og.setProperty(i, "group", g)
        val ref = (i.self as AsmStructure).getProperty(PropertyValueName("group")) as AsmReference
        assertEquals(listOf("g1"), ref.reference.part)
        og.setProperty(o, "group", list(g))
        assertEquals(listOf("o1", "g1"), ref.reference.part)
    }

    @Test
    fun list_valued_identity() {
        val q = og.createStructureValue(QualifiedName("t.Qual"), mapOf("p" to str("x"), "q" to str("y")))
        assertEquals(listOf("x", "y"), path(q))
    }

    @Test
    fun no_identity_after_construction_is_an_error() {
        val g = og.createStructureValue(QualifiedName("t.Group"), emptyMap())
        assertNull(path(g))
        assertEquals(1, issues.errors.size, issues.toString())
        assertTrue(issues.errors.first().message.contains("has no identity after construction"), issues.toString())
    }

    // identity design v5.1 rule 7: duplicates are found by qualified identity at the end of an m2m run (REF-077, test_m2mTransform_partnerByIdentity)
    // or of semantic analysis, no longer when the graph of created objects is complete
    @Test
    fun same_identity_twice_is_not_reported_when_complete() {
        val g = group("g1")
        og.setProperty(g, "member", list(item("a", "c1"), item("a", "c2")))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        og.objectGraphComplete(listOf(g))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun complete_sets_identities_from_the_roots() {
        val g = group("g1")
        val i = item("a", "c1")
        og.setProperty(g, "member", list(i))
        (i.self as AsmStructure).semanticQualifiedPath = null
        og.objectGraphComplete(listOf(g))
        assertEquals(listOf("g1", "a"), path(i))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun declared_global_identity_replaces_the_deduced_identity() {
        val p = pkg("p1")
        val c = gcls("a")
        // no declared identity yet: the deduced one
        assertEquals(listOf("a"), path(c))
        og.setProperty(c, "id", list(str("x"), str("y")))
        og.setProperty(p, "cls", list(c))
        assertEquals(listOf("x", "y"), path(c))
        // found by name where the scopes put it
        assertEquals(listOf("p1", "a"), scopePath(c))
        og.objectGraphComplete(listOf(p))
        assertEquals(listOf("x", "y"), path(c))
        assertEquals(listOf("p1", "a"), scopePath(c))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun declared_global_identity_without_value_keeps_the_deduced_identity() {
        val p = pkg("p1")
        val c = gcls("a")
        og.setProperty(p, "cls", list(c))
        assertEquals(listOf("p1", "a"), path(c))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        og.objectGraphComplete(listOf(p))
        // I11 (replaces GI5): no value is not an error, the deduced identity is kept
        assertEquals(listOf("p1", "a"), path(c))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    // identity design v5.1 rules 1, 7: definitions are told apart by declaration, so a 'globally-identify' identity equal to another type's identity
    // is not a duplicate (GI6 is gone with the deduced identity)
    @Test
    fun declared_global_identity_same_as_another_identity_is_not_a_duplicate() {
        val p1 = pkg("p1")
        val px = pkg("x")
        val c = gcls("a")
        og.setProperty(c, "id", list(str("x")))
        og.setProperty(p1, "cls", list(c))
        og.objectGraphComplete(listOf(p1, px))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun generated_reference_by_names_is_the_absolute_scope_path_with_the_global_prefix() {
        // I5: the text of a generated reference is the identifier its property is resolved by, here names: where the target is found by name
        val p = pkg("p1")
        val c = cls("a")
        og.setProperty(c, "id", list(str("x"), str("y")))
        og.setProperty(p, "cls", list(c))
        val u = og.createStructureValue(QualifiedName("t.Use"), mapOf("name" to str("u")))
        og.setProperty(u, "byName", c)
        val ref = (u.self as AsmStructure).getProperty(PropertyValueName("byName")) as AsmReference
        assertEquals(listOf("_g", "p1", "a"), ref.reference.part)
        og.objectGraphComplete(listOf(p, u))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun generated_reference_by_global_identifier_is_the_declared_global_identity() {
        val p = pkg("p1")
        val c = gcls("a")
        og.setProperty(c, "id", list(str("x"), str("y")))
        og.setProperty(p, "cls", list(c))
        val u = og.createStructureValue(QualifiedName("t.Use"), mapOf("name" to str("u")))
        og.setProperty(u, "byGid", c)
        val ref = (u.self as AsmStructure).getProperty(PropertyValueName("byGid")) as AsmReference
        assertEquals(listOf("x", "y"), ref.reference.part)
        og.objectGraphComplete(listOf(p, u))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun generated_reference_by_global_identifier_to_a_target_without_one_is_an_error() {
        // I11: a global identity is needed where a generated reference is by global identity
        val p = pkg("p1")
        val c = gcls("a")
        og.setProperty(p, "cls", list(c))
        val u = og.createStructureValue(QualifiedName("t.Use"), mapOf("name" to str("u")))
        og.setProperty(u, "byGid", c)
        val ref = (u.self as AsmStructure).getProperty(PropertyValueName("byGid")) as AsmReference
        assertEquals(emptyList(), ref.reference.part)
        og.objectGraphComplete(listOf(p, u))
        assertEquals(1, issues.errors.size, issues.toString())
        assertTrue(issues.errors.first().message.contains("'t.GCls' has no global identity ('globally-identify'), but a reference to it is looked up by global identity"), issues.toString())
    }
}
