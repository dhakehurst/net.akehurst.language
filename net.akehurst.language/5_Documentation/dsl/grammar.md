# Grammar

A grammar defines the syntax of a language. AGL reads it at runtime; there is no code generation step.
The parser accepts any context-free grammar, including left recursion and ambiguity.

Pass it to `Agl.processorFromStringSimple(GrammarString(...))`, see [Getting started](../GETTING_STARTED.md).
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_Grammar.kt`.
The file layout (namespace, import, options, comments) is described in [base](base.md).
The errors and warnings reported for a grammar, with their codes and remedies, are explained in [Grammar issue codes](../issues/grammar.md).
The issues reported when a sentence is parsed are explained in [Parser issue codes](../issues/parser.md).

## Minimal example

```agl
namespace example
grammar Hello {
    skip leaf WS = "\s+" ;
    greeting = 'hello' NAME ;
    leaf NAME = "[a-z]+" ;
}
```

A namespace can hold several grammars. The last one is the target grammar, used by the processor.
The first non-skip rule of the target grammar is the default goal rule (the rule a sentence must match).

## Rules

A rule is `name = right-hand-side ;`.

| Syntax | Meaning |
|---|---|
| `'if'` | literal text |
| `"[a-z]+"` | regular expression (Kotlin `Regex` syntax) |
| `a b c` | concatenation: `a` then `b` then `c` |
| `a \| b` | choice, see below |
| `a \|\| b` | ambiguous choice: keep every alternative that matches |
| `( a b )` | group |
| `a?` | optional |
| `a*`, `a+` | list: zero or more, one or more |
| `a2+`, `a2..5`, `a{2..5}` | list with a minimum, or a minimum and maximum |
| `[ a / ',' ]*` | separated list: `a` items with `,` between them (any multiplicity) |
| `Other::rule` | embedded rule from grammar `Other`, see below |
| `r = ;` | empty rule (matches nothing) |
| `// ...`, `/* ... */` | comments |

## Lists are greedy

When the input can be split in more than one way between the items of a concatenation, an earlier item takes as much as it can.
A list takes everything it can match, even when that leaves a following optional empty:

```agl
S = 'b' vs oa ;
vs = v+ ;
oa = 'a'? ;
leaf v = "[a-z]" ;
```

`baa` parses as `S { 'b' vs { v : 'a' v : 'a' } oa { <EMPTY> } }`.
The choice does not depend on the order in which the parser finds the alternatives.

Possible future enhancement: a syntax for a non-greedy list.

When the same text can be split into the items of one list in more than one way, the split with more items wins,
so lists stay flat. With `E = P | I ; I = [E / '+']2+ ;`, `a + b + c` parses as one `I` with three `E` items,
not as an `I` nested inside another `I`. In the same way, with `F = M+ ; M = R | R? 'o' | 'o' ;`, `R o` gives two `M` items.

## skip and leaf

- `skip` rules (typically white space and comments) may appear between any two tokens.
  They are in the parse tree but not in the ASM.
- `leaf` rules are tokens: their matched text is the value, and their inside is not in the parse tree.
  Use `leaf` for names, numbers and other terminals.

When a skip rule exists, it is required between two tokens when the second token would otherwise
run into the first. With `skip leaf WS = "\s+"`, `S = 'if' ID` does not match `ifx`, but does match `if x`.
The option `#skipRequiredBetweenTokens: false` turns this off.

### References inside a leaf rule

A `leaf` rule may reference other rules, leaf or not. A leaf is one token (one regular expression),
so each referenced rule is inlined into it as text:

- no skip rule may appear inside the leaf, between the parts of a referenced rule or anywhere else;
- the referenced rule has no node in the parse tree, the leaf is one node whose value is the whole matched text.

The same rule referenced from a normal rule keeps its own node, and skip may appear between its tokens:

