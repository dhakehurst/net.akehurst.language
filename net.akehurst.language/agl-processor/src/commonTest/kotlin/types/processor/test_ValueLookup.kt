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
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmPrimitiveSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ValueLookupResult
import net.akehurst.language.objectgraph.api.ValueLookupSearch
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Lookup properties of value types (Part I W14 "Lookup properties", David 1 January 2027): `drv q: T? = lookup(c, n)`.
 * The static checks (TYP-056, TYP-057), the read through the installed search, and the end-of-step report (REF-058).
 */
class test_ValueLookup {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\\s+" ;
                sentence = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        fun languageErrors(types: String): List<String> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val proc = pr.processor ?: return pr.issues.errors.map { "${it.code?.value}: ${it.message}" }
            proc.typesDomain
            return (pr.issues.errors + proc.allIssues.errors).map { "${it.code?.value}: ${it.message}" }
        }

        fun codes(errors: List<String>) = errors.map { it.substringBefore(':') }

        fun domainOf(types: String): TypesDomain {
            val typesStr = "namespace test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val res = Agl.registry.agl.types.processor!!.process(typesStr)
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            val td = res.asm!!
            td.addNamespace(StdLibDefault)
            td.resolveImports()
            return td
        }

        const val TYPES = """
            data Item {
              val name: String
            }
            value Key(val context: String, val name: String) {
              drv item: Item? = lookup(context, name)
            }
            data Holder {
              cmp var items: List<Item>
              var key: Key?
              var keys: List<Key>
            }
        """

        fun item(name: String) = AsmStructureSimple("test.Item".asQualifiedName).also { it.setProperty(PropertyValueName("name"), AsmPrimitiveSimple.stdString(name)) }
        fun key(context: String, name: String) = AsmStructureSimple("test.Key".asQualifiedName).also {
            it.setProperty(PropertyValueName("context"), AsmPrimitiveSimple.stdString(context))
            it.setProperty(PropertyValueName("name"), AsmPrimitiveSimple.stdString(name))
        }

        /** a search that finds the items of the given names, whatever the context */
        fun searchIn(items: List<AsmStructureSimple>) = ValueLookupSearch { context, name, _, roots ->
            val n = (name as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: name
            ValueLookupResult(items.filter { (it.getProperty(PropertyValueName("name")) as net.akehurst.language.asm.api.AsmPrimitive).value == n }, listOf(context), roots)
        }
    }

    // --- static checks ---

    @Test
    fun lookup_property__no_error() {
        val errs = languageErrors(TYPES)
        assertEquals(emptyList(), codes(errs), errs.toString())
    }

    @Test
    fun stored_property_in_value_body__TYP_056() {
        val errs = languageErrors(
            """
            value Key(val name: String) {
              val other: String
            }
            """
        )
        assertEquals(listOf("TYP-056"), codes(errs), errs.toString())
    }

    @Test
    fun derivation_that_is_not_a_lookup__TYP_056() {
        val errs = languageErrors(
            """
            value Key(val name: String) {
              drv up: String? = name
            }
            """
        )
        assertTrue(codes(errs).contains("TYP-056"), errs.toString())
    }

    @Test
    fun lookup_argument_not_a_stored_property__TYP_056() {
        val errs = languageErrors(
            """
            data Item { val name: String }
            value Key(val name: String) {
              drv item: Item? = lookup(context, name)
            }
            """
        )
        assertEquals(listOf("TYP-056"), codes(errs), errs.toString())
    }

    @Test
    fun lookup_in_a_data_type__TYP_056() {
        val errs = languageErrors(
            """
            data Item { val name: String }
            data D {
              val context: String
              val name: String
              drv item: Item? = lookup(context, name)
            }
            """
        )
        assertEquals(listOf("TYP-056"), codes(errs), errs.toString())
    }

    @Test
    fun lookup_not_nullable__TYP_057() {
        val errs = languageErrors(
            """
            data Item { val name: String }
            value Key(val context: String, val name: String) {
              drv item: Item = lookup(context, name)
            }
            """
        )
        assertEquals(listOf("TYP-057"), codes(errs), errs.toString())
    }

    @Test
    fun lookup_of_a_value_type__TYP_057() {
        val errs = languageErrors(
            """
            value Other(val s: String)
            value Key(val context: String, val name: String) {
              drv other: Other? = lookup(context, name)
            }
            """
        )
        assertEquals(listOf("TYP-057"), codes(errs), errs.toString())
    }

    @Test
    fun value_type_with_lookup__printed_and_parsed_again() {
        val td = domainOf(TYPES)
        val vt = td.findTypeByQualifiedNameOrNull(QualifiedName("test.Key")) as ValueType
        val printed = vt.asStringInContext(vt.namespace)
        assertTrue(printed.contains("drv item:Item? = lookup(context, name)"), printed)
        val td2 = domainOf("data Item { val name: String }\n" + printed)
        val vt2 = td2.findTypeByQualifiedNameOrNull(QualifiedName("test.Key")) as ValueType
        assertTrue(ValueLookup.isLookupProperty(vt2.findOwnedPropertyOrNull(PropertyName("item"))!!))
    }

    // --- reading ---

    @Test
    fun read_before_resolution__nothing() {
        val td = domainOf(TYPES)
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
        val k = key("c", "a")
        val v = og.getProperty(og.toTypedObject(k, StdLibDefault.AnyType), "item")
        assertEquals(Unit, v.self, issues.toString())
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun read_with_search__finds_the_object() {
        val td = domainOf(TYPES)
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
        val a = item("a")
        og.installValueLookupSearch(searchIn(listOf(a, item("b"))))
        val v = og.getProperty(og.toTypedObject(key("c", "a"), StdLibDefault.AnyType), "item")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertSame(a, v.self)
        val none = og.getProperty(og.toTypedObject(key("c", "x"), StdLibDefault.AnyType), "item")
        assertEquals(Unit, none.self)
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun read_finding_several__REF_059() {
        val td = domainOf(TYPES)
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
        og.installValueLookupSearch(searchIn(listOf(item("a"), item("a"))))
        val v = og.getProperty(og.toTypedObject(key("c", "a"), StdLibDefault.AnyType), "item")
        assertEquals(Unit, v.self)
        assertEquals(listOf("REF-059"), issues.errors.map { it.code?.value }, issues.toString())
    }

    @Test
    fun equal_values_with_a_lookup__equal() {
        // lookup properties are not compared: values are equal by their stored properties
        val td = domainOf(TYPES)
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
        val interpreter = net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined(og)
        val r = interpreter.evaluateStr(
            net.akehurst.language.objectgraph.api.EvaluationContext.of(emptyMap()),
            "Key(context := 'c', name := 'a') { } == Key(context := 'c', name := 'a') { }"
        )
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(true, r.self)
    }

    // --- end of step (rule 10 (i)) ---

    @Test
    fun end_of_step__lookup_finding_nothing__REF_058_once_per_place() {
        val td = domainOf(TYPES)
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
        val a = item("a")
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also {
            it.setProperty(PropertyValueName("items"), net.akehurst.language.asm.simple.AsmListSimple(listOf(a)))
            it.setProperty(PropertyValueName("key"), key("c", "a"))
            it.setProperty(PropertyValueName("keys"), net.akehurst.language.asm.simple.AsmListSimple(listOf(key("c", "a"), key("c", "x"), key("c", "y"))))
        }
        og.installValueLookupSearch(searchIn(listOf(a)))
        og.beginStep(listOf(h))
        val stepIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        og.endOfStep(stepIssues, listOf(h))
        val found = stepIssues.errors.map { "${it.code?.value}: ${it.message}" }
        assertEquals(listOf("REF-058", "REF-058"), found.map { it.substringBefore(':') }, found.toString())
        assertTrue(found[0].contains("'keys' [1]") && found[1].contains("'keys' [2]"), found.toString())
    }

    @Test
    fun end_of_step__without_search__no_report() {
        val td = domainOf(TYPES)
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(td, null, issues, LocationMapDefault())
        val h = AsmStructureSimple("test.Holder".asQualifiedName).also { it.setProperty(PropertyValueName("key"), key("c", "x")) }
        og.beginStep(listOf(h))
        val stepIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        og.endOfStep(stepIssues, listOf(h))
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }
}
