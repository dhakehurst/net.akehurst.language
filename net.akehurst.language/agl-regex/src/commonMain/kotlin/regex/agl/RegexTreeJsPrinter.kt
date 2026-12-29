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

// line terminators, inside a class (as the JVM without UNIX_LINES)
private const val LT = "\\n\\r\\u0085\\u2028\\u2029"
private const val ANY = "[\\s\\S]"
// \w, as the JVM (US-ASCII)
private const val WORD = "[a-zA-Z0-9_]"
// $ (not multi-line) and \Z: at the end of the text, or before a line terminator that ends the text
private const val END_OR_BEFORE_FINAL_TERMINATOR = "(?:(?!$ANY)|(?=(?:\\r\\n|[$LT])(?!$ANY))(?<!\\r(?=\\n)))"
private const val SPACE = " \\t\\n\\u000B\\f\\r"
private const val H_SPACE = " \\t\\u00A0\\u1680\\u180E\\u2000-\\u200A\\u202F\\u205F\\u3000"
private const val V_SPACE = "\\n\\u000B\\f\\r\\u0085\\u2028\\u2029"
private const val PUNCT = "!-\\/:-@\\[-`{-~"
private const val META = "\\^$.*+?()[]{}|/"
private const val CLASS_META = "\\]^-["

/**
 * Prints a [RegexTree] as a JavaScript regular expression with the same meaning as the agl regex language
 * (the meaning of Kotlin's Regex on the JVM), for a JavaScript RegExp made with the flag 'u' (as Kotlin/JS makes them, see [Regex]).
 *
 * JavaScript has a different syntax and, for some constructs, a different meaning, so each construct is printed as JavaScript
 * that matches what the JVM matches, e.g.
 *  - '\s', '\h', '\v', '.', the POSIX classes and '\R' become explicit character classes;
 *  - '\A', '\z', '\Z', '$' and multi-line '^' become lookarounds (as the JVM: '$' also matches before a final line terminator);
 *  - '(?i)' (US-ASCII only, as an inline flag on the JVM) becomes classes of both cases, e.g. 'a' becomes '[aA]'
 *    ('(?i)' has no JavaScript form, and the RegExp flag 'i' folds all of Unicode);
 *  - '\p{Lu}', '\p{Ll}' and '\p{Lt}' with '(?i)' match any cased letter, and '\p{Lower}' and '\p{Upper}' any ASCII letter, as on the JVM;
 *  - a class intersection 'A&&B' becomes '(?=A)B', and a class that is not a simple JavaScript class is negated by '(?!X)[\s\S]';
 *  - '\G' is dropped when it is at the start of the pattern (a scanner matches each pattern at the position where the match must start).
 * '\G' anywhere else has no JavaScript form, and gives an UnsupportedOperationException.
 *
 * The Unicode general categories are those of the JavaScript engine, which may be of a different Unicode version than the JVM's.
 */
internal object RegexTreeJsPrinter : RegexTreePlatformPrinter(Dialect.JAVASCRIPT)

/**
 * Prints a [RegexTree] for Kotlin's own regex engine on wasm (a port of Apache Harmony's java.util.regex), with the same meaning
 * as the agl regex language (the meaning of Kotlin's Regex on the JVM). It reads Java syntax, but differs from the JVM in places
 * (e.g. '\x{..}', '(?x)', '(?i)' folds non-ASCII letters, multi-line '$', nested negated classes), so the pattern is printed
 * with the constructs of [RegexTreeJsPrinter], written in Java syntax.
 */
internal object RegexTreeWasmPrinter : RegexTreePlatformPrinter(Dialect.WASM)

/** prints a [RegexTree] in the syntax of a platform's regex engine, with the meaning it has on the JVM */
internal abstract class RegexTreePlatformPrinter(private val dialect: Dialect) {

    enum class Dialect { JAVASCRIPT, WASM }


    fun print(node: RegexTree.Node): String = piece(withoutLeadingG(node).let { if (dialect == Dialect.WASM) withoutEmptyGroups(it) else it }).text

