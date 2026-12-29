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

/**
 * A regular expression of the agl regex language (Kotlin/JVM regex syntax and meaning, see [RegexParser]) as a tree,
 * and its printing in a fixed canonical form.
 *
 * The canonical form has the same meaning under Kotlin's Regex and under the agl engine, and stands alone, so that it can be put next to
 * other canonical forms (e.g. the parts of a leaf rule) without changing its meaning or theirs:
 *  - every group, numbered or named, is printed non-capturing '(?:...)' (there are no back references, so group numbers and names mean nothing);
 *  - the inline flags i, m and s are scoped to the atoms they apply to, '(?i:...)', so that no flag reaches text after the expression;
 *  - '\Q...\E' becomes escaped literal characters, and the whitespace and comments of '(?x)' are gone.
 * Printing a tree, parsing the result and printing again gives the same text.
 */
object RegexTree {

    /** the canonical form of [pattern]; an error (IllegalStateException) if it is not a valid pattern of the agl regex language */
    fun canonical(pattern: String): String = print(parse(pattern))

    fun parse(pattern: String): Node = RegexTreeParser(pattern).parse()

    fun print(node: Node): String = RegexTreePrinter.print(node, Flags.NONE)

    /**
     * [pattern] as a JavaScript regular expression with the same meaning, for a RegExp with the flag 'u' (see [RegexTreeJsPrinter]);
     * an error (IllegalStateException) if it is not a valid pattern, an UnsupportedOperationException if it has no JavaScript form
     */
    fun javaScript(pattern: String): String = printJavaScript(parse(pattern))

    fun printJavaScript(node: Node): String = RegexTreeJsPrinter.print(node)

    /** the inline flags that change what an atom matches: i (case-insensitive), m (multi-line '^' and '$'), s ('.' also matches line terminators) */
    data class Flags(val caseInsensitive: Boolean, val multiline: Boolean, val dotAll: Boolean) {
        companion object {
            val NONE = Flags(false, false, false)
        }
    }

    sealed class Node

    data class Alternation(val alternative: List<Node>) : Node()
    data class Sequence(val item: List<Node>) : Node()

    /** a group of any kind (capturing, named, non-capturing, with flags), printed non-capturing */
    data class Group(val content: Node) : Node()

    /**
     * kind is one of "=", "!", "<=", "<!".
     * A lookbehind steps back by code point if [lookbehindByCodePoint], else by char: as Kotlin/JVM, by code point when the
     * pattern, from the start of the lookbehind to its end, has a code point above U+FFFF or a surrogate written as such
     */
    data class Lookaround(val kind: String, val content: Node, val lookbehindByCodePoint: Boolean = false) : Node()

    /** [max] -1 for no maximum */
    data class Quantified(val item: Node, val min: Int, val max: Int, val lazy: Boolean) : Node()

    /** a node that matches by itself, with the flags that apply to it */
    sealed class Atom : Node() {
        abstract val flags: Flags
    }

    /** one code point (one char, or two for a code point above 0xFFFF) */
    data class Literal(val text: String, override val flags: Flags) : Atom()

    /** '.' */
    data class AnyChar(override val flags: Flags) : Atom()

    /** '^' or '$' */
    data class Anchor(val text: String, override val flags: Flags) : Atom()

    /** an escape that is not a literal character, in its printed form, e.g. '\d', '\R', '\b', '\p{Lu}' */
    data class Escape(val text: String, override val flags: Flags) : Atom()

    /** a character class: the [operand]s are joined by '&&', each a union of items */
    data class CharacterClass(val negated: Boolean, val operand: List<List<ClassItem>>, override val flags: Flags) : Atom()

    sealed class ClassItem
    /** one code point */
    data class ClassChar(val codePoint: Int) : ClassItem()

    /** the code points [from] to [to] */
    data class ClassRange(val from: Int, val to: Int) : ClassItem()
    data class ClassEscape(val text: String) : ClassItem()
    data class ClassNested(val characterClass: CharacterClass) : ClassItem()
}

private object RegexTreePrinter {

