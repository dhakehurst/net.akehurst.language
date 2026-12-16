/**
 * Copyright (C) 2020 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.base.processor

/**
 * The escapes of all agl text (David FD5, EP65): \t \b \n \r \' \" \\ \$ and \uXXXX;
 * a backslash before any other character gives that character.
 */
internal fun unescapeAglText(text: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\\' && i + 1 < text.length) {
            val n = text[i + 1]
            when (n) {
                't' -> sb.append('\t')
                'b' -> sb.append('\b')
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                'u' -> {
                    val hex = text.substring(i + 2, minOf(i + 6, text.length))
                    val code = if (hex.length == 4) hex.toIntOrNull(16) else null
                    if (null != code) {
                        sb.append(code.toChar())
                        i += 4
                    } else {
                        sb.append('u')
                    }
                }

                else -> sb.append(n)
            }
            i += 2
        } else {
            sb.append(c)
            i++
        }
    }
    return sb.toString()
}


/** the text of an agl STRING literal ('...'): without its surrounding quotes, with the escapes replaced (EP65, see [unescapeAglText]) */
internal fun unquoteAglString(literal: String): String = when {
    literal.length >= 2 && literal.startsWith('\'') && literal.endsWith('\'') -> unescapeAglText(literal.substring(1, literal.length - 1))
    else -> literal
}
