# References (cross-references and scopes)

The references DSL says which ASM properties are names that refer to other objects, and where to look them up.
Semantic analysis then resolves each reference, or reports an error.
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_References.kt`.
The errors and warnings, with their codes and remedies, are explained in [References issue codes](../issues/references.md).

## Example

For the [Shapes language](../GETTING_STARTED.md#the-example-language), a connection refers to shapes by name:

```agl
namespace example
    references Shapes {
        identify Circle by name
        identify Square by name
        in Connection {
            property source refers-to Circle|Square
            property target refers-to Circle|Square
        }
    }
```

A references definition is named, inside a namespace, like a grammar. Its qualified name (namespace and name) is the types namespace
its lines read: for types generated from a grammar, the grammar's qualified name (`example.Shapes` here).
A namespace `import` brings the type names of another types namespace. If there is no types namespace with the qualified name of the definition
(for example, the types are in a namespace with a one-part name, such as `namespace drawing`), that is not an error: the lines find their
types only through the imports, e.g. `namespace refs  import drawing  references Drawing { identify Disc by label }`.
A definition can extend others, see [Extending references definitions](#extending-references-definitions).

```kotlin
val processor = Agl.processorFromStringSimple(
    grammarDefinitionStr = GrammarString(grammar),
    referenceStr = CrossReferenceString(references)
).processor!!

