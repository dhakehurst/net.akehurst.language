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

import net.akehurst.language.agl.expressions.processor.CustomFunctionBuilder
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP80 (David 24 Dec 2026): a function other than the std ones, given to the resolver in a FunctionLib, is typed by its declared
 * return type and its arguments are checked against its parameters; strict, a function found nowhere is an ERROR.
 */
class test_ExpressionTypeResolver_customFunction {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("A") {
                propertyPrimitiveType("name", "String", false)
                propertyPrimitiveType("count", "Integer", false)
            }
        }
    }
    private val dt = tm.findFirstDefinitionOrNull(SimpleName("A"))!!

    private val lib = object : FunctionLib {
        val own = listOf(
            CustomFunctionBuilder("label").apply {
                parameter("a", "A")
                returnType("String")
            }.build(),
            CustomFunctionBuilder("names").apply {
                parameter("prefix", "String")
                returnType("List") { typeArgument("String") }
            }.build(),
            CustomFunctionBuilder("noReturnType").apply {}.build()
        ).associateBy { it.name.value }
        override val declaration: List<FunctionDefinitionFloating> get() = own.values.toList()
        override fun findOwnedDeclarationOrNull(functionName: String) = own[functionName]
    }

    private fun type(expression: String, strict: Boolean = true): Pair<TypeInstance, List<String>> {
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val t = ExpressionTypeResolver(tm, tm.findNamespaceOrNull(net.akehurst.language.base.api.QualifiedName("test"))!!, issues, strict, functionLib = lib).typeOfExpressionStr(expression, dt)
        return Pair(t, issues.errors.map { it.message })
    }

    @Test
    fun call_typed_by_declared_return_type() {
        val (t, errs) = type("label(\$self)")
        assertEquals(StdLibDefault.String, t)
        assertTrue(errs.isEmpty(), errs.toString())
    }

    @Test
    fun call_typed_by_declared_return_type_with_type_arguments() {
        val (t, errs) = type("names(name)")
        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)), t)
        assertTrue(errs.isEmpty(), errs.toString())
    }

    @Test
    fun result_navigable() {
        val (t, errs) = type("label(\$self).size")
        assertEquals(StdLibDefault.Integer, t)
        assertTrue(errs.isEmpty(), errs.toString())
    }

    @Test
    fun no_declared_return_type_is_Nothing() {
        val (t, _) = type("noReturnType()")
        assertEquals(StdLibDefault.NothingType, t)
    }

    @Test
    fun wrong_number_of_arguments__error() {
        val (_, errs) = type("label(\$self, name)")
        assertEquals(listOf("Function 'label' takes 1 argument(s), 2 given"), errs)
    }

    @Test
    fun argument_of_wrong_type__error() {
        val (_, errs) = type("names(count)")
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("Argument 'prefix' of function 'names' has type 'String' but the value has type 'Integer'"), errs[0])
    }

    @Test
    fun unknown_function__error_when_strict() {
        val (t, errs) = type("unknown(name)")
        assertEquals(StdLibDefault.NothingType, t)
        assertEquals(listOf("Function 'unknown' not found, neither in std nor in the functions given"), errs)
    }

    @Test
    fun unknown_function__not_strict_is_Any() {
        val (t, errs) = type("unknown(name)", strict = false)
        assertEquals(StdLibDefault.AnyType, t)
        assertTrue(errs.isEmpty(), errs.toString())
    }
}