    fun print(node: RegexTree.Node, ctx: RegexTree.Flags): String = when (node) {
        is RegexTree.Alternation -> node.alternative.joinToString(separator = "|") { print(it, ctx) }
        is RegexTree.Sequence -> printSequence(node.item, ctx)
        is RegexTree.Group -> {
            val single = singleRunFlagsOrNull(node.content)
            when {
                null != single && single != ctx -> "(?${flagsChange(single, ctx)}:${print(node.content, single)})"
                else -> "(?:${print(node.content, ctx)})"
            }
        }

        is RegexTree.Lookaround -> "(?${node.kind}${print(node.content, ctx)})"
        is RegexTree.Quantified -> {
            val q = when {
                0 == node.min && -1 == node.max -> "*"
                1 == node.min && -1 == node.max -> "+"
                0 == node.min && 1 == node.max -> "?"
                node.min == node.max -> "{${node.min}}"
                -1 == node.max -> "{${node.min},}"
                else -> "{${node.min},${node.max}}"
            }
            printQuantifiable(node.item, ctx) + q + (if (node.lazy) "?" else "")
        }

        is RegexTree.Atom -> printAtomIn(node, ctx)
    }

    // the flags of the atoms, if [node] is a sequence of atoms (or an alternation of such sequences) that all need the same flags
    private fun singleRunFlagsOrNull(node: RegexTree.Node): RegexTree.Flags? {
        val atoms = when (node) {
            is RegexTree.Atom -> listOf(node)
            is RegexTree.Sequence -> node.item
            is RegexTree.Alternation -> node.alternative.flatMap { (it as? RegexTree.Sequence)?.item ?: listOf(it) }
            else -> return null
        }
        if (atoms.isEmpty() || atoms.any { it !is RegexTree.Atom }) return null
        val f = needed((atoms[0] as RegexTree.Atom))
        return if (atoms.all { needed(it as RegexTree.Atom) == f }) f else null
    }

    private fun printSequence(items: List<RegexTree.Node>, ctx: RegexTree.Flags): String {
        val sb = StringBuilder()
        var i = 0
        while (i < items.size) {
            val it = items[i]
            if (it is RegexTree.Atom && needed(it) != ctx) {
                val f = needed(it)
                var j = i
                val run = StringBuilder()
                while (j < items.size && (items[j] as? RegexTree.Atom)?.let { a -> needed(a) == f } == true) {
                    run.append(printAtom(items[j] as RegexTree.Atom))
                    j++
                }
                sb.append("(?${flagsChange(f, ctx)}:$run)")
                i = j
            } else {
                sb.append(print(it, ctx))
                i++
            }
        }
        return sb.toString()
    }

    private fun printQuantifiable(node: RegexTree.Node, ctx: RegexTree.Flags): String = when (node) {
        is RegexTree.Atom -> printAtomIn(node, ctx)
        is RegexTree.Group -> print(node, ctx)
        else -> "(?:${print(node, ctx)})"
    }

    private fun printAtomIn(atom: RegexTree.Atom, ctx: RegexTree.Flags): String {
        val f = needed(atom)
        return if (f == ctx) printAtom(atom) else "(?${flagsChange(f, ctx)}:${printAtom(atom)})"
    }

    // only the flags that change what the atom matches
    private fun needed(atom: RegexTree.Atom): RegexTree.Flags = when (atom) {
        is RegexTree.Literal -> RegexTree.Flags(atom.flags.caseInsensitive && atom.text.any { it.lowercaseChar() != it.uppercaseChar() }, false, false)
        is RegexTree.AnyChar -> RegexTree.Flags(false, false, atom.flags.dotAll)
        is RegexTree.Anchor -> RegexTree.Flags(false, atom.flags.multiline, false)
        is RegexTree.Escape -> RegexTree.Flags(atom.flags.caseInsensitive, false, false)
        is RegexTree.CharacterClass -> RegexTree.Flags(atom.flags.caseInsensitive, false, false)
    }

    private fun flagsChange(f: RegexTree.Flags, ctx: RegexTree.Flags): String {
        val on = StringBuilder()
        val off = StringBuilder()
        fun one(c: Char, want: Boolean, has: Boolean) {
            if (want && !has) on.append(c)
            if (!want && has) off.append(c)
        }
        one('i', f.caseInsensitive, ctx.caseInsensitive)
        one('m', f.multiline, ctx.multiline)
        one('s', f.dotAll, ctx.dotAll)
        return if (off.isEmpty()) on.toString() else "$on-$off"
    }

