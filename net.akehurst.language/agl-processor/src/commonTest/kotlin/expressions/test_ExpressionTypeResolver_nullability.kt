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

import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Q4 (David 25 Dec 2026), strict nullability: 'e as T' is typed T, 'e as? T' is typed T?,
 * navigation on a nullable receiver gives a nullable result.
 */
class test_ExpressionTypeResolver_nullability {

    private val tm = typesDomain("Test", true) {
        namespace("test", imports = listOf("std")) {
            data("C") {
                propertyPrimitiveType("name", "String", false)
            }
            data("A") { supertype("C") }
            data("Test") {
                propertyPrimitiveType("c", "C", false)
                propertyPrimitiveType("oc", "C", true)
                propertyPrimitiveType("os", "String", true)
            }
        }
    }
    private val dt = tm.findFirstDefinitionOrNull(SimpleName("Test"))!!
    private fun t(n: String, nullable: Boolean = false) = tm.findFirstDefinitionOrNull(SimpleName(n))!!.type(emptyList(), nullable)

    private fun check(expression: String, expected: TypeInstance) {
        for (strict in listOf(true, false)) {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            val actual = ExpressionTypeResolver(tm, tm.findNamespaceOrNull(QualifiedName("test"))!!, issues, strict).typeOfExpressionStr(expression, dt)
            assertEquals(expected, actual, "$expression (strict=$strict)")
            assertEquals(expected.isNullable, actual.isNullable, "$expression (strict=$strict) nullable")
            assertTrue(issues.errors.isEmpty(), "$expression (strict=$strict): $issues")
        }
    }

    @Test
    fun cast_is_typed_target() = check("c as A", t("A"))

    @Test
    fun cast_of_nullable_is_typed_target() = check("oc as A", t("A"))

    @Test
    fun safe_cast_is_typed_nullable_target() = check("c as? A", t("A", true))

    @Test
    fun navigation_on_not_nullable() = check("c.name", StdLibDefault.String)

    @Test
    fun navigation_on_nullable_property() = check("oc.name", StdLibDefault.String.nullable())

    @Test
    fun navigation_on_safe_cast() = check("(c as? A).name", StdLibDefault.String.nullable())

    @Test
    fun navigation_on_cast() = check("(oc as A).name", StdLibDefault.String)

    @Test
    fun method_on_nullable() = check("os.size", StdLibDefault.Integer.nullable())

    @Test
    fun nullable_stays_nullable_along_the_chain() = check("oc.name.size", StdLibDefault.Integer.nullable())
}
