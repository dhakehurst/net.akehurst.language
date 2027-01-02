# Expressions

The expression language is used inside the other DSLs (asm-transform, references, format, completion, m2m-transform).
It navigates and builds objects (ASM or Kotlin objects), similar to Kotlin or OCL.
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_Expressions.kt`.
The errors and warnings reported for an expression, with their codes and remedies, are explained in [Expression issue codes](../issues/expressions.md).

## Example

On the ASM of the [Shapes sentence](../GETTING_STARTED.md#the-example-language), with `$self` being the `Unit`:

| Expression | Result |
|---|---|
| `itemList.size` | `3` |
| `itemList[0].name` | `'c'` |
| `itemList[0].radius.number` | `'5'` |
| `itemList[0] is Circle` | `true` |
| `itemList[2].source + '->' + itemList[2].target` | `'c->s'` |
| `1 + 2 * 3` | `7` |
| `when { itemList.size == 3 -> 'three' else -> 'other' }` | `'three'` |
| `with(itemList[1]) name` | `'s'` |
| `{ x := 2 in x * 3 }` | `6` |
| `itemList.first.name`, `itemList.last.target` | `'c'`, `'s'` |
| `itemList.getOrNothing(1).name` | `'s'` |
| `itemList[1].point.map({ p -> p.number })` | `['1', '3']` |
| `itemList.filter({ i -> i is Shape }).size` | `2` |
| `itemList.size > 2 ? 'many' : 'few'` | `'many'` |
| `itemList.size > 2 and true` | `true` |
| `'abc'.size` | `3` |

An expression can be evaluated directly from Kotlin:

```kotlin
val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
val objectGraph = objectGraphSimpleAsm(processor.typesDomain, null, issues, LocationMapDefault())
Agl.executeExpression(objectGraph, asm.root[0], "item[0].name").untyped   // "c"
```

For Kotlin objects use `ObjectGraphAccessorMutatorByReflection(typesDomain, issues, locationMap, ObjectMappingPolicy.reflection(typesDomain, issues))` instead.

### How objects are mapped to types

An accessor-mutator reads, writes, creates and calls objects through an `ObjectMappingPolicy`: an ordered list of `ObjectMapping`s.
For each request the mappings are asked in order, and the first that answers `Mapped.Handled` wins; one that answers `Mapped.NotMine` passes it on.
Every accessor-mutator first asks the std values, AsmStructure types and the bindings given with the types builder (accessors, mutators, constructor and method executions), then the mappings of its policy.

| Policy | Mappings | Used by default for |
|---|---|---|
| `ObjectMappingPolicy.asmSimple(types, crossRefs, issues, locationMap)` | AsmStructures only | the syntax and semantic analysers, `objectGraphSimpleAsm`, `FormatterOverAsmSimple` |
| `ObjectMappingPolicy.reflection(types, issues, packageRules)` | Kotlin objects by reflection, then AsmStructures for types without a class | `Agl.formatByReflection`, datastores |

A type is found for a Kotlin object by its declared `implementation` class, then by its qualified class name (with the `packageRules`, pairs of types namespace and Kotlin package), then by its simple name (a warning if several types have it).
Write your own `ObjectMapping` (implement only the operations it handles, the others default to `NotMine`) and put it before the defaults, e.g. `ObjectMappingPolicy(listOf(MyMapping) + ObjectMappingPolicy.reflection(types, issues).mappings)`.
The analysers, formatters and `Agl.formatByReflection` take an optional `mappingPolicy`; a datastore gives its own mappings with `mappingPolicy()`.
An `ExternalGetter` can still be given instead of a policy; it is used as a mapping.
Code that builds a policy for its own types calls `policy.checkImplementations(types)` once, and reports the issues it gives with its definition
issues: a method whose Kotlin class has no function with exactly the declared parameters ([TYP-035](../issues/types.md#typ-035)), and a plain
constructor parameter of a type that has no Kotlin class ([TYP-034](../issues/types.md#typ-034)). A language processor does this for its written
types definition with its default policy.

#### `$nothing` and Kotlin null

`$nothing` is Kotlin `null` wherever a value goes to or comes from Kotlin code: a property set by a mutator or by reflection,
a constructor argument, an argument of a method of a type that is not std or of a function that is not std, an `ExternalGetter`,
and the elements of collections, maps and pairs given to any of these (at any depth). A Kotlin `null` read is `$nothing`, and so is the
result of a Kotlin function that returns `Unit`. A Kotlin target whose declared type is not nullable (or whose declared element type is not nullable)
is never given `$nothing`: that is an ERROR and Kotlin is not called; declare the property, parameter or element type nullable if it may be absent.
std methods and functions work on agl values, so `List('a', $nothing).contains($nothing)` is `true`.

Bindings of Kotlin objects (accessors and mutators given with the types builder):
- a property given `$nothing` is set: its mutator is given null, and the binding decides what null means (e.g. a link is cleared,
  or a non-nullable Kotlin property keeps its value). For a property whose declared type is not nullable, `$nothing` is an ERROR and
  the mutator is not called; an exception from a mutator is reported as an ERROR;
- a property whose accessor gives null reads as `$nothing` if it is declared nullable, with no issue; for a property declared not nullable
  it is an ERROR that fails the evaluation as a failed `as` does (see [Failed casts](#failed-casts)), so declare a property that may be unset
  nullable. An exception from an accessor is reported as an ERROR; the read gives `$nothing` for a nullable property, and fails the evaluation
  for one that is not nullable. An accessor should give null, not throw, for a property that is not set;
- a name (a `String` or `List<String>`), or a reference copied with `&`, given to a `ref` property declared with the referred type becomes an
  unresolved kotlinx `ResolvableReferenceDefault<List<String>, Any>`; agl resolves references only in AsmStructures, so the owner of the Kotlin
  objects resolves it (sets `resolved`). A property holding a kotlinx reference reads as the referred element (an unresolved one as described in [References](#references)),
  `a.&p` gives the reference, with the std `Reference` properties `reference` and `value`.
  For a collection `ref` property, each name or `&` copy in the collection becomes such a reference;
- an enum type bound to a Kotlin enum class (`enum(name, literals, implementation, literalImplementation)` in the types builder) maps each
  literal to the Kotlin constant of the same name, or, where the names differ, to the constant given in `literalImplementation`
  (e.g. `mapOf("in" to "in_")`). Binding fails (IllegalStateException) if a key is not a literal or a literal has no constant.
  The constant is printed (formatter, String `+`) as its literal.
  An enum type with no Kotlin enum class (e.g. over AsmSimple) gives an `AsmEnumLiteral` value, which carries its enum type (EP61),
  so a literal keeps that type wherever it is held (a List or Set element, a property typed `Any`, a rule's value): `List(Kind.A) as List<Kind>` succeeds.
  It is not equal to the String of the same name; it is printed (formatter, asString) as its literal.

## Syntax

| Syntax | Meaning |
|---|---|
| `'text'`, `12`, `1.5`, `true` | literals; number literals are unsigned, `-3` is the prefix operator `-` applied to `3` (EP47). A String literal takes the escapes of all agl text (EP65, as Format template text): `\t \b \n \r \' \" \\ \$` and `\uXXXX`; a backslash before any other character gives that character. The same holds for every `'...'` STRING in the agl DSLs (references, format separators, completion items, options) |
| `name`, `$self` | a property of the current object, the current object |
| `a.b`, `a.m(x)`, `a[i]` | property, method call, index; a `List` is indexed by an `Integer` position (`list[0]`), a `Map` by key (EP63): `m[k]` is the value for the key `k`, typed `V`, and an error when the key is absent (use `m.getOrNothing(k)` where it may be); `k` must conform to the key type `K` (static ERROR otherwise); see [Indexes](#indexes). A `Map` has no method `get`; calling a method the type of the value does not have is a static ERROR, and so is a wrong number of arguments (a parameter with a default value may be left out, EP66) |
| `a.&b`, `&b` | property `b` read as a reference, see [References](#references) |
| `list.size`, `.isEmpty`, `.first`, `.last`, `.getOrNothing(i)`, `.map(f)`, `.filter(f)` | list properties and methods; `l.getOrNothing(i)` is an `E?`, the element at position `i`, `$nothing` when `i` is out of range (`l[i]` is an `E` and an error then) |
| `set.size`, `.isEmpty`, `.map(f)`, `.filter(f)` | properties and methods of any collection (`List`, `Set`, `OrderedSet`, `Bag`, `Map`); an `OrderedSet` also has `.first` and `.last`. A `Bag` is unordered and keeps duplicates; it is also the value made for a property typed with the abstract `Collection` |
| `c.toList()`, `.toSet()`, `.toOrderedSet()`, `.toBag()` | the elements of any collection as a `List`, a `Set`, an `OrderedSet` or a `Bag` (in order, `Set`/`OrderedSet` without duplicates, `Bag` with duplicates), with the same element type; e.g. to give a `List` to an `OrderedSet` property |
| `c.filter({ x -> b })` | the elements for which `b` is `true`, always a `List` (also for a `Set`, `Bag` or `Map`, whose elements are `Pair`s). The result is a `List<E>` for elements of type `E`, unless `b` being `true` narrows `x` itself to a type `N`, by `x is T`, `x != $nothing`, `$nothing != x`, or an `and` of these: then it is a `List<N>`, e.g. `List(1, $nothing).filter({ x -> x != $nothing })` is a `List<Integer>`. Only a narrowing of `x` counts, not of `x.p` or of an `x` of an inner lambda; on a union of collections the result is the union of the results for each |
| `c.groupBy({ e -> key })` | a `Map<K, List<E>>` from each key to the elements with that key; keys in the order first seen, elements in order; `K` is the type of the lambda |
| `c.count()`, `c.count({ e -> Boolean })` | the number of elements (as `size`), or of those for which the lambda is `true`; an `Integer` |
| `c.sum({ e -> n })`, `c.average({ e -> n })` | the sum / average of the `Integer` or `Real` values of the lambda; `sum` is an `Integer` if the lambda is `Integer` (a mix of values gives a `Real`), `0` for no values, and an error if an `Integer` sum is outside the range of an `Integer` (see [Partial operations](#partial-operations)); `average` is a `Real?`, `$nothing` for no values. As with the operators, if the lambda gives `$nothing` for any element the result is `$nothing` (`sum` is typed nullable exactly when the lambda's result is); filter first to leave such elements out: `c.filter({ e -> e.n != $nothing }).sum({ e -> e.n })` |
| `c.min({ e -> v })`, `c.max({ e -> v })` | the smallest / largest `Integer`, `Real`, `String` or `Timestamp` value of the lambda (`Integer` and `Real` compared as numbers); typed as the lambda, nullable; `$nothing` for no values, or if the lambda gives `$nothing` for any element |
| `c.sortedBy({ e -> v })`, `c.sortedByDescending({ e -> v })` | a `List` of the elements sorted (stable) by the `Integer`, `Real`, `String` or `Timestamp` value of the lambda; elements with value `$nothing` first (`sortedBy`) or last (`sortedByDescending`), as Kotlin |
| `m.keys`, `m.values` | the keys (`Set<K>`) and values (`Collection<V>`) of a `Map`; iterating a `Map` gives `Pair`s (`first`, `second`) |
| `m.getOrNothing(k)` | the value of a `Map` for the key `k`, a `V?`, `$nothing` when the key is absent |
| `s.toInteger()`, `.toReal()`, `.toBoolean()` | the value of String `s` as an `Integer?`, `Real?`, `Boolean?` (`$nothing` if it is not one) |
| `s.size`, `s.isEmpty`, `s.lowercase`, `s.uppercase` | a String is a sequence of characters (EP64); `size` and `isEmpty` as for a List |
| `s.hasPrefix(p)`, `s.hasSuffix(p)`, `s.hasInfix(p)` | `true` if `p` occurs at the start, at the end, anywhere in `s`. All String arguments are plain text, not regular expressions |
| `s.indexOf(p)` | the position (from 0) of the first occurrence of `p`, an `Integer?` (`$nothing` if `p` does not occur) |
| `s.sub(from, to)` | the characters from position `from` up to, not including, `to`, a `String?` (`$nothing` unless `0 <= from <= to <= s.size`) |
| `s.removePrefix(p)`, `s.removeSuffix(p)`, `s.removeSurrounding(d)` | `s` without `p` at its start / end, or `d` at both, where present |
| `s.replace(old, new)` | `s` with every occurrence of `old` replaced by `new` |
| `s.unescape()` | `s` with the escapes of agl text replaced (EP65: `\t \b \n \r \uXXXX`, any other `\x` gives `x`), as the agl analysers do for a `'...'` literal (EP66); e.g. for the text of a STRING token: `child[0].removeSurrounding('\'').unescape()` |
| `s.escape(chars)`, `s.escape()` | `s` written as agl text (EP66): `\` and control characters are always escaped (`\t \b \n \r`, others `\uXXXX`), and each character of `chars` (default `''`) as `\` followed by it (a letter `t b n r u` as `\uXXXX`); `s.escape(cs).unescape()` is `s` for any `cs`. E.g. `'\'' + s.escape('\'') + '\''` is a String literal, `s.escape('"$')` template text |
| `s.split(sep)` | the parts of `s` between occurrences of `sep`, a `List<String>` |
| `Kind.literal`, `a.b.Kind.literal` | the literal of enum type `Kind` (simple or qualified name), typed `Kind`; an unknown literal is a static ERROR. If a variable or a property of the current object has the name `Kind` (the first name of a qualified one), that wins, as in Kotlin. Literals that are words of the language (`Kind.in`, `Kind.when`) are fine after the `.` |
| `s.toEnum<Kind>()` | the literal of enum type `Kind` named by String `s`, typed `Kind?`; `$nothing` with a WARNING if `Kind` has no such literal; an ERROR if `Kind` is not an enum type, and a static ERROR if `s` is already of an enum type (`toEnum` is a method of String). A method call may have type arguments: `.name<T>(...)` |
| `list.foldRight(initial, { x, acc -> expr })` | accumulates a value from the last element to the first, as Kotlin `foldRight`; e.g. nested objects from a list: `l.front.foldRight(l.last, { x, acc -> N() { v := x  n := acc } })` |
| `+ - * / %`, `== != < <= > >=`, `and or xor` | infix operators, Kotlin precedence (tightest first): `as as?`, `* / %`, `+ -`, `is`, `< <= > >=`, `== !=`, `and`, `xor`, `or`; all left associative. `as`, `as?` and `is` are in the chain too (EP53), so `a is T or b is U` is `(a is T) or (b is U)`, `a + b as T` is `a + (b as T)` and `a + b is T` is `(a + b) is T`. Precedence is applied when the expression is evaluated or typed; the ASM keeps the chain as written (a chain of only `as`/`is`, e.g. `a as T`, is a cast or type test) |
| `not e`, `-e` | prefix operators (EP46): `not` on a `Boolean`, `-` on an `Integer` or `Real` (the result has the same type, nullable for a nullable operand); `not $nothing` and `-$nothing` are `$nothing`; any other operand type is an error. They bind tighter than `as`, `is`, the infix operators and `? :`, and looser than navigation: `-a.b` is `-(a.b)`, `-a + b` is `(-a) + b`, `not a and b` is `(not a) and b`, `-a as T` is `(-a) as T` |
| `a - b` on Strings | the String `x` with `x + b == a`, i.e. `b` removed from the end of `a`: `'hello.txt' - '.txt'` is `'hello'`; `$nothing` if `b` is not a suffix of `a` (`'abc' - 'x'`) |
| `Integer` with `Real` | the `Integer` is promoted to `Real`: `1 + 2.5` is `3.5`, `7.0 / 2` is `3.5`; `Integer` with `Integer` stays `Integer` (`7 / 2` is `3`). An `Integer` has 64 bits, and a result outside that range is an error, not a wrapped value (see [Partial operations](#partial-operations)). `==` compares an `Integer` and a `Real` exactly as numbers: `1 == 1.0` is `true`, `9007199254740993 == 9007199254740992.0` is `false` (see [Equality](#equality)) |
| operators with `$nothing` | `$nothing` is an absent value: an operator gives a result only if it is the same for every value the operand could have had, otherwise `$nothing` (no issue). So `true or $nothing` is `true`, `false and $nothing` is `false`. For numbers, the values the operand could have had are those of its static type: with `x: Integer?` absent, `x * 0` and `x % 1` are `0`; with `x: Real?` absent, `x * 0` is `0.0` (a `Real` is finite) but `x % 1` is `$nothing` (`2.5 % 1` is `0.5`); a literal `$nothing` could have had any value, so `$nothing * 0` and `$nothing % 1` are `$nothing`, as is an expression that was not typed before it is evaluated; `1 + $nothing`, `'a' + $nothing`, `1 < $nothing` and any other mix are `$nothing`. `==` and `!=` test for absence: `$nothing == $nothing` is `true`, `x == $nothing` is `false` for any value `x` |
| `c ? a : b` | `a` if `c` is true, else `b`; `c` must be a `Boolean` (see [Conditions](#conditions)) |
| `when { c1 -> e1 ... else -> e }` | first true condition wins; each condition must be a `Boolean` (see [Conditions](#conditions)). In the option `X is T -> e`, `X` (a name, or a navigation of properties such as `a.b`) has type `T` inside `e`; the same in `X is T and e`, also as a `when` condition (IS1). There is no narrowing after `or` or `not`, in the other options or in `else`; where `X` already has a type that conforms to `T` it keeps that type; a lambda parameter with the same name as `X` is not narrowed. `X != $nothing` (or `$nothing != X`) narrows in the same places to the type of `X` without `?`, also for a navigation with literal indexes such as `child[2].name` (DP49.3). A narrowed navigation reads the value its test read: in `when { o.s is String -> o.s.length ... }` `o.s` is read once (kept values) |
| `when (s) { v1 -> e1 ... else -> e }` | `s` is evaluated once, the first option whose value `== s` wins (EP52); a `$nothing` subject matches no option. A negative literal value can be written `-1` or `(-1)`. In [asm-transform](asm-transform.md#alternatives-of-a-choice-ep52), `when (X.$alternative)` types each option from that alternative of the choice `X` |
| `{ x -> expr }` | lambda, e.g. for `map` and `filter` |
| `{ expr }` | lambda with the implicit parameter `it`, when given to a method, e.g. `item.map({ it.name })` (a block with no assignments); written anywhere else it is a block |
| `{ x, acc -> expr }` | lambda with two parameters, for `foldRight` |
| `with(e) expr` | evaluate `expr` with `e` as the current object; if `e` is nullable, `expr` is typed with `e` not nullable and the result is nullable: `$nothing` when `e` is `$nothing` (`expr` is then not evaluated) |
| `e as T`, `e as? T`, `e is T` | cast, safe cast, type test; `e as T` is a `T`, defined only when `e is T`, otherwise it is an error that ends the evaluation up to the nearest nullable place (see [Failed casts](#failed-casts)); `e as? T` is a `T?`, `$nothing` with no issue when `e` is not a `T`, for a cast that is expected to fail for some values (e.g. one alternative of a choice); `$nothing as T` is a failed cast unless `T` is nullable (write `e as T?`, or `e as? T`, where `e` may be `$nothing`). At run time a collection, Map or Pair may not say what its type arguments are (e.g. a Map created as `Map<Any, Any>`); `as` and `is` then look into the value (NC6, EP56): the elements of `C<T>`, the entries of `Map<K, V>`, `first`/`second` of `Pair<F, S>`, the items, separators and elements of `ListSeparated<E, I, S>`, recursively. A value whose run-time type already conforms is not looked into |
| navigation on `$nothing` | `$nothing.p`, `$nothing.m(...)` and `$nothing[i]` are `$nothing`, with no issue (the issue, if any, is where `$nothing` was first produced, e.g. a failed `as`) |
| `T(a := e, &r := name) { ... }` | create an object with constructor arguments, matched by name; `&r := e` gives the reference for a parameter that defines a `ref` property: a written name or a reference, as `&p := e` in the block (RQ3); `&` on a parameter that defines no `ref` property is an error (RQ2) |
| `T() { p := e ... }` | create an object of type `T` and set its properties; each `p` must be a property of `T`, and the type of `e` must conform to the type of `p`, otherwise it is an error (EP44). For a `ref` property `p := o` takes an object of the referred type and makes a reference resolved to it; a name or a reference is given only with `&p := e`, and `p := 'x'` or `&p := o` is an error that says which to write (RQ3) `e` is evaluated where the object is created (on `$self`) |
| `tuple { a := 1 b := 'x' }` | create a tuple |
| `tuple { a: Integer? := e }` | create a tuple, a field may declare its type |
| `TupleType<ref a: Item, n: Integer>` | a tuple type, written as in the types DSL wherever a type is written; a field may be marked `ref` (see [Tuples](#tuples)) |
| `T<A>() { ... }` | create an object of a type with type parameters (VN9), e.g. `Reference<Part>() { locator := 'scope:a/b' }` |
| `&{ 'scope:a/b' : T }` | a reference to a `T`, unresolved, with the given locator (see `Reference<T>` below); the same value as `Reference<T>() { locator := 'scope:a/b' }` |
| `List(a, b)`, `Set(..)`, `OrderedSet(..)`, `Bag(..)` | create a collection with the given elements (VN2, VN7); the element type is the common supertype of the arguments |
| `Map(Pair(k1, v1), Pair(k2, v2))`, `Pair(a, b)` | create a `Map` from its entries (VN3), a `Pair` |
| `ListSeparated(a, '+', b, '-', c)`, `List(a, b).separatedBy(',')` | create a `ListSeparated`: items and separators alternating (an odd number of arguments, so separators may differ), or a `List` of items with one separator between each (VN7) |
| `l.mapSeparated({ it -> f }, { it -> g })` | the `ListSeparated` `l` with each item mapped by the first lambda and each separator by the second (TF5; used by the generated transform of a separated list whose items or separators are groups) |
| `{ x := e ... in expr }` | block with local variables; `x: T := e` declares the type of `x`, and the type of `e` must conform to `T`, otherwise it is an error (no implied cast, write `e as T` to narrow, EP41). Expressions do not modify anything: each `x := e` defines a variable of the block, also when `x` is a property of `$self`; the variable then shadows the property in the block (a WARNING), `$self.x` is the property (EP42). Properties are set only on new objects (`T() { p := e }`) and by the transform DSLs |
| `$nothing` | no value |
| `e.$type` | the runtime type of `e`, see [Reflection](#reflection) |
| `T.$self`, `a.b.T.$self`, `List<String>.$self` | the type `T` itself (a type literal), see [Reflection](#reflection) |
| `typeNamed('a.b.T')` | the type named by a `String`, `$nothing` if there is none, see [Reflection](#reflection) |

When an expression has no value it is `$nothing`. If the operation is not defined for the types of its operands
(e.g. `1 and true`, an unknown type name, a non-Boolean condition) that is an error, found statically (see [Typing](#typing));
if the operation is defined for the types but not for the given value (a failed `as`, `x / 0`, an index out of range, `first` of an empty `List`)
that is an error that ends the evaluation up to the nearest nullable place (see [Failed casts](#failed-casts) and [Partial operations](#partial-operations)).
Some operations are defined to give `$nothing` for some values and have a nullable type, e.g. `'abc' - 'x'`, `s.toInteger()`, `m.getOrNothing(k)`.

A property that is not set reads as `$nothing` if it is nullable, and as an empty collection if its type is a collection
(`List`, `Set`, `OrderedSet`, `Map`), e.g. a metamodel property of multiplicity 0..* that the sentence gives no elements for
(see `test_ReferenceResolverSimple_unsetCollection`); reading any other unset property is an error.

Special names: `$self` (current object), `$nothing`, `.$type` (of every value), `T.$self` (a type); in [asm-transform](asm-transform.md) also `child`, `children`,
`$matchedText`, `$alternative`; in [references](references.md) also `$container`, `$owner`, `$root`, `$previous`; in [format](format.md) `$EOL`.

Keywords (`and as cmp else fun in is not or ref tuple when with xor true false`) can also be used as names of properties and variables, e.g. `a.when.b`, `T() { with := 1 }`, `as as B` (the property `as` cast to `B`); the parser chooses the meaning from the context. `true` and `false` on their own are the literals, use `$self.true` for a property of that name.

## Typing

Every expression has a static type, and the issues below are found before anything is evaluated (strong typing).

### Nullable types

A type `T` never holds `$nothing`; `T?` holds a `T` or `$nothing`. A `T` can be given where a `T?` is expected, but not the other way round:
a `T?` value given to a `T` property, parameter or variable is an ERROR. `$nothing` itself has the type `Nothing`, which conforms only to nullable types.
Every type conforms to `Any`, and every nullable type to `Any?`.
`Bottom` is the type with no values, below every type; `Nothing` is `Bottom?`.
An empty collection has `Bottom` as its element type, so it can be given wherever a collection of that kind is expected:
`List()` is a `List<Bottom>`, which conforms to every `List<T>` (e.g. `{ x: List<Integer> := List() in x }`), and `Map()` is a `Map<Bottom, Bottom>`.

Navigation on a nullable value gives a nullable result: if `o: C?` then `o.name` is a `String?` (and `$nothing` when `o` is).
To give such a value to a `T`, first make it a `T`, e.g. with `as` (below), or keep the receiving side nullable.
A `when` with a `$nothing` option is nullable: `when { c -> x else -> $nothing }` is a `T?` for `x: T`.

Other conformance rules: a tuple type conforms to another with the same field names (in any order) and the same `ref` marks, whose field types conform (see [Tuples](#tuples));
a type conforms to a union if it conforms to one of its alternatives (e.g. `List<String>` to `List<String> | Integer`),
and a union conforms to a type if all its alternatives do; collections are compared by their element types (`List<A>` conforms to `List<C>` when `A` conforms to `C`).

### Tuples

A tuple type is written as in the types DSL, with its fields as named type arguments: `TupleType<dest: Item, n: Integer>`, wherever a type is
written (variable, parameter and result types, `as`, `is`, type arguments, tuple field types; [EXP-041](../issues/expressions.md#exp-041)
for a named type argument of another type). A field may be marked `ref`: `TupleType<ref dest: Item, n: Integer>` (a marked field follows the
rules of a `ref` property, [EXP-042](../issues/expressions.md#exp-042)); a `ref` property of a tuple type marks its fields too (see [types](types.md)). A marked field holds a reference, as a `ref` property does. The mark is part of the tuple's type
and of its value: it is kept when the tuple is read, stored or passed on.
- `t.dest` follows the reference: it is the referred `Item` (before and while references are resolved, `$nothing` for an unresolved one, so it is
  typed `Item?` there; after resolution an unresolved one is an ERROR, [EXP-105](../issues/expressions.md#exp-105), unless the field type is nullable);
- `t.&dest` is the reference itself, a `Reference<Item>` (a `List<Reference<Item>>` for a field `ref dest: List<Item>`); `&` on a field that is
  not marked is an error.

A tuple literal takes its marks from the tuple type it is given to (a property, a constructor or call argument, a declared block variable, a
function result). At a marked field, `dest := o` gives an object (stored as a reference resolved to it), and `&dest := e` gives a name (`String`
or `List<String>`), a `ReferenceKey` or a reference; `dest := 'x'` and `&dest := o` are errors ([EXP-039](../issues/expressions.md#exp-039)).
`&` at a field that is not marked is also an error. A name never refers to a singleton: give the singleton itself.
With no tuple type to take marks from, `&dest := r` with a reference `r: Reference<Item>` gives a marked field.

Against a union, the tuple takes the marks of the one alternative that accepts it (the same field names, each field given in a form its mark
allows); if several accept it, it is an error ([EXP-040](../issues/expressions.md#exp-040)): give the alternatives different field names, or
use a named data type.

A tuple without marks is never turned into a marked one: an unmarked tuple given where a marked tuple type is expected is an error
([EXP-038](../issues/expressions.md#exp-038)). Declare the variable's type, `{ x: TupleType<ref dest: Item, n: Integer> := tuple { dest := o n := 1 } in ... }`,
or build the tuple where it is used, e.g. `p := tuple { dest := o n := 1 }`. A tuple that Kotlin code gives must hold a kotlinx `Reference` at each marked field and record its
marks; otherwise reading it is an error ([EXP-148](../issues/expressions.md#exp-148)).

Two tuples are equal when they have the same field names and equal fields; a marked field compares as it reads: a resolved reference as the
referred object, an unresolved one as the reference itself (equal only to the same reference), a collection element by element
(see [Equality](#equality)).

### Union types

A type in an expression may be a union of types, as in the types DSL (see [Union types](types.md#union-types)):
`x as Circle | Square`, `x is Circle | Square`, `v: (Circle | Square)? := e`, `List<Circle | Square>()`.
`( )` groups types, so `(A | B)?` is the nullable union. `A | B?` means the same, but gives a warning with the hint to write `(A | B)?`.
Union types are structural and normalised, e.g. `Square | Circle` is the same type as `Circle | Square`.

A value typed with a union is used alternative by alternative: a property read, an index (`u[i]`, `u[k]`), an operator (`u + 1`) or a method call
(`u.size()`) must be defined for every alternative, and its type is the join of its types for the alternatives.
E.g. on `List<Integer> | List<String>`, `u[0]` is an `Integer | String` and `u.size()` an `Integer`; on `Integer | Real`, `u + 1` is an `Integer | Real`.
An argument of a method called on a union must fit the parameter of every alternative, and a lambda's parameter has the join of the alternatives' element types.
A value cast to a union keeps its own type at run time, e.g. a `Circle` cast to `Circle | Square` is still a `Circle`.

The type of an expression whose value may come from several expressions (a `when` or `?:` with options of different types,
the elements of `List(a, b)`, `Set(..)`, collection `+`, `foldRight`) is the join of their types, their normalised union:
`when { c -> circle else -> square }` is a `Circle | Square`. The join is taken of all the types at once, so it does not depend on their order.
Collections are not merged, e.g. options `List(1)`, `List('a')` and `'x'`, in any order, give
`List<Integer> | List<String> | String`, which can still be indexed, iterated and called as above.

In the references DSL, `identify T by e1 | e2` separates identifying expressions with `|`. A `|` after `as` or `is` is read as part of a union type,
as everywhere else, so write `(e as A) | b` for two expressions.

### Failed casts

`e as T` has the type `T`, so its value is never `$nothing` for a non-nullable `T`. When `e` is not a `T` at run time, the cast is an ERROR
(`Cannot cast a value of type 'X' to 'T'`), and the evaluation does not go on with a value: it fails outwards to the nearest place that can hold `$nothing`,
a place whose declared type is nullable, where the value becomes `$nothing`:
- a block variable declared nullable: `{ x: T? := e as T in ... }`;
- a property of a nullable type, set in a property block: `C() { p := e as T }` with `p: T?`;
- a constructor argument for a nullable parameter: `C(p := e as T)`; the parameter type is taken after the type arguments of the creation are put in, so with `data Box<T>(val x: T)` the argument of `Box<Integer?>(x := e)` is one;
- an argument for a nullable parameter of a function or method;
- a tuple field declared nullable, `tuple { x: T? := e as T }`, or whose type is nullable in the tuple type the tuple is given to
  (e.g. a property of type `TupleType<x: T?>`);
- the result of a function whose declared result type is nullable, `fun f(x: Any): T? = x as T`: a call of `f` that fails gives `$nothing`.

A tuple field may declare its type, as a block variable does: `tuple { x: T? := e }`. The value must conform to it (no implied cast), and the field has that type.

If there is no such place up to the whole expression, the whole expression fails: its ERROR is reported, its value is `$nothing`, and the processor
carries on with the next expression. A lambda is no such place, so `l.map({ x -> x as T })` fails as a whole when one element is not a `T`.
Where some values are expected not to be a `T`, use `as?`, which gives `$nothing` with no issue, and keep the result nullable or remove the
`$nothing` values, e.g. `l.map({ x -> x as? T }).filter({ x -> x != $nothing })`; or give the result to a nullable place.

### Partial operations

Some operations are not defined for every value of their operand types. Their types stay as written (`x / y` is an `Integer` for two `Integer`s),
and using one outside its domain fails the evaluation in the same way as a failed `as` (see [Failed casts](#failed-casts)): an ERROR,
and `$nothing` at the nearest place whose declared type is nullable, or the whole expression fails:
- `x / 0` and `x % 0`, for `Integer`s and for `Real`s;
- an arithmetic operation on `Real`s whose result is not finite (e.g. `'1.0E308'.toReal() * 10`): a `Real` is always finite, there is no infinity and no NaN;
- an arithmetic operation on `Integer`s whose result is outside the 64-bit range of an `Integer`: `+`, `-`, `*`, prefix `-`, `/` (only `-9223372036854775808 / -1`) and `sum`;
- an index out of range: `l[i]` with `i < 0` or `i >= l.size`;
- `m[k]` where the `Map` `m` has no key `k`;
- `first` and `last` of an empty `List` or `OrderedSet`.

Check the value first where it may be outside the domain, e.g. `d == 0 ? $nothing : x / d`, `l.isEmpty ? $nothing : l.first` (both nullable).
The operations that are defined to give `$nothing` for some values keep their nullable types: `toInteger`, `toReal`, `sub`, `indexOf`, `String -`, `l.getOrNothing(i)`, `m.getOrNothing(k)`.
`toReal` gives `$nothing` for a text that is not a finite number, e.g. `'NaN'`, `'Infinity'` or `'1.0E400'`.

### Operand types of infix operators

Each infix operator is defined only for some operand types; any other operand types are a static ERROR, e.g. `1 and true` or `'a' * 2`:

| Operator | Operands | Result |
|---|---|---|
| `==`, `!=` | any | `Boolean`, never nullable |
| `and`, `or`, `xor` | `Boolean`, `Boolean` | `Boolean`; `and` and `or` do not evaluate the right operand when the left decides the result (`false and ...`, `true or ...`), so the right operand's errors are not reached; a `$nothing` left operand does not decide, so the right one is evaluated |
| `<`, `<=`, `>`, `>=` | two numbers (`Integer`, `Real`), two `String`s (lexicographic) or two `Timestamp`s (earlier is less) | `Boolean` |
| `+` | two numbers; a `String` and any value (its text is appended); two collections | the number type (`Real` if either is), `String`, the collection kind of the left operand: `List + List` is a `List`, `Set + Set` a `Set`, `OrderedSet + OrderedSet` an `OrderedSet` (left elements first, without duplicates), `Bag + Bag` a `Bag` |
| `-` | two numbers; two `String`s | the number type; `String?` (`$nothing` if the right is not a suffix of the left) |
| `*`, `/`, `%` | two numbers | the number type |

An operand may also be nullable (or `$nothing`), and the result is then nullable, except for `==` and `!=`: `1 + x` with `x: Integer?` is an `Integer?`.
The error's hint says what the operator needs: compare a value to get a `Boolean` (e.g. `x == 1`), or convert an operand (e.g. `s.toInteger()`).

### Conditions

`Boolean` has the two values `true` and `false`. `Boolean?` also has `$nothing`, read as *unknown*: `and`, `or`, `xor` and `not` on it follow three-valued (Kleene) logic,
e.g. `true or $nothing` is `true`, `true and $nothing` is `$nothing`. `==` and `!=` always give a `Boolean`.

A condition must be a `Boolean`: the conditions of `when { c -> ... }`, `c ? a : b`, and the lambdas of `filter` and `count`.
A `Boolean?` condition is a static ERROR, because it would not say what to do when it is unknown; write `c == true` to treat `$nothing` as false
(or `c != false` to treat it as true). A condition typed `Nothing` (e.g. `$nothing`) is an ERROR for the same reason, and a condition of any other type is also an ERROR.

### Indexes

`l[i]` on a `List` needs an `Integer` index; any other index type is a static ERROR. `m[k]` on a `Map` needs a key that conforms to `K`.
Any other value has no index: `s[0]` on a `Set`, `OrderedSet`, `Bag` or `String` is a static ERROR; convert it first (`s.toList()[0]`) or use a method such as `first`.
A value typed `Any` is not checked statically. The arguments of a method are checked against its parameter types in the same way,
e.g. `l.contains('a')` with `l: List<Integer>` is a static ERROR.

### Equality

There is one equality, `==` (and its negation `!=`), used everywhere in agl: in the expressions of every DSL, by `contains`, `indexOf`,
`intersect`, `union`, `distinct`, `groupBy`, the elements of a `Set` or `OrderedSet` and `toSet`, the keys of a `Map`, and by m2m template matching.

Values are compared by value:
- an `Integer` and a `Real` are equal when they are the same number, compared exactly (`1 == 1.0`; no rounding of the `Integer`); `0.0 == -0.0`;
- `String`s, `Boolean`s, `Timestamp`s and enum literals by value; `Binary` values by content;
- a `Pair` is equal to a `Pair` with equal `first` and `second`, a tuple to a tuple with the same field names and equal fields (a field
  marked `ref` compares as it reads, see [Tuples](#tuples));
- a `List` (also a `ListSeparated`) or `OrderedSet` is equal to one of the same kind with equal elements in the same order; a `Set` to a `Set`
  with equal elements in any order; a `Bag` to a `Bag` with the same elements, each as many times; a `Map` to a `Map` with equal keys and values;
  collections of different kinds are not equal (a `List` is never equal to a `Set`);
- the elements are compared with `==` itself, so `List(1) == List(1.0)` is `true`;
- an object of a `value` type is equal to an object of the same type with equal properties.

Objects of a `data` type:
- if the type has properties marked `idn` (part of the identity, see [the types DSL](types.md)), two objects are equal when they have the same
  type and equal `idn` values; an object with an `idn` value `$nothing` is equal only to itself;
- otherwise an object is equal only to itself (the same object). This holds for every object whose type is not known, too.
  So `Circle() { } == Circle() { }` is `false` for a `data Circle` without `idn` properties (warning EXP-035).

Other values: a singleton object is equal to an object of the same singleton type; a type to the same type; an exception, or a function, only to itself.

The type that decides is the type of the object itself, not the type an expression gives it: `(c as Shape) == c` is `true`.

A reference (`&x`) that is resolved is equal to what its target is equal to; a reference that is not resolved, or whose resolution failed,
is equal only to itself. So `==` between two references can change once, from `false` to `true`, when they are resolved.

When equal values meet, the first one is kept: `Set(1, 1.0)` has one element, `1`; a key `1` and a key `1.0` are the same key.

A Kotlin `Set` or `Map` read from a Kotlin object uses Kotlin's equality. If two of its elements (or keys) are equal for agl, reading it is an error
(EXP-127); if storing an agl collection into a Kotlin `Set` or `Map` property makes Kotlin merge elements that agl keeps apart, that is an error (EXP-128).

An object whose type has an identity (`identify T by e` in the references file, or `idn` properties) is equal to another object of the same
runtime type with an equal identity: with `identify State by name`, two states named `X` are `==`, whatever their parents
(see [Identity](references.md#identity)). `a.$identity` gives the identity, always a `List` (`c.$identity == List('A')`, not `== 'A'`), or `$nothing`
when the object has none; `a.$qualifiedIdentity` adds the identities of its uniqueness parents and `==` on two of them compares them exactly;
`a.$qualifiedPath` gives them as names, for messages and display only.

### Setting properties

A property is set when an object is made, by a constructor argument `T(p := e)` or in its block `T() { p := e }`, and by the
transform DSLs while they build their objects (for example an asm-transform modify rule or modify clause). A `val` may be set
like this only while the run that made its object is still building it; expressions never change an existing object.

* An `idn` property, and every property of a `value` type, is set only by the constructor: setting one in a block, a modify rule
  or a modify clause is an error (EXP-043, ATR-031). Give it as a constructor argument, `T(p := e)`.
* A `val` with an initialiser (`val p: T = e` in the types DSL) is set only by its initialiser: setting it in a block, an asm-transform
  rule, a modify rule or a modify clause is an error (EXP-154). See [Defining expressions](types.md#defining-expressions).
* Each value is checked against the type of the property in the object's own (run-time) type before it is stored (the store check).
  It matters when the object's type is a subtype of the one the assignment was checked against: a subtype may redefine a `val`
  with a narrower type. With `data A { val p: Any }` and `data B : A { val p: String }`, the asm-transform clause
  `modify ($result.item) { u: A -> p := 1 }` cannot set `p` of a `B`: that is an error (EXP-150), and the property is not set.
* A modify rule or clause is also checked on the property as the object's own type declares it: if that type makes it derived
  or `idn` or a `val` with an initialiser, or is a `value` type, the property cannot be set (EXP-149).

The other assignments of the block or clause are still made.

### Asking does not change the model

Some expressions only ask a question about the model: a derivation (`drv`), a key or identity expression, the condition of a
`when` option, a predicate (the lambda of `filter` or `count`), and the source templates and `check` of an m2m relation. Such an
expression may build new objects, and those may link to each other, but it must not change an object that existed before it
started. Functions, method bodies and defaults follow the expression that calls them.

Setting one end of a two-way association also sets the other end. So, with `Car.owner` and `Person.car` as the two ends,
`drv spare: Car? = Car() { owner := $self }` would add the new car to `car` of the existing person: this is an error (EXP-163),
nothing is changed, and the derivation fails. `drv fresh: Person? = Person() { car := List(Car() { }) }` is fine: both objects are new.
The same holds for a write made by a Kotlin implementation (a std or bound method) while the expression asks.

## Values

Every value is printed (`asString` of an ASM or value) in the notation in which it is written in an expression (VN1), so a printed value can be read back:

```
test.model.Unit() {
  name := 'u'
  item := List(
    test.model.Item() { name := 'a' },
    test.model.Item() { name := 'b' }
  )
  owner := &{ 'scope:o' : test.model.Owner }
  size := $nothing
}
```

* an object is `T() { p := v ... }` with all its properties (VN4); a property with no value is `p := $nothing`; a tuple is `tuple { a := v ... }`;
* an enum literal is `Kind.LITERAL`, e.g. `test.model.Kind.ELEMENT`;
* collections are `List(..)`, `Set(..)`, `OrderedSet(..)`, `Bag(..)`, `Map(Pair(k, v), ..)`, `ListSeparated(..)` or `List(..).separatedBy(s)` when all separators are the same;
* a reference is `&{ 'scope:A/b' : T }`, `T` being the type of the element referred to (the type written when it was read back, `Any` if not known, while it is not resolved), the locator as described for `Reference<T>` below; read back, a reference is unresolved until it is resolved. Two references are equal when their targets have the same identity; when neither is resolved, when their locators are the same; when one is resolved, an absolute locator is compared with the other's target (its scope path for `scope:/`, its identity for `global:/`), a relative one only when the comparison is given a resolver;
* an empty or one-element value is on one line, otherwise each element or property is on its own line, indented, with commas between collection elements (VN8);
* a type name is simple if its namespace is `std` or one of the imports given to `asString(indent, imports)`, otherwise qualified (VN10).

## Reflection

`e.$type` is the runtime type of the value of `e`: the type of the object itself, not the type it is declared or cast as
(for a `Circle` in a `List<Item>`, `items[0].$type.name` and `(items[0] as Item).$type.name` are both `'Circle'`).
It is a value of the std interface `Type`, whose properties are values of the std interface `Property`
(both are given by `.$type`, they cannot be created):

```
namespace std
  interface Type {
    val drv name: String
    val drv qualifiedName: String
    val drv isNullable: Boolean
    val drv typeArgument: List<Type>
    val drv supertype: List<Type>                   // direct supertypes
    val drv allSupertype: List<Type>                // all (transitive) supertypes
    val drv property: List<Property>                // own and inherited
    val drv isSpecial: Boolean                      // Any, Nothing
    val drv isSingleton: Boolean
    val drv isPrimitive: Boolean
    val drv isEnum: Boolean
    val drv isValue: Boolean
    val drv isUnion: Boolean
    val drv isTuple: Boolean
    val drv isCollection: Boolean
    val drv isData: Boolean
    val drv isInterface: Boolean
    val drv definition: Any?                        // the type definition, see below
    fun findPropertyByName(name: String): Property?  // $nothing if there is none
    fun conformsTo(other: Type): Boolean
  }
  interface Property {
    val drv name: String
    val drv type: Type
    val drv owner: Type                             // the type that declares it (without type arguments)
    val drv isComposite: Boolean
    val drv isReference: Boolean
    val drv isReadOnly: Boolean
    val drv isDerived: Boolean
    fun getValue(obj: Any): Any?                    // the value of this property of obj, $nothing if obj has none
  }
```

For example `$self.$type.property.map({ p -> p.name })`, `x.$type.findPropertyByName('radius').getValue(x)`,
`when { p.type.isCollection -> ... }`. `$nothing.$type` is `$nothing`, typed `Type?`.
The same works in [m2m transforms](m2m-transform.md), on source and target objects.
A type name is found in the language's own namespaces before `std`, so a language with its own `Type` (e.g. KerML)
writes `std.Type` for the reflection type.
The examples are tested in `agl-processor/src/commonTest/kotlin/expressions/test_ExpressionsInterpreter_reflection.kt`.

A type itself, not the type of a value, is written as a type literal `T.$self` (2_architecture/references-and-keys.md RQ4):
`String.$self`, `a.b.T.$self`, `List<String>.$self`, `T?.$self`. Its value is the `Type` of `T`, and it is checked statically:
the type is looked up as for `e as T`, and an unknown type is an error. The type literal can be followed by a navigation,
e.g. `List<String>.$self.typeArgument[0].name`. As for enum literals, a name that is a variable or a property of the current object
is not a type name: `x.$self` where `x` is a variable or property is an error, as is `.$self` after any other value (e.g. `'abc'.$self`).

`typeNamed(name)` finds the type named by a `String` given as data, e.g. `typeNamed('List<String>')`, looked up as for `e as T`;
it gives `$nothing` if there is no such type, so its type is `Type?`. When the argument is a STRING literal it is checked statically:
it must be a type reference of a type that is found (an error otherwise), and the type is then `Type`.

`definition` is the type definition of a type, an object of `net.akehurst.language.types.api.TypeDefinition`.
Where the types of the expression include that type (e.g. in an m2m transform to or from agl's own DSLs) it is typed `TypeDefinition`,
elsewhere using it is an error. It is how an object that refers to a type definition is made from a type, e.g.
`TypeReference(typeDefinition := ed.Paragraph.$self.definition, typeArguments := List() as List<TypeReference>, isNullable := false) { }`.
These are tested in `test_Expressions_typeLiteral.kt` and, for the application case, in
`agl-processor/src/jvmTest/kotlin/m2mTransform/test_M2mTransform_refConstructorParameter.kt`.

## References

A property that refers to another element (see [references](references.md)) holds a reference.
Reading it gives a value of the property's declared type, whether or not the reference is resolved yet (strong typing):
- declared with the referred type (e.g. `ref target: Requirement`): the referred element. Before and while references are resolved
  (in an [asm-transform](asm-transform.md), and in the [references](references.md), [format](format.md) and completion processors) an unresolved
  reference reads as `$nothing`, with no issue; resolution reports a reference that stays unresolved. After resolution (an m2m transform, or an
  expression evaluated on a processed model) the type `Requirement` never holds `$nothing`, so reading an unresolved reference is an ERROR that
  fails the evaluation as a failed `as` does (see [Failed casts](#failed-casts)); declare the property `Requirement?`, or read `&target` (the reference)
  and check `&target.value != $nothing` first;
- declared `ref` with a name type (`ref target: String`, or a collection of `String`): the name as written, e.g. `l.target` is `'SYS-6'`.

A collection of references (`ref items: List<Item>`) is read element by element in the same way: before and while references are resolved an
unresolved element reads as `$nothing` (so the list is typed `List<Item?>` there); after resolution an unresolved element is an ERROR that fails the
read, unless the element type is nullable (`List<Item?>`), then it reads as `$nothing`. To use only the resolved elements, read the references and
call `resolved()`: `x.&items.resolved()` is a `List<Item>` of the targets of the resolved references, of the same kind of collection (a Set merges
targets that are equal); it never fails. On a `Map<K, Reference<T>>` it keeps the entries whose reference is resolved, a `Map<K, T>`.
A reference records the type it was made for (`&{ 'a' : Item }` records `Item`), and resolution accepts only an element of that type or a
subtype ([REF-049](../issues/references.md#ref-049)).
A `ref` property of a union type with collection alternatives (`ref p: Item | List<Item>`) takes names only where exactly one alternative can
take them: `&p := 'x'` names an `Item`, but `&p := List('x', 'y')` is an ERROR (one qualified name, or a name for each element?), and so is a
collection of names for `ref p: List<A> | List<B>` (which alternative?); give references (`&{ 'x' : A }`) or objects instead. On reading, an
unresolved element is `$nothing` if an alternative that the stored value fits has a nullable element type (`ref p: List<A?> | Collection<A>`).

Types derived from a grammar start with plain (`val`, composite) `String` or `List<String>` properties.
The [references](references.md) definition changes each of them that a `property ... refers-to T` refers to into a `ref` property of type `T`
(of the union of the referred to types for `refers-to A | B`), before any sentence is transformed; so `l.target` is the referred element and the name
as written is `l.&target.reference`. Types given in advance (a types definition) are taken as they are: a referring property must be declared `ref` there.

Put `&` in front of the property name to get the reference itself: `l.&target` (or `&target` for a property of the current object).
The reference is a value of the std type `Reference<T>`, with three properties:
- `reference`: the key of the reference, a value of the std type `ReferenceKey` (RP6, David 24 Dec 2026), whose property `part` (a `List<String>`) holds the parts of the name the reference was written with; a name written as one string is one part, it is not split on `.` (e.g. `'P.A'` gives `ReferenceKey(['P.A'])`), a qualified name is written as a list of strings (see [references](references.md)). A `ReferenceKey` can be given wherever a name is (`&q := x.&p.reference`, `in-scope`, `globally-identify`);
- `value`: the element it refers to, `$nothing` until the reference is resolved;
- `locator`: how the element is found, a `String` (I12): `'scope:a/b'` for a name as written (looked up outwards from where the reference is),
  `'scope:/p/a'` from the root scope (a generated reference), `'global:/x/y'` by declared global identity (`globally-identify`); in a part, `/` is written `\/` and `\` is written `\\`.

In a chain, `&` applies to the one property it is written in front of, and what follows reads the properties of the reference:
`a.&b.reference.part.last` is the last part of the name of `b`, resolved or not; `a.&b.value.c` is `c` of the element `b` refers to.
`a.&b.c` is an error, `c` is not a property of a reference.
`&` on a property that is not declared `ref` is an error, its type is `Nothing` and its value `$nothing`.
With `&`, a property declared `ref` gives a `Reference<T>`, `T` its declared type (a `List<Reference<T>>` for a collection property), even before the reference is converted.
Assigning to a single-valued property declared `ref` (in an asm-transform or m2m transform) stores a reference:
an assigned reference (`general := x.&general`) is copied, the same name parts and the referred element if it is resolved;
an assigned name (`String` or `List<String>`) gives an unresolved reference with those parts; an assigned element gives a reference to it.
To copy a reference before it is resolved, use `&`: without it, `x.general` is the referred element, `$nothing` until resolved
(tested in `agl-processor/src/commonTest/kotlin/asmTransform/test_AsmTransform_referenceAssignment.kt`).

A list that holds references (e.g. one created by a transform) declared with the referred element type gives the referred elements, without the unresolved ones;
declared with a name type it gives the names as written; with `&` it gives the list of references.

The [references](references.md) and [format](format.md) processors work on the referring side, so they read the last property of their expressions with `&`
when it is declared `ref`, and as it is otherwise (a reference is formatted as the text that refers to the element).
The examples are tested in `agl-processor/src/commonTest/kotlin/expressions/test_ExpressionsInterpreter_asmReference.kt` and `test_ReferenceValueProperties.kt`.

In the asm-transform, references, format and completion DSLs, which evaluate before or while references are resolved, a read of a `ref` property
is typed nullable at each referred position: `ref target: Item` reads as `Item?`, `ref items: List<Item>` as `List<Item?>`.
So `if (x.target.flag)` is an error there (write `x.target.flag == true`); `&target` keeps the type of the reference.
A `globally-identify` expression is the exception: it is evaluated after the references are resolved (an identity used to look up
references may not read one at all), so its reads keep the declared type.

### Functions

A file can define functions: `fun name(p: Type): Type = expression`.
A function has no receiver: its body sees only its parameters, so `$self` (or a bare name that would be a property of `$self`) in the body is an error
([EXP-036](../issues/expressions.md#exp-036)); pass the object as a parameter instead, `fun label(s: Shape): String = s.name`.
The same holds for a parameter default, which is evaluated before the call with no variables.
