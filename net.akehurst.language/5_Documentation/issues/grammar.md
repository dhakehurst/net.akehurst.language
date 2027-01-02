# Grammar issue codes (GRM)

Issues found in a grammar (see [the grammar DSL](../dsl/grammar.md)), raised by the grammar semantic analyser.
The code and hint of each are defined in `AglGrammarIssues`
(`agl-processor/src/commonMain/kotlin/grammar/processor/AglGrammarIssues.kt`). See [Issue codes](README.md).

### GRM-001

**No ContextFromGrammarRegistry was given (warning).**
Hint: Give a ContextFromGrammarRegistry as the sentence context of the semantic analysis options.

A grammar can refer to other grammars, by `extends` and by embedded rules (`Other::rule`). These are looked up in the
sentence context. Without one, no such reference is resolved. Processors made by `Agl` give the context themselves;
this warning comes when the grammar semantic analyser is called directly without it.

### GRM-002

**A grammar named by `extends` or an embedded rule is not found (error).**
Hint: Check the qualified name, and that the grammar is in the same text or in the grammar registry given as context.

```agl
namespace test
grammar Ext : Bse {   // Bse is not defined: GRM-002
    S = 'a' ;
}
```

### GRM-003

**The value of the option `#scanner` is not a scanner kind (warning).**
Hint: Use `#scanner: OnDemand` or `#scanner: Classic`.