    // Kotlin's wasm engine can go wrong after a group that matches only nothing, e.g. (?:|)(?!x)(?:(?!a)a)+|- matches "" in "-z",
    // so such groups (which mean nothing) are left out
    private fun withoutEmptyGroups(node: RegexTree.Node): RegexTree.Node = when (node) {
        is RegexTree.Alternation -> node.alternative.map { withoutEmptyGroups(it) }.let { alts ->
            if (alts.all { isNothing(it) }) RegexTree.Sequence(emptyList()) else RegexTree.Alternation(alts)
        }

        is RegexTree.Sequence -> RegexTree.Sequence(node.item.map { withoutEmptyGroups(it) }.filterNot { isNothing(it) })
        is RegexTree.Group -> withoutEmptyGroups(node.content).let { if (isNothing(it)) it else RegexTree.Group(it) }
        is RegexTree.Lookaround -> RegexTree.Lookaround(node.kind, withoutEmptyGroups(node.content))
        is RegexTree.Quantified -> withoutEmptyGroups(node.item).let { if (isNothing(it)) it else RegexTree.Quantified(it, node.min, node.max, node.lazy) }
        is RegexTree.Atom -> node
    }

    private fun isNothing(node: RegexTree.Node) = node is RegexTree.Sequence && node.item.isEmpty()

    private class Piece(val text: String, val quantifiable: Boolean)

    // '\G' at the start of every alternative of the pattern always holds when the pattern is matched at a position (Regex.matchAt)
    private fun withoutLeadingG(node: RegexTree.Node): RegexTree.Node = when (node) {
        is RegexTree.Alternation -> RegexTree.Alternation(node.alternative.map { withoutLeadingG(it) })
        is RegexTree.Sequence -> RegexTree.Sequence(node.item.dropWhile { it is RegexTree.Escape && it.text == "\\G" })
        is RegexTree.Escape -> if (node.text == "\\G") RegexTree.Sequence(emptyList()) else node
        else -> node
    }

    private fun piece(node: RegexTree.Node): Piece = when (node) {
        is RegexTree.Alternation -> Piece(node.alternative.joinToString(separator = "|") { piece(it).text }, false)
        is RegexTree.Sequence -> when (node.item.size) {
            1 -> piece(node.item[0])
            else -> Piece(node.item.joinToString(separator = "") { item ->
                val p = piece(item)
                if (item is RegexTree.Alternation) "(?:${p.text})" else p.text
            }, false)
        }

        is RegexTree.Group -> Piece("(?:${piece(node.content).text})", true)
        is RegexTree.Lookaround -> Piece("(?${node.kind}${piece(node.content).text})", false) // a lookahead can't take a quantifier in JavaScript (flag 'u')
        is RegexTree.Quantified -> {
            val item = node.item
            // the JVM ends a loop when an iteration matches nothing; JavaScript instead refuses an iteration that matches nothing
            // and tries the item's next way to match. That differs only when a way to match nothing comes before a way to match something.
            // Likewise, the JVM ends the loop when an iteration before the minimum number matches nothing, where JavaScript goes on.
            if (0 != node.max && emptyBeforeNonEmpty(item)) throw UnsupportedOperationException("A quantified item that can match nothing before matching something has no JavaScript form")
            if (node.min >= 2 && canBeEmpty(item) && canBeNonEmpty(item)) throw UnsupportedOperationException("An item that can match nothing, repeated at least twice, has no JavaScript form")
            // Kotlin's wasm engine can overflow the stack on a loop whose item can match nothing, e.g. (?:a?)*b
            if (dialect == Dialect.WASM && node.max != 0 && node.max != 1 && canBeEmpty(item)) throw UnsupportedOperationException("A repeated item that can match nothing has no safe form on wasm")
            val p = when {
                // as the JVM: with a quantifier, each repetition of \R is \r\n if it can be
                item is RegexTree.Escape && item.text == "\\R" -> Piece("(?:\\r\\n|(?!\\r\\n)[\\n\\u000B\\f\\r\\u0085\\u2028\\u2029])", true)
                else -> piece(item)
            }
            val q = when {
                0 == node.min && -1 == node.max -> "*"
                1 == node.min && -1 == node.max -> "+"
                0 == node.min && 1 == node.max -> "?"
                node.min == node.max -> "{${node.min}}"
                -1 == node.max -> "{${node.min},}"
                else -> "{${node.min},${node.max}}"
            }
            val t = if (p.quantifiable) p.text else "(?:${p.text})"
            Piece(t + q + (if (node.lazy) "?" else ""), false)
        }

        is RegexTree.Literal -> {
            val cp = codePointsOf(node.text).single()
            when {
                node.flags.caseInsensitive && isAsciiLetter(cp) -> Piece("[${lower(cp).toChar()}${upper(cp).toChar()}]", true)
                else -> Piece(literal(cp, false), true)
            }
        }

        is RegexTree.AnyChar -> Piece(if (node.flags.dotAll) ANY else "[^$LT]", true)
        is RegexTree.Anchor -> when (node.text) {
            "^" -> when {
                // as the JVM: after a line terminator (not between \r and \n), and not at the end of the text
                node.flags.multiline -> Piece("(?=$ANY)(?:(?<!$ANY)|(?<=[$LT])(?<!\\r(?=\\n)))", false)
                else -> Piece("^", false)
            }

            else -> when {
                // as the JVM: before a line terminator (not between \r and \n), or at the end of the text
                node.flags.multiline -> Piece("(?:(?!$ANY)|(?=[\\r\\u0085\\u2028\\u2029])|(?<!\\r)(?=\\n))", false)
                else -> Piece(END_OR_BEFORE_FINAL_TERMINATOR, false)
            }
        }

        is RegexTree.Escape -> escape(node)
        is RegexTree.CharacterClass -> Piece(classSet(node).expr(), true)
    }

