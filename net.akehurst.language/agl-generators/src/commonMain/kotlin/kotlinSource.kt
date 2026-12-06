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

package net.akehurst.language.agl.generators

/** the Kotlin source text of a string literal (in double quotes) whose value is [value] */
fun kotlinStringLiteral(value: String): String {
    val sb = StringBuilder("\"")
    for (c in value) {
        when (c) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '$' -> sb.append("\\$")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '\b' -> sb.append("\\b")
            else -> when {
                c.code < 0x20 -> sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> sb.append(c)
            }
        }
    }
    sb.append('"')
    return sb.toString()
}

/**
 * the Kotlin source text of a raw string literal (in triple double quotes) whose value is [value].
 * '$' and '"""' cannot be written in a raw string, they are written as '${'$'}' and '""${'"'}'
 */
fun kotlinRawStringLiteral(value: String): String {
    val v = value
        .replace("$", "\${'$'}")
        .replace("\"\"\"", "\"\"\${'\"'}")
    return "\"\"\"$v\"\"\""
}

/**
 * Re-indent Kotlin source text by its nesting of '{' '}' (and '(' ')'), [indent] per level.
 * Braces in string and char literals and in comments are not counted.
 * Lines inside a raw string literal (triple double quotes) are kept as they are.
 * Runs of blank lines become one blank line, blank lines after an opening or before a closing bracket are removed.
 */
fun reindentKotlin(text: String, indent: String = "    "): String {
    val out = StringBuilder()
    var depth = 0
    var inRaw = false
    var pendingBlank = false
    var lastOpened = false
    for (rawLine in text.lines()) {
        if (inRaw) {
            out.append(rawLine).append('\n')
            lastOpened = false
            pendingBlank = false
            inRaw = scanLine(rawLine, true).let { r -> depth += r.depthChange; r.endsInRaw }
            continue
        }
        val line = rawLine.trim()
        if (line.isEmpty()) {
            pendingBlank = true
            continue
        }
        val r = scanLine(line, false)
        if (pendingBlank && r.leadingClosers == 0 && out.isNotEmpty() && lastOpened.not()) out.append('\n')
        pendingBlank = false
        lastOpened = r.depthChange > 0
        // a line that starts with closing brackets is outdented by them
        val lineDepth = (depth - r.leadingClosers).coerceAtLeast(0)
        out.append(indent.repeat(lineDepth)).append(line).append('\n')
        depth = (depth + r.depthChange).coerceAtLeast(0)
        inRaw = r.endsInRaw
    }
    return out.toString().trimEnd('\n')
}

private class ScanResult(val depthChange: Int, val leadingClosers: Int, val endsInRaw: Boolean)

private fun scanLine(line: String, startInRaw: Boolean): ScanResult {
    var i = 0
    var change = 0
    var leading = 0
    var seenOther = false
    var inRaw = startInRaw
    while (i < line.length) {
        val c = line[i]
        when {
            inRaw -> when {
                line.startsWith("\"\"\"", i) -> { inRaw = false; i += 3; seenOther = true; continue }
                // braces in '${ }' templates of a raw string are balanced, they are not counted
                else -> Unit
            }

            line.startsWith("\"\"\"", i) -> { inRaw = true; i += 3; seenOther = true; continue }
            line.startsWith("//", i) -> break
            c == '"' -> {
                i++
                while (i < line.length && line[i] != '"') {
                    if (line[i] == '\\') i++
                    i++
                }
                seenOther = true
            }

            c == '\'' -> {
                i++
                while (i < line.length && line[i] != '\'') {
                    if (line[i] == '\\') i++
                    i++
                }
                seenOther = true
            }

            c == '{' || c == '(' -> { change++; seenOther = true }
            c == '}' || c == ')' -> {
                change--
                if (!seenOther) leading++
            }

            c.isWhitespace() -> Unit
            else -> seenOther = true
        }
        i++
    }
    return ScanResult(change, leading, inRaw)
}
