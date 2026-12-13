/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.regex.agl

import net.akehurst.language.regex.api.RegexEngine
import net.akehurst.language.regex.api.RegexEngineKind
import net.akehurst.language.regex.api.RegexMatcher


/*
//@JvmInline
//value
data class MatchResultPlatform(val value: kotlin.text.MatchResult) : MatchResult {
    override val matchedText: String
        get() = value.value
    override val eolPositions: List<Int>
        get() = TODO("not implemented")
}
*/

//@JvmInline
//value
/**
 * Uses the platform (Kotlin) regex engine.
 * Some platform engines (e.g. java.util.regex) recurse once per repetition of a group such as `(?:[^"\\]|\\.)*`,
 * so a long match can overflow the stack. When that happens, the match is done again by the AGL engine,
 * which does not recurse and gives the same result (it follows Kotlin Regex semantics).
 */
data class RegexPlatform(val value: kotlin.text.Regex) : net.akehurst.language.regex.api.Regex {
    // not a constructor property, so not part of equals/hashCode; built only if a match overflows the stack
    private val _fallback: RegexMatcher by lazy { regexMatcher(value.pattern) }

    override fun matchAt(text: String, atPosition: Int): net.akehurst.language.regex.api.MatchResult? =
        try {
            value.matchAt(text, atPosition)?.let { RegexMatcher.MatchResultAgl(it.value) }
        } catch (t: Throwable) {
            if (t.isStackOverflow()) _fallback.matchAt(text, atPosition) else throw t
        }

    override fun matchesAt(text: String, atPosition: Int): Boolean =
        try {
            value.matchesAt(text, atPosition)
        } catch (t: Throwable) {
            if (t.isStackOverflow()) _fallback.matchesAt(text, atPosition) else throw t
        }
}

/** true if this was thrown because the call stack is exhausted */
internal expect fun Throwable.isStackOverflow(): Boolean

//@JvmInline
//value
data class RegexAgl(val value: RegexMatcher) : net.akehurst.language.regex.api.Regex {
    override fun matchAt(text: String, atPosition: Int): RegexMatcher.MatchResultAgl? = value.matchAt(text, atPosition) as RegexMatcher.MatchResultAgl?
    override fun matchesAt(text: String, atPosition: Int): Boolean = value.matchesAt(text, atPosition)
}

object RegexEnginePlatform : RegexEngine {
    override val kind: RegexEngineKind = RegexEngineKind.PLATFORM
    override fun createFor(pattern: String): net.akehurst.language.regex.api.Regex = RegexPlatform(Regex(pattern))
}


object RegexEngineAgl : RegexEngine {
    override val kind: RegexEngineKind = RegexEngineKind.AGL
    override fun createFor(pattern: String): net.akehurst.language.regex.api.Regex = RegexAgl(regexMatcher(pattern))

}