    private fun printAtom(atom: RegexTree.Atom): String = when (atom) {
        is RegexTree.Literal -> atom.text.map { literalChar(it, false) }.joinToString(separator = "")
        is RegexTree.AnyChar -> "."
        is RegexTree.Anchor -> atom.text
        is RegexTree.Escape -> atom.text
        is RegexTree.CharacterClass -> printClass(atom)
    }

    private fun printClass(cls: RegexTree.CharacterClass): String {
        val ops = cls.operand.joinToString(separator = "&&") { items ->
            items.joinToString(separator = "") { item ->
                when (item) {
                    is RegexTree.ClassChar -> literalCodePoint(item.codePoint, true)
                    is RegexTree.ClassRange -> literalCodePoint(item.from, true) + "-" + literalCodePoint(item.to, true)
                    is RegexTree.ClassEscape -> item.text
                    is RegexTree.ClassNested -> printClass(item.characterClass)
                }
            }
        }
        return "[" + (if (cls.negated) "^" else "") + ops + "]"
    }

    private const val META = "\\.[]{}()*+?^$|"
    private const val CLASS_META = "\\[]^-&"

    private fun literalCodePoint(cp: Int, inClass: Boolean): String = when {
        cp < 0x10000 -> literalChar(cp.toChar(), inClass)
        else -> codePointToString(cp)
    }

    private fun literalChar(c: Char, inClass: Boolean): String = when {
        c.code < 0x20 || c.code == 0x7F -> "\\u" + c.code.toString(16).padStart(4, '0')
        (if (inClass) CLASS_META else META).contains(c) -> "\\$c"
        else -> c.toString()
    }
}

/** the syntax of [RegexParser], building a [RegexTree.Node]; the constructs [RegexParser] refuses are refused here too */
private class RegexTreeParser(val pattern: String) {

    private val patternX = pattern + 0.toChar().toString()
    private var pp = 0
    private var caseInsensitive = false
    private var multiline = false
    private var dotAll = false
    private var comments = false

    private val flags get() = RegexTree.Flags(caseInsensitive, multiline, dotAll)
    private val more: Boolean get() = pp < pattern.length
    private fun peek(offset: Int = 0): Char = patternX.getOrElse(pp + offset) { 0.toChar() }
    private fun next(): Char {
        if (more.not()) fail("Unexpected end of pattern")
        return patternX[pp++]
    }

    private fun fail(message: String): Nothing = error("Failed to parse regex \"$pattern\" at position $pp: $message")

    fun parse(): RegexTree.Node {
        val n = parseAlternation()
        if (more) fail("Unmatched closing ')'")
        return n
    }

    private fun parseAlternation(): RegexTree.Node {
        val alts = mutableListOf(parseSequence())
        while (more && peek() == '|') {
            pp++
            alts.add(parseSequence())
        }
        return if (1 == alts.size) alts[0] else RegexTree.Alternation(alts)
    }

    private fun parseSequence(): RegexTree.Sequence {
        val items = mutableListOf<RegexTree.Node>()
        while (true) {
            skipComments()
            if (more.not() || peek() == '|' || peek() == ')') break
            val atoms = parseAtom()
            skipComments()
            // as Kotlin/JVM: '*', '+' and '?' after '(?flags)' or an empty '\Q\E' are an error, '{n}' applies to nothing
            if (atoms.isEmpty() && peek() in "*+?") fail("Dangling meta character '${peek()}'")
            val q = parseQuantifier()
            when {
                null == q -> items.addAll(atoms)
                atoms.isEmpty() -> Unit // e.g. '(?i){2}': the quantifier applies to nothing
                else -> {
                    // as Java: after '\Q...\E' the quantifier applies to the last character only
                    items.addAll(atoms.dropLast(1))
                    items.add(RegexTree.Quantified(atoms.last(), q.first, q.second, q.third))
                }
            }
        }
        return RegexTree.Sequence(items)
    }

    private fun skipComments() {
        if (comments) {
            while (more) {
                when (peek()) {
                    ' ', '\t', '\n', '\u000B', '\u000C', '\r' -> pp++
                    '#' -> while (more && RegexMatcherImpl.isLineTerminator(peek()).not()) pp++
                    else -> return
                }
            }
        }
    }

