package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.RemovedFrom
import logre.domain.unsaved.UnknownLog
import logre.domain.unsaved.UnsavedLog
import logre.domain.unsaved.UnsavedLog.State
import logre.domain.unsaved.UnsavedLogs
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.CRC32
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The list on a phone that is full, and what becomes of it when some of it can't be read. */
@RunWith(AndroidJUnit4::class)
class SavedLogsTest {
    private val at = Instant.parse("2026-12-28T17:02:00Z")

    private class Disk(
        private val settings: DataStore<UnsavedLogs>,
    ) : DataStore<UnsavedLogs> by settings {
        var isFull = false

        override suspend fun updateData(transform: suspend (UnsavedLogs) -> UnsavedLogs) =
            if (isFull) throw IOException("No space left") else settings.updateData(transform)
    }

    private fun newFile() = createTempDirectory().resolve("unsaved").toFile()

    private fun TestScope.disk(file: File = newFile()) =
        Disk(DataStoreFactory.create(UnsavedLogsFile, scope = backgroundScope) { file })

    private fun meal(slot: String): UnsavedLog {
        val write =
            NotedWrite(
                "households/home/dogs/dog/meals/2026-12-28_$slot",
                NotedWrite.Kind.PART,
                mapOf(listOf("entries", "ann") to mapOf("by" to "ann"), listOf("updatedAt") to at),
            )
        return UnsavedLog(slot, "ann", "home", at, ZoneOffset.UTC, listOf(write))
    }

    private suspend fun SavedLogs.states() = now()?.logs?.associate { it.id to it.state }

    @Test
    fun `logs that could not be written are told about, and written with the next one`() =
        runTest {
            val disk = disk()
            val saved = SavedLogs(disk)
            disk.isFull = true
            saved.keepUnwritten(meal("a"))
            saved.keepUnwritten(meal("b"))
            assertEquals(mapOf("a" to State.LOST, "b" to State.LOST), saved.states())
            assertEquals(emptyMap(), SavedLogs(disk).states())
            disk.isFull = false
            saved.change { it.noted(meal("c")) }
            val all = mapOf("a" to State.LOST, "b" to State.LOST, "c" to State.SENT)
            assertEquals(all, saved.states())
            assertEquals(all, SavedLogs(disk).states())
        }

    @Test
    fun `a log that could not be written can be removed while the phone is full, and does not come back`() =
        runTest {
            val disk = disk()
            val saved = SavedLogs(disk)
            saved.change { it.noted(meal("written")).with("written", State.LOST) }
            disk.isFull = true
            saved.keepUnwritten(meal("a"))
            saved.keepUnwritten(meal("b"))
            saved.keepUnwritten(meal("b").copy(id = "b again"))
            assertEquals(setOf("written", "a", "b again"), saved.states()?.keys)
            saved.forget("b again")
            saved.forget("written")
            assertEquals(setOf("written", "a"), saved.states()?.keys)
            disk.isFull = false
            saved.forget("written")
            assertEquals(mapOf("a" to State.LOST), saved.states())
            assertEquals(saved.states(), SavedLogs(disk).states())
        }

    @Test
    fun `a log that could not be written can be sent again once there is room`() =
        runTest {
            val disk = disk()
            val saved = SavedLogs(disk)
            saved.keepUnwritten(meal("a"))
            disk.isFull = true
            assertFailsWith<IOException> { saved.change { it.again("a") } }
            assertEquals(mapOf("a" to State.LOST), saved.states())
            disk.isFull = false
            saved.change { it.again("a") }
            assertEquals(mapOf("a" to State.AGAIN), saved.states())
            saved.change { it.without("a") }
            assertEquals(emptyMap(), saved.states())
        }

    private val several =
        listOf("a", "b", "c").fold(UnsavedLogs(removedFrom = setOf(RemovedFrom("bo", "old")))) { all, slot ->
            all.noted(meal(slot).copy(dogName = "Åse 🐕"))
        }

    /** As a phone with another version of Logre would have written it. */
    private fun String.changed(
        old: String,
        new: String,
    ): String =
        split("\n").joinToString("\n") { line ->
            val json = line.substringAfter(" ").replace(old, new)
            if (old in line) "${CRC32().apply { update(json.toByteArray()) }.value.toString(16)} $json" else line
        }

    private fun stored(version: Int) =
        checkNotNull(javaClass.getResource("/unsaved-version-$version.txt")).readText().trimEnd()

    @Test
    fun `what phones have stored can always be read`() {
        val oslo = ZoneId.of("Europe/Oslo")
        val fields = mapOf(listOf("entries", "ann") to mapOf("grams" to 60L), listOf("usedBefore") to null)
        val stamped = mapOf(listOf("updatedAt") to at, listOf("notes") to listOf("a", true))
        val write =
            NotedWrite(
                "households/home/dogs/dog/meals/2026-12-28_c",
                NotedWrite.Kind.CHANGE,
                fields + stamped,
                before = mapOf("updatedAt" to at),
                earlier = listOf(null, mapOf("a" to 1L)),
                beside =
                    mapOf(
                        "weights/w" to mapOf("grams" to 4_000L, "decision" to mapOf("at" to at), "updatedAt" to at),
                    ),
                replaced = setOf(listOf("date")),
            )
        val new =
            NotedWrite("households/home/dogs/dog/weights/w", NotedWrite.Kind.NEW, mapOf(listOf("grams") to 4_000L))
        val log = UnsavedLog("1", "ann", "home", at, oslo, listOf(write, new), State.SENT, "Åse", mapOf("dry" to "Dry"))
        val states = mapOf("2" to State.AGAIN, "3" to State.LOST, "4" to State.OVERTAKEN)
        val rest = states.map { (id, state) -> meal("c").copy(id = id, state = state) }
        val logs = UnsavedLogs(listOf(log) + rest, setOf(RemovedFrom("bo", "old")), listOf(UnknownLog("not \"this\"")))
        assertEquals(logs, unsavedLogsFrom(stored(version = 2)))
        assertEquals(stored(version = 2), logs.toText())

        val onlyTimes = write.copy(beside = mapOf("weights/w" to mapOf("updatedAt" to at)))
        val old = logs.copy(logs = listOf(log.copy(writes = listOf(onlyTimes, new))) + rest)
        assertEquals(old, unsavedLogsFrom(stored(version = 1)))
        assertEquals(old, unsavedLogsFrom(old.toText()))
    }