    // ---- ways to match nothing ----

    private fun isZeroWidth(atom: RegexTree.Atom): Boolean = when (atom) {
        is RegexTree.Anchor -> true
        is RegexTree.Escape -> atom.text in setOf("\\b", "\\B", "\\A", "\\z", "\\Z", "\\G")
        else -> false
    }

    private fun canBeEmpty(node: RegexTree.Node): Boolean = when (node) {
        is RegexTree.Alternation -> node.alternative.any { canBeEmpty(it) }
        is RegexTree.Sequence -> node.item.all { canBeEmpty(it) }
        is RegexTree.Group -> canBeEmpty(node.content)
        is RegexTree.Lookaround -> true
        is RegexTree.Quantified -> 0 == node.min || canBeEmpty(node.item)
        is RegexTree.Atom -> isZeroWidth(node)
    }

    private fun canBeNonEmpty(node: RegexTree.Node): Boolean = when (node) {
        is RegexTree.Alternation -> node.alternative.any { canBeNonEmpty(it) }
        is RegexTree.Sequence -> node.item.any { canBeNonEmpty(it) }
        is RegexTree.Group -> canBeNonEmpty(node.content)
        is RegexTree.Lookaround -> false
        is RegexTree.Quantified -> 0 != node.max && canBeNonEmpty(node.item)
        is RegexTree.Atom -> isZeroWidth(node).not()
    }

    /** true if a way for [node] to match nothing is tried before a way to match something (may say true when it is not so) */
    private fun emptyBeforeNonEmpty(node: RegexTree.Node): Boolean = when (node) {
        is RegexTree.Alternation -> node.alternative.withIndex().any { (i, alt) ->
            emptyBeforeNonEmpty(alt) || (canBeEmpty(alt) && node.alternative.drop(i + 1).any { canBeNonEmpty(it) })
        }

        is RegexTree.Sequence -> node.item.all { canBeEmpty(it) } && node.item.any { emptyBeforeNonEmpty(it) }
        is RegexTree.Group -> emptyBeforeNonEmpty(node.content)
        is RegexTree.Lookaround -> false
        is RegexTree.Quantified -> 0 != node.max && (emptyBeforeNonEmpty(node.item) || (node.lazy && 0 == node.min && canBeNonEmpty(node.item)))
        is RegexTree.Atom -> false
    }