    private fun parseQuantifier(): Triple<Int, Int, Boolean>? {
        skipComments()
        val (min, max) = when (peek()) {
            '*' -> { pp++; Pair(0, -1) }
            '+' -> { pp++; Pair(1, -1) }
            '?' -> { pp++; Pair(0, 1) }
            '{' -> {
                pp++
                val n = parseNumber() ?: fail("Illegal repetition")
                val m = when (peek()) {
                    '}' -> n
                    ',' -> { pp++; parseNumber() ?: -1 }
                    else -> fail("Unclosed counted closure")
                }
                if (peek() != '}') fail("Unclosed counted closure")
                pp++
                if (-1 != m && m < n) fail("Illegal repetition range")
                Pair(n, m)
            }

            else -> return null
        }
        val lazy = when (peek()) {
            '?' -> { pp++; true }
            '+' -> fail("Possessive quantifiers are not supported")
            else -> false
        }
        when (peek()) {
            '*', '+', '?' -> fail("Dangling meta character '${peek()}'")
            else -> Unit
        }
        return Triple(min, max, lazy)
    }

    private fun parseNumber(): Int? {
        val sb = StringBuilder()
        while (peek() in '0'..'9') sb.append(next())
        return if (sb.isEmpty()) null else sb.toString().toIntOrNull() ?: fail("Number too large")
    }

    // the atoms of one item ('\Q...\E' gives one per character, '(?i)' and '\E' none)
    private fun parseAtom(): List<RegexTree.Node> {
        val c = peek()
        return when (c) {
            '(' -> listOfNotNull(parseGroup())
            '[' -> { pp++; listOf(parseCharacterClass()) }
            '.' -> { pp++; listOf(RegexTree.AnyChar(flags)) }
            '^', '$' -> { pp++; listOf(RegexTree.Anchor(c.toString(), flags)) }
            '\\' -> { pp++; parseEscape() }
            '*', '+', '?' -> fail("Dangling meta character '$c'")
            '{' -> fail("Illegal repetition")
            else -> {
                pp++
                if (c.isHighSurrogate() && peek().isLowSurrogate()) {
                    listOf(RegexTree.Literal("$c${next()}", flags))
                } else {
                    listOf(RegexTree.Literal(c.toString(), flags))
                }
            }
        }
    }

    private fun saveFlags() = listOf(caseInsensitive, multiline, dotAll, comments)
    private fun restoreFlags(f: List<Boolean>) {
        caseInsensitive = f[0]; multiline = f[1]; dotAll = f[2]; comments = f[3]
    }

    private fun lookbehind(kind: String): RegexTree.Lookaround {
        val byCodePoint = (pp until patternX.length).any { patternX[it].isSurrogate() }
        return RegexTree.Lookaround(kind, parseGroupContent(), byCodePoint)
    }

    // null for '(?flags)', which changes the flags until the end of the enclosing group
    private fun parseGroup(): RegexTree.Node? {
        pp++ // (
        val outer = saveFlags()
        val node = if (peek() == '?') {
            pp++
            when (next()) {
                ':' -> RegexTree.Group(parseGroupContent())
                '=' -> RegexTree.Lookaround("=", parseGroupContent())
                '!' -> RegexTree.Lookaround("!", parseGroupContent())
                '>' -> fail("Atomic groups (?>X) are not supported")
                '<' -> when (peek()) {
                    '=' -> { pp++; lookbehind("<=") }
                    '!' -> { pp++; lookbehind("<!") }
                    else -> {
                        if (peek().isAsciiLetterT().not()) fail("Capturing group name does not start with a Latin letter")
                        while (peek().isAsciiLetterT() || peek() in '0'..'9') pp++
                        if (next() != '>') fail("Named capturing group is missing trailing '>'")
                        RegexTree.Group(parseGroupContent())
                    }
                }

                else -> {
                    pp--
                    parseFlags()
                    when (next()) {
                        ')' -> return null
                        ':' -> RegexTree.Group(parseGroupContent())
                        else -> fail("Unknown inline modifier")
                    }
                }
            }
        } else {
            RegexTree.Group(parseGroupContent())
        }
        restoreFlags(outer)
        return node
    }

    private fun parseGroupContent(): RegexTree.Node {
        val n = parseAlternation()
        if (peek() != ')' || more.not()) fail("Unclosed group")
        pp++
        return n
    }

