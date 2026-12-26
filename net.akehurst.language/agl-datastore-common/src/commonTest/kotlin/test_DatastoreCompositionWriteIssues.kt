package net.akehurst.datastore.common

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import net.akehurst.kotlinx.issues.api.IssueKind
import net.akehurst.kotlinx.issues.ram.IssueDefault
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.akehurst.datastore.api.DataItem
import net.akehurst.datastore.api.DatastoreIssues
import net.akehurst.datastore.api.DataItemIdentity
import net.akehurst.datastore.api.Datastore
import net.akehurst.datastore.api.DatastoreComposition
import net.akehurst.datastore.api.DatastoreConfiguration
import net.akehurst.datastore.api.DatastoreIdentity
import net.akehurst.datastore.api.DatastoreProvider
import net.akehurst.datastore.api.DatastoreProviderIdentity
import net.akehurst.datastore.common.DatastoreCompositionBuilderExt.accessConfiguration
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Composition write (README C24): the target item's ends are read through an accessor-mutator front of its own,
 * so a read that fails (agl reports an ERROR and nothing) puts that ERROR on the item written, and nothing is assigned;
 * an assignment that fails (the binding's mutator throws, which agl reports as an ERROR) puts that ERROR on the item written.
 */
class test_DatastoreCompositionWriteIssues {

    /** setting 'text' through its binding fails while 'reject' is true, or once it has been set 'textSetsAllowed' times; setting 'note' fails while 'rejectNote' is true */
    class Source(var text: String, var note: String) {
        var reject = false
        var textSetsAllowed = Int.MAX_VALUE
        var rejectNote = false
    }

    /** reading 'text' fails while 'fail' is true */
    class Target(private val _text: String, val note: String) {
        var fail = false
        val text: String get() = if (fail) error("cannot read text of $_text") else _text
    }

    private class SourceDatastore(identity: DatastoreIdentity, configuration: DatastoreConfiguration) : DatastoreAbstract(identity, configuration) {
        val source = Source("A", "n")
        val written = mutableListOf<DataItem>()
        override suspend fun createTypes(): TypesDomain = typesDomain("Src", true) {
            namespace("src") {
                data("Source", implementation = Source::class) {
                    propertyOfWithBinding<Source, String>(setOf(VAR), "text", "String", accessor = { it.text }, mutator = { s, v ->
                        if (s.reject || s.textSetsAllowed <= 0) error("cannot set text of source")
                        s.textSetsAllowed--
                        s.text = v as String
                    })
                    propertyOfWithBinding<Source, String>(setOf(VAR), "note", "String", accessor = { it.note }, mutator = { s, v -> if (s.rejectNote) error("cannot set note of source") else s.note = v as String })
                }
            }
        }

        override suspend fun doRead(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = flow {
            emit(DataItemDefault(null, DataItemIdentity("a"), accessorMutator().toTypedObject(source, StdLibDefault.AnyType), provenanceFor(null, "a")))
        }

        override suspend fun doWrite(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = input.onEach { written.add(it) }
    }

    private class TargetDatastore(identity: DatastoreIdentity, configuration: DatastoreConfiguration) : DatastoreAbstract(identity, configuration) {
        /** when true, write gives each item an ERROR (as a failed write of this part would) */
        var failWrite = false

        override suspend fun createTypes(): TypesDomain = typesDomain("Tgt", true) {
            namespace("tgt") {
                data("Target", implementation = Target::class) {
                    constructor_ {
                        parameter<Target, String>(setOf(VAL), "text", "String", false, accessor = { it.text })
                        parameter<Target, String>(setOf(VAL), "note", "String", false, accessor = { it.note })
                        execution { args -> Target(args[0] as String, args[1] as String) }
                    }
                }
            }
        }

        override suspend fun doRead(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = input
        override suspend fun doWrite(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = input.map { item ->
            when {
                failWrite -> DataItemDefault(
                    item.parent, item.identity, item.data, item.provenance,
                    net.akehurst.kotlinx.issues.ram.IssueHolder(listOf(IssueDefault(IssueKind.ERROR, CompositionIssueLocation(item.qualifiedIdentity), null, "target write failed")))
                )
                else -> item
            }
        }
    }

    private companion object {
        val PROVIDER_SRC = DatastoreProviderIdentity("test.writeIssues.Source")
        val PROVIDER_TGT = DatastoreProviderIdentity("test.writeIssues.Target")

        fun provider(id: DatastoreProviderIdentity, create: (DatastoreIdentity, DatastoreConfiguration) -> Datastore) = object : DatastoreProvider {
            override val identity = id
            override val schema = datastoreProviderSchema {
                datastore { }
                access { }
            }

            override fun provide(datastoreIdentity: DatastoreIdentity, configuration: DatastoreConfiguration): Datastore = create(datastoreIdentity, configuration)
        }
    }

    private class Fixture {
        var source: SourceDatastore? = null
        var target: TargetDatastore? = null
        val registry = DatastoreProviderRegistryDefault().also {
            it.register(provider(PROVIDER_SRC) { i, c -> SourceDatastore(i, c).also { s -> source = s } })
            it.register(provider(PROVIDER_TGT) { i, c -> TargetDatastore(i, c).also { t -> target = t } })
        }
        val composition: DatastoreComposition = datastoreComposition("writeIssues", registry) {
            datastore("src", PROVIDER_SRC) {}
            datastore("tgt", PROVIDER_TGT) {}
            connect("src", "tgt", "tgt.Target", name = "target") {
                end("owner", "src.Source", "\$self")
                end("text", "String", "text")
                end("note", "String", "note")
            }
        }
        val access = composition.accessConfiguration(registry) {
            access("src") {}
            access("tgt") {}
        }
    }

    @Test
    fun a_failed_read_of_an_end_is_an_error_on_the_item_written_and_nothing_is_assigned() = runTest {
        val sut = Fixture()
        sut.composition.open()
        val items = sut.composition.read(sut.access).toList()
        assertEquals(1, items.size)
        (items[0].data.self as Target).fail = true

        sut.composition.beginTransaction()
        val actual = sut.composition.write(sut.access, items.asFlow()).toList()
        sut.composition.commit()
        sut.composition.close()

        assertEquals(1, actual.size)
        assertSame(sut.source!!.source, actual[0].data.self)
        val errors = actual[0].issues.errors
        assertEquals(1, errors.size, errors.toString())
        assertTrue(errors[0].message.startsWith("Reading property 'text' of 'Target' failed: IllegalStateException: cannot read text of A"), errors[0].message)
        assertTrue(errors[0].data is IllegalStateException, "${errors[0].data}")
        assertEquals("A", sut.source!!.source.text)
    }

    @Test
    fun a_failed_assignment_is_an_error_on_the_item_written() = runTest {
        val sut = Fixture()
        sut.composition.open()
        val items = sut.composition.read(sut.access).toList()
        sut.source!!.source.reject = true

        sut.composition.beginTransaction()
        val actual = sut.composition.write(sut.access, items.asFlow()).toList()
        sut.composition.rollback()
        sut.composition.close()

        assertEquals(1, actual.size)
        assertSame(sut.source!!.source, actual[0].data.self)
        val errors = actual[0].issues.errors
        assertEquals(1, errors.size, errors.toString())
        assertTrue(errors[0].message.startsWith("Setting property 'text' of 'src.Source' failed: IllegalStateException: cannot set text of source"), errors[0].message)
        assertTrue(errors[0].data is IllegalStateException, "${errors[0].data}")
        assertEquals("A", sut.source!!.source.text)
        // the failed item is not written by the earlier part
        assertTrue(sut.source!!.written.isEmpty())
    }

    @Test
    fun when_an_assignment_fails_the_ones_already_made_are_undone() = runTest {
        val sut = Fixture()
        sut.composition.open()
        val items = sut.composition.read(sut.access).toList()
        val src = sut.source!!.source
        src.text = "X"
        src.rejectNote = true

        sut.composition.beginTransaction()
        val actual = sut.composition.write(sut.access, items.asFlow()).toList()
        sut.composition.rollback()
        sut.composition.close()

        assertEquals(1, actual.size)
        val errors = actual[0].issues.errors
        assertEquals(1, errors.size, errors.toString())
        assertTrue(errors[0].message.startsWith("Setting property 'note' of 'src.Source' failed"), errors[0].message)
        // 'text' was assigned "A", then given back its old value
        assertEquals("X", src.text)
        assertEquals("n", src.note)
        assertTrue(sut.source!!.written.isEmpty())
    }

    @Test
    fun an_assignment_that_cannot_be_undone_is_an_error() = runTest {
        val sut = Fixture()
        sut.composition.open()
        val items = sut.composition.read(sut.access).toList()
        val src = sut.source!!.source
        src.text = "X"
        src.rejectNote = true
        src.textSetsAllowed = 1

        sut.composition.beginTransaction()
        val actual = sut.composition.write(sut.access, items.asFlow()).toList()
        sut.composition.rollback()
        sut.composition.close()

        assertEquals(1, actual.size)
        val messages = actual[0].issues.errors.map { it.message }
        assertEquals(3, messages.size, messages.toString())
        assertTrue(messages[0].startsWith("Setting property 'note' of 'src.Source' failed"), messages[0])
        assertTrue(messages[1].startsWith("Setting property 'text' of 'src.Source' failed"), messages[1])
        assertEquals("Connection 'target': the assignment of end 'text' (text) could not be undone after a later assignment failed, so the source may be partly updated", messages[2])
        assertEquals(DatastoreIssues.DSC_005_UNDO_FAILED.code, actual[0].issues.errors[2].code)
        assertEquals(DatastoreIssues.DSC_005_UNDO_FAILED.hint, actual[0].issues.errors[2].hint)
        assertEquals("A", src.text)
    }

    @Test
    fun an_item_with_an_error_from_the_later_part_is_not_assigned_or_written() = runTest {
        val sut = Fixture()
        sut.composition.open()
        val items = sut.composition.read(sut.access).toList()
        val src = sut.source!!.source
        src.text = "X"
        sut.target!!.failWrite = true

        sut.composition.beginTransaction()
        val actual = sut.composition.write(sut.access, items.asFlow()).toList()
        sut.composition.rollback()
        sut.composition.close()

        assertEquals(1, actual.size)
        assertSame(src, actual[0].data.self)
        assertEquals(listOf("target write failed"), actual[0].issues.errors.map { it.message })
        assertEquals("X", src.text)
        assertTrue(sut.source!!.written.isEmpty())
    }

    @Test
    fun a_write_whose_reads_succeed_assigns_and_has_no_issues() = runTest {
        val sut = Fixture()
        sut.composition.open()
        val items = sut.composition.read(sut.access).toList()

        sut.composition.beginTransaction()
        val actual = sut.composition.write(sut.access, items.asFlow()).toList()
        sut.composition.commit()
        sut.composition.close()

        assertEquals(1, actual.size)
        assertTrue(actual[0].issues.isEmpty(), actual[0].issues.toString())
        assertEquals("A", sut.source!!.source.text)
        assertEquals(1, sut.source!!.written.size)
    }
}
