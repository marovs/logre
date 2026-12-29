package logre.domain

import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnsavedLogTest {
    private val t0 = Instant.parse("2026-12-28T17:00:00Z")

    private fun at(minutes: Long) = t0.plusSeconds(minutes * 60)

    private fun stamps(
        uid: String,
        at: Instant,
    ) = mapOf(listOf("updatedBy") to uid, listOf("updatedAt") to at)

    private fun entry(
        loggedAt: Instant,
        grams: Long = 60,
    ) = mapOf("by" to "ann", "loggedAt" to loggedAt, "foods" to listOf(mapOf("grams" to grams)))

    private fun document(
        by: String,
        at: Instant,
        vararg fields: Pair<String, Any?>,
    ) = mapOf(*fields, "updatedBy" to by, "updatedAt" to at)

    private fun mealWrite(
        at: Instant,
        before: Map<String, Any?>? = null,
    ) = NotedWrite(
        MEAL,
        NotedWrite.Kind.PART,
        mapOf(listOf("date") to "2026-12-28", listOf("entries", "ann") to entry(at)) + stamps("ann", at),
        before,
    )

    private fun change(
        at: Instant,
        before: Map<String, Any?>,
        field: FieldPath,
        value: Any?,
        path: String = MEAL,
    ) = NotedWrite(path, NotedWrite.Kind.CHANGE, mapOf(field to value) + stamps("ann", at), before)

    private fun weight(
        id: String,
        at: Instant,
        beside: Map<String, Instant> = emptyMap(),
    ) = NotedWrite(
        "$DOG/weights/$id",
        NotedWrite.Kind.NEW,
        mapOf(listOf("grams") to 4_000L, listOf("measuredAt") to at(-1), listOf("createdAt") to at) + stamps("ann", at),
        beside = beside,
    )

    private fun log(
        id: String,
        vararg writes: NotedWrite,
        state: UnsavedLog.State = UnsavedLog.State.SENT,
    ) = UnsavedLog(id, "ann", "home", t0, ZoneOffset.UTC, writes.toList(), state)

    private val grams = listOf("entries", "ann", "foods")
    private val deletedAt = listOf("entries", "ann", "deletedAt")

    @Test
    fun `a log that isn't on the server was not saved`() {
        val write = mealWrite(at(0))
        assertFalse(write.isIn(null))
        assertFalse(write.isIn(document("bo", at(1), "date" to "2026-12-28", "entries" to mapOf("bo" to entry(at(1))))))
        assertFalse(weight("w", at(0)).isIn(null))
    }

    @Test
    fun `a log is saved also when somebody has logged or corrected something in it since`() {
        val write = mealWrite(at(0))
        assertTrue(write.isIn(write.after))
        val others = mapOf("ann" to entry(at(0), grams = 10), "bo" to entry(at(1)))
        assertTrue(write.isIn(document("bo", at(2), "date" to "2026-12-28", "entries" to others)))
        val undone = mapOf("ann" to entry(at(0)) + ("deletedAt" to at(2)))
        assertTrue(write.isIn(document("ann", at(2), "date" to "2026-12-28", "entries" to undone)))
        assertTrue(weight("w", at(0)).isIn(document("bo", at(1), "grams" to 5_000L)))
    }

    @Test
    fun `logging again was not saved while the old log is there, also when somebody corrects the old one`() {
        val old = document("ann", at(0), "date" to "2026-12-28", "entries" to mapOf("ann" to entry(at(0))))
        val write = mealWrite(at(5), before = old)
        assertFalse(write.isIn(old))
        val corrected = mapOf("ann" to entry(at(0), grams = 10))
        assertFalse(write.isIn(document("bo", at(6), "date" to "2026-12-28", "entries" to corrected)))
        val again = mapOf("ann" to entry(at(9)))
        assertTrue(write.isIn(document("ann", at(9), "date" to "2026-12-28", "entries" to again)))
    }

    @Test
    fun `a correction is compared only where it changed something`() {
        val before = document("ann", at(0), "entries" to mapOf("ann" to entry(at(0))))
        val write = change(at(1), before, grams, listOf(mapOf("grams" to 50L)))
        assertTrue(write.isIn(write.after))
        assertFalse(write.isIn(before))

        fun later(
            grams: Long,
            vararg more: Pair<String, Any?>,
        ) = document("bo", at(2), "entries" to mapOf("ann" to entry(at(0), grams) + mapOf(*more)))
        assertTrue(write.isIn(later(50, "eatenPercent" to 50L)))
        assertTrue(write.isIn(later(55)))
        assertFalse(write.isIn(later(60, "eatenPercent" to 50L)))
    }

    @Test
    fun `an older change that this phone hadn't seen is not a newer one`() {
        val before = document("ann", at(0), "entries" to mapOf("ann" to entry(at(0))))
        val write = change(at(5), before, grams, listOf(mapOf("grams" to 50L)))
        val unseen = document("bo", at(3), "entries" to mapOf("ann" to entry(at(0), grams = 55)))
        assertFalse(write.isIn(unseen))
    }

    @Test
    fun `a batch arrives as one`() {
        val kept = document("ann", at(-9), "grams" to 4_100L)
        val yes = mapOf("use" to true, "grams" to 4_100L, "by" to "ann", "at" to at(0))
        val confirm = change(at(0), kept, listOf("decision"), yes, "$DOG/weights/kept")
        val both = log("both", weight("new", at(0)), confirm)
        val new = weight("new", at(0)).after
        assertTrue(both.isIn(mapOf("$DOG/weights/new" to new, "$DOG/weights/kept" to confirm.after)))
        assertTrue(both.isIn(mapOf("$DOG/weights/new" to new, "$DOG/weights/kept" to kept)))
        assertFalse(both.isIn(mapOf("$DOG/weights/new" to null, "$DOG/weights/kept" to kept)))
    }

    @Test
    fun `a write that this phone has replaced no longer has to be found`() {
        val first = mealWrite(at(0))
        val undo = change(at(1), first.after, deletedAt, at(1))
        val restore = change(at(2), undo.after, deletedAt, null)
        val logs =
            UnsavedLogs()
                .noted(log("first", first))
                .noted(log("undo", undo))
                .noted(log("restore", restore))
        assertEquals(listOf("first", "restore"), logs.logs.map { it.id })
        assertTrue(logs.logs.all { it.isIn(mapOf(MEAL to restore.after)) })
        val again = logs.noted(log("again", mealWrite(at(3), restore.after)))
        assertEquals(listOf("again"), again.logs.map { it.id })
    }

    @Test
    fun `a value that this phone has changed back is not a lost correction`() {
        val path = "$DOG/weights/w"
        val before = document("ann", at(0), "grams" to 4_200L, "measuredAt" to at(-9))
        val both =
            NotedWrite(
                path,
                NotedWrite.Kind.CHANGE,
                mapOf(listOf("grams") to 4_300L, listOf("measuredAt") to at(-5)) + stamps("ann", at(1)),
                before,
            )
        val back = change(at(2), both.after, listOf("grams"), 4_200L, path)
        val logs = UnsavedLogs().noted(log("both", both)).noted(log("back", back))
        assertTrue(logs.logs.all { it.isIn(mapOf(path to back.after)) })
        assertFalse(logs.logs.first().isIn(mapOf(path to before)))
    }

    @Test
    fun `trying again replaces nothing that somebody has written since`() {
        val before = document("ann", at(0), "entries" to mapOf("ann" to entry(at(0))))
        val correction = change(at(1), before, grams, listOf(mapOf("grams" to 50L)))
        assertTrue(correction.canBeWrittenOver(before))
        assertFalse(correction.canBeWrittenOver(before + ("updatedAt" to at(2))))
        assertFalse(correction.canBeWrittenOver(null))

        val meal = mealWrite(at(0))
        val others = document("bo", at(1), "entries" to mapOf("bo" to entry(at(1))))
        assertTrue(meal.canBeWrittenOver(others))
        assertFalse(meal.canBeWrittenOver(document("ann", at(1), "entries" to mapOf("ann" to entry(at(1))))))

        assertTrue(weight("w", at(0)).canBeWrittenOver(null))
        assertFalse(weight("w", at(0)).canBeWrittenOver(weight("w", at(0)).after))
    }

    private val lost = UnsavedLog.State.LOST

    @Test
    fun `trying again gives a new time to what the food follows, but not to when it happened`() {
        val logs = UnsavedLogs(listOf(log("w", weight("w", at(0)), state = lost))).again("w", at(60))
        val sent = logs.logs.single()
        assertEquals(UnsavedLog.State.AGAIN, sent.state)
        val fields = sent.writes.single().after
        assertEquals(at(60), fields["createdAt"])
        assertEquals(at(60), fields["updatedAt"])
        assertEquals(at(-1), fields["measuredAt"])
        assertTrue(sent.isProvenBy(mapOf("$DOG/weights/w" to fields)))
    }

    @Test
    fun `a note about leftovers is sent after the meal it is about`() {
        val meal = mealWrite(at(0))
        val note = change(at(1), meal.after, listOf("entries", "ann", "eatenPercent"), 50L)
        val other = log("other", weight("w", at(0)), state = lost)
        val logs = UnsavedLogs(listOf(log("meal", meal, state = lost), other, log("note", note, state = lost)))
        val again = logs.again("note", at(60))
        assertEquals(listOf("meal", "note"), again.logs.filter { it.isWaiting }.map { it.id })
        val (sentMeal, sentNote) = again.logs.filter { it.isWaiting }.map { it.writes.single() }
        assertTrue(sentNote.canBeWrittenOver(sentMeal.after))
        assertFalse(sentNote.isProvenBy(sentMeal.after))
        assertTrue(sentNote.isProvenBy(sentNote.after))
    }

    @Test
    fun `a weight waits for the lost one it was judged with`() {
        val first = log("first", weight("a", at(0)), state = lost)
        val second = log("second", weight("b", at(1), beside = mapOf("$DOG/weights/a" to at(0))), state = lost)
        val again = UnsavedLogs(listOf(first, second)).again("second", at(60)).logs
        assertTrue(again.all { it.isWaiting })
        val sentAt =
            again
                .first()
                .writes
                .single()
                .after["updatedAt"]
        assertEquals<Map<String, Any?>?>(
            mapOf("$DOG/weights/a" to sentAt),
            again
                .last()
                .writes
                .single()
                .beside,
        )
    }

    @Test
    fun `only what is lost can be sent again`() {
        val states = UnsavedLog.State.entries - lost
        for (state in states) {
            val logs = UnsavedLogs(listOf(log("w", weight("w", at(0)), state = state)))
            assertEquals(logs, logs.again("w", at(60)))
        }
    }

    @Test
    fun `a removed phone has nothing left to wait for`() {
        val from = RemovedFrom("ann", "home")
        val logs = UnsavedLogs(listOf(log("w", weight("w", at(0)))))
        assertTrue(logs.hasWaiting)
        assertTrue(logs.isWaitingFor("ann", "home"))
        assertFalse(logs.isWaitingFor("ann", "other"))
        val removed = logs.removed(from, setOf("w"))
        assertFalse(removed.hasWaiting)
        assertEquals(listOf("w"), removed.told.map { it.id })
        assertEquals(from, removed.removedFrom)
        assertTrue(logs.removed(from, emptySet()).hasWaiting)
    }

    private companion object {
        const val DOG = "households/home/dogs/dog"
        const val MEAL = "$DOG/meals/2026-12-28_c"
    }
}
