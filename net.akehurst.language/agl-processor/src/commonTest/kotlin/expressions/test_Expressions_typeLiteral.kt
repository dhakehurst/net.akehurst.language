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

package net.akehurst.language.expressions.processor

import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.builder.asmSimple
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.asm.typeReferenceFromStringOrNull
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * RQ4-RQ7 (David 23 Dec 2026, 2_architecture/references-and-keys.md): the type literal 'T.$self', 'typeNamed(name)'
 * and 'std.Type.definition'
 */
class test_Expressions_typeLiteral {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("Item") {
                propertyPrimitiveType("name", "String", false)
                propertyPrimitiveType("Other", "String", false)
            }
            data("Other") {}
        }
    }
    private val item = tm.findFirstDefinitionOrNull(SimpleName("Item"))!!

    private fun typeAndErrors(expression: String, typesDomain: net.akehurst.language.types.api.TypesDomain = tm): Pair<TypeInstance, List<String>> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val self = when (typesDomain) {
            tm -> item
            else -> StdLibDefault.AnyType.resolvedDefinition
        }
        val ns = when (typesDomain) {
            tm -> tm.findNamespaceOrNull(net.akehurst.language.base.api.QualifiedName("test")) as net.akehurst.language.types.api.TypesNamespace
            else -> StdLibDefault
        }
        val t = ExpressionTypeResolver(typesDomain, ns, issues, true).typeOfExpressionStr(expression, self)
        return Pair(t, issues.errors.map { it.message })
    }

    private fun evaluate(expression: String): Any? {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val og = objectGraphSimpleAsm(tm, null, issues, LocationMapDefault())
        val self = asmSimple(typesDomain = tm) { element("Item") { propertyString("name", "a"); propertyString("Other", "b") } }.root[0]
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
        val actual = interpreter.evaluateStr(EvaluationContext.ofSelf(og.typedAs(self, item.type())), expression)
        assertTrue(interpreter.issues.errors.isEmpty(), interpreter.issues.toString())
        return og.untyped(actual)
    }

    // --- T.$self (RQ4, RQ6, RQ7) ---

    @Test
    fun type_literal__is_std_Type() {
        val (t, e) = typeAndErrors($$"String.$self")
        assertEquals(emptyList(), e)
        assertEquals(StdLibDefault.Type.type(), t)
    }

    @Test
    fun type_literal__qualified() {
        val (t, e) = typeAndErrors($$"test.Item.$self")
        assertEquals(emptyList(), e)
        assertEquals(StdLibDefault.Type.type(), t)
    }

    @Test
    fun type_literal__with_type_arguments() {
        val (t, e) = typeAndErrors($$"List<String>.$self")
        assertEquals(emptyList(), e)
        assertEquals(StdLibDefault.Type.type(), t)
    }

    @Test
    fun type_literal__navigation_after_it() {
        val (t, e) = typeAndErrors($$"List<String>.$self.name")
        assertEquals(emptyList(), e)
        assertEquals(StdLibDefault.String, t)
    }

    @Test
    fun type_literal__unknown_type__error() {
        val (_, e) = typeAndErrors($$"NoSuch.$self")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("'NoSuch'"), e[0])
    }

    @Test
    fun type_literal__root_is_a_property__error() {
        // RQ7: 'Other' is a property of self, so 'Other.$self' is not the type 'Other'
        val (_, e) = typeAndErrors($$"Other.$self")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("'Other' is a property of"), e[0])
    }

    @Test
    fun type_literal__root_is_a_variable__error() {
        val (_, e) = typeAndErrors($$"{ String := 1 in String.$self }")
        assertTrue(e.any { it.contains("'String' is a variable") }, e.toString())
    }

    @Test
    fun self_after_a_value__error() {
        val (_, e) = typeAndErrors($$"'abc'.$self")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("follows a type name"), e[0])
    }

    @Test
    fun type_literal__value() {
        assertEquals("String", evaluate($$"String.$self.name"))
        assertEquals("test.Item", evaluate($$"Item.$self.qualifiedName"))
        assertEquals("List", evaluate($$"List<String>.$self.name"))
        assertEquals("String", evaluate($$"List<String>.$self.typeArgument[0].name"))
        assertEquals(true, evaluate($$"String?.$self.isNullable"))
    }

    @Test
    fun type_literal__asString() {
        val proc = net.akehurst.language.agl.Agl.registry.agl.expressions.processor!!
        for (text in listOf($$"String.$self", $$"List<String>.$self", $$"String?.$self", $$"a.b.T.$self")) {
            val pr = proc.parse(text, net.akehurst.language.agl.Agl.parseOptions { goalRuleName("expression") })
            assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val sa = proc.syntaxAnalysis(pr.sppt!!)
            assertTrue(sa.issues.errors.isEmpty(), sa.issues.toString())
            assertEquals(text, (sa.asm as net.akehurst.language.expressions.api.Expression).asString(net.akehurst.kotlinx.utils.Indent(), emptyList()))
        }
    }

    // --- typeNamed (RQ4) ---

    @Test
    fun typeNamed__literal_found__std_Type() {
        val (t, e) = typeAndErrors("typeNamed('List<String>')")
        assertEquals(emptyList(), e)
        assertEquals(StdLibDefault.Type.type(), t)
    }

    @Test
    fun typeNamed__literal_not_found__error() {
        val (_, e) = typeAndErrors("typeNamed('NoSuch')")
        assertEquals(1, e.size, e.toString())
    }

    @Test
    fun typeNamed__literal_not_a_type_reference__error() {
        val (_, e) = typeAndErrors("typeNamed('a b')")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("is not a type reference"), e[0])
    }

    @Test
    fun typeNamed__not_a_literal__nullable_std_Type() {
        val (t, e) = typeAndErrors("typeNamed(name)")
        assertEquals(emptyList(), e)
        assertEquals(StdLibDefault.Type.type().nullable(), t)
    }

    @Test
    fun typeNamed__value() {
        assertEquals("test.Item", evaluate("typeNamed('Item').qualifiedName"))
        assertEquals("String", evaluate("typeNamed('List<String>').typeArgument[0].name"))
        assertEquals(Unit, evaluate("typeNamed('NoSuch')"))
    }

    @Test
    fun typeReferenceFromString() {
        fun s(tr: TypeReference?) = tr?.asString(net.akehurst.kotlinx.utils.Indent(), emptyList())
        assertEquals("a.b.T", s(typeReferenceFromStringOrNull("a.b.T")))
        assertEquals("Map<String, List<T?>>?", s(typeReferenceFromStringOrNull(" Map < String , List<T?> > ? ")))
        assertNull(typeReferenceFromStringOrNull("a b"))
        assertNull(typeReferenceFromStringOrNull("List<"))
        assertNull(typeReferenceFromStringOrNull("a."))
        assertNull(typeReferenceFromStringOrNull(""))
    }

    // --- std.Type.definition (RQ5) ---

    @Test
    fun definition__TypeDefinition_not_visible__error() {
        val (_, e) = typeAndErrors($$"String.$self.definition")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("TypeDefinition"), e[0])
    }

    @Test
    fun definition__TypeDefinition_visible__typed_TypeDefinition() {
        val (t, e) = typeAndErrors($$"String.$self.definition", M2mTransform.typesDomain)
        assertEquals(emptyList(), e)
        assertEquals("net.akehurst.language.types.api.TypeDefinition", t.qualifiedTypeName.value)
    }

    @Test
    fun definition__value_by_reflection() {
        val og = ObjectGraphAccessorMutatorByReflection(M2mTransform.typesDomain, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault(), net.akehurst.language.objectgraph.api.ObjectMappingPolicy.reflection(M2mTransform.typesDomain), StdFunctionLib)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
        val actual = interpreter.evaluateStr(EvaluationContext.of(emptyMap()), $$"String.$self.definition")
        assertTrue(interpreter.issues.errors.isEmpty(), interpreter.issues.toString())
        assertEquals(StdLibDefault.String.resolvedDefinition, og.untyped(actual))
    }
}
