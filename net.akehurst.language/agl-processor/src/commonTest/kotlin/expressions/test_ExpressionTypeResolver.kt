/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_ExpressionTypeResolver {

    //TODO: more

    @Test
    fun typeOfExpressionStr__list() {

        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyListType("list", false) {
                        this.ref("String")
                    }
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!

        val expression = "list"
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val typeResolver = ExpressionTypeResolver(tm, StdLibDefault, issues)
        val actual = typeResolver.typeOfExpressionStr(expression, dt)

        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)), actual)
    }

    @Test
    fun typeOfExpressionStr__list_front() {

        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyListType("list", false) {
                        this.ref("String")
                    }
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!

        val expression = "list.front"

        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val typeResolver = ExpressionTypeResolver(tm, StdLibDefault, issues)
        val actual = typeResolver.typeOfExpressionStr(expression, dt)

        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)), actual)
    }

    @Test
    fun typeOfExpressionStr__list_front_join() {

        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyListType("list", false) {
                        this.ref("String")
                    }
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!

        val expression = "list.front.join"

        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val typeResolver = ExpressionTypeResolver(tm, StdLibDefault, issues)
        val actual = typeResolver.typeOfExpressionStr(expression, dt)

        assertEquals(StdLibDefault.String, actual)
    }

    @Test
    fun typeOfExpressionStr__list_join_as_String() {

        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyListType("list", false) {
                        this.ref("String")
                    }
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!

        val expression = "list.join as String"

        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val typeResolver = ExpressionTypeResolver(tm, StdLibDefault, issues)
        val actual = typeResolver.typeOfExpressionStr(expression, dt)

        assertEquals(StdLibDefault.String, actual)
    }

    @Test
    fun typeOfExpressionStr__list_list_string() {

        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyOf(setOf(CMP, VAL), "listOfList", "List", false) {
                        this.typeArgument("List") {
                            this.typeArgument("String")
                        }
                    }
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!

        val expression = "listOfList"
        val issues = IssueHolder(LanguageProcessorPhase.ALL)
        val typeResolver = ExpressionTypeResolver(tm, StdLibDefault, issues)
        val actual = typeResolver.typeOfExpressionStr(expression, dt)

        assertEquals(StdLibDefault.List.type(listOf(StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)).asTypeArgument)), actual)
    }


    // EP45 converters keep the element type
    @Test
    fun typeOfExpressionStr__list_converters() {
        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyListType("list", false) {
                        this.ref("String")
                    }
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!
        val elType = listOf(StdLibDefault.String.asTypeArgument)
        val cases = listOf(
            "list.toList()" to StdLibDefault.List.type(elType),
            "list.toSet()" to StdLibDefault.Set.type(elType),
            "list.toOrderedSet()" to StdLibDefault.OrderedSet.type(elType),
            "list.toOrderedSet().toList()" to StdLibDefault.List.type(elType),
        )
        for ((expression, expected) in cases) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val typeResolver = ExpressionTypeResolver(tm, StdLibDefault, issues)
            val actual = typeResolver.typeOfExpressionStr(expression, dt)
            assertEquals(expected, actual, expression)
            assertEquals(true, issues.errors.isEmpty(), "$expression: $issues")
        }
    }

    // the std functions List, Set, Pair and Map are typed from their arguments
    @Test
    fun typeOfExpressionStr__collection_functions() {
        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyPrimitiveType("name", "String", false)
                    propertyPrimitiveType("count", "Integer", false)
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!
        val s = StdLibDefault.String.asTypeArgument
        val i = StdLibDefault.Integer.asTypeArgument
        val cases = listOf(
            "List(name, name)" to StdLibDefault.List.type(listOf(s)),
            "Set(count)" to StdLibDefault.Set.type(listOf(i)),
            "Pair(name, count)" to StdLibDefault.Pair.type(listOf(s, i)),
            "Map(Pair(name, count), Pair('x', 1))" to StdLibDefault.Map.type(listOf(s, i)),
            // C7e: an empty collection literal has Bottom arguments
            "Map()" to StdLibDefault.Map.type(listOf(StdLibDefault.BottomType.asTypeArgument, StdLibDefault.BottomType.asTypeArgument)),
        )
        for ((expression, expected) in cases) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val typeResolver = ExpressionTypeResolver(tm, StdLibDefault, issues)
            val actual = typeResolver.typeOfExpressionStr(expression, dt)
            assertEquals(expected, actual, expression)
            assertEquals(true, issues.errors.isEmpty(), "$expression: $issues")
        }
    }


    @Test
    fun typeOfExpressionStr__map_index() {
        // EP63, C11 (David 28 Dec 2026): m[k] is the value for key k, V (a missing key fails the evaluation); the key must conform to the key type; Map has no method 'get'
        val tm = typesDomain("Test", true) {
            namespace("test") {
                data("Test") {
                    propertyPrimitiveType("name", "String", false)
                    propertyPrimitiveType("count", "Integer", false)
                }
            }
        }
        val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!
        for (strict in listOf(true, false)) {
            val okCases = listOf(
                // C11 (David 28 Dec 2026): 'm[k] : V' (a missing key fails), 'getOrNothing' gives 'V?' / 'E?'
                "Map(Pair(name, count))[name]" to StdLibDefault.Integer,
                "Map(Pair(name, count))['x']" to StdLibDefault.Integer,
                "Map(Pair(name, count)).getOrNothing(name)" to StdLibDefault.Integer.nullable(),
                "List(name, name)[0]" to StdLibDefault.String,
                "List(name, name).getOrNothing(0)" to StdLibDefault.String.nullable(),
            )
            for ((expression, expected) in okCases) {
                val issues = IssueHolder(LanguageProcessorPhase.ALL)
                val actual = ExpressionTypeResolver(tm, StdLibDefault, issues, strict).typeOfExpressionStr(expression, dt)
                assertEquals(expected, actual, "$expression (strict=$strict)")
                assertEquals(true, issues.errors.isEmpty(), "$expression (strict=$strict): $issues")
            }
            val errorCases = listOf(
                "Map(Pair(name, count))[count]" to "Index value of type 'std.Integer' does not conform to the Map key type 'std.String'",
                "Map(Pair(name, count)).get(name)" to "Type 'Map' has no method 'get'",
            )
            for ((expression, expected) in errorCases) {
                val issues = IssueHolder(LanguageProcessorPhase.ALL)
                ExpressionTypeResolver(tm, StdLibDefault, issues, strict).typeOfExpressionStr(expression, dt)
                assertTrue(issues.errors.any { it.message.contains(expected) }, "$expression (strict=$strict): $issues")
            }
        }
    }
}
