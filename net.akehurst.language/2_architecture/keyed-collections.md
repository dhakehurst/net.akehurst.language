# Keyed collections and lookup

How agl models collections whose elements are found by a key (usually a name), and how the functions that find them are named.
It applies to the ASM of every agl DSL (Base, Grammar, Types, Expressions, AsmTransform, M2mTransform, M2mTransformTest, Format, Style, References, Completion), to the types each DSL publishes (`typesString`), and to other agl APIs with keyed lookup (e.g. the runtime `Scope`).

## Principles

| Id | Principle |
|----|-----------|
| KL1 | A collection of owned, named elements is an **ordered `List`**, not a `Map`. Names are unique within the list. The key is a property of the element (e.g. `rule.name`), so a `Map` would only repeat it. Order is kept, so printing (`asString`, formatting) gives back what was written. |
| KL2 | An element is found by a **find function** (see Find function names), never by indexing a public `Map` property. |
| KL3 | An **index** (a `Map` from key to element) is hidden, derived data: private or internal, built from the list, never a property of the API or of the published types. It is optional; add it only where measurements show it is needed. Because it is derived, it must not go stale when the list changes. |
| KL4 | **Derived lookups** (e.g. all properties of a type including inherited ones, all format rules by type name) follow KL1-KL3 too: the API offers a `List` (e.g. `allProperty`) and/or find functions; any `Map` is only a private cache. |
| KL5 | Where the key is **not** a property of the value (named arguments, named domain expressions), the collection is a `List` of assignments `name := expression`, as in Expressions `CreateObjectExpression.constructorArguments: List<VariableAssignmentStatement>`. |
| KL6 | A **dictionary**, i.e. plain key/value data where neither side is an owned named element (`metaInfo: Map<String,String>`, `OptionHolder` options, `EnumType.literalImplementation`, grammar type model rule name to type), stays a `Map`. In expressions and m2m collection templates a `Map` is a `Collection<Pair<K,V>>`, an unordered set of pairs (`first`, `second`). |
| KL7 | **Uniqueness** of names: an `add…` function or builder, used from code, **throws** when given a name its list already has (the standard way for code to report the error). A syntax analyser checks for the duplicate before calling it, reports an issue and keeps the first element. The **semantic analyser** also checks the lists for duplicates and reports each as an issue, so an ASM made in another way (e.g. by a transform) is checked too (David, 21 December 2026, DN2, DN3). |
| KL8 | Collection-valued properties have **singular** names (`rule`, `property`, `definition`), and so do function names (no plurals). |

## Find function names

Every lookup function is named

```
find <Scope> <X> <Key> <Result>
```

| Part | Value | Meaning |
|------|-------|---------|
| Scope | `Owned` | only the object's own stored list |
| | `Inherited` | only what comes through extends / supertypes, never the object's own elements |
| | `All` | owned + inherited |
| | `Visible` | owned + imported (namespaces) |
| | `First` | across all namespaces of a domain, in order, where the same simple name may occur more than once |
| | *(none)* | domain level, with a qualified key |
| X | singular element name | matches the list property, e.g. `Rule`, `Property`, `DataType`, `Definition`, `Namespace` |
| Key | *(none)* | the key is the element's simple name |
| | `ByQualifiedName`, `ByPossiblyQualifiedName`, `ById` | the key is of that kind |
| | `For<Thing>` | any other key, e.g. `ForGrammarRule`, `ForKClass` |
| Result | `OrNull` | 0 or 1 element. With `All` / `Visible` overriding is applied: an own element hides an inherited or imported one with the same name, a nearer one hides a further one |
| | `List` | every match, in order, own first, with no hiding; never `null`, may be empty |
| | `OrCreate` | finds the element, or creates it, adds it and returns it |

Examples:

| Function | Finds |
|----------|-------|
| `TypeDefinition.findOwnedPropertyOrNull(name)` | a property declared on this type |
| `TypeDefinition.findAllPropertyOrNull(name)` | a property declared on this type or a supertype |
| `Grammar.findAllGrammarRuleOrNull(name)` | the rule of that name after overriding |
| `Grammar.findAllGrammarRuleList(name)` | every rule of that name, own first |
| `Grammar.findInheritedGrammarRuleList(name)` | every rule of that name in extended grammars |
| `Namespace.findVisibleDefinitionOrNull(name)` | an owned or imported definition |
| `Domain.findDefinitionByQualifiedNameOrNull(qn)` | a definition anywhere in the domain |
| `Domain.findFirstDefinitionOrNull(name)` | the first definition with that simple name in any namespace |
| `Domain.findNamespaceOrCreate(qn, imports)` | the namespace, created if missing |
| `TypesNamespace.findOwnedDataTypeOrCreate(name)` | the data type, created if missing |

Functions that are not lookups by key (e.g. `findInOrCloneTo`) are outside this naming rule.

The runtime `Scope` (and `SentenceContext`) treats enclosing scopes as *Visible*: `findOwnedItemList(name, conformsTo)` searches
the scope itself, `findVisibleItemList(name, conformsTo)` the scope or else the nearest enclosing scope that has a match
(an exception to the `List` rule: a nearer scope hides a further one), `findItemListByQualifiedName(qn, conformsTo)` goes
down through the child scopes.

## Decisions

Agreed with David Akehurst, 19 December 2026: MA1 (thread on m2m over the M2M ASM; KL1-KL3, KL5-KL7), KC1 (KL6), KC2 (KL4), KC3 (find function names); 21 December 2026: KL7 as reworded (DN2, DN3), KC5 (Scope names), KC6 (unused format domain rule index removed).
