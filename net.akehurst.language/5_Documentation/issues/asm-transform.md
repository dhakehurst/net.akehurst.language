# Asm-transform issue codes (ATR)

Issues found in an asm-transform definition (see [the asm-transform DSL](../dsl/asm-transform.md)), ATR-001..,
and when an asm-transform is run by the syntax analysis of a sentence, ATR-101..
The code and hint of each are defined in `AsmTransformIssues`
(`agl-processor/src/commonMain/kotlin/asmTransform/processor/AsmTransformIssues.kt`). See [Issue codes](README.md).
The examples are asm-transforms for the [Shapes language](../GETTING_STARTED.md#the-example-language), unless they give
their own grammar or types, and are checked by `test_Doc_AsmTransformIssues`.

An issue found when an expression of a rule is typed (e.g. a property the type does not have) is reported with
`(in the transformation rule for 'r')` and keeps the code and hint of that expression issue.

### ATR-001

**An option that the asm-transform does not know, e.g. a misspelt option (warning).**
Hint: Check the spelling: the known options are listed in the message.

```agl
#override-default
namespace example
asm-transform Shapes { }
```

The known options are `#override-default-transform` and `#create-missing-types`. An unknown option is ignored.

### ATR-002

**A grammar rule has more than one transformation rule (error).**
Hint: Keep one transformation rule for each grammar rule.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    radius: child[1] as String
    radius: child[0] as String
}
```

The first rule is used. See [Rules](../dsl/asm-transform.md#rules).

### ATR-003

**The asm-transform is analysed with no sentence context, so the grammar is not known (warning).**
Hint: Give a sentence context in the semantic analysis options.

Without the grammar, the rules cannot be checked. A processor of a language gives the context itself; this is only seen when the asm-transform processor is used on its own.

### ATR-004

**The asm-transform that an asm-transform extends is not found (error).**
Hint: Check the spelling of the asm-transform it extends, or use its qualified name.

```agl
#override-default-transform
namespace example
asm-transform Shapes : Bse { }
```

### ATR-005

**A rule 'r: T' gives its rule the name of the default type of another rule (error).**
Hint: Choose a type name that is not the default type of another rule.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    circle: Square
}
```

`Square` is the type of rule `square`; two rules cannot be given the same type this way. See [Change only the type](../dsl/asm-transform.md#change-only-the-type).

### ATR-006

**No grammar has the qualified name of the asm-transform (error).**
Hint: Give the asm-transform the namespace and name of its grammar.

```agl
#override-default-transform
namespace example
asm-transform Shape { }
```

An asm-transform is used for the grammar with its qualified name, here `example.Shape`, which does not exist.

### ATR-007

**A transformation rule is for a rule that is not in the grammar (error).**
Hint: Check the spelling of the grammar rule name.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    radios: child[1] as String
}
```

### ATR-008

**A grammar rule has no transformation rule, and the default rules are not used (error).**
Hint: Write a transformation rule for it, or use '#override-default-transform' so that the default rule is used.

```agl
namespace example
asm-transform Shapes {
    radius: child[1] as String
}
```

Without `#override-default-transform` the transform has only the rules written, so every non-leaf, non-skip grammar rule needs one. See [Options](../dsl/asm-transform.md#options).

### ATR-009

**A rule 'r: T' changes only the type, but the default type of the rule is not a type of its own (error).**
Hint: Use 'child[0] as T' or 'T() { ... }' instead.

With the grammar

```agl
namespace example
grammar Kinds {
    skip leaf WS = "\s+" ;
    S = kind* ;
    kind = 'a' | 'b' ;
}
```

```agl
#override-default-transform
namespace example
asm-transform Kinds {
    kind: Kind
}
```

A choice of literals gives a `String`, which is not a type of its own to rename. Write `kind: child[0] as Kind` (with `Kind` a type that can hold the value) or `kind: Kind() { ... }`.

