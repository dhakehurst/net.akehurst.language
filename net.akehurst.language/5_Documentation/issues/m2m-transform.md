# M2M transform issue codes (M2M)

Issues found in an m2m transform definition (M2M-001..) and when a transform is run (M2M-101..)
(see [the m2m transform DSL](../dsl/m2m-transform.md)). The code and hint of each are defined in `M2mTransformIssues`
(`agl-processor/src/commonMain/kotlin/m2mTransform/processor/M2mTransformIssues.kt`). See [Issue codes](README.md).
An issue found in an expression of a rule is reported as `In rule 'R' of transform 'T': ...` and keeps the code and hint
of that expression issue ([EXP](expressions.md)).

The examples are rules of this transform, checked by `test_Doc_M2mTransformIssues`:

```agl
namespace example
transform ShapesToDrawing(s:Shapes, d:Drawing) {
  import-types shapes
  import-types drawing
  // the rules
}
```

with the types domains `Shapes` and `Drawing` given in the sentence context:

```
namespace shapes
  import std
  data Circle { name: String  radius: Integer  tags: List<String> }
  data Square { name: String }
  data Picture { circle: List<Circle>  square: List<Square> }
```

```
namespace drawing
  import std
  data Disc { label: String  size: Integer }
  data Label { text: String }
  data Sheet { disc: List<Disc>  mark: Set<Disc> }
```

Where an example is a whole rule, it changes one thing in this rule:

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := n  size := 1 }
}
```

### M2M-001

**Semantic analysis without a sentence context (warning).**
Hint: Give a sentence context in the semantic analysis options, or switch semantic analysis off.

The types domains of the domain parameters are found in the sentence context, so without one nothing can be checked.

### M2M-002

**The types domain of a domain parameter is not in the sentence context (error).**
Hint: Add the types domain to the sentence context, or correct the name.

```agl
transform ShapesToDrawing(s:Shape, d:Drawing) { ... }
```

The sentence context has `Shapes`, not `Shape`.

### M2M-003

**The name given for a domain parameter is in the sentence context, but is not a types domain (error).**
Hint: none.

### M2M-004

**A rule extends a rule that is not found (error).**
Hint: Check the name of the extended rule.

See [Extending rules](../dsl/m2m-transform.md#extending-rules).

### M2M-005

**A rule uses a domain that is not a domain parameter of its transform (error).**
Hint: Use one of the domains listed in the message, or add a domain parameter to the transform.

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain x disc:Disc := Disc() { label := n  size := 1 }
}
```

### M2M-006

**A namespace defines two transforms of the same name (error).**
Hint: Rename one of them, or merge them.

The first one is kept.

### M2M-007

**A property template names a property that the type does not have (error).**
Hint: Use one of the properties listed in the message.

```agl
top mapping CircleToDisc {
  domain s c:Circle { title == n }
  domain d disc:Disc := Disc() { label := n  size := 1 }
}
```

### M2M-008

**`&p == ...` for a property that is not declared `ref` (error).**
Hint: Write the template without '&'.

```agl
top mapping CircleToDisc {
  domain s c:Circle { &name == n }
  domain d disc:Disc := Disc() { label := n  size := 1 }
}
```

`&` is about the reference of a `ref` property.

### M2M-009

**`&p == ...` with an object template (error).**
Hint: Write the template without '&' to match the referred object.

`&p == ...` matches the reference (a name or a reference) of a `ref` property, and `p == T { ... }` the referred object.

### M2M-010

**The type of an object to create is not in the domains of the transform (error).**
Hint: none.

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Dot() { label := n }
}
```

### M2M-011

**A property assignment of a created object names a property that the type does not have (error).**
Hint: Use one of the properties listed in the message.

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := n  size := 1  colour := 'red' }
}
```

### M2M-012

**A variable is used but never bound (error).**
Hint: Bind it in a template (e.g. 'name == v'), as a rule parameter, or with a 'when' or 'where' call.

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := nn  size := 1 }
}
```

### M2M-013

**A value for a target object is, or holds, an object of a source domain (error).**
Hint: Create target objects instead, e.g. with 'map'.

A target object must not hold source objects. This is checked when the transform is checked, and again when it is run.

### M2M-014

**A value whose type does not conform to the type it is given to (error).**
Hint: none.

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := n  size := n }
}
```

### M2M-015

**A relation cannot be enforced towards a domain (warning; an error when the transform is run in that direction).**
Hint: none.

