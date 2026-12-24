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

package net.akehurst.kotlinx.komposite.common

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.language.asm.simple.AglAsm
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.asm.CreateObjectExpressionDefault
import net.akehurst.language.expressions.asm.FunctionCallDefault
import net.akehurst.language.expressions.asm.LiteralExpressionDefault
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.reference.asm.TypeGroupDefault
import net.akehurst.language.reference.processor.AglCrossReference
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Objects of agl's own ASMs, walked with agl's own type definitions (as the editor serialises them).
 * A deserialiser constructs an object from the properties that were written, matched by name to the constructor parameters,
 * so every constructor parameter that is not nullable must be written.
 */
class test_KompositeWalker_aglAsm {

    private fun registryFor(td: TypesDomain) = DatatypeRegistry().also { it.registerFromTypeModel(td, emptyMap()) }

    /** walks [obj] and returns, for each object walked, its type name and the names of the properties written for it */
    private fun walk(reg: DatatypeRegistry, obj: Any): List<Pair<DataType, List<String>>> {
        val objects = mutableListOf<Pair<DataType, MutableList<String>>>()
        val stack = mutableListOf<MutableList<String>>()
        val sut = kompositeWalker<String, String>(reg) {
            objectBegin { path, info, o, datatype ->
                val props = mutableListOf<String>()
                objects.add(Pair(datatype, props))
                stack.add(props)
                info
            }
            objectEnd { path, info, o, datatype -> stack.removeAt(stack.size - 1); info }
            propertyBegin { path, info, property -> stack.last().add(property.name.value); info }
        }
        sut.walk(WalkInfo("", ""), obj, null)
        return objects
    }

    private fun assertConstructorParametersWritten(walked: List<Pair<DataType, List<String>>>) {
        walked.forEach { (dt, written) ->
            val params = dt.constructors.firstOrNull()?.parameters ?: emptyList()
            params.forEach { p ->
                assertTrue(
                    written.contains(p.name.value) || p.typeInstance.isNullable,
                    "constructor parameter '${p.name.value}' of '${dt.name.value}' is not written, written: $written"
                )
            }
        }
    }

    @Test
    fun OptionHolder_ownOptions_written_and_matches_constructor() {
        val reg = registryFor(AglBase.typesDomain)
        val walked = walk(reg, OptionHolderDefault(null, mapOf("a" to "b")))
        assertEquals("OptionHolder", walked[0].first.name.value)
        assertTrue(walked[0].second.contains("ownOptions"), walked[0].second.toString())
        assertConstructorParametersWritten(walked)
    }

    // the type is named after the Kotlin interface (LiteralExpression), not after its implementation class (LiteralExpressionDefault)
    @Test
    fun LiteralExpression_found_by_implementation_class() {
        val reg = registryFor(AglExpressions.typesDomain)
        val walked = walk(reg, LiteralExpressionDefault(QualifiedName("std.String"), "x"))
        assertEquals("LiteralExpression", walked[0].first.name.value)
    }

    @Test
    fun TerminalSymbol_has_a_definition() {
        val res = Agl.registry.agl.grammar.processor!!.process(
            """
            namespace test
            grammar Test {
              S = 'a' B ;
              leaf B = "[b]" ;
            }
            """.trimIndent()
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val g = res.asm!!.allDefinitions.first()
        val ts = g.allResolvedTerminalSymbol.first { it.id == "'a'" }
        val reg = registryFor(AglGrammar.typesDomain)
        val walked = walk(reg, ts)
        assertEquals("TerminalSymbol", walked[0].first.name.value)
        assertEquals(listOf("id", "isPattern", "escapedValue", "grammar", "occurrence"), walked[0].second)
        assertConstructorParametersWritten(walked)
    }

    @Test
    fun ResolvableReferenceDefault_in_ref_list_walked_by_its_key() {
        val reg = registryFor(AglCrossReference.typesDomain)
        val tg = TypeGroupDefault(SimpleName("g"), listOf(ResolvableReferenceDefault(ReferenceKey(listOf("a", "B"))), ResolvableReferenceDefault(ReferenceKey(listOf("C")))))
        val walked = walk(reg, tg)
        assertEquals(listOf("TypeGroup", "ResolvableReferenceDefault", "ResolvableReferenceDefault"), walked.map { it.first.name.value })
        assertEquals(listOf("reference"), walked[1].second)
        assertConstructorParametersWritten(walked)
    }

    @Test
    fun expressions_literal_value_and_names_written() {
        val reg = registryFor(AglExpressions.typesDomain)
        val lit = LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, 1L)
        val expr = FunctionCallDefault(SimpleName("f"), listOf(lit, CreateObjectExpressionDefault(QualifiedName("a.B"), emptyList())))
        val walked = walk(reg, expr)
        assertEquals(listOf("FunctionCall", "LiteralExpression", "CreateObjectExpression"), walked.map { it.first.name.value })
        assertTrue(walked[1].second.contains("value"), walked[1].second.toString())
        assertConstructorParametersWritten(walked)
    }

    /** walks [obj] and returns the values of the value types walked (e.g. the parts of a ReferenceKey) */
    private fun walkValueTypes(reg: DatatypeRegistry, obj: Any): List<Pair<String, Any>> {
        val values = mutableListOf<Pair<String, Any>>()
        val sut = kompositeWalker<String, String>(reg) {
            valueType { path, info, data, type, value, mapper -> values.add(Pair(type.name.value, value)); info }
        }
        sut.walk(WalkInfo("", ""), obj, null)
        return values
    }

    // RQ10: AsmReferenceSimple.reference is a ReferenceKey, the AglAsm komposite declares it so (it was List<String>: the walker failed)
    @Test
    fun AsmReferenceSimple_reference_walked_as_ReferenceKey() {
        val reg = registryFor(AglAsm.typesDomain)
        val ref = AsmReferenceSimple(ReferenceKey(listOf("a", "b")), null)
        val walked = walk(reg, ref)
        assertEquals("AsmReferenceSimple", walked[0].first.name.value)
        assertTrue(walked[0].second.contains("reference"), walked[0].second.toString())
        assertConstructorParametersWritten(walked)
        assertEquals(listOf(Pair<String, Any>("ReferenceKey", listOf("a", "b"))), walkValueTypes(reg, ref))
    }

    // a reference written as one name: 'written' is that String
    @Test
    fun AsmReferenceSimple_written_as_one_name() {
        val reg = registryFor(AglAsm.typesDomain)
        val ref = AsmReferenceSimple("a", null)
        assertConstructorParametersWritten(walk(reg, ref))
        assertEquals(listOf(Pair<String, Any>("ReferenceKey", listOf("a"))), walkValueTypes(reg, ref))
    }

    // RQ10: a kotlinx reference held by a 'ref' property is written with its key, a ReferenceKey
    @Test
    fun ResolvableReferenceDefault_key_walked_as_ReferenceKey() {
        val reg = registryFor(AglCrossReference.typesDomain)
        val tg = TypeGroupDefault(SimpleName("g"), listOf(ResolvableReferenceDefault(ReferenceKey(listOf("a", "B")))))
        assertEquals(listOf(Pair<String, Any>("ReferenceKey", listOf("a", "B"))), walkValueTypes(reg, tg).filter { it.first == "ReferenceKey" })
    }
}
