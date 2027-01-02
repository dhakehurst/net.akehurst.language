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
The first non-skip rule of the target grammar that is not an override is the default goal rule (the rule a sentence must match).

## Rules

A rule is `name = right-hand-side ;`.

| Syntax | Meaning |
|---|---|
| `'if'` | literal text |
| `"[a-z]+"` | regular expression (Kotlin `Regex` syntax, without back references and a few other constructs, see [GRM-040](../issues/grammar.md#grm-040)) |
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

A rule that is used only inside leaves (directly, or through other such rules) is only text: it is not a rule of the parser
(so it cannot be a goal) and has no generated type, but it is still checked like every rule. In
`S = L ; leaf L = D '.' D ; D = "[0-9]+" ;` the rule `D` is only text; with `S = L D ;` instead it is also a rule of its own.

In an extending grammar, a leaf uses the overriding version of a rule it references, as a normal rule does
(see [Extending a grammar](#extending-a-grammar)).

Because the rules are inlined, the references of a leaf cannot go round a cycle: `leaf X = 'a' X? ;`, or
`leaf X = 'a' y ; y = X? 'b' ;`, is an error ([GRM-024](../issues/grammar.md#grm-024)). Write the repetition as a list (e.g. `leaf X = 'a'+ ;`), or make the rule
a normal rule, if a tree with nested nodes is what is wanted.

The leaf is built from the parts as regular expressions, not as text: each part is read as a regular expression on its own and
put into the leaf as one group, so it does not change the meaning of the parts next to it. A part's inline flags, e.g. `(?i)`,
apply to that part only, a quoted `\Q...\E` ends with the part, and a comment of `(?x)` does not swallow what follows:
`leaf A = B 'z' ; B = "\Qa.b" ;` matches `a.bz`, and `leaf C = D 'z' ; D = "(?x)a # note" ;` matches `az`.
Inside the leaf the parts match together, as the regular expression of the whole leaf: `leaf L = A 'x' ; A = "a|ab" ;` matches `abx`,
although `A` alone would take `a`. A separated list inside a leaf, `[X / ',']*`, matches as the list would;
an empty rule inlined into a leaf matches nothing; an embedded rule `G::r` cannot be inlined ([GRM-033](../issues/grammar.md#grm-033)).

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
Each line is `<alternative> on <terminals> left|right|none` (associativity).

The block `preference E` compares nodes where an `E` is an operand, such as each `E` in `add = E '+' E`.
An operand is a part of an alternative that is a rule; a part such as `OP = '+' | '-'` is a rule too, but no node named in a
block can stand there, so it is never compared.
A node of an earlier line is not taken as the first or last operand of a node of a later line.
For two nodes of the same line, `left` nests them on the left (`(a+b)+c`) and `right` on the right (`a^(b^c)` for a line `pow on '^' right`).
`none` prefers neither: for a line `less on '<' none`, both trees of `a<b<c` stay, and the tree order of the grammar chooses one
(a preference never makes a sentence fail; a later phase, such as a semantic analyser, can report such a chain).

The terminals after `on` matter only where several lines name the same alternative: a node takes the line of the operator it read
(the earliest of those lines, if it read operators of several). A node reads its own terminals, and the terminals read by a part
whose rule cannot contain an alternative named in a preference block (such as `OP = '+' | '*'`), provided each of those is a
literal or an operator of a line of the alternative: `OP = '+' | '*' | NAME` counts `+` and `*`, but nothing when it read a `NAME`.
An operand never contributes its terminals. A line whose operators no node of its alternative can read gets a warning (GRM-047).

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
A line that never compares two nodes, and does not make an alternative win by "later lines win", has no effect and gets a warning (GRM-046),
for example a block for a terminal, or a line whose alternative cannot be an operand of the block's rule and cannot read the same text as another alternative.

A grammar inherits the preference blocks of the grammars it extends. A preference block of its own for a rule replaces the inherited one for that rule
(write the whole block again, with the options it should keep); an empty block, `preference E { }`, removes the inherited block and
gives no preference for that rule (also a way to choose between two different inherited blocks). Two preference blocks for one rule in one grammar are an error (GRM-034), and so are two
different inherited blocks for one rule when the grammar has no block of its own for it (GRM-035). An inherited block is checked again where an
`override` changes a rule it names.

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

`+=|` appends to the rule as the extended grammars have it, so in `C : B : A` an append in `C` adds to `B`'s replacement of
the rule, not to `A`'s original. The alternatives are added to the inherited choice, which keeps its kind
(`R = X || Y` with `+=| Z` gives `R = X || Y || Z`); appended text whose top level is the other kind is an error (GRM-039),
write it in brackets to make it one alternative, `+=| (Z | W)`. A rule that is not a choice becomes one alternative, which still is the
inherited rule: it keeps the inherited rule's type and value, and the names in it refer to the rules of the extending grammar.
In parse trees it is the node `R$base` (a name users cannot write). For a leaf the inherited text is added as it is, and the
rule stays one leaf.

```agl
grammar A { S = R ; R = 'a' ID ; leaf ID = "[a-z]+" ; }
grammar B : A { override R +=| C ; C = 'c' ; }   // R = R$base | C, with R$base = 'a' ID
```

`R$base` belongs to this `R`: it goes when a later grammar replaces `R` (an append after that wraps the replacing body),
it comes with `R` in `override R == B.R ;`, and it never conflicts with the `R$base` of another grammar. A preference option
written for `R` before the append (in a block the appending grammar inherits) applies to `R$base`, so the inherited
precedence still holds; in a block of the appending grammar (or below) `R` is a choice, with `R$base` as alternative 0,
and the appended alternatives need options of their own. An inherited option whose spine has two rules and ends in such an `R`
(`X <- R`) cannot reach `R$base`: write an own block for the rule instead (GRM-038).

The type of an append: the new alternatives whose types are data types of the extending grammar and have every property of the
inherited rule's data type (with the same types) become its subtypes, and when every alternative is then of the inherited type, the
rule keeps that type, and the rules that use it keep theirs. Otherwise the rule's type is the union of its alternatives (above:
`A.R | B.C`, because `C` has no `id`), and the rules that use it get types of their own in the extending grammar, as for a replaced rule.

When two extended grammars define the rule differently, `+=|` cannot know which one to add to (GRM-028): first choose one with
`override R == A.R ;`, or write the whole rule with `override R = ... ;`.
`override R == B.R ;` is the rule `R` of `B` itself (B may be any grammar extended directly or indirectly), so two grammars that both
choose `B.R`, or a grammar that chooses `B.R` and `B` itself, can be extended together without a conflict.

The markers `skip` and `leaf` of an override: `override R = ...` (replace) has the markers as written, and a warning (GRM-029)
says when they differ from those of the replaced rule, because that changes every rule that uses it; e.g. a skip rule
replaced without `skip` becomes a normal rule. Write `override skip WS = ... ;` to keep it a skip rule.
`+=|` and `==` keep the markers of the rule they take; writing a marker that rule does not have is an error (GRM-030).

A grammar that extends another may have no rules of its own: `grammar B : A1, A2 { }` is the union of `A1` and `A2`.
A grammar with no rules and no extended grammar is an error (GRM-031).

A non-terminal refers to its rule by name, and the name is looked up in the grammar being built, not in the grammar
where the non-terminal is written (late binding, like a virtual method). So in `Ext` above, the `item` used by a rule
inherited from `Base` is `Ext`'s overriding `item`, while building `Base` itself gives `Base`'s `item`.
For the same reason, `NonTerminal.ruleReference` in the grammar model is a plain `GrammarRuleName`, not a `ref`: it has no
single target (TP19). It is the one by-name reference in agl's models that is not a `ref`;
`NonTerminal.referencedRule(grammar)` gives the rule for a given grammar being built.

For the generated types, a rule inherited from `Base` that uses (directly or through other rules) a rule overridden in `Ext`
gets its own type in `Ext`'s namespace, unless that override is an append that keeps the inherited type (see above). The type of a replacing override (`override item = ...`) is a subtype of the
type of `Base`'s `item` only if it is compatible with it: it has every property of that type, with a conforming type
(the same type for a `var`, see [Redefined properties](types.md#redefined-properties)). Otherwise it is not a subtype,
so it never inherits a property that its objects never get.

The default goal rule is the rule named by `#defaultGoalRule`, otherwise the first non-skip rule written in the target grammar
that is not an override (an inherited rule does not count either). A grammar whose own rules are all overrides (or skip rules), or
that has no rules of its own, has the default goal of the grammars it extends when those that have one agree on the rule name.
An extended grammar with no default goal does not count; one whose own extended grammars disagree counts as a disagreement; a goal
an extended grammar has from its own `#defaultGoalRule` is inherited (the option itself is not). When they disagree, give the goal
with `#defaultGoalRule`, or give a goal to each parse. The goal taken from the extended grammars is a
rule name, so after `override S = ... ;` the goal `S` is the overriding rule:

```agl
grammar Base { S = item ; item = 'a' ; }
grammar Ext : Base {
    override item +=| 'b' ;      // the default goal is still S (Ext's S uses Ext's item)
}
```

## Options

Options are written `#name: value` at the start of a grammar. They are not inherited: an extending grammar has only its own options.

| Option | Meaning |
|---|---|
| `#defaultGoalRule: S` | the goal rule when none is given (default: first non-skip rule written in the grammar that is not an override, see [Extending a grammar](#extending-a-grammar)); it must be a rule of the grammar ([GRM-036](../issues/grammar.md#grm-036)) and not a skip rule ([GRM-037](../issues/grammar.md#grm-037)) |
| `#skipRequiredBetweenTokens: false` | skips are always optional (default `true`, see above) |
| `#scanner: Classic` | scanner kind: `OnDemand` (default, scans while parsing) or `Classic` (scans the whole text first) |
| `#regexEngine: AGL` | regex engine for patterns: `PLATFORM` (default) or `AGL` |

A different goal can be given for one parse: `processor.parse(text, Agl.parseOptions { goalRuleName("one") })`.
