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
}
