# SysML v2.0 (2026-04): standard grammar onto the metamodel types

The `standard` grammar (generated from the release BNF), with an asm-transform whose ASM is made of the
KerML v1.0 / SysML v2.0 metamodel types (the metamodel of github `dhakehurst/net.akehurst.omg`).

- `grammar.agl-grm`, `style.agl-sty`: copies of `../standard`.
- The metamodel types are those of the KerML v1.0 `std-metamodel` variant (`../../../../KerML/v1.0_2026-04/languages/std-metamodel/types.agl-typ`, which holds the SysML metaclasses too); they come with the KerML references that the SysML references extend.
- `transform.agl-trf`: generated from the abstract syntax of the release BNF (`p = X`, `p += X`, `p ?= 'kw'`, `[QualifiedName]`, `{ p = v }`)
  by `gen_transform_sysml.sh` (converter; the grammar file has two grammars, `KerML` and `SysMLv2_0 : KerML`, so the transform has two asm-transforms). Do not edit by hand; regenerate. Corrections of the BNF are listed in
  [../../SPEC_ISSUES.md](../../SPEC_ISSUES.md).

Mapping choices:
- a name (`[QualifiedName]`) is the list of its unquoted segments, set into the reference property;
- a reference property is never set to an owned object (e.g. a feature chain): only the owning property (`ownedRelatedElement`) holds it;
- an assignment to a derived property of the metamodel (`ownedMemberFeature`, `ownedMemberParameter`, `ownedMemberElement`,
  `FeatureValue.value`, `ElementFilterMembership.condition`) adds the value to `ownedRelatedElement`; `ownedTypeFeaturing` to `ownedRelationship`;
- an unassigned call to a rule whose type is a supertype of the caller's type sets properties of the caller's object.

`references.agl-ref`: the references of the SysML v2.1_2026-09 `std-metamodel` variant, backported (RK3). The SysML references `SysML.Systems.DefinitionAndUsage` extend the KerML v1.0 references `KerML.Root.Namespaces` of the same variant, which must be registered (for example with `Agl.registerLanguage`).
Tested in agl-processor `test_SysML_v2_0_2026_04_std_metamodel_references`.
