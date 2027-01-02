# Expression issue codes (EXP)

Issues found in an expression (see [the expression language](../dsl/expressions.md)), wherever it is used: in an
asm-transform, references, format, completion or m2m-transform definition. The code and hint of each are defined in
`ExpressionsIssues` (`agl-processor/src/commonMain/kotlin/expressions/processor/ExpressionsIssues.kt`). See [Issue codes](README.md).
A DSL that reports an issue of one of its expressions adds its own context to the message (e.g. the rule), and keeps the
expression issue's code and hint.

The codes are in three groups:

- EXP-001.. are found when an expression is typed, before it is evaluated (the DSLs type their expressions when the definition is checked);
- EXP-101.. are found when an expression is evaluated;
- EXP-130.. are found when a value is read from, or given to, a Kotlin object (by reflection or by a mapping).
  They usually show a mismatch between the types and the Kotlin classes bound to them, not a fault in the expression.

The examples are checked by `test_Doc_ExpressionsIssues`. The typing examples are typed with `$self` of type `Circle`,
from these types; the evaluation examples are evaluated without `$self`.

```
namespace example
  import std
  enum Kind { ROUND, SQUARE }
  data Circle {
    name: String
    radius: Integer
    kind: Kind
    label: String?
    tags: List<String>
    sizes: Map<String, Integer>
    visible: Boolean?
  }
```

### EXP-001

**The type has no property of that name (error).**
Hint: Check the name against the properties of the type.

```
diameter
```

### EXP-002

**A property is read from a value that is not of a data or interface type (error).**
Hint: none.

