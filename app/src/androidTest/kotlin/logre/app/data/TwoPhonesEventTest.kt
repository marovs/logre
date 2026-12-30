package logre.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.newSettings
import logre.domain.event.Event
import logre.domain.event.Stool
import logre.domain.event.Toilet
import logre.domain.event.sleepNow
import logre.domain.unsaved.ToldLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class TwoPhonesEventTest {
    @get:Rule
    val phones = Phones()

    private val now = AppClock().instant().truncatedTo(ChronoUnit.MILLIS)
    private val from = now - Duration.ofDays(2)

    private class Person(
        val phone: Phone,
        val session: Session,
    ) {
        val events = phone.events()

        suspend fun change(
            trip: Event,
            change: Event.() -> Event,
        ) = events.correct(session, "dog", trip, trip.change())
    }

    private fun test(block: suspend CoroutineScope.(ann: Person, bo: Person) -> Unit) =
        runBlocking {
            withTimeout(60.seconds) {
                val ann = phones.start()
                val bo = phones.start()
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), AppClock()).found("Test")
                Admin.setMember(session.householdId, bo.uid, "active")
                block(Person(ann, session), Person(bo, session.copy(uid = bo.uid)))
            }
        }

    private fun Person.read(dogId: String = "dog") =
        events.observe(session, dogId, from).mapNotNull { read ->
            read.value?.let { Observed(it, read.sent, read.current, read.incomplete) }
        }

    private suspend fun Person.seen(
        dogId: String = "dog",
        until: (Observed<List<Event>>) -> Boolean = { it.sent && it.current },
    ) = read(dogId).first(until).value

    private suspend fun Person.log(
        id: String,
        at: Instant = now,
    ) = Samples
        .trip(id, at, Toilet(pee = true, poop = true, stool = Stool.SOFT), by = session.uid, note = "Gate")
        .also { events.add(session, "dog", it) }

    @Test
    fun aTripShowsOfflineAndReachesTheOtherPhoneOnTheSameDog() =
        test { ann, bo ->
            ann.phone.firestore
                .disableNetwork()
                .await()
            val log = async { ann.log("trip") }
            val offline = ann.read().first { it.value.isNotEmpty() }
            assertFalse(offline.sent)
            assertFalse(offline.current)
            ann.phone.firestore
                .enableNetwork()
                .await()
            val trip = log.await()
            val seen = bo.seen { it.current && it.value.isNotEmpty() }.single()
            assertEquals(trip.copy(updatedAt = seen.updatedAt), seen)
            assertEquals(emptyList<Event>(), bo.seen("another"))
        }

    @Test
    fun aTripThatOneDeletesAndTheOtherCorrectsOfflineStaysDeletedAndComesBackCorrected() =
        test { ann, bo ->
            val trip = ann.log("trip")
            bo.seen { it.current && it.value.isNotEmpty() }
            bo.phone.firestore
                .disableNetwork()
                .await()
            val correction = async { bo.change(trip) { copy(note = "Door", startedAt = now.minusSeconds(600)) } }
            bo.seen { it.value.single().note == "Door" }
            ann.change(trip) { copy(deletedAt = now) }
            bo.phone.firestore
                .enableNetwork()
                .await()
            correction.await()

            val deleted = ann.seen { it.current && it.value.single().note == "Door" }.single()
            assertTrue(deleted.deleted)
            ann.change(deleted) { copy(deletedAt = null) }
            val restored = bo.seen { it.current && !it.value.single().deleted }.single()
            assertEquals("Door" to now.minusSeconds(600), restored.note to restored.startedAt)
            assertEquals(trip.details, restored.details)
        }

    @Test
    fun aNapThatBothStartOfflineShowsTwiceUntilOneIsDeleted() =
        test { ann, bo ->
            for (person in listOf(ann, bo)) {
                person.phone.firestore
                    .disableNetwork()
                    .await()
            }
            val started =
                listOf(ann, bo).map { person ->
                    val nap = Samples.nap(person.session.uid, now, by = person.session.uid)
                    async { person.events.add(person.session, "dog", nap) }
                }
            for (person in listOf(ann, bo)) person.seen { it.value.size == 1 }
            for (person in listOf(ann, bo)) {
                person.phone.firestore
                    .enableNetwork()
                    .await()
            }
            started.awaitAll()
            for (person in listOf(ann, bo)) {
                val naps = person.seen { it.sent && it.current && it.value.size == 2 }
                assertEquals(2, naps.sleepNow(now).asleep.size)
            }
            val anns = ann.seen().single { it.id == ann.session.uid }
            bo.change(anns) { copy(deletedAt = now) }
            val left = ann.seen { it.current && it.value.any(Event::deleted) }
            assertEquals(listOf(bo.session.uid), left.sleepNow(now).asleep.map { it.event.id })
        }

    @Test
    fun aStartThatIsAfterTheEndSomebodyElseHasStoredIsRefusedAndToldAbout() =
        test { ann, bo ->
            val nap = Samples.nap("nap", now.minusSeconds(3_600), by = ann.session.uid)
            ann.events.add(ann.session, "dog", nap)
            bo.seen { it.current && it.value.isNotEmpty() }
            bo.phone.firestore
                .disableNetwork()
                .await()
            val late = async { runCatching { bo.change(nap) { copy(startedAt = now.minusSeconds(60)) } } }
            bo.seen { it.value.single().startedAt == now.minusSeconds(60) }
            ann.change(nap) { copy(endedAt = now.minusSeconds(600)) }
            bo.phone.firestore
                .enableNetwork()
                .await()
            assertTrue(late.await().isFailure)
            val told =
                bo.phone.writes
                    .observe()
                    .first { it.logs.isNotEmpty() }
                    .logs
                    .single()
            assertEquals(ToldLog.Reason.LOST, told.reason)
            val stored = ann.seen().single()
            assertEquals(nap.startedAt to now.minusSeconds(600), stored.startedAt to stored.endedAt)
        }

    /** What an app from before sleep and activity sees of them. */
    @Test
    fun anEventOfATypeThatThisAppDoesNotKnowLeavesTheRestAsCertain() =
        test { ann, _ ->
            ann.log("trip")
            Admin.setEvent(ann.session.householdId, "dog", "swim", now)
            val seen =
                ann.phone.firestore
                    .collection("households/${ann.session.householdId}/dogs/dog/events")
                    .get()
                    .await()
            assertEquals(2, seen.size())
            val read = ann.read().first { it.sent && it.current }
            assertEquals(listOf("trip"), read.value.map { it.id })
            assertFalse(read.incomplete)
        }

    @Test
    fun anOldTripIsReadAfterItWasDeletedButNotBefore() =
        test { ann, bo ->
            val old = ann.log("old", at = now - Duration.ofDays(9))
            assertEquals(emptyList<Event>(), bo.seen())
            ann.change(old) { copy(deletedAt = now) }
            assertEquals("old", bo.seen { it.current && it.value.isNotEmpty() }.single().id)
        }

    @Test
    fun aTripThatIsRefusedAfterATimeOfflineIsToldAbout() =
        test { ann, bo ->
            bo.phone.firestore
                .disableNetwork()
                .await()
            val log = async { runCatching { bo.log("trip") } }
            bo.seen { it.value.isNotEmpty() }
            Admin.setMember(ann.session.householdId, bo.session.uid, "removed")
            bo.phone.firestore
                .enableNetwork()
                .await()
            assertTrue(log.await().isFailure)
            val told =
                bo.phone.writes
                    .observe()
                    .first { it.logs.isNotEmpty() }
                    .logs
                    .single()
            assertEquals(ToldLog.Reason.REMOVED, told.reason)
            assertEquals(emptyList<Event>(), ann.seen())
        }
}
