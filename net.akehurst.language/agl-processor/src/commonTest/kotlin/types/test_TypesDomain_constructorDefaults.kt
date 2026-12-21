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

import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A constructor parameter may have a default value (an agl expression), used when an object is created without that argument (MA5, David 2026-12-21).
 */
class test_TypesDomain_constructorDefaults {

    private companion object {
        val TYPES = """
            namespace test
              import std
              data Opts { constructor(val level: Integer = 1, val tags: List<String> = List()) }
              data Thing { constructor(val name: String, val label: String = 'none', val opts: Opts = Opts() { }) }
        """.trimIndent()

        val td by lazy {
            TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(TYPES)).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                it.asm!!
            }
        }

        fun eval(expression: String): AsmStructure {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
            val res = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.of(emptyMap()), expression)
            assertTrue(issues.errors.isEmpty(), issues.toString())
            return res.self as AsmStructure
        }

        fun AsmStructure.str(name: String) = getProperty(PropertyValueName(name)).asString()
    }

    @Test
    fun parsed_default_values() {
        val thing = td.findFirstDefinitionByNameOrNull(SimpleName("Thing")) as DataType
        assertEquals(listOf(null, "'none'", "Opts() { }"), thing.constructors.single().parameters.map { it.defaultValue })
    }

    @Test
    fun asString_round_trip() {
        val str = td.asString()
        assertTrue(str.contains("label: String = 'none'"), str)
        val again = TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(str))
        assertTrue(again.allIssues.errors.isEmpty(), again.allIssues.toString())
        assertEquals(str, again.asm!!.asString())
    }

    @Test
    fun create_with_all_defaults() {
        val opts = eval("Opts() { }")
        assertEquals("1", opts.str("level"))
        assertEquals("List()", opts.str("tags"))
    }

    @Test
    fun create_by_name_with_some_defaults() {
        val thing = eval("Thing(name := 'a') { }")
        assertEquals("'a'", thing.str("name"))
        assertEquals("'none'", thing.str("label"))
        assertEquals("1", (thing.getProperty(PropertyValueName("opts")) as AsmStructure).str("level"))
    }

    @Test
    fun create_by_name_given_later_parameter() {
        val thing = eval("Thing(name := 'a', opts := Opts(level := 3) { }) { }")
        assertEquals("'none'", thing.str("label"))
        assertEquals("3", (thing.getProperty(PropertyValueName("opts")) as AsmStructure).str("level"))
    }
}
