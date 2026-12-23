package net.akehurst.datastore.common

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.akehurst.datastore.api.DataItem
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

    /** setting 'text' through its binding fails while 'reject' is true */
    class Source(var text: String) {
        var reject = false
    }

    /** reading 'text' fails while 'fail' is true */
    class Target(private val _text: String) {
        var fail = false
        val text: String get() = if (fail) error("cannot read text of $_text") else _text
    }

    private class SourceDatastore(identity: DatastoreIdentity, configuration: DatastoreConfiguration) : DatastoreAbstract(identity, configuration) {
        val source = Source("A")
        override suspend fun createTypes(): TypesDomain = typesDomain("Src", true) {
            namespace("src") {
                data("Source", implementation = Source::class) {
                    propertyOfWithBinding<Source, String>(setOf(VAR), "text", "String", accessor = { it.text }, mutator = { s, v -> if (s.reject) error("cannot set text of source") else s.text = v as String })
                }
            }
        }

        override suspend fun doRead(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = flow {
            emit(DataItemDefault(null, DataItemIdentity("a"), accessorMutator().toTypedObject(source, StdLibDefault.AnyType), provenanceFor(null, "a")))
        }

        override suspend fun doWrite(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = input
    }

    private class TargetDatastore(identity: DatastoreIdentity, configuration: DatastoreConfiguration) : DatastoreAbstract(identity, configuration) {
        override suspend fun createTypes(): TypesDomain = typesDomain("Tgt", true) {
            namespace("tgt") {
                data("Target", implementation = Target::class) {
                    constructor_ {
                        parameter<Target, String>(setOf(VAL), "text", "String", false, accessor = { it.text })
                        execution { args -> Target(args[0] as String) }
                    }
                }
            }
        }

        override suspend fun doRead(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = input
        override suspend fun doWrite(accessConfiguration: DatastoreConfiguration, input: Flow<DataItem>): Flow<DataItem> = input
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
        val registry = DatastoreProviderRegistryDefault().also {
            it.register(provider(PROVIDER_SRC) { i, c -> SourceDatastore(i, c).also { s -> source = s } })
            it.register(provider(PROVIDER_TGT) { i, c -> TargetDatastore(i, c) })
        }
        val composition: DatastoreComposition = datastoreComposition("writeIssues", registry) {
            datastore("src", PROVIDER_SRC) {}
            datastore("tgt", PROVIDER_TGT) {}
            connect("src", "tgt", "tgt.Target", name = "target") {
                end("owner", "src.Source", "\$self")
                end("text", "String", "text")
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
    }
}
