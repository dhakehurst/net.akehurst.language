# AGL Base API

The base interfaces and value types that the other AGL modules share (package `net.akehurst.language.base.api`):
names (`SimpleName`, `QualifiedName`, `Import`), `PublicValueType`, and the `Domain` / `Namespace` / `Definition`
interfaces that every AGL DSL model implements.

`PublicValueType` is implemented by value classes whose wrapped `value` generic code (such as komposite serialisation)
needs to read without reflection.

It is a separate module so that `agl-regex`, which `agl-processor` depends on, can use it.