### ATR-010

**Transformation rules change only the type of their rule, but '#override-default-transform' is not given (error).**
Hint: Add the option '#override-default-transform'.

```agl
namespace example
asm-transform Shapes {
    circle: Disc
}
```

`circle: Disc` keeps the default rule, so it needs the default transform. See [Change only the type](../dsl/asm-transform.md#change-only-the-type).

### ATR-011

**A rule 'r: T' names an existing type whose properties differ from those generated for the rule (error).**
Hint: Use 'T() { ... }' to set the properties of T.

With the types

```
namespace example.model
  import std
  data Disc { label: String }
```

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    import-types example.model
    circle: Disc
}
```

`Disc` is a data type of an imported namespace, so it is used for `circle` (TF6), but it has no properties `name` and `radius` that the default rule sets.

### ATR-012

**A type named in a transformation rule is not found (error).**
Hint: Check the spelling or the imports, or use '#create-missing-types' to create the type.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    connection: Link() { from := child[1] }
}
```

Each type must already exist (generated from the grammar, or given in [types](../dsl/types.md)), unless `#create-missing-types` is given.

### ATR-013

**A transformation rule sets a property that its type does not have (error).**
Hint: Check the spelling, or add the property to the type ('#create-missing-types' adds it only to a type the transform creates).

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    connection: Connection() { from := child[1] }
}
```

The generated type `Connection` has no property `from`. With `#create-missing-types` the property is added.

A supplied type (declared in a types definition) is never changed, also with `#create-missing-types`: the property must be declared there.
The same holds for the rule generated for a grammar rule whose type is a supplied data type (e.g. `data S { }` for rule `S = 'a' NAME`):
each property the generated rule sets and the type lacks is this error, about that rule, located at the written asm-transform if there is
one, otherwise at the grammar rule; a property whose type the generated value does not conform to is ATR-014, a constructor parameter the
generated rule does not give is ATR-024. For a generated rule the hint is: Add the property to the type, or write a transform rule for 'S'.

### ATR-014

**The value assigned to a property does not conform to the type of the property (error).**
Hint: Use a conversion (e.g. toOrderedSet(), toEnum<E>()) or 'as'.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    circle: Circle() { name := 5 }
}
```

`name` is a `String`. See [Static types of the values](../dsl/asm-transform.md#static-types-of-the-values-ep45).

### ATR-015

**'&p := e' and 'p := e' are mixed up for a 'ref' property, or the value of '&p := e' cannot be a reference (error).**
Hint: Use '&p := e' to set the reference of a 'ref' property from a name or reference, and 'p := e' to set a value.

With the types

```
namespace example.model
  import std
  data Link { var str from: String }
```

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    import-types example.model
    connection: Link() { &from := child[1] }
}
```

`from` is not a `ref` property, so it is set with `from := child[1]`. The message says which of the cases it is.

### ATR-016

**The type of a modify clause is not found (error).**
Hint: Check the spelling or the imports of the type.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    unit: Unit() { itemList := child[0] } modify ($result.itemList) { c: Circl -> name := 'x' }
}
```

See [Modify clauses](../dsl/asm-transform.md#modify-clauses).

### ATR-017

**A modify clause sets a property that its type does not have (error).**
Hint: Check the spelling of the property.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    unit: Unit() { itemList := child[0] } modify ($result.itemList) { c: Circle -> label := 'x' }
}
```

### ATR-018

**The target of a modify clause can never be an object of its type (error).**
Hint: Make the target give an object of the type, or of a supertype of it.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    circle: Circle() { name := child[1] } modify ($result.name) { c: Circle -> name := 'x' }
}
```

`$result.name` gives a `String`, which can never be a `Circle`.

### ATR-019

**A transformation rule sets a derived property (error).**
Hint: Set the properties it is derived from.

With the types

```
namespace example.model
  import std
  data Disc {
    var str name: String
    drv hasRadius: Boolean
  }
