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
package net.akehurst.language.expressions.processor.w12

import net.akehurst.language.agl.Agl
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.objectgraph.api.checkImplementations
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class W12Greeter {
    fun greet(n: Long, name: String): String = "$name $n"
    fun shout(n: Int): String = "$n"
}

/**
 * W12 (DP6b, David 28 Dec 2026), checked as the mapping implements the types (David 29 Dec 2026): a method declared for a type with a
 * Kotlin class must have a function of that name in the class with exactly the declared parameters
 */
class test_MethodBindingCheck {

    init {
        // a class is found by its name through the kotlinx-reflect registry
        net.akehurst.kotlinx.reflect.KotlinxReflect.registerClass("net.akehurst.language.expressions.processor.w12.W12Greeter", W12Greeter::class)
    }

    private fun domainOf(types: String): TypesDomain {
        val typesStr = "namespace test.w12\n  import std\n" + types.trimIndent().prependIndent("  ")
        val res = Agl.registry.agl.types.processor!!.process(typesStr)
        val td = res.asm!!
        td.addNamespace(StdLibDefault)
        td.resolveImports()
        return td
    }

    private fun check(types: String): List<String> {
        val d = domainOf(types)
        val policy = ObjectMappingPolicy.reflection(d, listOf(Pair("test.w12", "net.akehurst.language.expressions.processor.w12")))
        val tds = d.namespace.filter { it !is StdLibDefault }.flatMap { it.ownedTypes }
        return policy.checkImplementations(tds).map { (_, i) -> "${i.definition?.code?.value}: ${i.message}" }
    }

    @Test
    fun method_with_the_declared_parameters__ok() =
        assertEquals(emptyList(), check("data W12Greeter { fun greet(n: Integer, name: String): String }"))

    @Test
    fun method_with_no_function__error() {
        val e = check("data W12Greeter { fun wave(n: Integer): String }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("TYP-035:") && e[0].contains("has no function 'wave'"), e[0])
    }

    @Test
    fun method_with_other_parameters__error() {
        // Integer is Long, the Kotlin function takes an Int
        val e = check("data W12Greeter { fun shout(n: Integer): String }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("TYP-035:") && e[0].contains("exactly these parameters"), e[0])
    }

    @Test
    fun method_with_another_number_of_parameters__error() {
        val e = check("data W12Greeter { fun greet(n: Integer): String }")
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("TYP-035:"), e[0])
    }

    @Test
    fun plain_constructor_parameter_of_type_with_class__no_warning() =
        assertEquals(emptyList(), check("data W12Greeter { constructor(x: String) }"))
}