The message says which variables could not be found. A rule meant to go one way only is written as a mapping (see [Directions a relation cannot be enforced towards](../dsl/m2m-transform.md#directions-a-relation-cannot-be-enforced-towards)).

### M2M-016

**A `when` or `where` clause calls a rule that is not found (error).**
Hint: Check the name of the called rule.

See [Calling rules](../dsl/m2m-transform.md#calling-rules).

### M2M-017

**A rule call gives a domain that the called rule does not have (error).**
Hint: none.

### M2M-018

**A rule call gives a parameter that the called rule does not have (error).**
Hint: none.

### M2M-019

**A transform extends a transform that is not found (error).**
Hint: Check the name, or add the extended transform to the sentence context.

See [Extending transforms](../dsl/m2m-transform.md#extending-transforms).

### M2M-020

**A rule inherited from another transform uses a type that is not in the domains of the extending transform (error).**
Hint: none.

See [Extending a library transform](../dsl/m2m-transform.md#extending-a-library-transform).

### M2M-021

**A rule inherited from another transform uses a property that the extending transform's type does not have (error).**
Hint: none.

### M2M-022

**A rule inherited from another transform uses a property whose type, in the extending transform's domain, does not conform (error).**
Hint: none.

### M2M-023

**An object template has more than one template for a property (error).**
Hint: Combine them into one template.

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n  name == m }
  domain d disc:Disc := Disc() { label := n  size := 1 }
}
```

### M2M-024

**A rule call gives a parameter more than once (error).**
Hint: Give each parameter once.

### M2M-025

**A rule call gives a domain more than once (error).**
Hint: Give each domain once.

### M2M-026

**A transform has a domain parameter more than once (error).**
Hint: Rename or remove one of them.

### M2M-027

**A transform defines two rules of the same name (error).**
Hint: Rename one of them, or merge them.

The first one is kept.

### M2M-028

**A rule declares a parameter more than once (error).**
Hint: Rename or remove one of them.

### M2M-029

**A rule gives a domain more than once (error).**
Hint: Give each domain once.

### M2M-030

**A rule declares a pivot more than once (error).**
Hint: Rename or remove one of them.

### M2M-031

**A transform-test has a domain parameter more than once (error).**
Hint: Rename or remove one of them.

### M2M-032

**A transform-test has two test-cases of the same name (error).**
Hint: Rename one of them.

### M2M-033

**A test-case gives a domain more than once (error).**
Hint: Give each domain once.

### M2M-034

**A transform extends itself, directly or through others (error).**
Hint: Remove one of the 'extends' that make the cycle.

### M2M-035

**A transform extends a transform with different domains (error).**
Hint: Give the transform the same domain parameters as the one it extends.

### M2M-036

**A rule is marked `override`, but no rule of that name is inherited (error).**
Hint: Remove 'override', or correct the rule name.

```agl
override top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := n  size := 1 }
}
```

### M2M-037

**A rule replaces an inherited rule of the same name without `override` (error).**
Hint: Mark the rule 'override', or rename it.

### M2M-038

**A property template gives a value of the wrong sort for a `ref` property (error).**
Hint: none.

`&p == ...` is about the reference (a name, a ReferenceKey or a reference), `p == ...` about the referred object; the message says which is wrong and what to write instead.

### M2M-039

**`when` or `where` in a table rule (error).**
Hint: Write the rule as a relation or mapping to use 'when' or 'where'.

See [table](../dsl/m2m-transform.md#table).

### M2M-040

**A namespace defines two transform-tests of the same name (error).**
Hint: Rename one of them, or merge them.

The first one is kept.

### Collection templates with combined parts

The examples of M2M-041 to M2M-047 change one thing in these rules
(see [Combining parts](../dsl/m2m-transform.md#combining-parts-of-a-collection)):

```agl
top relation PictureSheet {
  domain s p:Picture { circle == cs  square == sq }
  domain d sh:Sheet { disc == [ cd:... & sd:... ] }
  where {
    relate all CircleDisc { s := cs  d := cd }
    relate all SquareDisc { s := sq  d := sd }
  }
}
relation CircleDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc { label == n  size == 1 }
}
relation SquareDisc {
  domain s q:Square { name == n }
  domain d disc:Disc { label == n  size == 2 }
}
relation SquareLabel {
  domain s q:Square { name == n }
  domain d l:Label { text == n }
}
```

### M2M-041

**A segment of a collection template is given by more than one `where` call (error).**
Hint: Give each call its own segment, e.g. '[ a:... & b:... ]', so the template says how the parts combine.

```agl
relate all SquareDisc { s := sq  d := cd }
```

`cd` is given by both calls. Calls that should share a collection each get a segment, and `&`, `|` or `,` says how the segments make up the collection.

### M2M-042

**`,` joins parts of a template on an unordered collection (error).**
Hint: Use '&' (partition) or '|' (union): an unordered collection has no order to concatenate in.

```agl
domain d sh:Sheet { mark == [ cd:..., sd:... ] }
```

`mark` is a `Set`.

### M2M-043

**Where one part of a `,` ends and the next starts cannot be determined (error).**
Hint: Give the segments to 'where' calls, or put a member template between them.

```agl
domain d sh:Sheet { disc == [ (cd:... & sd:...) | (x:..., y:...) ] }
```

`x` and `y` are not given by calls, so any split of the elements between them would do.
A segment given by a call holds the elements its rule's template matches, and a member template fixes one element, so either determines the split.

### M2M-044

**More than one part of an `&` or `|` group can hold the remaining elements (error).**
Hint: Keep one remainder segment ('...') in the group.

```agl
domain d sh:Sheet { disc == [ cd:... & sd:... & x:... & ... ] }
```

`x` and `...` are not given by calls: an element that no call matches could be in either.

### M2M-045

**Two parts of a `,` or `&` may match the same element (warning).**
Hint: Make the called rules' templates exclusive (e.g. different literal values of a property), or use '|' if an element may be in both parts.

```agl
relation SquareDisc {
  domain s q:Square { name == n }
  domain d disc:Disc { label == 'sq_' + n }
}
```

The templates of `CircleDisc` and `SquareDisc` now both match a `Disc` of size 1 whose label starts with `sq_`, but neither accepts every disc the other accepts
(that would be [M2M-127](#m2m-127)). If an element is matched by both when the transform runs, that is [M2M-107](#m2m-107).
Templates are exclusive when they have different types that are not subtypes of each other, or give values for the same property that cannot be equal: different literals, or strings that start with different literals (`'p_' + n` and `'r_' + t`). For an abstract rule, the rules that extend it are compared.
A side that only constructs (`:=`) is compared by its constructed type and the literal values it gives (DP60a).

### M2M-046

**The rule that gives a segment has a domain type that does not conform to the collection's element type (error).**
Hint: Call a rule whose domain type is the collection's element type, or a subtype of it.

```agl
relate all SquareLabel { s := sq  d := sd }
```

`SquareLabel` makes a `Label`, but `disc` holds `Disc`.

### M2M-047

**A segment is given by a call that is not `all` (error).**
Hint: Use 'relate all' or 'map all': a segment holds a list of elements.

```agl
relate SquareDisc { s := sq  d := sd }
```

### M2M-048

**A simple type name is the name of types in more than one namespace (error).**
Hint: Write the qualified name of the type, or name only one of its namespaces with 'import-types'.

A simple type name (of a domain variable, a constructor, `is`, `as`, a rule parameter or a pivot) means the type
of a namespace named with `import-types`. If no such namespace has it, it means the type of any namespace of the
types domain (`std` last). In both cases it must be the name of one type only.
If `Drawing` also had a namespace `sketch` with a type `Disc`, and the transform also had `import-types sketch`:

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := n  size := 1 }
}
```

