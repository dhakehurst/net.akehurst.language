# AGL Regex

A regular expression engine written in Kotlin common code, so that it is the same on every platform (JVM, JS, wasmJs),
and a generator of strings that match a regular expression.

It gives the same results as Kotlin's `Regex` on the JVM (`java.util.regex.Pattern`), for the syntax it supports.
It does not backtrack. It runs the pattern's NFA with all choices in parallel, so the time to match is linear in the
length of the text.

The module also holds the regex API that AGL uses (`RegexEngine`, `Regex`, `MatchResult`), with two engines:
`RegexEnginePlatform` (Kotlin's `Regex` of the platform, see [Engines per platform](#engines-per-platform)) and
`RegexEngineAgl` (this engine). Which one a language processor uses is chosen with `RegexEngineKind` in its configuration.
The default is PLATFORM.

The module also parses a pattern into a tree (`RegexTree.parse`), which can be printed back in a canonical form
(`RegexTree.print`) or in JavaScript syntax (`RegexTree.javaScript`).

## Use

```kotlin
// match
val m = regexMatcher("[a-z]+[0-9]*")          // net.akehurst.language.regex.agl
m.matchAt("abc12 x", 0)?.matchedText           // "abc12"
m.matchesAt("12", 0)                           // false

// through the engine API, as the scanners do
val r = RegexEngineAgl.createFor("[a-z]+")
r.matchAt("abc", 0)?.matchedText               // "abc"

// generate strings that match
val p = RegexValueProvider("[a-z]{2,4}[0-9]?", 'X')
p.provide()                                    // "aa": always the same value
p.provideRandom(Random(1), maxLength = 10)     // a random value, e.g. "qbm7"
```

`matchAt(text, at)` is as Kotlin's `Regex.matchAt`: the match must start at `at`, and the text before `at` is still seen
by `\b` and `\G` (transparent bounds), but `^` and `\A` match only at the start of the text.
A matcher can be used by several threads at once.

## Syntax

The syntax and meaning are those of `java.util.regex.Pattern`.

| Kind | Supported |
|------|-----------|
| Characters | any char; `\t \n \r \f \a \e`; `\0ooo`; `\xhh`; `\x{h...h}`; `\uhhhh`; `\cX`; `\` before any non-letter (e.g. `\. \( \) \{ \- \/`); `\Q...\E` |
| Predefined classes | `.` (not line terminators, unless `(?s)`); `\d \D \s \S \w \W` (ASCII, as Kotlin/JVM); `\h \H \v \V`; `\R` |
| Properties | `\p{..}` and `\P{..}`, also `\pL`: POSIX classes (`Lower Upper ASCII Alpha Digit Alnum Punct Graph Print Blank Cntrl XDigit Space`), Unicode general categories (`L`, `Lu`, `IsLu`, `gc=Lu`, `general_category=Lu`, `LC`) |
| Character classes | `[abc]`, `[^abc]`, ranges `[a-z]`, escapes inside (`[\]\-\^]`, `[\d\s\w]`, `[\p{Lu}]`), union `[a-d[m-p]]`, intersection `[a-z&&[^aeiou]]`, `[]a]` |
| Anchors | `^ $` (with `(?m)`: at line terminators), `\A \z \Z \G`, `\b \B` |
| Groups | `(X)`, `(?:X)`, `(?<name>X)` (groups are not captured, the name is not used) |
| Lookahead | `(?=X)`, `(?!X)` |
| Quantifiers | `? * + {n} {n,} {n,m}` and the lazy forms `?? *? +? {n,m}?` |
| Choice | `X\|Y`, empty alternatives |
| Flags | `(?imsx-imsx)` and `(?imsx-imsx:X)`: `i` case-insensitive (US-ASCII), `m` multiline, `s` dot-all, `x` comments |

Line terminators are `\n`, `\r`, `\r\n`, `\u0085`, ` `, ` `, as in Kotlin/JVM without `UNIX_LINES`.

The text is read by code point, as in Kotlin/JVM: a surrogate pair is one character for `.`, classes, `\p{..}` and literals
(written as such, as `\x{1D400}`, or as `\uD835\uDC00`), and a lone surrogate is a character of its own.

`(?i)` folds US-ASCII letters only, as an inline `(?i)` in Kotlin/JVM. With `(?i)`, `\p{Lu}`, `\p{Ll}` and `\p{Lt}` match any
cased letter (`\p{LC}`), and `\p{Lower}` and `\p{Upper}` match any US-ASCII letter, as in Kotlin/JVM.

Not supported. These give an error when the pattern is parsed (`UnsupportedOperationException`):
- back references (`\1`, `\k<name>`) and atomic groups (`(?>X)`), as they need backtracking
- lookbehind (`(?<=X)`, `(?<!X)`): what comes before a leaf is for the parser. (Lookahead is kept, e.g. for text up to a
  closing delimiter, `(.|\n)*?(?=-->)`.)
- possessive quantifiers (`*+`, `++`, `?+`, `{n,m}+`)
- the flags `d u U c`
- Unicode scripts, blocks and binary properties (`\p{IsLatin}`, `\p{InGreek}`, `\p{IsAlphabetic}`, `\p{javaLowerCase}`):
  use general categories (e.g. `\p{L}`) or ranges of code points instead
- `\X`, `\N{..}`, `\b{g}`

The general category of a code point above U+FFFF comes from a table (`UnicodeCategoriesAboveBmp`), as Kotlin common code
gives the category of a char only. The table is generated from the JVM's `Character.getType` by `test_UnicodeCategoriesAboveBmp`,
which otherwise checks it against the JVM it runs on (run it with `AGL_REGENERATE_UNICODE_CATEGORIES=true` to write it again).

## Engines per platform

`RegexEnginePlatform` gives each pattern to Kotlin's `Regex` of the platform, in the form that platform reads
(`platformRegex(pattern)`):

| Platform | Kotlin's `Regex` | The pattern given to it |
|----------|------------------|-------------------------|
| JVM | `java.util.regex.Pattern` | the pattern as written |
| JS | the JavaScript `RegExp`, with the flag `u` | the pattern printed in JavaScript syntax, with the meaning it has on the JVM (`RegexTree.javaScript`) |
| wasmJs | Kotlin's own engine (a port of Apache Harmony's `java.util.regex`) | the pattern printed in the same way, in Java syntax (`RegexTree.wasm`) |

On JS, a pattern is printed so that it matches as on the JVM: e.g. `\d`, `\w`, `\s` and the POSIX classes as US-ASCII ranges,
`.` without `\u0085`, `$` and `\Z` before a final line terminator, `(?i)` as ASCII case pairs, `&&` and nested classes with
lookaheads, `\Q..\E` as escaped chars. A few patterns have no JavaScript form, and `RegexEnginePlatform` uses this engine
for them:
- a quantified item that can match nothing before it can match something (e.g. `(a?)*`, `(|a)+`), or that can match both
  nothing and something and is repeated at least twice (e.g. `(a?){2}`): the JVM ends the loop on an empty iteration, where
  JavaScript tries the item's next way to match
- `\G` other than at the start of each alternative

Kotlin's own engine on wasmJs reads Java syntax, but differs from the JVM in places, e.g. `\x{..}`, `(?x)`, `(?i)` folds
non-ASCII letters, multi-line `$`, `\R{2}`, `\b` counts all letters as word chars, `\p{LC}`, `\p{gc=..}`, negated nested
classes and intersections. So on wasmJs a pattern is printed as on JS, in Java syntax, with `\b` as lookarounds and without groups
that match only nothing. Besides the patterns that have no JavaScript form, `RegexEnginePlatform` uses this engine on wasmJs for:
- a repeated item that can match nothing (e.g. `(?:a?)*b`): Kotlin's wasm engine can overflow the stack on it
- a general category (`\p{L}`, `\P{Lu}`, ...) or a range of code points above U+FFFF: Kotlin's wasm engine does not match
  code points above U+FFFF by category or range

## Generating strings

`RegexValueProvider(pattern, anyChar)` gives strings that match the whole pattern (as `Regex.matches`):
- `provide()` always gives the same value: the first alternative of each choice, the fewest repetitions, the first char of each
  character class, and `anyChar` for `.`. Completion uses it to show an example value for a pattern terminal
  (`provideValuesForPatternTerminals`).
- `provideRandom(random, maxLength)` gives a random value: random choices, random repetitions, and random chars (printable ASCII,
  plus the chars named in the pattern). After about `maxLength` chars it takes the shortest way to the end of the pattern.

Each value is checked to match. Assertions and lookaround can make a choice fail, so another is tried. If none is found,
the value of `provide()` is given.

## How it works

- `RegexParser` (recursive descent) builds an NFA with `RegexMatcherBuilder`.
  - Split states hold the choices, in priority order.
  - Each other state either matches one char or is a zero-width assertion.
  - `{n,m}` is expanded into n copies followed by nested optionals.
- `RegexMatcherImpl` runs the NFA (a Pike VM). The states reached at each position are kept in priority order, each state once.
  When a state reaches the end of the pattern, the lower-priority states are dropped. This gives the match a backtracking matcher
  would find first (first alternative, greedy or lazy repetition), in time linear in the text.
- As in Kotlin/JVM, a loop iteration that matches nothing ends the loop, e.g. `(|b)+` matches "" in "bb".
- Lookahead runs the NFA of the looked-at pattern from the current position.
- The text is read by code point: each state that matches reads one code point (one or two chars).
- `RegexTree` is a second parser, which builds a tree of the pattern instead of an NFA. It refuses the same syntax as
  `RegexParser`, but does not check the names in `\p{..}`. `RegexTreeJsPrinter` prints the tree in JavaScript syntax.

## Requirements

Status: **done** = implemented on `4.2.4.10-inwork`; **todo** = agreed, not yet implemented.

| Id | Requirement | Status |
|----|-------------|--------|
| R1 | The engine is Kotlin common code and behaves the same on every platform (JVM, JS, wasmJs). | done (`test_RegexPlatform_sameEverywhere` runs on JVM, JS and wasmJs) |
| R2 | For every pattern it supports, it gives the same result as Kotlin's `Regex` on the JVM: the same match (or no match) for `matchAt(text, at)`. | done |
| R3 | A pattern it does not support, or that Kotlin/JVM rejects, gives an error when it is parsed. The error says what and where. | done |
| R4 | It does not backtrack. The time to match is linear in the length of the text, for a given pattern. | done |
| R5 | Features that need backtracking (back references, atomic groups, possessive quantifiers) are not supported. | done (they give an error) |
| R13 | Lookbehind is not supported (decided 29 December 2026): the parser handles what comes before a leaf. Lookahead is supported. | done (it gives an error) |
| R6 | One matcher can be used by several threads at once. | done |
| R7 | The syntax in the table above is supported. | done |
| R8 | `RegexValueProvider.provide()` gives a string that matches the whole pattern, and the same string every time. | done |
| R9 | `RegexValueProvider.provideRandom(random, maxLength)` gives a random string that matches the whole pattern, of about `maxLength` chars at most. | done |
| R10 | The behaviour is checked against Kotlin's `Regex` by tests: hand-picked cases and random patterns, also with surrogate pairs (`test_RegexMatcher_sameAsKotlin`, set `FUZZ_SEED` and `FUZZ_COUNT` to run more). | done |
| R11 | The text is read by code point, as Kotlin/JVM reads it. | done |
| R12 | `RegexEnginePlatform` on JS gives the same results as on the JVM: the pattern is printed in JavaScript syntax, or this engine is used where it has no JavaScript form. | done |
