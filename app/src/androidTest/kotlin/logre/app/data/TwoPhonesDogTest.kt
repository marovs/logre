package logre.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.newSettings
import logre.domain.dog.AdultWeight
import logre.domain.dog.Dog
import logre.domain.dog.DogDraft
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Sex
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import logre.domain.dog.WeightOutcome
import logre.domain.dog.changeDog
import logre.domain.dog.changeWeight
import logre.domain.dog.check
import logre.domain.dog.decided
import logre.domain.dog.question
import logre.domain.dog.toDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds

/** The conflicts are numbered as in docs/data-model.md. */
@RunWith(AndroidJUnit4::class)
class TwoPhonesDogTest {
    @get:Rule
    val phones = Phones()

    private val now = Instant.now().truncatedTo(ChronoUnit.MILLIS)
    private val dog = Dog("dog", "Test", LocalDate.now().minusWeeks(14), Sex.FEMALE, createdAt = daysAgo(14))

    private fun daysAgo(days: Long) = now.minus(days, ChronoUnit.DAYS)

    private fun weight(
        id: String,
        grams: Int,
        measuredAt: Instant,
    ) = Weight(id, grams, measuredAt, createdAt = measuredAt)

    private class Side(
        val phone: Phone,
        val session: Session,
    ) {
        /** Each change is stamped with the time it is about, so that the order does not depend on the test's speed. */
        fun dogs(at: Instant = AppClock().instant()) = phone.dogs(Clock.fixed(at, session.timeZone))

        @OptIn(ExperimentalCoroutinesApi::class)
        private fun records() =
            dogs()
                .observeDogs(session)
                .filter { it.value.isNotEmpty() }
                .flatMapLatest { list ->
                    dogs().observeRecord(session, list.value.single()).map {
                        it.copy(sent = it.sent && list.sent, current = it.current && list.current)
                    }
                }

        suspend fun record(until: (DogRecord) -> Boolean = { true }): DogRecord =
            records().first { until(it.value) }.value

        suspend fun synced(until: (DogRecord) -> Boolean): DogRecord =
            records().first { it.sent && it.current && until(it.value) }.value

        suspend fun change(
            weight: Weight,
            at: Instant = AppClock().instant(),
        ): WeightChange {
            val change = checkNotNull(record().changeWeight(weight))
            dogs(at).change(session, "dog", change)
            return change
        }
    }

    private suspend fun Side.offline() = phone.firestore.disableNetwork().await()

    private suspend fun Side.online() = phone.firestore.enableNetwork().await()

