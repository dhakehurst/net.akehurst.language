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

## Giving a processor your own types

Pass a types string as `typeStr`. A namespace named after the grammar's qualified name (`example.Shapes`)
is used by the default transform: the properties you declare are kept, the missing ones are generated.

```kotlin
val types = """
    namespace example.Shapes
      data Circle { val name: String  val colour: String? }
"""
val processor = Agl.processorFromStringSimple(GrammarString(grammar), typeStr = TypesString(types)).processor!!
// Circle has the properties name, colour and (generated) radius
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
  union Number { Integer | Real }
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
| `value Name(val p: T)` | a value type with one constructor parameter |
| `collection Name<E> : Super<E> { properties methods }` | a collection type, the supertypes and body are optional |
| `data Name<T> : Super { constructor(...) properties methods }` | a class with properties and methods |
| `interface Name : Super { properties methods }` | an interface |
| `union Name { A \| B }` | one of the listed types |
| `association { end val a: A  end var b: B }` | a two-way link between two types |

A property is `characteristics name: Type`, where `Type?` is nullable and `List<T>` is a list.
A stored property must say `val` or `var` (see [Read-only and writable properties](#read-only-and-writable-properties)).

A constructor parameter is `characteristics name: Type`, optionally followed by `= expression`, a default value in agl expression notation,
e.g. `constructor(val name: String, val options: Options = Options() { }, val tags: List<String> = List())`.
A constructor parameter with characteristics (`val`, `var`, `cmp`, `ref`, ...) defines the property of that name, which takes the value of the parameter, and so must say `val` or `var`;
a parameter without characteristics is only an argument of the constructor and is not linked to a property of the same name
(2_architecture/references-and-keys.md RQ2), e.g. `constructor(ref val str typeDefinition: TypeDefinition, ...)`.
When an object is created without an argument for a parameter that has a default value (by an expression such as `Thing(name := 'a') { }`, or by an m2m object template),
the default value is used. It is evaluated with no variables, each time it is used.

A method is `fun name(p1: T1, p2: T2): ReturnType`. It declares only the method; its implementation comes from the Kotlin mapping of the type, given in code.
A method must not change the state of its object or of its arguments: it computes a result (see [Type parameters and variance](#type-parameters-and-variance)).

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
A property whose type is a primitive, enum, value, singleton or tuple type, or a collection of only those (e.g. `List<String>`), holds a value:
a value has no identity, so it is neither owned nor referred to, and writing `cmp` or `ref` on such a property is an error.
A property whose type can hold anything, `Any` or a type parameter (or a collection of those, e.g. `Map<String, Any>`), may hold values or objects,
so whether it owns or refers to them can't be checked: writing `cmp` or `ref` on it is an error, it is left unmarked and treated as `cmp`.

A tuple is a value too, so a tuple-typed property has no `cmp` or `ref`; instead each field of the tuple that holds objects says it,
e.g. `t: TupleType<cmp item: Item, ref link: Item, name: String>`.

The standard types (`String`, `Integer`, `Real`, `Boolean`, `Any`, `List`, `Set`, `Map`, ...) are in the namespace `std`.
A type found by its simple name is searched for in the namespace's own types, then its imports, and in the other namespaces of the domain, with `std` always searched last,
so a type of a language hides a `std` type with the same name (e.g. KerML `Type` and `std.Type`); use the qualified name `std.Type` for the std one.
A type named in the types definition of a language (a property, constructor parameter, supertype, union alternative or type argument) that is not found this way, once the types from the grammar are added, is an error.
A name with `$` (for example the property names `$value`, `$list` or the type name `Rule$1`) is generated, e.g. by the default transform created from a grammar. Such a name can't be defined by a user: it is an error, unless the semantic analysis option `AglTypes.OPTIONS_KEY_ALLOW_GENERATED_NAMES` is set, which allows the text written by `asString()` for generated types to be parsed back.

## Read-only and writable properties

A stored property (a property, an association end, or a constructor parameter that defines a property) says whether it is read only, `val`,
or can be changed, `var`; there is no default, so leaving out both is an ERROR. A `val` property is set when its object is created.
A derived property (`drv`) is computed from other properties, so it can never be changed: it is always read only and says neither,
and writing `val` or `var` on it is an ERROR.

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
because a `Shape` could otherwise be written into a `G<Circle>` through a `G<Shape>`. `val` and derived properties, and method parameters,
do not make a type parameter invariant (a method does not change the state of its object or its arguments).

```
data Box<T> { val content: T }    // Box<Circle> conforms to Box<Shape>
data Cell<T> { var content: T }   // Cell<Circle> does not conform to Cell<Shape>
```

## Redefined properties

A property with the name of a property of a supertype redefines it. Its type must conform to the inherited type, so that a value read through the supertype
has the type the supertype says: `data A { val p: C? }` and `data B : A { val p: D }` (with `D` a subtype of `C`) is fine, `val p: String` in `B` is an ERROR, and so is `val p: C?` redefining `val p: C`.
If the inherited property is `var`, the types must be the same, because a value can also be written through the supertype.
A `var` may redefine a `val` with a conforming type: `data B : A { var p: D }` is fine, it is written only through `B`.
The error's hint gives the type to use.

