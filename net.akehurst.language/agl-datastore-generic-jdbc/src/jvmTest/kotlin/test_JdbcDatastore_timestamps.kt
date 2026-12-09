package net.akehurst.datastore.generic.jdbc

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.akehurst.datastore.api.Datastore
import net.akehurst.datastore.api.DatastoreIdentity
import net.akehurst.datastore.common.DatastoreProviderRegistryDefault
import net.akehurst.datastore.common.accessConfiguration
import net.akehurst.datastore.common.datastoreConfiguration
import net.akehurst.language.types.asm.StdLibDefault
import java.sql.DriverManager
import java.util.TimeZone
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Timestamps are read and written as UTC, whatever the time zone of the JVM.
 */
class test_JdbcDatastore_timestamps {

    private val ddl = arrayOf(
        "CREATE TABLE EVENT (ID INTEGER PRIMARY KEY, ON_DAY DATE, AT_TIME TIMESTAMP, AT_ZONED TIMESTAMP WITH TIME ZONE)",
        "INSERT INTO EVENT VALUES (1, DATE '2020-01-15', TIMESTAMP '2020-01-15 10:30:00', TIMESTAMP WITH TIME ZONE '2020-01-15 10:30:00+00')",
    )

    @BeforeTest
    fun before() {
        DatastoreProviderRegistryDefault.GLOBAL.register(JdbcProvider())
    }

    private suspend fun open(url: String): Datastore {
        val cfg = datastoreConfiguration(JdbcProvider.IDENTITY) { argument(JdbcProvider.CONFIG_URL, url) }
        return JdbcProvider().provide(DatastoreIdentity("db"), cfg).also { it.open() }
    }

    private val events get() = accessConfiguration(JdbcProvider.IDENTITY) { argument(JdbcProvider.ACCESS_TABLES, listOf("EVENT")) }

    /** the values as the database shows them as text, read with a plain connection */
    private fun stored(url: String): List<String> = DriverManager.getConnection(url).use { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT CAST(ON_DAY AS VARCHAR), CAST(AT_TIME AS VARCHAR), CAST(AT_ZONED AS VARCHAR) FROM EVENT").use { rs ->
                rs.next()
                listOf(rs.getString(1), rs.getString(2), rs.getString(3))
            }
        }
    }

    private fun inTimeZone(zone: String, block: () -> Unit) {
        val old = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            block()
        } finally {
            TimeZone.setDefault(old)
        }
    }

    private fun readAndWriteBack(zone: String) = inTimeZone(zone) {
        runTest {
            val url = TestDb.create(*ddl)
            val before = stored(url)
            val sut = open(url)
            val row = sut.read(events, emptyFlow()).toList().single().data.self as JdbcRow
            assertEquals(Instant.parse("2020-01-15T00:00:00Z"), row.values["ON_DAY"])
            assertEquals(Instant.parse("2020-01-15T10:30:00Z"), row.values["AT_TIME"])
            assertEquals(Instant.parse("2020-01-15T10:30:00Z"), row.values["AT_ZONED"])

            val item = sut.read(events, emptyFlow()).toList().single()
            sut.beginTransaction()
            val out = sut.write(accessConfiguration(JdbcProvider.IDENTITY) {}, flowOf(item)).toList()
            assertTrue(out.single().issues.isEmpty(), out.single().issues.toString())
            sut.commit()
            sut.close()

            assertEquals(before, stored(url))
        }
    }

    @Test
    fun write_back_unchanged_west_of_UTC() = readAndWriteBack("America/New_York")

    @Test
    fun write_back_unchanged_east_of_UTC() = readAndWriteBack("Asia/Tokyo")

    @Test
    fun write_new_timestamp_is_UTC() = inTimeZone("Europe/Berlin") {
        runTest {
            val url = TestDb.create(*ddl)
            val sut = open(url)
            val item = sut.read(events, emptyFlow()).toList().single()
            val am = sut.accessorMutator()
            val t = am.toTypedObject(Instant.parse("2021-06-30T23:15:00Z"), StdLibDefault.Timestamp)
            am.setPropertySuspend(item.data, "ON_DAY", t)
            am.setPropertySuspend(item.data, "AT_TIME", t)
            am.setPropertySuspend(item.data, "AT_ZONED", t)
            sut.beginTransaction()
            sut.write(accessConfiguration(JdbcProvider.IDENTITY) {}, flowOf(item)).toList()
            sut.commit()
            sut.close()

            val s = stored(url)
            assertEquals("2021-06-30", s[0])
            assertEquals("2021-06-30 23:15:00", s[1])
            assertTrue(s[2].startsWith("2021-06-30 23:15:00") && (s[2].endsWith("+00") || s[2].endsWith("+00:00")), s[2])
        }
    }
}
