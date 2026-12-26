package net.akehurst.datastore.api

import net.akehurst.kotlinx.issues.api.IssueCode

/**
 * One sort of issue that a datastore or a composition raises: its stable [code] and its [hint] (the known remedy, or null).
 * Each code is explained, with an example, in the section of `agl-datastore-api/ISSUES.md` named after it;
 * the hint and that section are written together.
 */
class DatastoreIssueDefinition(code: String, val hint: String?) {
    val code = IssueCode(code)
    override fun toString(): String = code.value
}

/**
 * The issue codes of the datastores (prefix DS) and of the composition (prefix DSC).
 * A number is never reused: a code that is no longer raised is kept in `ISSUES.md` as withdrawn.
 */
object DatastoreIssues {

    // --- all datastores (DS) ---

    /** The read or write input is not of a type that the datastore accepts. */
    val DS_001_INPUT_TYPE = DatastoreIssueDefinition("DS-001", null)

    /** The datastore is read only, and was asked to write. */
    val DS_002_READ_ONLY = DatastoreIssueDefinition("DS-002", null)

    /** The input is not a zip archive. */
    val DS_003_NOT_A_ZIP = DatastoreIssueDefinition("DS-003", null)

    /** A zip archive, or one of its entries, cannot be read; the message is the zip reader's. */
    val DS_004_ZIP_UNREADABLE = DatastoreIssueDefinition("DS-004", null)

    /** A zip archive has more entries than the limit. */
    val DS_005_ZIP_TOO_MANY_ENTRIES = DatastoreIssueDefinition(
        "DS-005",
        "If the archive is trusted, raise 'config.max-entries' in the datastore configuration."
    )

    /** The entries of a zip archive are bigger in total than the limit. */
    val DS_006_ZIP_TOTAL_TOO_LARGE = DatastoreIssueDefinition(
        "DS-006",
        "If the archive is trusted, raise 'config.max-total-size' in the datastore configuration."
    )

    /** A zip entry is bigger than the limit. */
    val DS_007_ZIP_ENTRY_TOO_LARGE = DatastoreIssueDefinition(
        "DS-007",
        "If the archive is trusted, raise 'config.max-entry-size' in the datastore configuration."
    )

    /** A zip entry is compressed more than the limit (a possible zip bomb). */
    val DS_008_ZIP_COMPRESSION_RATIO = DatastoreIssueDefinition(
        "DS-008",
        "If the archive is trusted, raise 'config.max-compression-ratio' in the datastore configuration."
    )

    /** A zip entry is encrypted. */
    val DS_009_ZIP_ENCRYPTED = DatastoreIssueDefinition(
        "DS-009",
        "Decrypt the archive before it is read; encrypted entries are not supported."
    )

    /** A zip entry uses a compression method other than stored or deflated. */
    val DS_010_ZIP_COMPRESSION_METHOD = DatastoreIssueDefinition(
        "DS-010",
        "Repack the archive so that its entries are stored or deflated."
    )

    /** Two text units in one read have the same identity. */
    val DS_011_TEXT_DUPLICATE_UNIT = DatastoreIssueDefinition(
        "DS-011",
        "Give each unit that is read together a different identity, for example by reading each file only once."
    )

    /** A text unit to be written has no asm to format. */
    val DS_012_TEXT_NO_ASM = DatastoreIssueDefinition(
        "DS-012",
        "Write a unit that has been parsed, so that it has an asm."
    )

    /** The database rejected a write; the message is the driver's. */
    val DS_013_JDBC_WRITE_FAILED = DatastoreIssueDefinition("DS-013", null)

    // --- composition (DSC) ---

    /** A connection end cannot be evaluated for an item. */
    val DSC_001_END_NOT_EVALUATED = DatastoreIssueDefinition(
        "DSC-001",
        "Check that the end's expression is valid for the type of the source item and for its values."
    )

    /** A constructor end gives nothing for a parameter that is not nullable. */
    val DSC_002_CONSTRUCTOR_END_NOTHING = DatastoreIssueDefinition(
        "DSC-002",
        "Make the end's expression give a value for every item, or make the constructor parameter nullable."
    )

    /** An association end gives nothing, so the created object cannot be linked. */
    val DSC_003_ASSOCIATION_END_NOTHING = DatastoreIssueDefinition(
        "DSC-003",
        "Make the end's expression give an object for every item."
    )

    /** An item to be written is not linked to a source object by any connection. */
    val DSC_004_WRITE_NOT_LINKED = DatastoreIssueDefinition(
        "DSC-004",
        "Write items that a connection of the composition links to a source object, such as items that the composition read."
    )

    /** After an assignment in a composition write failed, an earlier assignment to the same source object could not be undone. */
    val DSC_005_UNDO_FAILED = DatastoreIssueDefinition(
        "DSC-005",
        "Check the source object: the ends named may still hold the values being written, so correct them or read the source again."
    )
}
