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
data class RegexPlatform(val value: kotlin.text.Regex, val aglPattern: String = value.pattern) : net.akehurst.language.regex.api.Regex {
    // not a constructor property, so not part of equals/hashCode; built only if a match overflows the stack
    private val _fallback: RegexMatcher by lazy { regexMatcher(aglPattern) }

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
    override fun createFor(pattern: String): net.akehurst.language.regex.api.Regex = try {
        RegexPlatform(platformRegex(pattern), pattern)
    } catch (e: UnsupportedOperationException) {
        // the platform's Regex cannot express the pattern (e.g. some patterns on JS), the AGL engine gives the same result
        RegexAgl(regexMatcher(pattern))
    }
}

/**
 * A Kotlin [Regex] that has the meaning of [pattern] in the agl regex language (the meaning of Kotlin's Regex on the JVM).
 * On the JVM, Kotlin's Regex reads the agl regex language as it is.
 * On JS, Kotlin's Regex is a JavaScript RegExp, so [pattern] is printed as JavaScript first ([RegexTree.javaScript]).
 * On wasm, Kotlin's own engine differs from the JVM in places, so [pattern] is printed for it first ([RegexTree.wasm]).
 * Every Kotlin Regex made from a grammar pattern must be made by this function.
 * An UnsupportedOperationException if the platform's Regex cannot express the pattern; [RegexEnginePlatform] then uses the AGL engine.
 */
fun platformRegex(pattern: String): Regex = Regex(platformPattern(pattern))

/** [pattern] in the syntax of the platform's Kotlin [Regex], with the same meaning */
internal expect fun platformPattern(pattern: String): String


object RegexEngineAgl : RegexEngine {
    override val kind: RegexEngineKind = RegexEngineKind.AGL
    override fun createFor(pattern: String): net.akehurst.language.regex.api.Regex = RegexAgl(regexMatcher(pattern))

}