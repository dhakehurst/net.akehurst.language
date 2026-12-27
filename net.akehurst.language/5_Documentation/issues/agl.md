# Agl issue codes (AGL)

Issues of agl itself, that belong to no DSL: loading languages from folders, building and running a processor, and
what the syntax analysis of every DSL has in common. The code and hint of each are defined in `AglIssues`
(`agl-processor/src/commonMain/kotlin/agl/processor/AglIssues.kt`). See [Issue codes](README.md).

The codes are in four groups:

- AGL-001.. are found when languages are loaded from folders (`Agl.registerLanguage`); the folder is then not built;
- AGL-020.. are found by the functions of `Agl` that build or use a processor;
- AGL-030.. are found when a processor runs;
- AGL-040.. are found by the syntax analysis of any DSL definition.

The folder examples show the files of each folder. In them, `shapes.agl-grm` is this grammar:

```agl
namespace example
  grammar Shapes {
    skip leaf WS = "\s+" ;
    unit = shape* ;
    shape = 'circle' NAME ;
    leaf NAME = "[a-z]+" ;
  }
```

The examples are checked by `test_Doc_AglIssues`.

### AGL-001

**A file of a language folder cannot be read (error).**
Hint: Check that the file exists and can be read.

### AGL-002

**A language folder has no grammar file (error).**
Hint: Add a grammar file ('.agl-grm') to the folder.

```
Shapes/
  shapes.agl-typ
```

### AGL-003

**The options file of a language folder gives an option that is not known (error).**
Hint: Check the spelling: the known options are listed in the message.

```
Shapes/
  shapes.agl-grm
  language.agl-opt:   colour: red
```

The options are `identity`, `grammar` and `goal`.

### AGL-004

**An option in the options file has no value (error).**
Hint: Write the value after the ':', e.g. 'grammar: Shapes'.

```
Shapes/
  shapes.agl-grm
  language.agl-opt:   goal:
```

### AGL-005

**An option is given more than once in the options file (error).**
Hint: Keep one line for each option.

```
Shapes/
  shapes.agl-grm
  language.agl-opt:   goal: unit
                      goal: shape
```

### AGL-006

**A grammar of a language folder has the qualified name of a grammar already in the registry (error).**
Hint: Give the grammar another name or namespace.

For example a grammar `net.akehurst.language.Base`, which is the name of a grammar of agl's own DSLs.

### AGL-007

**Two files of the language folders define a grammar with the same qualified name (error).**
Hint: Remove one of them, or give one another name or namespace.

```
A/
  shapes.agl-grm
B/
  shapes.agl-grm
```

### AGL-008

**Two of the files that a language is built from define a definition with the same qualified name (error).**
Hint: Remove one of them, or give one another name or namespace.

For example two types files of one folder that both define `example.Circle`.

### AGL-009

**The language of a folder has the identity of a language already in the registry (error).**
Hint: Give the language another identity with the option 'identity' in the options file.

The identity is the qualified name of the target grammar, unless the option `identity` gives another.

### AGL-010

**The option 'grammar' names a grammar that the folder does not have (error).**
Hint: Use the name or qualified name of a grammar in the folder's grammar files.

```
Shapes/
  shapes.agl-grm
  language.agl-opt:   grammar: Drawing
```

### AGL-011

**The target grammar of a language folder is not known (error).**
Hint: Give the target grammar with the option 'grammar' in the options file.

Without the option `grammar`, the target grammar is the one grammar of the folder that no other grammar of the folder extends or uses. This is reported when there is none, or more than one.

### AGL-012

**The languages of some folders use each other (error).**
Hint: Move what they share into a language that both use, so that none uses itself.

```
A/
  a.agl-grm:   grammar A : B { leaf X = 'x' ; }
B/
  b.agl-grm:   grammar B : A { leaf Y = 'y' ; }
```

### AGL-013

**A language is not built, because a language it uses has errors (error).**
Hint: Fix the errors of the languages named in the message first.

```
Base/
  base.agl-grm:     grammar Base { leaf ID = "[a-z]+" ; list = ID Item ; }
Shapes/
  shapes.agl-grm:   grammar Shapes : Base { unit = ID ; }
```

`Item` is not defined in `Base`, so `Shapes`, which extends it, is not built.

### AGL-014

**No processor can be built for the language of a folder (error).**
Hint: Fix the issues of the definition files reported with it.

The issues reported with it say why.

### AGL-020

**Building a processor from a grammar definition failed with an exception (error).**
Hint: none. The message gives the exception. Please report it, as agl should give an issue that says what is wrong.

### AGL-021

**Formatting is asked for, but the format definition has no format set (error).**
Hint: Add a format set to the format definition.

### AGL-022

**The m2m transform asked for is not in the transform definition (error).**
Hint: Check the spelling, or use the transform's qualified name.

### AGL-023

**The m2m transform text defines no transform (error).**
Hint: Check that the text has a namespace with a transform in it.

### AGL-030

**The asm-transform definition of a processor gives no asm-transform (error).**
Hint: Check that the asm-transform definition has a namespace with a transform in it.

### AGL-031

**Streaming syntax analysis is asked for with a syntax analyser that does not use asm-transform rules (warning).**
Hint: Use the default syntax analyser, built from an asm-transform, or turn streaming off.

The sentence is analysed without streaming.

### AGL-032

**The processor has no syntax analyser (error).**
Hint: Configure a syntax analyser, or an asm-transform from which one is built.

### AGL-033

**The streaming syntax analyser gave no result (information).**
Hint: none.

### AGL-034

**The processor has no semantic analyser, so semantic analysis is skipped (information).**
Hint: none.

### AGL-035

**The syntax analyser gave no ASM, so semantic analysis is skipped (information).**
Hint: none.

### AGL-036

**Semantic analysis is switched off in the options (information).**
Hint: none.

```kotlin
processor.process("circle c", Agl.options { semanticAnalysis { enabled(false) } })
```

### AGL-040

**An option is given again, for the same element, with a different value (error).**
Hint: Give the option once, or with the same value.

The first value is used.

### AGL-041

**The options of an element cannot be combined (error).**
Hint: Give all the options of the element in one place.

### AGL-042

**A namespace defines two definitions with the same name, in a DSL that has no code of its own for this (error).**
Hint: Rename one of them, or remove one.

Each DSL with definitions has its own code for this, e.g. [GRM-025](grammar.md#grm-025); this one is used by the others.
