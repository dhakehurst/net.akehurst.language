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

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * '&p' / 'a.&p' gives the reference itself, a std Reference<T> (David 2026-12-01, choice 1):
 * its property 'reference' is the parts of the name (List<String>), 'value' the referred element (\$nothing until resolved).
 * As in the KerML std-metamodel variant, where an unnamed feature is named from 'general' ('ref general: Type').
 */
class test_ReferenceValueProperties {

    private companion object {
        val types = typesDomain("Test", true) {
            namespace("test") {
                data("Classifier") {
                    propertyOf(setOf(VAL), "name", "String", true)
                    propertyOf(setOf(REF, VAL), "general", "Classifier", true)
                }
            }
        }
        val classifierType = types.findTypeByQualifiedNameOrNull(QualifiedName("test.Classifier"))!!

        fun classifier(name: String?, general: Any?) = AsmStructureSimple("test.Classifier".asQualifiedName).also {
            if (null != name) it.setProperty(PropertyValueName("name"), name)
            if (null != general) it.setProperty(PropertyValueName("general"), general)
        }

        fun eval(self: AsmStructureSimple, expression: String) = let {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(types, null, issues, LocationMapDefault()))
            val actual = interpreter.evaluateStr(EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, classifierType.type())), expression)
            Pair(actual, issues)
        }

        fun typeOf(expression: String) = let {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val ns = types.findNamespaceOrNull(QualifiedName("test"))!!
            Pair(ExpressionTypeResolver(types, ns, issues, strict = true).typeOfExpressionStr(expression, classifierType), issues)
        }
    }

    @Test
    fun not_converted__name_parts() {
        // the resolver has not converted 'general' yet, it holds the qualified name as written
        val f = classifier(null, listOf("P", "A"))
        val (ref, issues) = eval(f, "&general")
        assertTrue(issues.all.isEmpty(), issues.toString())
        assertTrue(ref.self is AsmReference, ref.toString())
        assertEquals(StdLibDefault.Reference.qualifiedName, ref.type.resolvedDefinition.qualifiedName)

        val (parts, issues1) = eval(f, "\$self.&general.reference")
        assertTrue(issues1.all.isEmpty(), issues1.toString())
        assertEquals(ReferenceKey(listOf("P", "A")), parts.untyped)

        val (last, issues2) = eval(f, "\$self.&general.reference.part.last")
        assertTrue(issues2.all.isEmpty(), issues2.toString())
        assertEquals("A", last.self)

        val (value, issues3) = eval(f, "&general.value")
        assertTrue(issues3.all.isEmpty(), issues3.toString())
        assertEquals(Unit, value.self)

        // without '&', a property declared with the referred type: \$nothing until it is resolved (EP26)
        val (general, issues4) = eval(f, "general")
        assertTrue(issues4.all.isEmpty(), issues4.toString())
        assertEquals(Unit, general.self)

    }

    @Test
    fun unresolved__name_parts() {
        val f = classifier(null, AsmReferenceSimple(ReferenceKey(listOf("P", "A")), null))
        val (last, issues) = eval(f, "&general.reference.part.last")
        assertTrue(issues.all.isEmpty(), issues.toString())
        assertEquals("A", last.self)
        val (value, issues1) = eval(f, "&general.value")
        assertTrue(issues1.all.isEmpty(), issues1.toString())
        assertEquals(Unit, value.self)
    }

    @Test
    fun resolved__value_is_the_referred_element() {
        val a = classifier("A", null)
        val f = classifier(null, AsmReferenceSimple(ReferenceKey(listOf("P", "A")), a))
        val (name, issues) = eval(f, "&general.value.name")
        assertTrue(issues.all.isEmpty(), issues.toString())
        assertEquals("A", name.self)
        val (last, issues1) = eval(f, "&general.reference.part.last")
        assertTrue(issues1.all.isEmpty(), issues1.toString())
        assertEquals("A", last.self)
        // without '&' the referred element
        val (gname, issues2) = eval(f, "general.name")
        assertTrue(issues2.all.isEmpty(), issues2.toString())
        assertEquals("A", gname.self)
    }

    @Test
    fun reference_string__not_split_on_dot() {
        // issue #63: a name written as one String is one name, also when it contains '.'
        val ref = AsmReferenceSimple("P.A", null)
        assertEquals(listOf("P.A"), ref.reference.part)
        assertEquals("P.A", ref.referenceString)
        assertEquals("P.A", ref.written)
        assertNull(ref.value)
    }

    @Test
    fun static_type__reference_of_declared_type() {
        val (t, issues) = typeOf("&general")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(StdLibDefault.Reference.qualifiedName, t.resolvedDefinition.qualifiedName)
        assertEquals("Classifier", t.typeArguments.first().type.typeName.value)

        val (r, issues1) = typeOf("\$self.&general.reference.part.last")
        assertTrue(issues1.errors.isEmpty(), issues1.toString())
        assertEquals(StdLibDefault.String.qualifiedTypeName, r.qualifiedTypeName)

        val (v, issues2) = typeOf("&general.value.name")
        assertTrue(issues2.errors.isEmpty(), issues2.toString())
        assertEquals(StdLibDefault.String.qualifiedTypeName, v.qualifiedTypeName)

        // 'name' is a property of the referred element, not of the reference
        val (_, issues3) = typeOf("&general.name")
        assertTrue(issues3.errors.isNotEmpty(), issues3.toString())
    }
}
