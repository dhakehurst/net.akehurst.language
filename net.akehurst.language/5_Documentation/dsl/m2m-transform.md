# M2M transform

An m2m-transform turns objects of one model (a *domain*) into objects of another.
Each domain is described by a [types](types.md) domain. A rule matches objects in one domain with a
*template*, binds variables, and creates or matches objects in the other domain.
Expressions in rules use the [expressions](expressions.md) DSL.
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_M2mTransform.kt`.
The errors and warnings reported for a transform, with their codes and remedies, are explained in [M2M transform issue codes](../issues/m2m-transform.md).

The examples transform the ASM of the [Shapes language](../GETTING_STARTED.md#the-example-language),
for the sentence `circle c r 5  square s { 1 2, 3 4 }  circle d r 50  connect c to s`,
into this *Drawing* types domain:

```
namespace drawing
  data Drawing { cmp val discs: List<Disc> }
  data Disc { val label: String  val size: String? }
```

## A first transform

```
namespace example
transform ShapesToDrawing(s:Shapes, d:Drawing) {
  top mapping CircleToDisc {
    domain s c:Circle { name == n  radius == Radius { number == r } }
    domain d disc:Disc := Disc() { label := n  size := r }
  }
}
```

* `transform Name(s:Shapes, d:Drawing)` names the transform and its domains: `s` uses the types domain `Shapes`, `d` uses `Drawing`.
* A `top` rule is applied to every input object. Other rules run only when another rule calls them (see [Calling rules](#calling-rules)).
* `domain s c:Circle { ... }` is a template. It matches an object of type `Circle`, and calls it `c`.
* `name == n` matches the property `name`. If `n` is not yet bound, it is bound to the value of `name`; otherwise the value must equal `n`.
* `radius == Radius { ... }` matches a nested object; if `radius` has no value, the template does not match. `prop == 'text'` matches a literal value.
* An object template names one type: `p == A | B { }` is an error, because a target template creates its object. A variable or a cast may have a union type (`v: A | B`, `x as A | B`, see [Union types](types.md#union-types)).
* For a property declared `ref p: P`, `p == e` is about the referred object, so `e` must be a `P` (a name is an error), and `&p == e` is about the reference itself,
  so `e` must be a name (`String` or `List<String>`) or a reference (EP73, the same rule as `p := e` / `&p := e` in [expressions](expressions.md#references)).
  In a source template `&p == 'a'` matches when the reference has the name `a` (resolved or not), and `&p == r` binds `r` to the reference (a `Reference<P>`);
  in a target template `&p == n` sets the reference from the name `n`. `&` on a property not declared `ref`, or with an object template, is an error.
* A template may also name an end of an association owned by the association (`association { end owned cmp var part: List<Part>  end owned ref var owner: Owner? }`,
  see [types](types.md)), as a property of the type at the other end: `owner == o` in a `Part` template links the Part to `o`, which then holds it in `part`.
* Variables are bound separately for each match.
* A variable used in an expression must be bound (by a domain, a template, a parameter, a pivot or a `when`/`where` call), else it is an error when the transform is checked.
* The expressions of a rule are typed when the transform is checked (strong typing). A variable has the type given by its domain, template property, parameter or pivot, or the domain type of the rule it is given to (`map all` gives a `List`); a property or method its type does not have is an error. A variable whose type is not known is `Any` and needs a cast (`(v as T).p`).
  A value assigned with `:=` whose type is known must conform to the property (or target variable) it is assigned to.
* A function other than the std ones (e.g. one given in the `FunctionLib` of an accessor-mutator) is typed by the return type it declares (`CustomFunctionBuilder.returnType(..)`), and its arguments must fit its parameters. The functions are given to the check as `FunctionLib` items of the sentence context (type name `M2mTransform.functionLibItemTypeName`); `Agl.transform` gives those of its accessor-mutators. A call of a function found in neither is an error.
* `domain d disc:Disc := Disc() { label := n }` (a *mapping* only) creates the target object and sets its properties with `:=`.
* Any expression works on the right, e.g. `domain d l:String := 'circle ' + n`.

Result, one `Disc` per `Circle`:

```
drawing.Disc() {
  label := 'c'
  size := '5'
}
drawing.Disc() {
  label := 'd'
  size := '50'
}
```

## Running a transform

```kotlin
val processor = Agl.processorFromStringSimple(GrammarString(grammar)).processor!!
val shapes = processor.typesDomain
val drawing = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(drawingTypes)).asm!!
val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
val ogS = objectGraphSimpleAsm(shapes, null, issues, LocationMapDefault())
val ogD = objectGraphSimpleAsm(drawing, null, issues, LocationMapDefault())

val unit = processor.process(sentence).asm!!.root.first() as AsmStructure
val input = (unit.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }

