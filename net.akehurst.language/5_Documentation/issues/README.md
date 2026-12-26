# Issue codes

Every sort of issue (error, warning or information) that agl reports about user input has a stable code,
e.g. `GRM-015`, and, when the remedy is known, a short hint. Both are fields of the issue (`LanguageIssue.code`,
`LanguageIssue.hint`), separate from its message.

Each code is explained in the file for its prefix, in the section named after the code, so the code is also the
anchor of the section: `GRM-015` is [grammar.md#grm-015](grammar.md#grm-015). A section says what the issue
means, gives an example, and repeats the hint with the reasons behind it.

The code and hint of each sort of issue are defined together in one Kotlin object per prefix (e.g. `AglGrammarIssues`);
when a hint changes, change its section here too. A number is never reused; a code that is no longer raised stays,
marked withdrawn.

| Prefix | Issues of | File |
|--------|-----------|------|
| AGL | agl itself: loading languages from folders, building and running processors, syntax analysis common to all DSLs | [agl.md](agl.md) |
| ATR | asm-transform definitions, and running an asm-transform in syntax analysis | [asm-transform.md](asm-transform.md) |
| CMP | completion definitions | [completion.md](completion.md) |
| EXP | expressions, in every DSL that uses them | [expressions.md](expressions.md) |
| FMT | format definitions, and formatting | [format.md](format.md) |
| GRM | grammars | [grammar.md](grammar.md) |
| M2M | m2m transform definitions, and running a transform | [m2m-transform.md](m2m-transform.md) |
| MTT | m2m transform tests | [m2m-transform-test.md](m2m-transform-test.md) |
| PRS | parsing a sentence | [parser.md](parser.md) |
| REF | references definitions, and scoping and resolving references | [references.md](references.md) |
| STY | style definitions | [style.md](style.md) |
| TYP | types definitions | [types.md](types.md) |
