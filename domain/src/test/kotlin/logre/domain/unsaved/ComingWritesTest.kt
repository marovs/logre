package logre.domain.unsaved

import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Documents with the writes on their way laid on top. */
class ComingWritesTest {
    private val foods = "households/home/dogs/dog/foods"

    private fun at(seconds: Long) = Instant.parse("2026-12-28T17:00:00Z").plusSeconds(seconds)

    private fun write(
        id: String,
        at: Instant,
        vararg fields: Pair<String, Any?>,
        kind: NotedWrite.Kind = NotedWrite.Kind.CHANGE,
        collection: String = foods,
    ) = NotedWrite(
        "$collection/$id",
        kind,
        mapOf(*fields, "updatedBy" to "ann", "updatedAt" to at).mapKeys { listOf(it.key) },
    )

    private fun document(
        by: String,
        at: Instant,
        vararg fields: Pair<String, Any?>,
    ) = mapOf(*fields, "updatedBy" to by, "updatedAt" to at)

    private val stored = mapOf("dry" to document("bo", at(0), "name" to "Dry", "kcal" to 3_800L))

    @Test
    fun `writes are laid on top in the order they were made, and leave other fields and documents alone`() {
        val coming =
            listOf(
                write("dry", at(1), "name" to "First"),
                write("new", at(1), "name" to "New", kind = NotedWrite.Kind.NEW),
                write("dry", at(2), "name" to "Second"),
                write("new", at(3), "deletedAt" to at(3)),
                write("dry", at(4), "kcal" to 1L, collection = "households/home/dogs/other/foods"),
            )
        val expected =
            mapOf(
                "dry" to document("ann", at(2), "name" to "Second", "kcal" to 3_800L),
                "new" to document("ann", at(3), "name" to "New", "deletedAt" to at(3)),
            )
        assertEquals(expected, coming.onTopOf(foods, stored))
    }

    @Test
    fun `what shows already is not laid on top again`() {
        val first = write("dry", at(1), "name" to "First")
        val second = write("dry", at(2), "name" to "Second")
        val third = write("dry", at(3), "kcal" to 3_900L)
        val shown = mapOf("dry" to document("ann", at(2), "name" to "Second", "kcal" to 3_800L))
        assertEquals(shown, listOf(first, second).onTopOf(foods, shown))
        val expected = mapOf("dry" to document("ann", at(3), "name" to "Second", "kcal" to 3_900L))
        assertEquals(expected, listOf(first, second, third).onTopOf(foods, shown))
    }

    @Test
    fun `a new document that somebody has changed since stays as they made it`() {
        val new = write("new", at(1), "name" to "Mine", kind = NotedWrite.Kind.NEW)
        val shown = mapOf("new" to document("bo", at(2), "name" to "Theirs"))
        assertEquals(shown, listOf(new).onTopOf(foods, shown))
    }

    @Test
    fun `a change of a document that isn't on the phone gives nothing half`() =
        assertEquals(stored, listOf(write("gone", at(1), "name" to "Half")).onTopOf(foods, stored))

    @Test
    fun `under a write is what is stored, what comes before it, and what the note says`() {
        val coming = listOf(write("dry", at(2), "name" to "Second"), write("dry", at(3), "name" to "Third"))
        val dry = stored.getValue("dry")
        val second = document("ann", at(2), "name" to "Second", "kcal" to 3_800L)
        assertEquals(mapOf("dry" to listOf(dry, second)), coming.under(foods, stored, emptyList()))
        val shown = mapOf("dry" to document("ann", at(3), "name" to "Third", "kcal" to 3_800L))
        assertEquals(mapOf("dry" to emptyList()), coming.under(foods, shown, emptyList()))
        val noted = coming.last().copy(before = second, earlier = listOf(dry, null))
        assertEquals(mapOf("dry" to listOf(dry, second)), emptyList<NotedWrite>().under(foods, shown, listOf(noted)))
        assertEquals(emptyMap(), coming.under("households/home/dogs/dog/weights", emptyMap(), listOf(noted)))
    }

    /** A lost field is recognised by its value in the documents under the writes that have the same version. */
    @Test
    fun `when the last of three own writes is refused, its field is as in every document under it with that version`() {
        fun Map<String, Any?>.version() = this["updatedBy"] to this["updatedAt"]

        fun List<NotedWrite>.on(document: Map<String, Any?>) =
            fold(document) { all, write -> write.copy(before = all).after }
        val dry = stored.getValue("dry")
        for (fields in listOf(listOf("name", "name", "name"), listOf("name", "kcal", "kind"))) {
            val writes = fields.mapIndexed { index, field -> write("dry", at(index + 1L), field to "$index") }
            val logs =
                writes.foldIndexed(UnsavedLogs()) { index, all, write ->
                    val known = write.copy(before = writes.take(index).on(dry))
                    all.noted(UnsavedLog("$index", "ann", "home", at(index + 1L), ZoneOffset.UTC, listOf(known)))
                }
            val shown = mapOf("dry" to writes.on(dry))
            val under = emptyList<NotedWrite>().under(foods, shown, logs.logs.flatMap { it.writes }).getValue("dry")
            for (accepted in 0 until 8) {
                val what = "$fields, accepted $accepted"
                val end = writes.filterIndexed { index, _ -> accepted shr index and 1 == 1 }.on(dry)
                val known = under.filter { it.version() == end.version() }
                assertEquals(accepted < 4, known.isNotEmpty(), what)
                assertTrue(known.all { it[fields.last()] == end[fields.last()] }, what)
                val old = under + shown.getValue("dry")
                for (field in fields) assertTrue(old.any { it[field] == end[field] }, "$what, $field")
            }
        }
    }

    @Test
    fun `only what may be worked out from the same dog builds on an earlier write`() {
        val food = listOf(write("dry", at(1), "name" to "First"))
        val dog = listOf(write("dog", at(2), "name" to "Dog", collection = "households/home/dogs"))
        val setting =
            listOf(write("s", at(2), kind = NotedWrite.Kind.NEW, collection = "households/home/dogs/dog/settings"))
        val other = listOf(write("s", at(2), collection = "households/home/dogs/other/settings"))
        val meal = listOf(write("m", at(2), collection = "households/home/dogs/dog/meals"))
        assertTrue(setting.mayBuildOn(food))
        assertTrue(dog.mayBuildOn(setting))
        assertFalse(other.mayBuildOn(food))
        assertFalse(meal.mayBuildOn(food))
        assertFalse(food.mayBuildOn(meal))
        assertFalse(meal.mayBuildOn(meal))
        val check = listOf(write("c", at(2), collection = "households/home/dogs/dog/bodyChecks"))
        assertFalse(check.mayBuildOn(food))
        assertFalse(food.mayBuildOn(check))
        val event = listOf(write("e", at(2), collection = "households/home/dogs/dog/events"))
        assertFalse(event.mayBuildOn(food))
        assertFalse(food.mayBuildOn(event))
        assertFalse(event.mayBuildOn(event))
    }
}
