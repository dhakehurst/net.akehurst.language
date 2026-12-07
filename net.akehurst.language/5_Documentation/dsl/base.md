# Base: what all AGL DSL files share

Every AGL DSL (grammar, types, asm-transform, references, style, format, completion, expressions, m2m-transform)
extends the same base syntax.

```agl
// a single line comment
/* a multi-line
   comment */
#option-for-the-whole-file
namespace example.shapes
  import example.common
  ... definitions ...
```

| Syntax | Meaning |
|---|---|
| `namespace a.b.c` | starts a namespace; the definitions that follow belong to it. A file can have several. |
| `import a.b` | definitions of namespace `a.b` can be used by their simple name |
| `#name` or `#name: value` | an option, at the start of the file, of a namespace, or of a definition (for example a grammar) |
| `//`, `/* */` | comments |

Names are letters, digits and `_`, starting with a letter or `_` (no `-`, so that in expressions `a-1` is `a - 1`, EP48). Qualified names use `.`.
Option names may also contain `-`, e.g. `#override-default-transform`.
Option values are names, `true`/`false`, numbers, or `'strings'`
(in the DSLs built on [expressions](expressions.md) numbers are unsigned, as in expressions).

Base also defines number leaves that a grammar extending Base can use (EP47):

| Leaf | Pattern | Meaning |
|---|---|---|
| `INTEGER` | `[-]?[0-9]+` | integer, optionally negative |
| `REAL` | `[-]?[0-9]+[.][0-9]+` | real, optionally negative |
| `NATURAL` | `[0-9]+` | unsigned integer (0, 1, 2, ...) |
| `NATURAL_GT_ZERO` | `[1-9][0-9]*` | unsigned integer greater than zero |
| `UNSIGNED_REAL` | `[0-9]+[.][0-9]+` | unsigned real |

The unsigned leaves are for languages where the sign is an operator, as in expressions (`-3` is `-` applied to `3`).
The grammar DSL uses `NATURAL` and `NATURAL_GT_ZERO` for multiplicities (`a{2..5}`) and preference choice numbers.

The options of each DSL are listed on its page, for example [grammar options](grammar.md#options).
