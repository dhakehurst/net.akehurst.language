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
}
