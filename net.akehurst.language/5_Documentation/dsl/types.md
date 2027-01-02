# Types

The types DSL describes the types of a model: the ASM built by syntax analysis, or any model used by
[format](format.md), [expressions](expressions.md) or [m2m-transform](m2m-transform.md).
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_Types.kt`.
The errors reported for a types definition, with their codes and remedies, are explained in [Types issue codes](../issues/types.md).

## Types generated from a grammar

A processor generates its types from the grammar, see
[What the default ASM looks like](../GETTING_STARTED.md#what-the-default-asm-looks-like).
`processor.typesDomain` gives them; `processor.typesDomain.asString()` prints them in this DSL.

Generated properties are `var`. The supertype generated for a choice of rules, e.g. `ForStatement` for
`forStatement = basicForStatement | enhancedForStatement ;`, gets each property that all its alternatives have with the same type.
If the property is nullable in only some alternatives, the supertype has it nullable and `val`, e.g. `val expression: Expression?`:
a `var` would let `$nothing` be written into an alternative whose property is not nullable (see [Type parameters and variance](#type-parameters-and-variance)
and [Redefined properties](#redefined-properties)).

The generated types are simplified: no type is generated that nothing uses (a rule `xs = x* ;` is typed `List<X>`, not a type
holding the list), and the types are normalised unions (`Nothing | X` is `X?`). A choice whose alternatives have no common
supertype gets a union, e.g. `List<String> | X` for `('z'+ | x)`. A choice with an alternative that may give no value
(an optional item, or `$nothing`) is nullable.

## Giving a processor your own types

Pass a types string as `typeStr`. A namespace named after the grammar's qualified name (`example.Shapes`)
is used by the default transform: a data type with the name of a rule's type (`Circle` for rule `circle`) is the type of that rule.
It is used exactly as you wrote it and never changed: every property the generated rule sets must be declared, with a type that the
generated value conforms to (other types it names, such as `Radius`, are those generated from the grammar). A property it lacks is an
error ([ATR-013](../issues/asm-transform.md#atr-013)); write a transform rule for the rule if the type is meant to differ.

```kotlin
val types = """
    namespace example.Shapes
      data Circle { val name: String  val radius: Radius?  val colour: String? }
"""
val processor = Agl.processorFromStringSimple(GrammarString(grammar), typeStr = TypesString(types)).processor!!
// Circle has the properties name, radius and colour, as written; colour is never set by the generated rule
```

## Example

```agl
namespace shapes.model
  data Model { cmp val items: List<Item> }
  interface Item
  data Circle : Item { val name: String  val radius: Integer? }
  data Square : Item { val name: String }
  data Link : Item { ref val from: Item  ref val to: Item }
  enum Colour { RED, GREEN }
  value Size(val n: Integer)
  union Number = Integer | Real
  data Pair2<A,B> { val a: A  val b: B }
