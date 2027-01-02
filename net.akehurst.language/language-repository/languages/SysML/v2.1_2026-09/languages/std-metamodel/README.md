# SysML v2.1 (Beta 2, 2026-09): standard grammar onto the metamodel types

The `standard` grammar (generated from the release BNF), with an asm-transform whose ASM is made of the
KerML v1.1 / SysML v2.1 metamodel types (the official 2.1 metamodel, from the Pilot Implementation `org.omg.sysml/model/SysML_xmi.uml` at release tag 2026-09.1).

- `grammar.agl-grm`, `style.agl-sty`: copies of `../standard`.
- The metamodel types are those of the KerML v1.1 `std-metamodel` variant (`../../../../KerML/v1.1_2026-09/languages/std-metamodel/types.agl-typ`, which holds the SysML metaclasses too); they come with the KerML references that the SysML references extend.
- `transform.agl-trf`: generated from the abstract syntax of the release BNF (`p = X`, `p += X`, `p ?= 'kw'`, `[QualifiedName]`, `{ p = v }`)
  by `gen_transform_sysml.sh` (converter; the grammar file has two grammars, `KerML` and `SysMLv2_1 : KerML`, so the transform has two asm-transforms). Do not edit by hand; regenerate. Corrections of the BNF are listed in
  [../../SPEC_ISSUES.md](../../SPEC_ISSUES.md).

Mapping choices:
- a name (`[QualifiedName]`) is the list of its unquoted segments, set into the reference property;
- a reference property is never set to an owned object (e.g. a feature chain): only the owning property (`ownedRelatedElement`) holds it;
- an assignment to a derived property of the metamodel (`ownedMemberFeature`, `ownedMemberParameter`, `ownedMemberElement`,
  `FeatureValue.value`, `ElementFilterMembership.condition`) adds the value to `ownedRelatedElement`; `ownedTypeFeaturing` to `ownedRelationship`;
- an unassigned call to a rule whose type is a supertype of the caller's type sets properties of the caller's object.

`references.agl-ref`: the SysML references `SysML.Systems.DefinitionAndUsage`, which extend the KerML v1.1 std-metamodel references
`KerML.Root.Namespaces` (`../../../../KerML/v1.1_2026-09/languages/std-metamodel/references.agl-ref`), whose rules cover the KerML part of SysML.
That KerML language must be registered (for example with `Agl.registerLanguage`).
