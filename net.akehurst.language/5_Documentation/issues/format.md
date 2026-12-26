# Format issue codes (FMT)

Issues found in a format definition, and when formatting (see [the format DSL](../dsl/format.md)).
The code and hint of each are defined in `AglFormatIssues`
(`agl-processor/src/commonMain/kotlin/format/processor/AglFormatIssues.kt`). See [Issue codes](README.md).
The examples are format definitions for the [Shapes language](../GETTING_STARTED.md#the-example-language), and are
checked by `test_Doc_FormatIssues`.

An issue found in the expression of a format rule (e.g. a property the rule's type does not have) is reported as
`Format rule for 'T': ...` and keeps the code and hint of that expression issue.
The issues found while a sentence or model is formatted are FMT-101.. ([below](#issues-found-when-formatting)).

### FMT-001

**The format definition is checked without a sentence context (warning).**
Hint: Give a sentence context in the semantic analysis options, e.g. contextFromGrammar(grammarDomain).

Without the grammar and the types of the language, the rule types and extended format sets cannot be checked.
A processor of a language gives the context itself; this is only seen when the format processor is used on its own.

### FMT-002

**A parameter of a format set is declared more than once (error).**
Hint: Give each parameter a different name.

```agl
namespace example
format Shapes(INDENT: String, INDENT: String) { Circle -> "${INDENT}circle $name" }
```

### FMT-003

**A parameter of a format set has a default value (error).**
Hint: Remove the default value: the caller gives the value of each parameter when formatting.

```agl
namespace example
format Shapes(INDENT: String = '  ') { Circle -> "${INDENT}circle $name" }
```

The values are given in `FormatOptions.environment`. See [Parameters](../dsl/format.md#parameters).

### FMT-004

**The type of a parameter is not found (error).**
Hint: Check the spelling of the type, or use its qualified name.

```agl
namespace example
format Shapes(INDENT: Strng) { Circle -> "circle $name" }
```

### FMT-005

**A format set does not declare a parameter that a set it extends or uses needs (error).**
Hint: Declare the parameter, with the same name, in this format set too.

```agl
namespace example
format Base(INDENT: String) { Circle -> "${INDENT}circle $name" }
format Shapes : Base { }
```

Formatting with `Shapes` also formats with `Base` (and with each set used with `via`), with the same values,
so `Shapes` must declare `INDENT` to be given a value for it.

### FMT-006

**A parameter has a type that does not conform to the type a set it extends or uses needs (error).**
Hint: Give the parameter a type that conforms to the type the other format set declares.

```agl
namespace example
format Base(INDENT: String) { Circle -> "${INDENT}circle $name" }
format Shapes(INDENT: Integer) : Base { }
```

### FMT-007

**The type of a format rule is not found (error).**
Hint: Check the spelling of the type, or use its qualified name.

```agl
namespace example
format Shapes { Circl -> "circle $name" }
```

The type is looked for in the types of the language, e.g. those generated from the grammar.

### FMT-008

**Two rules both match some types, and neither is more specific (warning).**
Hint: Add a rule for each of these types to choose.

With the types

```
interface Named { name: String }
interface Sized { }
data Box : Named, Sized { name: String }
```

```agl
namespace example
format Shapes {
    Named -> "$name"
    Sized -> "size"
}
```

A `Box` is both `Named` and `Sized`. The rule written first is used; a rule `Box -> ...` would decide.

### FMT-009

**The format set to extend is not found (error).**
Hint: Check the spelling of the format set, or use its qualified name.

```agl
namespace example
format Shapes : Bse { Circle -> "circle $name" }
```

### FMT-010

**A format set extends itself (error).**
Hint: Remove one of the 'extends' that make the cycle.

```agl
namespace example
format Base : Shapes { }
format Shapes : Base { Circle -> "circle $name" }
```

### FMT-011

**A namespace defines two format sets of the same name (error).**
Hint: Rename one of them, or merge them.

```agl
namespace example
format Shapes { Circle -> "circle $name" }
format Shapes { Square -> "square $name" }
```

The first format set is kept, the second is ignored.

### FMT-012

**A sentence is formatted, but the format definition has errors (error).**
Hint: Correct the errors of the format definition first.

Nothing is formatted. The errors of the format definition are reported with it.

## Issues found when formatting

FMT-101.. are found when a sentence is formatted. An issue of an expression in a template keeps its code and hint
([EXP](expressions.md)).

### FMT-101

**More than one format rule matches the type of an element, and none is more specific (warning).**
Hint: Add a rule for the element's own type, or remove one of the rules.

The rule written first is used. The format definition is checked for such rules too ([FMT-008](#fmt-008)).

### FMT-102

**The format set asked for is not found (error).**
Hint: Check the name of the format set given to the formatter.

Nothing is formatted.

### FMT-103

**No value is given for a parameter of the format set (error).**
Hint: Give a value for the parameter when formatting.

`$nothing` is used for it.

### FMT-104

**The value given for a parameter of the format set is not of the parameter's type (warning).**
Hint: none.

### FMT-105

**The option `#output` is not a literal String (error).**
Hint: Write the option's value as a literal String.

### FMT-106

**The type named in the option `#output` is not found (error).**
Hint: none.

### FMT-107

**The output directive of the option `#output` cannot be processed (error).**
Hint: none.

The issues of the directive follow.

### FMT-108

**Two `#output` options name the same output (error).**
Hint: Give each output its own name.

### FMT-109

**No format rule for the type of an element (warning).**
Hint: none.

The element is formatted by default.

### FMT-110

**An expression in a template gives null (error).**
Hint: none.

### FMT-111

**An expression in a template gives a value that is not a String (error).**
Hint: none.

### FMT-112

**A template loop over a value that is not a collection (error).**
Hint: none.

### FMT-113

**A `when` condition in a template whose value is not a Boolean (error).**
Hint: none.

### FMT-114

**A function called in a template is not found (error).**
Hint: none.

### FMT-115

**A function called in a template cannot be executed (error).**
Hint: none.