Only data and interface types have properties. There is no example: the strict typing that most DSLs use reports [EXP-001](#exp-001) for this.

### EXP-003

**The enum type has no literal of that name (error).**
Hint: Check the name against the literals of the enum type.

```
Kind.OVAL
```

When evaluated, this is reported too (also as EXP-003).

### EXP-004

**A type name does not resolve (error).**
Hint: Check the type name; a type of another namespace needs an import.

```
$self as Square
```

A type of another namespace needs an import in the definition the expression is in. When evaluated, an unknown type is also EXP-004.

### EXP-005

**`&p` on a property that is not declared `ref` (error).**
Hint: Read the property without '&', or declare it 'ref'.

```
&name
```

`&` gives the reference of a `ref` property (see [References](../dsl/expressions.md#references)).

### EXP-006

**`.$self` follows a value, not a type name (error).**
Hint: none.

```
name.$self
```

### EXP-007

**`.definition` is used where the std type `TypeDefinition` is not visible (error).**
Hint: Import the namespace named in the message.

There is no example: it needs a types definition without the namespace that holds `TypeDefinition`.

### EXP-008

**`toEnum` is called on a value that is not a String (error).**
Hint: Call 'toEnum' on a String; a value that is already an enum needs no conversion.

There is no example: the strict typing that most DSLs use reports [EXP-009](#exp-009) for this. When evaluated, this is reported too (also as EXP-008).

### EXP-009

**The type has no method of that name (error).**
Hint: Check the name against the methods of the type.

```
name.reverse()
```

### EXP-010

**A method is called with the wrong number of arguments (error).**
Hint: none.

```
tags.getOrNothing()
```

The message gives the number of arguments the method takes.

### EXP-011

**Type arguments are given to a method that takes none (error).**
Hint: Remove the type arguments.

Only some std methods take type arguments, e.g. `toEnum<Kind>()`.

### EXP-012

**A collection aggregate (e.g. `sortedBy`, `groupBy`, `count`) is not given one lambda argument (error).**
Hint: none.

```
tags.sortedBy(1)
```

The message says how many lambdas the method takes.

### EXP-013

**The lambda given to a method gives a value of the wrong type (error).**
Hint: none.

```
tags.count({ t -> 1 })
```

`count` needs a lambda that gives a Boolean. The message says what the lambda must give.

### EXP-014

**`toEnum` without its enum type argument (error).**
Hint: Give the enum type, e.g. 'toEnum<Kind>()'.

```
name.toEnum()
```

### EXP-015

**`toEnum` with arguments (error).**
Hint: Remove the arguments, e.g. 'name.toEnum<Kind>()'.

`toEnum` converts the String it is called on, e.g. `name.toEnum<Kind>()`.

### EXP-016

**The type argument of `toEnum` is not an enum type (error).**
Hint: Give an enum type as the type argument.

```
name.toEnum<Circle>()
```

When evaluated, this is reported too (also as EXP-016).

### EXP-017

**A Map is indexed by a value that is not of its key type (error).**
Hint: none.

```
sizes[1]
```

The keys of `sizes` are Strings. When evaluated, this is reported too (also as EXP-017).

### EXP-018

**A `when` option on `$alternative` is not an alternative of the choice (error).**
Hint: none.

There is no example here: `$alternative` is the alternative of a grammar choice, used in an asm-transform rule. The message gives the number of alternatives.

### EXP-019

**A condition is a `Boolean?` (error).**
Hint: Write 'c == true' to treat $nothing as false (see 'Conditions' in the expressions documentation).

```
tags.filter({ t -> visible })
```

A condition must be a `Boolean`; `$nothing` is not `false` (see [Conditions](../dsl/expressions.md#conditions)).

### EXP-020

**A condition is not a Boolean (error).**
Hint: Compare the value to get a Boolean, e.g. 'x == 1' (see 'Conditions' in the expressions documentation).

```
tags.filter({ t -> t })
```

See [Conditions](../dsl/expressions.md#conditions).

### EXP-021

**A prefix operator on an operand of a type it is not defined for (error).**
Hint: none.

```
-name
```

### EXP-022

**An infix operator on operands of types it is not defined for (error).**
Hint: it depends on the operator, e.g. for `and`: It needs two Boolean operands, compare a value to get a Boolean (e.g. 'x == 1') (see 'Operand types of infix operators' in the expressions documentation).

```
radius and true
```

See [Operand types of infix operators](../dsl/expressions.md#operand-types-of-infix-operators).

### EXP-023

**A created object is given an argument that is neither a constructor parameter nor a property (error).**
Hint: Check the name against the constructor parameters and properties of the type.

```
Circle(diameter := 2) { }
```

### EXP-024

**`&p := ...` for a constructor parameter that does not define a `ref` property (error).**
Hint: Write the argument without '&'.

There is no example with these types, which have no `ref` property. `&` sets the reference of a `ref` property.

### EXP-025

**A value of the wrong sort is given to a `ref` property (error).**
Hint: none.

There is no example with these types, which have no `ref` property. `&p := ...` sets the reference (a name, a ReferenceKey or a reference) and `p := ...` the referred object; the message says which is wrong and what to write instead (see [References](../dsl/expressions.md#references)).

### EXP-026

**A value whose type does not conform to the declared type of an argument, property, variable or tuple field (error).**
Hint: If the value is always of the declared type, narrow it with 'as'; otherwise change the value or the declared type.

```
Circle() { name := label }
```

`label` is a `String?`, `name` is a `String`. Use `as` only where the value is known to be of the type: a failed `as` is an error when evaluated ([EXP-101](#exp-101)).

### EXP-027

**A variable has the name of a property of `$self` (warning).**
Hint: Write '$self.<name>' for the property, or rename the variable.

```
{ name := 'x' in name }
```

In the block, `name` is the variable.

### EXP-028

**`typeNamed` is not given one String argument (error).**
Hint: Give one String, e.g. typeNamed('ns.T').

```
typeNamed(1)
```

### EXP-029

**The text given to `typeNamed` is not a type reference (error).**
Hint: none.

The text must be the name of a type, possibly qualified, with type arguments if it has them.

### EXP-030

**No function of that name (error).**
Hint: Check the name against the std functions and the functions given to the processor.

```
area(radius)
```

When evaluated, this is reported too (also as EXP-030).

### EXP-031

**A function is called with the wrong number of arguments (error).**
Hint: none.

### EXP-032

**A namespace of an expressions definition defines two functions of the same name (error).**
Hint: Rename one of them, or remove one.

The first one is kept.

### EXP-033

**A List is indexed by a value that is not an `Integer` (error).**
Hint: Index a List by an Integer position, e.g. 'l[0]'; a Map is indexed by its key (see 'Indexes' in the expressions documentation).

```
tags['a']
```

See [Indexes](../dsl/expressions.md#indexes).

### EXP-034

**An index on a value that is neither a `List` nor a `Map` (error).**
Hint: Convert the value first, e.g. 's.toList()[0]', or use a method such as 'first' (see 'Indexes' in the expressions documentation).

```
tags.toSet()[0]
```

A `Set`, `OrderedSet` or `Bag` has no positions to index; `s.toList()[0]` takes the first element in the order of `s`.
A value typed `Any` is not checked (see [Indexes](../dsl/expressions.md#indexes)).

### EXP-035

**`==` or `!=` with an object that the expression builds, of a `data` type without `idn` properties (warning).**
Hint: A data object without 'idn' properties equals only itself: compare a property, give the type 'idn' properties, or give the type an identity ('identify T by ..') (see 'Equality' in the expressions documentation).

```
$self == Circle() { }
```

An object of a `data` type without `idn` properties is equal only to itself, so it is never equal to an object built here: the result is always
`false` (`true` for `!=`). See [Equality](../dsl/expressions.md#equality). In an m2m template a built object is read as a template instead, without this warning.

### EXP-036

**`$self` in a function body or a parameter default (error).**
Hint: Pass the object as a parameter, e.g. 'fun f(o: T) = o.p' (see 'Functions' in the expressions documentation).

```
fun label(): String = $self.name
```

A function defined in a file has no receiver, and a default is evaluated before the object or call exists (see [Functions](../dsl/expressions.md#functions)).

### EXP-037

**A call on a union receiver leaves out an argument whose default differs between the alternatives (error).**
Hint: Give the argument: the alternatives of the receiver take its default from different declarations (see 'Method defaults' in the types documentation).

```
interface A { fun f(x: Integer = 1): Integer }
interface B { fun f(x: Integer = 2): Integer }
```

With `u: A | B`, `u.f()` would use a different default depending on the object; write `u.f(1)`. See [Method defaults](../dsl/types.md#method-defaults).

### EXP-038

**An unmarked tuple given where a tuple type with fields marked `ref` is expected (error).**
Hint: Declare the variable's type, e.g. 'x: TupleType<ref a: Item> := tuple { a := o }', or build the tuple where it is used, so that it takes the marks of the type it is given to (see 'Tuples' in the expressions documentation).

```
{ t := tuple { e := $self } in Holder() { p := t } }
```

With `Holder` having `p: TupleType<ref e: Circle>`, the variable `t` holds a tuple without marks, and there is no conversion: declare its type,
`{ t: TupleType<ref e: Circle> := tuple { e := $self } in Holder() { p := t } }`, or build it where it is given,
`Holder() { p := tuple { e := $self } }` (see [Tuples](../dsl/expressions.md#tuples)).

### EXP-039

**A field of a tuple literal given in the wrong form for its mark (error).**
Hint: At a field marked 'ref', 'a := o' gives the object and '&a := e' a name, ReferenceKey or reference; a field that is not marked takes only 'a := e' (see 'Tuples' in the expressions documentation).

```
Holder() { p := tuple { e := 'c1' } }
```

Field `e` is marked `ref`, so a name is given with `&e := 'c1'`. The error is also given for `&e := o` with an object, for `&` at a field that
is not marked, and for a name at a field that refers only to singletons (give the singleton itself). See [Tuples](../dsl/expressions.md#tuples).

### EXP-040

**A tuple literal given to a union type that more than one tuple alternative accepts (error).**
Hint: Give the tuple types of the union different field names, or use a named data type for one of them (see 'Tuples' in the expressions documentation).

```
Holder() { q := tuple { e := $self } }
```

With `q: TupleType<ref e: Circle> | TupleType<e: Circle>`, both alternatives accept the tuple, so its marks are not known
(see [Tuples](../dsl/expressions.md#tuples)).

### EXP-041

**A named type argument given to a type other than `TupleType`, or a `TupleType` with unnamed type arguments (error).**
Hint: Name every type argument of 'TupleType' (its fields, 'TupleType<a: String>'), and no type argument of any other type (see 'Tuples' in the expressions documentation).

```
tags as List<t: String>
```

A named type argument is a field of a tuple type; write `List<String>`, or `List<TupleType<t: String>>` for a list of tuples
(see [Tuples](../dsl/expressions.md#tuples)).

### EXP-042

**A field marked `ref` of a tuple type written in an expression, whose type holds no objects to refer to (error).**
Hint: Mark 'ref' only a field whose type holds only objects to refer to: data, interface, value or singleton types, or collections or unions of them (see 'Tuples' in the expressions documentation).

```
$self as TupleType<ref n: String>
```

The same rules as for a `ref` property apply to every field marked `ref` (see [Tuples](../dsl/expressions.md#tuples) and
[TYP-002](types.md#typ-002)).

### EXP-043

**An `idn` property, or a property of a `value` type, is set in the block of a created object (error).**
Hint: Give it as a constructor argument, 'T(p := e)': only the constructor sets an 'idn' property or a property of a value type (see 'Setting properties' in the expressions documentation).

With `data Tagged { constructor(val idn id: String) }`

```
Tagged(id := 'a') { id := 'b' }
```

The key of an object (its `idn` values) and every value object are fixed when the constructor ends
(see [Setting properties](../dsl/expressions.md#setting-properties)).

### EXP-101

**`as` on a value that is not of the target type (error).**
Hint: Use 'as?' where the value may be of another type, it gives $nothing, and keep the result nullable or filter out $nothing (see 'Failed casts' in the expressions documentation).

```
'abc' as Integer
```

The evaluation fails up to the nearest place whose type is nullable, which gets `$nothing` (see [Failed casts](../dsl/expressions.md#failed-casts)).
`$nothing as T` is also a failed cast unless `T` is nullable; the hint then names `as T?` or `as? T`.

### EXP-102

**Division by zero with `/` or `%`, of `Integer`s or `Real`s (error).**
Hint: Check the divisor first, e.g. 'd == 0 ? $nothing : x / d' for a nullable result (see 'Partial operations' in the expressions documentation).

```
7 / 0
```

See [Partial operations](../dsl/expressions.md#partial-operations).

### EXP-103

**A List index out of range (error).**
Hint: Check the index against 'size' first (see 'Partial operations' in the expressions documentation).

```
List(1, 2)[2]
```

See [Partial operations](../dsl/expressions.md#partial-operations).

### EXP-104

**`first` or `last` of an empty collection (error).**
Hint: it names the property, e.g. Check 'isEmpty' first, e.g. 'l.isEmpty ? $nothing : l.first' for a nullable result (see 'Partial operations' in the expressions documentation).

```
List(1).filter({ x -> x == 2 }).first
```

### EXP-105

**A `ref` property whose reference is not resolved is read, and its type is not nullable (error).**
Hint: it names the property: Read '&p' for the reference itself, or check '&p.value != $nothing' first (see 'References' in the expressions documentation).

See [References](../dsl/expressions.md#references).

### EXP-106

**A property that has no value is read, and its type is not nullable (error).**
Hint: Declare it nullable if it may have no value (see 'Nullable types' in the expressions documentation).

See [Nullable types](../dsl/expressions.md#nullable-types).

### EXP-107

**The type of an element of a created List or Map is not found (error).**
Hint: none.

### EXP-108

**An element of a created List does not conform to its element type (error).**
Hint: none.

### EXP-109

**A value of a created Map does not conform to its value type (warning).**
Hint: none.

### EXP-110

**An operator is applied to values of types it is not defined for (error).**
Hint: none.

Typing reports such operands first (EXP-021, EXP-022); this is found only where the types were not known.

### EXP-111

**`a - b` on Strings where `b` is not a suffix of `a` (warning).**
Hint: none.

```
'abc' - 'x'
```

The value is `$nothing`.

### EXP-112

**`$self` is used where no `$self` is given (error).**
Hint: none.

```
$self
```

### EXP-113

**A special value (`$name`) is not given, and `$self` has no property of that name (error).**
Hint: none.

### EXP-114

**A name is neither a value given to the evaluation nor a property of `$self` (warning).**
Hint: none.

The value is `$nothing`.

### EXP-115

**`toEnum` on a String that is not a literal of the enum type (warning).**
Hint: none.

The value is `$nothing`.

### EXP-116

**More than one index value for a List or a Map (error).**
Hint: Give one index value, e.g. 'l[0]'.

```
List(1, 2)[0, 1]
```

### EXP-117

**An index operation on a value that is not a List or a Map (error).**
Hint: none.

### EXP-118

**A List index that is not an Integer (error).**
Hint: none.

```
List(1, 2)['a']
```

### EXP-119

**The key or value type of a Map value is not found (error).**
Hint: none.

### EXP-120

**The value of a condition is not a Boolean (error).**
Hint: none.

Typing reports such conditions first (EXP-019, EXP-020).

### EXP-121

**`typeNamed` with the name of no type (warning).**
Hint: none.

```
typeNamed('example.Square')
```

The value is `$nothing`.

### EXP-122

**An object is created of a type that is not a data type or value type (error).**
Hint: none.

### EXP-123

**No constructor of the type takes the arguments given, or several do (error).**
Hint: Give the arguments of one of the constructors listed in the message (see 'Which constructor' in the types documentation).

```
Circle(colour := 'red') { }
```

The constructor is chosen by the names of the arguments written: the one whose parameter names include all of them and whose parameters
without a default are all written. When two constructors fit (their other parameters have defaults), give an argument that tells them apart.
See [Which constructor](../dsl/types.md#which-constructor).

### EXP-124

**An arithmetic operation on `Real`s whose result is not finite (error).**
A `Real` is always finite: there is no infinity and no NaN.
Hint: A Real is always finite: keep the values in range, or check them first (see 'Partial operations' in the expressions documentation).

```
'1.0E308'.toReal() * 10
```

See [Partial operations](../dsl/expressions.md#partial-operations).

### EXP-125

**An arithmetic operation on `Integer`s whose result is outside the range of an `Integer`, 64 bits (error).**
Hint: An Integer has 64 bits: keep the values in range, or use Reals (see 'Partial operations' in the expressions documentation).

```
9223372036854775807 + 1
```

This holds for `+`, `-`, `*`, `/` (only `-9223372036854775808 / -1`), prefix `-` and `sum`. See [Partial operations](../dsl/expressions.md#partial-operations).

### EXP-126

**`m[k]` on a `Map` that has no key `k` (error).**
Hint: Use 'm.getOrNothing(k)' where the key may be missing, it gives $nothing (see 'Partial operations' in the expressions documentation).

```
Map(Pair('a', 1))['b']
```

`m[k]` is typed `V`; `m.getOrNothing(k)` is typed `V?` and gives `$nothing` for a missing key. See [Partial operations](../dsl/expressions.md#partial-operations).

### EXP-127

**A Kotlin `Set` or `Map` read from a Kotlin object has two elements (or keys) that are equal for agl (error).**
Hint: agl compares objects by their 'idn' properties, or as the same object, not by Kotlin equals: make the Kotlin equals of the element class agree (see 'Equality' in the expressions documentation).

Kotlin keeps the elements of a `Set` apart by Kotlin `equals`; agl compares them with its own `==` (see [Equality](../dsl/expressions.md#equality)).
When the two disagree, the collection would hold two equal elements, which an agl `Set` or `Map` never does. The message names the elements.

### EXP-128

**Storing an agl collection into a Kotlin `Set` or `Map` property would merge elements (or keys) that agl keeps apart (error).**
Hint: agl compares objects by their 'idn' properties, or as the same object, not by Kotlin equals: make the Kotlin equals of the element class agree (see 'Equality' in the expressions documentation).

The Kotlin `Set` or `Map` would have fewer elements than the agl one, because Kotlin `equals` finds two of them equal. The property is not set;
the message names the merged element. See [Equality](../dsl/expressions.md#equality).

### EXP-130

**A mapping between a Kotlin object and its value failed (error).**
Hint: none.

The message is the mapping's; its cause is the issue's data.

### EXP-131

**A function with only a suspend binding is called by a non-suspending evaluation (error).**
Hint: none.

### EXP-132

**Creating a Kotlin object gave null (error).**
Hint: none.

### EXP-133

**The object has no property of that name (error).**
Hint: none.

### EXP-134

**A Tuple value is not held as a Map (error).**
Hint: none.

### EXP-135

**Reading a property of a Kotlin object gave null (error or warning).**
Hint: none.

### EXP-136

**The value of a `ref` property of a Kotlin object is neither of the declared type nor a kotlinx Reference to one (error).**
Hint: none.

### EXP-137

**Reading a property of a Kotlin object threw an exception (error).**
Hint: none.

The exception is the issue's data.

### EXP-138

**The type declares the property, but the Kotlin class of the object has no property of that name (error).**
Hint: none.

### EXP-139

**The arguments given to a method of a Kotlin object do not fit it (error).**
Hint: none.

### EXP-140

**Calling a method of a Kotlin object threw an exception (error).**
Hint: none.

The exception is the issue's data.

### EXP-141

**The Kotlin object has no method of that name (error).**
Hint: none.

### EXP-142

**Calling a method of a Kotlin object gave null (error or warning).**
Hint: none.

### EXP-143

**A declared method has no execution (binding) (error).**
Hint: none.

### EXP-144

**Calling a function threw an exception (error).**
Hint: none.

The exception is the issue's data.

### EXP-145

**Calling a function gave null (error).**
Hint: none.

### EXP-146

**A collection operation on a value that is not a collection of the expected kind (error).**
Hint: none.

### EXP-147

**A List index out of range when a List is read through its Kotlin object (warning).**
Hint: none.

The value is `$nothing`.

### EXP-148

**A tuple whose type marks a field `ref` but whose value does not hold it as a marked field (error).**
Hint: Give the tuple its marks: a tuple from Kotlin holds a kotlinx Reference at each field marked 'ref' and records the marks (see 'Tuples' in the expressions documentation).

The read gives `$nothing`. A Kotlin `Map` used as a tuple has no marks, so it can't be a tuple whose type has marked fields
(see [Tuples](../dsl/expressions.md#tuples)).

### EXP-151

**A method without a body is called on an object created by agl (error).**
Hint: Give the method a body ('fun m(x: T): R = e'), or create the object from a Kotlin class that implements it (see 'Defining expressions' in the types documentation).

```
data Item { fun size(): Integer }
```

`Item() { }.size()` has nothing to run: an object created by agl has no Kotlin code. The call gives `$nothing`.
See [Defining expressions](../dsl/types.md#defining-expressions).

### EXP-152

**A derived property without a derivation is read on an object created by agl (error).**
Hint: Give the property a derivation ('drv p: T = e'), or create the object from a Kotlin class that implements it (see 'Defining expressions' in the types documentation).

```
data Item { drv size: Integer }
```

The read gives `$nothing`. See [Defining expressions](../dsl/types.md#defining-expressions).

### EXP-153

**Reading a derived property (or calling a method without parameters) of an object leads back to reading it again on the same object (error).**
Hint: The derivation leads back to itself on the same object, so it would never end: compute it from other properties (see 'Defining expressions' in the types documentation).

```
data Node {
  constructor(ref val other: Node)
  drv x: Integer = other.x
}
```

When `other` refers back to the same node, reading `x` reads `x` of the same node again. A cycle within one type is found
before evaluation ([TYP-045](types.md#typ-045)); one through other objects is found here. The read gives `$nothing`.
See [Defining expressions](../dsl/types.md#defining-expressions).

### EXP-154

**A `val` that has an initialiser is assigned (error).**
Hint: Remove the assignment: the initialiser sets the property. To set it from outside, make it a 'var', or a constructor parameter without an initialiser (see 'Defining expressions' in the types documentation).

```
data A { constructor(n: Integer)  val a: Integer = n }
```

`A(n := 1) { a := 2 }` is an error: `a` is set only by its initialiser. The same holds where an asm-transform sets `a`: in a rule,
a modify rule or a modify clause (`modify ($result.item) { u: A -> a := 2 }`). An initialised `var` may be assigned afterwards.
See [Defining expressions](../dsl/types.md#defining-expressions).

### EXP-149

**A modify rule or modify clause sets a property that the object's own type declares derived, `idn` or as a `val` with an initialiser, or that belongs to a `value` type (error).**
Hint: Modify only objects whose type lets the property be set, e.g. name a narrower type in the clause ('u: T -> ...') (see 'Setting properties' in the expressions documentation).

With `data A { val q: String? }` and `data C : A { drv q: String? }`, the asm-transform clause

```agl
modify ($result.item) { u: A -> q := 'set' }
```

sets `q` of each `A`, but not of a `C`, where `q` is derived. The property is not set; the other assignments are still made
(see [Setting properties](../dsl/expressions.md#setting-properties)).

### EXP-150

**A value does not fit the type of the property in the object's own type (error, the store check).**
Hint: Give a value of the property's type in the object's own type: a subtype may redefine a 'val' with a narrower type (see 'Setting properties' in the expressions documentation).

With `data A { val p: Any }` and `data B : A { val p: String }`, the asm-transform clause

```agl
modify ($result.item) { u: A -> p := 1 }
```

sets `p` of each `A` to `1`, but `1` is not a `String`, so `p` of a `B` is not set
(see [Setting properties](../dsl/expressions.md#setting-properties)).

### EXP-155

**A write would change an association end that a key reads, after the object was created (error).**
Hint: Set the end when the object is created, or let the key read something else (see 'Associations' in the types documentation).

```
data Tag { drv idn id: String = item.toString() }
data Item { }
association { end ref var item: Item?  end ref var tag: Tag? }
```

With `t` a `Tag`, `i.tag := t` would also set `t.item`, and so change the key of `t`. Nothing is set.
See [Associations](../dsl/types.md#associations).

### EXP-160

**A property that the object's identity reads is written after the object was built (error).**
Hint: The property is part of the object's identity, which is fixed when the object is built: set it when creating the object, or make a new object (see 'Identity' in the references documentation).

```
identify Cls by name
```

With `c` made by `Cls('A')`, `c.name := 'B'` (a modify clause, an m2m update of an object it found, or the API) would change its identity.
Nothing is set. See [Identity](../dsl/references.md#identity).

### EXP-161

**Two different objects that are `==` would be merged into one element or key (error).**
Hint: Two different objects are '==' (equal identity), so agl would have to drop one: collect them in a List, give them a distinguishing identity, or use a 'value' type (see 'Identity' in the references documentation).

```
identify Cls by name
```

`Set(Cls(name := 'A') {}, Cls(name := 'A') {})` holds two different objects with the same identity. A Set, an OrderedSet, the keys of a Map,
`toSet`, `toOrderedSet`, `groupBy` and `asMap` keep only one of two `==` values, so one object would be lost without notice.
The same holds when the two objects are held inside equal tuples or collections. Equal values that are not objects (`Set(1, 1.0)`)
and the same object twice are merged as before. The result is `$nothing`.
Reading a stored Set or OrderedSet whose elements have come to clash (see REF-076) is this error too: the stored value keeps both. See [Identity](../dsl/references.md#identity).

### EXP-156

**A write would make an object own itself (error).**
Hint: An object cannot own itself: take it out of its owner first, or hold it by a 'ref' property (see 'Ownership' in the types documentation).

```
data Node { cmp var child: List<Node> }
```

With `a` owning `b` (`a.child := List(b)`), `b.child := List(a)` would make `a` own itself through `b`. Nothing is set.
The same holds for a `cmp` association end, also when it is set as the opposite of the end written.
See [Ownership](../dsl/types.md#ownership).

### EXP-157

**A non-nullable single-valued association end holds no object at the end of the step (error).**
Hint: Give the end an object before the step ends, or make the end nullable (see 'Associations' in the types documentation).

```
data Car { }
data Engine { }
association { end ref var engine: Engine  end ref var car: Car? }
```

With `e` in `c1` (`c1.engine := e`), `c2.engine := e` moves `e` to `c2` and empties `c1.engine`. If nothing gives `c1` another engine before
the step ends (processing one sentence, including its resolution, or one m2m run), that is this error. It is reported for an end that the step
emptied, or that is on an object the step built. A name at the end that is not resolved is reported by the resolution instead.
See [Associations](../dsl/types.md#associations).

### EXP-158

**An object would have two owners, or stand twice in one owned place (error).**
Hint: An object has one owner: take it out of its other owner first, create a new object for this place, or hold it by a 'ref' property (see 'Ownership' in the types documentation).

```
data Node { cmp var child: List<Node> }
```

With `a` owning `x` (`a.child := List(x)`), `b.child := List(x)` would give `x` a second owner, and `a.child := List(x, x)` would put it twice in
one owned place. Nothing is set. The same holds for a `cmp` association end and for the `cmp` properties a constructor sets.
If `a` is a temporary built in the same step, `x` is moved out of it instead and there is no error; the message says why `x` could not be moved
(its owner belongs to the model, an identity of its owner reads the place, the place of a Kotlin object cannot be unset, or, in an m2m run,
the move is not inside one expression evaluation).
See [Ownership](../dsl/types.md#ownership) and [Moving out of a temporary](../dsl/types.md#moving-out-of-a-temporary).

### EXP-159

**A part was taken out of an object that is kept in the result (error).**
Hint: A part was taken out of an object that is kept: build a new object for the second place, or hold the part there by a 'ref' property (see 'Moving out of a temporary' in the types documentation).

Placing a part of an object built in the same step at another owned place moves it out of that object, as for a temporary. At the end of the
step, an object that lost a part in this way and is part of the result is reported: in an asm-transform, `{ a := child[0]  b := child[0] }`
moves the part from `a` to `b`, and `a` is kept. The report undoes nothing; the part stays at its new place. There is no report when the
place was given a value again later in the step, or when the collection holds the same object again.
See [Moving out of a temporary](../dsl/types.md#moving-out-of-a-temporary).

### EXP-162

**In an m2m run, an object that is being replaced, or an object in it, would be put in another owned place (error).**
Hint: The object is being replaced; it is given back if the replacement is undone: build a new object for this place, or hold it by a 'ref' property (see 'Updating existing targets' in the m2m documentation).

With the deletion switch on, an existing object whose type does not fit the template is replaced by a new object. Until the end of the run it may
still be given back, so it keeps its place: putting it, or anything it holds, in another `cmp` property or `cmp` end is this error, also when it
is at the top level. Nothing is set. See [Updating existing targets](../dsl/m2m-transform.md#updating-existing-targets).

### EXP-163

**An expression that only asks would change an object that existed before it started (error).**
Hint: An expression that only asks (a derivation, a key, a condition, a predicate) must not change the model: build new objects that link only to each other, or move the change into a construction or an enforce step (see 'Asking does not change the model' in the expressions documentation).

A derivation, a key or identity expression, a `when` condition, a predicate (`filter`, `count`) and an m2m source template or
`check` only ask. Setting an association end of a new object also sets the opposite end; when that opposite end belongs to an
object that existed before the asking began, this is the error. Nothing is changed, and the expression fails.
See [Asking does not change the model](../dsl/expressions.md#asking-does-not-change-the-model).
