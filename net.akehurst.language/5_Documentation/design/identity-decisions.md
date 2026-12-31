# Identity, equality and lookup: design decisions

Status: decided, 31 December 2026. Not yet implemented; the user documentation (`dsl/references.md`, `dsl/expressions.md`, `dsl/types.md`) is updated together with the code.
Requirements: [identity-requirements.md](identity-requirements.md).

## Terms

- **domain**: its types (the types domain plus the references definition of its language) and its objects (the roots plus everything they contain through `cmp`, across one sentence context). Ownership never crosses domains; references and association links may.
- **owner**: the `cmp` owner of an object.
- **step**: processing a sentence (syntax and semantic analysis, including resolution), or one m2m check or enforce run.
- **uniqueness scope** and **lookup scope**: where an identity must be unique, and where a name is found. A `scope` block sets both. The word "scope" is not used alone.
- **definition**: one declared identity (rule 1).
- **uniqueness parent**: rule 6.

## In short

- With just a grammar every object is equal only to itself, and nothing is a duplicate.
- A type gets an identity by `identify T by e` (or `globally-identify T by e`, or `idn` properties). `==`, duplicate checks and m2m partner search all use that one identity.
- An object is unique under its uniqueness parent: the nearest owner whose type has an identity (or the `S` of a `scope S { ... }` block); with none, in the whole domain.
- The user decides what the identity includes, and so how unique it is.
- Lookup is separate: by default a reference finds an object by its identity when that is one String; `refers-to T by e` and `refer-to T by ...` give other names.
- agl never drops one of two different objects silently.

## The rules