    private fun escape(node: RegexTree.Escape): Piece = when (node.text) {
        "\\b", "\\B" -> when (dialect) {
            Dialect.JAVASCRIPT -> Piece(node.text, false) // ASCII \w on both (JVM 19 onwards; JavaScript without flag 'i')
            // Kotlin's wasm engine counts all letters as word chars, the JVM only ASCII \w
            Dialect.WASM -> when (node.text) {
                "\\b" -> Piece("(?:(?<=$WORD)(?!$WORD)|(?<!$WORD)(?=$WORD))", false)
                else -> Piece("(?:(?<=$WORD)(?=$WORD)|(?<!$WORD)(?!$WORD))", false)
            }
        }
        "\\A" -> Piece("(?<!$ANY)", false)
        "\\z" -> Piece("(?!$ANY)", false)
        "\\Z" -> Piece(END_OR_BEFORE_FINAL_TERMINATOR, false)
        "\\G" -> throw UnsupportedOperationException("'\\G' other than at the start of the pattern has no JavaScript form")
        // as the JVM: on its own, \R can give back the \n of \r\n
        "\\R" -> Piece("(?:\\r\\n|[\\n\\u000B\\f\\r\\u0085\\u2028\\u2029])", true)
        else -> Piece(escapeSet(node.text, node.flags.caseInsensitive).expr(), true)
    }

    // ---- sets of code points, each matched by an expression that reads one code point ----

    private sealed class CpSet {
        abstract fun expr(): String
    }

    /** the code points of a JavaScript class '[parts]' */
    private class Positive(val parts: String) : CpSet() {
        override fun expr(): String = "[$parts]"
    }

    /** the code points not in '[parts]' */
    private class Negative(val parts: String) : CpSet() {
        override fun expr(): String = if (parts.isEmpty()) ANY else "[^$parts]"
    }

    /** an expression that reads one code point */
    private class Expr(val text: String) : CpSet() {
        override fun expr(): String = text
    }

    private fun union(sets: List<CpSet>): CpSet = when {
        sets.isEmpty() -> Positive("")
        1 == sets.size -> sets[0]
        sets.all { it is Positive } -> Positive(sets.joinToString(separator = "") { (it as Positive).parts })
        else -> {
            val positive = sets.filterIsInstance<Positive>()
            val others = sets.filter { it !is Positive }.map { it.expr() }
            val all = (if (positive.isEmpty()) emptyList() else listOf(union(positive).expr())) + others
            Expr("(?:${all.joinToString(separator = "|")})")
        }
    }

    private fun negate(set: CpSet): CpSet = when (set) {
        is Positive -> Negative(set.parts)
        is Negative -> Positive(set.parts)
        is Expr -> Expr("(?:(?!${set.text})$ANY)")
    }

    private fun intersect(a: CpSet, b: CpSet): CpSet = Expr("(?:(?=${a.expr()})${b.expr()})")

    private fun classSet(cls: RegexTree.CharacterClass): CpSet {
        val i = cls.flags.caseInsensitive
        val operands = cls.operand.map { items -> union(items.map { itemSet(it, i) }) }
        val all = operands.reduce { acc, s -> intersect(acc, s) }
        return if (cls.negated) negate(all) else all
    }

    private fun itemSet(item: RegexTree.ClassItem, i: Boolean): CpSet = when (item) {
        is RegexTree.ClassChar -> Positive(
            when {
                i && isAsciiLetter(item.codePoint) -> "${lower(item.codePoint).toChar()}${upper(item.codePoint).toChar()}"
                else -> literal(item.codePoint, true)
            }
        )

        is RegexTree.ClassRange -> if (dialect == Dialect.WASM && item.to >= 0x10000) {
            throw UnsupportedOperationException("A range of code points above U+FFFF has no form on wasm (Kotlin's wasm engine does not match them)")
        } else Positive(literal(item.from, true) + "-" + literal(item.to, true) + (if (i) foldedRanges(item.from, item.to) else ""))
        is RegexTree.ClassEscape -> escapeSet(item.text, i)
        is RegexTree.ClassNested -> classSet(item.characterClass)
    }

