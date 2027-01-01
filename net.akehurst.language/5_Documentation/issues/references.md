# References issue codes (REF)

Issues found in a references definition (see [the references DSL](../dsl/references.md)), and issues found when the
references of a sentence are scoped and resolved by semantic analysis.
The code and hint of each are defined in `ReferencesIssues`
(`agl-processor/src/commonMain/kotlin/reference/processor/ReferencesIssues.kt`). See [Issue codes](README.md).
The examples use the [Shapes language](../GETTING_STARTED.md#the-example-language) and are checked by
`test_Doc_ReferencesIssues`.

## The references definition

### REF-001

**The references of a namespace are given a second time (error).**
Hint: Put all references of a namespace in one `namespace` block.

The second definition is ignored. (A references domain built in code, with two definitions for one namespace,
gets this code too, with the message "Namespace '...' already contains a definition named '...'".)

### REF-002

**More than one `scope T { }` block for the same type in a namespace (error).**
Hint: Merge the blocks into one.

### REF-003

**More than one `in T { }` block for the same type in a namespace (error).**
Hint: Merge the blocks into one.

```agl
references {
    in Connection { property source refers-to Circle }
    in Connection { property target refers-to Circle }   // REF-003
}
```

### REF-004

**More than one `type-union` with the same name in a namespace (error).**
Hint: Rename one of them, or merge them.

```agl
type-union Shape = Circle|Square
type-union Shape = Circle          // REF-004
```

### REF-005

**More than one `global-prefix` in a namespace (error).**
Hint: Keep one `global-prefix`.

### REF-006

**An empty `global-prefix` (error).**
Hint: Give a non-empty prefix, or remove the `global-prefix`.

### REF-007

**More than one `globally-identify` for the same type in a namespace (error).**
Hint: Keep one `globally-identify` for the type.

### REF-008

**A property name or a navigation was expected (error).**
Hint: Write a property name, or a navigation such as `a.b`.

E.g. after `property`, an expression that is not a navigation, such as a literal.

### REF-009

**In `property p when { }` the `else` option is not the last (error).**
Hint: Move the `else` option to the end.

### REF-010

**A namespace to import is not found (error).**
Hint: Check the qualified name of the imported namespace.

### REF-011

**A type named in the references definition is not found (error).**
Hint: Check the type name, and that its namespace is imported.

Raised for the type after `identify`, `scope`, `in`, `refers-to`, `of-type`, `globally-identify` and `import-into-scope`.

```agl
in Connection { property source refers-to Triangle }   // REF-011: there is no type Triangle
```

### REF-012

**A type after `refers-to` is not a data type or an interface (error).**
Hint: Refer to a data type or an interface.

E.g. `refers-to String`: only objects can be referred to.

### REF-013

**An identifying or scope expression reads a property that the type does not have (error).**
Hint: Use a property of the type, or of one of its supertypes.

```agl
identify Circle by nme   // REF-013: Circle has no property 'nme'
```

### REF-014

**An identifying expression does not give a name (error).**
Hint: Make the expression give a String, a List<String> or a ReferenceKey.

A name is a `String`; a qualified name (a name path) is a `List<String>` or a `ReferenceKey`.
For `globally-identify` the value must be a `List<String>` or a `ReferenceKey`.

### REF-015

**More than one `property` line for the same property in a block (error).**
Hint: Use one line: `property p when { <condition> -> refers-to ... else -> refers-to ... }`.

```agl
in Connection {
    property source refers-to Circle
    property source refers-to Square   // REF-015
}
```

Here `property source refers-to Circle|Square` is what is meant.

### REF-016

**A `forall` expression does not give a collection or a single value (error).** No hint.

### REF-017

**The of-type of a `forall` is not a subtype of the type of the loop variable (error).**
Hint: Use a subtype of the elements of the collection.

### REF-018

**`refers-to entry` is used with `by global-identifier` (error).**
Hint: Use one of them.

### REF-019

**`else` is used where there is no `from $previous...` (error).**
Hint: Remove the `else`.

The `else` is ignored. It gives the scope for the first element of a `forall`, which has no previous element.

### REF-020

**The referring property is not found (error).**
Hint: Check the property name, or the navigation to it.

```agl
in Connection { property sourc refers-to Circle }   // REF-020: Connection has no property 'sourc'
```

### REF-021

**The referring property is not declared `ref` in the types (error).**
Hint: Declare the property `ref` in the types definition.

Types generated from a grammar are made `ref` where the references definition needs it; types written by hand are
taken as they are, so a referring property must be declared `ref` there.

### REF-022

**`by global-identifier` is used with `from` (error).**
Hint: Remove the `from`: a global identity is not looked up in scopes.

### REF-023

**`by global-identifier` is used for a type that has no `globally-identify` (error).**
Hint: Add a `globally-identify` for the type or one of its supertypes.

### REF-024

**A global identity used to look up references reads a reference (error).**
Hint: Read the written name of the reference with `&p.reference` instead.

An identity used by `by global-identifier` is evaluated before the references are resolved, so it cannot read a
resolved reference.

### REF-025

**A `type-union` uses itself (error).**
Hint: Remove the cycle.

### REF-044

**The type of a `forall` expression cannot be determined (warning).** No hint.

Its references are resolved on the actual objects, but only their referred-to type names are checked statically.

### REF-045

**A type named in an identifying expression is not found (error).**
Hint: Check the type name, and that its namespace is imported.

```
identify Circle by name as Text
```

### REF-046

**A union alternative after `as` or `is` in an identifying expression is not a type (error).**
Hint: To separate identifying expressions, write (e as A) | b.

```
identify Circle by name as String | name
```

A `|` after `as`, `as?` or `is` is part of a union type, as everywhere in agl (see [Union types](../dsl/expressions.md#union-types)),
so this is one expression, `name` cast to `String | name`. Write `(name as String) | name` for two identifying expressions.

### REF-047

**An identifying expression reads the object's own `$identity` (error).**
Hint: Use the object's properties, or the '$identity' of another object such as its owner (see 'Identity' in the references documentation).

```
globally-identify Circle by $self.$identity
```

The expression defines the object's identity, so it cannot read it. It may read the `$identity` of other objects, e.g. `$owner.$identity + List(name)`.
See [Identity](../dsl/references.md#identity).

### REF-048

**Identifying expressions read each other's `$identity` in a cycle (error).**
Hint: Break the cycle: let one of the identities use only properties (see 'Identity' in the references documentation).

The identity of a type reads the `$identity` of objects of another type, whose identity reads (perhaps through others) the `$identity` of the first type.
Checked by the types of the navigations, where they are known. See [Identity](../dsl/references.md#identity).

## Scoping and resolving the references of a sentence

### REF-026

**No sentence context was given (information).**
Hint: Give a sentence context in the semantic analysis options, or switch semantic analysis off.

Without a context, references are not built, checked or resolved:

```kotlin
val options = Agl.options<Asm, SentenceContext> { semanticAnalysis { sentenceContext(contextAsmSimple()) } }
processor.process(sentence, options)
```

### REF-027

**A semantic analysis option switches a step off (information).** No hint.

`buildScope`, `checkReferences` or `resolveReferences` is off, so that step is not done.

### REF-028

**The language has no references definition (information).** No hint.

So no references are checked or resolved.

### REF-029

**The scope of a sentence is not found (information).** No hint.

Its references are not resolved.

### REF-030

**An identifying value is not a name (error).**
Hint: Make the identifying expression give a String or a List<String> for this element.

The enclosing scope is used for the element instead.

### REF-031

**A child scope or a local reference cannot be made for an element (error).** No hint.

The message says why, e.g. the type has no `scope` block, or its identifying expression differs between the scope
and its parent.

### REF-032

**An element is identified with a name that already exists in the scope (error).**
Hint: Give the elements different names.

`circle c circle c` (two circles named `c` in the same scope).

### REF-033

**More than one identifying or global identifying expression applies (error).**
Hint: Make one definition apply, e.g. by naming the type itself rather than two of its supertypes.

### REF-034

**Two elements have the same global identity (error).**
Hint: Give the elements different identities.

### REF-035

**Evaluating an identifying expression failed (error).** No hint.

The message is that of the evaluation.

### REF-036

**A referring value is not a name (error).** No hint.

The value of the referring property is not a `String` or a `List<String>`.

### REF-037

**A reference is not resolved (error).**
Hint: Check the name, that the element is defined, and that it is visible from here (scopes, imports).

`circle c connect c to x` gives `Reference 'x' not resolved, to type(s) [Circle, Square] in scope '/'`.
Also raised for `by global-identifier` when no element has that global identity.

### REF-038

**More than one element matches a reference (error).**
Hint: Qualify the name, or give the elements different names.

### REF-039

**The referred-to element is not an element of the model (error).** No hint.

### REF-040

**A required reference of an object is not set (error).** No hint.

For Kotlin objects: a non-nullable reference property holds an unset reference.

### REF-041

**The target of a reference cannot be set in the object (error).** No hint.

For Kotlin objects: the reference refuses the target; the message gives its reason.

### REF-042

**An element named in `inherit named` is not found (warning).**
Hint: Check the name of the element to inherit from.

Nothing is inherited from it.

### REF-043

**In `from <navigation>`, the result is not an element, or has no scope (error).** No hint.

### REF-049

**The element found for a reference is not of the type the reference was made for (error).**
Hint: Give the reference the type of the element it should find, or rename the elements so that the name finds one of that type (see 'References' in the expressions documentation).

```
r := &{ 'a' : Item }      // the element named 'a' is an 'Other'
```

A reference records the type it was made for (`&{ 'a' : Item }` records `Item`), and resolution accepts only an element of that type
or a subtype of it. The reference is left unresolved. See [References](../dsl/expressions.md#references).

### REF-050

**A referring navigation ends at a field of a tuple that is not marked `ref` (error).**
Hint: Mark the field 'ref' in the tuple type, e.g. 'TupleType<ref dest: Item>' (see 'Tuple fields' in the references documentation).

```
in Rule { property link.n refers-to Item }      // link: TupleType<ref dest: Item, n: Integer>
```

Only a field marked `ref` holds a reference. See [Tuple fields](../dsl/references.md#tuple-fields).

### REF-051

**The asm-transform gives a name to a field marked `ref` of a tuple, but no references rule covers that field (warning).**
Hint: Add a 'property' line whose navigation ends at the field, e.g. 'in Rule { property link.dest refers-to Item }' (see 'Tuple fields' in the references documentation).

```
link := tuple { &dest := child[2]  n := 1 }      // in the transform, no 'property link.dest refers-to ...' for the type
```

Given where the tuple is built directly in a property assignment. A tuple built elsewhere (in a lambda, through a variable) is checked when the sentence is processed ([REF-052](#ref-052)).
See [Tuple fields](../dsl/references.md#tuple-fields).

### REF-052

**A reference in a field marked `ref` of a tuple is not resolved, because no references rule covers the field (error).**
Hint: Add a 'property' line whose navigation ends at the field, e.g. 'in Rule { property link.dest refers-to Item }' (see 'Tuple fields' in the references documentation).

Reported after the references of a sentence are resolved, for each reference that is still unresolved. See [Tuple fields](../dsl/references.md#tuple-fields).

### REF-053

**The key of an object, set when references are resolved, cannot be set (error).**
Hint: Resolve the object's references, or make its derived 'idn' readable once they are resolved (see 'Keys' in the types documentation).

A derived `idn` implemented in Kotlin, on a type that holds references, is read when the references are resolved. If one of the object's
references is not resolved, or reading the key fails, the object has no key and is equal only to itself. See [Keys](../dsl/types.md#keys).

### REF-054

**Names resolved at association ends would give a single-valued end two objects (error).**
Hint: Give the single-valued end one object: remove one of the names, or make the end a collection (see 'Associations' in the types documentation).

```
association { end ref var car: List<Car>  end ref var owner: Person? }
```

With `person a c`, `person b c` and `car c`, both persons name `c`, so `owner` of `c` would hold `a` and `b`. Both names fail and nothing is
linked for them. The same holds where `c` itself names another owner (`car c owner b`, then the name `b` fails too), or holds a name that is not
resolved. See [Associations](../dsl/types.md#associations).

### REF-055

**A name resolved at an association end would change an end that the other object's key reads (error).**
Hint: Set that end when the object is created, or let its key read something else (see 'Associations' in the types documentation).

Resolving the name links the other object back, which would change its key. The name fails and nothing is linked for it.
See [Associations](../dsl/types.md#associations).

### REF-056

**A name resolved at an association end would give an object a second owner, or make an object own itself (error).**
Hint: An object has at most one owner and never owns itself: take it out of its other owner, or hold it by 'ref' at both ends (see 'Ownership' in the types documentation).

```
association { end cmp var part: List<Part>  end ref var whole: Whole? }
```

A part that names its whole (`&whole := 'w'`) is added to `part` of `w`, which owns it; if the part is already owned elsewhere (for example in the
list of parts of the file), or the whole is inside the part, the name fails and nothing is linked.
See [Ownership](../dsl/types.md#ownership).

### REF-057

**An object of the sentence refers to an object that has no owner in the sentence (error).**
Hint: Give the object an owner in the sentence (a 'cmp' property), or refer to it by name (see 'Domains' in the references documentation).

```
data S { ref var other: T?  cmp var own: T? }
```

The transform rule `s: S() { other := T() { name := child[0] } }` makes a `T` that only `other` refers to: nothing owns it, so it is not in
the domain. `s: S() { own := T() { name := child[0] } } modify ($result) { x: S -> other := x.own }` is fine.
See [Domains](../dsl/references.md#domains).

### REF-058

**A lookup property of a value in the domain finds nothing at the end of a step (error).**
Hint: Check the name and its context, or add the object it should find (see 'Lookup properties' in the types documentation).

```
value Key(val context: String, val name: String) { drv item: Item? = lookup(context, name) }
```

A `Key` held by an object of the domain whose `name` finds no `Item` is reported once for each place that holds it (object, property, index).
See [Lookup properties](../dsl/types.md#lookup-properties).

### REF-059

**A lookup property finds several objects, or its context names several objects (error).**
Hint: Make the names distinct, or use a 'scope' block so that only one can be seen (see 'Lookup properties' in the types documentation).

Reading the lookup gives `$nothing` with this error. See [Lookup properties](../dsl/types.md#lookup-properties).

