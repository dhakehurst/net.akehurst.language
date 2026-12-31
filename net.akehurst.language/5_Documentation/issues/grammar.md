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

**A leaf rule is a choice with an alternative that can match texts of different lengths (warning).**
Hint: Put the alternatives that can match more text first, or write the choice as one pattern.

A leaf is matched by the scanner as one regular expression. For a choice whose alternatives are all literals, the
longest literal wins whatever the order. When an alternative is a pattern that can match texts of different lengths,
the alternatives are tried in order and the first that matches is taken, as in a regular expression:

```agl
leaf NUM = "[0-9]+" | "[0-9]+\.[0-9]+" ;   // GRM-005: in "1.5" NUM matches only '1'
leaf NUM = "[0-9]+\.[0-9]+" | "[0-9]+" ;   // NUM matches '1.5', and '1'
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

The message gives the first line of the regex engine's own message. E.g. `leaf X = "a(b" ;` (unclosed group).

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
Hint: Give the alternative of a spine line no other line, and the same parent everywhere (`A <- B` with `A <- C` is fine, `A <- B` with `D <- B` or with `B` is not).

```agl
preference E {
    post <- neg on '-' left
    post on '!' left    // GRM-043: neg has a spine line, so no other line
    neg on '-' left
}
```

A spine line only switches pairs off where the parent is another rule. With a second line, the rank of a node could change
when the tree is rotated, and a sentence could lose all its trees.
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
See [Preference rules](../dsl/grammar.md#preference-rules).
