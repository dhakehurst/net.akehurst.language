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

/**
 * W12: the parameter classes of each function named [name] of [cls] (a null class is not known, e.g. a parameter registered by number only),
 * an empty list if it has none, or null if this platform cannot tell (a class not registered with kotlinx-reflect outside the JVM).
 * The continuation of a suspend function is not a parameter.
 */
internal expect fun kotlinFunctionParameterClasses(cls: KClass<*>, name: String): List<List<KClass<*>?>>?