val options = Agl.options<Asm, SentenceContext> { semanticAnalysis { sentenceContext(contextAsmSimple()) } }
val result = processor.process(sentence, options)
```

A sentence context is needed, otherwise references are not resolved (`process` gives an information issue).
In the ASM, a resolved reference prints as `source := &{ 'scope:c' : example.Shapes.Circle }`.
`circle c connect c to x` gives the error `Reference 'x' not resolved, to type(s) [Circle, Square] in scope '/'`.

## Syntax

| Syntax | Meaning |
|---|---|
| `identify T by expr` | the identity of objects of type `T` (see [Identity](#identity)); when it is exactly one String (usually a property, e.g. `name`), objects of type `T` are also found by it |
| `refer-to T by expr` | objects of type `T` are found by the value of `expr`, without giving them an identity. Also with `in-scope`, `visibility`, `alias-for` and `entry` (below), which only `refer-to` lines take. See [Lookup](#lookup) |
| `refer-to T by a \| b` | alternatives: the value of the first alternative that has a value (not `$nothing`) is the name of the object, the values of the others are more names for it (the same value is used once). There is no warning when an alternative is `$nothing`. A `|` after `as` or `is` is part of a union type: `e as A \| B` is one alternative, write `(e as A) \| b` for two ([REF-046](../issues/references.md#ref-046)) |
| `scope T { identify U by expr ... }` | an object of type `T` is a scope; the `U` objects inside it are identified there, not in the root scope. In the block, the `identify` and `refer-to` lines come first, then the `import`/`inherit` lines |
| `refer-to T by expr in-scope p` | the object is added to the scope reached by the name path `p` (a String, or a List of Strings, evaluated on the object), starting from the scope it would otherwise be added to, instead of to that scope. For a language whose elements name their owner rather than being contained in it (e.g. one statement per sentence: `port power of Heater` is a member of `Heater`). See below |
| `in T { ... }` | the reference properties of type `T` |
| `property p refers-to A\|B` | property `p` is a reference to an `A` or a `B` |
| `property p refers-to I` (an interface) | property `p` is a reference to an object of any type that implements `I` (e.g. a metamodel's abstract class `Element`); a target type is a data type, an interface, or a union of those (see `test_ReferenceResolverSimple_refersToInterface`) |
| `property p refers-to A` (`p` holds a collection of names) | each name in the collection is a reference to an `A`, resolved on its own (e.g. `Dependency.client`, declared `ref var client: OrderedSet<Element>`, given `List<List<String>>`). A collection of Strings only is one qualified name; at least one element must be a qualified name (`List<String>`) or a reference. An unresolved name is an error for that element only; an empty collection has nothing to resolve (see `test_ReferenceResolverSimple_kotlinObjects`) |
| `type-union N = A\|B` | a name for the union type `A \| B` (see [Union types](types.md#union-types)), unions are structural, so `N` is the same type as `A \| B`; used as `refers-to N` (also with other names: `refers-to N\|C`) and as `of-type N`; a type union may use other type unions. It is a union type of its types (made by the references processor in a types namespace of its own, not added to the language's types domain), so `N` stands for any of its types. Declared with the top-level `identify` lines (before the `scope` blocks), visible in that references definition and the definitions that extend it |
| `global-prefix '$'` | (top level, at most one per references definition) a referring name whose first part is `$` is looked up from the root scopes only, without that part (e.g. KerML/SysML `$::A::B` given as the parts `$`, `A`, `B`; C# `global::System`). It applies to every line of the references definition (not to inherited lines, which keep their own); a name of one part is never global. The prefix must not be a real name part (see `test_ReferenceResolverSimple_globalPrefix`) |
| `globally-identify T by e` | (top level, at most one per type in a references definition, optional) the global identity (`semanticQualifiedPath`) of an object of type `T` (or a subtype: the nearest declared type wins, equally near is an error) is the value of `e`, which must have the type `List<String>` (e.g. `List(qualifiedName)`, `List(schema.name, name)`). It is the identity only: where the object is found by name (its scopes) does not change. Without it the identity is deduced from the scopes: the names of the scope-owning objects it is in, outermost first, then its own name. `e` is evaluated after the references are resolved, so it may use them. No value is not an error by itself (the object keeps the deduced identity, or none); it is an error only where a global identity is needed; a declared identity that is also the identity of another object of the sentence is an error (see `test_SemanticAnalyserSimple_globalIdentity`) |
| `property p refers-to T by e` | the text of `p` is matched against the value of `e` on each `T` that the reference can see in its scopes, instead of against their names (e.g. `property target refers-to State by shortLabel`). `e` must give a String ([REF-075](../issues/references.md#ref-075)). For a qualified text `a.b` only the last part is matched by `e`. See [Lookup](#lookup) |
| `property p refers-to T` (`T` has a `globally-identify`) | found through the identity index: the text of `p` is the global identity of the target (see [Lookup](#lookup)). `from` and `refers-to entry` cannot be used then (static errors). A reference that is generated (e.g. by an m2m transform) for such a property has the declared global identity of its target as its text (an error if the target has none); one generated for any other reference property has the absolute scope path of its target (where it is found by name), with the `global-prefix` first when one is declared, so each generated reference reads back (see `test_CreatedObjectIdentity`) |
| `property p.m(...) refers-to A` | the navigation may end with method calls: the value of the whole expression is looked up, and property `p` becomes the reference (e.g. `property name.removeSurrounding('\'') refers-to A`, where `'a'` and `a` are the same name; for a list of names `name.map({ n -> n.removeSurrounding('\'') })`) |
| `property p.f refers-to A` (`p` holds a tuple) | the name in field `f` of the tuple is a reference to an `A`; `f` must be marked `ref` in the tuple type (`p: TupleType<ref f: A>`, [REF-050](../issues/references.md#ref-050)). For a collection of tuples: `forall p { property f refers-to A }`. See [Tuple fields](#tuple-fields) |
| `forall list of-type T when c { ... }` | apply the inner lines to each element of `list` (optionally only those of type `T`, and only those for which `c` holds). `of-type A\|B` (or a type-union): those of any of the types |
| `... from E` | start the lookup in the scope of element `E` (or of the element that reference `E` refers to) instead of the current scope |
| `... from $previous.p else E` | in a `forall`, the first element has no previous element: it is looked up in the scope of what reference `E` (evaluated on the object of the `in` block) refers to. Without `else`, the first element uses the normal lookup. `else` is only allowed with `from $previous...` (otherwise it is an error) |
| `... from inherited E` | look the name up starting in each scope that element `E` inherits in turn (in the order the inheriting elements are in the sentence), going outwards from that scope; the first that gives a result is used. If none does, outwards from `E`, but never in `E`'s own members (e.g. a redefined feature: not the redefining feature itself) |
| `property p ... when expr` | use this line only when `expr` is true |
| `property p when { c1 -> refers-to A from E1  c2 -> refers-to B  else -> refers-to C }` | property `p` refers to whatever the first option whose condition holds says; `else` (optional, must be last) applies when none holds |

A rule of a containing element that navigates to a referring property of another element wins over that element's own rule for the property:
with `in Ref { property id refers-to Named }` (a generic rule for every `Ref`) and `in Connect { property portRef.ref.id refers-to Port from ... }`,
the `id` of the `Ref` in `portRef` is resolved only by the `Connect` rule (also when it is not found there); a `Ref` that no such rule covers uses the generic rule.
The same holds for a `forall` of a containing element (see `test_ReferenceResolverSimple_specificRuleWins.kt`).

There is at most one `scope T { }` block and one `in T { }` block per type in a references definition,
and a property appears at most once in a block (use `property p when { ... }` to choose between targets); otherwise it is an error.
A property used for a type `T` (in `identify T`, a `scope T { }` block or an `in T { }` block), and each property after it in a navigation,
must be a property of the type before it or of a supertype of it, otherwise it is an error (strong typing).
A property that only some subtypes have needs a cast, e.g. `(head as Named).id`; use `as?` (e.g. `(head as? Named).id`) when some elements are expected not to be of that type, so a failed cast gives `$nothing` with no warning.
The supertype made for a grammar choice has the properties that all its alternatives have, so for `ext = sub | sub2`,
`identify Ext by id` is allowed when both `Sub` and `Sub2` have an `id`; for a union type, the property must be a property of every alternative.
The whole expression is typed statically, including method calls (e.g. `filter`, `first`) and casts.
A condition such as `x is T` or `filter({ r -> r is T })` does not change the static type, so use `(x as T).p` to reach a property of `T`.
The special value `$previous` has the type of the elements its `forall` selects (the one `of-type`, else the element type of the collection);
`$container` has the type of the elements that can contain the element (the types with a composite property that can hold it), or a union of them when there are several: `$container.visibility` is allowed when all of them have `visibility`, otherwise a cast is needed, e.g. `($container as? Member).visibility` (tested in `test_ReferencesSemanticAnalyser_containerType.kt`).
`$owner` and `$root` have the type `Any`, so a property of them needs a cast, e.g. `($owner as Block).id`.

Open point (RV8): `when` is written differently in the references DSL (`... when c`, `property p when { c -> ... }`),
in expressions (`when { c -> e  else -> e }`) and in m2m (`when { }`). Whether to make these consistent is still to be decided.

The value of the referring navigation is the name that is looked up.
A String value is one name: it is never split on '.', so names may contain '.' (issue #63).
A qualified name is given as a List of Strings, the parts as they are (e.g. a grammar rule `qname = [ID / '::']+ ;`),
or by ending the navigation with method calls that give a List.
A `Set` or `OrderedSet` of references keeps every name written, also when two names find the same element: nothing is merged at resolution.
Reading it gives each element once (e.g. two names of the same element, see `test_ReferenceResolverSimple_setMerge`).
The same holds for every stored `Set` or `OrderedSet`, also one inside a List or a tuple: it keeps its elements as built or written, and reading it merges
the elements that are `==`, the first kept. If two of them are different objects that have come to have equal identities (e.g. identities that read a
reference), reading it is an error (EXP-161), and the end of the semantic analysis reports it (REF-076); see [Identity](#identity).
A referring property that is not set (e.g. an optional reference that the sentence does not give) has nothing to resolve and gives no error (see `test_ReferenceResolverSimple_unsetReference`).

Types derived from a grammar have `String` (or `List<String>`) properties for the names in a sentence.
Properties of types created by `#create-missing-types` in an asm-transform are inferred too and count as derived (EP43).
Each such property that a `property ... refers-to T` line refers to becomes a `ref` property of type `T` (a union of the types for `A | B`), see [expressions](expressions.md#references).
In the `property <navigation> refers-to` line itself the navigation is read on the name as written (it says how the name becomes a reference, e.g. `property name.removeSurrounding('\'')`);
everywhere else (`identify`, `from`, `when`, the scope imports) the property is the referred element, and the name as written is `&p.reference`,
e.g. `identify Red by qref.&path.reference.part.last` (see `test_ReferencePropertyValue`).
`&p.reference` is a `ReferenceKey`, the parts of the name (`&p.reference.part` is the List of Strings), so, like any identifying value that is a List of Strings, it is a qualified path through nested scopes (EP40);
for a simple name use `.part.last` (see `test_ReferenceResolverSimple_namedByReferenceEvaluated`).
In types given in advance (a types definition) a referring property must be declared `ref`, otherwise it is an error.
Names are looked up in the current scope, then in the enclosing scopes.
A reference never resolves to an object whose name is computed from that same reference (that would be circular),
e.g. with `identify Perform by target.name` and `in Perform { property target.name refers-to Action }`, in `perform tp` the reference `tp` skips the perform itself
and the lookup goes on outwards (see `test_ReferenceResolverSimple_namedByReference`).
The name counts as computed from the reference when evaluating the identifying expression reads the referring property of the referring object,
so only the list elements it actually reads count (`first`, `last`, `getOrNothing(i)`, `[i]`, inside a lambda; see `test_ReferenceResolverSimple_namedByReferenceEvaluated`).
Expressions are written in the [expressions](expressions.md) language. Their special values are all elements:

| Special value | Meaning |
|---|---|
| `$self` | the object the expression is evaluated on |
| `$container` | the object that contains `$self` in the ASM (`$nothing` for the root) |
| `$owner` | the object that owns the scope `$self` is in (the namespace owner, not the ASM container) |
| `$root` | the root object of the sentence of `$self`; `from $root` is the root scope |
| `$previous` | in a `forall`, the element before this one (`from $previous.p`: the members of what `p` of the previous element refers to). In the `when` conditions inside a `forall` it is `$nothing` for the first element, so the first element can be treated differently, e.g. `property id when { $previous == $nothing -> refers-to F from $owner.$owner  else -> refers-to F from $previous.id }` (see `test_ReferenceResolverSimple_previousInWhen`). Note: inside a `forall` a `when` condition is evaluated on the element of the `forall`, but `from` (and `else`) on the element of the `in` block, so their `$container` / `$owner` chains can differ by a step |

`.$container` and `.$owner` are also properties of every object, e.g. `$owner.$owner`.

### Tuple fields

A field marked `ref` of a tuple holds a reference, as a `ref` property does (see [Tuples](expressions.md#tuples)).
A name given to such a field (`link := tuple { &dest := 'b'  n := 1 }`) is resolved by a `property` line whose navigation ends at the field,
in the scope of the object that owns the property holding the tuple:

```
in Rule {
  property link.dest refers-to Decl     // link: TupleType<ref dest: Decl, n: Integer>
  forall leg {
    property dest refers-to Decl        // leg: List<TupleType<ref dest: Decl>>
  }
}
```

A navigation that ends at a field that is not marked `ref` is an error ([REF-050](../issues/references.md#ref-050)).
Where the asm-transform gives a name to a marked field of a tuple built directly in a property assignment and no rule covers that field,
the language definition has a warning ([REF-051](../issues/references.md#ref-051)); in every case, a reference in a marked field that no rule covers
and that is not resolved is an error when the sentence is processed ([REF-052](../issues/references.md#ref-052)).
See `test_ReferenceResolverSimple_tupleField`.

### Type names

Each type name written in a references definition (`in`, `scope`, `identify`, `globally-identify`, the members of a `type-union`, `refers-to`, `of-type`) is a reference to a type definition.
A simple name is looked up in the language's types namespace with the qualified name of the references definition, then in the namespaces it imports (e.g. of extended or embedded grammars) except std,
then in the `import`s of the namespace (std last); a qualified name is looked up as it is.
The name of a `type-union` refers to the union type made from it, whose alternatives are its types (a type union in it gives a union type in turn).
The names are resolved by the semantic analysis of the references definition (which reports those not found) and again for the types domain the definition is used with when references are resolved
(a definition built in code is not analysed).
In the API, `refersTo` and `ofType` hold the references as written; `refersToTypeDefinition` and `ofTypeDefinition` give the types they resolve to, each type union replaced by its types (transitively).
An empty `of-type` (`ofType`) selects all elements; an `of-type` whose types are none of them found selects none.

### Kotlin objects

Scopes are built and references resolved in the same way over Kotlin objects (made with `ObjectMappingPolicy.reflection`, or bound types) as over ASM structures.
The containment of a Kotlin object is given by the composite (`cmp`) properties of its type, so every type needs a types definition.
A reference is the kotlinx `ResolvableReference` that the referring property holds (a name given to a bound reference property becomes one); the resolver sets its target and its resolution state.
Its key is a kotlinx `ReferenceKey`, the parts of the name (`ResolvableReference<ReferenceKey, T>`): a name given as a `String` is a key with that one part, a `List<String>` a key with those parts, and the resolver looks the parts up in the scopes (see `2_architecture/references-and-keys.md`, RQ10, RQ11).

`ref` means only that the target is not owned; it says nothing about how a Kotlin class stores the value.
That is part of the Kotlin binding: `kotlinHoldsReference` on `parameter`, `propertyOf` and `propertyOfWithBinding` of the types builder
(only for a `ref` property):
- `false`, the default: the Kotlin class holds the target object itself;
- `true`: it holds a kotlinx `Reference` (or a `ReferenceHolder`; an `AsmReference` is also a kotlinx `Reference`), or a collection of them.

agl gives a `ref` property its value in that form on every path (binding mutator, `KProperty` binding, reflection setter, constructor argument):
with `true`, a name becomes an unresolved reference and an object a reference already resolved to it;
with `false`, an object (or a reference resolved to one) is given as the object, and a name, which has no object yet, as an unresolved reference.
A binding lambda gets and gives the value in the form the setting says.
On reading, a `Reference` reads as its target by `x.p` and as itself by `x.&p`; a target object as itself by `x.p` and as a reference resolved to it by `x.&p`.
A value that is neither a `Reference` nor of the declared type is an error.
Types written in a types definition file have no Kotlin binding, so they use the default.
The semantic analyser must be given the same `ObjectMappingPolicy` as the syntax analyser. The scope paths of Kotlin objects are kept in the sentence context (`SentenceContext.elementScopePaths`), not in the objects.

## Imports, inheritance, visibility, aliases

These are written inside a `scope` block, on an `identify` line, or (`import-into-scope`) at the top level:

| Syntax | Meaning |
|---|---|
| `import forall nav members-of ref` | for each `nav`, the members of the scope that `ref` refers to are visible here. `ref` may also give a contained element, also an unnamed one (its anonymous scope is used, e.g. the unnamed filter package of a KerML filtered import; see `test_ReferenceResolverSimple_importFromUnnamed.kt`) |
| `import forall nav element ref` | for each `nav`, only the object that `ref` refers to is visible here |
| `import forall nav of-type T ...`, `inherit forall nav of-type T ...` | as above, only for the elements of `nav` that are of type `T` (or a subtype); `of-type A\|B` (or a type-union): of any of the types |
| `import members-of ref`, `inherit members-of ref` | without `forall`: the same as `forall $self` (`ref` is evaluated on the object that owns the scope) |
| `import-into-scope T members-of ref` | (top level) each object of type `T` is an import of the scope it is in: the members of the scope that `ref` (evaluated on that object) refers to are visible there. For a language whose imports can be in many kinds of body (e.g. SysML imports in packages, part and action bodies), one line instead of an `import forall` in each scope |
| `import-into-scope T element ref` | (top level) as above, only the object that `ref` refers to is visible |
| `... recursive expr` | also import what the imported scope imports, while `expr` holds |
| `inherit forall nav members-of ref` | inherit the members of the scope that `ref` refers to (for example a supertype). `ref` may also give a contained element, also an unnamed one (its anonymous scope is used), and may navigate through method calls, e.g. `scope Chain { inherit members-of steps.filter({ s -> true }).last.target }` (see `test_ReferenceResolverSimple_inheritFromUnnamed.kt`) |
| `inherit named a.b.c` | inherit the members of the element with qualified name `a.b.c`, looked up from the root scopes of the context (for example a library element every element of the type specializes); a name that is not an identifier is quoted: `'my lib'.b` |
| `inherit by-position when expr` | the owner of the scope (X) inherits the members of the element at the same position as X in each scope that the owner of X inherits (in the order of `from inherited`). The items counted are those of a scope for which `expr` holds (evaluated on each item, of any type), in sentence order; X takes part only if `expr` holds for X. For example SysML/KerML parameters: a parameter redefines the parameter at the same position of each general of its owner |
| `... when expr` | (on any `import` or `inherit`) use it only when `expr` holds; for `forall` it is evaluated on each element, for `named` on the object that owns the scope |
| `identify T by expr visibility v` | `v` gives the visibility: `'private'`, `'protected'`, anything else is public |
| `identify T by expr alias-for ref` | the name is another name for the object that `ref` refers to |
| `identify T by expr entry e` | `e` (evaluated on the identified object, special values such as `$container` allowed) gives the *entry* of its names: the object that stands for the name in the scope, e.g. a declaration that wraps the named object. Without `entry`, the entry is the identified object itself (for an alias, the alias). `e` is evaluated once, after the scopes are made, so it must not depend on references. See `test_ReferenceResolverSimple_entry.kt` |
| `property p refers-to entry T` | the name is looked up as for `refers-to`, but `p` is set to the entry of the item found, not to the object it stands for; the entry must conform to `T`. Not for a type looked up through the identity index (static error). For example KerML: a membership import refers to the membership (`refers-to entry Membership`), not to the member element |
| `import forall nav entry ref` | for each `nav`, the items whose entry is the object that `ref` refers to are visible here, by their names (or the name they are imported by); with `recursive`, also the members of the objects those items stand for |

A `scope T { }` block also applies to the subtypes of `T`. An element gets the `import` and `inherit` lines of the blocks
for its type and for each of its supertypes, nearest type first; a nearer block does not replace the lines of a farther one.

Private items are visible only inside their scope, protected items also in scopes that inherit it,
and only public items are visible through an import.
Lookup order is: owned items, then inherited (`inherit forall`, then `inherit by-position`, then `inherit named`), then imported.
If the element of an `inherit named` is not in the context (e.g. the library is not loaded), nothing is inherited from it
and there is one warning for that rule.

### Elements that name their owner (`in-scope`)

Scopes follow containment: `scope T { identify U by id }` covers the `U` objects inside a `T`.
When an element names its owner instead (for example a language with one statement per sentence, where `port power of Heater` declares a port of `Heater`),
`identify Port by id in-scope &owner.reference` adds the port to the scope named `Heater`, not to the scope the port statement is in.
The path is a name path, not a reference: it is evaluated while the scopes are built, before references are resolved, so use the name as written (`&p.reference` for a referring property).
Each part of the path is a child scope, created if it does not exist yet; the element that owns it may come later in the sentence.
Scopes with the same path in different sentences are one namespace, so the owner may also be in another sentence of the context. This holds wherever the scope is used: a name looked up in it, `from E`, a `from $previous...` chain and a scope import (`import members-of ...`).
The owner's type needs a `scope` block (e.g. `scope Def { }`) for `from` to reach its scope.
Names inside it are found with `from`, e.g. `property portRef refers-to Port from partRef.type` (the port of the type of the part).
A name path that is `$nothing` or empty adds the element as without `in-scope`. The expression must have the type String or List<String> (strong typing).
See `test_ReferenceResolverSimple_inScope.kt`.

### Lookup

A reference is looked up by the first that applies (identity design rule 9):

1. `property p refers-to T by e`: the value of `e` on each `T` the reference can see;
2. a `refer-to T by e1 | e2 ...` line for `T` (or a supertype): its names;
3. the identity of `T`, if it is exactly one String (an `identify` line, or one `idn` property), through the written `scope` blocks;
   for a `globally-identify` also a `List` of Strings, through the identity index.

Subtypes with their own identity are searched too. Several matches among what the reference can see is an error at the reference.
Static errors: `refers-to T` where neither `T` nor a subtype has an identity or a `refer-to` line ([REF-072](../issues/references.md#ref-072));
`refers-to T` without `by` where the identity of `T` reads a reference or is not exactly one String ([REF-073](../issues/references.md#ref-073));
a subtype's own identity that is not exactly one String is a warning ([REF-074](../issues/references.md#ref-074)).

### Identity

`identify T by e` (unique under the uniqueness parent) and `globally-identify T by e` (unique in the whole domain) give the objects of `T` an identity,
the value of `e`; `idn` properties in the types file give one too. The identity is computed when the object is built (for objects made from the
grammar, at the start of semantic analysis); one that reads a reference, or holds an object with an identity, is computed once the references
are resolved. If the value, or a part of it, is `$nothing`, the object has no identity. The properties that `e` reads are fixed from then on:
writing one later is an error ([EXP-160](../issues/expressions.md#exp-160)).

- `a == b` is `true` for two objects of the same runtime type with equal identities (see [Equality](expressions.md#equality)).
- `e.$identity` is the identity, always a `List`: `c.$identity == List('A')`. It is `$nothing` when the object has none (yet).
- The *uniqueness parent* of an object is the nearest `S` named for its type by `scope S { identify T by e }`, otherwise its nearest owner
  that has an identity, or whose type has one or a declared scope. `e.$qualifiedIdentity` is the uniqueness parent's qualified identity followed
  by the object's own identity (a parent without identity stands as itself); `==` on two of them is the exact comparison.
- `e.$qualifiedPath` gives the qualified identity as names (a parent without identity as `<TypeName>`), for messages and display only.

With `identify Pkg by name` and `identify Cls by name`, class `A` in package `P` and class `A` in package `Q` are `==`, and their
`$qualifiedPath`s are `['P', 'A']` and `['Q', 'A']`.

An identity reads no `$identity`, `$qualifiedIdentity` or `$qualifiedPath` ([REF-064](../issues/references.md#ref-064)), and identities must not hold
each other in a circle ([REF-048](../issues/references.md#ref-048)). A `refer-to` expression may read the `$identity` of other objects (its owner, a child,
any object it reaches), but not the element's own ([REF-047](../issues/references.md#ref-047)).

A complete worked example (packages, imports, specialization, redefinition, aliases, global names) is the test
`agl-processor/src/commonTest/kotlin/agl/simple/test_ReferenceResolverSimple_imports.kt`;
`inherit named`, `when` on imports and inheritance, and `$owner` are in `test_ReferenceResolverSimple_inheritNamed.kt`; `inherit by-position` in `test_ReferenceResolverSimple_inheritByPosition.kt`;
`import-into-scope` is in `test_ReferenceResolverSimple_importIntoScope.kt`; method calls at the end of a referring navigation are in `test_ReferenceResolverSimple_referringValue.kt`.

## Extending references definitions

A references definition can extend others, as a grammar extends grammars: `references SysMLv2_1 : net.akehurst.language.kerML.KerMLv1_1 { ... }`.
A name after `:` is a definition of the same text or of a registered language (simple names are looked up in the namespace, then in its imports).
Not found is an error ([REF-080](../issues/references.md#ref-080)), and so is a name found more than once, also once in the text and once in the registry
([REF-081](../issues/references.md#ref-081)); a cycle is an error ([REF-082](../issues/references.md#ref-082)).
Namespaces do not extend namespaces.

The extending definition has all the lines of the definitions it extends. Each keyed line says one thing about one type:

| Line | Key |
|---|---|
| top-level `identify T`, `identify shared T`, `globally-identify T` | the identity of `T` |
| top-level `refer-to T` | the `refer-to` of `T` |
| `type-union N` | the union `N` of its own definition (so two definitions can each have a union called `N`) |
| `identify U` / `refer-to U` in `scope S { }` | that line for `U` in scopes of `S` |
| `property p ...` in `in T { }`, also in a `forall` | the property path `p` of `T` (inside `forall`s, with their headers) |

`scope S { }` blocks themselves, their `import`/`inherit` lines, `import-into-scope` and `shared T` lines have no key: those of all definitions are added together.
An own line with the key of an inherited line must be marked `override`, and then replaces it (otherwise [REF-083](../issues/references.md#ref-083));
`override` on a line that replaces nothing is an error ([REF-084](../issues/references.md#ref-084)), and `override` is written on single lines only,
not on a `scope` or `in` block ([REF-086](../issues/references.md#ref-086)):

```agl
namespace example
    references Base {
        identify Circle by name
        in Connection { property source refers-to Circle }
    }
    references More : Base {
        override identify Circle by id
        in Connection {
            override property source refers-to Circle|Square
            property target refers-to Circle|Square
        }
    }
```

Two extended definitions that give different lines with one key are an error, unless the extending definition overrides that line ([REF-085](../issues/references.md#ref-085)).
A line that takes over from an inherited line with another key, for a type of the extended language (a `refer-to` over an `identify`, a line in a scope over a top-level line,
a line for a subtype over one for its supertype), is a warning unless it is marked `override` ([REF-087](../issues/references.md#ref-087)).
`override type-union b.N = ...` replaces the union `N` of the extended definition for the inherited lines too.

An extended definition of another registered language is used as that language built it, shared and read-only, with the types namespaces its lines use:
those namespaces become part of the extending language's types, before its transform is built, so its own types definition must not have a copy of them
([REF-091](../issues/references.md#ref-091)). A line that gives a target to a property of such a shared type may refer only to types that conform to the
property's declared type, and the property must already be `ref` ([REF-088](../issues/references.md#ref-088)).
`Agl.processorFromStringSimple` looks for extended definitions in `Agl.registry`; `Agl.registerLanguage` builds a folder whose references extend
a definition of another folder after that folder, from its own files only.

The language uses its target definition: the one named by `crossReference:` in `language.agl-opt` or by `targetCrossReferenceName(..)` in the configuration
(not found is [REF-089](../issues/references.md#ref-089)); otherwise the definition of the text that no other extends; if there are several, their union,
as if one definition extended them all.

## Domains

The objects loaded together in one sentence context form a *domain*: the root objects of its sentences and everything they own (through `cmp`
properties), transitively. A name is resolved only to an object in the domain. When a sentence has been processed, every object that its objects
hold by a reference made from the object itself (for example `other := T() { ... }` in a transform, on a `ref` property) must be owned in the
sentence too; an object that nothing owns but is referred to is an error ([REF-057](../issues/references.md#ref-057)). Give it an owner
(`own := T() { ... }`, then `other := own`), or refer to it by name.

When a sentence is parsed again, or dropped, its old objects leave the domain. Every object that remains lets them go first:
a name written in another sentence that found an old object (a parsed reference) is looked up again, in the same step, and finds the object of the
new sentence, or is an error if nothing has that name any more (and it is tried again in later steps). An old object held without a name (set
by a transform, an m2m run or the Kotlin API) is removed from its collection, or the property is emptied; a non-nullable single property that
is left empty is an error ([REF-078](../issues/references.md#ref-078)). Links of association ends to old objects are unlinked on both sides,
so the ends of the remaining objects are linked again by the names that are resolved.