val result = Agl.transform(
    M2mTransformString(transform),
    typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing),
    accessorMutators = mapOf(shapes.name to ogS, drawing.name to ogD),   // how to read and create objects
    domains = mapOf(DomainReference("s") to input),                      // the input objects (and any existing target objects, see below)
    ruleArguments = emptyMap(),
    targetDomainReference = DomainReference("d")                         // the domain to create
)
result.targets   // the target model: the given target objects, then the created ones
result.issues
```

A `top` rule is matched against the input objects of its source domains only, not against the objects they contain. If no input object has the
type of a `top` rule's source template, but the input objects contain objects of that type, enforcing and checking give a warning (M2M-122):
give those objects as inputs, or call the rule from a `where` of a rule that matches their container.

`Agl.transformSuspend` does the same, and uses the suspending functions of the accessors (`getPropertySuspend`, ...).

The transform text is parsed on every call. To run the same transform many times, parse it once with
`Agl.m2mTransformDomain(M2mTransformString(transform), typeDomains)` and run its `asm` with `Agl.transformDomain(m2mDomain, accessorMutators, domains, ruleArguments, targetDomainReference)`
(or `Agl.transformDomainSuspend`).

The first transform in the text is run. To run another one, pass its name: `transformName = "MyLabels".asPossiblyQualifiedName` (a simple or qualified name). If no transform has that name, the result has an error issue and no targets.

### Identity of created objects

If the accessor-mutator of the target domain is given the domain's references definition (e.g. `objectGraphSimpleAsm(drawing, drawingReferences, issues, LocationMapDefault())`),
each AsmStructure the transform creates gets the identity (`semanticQualifiedPath`) that semantic analysis would give it,
so references to it print the same path as references in a parsed sentence:

* its local identity: when it is constructed (constructor arguments, before any `{ }` block) every `identify` that can apply to its type is evaluated,
  because the scope it will be in is not known yet. If its type has `identify` lines and none gives a value, that is an error:
  the identity must be available after construction, so `T(name := x) { }`, not `T() { name := x }`, when `name` identifies a `T`
  (a constructor argument may also set a derived property that identifies it; AsmStructures have no derived properties yet, issue #84);
* its global identity: the local identities of the containing objects that own scopes (outermost first), then its own local identity for the scope it is in
  (the `identify` of the innermost `scope` block for it, else a top-level one). Containers whose type defines no scope are skipped,
  and an object with no container is in the root scope. It is set when the object is constructed, and again when the object is put in a composite property
  of another object (and passed down to the objects it contains), so it follows the object if it is moved.

A type with a `globally-identify T by e` line (see the references DSL) has the value of `e` (a non-empty `List<String>`) as its identity instead.
The deduced path stays its scope path (`semanticScopePath`, where it is found by name). `e` is evaluated when the object is constructed
and when it is contained, so it may use the containment; until it has a value the object keeps the deduced identity.

At the end of the transform the identities are set again from the targets. Errors are then reported for two objects of conforming types with the
same deduced identity, and for a declared identity that is also the identity of another object. A `globally-identify` that gives no value
is not an error: the object keeps its deduced identity, or has none.
A reference to a created object always follows that object's current identity: its text is the identifier its property is resolved by (I5),
the declared global identity for a property that `refers-to T` where `T` has a `globally-identify` (found through the identity index), otherwise the object's absolute scope path (where it is found by name),
with the `global-prefix` first when the references definition declares one.
No global `identify` lines are needed for nested objects: with `identify Schema by name` and `scope Schema { identify Table by name }`,
a Table `Cls1` in Schema `pkg1` has the identity `[pkg1, Cls1]` (see `test_CreatedObjectIdentity` and the umlRdbms suite).

### Updating existing targets

Objects given in `domains` for the target domain are the existing target model. Enforce then updates it instead of always building new objects:
for each binding of a relation it first looks for the existing object that corresponds to its target template, its *partner*, and builds an object
only when there is none. Running a transform again on its own result changes nothing when every relation finds its partners again.
`result.targets` is the whole updated model: the given target objects in their order, then the new top-level objects.

The partner of an object template is found by, in this order:

* its identity from the references definition of the target domain (`identify`, with scopes, or `globally-identify`), computed from the
  template's constructor arguments as if the object were already at its place (its place: the property of the object that contains it;
  for the target of a `where` call, the property the calling rule's template sets to it; the object a template gives through an association end
  whose opposite end is composite, e.g. `owner == o`; otherwise the root scope).
  Two identities are the same when they have the same scope names from the same unnamed scope owner (or the root), and the same name in that scope;
* if its type has no such identity, its `idn` properties (see [Equality](expressions.md#equality)): an owned object is looked for in the property
  being set, a top-level one in the whole model;
* then, for the target object of a relation, the relation's `pivot` variables: the object of the template's type whose properties set to pivot variables
  have their values; of several such objects, the one that already matches the whole template is the partner, and nothing changes;
* otherwise, in a single-valued property the object already there; in a collection an element that already matches the whole template, as check matches it (otherwise a new element is added);
  of several such elements for the target of a rule, one for which the rule's `where` calls already hold, else the first.

A binding applied as `top` (also an extending rule chosen in place of a `top` rule) never waits for another binding to place its object: its place is
the owner its own template gives through an association end, otherwise none. Its partner is chosen among the objects given in the target domain, as
that list and those objects were before the run (if the template gives the owner, only those in it):

* one that already matches the whole template, wherever it is contained; nothing is changed. If several do, one for which the rule's `where` calls
  already hold is taken, else the first of the list;
* otherwise one whose identity the new object would have if it were at *that object's own place* (so a given Table inside its Schema is found by a
  `top` rule that does not say which Schema); then by `idn` properties and pivots as above. Several such objects at different places are an error (M2M-133);
* otherwise, if the template gives the owner, an object with the identity in that owner, also if it was not given (it is then part of the result);
* otherwise a new object is built.

An object built in this run is a candidate only for a `top` binding with the same own place, and only if its type has an identity, `idn` properties
or the relation has pivots: two `top` bindings whose type has none build one object each.

A mapping whose target is written as an object construction, `domain d t: Disc := Disc(label := n) { size := r }`, finds its partner by the same rules,
with the constructor arguments in place of the template's; the partner gets the `:=` values. Any other target expression of a mapping builds a new value.

A partner's properties are set to the values the template gives them; one that already has the value is not changed.
A template whose collection keeps the existing elements (`[ ... x ... ]`) adds an element to the existing collection only if none matches.
These are errors for the binding, and nothing more is applied for it:

* more than one partner (M2M-113; for pivots: none or more than one of the matching objects already matches the whole template),
  or the object with the identity is in another place (M2M-114): enforce does not move objects or add a second one;
* the identity cannot be computed (M2M-115), or an object with the identity or `idn` values does not fit the template and the deletion switch is
  off (M2M-116); with the switch on it is replaced, see below;
* a partner differs in a `val` property (M2M-117): the object is left unchanged;
* a template gives a `val` that has an initialiser (`val kind: String = 'disc'` in the types DSL) another value than the object holds (M2M-117),
  also on an object the binding builds: see below;
* two bindings want different values for one property of the same object (M2M-118);
* two objects equal by their `idn` properties, or the same object twice, are built into one `Set` (M2M-120).

A template may give a `val` that has an initialiser, on every side, but enforce never sets it: such a property is only compared. An object that
enforce builds keeps its initialiser's value; where the template's value is known before the build and differs, nothing is built. An object the
initialiser put there is a partner like one that was there before the run: a nested template updates its `var` properties
(`mark == Mark { size == r }`), and an element of an initialised collection is reused as an existing element would be. What needs another value of the
property itself (another object, or an element added or removed) is the error. Where the identity of the object to enforce reads an initialised
`val`, the template's value is used to find the partner, else the initialiser's. A variable that stands alone as such a template's value is not
bound from the initialiser's value: in the direction towards that domain, it must be given by another domain (M2M-015).

At the end, enforce matches the target template of every binding it applied again on the final model. A binding whose target another binding changed
so that it no longer matches is an error naming both bindings (M2M-121), e.g. a rule that adds an element to a list another rule's template describes
exactly. Adding with a template that keeps the existing elements (`[ ... x ... ]`) does not change what such templates match.

With the deletion switch on, an object found by identity whose type is not the template's type or a subtype of it is *replaced*: the template's
object is built at once and stands at the old object's place (in a `List` or `OrderedSet` at its position); from then on the old object is not
there for identities, partner searches, duplicates and matching, and no name finds it. After all bindings, the old object is deleted as an object
with no source is (with what it contains, its links with no written name unlinked), if no other binding relates to it and no kept object refers to
it or to anything in it. Otherwise the binding gets an error (M2M-141), nothing is deleted, and the old object stands at its place as before. The
same happens when nothing is deleted because the run has an error, or because the end re-check undoes the deletions: the new object, with what
it holds, is not in the result, and what referred to it lets go (a name is unresolved again, a link or collection entry is removed). An
old object held by its owner in a `val` or non-nullable single-valued property, or linked at an association end that unlinking would change, or
standing in a property whose type does not admit the new object, is not replaced: the binding gets an error at once (M2M-140).

While an object is replaced, neither it nor anything in it is found by a partner search, a lookup or the resolution of names at the end of the
run (see [Unmatched targets and the deletion switch](#unmatched-targets-and-the-deletion-switch)), and a write that would put it, or anything
in it, in another owned place is an error (EXP-162), also for an object at the top level: it is given back if the replacement is undone.
A replacement that is undone is undone completely, the last one first: the old object takes its place again; an object that was at the top
level, or that the run did not build, and was put in the new object stays in the result where it was; and a link of the old object that the new
one took (e.g. the new object's template sets `owner == p` where `p` holds one car) is given back, a written name with its text. What cannot be
given back, because its place has since been given to another object, is named in an error (M2M-143). After the undo the names are resolved
again; an error of a name that made the run fail stays, as the reason for the undo, even if the name is resolved now.

Two bindings that give the same identity get one object. What happens to existing objects that are the partner of no binding is
decided by the deletion switch, see [Unmatched targets and the deletion switch](#unmatched-targets-and-the-deletion-switch).

```agl
top relation CircleToDisc {
  domain s c: Circle { name == n  radius == Radius { number == r } }
  domain d t: Disc { label == n  size == r }      // with 'identify Disc by label', or 'label' an 'idn' property, or 'pivot n: String'
}
```

Run on `circle c r 5` this builds `Disc(label := 'c') { size := '5' }`. Run again on `circle c r 7`, with that result given as the target domain's objects,
it sets `size` of the same Disc to `'7'`.

### Unmatched targets and the deletion switch

`Agl.transform`, `Agl.transformDomain` and `Agl.checkDomain` (and their suspending forms) take `deleteUnmatched` (default `false`).
Give the same value to check and enforce: enforce with no error then gives a model that check with that value accepts.

* **Off** (default): existing target objects that no source relates to are kept, with a warning (M2M-119), at the top level and in the collections
  that `relate all` / `map all` calls fill. Check is one-directional: each related source element needs *a* partner; several source elements
  may share one (unless a `unique` domain forbids it, see [Unique domains](#unique-domains)), and further target elements are allowed.
* **On**: target objects that match a rule's target template and have no source are deleted, at the top level and in related collections,
  and check is two-directional: such an object makes check fail (it is listed in `result.unmatched`). Objects outside every template are never touched.

In a related collection the source elements are paired with target elements: each related source element with one, in source order for a `List` or
`OrderedSet` (the partners are a subsequence, other elements may be anywhere between them). A partner that is a value (a primitive, an enum, a
`value` object, a tuple or a collection of values) in a `List` or `Bag` is never shared: each source element gets a place of its own, so
`map all` of `[1, 1, 2]` into an empty `List<Integer>` gives `[1, 1, 2]`. When enforce writes a `List` of an existing object, the old list is cut
into blocks, a front block of the elements before the first partner and one block for each partner with the elements after it, and the front block,
then the blocks in source order are written, each new partner as a block of its own; so an element no source relates to keeps its neighbour.
Source elements that share a partner object (without `unique`) share its place when they are next to each other in source order (source `[A, C, B]`,
A and C sharing `p`: `[p, q]`); with another partner between them, a `ref` List holds it a second time (`[p, q, p]`), and an owned List or an
`OrderedSet`, which cannot, gives an error (M2M-135).

With the switch on, an element or object with no source is not deleted (and gets a warning) when

* it contains an object that is related (M2M-128), e.g. a schema that no package relates to but that holds a table which is related;
* an object that is kept refers to it (M2M-129), so that no reference is left dangling;
* a kept object holds it in a `val` property, or in a single-valued property that is not nullable (M2M-130);
* a kept object is linked to it at an association end that cannot be changed: a `val` end, an end that the kept object's key reads, or a
  single-valued end that is not nullable (M2M-139).

An association link with no written name (an entry of an `owned` end, or of an end set by a write rather than by a name in the text) does not keep
an object with no source: deleting the object unlinks it on both sides, so the kept object no longer navigates to it. A name written on the kept
object (a reference parsed from its text) keeps the object, as any reference does (M2M-129).

At the end of a run the names in the target that are not resolved yet, those the run wrote (`&p == 'a'`, `&p := 'a'`) and older ones, are
resolved with the target's references definition, in the target alone (the given model with what the run built); a name already resolved is not
looked up again. This comes before deletion and the end re-check, so a name that the run wrote on a kept object keeps the object it finds. A name
that finds nothing is an error and stays unresolved, so nothing is deleted. Without a references definition for the target, names stay as written.

An element of a related `ref` collection that no source relates to is removed from the collection (the object itself is deleted only if it has no
source at its own place); in a collection that cannot be changed (a `val` or `idn` property, or a property of a `value` type) it stays (M2M-131).
Nothing is deleted when the run has an error.

## Checking relations

The `top` rules of a transform can also be used to check (as QVT `checkonly`) that existing objects of every domain are
consistent with each other, without creating or changing anything:

```kotlin
val m2mDomain = Agl.m2mTransformDomain(M2mTransformString(transform), typeDomains).asm!!
val result = Agl.checkDomain(
    m2mDomain,
    accessorMutators = mapOf(shapes.name to ogS, drawing.name to ogD),
    domains = mapOf(DomainReference("s") to circles, DomainReference("d") to discs),   // the objects of every domain
    directions = null                                                                    // null: every domain in turn
)
result.holds       // every top rule holds in every direction checked
result.ruleCheck   // for each top rule and direction: held, notHeld (each with a reason), notApplicable
```

* A relation holds in direction `d` if every binding of the other domains has a matching binding in the objects of `d`:
  an object that matches the template of `d` (with the same values for shared variables and pivots) and for which every `where` call holds.
  This is so for a `top` relation and for a relation called from `where`: every binding of the values given must hold, not just one.
* Rules are chosen as enforcing chooses them: where a rule extends the rule that is checked or called, and applies to a binding, that rule is
  checked for it (see [Extending rules](#extending-rules)), and its outcome is reported for the `top` rule.
* A binding whose `when` does not hold is not applicable (not a failure).
* The `when` is a condition on the other domains (the source side), so it is evaluated before the checked domain is matched.
  Each variable it uses must get its value from them: a rule parameter, another domain's variable, a variable their templates bind
  (`p == v`, `v:T { }`, `v:...`), or an argument of a `when` call that is only that variable. If not, the relation
  cannot be checked in that direction (see [A `when` that cannot be checked in a direction](#a-when-that-cannot-be-checked-in-a-direction)).
* A `where` call of a relation is checked with the values given. If its `when` does not hold for the values of its source domains
  (every domain but the checked one), the call holds trivially (as QVT; enforcing would create nothing). A `where` call of a mapping is checked like a relation:
  the arguments must match the mapping's source templates, its `when` and `where` must hold, and the object given for its target
  must match its target expression (for a constructor expression, the type, each constructor argument and each property it sets;
  else the value). If the target argument is a variable with no value, the objects given for that domain are tried.
* The reason for a binding that does not hold: if the relation has pivots and an object of the checked domain has the same pivot values,
  `partner found by pivot n = 'c' but property size differs: '3' vs '4'` (or the `where` that does not hold);
  otherwise `no object in domain 'd' matches: <template>` or the `where` that does not hold.
* `related R` / `mapped R` (and `related all` / `mapped all`) in a `when` are checked, never applied.
* Check looks for one choice of partners for the whole transform: if the first fitting object for each binding does not give a result that holds
  (e.g. with a `unique` domain, circle `a` takes the disc that circle `b` needs, while another disc would do for `a`), the next choices are tried, in
  order, until one holds. The reasons reported are those of the first choice. Check stops after 1000 choices for one direction (the parameter
  `maxCheckChoices` of check and enforce changes that), with a warning (M2M-136); the result may then be wrong.
* Enforce, on a target that already has objects, takes the choice that check finds: a binding applied as `top` that has several fitting objects
  takes the one of the first choice for which check holds (or, if there is none, of the first that holds except for unmatched targets). So in the
  example above enforce gives `a` the other disc instead of reporting M2M-132 for `b`. An abstract `top` rule is checked through the rules that
  extend it.
* A `top mapping` is checked only towards its own target domain. A `top table` is checked in every direction:
  each combination of the other domains' objects that a row has must have an object equal to the row's value in the checked domain
  (a combination that no row has is not a binding). A `where` call of a table holds if the first row that has the source values
  (the row enforcing uses) also has the value given for the checked domain.
* `relate all` / `map all` take the elements of the source arguments (all but the checked domain's) element by element, skip those for which
  the rule's `when` does not hold and those its source templates do not match (with warning M2M-109, as enforcing does,
  see [Calls whose source does not match](#calls-whose-source-does-not-match)), and hold if the remaining elements are as many as those of the checked domain's argument
  and are related according to its collection type: `List` and `OrderedSet` in order; `Set`, `Bag` and `Collection` one to one in any order.
  Which elements are skipped depends on the direction: the `when` only sees the source side. `related all` / `mapped all` in a `when` skip nothing.

`Agl.checkDomainSuspend` does the same with the suspending functions of the accessors.

### A `when` that cannot be checked in a direction

```
top relation R {
  domain s a: A { name == n }
  domain d b: B { label == n + '!' }
  when { n.hasInfix('x') }
}
```

Checked towards `d`, `n` comes from the template of `s` and the `when` is evaluated. Checked towards `s`, `n` could only be found by
inverting `n + '!'`, so the `when` has no value for it. The check then reports one ERROR for the relation and that direction
(`Relation 'R' cannot be checked towards domain 's': its 'when' uses 'n', which has no value before domain 's' is matched.`)
and skips the relation there; for a `where` call of such a relation, the call does not hold. The same happens if the `when` uses the
variable of the checked domain itself (e.g. `a.name.hasInfix('x')` towards `s`).
To check such a relation in one direction only, ask for that direction (`directions` of `Agl.checkDomain`, or `direction d` in a
[transform test](m2m-transform-test.md)). A condition on the checked domain belongs in its template.

## Mapping and relation

A `mapping` goes one way: it creates the target with `:=`.
A `relation` has a template on every side and works in either direction; the target is chosen when you run it.

```
top relation CircleDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc { label == n }
}
```

With target `d` it creates a `Disc` for each `Circle`; with target `s` (and the discs as input) it creates a `Circle` for each `Disc`.

When a relation creates an object from a template, the names in the template may be properties or constructor parameters of its type;
a constructor parameter the template does not give takes its default value from the types definition (`= expression`), if it has one.

A mapping is skipped when the transform runs in a direction it does not map (towards another domain than its `:=` one),
whether it is called from `where` or is a candidate to replace a rule it extends; only the execution trace says so.

### Directions a relation cannot be enforced towards

A relation is written for every direction, but a transform can only go towards a domain if each value it needs comes from the source domains:
from a rule parameter, a source domain's variable, or a source template that binds it (`p == v`, `v:T { }`, `v:...`); for the target, also from a `when` call.
A property expression in a source template (`p == e`) is compared once the sources are matched, so it may use any of those variables.
A value that could only be found by inverting an expression cannot be enforced:

```
relation M {
  domain c p: Product { partNumber == id  mass == mt }
  domain d u: Unit { UNIT_ID == id  MASS_KG == mt.removeSuffix(' kg').toReal() }
}
```

Towards `d` this creates a `Unit`. Towards `c` it would need `mt` from `MASS_KG`, which means inverting the expression, so a transform towards `c`
reports an ERROR (`Relation 'M' cannot be enforced towards domain 'c': 'mt' would have to be found by inverting the expression ...`)
and skips the relation, whether it is a top rule or called from `where`. Such a relation can still be checked in every direction (see [Checking relations](#checking-relations)), unless its `when` needs such a value (see [A `when` that cannot be checked in a direction](#a-when-that-cannot-be-checked-in-a-direction)).
A rule meant to go one way only is written as a mapping.

The semantic analyser can report these directions before running anything: with the option
`M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS` set to `true` (`semanticAnalysis { option(M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS, true) }`)
it gives a WARNING for each relation and each domain it cannot be enforced towards. The option is off by default, because a relation used only for checking is fine.

## when

A `when` condition must hold, or the rule is not applied (that is not an issue; the execution trace says so):

```
top mapping CircleToDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := n }
  when { n == 'c' }
}
```

Result: only `:Disc { label = 'c' }`.

A `when` can also ask whether another rule holds: `related R { ... }` for a relation, `mapped R { ... }` for a mapping.
It holds if `R` applies to the given source values (its source templates match and its own `when` holds) and the target model
has an object that matches `R`'s target template (for a mapping, its target expression). Every call, in a `when` and in a `where`,
gives every domain of the called rule (M2M-058). Give a value for each source domain and a variable for the target domain; the variable
is bound to the object found. Write `$something` for the target domain to ask only whether some object of the target model matches,
binding nothing; `$something` may stand only there, as the value of a domain in a call (M2M-060). A variable that the call binds and
that is used nowhere else gives a warning, as it may be a typo (M2M-059). `related all` / `mapped all` ask it for every element of a collection.
A call only asks: it never applies `R`.

```
top relation CircleDisc {
  domain s c:Circle { name == n }
  domain d disc:Disc { label == n }
}
top mapping CircleToLabel {
  domain s c:Circle { name == n }
  domain d l:String := 'disc ' + x.label
  when { related CircleDisc { s := c  d := x } }
}
```

Result: the discs `c` and `d`, and `'disc c'`, `'disc d'`.

### Boolean when

A `related` / `mapped` call is a Boolean expression, so `and`, `or`, `not` and parentheses combine calls and other conditions in one `when`:

```
top relation CircleDiscSize {
  domain s c:Circle { size == z }
  domain d disc:Disc { size == z }
  when { related CircleDisc { s := c  d := disc } and z != '0' }
}
```

The operands are evaluated left to right and evaluation stops as soon as the result is known.
A call binds the variable given for its target domain only where it stands alone or is joined to the rest only by `and`.
Under `not` or `or` it binds nothing: there a variable given only to the call matches any value, and using it anywhere else is an error (M2M-012).
If evaluating a part gives an error, the whole `when` does not hold; `not` does not turn an error into true.

A call may stand only as an operand of `and`, `or`, `not` or parentheses in a `when`. Under `==`, `xor`, `?:`, in a lambda,
as an argument of another call, or anywhere outside a `when` it is an error (M2M-054).

A rule depends on the rules called in its `when`, and also on the rules that extend those, because choosing an extending rule
means the base rule does not apply. It also depends on the rules called in the `when`s that its `where` calls reach, except
calls about a rule on the way down (see [Waiting](#waiting)). If such dependencies form a cycle that goes through `not` (or through the choice of an extending rule),
the semantic analysis gives a warning (M2M-055). The transform is still allowed, because for most values the answers are clear.
Only bindings that really wait on each other through `not` get an error when the transform runs or checks, and those bindings are not applied.

### Waiting

When a transform enforces, the answer to a call may not be known yet: `R` applies to the source values, its target object
does not exist yet, but a rule that has not run yet could still build it. Then the binding that asks waits, and is tried again
after the other rules have run, so the order of the `top` rules does not change the result. A `top` binding waits together with
everything its `where` calls reach, as one unit, and builds nothing until every `when` it would meet has an answer.
A call in such a `when` about a binding on the way down to it (the `top` binding, or a rule that called it from `where`) is answered
at once, because that binding has already built its target. A call about another binding of the same unit (one built beside it
or later) is an error (M2M-111), because the answer would depend on the order inside the unit.

A call is also not answered "true" while a rule that has not run yet could still *break* the partner it found (set a property the called rule's
target template reads, or add to a list it describes exactly), and not "false" while such a rule could still change an object so that it becomes a
partner. An expression in a `when` that reads a target object (`when { related S { s := c  d := x } and x.size == 1 }`) waits in the same way while
a rule that has not run yet could still set a property it reads. These are judged by type and property name; the rule that asks is not counted, and
what it changes later is reported by the re-check at the end.

A call that binds a partner (`when { related S { s := c  d := x } }`) gives one binding for each partner: the rule is applied once for each `x`
found, also for a partner that appears after the call was first answered.

If the bindings left wait only for each other, a call that waits does not hold, unless it stands under `not`:
then it is an error (M2M-110), and that binding is not applied. An expression that waits is then judged on the present values: false stays false,
and true is an error (M2M-134), since one of the waiting rules could still change it. At the end of an enforce, every `when` that contained a call is evaluated
again on the final models; if its answer, or a value it bound, has changed, that is an error (M2M-112).

When the semantic analysis sees that a `when` reached through `where` may ask about another binding of its own unit,
it gives a warning (M2M-056).

A lookup property (a `drv` property defined by `lookup(..)` in the types) that a target template reads searches the target, which the run is still
building. Only the property whose value reads it waits: in `Link { name == a  toLabel == (DiscKey(context := 'x', name := b) {}).disc.label }`
the `Link` is built at once, and `toLabel` is set once no rule that has not run yet could still build or change a `Disc` (judged by type). Until
then `toLabel` is not yet known: a `when` of another binding that reads it waits for it, and another binding that gives it a value has that value
set with it (different values are an error, M2M-118). A constructor value of the rule's own target object that reads such a lookup makes the whole
binding wait, as a `when` does. If the values wait for each other, e.g. the `Disc` is built by a rule whose `when` reads `toLabel`, that is an
error (M2M-142): copy the value (`type == t`) instead of reading the lookup in the template.
The same holds for a mapping: in `domain d l: Link := Link(name := a) { toLabel := (DiscKey(context := 'x', name := b) {}).disc.label }`
the `Link` is built at once and `toLabel` waits.

## table

A `table` is a rule given as a list of values, one column per domain. Call it from `where`:

```
top mapping CircleToDisc {
  domain s c:Circle { name == n  radius == Radius { number == r } }
  domain d disc:Disc := Disc() { label := n  size := sz }
  where { map SizeName { s := r  d := sz } }
}
table SizeName {
  domain s :String   domain d :String
  values '5'    to   'small'
  values '50'   to   'big'
}
```

Result: `:Disc { label = 'c'  size = 'small' }` and `:Disc { label = 'd'  size = 'big' }`.
A `table` can be `top`, and is used like a relation, in both directions.
A row matches when the value of every source domain equals its column, compared with `==` (see [Equality](expressions.md#equality));
an object that a column builds (`Radius(number := 5) { }`) is read as a template: the value must have its type and the properties it gives.
The first row (in the order written) that matches the source values is used, when enforcing and when checking. A row whose literal values for
all domains but one are those of an earlier row is never used towards that domain: that is a warning (M2M-051).
A `table` has no `when` or `where` (that is an error).

### Unique domains

A domain of a rule can be marked `unique`, written before `domain`: `unique domain s c: Class { name == n }`. As in UML, where the marker is
at the "1" end, each object of the other domain relates by the rule to only one object of the marked domain: with `unique` on the class
domain a class may relate to several tables, but no table relates to two classes. Without the marker several source objects may share one
partner (two classes with one name give one table).
Check and enforce test it on the pairs they choose, for all the top bindings and calls of the rule together (a pair also counts for the rules the
rule extends), independent of the deletion switch: a pair against it makes check fail, and in enforce it is an error for the second binding,
which is not applied (M2M-132). The marker works the same on a source domain of a mapping; on a mapping's target domain it is an error
(M2M-137), because each binding of a mapping builds or finds its own target object. A rule that extends another inherits its markers: dropping one
on a domain is an error (M2M-138), adding one is allowed (it only narrows the extending rule). On a domain of a `value` type, "only one" is
counted by `==`: two equal values are one object of the marked domain. With more than two domains, `unique` on a domain `d` is read per pair: for
every other domain, each of its objects relates by the rule to only one object of `d`. With `unique` on the target side, a call for a `ref` property takes the
partner of the rule's `top` application, or of a call with a `cmp` place, for the same source object, even if the property held another fitting
object before the run; it keeps that earlier object only if there is no such application.

## Calling rules

`where { ... }` calls other rules after the templates have matched:

* `map Rule { s := x  d := y }` calls a mapping (or table), `relate Rule { ... }` calls a relation.
* `map all Rule { s := xs  d := ys }` calls it for every element of the collection `xs`, and `ys` is the list of results.
* A call gives every domain of the called rule (M2M-058). A variable that nothing else binds, given for a domain, is bound by the call
  (for `relate all` / `map all` to the list of partners, one for each related source element, in source order); `$something` asks only that
  partners exist and binds nothing: `relate all ClassToTable { uml := cs  rdbms := $something }`, where the called rule says where each table belongs.
  A domain found this way cannot be a source domain in the direction the rule is used: towards such a direction a relation cannot be checked or
  enforced (M2M-108, M2M-015), and in a mapping it is an error (M2M-061).
* An object that a called rule builds and that, after the transform has run, no object of the target model contains (through a `cmp`
  property) is a top-level object of the target model: it is listed in `result.targets` after the others, with a warning (M2M-123).
* The `when` of a called rule is a precondition on its source values (as QVT): for an element whose `when` does not hold nothing is
  created and the call does not fail, so `relate all` / `map all` relate only the elements whose `when` holds (and `ys` has only their results).
* A rule can have parameters, `mapping R(prefix:String) { ... }`, passed as `map R(prefix := 'disc-') { ... }`.
  The parameters have their values when the templates are matched, so `domain s c:Circle { name == prefix }` matches only a `Circle` with that name.
  (`$nothing` in a template is a value too: `label == $nothing` matches only an object without a label.)
  The parameters of a top rule get their values from the rule arguments given to the transform (`Agl.transform(..., ruleArguments = mapOf("prefix" to ...))`).

```
top mapping UnitToDrawing {
  domain s u:Unit { itemList == items }
  domain d dr:Drawing := Drawing() { discs := ds }
  where { map all CircleToDisc(prefix := 'disc-') { s := items  d := ds } }
}
mapping CircleToDisc(prefix:String) {
  domain s c:Circle { name == n }
  domain d disc:Disc := Disc() { label := prefix + n }
}
```

Result: one `Drawing` with the discs `disc-c` and `disc-d`. Items that are not a `Circle` are skipped.

The target and the `where` calls are done in the order their variables need, in a mapping as in a relation. A `where` call runs before a target expression that uses the variable it binds (`domain d l:String := x  where { map Up { s := n  d := x } }`), and after the target is created when it uses the target (`map Up { s := disc.label  d := x }`). The `{ ... }` properties of a constructor are set once the variables they use are bound. If the target and a `where` call each need a variable the other binds, that is an error.

A rule is applied at most once for the same variable binding and the same place: the place is the `cmp` property of the caller's object that
the call's target is put into, if there is one (`p == y`, or an element of a collection template, `disc == [ y ]`; in a mapping, a property that its
target construction sets, `Drawing(name := n) { main := y }`). A call for a property that is not `cmp` (or with no place) uses the result the rule already has
for those values (the `top` one, or the only one at a place); with several such results it is an error. So a `top` rule that is also called from
`where` for a `ref` property gives no duplicate targets, but a `top` rule that is also called for a `cmp` property builds two objects, one at the
top level and one in that property, with a warning (M2M-125); give the type an identity or an `idn` key if one object is meant.
For a binding applied as `top`, the place is the owner and property its own template gives (`owner == o` through a composite opposite end), or none:
a `top` binding and a call that puts the same source values at that same place are one application, and build one object.
A rule that comes back to the same source values with a target object that its own earlier application built, and would build again, is an
error (M2M-126): otherwise the calls would not end. Give the rule a parameter with a source value that changes, e.g. a depth `n + 1`.

### Calls whose source does not match

A value given to a `where` call that the called rule's source template does not match is skipped, like one for which the rule's `when` does not hold,
when enforcing and when checking, with warning M2M-109 naming it: nothing is made for it and the call does not fail. If its target argument is
the caller's own target variable, that object is still found or built by the caller's template.
For `relate all` / `map all` that is each element the template does not match; a source collection that is `$nothing` has no elements.

### Bounded collection calls

`relate all[min..max] Rule { ... }` and `map all[min..max] Rule { ... }` give the number of elements the call may relate: from `min` to `max`
(`max` may be `*`), counting the elements that are related, not those skipped (see [Calls whose source does not match](#calls-whose-source-does-not-match)). Outside the bounds, enforcing reports an error and checking does not hold.
`relate opt` / `map opt` is short for `all[0..1]`. When `max` is at most 1, a domain's value may be a single value, possibly `$nothing`, instead of a collection:
`$nothing` is no element, and a target variable that holds a single value gets the one result or `$nothing`.

```
relation BoxToCard {
  domain a b:Box { label == l }
  domain b c:Card { entry == es }
  where { relate opt LabelToEntry { a := l  b := es } }
}
```

Bounds that are not valid (`min` below 0, `max` below `min` or below 1) are an error (M2M-050).

## Abstract rules

An `abstract` rule gives only the domain signatures. Rules that extend it (`: Name`) give the templates.
An abstract `top` rule is applied through whichever of its extending rules match:

```
abstract top rule ShapeToLabel {
  domain s sh:Shape
  domain d l:String
}
mapping CircleLabel : ShapeToLabel {
  domain s sh:Circle { name == n }
  domain d l:String := 'circle ' + n
}
mapping SquareLabel : ShapeToLabel {
  domain s sh:Square { name == n }
  domain d l:String := 'square ' + n
}
```

Result: `'circle c'`, `'circle d'`, `'square s'`.

An abstract rule is meant to have one extending rule that matches each source; if more than one matches, see below.

## Extending rules

A rule that extends another rule (`: Name`) replaces it wherever it applies. For each source binding, the most specific extending rule
whose templates match and whose `when` holds is applied instead of the extended rule, and its result also counts as a result of the extended rule
(for `where map Name` and `mapped Name`). The extended rule is applied to every other source. This holds wherever the extended rule is applied:
as a `top` rule, or called from `where` (also `map all`) or `when`. The extending rule does not need to be `top`.
It does not inherit the templates of the rule it extends; it gives its own. (Inheriting the templates may be added later.)

```
top mapping AnyLabel {
  domain s o:Any {}
  domain d l:String := 'other'
}
mapping CircleLabel : AnyLabel {
  domain s c:Circle { name == n }
  domain d l:String := 'circle ' + n
}
```

Result: `'circle c'`, `'other'`, `'circle d'`, `'other'` (the square and the connector are `'other'`), one result per source object.

If more than one extending rule applies to the same source and none of them extends the others, that is an error and none is applied for that source.

Checking chooses the same rule as enforcing. Where an extending rule is chosen, only its templates are matched or applied: if its template for a domain
does not have a property template that the extended rule's template has, that part of the extended rule's template is neither checked nor applied
there, and a warning says so (M2M-052). Extending an abstract rule avoids this.

A fallback that works in both directions is an abstract rule extended by one mapping per direction, with the specific relations extending both mappings
(so they are more specific in either direction):

```
abstract rule BlockToRule { domain ed b: Block  domain m r: Rule }
mapping TextToRule : BlockToRule { domain ed b: Block { text == t }  domain m r: Rule := parseRule(t) }
mapping RuleToText : BlockToRule { domain m r: Rule { }  domain ed b: Block := Block(text := ruleText(r)) { } }
relation Section : TextToRule, RuleToText { domain ed b: SectionBlock { name == n }  domain m r: SectionRule { name == n } }
```

`where { relate all BlockToRule { ed := blocks  m := rules } }` then applies `Section` where it matches and the mapping of the current direction elsewhere.

## Extending transforms

A transform can extend other transforms (`transform T(...) : U`). It has the rules of `U` as well as its own, and both must have the same domains.
A rule marked `override` replaces the inherited rule with the same name, everywhere, also where the inherited rules call it (`where map Name`, `mapped Name`, `: Name`).
A rule with the same name as an inherited one must be marked `override`, and `override` on a rule with no inherited rule of that name is an error.
So a transform can hold only the rules that are changed:

```
transform Labels(s:Shapes, d:Drawing) {
  top mapping ItemLabel {
    domain s o:Any {}
    domain d l:String := 'item ' + k
    where { map Kind { s := o  d := k } }
  }
  mapping Kind {
    domain s o:Any {}
    domain d k:String := 'shape'
  }
}
transform MyLabels(s:Shapes, d:Drawing) : Labels {
  override mapping Kind {
    domain s o:Any {}
    domain d k:String := o.$type.name
  }
}
```

Result of `MyLabels`: `'item Circle'`, `'item Square'`, `'item Circle'`, `'item Connection'`. `Labels` still gives `'item shape'` for every item.

### Extending a library transform

The extended transform does not have to be in the same text. If it is not found in the text, it is looked up in the sentence context,
where a tool can put library transforms (e.g. a set of standard rules that users' transforms extend). A transform is put in the context
as an item of type `net.akehurst.language.m2mTransform.api.M2mTransformRuleSet` (`M2mTransform.transformRuleSetItemTypeName`) under its qualified name:

```kotlin
context.addToScope(null, ruleSet.qualifiedName.parts.map { it.value }, M2mTransform.transformRuleSetItemTypeName, null, ruleSet)
```

`transform T(...) : U` finds `U` by its qualified name, or by its simple name in the namespace of `T` and then in each namespace imported with `import ns`
(first import first). A transform of the text wins over one in the context.

The library is processed once, in its own sentence context, against its own types: for each of its domains a TypesDomain with the name of that
domain's types, holding only the types the library uses (e.g. a common interface type of the source objects, and the target types),
even an empty one for a domain whose types it does not use. The analysed transform is then put, unchanged, in the context of every text that uses it,
and is never changed by them. The user's text has its own TypesDomains (with the same names, usually with more types).
Types are linked by their qualified names: a user type conforms to a library type with the same qualified name, and so to its supertypes.
So a user rule can extend a library rule for more specific user types (`mapping CircleLabel : Label { domain s o:Circle {...} ... }`),
and a library rule accepts user objects and collections whose types conform to the types it was written for.

When the user's text is analysed, each rule it inherits from a library transform (and does not override) is checked against the user's types:
each type it uses must be in the TypesDomain of its domain (same qualified name), each property it uses (in a template or in an expression)
must be a property of that type, and the property's type must conform to the type the library expects. Otherwise it is an error in the user's text, e.g.
`Rule 'ItemToDisc' of transform 'Kinds' (extended by transform 'Mine'): type 'src.Item' in the types domain 'Src' of domain 's' has no property 'kind'.`

To run, give the interpreter only the user's domain: the inherited rules come through `: U`, exactly as if both transforms were in one text
(including `override` and rules extending inherited rules).

## Collection templates

`prop == [ ... ]` matches a collection. The members of the template are separated by `,`.
`...` is a gap: zero or more elements that no member matches. A gap can be anywhere, and takes the place of the `,`.
Each member matches a different element, and each way the members match gives a separate match:

```
top mapping SquarePoint {
  domain s sq:Square { name == n  point == [ ... p:Point { number == x } ... ] }
  domain d l:String := n + ' has x=' + x
}
```

Result: `'s has x=1'` and `'s has x=3'`.

The elements of a `List` (or `OrderedSet`) are matched in order, and other elements are allowed only where a gap is written:

| Template | Matches |
|---|---|
| `[p, q]` | exactly two elements, `p` then `q` |
| `[p ...]` | `p` is the first element |
| `[... p]` | `p` is the last element |
| `[... p ...]` | `p` is any element |
| `[p ... q]` | `p` is the first and `q` the last element |

A `Set` or other collection has no order: the position of a gap does not matter, and without a gap every element must be matched by a member.
In a bag (a collection that can hold the same value twice) each occurrence is a separate element.

A gap can be named, `name:...`: the name is bound to a collection (of the same type) of the elements in the gap,
e.g. `point == [ p:Point { number == x } rest:... ]` binds `rest` to the points after the first.
A template on an unordered collection can name at most one gap, unless the parts are combined with `&` or `|` (below).
A member that is only a variable matches any one element, e.g. `[p, x ...]` is "`p` then at least one more element".
The whole collection can be named too, `point == ps:[ ... ]`.

### Combining parts of a collection

A template can say how the collection is made up of parts. A part is a member template, a segment (a named gap) `name:...`, the remainder `...`,
or a group in `( )`. The parts are combined by:

| Operator | Name | The collection is |
|---|---|---|
| `a, b` | concatenation | the elements of `a`, then those of `b` (only for `List` and `OrderedSet`) |
| `a & b` | partition (interleave) | the elements of `a` and those of `b`; each element is in exactly one part, and on a `List` the order within each part is kept |
| `a \| b` | union | the elements of `a` and those of `b`; each element is in at least one part, an object in both is in the collection once |

`,` binds more tightly than `&`, and `&` more tightly than `|`: `[ a, b & c | d ]` is `[ ((a, b) & c) | d ]`. Use parentheses where it helps the reader.
This follows the notation of RELAX NG compact syntax (`,` sequence, `&` interleave, `|` choice).

A segment that is the target of a `where` call is given by that call: it holds the elements that the called rule's template for that domain matches.
That includes expressions over variables the same template binds (`name == 'p_' + n  value == n`); an expression over a variable that only another domain binds is not used to choose the part. When the called rule is abstract, or other rules extend it, the segment holds the elements that any of the rules the call can apply matches.
A template claims an element together with the rule's `when` where the template binds its variables. A side that only constructs
(`domain t c:C := C(...)`, a mapping's target) claims the objects of the constructed type (or a subtype) whose properties have the
*literal* values the construction gives, in the braces or to constructor parameters that are properties; every other value (from variables,
other expressions, a name given with `&p := 'x'`) is not evaluated and accepts. So `Disc() { label := n }` claims every `Disc`, and
`Column() { kind := 'data' }` every `Column` whose `kind` is `'data'`. A mapping target that is no construction claims the objects of the domain's type.
So two lists related to one are written:

```
top relation PictureSheet {
  domain s p:Picture { circle == cs  square == sq }
  domain d sh:Sheet { disc == [ cd:... & sd:... ] }
  where {
    relate all CircleDisc { s := cs  d := cd }
    relate all SquareDisc { s := sq  d := sd }
  }
}
relation CircleDisc { domain s c:Circle { name == n }  domain d disc:Disc { label == n  size == 1 } }
relation SquareDisc { domain s q:Square { name == n }  domain d disc:Disc { label == n  size == 2 } }
```

* Checking: the discs of size 1 are `cd`, those of size 2 are `sd`, in any mixed order; a disc of another size means the relation does not hold.
  With `[ cd:..., sd:... ]` all discs of size 1 must come first. With `[ cd:... & sd:... & ... ]` other discs are allowed.
* Enforcing towards `d` makes `disc` from the parts left to right: all the discs of `cd`, then those of `sd`.
  `|` keeps an object that is in several parts once.
* Going the other way, the discs are split between `cd` and `sd` by their template, and each call relates its part.

An element that no guided segment accepts goes to the remainder `...`; an element that a guided segment accepts is never in the remainder.
Each segment must be given by at most one `relate all` or `map all` call. A group of `&` or `|` can have at most one part that can hold
the remaining elements. Any two guided segments of one `,` or `&` group, constructing or not, must differ in type or in a literal value:
if one accepts every element the other accepts (decided from types and literals), no split is possible and it is an error (M2M-127);
`Column() { name := n }` accepts every `Column`, so also all that `Column { kind == 'key' }` accepts. Where it cannot be decided that way,
or they can match only some of the same elements, a warning is given (M2M-045), and when an element is matched by both, an error (M2M-107)
([M2M-041 to M2M-047, M2M-107, M2M-127](../issues/m2m-transform.md#collection-templates-with-combined-parts)).

#### Members in `&` and `|`

A member template in an `&` or `|` group takes exactly one element, and every way of choosing it is tried: each that matches is a separate binding.
So `[ x:Item { } & ... ]` on a list with two items gives two bindings, and `[ x & y ]` on two elements gives two. In `&` a member does not take an element
that a guided segment of the group accepts. When two members of one group can match the same element a warning is given (M2M-053):
the bindings may be more than intended, and a long collection gives many. Error M2M-107 is only for elements accepted by two guided segments.

When enforcing builds a `Set` or `OrderedSet`, two members of a `,` or `&` group that are equal (and so would be one element) are an error
(M2M-124), for every kind of value: `tag == [ x & y ]` with `x == y`. Write `|` between members that may be the same element.
For the elements a `relate all` / `map all` call puts into a `Set` it depends on the called rule: if its source domain is marked `unique`
(see [Unique domains](#unique-domains)) two equal elements for different source elements are the same error; otherwise the source elements
share the one element, which the `Set` holds once.

Updating an existing target collection (keeping its elements where they are valid) is not implemented yet: enforcing creates the collection.

### Differences from QVT Relations

* QVT names the collection type in the template (`Set(T) { a, b ++ rest }`); here the kind of collection comes from the property type.
  So a `List` cannot be matched as a set (members in any order); write two templates, or name a gap and use `when`.
  An explicit kind, e.g. `set[...]`, could be added later.
* QVT has one rest variable, after the members (`++ rest`), and on a sequence the members match the head of the sequence.
  Here gaps can be anywhere, and there can be several. QVT has no way to say how the elements of several calls make up one collection
  (`,`, `&`, `|` above).
* QVT's `_` (any element, ignored) is written as a variable that is not used, or as a gap.

## Other parts

* `pivot n:String` (in a relation) declares a variable that is matched in every domain, e.g. the name that links a `Circle` and its `Disc`:

  ```
  top relation CircleDisc {
    pivot n:String
    domain s c:Circle { name == n }
    domain d disc:Disc { label == n }
  }
  ```
* `import-types ns` (first in the transform, after any options) imports the types used in the transform: a simple type name means the type of an imported namespace, else of any namespace of the types domain, and must name one type only ([M2M-048](../issues/m2m-transform.md#m2m-048)); `import ns` (in the namespace) makes the transforms of namespace `ns` usable by simple name in `extends`, from the text or from the sentence context (see [Extending a library transform](#extending-a-library-transform)). Rules are only looked up in the transform itself and in the transforms it extends.
* `#name : value` sets a transform option (the option syntax of all agl DSLs). No options are defined yet.
* Tests of a transform are written in their own language, see [m2m-transform-test](m2m-transform-test.md).