    private fun parseFlags() {
        var on = true
        while (true) {
            when (val f = peek()) {
                '-' -> on = false
                'i' -> caseInsensitive = on
                'm' -> multiline = on
                's' -> dotAll = on
                'x' -> comments = on
                'd', 'u', 'U', 'c' -> fail("The flag '$f' is not supported")
                else -> return
            }
            pp++
        }
    }

    private fun parseEscape(): List<RegexTree.Node> {
        val c = next()
        return when (c) {
            'd', 'D', 's', 'S', 'w', 'W', 'h', 'H', 'v', 'V', 'R', 'B', 'A', 'z', 'Z', 'G' -> listOf(RegexTree.Escape("\\$c", flags))
            'b' -> {
                if (peek() == '{' && peek(1) == 'g' && peek(2) == '}') fail("\\b{g} is not supported")
                listOf(RegexTree.Escape("\\b", flags))
            }

            'p', 'P' -> listOf(RegexTree.Escape(parseProperty(c), flags))
            'Q' -> parseQuoted().let { s -> codePoints(s).map { RegexTree.Literal(it, flags) } }
            'E' -> fail("Illegal/unsupported escape sequence '\\E'") // \E without \Q, as Kotlin/JVM
            'k', in '1'..'9' -> fail("Back references are not supported")
            'X', 'N' -> fail("\\$c is not supported")
            else -> listOf(RegexTree.Literal(escapedChar(c), flags))
        }
    }

