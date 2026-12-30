package logre.app.data

import com.google.firebase.Timestamp
import logre.app.with
import logre.domain.event.Event
import logre.domain.event.Exercise
import logre.domain.event.ExerciseKind
import logre.domain.event.Sleep
import logre.domain.event.Stool
import logre.domain.event.Toilet
import logre.domain.event.Treat
import logre.domain.event.TreatFood
import logre.domain.event.possible
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventFromFirestoreTest {
    private val at = Instant.parse("2026-12-28T12:10:00Z")
    private val trip =
        Event("id", at, "bo", Toilet(pee = true, poop = true, stool = Stool.SOFT), at, "bo", note = "By the gate")
    private val stamps = mapOf("updatedBy" to "bo", "updatedAt" to Timestamp(at))

    /** Firestore gives every whole number back as a Long. */
    private fun Event.stored(): Map<String, Any?> {
        val details = fields().getValue("details") as Map<*, *>
        return fields() + stamps + ("details" to details.mapValues { (it.value as? Int)?.toLong() ?: it.value })
    }

    private fun Event.read() = eventFrom(id, stored())

    private fun Event.corrected(change: Toilet.() -> Toilet) = copy(details = (details as Toilet).change())

    @Test
    fun `everything in a trip is read back the same`() {
        for (stool in Stool.entries + null) {
            for (accident in listOf(true, false)) {
                val whole = trip.copy(details = Toilet(pee = false, poop = true, accident, stool), deletedAt = at)
                assertEquals(whole, whole.read())
            }
        }
        val bare = trip.copy(details = Toilet(pee = false, poop = false), note = null)
        assertEquals(bare, bare.read())
        assertTrue("stool" !in (bare.fields().getValue("details") as Map<*, *>))
    }

    @Test
    fun `what this version can't read is no trip`() {
        val stored = trip.fields() + stamps
        val details = stored["details"] as Map<*, *>
        for (wrong in listOf(
            stored + ("type" to "swim"),
            stored - "startedAt",
            stored + ("details" to details - "pee"),
            stored + ("details" to details + ("stool" to "green")),
        )) {
            assertNull(eventFrom("id", wrong))
        }
        assertNotNull(eventFrom("id", stored))
    }

    @Test
    fun `a correction stores only what differs`() {
        fun fields(after: Event) =
            trip
                .changesTo(after)
                .keys
                .map { it.joinToString(".") }
                .toSet()
        assertEquals(emptySet(), fields(trip))
        assertEquals(setOf("startedAt"), fields(trip.copy(startedAt = at.minusSeconds(60))))
        assertEquals(setOf("details.accident"), fields(trip.corrected { copy(accident = true) }))
        assertEquals(setOf("doneBy", "note"), fields(trip.copy(doneBy = "ann", note = null)))
        assertEquals(setOf("deletedAt"), fields(trip.copy(deletedAt = at)))
        assertEquals(
            setOf("details.pee", "details.poop", "details.accident", "details.stool"),
            fields(trip.corrected { copy(poop = false, stool = null) }),
        )
    }

    /** Ann says that it was only pee, and Bo that nothing happened. One of them counts, and never only poo. */
    @Test
    fun `two answers to what happened never become a third`() {
        val onlyPee = trip.changesTo(trip.corrected { copy(poop = false, stool = null) })
        val nothing = trip.changesTo(trip.corrected { copy(pee = false, poop = false, stool = null) })
        val toilets = listOf(onlyPee + nothing, nothing + onlyPee).map { trip.with(it, "ann", at).details }
        assertEquals(listOf(Toilet(pee = false, poop = false), Toilet(pee = true, poop = false)), toilets)
    }

    @Test
    fun `two corrections never become something that can't have happened`() {
        val answers =
            listOf(
                Toilet(pee = false, poop = false),
                Toilet(pee = true, poop = false),
                Toilet(pee = true, poop = true, accident = true, stool = Stool.SOFT),
                Toilet(pee = true, poop = true, stool = Stool.LOOSE),
                Toilet(pee = false, poop = true, accident = true),
            )
        for (first in answers) {
            for (second in answers) {
                val changes = listOf(first, second).map { trip.changesTo(trip.copy(details = it)) }
                val made = changes.fold(trip) { event, change -> event.with(change, "bo", at) }.details as Toilet
                assertEquals(made.possible(), made, "$first, then $second")
            }
        }
    }

    @Test
    fun `a trip that one deletes and another corrects stays deleted, and undo brings the correction back`() {
        val deleting = trip.changesTo(trip.copy(deletedAt = at))
        val correcting = trip.changesTo(trip.copy(note = "By the door"))
        for (all in listOf(listOf(deleting, correcting), listOf(correcting, deleting))) {
            val now = all.fold(trip) { event, changes -> event.with(changes, "bo", at) }
            assertTrue(now.deleted)
            assertEquals("By the door", now.note)
            val restored = now.with(now.changesTo(now.copy(deletedAt = null)), "ann", at)
            assertEquals(trip.copy(note = "By the door", updatedBy = "ann"), restored)
        }
    }

    private val nap = Event("id", at, "bo", Sleep, at, "bo")

    @Test
    fun `everything in a nap and an activity is read back the same`() {
        val over = nap.copy(endedAt = at.plusSeconds(60), note = "Sofa")
        for (event in listOf(nap, over) + ExerciseKind.entries.map { over.copy(details = Exercise(it)) }) {
            assertEquals(event, event.read())
        }
        assertTrue("endedAt" !in nap.fields())
        assertEquals(emptyMap<String, Any>(), nap.fields()["details"])
        assertNull(eventFrom("id", over.stored() + ("type" to "activity")))
    }

    @Test
    fun `to end a nap stores only the end, so that a correction by somebody else survives`() {
        val ended = nap.changesTo(nap.copy(endedAt = at.plusSeconds(60)))
        assertEquals(setOf(listOf("endedAt")), ended.keys)
        val started = nap.changesTo(nap.copy(startedAt = at.minusSeconds(60)))
        for (all in listOf(ended + started, started + ended)) {
            val now = nap.with(all, "ann", at)
            assertEquals(at.minusSeconds(60) to at.plusSeconds(60), now.startedAt to now.endedAt)
        }
        val over = nap.copy(endedAt = at)
        assertEquals(mapOf(listOf("endedAt") to null), over.changesTo(nap))
        assertNull(over.with(over.changesTo(nap), "ann", at).endedAt)
    }

    private val given = trip.copy(details = Treat("Dry test", 46, TreatFood("dry", 12)))

    @Test
    fun `everything in a treat is read back the same, and a treat without a food names none`() {
        val chew = trip.copy(details = Treat("Chew", 0), deletedAt = at)
        for (treat in listOf(given, chew)) assertEquals(treat, treat.read())
        assertEquals(setOf("name", "kcal"), (chew.fields().getValue("details") as Map<*, *>).keys)
    }

    @Test
    fun `a treat that this version can't read is no treat`() {
        val stored = given.stored()
        val details = stored["details"] as Map<*, *>
        for (wrong in listOf(
            details - "kcal",
            details - "name",
            details - "grams",
            details + ("kcal" to 6_000L),
            details + ("grams" to 0L),
        )) {
            assertNull(eventFrom("id", stored + ("details" to wrong)))
        }
        assertNotNull(eventFrom("id", stored))
    }

    @Test
    fun `a correction of what was given stores all of it, so that two never become a third`() {
        val whole = setOf("details.name", "details.kcal", "details.foodId", "details.grams")
        val chew = given.changesTo(given.copy(details = Treat("Chew", 45)))
        assertEquals(whole, chew.keys.map { it.joinToString(".") }.toSet())
        assertEquals(
            setOf("note"),
            given
                .changesTo(given.copy(note = "x"))
                .keys
                .map { it.joinToString(".") }
                .toSet(),
        )
        val more = given.changesTo(given.copy(details = Treat("Dry test", 91, TreatFood("dry", 24))))
        val made = listOf(chew + more, more + chew).map { given.with(it, "ann", at).details }
        assertEquals(listOf<Any>(Treat("Dry test", 91, TreatFood("dry", 24)), Treat("Chew", 45)), made)
    }
}
