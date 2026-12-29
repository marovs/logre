package logre.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import logre.domain.Amount
import logre.domain.DogChange
import logre.domain.DogRecord
import logre.domain.FoodMix
import logre.domain.FoodPart
import logre.domain.Meal
import logre.domain.MealKey
import logre.domain.MealStatus
import logre.domain.RemovedFrom
import logre.domain.Resolution
import logre.domain.ToldLog
import logre.domain.UnsavedLog
import logre.domain.UnsavedLog.State
import logre.domain.UnsavedLogs
import logre.domain.Weight
import logre.domain.changeWeight
import logre.domain.decided
import logre.domain.undone
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class UnsavedLogsTest {
    @get:Rule
    val phones = Phones()

    private val clock = Clock.tick(Clock.systemUTC(), Duration.of(1, ChronoUnit.MICROS))
    private val dinner = MealKey(LocalDate.now(clock), "c")

    /** A clock three days ahead, which the rules don't accept. */
    private val wrongClock = Clock.offset(clock, Duration.ofDays(3))

    private inner class Side(
        val phone: Phone,
        val session: Session,
    ) {
        val puppy = Samples.puppy(clock.today(session), session.timeZone)

        suspend fun all() = checkNotNull(phone.saved.now())

        suspend fun logs() = all().logs

        suspend fun states() = logs().map { it.state }

        suspend fun until(done: (UnsavedLogs) -> Boolean) =
            phone.saved
                .observe()
                .filterNotNull()
                .first(done)

        suspend fun give(
            grams: Int = 60,
            clock: Clock = this@UnsavedLogsTest.clock,
        ) = phone.meals(clock).log(session, "Test", dinner, Samples.given(session.uid, grams, clock))

        suspend fun meal(done: (Meal) -> Boolean = { true }): Meal =
            phone
                .meals()
                .observe(session, "Test", dinner.date)
                .first { read -> read.current && done(read.value.singleOrNull() ?: Meal(dinner)) }
                .value
                .singleOrNull() ?: Meal(dinner)

        suspend fun cachedMeal(done: (Meal) -> Boolean): Meal =
            phone
                .meals()
                .observe(session, "Test", dinner.date)
                .first { read -> read.value.any(done) }
                .value
                .single()

        suspend fun record(done: (DogRecord) -> Boolean = { true }): DogRecord =
            phone
                .dogs()
                .observeRecord(session, puppy.dog)
                .first { it.current && done(it.value) }
                .value

        suspend fun offline() = phone.firestore.disableNetwork().await()

        suspend fun online() = phone.firestore.enableNetwork().await()

        suspend fun restarted() = Side(phones.restart(phone), session)

        fun become(status: String) = Admin.setMember(session.householdId, session.uid, status)

        /** Without waiting for the server, as the app does. */
        fun CoroutineScope.start(write: suspend () -> Unit) = async { runCatching { write() } }

        suspend fun knowsTheDogOffline() =
            runCatching {
                phone.firestore
                    .document("households/${session.householdId}/dogs/Test")
                    .get(Source.CACHE)
                    .await()
                    .exists()
            }.getOrDefault(false)
    }

    private fun test(block: suspend CoroutineScope.(Side, Side) -> Unit) =
        runBlocking {
            withTimeout(60.seconds) {
                val ann = phones.start()
                val bo = phones.start()
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).open()
                Admin.setMember(session.householdId, bo.uid, "active")
                ann.store(session, Samples.puppy(clock.today(session), session.timeZone))
                block(Side(ann, session), Side(bo, session.copy(uid = bo.uid)))
            }
        }

    @Test
    fun everythingAPersonWritesIsNotedFirstAndConfirmedLater() =
        test { ann, _ ->
            val session = ann.session
            val dogs = ann.phone.dogs(clock)
            val meals = ann.phone.meals(clock)
            val record = ann.record { it.foods.size == 2 }
            val weight = Weight("new", 3_600, clock.instant(), clock.instant())
            val food = record.foods.first()
            val setting = record.settings.first { it.value is FoodMix }
            ann.offline()
            val entry = Samples.given(session.uid, 60, clock)
            val more = MealKey(dinner.date, "b")
            val twice =
                Resolution(Resolution.Answer.TWICE, setOf(entry.covered), session.uid, clock.instant())
            val edited = record.dog.copy(name = "Other")
            val steps: List<Pair<String, suspend () -> Unit>> =
                listOf(
                    "meals" to { meals.log(session, "Test", dinner, entry) },
                    "meals" to { meals.correct(session, "Test", dinner, entry, entry.copy(eatenPercent = 50)) },
                    "meals" to { meals.correct(session, "Test", dinner, entry, entry.copy(deleted = true)) },
                    "meals" to { meals.log(session, "Test", more, entry) },
                    "meals" to { meals.answer(session, "Test", more, twice) },
                    "weights" to { dogs.change(session, "Test", checkNotNull(record.changeWeight(weight))) },
                    "weights" to {
                        val withNew = record.copy(weights = record.weights + weight)
                        dogs.change(session, "Test", checkNotNull(withNew.changeWeight(weight.decided(false))))
                    },
                    "settings" to { dogs.addSetting(session, "Test", Amount.Calculated(-10)) },
                    "settings" to { dogs.change(session, "Test", setting, setting.undone(clock.instant())) },
                    "foods" to { dogs.saveFood(session, "Test", food, food.copy(name = "Renamed")) },
                    "foods" to {
                        val mix = FoodMix(listOf(FoodPart("third", 100)))
                        dogs.saveFood(session, "Test", null, food.copy(id = "third"), mix)
                    },
                    "dogs" to { dogs.change(session, DogChange(record.dog, edited, emptyList(), null, null)) },
                    "dogs" to {
                        dogs.add(
                            session,
                            record.dog.copy(id = "Bob", name = "Bob"),
                            listOf(Amount.Calculated(0)),
                            weight,
                        )
                    },
                )
            val sent = mutableListOf<kotlinx.coroutines.Deferred<Result<Unit>>>()
            for ((index, step) in steps.withIndex()) {
                val (collection, write) = step
                with(ann) { sent += start(write) }
                val note = ann.until { it.logs.size == index + 1 }.logs.last()
                assertEquals(
                    collection,
                    note.writes
                        .first()
                        .path
                        .split("/")
                        .let { it[it.size - 2] },
                )
                assertEquals(State.SENT, note.state)
            }
            assertEquals(steps.size, ann.phone.timesAskedToConfirm - 3)
            val read =
                unsavedLogsFrom(
                    JSONObject(
                        ann.all().toJson().toString(),
                    ),
                )
            assertEquals(ann.phone.saved.now(), read)

            ann.online()
            assertTrue(sent.awaitAll().all { it.isSuccess })
            ann.until { it.logs.isEmpty() }
        }

    @Test
    fun aLogIsNotSyncedUntilItHasBeenReadBack() =
        test { ann, _ ->
            ann.offline()
            val log = async(start = CoroutineStart.UNDISPATCHED) { ann.give() }
            assertFalse(
                ann.phone
                    .meals()
                    .observe(ann.session, "Test", dinner.date)
                    .first()
                    .sent,
            )
            val waiting =
                ann.phone
                    .meals()
                    .observe(ann.session, "Test", dinner.date)
                    .first { it.value.isNotEmpty() }
            assertFalse(waiting.sent)
            ann.online()
            log.await()
            ann.phone
                .meals()
                .observe(ann.session, "Test", dinner.date)
                .first { it.sent && it.value.isNotEmpty() }
            assertTrue(ann.logs().isEmpty())
        }

    @Test
    fun aLogReachesTheServerAfterTheAppWasEndedOffline() =
        test { ann, bo ->
            ann.offline()
            val left = async { ann.give() }
            ann.cachedMeal { it.status is MealStatus.Logged }
            left.cancel()
            val again = ann.restarted()
            assertEquals(listOf(State.SENT), again.states())
            assertTrue(again.phone.writes.confirm())
            assertTrue(again.logs().isEmpty())
            assertTrue(
                bo
                    .meal { it.status is MealStatus.Logged }
                    .entries
                    .single()
                    .by == ann.session.uid,
            )
        }

    @Test
    fun aNoteWithoutAWriteIsToldAbout() =
        test { ann, _ ->
            ann.offline()
            val left = async { ann.give() }
            ann.cachedMeal { it.status is MealStatus.Logged }
            left.cancel()
            val note = ann.logs().single()
            ann.online()
            ann.until { it.logs.isEmpty() }
            val never = note.copy(id = "never", writes = note.writes.map { it.copy(path = it.path + "x") })
            ann.phone.saved.change { it.noted(never) }
            assertTrue(ann.phone.writes.confirm())
            assertEquals(listOf(State.LOST), ann.states())
        }

    @Test
    fun withoutAConnectionNothingIsDecided() =
        test { ann, _ ->
            ann.offline()
            val left = async { ann.give() }
            ann.cachedMeal { it.status is MealStatus.Logged }
            assertNull(withTimeoutOrNull(3.seconds) { ann.phone.writes.confirm() })
            assertEquals(listOf(State.SENT), ann.states())
            assertFalse(ann.phone.writes.isRemoved(ann.session))
            assertFalse(ann.phone.localCopy.isToBeCleared)
            left.cancel()
        }

    @Test
    fun aRefusalWhileStillAMemberIsToldAndNothingIsCleared() =
        test { ann, bo ->
            bo.phone
                .dogs()
                .observeDogs(bo.session)
                .first { it.current && it.value.isNotEmpty() }
            val error = runCatching { bo.give(clock = wrongClock) }.exceptionOrNull()
            assertTrue(error is RefusedException)
            assertEquals(listOf(State.LOST), bo.states())
            assertEquals("Test", bo.logs().single().dogName)
            assertNull(
                bo.phone.writes
                    .observeLoss()
                    .first(),
            )
            assertFalse(bo.phone.localCopy.isToBeCleared)

            val before = bo.logs().single()
            bo.phone.writes.tryAgain(before.id)
            bo.until { it.logs.single().run { state == State.LOST && writes != before.writes } }
            assertEquals(MealStatus.NotLogged, ann.meal().status)
            bo.phone.writes.forget(bo.logs().single().id)
            bo.until { it.logs.isEmpty() }
        }

    /** Conflict 11 in docs/data-model.md. */
    @Test
    fun aRemovedPhoneTellsWhatWasLostAndCanSendItIfItComesBack() =
        test { ann, bo ->
            bo.record()
            bo.offline()
            val left = async { runCatching { bo.give() } }
            bo.cachedMeal { it.status is MealStatus.Logged }
            left.cancel()
            bo.become("removed")
            val again = bo.restarted()
            assertTrue(again.phone.writes.confirm())
            val loss =
                checkNotNull(
                    again.phone.writes
                        .observeLoss()
                        .first(),
                )
            assertEquals(RemovedFrom(bo.session.uid, bo.session.householdId), loss.household)
            assertEquals(listOf(State.LOST), loss.logs.map { it.state })
            assertTrue(again.phone.localCopy.isToBeCleared)
            assertEquals(MealStatus.NotLogged, ann.meal().status)

            bo.become("active")
            assertFalse(again.phone.writes.isRemoved(bo.session))
            assertNull(
                again.phone.writes
                    .observeLoss()
                    .first(),
            )
            assertFalse(again.phone.localCopy.isToBeCleared)
            again.phone.writes.tryAgain(loss.logs.single().id)
            again.until { it.logs.isEmpty() }
            assertEquals(1, ann.meal { it.status is MealStatus.Logged }.entries.size)
        }

    @Test
    fun theLocalCopyOfARemovedPhoneIsClearedOnTheNextStart() =
        test { _, bo ->
            bo.phone
                .dogs()
                .observeDogs(bo.session)
                .first { it.current && it.value.isNotEmpty() }
            bo.become("removed")
            assertTrue(runCatching { bo.give() }.exceptionOrNull() is RefusedException)
            bo.until { it.removedFrom != null }
            val again = bo.restarted()
            again.phone.localCopy.clearIfAsked(again.phone.firestore, again.phone.saved)
            assertFalse(again.phone.localCopy.isToBeCleared)
            assertFalse(again.knowsTheDogOffline())
            assertEquals(listOf(State.LOST), again.states())
            assertTrue(again.phone.writes.isRemoved(bo.session))
            assertFalse(again.phone.localCopy.isToBeCleared)
        }

    @Test
    fun theLocalCopyIsKeptWhileSomethingIsWaitingOrNobodyWasRemoved() =
        test { ann, _ ->
            ann.phone
                .dogs()
                .observeDogs(ann.session)
                .first { it.current && it.value.isNotEmpty() }
            ann.offline()
            val left = async { ann.give() }
            ann.cachedMeal { it.status is MealStatus.Logged }
            left.cancel()
            ann.phone.localCopy.clearOnNextStart()
            val unsent = ann.restarted()
            unsent.phone.saved.change { it.copy(removedFrom = RemovedFrom(ann.session.uid, ann.session.householdId)) }
            unsent.phone.localCopy.clearIfAsked(unsent.phone.firestore, unsent.phone.saved)
            assertTrue(unsent.phone.localCopy.isToBeCleared)
            assertTrue(unsent.phone.writes.confirm())
            assertTrue(unsent.logs().isEmpty())

            unsent.phone.saved.change { it.copy(removedFrom = null) }
            val member = unsent.restarted()
            member.phone.localCopy.clearIfAsked(member.phone.firestore, member.phone.saved)
            assertTrue(member.knowsTheDogOffline())
        }

    @Test
    fun aRemovedPhoneThatOnlyReadsFindsOutToo() =
        test { _, bo ->
            bo.record()
            bo.become("removed")
            val reads = listOf<suspend () -> Unit>({ bo.record { false } }, { bo.meal { false } })
            for (read in reads) {
                val error = withTimeoutOrNull(20.seconds) { runCatching { read() }.exceptionOrNull() }
                assertTrue("$error", error is AccessLostException)
            }
            bo.until { it.removedFrom == RemovedFrom(bo.session.uid, bo.session.householdId) }
            assertTrue(bo.phone.localCopy.isToBeCleared)
        }

    @Test
    fun aRemovalThatCannotBeNotedIsFoundOutAgainLater() =
        test { _, bo ->
            bo.become("removed")
            val folder = newFile("folder")
            val full = Phone(bo.phone.auth, bo.phone.firestore, bo.phone.saved, LocalCopy(folder.resolve("marker")))
            assertFalse(full.writes.isRemoved(bo.session))
            assertNull(full.writes.observeLoss().first())
            assertTrue(folder.mkdir())
            assertTrue(full.writes.isRemoved(bo.session))
            assertTrue(full.localCopy.isToBeCleared)
        }

    @Test
    fun aLogThatAFullPhoneCannotNoteIsNotSent() =
        test { ann, bo ->
            val full =
                object : DataStore<Preferences> {
                    override val data = flowOf(emptyPreferences())

                    override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                        throw IOException("No space left on device")
                }
            val phone = Phone(bo.phone.auth, bo.phone.firestore, SavedLogs(full))
            val error = runCatching { Side(phone, bo.session).give() }.exceptionOrNull()
            assertTrue("$error", error is NotNotedException)
            phone.firestore.waitForPendingWrites().await()
            assertEquals(MealStatus.NotLogged, ann.meal().status)
            assertFalse(phone.localCopy.isToBeCleared)
        }

    @Test
    fun aLostSignInIsNotLostAccess() =
        test { _, bo ->
            bo.record()
            bo.offline()
            val left = async { runCatching { bo.give() } }
            bo.cachedMeal { it.status is MealStatus.Logged }
            left.cancel()
            bo.phone.auth.signOut()
            val again = bo.restarted()
            assertTrue(again.phone.writes.confirm())
            assertFalse(again.phone.writes.isRemoved(bo.session))
            assertEquals(listOf(State.SENT), again.states())
            assertNull(
                again.phone.writes
                    .observeLoss()
                    .first(),
            )
            assertFalse(again.phone.localCopy.isToBeCleared)

            val observed = again.phone.writes.observe()
            val told = observed.first { it.logs.isNotEmpty() }.logs.single()
            assertEquals(ToldLog.Reason.SIGNED_OUT, told.reason)
            again.phone.writes.forget(told.log.id)
            again.until { it.logs.isEmpty() }
        }

    @Test
    fun aListThatCannotBeReadIsNotAnEmptyOne() =
        test { ann, _ ->
            ann.offline()
            val left = async { runCatching { ann.give() } }
            ann.cachedMeal { it.status is MealStatus.Logged }
            val store = newSettings()
            val logs = ann.all()
            SavedLogs(store).change { logs }
            var isBroken = true
            val broken =
                object : DataStore<Preferences> by store {
                    override val data =
                        flow {
                            if (isBroken) throw IOException("Can't read")
                            emitAll(store.data)
                        }
                }
            val phone = Phone(ann.phone.auth, ann.phone.firestore, SavedLogs(broken))
            assertNull(phone.saved.now())
            val observed = phone.writes.observe()
            assertTrue(observed.first().isUnreadable)
            phone.localCopy.clearOnNextStart()
            phone.localCopy.clearIfAsked(phone.firestore, phone.saved)
            assertTrue(phone.localCopy.isToBeCleared)
            ann.online()
            left.await()
            assertFalse(phone.writes.confirm())
            isBroken = false
            assertTrue(phone.writes.confirm())
            assertEquals(emptyList<UnsavedLog>(), phone.saved.now()?.logs)
        }

    @Test
    fun aCopyThatCannotBeClearedIsLeftForTheNextStart() =
        test { _, bo ->
            bo.record()
            bo.become("removed")
            assertTrue(bo.phone.writes.isRemoved(bo.session))
            bo.phone.localCopy.clearIfAsked(bo.phone.firestore, bo.phone.saved)
            assertTrue(bo.phone.localCopy.isToBeCleared)
            val again = bo.restarted()
            again.phone.localCopy.clearIfAsked(again.phone.firestore, again.phone.saved)
            assertFalse(again.phone.localCopy.isToBeCleared)
        }

    @Test
    fun aMealThatWasLoggedAgainOfflineIsLostWithAllOfItAndCanBeSent() =
        test { ann, bo ->
            bo.record()
            bo.offline()
            val meals = bo.phone.meals(clock)
            val sent = mutableListOf(async { runCatching { bo.give() } })
            val entry = bo.cachedMeal { it.status is MealStatus.Logged }.entries.single()
            sent +=
                async { runCatching { meals.correct(bo.session, "Test", dinner, entry, entry.copy(deleted = true)) } }
            bo.cachedMeal { it.entries.single().deleted }
            sent += async { runCatching { bo.give(grams = 70) } }
            bo.cachedMeal { it.status is MealStatus.Logged }
            ann.give()
            bo.become("removed")
            bo.online()
            assertTrue(sent.awaitAll().all { it.isFailure })
            assertEquals(listOf(State.LOST), bo.states())
            bo.become("active")
            assertFalse(bo.phone.writes.isRemoved(bo.session))
            val lost = bo.logs().single()
            bo.phone.writes.tryAgain(lost.id)
            bo.until { it.logs.isEmpty() }
            val entries = ann.meal { it.entries.size == 2 }.entries
            val grams = entries.associate { it.by to it.foods.sumOf { food -> food.grams } }
            assertEquals(mapOf(ann.session.uid to 60, bo.session.uid to 70), grams)
        }

    @Test
    fun aLostAmountIsNotBroughtBackForAnotherWeight() =
        test { ann, bo ->
            bo.record { it.foods.size == 2 }
            bo.become("removed")
            val amount = runCatching { bo.phone.dogs(clock).addSetting(bo.session, "Test", Amount.Pinned(200)) }
            assertTrue(amount.isFailure)
            bo.become("active")
            val weight = Weight("anns", 3_600, clock.instant(), clock.instant())
            ann.phone.dogs(clock).change(ann.session, "Test", checkNotNull(ann.record().changeWeight(weight)))
            val lost = bo.logs().single()
            bo.phone.writes.tryAgain(lost.id)
            bo.until { it.logs.single().state == State.OVERTAKEN }
            assertEquals(Amount.Calculated(0), ann.record().amount)
        }

    @Test
    fun tryingAgainNeverReplacesWhatSomebodyElseHasWrittenSince() =
        test { ann, bo ->
            ann.give()
            val meal = bo.meal { it.status is MealStatus.Logged }
            val entry = meal.entries.single()
            val fewer = entry.foods.map { it.copy(grams = 10) }
            bo.become("removed")
            val lost =
                runCatching {
                    bo.phone.meals(clock).correct(bo.session, "Test", dinner, entry, entry.copy(foods = fewer))
                }
            assertTrue(lost.isFailure)
            bo.become("active")
            ann.phone.meals(clock).correct(ann.session, "Test", dinner, entry, entry.copy(eatenPercent = 50))
            bo.phone.writes.tryAgain(bo.logs().single().id)
            bo.until { it.logs.single().state == State.OVERTAKEN }
            assertEquals(entry.copy(eatenPercent = 50), ann.meal().entries.single())
        }

    @Test
    fun aLostWeightIsNotSentAgainWhenSomebodyHasWeighedTheDogSince() =
        test { ann, bo ->
            suspend fun Side.weigh(
                id: String,
                grams: Int,
            ) {
                val weight = Weight(id, grams, clock.instant(), clock.instant())
                phone.dogs(clock).change(session, "Test", checkNotNull(record().changeWeight(weight)))
            }
            bo.record { it.foods.size == 2 }
            val before = bo.record()
            bo.become("removed")
            val lost = Weight("bos", 3_700, clock.instant(), clock.instant())
            assertTrue(
                runCatching {
                    bo.phone.dogs(clock).change(bo.session, "Test", checkNotNull(before.changeWeight(lost)))
                }.isFailure,
            )
            bo.become("active")
            ann.weigh("anns", 3_600)
            bo.phone.writes.tryAgain(bo.logs().single().id)
            bo.until { it.logs.single().state == State.OVERTAKEN }
            assertEquals(
                setOf("first", "anns"),
                ann
                    .record()
                    .weights
                    .map { it.id }
                    .toSet(),
            )
        }

    @Test
    fun aLostNoteBringsItsMealAlongAndIsStoredOnce() =
        test { ann, bo ->
            bo.record()
            bo.offline()
            val left = async { runCatching { bo.give() } }
            val entry = bo.cachedMeal { it.status is MealStatus.Logged }.entries.single()
            val note =
                async {
                    runCatching {
                        bo.phone.meals(clock).correct(bo.session, "Test", dinner, entry, entry.copy(eatenPercent = 50))
                    }
                }
            bo.cachedMeal { it.entries.single().eatenPercent == 50 }
            bo.become("removed")
            bo.online()
            assertTrue(left.await().isFailure && note.await().isFailure)
            bo.become("active")
            val again = bo.logs().last().id
            bo.phone.writes.tryAgain(again)
            bo.phone.writes.tryAgain(again)
            bo.until { it.logs.isEmpty() }
            assertEquals(entry.copy(eatenPercent = 50), ann.meal { it.entries.isNotEmpty() }.entries.single())
        }

    @Test
    fun aLogThatWasCorrectedOrUndoneBeforeItWasConfirmedIsNotLost() =
        test { ann, bo ->
            ann.offline()
            val left = async { runCatching { ann.give() } }
            ann.cachedMeal { it.status is MealStatus.Logged }
            val note = ann.logs().single()
            ann.online()
            left.await()
            val entry = bo.meal { it.entries.isNotEmpty() }.entries.single()
            val other = entry.copy(foods = entry.foods.map { it.copy(grams = 10) }, deleted = true)
            bo.phone.meals(clock).correct(bo.session, "Test", dinner, entry, other)
            ann.phone.saved.change { it.noted(note) }
            assertTrue(ann.phone.writes.confirm())
            assertTrue(ann.logs().isEmpty())
            ann.phone.saved.change { it.noted(note) }
            ann.give(grams = 70)
            assertTrue(ann.logs().isEmpty())
        }

    @Test
    fun theListSurvivesWhatItMayHold() {
        val log =
            UnsavedLog(
                "id",
                "ann",
                "home",
                Instant.parse("2026-12-28T17:02:03.000004Z"),
                java.time.ZoneId.of("Europe/Oslo"),
                emptyList(),
                State.OVERTAKEN,
                "Ada",
            )
        val logs = UnsavedLogs(State.entries.map { log.copy(state = it, dogName = null) } + log, RemovedFrom("a", "b"))
        assertEquals(logs, unsavedLogsFrom(JSONObject(logs.toJson().toString())))
    }
}