    private fun codePoints(s: String): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < s.length) {
            if (s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                result.add(s.substring(i, i + 2)); i += 2
            } else {
                result.add(s[i].toString()); i++
            }
        }
        return result
    }

    private fun parseQuoted(): String {
        val sb = StringBuilder()
        while (more) {
            if (peek() == '\\' && peek(1) == 'E') {
                pp += 2
                return sb.toString()
            }
            sb.append(next())
        }
        return sb.toString()
    }

    // after \p or \P, printed as \p{name} or \P{name}
    private fun parseProperty(c: Char): String {
        val name = if (peek() == '{') {
            pp++
            val sb = StringBuilder()
            while (peek() != '}') {
                if (more.not()) fail("Unclosed character family")
                sb.append(next())
            }
            pp++
            sb.toString()
        } else {
            next().toString()
        }
        return "\\$c{$name}"
    }

    private fun escapedChar(c: Char): String = when (c) {
        't' -> "\t"
        'n' -> "\n"
        'r' -> "\r"
        'f' -> "\u000C"
        'a' -> "\u0007"
        'e' -> "\u001B"
        'c' -> (next().code xor 64).toChar().toString()
        '0' -> {
            val digits = StringBuilder()
            while (digits.length < 3 && peek() in '0'..'7') {
                if (digits.length == 2 && digits[0] > '3') break
                digits.append(next())
            }
            if (digits.isEmpty()) fail("Illegal octal escape sequence")
            digits.toString().toInt(8).toChar().toString()
        }

        'x' -> {
            val codePoint = if (peek() == '{') {
                pp++
                val sb = StringBuilder()
                while (peek() != '}') {
                    if (more.not()) fail("Unclosed hexadecimal escape sequence")
                    sb.append(next())
                }
                pp++
                sb.toString().toIntOrNull(16)?.takeIf { it <= 0x10FFFF } ?: fail("Illegal hexadecimal escape sequence")
            } else {
                parseHexDigits(2)
            }
            when {
                codePoint < 0x10000 -> codePoint.toChar().toString()
                else -> {
                    val v = codePoint - 0x10000
                    charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
                }
            }
        }

        'u' -> {
            // as Kotlin/JVM, \\uD835\\uDC00 (a high and a low surrogate) is one code point
            val high = parseHexDigits(4).toChar()
            if (high.isHighSurrogate() && peek() == '\\' && peek(1) == 'u' && (2..5).all { peek(it).digitToIntOrNull(16) != null }) {
                val save = pp
                pp += 2
                val low = parseHexDigits(4).toChar()
                if (low.isLowSurrogate()) "$high$low" else {
                    pp = save
                    high.toString()
                }
            } else {
                high.toString()
            }
        }
        else -> when {
            c.isAsciiLetterT() || c in '0'..'9' -> fail("Illegal/unsupported escape sequence '\\$c'")
            else -> c.toString()
        }
    }

    private fun parseHexDigits(count: Int): Int {
        var v = 0
        for (i in 0 until count) {
            val d = next().digitToIntOrNull(16) ?: fail("Illegal hexadecimal escape sequence")
            v = v * 16 + d
        }
        return v
    }

    // after the [
    private fun parseCharacterClass(): RegexTree.CharacterClass {
        val negated = if (peek() == '^') {
            pp++
            true
        } else {
            false
        }
        val operands = mutableListOf<List<RegexTree.ClassItem>>()
        var union = mutableListOf<RegexTree.ClassItem>()
        var first = true
        while (true) {
            if (comments) {
                while (peek() in " \t\n\u000B\u000C\r" && more) pp++
            }
            if (more.not()) fail("Unclosed character class")
            when {
                peek() == ']' && first.not() -> {
                    pp++
                    break
                }

                peek() == '[' -> {
                    pp++
                    union.add(RegexTree.ClassNested(parseCharacterClass()))
                }

                peek() == '&' && peek(1) == '&' -> {
                    pp += 2
                    // an empty operand is ignored, as in Kotlin/Java
                    if (union.isNotEmpty()) operands.add(union)
                    union = mutableListOf()
                }

                else -> parseCharacterClassItem(union)
            }
            first = false
        }
        if (union.isNotEmpty() || operands.isEmpty()) operands.add(union)
        return RegexTree.CharacterClass(negated, operands, flags)
    }

    private fun parseCharacterClassItem(union: MutableList<RegexTree.ClassItem>) {
        val from = when (peek()) {
            '\\' -> {
                pp++
                when (val c = next()) {
                    'd', 'D', 's', 'S', 'w', 'W', 'h', 'H', 'v', 'V' -> {
                        union.add(RegexTree.ClassEscape("\\$c"))
                        return
                    }

                    'p', 'P' -> {
                        union.add(RegexTree.ClassEscape(parseProperty(c)))
                        return
                    }

                    'Q' -> {
                        codePointsOf(parseQuoted()).forEach { union.add(RegexTree.ClassChar(it)) }
                        return
                    }

                    'E' -> fail("Illegal/unsupported escape sequence '\\E'") // \E without \Q, as Kotlin/JVM
                    else -> classEscapedChar(c)
                }
            }

            else -> nextCodePoint()
        }
        if (peek() == '-' && peek(1) != ']' && peek(1) != '[') {
            pp++ // -
            val to = when (peek()) {
                '\\' -> {
                    pp++
                    when (val c = next()) {
                        'd', 'D', 's', 'S', 'w', 'W', 'h', 'H', 'v', 'V', 'p', 'P', 'Q' -> fail("Illegal character range")
                        else -> classEscapedChar(c)
                    }
                }

                else -> nextCodePoint()
            }
            if (to < from) fail("Illegal character range")
            union.add(RegexTree.ClassRange(from, to))
        } else {
            union.add(RegexTree.ClassChar(from))
        }
    }

    private fun classEscapedChar(c: Char): Int {
        if (c == 'b' || c == 'B') fail("Illegal/unsupported escape sequence '\\$c'")
        return codePointsOf(escapedChar(c)).single()
    }

    // the next code point of the pattern: one char, or two for a surrogate pair
    private fun nextCodePoint(): Int {
        val c = next()
        return if (c.isHighSurrogate() && peek().isLowSurrogate() && more) toCodePoint(c, next()) else c.code
    }
}

private fun Char.isAsciiLetterT() = this in 'a'..'z' || this in 'A'..'Z'

internal fun toCodePoint(high: Char, low: Char): Int = 0x10000 + ((high.code - 0xD800) shl 10) + (low.code - 0xDC00)

internal fun codePointToString(cp: Int): String = when {
    cp < 0x10000 -> cp.toChar().toString()
    else -> {
        val v = cp - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }
}

/** the code points of [s]; a surrogate pair is one code point, a lone surrogate is a code point of its own */
internal fun codePointsOf(s: CharSequence): List<Int> {
    val result = mutableListOf<Int>()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
            result.add(toCodePoint(c, s[i + 1])); i += 2
        } else {
            result.add(c.code); i++
        }
    }
    return result
}
