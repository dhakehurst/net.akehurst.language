# Parser issue codes (PRS)

Issues found when a sentence is parsed. The code and hint of each are defined in `ParserIssues`
(`agl-parser/src/commonMain/kotlin/parsermessages/ParserIssues.kt`). See [Issue codes](README.md).
The examples are checked by `test_Doc_ParserIssues`. Most use this grammar:

```agl
namespace example
grammar Decls {
    skip leaf WS = "\s+" ;
    unit = decl* ;
    decl = 'def' ID ';' ;
    leaf ID = "[a-z]+" ;
}
```

The parse options used are set with `Agl.parseOptions { ... }` and passed to `processor.parse(sentence, options)`.

### PRS-001

**The sentence does not match the grammar (error).**
Hint: none in general; with error recovery, the repair found, e.g. `Possible fix: insert ';'`.

```
def a def b;
```

The message names the rules that were being matched and shows the text around the failure, `^` marking the position:
`Failed to match {decl} at: def a ^def b;`. The issue's data is the set of terminals that could come next.

With error recovery on (`errorRecoveryMaxRepairs(10)`), the parser repairs the input (inserts, removes or replaces one token)
to find further errors, and the repair is given as the hint of each error, here `Possible fix: insert ';'`.
The repair is only one way to make the sentence match; it is not always what was meant.

#### A token that can start a longer one

A token that can be read as the start of a longer token (`!` as the start of `!=`) is taken on its own only when skip (such as a
space) follows it. Together with a preference rule this can make a text fail: the preference refuses one reading and the glued
token rules out the other. This is the only way a preference rule can make a sentence fail. The error then has the hint
`Add a space after '!' (line 1, column 4): ...`, and the text with the space is accepted.

```agl
namespace example
grammar Glue {
    skip leaf WS = "\s+" ;
    S = E '=' v ;
    E = v | neg | post | cmp ;
    neg = '-' E ;
    post = E '!' ;
    cmp = '-' E '!=' v ;
    leaf v = "[a-z]+" ;
    preference E {
        neg on '-' left
        post on '!' left
    }
}
```

`-v!=v` fails: the preference refuses `(-v)!` (a `neg` is not the operand of a later line's `post`), and `-(v!)` needs `!` on its
own, although `!=` starts there. `-v! =v` is `-(v!) = v`. Without the preference block, `-v!=v` is `(-v)! = v`.

### PRS-002

**Error recovery stopped after the maximum number of repairs (error).**
Hint: Correct the errors reported so far, then parse again.

```
x x x x x
```

parsed with `errorRecoveryMaxRepairs(2)`. Errors after the point where recovery stopped are not reported.
Raise the maximum (`errorRecoveryMaxRepairs`) to see more of them.

### PRS-003

**The goal rule given in the parse options is not a rule of the grammar (error).**
Hint: Check the goal rule name given in the parse options.

```
def a;
```

parsed with `goalRuleName("units")`: the grammar has `unit`, not `units`. Nothing is parsed.

### PRS-004

**The parser stopped, because it made too many steps without reading more of the sentence (error).**
No hint.

There is no example: a parse is not expected to do this, it is a guard against the parser running for ever.
If it is reported, the grammar and the sentence show a fault in the parser.

### PRS-005

**The parse was stopped on request (error).**
No hint.

```
def a;
```

parsed with `interrupt(i)`, where `i` is a `ParseInterruptDefault` on which `interrupt("stopped by the user")` has been called.
The message gives the reason passed to `interrupt`. An interrupted parse gives no tree.

### PRS-006

**More than one parse action is possible at a position (warning).**
Hint: If only one reading is wanted, add a preference rule or change the grammar.

```agl
namespace example
grammar Ambiguous {
    S = A | B ;
    A = 'a' 'x'* ;
    B = 'a' 'y'* ;
}
```

parsing `a` with `reportGrammarAmbiguities(true)`. This warning is only given when that option is on.
It says where the grammar lets the parser go more than one way; the parse still chooses one tree
(see [Choice](../dsl/grammar.md#choice)). [Preference rules](../dsl/grammar.md#preference-rules) choose between
alternatives that overlap.

### PRS-007

**Streaming holds back text, because more than one parse of it is still possible (warning).**
Hint: A preference rule or a priority choice in the grammar lets the parser decide sooner.

```agl
namespace example
grammar Lookahead {
    S = A 'x' | B 'y' ;
    A = 'a'* ;
    B = 'a'* ;
}
```

parsing `aaaaaaaaaaaaaaaaaaaay` with a `streamListener` and `streamLagWarningLimit(5)`. When streaming, a node is sent to the
listener only once it can no longer change. Here the `a`s can be part of `A` or of `B` until the last character is read,
so nothing can be sent before it. The warning is given once, when the text not yet sent is longer than `streamLagWarningLimit`,
and names the rules still competing.

### PRS-008

**Streaming stopped, because part of the sentence can be parsed in more than one way (error).**
Hint: Add a preference rule or a priority choice to the grammar to remove the ambiguity.

```agl
namespace example
grammar Ambiguous {
    S = S S || 'a' ;
}
```

parsing `aaa` with a `streamListener`. `aaa` has two trees, `(aa)a` and `a(aa)`. A normal parse keeps both, but a stream
can send only one, so streaming stops at the ambiguity and the listener's `failed` is called.
