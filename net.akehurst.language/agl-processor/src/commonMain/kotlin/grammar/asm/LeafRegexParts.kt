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

package net.akehurst.language.grammar.asm

/**
 * Combining the regular expressions of the parts that a leaf rule inlines into one regular expression,
 * so that each part keeps its own meaning (DP14a, David 28 Dec 2026):
 * the capturing groups and numbered back-references ('\1') of a part are renumbered by the number of capturing groups before it,
 * and a named group whose name an earlier part already uses is renamed, with its back-references ('\k<name>'), in that part.
 * The wrappers that combine the parts are non-capturing groups '(?:...)', so they add no groups.
 */
internal object LeafRegexParts {

    /** the capturing groups of [pattern]: their number and their names, in order */
    class Groups(val count: Int, val names: List<String>)

    /** the capturing groups of [pattern] (a group in a character class or a quoted '\Q...\E' section is not a group) */
    fun groupsOf(pattern: String): Groups {
        var count = 0
        val names = mutableListOf<String>()
        scan(pattern, onGroup = { name -> count++; name?.let { names.add(it) } })
        return Groups(count, names)
    }

    /**
     * [parts] as they are to be put one after the other in the combined regex: each part with its back-references renumbered
     * by the number of capturing groups of the parts before it, and its named groups renamed where a name is already used before it
     */
    fun renumbered(parts: List<String>): List<String> {
        var offset = 0
        val usedNames = mutableSetOf<String>()
        return parts.map { part ->
            val groups = groupsOf(part)
            val renames = mutableMapOf<String, String>()
            groups.names.forEach { name ->
                if (name in usedNames) {
                    var i = 2
                    while ("$name$i" in usedNames || "$name$i" in groups.names) i++
                    renames[name] = "$name$i"
                }
            }
            val result = rewrite(part, offset, groups.count, renames)
            offset += groups.count
            usedNames.addAll(groups.names.map { renames[it] ?: it })
            result
        }
    }

    private fun rewrite(pattern: String, offset: Int, groupCount: Int, renames: Map<String, String>): String {
        if (0 == offset && renames.isEmpty()) return pattern
        val sb = StringBuilder()
        scan(
            pattern,
            onGroup = { },
            onText = { sb.append(it) },
            onNamedGroupStart = { name -> sb.append("(?<").append(renames[name] ?: name).append('>') },
            // a renumbered back-reference followed by a digit gets a delimiter, so the digit is not read as part of the number (DP28, V4 (c))
            onNumberedBackReference = { n, digitFollows -> sb.append('\\').append(n + offset); if (digitFollows) sb.append("(?:)") },
            onNamedBackReference = { name -> sb.append("\\k<").append(renames[name] ?: name).append('>') },
            groupCount = groupCount
        )
        return sb.toString()
    }

    /**
     * walks [pattern] (Kotlin/Java regex syntax); [onText] gets every piece of text not given to one of the other callbacks,
     * so that concatenating what the callbacks give rebuilds the pattern
     */
    private fun scan(
        pattern: String,
        onGroup: (name: String?) -> Unit,
        onText: (String) -> Unit = {},
        onNamedGroupStart: (name: String) -> Unit = { onText("(?<$it>") },
        onNumberedBackReference: (n: Int, digitFollows: Boolean) -> Unit = { n, _ -> onText("\\$n") },
        onNamedBackReference: (name: String) -> Unit = { onText("\\k<$it>") },
        groupCount: Int = Int.MAX_VALUE
    ) {
        var i = 0
        var classDepth = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                '\\' == c && i + 1 < pattern.length -> {
                    val n = pattern[i + 1]
                    when {
                        'Q' == n -> {
                            // quoted until '\E' (or the end)
                            val end = pattern.indexOf("\\E", i + 2).let { if (-1 == it) pattern.length else it + 2 }
                            onText(pattern.substring(i, end))
                            i = end
                        }

                        0 == classDepth && n in '1'..'9' -> {
                            // as in Java: as many digits as give a group number of this pattern
                            var j = i + 2
                            var num = n - '0'
                            while (j < pattern.length && pattern[j].isDigit() && num * 10 + (pattern[j] - '0') <= groupCount) {
                                num = num * 10 + (pattern[j] - '0')
                                j++
                            }
                            onNumberedBackReference(num, j < pattern.length && pattern[j].isDigit())
                            i = j
                        }

                        0 == classDepth && 'k' == n && i + 2 < pattern.length && '<' == pattern[i + 2] -> {
                            val end = pattern.indexOf('>', i + 3)
                            if (-1 == end) {
                                onText(pattern.substring(i))
                                i = pattern.length
                            } else {
                                onNamedBackReference(pattern.substring(i + 3, end))
                                i = end + 1
                            }
                        }

                        else -> {
                            onText(pattern.substring(i, i + 2))
                            i += 2
                        }
                    }
                }

                '[' == c -> {
                    onText("[")
                    classDepth++
                    i++
                    // a ']' (after an optional '^') first in a class is a character, not the end
                    if (1 == classDepth) {
                        if (i < pattern.length && '^' == pattern[i]) { onText("^"); i++ }
                        if (i < pattern.length && ']' == pattern[i]) { onText("]"); i++ }
                    }
                }

                ']' == c && classDepth > 0 -> {
                    onText("]")
                    classDepth--
                    i++
                }

                '(' == c && 0 == classDepth -> {
                    when {
                        pattern.startsWith("(?<", i) && i + 3 < pattern.length && pattern[i + 3] != '=' && pattern[i + 3] != '!' -> {
                            val end = pattern.indexOf('>', i + 3)
                            if (-1 == end) {
                                onText(pattern.substring(i))
                                i = pattern.length
                            } else {
                                val name = pattern.substring(i + 3, end)
                                onGroup(name)
                                onNamedGroupStart(name)
                                i = end + 1
                            }
                        }

                        pattern.startsWith("(?", i) -> {
                            // non-capturing, look-around, atomic or flags
                            onText("(?")
                            i += 2
                        }

                        else -> {
                            onGroup(null)
                            onText("(")
                            i++
                        }
                    }
                }

                else -> {
                    onText(c.toString())
                    i++
                }
            }
        }
    }
}