```agl
skip leaf WS = "\s+" ;
S = X | T ;
T = '(' r 'c' ')' ;
leaf X = r 'c' ;
r = 'a' 'b' ;
```

`abc` parses as `S { X : 'abc' }`, but `a b c` does not parse, because `X` allows no white space inside it.
`( a b c )` parses as `S { T { '(' r { 'a' 'b' } 'c' ')' } }` (with the `WS` nodes), because `r` is used from the normal rule `T`.

In an extending grammar, a leaf uses the overriding version of a rule it references, as a normal rule does
(see [Extending a grammar](#extending-a-grammar)).

Because the rules are inlined, the references of a leaf cannot go round a cycle: `leaf X = 'a' X? ;`, or
`leaf X = 'a' y ; y = X? 'b' ;`, is an error ([GRM-024](../issues/grammar.md#grm-024)). Write the repetition as a list (e.g. `leaf X = 'a'+ ;`), or make the rule
a normal rule, if a tree with nested nodes is what is wanted.

## Choice

`a | b` takes the longest match. When the alternatives match the same text, the last one wins:

```agl
S = a | b ;
a = 'x' ;
b = 'x' ;
```

`x` parses as `S { b { 'x' } }`. With `a || b` the parse tree keeps both: `S|0 { a { 'x' } }` and `S|1 { b { 'x' } }`.

Before that rule, a tree that reads a keyword wins over one that reads the same text another way.
A keyword is a literal, or a `leaf` that matches a finite set of texts (e.g. `leaf BOOL = 'true' | 'false'`),
where it is the longest token at that place in the text and no token that starts one character before runs across its start
(so the `.` in `0.0` and the `int` in `xint` are not keywords). Keywords need no declaration.

```agl
T = user | builtIn ;
builtIn = 'int' | 'real' ;
user = NAME ;
leaf NAME = "[a-z]+" ;
```

`int` parses as `T { builtIn { 'int' } }` whatever the order of the options, and `intx` as `T { user { NAME : 'intx' } }`.
Where the trees differ in several places, the keyword that starts first decides (a longer one first when two start at the same place).

## Preference rules

A preference rule chooses between trees of the same text, for example for operator precedence.
It never makes a sentence fail: a tree is left out only when a preferred tree of the same text exists.
It is decided on finished parts of the tree, never on the next token.
Later lines bind tighter, so here `/` binds tighter than `+`:

```agl
E = v | add | div ;
add = E '+' E ;
div = E '/' E ;
leaf v = "[a-z]+" ;

preference E {
    add on '+' left
    div on '/' left
}
```

`a+b/c` parses as `add(a, div(b, c))`, `a/b+c` as `add(div(a, b), c)` and `a+b+c` as `add(add(a, b), c)`.
Each line is `<alternative> on <terminals> left|right` (associativity).

The block `preference E` compares nodes where an `E` is an operand. An operand is a part of an alternative whose rule matches
infinitely many texts, such as each `E` in `add = E '+' E`; a terminal, or a rule such as `OP = '+' | '-'`, is not.
A node of an earlier line is not taken as the first or last operand of a node of a later line.
For two nodes of the same line, `left` nests them on the left (`(a+b)+c`) and `right` on the right (`a^(b^c)` for a line `pow on '^' right`).

The terminals after `on` matter only where several lines name the same alternative: a node takes the line of the operator it read
(the earliest of those lines, if it read operators of several).

For an alternative that is a list (`add = [E / '+']2+`), write `add ITEM on '+' left`. The list stays flat: `a+b+c` is one `add`
with three items, and a node of an earlier line is not taken as its first or last item (for a list with a minimum of at most 2, not as any item).

A dangling `else` needs both alternatives, the shorter one first:

```agl
preference S {
    ifThen on 'then' right
    ifThenElse on 'else' right
}
```

`if a then if b then c else d` then gives the `else` to the inner `if`.

Where two alternatives named in the block read the same text and neither is inside the other, the later line wins
(for `(a)` with `group` before `tuple`, the tree is the `tuple`). Alternatives with no line come after them, in the order of the choice.

A line `infix <- prefix` (a spine) applies only to a `prefix` node that is directly in an `infix` node.
An alternative with a spine line may have no other line, not even for other operators, and has the same parent wherever it is named:
`A <- B` with `A <- C` is fine, but `A <- B` with `D <- B`, or with a line `B`, is an error (GRM-043). A spine of more than two rules is an error (GRM-026).

Several blocks (for different rules) may name the same alternative. It must then have the same lines, with the same terminals after `on`,
in every block (GRM-042), each line with the same associativity (GRM-044), and the blocks must not order two lines in opposite ways (GRM-045).
A line that never compares two nodes has no effect and gets a warning (GRM-046), for example a block for a terminal,
or a line whose alternative cannot be an operand of the block's rule.

TODO: a syntax for a preference that is decided by the next token; postponed after release.

## Embedded grammars

`Other::rule` uses a rule from another grammar, with that grammar's own skip rules:

```agl
namespace example
grammar Numbers {
    skip leaf WS = "\s+" ;
    list = [NUM / ',']+ ;
    leaf NUM = "[0-9]+" ;
}
grammar Doc {
    skip leaf WS = "\s+" ;
    doc = 'nums' Numbers::list ';' ;
}
```

An embedded rule, or a skip rule of the embedded grammar, must not lead back to the rule that embeds it without reading any
text: that is an error ([GRM-027](../issues/grammar.md#grm-027)). Left recursion and other rule cycles are fine.

## Extending a grammar

`grammar Ext : Base` inherits all rules of `Base` (several bases are allowed: `: A, B`).

| Syntax | Meaning |
|---|---|
| `override item = 'b' ;` | replace the inherited rule |
| `override item +=\| 'b' ;` | add an alternative to the inherited rule |
| `override item == Y.item ;` | the rule is inherited via two bases (a diamond): use the one from base `Y` |

A non-terminal refers to its rule by name, and the name is looked up in the grammar being built, not in the grammar
where the non-terminal is written (late binding, like a virtual method). So in `Ext` above, the `item` used by a rule
inherited from `Base` is `Ext`'s overriding `item`, while building `Base` itself gives `Base`'s `item`.
For the same reason, `NonTerminal.ruleReference` in the grammar model is a plain `GrammarRuleName`, not a `ref`: it has no
single target (TP19). It is the one by-name reference in agl's models that is not a `ref`;
`NonTerminal.referencedRule(grammar)` gives the rule for a given grammar being built.

For the generated types, a rule inherited from `Base` that uses (directly or through other rules) a rule overridden in `Ext`
gets its own type in `Ext`'s namespace. The type of a replacing override (`override item = ...`) is a subtype of the
type of `Base`'s `item` only if it is compatible with it: it has every property of that type, with a conforming type
(the same type for a `var`, see [Redefined properties](types.md#redefined-properties)). Otherwise it is not a subtype,
so it never inherits a property that its objects never get.

The default goal rule is the first rule written in the target grammar, so after an override it is often
necessary to set it with `#defaultGoalRule`:

```agl
grammar Ext : Base {
    #defaultGoalRule: S
    override item +=| 'b' ;
}
```

## Options

Options are written `#name: value` at the start of a grammar.

| Option | Meaning |
|---|---|
| `#defaultGoalRule: S` | the goal rule when none is given (default: first non-skip rule) |
| `#skipRequiredBetweenTokens: false` | skips are always optional (default `true`, see above) |
| `#scanner: Classic` | scanner kind: `OnDemand` (default, scans while parsing) or `Classic` (scans the whole text first) |
| `#regexEngine: AGL` | regex engine for patterns: `PLATFORM` (default) or `AGL` |

A different goal can be given for one parse: `processor.parse(text, Agl.parseOptions { goalRuleName("one") })`.
