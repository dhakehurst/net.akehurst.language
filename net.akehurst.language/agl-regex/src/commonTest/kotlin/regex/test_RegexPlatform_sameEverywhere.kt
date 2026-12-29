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

package net.akehurst.language.regex.agl

import net.akehurst.language.regex.api.RegexEngine
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The same results on every platform (JVM, JS, wasm) and from both engines: each expected value is what Kotlin's Regex
 * gives on the JVM (the meaning of the agl regex language). On JS the platform engine runs the pattern printed as JavaScript.
 */
class test_RegexPlatform_sameEverywhere {

    private class Case(val pattern: String, val text: String, val at: Int, val expected: String?)

    private companion object {
        val cases = listOf(
            Case("\\Qa.b\\E", "a.b", 0, "a.b"),
            Case("\\Qa.b\\E", "a.b", 1, null),
            Case("\\Qa.b\\E", "axb", 0, null),
            Case("\\Qa.b\\E", "axb", 1, null),
            Case("a\\Q+\\E", "a+", 0, "a+"),
            Case("a\\Q+\\E", "a+", 1, null),
            Case("a\\Q+\\E", "aa", 0, null),
            Case("a\\Q+\\E", "aa", 1, null),
            Case("\\x{41}\\x42\\u0043", "ABC", 0, "ABC"),
            Case("\\x{41}\\x42\\u0043", "ABC", 1, null),
            Case("\\e\\cA\\0101", "\u001b\u0001A", 0, "\u001b\u0001A"),
            Case("\\e\\cA\\0101", "\u001b\u0001A", 1, null),
            Case("a\\-\\#", "a-#", 0, "a-#"),
            Case("a\\-\\#", "a-#", 1, null),
            Case("[]a]+", "]a]", 0, "]a]"),
            Case("[]a]+", "]a]", 1, "a]"),
            Case("(?x) a b # c\u000a c", "abc", 0, "abc"),
            Case("(?x) a b # c\u000a c", "abc", 1, null),
            Case("(?x) a b # c\u000a c", "a b", 0, null),
            Case("(?x) a b # c\u000a c", "a b", 1, null),
            Case("(?i)abc", "AbC", 0, "AbC"),
            Case("(?i)abc", "AbC", 1, null),
            Case("(?i)abc", "abd", 0, null),
            Case("(?i)abc", "abd", 1, null),
            Case("a(?i)b(?-i)c", "aBc", 0, "aBc"),
            Case("a(?i)b(?-i)c", "aBc", 1, null),
            Case("a(?i)b(?-i)c", "aBC", 0, null),
            Case("a(?i)b(?-i)c", "aBC", 1, null),
            Case("(?i:k)K", "kK", 0, "kK"),
            Case("(?i:k)K", "kK", 1, null),
            Case("(?i:k)K", "KK", 0, "KK"),
            Case("(?i:k)K", "KK", 1, null),
            Case("(?i:k)K", "kk", 0, null),
            Case("(?i:k)K", "kk", 1, null),
            Case("(?i)[a-c]+", "aBcD", 0, "aBc"),
            Case("(?i)[a-c]+", "aBcD", 1, "Bc"),
            Case("(?i)[^a]", "A", 0, null),
            Case("(?i)[^a]", "b", 0, "b"),
            Case("(?i)\u00e9", "\u00c9", 0, null),
            Case("(?i)\u00e9", "\u00e9", 0, "\u00e9"),
            Case("a\\Z", "a", 0, "a"),
            Case("a\\Z", "a\u000a", 0, "a"),
            Case("a\\Z", "a\u000a", 1, null),
            Case("a\\Z", "a\u000d\u000a", 0, "a"),
            Case("a\\Z", "a\u000d\u000a", 1, null),
            Case("a\\Z", "a\u000a\u000a", 0, null),
            Case("a\\Z", "a\u000a\u000a", 1, null),
            Case("a\\Z", "a\u000d", 0, "a"),
            Case("a\\Z", "a\u000d", 1, null),
            Case("a\$", "a\u000a", 0, "a"),
            Case("a\$", "a\u000a", 1, null),
            Case("a\$", "a\u2028", 0, "a"),
            Case("a\$", "a\u2028", 1, null),
            Case("a\$", "ab", 0, null),
            Case("a\$", "ab", 1, null),
            Case("\\Aa", "a", 0, "a"),
            Case("\\Aa", "ba", 0, null),
            Case("\\Aa", "ba", 1, null),
            Case("a\\z", "a", 0, "a"),
            Case("a\\z", "a\u000a", 0, null),
            Case("a\\z", "a\u000a", 1, null),
            Case("(?m)^a", "a\u000aa", 0, "a"),
            Case("(?m)^a", "a\u000aa", 1, null),
            Case("(?m)^a", "\u000d\u000aa", 0, null),
            Case("(?m)^a", "\u000d\u000aa", 1, null),
            Case("(?m)^a", "\u000a", 0, null),
            Case("(?m)a\$", "a\u000d\u000a", 0, "a"),
            Case("(?m)a\$", "a\u000d\u000a", 1, null),
            Case("(?m)a\$", "a\u000ab", 0, "a"),
            Case("(?m)a\$", "a\u000ab", 1, null),
            Case("(?m)a\$", "ab", 0, null),
            Case("(?m)a\$", "ab", 1, null),
            Case("(?m)\$\\n", "\u000d\u000a", 0, null),
            Case("(?m)\$\\n", "\u000d\u000a", 1, null),
            Case("(?m)\$\\n", "\u000a", 0, "\u000a"),
            Case("\\s+", " \u0009\u000a\u000b\u000c\u000d\u00a0", 0, " \u0009\u000a\u000b\u000c\u000d"),
            Case("\\s+", " \u0009\u000a\u000b\u000c\u000d\u00a0", 1, "\u0009\u000a\u000b\u000c\u000d"),
            Case("\\S+", "a\u00a0 ", 0, "a\u00a0"),
            Case("\\S+", "a\u00a0 ", 1, "\u00a0"),
            Case("\\h+", " \u0009\u00a0\u2000x", 0, " \u0009\u00a0\u2000"),
            Case("\\h+", " \u0009\u00a0\u2000x", 1, "\u0009\u00a0\u2000"),
            Case("\\v+", "\u000a\u000b\u000c\u000d\u0085\u2028 ", 0, "\u000a\u000b\u000c\u000d\u0085\u2028"),
            Case("\\v+", "\u000a\u000b\u000c\u000d\u0085\u2028 ", 1, "\u000b\u000c\u000d\u0085\u2028"),
            Case("\\R\\n", "\u000d\u000a", 0, "\u000d\u000a"),
            Case("\\R\\n", "\u000d\u000a", 1, null),
            Case("\\R\\n", "\u000a\u000a", 0, "\u000a\u000a"),
            Case("\\R\\n", "\u000a\u000a", 1, null),
            Case("\\R+", "\u000d\u000a\u000a", 0, "\u000d\u000a\u000a"),
            Case("\\R+", "\u000d\u000a\u000a", 1, "\u000a\u000a"),
            Case("\\R{2}", "\u000d\u000a", 0, null),
            Case("\\R{2}", "\u000d\u000a", 1, null),
            Case("\\R{2}", "\u000d\u000a\u000d\u000a", 0, "\u000d\u000a\u000d\u000a"),
            Case("\\R{2}", "\u000d\u000a\u000d\u000a", 1, "\u000a\u000d\u000a"),
            Case(".", "\u000a", 0, null),
            Case(".", "\u0085", 0, null),
            Case(".", "\u2028", 0, null),
            Case(".", "x", 0, "x"),
            Case("(?s).", "\u000a", 0, "\u000a"),
            Case("\\w+", "ab_9\u00e9", 0, "ab_9"),
            Case("\\w+", "ab_9\u00e9", 1, "b_9"),
            Case("\\d+", "12\u0663", 0, "12"),
            Case("\\d+", "12\u0663", 1, "2"),
            Case("[a-z&&[^aeiou]]+", "bcdea", 0, "bcd"),
            Case("[a-z&&[^aeiou]]+", "bcdea", 1, "cd"),
            Case("[\\w&&\\d]+", "12a", 0, "12"),
            Case("[\\w&&\\d]+", "12a", 1, "2"),
            Case("[^\\w&&\\d]", "1", 0, null),
            Case("[^\\w&&\\d]", "a", 0, "a"),
            Case("[^\\w&&\\d]", "&", 0, "&"),
            Case("[a[^b]]", "a", 0, "a"),
            Case("[a[^b]]", "b", 0, null),
            Case("[a[^b]]", "c", 0, "c"),
            Case("[^a[^b]]", "a", 0, null),
            Case("[^a[^b]]", "b", 0, "b"),
            Case("[^a[^b]]", "c", 0, null),
            Case("[a\\S]", " ", 0, null),
            Case("[a\\S]", "a", 0, "a"),
            Case("[a\\S]", "x", 0, "x"),
            Case("\\p{Alpha}+", "ab\u00e9", 0, "ab"),
            Case("\\p{Alpha}+", "ab\u00e9", 1, "b"),
            Case("\\p{Lower}+", "ab\u00e9", 0, "ab"),
            Case("\\p{Lower}+", "ab\u00e9", 1, "b"),
            Case("\\p{Punct}+", "!/:@[`{~a", 0, "!/:@[`{~"),
            Case("\\p{Punct}+", "!/:@[`{~a", 1, "/:@[`{~"),
            Case("\\p{Space}", "\u00a0", 0, null),
            Case("\\p{Space}", " ", 0, " "),
            Case("\\p{Lu}\\p{Ll}", "A\u00e9", 0, "A\u00e9"),
            Case("\\p{Lu}\\p{Ll}", "A\u00e9", 1, null),
            Case("\\p{Lu}\\p{Ll}", "\u00c9a", 0, "\u00c9a"),
            Case("\\p{Lu}\\p{Ll}", "\u00c9a", 1, null),
            Case("\\p{IsL}+", "a\u00e9\u03b1", 0, "a\u00e9\u03b1"),
            Case("\\p{IsL}+", "a\u00e9\u03b1", 1, "\u00e9\u03b1"),
            Case("\\p{gc=Nd}", "\u0663", 0, "\u0663"),
            Case("\\p{LC}", "1", 0, null),
            Case("\\p{LC}", "a", 0, "a"),
            Case("\\P{L}", "1", 0, "1"),
            Case("\\P{L}", "a", 0, null),
            Case("(?i)\\p{Lower}", "A", 0, "A"),
            Case("(?i)\\p{Lower}", "\u00c9", 0, null),
            Case("(?i)\\p{Upper}", "a", 0, "a"),
            Case("(?i)\\p{Lu}", "a", 0, "a"),
            Case("(?i)\\p{Lu}", "1", 0, null),
            Case("(?i)\\p{Ll}", "A", 0, "A"),
            Case("(?i)\\P{Lower}", "A", 0, null),
            Case("(?i)\\P{Lower}", "1", 0, "1"),
            Case("(?i)[^\\p{Lower}]", "A", 0, null),
            Case("(?i)[^\\p{Lower}]", "1", 0, "1"),
            Case(".", "\ud835\udc00", 0, "\ud835\udc00"),
            Case("[^a]", "\ud835\udc00", 0, "\ud835\udc00"),
            Case("\\x{1D400}", "\ud835\udc00", 0, "\ud835\udc00"),
            Case("[\\x{1D400}-\\x{1D4FF}]+", "\ud835\udc00\ud835\udc01", 0, "\ud835\udc00\ud835\udc01"),
            Case("\ud835\udc00+", "\ud835\udc00\ud835\udc00", 0, "\ud835\udc00\ud835\udc00"),
            Case("[\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}][\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}\\p{Nd}\\p{Mn}\\p{Mc}\\p{Cf}]*", "\u00e9t\u00e9_1 x", 0, "\u00e9t\u00e9_1"),
            Case("[\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}][\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}\\p{Nd}\\p{Mn}\\p{Mc}\\p{Cf}]*", "\u00e9t\u00e9_1 x", 1, "t\u00e9_1"),
            Case("[\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}][\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}\\p{Nd}\\p{Mn}\\p{Mc}\\p{Cf}]*", "1a", 0, null),
            Case("[\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}][\\p{L}\\p{Nl}\\p{Sc}\\p{Pc}\\p{Nd}\\p{Mn}\\p{Mc}\\p{Cf}]*", "1a", 1, "a"),
            Case("\"(?:[^\"\\\\]|\\\\.)*\"", "\"a\\\"b\" c", 0, "\"a\\\"b\""),
            Case("\"(?:[^\"\\\\]|\\\\.)*\"", "\"a\\\"b\" c", 1, null),
            Case("[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?", "12.5e-3x", 0, "12.5e-3"),
            Case("[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?", "12.5e-3x", 1, "2.5e-3"),
            Case("//[^\\n\\r]*", "// c\u000ax", 0, "// c"),
            Case("//[^\\n\\r]*", "// c\u000ax", 1, null),
            Case("/\\*(?:[^*]|\\*+[^*/])*\\*+/", "/* a **/b", 0, "/* a **/"),
            Case("/\\*(?:[^*]|\\*+[^*/])*\\*+/", "/* a **/b", 1, null),
            Case("(|b)+", "bb", 0, ""),
            Case("(|b)+", "bb", 1, ""),
            Case("(a??)+b", "aab", 0, "aab"),
            Case("(a??)+b", "aab", 1, "ab"),
            Case("\\G", "a", 0, ""),
            Case("a\\G", "a", 0, null),
            // where Kotlin's own regex on wasm differs from the JVM (it is given a printed pattern there)
            Case("(?:a?)*b", "aab", 0, "aab"),
            Case("(?:|)(?!x)(?:(?!a)a)+|-", "-z", 0, "-"),
            Case("\\w+\\b", "b\u00c9", 0, "b"),
            Case("\\b\u00e9", "\u00e9", 0, null),
            Case("\\p{Lu}", "\uD835\uDC00", 0, "\uD835\uDC00"),
            Case("[\\x{1D400}-\\x{1D4FF}]+", "\uD835\uDC00\uD835\uDC01x", 0, "\uD835\uDC00\uD835\uDC01"),
            Case("(a|)+b", "aab", 0, "aab"),
        )

        fun check(engine: RegexEngine, case: (Case) -> Boolean = { true }) {
            val failures = cases.filter(case).mapNotNull { c ->
                val actual = try {
                    engine.createFor(c.pattern).matchAt(c.text, c.at)?.matchedText
                } catch (e: Throwable) {
                    "EXCEPTION ${e.message}"
                }
                if (actual == c.expected) null else "pattern '${c.pattern}' text '${c.text}' at ${c.at}: expected '${c.expected}' but was '$actual'"
            }
            assertTrue(failures.isEmpty(), "${failures.size} of ${cases.size} differ:\n" + failures.joinToString("\n"))
        }
    }

    @Test
    fun platform_engine() = check(RegexEnginePlatform)

    @Test
    fun agl_engine() = check(RegexEngineAgl)

}
