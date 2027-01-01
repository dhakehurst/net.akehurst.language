/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * identity design v5.1 rule 3 (Part I 'Keys', E-New): the identity of an object made by an expression is computed when its constructor and block have run,
 * and kept with it; a later write of a property that the identity reads is an ERROR (EXP-160) and does not change the object.
 */
class test_IdentityFixedAfterConstruction {

    private companion object {
        val VAR = PropertyCharacteristic.READ_WRITE

        val types = typesDomain("Test", true) {
            namespace("t") {
                data("Cls") {
                    constructor_ { parameter(setOf(), "name", "String") }
                    propertyOf(setOf(VAR), "note", "String", true)
                }
                data("Other") {
                    constructor_ { parameter(setOf(), "name", "String") }
                }
            }
        }

        val crossRefs = crossReferenceDomain("Test") {
            declarationsFor("t") {
                identify("Cls", "name")
            }
        }
    }

    private val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
    private val og = objectGraphSimpleAsm(types, crossRefs, issues, LocationMapDefault())
    private val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)

    private fun str(v: String) = og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v)
    private fun nameOf(o: Any) = (o as AsmStructure).getProperty(PropertyValueName("name")).let { (it as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: it }

    @Test
    fun identity_kept_when_built() {
        val c = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "Cls(name := 'A') {}")
        val id = (c.self as AsmStructureSimple).objectIdentity
        assertIs<ObjectIdentity.Known>(id)
        assertEquals(listOf<Any?>("A"), id.identity)
    }

    @Test
    fun write_of_identity_property_after_construction__error_and_unchanged() {
        val c = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "Cls(name := 'A') {}")
        og.setProperty(c, "name", str("B"))
        assertEquals(listOf("EXP-160"), issues.errors.map { it.code?.value }, issues.toString())
        assertEquals("A", nameOf(c.self))
    }

    @Test
    fun write_of_other_property__allowed() {
        val c = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "Cls(name := 'A') { note := 'n' }")
        og.setProperty(c, "note", str("m"))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun type_without_identity__write_allowed() {
        val c = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "Other(name := 'A') {}")
        assertEquals(ObjectIdentity.None, (c.self as AsmStructureSimple).objectIdentity)
        og.setProperty(c, "name", str("B"))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun equal_by_identity() {
        val r = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "Cls(name := 'A') {} == Cls(name := 'A') {}")
        assertEquals(true, og.valueOf(r))
        val s = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "Other(name := 'A') {} == Other(name := 'A') {}")
        assertEquals(false, og.valueOf(s))
    }

    // rule 5: no silent loss

    private fun evalSize(expr: String): Any? {
        val r = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), expr)
        return if (og.isNothing(r)) null else (og.valueOf(r) as Collection<*>).size
    }

    @Test
    fun set_of_two_different_equal_objects__error() {
        assertEquals(null, evalSize("Set(Cls(name := 'A') {}, Cls(name := 'A') {})"))
        assertEquals(listOf("EXP-161"), issues.errors.map { it.code?.value }, issues.toString())
    }

    @Test
    fun toSet_of_two_different_equal_objects__error() {
        assertEquals(null, evalSize("List(Cls(name := 'A') {}, Cls(name := 'A') {}).toSet()"))
        assertEquals(listOf("EXP-161"), issues.errors.map { it.code?.value }, issues.toString())
    }

    @Test
    fun set_of_the_same_object_twice__one_element() {
        val c = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "Cls(name := 'A') {}")
        val r = interpreter.evaluateStr(EvaluationContext.of(mapOf("c" to c)), "Set(c, c)")
        assertEquals(1, (og.valueOf(r) as Collection<*>).size, issues.toString())
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun set_of_different_identities__both_kept() {
        assertEquals(2, evalSize("Set(Cls(name := 'A') {}, Cls(name := 'B') {})"))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun set_of_equal_values__merged_without_error() {
        assertEquals(1, evalSize("Set(1, 1.0)"))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun set_of_tuples_holding_different_equal_objects__error() {
        assertEquals(null, evalSize("Set(tuple { c := Cls(name := 'A') {} }, tuple { c := Cls(name := 'A') {} })"))
        assertEquals(listOf("EXP-161"), issues.errors.map { it.code?.value }, issues.toString())
    }

    @Test
    fun map_keys_of_two_different_equal_objects__error() {
        assertEquals(null, evalSize("Map(Pair(Cls(name := 'A') {}, 1), Pair(Cls(name := 'A') {}, 2))"))
        assertEquals(listOf("EXP-161"), issues.errors.map { it.code?.value }, issues.toString())
    }

    @Test
    fun groupBy_keys_of_two_different_equal_objects__error() {
        assertEquals(null, evalSize("List(1, 2).groupBy({ e -> Cls(name := 'A') {} })"))
        assertEquals(listOf("EXP-161"), issues.errors.map { it.code?.value }, issues.toString())
    }

    @Test
    fun groupBy_keys_of_equal_values__merged_without_error() {
        assertEquals(1L, og.valueOf(interpreter.evaluateStr(EvaluationContext.of(emptyMap()), "List(1, 2).groupBy({ e -> 1 }).size")))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }
}
