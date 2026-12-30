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

import net.akehurst.kotlinx.reflect.KotlinxReflect
import kotlin.reflect.KClass

// from the kotlinx-reflect registry, the functions of the class and its registered supertypes; a class not registered cannot be told
internal actual fun kotlinFunctionParameterClasses(cls: KClass<*>, name: String): List<List<KClass<*>?>>? {
    KotlinxReflect.registeredClass(cls) ?: return null
    val seen = mutableSetOf<KClass<*>>()
    val result = mutableListOf<List<KClass<*>?>>()
    fun collect(c: KClass<*>) {
        if (seen.add(c).not()) return
        val rc = KotlinxReflect.registeredClass(c) ?: return
        rc.functions[name]?.forEach { f -> result.add(f.parameterTypes?.map { it.kclass } ?: List(f.arity) { null }) }
        rc.supertypes.forEach { collect(it) }
    }
    collect(cls)
    return result
}
