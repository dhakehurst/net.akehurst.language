/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.expressions.processor

import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmListSimple
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The run-time fixes that follow from the proofs of the formal definition (David 28 December 2026):
 * DP7a (an unresolved element of a ref collection after resolution, 'resolved()'), DP10a (an unset collection reads as an empty value of its kind).
 */
class test_Expressions_proofFixesRuntime {

    private companion object {
        val types = typesDomain("Test", true) {
            namespace("test", imports = listOf("std")) {
                data("Item") {
                    propertyOf(setOf(VAL), "name", "String", false)
                }
                data("SubItem") {
                    supertype("Item")
                }
                data("Holder") {
                    propertyOf(setOf(REF, VAR), "items", "List", false) { typeArgument("Item") }
                    propertyOf(setOf(REF, VAR), "maybeItems", "List", false) { typeArgument("Item", true) }
                    propertyOf(setOf(REF, VAR), "itemSet", "Set", false) { typeArgument("Item") }
                    propertyOf(setOf(CMP, VAR), "owned", "Set", false) { typeArgument("Item") }
                    propertyOf(setOf(CMP, VAR), "anyKind", "Collection", false) { typeArgument("Item") }
                }
            }
        }
        val holderType = types.findTypeByQualifiedNameOrNull(QualifiedName("test.Holder"))!!
        val itemType = types.findTypeByQualifiedNameOrNull(QualifiedName("test.Item"))!!

        // DP33a: a property whose tuple type has a field marked 'ref'
        init {
            val tt = net.akehurst.language.types.asm.StdLibDefault.TupleType.typeTuple(
                listOf(
                    net.akehurst.language.types.asm.TypeArgumentNamedSimple(net.akehurst.language.types.api.PropertyName("a"), itemType.type(), setOf(net.akehurst.language.types.api.PropertyCharacteristic.REFERENCE)),
                    net.akehurst.language.types.asm.TypeArgumentNamedSimple(net.akehurst.language.types.api.PropertyName("n"), net.akehurst.language.types.asm.StdLibDefault.Integer)
                )
            )
            (holderType as net.akehurst.language.types.api.StructuredType).appendPropertyStored(
                net.akehurst.language.types.api.PropertyName("t"), tt.nullable(),
                setOf(net.akehurst.language.types.api.PropertyCharacteristic.READ_WRITE, net.akehurst.language.types.api.PropertyCharacteristic.STORED), null, null
            )
            (holderType as net.akehurst.language.types.api.StructuredType).appendPropertyStored(
                net.akehurst.language.types.api.PropertyName("one"), itemType.type(),
                setOf(net.akehurst.language.types.api.PropertyCharacteristic.READ_WRITE, net.akehurst.language.types.api.PropertyCharacteristic.REFERENCE, net.akehurst.language.types.api.PropertyCharacteristic.STORED), null, null
            )
        }

        fun item(name: String) = AsmStructureSimple("test.Item".asQualifiedName).also { it.setProperty(PropertyValueName("name"), name) }

        fun eval(self: AsmStructureSimple, expression: String) = let {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(types, null, issues, LocationMapDefault()))
            val actual = interpreter.evaluateStr(EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, holderType.type())), expression)
            Pair(actual, issues)
        }

        fun elements(v: TypedObject): List<Any?> = (v.self as Collection<*>).map { (it as? TypedObject)?.self ?: it }

        val a = item("a")
        val b = item("b")
        fun refs() = AsmListSimple(listOf(AsmReferenceSimple("a", a), AsmReferenceSimple("x", null), AsmReferenceSimple("b", b)))
    }

    @Test
    fun DP7a_unresolved_element_after_resolution__error() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also { it.setProperty(PropertyValueName("items"), refs()) }
        val (_, issues) = eval(h, "items")
        assertTrue(issues.errors.any { it.code?.value == "EXP-105" }, issues.toString())
    }

    @Test
    fun DP7a_unresolved_element_of_nullable_element_type__nothing() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also { it.setProperty(PropertyValueName("maybeItems"), refs()) }
        val (v, issues) = eval(h, "maybeItems")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val els = elements(v)
        assertEquals(3, els.size, els.toString())
        assertSame(a, els[0])
        assertEquals(Unit, els[1])
        assertSame(b, els[2])
    }

    @Test
    fun DP7a_resolved_gives_the_resolved_targets_only() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also { it.setProperty(PropertyValueName("items"), refs()) }
        val (v, issues) = eval(h, "&items.resolved()")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val els = elements(v)
        assertEquals(2, els.size, els.toString())
        assertSame(a, els[0])
        assertSame(b, els[1])
    }

    @Test
    fun DP10a_unset_collection_is_empty_of_its_kind() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName)
        val (s, issues) = eval(h, "owned")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertTrue(s.self is Set<*>, "${s.self}")
        val (c, issues2) = eval(h, "anyKind")
        assertTrue(issues2.errors.isEmpty(), issues2.toString())
        assertTrue(c.self is net.akehurst.kotlinx.collections.Bag<*>, "${c.self}")
    }

    /** a tuple value (a: [a], n: 1), with field 'a' marked if [marked] */
    private fun tupleValue(a: Any, marked: Boolean) = AsmStructureSimple(net.akehurst.language.types.asm.StdLibDefault.TupleType.qualifiedName).also {
        it.setProperty(PropertyValueName("a"), a)
        it.setProperty(PropertyValueName("n"), 1L)
        if (marked) it.markedFields = setOf(PropertyValueName("a"))
    }

    @Test
    fun DP33a_object_at_ref_tuple_field_is_stored_as_reference_and_read_as_target() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also { it.setProperty(PropertyValueName("one"), AsmReferenceSimple("a", a)) }
        val (v, issues) = eval(h, "Holder() { t := tuple { a := one n := 1 } }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val created = v.self as AsmStructureSimple
        val stored = created.getPropertyOrNull(PropertyValueName("t")) as AsmStructureSimple
        assertEquals(setOf(PropertyValueName("a")), stored.markedFields)
        val ref = stored.getPropertyOrNull(PropertyValueName("a"))
        assertTrue(ref is AsmReferenceSimple, "$ref")
        assertSame(a, ref.value)
        val (read, issues2) = eval(created, "t.a")
        assertTrue(issues2.errors.isEmpty(), issues2.toString())
        assertSame(a, read.self)
        val (refRead, issues3) = eval(created, "t.&a")
        assertTrue(issues3.errors.isEmpty(), issues3.toString())
        assertSame(ref, refRead.self)
    }

    @Test
    fun DP33a_name_at_ref_tuple_field_is_stored_as_unresolved_reference() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName)
        val (v, issues) = eval(h, "Holder() { t := tuple { &a := 'x' n := 1 } }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val created = v.self as AsmStructureSimple
        val stored = created.getPropertyOrNull(PropertyValueName("t")) as AsmStructureSimple
        assertEquals(setOf(PropertyValueName("a")), stored.markedFields)
        val ref = stored.getPropertyOrNull(PropertyValueName("a"))
        assertTrue(ref is AsmReferenceSimple, "$ref")
        assertEquals(null, ref.value)
        assertEquals("test.Item", ref.targetTypeName?.value)
        val (read, issues2) = eval(created, "t.n")
        assertTrue(issues2.errors.isEmpty(), issues2.toString())
        assertEquals(1L, read.self)
    }

    @Test
    fun DP33a_unresolved_marked_field_after_resolution__error() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also { it.setProperty(PropertyValueName("t"), tupleValue(AsmReferenceSimple("x", null), true)) }
        val (_, issues) = eval(h, "t.a")
        assertTrue(issues.errors.any { it.code?.value == "EXP-105" }, issues.toString())
    }

    @Test
    fun D9a_tuple_without_its_marks__error() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also { it.setProperty(PropertyValueName("t"), tupleValue(a, false)) }
        val (_, issues) = eval(h, "t.a")
        assertTrue(issues.errors.any { it.code?.value == "EXP-148" }, issues.toString())
    }

    @Test
    fun DP34a_resolved_marked_field_equals_its_target() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also {
            it.setProperty(PropertyValueName("one"), AsmReferenceSimple("a", a))
            it.setProperty(PropertyValueName("t"), tupleValue(AsmReferenceSimple("a", a), true))
        }
        val (v, issues) = eval(h, "t == tuple { a := one n := 1 }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(true, v.self)
    }

    @Test
    fun DP34a_unresolved_marked_field_equals_only_the_same_reference() {
        val r = AsmReferenceSimple("x", null)
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also {
            it.setProperty(PropertyValueName("one"), AsmReferenceSimple("a", a))
            it.setProperty(PropertyValueName("t"), tupleValue(r, true))
        }
        val (v, issues) = eval(h, "t == tuple { a := one n := 1 }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(false, v.self)
        assertTrue(AglValueEquality.equal(tupleValue(r, true), tupleValue(r, true)))
        assertEquals(AglValueEquality.hash(tupleValue(AsmReferenceSimple("a", a), true)), AglValueEquality.hash(tupleValue(a, false)))
    }

    @Test
    fun DP32_2a_object_at_ref_property_records_its_runtime_type() {
        val h = AsmStructureSimple("test.Holder".asQualifiedName)
        val (v, issues) = eval(h, "Holder() { one := SubItem() { name := 'a' } }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val created = v.self as AsmStructureSimple
        val ref = created.property[PropertyValueName("one")]?.value
        assertTrue(ref is AsmReferenceSimple, "$ref")
        assertEquals("test.SubItem", ref.targetTypeName?.value)
    }
}
