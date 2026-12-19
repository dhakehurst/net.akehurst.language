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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.ValueType
import kotlin.reflect.full.memberProperties
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The M2mTransform types are written by hand; check that each type, property and constructor exists in the Kotlin classes,
 * so that the types do not drift from the code.
 */
class test_M2mTransform_typesMatchKotlin {

    @Test
    fun types_match_kotlin_classes() {
        val problems = mutableListOf<String>()
        M2mTransform.typesDomain.namespace
            .filter { it.qualifiedName.value.startsWith("net.akehurst.language.m2mTransform") }
            .forEach { ns ->
                ns.definition.forEach { td ->
                    val qn = td.qualifiedName.value
                    val kclass = try {
                        Class.forName(qn).kotlin
                    } catch (e: ClassNotFoundException) {
                        problems.add("no Kotlin class '$qn'")
                        null
                    }
                    if (null != kclass) {
                        val kProps = kclass.memberProperties.associateBy { it.name }
                        td.property.forEach { p ->
                            val kp = kProps[p.name.value]
                            when {
                                null == kp -> problems.add("'$qn' has no Kotlin property '${p.name.value}'")
                                p.typeInstance.isNullable != kp.returnType.isMarkedNullable ->
                                    problems.add("'$qn.${p.name.value}' nullable is ${p.typeInstance.isNullable}, in Kotlin ${kp.returnType.isMarkedNullable}")
                            }
                        }
                        val ctors = when (td) {
                            is DataType -> td.constructors
                            is ValueType -> td.constructors
                            else -> emptyList()
                        }
                        ctors.forEach { c ->
                            val names = c.parameters.map { it.name.value }
                            val found = kclass.constructors.any { kc -> kc.parameters.map { it.name } == names }
                            if (!found) problems.add("'$qn' has no Kotlin constructor (${names.joinToString()})")
                        }
                    }
                }
            }
        assertTrue(problems.isEmpty(), problems.joinToString(separator = "\n"))
    }
}