1. **Identity.** A data type has at most one identity definition: `globally-identify T by e` (unique in the domain), or `identify T by e` or `idn` properties (both unique in the uniqueness scope). `idn` and a line may both be written if `e` is exactly the `idn` properties; with `globally-identify` the line decides where it is unique. Definitions are told apart by declaration, not by text: `identify Class by name` and `identify Interface by name` are two, so class `A` and interface `A` do not clash. Exceptions: one type in several `scope` blocks with the same expression is one definition; a `shared T` line on its own is no new definition. Not for `value` types and singletons. Subtypes inherit it. A subtype may declare its own (a new line, or an added `idn` property, with the line then repeated) and is then no longer compared with the supertype's objects; a redefined property read by `e` makes no new definition. Two supertypes with different definitions: the subtype must declare one. One identity table per domain: a transform over two languages that share a type must find the same definition for it in both. Without a references file only `idn` gives an identity.
2. **Value.** `$identity` is a List: `e` itself if its static type is a List, else `List(e)` (a tuple too). Elements may be anything; an element that holds an object with an identity gives a WARNING. If the value, or a part at any depth (also inside a tuple), is `$nothing` or not known yet, the object has no identity, and `$identity`, `$qualifiedIdentity` and `$qualifiedPath` are `$nothing`. For `globally-identify` the value may not be able to be `$nothing`. Values of `value` types have no `$identity`; they compare by content.
3. **Fixed.** `e` reads only `val`s set at construction (also of contained objects and through derived properties; a `ref` property whose constructor argument is an object counts), or values read through references or class-owned association ends set only by the constructor or filled by resolution of a written name. Then the identity is known only after resolution, is computed again whenever such a reference or end is resolved again, and T cannot be looked up by it. It never reads `$owner`, `$container`, `$identity`, `$qualifiedIdentity`, a `var`, `&p.reference`, or an association-owned end. Grammar-derived properties that it reads become `val`; assigning them in the creation block counts as construction; any later write is an ERROR. It may not hold an object that its own object contains; identities that hold each other in a circle (also through a uniqueness parent's identity) give those objects no identity.
4. **Equality.** `a == b`: both have an identity, and runtime type and identity are equal; otherwise the same object. `value` types by content. Within a step `==` does not change. agl never uses Kotlin `equals`; for Kotlin-bound classes the identity properties are a contract.
5. **No silent loss.** No Set, OrderedSet or Map ever takes two different `==` objects as one element or key: ERROR at once, also inside tuples and Lists, and also when a collection is rebuilt because identities were computed (rule 3); a collection already stored that would then hold two `==` objects holds a failed value, and reading it is an error. A Kotlin Set holding two `==` elements: ERROR when read. A Bag keeps both. A Set association end may hold both; reading it is this ERROR, and unread ends are checked at the end of the step (reported once). Not losses: answers by `==` that keep everything (`contains`, `indexOf`, `map[key]`, m2m matching by repeated variables) and m2m sharing of target elements. Documented exceptions that answer by `==`: `minus`/remove and `intersect`.
6. **Uniqueness parent and `$qualifiedIdentity`.** The uniqueness parent of an object is the nearest enclosing `S` named for its type by `scope S { identify T by e }`; otherwise the nearest owner that has an identity, or whose type has an identity line or a declared scope; none if there is no such owner, and none for a `globally-identify` type: it is then unique in the domain. `$qualifiedIdentity` is the uniqueness parent's `$qualifiedIdentity` plus (definition, identity); `==` on two of them is the exact comparison. An object inside an identity is held as its `$qualifiedIdentity` (without identity: as itself). A parent without identity stands as that object. `$qualifiedPath`: the identities as names only (Strings as they are, other values in value notation, a parent standing as itself as `<TypeName>`), for messages and display; agl never compares or looks up by it.
7. **Duplicates.** Two different objects of one domain that have an identity and equal `$qualifiedIdentity`, unless shared (rule 8): ERROR at the end of the step (only the outermost pair is reported).
8. **Shared.** `shared T` (or `identify shared T by e`), for T and its subtypes: objects of the same runtime type with equal `$qualifiedIdentity` are parts of one, not duplicates (one package written in several files). A reference finds the first part (sentences in the order added to the sentence context, then the order in the sentence); lookup below it searches all.
9. **Lookup**, first match: `property p refers-to T by e`; `refer-to T by e1 | e2 ...`; the identity, if it is exactly one String, through the written `scope` blocks (`globally-identify`: also a List of Strings, through the index). Subtypes with their own identity are searched too. Several matches among what the reference can see: ERROR at the reference, hint `scope` (a `scope` block also hides the names inside it from plain names outside).
10. **End of a step.** Objects taken out of the domain (parsing again, removing a sentence, m2m deletion) first lose their links at both ends; an end that was written as a name goes back to that name. Then, in this order: every reference and link leads to an object of a loaded domain; one that does not, every end gone back to its name, and every reference left unresolved by an earlier step, is resolved again from its text (none found: ERROR, reported once, the reference stays unresolved and is tried again at the end of later steps; found later: the ERROR is withdrawn); identities that read a reference or end resolved again are computed again, with the collections that depend on them; then duplicates; then Set ends. A reference keeps its object; its text is corrected when read or printed. Changes made outside any step through agl (accessors, builders, API) are checked by a check the application can call, and at the start of the next step on a domain so changed; direct changes of Kotlin-bound objects only by the callable check.
11. **m2m partner.** In the partner of its uniqueness parent (the whole target domain if it has none): the object with the same definition and identity as the object the template would build (inner objects compared as in rule 6), whatever its runtime type. Another runtime type: with the deletion switch on, it is deleted and rebuilt only if no other binding relates to it and no kept object refers to it, else ERROR; switch off: ERROR. Two candidates: ERROR; shared parts count as one.

## Diagnostics

| Condition | Kind | Hint |
|---|---|---|
| Identity on a `value` type or singleton | ERROR | use content equality |
| `idn` and a line that is not exactly the `idn` properties | ERROR | write one of them |
| Two supertypes with different definitions, none declared | ERROR | declare one on the subtype |
| One type in several `scope` blocks with different expressions | ERROR | one expression per type |
| A shared type with different definitions in two languages of one transform | ERROR | one definition |
| `globally-identify` value that can be `$nothing` | ERROR | non-null properties, or a default |
| `e` reads `$owner`, `$container`, `$identity`, `$qualifiedIdentity`, a `var`, `&p.reference` | ERROR | read a `val`, or `target.name` |
| `e` reads an association-owned end, or an end written other than by constructor or resolution | ERROR | read a class-owned end set at construction |
| `e` holds an object its own object contains | ERROR | read a value of it instead |
| Identities that hold each other in a circle | ERROR | break the circle |
| A property or end read by `e` written after construction (modify clause, m2m update, API) | ERROR | it is part of the identity |
| Supplied (not grammar-made) type: property read by `e` is not `val` | ERROR | make it `val` |
| `refers-to T` where neither T nor a subtype has an identity or a `refer-to` line | ERROR | `identify T by ..` or `refer-to T by ..` |
| `refers-to T` without `by`, T's identity reads a reference, or is not one String (and not a `globally-identify` List of Strings) | ERROR | `refer-to T by name` |
| A redefined identity that is not exactly one String, searched by `refers-to` | WARNING | `refer-to` |
| Identity holds an object with an identity | WARNING | read its name |
| Nullable part in the identity | WARNING | give a default |
| Plain name with several matches | ERROR | `scope State { }`, refer as `A.X` |
| Two `==` objects meet in a Set, Map key, groupBy, distinct; a Kotlin Set with two `==` elements, when read | ERROR | a List, a distinguishing identity, a `value` type |
| Duplicate | ERROR | make the identity or its parent distinguish them |
| m2m partner of another runtime type that is still used, or switch off | ERROR | turn deletion on, or remove the use |
| Two m2m partner candidates | ERROR | make the identity distinguish them |

Each row gets an issue code and a documentation section with the code.

## Why: the choices that shape the rules

| Choice | Why | What it costs |
|---|---|---|
| One identity used by `==`, duplicates and m2m | Sets, Map keys and m2m matching find "the same thing" without comparing `$identity` by hand; less to explain than separate identities per use | the Set-end check, the runtime type in `==`, rebuilding collections at resolution |
| The user defines how unique the identity is | the language designer knows the domain; agl cannot guess whether `ann` in two schemas is one table | two tables in different schemas are `==` unless the identity or the parent distinguishes them |
| Uniqueness parent: only owners whose type has an identity count | a plain grammar with one `identify` line just works; one idea gives duplicates, `$qualifiedIdentity` and `shared` | two states in two unnamed regions are duplicates unless the region gets an identity |
| Never drop silently (rule 5) | a lost object is a bug that is hard to find; an ERROR with a hint is not | an extra rule; Bags and Lists for keeping everything |
| Identities may read through references, computed again at re-resolution | overloading by parameter type (`List(name, ownedParameter.map({ p -> p.type.name }))`) | such types are looked up by `refer-to`; collections rebuilt when a reference is resolved again |
| Definitions are part of the comparison (redefinition in a subtype) | a class `A` and an interface `A`, an attribute `f` and an operation `f()` can be kept apart, or made to clash, by where the line is written | `$qualifiedIdentity` holds (definition, identity) pairs; lookup searches each definition |
| Uniqueness scope and lookup scope differ | nested states `A.X` and `B.X` are both legal, while a plain `X` that is ambiguous is an ERROR at the reference | two terms |
| `$identity` is always a List | one shape for the index and for `globally-identify` paths | `c.$identity == 'A'` is false; write `List('A')` |
| `shared` | one package written in several files | one rule |
| Unresolved references retried at every step | the order in which files are loaded does not matter | the resolver keeps unresolved references between steps |
| No islands | after a step without ERROR every object a domain object holds is in a loaded domain; agl's own stores (index, scopes, caches) keep nothing alive | links removed at both ends when objects leave a domain |

Rejected along the way: a separate `sameIdentityAs` function (ordinary `==` on `$qualifiedIdentity` does it); `==` as "same object" only (Sets and m2m would need hand-written comparisons); a qualified identity through every owner (the path then disagreed with the duplicate check); a WARNING instead of an ERROR when two objects merge (it missed its own example).

## Implementation notes

- **Index.** One store per domain (kotlinx `ReferenceStore<R>`, R a key class for `$qualifiedIdentity`). Each object is stored under the type that declares its definition; lookup by that type, then an instance test ("found, but the wrong type"). It serves `globally-identify` lookup, duplicates (two objects for one key) and the m2m partner search, not reference text. Identities known at construction are entered before resolution; others are entered or re-keyed when computed. Entries of removed objects go.
- **Owner given at construction.** An asm-transform rule may return a lambda that receives the owner (`table : { s: Schema -> Table(schema := s, ...) {} }`); agl calls it automatically when it is assigned to a composite property. This lets a grammar-built object have an identity that includes its owner. Described in its own design document.
- **m2m.** Matching uses `==`; the partner search runs when the uniqueness parent's partner is known; check makes the same duplicate check as enforce.

## Impact on existing languages

- KerML/SysML: their `identify` lines are lookup names; they become `refer-to` (mechanical). Their types then have no identity and `==` stays "same object".
- Statecharts: nested states with the same name become legal per parent (rule 9 gives an ambiguity hint for plain names).
- sql, vistraq: unchanged in meaning; properties read by an identity become `val`.
- agl's own DSLs: `identify TypeDefinition by name.value` makes types of two namespaces `==`; each DSL is checked before the code changes.
- `identify ... alias-for / visibility` clauses move to `refer-to`. `property p refers-to T by global-identifier` becomes `refers-to T`.
- `idn` now means unique: two equal points in a list under one parent become an ERROR; make them a `value` type.
- Today's `$identity` becomes `$qualifiedIdentity`; `sameIdentityAs` is removed.
- With overloading by parameter types, `ownedParameter` becomes a `val`.