    private fun test(block: suspend CoroutineScope.(Side, Side) -> Unit) =
        runBlocking {
            withTimeout(60.seconds) {
                val ann = phones.start()
                val bo = phones.start()
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), AppClock()).found("Test")
                Admin.setMember(session.householdId, bo.uid, "active")
                block(Side(ann, session), Side(bo, session.copy(uid = bo.uid)))
            }
        }

    private suspend fun Side.add(first: Weight) =
        dogs(first.createdAt).add(session, dog, listOf(AdultWeight(7_000, 9_000), LifeStage.Puppy), first)

    private fun DogRecord.used() = review?.inUse?.grams

    @Test
    fun aNewHouseholdHasNoDogsAndOneAddedOfflineArrivesWhole() =
        test { ann, bo ->
            assertEquals(
                emptyList<Dog>(),
                ann
                    .dogs()
                    .observeDogs(ann.session)
                    .first { it.current }
                    .value,
            )
            ann.offline()
            val adding = async { ann.add(weight("first", 4_000, daysAgo(7))) }
            assertEquals(4_000, ann.record { it.used() != null }.used())
            assertFalse(
                ann
                    .dogs()
                    .observeDogs(ann.session)
                    .first()
                    .sent,
            )
            ann.online()
            adding.await()
            val seen = bo.synced { it.used() != null }
            assertEquals(4_000, seen.used())
            assertEquals(AdultWeight(7_000, 9_000), seen.adultWeight)
            assertEquals(LifeStage.Puppy, seen.lifeStage)
            val added = seen.dog.createdAt
            assertEquals(dog.copy(createdAt = added, changedAt = added, changedBy = ann.session.uid), seen.dog)
        }

    @Test
    fun conflict2_twoWeightsLoggedOfflineNeverLowerTheWeightInUse() =
        test { ann, bo ->
            ann.add(weight("first", 4_000, daysAgo(7)))
            bo.synced { it.used() == 4_000 }
            ann.synced { it.used() == 4_000 }
            ann.offline()
            bo.offline()
            val logs =
                listOf(
                    async { ann.change(weight("ann", 4_300, daysAgo(1)), daysAgo(1)) },
                    async {
                        bo.change(
                            weight("bo", 4_100, daysAgo(1).plusSeconds(3600)),
                            daysAgo(1).plusSeconds(3600),
                        )
                    },
                )
            assertEquals(4_100, bo.record { it.weights.size == 2 }.used())
            ann.record { it.weights.size == 2 }
            ann.online()
            bo.online()
            logs.awaitAll()
            for (side in listOf(ann, bo)) {
                val seen = side.synced { it.weights.size == 3 }
                assertEquals(4_300, seen.used())
                assertEquals(WeightOutcome.HELD_LOWER, seen.review?.question?.outcome)
            }
        }

    @Test
    fun conflict3_aWeightAndASettingChangedOfflineBothApply() =
        test { ann, bo ->
            ann.add(weight("first", 4_000, daysAgo(7)))
            bo.synced { it.used() == 4_000 }
            ann.synced { it.used() == 4_000 }
            ann.offline()
            bo.offline()
            val writes =
                listOf(
                    async { ann.change(weight("new", 4_300, daysAgo(1))) },
                    async { bo.dogs().addSetting(bo.session, "dog", AdultWeight(8_000, 10_000)) },
                )
            ann.record { it.weights.size == 2 }
            bo.record { it.settings.size == 3 }
            ann.online()
            bo.online()
            writes.awaitAll()
            for (side in listOf(ann, bo)) {
                val seen = side.synced { it.weights.size == 2 && it.settings.size == 3 }
                assertEquals(4_300, seen.used())
                assertEquals(AdultWeight(8_000, 10_000), seen.adultWeight)
            }
        }

    @Test
    fun conflict5_aYesToAWeightCorrectedOnAnotherPhoneLapses() =
        test { ann, bo ->
            ann.add(weight("first", 4_300, daysAgo(7)))
            ann.change(weight("low", 3_900, daysAgo(1)), daysAgo(1))
            for (side in listOf(ann, bo)) side.synced { it.weights.size == 2 }
            val low = ann.record { it.weights.size == 2 }.weights.first { it.id == "low" }
            ann.offline()
            bo.offline()
            val writes =
                listOf(
                    async { ann.change(low.copy(grams = 4_100)) },
                    async { bo.change(low.decided(true)) },
                )
            assertEquals(3_900, bo.record { it.used() == 3_900 }.used())
            ann.record { record -> record.weights.any { it.grams == 4_100 } }
            ann.online()
            bo.online()
            writes.awaitAll()
            for (side in listOf(ann, bo)) {
                val seen = side.synced { record -> record.weights.any { it.grams == 4_100 && it.decision != null } }
                assertEquals(4_300, seen.used())
                assertEquals(
                    "low",
                    seen.review
                        ?.question
                        ?.weight
                        ?.id,
                )
            }
        }

    @Test
    fun correctingTheOlderWeightOfflineConfirmsTheOneInUseInTheSameWrite() =
        test { ann, bo ->
            ann.add(weight("old", 3_400, daysAgo(14)))
            ann.change(weight("used", 4_800, daysAgo(1)), daysAgo(1))
            val before = ann.synced { it.used() == 4_800 }
            ann.offline()
            val correcting = async { ann.change(before.weights.first { it.id == "old" }.copy(grams = 2_500)) }
            val offline = ann.record { record -> record.weights.any { it.grams == 2_500 } }
            assertEquals(4_800, offline.used())
            assertEquals(true, offline.review?.inUse?.use)
            ann.online()
            assertEquals(WeightOutcome.HELD_UNUSUAL_GAIN, correcting.await().ask)
            val seen = bo.synced { record -> record.weights.any { it.grams == 2_500 } }
            assertEquals(4_800, seen.used())
            assertNull(seen.review?.question)
        }

    @Test
    fun aDeletedWeightKeepsAnotherPersonsCorrectionAndComesBackWithIt() =
        test { ann, bo ->
            ann.add(weight("first", 4_000, daysAgo(7)))
            ann.change(weight("new", 4_300, daysAgo(1)), daysAgo(1))
            val shown = ann.synced { it.weights.size == 2 }.weights.first { it.id == "new" }
            bo.synced { it.weights.size == 2 }
            ann.offline()
            bo.offline()
            val writes =
                listOf(
                    async { ann.change(shown.copy(deleted = true)) },
                    async { bo.change(shown.copy(grams = 4_400)) },
                )
            assertEquals(4_000, ann.record { it.used() == 4_000 }.used())
            bo.record { it.used() == 4_400 }
            ann.online()
            bo.online()
            writes.awaitAll()
            val merged = ann.synced { record -> record.weights.any { it.deleted && it.grams == 4_400 } }
            assertEquals(4_000, merged.used())
            ann.change(merged.weights.first { it.deleted }.copy(deleted = false))
            assertEquals(4_400, bo.synced { record -> record.weights.none { it.deleted } }.used())
        }

    @Test
    fun aRefusedWeightDisappearsAndThePersonIsTold() =
        test { ann, bo ->
            ann.add(weight("first", 4_000, daysAgo(7)))
            bo.synced { it.used() == 4_000 }
            Admin.setMember(ann.session.householdId, bo.phone.uid, "removed")
            val change = WeightChange(before = null, after = weight("new", 4_300, daysAgo(1)))
            val error = runCatching { bo.dogs().change(bo.session, "dog", change) }.exceptionOrNull()
            assertTrue(error is RefusedException)
            assertEquals(1, ann.synced { true }.weights.size)
        }

    @Test
    fun whatIsStoredNamesThePersonWhoDidIt() =
        test { ann, bo ->
            ann.add(weight("first", 4_300, daysAgo(7)))
            ann.change(weight("low", 3_900, daysAgo(1)), daysAgo(1))
            val low = bo.synced { it.weights.size == 2 }.weights.first { it.id == "low" }
            bo.change(low.decided(true))
            val path = "households/${ann.session.householdId}/dogs/dog/weights/low"
            val stored =
                ann.phone.firestore
                    .document(path)
                    .get(Source.SERVER)
                    .await()
            assertEquals(ann.phone.uid, stored.getString("createdBy"))
            assertEquals(bo.phone.uid, stored.getString("updatedBy"))
            assertEquals(bo.phone.uid, stored.getString("decision.by"))
            assertNotNull(stored.getTimestamp("decision.at"))
            assertFalse(stored.contains("deletedAt"))
        }

    @Test
    fun differentFieldsOfADogEditedOfflineAreBothKept() =
        test { ann, bo ->
            ann.add(weight("first", 4_000, daysAgo(7)))
            for (side in listOf(ann, bo)) side.synced { it.used() == 4_000 }
            ann.offline()
            bo.offline()

            suspend fun Side.edit(change: DogDraft.() -> DogDraft) {
                val shown = record { it.used() == 4_000 }
                val checked = checkNotNull(shown.toDraft('.').change().check(LocalDate.now(), shown))
                dogs().change(session, shown.changeDog(checked))
            }
            val writes =
                listOf(
                    async { ann.edit { copy(name = "New name", low = "8", high = "10") } },
                    async { bo.edit { copy(breed = "Mixed") } },
                )
            ann.record { it.dog.name == "New name" }
            bo.record { it.dog.breed == "Mixed" }
            ann.online()
            bo.online()
            writes.awaitAll()
            for (side in listOf(ann, bo)) {
                val seen = side.synced { it.dog.name == "New name" && it.dog.breed == "Mixed" }
                assertEquals(AdultWeight(8_000, 10_000), seen.adultWeight)
            }
        }
}
