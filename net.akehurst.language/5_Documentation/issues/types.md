# Types issue codes (TYP)

Issues found in a types definition (see [the types DSL](../dsl/types.md)).
The code and hint of each are defined in `TypesIssues`
(`agl-processor/src/commonMain/kotlin/types/processor/TypesIssues.kt`). See [Issue codes](README.md).
The examples are written in a namespace that imports `std`, and are checked by `test_Doc_TypesIssues`.
Some issues (TYP-006, TYP-007, TYP-008) are only found once the types definition is part of a language,
because only then are the types generated from the grammar known.

### TYP-001

**A name contains `$` (error).**
Hint: Rename it without '$': names with '$' are reserved for types generated from a grammar.

```
data Rule$1 { name: String }
```

Names such as `$value` or `Rule$1` are made by the default transform created from a grammar. The text that
`asString()` writes for generated types can be read back by setting the semantic analysis option
`AglTypes.OPTIONS_KEY_ALLOW_GENERATED_NAMES`. See [Types](../dsl/types.md).

### TYP-002

**A property marked `cmp` or `ref` has a type that cannot hold an object with identity (error).**
Hint: Remove the 'cmp' or 'ref': 'cmp' is only for data and interface types, 'ref' also for value and singleton types, and collections or unions of them.

```
data Person { cmp name: String }
```

A `String` is a value: it has no identity, so it is neither owned nor referred to. Write `name: String`.
A value object (of a `value` type) is not owned either, so `cmp` on it is an error, but `ref` may refer to one.

### TYP-003

**A property marked `cmp` or `ref` has a type that can hold anything (error).**
Hint: Leave it unmarked: it is then treated as 'cmp'.

```
data Box { cmp content: Any }
```

`Any`, a type parameter, or a collection of them, may hold values or objects, so whether it owns or refers to them
cannot be checked.

### TYP-004

**A property marked `ref` has a type that holds values as well as objects (error).**
Hint: Mark it 'cmp', or change the type so that it holds only objects with identity.

```
data Item { }
union Value = String | Item
data Box { ref content: Value }
```

When `content` holds a `String` there is no object to refer to. With `cmp`, the mark applies to the `Item` objects
it holds, and a `String` is just a value.

### TYP-005

**A property whose type holds objects is not marked `cmp` or `ref` (error).**
Hint: Mark it 'cmp' if it owns the object, or 'ref' if it refers to an object owned elsewhere.

```
data Item { }
data Box { content: Item }
```

Write `cmp content: Item` when the `Item` is part of the `Box` (it is created, copied and deleted with it), or
`ref content: Item` when the `Item` belongs to something else.

### TYP-006

**An imported namespace is not found (error).**
Hint: Check the spelling of the namespace, or define the namespace.

```
import shapes.common
data Box { name: String }
```

An import names a namespace of the types definition, of the grammar, or of the transform.

### TYP-007

**A type is not found (error).**
Hint: Check the spelling, or import the namespace that defines the type.

```
data Person { name: Strin }
```

A simple type name is searched for in the namespace's own types, its imports, the other namespaces of the domain, and
last in `std`. See [Types](../dsl/types.md).

### TYP-008

**A type has the wrong number of type arguments (error).**
Hint: Give one type argument for each type parameter of the type.

```
data Person { names: List<String, Integer> }
```

`List` has one type parameter. A generic type is always written with its type arguments, e.g. `List<String>`.

### TYP-009

**Constructors disagree about a property they set (error).**
Hint: Constructors that set the same property must give it the same type and the same 'cmp', 'ref', 'val' or 'var'.

```
data Person {
  constructor(val name: String)
  constructor(val name: Integer)
}
```

A constructor parameter with characteristics defines the property of that name, so two constructors that set
`name` define the same property and must agree. The same issue is raised when a constructor parameter has the name of
a property that no constructor sets.

### TYP-010

**A property is declared twice in a type (error).**
Hint: Rename one of them, or remove the duplicate.

```
data Person { name: String  name: String }
```

The first declaration is kept. A constructor parameter with characteristics also declares a property.

### TYP-011

**A type parameter is declared twice in a type (error).**
Hint: Give each type parameter a different name.

```
data Pair<A, A> { a: A }
```

### TYP-012

**A method is declared twice in a type (error).**
Hint: Rename one of them, or remove the duplicate.

