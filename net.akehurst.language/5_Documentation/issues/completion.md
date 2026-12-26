# Completion issue codes (CMP)

Issues found in a completion definition (see [the completion DSL](../dsl/completion.md)).
The code and hint of each are defined in `AglCompletionIssues`
(`agl-processor/src/commonMain/kotlin/completion/processor/AglCompletionIssues.kt`). See [Issue codes](README.md).
The examples are rules of a completion definition for the [Shapes language](../GETTING_STARTED.md#the-example-language)
(`namespace example completion Shapes { ... }`), and are checked by `test_Doc_CompletionIssues`.

An issue found in a value expression (e.g. a name the expression cannot type) is reported as
`Completion rule for R: ...` and keeps the code and hint of that expression issue.

### CMP-001

**The kind of an item is not a literal string (error).**
Hint: Write the kind as a literal in single quotes, e.g. kind := 'LITERAL'.

```agl
in circle NAME -> add [ CompletionItem() { text := 'c1' kind := 'LIT' + 'ERAL' } ]
```

The kind is needed when the completion definition is read, so it cannot be computed.

### CMP-002

**The kind of an item is not a completion item kind (error).**
Hint: Use one of the kinds listed in the message.

```agl
in circle NAME -> add [ CompletionItem() { text := 'c1' kind := 'NAME' } ]
```

### CMP-003

**An item has no text (error).**
Hint: Give the text to insert, e.g. text := 'c1'.

```agl
in circle NAME -> add [ CompletionItem() { label := 'c1' } ]
```

`label` defaults to `text`, but `text` has no default.

### CMP-004

**An item is not written as `CompletionItem() { ... }` (error).**
Hint: Write each item as CompletionItem() { text := '...' }.

```agl
in circle NAME -> add [ 'c1' ]
```

### CMP-005

**An item or decoration sets a property it does not have (error).**
Hint: Use only the properties listed in the message.

```agl
in circle NAME -> add [ CompletionItem() { text := 'c1' help := 'a circle name' } ]
```

An item has `kind`, `label`, `text` and `description`.

### CMP-006

**A literal value is not a String (error).**
Hint: Write the value in single quotes.

```agl
in circle NAME -> add [ CompletionItem() { text := 1 } ]
```

### CMP-007

**A completion rule names a rule that is not in the grammar (error).**
Hint: Check the spelling of the rule name.

```agl
radios -> hide
```

### CMP-008

**A completion rule names a literal that is not in the grammar (error).**
Hint: Write the literal exactly as in the grammar.

```agl
'triangle' -> hide
```

### CMP-009

**A value does not give a String (error).**
Hint: Change the expression so that it gives a String.

```agl
'r' -> decorate { description := $rules }
```

`$rules` is a `List<String>`; `$rules.first` would be a `String`.
See [Literals and expressions](../dsl/completion.md#literals-and-expressions).

### CMP-010

**A namespace defines two completion definitions of the same name (error).**
Hint: Rename one of them, or merge them.

```agl
namespace example
completion Shapes { item -> hide }
completion Shapes { radius -> hide }
```

The second definition is ignored.
