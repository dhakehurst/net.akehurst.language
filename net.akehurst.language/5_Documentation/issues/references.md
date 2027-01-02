# References issue codes (REF)

Issues found in a references definition (see [the references DSL](../dsl/references.md)), and issues found when the
references of a sentence are scoped and resolved by semantic analysis.
The code and hint of each are defined in `ReferencesIssues`
(`agl-processor/src/commonMain/kotlin/reference/processor/ReferencesIssues.kt`). See [Issue codes](README.md).
The examples use the [Shapes language](../GETTING_STARTED.md#the-example-language) and are checked by
`test_Doc_ReferencesIssues`.

## The references definition

### REF-001

**A namespace has two references definitions with the same name (error).**
Hint: Rename one of the definitions, or merge them into one.

The second definition is ignored. (A references domain built in code, with two definitions of one name,
gets this code too, with the message "Namespace '...' already contains a definition named '...'".)

### REF-002

**More than one `scope T { }` block for the same type in a references definition (error).**
Hint: Merge the blocks into one.

### REF-003

**More than one `in T { }` block for the same type in a references definition (error).**
Hint: Merge the blocks into one.

```agl
in Connection { property source refers-to Circle }
in Connection { property target refers-to Circle }   // REF-003
```

### REF-004

**More than one `type-union` with the same name in a references definition (error).**
Hint: Rename one of them, or merge them.

```agl
type-union Shape = Circle|Square
type-union Shape = Circle          // REF-004
```

### REF-005

**More than one `global-prefix` in a references definition (error).**
Hint: Keep one `global-prefix`.

### REF-006

**An empty `global-prefix` (error).**
Hint: Give a non-empty prefix, or remove the `global-prefix`.

### REF-007

**More than one `globally-identify` for the same type in a references definition (error).**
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

A references definition whose qualified name is no types namespace is not an error: its lines find their types through the imports
(see [the references DSL](../dsl/references.md#example)).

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

**`refers-to entry` is used for a type that is looked up through the identity index (error).**
Hint: Use one of them.

A type with a `globally-identify` (and no `refer-to` line) is looked up through the identity index, which has no scope items and so no entries.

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

**`from` is used for a type that is looked up through the identity index (error).**
Hint: Remove the `from`: a global identity is not looked up in scopes.

### REF-023

**No longer reported.** It was raised for `by global-identifier`, which is gone: `refers-to T` finds a `globally-identify`
type through the identity index by itself (see [Lookup](../dsl/references.md#lookup)). See REF-072 and REF-073.

### REF-024

**A global identity used to look up references reads a reference (error).**
Hint: Read the written name of the reference with `&p.reference` instead.

A `globally-identify` identity used by `refers-to T` is known only after the references it reads are resolved, so it cannot be
used to find them.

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

**A `refer-to` expression reads the object's own `$identity` (error).**
Hint: Use the object's properties, or the '$identity' of another object such as its owner (see 'Identity' in the references documentation).

```
refer-to Circle by $self.$identity
```

An `identify` or `globally-identify` line that reads `$identity` at all is REF-064.
See [Identity](../dsl/references.md#identity).

### REF-048

**Identities hold each other's objects in a circle (error).**
Hint: Break the circle: let one of the identities read a value of the other object, such as its name (see 'Identity' in the references documentation).

```
identify A by other   // other: B
identify B by other   // other: A
```

The identity of `A` holds a `B`, whose identity holds an `A`: neither can be computed first, so those objects have no identity.
Checked by type. See [Identity](../dsl/references.md#identity).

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

`circle c circle c` (two circles named `c` in the same scope), where `Circle` has only a lookup name (`refer-to Circle by name`).
When both elements have an identity (`identify Circle by name`), two with equal identities are duplicates, [REF-077](#ref-077), instead.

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
Also raised when no object of a `globally-identify` type has that global identity.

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

## Identity definitions

These are found when the references definition is checked (identity design rules 1 to 3). See [Identity](../dsl/references.md#identity).

### REF-060

**An identity is given to a `value` type or a singleton (error).**
Hint: Use content equality: values of a 'value' type compare by their content (see 'Identity' in the references documentation).

### REF-061

**A type has `idn` properties and an identity line that is not exactly those properties (error).**
Hint: Write one of them: the 'idn' properties, or the line (see 'Identity' in the references documentation).

With `data Keyed { constructor(val idn a: String, val idn b: String) }`, `identify Keyed by List(a, b)` is fine, `identify Keyed by a` is not.
A subtype that adds an `idn` property must repeat the line with all of them.

### REF-062

**A type inherits two different identity definitions (error).**
Hint: Declare an identity on the type itself (see 'Identity' in the references documentation).

`data Both : Named, Coded` with `identify Named by name` and `identify Coded by code`: write `identify Both by ...`.

### REF-063

**A type is identified by different expressions (error).**
Hint: Use one expression per type (see 'Identity' in the references documentation).

For example in two `scope` blocks, or by `identify` and `globally-identify` together. Other names to find it by go on `refer-to` lines.

### REF-064

**An identity reads `$owner`, `$container`, `$identity`, `$qualifiedIdentity`, `$qualifiedPath` or a reference itself (`&p`) (error).**
Hint: Read a 'val' set when the object is built, or 'target.name' instead of '&target' (see 'Identity' in the references documentation).

An identity is fixed when the object is built. To find an object by such a value, use a `refer-to` line.

### REF-065

**An identity reads an association-owned end (error).**
Hint: Read a class-owned end set when the object is built (see 'Identity' in the references documentation).

### REF-066

**An identity reads a `var` property of a supplied type (error).**
Hint: Make the property 'val': it is part of the identity and cannot change after the object is built (see 'Identity' in the references documentation).

Properties made from the grammar become `val` instead. To find an object by a `var`, use a `refer-to` line.

The same check applies inside an agl method that the identity calls, and inside every method that method calls: the message names the methods on the way (for example `'$self.label()' calls method 'A.label', which reads 'note'`).
A method written in Kotlin is not checked: its writer must make sure it gives the same result each time and reads only what an identity may read.

### REF-067

**An identity line makes a grammar property `val` that a replaced or extended type has as `var` (error).**
Hint: Put the 'identify' line in the base language's references file (see 'Identity' in the references documentation).

### REF-068

**An identity holds an object that its own object contains (error).**
Hint: Read a value of the contained object instead, such as its name (see 'Identity' in the references documentation).

With `data Box { cmp val part: Part }`, `identify Box by part` is an error; `identify Box by part.name` is fine.

### REF-069

**A `globally-identify` value can be `$nothing` (error).**
Hint: Read non-null properties, or give a default (see 'Identity' in the references documentation).

### REF-070

**An identity holds an object that has an identity (warning).**
Hint: Read its name instead of the object (see 'Identity' in the references documentation).

The object is compared by its qualified identity, so the identity is known only when that object's is.

### REF-071

**A part of an identity can be `$nothing` (warning).**
Hint: Give the property a default, or read a non-null one (see 'Identity' in the references documentation).

An object whose part is `$nothing` has no identity: it equals only itself and is never a duplicate.

## Lookup

These are found when the references definition is checked (identity design rule 9). See [Lookup](../dsl/references.md#lookup).

### REF-072

**`refers-to T` where neither `T` nor a subtype has an identity or a `refer-to` line (error).**
Hint: Write 'identify T by ..' or 'refer-to T by ..' (see 'Lookup' in the references documentation).

Nothing could be found by such a reference: objects are found by names that an `identify` or `refer-to` line gives them.

### REF-073

**`refers-to T` finds `T` by its identity, but that identity is not exactly one String, or reads a reference (error).**
Hint: Write 'refer-to T by name' (see 'Lookup' in the references documentation).

With `identify Table by List(schema, name)`, `property table refers-to Table` cannot match the written text against the identity; write
`refer-to Table by name`, or `property table refers-to Table by name`. An identity that reads a reference is known only after resolution.

### REF-074

**A subtype's own identity, searched by `refers-to T`, is not exactly one String (warning).**
Hint: Write a 'refer-to' line for the subtype (see 'Lookup' in the references documentation).

Objects of that subtype are not found by their identity.

### REF-075

**`refers-to T by e` where `e` does not give a String (error).**
Hint: Let 'e' give the name the reference is written with, a String (see 'Lookup' in the references documentation).

### REF-076

**A stored Set holds two different objects that are `==` (error).**
Hint: Two different objects in the Set are '==' (equal identity): hold them in a List, give them a distinguishing identity, or use a 'value' type (see 'Identity' in the references documentation).

```
identify Cls by name
identify Link by target.name
```

With a `Set<Link>` built when the sentence is read, two links to the same `Cls` have no identity yet (it reads a reference), so the Set holds both.
Once the references are resolved, both have the identity `['A']`. The Set is not changed: it keeps both links, and reading it is the error EXP-161.
At the end of the semantic analysis each such Set is reported, naming the property that holds it. See [Identity](../dsl/references.md#identity).

### REF-077

**Two different objects have the same identity (error).**
Hint: Make the identity or its parent distinguish them (see 'Identity' in the references documentation).

```
identify State by name
```

Two states `X` in the same parent are duplicates. The parent is the nearest owner whose type has an identity; owners whose type has none do not count,
so two states `X` in two regions of one state are duplicates too, unless the region gets an identity (`identify Region by name`).
A type with a `globally-identify` line is unique in the whole domain: two files that each declare the same one are duplicates.
Only the outermost pair is reported: when two parents are duplicates, their children with equal identities are not reported again.
Objects of a `shared` type (rule 8) with the same runtime type are parts of one object, not duplicates.
This error replaces REF-032 for types that have an identity. See [Identity](../dsl/references.md#identity).

### REF-078

**An object of another sentence held an object of a sentence that was parsed again or dropped, at a place that cannot be empty (error).**
Hint: Refer to the object by name, so that it is found again in the new sentence, or make the property nullable (see 'Domains' in the references documentation).

```
data Car { ref var engine: Engine }
```

A transform or an m2m run set `engine` of a car in file B to an engine of file A, without a written name. When file A is parsed again its old
engine goes, and `engine` holds nothing: the car is reported. A name (`refer-to Engine by name`, written in file B) is looked up again in the new
file A instead. See [Domains](../dsl/references.md#domains).

### REF-079

**An identity creates an object that is not of a `value` type (error).**
Hint: An identity must equal itself when computed again; use a value type (see 'Identity' in the references documentation).

```
// types: data Key { constructor(val a: String, val b: String) }
identify Edge by Key(a := from.name, b := to.name) { }
```

An identity is computed again at the end of a step, and a new `data` object is a different object each time, so the identity would never
equal itself. A `value` object is compared by its content. The same holds inside an agl method that the identity calls. Use a `value` type, a
tuple or a `List`. See [Identity](../dsl/references.md#identity).

## Extending references definitions

See [Extending references definitions](../dsl/references.md#extending-references-definitions).

### REF-080

**A references definition named after `:` is not found (error).**
Hint: Check the qualified name, and that the language defining it is registered (see 'Extending references definitions' in the references documentation).

```agl
namespace example
    references More : Base { }   // REF-080 if no 'example.Base' is in the text or registered
```

### REF-081

**A references definition named after `:` is found more than once (error).**
Hint: Give the definitions different qualified names (see 'Extending references definitions' in the references documentation).

Found in the text and in a registered language, or in two registered languages. A registered definition is never hidden by one of the text.

### REF-082

**A references definition extends itself, directly or through others (error).**
Hint: Remove one of the extensions that make the cycle (see 'Extending references definitions' in the references documentation).

```agl
references A : B { }
references B : A { }   // REF-082
```

### REF-083

**A line has the key of an inherited line but is not marked `override` (error).**
Hint: Mark the line 'override' to replace the inherited one (see 'Extending references definitions' in the references documentation).

```agl
references Base { identify Circle by name }
references More : Base { identify Circle by id }   // REF-083, write 'override identify Circle by id'
```

### REF-084

**A line marked `override` replaces no inherited line (error).**
Hint: Remove 'override' (see 'Extending references definitions' in the references documentation).

### REF-085

**Two extended definitions give different lines with the same key (error).**
Hint: Write an 'override' line with that key (see 'Extending references definitions' in the references documentation).

```agl
references A { identify Circle by name }
references B { identify Circle by id }
references C : A, B { }   // REF-085, add 'override identify Circle by ...'
```

Also raised when several definitions of a text are extended by no other and no target is named: the language uses their union.

### REF-086

**`override` on a whole `scope` or `in` block, or on a line without a key (error).**
Hint: Put 'override' on the single lines that replace inherited ones (see 'Extending references definitions' in the references documentation).

### REF-087

**A new line takes over from an inherited line with another key, for a type of the extended language (warning).**
Hint: Mark the line 'override' if it is meant (see 'Extending references definitions' in the references documentation).

For example a `refer-to Usage` in the extending definition, where the extended definition has `refer-to Element` and `Usage` is a subtype of `Element`;
or a `refer-to` over an inherited `identify`, or a line in a scope over an inherited top-level line.

### REF-088

**A line gives a target to a property of a shared type that is not a `ref` property of a wide enough type (error).**
Hint: Make the property 'ref', of a type the targets conform to, in the base language (see 'Extending references definitions' in the references documentation).

The types of an extended language are shared read-only, so the extending references cannot change a property into a reference.

### REF-089

**The target references definition named in the configuration is not found (error).**
Hint: Name a references definition of the language's references text (see 'Extending references definitions' in the references documentation).

The target is named by `crossReference:` in `language.agl-opt`, or by `targetCrossReferenceName(..)`.

### REF-090

**A references definition extends one that has errors (error).**
Hint: Correct the errors of the extended definition first (see 'Extending references definitions' in the references documentation).

### REF-091

**A types namespace of an extended definition of another language is also defined by this language (error).**
Hint: Remove this language's copy of the namespace: the extended language's types are shared (see 'Extending references definitions' in the references documentation).

### REF-092

**Two lines of one references definition have the same key (error).**
Hint: Remove one of them, or merge them (see 'Extending references definitions' in the references documentation).

```agl
identify Circle by name
identify Circle by name   // REF-092
```

A duplicate that an older check already reports is not reported again: two 'property' lines for one property in one block (REF-015),
two 'type-union' of one name (REF-004), two 'globally-identify' lines (REF-007), two identity lines with different expressions (REF-063).
