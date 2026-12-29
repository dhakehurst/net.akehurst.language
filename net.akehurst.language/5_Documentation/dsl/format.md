# Format

A format definition prints an ASM as text: the opposite of parsing (model-to-text).
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_Format.kt`.
The errors and warnings reported for a format definition, with their codes and remedies, are explained in [Format issue codes](../issues/format.md).

## Example

For the [Shapes language](../GETTING_STARTED.md#the-example-language):

```agl
namespace example
format Shapes {
    Unit -> "$[itemList sep $EOL]"
    Circle -> "circle $name${radius}"
    Radius -> " r $number"
    Square -> "square $name { $[point sep ', '] }"
    Point -> "$number $number2"
    Connection -> "connect $source to $target"
}
```

```kotlin
val processor = Agl.processorFromStringSimple(GrammarString(grammar), formatterStr = FormatString(format)).processor!!
processor.format("circle   c r 5 circle d square s{1 2,3 4}  connect c to s").sentence
```

```
circle c r 5
circle d
square s { 1 2, 3 4 }
connect c to s
```

`processor.formatAsm(asm)` formats an ASM you already have.
It works on an AsmSimple and on an ASM of Kotlin objects, which it reads by reflection with the types of the language.
If the language has no format set for its grammar, `formatAsm` prints the ASM with its `asString`, where the ASM has one (as the ASMs of the agl languages do).
An object whose type has no format rule is also printed with its `asString`, where it has one, without a warning.
A format definition with errors is still an error, and nothing is formatted.
The processor uses the format set whose qualified name is the target grammar's (`example.Shapes` here).

## Syntax

Each rule is `TypeName -> expression`. The expression is usually a template string.

| In a template `"..."` | Meaning |
|---|---|
| text | copied as it is (`\"` for a quote) |
| `$prop` | the property `prop` of the object, formatted by its own rule if it is an object |
| `${expr}` | any [expression](expressions.md); an absent (null) value prints nothing |
| `$[list sep ', ']` | each element of `list`, with the separator between them |
| `$EOL` | a new line |
| `${expr via F}`, `$[list sep ',' via F]` | format with the rules of format set `F` |

A rule can also be any expression, for example `when { cond -> "..." else -> "..." }`.
An object is formatted by the rule for the most specific of the rule types it conforms to.
A rule type written without type arguments for a type that has type parameters, e.g. `Pair -> "..."`, matches that type with any type arguments;
a rule with type arguments, e.g. `Pair<String, Decl> -> "..."`, is more specific and wins where both match.
`format B : A { }` extends format set `A`.

The expressions of a rule (`$prop`, `${expr}`, `$[list sep ...]`, `when` conditions) are typed on the rule's type, with its type arguments as written
(in `Pair<String, Decl> -> "${second.name}"`, `second` is a `Decl`), as in the other DSLs (strong typing).
A property or method the type does not have is an error (EP54).
A property that only a subtype has needs a rule for that subtype, or a cast: `${($self as Sub).extra}`.
`$EOL` is a String; a property named `EOL` is written `${EOL}`.

### Parameters

A format set can declare the values it needs from the caller, like the parameters of a function:

```
format Java(TARGET_PACKAGE: String, EXCLUDE_PACKAGE: List<String>) : Base {
  MofClass -> "package ${TARGET_PACKAGE} ..."
}
```

The caller gives the values in `FormatOptions.environment`, by name.
In the rules each parameter is a value of its declared type (`${TARGET_PACKAGE}` or `$TARGET_PACKAGE`).
A name that is neither a parameter nor a property of the rule's type is an error.
A parameter declared twice, an unknown parameter type and a default value (`p: T = e`) are errors.

Formatting with a format set also formats with the sets it extends and the sets it uses `via`, with the same values.
So a format set must declare every parameter of each set it extends or uses `via`, with a type that conforms to the type that set declares.
Otherwise this is an error. It is checked where the types of the language are known.

When formatting, a parameter with no value in the environment is an error, and `$nothing` is used.
A value whose type does not conform to the parameter's type is a warning. Only the type is compared, not its type arguments, because the element types of a collection are not known at run time.
Environment values that are not parameters can still be read, but are not checked.
