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

import kotlin.reflect.KClass

// by Java reflection (the public methods, inherited ones included); a Kotlin Long parameter is a Java long, whose Kotlin class is Long
internal actual fun kotlinFunctionParameterClasses(cls: KClass<*>, name: String): List<List<KClass<*>?>>? =
    cls.java.methods.filter { it.name == name && it.isBridge.not() && it.isSynthetic.not() }.map { m ->
        val ps = m.parameterTypes.toList()
        val params = if (ps.lastOrNull() == kotlin.coroutines.Continuation::class.java) ps.dropLast(1) else ps
        params.map { it.kotlin }
    }
