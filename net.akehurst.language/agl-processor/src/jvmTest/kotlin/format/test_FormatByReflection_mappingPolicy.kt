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

package net.akehurst.language.format.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.Mapped
import net.akehurst.language.objectgraph.api.ObjectMapping
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals

/** Agl.formatByReflection uses the mapping policy it is given (S6) */
class test_FormatByReflection_mappingPolicy {

    /** its 'label' is not a Kotlin property, only [ValuesMapping] reads it */
    class TestObject(val values: Map<String, String>)

    object ValuesMapping : ObjectMapping {
        override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (obj) {
            is TestObject -> Mapped.Handled(obj.values[propertyName])
            else -> Mapped.NotMine
        }
    }

    private val types = typesDomain("Test", true) {
        namespace("net.akehurst.language.format.processor.test_FormatByReflection_mappingPolicy") {
            data("TestObject") { propertyOf(setOf(VAL), "label", "String") }
        }
    }

    private val template = FormatString(
        """
        namespace net.akehurst.language.format.processor.test_FormatByReflection_mappingPolicy
        format T {
          TestObject -> "${'$'}label"
        }
        """
    )

    @Test
    fun given_policy_is_used() {
        val policy = ObjectMappingPolicy(listOf(ValuesMapping) + ObjectMappingPolicy.reflection(types, IssueHolder()).mappings)
        val res = Agl.formatByReflection(template, types, TestObject(mapOf("label" to "from-mapping")), mappingPolicy = policy)
        assertEquals("from-mapping", res.sentence, res.issues.toString())
    }
}
