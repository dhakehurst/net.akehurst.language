/*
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

package net.akehurst.language.base.api

import net.akehurst.kotlinx.utils.Reference

/**
 * The key of a reference made from a written name: the name as written (TP7, David 18 Dec 2026).
 * Code that means the target uses [Reference.resolved]; code that means what was written
 * (before resolution, in error messages, in asString) uses the key.
 * Temporary: kotlinx Reference.reference becomes non-null (option A, David 18 Dec 2026), then this goes.
 */
internal val <R : Any> Reference<R, *>.key: R get() = reference ?: error("Reference has no key")