The default scanner (`OnDemand`) is used. See [Options](../dsl/grammar.md#options).

### GRM-004

**The value of the option `#regexEngine` is not a regex engine kind (warning).**
Hint: Use `#regexEngine: PLATFORM` or `#regexEngine: AGL`.

The default engine (`PLATFORM`) is used. See [Options](../dsl/grammar.md#options).

### GRM-005

**A leaf rule has a choice whose alternatives can match texts of different lengths (warning).**
Hint: Put the alternatives that can match more text first, or write the choice as one pattern.

A leaf is matched by the scanner as one regular expression. For a choice whose alternatives are all literals, the
longest literal wins whatever the order. When an alternative is a pattern that can match texts of different lengths,
the alternatives are tried in order and the first that matches is taken, as in a regular expression:

```agl
leaf NUM = "[0-9]+" | "[0-9]+\.[0-9]+" ;   // GRM-005: in "1.5" NUM matches only '1'
leaf NUM = "[0-9]+\.[0-9]+" | "[0-9]+" ;   // NUM matches '1.5', and '1'
```

Alternatives of fixed length (e.g. literals) are tried longest first, but that gives the longest match only when the choice is the
whole leaf. When more of the leaf follows the choice, the first alternative that lets the rest match is taken, so the warning is given
then too:

```agl
leaf L = ('ab' | 'a') ('bcd' | 'c') ;   // GRM-005: on "abcd" L matches 'abc'
```

### GRM-006

**A leaf rule can match the empty text (warning).**
Hint: Make the leaf match non-empty text and make its use optional instead.

A scanner never gives an empty token, so the leaf only ever matches non-empty text, and the empty case never happens.

```agl
S = 'a' E 'b' ;
leaf E = 'x'? ;     // "ab" does not parse: GRM-006
```

Write `S = 'a' E? 'b' ; leaf E = 'x' ;` instead.

### GRM-007

**A pattern can match the empty text (warning).**
Hint: Make the pattern match non-empty text and make its use optional instead.

As [GRM-006](#grm-006), for a pattern used in a rule, e.g. `S = 'a' "[0-9]*" 'b' ;`; write `S = 'a' "[0-9]+"? 'b' ;`.

### GRM-008

**An item after a list can never match (warning).**
Hint: Change the list item so that it cannot match what the following item matches, or give the list a maximum.

Lists are greedy (see [Lists are greedy](../dsl/grammar.md#lists-are-greedy)): a list takes everything it can match.
When the list before an item matches everything the item can contain, the item can only ever be empty or never match.

```agl
S = v* oa ;       // oa never matches anything: GRM-008
oa = 'a'? ;
leaf v = "[a-z]" ;
```

### GRM-009

**Withdrawn: no longer raised.** It warned about a separated list with no maximum whose item and separator can both be
empty, e.g. `S = [A / C]* ; A = 'a'? ; C = ','? ;`. Such a list is fully supported: an empty item and an empty separator
next to each other occur only where the list's minimum needs them, so every sentence has finitely many trees, and
`[A / C]*` on the empty text has no items.

### GRM-010

**Withdrawn: no longer raised.** It warned about a list with no maximum whose item can be empty, e.g. `S = A* ; A = 'a'? ;`.
Such a list is fully supported: an item is empty only where the list's minimum needs it, so every sentence has finitely
many trees, and `A*` on the empty text has no items.

### GRM-011

**A rule derives itself through single-item steps without consuming input (warning).**
Hint: Break the cycle: change one of its rules so that it consumes input or is not a single item.

```agl
A = B | 'a' ;
B = A ;     // A -> B -> A: GRM-011
```

A sentence then has infinitely many trees (`A`, `A { B { A } }`, ...).

### GRM-012

**A rule can never match any text (warning).**
Hint: Add an alternative that does not need the rule itself, so that the recursion can end.

Every way to match the rule needs a rule that can never finish, e.g. `L = '(' L ')' ;` has no alternative that ends
the recursion. Write `L = '(' L ')' | 'x' ;`.

### GRM-013

**A rule is not used by any other rule of the grammar (warning).** No hint.

The rule is not the goal and no other rule refers to it. Remove it, or use it, or ignore the warning if it is meant
as a goal for some parses.

### GRM-014

**A rule is marked `override`, but no extended grammar has a rule with its name (error).**
Hint: Remove `override`, or check that the grammar extends the grammar that defines the rule.

See [Extending a grammar](../dsl/grammar.md#extending-a-grammar).

### GRM-015

**More than one rule has the same name (error).**
Hint: Rename one of the rules; to replace an inherited rule, mark it `override`.

Also raised when a grammar inherits rules with the same name from two grammars it extends; then choose one with
`override r == Base.r ;` (see [Extending a grammar](../dsl/grammar.md#extending-a-grammar)).

### GRM-016

**A list has a maximum of 0 (error).**
Hint: Give the list a maximum of 1 or more, or remove the list.

E.g. `S = 'b' 'a'0 ;`, where `'a'0` can only match the empty text.

### GRM-017

**A non-terminal names a rule that is not found (error).**
Hint: Check the spelling, or define the rule.

The rule is looked up in the grammar and the grammars it extends.

### GRM-018

**A pattern is not a valid regular expression (error).**
Hint: Patterns use the syntax of Kotlin regular expressions; escape characters such as `(` or `[` that are meant literally.

The message gives the reason found by the agl regex parser, the same on every platform. E.g. `leaf X = "a(b" ;` (unclosed group).

### GRM-019

**A terminal after `on` in a preference rule is not used in the grammar (error).**
Hint: Use a terminal that the competing alternatives contain.

See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-020

**A rule after `on` in a preference rule is not found, or is not a leaf rule (error).**
Hint: After `on` use terminals, or leaf rules of the grammar.

See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-021

**A preference rule names an alternative that is not found (error).**
Hint: Check the spelling of the alternative.

Each line of a preference rule starts with the name of a rule that is an alternative of the choice being decided.

### GRM-022

**A preference line has the wrong option indicator for the kind of its rule (error).**
Hint: A choice rule needs a choice number, a list rule needs ITEM or EMPTY, any other rule none.

E.g. for an alternative that is a separated list (`add = [E / '+']2+ ;`) write `add ITEM on '+' left`.
See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-023

**Two parse actions compete on the same lookahead (warning).**
Hint: If only one reading is wanted, add a preference rule or change the grammar.

Raised only when ambiguity analysis is switched on (semantic analysis option `OPTIONS_KEY_AMBIGUITY_ANALYSIS`).
The grammar is ambiguous at that point, or needs more lookahead; the parser still handles it, but a sentence may have
more than one tree. See [Choice](../dsl/grammar.md#choice) and [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-024

**The references of a leaf rule go round a cycle (error).**
Hint: Write the repetition as a list (e.g. 'a'+), or make the rule a normal (non-leaf) rule.

A leaf is one token, matched as one regular expression: every rule it references is inlined into it as text.
When a referenced rule leads back to the leaf, or to another rule already being inlined, inlining cannot finish.
In an extending grammar the cycle may be closed by an `override`; then the error is reported on that override.

```agl
leaf X = 'a' X? ;          // GRM-024: X -> X
leaf X = 'a' y ;           // GRM-024: X -> y -> X
y = X? 'b' ;
leaf X = 'a'+ ;            // a list instead of the recursion
```

See [References inside a leaf rule](../dsl/grammar.md#references-inside-a-leaf-rule).

### GRM-025

**A namespace defines two grammars of the same name (error).**
Hint: Rename one of them, or remove the duplicate.

E.g.

```
namespace test
grammar G { S = 'a' ; }
grammar G { S = 'b' ; }
```

The second `G` is reported. A grammar that extends `G` would not know which one it means.

### GRM-026

**A preference option names more than two rules in its spine (error).**
Hint: Name the alternative, and at most the one rule it is directly in (e.g. `infix <- prefix`).

A spine `infix <- prefix` applies the line to the alternative `prefix` only where it is directly inside `infix`.
A longer spine, such as `grp <- infix <- prefix`, is not supported.
See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-027

**An embedded rule leads back to the rule that embeds it without reading any text (error).**
Hint: Make the embedded rule read some text before it leads back, or refer to the rule without embedding it.

An embedded rule starts a parse of its grammar, with that grammar's own skip rules. When that parse can come back to
the embedding rule at the same position, the parse would embed again and again without end:

```agl
namespace example
grammar G {
    S = G::S 'x' | 'b' ;   // GRM-027: G::S -> G::S
}
grammar I { S = O::S | 'i' ; }   // GRM-027: I::S -> O::S -> I::S
grammar O { S = I::S 'o' | 'p' ; }
```

The embedded grammar's skip rules are part of its parse, so a skip rule of the embedded grammar can close the cycle too:

```agl
namespace example
grammar H { skip C = G::S ; X = 'x' ; }
grammar G { S = H::X | 'b' ; }   // GRM-027: G::S -> H::C -> G::S
```

The check covers every grammar reached by embedding. A cycle in an embedded grammar that is not in the same text is reported
at the embedding that reaches it.
Left recursion and other rule cycles without an embedding (`S = S 'x' | 'b' ;`) are fine.
See [Embedded grammars](../dsl/grammar.md#embedded-grammars).


### GRM-028

**Alternatives are appended to a rule that two extended grammars define differently (error).**
Hint: Choose one version with 'override R == B.R ;', or write the whole rule with 'override R = ... ;'.

`+=|` adds to the rule as the extended grammars have it; when they have different rules of that name it is not known which.

```
grammar A { S = R ; R = 'a' ; }
grammar B { S2 = R ; R = 'b' ; }
grammar C : A, B { override R +=| 'c' ; }   // GRM-028
grammar C : A, B { override R = 'a' | 'c' ; }
```

See [Extending a grammar](../dsl/grammar.md#extending-a-grammar).

### GRM-029

**A replacing override has other `skip` or `leaf` markers than the rule it replaces (warning).**
Hint: Write the markers of the replaced rule (e.g. 'override skip WS = ... ;') unless the change is meant.

A replace takes the markers as written. Leaving out `skip` makes a skip rule a normal rule, so it is no longer skipped
between the tokens of every other rule, and, if it is the first rule of the grammar, it becomes the default goal.

```
grammar A { skip WS = "\s+" ; S = 'a' 'b' ; }
grammar B : A { override WS = "[ \t]+" ; }        // GRM-029, WS is now a normal rule
grammar B : A { override skip WS = "[ \t]+" ; }
```

See [Extending a grammar](../dsl/grammar.md#extending-a-grammar).

### GRM-030

**`+=|` or `==` is written with a `skip` or `leaf` marker that the inherited rule does not have (error).**
Hint: Leave the marker out: '+=|' and '==' keep the markers of the inherited rule; to change them replace the rule with 'override R = ... ;'.

```
grammar A { S = 'a' R ; R = 'b' ; }
grammar B : A { override leaf R +=| 'c' ; }        // GRM-030
```

See [Extending a grammar](../dsl/grammar.md#extending-a-grammar).

### GRM-031

**A grammar has no rules and extends no grammar (error).**
Hint: Add rules, or extend a grammar.

A grammar with no rules of its own is allowed when it extends a grammar, e.g. `grammar B : A1, A2 { }`.

See [Extending a grammar](../dsl/grammar.md#extending-a-grammar).

### GRM-032

**A parse names no goal rule and the grammar has no default goal rule (error).**
Hint: Give the grammar a default goal with '#defaultGoalRule: R', or give a goal rule in the parse options.

The default goal rule is given by `#defaultGoalRule`, otherwise it is the first non-skip rule written in the grammar.
A grammar with no rules of its own takes the default goal of the grammar it extends, or of the grammars it extends when they
all have the same one. Otherwise there is none:

```
grammar A { S = 'a' ; }
grammar B { T = 'b' ; }
grammar C : A, B { }                      // parsing with C and no goal: GRM-032
grammar C : A, B { #defaultGoalRule: S }
```

See [Extending a grammar](../dsl/grammar.md#extending-a-grammar).

### GRM-033

**A leaf rule contains an embedded rule `G::r` (error).**
Hint: Make the rule a normal (non-leaf) rule, or write the embedded grammar's text as a pattern.

A leaf is one regular expression: the rules it references are inlined as text. An embedded rule is parsed with another grammar,
so it cannot be part of that regular expression.

```
grammar Inner { S = 'a' ; }
grammar Outer { S = X ; leaf X = 'x' Inner::S ; }   // GRM-033
grammar Outer { S = X ; X = 'x' Inner::S ; }
```

See [References inside a leaf rule](../dsl/grammar.md#references-inside-a-leaf-rule).

### GRM-034

**A grammar has two preference blocks for the same rule (error).**
Hint: Write the options in one preference block for the rule.

```
grammar G {
    E = v | add | div ; add = E '+' E ; div = E '/' E ; leaf v = "[a-z]+" ;
    preference E { add on '+' left }
    preference E { div on '/' left }   // GRM-034
}
```

See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-035

**A grammar inherits different preference blocks for one rule (error).**
Hint: Write a preference block for the rule in this grammar (an empty one, preference E { }, for none): it replaces the inherited ones.

Two bases each have their own preference block for the same rule, and the grammar that extends both has none, so it is not clear which applies.
The same block reached through two bases (from a common base) is no conflict.

```
grammar A { E = v | add ; add = E '+' E ; leaf v = "[a-z]+" ; preference E { add on '+' left } }
grammar B : A { preference E { add on '+' right } }
grammar C : A, B { }   // GRM-035: E has the block of A and the block of B
grammar C : A, B { preference E { add on '+' left } }
grammar C : A, B { preference E { } }   // no preference for E
grammar C : A, B { override E == B.E ; }   // E with B's block (or none, if B has no block for E)
```

A rule taken from one base with `override E == B.E` brings that base's preference block for it, unless the grammar has its own block.

See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-036

**The option `#defaultGoalRule` names a rule that the grammar does not have (error).**
Hint: Name a rule of the grammar (its own or inherited) in '#defaultGoalRule', or leave the option out.

```agl
grammar G {
    #defaultGoalRule: Unit     // GRM-036: there is no rule Unit
    unit = 'a' ;
}
```

See [Options](../dsl/grammar.md#options).

### GRM-037

**The default goal rule is a skip rule (error).**
Hint: Name a rule that is not a skip rule in '#defaultGoalRule'.

A skip rule can be skipped between any two tokens, so it cannot be what a whole text is. This also happens when an override makes the
inherited goal a skip rule.

```agl
grammar G {
    #defaultGoalRule: WS       // GRM-037
    skip leaf WS = "\s+" ;
    S = 'a' ;
}
```

See [Options](../dsl/grammar.md#options).

### GRM-038

**An inherited preference option with a spine of two rules ends in a rule that this grammar appends to (error).**
Hint: Write a preference block of this grammar for that rule, with the options you want after the append.

After an append to a rule that is not a choice, `R = R$base | ...`, an inherited option for `R` applies to the hidden rule `R$base`
(see [Extending a grammar](../dsl/grammar.md#extending-a-grammar)). An option whose spine has two rules, `X <- R`, would then have
to reach `R$base` inside `R` inside `X`, which a spine cannot say.

```agl
grammar Base {
    S = E ;
    E = v | add | X ;
    X = '(' add ')' ;
    add = E '+' E ;
    leaf v = "[a-z]+" ;
    preference E { X <- add on '+' left }
}
grammar Ext : Base {
    override add +=| E 'plus' E ;   // GRM-038
}
```

### GRM-039

**The appended alternatives are a choice of the other kind (error).**
Hint: Use the inherited choice kind, or put the other kind in a group: '+=| (c || d)'.

An append keeps the kind of the inherited choice (`|` or `||`; a rule that is not a choice becomes a `|` choice). Appended text whose
top level is the other kind cannot be added to it. In brackets it is one new alternative.

```agl
grammar A { S = R ; R = 'a' | 'b' ; }
grammar B : A {
    override R +=| 'c' || 'd' ;     // GRM-039
}
grammar C : A {
    override R +=| ('c' || 'd') ;   // one alternative: R = 'a' | 'b' | ('c' || 'd')
}
```

### GRM-040

**A pattern uses a construct that agl patterns do not have (error).**
Hint: Write the pattern without back references, lookbehind, atomic groups, possessive quantifiers or the flags d, u, U, c; for \p{..} use a general category (e.g. \p{L}) or a code-point range.

Patterns are written in the agl regex language: the syntax and meaning of Kotlin regular expressions (on the JVM) without
back references (`\1`, `\k<name>`), lookbehind (`(?<=...)`, `(?<!...)`; lookahead is allowed), atomic groups (`(?>...)`), possessive quantifiers (`a*+`), the flags `d`, `u`, `U` and `c`,
`\X`, `\N{...}`, `\b{g}`, characters above `\uFFFF` inside a character class, and `\p{..}` names other than the general categories
(`\p{L}`, `\p{Lu}`, `\p{IsL}`, `\p{gc=Lu}`, ...) and the POSIX classes (`\p{Lower}`, `\p{Alpha}`, `\p{Digit}`, ...).
It is an error for both regex engines (`#regexEngine: PLATFORM` and `AGL`), so that a grammar means the same with either.

```agl
leaf Twice = "(a)\1" ;        // GRM-040: back reference
leaf Greek = "\p{IsGreek}+" ; // GRM-040: script
leaf Twice = "aa" ;
```

### GRM-041

**A list has a minimum greater than its maximum (error).**
Hint: The minimum must not exceed the maximum: write e.g. 'X{2..3}'.

```agl
S = 'a'{3..2} ;           // GRM-041
S = [ 'a' / ',' ]{3..2} ; // GRM-041
S = 'a'{2..3} ;
```

### GRM-042

**A rule is named with other preference lines in another preference block (error).**
Hint: Name the rule with the same lines (the same operators after 'on') in every preference block that names it.

```agl
preference E {
    bin on '+' left
    bin on '^' right
}
preference T {
    bin on '+', '^' left   // GRM-042: E splits the operators of bin into two lines
}
```

If two blocks split the operators of a rule differently, a sentence such as `v+v^v` could lose all its trees.
See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-043

**A rule with a spine line has another line (error).**
Hint: Give the alternative of a spine line no other line, and the same parent everywhere (`A <- B` with `A <- C` is fine, `A <- B` with `D <- B`, or with `B` in the same block or on other operators, is not).

```agl
preference E {
    post <- neg on '-' left
    post on '!' left    // GRM-043: neg has a spine line, so no other line
    neg on '-' left
}
```

A spine line only switches pairs off where the parent is another rule. With a second line, the rank of a node could change
when the tree is rotated, and a sentence could lose all its trees.
The same line without its spine (the same alternative and operators, here `neg on '-' left`) may stand in another block; it is the
same line, so it gives no second rank.
See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-044

**A preference line has another associativity in another block (error).**
Hint: Give the line the same associativity in every preference block that names it.

See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-045

**The preference blocks order lines in a cycle (error).**
Hint: Order these lines the same way in every preference block that names them.

For example, one block has the line for `add` before the line for `mul`, and another block, at a rule that is also an operand of both, has them the other way round.
Each block compares the nodes at its own rule, but one order for all blocks is needed, or a sentence could lose all its trees.
Only pairs of lines whose nodes can be nested in each other count.
See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-046

**A preference line has no effect (warning).**
Hint: Remove the line, or put it in the block of a rule that the alternative can be an operand of.

A block `preference E` compares a node with the nodes at an operand `E` of it (or with an alternative that begins the same way,
as for a dangling `else`). A line whose alternative is never part of such a pair does nothing, for example every line of a block
for a terminal (`preference 'a' { ... }`), or a line for an alternative that cannot stand where an `E` is.
A line for an alternative of `E` that may read the same text as another alternative of `E` can decide between them ("later lines
win", for example `group` then `tuple` for `(a)`), so it gets no warning. Whether two alternatives may read the same text is judged
by their first characters, and the ranks of the lines are not compared, so a line can escape the warning although it changes
nothing (the `group` line here: without it `(a)` is still a tuple).
See [Preference rules](../dsl/grammar.md#preference-rules).

### GRM-047

**No node of the alternative can read the operators of a preference line (warning).**
Hint: Name operators that the alternative reads itself, or through a rule that contains no alternative named in a preference block.

A line ranks a node by the operators the node reads: its own terminals, and the terminals read by a child whose rule cannot
contain an alternative named in a preference block (an operator rule such as `OP = '+' | '*'`), when every terminal that child
read is a literal or an operator of a line of the alternative. An operand, such as `E` in `add = E '+' E`, never contributes its
operators. A line whose operators no node of its alternative can read in this way never ranks a node, so it does nothing.
See [Preference rules](../dsl/grammar.md#preference-rules).