```
data Person {
  fun greet(): String
  fun greet(): String
}
```

The first declaration is kept.

### TYP-013

**An association end has a type that is not found, is not a data type, or is not an allowed collection of one (error).**
Hint: Give each end a data type without type parameters, or a List, Set, OrderedSet, Bag or Collection of one (see 'Associations' in the types documentation).

```
data Person { }
association { end owner: Person  end name: String }
```

An association links objects, so each end is a data type (or a list of one). The association is not created.

See [Associations](../dsl/types.md#associations).

### TYP-014

**A namespace defines two types of the same name (error).**
Hint: Rename one of them, or remove the duplicate.

```
data Person { name: String }
data Person { age: Integer }
```

The first type is kept.

### TYP-015

**A union type has a `?` on one alternative (warning).**
Hint: Write (A | B)? to show that the whole union is nullable.

```
data Circle { }
data Square { }
data Drawing { var shape: Circle | Square? }
```

A nullable alternative makes the whole union nullable, so `Circle | Square?` is the type `(Circle | Square)?`.
It is accepted, but `(Circle | Square)?` says what it means. See [Union types](../dsl/types.md#union-types).

### TYP-016

**A type is its own supertype (error).**
Hint: Remove one of the supertypes on the cycle: a type can't be its own supertype.

```
data A : B { val a: String }
data B : A { val b: String }
```

Each type on the cycle is reported. See [Type parameters and variance](../dsl/types.md#type-parameters-and-variance).

### TYP-017

**A union is one of its own alternatives (error).**
Hint: Remove the union from its own alternatives, or put the recursion inside a type argument or tuple field, e.g. union Json = String | List<Json>.

```
union U = V | Integer
union V = U | String
```

A union may be recursive only inside a type argument or a tuple field, e.g. `union Json = String | List<Json>`; as an alternative itself,
directly or through other named unions, it adds nothing. See [Union types](../dsl/types.md#union-types).

### TYP-018

**A property inherited from several supertypes has conflicting types (error).**
Hint: Redefine the property in the type, with a type that conforms to each inherited type (and is the same as each 'var' one).

```
interface X { var p: String }
interface Y { var p: Integer }
data Z : X, Y { }
```

A type inherits a property from several supertypes without conflict when one of the inherited types conforms to all the others
and is the same type as each one that is `var`; the type then gets that one. See [Redefined properties](../dsl/types.md#redefined-properties).

### TYP-019

**A redefined property has a type that does not fit the inherited one (error).**
Hint: Give it the inherited type or a subtype of it, the same type if the inherited property is 'var'.

```
data Shape { val name: String }
data Circle : Shape { val name: Integer }
```

A property with the name of an inherited property redefines it; its type must conform to the inherited type, and be the same if the inherited one is `var`. It is checked against every inherited declaration, also one that another supertype redefines. A type parameter conforms only to `Any?`, so `val p: T` can't redefine `val p: Any`. See [Redefined properties](../dsl/types.md#redefined-properties).

### TYP-020

**A `val` property redefines an inherited `var` (error).**
Hint: Make it 'var', with the same type: the inherited 'var' can be written through the supertype.

```
data Shape { var name: String }
data Circle : Shape { val name: String }
```

A value can be written into the property through the supertype, so the redefinition must stay writable. See [Redefined properties](../dsl/types.md#redefined-properties).

### TYP-021

**A redefined or inherited property changes `cmp` to `ref` or `ref` to `cmp` (error).**
Hint: Keep the 'cmp' or 'ref' of the inherited property: what is read through the supertype must be what the object holds.

```
data Item { }
data A { ref val p: Item }
data B : A { cmp val p: Item }
```

Also an error when the same property is inherited `cmp` from one supertype and `ref` from another. See [Redefined properties](../dsl/types.md#redefined-properties).

### TYP-022

**Expansive supertypes (error).**
Hint: Use a property instead of the supertype, e.g. 'val box: Box<C<C<T>>>' instead of ': Box<C<C<T>>>'.

```
data Box<T> { val v: T }
data C<T> : Box<C<C<T>>> { }
```

A type parameter is passed, inside a larger type, round a cycle of supertypes back to itself. Checking such types against each other can meet ever larger types and not end. `data Tree<T> : Node<Tree<T>>` is fine. See [Type parameters and variance](../dsl/types.md#type-parameters-and-variance).

### TYP-023

**A type has a std supertype its kind can't have (error).**
Hint: Use a property instead, e.g. 'val child: List<Tree<T>>' instead of the supertype 'List<Tree<T>>'.

```
data Tree<T> : List<Tree<T>> { }
```

A data, value, singleton or interface type has no std supertype other than `Any`; only a collection type may extend a std collection; `Reference`, `Type` and `Pair` can't be extended. See [Syntax](../dsl/types.md#syntax).

### TYP-024

**A redefined method does not fit an inherited one (error).**
Hint: Give it the same number of parameters, parameter types the inherited ones conform to, and a result type that conforms to the inherited one.

```
interface A { fun f(x: Integer): String }
data B : A { fun f(x: Integer): Any }
```

Parameters may be wider than the inherited ones, the result narrower. A parameter with a default stays optional. Checked against every inherited declaration. See [Redefined properties](../dsl/types.md#redefined-properties).

### TYP-025

**A method inherited from several supertypes has no declaration that fits all the others (error).**
Hint: Redefine the method in the type, with a signature that fits each inherited one.

```
interface A { fun f(x: Integer): String }
interface B { fun f(x: String): String }
data C : A, B { }
```

See [Redefined properties](../dsl/types.md#redefined-properties).

### TYP-026

**A parameter default is not an expression (error).**
Hint: Write the default as an agl expression with no variables and no '$self', e.g. a literal or 'List()'.

A default is evaluated before the object exists, with no variables. See [Syntax](../dsl/types.md#syntax).

### TYP-027

No longer reported. It was given for `ref` on a type with a `Pair` where a reference would be held. A `Pair` that can hold an object with identity
is now an error whatever its mark ([TYP-040](#typ-040)), and `ref` on a `Pair` of values is [TYP-002](#typ-002). The number is not reused.

### TYP-028

**A `ref` property is, or holds, a `ListSeparated` (error).**
Hint: Use a List of the referred type: the separators of a ListSeparated are tokens, not references.

```
data Item { }
data A { ref val p: ListSeparated<Item, Item, Item> }
```

See [Syntax](../dsl/types.md#syntax).

### TYP-030

**A property marked `idn` that cannot be part of the identity (error).**
Hint: Make it a 'val' set by the constructor (a constructor parameter 'val idn p: T') or by an initialiser ('val idn p: T = e'), or remove 'idn' (see 'Equality' in the expressions documentation).

```
data Item {
  var idn name: String
}
```

The `idn` properties of a `data` type decide `==` on its objects, so their values must be known when an object is constructed and never change:
an `idn` property is a stored `val` set by a constructor parameter or by an initialiser, or a derived property with a derivation or implemented in Kotlin.
A `var`, a `ref`, a stored property that neither a constructor parameter nor an initialiser sets, or a derived property with neither a derivation nor
a Kotlin implementation is an error. See [Equality](../dsl/expressions.md#equality).

### TYP-031

No longer reported. It was given for a `ref` property whose type a value or singleton type is below; `ref` may now refer to value and singleton objects.
The number is not reused.

### TYP-032

**Parameter defaults depend on each other in a cycle (error).**
Hint: Remove the creation from one default in the cycle, give the argument in it, e.g. make the parameter nullable and give '$nothing', or require the argument.

```
data A {
  constructor(x: A = A() { })
}
```

Creating an `A` without `x` evaluates the default, which creates an `A` without `x`, and so on. There is a step from a default to each parameter
with a default that a creation or method call in it leaves out; the cycle may go through other types and methods, and the message names it.
Giving the argument breaks the cycle: `constructor(x: A? = A(x := $nothing) { })` is fine. The check counts every creation and call in a default,
also one inside a lambda or a branch that is not taken. See [Syntax](../dsl/types.md#syntax).

### TYP-033

No longer reported. It was given for a union of tuple types that differ only in their marks, or of a marked tuple type and `Any`.
A tuple value now keeps its marks, so it is clear which alternative it belongs to; building a tuple against such a union needs
the tuple's type to be clear (see [Tuples](../dsl/expressions.md#tuples)). The number is not reused.

### TYP-034

**A constructor parameter that is not used (warning).**
Hint: Mark it 'val' or 'var' to set the property of that name, read it in an initialiser, or remove it: a plain parameter is used only by initialisers and Kotlin constructors.

```
data Person {
  constructor(val name: String, nickname: String)
}
```

A parameter without `val` or `var` sets no property (see [Syntax](../dsl/types.md#syntax)). Only an initialiser (`val n: String = nickname`, see
[Defining expressions](../dsl/types.md#defining-expressions)) or the constructor of a Kotlin class could use it,
and `Person` has none here (its objects are AsmStructures), so `nickname` is given and then dropped. Reported for a language's written types
definition; code that builds its own object mapping reports it with `ObjectMappingPolicy.checkImplementations`.

### TYP-035

**A declared method that the type's Kotlin class does not implement (error).**
Hint: Give the Kotlin class a function of that name whose parameters are exactly the declared ones (Integer is Long, Real is Double), or change the declaration.

```
data Greeter {
  fun shout(n: Integer): String
}
```

with the Kotlin class `class Greeter { fun shout(n: Int): String = ... }`: agl's `Integer` is a Kotlin `Long`, so no function fits.
A method is called on a Kotlin object by name, so its declaration must match a function exactly. Found by
`ObjectMappingPolicy.checkImplementations` (see [How objects are mapped to types](../dsl/expressions.md#how-objects-are-mapped-to-types)), which the code that builds a mapping for Kotlin
objects calls once. On the JVM every class is checked; on other platforms only classes registered with kotlinx-reflect.

### TYP-036

**A property marked `cmp` has a type that holds singletons and no other objects with identity (error).**
Hint: Remove the 'cmp' (or mark it 'ref'): a singleton exists once and is never owned.

```
singleton Hide
data Action { cmp val kind: Hide }
```

Write `val kind: Hide` or `ref val kind: Hide`. A `cmp` property whose type can also hold data objects (e.g. `cmp val kind: Hide | Show`, with `data Show`)
is fine: a singleton it holds is not owned. See [Syntax](../dsl/types.md#syntax).

### TYP-037

**A property of a value type can hold something other than values (error).**
Hint: Give the property a type built only from values (primitives, enums, value types, and collections, tuples or Pairs of them), or make the owning type a data type.

```
data Person
value Owner(val p: Person)
```

A value is compared by its properties, and it has no identity, so it must not hold objects with identity, references or marks.
`value ReferenceKey(val part: List<String>)` is fine. See [Syntax](../dsl/types.md#syntax).

### TYP-038

**A method that redefines an inherited method gives a default (error).**
Hint: Remove the default: the redefinition inherits the default of the method it redefines, and the parameter stays optional.

```
interface S { fun f(x: Integer = 0): Integer }
data A : S { fun f(x: Integer = 1): Integer }
```

Only a first declaration gives a default, so a call through `S` and a call through `A` use the same one. Write `fun f(x: Integer): Integer` in `A`.
See [Method defaults](../dsl/types.md#method-defaults).

### TYP-039

**A type inherits different defaults for one method parameter (error).**
Hint: Give the default in only one first declaration, e.g. in a common supertype: redefining the method does not help, a redefinition cannot give a default.

```
interface A { fun f(x: Integer = 1): Integer }
interface B { fun f(x: Integer = 2): Integer }
data C : A, B { }
```

A call `c.f()` would not know which default to use. One first declaration reached on two paths (a diamond) is fine.
See [Method defaults](../dsl/types.md#method-defaults).

### TYP-040

**A Pair whose type can hold an object with identity (error).**
Hint: Use a tuple type with marked fields instead, e.g. 'TupleType<cmp first: Item, ref second: Other>', or a data type.

```
data Item { }
data A { cmp val p: Pair<String, Item> }
```

A `Pair` can't say whether it owns or refers to the object it holds. Write `val p: TupleType<first: String, cmp second: Item>`.
See [Syntax](../dsl/types.md#syntax).

### TYP-041

**A property marked `cmp` or `ref` as a whole whose tuple type also marks fields (error).**
Hint: Mark either the property or the fields of its tuple type, not both.

```
data Item { }
data A { cmp val t: TupleType<cmp a: Item, n: Integer> }
```

`cmp` (or `ref`) on the property marks every field that can hold an object with identity. Write `cmp val t: TupleType<a: Item, n: Integer>`
or `val t: TupleType<cmp a: Item, n: Integer>`. See [Syntax](../dsl/types.md#syntax).

### TYP-042

**A Map key type holds a tuple field marked `ref` (error).**
Hint: A Map key cannot hold a reference; key by the object.

```
data Item { }
data A { val m: Map<TupleType<ref a: Item>, Integer> }
```

A reference is resolved later, so a key holding one would change when it is resolved. Elements of a `Set`, `OrderedSet` or `Bag`
may hold references: elements that become equal at resolution are merged. See [Syntax](../dsl/types.md#syntax).

### TYP-043

**The type of an `idn` property holds a tuple field marked `ref` (error).**
Hint: A key cannot hold a reference; read the referred object's identifying values through the 'ref' property instead.

```
data Item { }
data A {
  constructor(val idn t: TupleType<ref a: Item>)
}
```

The identity of an object must not hold a reference. See [Syntax](../dsl/types.md#syntax).

### TYP-044

**A `Map` key type holds an object type whose key is set only when references are resolved (error).**
Hint: Key the Map by the object's identifying values, e.g. a String, or use a List of Pairs (see 'Keys' in the types documentation).

```
data Link { ref var target: Node?  drv idn id: String }     // 'id' implemented in Kotlin
data Model { ref var byLink: Map<Link, String> }
```

See [Keys](../dsl/types.md#keys).

### TYP-045

**Derived properties, or methods without parameters, read each other in a cycle on the same object (error).**
Hint: Compute one of them from stored properties, so that reading it does not lead back to itself on the same object.

```
data A {
  drv x: Integer = y + 1
  drv y: Integer = x
}
```

Reading `x` reads `y`, which reads `x` again: it would never end. A method with parameters may call itself. See [Defining expressions](../dsl/types.md#defining-expressions).

### TYP-046

**An initialiser reads a property that is not initialised before it (error).**
Hint: An initialiser sees only the constructor parameters and the properties initialised before it: move it below the property it reads, or read a constructor parameter.

```
data A {
  constructor(n: Integer)
  val a: Integer = b
  val b: Integer = n
}
```

Initialisers run in order, supertypes first, before the object exists. See [Defining expressions](../dsl/types.md#defining-expressions).

### TYP-047

**An initialiser reads a constructor parameter that a constructor of the type does not have (error).**
Hint: Add the parameter to that constructor, or redefine the property in this type with its own initialiser.

```
data A {
  constructor(n: Integer)
  constructor()
  val a: Integer = n
}
```

Every constructor of the type created must give each parameter that its initialisers, and those of its supertypes, read.
See [Defining expressions](../dsl/types.md#defining-expressions).

### TYP-048

**Creating an object runs initialisers or defaults that create objects of the same kind again, with nothing that can stop it (error).**
Hint: Creating the object would never end: make one of the initialisers depend on a constructor parameter (so the recursion can stop), or remove the creation.

```
data Node {
  constructor()
  cmp val next: Node = Node() { }
}
```

See [Defining expressions](../dsl/types.md#defining-expressions).

### TYP-049

**A type inherits different defining expressions for one member (error).**
Hint: Redefine the member in this type, with its own expression.

```
interface X { drv d: Integer = 1 }
interface Y { drv d: Integer = 2 }
data Z : X, Y { }
```

Which expression `Z` would use is not clear. If one supertype redefines the other's declaration, its expression is used.
See [Defining expressions](../dsl/types.md#defining-expressions).

### TYP-050

**A derived `idn` property reads something a key may not depend on (error).**
Hint: A key may read only 'val' properties set when the object is created (by a constructor parameter or an initialiser), derived properties and methods with an agl body that pass the same check, std functions and methods written in Kotlin; it may create objects of 'value' types only; not 'var' properties or '$identity'.

```
data A {
  constructor(val n: String)
  var m: String
  drv idn k: String = n + m
}
```

A key must not change after the object is created. See [Syntax](../dsl/types.md#syntax).

A method written in Kotlin (or given by a binding) is not checked: its writer must make sure it gives the same result each time and reads only what a key may read.

### TYP-051

**Keys depend on each other in a cycle through single, non-nullable `ref` properties (error).**
Hint: Make one of the 'ref' properties on the cycle nullable (so a chain can end), or compute the key without the referred object's key (see 'Keys' in the types documentation).

```
data Package {
  constructor(val name: String, ref val parent: Package)
  drv idn id: String? = parent.id + name
}
```

Every package needs a parent whose key is known first, so no package could ever get a key. With `ref val parent: Package?` the chain ends at a package
without a parent. See [Keys](../dsl/types.md#keys).

### TYP-052

**Both ends of an association are `cmp` (error).**
Hint: Make one of the ends 'ref' (see 'Associations' in the types documentation).

```
data Whole { }
data Part { }
association { end cmp var part: Part?  end cmp var whole: Whole? }
```

Each object would own the other. See [Associations](../dsl/types.md#associations).

### TYP-053

**The opposite of a `cmp` association end holds several objects (error).**
Hint: Give the opposite end a single type, such as 'Whole?' instead of 'List<Whole>' (see 'Associations' in the types documentation).

```
data Whole { }
data Part { }
association { end cmp var part: List<Part>  end ref var whole: List<Whole> }
```

A part could then have several owners. See [Associations](../dsl/types.md#associations).

### TYP-054

**The name of an association end is already used by the type that gets it, a supertype or a subtype (error).**
Hint: Give the end a name that the type, its supertypes and its subtypes do not use (see 'Associations' in the types documentation).

```
data Person { var name: String }
data Car { }
association { end ref var name: Car?  end ref var owner: Person? }
```

`Person` already has `name`, and a name must say which property or end is meant. See [Associations](../dsl/types.md#associations).

### TYP-055

**A redefinition of an association end changes it (error).**
Hint: Redefine the end with the same type and the same characteristics, as a stored property (see 'Associations' in the types documentation).

```
data Animal { }
data Dog : Animal { }
data Person { }
data Child : Person { ref var pet: Dog? }
association { end ref var pet: Animal?  end ref var owner: Person? }
```

The end is set from the other side (`animal.owner := child`) without seeing the redefinition, so `Child.pet` could get a cat.
See [Associations](../dsl/types.md#associations).

### TYP-056

**A value type's body declares something other than a lookup property, or 'lookup' is written in the wrong place (error).**
Hint: A value type's body declares only lookup properties, 'drv q: T? = lookup(c, n)', where c and n are stored properties of the value type, and a value interface only 'val' properties and lookup properties; 'lookup' is not allowed anywhere else (see 'Lookup properties' in the types documentation).

```
value Key(val name: String) { val other: String }
```

A value holds only its constructor parameters; its body may only find objects. A value interface declares only `val` properties and lookup
properties (`value interface K { var n: String }` is also this error). See [Lookup properties](../dsl/types.md#lookup-properties) and
[Value interfaces](../dsl/types.md#value-interfaces).

### TYP-057

**The type of a lookup property is not a nullable data or interface type (error).**
Hint: Declare the lookup property as 'T?', where T is a data or interface type, not a value interface (see 'Lookup properties' in the types documentation).

```
data Item { val name: String }
value Key(val context: String, val name: String) { drv item: Item = lookup(context, name) }
```

A lookup may find nothing (before resolution, or when no object has that name), so its type is `Item?`. It finds objects with identity,
so `T` is never a value interface. See [Lookup properties](../dsl/types.md#lookup-properties).

### TYP-058

**A value interface has a supertype or subtype of the wrong kind (error).**
Hint: Only value types and value interfaces may extend a value interface, and a value interface extends only value interfaces: make the type a value type or value interface, or use a plain interface (see 'Value interfaces' in the types documentation).

```
value interface Key { }
data Thing : Key { }
```

Every object of a value interface must be a value, so a data type, singleton or plain interface can't be below one, and a value interface can't
be below a plain interface. See [Value interfaces](../dsl/types.md#value-interfaces).

### TYP-059

**A value type is a supertype (error).**
Hint: A value type is never a supertype: put the shared properties in a value interface and extend that (see 'Value interfaces' in the types documentation).

```
value K(val n: String)
value L : K(val n: String)
```

A value is compared by its type and its stored properties, so a value type has no subtypes; shared properties go in a value interface.
See [Value interfaces](../dsl/types.md#value-interfaces).

### TYP-060

**Two constructors of a type have the same parameter names (error).**
Hint: Rename a parameter of one of the constructors, or remove one of them: a creation chooses its constructor by the names of its arguments (see 'Which constructor' in the types documentation).

```
data Point {
  constructor(val x: Integer, val y: Integer)
  constructor(val y: Integer, val x: Integer)
}
```

`Point(x := 1, y := 2) { }` fits both, whatever the order of the parameters. See [Which constructor](../dsl/types.md#which-constructor).

