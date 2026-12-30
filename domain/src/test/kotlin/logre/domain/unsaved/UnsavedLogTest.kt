package logre.domain.unsaved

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
        beside: Map<String, Map<String, Any?>> = emptyMap(),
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

    /** Asked for once more, and sent at [now] without having been found on the server. */
    private fun UnsavedLogs.again(
        id: String,
        now: Instant,
    ): UnsavedLogs {
        val asked = again(id)
        return (asked.logs - logs.toSet()).fold(asked) { all, log -> all.stampedAnew(log.id, now) }
    }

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

    private fun List<NotedWrite>.noted() =
        foldIndexed(UnsavedLogs()) { index, logs, write -> logs.noted(log("$index", write)) }

    private val onlyBo = document("bo", at(9), "date" to "2026-12-28", "entries" to mapOf("bo" to entry(at(9))))

    @Test
    fun `a meal and its correction were both lost when only somebody else's log is there`() {
        val meal = mealWrite(at(0))
        val fix = change(at(1), meal.after, grams, listOf(mapOf("grams" to 70L)))
        val logs = listOf(meal, fix).noted()
        assertEquals(2, logs.logs.size)
        for (stored in listOf(null, onlyBo)) assertTrue(logs.logs.none { it.isIn(mapOf(MEAL to stored)) })

        val again = logs.with("0", lost).with("1", lost).again("1", at(60))
        val (sentMeal, sentFix) = again.logs.map { it.writes.single() }
        assertTrue(sentMeal.canBeWrittenOver(onlyBo))
        assertTrue(sentFix.canBeWrittenOver(sentMeal.after))
        assertFalse(sentFix.canBeWrittenOver(onlyBo))
    }

    @Test
    fun `a meal that was undone and logged again is lost when none of it arrived, and can be sent again`() {
        val meal = mealWrite(at(0))
        val undo = change(at(1), meal.after, deletedAt, at(1))
        val again = mealWrite(at(2), undo.after)
        val log = listOf(meal, undo, again).noted().logs.single()
        for (stored in listOf(null, onlyBo, meal.after, undo.after)) {
            assertFalse(log.isIn(mapOf(MEAL to stored)))
            assertTrue(log.canBeWrittenOver(mapOf(MEAL to stored)))
        }
        assertTrue(log.isIn(mapOf(MEAL to again.after)))
    }

    @Test
    fun `a weight that was changed twice is lost when the server has one of the earlier ones`() {
        val path = "$DOG/weights/w"
        val before = document("ann", at(-9), "grams" to 3_900L)
        val first = change(at(0), before, listOf("grams"), 4_100L, path)
        val second = change(at(1), first.after, listOf("grams"), 4_000L, path)
        val log = listOf(first, second).noted().logs.single()

        fun stored(
            grams: Long,
            by: String = "bo",
        ) = mapOf(path to document(by, at(9), "grams" to grams, "decision" to mapOf("use" to true)))
        assertFalse(log.isIn(stored(3_900)))
        assertFalse(log.isIn(stored(4_100)))
        assertTrue(log.isIn(stored(4_000)))
        assertTrue(log.isIn(stored(5_000)))
        assertTrue(log.canBeWrittenOver(mapOf(path to before)))
        assertTrue(log.canBeWrittenOver(mapOf(path to first.after)))
        assertFalse(log.canBeWrittenOver(stored(3_900)))
    }

    @Test
    fun `a change that was undone and restored is lost only with the meal`() {
        val meal = mealWrite(at(0))
        val undo = change(at(1), meal.after, deletedAt, at(1))
        val restore = change(at(2), undo.after, deletedAt, null)
        val logs = listOf(meal, undo, restore).noted().logs
        assertTrue(logs.none { it.isIn(mapOf(MEAL to onlyBo)) })
        assertTrue(logs.all { it.isIn(mapOf(MEAL to meal.after)) })
    }

    @Test
    fun `amounts, adult weight and life stage are judged with the weights`() {
        fun setting(kind: String) =
            NotedWrite("$DOG/settings/s", NotedWrite.Kind.NEW, mapOf(listOf("kind") to kind) + stamps("ann", at(0)))
        for (kind in listOf("amount", "adultWeight", "lifeStage")) assertTrue(setting(kind).isJudgedWithWeights)
        for (kind in listOf("foodMix", "mealSlots", "treatShare")) assertFalse(setting(kind).isJudgedWithWeights)
        for (kind in listOf("amount", "adultWeight", "foodMix", "treatShare")) assertTrue(setting(kind).isJudged)
        assertFalse(mealWrite(at(0)).isJudged)
        assertEquals("amount", setting("amount").settingKind)
        assertTrue(weight("w", at(0)).isJudgedWithWeights)
        assertEquals(null, weight("w", at(0)).settingKind)
        assertFalse(mealWrite(at(0)).isJudgedWithWeights)
    }

    @Test
    fun `a log by somebody the phone isn't signed in as is told about, whatever became of it`() {
        fun reasons(
            uid: String?,
            from: Set<RemovedFrom> = emptySet(),
        ) = UnsavedLogs(UnsavedLog.State.entries.map { log(it.name, weight("w", at(0)), state = it) }, from)
            .told(uid)
            .associate { it.log.state to it.reason }
        val again = UnsavedLog.State.AGAIN
        val overtaken = UnsavedLog.State.OVERTAKEN
        assertEquals(
            mapOf(
                again to ToldLog.Reason.SENT_AGAIN,
                lost to ToldLog.Reason.LOST,
                overtaken to ToldLog.Reason.OVERTAKEN,
            ),
            reasons("ann"),
        )
        for (uid in listOf(null, "new")) {
            val told = reasons(uid)
            assertEquals(ToldLog.Reason.OVERTAKEN, told[overtaken])
            for (state in UnsavedLog.State.entries - overtaken) {
                assertEquals(ToldLog.Reason.SIGNED_OUT, told[state])
            }
        }
        assertEquals(setOf(ToldLog.Reason.REMOVED), reasons("ann", setOf(RemovedFrom("ann", "home"))).values.toSet())
    }

    private fun List<NotedWrite>.sentAgainOnto(stored: Map<String, Any?>): Map<String, Any?> {
        val path = first().path
        val logs = noted().logs
        val (saved, lost) = logs.partition { it.isIn(mapOf(path to stored)) }
        assertTrue(lost.isNotEmpty() && saved.any { it.id == "$lastIndex" })
        val left = saved.fold(UnsavedLogs(logs)) { all, log -> all.without(log.id) }
        return lost
            .fold(left) { all, log -> all.with(log.id, this@UnsavedLogTest.lost) }
            .again(lost.last().id, at(60))
            .logs
            .map { it.writes.single() }
            .fold(stored) { document, write ->
                assertTrue(write.canBeWrittenOver(document))
                write.copy(before = document).after
            }
    }

    @Test
    fun `trying a change again leaves out what this phone has changed back`() {
        val path = "$DOG/weights/w"
        val stored = document("ann", at(-9), "grams" to 3_900L, "measuredAt" to at(-10))
        val first =
            NotedWrite(
                path,
                NotedWrite.Kind.CHANGE,
                mapOf(listOf("grams") to 4_100L, listOf("measuredAt") to at(-20)) + stamps("ann", at(0)),
                stored,
            )
        val back = change(at(1), first.after, listOf("grams"), 3_900L, path)
        assertEquals(
            document("ann", at(60), "grams" to 3_900L, "measuredAt" to at(-20)),
            listOf(first, back).sentAgainOnto(stored),
        )
    }

    @Test
    fun `trying a meal again takes the corrections along`() {
        val eaten = listOf("entries", "ann", "eatenPercent")
        val meal = mealWrite(at(-5))
        val stored = meal.after.let { change(at(-4), it, eaten, 50L).after }
        val undo = change(at(0), stored, deletedAt, at(0))
        val again =
            NotedWrite(
                MEAL,
                NotedWrite.Kind.PART,
                mapOf(listOf("date") to "2026-12-28", listOf("entries", "ann") to entry(at(1), grams = 70)) +
                    stamps("ann", at(1)),
                undo.after,
            )
        val fix = change(at(2), again.after, grams, listOf(mapOf("grams" to 60L)))
        val left = change(at(3), fix.after, eaten, 50L)
        assertEquals(
            mapOf("ann" to entry(at(1), grams = 60) + ("eatenPercent" to 50L)),
            listOf(undo, again, fix, left).sentAgainOnto(stored)["entries"],
        )
    }

    @Test
    fun `a lost weight that was corrected and removed is sent as it was left`() {
        val path = "$DOG/weights/w"
        val new = weight("w", at(0))
        val fix = change(at(1), new.after, listOf("grams"), 4_200L, path)
        val removed = change(at(2), fix.after, listOf("deletedAt"), at(2), path)
        val sent =
            listOf(new, fix, removed)
                .noted()
                .with("0", lost)
                .again("0", at(60))
                .logs
                .first()
                .writes
                .single()
                .after
        assertEquals(new.after + mapOf("grams" to 4_200L, "deletedAt" to at(2)), sent + new.stampsAndCreation())
    }

    private fun NotedWrite.stampsAndCreation() = after.filterKeys { it == "createdAt" || it == "updatedAt" }

    @Test
    fun `a part of a batch that was replaced as a whole is not sent again`() {
        val kept = document("ann", at(-9), "grams" to 4_100L)
        val decision = listOf("decision")
        val yes = change(at(0), kept, decision, mapOf("use" to true), "$DOG/weights/kept")
        val no = change(at(1), yes.after, decision, mapOf("use" to false), "$DOG/weights/kept")
        val logs = UnsavedLogs().noted(log("both", weight("new", at(0)), yes)).noted(log("no", no)).logs
        assertEquals(listOf("$DOG/weights/new"), logs.first().writes.map { it.path })
        assertEquals(listOf("both", "no"), logs.map { it.id })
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

    /**
     * Ann changes one field and then another. Her first change is stored on top of what [theirs] is in the second one,
     * and her second is refused. A weight has to be as she knew it also where she changed nothing.
     */
    private fun assertKept(
        path: String,
        stored: Map<String, Any?>,
        first: FieldPath,
        second: FieldPath,
        theirs: Any,
    ) {
        val one = change(at(1), stored, first, 1L, path)
        val two = change(at(2), one.after, second, 2L, path)
        assertTrue(two.canBeWrittenOver(one.after), path)
        assertEquals(!two.isJudged, two.following(one).canBeWrittenOver(stored), path)
        val bos = change(at(0), stored, second, theirs, path).copy(before = stored).after
        assertFalse(two.following(one).canBeWrittenOver(one.copy(before = bos).after), path)
        val other = change(at(0), stored, listOf("other"), theirs, path).after
        assertEquals(!two.isJudged, two.canBeWrittenOver(one.copy(before = other).after), path)
    }

    @Test
    fun `trying again keeps what somebody else stored under my earlier change`() {
        val eaten = listOf("entries", "ann", "eatenPercent")
        assertKept(
            "$DOG/weights/w",
            document("bo", at(-9), "grams" to 3_470L),
            listOf("measuredAt"),
            listOf("grams"),
            3_550L,
        )
        assertKept(
            "$DOG/foods/f",
            document("bo", at(-9), "kcalPerKg" to 3_800L),
            listOf("name"),
            listOf("kcalPerKg"),
            4_200L,
        )
        val meal = document("bo", at(-9), "entries" to mapOf("ann" to entry(at(-9))))
        assertKept(MEAL, meal, grams, eaten, 20L)
    }

    /** The first is sent again without the grams, because the second has newer ones. */
    @Test
    fun `my own two lost changes of the same weight are both sent again, but not over somebody else's`() {
        val path = "$DOG/weights/w"
        val stored = document("bo", at(-9), "grams" to 3_470L, "measuredAt" to at(-9))

        fun note(
            at: Instant,
            vararg more: Any,
        ) = listOf("usedBefore") to listOf(*more, mapOf("grams" to 3_470L, "by" to "ann", "at" to at))
        val one =
            change(at(1), stored, listOf("grams"), 3_500L, path).run {
                copy(fields = fields + (listOf("measuredAt") to at(-8)) + note(at(1)))
            }
        val two =
            change(at(2), one.after, listOf("grams"), 3_600L, path).run {
                copy(fields = fields + note(at(2), mapOf("grams" to 3_470L, "by" to "ann", "at" to at(1))))
            }
        val logs = listOf(log("one", one), log("two", two)).fold(UnsavedLogs()) { all, log -> all.noted(log) }
        val again =
            logs.with("one", UnsavedLog.State.LOST).with("two", UnsavedLog.State.LOST).again("two", at(9))
        val (first, second) = again.logs.map { it.writes.single() }
        assertTrue(first.canBeWrittenOver(stored))
        assertEquals(3_470L, first.after["grams"])
        assertTrue(second.canBeWrittenOver(first.after))
        assertFalse(second.canBeWrittenOver(first.after + ("grams" to 3_550L)))
    }

    private fun UnsavedLogs.lost() = copy(logs = logs.map { it.copy(state = lost) })

    /** What the server has after each one, or null when it was overtaken. Those that were found are gone. */
    private fun UnsavedLogs.sentTo(
        server: Map<String, Map<String, Any?>?>,
    ): Pair<UnsavedLogs, Map<String, Map<String, Any?>?>> {
        var stored = server
        val ids = logs.filter { it.state == UnsavedLog.State.AGAIN }.map { it.id }
        val left =
            ids.fold(this) { all, id ->
                val log = all.logs.first { it.id == id }
                when (all.next(log, stored)) {
                    UnsavedLogs.Next.FOUND -> all.answered(log, null)
                    UnsavedLogs.Next.OVERTAKEN -> all.answered(log, UnsavedLog.State.OVERTAKEN)
                    UnsavedLogs.Next.SEND -> {
                        val anew = all.stampedAnew(id, at(60))
                        val new = anew.logs.first { it.id == id }
                        stored = stored + new.writes.map { it.path to it.copy(before = stored[it.path]).after }
                        anew.answered(new, null)
                    }
                }
            }
        return left to stored
    }

    private val eaten = listOf("entries", "ann", "eatenPercent")

    @Test
    fun `what was stored before the phone was removed is found, whichever of the two is tried again`() {
        val meal = mealWrite(at(0))
        val note = change(at(1), meal.after, eaten, 50L)
        val logs = listOf(meal, note).noted().lost()
        val server = mapOf(MEAL to note.after)
        assertEquals(UnsavedLogs() to server, logs.again("1").sentTo(server))
        val (left, stored) = logs.again("0").sentTo(server)
        assertEquals(listOf("1") to server, left.logs.map { it.id } to stored)
        assertEquals(UnsavedLogs() to server, left.again("1").sentTo(server))
    }

    @Test
    fun `what was built on something stored before the phone was removed is sent once that is found`() {
        val path = "$DOG/weights/w"
        val before = document("bo", at(-9), "grams" to 3_470L, "measuredAt" to at(-9))
        val moved = change(at(1), before, listOf("measuredAt"), at(-8), path)
        val grams = change(at(2), moved.after, listOf("grams"), 3_600L, path)
        for ((first, second) in listOf(
            moved to grams,
            mealWrite(at(0)).let { it to change(at(1), it.after, eaten, 50L) },
        )) {
            val logs = listOf(first, second).noted().lost().again("1")
            val (left, stored) = logs.sentTo(mapOf(first.path to first.after))
            assertEquals(emptyList(), left.logs)
            assertEquals(second.after + ("updatedAt" to at(60)), stored[first.path])
        }
    }

    @Test
    fun `what somebody else has stored is kept, also when my earlier change was stored before the phone was removed`() {
        val path = "$DOG/weights/w"
        val before = document("bo", at(-9), "grams" to 3_470L, "measuredAt" to at(-9))
        val moved = change(at(1), before, listOf("measuredAt"), at(-8), path)
        val grams = change(at(2), moved.after, listOf("grams"), 3_600L, path)
        val logs = listOf(moved, grams).noted().lost().again("1")
        val under = moved.copy(before = before + ("grams" to 3_550L)).after
        val since = moved.after + mapOf("grams" to 3_550L, "updatedBy" to "bo", "updatedAt" to at(9))
        for (server in listOf(under, since)) {
            val (left, stored) = logs.sentTo(mapOf(path to server))
            assertEquals(mapOf(path to server), stored)
            assertEquals(listOf("1" to UnsavedLog.State.OVERTAKEN), left.logs.map { it.id to it.state })
        }
    }

    @Test
    fun `a meal that is there is found, also when somebody else has corrected what my lost note was about`() {
        val meal = mealWrite(at(0))
        val note = change(at(1), meal.after, eaten, 50L)
        val bos = change(at(2), meal.after, eaten, 20L).after + ("updatedBy" to "bo")
        val (left, stored) =
            listOf(meal, note)
                .noted()
                .lost()
                .again("1")
                .sentTo(mapOf(MEAL to bos))
        assertEquals(mapOf(MEAL to bos), stored)
        assertEquals(listOf("1" to UnsavedLog.State.OVERTAKEN), left.logs.map { it.id to it.state })
    }

    @Test
    fun `a new weight that is there is found, also when somebody has corrected it since`() {
        val new = weight("w", at(0))
        val kept = document("ann", at(-9), "grams" to 4_100L)
        val yes = change(at(0), kept, listOf("decision"), mapOf("use" to true, "at" to at(0)), "$DOG/weights/kept")
        val logs = UnsavedLogs().noted(log("0", new, yes)).lost().again("0")
        val server = mapOf(new.path to new.after + mapOf("grams" to 5_000L, "updatedBy" to "bo"), yes.path to kept)
        assertEquals(UnsavedLogs() to server, logs.sentTo(server))
    }

    private val weightPath = "$DOG/weights/w"
    private val bosWeight = document("bo", at(-9), "grams" to 3_470L, "measuredAt" to at(-9), "createdAt" to at(-9))

    /** Chosen by Ann, with everything that these [writes] have made of the weights. */
    private fun amount(
        at: Instant,
        vararg writes: NotedWrite,
        kind: String = "amount",
    ) = NotedWrite(
        "$DOG/settings/s$at",
        NotedWrite.Kind.NEW,
        mapOf(listOf("kind") to kind, listOf("effectiveFrom") to at) + stamps("ann", at),
        beside = writes.associate { it.path to it.after },
    )

    @Test
    fun `an amount is only sent again when every weight says what it said when the amount was chosen`() {
        val moved = change(at(1), bosWeight, listOf("measuredAt"), at(-8), weightPath)
        val known = moved.after
        val others =
            listOf(
                moved.copy(before = bosWeight + ("grams" to 3_550L)).after,
                known + ("grams" to 3_550L),
                known + ("measuredAt" to at(-7)),
                known + ("createdAt" to at(-7)),
                known + ("deletedAt" to at(3)),
                known + ("decision" to mapOf("use" to false, "grams" to 3_470L)),
                known - "grams",
            )
        for (kind in listOf("amount", "adultWeight", "lifeStage")) {
            val amount = amount(at(2), moved, kind = kind)
            assertTrue(amount.isBeside(mapOf(weightPath to known)))
            for (other in others) assertFalse(amount.isBeside(mapOf(weightPath to other)), "$kind $other")
            assertFalse(amount.isBeside(emptyMap()))
            assertFalse(amount.isBeside(mapOf(weightPath to known, "$DOG/weights/new" to known)))
            assertFalse(amount.isBeside(mapOf("$DOG/weights/new" to known)))
        }
    }

    @Test
    fun `an amount is sent again when only the stamp of the weight or the notice about it is another`() {
        val amount = amount(at(2), change(at(1), bosWeight, listOf("measuredAt"), at(-8), weightPath))
        val since = amount.beside.orEmpty().getValue(weightPath) + mapOf("updatedBy" to "bo", "updatedAt" to at(9))
        assertTrue(amount.isBeside(mapOf(weightPath to since)))
        assertTrue(amount.isBeside(mapOf(weightPath to since + ("usedBefore" to listOf(noteAt(at(9)))))))
    }

    @Test
    fun `an amount from an older list is in doubt when there was a weight beside it`() {
        val amount = amount(at(2), change(at(1), bosWeight, listOf("measuredAt"), at(-8), weightPath))
        val server = amount.beside.orEmpty()
        val old = amount.copy(beside = server.mapValues { mapOf("updatedAt" to it.value["updatedAt"]) })
        assertFalse(old.isBeside(server))
        assertFalse(amount.copy(beside = null).isBeside(server))
        assertTrue(mealWrite(at(0)).isBeside(emptyMap()))
    }

    @Test
    fun `an amount follows the times of a new weight that is sent before it, also through a change of that weight`() {
        val new = weight("w", at(0))
        val moved = change(at(1), new.after, listOf("measuredAt"), at(-8), weightPath)
        val gone = change(at(2), moved.after, listOf("deletedAt"), at(2), weightPath)
        val yes = change(at(3), gone.after, listOf("decision"), mapOf("use" to true, "at" to at(3)), weightPath)
        val writes = listOf(new, moved, gone, yes)
        for (count in 1..writes.size) {
            val before = writes.take(count)
            val logs = (before + amount(at(9), before.last())).noted().lost().again("$count")
            val waiting = logs.logs.filter { it.state == UnsavedLog.State.AGAIN }
            assertEquals(count + 1, waiting.size)
            var stored: Map<String, Any?>? = null
            val sent =
                waiting.dropLast(1).fold(logs) { all, log ->
                    val anew = all.stampedAnew(log.id, at(60))
                    val write =
                        anew.logs
                            .first { it.id == log.id }
                            .writes
                            .single()
                    stored = write.copy(before = stored).after
                    anew.answered(anew.logs.first { it.id == log.id }, null)
                }
            val amount =
                sent.logs
                    .single { it.id == "$count" }
                    .writes
                    .single()
            assertTrue(amount.isBeside(mapOf(weightPath to checkNotNull(stored))), "$count")
        }
    }

    /** The new weight takes the later grams along when it is sent, but the amount was chosen before them. */
    @Test
    fun `an amount isn't sent again for a new weight that I corrected after choosing the amount`() {
        val new = weight("w", at(0))
        val amount = amount(at(1), new)
        val correction = change(at(2), new.after, listOf("grams"), 4_500L, weightPath)
        val logs = listOf(new, amount, correction).noted().lost().again("1", at(60))
        val (sent, judged) = logs.logs.map { it.writes.single() }
        assertEquals(4_500L, sent.after["grams"])
        assertFalse(judged.isBeside(mapOf(weightPath to sent.after)))
        assertTrue(judged.isBeside(mapOf(weightPath to sent.after + ("grams" to 4_000L))))
    }

    @Test
    fun `a lost restore or answer isn't sent again for grams that somebody else gave the weight under my stamp`() {
        val deleted = bosWeight + ("deletedAt" to at(-1))
        val moved = change(at(1), deleted, listOf("measuredAt"), at(-8), weightPath)
        val changes = listOf(listOf("deletedAt") to null, listOf("decision") to mapOf("use" to true, "at" to at(2)))
        for ((field, value) in changes) {
            val change = change(at(2), moved.after, field, value, weightPath)
            assertTrue(change.canBeWrittenOver(moved.after))
            assertTrue(change.canBeWrittenOver(moved.after + ("usedBefore" to listOf(noteAt(at(1))))))
            assertFalse(change.canBeWrittenOver(moved.copy(before = deleted + ("grams" to 3_550L)).after))
        }
    }

    @Test
    fun `a refused change is never taken for stored because somebody else has changed the same thing`() {
        val before = document("ann", at(0), "entries" to mapOf("ann" to entry(at(0))))
        val write = change(at(1), before, eaten, 50L)
        val logs = listOf(write).noted().lost().again("0")
        val log = logs.logs.single()

        fun next(percent: Long?) =
            logs.next(log, mapOf(MEAL to change(at(9), before, eaten, percent).after + ("updatedBy" to "bo")))
        assertTrue(log.isIn(mapOf(MEAL to change(at(9), before, eaten, 20L).after)))
        assertEquals(UnsavedLogs.Next.OVERTAKEN, next(20))
        assertEquals(UnsavedLogs.Next.OVERTAKEN, next(null))
        assertEquals(UnsavedLogs.Next.FOUND, next(50))
        assertEquals(UnsavedLogs.Next.SEND, logs.next(log, mapOf(MEAL to before)))
        assertEquals(UnsavedLogs.Next.OVERTAKEN, logs.next(log, mapOf(MEAL to null)))
    }

    @Test
    fun `a lost restore of a meal that isn't there is not taken for stored`() {
        val before = document("ann", at(0), "entries" to mapOf("ann" to entry(at(0)) + ("deletedAt" to at(0))))
        val logs = listOf(change(at(1), before, deletedAt, null)).noted().lost().again("0")

        fun next(stored: Map<String, Any?>?) = logs.next(logs.logs.single(), mapOf(MEAL to stored))
        for (stored in listOf(null, onlyBo)) assertEquals(UnsavedLogs.Next.OVERTAKEN, next(stored))
        assertEquals(UnsavedLogs.Next.SEND, next(before))
    }

    /** The list shows the meal with the grams of the correction, which the person has removed from it. */
    @Test
    fun `a stored meal doesn't go away while the list shows it with more than what was stored`() {
        val meal = mealWrite(at(0))
        val fix = change(at(1), meal.after, grams, listOf(mapOf("grams" to 70L)))
        val both = listOf(meal, fix).noted().lost()
        val server = mapOf(MEAL to meal.after)
        assertEquals(
            emptyList(),
            both
                .again("1")
                .sentTo(server)
                .first.logs,
        )
        val (left, stored) = both.without("1").again("0").sentTo(server)
        assertEquals(server, stored)
        assertEquals(listOf(UnsavedLog.State.OVERTAKEN), left.logs.map { it.state })
    }

    @Test
    fun `an answer from before somebody asked for a log once more changes nothing`() {
        val logs = listOf(mealWrite(at(0))).noted()
        val sent = logs.logs.single()
        for (state in listOf(null, lost)) {
            for (since in listOf(logs.lost(), logs.lost().again("0"))) assertEquals(since, since.answered(sent, state))
        }
        assertEquals(logs.lost(), logs.answered(sent, lost))
        assertEquals(UnsavedLogs(), logs.answered(sent, null))
        assertEquals(UnsavedLogs(), logs.without("0").answered(sent, lost))
    }

    @Test
    fun `no two of my changes get the same time when they are sent again, also with a clock that stands still`() {
        val path = "$DOG/weights/w"
        val before = document("bo", at(-9), "grams" to 3_470L, "measuredAt" to at(-9))
        val moved = change(at(1), before, listOf("measuredAt"), at(-8), path)
        val grams = change(at(2), moved.after, listOf("grams"), 3_600L, path)
        val (left, stored) =
            listOf(moved, grams)
                .noted()
                .lost()
                .again("1")
                .sentTo(mapOf(path to before))
        assertEquals(emptyList(), left.logs)
        assertEquals(3_600L to at(60).plusNanos(1_000), stored[path]?.let { it["grams"] to it["updatedAt"] })
    }

    @Test
    fun `what a lost change was built on follows the new document that is sent again`() {
        val new = weight("w", at(0))
        val correction = change(at(1), new.after, listOf("grams"), 4_200L, new.path)
        val logs =
            UnsavedLogs()
                .noted(log("new", new))
                .noted(log("correction", correction))
                .with("new", UnsavedLog.State.LOST)
                .with("correction", UnsavedLog.State.LOST)
                .again("correction", at(9))
        val (sentNew, sentCorrection) = logs.logs.map { it.writes.single() }
        assertEquals(sentNew.after, sentCorrection.before)
        assertTrue(sentCorrection.canBeWrittenOver(sentNew.after))
    }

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
        val beside = mapOf("$DOG/weights/a" to first.writes.single().after)
        val second = log("second", weight("b", at(1), beside = beside), state = lost)
        val again = UnsavedLogs(listOf(first, second)).again("second", at(60)).logs
        assertTrue(again.all { it.isWaiting })
        val (sent, judged) = again.map { it.writes.single() }
        assertEquals(at(60), sent.after["createdAt"])
        assertEquals<Map<String, Any?>?>(mapOf("$DOG/weights/a" to sent.after), judged.beside)
        assertTrue(judged.isBeside(mapOf("$DOG/weights/a" to sent.after)))
    }

    private fun meal(
        slot: String,
        at: Instant,
    ) = mealWrite(at).copy(path = "$DOG/meals/2026-12-28_$slot")

    @Test
    fun `logs that never left the phone are all told about, until the same meal is logged`() {
        val breakfast = log("breakfast", meal("a", at(0)))
        val lunch = log("lunch", meal("b", at(1)))
        val both = UnsavedLogs().neverSent(breakfast).neverSent(lunch)
        assertEquals(listOf("breakfast", "lunch"), both.told("ann").map { it.log.id })
        assertTrue(both.told("ann").all { it.reason == ToldLog.Reason.LOST })
        assertFalse(both.hasWaiting)
        assertEquals(both, both.neverSent(breakfast))

        val again = both.noted(log("again", meal("a", at(2))))
        assertEquals(listOf("lunch"), again.told("ann").map { it.log.id })
        val twice = both.neverSent(log("twice", meal("a", at(2))))
        assertEquals(listOf("lunch", "twice"), twice.told("ann").map { it.log.id })
    }

    @Test
    fun `a log that never left the phone replaces nothing that is still on its way`() {
        val sent = log("sent", mealWrite(at(0)))
        val undo = log("undo", change(at(1), sent.writes.single().after, deletedAt, at(1)))
        val logs = UnsavedLogs(listOf(sent)).neverSent(undo).logs
        assertEquals(sent, logs.first())
        assertTrue(logs.first().isWaiting)
        assertEquals(UnsavedLog.State.LOST, logs.last().state)
        val lost = UnsavedLogs(listOf(sent.copy(state = UnsavedLog.State.LOST)))
        assertEquals(listOf("later"), lost.neverSent(log("later", mealWrite(at(5)))).logs.map { it.id })

        val again = log("again", weight("w", at(5)))
        val waiting = UnsavedLogs(listOf(log("first", weight("w", at(0)))))
        assertEquals(listOf("first", "again"), waiting.neverSent(again).logs.map { it.id })
        assertEquals(listOf("again"), waiting.noted(again).logs.map { it.id })
    }

    @Test
    fun `a log that never left the phone can be sent again, but not over what somebody has written since`() {
        val logs = UnsavedLogs().neverSent(log("meal", mealWrite(at(0)))).again("meal", at(9))
        val again = logs.logs.single()
        assertEquals(UnsavedLog.State.AGAIN, again.state)
        assertTrue(again.canBeWrittenOver(mapOf(MEAL to null)))
        val bos = document("bo", at(3), "date" to "2026-12-28", "entries" to mapOf("bo" to entry(at(3))))
        assertTrue(again.canBeWrittenOver(mapOf(MEAL to bos)))
        val anns = document("ann", at(3), "date" to "2026-12-28", "entries" to mapOf("ann" to entry(at(3))))
        assertFalse(again.canBeWrittenOver(mapOf(MEAL to anns)))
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
    fun `a log from a household that the phone lost stays there after a second removal`() {
        val logs = UnsavedLogs(listOf(log("x", weight("w", at(0)), state = lost)))
        val twice =
            logs
                .removed(RemovedFrom("ann", "home"), emptySet())
                .removed(RemovedFrom("ann", "other"), emptySet())
        assertEquals(ToldLog.Reason.REMOVED, twice.told("ann").single().reason)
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
        assertEquals(listOf("w"), removed.told("ann").map { it.log.id })
        assertEquals(setOf(from), removed.removedFrom)
        assertTrue(logs.removed(from, emptySet()).hasWaiting)
    }

    @Test
    fun `what cannot be read may be waiting, and nothing but a person's yes removes it`() {
        val from = RemovedFrom("ann", "home")
        val unknown = UnknownLog("x", dogName = "Ada")
        val logs = UnsavedLogs().finding(unknown)
        val changed =
            logs
                .noted(log("w", weight("w", at(0))))
                .with("w", UnsavedLog.State.LOST)
                .again("w", at(1))
                .neverSent(log("v", weight("v", at(2))))
                .removed(from, setOf("w"))
                .without("w")
        assertEquals(listOf(unknown), changed.unknown)
        assertEquals(listOf("v"), changed.told("ann").map { it.log.id })
        assertTrue(changed.hasWaiting)
        assertFalse(changed.isWaitingFor("ann", "home"))
        assertFalse(changed.without("x").hasWaiting)
    }

    @Test
    fun `what says nothing about itself is one, and what does is kept apart`() {
        val named = UnknownLog("x", dogName = "Ada")
        val logs = listOf(UnknownLog("a"), named, UnknownLog("b"), named).fold(UnsavedLogs(), UnsavedLogs::finding)
        assertEquals(listOf(named, UnknownLog("a\nb")), logs.unknown)
    }

    private val refusal =
        NotedWrite(
            "$DOG/weights/w",
            NotedWrite.Kind.CHANGE,
            mapOf(
                listOf("decision") to mapOf("use" to false, "grams" to 3_900L, "by" to "ann", "at" to at(1)),
                listOf("usedBefore") to listOf(mapOf("grams" to 3_900L, "by" to "ann", "at" to at(1))),
            ) + stamps("ann", at(1)),
            document("ann", at(0), "grams" to 3_900L, "usedBefore" to emptyList<Any>()),
        )

    @Test
    fun `what was in use before says nothing about whether a change of a weight arrived`() {
        val newer = document("bo", at(2), "grams" to 3_900L, "decision" to refusal.after["decision"])
        assertTrue(refusal.isIn(newer + ("usedBefore" to emptyList<Any>())))
        assertTrue(refusal.isIn(newer))
        val refused = document("bo", at(2), "grams" to 4_000L, "usedBefore" to refusal.after["usedBefore"])
        assertFalse(refusal.isIn(refused))
    }

    @Test
    fun `trying again gives what was in use before the new time, also in the change that followed`() {
        val lost = UnsavedLog.State.LOST
        val earlier = mapOf("grams" to 3_700L, "by" to "bo", "at" to at(-60))
        val first = refusal.copy(fields = refusal.fields + (listOf("usedBefore") to listOf(earlier, noteAt(at(1)))))
        val second =
            NotedWrite(
                refusal.path,
                NotedWrite.Kind.CHANGE,
                mapOf(
                    listOf("grams") to 3_600L,
                    listOf("usedBefore") to listOf(earlier, noteAt(at(1)), noteAt(at(2))),
                ) + stamps("ann", at(2)),
                first.after,
            )
        val later = at(600)
        val sent = UnsavedLogs(listOf(log("first", first, state = lost), log("second", second, state = lost)))
        val logs = sent.again("second", later).logs
        val times =
            logs
                .last()
                .writes
                .single()
                .fields
                .getValue(listOf("usedBefore")) as List<*>
        assertEquals(listOf(at(-60), later, later.plusNanos(1_000)), times.map { (it as Map<*, *>)["at"] })
        val only = UnsavedLogs(listOf(log("first", first, state = lost))).again("first", later).logs.single()
        assertEquals(
            listOf(earlier, noteAt(later)),
            only.writes.single().fields[listOf("usedBefore")],
        )
    }

    private val note = listOf("usedBefore")

    private fun NotedWrite.with(vararg more: Pair<FieldPath, Any?>) = copy(fields = fields + more)

    @Test
    fun `a lost new document is gone once the same form is saved again, with all that was stored with it`() {
        val dog = weight("dog", at(0)).copy(path = DOG)
        val lost = log("lost", dog, weight("first", at(0)), state = UnsavedLog.State.LOST)
        val other = log("other", weight("other", at(1)), state = UnsavedLog.State.LOST)
        val again = log("again", dog.copy(fields = dog.fields + stamps("ann", at(5))), weight("second", at(5)))
        assertEquals(listOf("other", "again"), UnsavedLogs(listOf(lost, other)).noted(again).logs.map { it.id })
    }

    @Test
    fun `a lost log is gone once the same thing is done again, whatever it noted about the weight in use`() {
        val again = change(at(5), refusal.before.orEmpty(), listOf("decision"), mapOf("use" to false, "at" to at(5)))
        val lost = UnsavedLogs(listOf(log("lost", refusal, state = UnsavedLog.State.LOST)))
        val logs = lost.noted(log("again", again.copy(path = refusal.path))).logs
        assertEquals(listOf("again"), logs.map { it.id })
        assertFalse(
            note in
                logs
                    .single()
                    .writes
                    .single()
                    .fields,
        )
    }

    @Test
    fun `a log that replaces a waiting one it was built on takes over its note`() {
        val yes = change(at(5), refusal.after, listOf("decision"), mapOf("use" to true, "at" to at(5)), refusal.path)
        val logs = UnsavedLogs().noted(log("first", refusal)).noted(log("second", yes)).logs
        assertEquals(listOf("second"), logs.map { it.id })
        assertEquals(
            refusal.fields[note],
            logs
                .single()
                .writes
                .single()
                .fields[note],
        )
    }

    @Test
    fun `trying only the first of two logs again sends its own note and not the newer one`() {
        val lost = UnsavedLog.State.LOST
        val new = weight("w", at(1)).with(note to listOf(noteAt(at(1))))
        val moved = change(at(2), new.after, listOf("grams"), 3_600L, new.path)
        val fix = moved.with(note to listOf(noteAt(at(1)), noteAt(at(2))))
        val both =
            UnsavedLogs()
                .noted(log("one", new))
                .noted(log("two", fix))
                .with("one", lost)
                .with("two", lost)
        val sent =
            both
                .again("one", at(60))
                .logs
                .first()
                .writes
                .single()
        assertEquals(3_600L, sent.after["grams"])
        assertEquals(listOf(noteAt(at(60))), sent.after["usedBefore"])

        val change = refusal.with(note to listOf(noteAt(at(1))))
        val later = change(at(2), change.after, note, listOf(noteAt(at(1)), noteAt(at(2))), change.path)
        val changes = UnsavedLogs().noted(log("one", change)).noted(log("two", later)).with("one", lost)
        assertEquals(
            listOf(noteAt(at(60))),
            changes
                .again("one", at(60))
                .logs
                .first()
                .writes
                .single()
                .fields[note],
        )
    }

    @Test
    fun `a note that was taken over gets a new time too, or a change sent days later would be told to nobody`() {
        val lost = UnsavedLog.State.LOST
        val yes = change(at(60), refusal.after, listOf("decision"), mapOf("use" to true, "at" to at(60)), refusal.path)
        val moved = change(at(70), yes.after, listOf("grams"), 3_600L, refusal.path)
        val list = listOf(noteAt(at(1)), noteAt(at(70)))
        val logs =
            UnsavedLogs()
                .noted(log("no", refusal))
                .noted(log("yes", yes))
                .noted(log("moved", moved.with(note to list)))
                .with("yes", lost)
                .with("moved", lost)
        val later = at(3 * 24 * 60)
        val sent = logs.again("yes", later).logs.map { it.writes.single().fields[note] }
        assertEquals(listOf(listOf(noteAt(later)), listOf(noteAt(later), noteAt(at(70)))), sent)
        val once = logs.again("yes", later).with("yes", lost).again("yes", later.plusSeconds(60))
        assertEquals(
            listOf(noteAt(later.plusSeconds(60))),
            once.logs
                .first()
                .writes
                .single()
                .fields[note],
        )
    }

    private fun noteAt(at: Instant) = mapOf("grams" to 3_900L, "by" to "ann", "at" to at)

    private companion object {
        const val DOG = "households/home/dogs/dog"
        const val MEAL = "$DOG/meals/2026-12-28_c"
    }
}
