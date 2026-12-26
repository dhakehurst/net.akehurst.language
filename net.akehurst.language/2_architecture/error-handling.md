# Error handling

How agl code reports failures. It applies to every agl module and its public API.

## Principles

| Id | Principle | Follows |
|----|-----------|---------|
| EH1 | There are two kinds of failure. A **bug or illegal state** (a broken precondition, a wrong use of the API, a state the code should never reach) is thrown. An **expected outcome** that a caller must deal with (a parse error, a file that does not exist, an item that cannot be converted) is not thrown: it is returned, as `null`, a result object or issues. | Elizarov |
| EH2 | No checked exceptions. Nothing needs to be declared, so no function has `@Throws` for callers to catch, and Java callers are not forced to catch anything. | Hejlsberg, Kotlin |
| EH3 | Throw the standard exception types, whose meaning callers already know: `IllegalArgumentException` for a bad argument (`require`), `IllegalStateException` for a bad state (`check`, `error`), `UnsupportedOperationException` for an operation not supported (here, on this platform, by this implementation), `NoSuchElementException`, `IndexOutOfBoundsException`. Never throw a bare `RuntimeException`, `Exception` or `Throwable`. | Bloch |
| EH4 | Define a special exception class only when a caller must react to the case differently from other failures **and** needs data from it to do so. It extends the closest standard type (so a caller who does not care can catch that), carries the data as properties, and its message still states all of it. | Bloch, JTA |
| EH5 | Problems found in user input (grammar, sentence, model, datastore item) are **issues**: collected in an `IssueHolder` and returned with the result (e.g. `ProcessResult.issues`, `DataItem.issues`), so that one run reports them all. They are never thrown. | Elizarov |
| EH6 | Where callers may want either form, offer both, as the Kotlin standard library does: `x()` throws, `xOrNull()` returns `null`. | Elizarov, Kotlin std |
| EH7 | Catch only at a boundary: top-level code that reports a bug, or a wrapper that turns a third-party API's exceptions into returned values (EH1) or issues (EH5). Never catch and ignore. Rethrow `CancellationException`. When cleaning up after a failure, rethrow the original failure and add any failure of the cleanup to it with `addSuppressed`. | Elizarov, Gosling, Bloch |
| EH8 | A message says what was being done, with what, and why it failed, so the failure can be understood without a debugger. It never contains a secret (a password, a token, the content of a user's data item). | Bloch |

## Special exception classes

Every special exception class in agl, and why it passes EH4.

| Class | Module | Why it is special |
|-------|--------|-------------------|
| `PartialCommitException` | agl-datastore-api | A composition's commit failed after some of its datastores had committed. The caller must handle it differently from a failed commit (nothing committed): the committed changes cannot be undone, so data may have to be repaired, or the user told what was saved. It names the datastores that committed and those that were rolled back. Two-phase commit managers report the same case with a special type (JTA `HeuristicMixedException`). |
| `KompositeException` | kotlinx-komposite | Registering datatypes from a types string (`DatatypeRegistry.registerFromAglTypesString`) that has errors: the caller needs the issues of that string (property `issues`) to show or fix them. Extends `RuntimeException`, the closest standard type (agreed by David, 23 December 2026). |
| `EvaluationFailedException` (internal) | agl-processor | An evaluation by the expressions interpreter failed (e.g. a failed `as`, strict nullability Q4); its ERROR issue is already reported. The interpreter must react differently from other failures: it goes on to the nearest catch point (a position whose declared type is nullable, where the value becomes `$nothing`), or to the outermost evaluation, which gives `$nothing`. It never leaves the interpreter, so it is not part of the API (chosen by David, 26 December 2026). Extends `RuntimeException`; std-lib code that runs a lambda (e.g. `List.map`) passes it on instead of turning it into an issue. |

## Sources

- Roman Elizarov (Kotlin lead designer), "Kotlin and Exceptions", 2020: exceptions are for logic errors, handled by top-level code; expected failures are returned (null, sealed class); dual-use APIs (`toInt`/`toIntOrNull`). https://elizarov.medium.com/kotlin-and-exceptions-8062f589d07
- Anders Hejlsberg (C# designer), "The Trouble with Checked Exceptions", interview by Bill Venners, 2003: why C# has no checked exceptions. https://www.artima.com/articles/the-trouble-with-checked-exceptions
- Kotlin documentation, Exceptions: Kotlin has no checked exceptions. https://kotlinlang.org/docs/exceptions.html
- Joshua Bloch, *Effective Java*, 3rd edition, chapter 10 (Exceptions): use exceptions only for exceptional conditions; runtime exceptions for programming errors; favour the standard exceptions; include failure-capture information in detail messages; don't ignore exceptions.
- James Gosling (Java designer), "Failure and Exceptions", interview by Bill Venners, 2003: failures must be handled deliberately, not ignored. https://www.artima.com/articles/failure-and-exceptions
- Java Transaction API (JTA), `javax.transaction.HeuristicMixedException`: the special exception for a partly committed two-phase commit.