```

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    import-types example.model
    circle: Disc() { name := child[1]  hasRadius := true }
}
```

A derived property gets its value from the other properties; it is never set. See [Types](../dsl/types.md).

### ATR-020

**The type of a transformation rule cannot be determined from its expression (error).**
Hint: Use 'Type() { ... }', 'tuple { ... }' or '<expression> as Type'.

```agl
#override-default-transform
#create-missing-types
namespace example
asm-transform Shapes {
    radius: child[1]
}
```

`child[1]` is a parse node; the rule must say what object or value it makes.

### ATR-021

**In 'child[0] as U' for a choice rule, an option has a type that is not a member of the union U (error).**
Hint: Add the type to the union, or transform that option to a member of the union.

With the types

```
namespace example.model
  import std
  union Figure = String | Integer
```

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    import-types example.model
    item: child[0] as Figure
}
```

The options of `item` are a `Shape` and a `Connection`, neither is a member of `Figure`.

An option whose type conforms to the union is not an error, even when it is not one member: for example, with `union Figure = Circle | Square | Label`
and `union Geometric = Circle | Square`, an option of type `Geometric` (or of type `Figure` itself) gives a value of `Figure`.

### ATR-022

**An overriding namespace has the name of no namespace of the default transform (error).**
Hint: Use the name of a namespace of the grammar.

```agl
#override-default-transform
namespace other
asm-transform Shapes { }
```

With `#override-default-transform` on a namespace, the namespace must be one of the default transform, i.e. that of a grammar.

### ATR-023

**An overriding asm-transform has the name of no rule set of the default transform (error).**
Hint: Use the qualified name of a grammar.

Not expected in practice: every grammar has a rule set in the default transform, and an asm-transform with no grammar is ATR-006.

### ATR-024

**A transformation rule creates an object of a type that is not a data type, e.g. an interface (error).**
Hint: Create an object of a data type.

With the types

```
namespace example.Shapes
  interface Shape { name: String }
```

```agl
#override-default-transform
#create-missing-types
namespace example
asm-transform Shapes {
    circle: Shape() { name := child[1] }
}
```

`Shape` is an interface; an object is made of a data type.

The same error is given for a rule that has no transform rule of its own, when its default (generated) rule would create an object of
a type that is not a data type. The default rule for grammar rule `S` creates an `S`; a types definition may declare `S` itself in the
namespace of the grammar, as a `data` type, but an `interface`, `union`, `value` or `singleton` type `S` cannot be created.
Neither the type nor the grammar rule is wrong on its own, so the error is about the missing transform rule. It is located at the
written asm-transform if there is one, otherwise at grammar rule `S`.
Hint: Write a transform rule for 'S', or make 'S' a data type.

```agl
// grammar: namespace test  grammar Test { skip leaf WS = "\s+" ; S = 'a' NAME ; leaf NAME = "[a-z]+" ; }
namespace test.Test
import std
interface S { }      // ATR-024 at grammar rule S: no transform rule for S
data SImpl : S { }
```

With the transform rule `S: SImpl() { }` there is no error.

### ATR-025

**'#create-missing-types' would add a property that the type already has with an incompatible type (error).**
Hint: Give the property a value of its existing type, or use another property name.

`#create-missing-types` creates the types that the rules name and that do not exist yet, with the properties the rules set.
Two rules can set the same property of such a type with values of incompatible types:

```agl
#override-default-transform
#create-missing-types
namespace example
asm-transform Shapes {
    radius: Size() { value := child[1] as String }
    point: Size() { value := child[0].toInteger() }
}
```

The first rule creates `Size` with a `String` property `value`, so an `Integer` property `value` cannot be added.
A supplied type (from a types definition) is never changed: a property it lacks is ATR-013, a value that does not conform is ATR-014.

### ATR-026

