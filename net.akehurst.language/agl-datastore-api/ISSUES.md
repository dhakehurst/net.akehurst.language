# Datastore issue codes

Each issue that a datastore or a composition raises with a code is explained here, in the section named after its code
(so the code is also the anchor of the section, e.g. `ISSUES.md#ds-007`).
The code and hint of each are defined in `DatastoreIssues` (`src/commonMain/kotlin/datastore-issues.kt`);
when a hint changes, change its section here too.

- `DS-nnn`: issues of any datastore.
- `DSC-nnn`: issues of a datastore composition.

A number is never reused. A code that is no longer raised stays here, marked withdrawn.
Issues that a datastore copies from agl (parse, semantic analysis, expression evaluation) keep agl's own code, documented by agl.

## Datastores (DS)

### DS-001

**The read or write input is not of a type that the datastore accepts.** No hint.

Each datastore accepts certain input data (see its README), e.g. the text datastore reads a `ParsableUnit` or a `String`,
and the zip datastore reads a `ZipArchive` or a `Binary`. In a composition this usually means that the part before it,
or the connection to it, gives the wrong type. Example: a filesystem datastore asked to write an item whose data is a `String`
rather than a `FileHandle`.

### DS-002

**The datastore is read only and was asked to write.** No hint.

Example: the zip datastore cannot write; a write to it puts this error on each item.

### DS-003

**The input is not a zip archive.** No hint.

The bytes do not start with a zip signature (`PK\u0003\u0004`, or `PK\u0005\u0006` for an empty archive).
Example: a `.reqifz` file that is really plain XML.

### DS-004

**A zip archive, or one of its entries, cannot be read.** No hint.

The message is the zip reader's, e.g. a damaged archive or a truncated entry.

### DS-005

**A zip archive has more entries than the limit.**
Hint: *If the archive is trusted, raise 'config.max-entries' in the datastore configuration.*

The limit guards against archives built to exhaust memory. For a nested archive, the limit is what the archives it is
nested in left. Example: with `config.max-entries` 2, an archive of three entries is not read.

### DS-006

**The entries of a zip archive are bigger in total than the limit.**
Hint: *If the archive is trusted, raise 'config.max-total-size' in the datastore configuration.*

The total of the uncompressed sizes is compared with `config.max-total-size` (default 4 GiB) before anything is read.

### DS-007

**A zip entry is bigger than the limit.**
Hint: *If the archive is trusted, raise 'config.max-entry-size' in the datastore configuration.*

The entry is still listed, but its content is not read. Example: with `config.max-entry-size` 4, an entry of more than 4 bytes
has no content and this error.

### DS-008

**A zip entry is compressed more than the limit.**
Hint: *If the archive is trusted, raise 'config.max-compression-ratio' in the datastore configuration.*

A very high ratio of uncompressed to compressed size is the sign of a zip bomb. The default limit is 200.

### DS-009

**A zip entry is encrypted.**
Hint: *Decrypt the archive before it is read; encrypted entries are not supported.*

### DS-010

**A zip entry uses a compression method other than stored or deflated.**
Hint: *Repack the archive so that its entries are stored or deflated.*

Example: an archive made with a tool set to use bzip2 or LZMA.

### DS-011

**Two text units in one read have the same identity.**
Hint: *Give each unit that is read together a different identity, for example by reading each file only once.*

When references are resolved across units, each unit's identity names its scope. The second unit with the same identity
has its references resolved within itself only. Example: the same file listed twice in one read.

### DS-012

**A text unit to be written has no asm to format.**
Hint: *Write a unit that has been parsed, so that it has an asm.*

### DS-013

**The database rejected a write.** No hint.

The message names the table and row, followed by the JDBC driver's message, e.g. a constraint violation.

## Composition (DSC)

### DSC-001

**A connection end cannot be evaluated for an item.**
Hint: *Check that the end's expression is valid for the type of the source item and for its values.*

The message names the connection, the end and its expression, followed by the reason; the cause, e.g. an exception, is the
issue's data. The item goes to the output without being adapted. Example: an end `broken` whose property getter throws.

### DSC-002

**A constructor end gives nothing for a parameter that is not nullable.**
Hint: *Make the end's expression give a value for every item, or make the constructor parameter nullable.*

Example: an end `text` with the expression `note`, for an item whose `note` is not set; the target object cannot be created.

### DSC-003

**An association end gives nothing, so the created object cannot be linked.**
Hint: *Make the end's expression give an object for every item.*

Example: an end `owner` with the expression `partner`, for an item that has no partner.

### DSC-004

**An item to be written is not linked to a source object by any connection.**
Hint: *Write items that a connection of the composition links to a source object, such as items that the composition read.*

A composition writes an item back through the connections that created it; an item that none of them created cannot be written.

### DSC-005

**After an assignment in a composition write failed, an earlier assignment to the same source object could not be undone.**
Hint: *Check the source object: the ends named may still hold the values being written, so correct them or read the source again.*

A composition write assigns each end of a connection to the source object in turn. When one fails, the ones already made
are undone; this error is raised for each that cannot be, in addition to the error of the failed assignment.
Example: end `a` is assigned, end `b`'s setter throws, and then `a`'s setter throws when given back its old value.