    @Test
    fun `an amount from before the list had what it was judged with is never sent again beside a weight`() {
        val path = "households/home/dogs/dog/settings/s"
        val weight = mapOf("weights/w" to mapOf("grams" to 4_000L, "updatedBy" to "ann", "updatedAt" to at))
        val fields = mapOf(listOf("kind") to "amount", listOf("updatedAt") to at)
        val amount = NotedWrite(path, NotedWrite.Kind.NEW, fields, beside = weight)
        val log = UnsavedLog("1", "ann", "home", at, ZoneOffset.UTC, listOf(amount), State.LOST)
        val now = UnsavedLogs(listOf(log)).toText()
        val time = """{"time":"$at"}"""
        val known = """{"map":{"grams":4000,"updatedBy":"ann","updatedAt":$time}}"""
        val before = now.changed(known, time).changed("\"version\":2", "\"version\":1")

        fun read(text: String) =
            unsavedLogsFrom(text)
                .logs
                .single()
                .writes
                .single()
        assertTrue(read(now).isBeside(weight))
        assertEquals(mapOf("weights/w" to mapOf("updatedAt" to at)), read(before).beside)
        assertFalse(read(before).isBeside(weight))
    }

    @Test
    fun `a log that cannot be read stays as it was beside those that can, until a person removes it`() =
        runTest {
            val file = newFile()
            val stored = several.toText().split("\n").toMutableList()
            stored[2] = stored[2].changed("\"sent\"", "\"later\"")
            file.writeText(stored.joinToString("\n"))
            val saved = SavedLogs(disk(file))
            val unknown = UnknownLog(stored[2], "Åse 🐕", at.atZone(ZoneOffset.UTC))
            assertEquals(listOf(unknown), saved.now()?.unknown)

            saved.change { it.with("a", State.LOST).again("a") }
            saved.change { it.noted(meal("d")).without("c") }
            saved.change { it.removed(RemovedFrom("ann", "home"), setOf("d")) }
            val left = unsavedLogsFrom(file.readText())
            assertEquals(mapOf("a" to State.AGAIN, "d" to State.LOST), left.logs.associate { it.id to it.state })
            assertEquals(listOf(unknown), left.unknown)
            assertTrue(left.hasWaiting)

            saved.forget(unknown.id)
            assertEquals(emptyList(), unsavedLogsFrom(file.readText()).unknown)
            assertEquals(setOf("a", "d"), saved.states()?.keys)
        }

    @Test
    fun `a log from a later version is not taken for one of ours`() {
        val read = unsavedLogsFrom(several.toText().changed("\"version\":2", "\"version\":3"))
        assertEquals(emptyList(), read.logs)
        assertEquals(List(3) { "Åse 🐕" }, read.unknown.mapNotNull { it.dogName })
    }

    @Test
    fun `whatever is damaged is told about, and never read as something else`() {
        val whole = several.finding(UnknownLog("older")).toText()
        val flipped = whole.indices.map { whole.replaceRange(it, it + 1, "${(whole[it].code xor 1).toChar()}") }
        val high = whole.indices.map { whole.replaceRange(it, it + 1, "${(whole[it].code xor 128).toChar()}") }
        val cut = whole.indices.map(whole::take)
        for (damaged in flipped + high + cut) {
            val read = unsavedLogsFrom(damaged)
            assertTrue(several.logs.containsAll(read.logs), damaged)
            assertTrue(read.unknown.any { it.text != "older" }, damaged)
            assertEquals(read, unsavedLogsFrom(read.toText()), damaged)
        }
    }

    @Test
    fun `damage to one log leaves the others`() {
        val read = unsavedLogsFrom(several.toText().replaceFirst("2026-12-28_b", "2026-12-29_b"))
        assertEquals(listOf("a", "c"), read.logs.map { it.id })
        assertEquals(several.removedFrom, read.removedFrom)
        assertEquals(null, read.unknown.single().dogName)
    }

    @Test
    fun `a damaged file is kept in the list, and the list still works`() =
        runTest {
            val bytes = ByteArray(300) { (it * 7).toByte() }
            for (damage in listOf(bytes, ByteArray(4_096), ByteArray(0))) {
                val file = newFile().apply { writeBytes(damage) }
                val saved = SavedLogs(disk(file))
                val found = checkNotNull(saved.now()).unknown.single()
                saved.change { it.noted(meal("a")) }
                val left = unsavedLogsFrom(file.readText())
                assertEquals(listOf(found), left.unknown)
                assertEquals(damage.toString(Charsets.ISO_8859_1).split("\n").toSet(), found.text.split("\n").toSet())
                assertEquals(mapOf("a" to State.SENT), saved.states())
            }
        }

    @Test
    fun `a list that was never written is empty`() = runTest { assertEquals(UnsavedLogs(), SavedLogs(disk()).now()) }
}