Write `drawing.Disc`, or remove `import-types sketch`. Object templates are an exception: a simple name in a
template is seen from the namespace of the domain variable's type (its own types, then the namespaces it imports).

### M2M-049

**No longer reported.**

It warned that a segment was given only by mappings that construct that side. Since 30 December 2026 a side that only constructs
accepts the objects of the constructed type with the literal values it gives (see [Combining parts](../dsl/m2m-transform.md#combining-parts-of-a-collection)),
so its elements are found in its part when checking. Two segments that cannot be told apart are now [M2M-127](#m2m-127).

### M2M-050

**The bounds of an `all[min..max]` call are not valid (error).**
Hint: Write the bounds as [min..max] with 0 <= min <= max and max >= 1, or [min..*] (see 'Bounded collection calls' in the m2m documentation).

```agl
top relation PictureSheet {
  domain s p:Picture { circle == cs }
  domain d sh:Sheet { disc == ds }
  where { relate all[2..1] CircleDisc { s := cs  d := ds } }
}
relation CircleDisc { domain s c:Circle { name == n }  domain d disc:Disc { label == n  size == 1 } }
```

`min` must be 0 or more, and `max` at least `min` and at least 1 (or `*`). See [Bounded collection calls](../dsl/m2m-transform.md#bounded-collection-calls).

### M2M-051

**A table row is never used towards a domain (warning).**
Hint: Remove the row, or change its values; the first row with the source values wins (see 'Tables' in the m2m documentation).

```agl
table SizeName {
  domain s :String   domain d :String
  values '5'  to  'small'
  values '5'  to  'tiny'
}
```

The first row with the source values is used, so towards `d` the second row is never used for `'5'`. See [table](../dsl/m2m-transform.md#table).

### M2M-052

**A rule that extends another omits a property template of the extended rule's template (warning).**
Hint: Repeat the property template in the extending rule, or extend an abstract rule (see 'Extending rules' in the m2m documentation).

```agl
relation CircleDisc { domain s c:Circle { name == n }  domain d disc:Disc { label == n  size == 1 } }
relation BigCircleDisc : CircleDisc { domain s c:Circle { name == n  radius == 10 }  domain d disc:Disc { label == n } }
```

Where `BigCircleDisc` is chosen instead of `CircleDisc`, only its own templates are checked or applied, so `size == 1` is not. See [Extending rules](../dsl/m2m-transform.md#extending-rules).

### M2M-053

**Two members of one `&` or `|` group can match the same element (warning).**
Hint: Make the member templates exclusive (e.g. different literal values of a property) if only one split is meant (see 'Members in & and |' in the m2m documentation).

```agl
top relation PictureSheet {
  domain s p:Picture { circle == cs }
  domain d sh:Sheet { disc == [ x:Disc { } & y:Disc { } & ... ] }
}
```

Each member takes one element and every split is tried, so each way of choosing `x` and `y` is a binding. See [Members in & and |](../dsl/m2m-transform.md#members-in--and-).

### M2M-054

**A `related` / `mapped` call is used where it may not stand.**
Hint: Combine the call with other conditions only by 'and', 'or', 'not' and parentheses, in a 'when' (see 'Boolean when' in the m2m documentation).

```agl
top relation CircleDiscSize {
  domain s c:Circle { radius == z }
  domain d disc:Disc { size == z }
  when { (related CircleDisc { s := c  d := disc }) == true }
}
```

A call is a condition of a `when`: write `when { related CircleDisc { s := c  d := disc } }`. See [Boolean when](../dsl/m2m-transform.md#boolean-when).

### M2M-055

**The `when` clauses of rules depend on each other through `not` (warning).**
Hint: Make sure no binding can wait on its own answer through 'not': e.g. the rules only ask about objects of other levels (see 'Boolean when' in the m2m documentation).

```agl
top relation Big {
  domain s c:Circle { name == n }
  domain d disc:Disc { label == n  size == 1 }
  when { not related Small { s := c  d := x } }
}
top relation Small {
  domain s c:Circle { name == n }
  domain d disc:Disc { label == n  size == 0 }
  when { not related Big { s := c  d := y } }
}
```

For a circle, `Big` applies only if `Small` does not, and `Small` only if `Big` does not, so neither answer can be given: both bindings get an error when the transform runs. See [Boolean when](../dsl/m2m-transform.md#boolean-when).

### M2M-056

**A `when` reached through `where` may ask about another binding of its own unit (warning).**
Hint: Ask only about bindings outside the unit, or about the rules on the way down that called it; move the condition to the 'when' of the calling rule otherwise (see 'Waiting' in the m2m documentation).

```agl
top mapping PictureToSheet {
  domain s p:Picture { circle == cs }
  domain d sh:Sheet := Sheet() { disc := ds  mark := ms }
  where {
    map all CircleToDisc { s := cs  d := ds }
    map all CircleToMark { s := cs  d := ms }
  }
}
mapping CircleToDisc { domain s c:Circle { name == n }  domain d disc:Disc := Disc() { label := n  size := 1 } }
mapping CircleToMark {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := n  size := 0 }
  when { mapped CircleToDisc { s := c } }
}
```

`CircleToDisc` for a circle is built by the same unit as `CircleToMark` for that circle, beside it: whether the call holds would depend
on the order of the `where` calls. When the transform runs, such a call is an error (M2M-111).
See [Waiting](../dsl/m2m-transform.md#waiting).

### M2M-057

**A relation without pivots does not set the `idn` properties of its target type (warning).**
Hint: Set the 'idn' properties in the template, or give the relation pivots (see 'Updating existing targets' in the m2m documentation).

```agl
top relation CircleToKey {
  domain s c:Circle { name == n }
  domain d k:Key { text == n }
}
```

with `data Key { constructor(val idn code: String) var text: String? }`. Enforcing the relation again on its own result looks for the existing partner
by the `code` the template would give, which it does not give, so the partner may not be found and a second object may be built.
See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-058

**A rule call does not give every domain of the called rule (error).**
Hint: Give every domain of the called rule; use a new variable to bind the partner, or '$something' if any partner will do (see 'Calling rules' in the m2m documentation).

```agl
top mapping CircleToCopy {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := 'copy'  size := 0 }
  when { mapped CircleToDisc { s := c } }
}
```

The call of `CircleToDisc` gives no value for domain `d`. Write `d := x` to bind the disc found, or `d := $something` to ask only whether
there is one. See [when](../dsl/m2m-transform.md#when).

### M2M-059

**A variable given for a domain of a call is bound by the call and used nowhere else (warning).**
Hint: Use the variable elsewhere, or write '$something' if any partner will do (see 'Calling rules' in the m2m documentation).

```agl
top mapping CircleToCopy {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := 'copy'  size := 0 }
  when { mapped CircleToDisc { s := c  d := x } }
}
```

`x` is used only here; it may be a typo for a variable used elsewhere. See [when](../dsl/m2m-transform.md#when).

### M2M-060

**`$something` is used other than as the value of a domain in a rule call (error).**
Hint: Use '$something' only as the value of a domain in a rule call (see 'Calling rules' in the m2m documentation).

```agl
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := $something  size := 0 }
}
```

See [Calling rules](../dsl/m2m-transform.md#calling-rules).

### M2M-061

**A call in a mapping would have to find a value for a source domain of the mapping (error).**
Hint: Give a value for each source domain of the call; only the mapping's target domain may be found by the call (see 'Calling rules' in the m2m documentation).

```agl
top mapping CircleToCopy {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := 'copy'  size := 0 }
  when { mapped CircleToDisc { s := $something  d := disc } }
}
```

The mapping goes only towards `d`, so the value for `s` must be given, not found. See [Calling rules](../dsl/m2m-transform.md#calling-rules).

### M2M-101

**The type of a domain of a rule is not resolved; the rule is not run (error).**
Hint: none.

Checking the transform reports why the type is not resolved.

### M2M-102

**The direction asked for is not a domain of the transform (error).**
Hint: Give one of the transform's domain names as the direction.

### M2M-103

**The type of an object template is not resolved (error).**
Hint: none.

### M2M-104

**An object template whose type is not a data type or value type (error).**
Hint: none.

Only data and value types can be created.

### M2M-105

**A collection template is matched against an existing collection (error).**
Hint: none.

This is not supported yet.

### M2M-106

**An unnamed element of a collection template has property templates (error).**
Hint: Name the element.

This is not supported yet. See [Collection templates](../dsl/m2m-transform.md#collection-templates).

### M2M-107

**An element of a collection is matched by more than one part of an `&` or `,` (error).**
Hint: Make the called rules' templates exclusive, or use '|' if an element may be in several parts.

In `disc == [ cd:... & sd:... ]` each disc must be in exactly one of `cd` and `sd`. When the templates of the two calls both match a disc,
which part it is in cannot be decided, so the relation is not checked. [M2M-045](#m2m-045) warns of this when the transform is checked.

### M2M-108

**A relation cannot be checked towards a domain, because its `when` uses a variable that has no value there (error).**
Hint: In the 'when', use only values of the other domains, or check only the directions where it can be evaluated.

The `when` is evaluated before the checked domain is matched, so its variables must come from the other domains. The relation is
skipped in that direction. The same holds for a call that would have to find a value for a domain that is a source in that direction
(`$something`, or a variable nothing else binds, given for it; see [Calling rules](../dsl/m2m-transform.md#calling-rules)).
See [A `when` that cannot be checked in a direction](../dsl/m2m-transform.md#a-when-that-cannot-be-checked-in-a-direction).

### M2M-109

**Source values of a call that the called rule's source templates do not match; they are skipped (warning).**
Hint: If these values should be related, change the called rule's source templates; otherwise filter them out before the call (see 'Calls whose source does not match' in the m2m documentation).

```agl
top relation PictureSheet {
  domain s p:Picture { shape == ss }
  domain d sh:Sheet { disc == ds }
  where { relate all CircleDisc { s := ss  d := ds } }
}
relation CircleDisc { domain s c:Circle { name == n }  domain d disc:Disc { label == n } }
```

A shape that is not a `Circle` is skipped, when enforcing and when checking, as one for which the rule's `when` does not hold would be.
See [Calls whose source does not match](../dsl/m2m-transform.md#calls-whose-source-does-not-match).

### M2M-110

**Under `not`, a call in a `when` waits for bindings that wait only for each other; the binding is not applied (error).**
Hint: Break the circle: make the rules ask only about objects that do not depend on their own answer (see 'Waiting' in the m2m documentation).

```agl
top mapping A { domain s c:Circle { name == n }  domain d disc:Disc := Disc() { label := 'a' }  when { not mapped B { s := c } } }
top mapping B { domain s c:Circle { name == n }  domain d disc:Disc := Disc() { label := 'b' }  when { not mapped A { s := c } } }
```

Whether `A` applies to a circle depends on whether `B` does, and the other way round, both through `not`. The semantic analysis
warns about such rules (M2M-055); the error is given for each binding that really waits like this.
See [Waiting](../dsl/m2m-transform.md#waiting).

### M2M-111

**A `when` asks about a binding that its own unit builds beside it or later (error).**
Hint: Ask only about bindings outside the unit, or about the rules on the way down that called it; move the condition to the 'when' of the calling rule otherwise (see 'Waiting' in the m2m documentation).

The example of M2M-056 gives this error when it runs. See [Waiting](../dsl/m2m-transform.md#waiting).

### M2M-112

**At the end of an enforce, a `when` gives another answer, or binds another value, than when it was used (error).**
Hint: A later step changed what the 'when' asked about; make the rules that build those objects independent of this answer (see 'Waiting' in the m2m documentation).

A binding that asks waits while its answer can still change, so this is a last safety check: it names the `when` whose answer
the result no longer supports. See [Waiting](../dsl/m2m-transform.md#waiting).

### M2M-113

**More than one existing object corresponds to the object to enforce (error).**
Hint: Remove the duplicates from the target model, or make the identity of the type more specific (see 'Updating existing targets' in the m2m documentation).

Two objects of the target model have the identity, the `idn` values or the pivot values of the binding's target, so enforce cannot choose which to update;
nothing is applied for the binding. Of several objects with the pivot values, one that already matches the whole template is the partner (nothing changes);
the error is given when none or more than one of them does. See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-114

**The object with the identity of the object to enforce exists, but in another place (error).**
Hint: Move the object in the target model to the place the rule gives it, or change the rule (see 'Updating existing targets' in the m2m documentation).

E.g. with `scope Schema { identify Table by name }`, a rule sets a Table `T` in the `table` property of Schema `S`, but the target model has the Table `T`
of `S` in its `archived` property. Enforce neither moves it nor adds a second Table with the same identity.
See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-115

**The identity of the object to enforce, or of an existing object it could correspond to, cannot be computed (error).**
Hint: Give the template the values the identity reads, as constructor arguments, and its place (see 'Updating existing targets' in the m2m documentation).

An identity that is not known is not the same as no identity: enforce does not fall back to the `idn` values or pivots, and does not add an object,
because the object may exist. E.g. the identity reads a property the template sets only after construction, or the owner of an existing Kotlin object
cannot be found. See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-116

**An existing object with the identity or `idn` values of the object to enforce does not fit the template, and the deletion switch is off (error).**
Hint: Turn the deletion switch on, so that the object is replaced, or change the type of the object in the target model, or the rule (see 'Updating existing targets' in the m2m documentation).

E.g. the template builds a `Part` named `x`, and the target model has a `Port` named `x` with the same identity, where `Port` is a supertype of `Part`.
It is also given when an object has the `idn` values of the object to enforce but another identity.
See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-117

**The existing partner differs in a `val` property (error).**
Hint: Declare the property 'var', or remove the object from the target model so that it is built again (see 'Updating existing targets' in the m2m documentation).

A `val` property of an existing object is not changed: the object is left unchanged and nothing more is applied for the binding.
A `val` that has an initialiser is never set by a template, also on an object the binding builds: a template value other than the initialiser's is
this error (where the value is known before the build, nothing is built). Give the constructor values that make the initialiser give that value.
See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-118

**Two bindings want different values for the same property of the same object (error).**
Hint: Make the rules give the same value, or give the objects different identities (see 'Updating existing targets' in the m2m documentation).

E.g. `circle c r 5 circle c r 6` with the example of [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets): both circles give
the Disc `c`, one with size `5`, the other with size `6`. The later binding is not applied.

### M2M-119

**An object of the given target model corresponds to no binding of the transform (warning).**
Hint: Remove the object from the target model if it is not wanted (see 'Updating existing targets' in the m2m documentation).

The object is kept (the deletion switch is off, the default). See [Unmatched targets and the deletion switch](../dsl/m2m-transform.md#unmatched-targets-and-the-deletion-switch).

### M2M-120

**Two data objects equal by their `idn` properties, or the same object twice, are built into one `Set` (error).**
Hint: Build one object for the two, or use a List (see 'Updating existing targets' in the m2m documentation).

One of them would be lost, and checking the relation afterwards would fail. Equal Strings, numbers and values are merged as usual.
See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).
E.g. two element templates `Keyed { label == 'x' }` in one `Set`: the second finds the object the first built, and the `Set` would hold one element
where the template describes two.

### M2M-122

**No input object of a source domain has the type of a `top` rule's source template, but the input objects contain such objects (warning).**
Hint: Give these objects as inputs, or call the rule from a 'where' (see 'Running a transform' in the m2m documentation).

E.g. a `top` rule over `Circle` run with the `Unit` that contains the circles as the only input: the rule matches no input object.
See [Running a transform](../dsl/m2m-transform.md#running-a-transform).

### M2M-123

**An object built by a called rule is contained in no object of the target model; it is added at the top level (warning).**
Hint: Put the object in a composite property of its partner's owner in the calling rule's template, or ignore this if a top-level object is meant (see 'Calling rules' in the m2m documentation).

E.g. `relate all PointToTable { s := ps  d := $something }` where `PointToTable` gives its tables no owner: each table is a top-level object of the
result. A property that is not `cmp` does not contain the object it holds. See [Calling rules](../dsl/m2m-transform.md#calling-rules).

### M2M-124

**Two members of a `,` or `&` group, or two elements related by a `relate all` / `map all` call whose rule has a `unique` source domain, would be one element of a `Set` (error).**
Hint: Use '|' where two members may be the same element; for a 'relate all'/'map all' call from a 'unique' source domain, use a List, make the related elements different or drop 'unique' (see 'Combining parts of a collection' in the m2m documentation).

E.g. `tag == [ n, n ]` on a `Set<String>`: the template describes two elements, the `Set` would hold one, and checking afterwards would fail.
Nothing is applied for the binding. See [Members in `&` and `|`](../dsl/m2m-transform.md#members-in--and-).

### M2M-125

**A rule is applied as `top` and by a call that puts its target in a `cmp` property, for the same source values: two objects are built (warning).**
Hint: If one object is meant, give the type an identity or an 'idn' key, or do not apply the rule as 'top' (see 'Calling rules' in the m2m documentation).

The place is part of what makes an application of a rule: one object is built at the top level, the other in the property.
See [Calling rules](../dsl/m2m-transform.md#calling-rules).

### M2M-126

**A rule is called again for the same source values with a target object that its earlier, still running, application built (error).**
Hint: Give the rule a parameter with a source value that changes on each call (e.g. a depth n + 1), so the calls end (see 'Calling rules' in the m2m documentation).

E.g. a relation that builds a child object and calls itself for that child with the same source: each call would build another child.
The call is not applied. A walk along objects that existed before the transform is not affected.
See [Calling rules](../dsl/m2m-transform.md#calling-rules).

### M2M-121

**At the end of an enforce, the target of a binding no longer matches its template, because another binding changed it (error).**
Hint: Make the rules agree on the object: use a membership template [ ... x ... ] where other rules add elements, or give the property one value (see 'Updating existing targets' in the m2m documentation).

Enforce matches the target template of every binding it applied again on the final target model, and names the bindings that set or added to the object.
E.g. one rule's template describes a list exactly, `disc == [ Disc { label == 'a' } ]`, and another rule adds to the same list with
`disc == [ ... Disc { label == n } ... ]`. See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-127

**One of two segments of a `,` or `&` accepts every element the other accepts, so no split is possible (error).**
Hint: Make the called rules accept different elements (a different type, or a different literal value of a property), or use '|' if an element may be in both parts (see 'Combining parts of a collection' in the m2m documentation).

```agl
relation SquareDisc {
  domain s q:Square { name == n }
  domain d disc:Disc { label == n  size == 1 }
}
```

`CircleDisc` and `SquareDisc` now accept the same discs, those of size 1, so which of `cd` and `sd` a disc is in cannot be decided.
This is decided from types and literal values only, for templates and for sides that only construct (`:=`): `Disc() { label := n }` accepts every `Disc`.
Where it cannot be decided that way (e.g. a nested template, a `when`, a variable used twice), the warning [M2M-045](#m2m-045) is given instead.
See [Combining parts](../dsl/m2m-transform.md#combining-parts-of-a-collection).

### M2M-128

**With the deletion switch on, an object with no source contains an object that is related, so it is kept (warning).**
Hint: Relate the containing object too, or move the related object out of it, if the container is not wanted (see 'Unmatched targets and the deletion switch' in the m2m documentation).

E.g. a schema that no package relates to but that holds a table which a class relates to. See [Unmatched targets and the deletion switch](../dsl/m2m-transform.md#unmatched-targets-and-the-deletion-switch).

### M2M-129

**With the deletion switch on, an object with no source is referred to by an object that is kept, so it is kept (warning).**
Hint: Remove the reference from the kept object if the referred object is not wanted (see 'Unmatched targets and the deletion switch' in the m2m documentation).

Deleting it would leave a dangling reference, e.g. a kept foreign key that refers to a column with no source. See [Unmatched targets and the deletion switch](../dsl/m2m-transform.md#unmatched-targets-and-the-deletion-switch).

### M2M-130

**With the deletion switch on, an object with no source is held in a `val` or non-nullable property of a kept object, so it is kept (warning).**
Hint: Make the property 'var' and nullable, or relate the object (see 'Unmatched targets and the deletion switch' in the m2m documentation).

Deleting it would leave the kept object without a required value, or change a `val`. See [Unmatched targets and the deletion switch](../dsl/m2m-transform.md#unmatched-targets-and-the-deletion-switch).

### M2M-131

**With the deletion switch on, an entry with no source in a related `ref` collection cannot be removed, so it stays (warning).**
Hint: Make the collection property 'var', or relate the entry (see 'Unmatched targets and the deletion switch' in the m2m documentation).

The collection is a `val` or `idn` property, or a property of a `value` type, so it cannot be changed. See [Unmatched targets and the deletion switch](../dsl/m2m-transform.md#unmatched-targets-and-the-deletion-switch).

### M2M-132

**A binding would relate an object to a second object of a `unique` domain (error).**
Hint: Make the source objects relate to different objects, or drop 'unique' if sharing is meant (see 'Unique domains' in the m2m documentation).

E.g. with `unique domain s c: Circle` and discs identified by their label, two circles named `a` would both relate to the disc `a`.
The second binding is not applied. See [Unique domains](../dsl/m2m-transform.md#unique-domains).

### M2M-136

**Check tried as many choices of partners for one direction as `maxCheckChoices` allows (1000 by default), none held, and other choices were not tried (warning).**
Hint: The check result may be wrong: make the partners easier to tell apart (identities, 'idn' keys or more template values), so that fewer choices fit, or give a larger 'maxCheckChoices' (see 'Checking relations' in the m2m documentation).

The transform may hold for a choice that was not tried. See [Checking relations](../dsl/m2m-transform.md#checking-relations).

### M2M-135

**Source elements that share a partner, with another partner between them, would need it twice in an owned `List` or an `OrderedSet` (error).**
Hint: Order the source elements so that those sharing a partner are next to each other, make the property a 'ref' List, or mark the source domain 'unique' (see 'Unmatched targets and the deletion switch' in the m2m documentation).

E.g. tables identified by their name in a schema, and points `1`, `3`, `1` related to them by `relate all` in source order: the table `1` would have to
come before and after the table `3`. In a `ref` List it gets a second place. See [Unmatched targets and the deletion switch](../dsl/m2m-transform.md#unmatched-targets-and-the-deletion-switch).

### M2M-134

**An expression in a `when` reads target values that bindings waiting only for each other could still change, and is true now (error).**
Hint: Break the circle: make the rules read only target values that do not depend on their own answer (see 'Waiting' in the m2m documentation).

E.g. `u` asks `x.size == 1` and sets `y.k`, and `v` asks `y.k == 1` and sets `x.size`, both values 1 before the run: whichever is applied first would
change the answer of the other, so neither is applied. See [Waiting](../dsl/m2m-transform.md#waiting).

### M2M-137

**A mapping marks its target domain `unique` (error).**
Hint: Remove 'unique' from the mapping's target domain, or put it on a source domain (see 'Unique domains' in the m2m documentation).

### M2M-138

**A rule that extends a rule with a `unique` domain does not mark that domain `unique` (error).**
Hint: Mark the domain 'unique' in the extending rule too: it inherits the marker and may not drop it (see 'Unique domains' in the m2m documentation).

### M2M-139

**With the deletion switch on, an object with no source is linked to a kept object at an association end that cannot be changed, so it is kept (warning).**
Hint: Make the kept object's association end 'var' (and nullable if single-valued) and not read by its key, or relate the object (see 'Unmatched targets and the deletion switch' in the m2m documentation).

Deleting the object unlinks it on both sides, which would change a `val` end of the kept object, an end its key reads, or leave a non-nullable
single end empty. See [Unmatched targets and the deletion switch](../dsl/m2m-transform.md#unmatched-targets-and-the-deletion-switch).

### M2M-140

**With the deletion switch on, an existing object with the identity of the object to enforce does not fit the template and cannot be replaced where it stands (error).**
Hint: Make the property or association end that holds the object 'var' and nullable (and not read by a key), or change the type of the object in the target model, or the rule (see 'Updating existing targets' in the m2m documentation).

The old object would have to be deleted, but its owner holds it in a `val` property or a single-valued property that is not nullable, or an object
is linked to it at an association end that unlinking would change (a `val` end, an end read by a key, a non-nullable single end). Nothing is built
or changed for the binding. See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-141

**With the deletion switch on, an object replaced by an object of another type cannot be deleted at the end of the run (error).**
Hint: Let the special rule extend the general one, or remove the reference to the replaced object (see 'Updating existing targets' in the m2m documentation).

Another binding relates to the old object (e.g. a general rule finds it while a special rule builds an object of another type with the same
identity), or a kept object refers to it or to something it contains, or it contains an object another binding relates to. Nothing is deleted,
the old object stands at its place as before, and the new object is not in the result.
See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-142

**Values read from a lookup of the target in a target template wait for each other in a circle (error).**
Hint: Copy the value, type == t, instead of reading the lookup in the template (see 'Waiting' in the m2m documentation).

A property whose value reads a lookup property of the target waits until no rule that has not run yet could still change what the lookup finds.
If the rule that would build or change that object waits itself for the property (e.g. its `when` reads it), neither can go on. The `when` is an error,
and the property is set at the end with what the lookup finds then.
See [Waiting](../dsl/m2m-transform.md#waiting).

### M2M-143

**A replacement that is undone cannot give back everything the new object took (error).**
Hint: While an object is replaced, do not give its place or its links to another object, or fix the error that undid the replacement (see 'Updating existing targets' in the m2m documentation).

A replacement is undone when the run has an error, when the old object cannot be deleted (M2M-141), or when the end re-check undoes the
deletions. The old object takes its place again and gets back the links the new object took. An object that stood in the old object's single
place since, or a link whose other end has since been given another object, or one that giving back would break (e.g. a `val` end), is named
in the message; the rest is undone. See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### M2M-133

**Several input objects could be the partner of a `top` binding, each by its identity at its own place (error).**
Hint: Give the owner of the object in the rule's target template, so that only the objects in that owner are candidates (see 'Updating existing targets' in the m2m documentation).

E.g. tables identified by their name within their schema, two schemas `S1` and `S2` each holding a table `c`, both given as inputs, and a `top` rule that makes a
table `c` without saying in which schema: both tables would have the identity of the new table at their own place. Nothing is applied for the binding.
See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).
