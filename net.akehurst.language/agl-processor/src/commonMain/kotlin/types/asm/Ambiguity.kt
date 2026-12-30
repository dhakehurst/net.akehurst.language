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

package net.akehurst.language.types.asm

/**
 * the value of an ambiguous choice 'a || b' (Q13, Q14, DP49): one reading per alternative that has a reading on the text,
 * in alternative order; never empty. Not a Collection: '.alternative' is the only way in, so ambiguity is always handled explicitly (Q15).
 */
class Ambiguity<out T>(val alternative: List<T>) {
    init {
        require(alternative.isNotEmpty()) { "An Ambiguity holds at least one reading" }
    }

    override fun hashCode(): Int = alternative.hashCode()
    override fun equals(other: Any?): Boolean = other is Ambiguity<*> && other.alternative == this.alternative
    override fun toString(): String = "Ambiguity(${alternative.joinToString()})"
}