**A namespace defines two asm-transforms of the same name (error).**
Hint: Rename one of them, or merge them.

```agl
#override-default-transform
namespace example
asm-transform Shapes { radius: child[1] as String }
asm-transform Shapes { circle: Circle() { name := child[1] } }
```

The first asm-transform is kept, the second is ignored.

### ATR-027

**`$nothing` is assigned to a property that is not nullable (error).**
Hint: Make the property nullable ('T?'), or give it a value in every case.

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    circle: Circle() { name := $nothing }
}
```

`name` is a `String`, which has no `$nothing`. An expression whose type is not known (e.g. a property the type does not have)
is reported by its own issue, not by this one. See [Static types of the values](../dsl/asm-transform.md#static-types-of-the-values-ep45).

### ATR-029

**A rule for an `||` rule uses `child`, `children` or `$alternative` (error).**
Hint: Use '$ambiguity[k]' for the items of alternative k; a place is $nothing if that alternative has no reading.

```agl
// grammar: expr = call || access ;
#override-default-transform
namespace example
asm-transform Calls {
    expr: child[0] as Call
}
```

A node of an `||` rule holds all its readings, so it has no single alternative: each alternative has its own place, `$ambiguity[k]`.
`child[i].$alternative` for an item `i` that is an inline `||` choice is reported too. See [Ambiguous choices](../dsl/asm-transform.md#ambiguous-choices-).

### ATR-030

**`$ambiguity` outside a rule for an `||` rule, or not followed by the number of an alternative (error).**
Hint: Write '$ambiguity[k]', k a number from 0 for the first alternative, only in a rule for a grammar rule whose right-hand side is an '||' choice.

```agl
// grammar: expr = call || access ;
#override-default-transform
namespace example
asm-transform Calls {
    expr: $ambiguity[2] as Call
}
```

`expr` has two alternatives, `$ambiguity[0]` and `$ambiguity[1]`. The index must be written as a number, e.g. not `$ambiguity[i]` or `$ambiguity.size`.

### ATR-031

**A creation block, modify rule or modify clause sets an `idn` property or a property of a `value` type (error).**
Hint: Give it as a constructor argument when the object is created, 'T(p := e)'; a modify rule or clause cannot set it (see 'Setting properties' in the expressions documentation).

With the types

```
namespace example.model
  import std
  data Disc {
    constructor(val idn name: String)
  }
```

```agl
#override-default-transform
namespace example
asm-transform Shapes {
    import-types example.model
    circle: Disc(name := child[1]) { }
        modify ($result) { d: Disc -> name := 'other' }
}
```

Only the constructor sets an `idn` property, and every property of a `value` type, so the key of the object is fixed when the
constructor ends (see [Setting properties](../dsl/expressions.md#setting-properties)).

## Issues found when the asm-transform runs

These are found by the syntax analysis of a sentence, which runs the asm-transform on its parse tree.

### ATR-101

**There is no asm-transform for the target grammar (error).**
Hint: Give the asm-transform the namespace and name of the grammar.

```agl
namespace drawing
asm-transform Shapes { }
```

The grammar is `example.Shapes`, so its asm-transform must be `asm-transform Shapes` in `namespace example`.
The processor has no syntax analyser, so no sentence is analysed.

### ATR-102

**There is no asm-transform for an embedded grammar (error).**
Hint: Add an asm-transform with the namespace and name of the embedded grammar.

The embedded part of the sentence gives `$nothing`.

### ATR-103

**A grammar rule has no transformation rule (error).**
Hint: Fix the errors of the asm-transform definition, or add a rule for the grammar rule.

The node of the grammar rule gives `$nothing`. It is reported once per grammar rule and sentence. A rule that the
asm-transform does not give is normally made by the default transform, so this is seen when the asm-transform has errors.

### ATR-104

**The parse tree could not be walked (error).**
Hint: none. The message says where in the tree. Please report it, as it is an error in agl.

