# M2M transform test issue codes (MTT)

Issues found in an m2m transform test (see [the m2m transform test DSL](../dsl/m2m-transform-test.md)).
The code and hint of each are defined in `M2mTransformTestIssues`
(`agl-processor/src/commonMain/kotlin/m2mTransformTest/processor/M2mTransformTestIssues.kt`). See [Issue codes](README.md).
The examples are test cases of `transform-test ShapesToDrawingTest for ShapesToDrawing { ... }`, for the transform

```
namespace example
transform ShapesToDrawing(s:Shapes, d:Drawing) {
  top relation CircleDisc {
    domain s c:Circle { name == n }
    domain d disc:Disc { label == n }
  }
  relation NameLabel {
    domain s c:Circle { name == n }
    domain d disc:Disc { label == n }
  }
  mapping Kind {
    domain s o:Any {}
    domain d k:String := 'shape'
  }
}
```

and are checked by `test_Doc_M2mTransformTestIssues`. The failures found when a test is run are not issues of the
transform test; they are reported by the test runner.

### MTT-001

**The transform test is analysed with no sentence context, so the transforms it tests are not known (warning).**
Hint: Give a sentence context in the semantic analysis options (e.g. contextFromM2mTransformDomain), or switch semantic analysis off.

A transform test processed on its own:

```
namespace example
transform-test T for ShapesToDrawing { }
```

The transforms under test are found in the sentence context, e.g. `contextFromM2mTransformDomain(m2m)`. See [Processing transform tests](../dsl/m2m-transform-test.md#processing-transform-tests).

### MTT-002

**The transform that a transform test tests is not found (error).**
Hint: Check the spelling of the transform, or import its namespace.

```
transform-test ShapesToDrawingTest for ShapeToDrawing { }
```

A simple name is looked for in the namespace of the test, then in each imported namespace, in order.

### MTT-003

**A transform test has two test cases of the same name (error).**
Hint: Give each test case a different name.

```
test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' } }
test-case OneCircle { domain s := Circle() { name := 'd' }  domain d := Disc() { label := 'd' } }
```

### MTT-004

**A test case gives a domain more than once (error).**
Hint: Give each domain once.

```
test-case TwoCircles { domain s := Circle() { name := 'c' }  domain s := Circle() { name := 'd' } }
```

### MTT-005

**A test case gives a domain that the transform does not have (error).**
Hint: Use the names of the domains of the transform.

```
test-case OneCircle { domain s := Circle() { name := 'c' }  domain x := Disc() { label := 'c' } }
```

### MTT-006

**An 'expect holds R' names no rule of the transform (error).**
Hint: Check the spelling of the relation.

```
test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds CircleDisk }
```

### MTT-007

**An 'expect holds R' names a rule that is not a relation (error).**
Hint: Name a top relation of the transform.

```
test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds Kind }
```

`Kind` is a mapping; only relations are checked by `expect holds`.

### MTT-008

**An 'expect holds R' names a relation that is not a top relation (error).**
Hint: Name a top relation, or make the relation 'top'.

```
test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds NameLabel }
```

`NameLabel` is not `top`; `expect holds` checks top relations only.

### MTT-009

**The direction of an expectation is not a domain of the transform (error).**
Hint: Use the name of a domain of the transform.

```
test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds direction x }
```

### MTT-010

**The target of an 'expect target' is not a domain of the transform (error).**
Hint: Use the name of a domain of the transform.

```
test-case ToDisc { domain s := Circle() { name := 'c' }  expect target x := Disc() { label := 'c' } }
```

### MTT-011

**A domain is given with 'domain d' and also expected with 'expect target d' (error).**
Hint: Remove it from the given domains, or from the expected targets.

```
test-case ToDisc { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect target d := Disc() { label := 'c' } }
```

A target is created by the transform, so it is not given.

### MTT-012

**A target is expected more than once (error).**
Hint: Expect each target once.

```
test-case ToDisc { domain s := Circle() { name := 'c' }  expect target d := Disc() { label := 'c' }  expect target d := Disc() { label := 'c' } }
```

### MTT-013

**A test case combines 'expect target' with 'expect holds' or 'expect not holds' (error).**
Hint: Write them in separate test cases.

```
test-case ToDisc { domain s := Circle() { name := 'c' }  expect target d := Disc() { label := 'c' }  expect holds }
```

`expect target` runs the transform; `expect holds` checks given objects.

### MTT-014

**A test case gives fewer than two domains, and no 'expect target' (error).**
Hint: Give at least two domains, or one domain and an 'expect target'.

```
test-case OneCircle { domain s := Circle() { name := 'c' } }
```

A relation relates at least two domains.

### MTT-015

**A namespace has two transform tests of the same name (error).**
Hint: Rename one of them, or merge them.

```
namespace example
transform-test T for ShapesToDrawing { }
transform-test T for ShapesToDrawing { }
```

The first transform test is kept.

### MTT-016

**A simple type name in a test object is the name of types in more than one namespace (error).**
Hint: Write the qualified name of the type, or name only one of its namespaces with 'import-types' in the transform.

A type name in a test object means what it would mean in the transform under test (see [M2M-048](m2m-transform.md#m2m-048)):
the type of a namespace named with `import-types` in the transform, else of any namespace of the domain's types domain.
If `Drawing` had a second namespace `sketch` that also has a type `Disc`:

```
test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' } }
```

Write `example.Disc()`, or add `import-types example` to the transform.
