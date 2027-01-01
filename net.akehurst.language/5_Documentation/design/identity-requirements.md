# Identity, equality and lookup: requirements

Status: decided, 31 December 2026. Replaces the requirements of 15 December 2026. The design that meets them: [identity-decisions.md](identity-decisions.md).

| # | Requirement |
|---|---|
| I1 | Simple things are simple: a language given only by a grammar works with no identity declarations (every object equal only to itself, no duplicates). Types, references and asm-transform are optional and add identity only where needed. |
| I2 | A type has at most one identity, declared by the language designer. The same identity is used by `==`, by the duplicate check and by the m2m partner search. Lookup of references is separate from identity, with the identity as the default. |
| I3 | The language designer decides how unique an identity is: unique under the uniqueness parent (the nearest owner whose type has an identity, or a declared `scope`), or in the whole domain (`globally-identify`). |
| I4 | The identity of an object does not change within a step. It reads only values fixed at construction, or values read through references, which are fixed at resolution and computed again only when such a reference is resolved again. |
| I5 | Two different objects are never merged silently: putting two different `==` objects into one Set or Map key is an ERROR. Collections that must keep everything use List or Bag. |
| I6 | Duplicates (two objects with equal qualified identity in one domain) are reported at the end of a step, except for parts of a `shared` type. |
| I7 | A subtype may redefine the identity; objects are compared only within one definition. |
| I8 | Name lookup follows the references DSL scope rules (nesting, imports, inheritance, visibility, aliases). A plain name that finds several objects is an ERROR at the reference. |
| I9 | Reference round trip: a reference keeps its object; when the model is printed, the reference text leads back to that object. |
| I10 | The order in which sentences are loaded does not change the result: unresolved references are tried again at the end of each step. |
| I11 | No islands, no leaks: after a step without ERROR every object a domain object holds is in a loaded domain, and agl's own stores keep nothing alive beyond the loaded domains. |
| I12 | It works for AsmSimple objects and for Kotlin objects, including graphs that mix them. For Kotlin-bound classes the identity properties are a contract. Changes made outside a step can be checked on request, and are checked at the start of the next step. |
| I13 | Identity rules are checked statically where possible; each diagnostic with a known remedy gives a hint and points to the documentation. |
| I14 | One implementation of each idea: the identity index uses the kotlinx `ReferenceStore`. |
| I15 | Reference value notation: a reference prints its kind and identifier (`scope:` relative or absolute path, `global:` absolute id), as decided on 15 and 16 December 2026. |