    // as the JVM with (?i): a char matches a range if it, or its other ASCII case, is in it
    private fun foldedRanges(from: Int, to: Int): String {
        val sb = StringBuilder()
        val lo = maxOf(from, 'a'.code)
        val hi = minOf(to, 'z'.code)
        if (lo <= hi) sb.append("${upper(lo).toChar()}-${upper(hi).toChar()}")
        val uLo = maxOf(from, 'A'.code)
        val uHi = minOf(to, 'Z'.code)
        if (uLo <= uHi) sb.append("${lower(uLo).toChar()}-${lower(uHi).toChar()}")
        return sb.toString()
    }


    // a predefined class or property, in or out of a character class
    private fun escapeSet(text: String, i: Boolean): CpSet = when (text) {
        "\\d" -> Positive("0-9")
        "\\D" -> Negative("0-9")
        "\\w" -> Positive("a-zA-Z0-9_")
        "\\W" -> Negative("a-zA-Z0-9_")
        "\\s" -> Positive(SPACE)
        "\\S" -> Negative(SPACE)
        "\\h" -> Positive(H_SPACE)
        "\\H" -> Negative(H_SPACE)
        "\\v" -> Positive(V_SPACE)
        "\\V" -> Negative(V_SPACE)
        else -> when {
            text.startsWith("\\p{") -> property(text.substring(3, text.length - 1), i)
            text.startsWith("\\P{") -> negate(property(text.substring(3, text.length - 1), i))
            else -> throw UnsupportedOperationException("The escape '$text' has no JavaScript form")
        }
    }

    // as the JVM (java.util.regex.CharPredicates); POSIX classes are US-ASCII
    private fun property(name: String, i: Boolean): CpSet {
        when (name) {
            "Lower" -> return Positive(if (i) "a-zA-Z" else "a-z")
            "Upper" -> return Positive(if (i) "a-zA-Z" else "A-Z")
            "ASCII" -> return Positive("\\u0000-\\u007F")
            "Alpha" -> return Positive("a-zA-Z")
            "Digit" -> return Positive("0-9")
            "Alnum" -> return Positive("a-zA-Z0-9")
            "Punct" -> return Positive(PUNCT)
            "Graph" -> return Positive("!-~")
            "Print" -> return Positive(" -~")
            "Blank" -> return Positive(" \\t")
            "Cntrl" -> return Positive("\\u0000-\\u001F\\u007F")
            "XDigit" -> return Positive("0-9a-fA-F")
            "Space" -> return Positive(SPACE)
        }
        val category = when {
            name.startsWith("general_category=") -> name.substring(17)
            name.startsWith("gc=") -> name.substring(3)
            name.startsWith("Is") -> name.substring(2)
            else -> name
        }
        if (dialect == Dialect.WASM) {
            // Kotlin's wasm engine knows the category of a char only, the JVM also that of a code point above U+FFFF
            throw UnsupportedOperationException("The general category '$name' has no form on wasm")
        }
        return when {
            i && category in setOf("Lu", "Ll", "Lt") -> Positive("\\p{Lu}\\p{Ll}\\p{Lt}")
            category == "LC" -> Positive("\\p{Lu}\\p{Ll}\\p{Lt}")
            category.length == 1 && CharCategory.entries.any { it.code.startsWith(category) } -> Positive("\\p{$category}")
            category.length == 2 && CharCategory.entries.any { it.code == category } -> Positive("\\p{$category}")
            else -> throw UnsupportedOperationException("The character property '$name' is not in the agl regex language")
        }
    }

    // ---- characters ----


    private fun literal(cp: Int, inClass: Boolean): String = when {
        cp < 0x20 || cp in 0x7F..0x9F || cp in 0xD800..0xDFFF -> when (dialect) {
            Dialect.JAVASCRIPT -> "\\u{" + cp.toString(16) + "}"
            Dialect.WASM -> "\\u" + cp.toString(16).padStart(4, '0')
        }
        cp >= 0x10000 -> codePointToString(cp)
        (if (inClass) CLASS_META else META).contains(cp.toChar()) -> "\\" + cp.toChar()
        else -> cp.toChar().toString()
    }

    private fun isAsciiLetter(cp: Int) = cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code
    private fun lower(cp: Int) = if (cp in 'A'.code..'Z'.code) cp + 32 else cp
    private fun upper(cp: Int) = if (cp in 'a'.code..'z'.code) cp - 32 else cp
}
