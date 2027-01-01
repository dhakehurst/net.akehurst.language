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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A value type has one constructor, with one or more parameters (Part I W10, value lookups, 1 January 2027).
 * Its values are equal when their stored properties are equal.
 */
class test_Types_valueTypeParameters {

    private companion object {
        fun domainOf(types: String): Pair<TypesDomain, List<String>> {
            val typesStr = "namespace test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val res = Agl.registry.agl.types.processor!!.process(typesStr)
            val td = res.asm!!
            td.addNamespace(StdLibDefault)
            td.resolveImports()
            return Pair(td, res.allIssues.errors.map { "${it.code?.value}: ${it.message}" })
        }

        fun eval(td: TypesDomain, expression: String) = let {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(td, null, issues, LocationMapDefault()))
            val actual = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), expression)
            Pair(actual.self, issues)
        }

        const val KEY = """
            value Key(val context: String, val name: String, val isNullable: Boolean)
        """
    }

    @Test
    fun value_type_with_several_parameters__parsed() {
        val (td, errs) = domainOf(KEY)
        assertEquals(emptyList(), errs)
        val vt = td.findTypeByQualifiedNameOrNull(QualifiedName("test.Key")) as ValueType
        assertEquals(1, vt.constructors.size)
        assertEquals(listOf("context", "name", "isNullable"), vt.constructors[0].parameters.map { it.name.value })
        assertEquals(listOf("context", "name", "isNullable"), vt.property.map { it.name.value })
        assertTrue(vt.findOwnedPropertyOrNull(PropertyName("name"))!!.isStored)
    }

    @Test
    fun value_type_with_several_parameters__printed_and_parsed_again() {
        val (td, _) = domainOf(KEY)
        val vt = td.findTypeByQualifiedNameOrNull(QualifiedName("test.Key")) as ValueType
        val printed = vt.asStringInContext(vt.namespace)
        assertTrue(printed.contains("context") && printed.contains("name") && printed.contains("isNullable"), printed)
        val (td2, errs2) = domainOf(printed)
        assertEquals(emptyList(), errs2, printed)
        val vt2 = td2.findTypeByQualifiedNameOrNull(QualifiedName("test.Key")) as ValueType
        assertEquals(vt.constructors[0].parameters.map { it.name.value }, vt2.constructors[0].parameters.map { it.name.value })
    }

    @Test
    fun values_with_equal_stored_properties__equal() {
        val (td, _) = domainOf(KEY)
        val (v, issues) = eval(td, "Key(context := 'a', name := 'T', isNullable := false) { } == Key(context := 'a', name := 'T', isNullable := false) { }")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(true, v)
    }

    @Test
    fun values_differing_in_one_stored_property__not_equal() {
        val (td, _) = domainOf(KEY)
        val (v1, i1) = eval(td, "Key(context := 'a', name := 'T', isNullable := false) { } == Key(context := 'b', name := 'T', isNullable := false) { }")
        assertTrue(i1.errors.isEmpty(), i1.toString())
        assertEquals(false, v1)
        val (v2, i2) = eval(td, "Key(context := 'a', name := 'T', isNullable := false) { } == Key(context := 'a', name := 'T', isNullable := true) { }")
        assertTrue(i2.errors.isEmpty(), i2.toString())
        assertEquals(false, v2)
    }

    @Test
    fun value_type_property_holding_an_object__error() {
        // W14: a value holds only values, for each of its parameters
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\\s+" ;
                sentence = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val typesStr = """
            namespace test.Test
              import std
              data Item { }
              value Key(val name: String, val item: Item)
        """.trimIndent()
        val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
        val errs = pr.issues.errors + (pr.processor?.let { it.typesDomain; it.allIssues.errors } ?: emptyList())
        assertTrue(errs.any { it.code?.value == "TYP-037" }, errs.toString())
    }
}
