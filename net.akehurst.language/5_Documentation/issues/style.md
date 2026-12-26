# Style issue codes (STY)

Issues found in a style definition (see [the style DSL](../dsl/style.md)).
The code and hint of each are defined in `AglStyleIssues`
(`agl-processor/src/commonMain/kotlin/style/processor/AglStyleIssues.kt`). See [Issue codes](README.md).
The examples are style definitions for the [Shapes language](../GETTING_STARTED.md#the-example-language), and are
checked by `test_Doc_StyleIssues`. The issues about the grammar or the types (STY-003 and STY-007 to STY-010) are only
found when the style definition is checked against its language.

### STY-001

**A namespace defines two style sets of the same name (error).**
Hint: Rename one of them, or merge them.

```agl
namespace example
styles Shapes { NAME { foreground: blue; } }
styles Shapes { NUMBER { foreground: red; } }
```

The first style set is kept, the second is not used.

### STY-002

**A style is declared more than once in one rule (warning).**
Hint: Keep only one declaration of the style in the rule.

```agl
namespace example
styles Shapes {
    NAME {
        foreground: blue;
        foreground: red;
    }
}
```

As in CSS, the last value is used, so `NAME` is red.

### STY-003

**A style set is named after no grammar of the language (warning).**
Hint: Give the style set the namespace and name of the grammar it styles.

```agl
namespace example
styles Shape { NAME { foreground: blue; } }
```

A style set is used for the grammar with the same qualified name, here `example.Shapes`, so the rules of
`example.Shape` are not used. No warning is given for a style set that another style set extends (a base set).

### STY-004

**A style set extends itself (error).**
Hint: Remove one of the 'extends' that make the cycle.

```agl
namespace example
styles Base : Shapes { }
styles Shapes : Base { NAME { foreground: blue; } }
```

The `extends` that closes the cycle is left unresolved.

### STY-005

**The style set that a style set extends is not found (error).**
Hint: Check the spelling, or import the namespace of the style set.

```agl
namespace example
styles Shapes : Bse { NAME { foreground: blue; } }
```

A simple name is found in the namespace of the style set, then in the namespaces imported with `import`, in order,
in the same style definition or in the context (the style sets of other languages).

### STY-006

**The pattern of a meta rule is not a valid regular expression (error).**
Hint: Correct the regular expression (Kotlin Regex syntax).

```agl
namespace example
styles Shapes { $$ "'[a-z" { foreground: blue; } }
```

### STY-007

**The pattern of a meta rule matches no terminal (warning).**
Hint: The pattern is matched against each terminal as written in the grammar, quotes included.

```agl
namespace example
styles Shapes { $$ "'[0-9]+'" { foreground: blue; } }
```

The Shapes grammar has no literal made of digits. A literal is matched with its quotes (`'circle'`), and a
leaf rule by its name (`NAME`), so `$$ "'[a-z]+'"` matches the keywords and `$$ "[a-z]+"` matches
the leaf rules `source` and `target`.

### STY-008

**The type of a semantic selector is not found (error).**
Hint: Check the spelling, or add the namespace of the type with 'import-types'.

```agl
namespace example
styles Shapes { type Circl { foreground: blue; } }
```

See [Semantic selectors](../dsl/style.md#semantic-selectors) for where a type name is looked for.

### STY-009

**A literal or pattern selector is not a terminal of the grammar (error).**
Hint: Write the literal or pattern exactly as in the grammar.

```agl
namespace example
styles Shapes { 'triangle' { foreground: blue; } }
```

### STY-010

**A rule selector names no rule of the grammar (error).**
Hint: Check the spelling of the rule name.

```agl
namespace example
styles Shapes { NAMES { foreground: blue; } }
```