```

```kotlin
val typesDomain = Agl.registry.agl.types.processor!!.process(types).asm!!
```

## Syntax

| Definition | Meaning |
|---|---|
| `primitive Name` | a primitive type |
| `singleton Name` | a type with one instance |
| `enum Name { A, B }` | an enumeration |
| `value Name(val p: T, val q: U)` | a value type with one constructor, with one or more parameters |
| `collection Name<E> : Super<E> { properties methods }` | a collection type, the supertypes and body are optional |
| `data Name<T> : Super { constructor(...) properties methods }` | a class with properties and methods |
| `interface Name : Super { properties methods }` | an interface |
| `value interface Name : Super { properties }` | an interface that only value types implement (see [Value interfaces](#value-interfaces)) |
| `union Name = A \| B` | a name for the union type `A \| B` (see [Union types](#union-types)) |
| `association { end val a: A  end var b: B }` | a two-way link between two types |

A property is `characteristics name: Type`, where `Type?` is nullable, `List<T>` is a list and `A | B` is a union (see [Union types](#union-types)).
A stored property must say `val` or `var` (see [Read-only and writable properties](#read-only-and-writable-properties)).

A constructor parameter is `characteristics name: Type`, optionally followed by `= expression`, a default value in agl expression notation,
e.g. `constructor(val name: String, val options: Options = Options() { }, val tags: List<String> = List())`.
A constructor parameter with characteristics (`val`, `var`, `cmp`, `ref`, ...) defines the property of that name, which takes the value of the parameter, and so must say `val` or `var`;
a parameter without characteristics is only an argument of the constructor and is not linked to a property of the same name
(2_architecture/references-and-keys.md RQ2), e.g. `constructor(ref val str typeDefinition: TypeDefinition, ...)`.
Only the constructor of a Kotlin class can use such a parameter; for a type without one it is a warning ([TYP-034](../issues/types.md#typ-034)).
When an object is created without an argument for a parameter that has a default value (by an expression such as `Thing(name := 'a') { }`, or by an m2m object template),
the default value is used. It is evaluated with no variables and no `$self`, each time it is used, as part of that creation: after the given arguments,
in parameter order, and with the parameters of the constructor that the creation chose. A type parameter in a default stands for the creation's type argument:
with `data Box<T> { constructor(val v: T? = 1 as T?) }`, `Box<Integer>() { }` gives `v` the value `1`, and `Box<String>() { }` gives `$nothing` with an error.
If a default fails (e.g. `= List().last`), the failure is caught where the parameter's type (with the type arguments put in) is nullable, and the parameter
gets `$nothing`; otherwise the creation fails as a whole, and the failure goes on to the enclosing expression, like a failing written argument.
Defaults must not depend on each other in a cycle: a default that creates an object or calls a method and leaves out a parameter that has a default
uses that default, and if that leads back to the first default it is an error ([TYP-032](../issues/types.md#typ-032)), e.g. `data A { constructor(x: A = A() { }) }`.
`data Node { constructor(val depth: Integer = 0, cmp val child: Node? = Node(child := $nothing) { }) }` is fine: the default of `child` gives `child`
and leaves out only `depth`. The check counts every creation and call in a default, also one inside a lambda or a branch that is not taken.

A method is `fun name(p1: T1, p2: T2): ReturnType`. It declares only the method; its implementation comes from the Kotlin mapping of the type, given in code.
A method must not change the state of its object or of its arguments: it computes a result (see [Type parameters and variance](#type-parameters-and-variance)).

### Which constructor

A type may declare several constructors. A creation `Thing(a := .., b := ..) { }` uses the one constructor whose parameter names include every
argument name written, and whose parameters without a default are all written. The choice is made when the expression is checked, from the names
alone: it does not depend on the types or values of the arguments, nor on the order in which the constructors are declared. If no constructor fits,
or more than one does, it is an error naming the declared constructors ([EXP-123](../issues/expressions.md#exp-123)); two constructors with the same
parameter names can never be told apart, which is an error in the types definition ([TYP-060](../issues/types.md#typ-060)).
With `data Shape { constructor(val w: Integer, val h: Integer = 1)  constructor(val r: Integer, val label: String = '') }`,
`Shape(w := 2) { }` uses the first, `Shape(r := 3) { }` the second, and `Shape(w := 2, r := 3) { }` is an error.

### Method defaults

A method parameter may have a default, `fun f(x: Integer = 0): Integer`, used when a call leaves the argument out. Only a first declaration
(one that redefines no inherited method) gives a default. A redefinition writes none ([TYP-038](../issues/types.md#typ-038)); it inherits the default,
and the parameter stays optional: `fun f(x: Integer): Integer` is the correct redefinition of the method above. A type that inherits defaults for one
parameter from two different first declarations is an error ([TYP-039](../issues/types.md#typ-039)), whether or not it redefines the method;
a diamond, one first declaration reached on two paths, is fine. On a receiver whose type is a union, an argument may be left out only if every
alternative takes its default from the same first declaration ([EXP-037](../issues/expressions.md#exp-037)).

| Characteristic | Meaning |
|---|---|
| `cmp` / `ref` | composite (the object owns the objects the property holds) / reference (it refers to them) |
| `val` / `var` | read only / read and write; a stored property must say one of them, a derived one says neither |
| `str` / `drv` | stored / derived (stored is the default) |
| `idn` | part of the identity |

`cmp` and `ref` are for properties whose type can hold an object with identity: a data or interface type,
or a collection or union of such types (e.g. `List<Item>`, `Map<String, Item>`, `String | Item`).
Such a stored property must say one of them: leaving both out is an error.
In a union that also has value alternatives (e.g. `String | Item`), or a collection of one, only `cmp` is allowed: it applies to the objects it holds, and a `String` it holds is just a value. `ref` on such a type is an error, because there would be no reference to give when it holds a value (EP79).
A property whose type is a primitive, enum, value or tuple type, or a collection of only those (e.g. `List<String>`), holds a value:
a value has no identity, so it is not owned and `cmp` on such a property is an error. It may be left unmarked, or marked `ref` to refer to a value object (or to an object of a type that a value type is below)
instead of holding a copy of it.
A `singleton` has identity but exists once and is never owned. A property whose type can hold only singletons may be left unmarked or marked `ref`,
and `cmp` on it is an error ([TYP-036](../issues/types.md#typ-036)). A `cmp` property whose type can also hold a singleton (e.g. a union with a singleton
alternative) holds the singleton without owning it: it has no owner and is not contained.

The properties of a `value` type hold only values: each property type is built from primitives, enums, value types, and collections, tuples or
`Pair`s of them (`?` allowed). A `cmp` or `ref` mark, a `Reference`, a marked tuple field, or a data, interface or singleton type, `Any` or a type
parameter anywhere in it is an error ([TYP-037](../issues/types.md#typ-037)); a value interface counts as a value (see [Value interfaces](#value-interfaces)).
So comparing two values never follows a reference.
A property whose type can hold anything, `Any` or a type parameter (or a collection of those, e.g. `Map<String, Any>`), may hold values or objects,
so whether it owns or refers to them can't be checked: writing `cmp` or `ref` on it is an error, it is left unmarked and treated as `cmp`.

`idn` marks the properties of a `data` type whose values identify its objects for `==`: two objects of the type are equal when they have
the same type and equal `idn` values (see [Equality](expressions.md#equality)). So an `idn` value must be known when the object has been
constructed and must not change: an `idn` property is a stored `val` set by a constructor parameter or an initialiser, or a derived property with
a derivation that reads only such properties, derived properties that pass the same check and std functions
([TYP-050](../issues/types.md#typ-050)), or a derived property implemented in Kotlin (it is then the Kotlin code's responsibility to compute
the value only from such properties, the same way each time).
An `idn` property that is a `var`, a `ref`, a stored property not set at construction, or a derived property with neither a derivation nor a Kotlin implementation,
is an error ([TYP-030](../issues/types.md#typ-030)), and so is one whose type holds a tuple field marked `ref` ([TYP-043](../issues/types.md#typ-043)).
The initialiser of an `idn` `val` must not read a `ref` property, as the reference is not resolved at construction: use a derived `idn` instead.
Objects of a type without `idn` properties are equal only to themselves.

### Defining expressions

A derived property, a stored property and a method may be given an expression after `=` (issue #84):

```
data Rectangle {
  constructor(val width: Integer, val height: Integer)
  drv area: Integer = width * height                  // derivation: evaluated on every read
  fun scaled(f: Integer): Integer = area * f          // method body
}
data Item {
  constructor(x: Integer, val name: String)
  val a: Integer = x + 1                              // initialiser: evaluated once, when the object is created
  val b: Integer = a * 2                              // may read earlier initialised properties
  var label: String = name                            // a var may be set again afterwards
}
```

The type is always written, and the expression must conform to it. A *derivation* or *method body* is evaluated on the object (bare names and
`$self` read its properties; a method body also sees its parameters), each time it is read or called; nothing is cached.
Reading derived properties, or calling methods without parameters, in a cycle on the same object would never end, so it is an error
([TYP-045](../issues/types.md#typ-045)); reading the same property of the same object again while it is being read is a run-time error.
Recursion through other objects is allowed, and so is a method with parameters calling itself (it is then up to the arguments to end it).

An *initialiser* is evaluated when the object is created, before the object exists: it has no `$self` and sees the constructor parameters and the
properties initialised before it, those of the supertypes first, then the type's own in the order written. Reading a property initialised later,
itself, or a property that is not initialised is an error ([TYP-046](../issues/types.md#typ-046)). Each constructor parameter an initialiser reads
(also one inherited from a supertype) must be a parameter of every constructor of the type created ([TYP-047](../issues/types.md#typ-047)).
A redefined property is initialised once, by the redefinition's initialiser. An initialised `val` is never set by anything else: setting it in a
creation block, an asm-transform rule, a modify rule or a modify clause is an error ([EXP-154](../issues/expressions.md#exp-154),
[EXP-149](../issues/expressions.md#exp-149)), and an m2m template only compares it
(see [Updating existing targets](m2m-transform.md#updating-existing-targets)).

A type that inherits different expressions for one member (two supertypes with different derivations, bodies or initialisers, neither redefining the
other, or one declaration under different type arguments) must redefine the member ([TYP-049](../issues/types.md#typ-049)).

A derived property or method without an expression is implemented in Kotlin: on an object created by agl (not a Kotlin object), reading or
calling it is a run-time error. A Kotlin object always uses its Kotlin implementation, which should agree with the expression.

### Keys

The `idn` values of an object are its key. A key is known when the object has been constructed, except in one case:
a derived `idn` implemented in Kotlin, on a type that has a `ref` property or a tuple field marked `ref` (own or inherited, at any depth),
or whose `idn` values hold objects of such a type. agl cannot see what the Kotlin getter reads, so it takes it that the key reads the references:
the key is set when the references are resolved. Until then the object has no key: it is equal only to itself, and its hash is that of the object.
A key that cannot be set then (a reference it holds is not resolved, or the getter fails) is an error naming the object
([REF-053](../issues/references.md#ref-053)); the object stays equal only to itself.
Such a type can't be (or be held in) a `Map` key type ([TYP-044](../issues/types.md#typ-044)), because its objects have no key before resolution.

A tuple is a value too, so each field of the tuple that holds objects says whether it owns or refers to them,
e.g. `t: TupleType<cmp item: Item, ref link: Item, name: String>`. As a shorthand, `cmp` or `ref` on a property marks every field, of every tuple type in the property's type at any depth
(also in collections, unions written in the type and nested tuples, but not inside a named `union` type), that can hold an object with identity:
`cmp val t: TupleType<item: Item, name: String>` is `val t: TupleType<cmp item: Item, name: String>`, and `ref val t: TupleType<link: Item, name: String>`
is `val t: TupleType<ref link: Item, name: String>` (the property is then not itself a `ref` property).
Marking the property and also fields of its tuple type is an error ([TYP-041](../issues/types.md#typ-041)). A `cmp` mark is about ownership only:
it is not part of the tuple's type, so `TupleType<cmp item: Item>` and `TupleType<item: Item>` are the same type.
A `Pair` can't mark its parts, so a `Pair` whose type can hold an object with identity (e.g. `Pair<String, Item>`) is an error
([TYP-040](../issues/types.md#typ-040)); use a tuple type with marked fields or a data type.
A field marked `ref` works like a `ref` property, wherever the tuple type is written: it may refer to the same types (`TupleType<ref n: Integer>`
is an error, [TYP-002](../issues/types.md#typ-002)), the tuple value holds a reference there, and reading the field gives the referred object
(see [Tuples](expressions.md#tuples)). The `ref` marks are part of the tuple's type and of its values: `TupleType<ref link: Item>` and
`TupleType<link: Item>` are different types. A `Map` key type must not hold a field marked `ref`, at any depth
([TYP-042](../issues/types.md#typ-042)), as a key must not change when references are resolved; the elements of a `Set`, `OrderedSet` or `Bag` may,
and elements that become equal at resolution are merged.

The standard types (`String`, `Integer`, `Real`, `Boolean`, `Any`, `List`, `Set`, `Map`, ...) are in the namespace `std`.
A type found by its simple name is searched for in the namespace's own types, then its imports, and in the other namespaces of the domain, with `std` always searched last,
so a type of a language hides a `std` type with the same name (e.g. KerML `Type` and `std.Type`); use the qualified name `std.Type` for the std one.
A type named in the types definition of a language (a property, constructor parameter, supertype, union alternative or type argument) that is not found this way, once the types from the grammar are added, is an error.
A name with `$` (for example the property names `$value`, `$list` or the type name `Rule$1`) is generated, e.g. by the default transform created from a grammar. Such a name can't be defined by a user: it is an error, unless the semantic analysis option `AglTypes.OPTIONS_KEY_ALLOW_GENERATED_NAMES` is set, which allows the text written by `asString()` for generated types to be parsed back.

### Lookup properties

A value type may have a body that declares lookup properties, and nothing else:

```
data Item { val name: String }
value Key(val context: String, val name: String) {
  drv item: Item? = lookup(context, name)
}
```

A lookup property is found, not stored: `item` is the object that a reference to an `Item` with the text `name` would find, standing in
the object that `context` names, in the domain the reading expression works in (the domain of the step, or of the m2m template). Its type
is `T?` for a data or interface type `T` ([TYP-057](../issues/types.md#typ-057)), and `lookup` takes two stored properties of the value type
([TYP-056](../issues/types.md#typ-056)). Because nothing is stored, the value still holds only values: it is never owned, it may be held at
several places, and two values are equal when their stored properties are equal (lookup properties are not compared).
Reading a lookup property gives `$nothing` before the references of the step are resolved, and afterwards when nothing is found;
at the end of each step every lookup of a value held in the domain that finds nothing is an error, once per place
([REF-058](../issues/references.md#ref-058)). Finding several objects is an error of the read ([REF-059](../issues/references.md#ref-059)).

### Value interfaces

An interface marked `value` is implemented only by value types (and other value interfaces), so every object it types is a value:

```
value interface TypeReference {
  val isNullable: Boolean
}
value NamedTypeReference : TypeReference(val name: String, val typeArguments: List<TypeReference>, val isNullable: Boolean)
value TupleTypeReference : TypeReference(val field: List<Pair<String, TypeReference>>, val isNullable: Boolean)
```

A value type may hold a value interface, as `typeArguments` does here, because whatever it holds is a value; a property of a plain interface
type is not allowed there ([TYP-037](../issues/types.md#typ-037)), because a data type could implement the interface. Unlike a union, a value
interface is open: another namespace may add a value type below it.

- Only a value type or a value interface may have a value interface as a supertype, and a value interface has only value interfaces as
  supertypes ([TYP-058](../issues/types.md#typ-058)).
- A value type is never a supertype; put shared properties in a value interface instead ([TYP-059](../issues/types.md#typ-059)).
- Its properties hold only values, as those of a value type do ([TYP-037](../issues/types.md#typ-037)). It declares only `val` properties,
  which the value types below it set by their constructors, and lookup properties, which they inherit ([TYP-056](../issues/types.md#typ-056)).
- A property of value interface type holds a value: `cmp` on it is an error in any type, and `ref` is allowed except in a value type or value interface.
- A lookup property can't find a value interface, whose objects have no identity ([TYP-057](../issues/types.md#typ-057)), and a value interface
  has no identity definition.
- Values read through a value interface are compared like any values: by their type and their stored properties.

## Ownership

A `cmp` property, a tuple field marked `cmp` and a `cmp` association end own the objects they hold (a stored property whose type can hold
anything and is left unmarked counts as `cmp`). No object may own itself, directly or through other objects: with
`data Node { cmp var child: List<Node> }`, `n.child := List(n)` is an error, and so is `b.child := List(a)` when `a` already owns `b`.
Such a write is an error and sets nothing ([EXP-156](../issues/expressions.md#exp-156)).
An object has at most one owner, and stands at most once in an owned place: with `a` owning `x`, `b.child := List(x)` is an error until `x`
is taken out of `a` (`a.child := List()`), unless `a` is a temporary (see below), and `a.child := List(x, x)` is always an error. The object a
constructor puts in a `cmp` property must not have another owner either. Such a write, or creation, is an error and sets nothing
([EXP-158](../issues/expressions.md#exp-158)). Moving an object along a `cmp` end needs no such step: setting its opposite (`part.whole := w2`)
takes it out of its previous owner. A write that builds a new object for the new place (instead of reusing one that is owned elsewhere) also
avoids the error; an object that is only looked at from a second place is held there by a `ref` property.

### Moving out of a temporary

An object built during the current step (one transform of a sentence, or one m2m run) that is not part of the result is a *temporary*, for
example an object built only to read something out of it. Placing a part of a temporary at another owned place moves it: the part is taken out
of the temporary first, and then stands only at its new place. With `data Node { cmp var child: List<Node> }`, `t` built in this step and
owning `x`, `b.child := List(x)` takes `x` out of `t.child`; `b.child := t.child` moves all of them.
- A single place of the temporary is left unset, even a `val` or non-nullable one; from a collection the object is removed (found by object,
  not by `==`); from a `Map` its entry goes; from a `ListSeparated` the item goes with the separator after it (or before it, if it is the last
  item). A separator, or the last alternative of an `Ambiguity`, cannot be taken out: the write is then an error.
- At a `cmp` association end the link is removed at both ends.
- A tuple field marked `cmp` (`var item: List<TupleType<cmp p: Part>>`) is an owned place too: the tuple holding the part is removed from
  the collection, or the property holding a single tuple is unset. Other parts that go with that tuple are lost with it, which is reported like
  a part moved away (below).
- The object is not moved, and the write is the error [EXP-158](../issues/expressions.md#exp-158), when its owner was not built in this step
  (it belongs to the model), when any identity definition reads that place (an identity is fixed once built; this is decided by the
  declarations: an identity of another type that reads the place through a path counts too, as in `drv idn k: Part? = tag.label`, which keeps
  parts in `label` of every `Tag`), or when the owner is a Kotlin object whose place cannot be unset. The message says which.
- All parts that one write moves are taken out first, and the write is then tested once: it is made completely, or not at all. Placing an
  object below itself ([EXP-156](../issues/expressions.md#exp-156)) or twice in one place is still an error, and the temporary keeps its part.
- If a later error undoes the part of the evaluation that made the move, the part goes back to where it was, and the write that moved it is
  undone too, also in an object built before that part of the evaluation.
- In an m2m run a part moves only inside the one expression evaluation (of a binding, a condition or an argument) that built both the part and
  its temporary owner, or in the write that stores that evaluation's result, and only while no object that the evaluation did not build can
  reach either of them; otherwise the write is EXP-158. A later write of the same value, read from an m2m variable, does not move it.

If the owner that lost a part turns out not to be a temporary, because it is part of the result at the end of the step, that is an error
([EXP-159](../issues/expressions.md#exp-159)): in an asm-transform, `{ a := child[0]  b := child[0] }` leaves `a` without its part. There is
no such error when the single place was given a value again later in the step, or when the collection holds the same object again.

## Associations

`association { end characteristics name1: Type1  end characteristics name2: Type2 }` declares a binary association. Each end gives the type at the
*other* end a property: in `association { end cmp var part: List<Part>  end ref var whole: Whole? }`, `Whole` gets `part` and `Part` gets `whole`.
The two properties are each other's *opposite*. An end written `end owned ...` belongs to the association: the type at the other end is not changed,
and the end is read and written through its name like a property, but its value is held outside the objects. Without `owned` the end is an
ordinary stored property of that type.

These rules are checked when the types are read:
- An end's type is a `data` type without type parameters, possibly nullable, or a `List`, `Set`, `OrderedSet`, `Bag` or `Collection` of one
  (not a `Map`, a `ListSeparated` or a nested collection; [TYP-013](../issues/types.md#typ-013)).
- At most one end is `cmp` ([TYP-052](../issues/types.md#typ-052)), and the opposite of a `cmp` end holds one object, so that an object has one owner:
  `end ref var whole: Whole?`, not `List<Whole>` ([TYP-053](../issues/types.md#typ-053)).
- An end's name must not be used by a property or another `owned` end of the type that gets it, of its supertypes or of its subtypes
  ([TYP-054](../issues/types.md#typ-054)); so the two ends of an association between the same or related types have different names.
  A subtype's property with the name of an end without `owned` redefines that end.
- A redefined end keeps the same type, stays stored, and keeps `val`/`var` and `cmp`/`ref` ([TYP-055](../issues/types.md#typ-055)).
- A key (an `idn` property) may not read an `owned` end ([TYP-050](../issues/types.md#typ-050)).

If an association breaks one of these rules it is not created.

Setting an end also sets its opposite: `c.owner := p` adds `c` to `p.car`, and removes it from the `car` of its previous owner;
`p.car := List(c2)` clears `owner` of each car that `p` no longer holds. Where the opposite holds one object, an object that is linked again
is first unlinked from its previous object. Entries that a write adds to a `List` or `OrderedSet` end come at its end. A name that is not
resolved yet links nothing. Ends tell objects apart by identity: two different objects that are equal (`==`) are two different link ends.
An end written `owned` holds each object once and never `$nothing`. An end that a key reads is set only when the object is created; a later write
that would change it, also from the other side, is an error and sets nothing ([EXP-155](../issues/expressions.md#exp-155)).
When references are resolved, a name at an end also links the opposite end. All the names of one resolution are looked up first, on the model as
it was before, and then linked together, so the result does not depend on their order. A name fails, with an error and nothing linked for it,
if its link would give a single-valued end two objects, counting the links already there, those of the other names and a name there that is not
resolved ([REF-054](../issues/references.md#ref-054)), if it would change an end that the other object's key reads
([REF-055](../issues/references.md#ref-055)), or if an object would then have two owners or own itself ([REF-056](../issues/references.md#ref-056)).
Names on both sides that agree (`person p c` and `car c owner p`) make one link. A `val` end may be linked by resolution.
A single-valued end that is not nullable may be left empty for a while: moving an engine to another car empties the `engine` of the car it was in.
Reading it then is the error of an unset property. At the end of the step (processing one sentence, including its resolution, or one m2m run),
such an end is an error if the step emptied it or built its object and it is still empty ([EXP-157](../issues/expressions.md#exp-157)).
For a Kotlin class bound to a type, its own code keeps the two ends in step (its setters update the opposite end).

## Union types

A union type `A | B` holds a value of any of its alternatives. It can be written wherever a type is written
(a property, constructor or method parameter, method result, type argument, union definition), in the types DSL and in agl expressions
(and so in the asm-transform and m2m DSLs, e.g. `x as A | B`, `v: A | B`).
`( )` groups types: `(A | B)?` is the nullable union, and `List<(A | B)?>` a list of them.
A supertype is always a named type.

Union types are structural: a union type is its alternatives, in any order, as a tuple type is its fields.
`union Name = A | B` gives a name to the union type `A | B`, so `Name`, `A | B` and `B | A` are the same type.
A named union has nothing of its own (no supertypes, properties or methods).
In the references DSL a union is named with `type-union Name = A | B`.

A union is normalised, so that unions with the same values are equal and print the same:

1. nested and named unions are flattened: `A | (B | C)` is `A | B | C`
2. a `?` on any alternative, or a `Nothing` alternative, makes the whole union nullable: `A | B?` is `(A | B)?`; a `Bottom` alternative is removed
3. an alternative that conforms to another is dropped (so are duplicates, and `Any` absorbs everything): `A | C` is `C` when `A` is a subtype of `C`
4. collections of the same kind are not merged: `List<A> | List<B>` stays as it is
5. a union with one alternative is that type: `A | A?` is `A?`
6. `asString` prints the alternatives in a fixed order (by name)

`A | B | C` is not the same type as a common supertype `X` of `A`, `B` and `C`, even when they are all of its subtypes
(another subtype may be added later), but it conforms to `X`.

A union may be recursive through a type argument or a tuple field, e.g. `union Json = String | List<Json>`.
A union that is one of its own alternatives, directly or through other named unions (`union U = U | String`, or `union U = V | Integer` with `union V = U | String`),
adds nothing and is an error ([TYP-017](../issues/types.md#typ-017)).

Writing `A | B?` is accepted, but gives a warning ([TYP-015](../issues/types.md#typ-015)): it is the union `(A | B)?`, which is clearer written that way.

The type of a value that is one of several types (e.g. a `when` with options of different types, or the elements of `List(a, b)`)
is the join of their types: the normalised union, e.g. `Circle | Square`; the collections of one kind are merged first into
the collection of the join of their element types (`List<A>` and `List<B>` give `List<A | B>`; `List` and `ListSeparated` are different kinds).
The join is taken of all the types at once, so the order does not matter: `List<Integer>`, `List<String>` and `String` give `List<Integer | String> | String`
in any order. The join of no types is `Bottom`, the type with no values, which is below every type (`Nothing`, the type of `$nothing`, is `Bottom?`).
The same join is used by all agl DSLs, and by the types generated from a grammar (e.g. the element type of a separated list).

## Read-only and writable properties

A stored property (a property, an association end, or a constructor parameter that defines a property) says whether it is read only, `val`,
or can be changed, `var`; there is no default, so leaving out both is an ERROR. A `val` property is set when its object is created.
A derived property (`drv`) is computed from other properties, so it can never be changed: it is always read only and says neither,
and writing `val` or `var` on it is an ERROR.
A collection property that is not set reads as an empty value of its declared kind: an empty `List`, `Set`, `OrderedSet`, `Map` or
`ListSeparated`, and an empty `Bag` for a `Bag` or the abstract `Collection`.

```
data Person {
    val str name: String         // read only
    var str nickname: String?    // can be changed
    drv initials: String         // derived, read only
}
```

## Type parameters and variance

A generic type `G<A>` conforms to `G<B>` when `A` conforms to `B` (the type parameter is covariant), so `List<Circle>` can be used where a
`List<Shape>` is expected. A type parameter that is used by the type of a `var` property (e.g. `var content: T` or `var items: List<T>`),
of the type itself or inherited from a supertype, is invariant: `G<A>` conforms to `G<B>` only when `A` and `B` are the same type,
because a `Shape` could otherwise be written into a `G<Circle>` through a `G<Shape>`. So is one used, by any property (`val` and derived ones too),
inside a type argument for an invariant type parameter, e.g. `val cell: Cell<T>`: a `var` of that `Cell` could otherwise be written through it.
A type parameter used by a parameter type of a method (`fun put(x: T): Integer`, also `fun putAll(x: List<T>): Integer`), of the type itself
or inherited, is invariant too: a method is chosen by the object's run-time type, so through a `Store<Any>` holding a `Store<Integer>` a `String`
could otherwise reach a method that takes an `Integer`. Other uses in `val` and derived properties and in method results do not make a type parameter invariant.
Collections, tuples and `Pair` are values, so their type parameters are always covariant.

```
data Box<T> { val content: T }    // Box<Circle> conforms to Box<Shape>
data Cell<T> { var content: T }   // Cell<Circle> does not conform to Cell<Shape>
data Holder<T> { cmp val cell: Cell<T> }   // Holder<Circle> does not conform to Holder<Shape>
```

A type can't be its own supertype, directly or through other types: that is an error ([TYP-016](../issues/types.md#typ-016)).

## Redefined properties

A property with the name of a property of a supertype redefines it. Its type must conform to the inherited type, so that a value read through the supertype
has the type the supertype says: `data A { val p: C? }` and `data B : A { val p: D }` (with `D` a subtype of `C`) is fine, `val p: String` in `B` is an ERROR, and so is `val p: C?` redefining `val p: C`.
If the inherited property is `var`, the types must be the same, because a value can also be written through the supertype.
A `var` may redefine a `val` with a conforming type: `data B : A { var p: D }` is fine, it is written only through `B`.
The error's hint gives the type to use.

A property with the same name may be inherited from several supertypes. If one of the inherited types conforms to all the others
(and is the same type as each one that is `var`), the type gets that one, whatever the order of the supertypes:
`interface PB { val p: A }`, `interface PC { val p: B }` (with `B` a subtype of `A`) and `data D : PB, PC { }` give `D` the property `p: B`.
Otherwise it is an error ([TYP-018](../issues/types.md#typ-018)), e.g. `var p: String` and `var p: Integer` from two supertypes;
redefine the property in the type, with a type that conforms to each inherited one.

