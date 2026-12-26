/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.objectgraph.api.TypedObject
import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_ObjectGraphByReflectionSuspending {

    private companion object {
        data class TestClass(
            val prop1: String,
            val prop2: Int,
            val prop3: TestClass?,
        )

        val testTypeModel = typesDomain("Test", true) {
            namespace("net.akehurst.language.expressions.processor") {
                data("TestClass") {
                }
            }
        }

        fun test() {

        }
    }

    @Test
    fun nothing() {
        val og = ObjectGraphAccessorMutatorByReflection(testTypeModel, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        val actual = og.nothing()
        val expected = Unit
        assertEquals(expected, actual.self)
    }

    @Test
    fun createPrimitiveValue_boolean() {
        val og = ObjectGraphAccessorMutatorByReflection(testTypeModel, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        val actual = og.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, true)
        val expected = true
        assertEquals(expected, actual.self)
    }

    @Test
    fun createTupleValue() = runTest {
        val og = ObjectGraphAccessorMutatorByReflection(testTypeModel, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        val props = mapOf(
            "a" to og.createPrimitiveValue(StdLibDefault.Integer.qualifiedTypeName, 1L),
            "b" to og.createPrimitiveValue(StdLibDefault.Boolean.qualifiedTypeName, true)
        )
        val actual = og.createTupleValue(props)
        val expected = AsmStructureSimple(StdLibDefault.TupleType.qualifiedName).also {
            it.setProperty(PropertyValueName("a"),1L)
            it.setProperty(PropertyValueName("b"),true)
        }
        // AsmStructureSimple equality is by identity; compare the type and property values
        val actualTuple = actual.self as AsmStructureSimple
        assertEquals(expected.qualifiedTypeName, actualTuple.qualifiedTypeName)
        assertEquals(expected.property.mapValues { it.value.value }, actualTuple.property.mapValues { (it.value.value as? TypedObject)?.self ?: it.value.value })
    }

    @Test
    fun getIndex() {
        val og = ObjectGraphAccessorMutatorByReflection(testTypeModel, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val list = og.typedAs(listOf("Adam", "Betty", "Charles"), StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)))

        val actual1 = og.getFromListWithIndex(list, 0)
        assertEquals("Adam", actual1.self)

        val actual2 = og.getFromListWithIndex(list, 1)
        assertEquals("Betty", actual2.self)

        val actual3 = og.getFromListWithIndex(list, 2)
        assertEquals("Charles", actual3.self)

        val actual4 = og.getFromListWithIndex(list, -1)
        assertEquals(Unit, actual4.self)
        assertEquals(1, og.issues.size)
        assertTrue(og.issues.contains(LanguageIssue(LanguageIssueKind.WARNING, LanguageProcessorPhase.INTERPRET, null, ExpressionsIssues.EXP_147_LIST_INDEX_OUT_OF_DOMAIN.code, "In getFromListWithIndex argument index '-1' out of range", data = null)), og.issues.toString())

        val actual5 = og.getFromListWithIndex(list, 5)
        assertEquals(Unit, actual5.self)
        assertEquals(2, og.issues.size)
        assertTrue(og.issues.contains(LanguageIssue(LanguageIssueKind.WARNING, LanguageProcessorPhase.INTERPRET, null, ExpressionsIssues.EXP_147_LIST_INDEX_OUT_OF_DOMAIN.code, "In getFromListWithIndex argument index '5' out of range", data = null)), og.issues.toString())

    }

    @Test
    fun object_getProperty() = runTest {
        val og = ObjectGraphAccessorMutatorByReflection(testTypeModel, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val obj = TestClass("A", 1, TestClass("B", 2, null))
        val tp = testTypeModel.findFirstDefinitionOrNull(SimpleName("TestClass"))!!.type()
        val tobj = og.typedAs(obj, tp)

        val actual1 = tobj.getPropertySuspend("prop1")
        assertEquals("A", actual1.self)

        val actual2 = tobj.getPropertySuspend("prop2")
        assertEquals(1L, actual2.self)

        val actual3 = tobj.getPropertySuspend("prop3")
        assertEquals(TestClass("B", 2, null), actual3.self)

        val actual4 = tobj.getPropertySuspend("prop3").getPropertySuspend("prop1")
        assertEquals("B", actual4.self)
    }

    @Test
    fun tuple_getProperty() = runTest {
        val og = ObjectGraphAccessorMutatorByReflection(testTypeModel, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val obj = mapOf(
            "prop1" to "A",
            "prop2" to 1,
            "prop3" to TestClass("B", 2, null)
        )
        val tp = StdLibDefault.TupleType.type()
        val tobj = og.typedAs(obj, tp)

        val actual1 = tobj.getPropertySuspend( "prop1")
        assertEquals("A", actual1.self)

        val actual2 = tobj.getPropertySuspend( "prop2")
        assertEquals(1L, actual2.self)

        val actual3 = tobj.getPropertySuspend( "prop3")
        assertEquals(TestClass("B", 2, null), actual3.self)

        val actual4 = tobj.getPropertySuspend( "prop3").getPropertySuspend("prop1")
        assertEquals("B", actual4.self)
    }

    @Test
    fun executeMethod_Primitive_map() = runTest {
        //given
        val og = ObjectGraphAccessorMutatorByReflection(
            testTypeModel,
            IssueHolder(LanguageProcessorPhase.INTERPRET),
            LocationMapDefault(),
        )
        val tObj = og.typedAs(
            listOf(
                og.typedAs(1L, StdLibDefault.Integer),
                og.typedAs(2L, StdLibDefault.Integer),
                og.typedAs(3L, StdLibDefault.Integer)
            ),
            StdLibDefault.List.type(listOf(StdLibDefault.Integer.asTypeArgument))
        )
        val sl: suspend (Any) -> String = { it: Any -> it.toString() }
        val lambda = og.typedAs(sl, StdLibDefault.Lambda)
        //when
        val actual = tObj.executeMethodSuspend( "map", listOf(lambda))

        //then
        assertTrue(actual.self is List<*>)
        assertEquals(listOf("1", "2", "3"), og.untyped(actual))
    }

    @Ignore
    @Test
    fun executeMethod_notInLib() {
        TODO()
    }

    @Ignore
    @Test
    fun cast() {
        TODO()
    }

    @Ignore
    @Test
    fun createStructureValue() {
        TODO()
    }
}