# References, keys and types in expressions

Requirements for creating objects that have `ref` properties (in particular `ref` constructor parameters),
for referring to types in expressions, and for the keys of references.

Status of each requirement: **D** = decided, **A** = agreed, **P** = proposed (not yet decided).

## Background

`TypeReference` (Expressions types) has the constructor `(typeDefinition: TypeDefinition, typeArguments, isNullable)`
with `ref val typeDefinition`, and its Kotlin class `TypeReferenceDefault` takes a
`ResolvableReference<PossiblyQualifiedName, TypeDefinition>`.
Neither an expression (`TypeReference(&typeDefinition := 'Paragraph', ...)`) nor an m2m target template
(`TypeReference { &typeDefinition == 'Paragraph' ... }`) could create one. Three causes:

1. the interpreter ignored `&` on constructor arguments when choosing a constructor;
2. the constructor parameter is a plain parameter, so it is not the `ref` property and the name was passed to Kotlin unchanged;
3. agl makes the key of a reference from a name as `List<String>`, while agl's own classes key their references by
   `PossiblyQualifiedName`, `GrammarRuleName` or `String`; Kotlin does not check the key type at run time, so the
   object is created and fails later (`ClassCastException` in `resolveTypes`).

## Requirements

### Creating objects

| Id | Status | Requirement |
|----|--------|-------------|
| RQ1 | A | An expression or an m2m target template can create an object whose constructor has a `ref` parameter. |
| RQ2 | D | A constructor parameter with `val`/`var`/`cmp`/`ref` defines a property that takes the value of the parameter. A plain constructor parameter is only an argument and is never linked to a property (of the same name or otherwise). |
| RQ3 | A | The interpreter honours `&p := e` on constructor arguments (as the type resolver already does). |

### Types in expressions

| Id | Status | Requirement |
|----|--------|-------------|
| RQ4 | D | `x.$type` is the runtime type of a value; `T.$self` (e.g. `List<String>.$self`) is the type named, checked statically; `typeNamed('a.b.C')` looks a type up by a name given as data, statically checked when the argument is a literal, otherwise `$nothing` (with a warning) when not found. All give a `std.Type`. |
| RQ5 | D | `std.Type.definition` gives the underlying `TypeDefinition`; the type resolver types it as `net.akehurst.language.types.api.TypeDefinition` where that type is visible from the context, and reports an error elsewhere. |
| RQ6 | D | `T.$self` and `typeNamed` look type names up as `as T` / `is T` do (own types domain first, then the other domains, e.g. of an m2m transform). |
| RQ7 | D | `.$self` after something that is not a type name (e.g. a variable that shadows the type name) is an error. |

### References and storage

| Id | Status | Requirement |
|----|--------|-------------|
| RQ8 | D | `ref` means only "not owned". How a Kotlin class stores the value of a property (the object, or a kotlinx Reference) is part of the Kotlin mapping, not of the types or expression DSLs. |
| RQ9 | D | Strong typing: errors are static where possible and never reach run time silently. |
| RQ10 | D | Every reference key agl builds is a `ReferenceKey` (kotlinx-utils, next to `Reference`): a value class holding the name parts (`part: List<String>`), equal when the parts are equal. A separator is used only to print or parse a key and is chosen per language (default `.`). A Kotlin class that holds a reference uses `ResolvableReference<ReferenceKey, T>`; agl's own classes and `AsmReference` use it too. So an expression giving a name for a `ref` property (`&p := ...`) always gives the key form the object holds; a value that is not a name or key is an error. |
| RQ11 | D | agl's reference resolver resolves every key agl builds: a `ReferenceKey` is the name parts it looks up in the scopes. |
| RQ12 | D | Existing users of `List<String>` keys change to `ReferenceKey` (same parts, a named type); backward compatibility is not a goal here. |

## Decided for RQ10

Of the options considered (one key form made by agl; a key type deduced from the target's identity property; a key type
stated on the property, `ref by K val p: P`), the first was chosen, with a named type: `ReferenceKey`.
`PublicValueType` (the interface by which a value class gives its value without reflection) moves to kotlinx-utils as well.

## Implemented

RQ1 to RQ7 are implemented: the `TypeReference` constructor declares its `ref` parameter (RQ2), the interpreter honours `&` on
constructor arguments (RQ3), and `T.$self`, `typeNamed` and `std.Type.definition` are in the expression language (RQ4 to RQ7,
see `5_Documentation/dsl/expressions.md`, Reflection).

RQ10 to RQ12 are implemented for these, with `ReferenceKey` and `PublicValueType` from kotlinx-utils:

- `AsmReference` is a `ResolvableReference<ReferenceKey, AsmStructure>`; the references agl builds from names (a `String`, a
  `List<String>` or a `ReferenceKey` given for a `ref` property) are keyed by a `ReferenceKey`, and the resolver resolves it (RQ11).
  A key made from a `String` has that `String` as its one part: agl does not split it, because the separator depends on the language.
- agl's own classes keyed by a name: `DefinitionReference` (grammar, format, style, asm-transform and m2m extends, embedded grammars,
  the transform under test), the expressions `TypeReference`, the asm-transform modify rules and clauses, the style semantic selectors
  and m2m rule extends. `asReferenceKey` makes the key of a name (split on `.`); `asPossiblyQualifiedName` gives the name of a key
  (its parts joined with `.`).

Also keyed by a `ReferenceKey`: the references DSL type references (scope, identify, in-type, of-type, refers-to), grammar rule
references in asm-transform, style and completion (one part, the rule name; `GrammarRuleNameExt` converts), and the style terminal
and completion item references (one part, the text as written).
RP6 (David 24 Dec 2026): in expressions, `x.&p.reference` gives the key, a value of the std value type `ReferenceKey` (`part: List<String>`),
so the parts are `x.&p.reference.part`. A `ReferenceKey` is accepted wherever a name is: `&q := x.&p.reference`, `in-scope`, `globally-identify`.
agl's own types use the std `ReferenceKey` too (e.g. `DefinitionReference.reference`).
