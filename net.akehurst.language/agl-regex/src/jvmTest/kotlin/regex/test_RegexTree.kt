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

package net.akehurst.language.regex.agl

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The canonical form of a pattern (DP32.15): same meaning under Kotlin's Regex and the agl engine, no capturing groups,
 * flags scoped to their atoms, no '\Q...\E', no '(?x)' whitespace and comments; printing again gives the same text.
 */
class test_RegexTree {

    private companion object {
        val PATTERNS = listOf(
            "", "a", "abc", "a|b|", "a*b+c?", "a{2}b{2,}c{2,3}", "a*?b+?c??d{1,2}?", "(a)(?<n>b)(?:c)", "(a|b)*c",
            "[abc]", "[^a-z0-9_]", "[a-z&&[^aeiou]]", "[]a]", "[\\]\\[\\-^&]", "[\\d\\s\\p{Lu}]", "\\d+\\.\\d*", "\\w\\W\\s\\S\\h\\v",
            "\\Qa.b*\\E+", "\\Qa.b", "(?x)a b # note\n c", "(?x)[ a b ]", "(?i)ab", "a(?i)b|c", "(?i:ab)c", "(?i)a(?-i)b", "(?s).", ".", "(?m)^a$",
            "^a$", "\\Aa\\z", "a\\Z", "\\ba\\B", "a(?=b)", "a(?!b)", "\\R", "\\R{2}", "\\t\\n\\x41\\u0042\\x{1F600}\\0101",
            "\\cA", "\\.\\{\\}\\(\\)\\*\\+\\?\\^\\$\\|", "\\#", "#", " ", "\uD83D\uDE00+", "(?i)[a-c]x", "\\p{L}\\pL\\P{Lu}", "a\\Qb\\Ec",
            "/\\*[^*]*\\*+(?:[^/*][^*]*\\*+)*/"
        )
        val TEXTS = listOf("", "a", "ab", "abc", "AB", "aBc", "a.b*", "a.bb", "a.b", "abc", "ab c", "aaabbbccc", "a\nb", "\r\n", "\r\n\r\n", "x", "1.5",
            "]", "-", "^", "&", "aA_9 \t", "\u0001", "\tnAB\uD83D\uDE00A", ".{}()*+?^$|", "#", " ", "\uD83D\uDE00\uD83D\uDE00", "Bx", "aLb", "/* a ** b */x")

        fun kotlin(pattern: String, text: String, at: Int): String? = Regex(pattern).matchAt(text, at)?.value
        fun agl(pattern: String, text: String, at: Int): String? = regexMatcher(pattern).match(text, at)?.matchedText
    }

    @Test
    fun lookbehind_is_refused() {
        for (p in listOf("(?<=a)b", "(?<!a)b", "a(?=(?<=a))")) assertFailsWith<IllegalStateException>("pattern '$p'") { RegexTree.parse(p) }
    }

    @Test
    fun canonical_examples() {
        assertEquals("a\\.b", RegexTree.canonical("\\Qa.b"))
        assertEquals("a", RegexTree.canonical("(?x)a # note"))
        assertEquals("(?:a)(?:b)", RegexTree.canonical("(a)(?<n>b)"))
        assertEquals("(?i:ab)", RegexTree.canonical("(?i)ab"))
        assertEquals("a(?i:b)|(?i:c)", RegexTree.canonical("a(?i)b|c"))
        assertEquals("ab*", RegexTree.canonical("\\Qab\\E*"))
        assertEquals("(?s:.)", RegexTree.canonical("(?s)."))
        assertEquals("(?m:^)a(?m:$)", RegexTree.canonical("(?m)^a$"))
        assertEquals("[a-z&&[^aeiou]]", RegexTree.canonical("[a-z&&[^aeiou]]"))
    }

    @Test
    fun printing_again_gives_the_same_text() {
        for (p in PATTERNS) {
            val c = RegexTree.canonical(p)
            assertEquals(c, RegexTree.canonical(c), "pattern '$p'")
        }
    }

    @Test
    fun same_meaning_as_the_pattern_under_kotlin_regex_and_agl() {
        val diffs = mutableListOf<String>()
        for (p in PATTERNS) {
            val c = RegexTree.canonical(p)
            for (t in TEXTS) for (at in 0..t.length) {
                // the canonical form means what the pattern means, under each engine
                if (kotlin(p, t, at) != kotlin(c, t, at)) diffs.add("kotlin: '$p' as '$c' on '$t' at $at")
                if (agl(p, t, at) != agl(c, t, at)) diffs.add("agl: '$p' as '$c' on '$t' at $at")
            }
        }
        assertTrue(diffs.isEmpty(), diffs.joinToString("\n"))
    }

    @Test
    fun parts_composed_keep_their_meaning() {
        // the parts as one leaf: each canonical part in a non-capturing group, one after the other
        fun composed(vararg parts: String) = parts.joinToString(separator = "") { "(?:${RegexTree.canonical(it)})" }
        // leaf A = B 'z' ; B = "\Qa.b"   (as text, '\Qa.bz' would quote the z too and never end the quote)
        assertEquals("a.bz", kotlin(composed("\\Qa.b", "z"), "a.bz", 0))
        // C = "(?x)a # note" followed by 'z' (as text the comment would swallow the z)
        assertEquals("az", kotlin(composed("(?x)a # note", "z"), "az", 0))
        // a flag does not reach the next part
        assertEquals(null, kotlin(composed("(?i)a", "b"), "AB", 0))
        assertEquals("Ab", kotlin(composed("(?i)a", "b"), "Ab", 0))
        assertEquals("Ab", agl(composed("(?i)a", "b"), "Ab", 0))
    }
}
