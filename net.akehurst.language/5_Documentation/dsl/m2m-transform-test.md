# M2M transform test

A transform test gives, for an [m2m-transform](m2m-transform.md), test cases: each test case gives an object for each
domain of the transform. Transform tests are written in their own files, with the extension `.agl-mtt`
(`M2mTransformTest.FILE_EXTENSION`). The values are written with the [expressions](expressions.md) DSL.
The examples are tested in `agl-processor/src/commonTest/kotlin/documentation/test_Doc_M2mTransformTest.kt`.
The errors reported for a transform test, with their codes and remedies, are explained in [M2M transform test issue codes](../issues/m2m-transform-test.md).

```
namespace example.test
  import example
transform-test ShapesToDrawingTest for ShapesToDrawing {
  test-case OneCircle {
    domain s := Circle() { name := 'c' }
    domain d := Disc() { label := 'c' }
  }
}
```

* `transform-test Name for Transform { ... }` names the test and the transform it tests. A qualified name is used as
  it is; a simple name is looked for in the namespace of the test, then in each imported namespace, in order.
* `test-case Name { ... }` gives the domains, then what is expected; `domain s := expression` gives the object of domain `s`;
  if the value is a collection, e.g. `domain s := List(Circle() { name := 'a' }, Circle() { name := 'b' })`, its elements are the objects of `s`.
  Each domain must be a domain of the transform, and is given at most once.
  A test case gives at least two domains, or one domain and an `expect target`.
* What a test case expects (any number of these; none means `expect holds`):
  * `expect holds`: every `top` relation holds, in every direction.
  * `expect not holds`: some `top` relation does not hold in some direction.
  * `expect holds R` / `expect not holds R`: the same, for the `top` relation `R` only.
  * `... direction d` (after any of the above): only in direction `d`, that is with `d` as the domain checked against the others.
  * `expect target d := expression`: transforming the given domains towards domain `d` creates the value of `expression`.
    Domain `d` must not also be given with `domain d`, and a test case cannot combine `expect target` with `expect holds` / `expect not holds`.
* Only the directions that the expectations ask about are checked: `expect holds R direction d` checks direction `d` only, so an
  error that only happens in another direction (e.g. a `when` that cannot be evaluated there) does not fail it.
  An expectation without a direction, or a test case without an expectation, checks every direction.
  An error in a direction fails each expectation that includes that direction, and no other.

```
transform-test ShapesToDrawingTest for ShapesToDrawing {
  test-case WrongLabel {
    domain s := Circle() { name := 'c' }
    domain d := Disc() { label := 'x' }
    expect not holds CircleDisc direction d
  }
  test-case ToDisc {
    domain s := Circle() { name := 'c' }
    expect target d := Disc() { label := 'c' }
  }
}
```
* Names of transform tests in a namespace, and of test cases in a transform test, must be unique.

Completion (with the sentence context below) offers the names of the transform under test: its `top` relations after
`expect holds` / `expect not holds`, and its domains after `domain`, `direction` and `expect target`.

## Processing transform tests

The semantic analysis needs a sentence context that holds the transforms that are tested:

```kotlin
val m2m = Agl.registry.agl.m2mTransform.processor!!.process(transformText).asm!!
val result = Agl.registry.agl.m2mTransformTest.processor!!.process(
    testText,
    Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
)
val test = result.asm!!.allTransformTest.first()
test.transform.resolved   // the transform under test
test.domainParameter      // its domains (a list of name : TypesDomain name)
```

## Running transform tests

```kotlin
val result = M2mTransformTestRunner.run(test, typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing))
result.passed
result.testCase   // for each test case: passed, failures (why it failed), the check result, the transform results
```

* The objects of each `domain` are made by evaluating its expression, with an `objectGraphSimpleAsm` of the domain's types
  (or the accessor given in `accessorMutators`, keyed by the transform's domain name).
* `expect holds` / `expect not holds` (and a test case with no `expect`) check the given domains with the check mode of the
  transform (see [Checking relations](m2m-transform.md#checking-relations)); a failure lists the reason of each binding that does not hold.
* `expect target d := e` transforms the given domains towards `d`: the created targets must equal the value of `e` (a list for
  several targets, in order); a failure lists each property that differs, e.g. `label: expected 'x' but was 'c'`.
