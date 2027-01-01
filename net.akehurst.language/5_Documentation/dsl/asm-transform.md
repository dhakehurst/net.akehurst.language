# ASM transform

An asm-transform says how syntax analysis turns each grammar rule's parse node into an object of the ASM.
Without one, AGL generates it from the grammar, see
[What the default ASM looks like](../GETTING_STARTED.md#what-the-default-asm-looks-like).
`processor.transformDomain.asString()` prints the generated transform in this DSL, which is a good starting point.
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_AsmTransform.kt`.
The errors and warnings reported for an asm-transform, with their codes and remedies, are explained in [Asm-transform issue codes](../issues/asm-transform.md).

## Example

For the [Shapes language](../GETTING_STARTED.md#the-example-language), make a connection a `Link` with `from` and `to`,
and make a radius a plain `String`:

```agl
#override-default-transform
#create-missing-types
namespace example
asm-transform Shapes {
    connection: Link() {
        from := child[1]
        to := child[3]
    }
    radius: child[1] as String
}
```

```kotlin
val processor = Agl.processorFromStringSimple(GrammarString(grammar), transformStr = AsmTransformString(transform)).processor!!
processor.process("circle c r 5 connect c to c").asm
```

```
example.Shapes.Unit() { itemList := List(
  example.Shapes.Circle() {
    name := 'c'
    radius := '5'
  },
  example.Shapes.Link() {
    from := 'c'
    to := 'c'
  }
) }
```

The namespace and name are those of the grammar (`example` and `Shapes`). Each rule is `grammarRuleName: expression`.

## Rules

| Rule | Meaning |
|---|---|
| `r: Type() { p := expr ... }` | create a `Type` and set its properties |
| `r: tuple { p := expr ... }` | create a tuple |
| `r: expr as Type` | the value of `expr`, with type `Type` |
| `r: Type` | keep the default rule, give the type of `r` the new name `Type` (needs `#override-default-transform`), see below |
| `r: { Type -> p := expr ... }` | modify the object of the first item (`child[0]`) by setting its properties, the result is that object, `Type` is the type of `r` (`{ u: Type -> ... }` names the object `u`) |
| `r: ... modify (target) { u: T -> p := expr ... }` | after the result of `r` is made, set properties of the objects `target` gives, see [Modify clauses](#modify-clauses) |

### A rule that fails

When the expression of a rule fails with an error (e.g. an index out of range, `child[7]` of a node with two children) and nothing in it catches
the failure, the error is reported once, at the part of the sentence the rule transforms. A rule that reads that node's value (`child[i]`, or
`children`) then fails too, without a further error, and so on upwards; a value that failed is never stored as `$nothing` in a property. A rule
that does not read it is not affected. If the rule of the whole sentence fails, its value is `$nothing`.

### Change only the type

`r: Type` renames the type of `r` to `Type`, everywhere the default transform uses it, and keeps the default rule.
For `circle: Disc` a circle gives a `Disc` with the default properties.
For a choice of rules, e.g. `item: Thing` for `item = circle | square ;`, `Thing` is the supertype (or the union) of `Circle` and `Square`.
`Type` must be a simple name, and not the type of another rule.
If a namespace imported with `import-types` has a data type named `Type`, that type is used and no new type is made (TF6); each property the default rule sets must then be a property of `Type` that can hold its value, otherwise it is an error.
It is an error for a rule whose default type is not its own, e.g. a leaf or a choice of literals gives a `String`:
use `child[0] as Type` or `Type() { ... }` instead.

### Modify the object of the first item

A modify rule lets the first item of a rule create the object (for example through a choice),
and the following items add properties to it:

```agl
#override-default-transform
#create-missing-types
namespace example
asm-transform Shapes {
    coloured: { Shape -> colour := child[1] }
}
```

For the grammar rules `coloured = shape colour ;  shape = circle | square ;`,
`circle c red` gives a `:Circle { id = 'c'  colour = 'red' }`.
`Shape` (the type of `coloured`) and its property `colour` must exist, or be created with `#create-missing-types`.

### Modify clauses

A rule can be followed by `modify (target) { u: T -> p := e ... }` clauses. They let a rule set properties of objects that
nested rules made, e.g. an owner deciding a property of its members, which the members' own rules cannot know
(objects are made bottom-up, so a rule cannot see its owner).

```agl
part: Part() { name := child[1]  member := child[3] }
    modify ($result.member) { p: Port -> isComposite := when { p.isComposite == $nothing -> false else -> p.isComposite } }
attr: Attr() { name := child[1]  member := child[3] }
    modify ($result.member) { Element -> isComposite := false }
```

* After the rule's result is made, each clause runs, in the order written. `$result` is the rule's result; `self`,
  `child[i]` etc. are still the rule's parse node.
* `target` gives one object or a collection. Each object that is a `T` gets the properties set; other objects and `$nothing` are skipped.
* Each `e` is evaluated as `target` is; `u` (optional) names the object being set.
* The rule's result is unchanged. Nested rules are evaluated first, so an outer rule's clauses run after an inner rule's, and the outer value wins.
* Expressions still never modify anything (EP42): only the statements of a modify rule or a clause set properties.

Checked statically (ERRORs): `T` must be found; the elements of `target` must be able to be a `T`; each `p` must be a property of `T`, not derived,
not `idn` and not a property of a `value` type (ATR-031); each `e` must conform to the type of `p`.
An object may be of a subtype of `T`, so each assignment is checked again on the object's own type when the clause runs: the property must not be
derived or `idn` there (EXP-149), and the value must fit its type there (EXP-150, a subtype may narrow a `val`); otherwise an error, and the property
is not set (see [Setting properties](expressions.md#setting-properties)).

A clause can set back references, e.g. `modify ($result.item) { i: Item -> owner := $result }` with `ref var owner: Owner?` (EP58).
An object assigned to a `ref` property is stored as a reference that refers to it from the start; its text (`&owner.reference`)
is the object's semantic path once semantic analysis (the references DSL `identify`) has given it one, and empty until then.

The expressions are written in the [expressions](expressions.md) language. In a rule, these names refer to the parse node:

| Name | Meaning |
|---|---|
| `child[i]` | the value of the i-th item of the rule (counting literals, from 0) |
| `children` | the values of all items, e.g. of a list |
| `$matchedText` | the text the rule matched |
| `$alternative` | which alternative of a choice matched |

### Static types of the values (EP45)

`child[i]` and `children` are typed from the items of the grammar rule: a literal, pattern or leaf is a `String`, a non-terminal has the type of the transformation rule for it.
In `r = x?` `child[0]` is nullable; in `r = x*` `children` is a `List` of the type of `x`.
In `r = [x / sep]*` `children` is a `ListSeparated` of `x` and `sep` (`children.items` are the values of `x`).
Inside a concatenation, an optional item, a list, a group or a choice is the parse node of that item, with its own `child`, `children` and `$alternative`,
typed the same way from its own items (EP51): e.g. in `r = 'a' ( b c )? d`, `child[1].child[0]` is the optional group (or `$nothing`) and `child[1].child[0].child[1]` has the type of `c`.
`child[i]` of a choice is the common supertype of item i of its alternatives.
Each rule expression is typed strictly: a property or method its type does not have is an error (EP68, EP54).

#### Alternatives of a choice (EP52)

`when (X.$alternative) { k -> e ... else -> e }` (`when ($alternative)` for the choice of the rule itself) types `X.child[i]` inside `e` from alternative `k` of the choice `X`
(counting from 0); a `k` that is not an alternative of `X` is an ERROR. For example, with `r = 'r' ( named | unnamed ) ;`

```
r: R() {
    name := when (child[1].$alternative) {
        0 -> child[1].child[0].name     // child[1].child[0] is the value of 'named' here
        else -> $nothing
    }
}
```

A condition in `when { child[1].$alternative == 0 -> ... }` does not narrow; use the subject form.

#### Ambiguous choices `||`

A rule whose right-hand side is an ambiguous choice, `expr = call || access ;`, keeps every reading of the text: its value is a std
`Ambiguity<T>`, with `alternative: List<T>` holding one reading per alternative that has one, in the order written (never empty).
`T` is the type the same choice written with `|` would have. It is an `Ambiguity` also when only one alternative was read, and it is
not a `List`: read the readings with `.alternative`. An inline `( a || b )` gives an `Ambiguity` as the value of its item.

In a rule for such a grammar rule, `$ambiguity[k]` is the place of alternative `k` (counting from 0): what `child` is for that
alternative (`$ambiguity[k][i]` is its item `i`), or `$nothing` if that alternative has no reading. `child`, `children` and
`$alternative` are errors there ([ATR-029](../issues/asm-transform.md#atr-029)), so is `$ambiguity` in any other rule or with an index that is not
the number of an alternative ([ATR-030](../issues/asm-transform.md#atr-030)). The generated rule is

```
expr: Ambiguity(alternative := List(
        when { $ambiguity[0] != $nothing -> tuple { v := $ambiguity[0][0] }  else -> $nothing },
        when { $ambiguity[1] != $nothing -> tuple { v := $ambiguity[1][0] }  else -> $nothing }
      ).filter({ x -> x != $nothing }).map({ x -> x.v })) { }
```

The filter tests the place, not the value, so a reading whose value is `$nothing` (of an alternative `x?`, say) is kept.

A part of the text that two readings share (`e = x a || x b`) is transformed once for each reading, so each reading has its own objects,
with their own identities.

In `T() { p := e }` and in a modify rule, the type of `e` must conform to the type of property `p`, e.g. use `children.toOrderedSet()` for an `OrderedSet` property, `child[1].toEnum<Kind>()` for an enum property, or `as`.
A value that does not conform is reported as an ERROR.

### Type names (EP49)

A type name in a rule (`T()`, `as T`, `is T`, `{ T -> ... }`, a type argument such as `List<T>` or `toEnum<T>()`) is found the same way when the rules are checked and when they are evaluated.
A qualified name (`a.b.T`) names the type directly. A simple name is looked up, in order:

1. in the types of the grammar (the types of its rules, e.g. the default type of a rule that has no transformation rule of its own),
2. in the types of the grammars it extends or embeds,
3. in the namespaces of `import-types`, in the order written,
4. in `std`.

A name that is not found is an ERROR.

## Options

Options go before `namespace` (for the whole file) or at the start of an `asm-transform` block.

| Option | Meaning |
|---|---|
| `#override-default-transform` | start from the transform generated from the grammar: your rules replace those rules, all other rules stay as generated. Without it, the transform has only your rules, so every non-leaf, non-skip grammar rule needs one (a missing one is an error). |
| `#create-missing-types` | create the types (and their properties) that your rules name. Without it, every type must already exist (generated, or from [types](types.md)). A type given in a types definition is never changed: a property it lacks is an error ([ATR-013](../issues/asm-transform.md#atr-013)), also with this option. |

`asm-transform B : A { }` extends transform `A`. `import-types ns` makes the types of namespace `ns` available.
