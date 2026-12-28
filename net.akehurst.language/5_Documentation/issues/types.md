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
Hint: Remove the 'cmp' or 'ref': they are only for data and interface types, and collections or unions of them.

```
data Person { cmp name: String }
```

A `String` is a value: it has no identity, so it is neither owned nor referred to. Write `name: String`.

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

**An association end has a type that is not found or is not a data type (error).**
Hint: Give each end a data type, or List<T> of a data type T.

```
data Person { }
association { end owner: Person  end name: String }
```

An association links objects, so each end is a data type (or a list of one). The association is not created.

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

### TYP-030

**A property marked `idn` that cannot be part of the identity (error).**
Hint: Make it a 'val' set by the constructor (a constructor parameter 'val idn p: T'), or remove 'idn' (see 'Equality' in the expressions documentation).

```
data Item {
  var idn name: String
}
```

The `idn` properties of a `data` type decide `==` on its objects, so their values must be known when an object is constructed and never change:
an `idn` property is a stored `val` set by a constructor parameter, or a derived property implemented in Kotlin. A `var`, a `ref`, a stored property
that no constructor parameter sets, or a derived property with no Kotlin implementation is an error. See [Equality](../dsl/expressions.md#equality).
