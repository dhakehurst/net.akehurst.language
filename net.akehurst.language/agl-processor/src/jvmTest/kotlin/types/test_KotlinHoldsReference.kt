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

package net.akehurst.language.types

import net.akehurst.kotlinx.utils.Reference
import net.akehurst.language.asm.simple.AglAsm
import net.akehurst.language.asmTransform.processor.AsmTransform
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.completion.processor.AglCompletion
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.format.processor.AglFormat
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTest
import net.akehurst.language.reference.processor.AglCrossReference
import net.akehurst.language.scope.processor.AglScope
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.processor.AglTypes
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 'ref' means only that the target is not owned. Whether a Kotlin class holds a kotlinx Reference or the target object
 * is part of the Kotlin binding: kotlinHoldsReference (David 23 Dec 2026). This checks, for agl's own types,
 * that the setting of every 'ref' property matches the Kotlin type of its getter (JVM reflection).
 */
class test_KotlinHoldsReference {

    private val domains: List<TypesDomain> = listOf(
        AglBase.typesDomain, AglGrammar.typesDomain, AglTypes.typesDomain, AglExpressions.typesDomain,
        AglCrossReference.typesDomain, AglStyle.typesDomain, AglFormat.typesDomain, AglCompletion.typesDomain,
        AsmTransform.typesDomain, M2mTransform.typesDomain, M2mTransformTest.typesDomain, AglAsm.typesDomain, AglScope.typesDomain
    )

    private fun isReferenceType(t: Type): Boolean = when (t) {
        is Class<*> -> Reference::class.java.isAssignableFrom(t)
        is ParameterizedType -> isReferenceType(t.rawType)
        is WildcardType -> t.upperBounds.any { isReferenceType(it) }
        else -> false
    }

    /** true if the Kotlin getter of [propertyName] gives a kotlinx Reference, or a collection of them; null if no getter is found */
    private fun kotlinGivesReference(cls: Class<*>, propertyName: String): Boolean? {
        val cap = propertyName.replaceFirstChar { it.uppercase() }
        val getter = cls.methods.firstOrNull { it.parameterCount == 0 && (it.name == "get$cap" || it.name == propertyName) } ?: return null
        val rt = getter.genericReturnType
        return when {
            isReferenceType(rt) -> true
            rt is ParameterizedType && Collection::class.java.isAssignableFrom(rt.rawType as Class<*>) -> rt.actualTypeArguments.any { isReferenceType(it) }
            else -> false
        }
    }

    @Test
    fun setting_matches_Kotlin_type() {
        val mismatches = mutableSetOf<String>()
        domains.flatMap { it.namespace }.filter { it.qualifiedName.value != "std" }.flatMap { it.definition }
            .filterIsInstance<DataType>()
            .forEach { dt ->
                val cls = dt.implementation?.java ?: return@forEach
                dt.type().allResolvedProperty.filter { it.isReference && it.isStored }.forEach { p ->
                    val givesRef = kotlinGivesReference(cls, p.name.value)
                    when {
                        null == givesRef -> mismatches.add("${dt.qualifiedName.value}.${p.name.value}: no Kotlin getter on ${cls.simpleName}")
                        givesRef != p.kotlinHoldsReference -> mismatches.add(
                            "${dt.qualifiedName.value}.${p.name.value}: Kotlin ${if (givesRef) "holds a Reference" else "holds the object"}, kotlinHoldsReference = ${p.kotlinHoldsReference}"
                        )
                    }
                }
            }
        assertTrue(mismatches.isEmpty(), "kotlinHoldsReference does not match the Kotlin class:\n${mismatches.sorted().joinToString("\n")}")
    }
}
