package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.newFile
import logre.app.newList
import logre.app.newSettings
import logre.domain.dog.Amount
import logre.domain.dog.BodyCheck
import logre.domain.dog.DogChange
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.TreatShare
import logre.domain.dog.Weight
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.food.PlanChange
import logre.domain.food.recentChanges
import logre.domain.food.undone
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.Resolution
import logre.domain.unsaved.RemovedFrom
import logre.domain.unsaved.ToldLog
import logre.domain.unsaved.UnknownLog
import logre.domain.unsaved.UnsavedLog
import logre.domain.unsaved.UnsavedLog.State
import logre.domain.unsaved.UnsavedLogs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class UnsavedLogsTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private val dinner = MealKey(LocalDate.now(clock), "c")

    /** A clock three days ahead, which the rules don't accept. */
    private val wrongClock = Clock.offset(clock, Duration.ofDays(3))

    private inner class Side(
        val phone: Phone,
        val session: Session,
    ) {
        val puppy = Samples.puppy(clock.today(session), session.timeZone)

        val home = RemovedFrom(session.uid, session.householdId)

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
        ) = phone.meals(clock).log(session, "Test", dinner, Samples.given(session.uid, grams, clock.instant()))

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
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).found("Ann")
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
            val entry = Samples.given(session.uid, 60, clock.instant())
            val more = MealKey(dinner.date, "b")
            val twice =
                Resolution(Resolution.Answer.TWICE, setOf(entry.covered), session.uid, clock.instant())
            val edited = record.dog.copy(name = "Other")
            val checks = ann.phone.bodyChecks(clock)
            val check = BodyCheck("check", 5, clock.instant(), createdAt = clock.instant())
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
                    "bodyChecks" to { checks.add(session, "Test", check) },
                    "bodyChecks" to { checks.setDeleted(session, "Test", check, deleted = true) },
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
            assertEquals(ann.phone.saved.now(), unsavedLogsFrom(ann.all().toText()))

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
            assertTrue(bo.all().removedFrom.isEmpty())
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
            assertEquals(setOf(bo.home), again.all().removedFrom)
            val lost = again.all().told(bo.session.uid).single()
            assertEquals(ToldLog.Reason.REMOVED, lost.reason)
            assertTrue(again.phone.localCopy.isToBeCleared)
            assertEquals(MealStatus.NotLogged, ann.meal().status)

            bo.become("active")
            assertFalse(again.phone.writes.isRemoved(bo.session))
            assertTrue(again.all().removedFrom.isEmpty())
            assertFalse(again.phone.localCopy.isToBeCleared)
            again.phone.writes.tryAgain(lost.log.id)
            again.until { it.logs.isEmpty() }
            assertEquals(1, ann.meal { it.status is MealStatus.Logged }.entries.size)
        }

    private fun Side.sessions(settings: DataStore<Preferences>) =
        FirestoreSessions(phone.auth, phone.firestore, settings, clock) { phone.writes.isRemoved(it) }

    private fun Side.members() = FirestoreMemberRepository(phone.firestore, clock)

    private suspend fun Side.readDogs() =
        phone
            .dogs()
            .observeDogs(session)
            .first { it.current && it.value.isNotEmpty() }

    private suspend fun Side.removedWithAnUnsentMeal(by: Side): Side {
        readDogs()
        assertTrue(knowsTheDogOffline())
        offline()
        coroutineScope {
            val left = async { runCatching { give() } }
            cachedMeal { it.status is MealStatus.Logged }
            left.cancel()
        }
        by.members().remove(by.session, session.uid)
        return restarted().also {
            assertTrue(it.phone.writes.confirm())
            assertTrue(it.phone.localCopy.isToBeCleared)
        }
    }

    @Test
    fun aRemovedPhoneThatIsInvitedBackCanSendWhatWasLostAndKeepsItsCopy() =
        test { ann, bo ->
            val settings = newSettings()
            assertEquals(bo.session, bo.sessions(settings).join(ann.members().invite(ann.session).code, "Bo"))
            val removed = bo.removedWithAnUnsentMeal(by = ann)
            val checked = CheckedSessions(removed.sessions(settings), removed.phone.writes, removed.phone.saved)
            assertTrue(runCatching { checked.open() }.exceptionOrNull() is AccessLostException)

            removed.sessions(settings).join(ann.members().invite(ann.session).code, "Bo")
            assertTrue(removed.all().removedFrom.isEmpty())
            assertFalse(removed.phone.localCopy.isToBeCleared)
            assertEquals(bo.session, checked.open())
            removed.readDogs()

            val back = removed.restarted()
            back.phone.localCopy.clearIfAsked(back.phone.firestore, back.phone.saved)
            assertTrue(back.knowsTheDogOffline())
            val lost = back.all().told(bo.session.uid).single()
            assertEquals(ToldLog.Reason.LOST, lost.reason)
            back.phone.writes.tryAgain(lost.log.id)
            back.until { it.logs.isEmpty() }
            assertEquals(1, ann.meal { it.status is MealStatus.Logged }.entries.size)
        }

    @Test
    fun aPhoneThatForgotItsHouseholdSendsWhatItHadAndGetsInAgainWithoutSpendingTheInvite() =
        test { ann, bo ->
            val joined = bo.sessions(newSettings()).join(ann.members().invite(ann.session).code, "Bo")
            bo.readDogs()
            bo.offline()
            coroutineScope {
                val left = async { runCatching { bo.give() } }
                bo.cachedMeal { it.status is MealStatus.Logged }
                left.cancel()
            }
            val again = bo.restarted()
            val file = newFile("preferences_pb").apply { writeText("not a file of settings") }
            val settings = CopiedSettings(newSettings()) { PreferenceDataStoreFactory.create(it) { file } }
            val phone = again.phone
            val sessions =
                FirestoreSessions(phone.auth, phone.firestore, settings, clock, settings::repair) {
                    phone.writes.isRemoved(it)
                }
            val error = runCatching { sessions.open() }.exceptionOrNull()
            assertFalse(checkNotNull((error as StorageException).damage).hasCopy)

            sessions.repair()
            assertEquals(1, again.logs().size)
            assertTrue(phone.writes.confirm())
            assertTrue(again.logs().isEmpty())
            assertEquals(1, ann.meal { it.status is MealStatus.Logged }.entries.size)

            val code = ann.members().invite(ann.session).code
            assertEquals(joined, sessions.join(code, "Bo"))
            val invite = ann.phone.firestore.document("invites/${code.secret}")
            val usedBy =
                ann.phone.firestore
                    .runTransaction { it.get(invite) }
                    .await()
                    .getString("usedBy")
            assertNull(usedBy)
        }

    @Test
    fun aRemovedPhoneThatJoinsAnotherHouseholdSendsNothingThereAndClearsTheOldCopy() =
        test { ann, bo ->
            val eve = phones.start()
            val other = FirestoreSessions(eve.auth, eve.firestore, newSettings(), clock).found("Eve")
            eve.store(other, Samples.puppy(clock.today(other), other.timeZone))
            val settings = newSettings()
            bo.sessions(settings).join(ann.members().invite(ann.session).code, "Bo")
            val removed = bo.removedWithAnUnsentMeal(by = ann)

            val code = FirestoreMemberRepository(eve.firestore, clock).invite(other).code
            val new = Side(removed.phone, removed.sessions(settings).join(code, "Bo"))
            assertEquals(other.householdId, new.session.householdId)
            val lost = new.all().told(new.session.uid).single()
            assertEquals(ToldLog.Reason.REMOVED, lost.reason)
            assertEquals(MealStatus.NotLogged, new.meal().status)

            val asked = new.phone.timesAskedToConfirm
            new.phone.writes.tryAgain(lost.log.id)
            while (new.phone.timesAskedToConfirm == asked) delay(10)
            new.until { it.logs.single().state == State.LOST }
            for (side in listOf(ann, new)) assertEquals(MealStatus.NotLogged, side.meal().status)

            new.give()
            new.until { it.logs.size == 1 }
            val next = Side(phones.restart(new.phone), new.session)
            next.phone.localCopy.clearIfAsked(next.phone.firestore, next.phone.saved)
            assertFalse(next.phone.localCopy.isToBeCleared)
            assertFalse(Side(next.phone, bo.session).knowsTheDogOffline())
            assertEquals(1, next.meal { it.status is MealStatus.Logged }.entries.size)

            FirestoreMemberRepository(eve.firestore, clock).remove(other, bo.session.uid)
            assertTrue(next.phone.writes.isRemoved(next.session))
            assertEquals(setOf(bo.home, next.home), next.all().removedFrom)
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
            bo.until { it.removedFrom.isNotEmpty() }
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
            unsent.phone.saved.change { it.copy(removedFrom = setOf(ann.home)) }
            unsent.phone.localCopy.clearIfAsked(unsent.phone.firestore, unsent.phone.saved)
            assertTrue(unsent.phone.localCopy.isToBeCleared)
            assertTrue(unsent.phone.writes.confirm())
            assertTrue(unsent.logs().isEmpty())

            unsent.phone.saved.change { it.copy(removedFrom = emptySet()) }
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
            bo.until { bo.home in it.removedFrom }
            assertTrue(bo.phone.localCopy.isToBeCleared)
        }

    @Test
    fun aRemovalThatCannotBeNotedIsFoundOutAgainLater() =
        test { _, bo ->
            bo.become("removed")
            val folder = newFile("folder")
            val copy = LocalCopy(folder.resolve("marker"), bo.phone.contacts)
            val full = Phone(bo.phone.auth, bo.phone.firestore, bo.phone.saved, localCopy = copy)
            assertFalse(full.writes.isRemoved(bo.session))
            assertTrue(bo.all().removedFrom.isEmpty())
            assertTrue(folder.mkdir())
            assertTrue(full.writes.isRemoved(bo.session))
            assertTrue(full.localCopy.isToBeCleared)
        }

    @Test
    fun aLogThatAFullPhoneCannotNoteIsNotSent() =
        test { ann, bo ->
            val full =
                object : DataStore<UnsavedLogs> {
                    override val data = flowOf(UnsavedLogs())

                    override suspend fun updateData(transform: suspend (UnsavedLogs) -> UnsavedLogs) =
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
            assertTrue(again.all().removedFrom.isEmpty())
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
            val store = newList()
            val logs = ann.all()
            SavedLogs(store).change { logs }
            var isBroken = true
            val broken =
                object : DataStore<UnsavedLogs> by store {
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
    fun whatWasInTheQueueIsStillSentAndNeverClearedWhenItsNoteCannotBeRead() =
        test { ann, bo ->
            ann.phone
                .dogs()
                .observeDogs(ann.session)
                .first { it.current && it.value.isNotEmpty() }
            ann.offline()
            val left = async { runCatching { ann.give() } }
            ann.cachedMeal { it.status is MealStatus.Logged }
            left.cancel()
            val again = ann.restarted()
            val unknown = UnknownLog("damaged")
            again.phone.saved.change { UnsavedLogs(removedFrom = setOf(ann.home)).finding(unknown) }
            again.phone.localCopy.clearOnNextStart()
            again.phone.localCopy.clearIfAsked(again.phone.firestore, again.phone.saved)
            assertTrue(again.phone.localCopy.isToBeCleared)

            assertTrue(again.phone.writes.confirm())
            assertTrue(bo.meal().status is MealStatus.Logged)
            val told =
                again.phone.writes
                    .observe()
                    .first()
            assertEquals(listOf(unknown), told.unknown)
            assertFalse(told.isUnreadable)
            again.phone.writes.forget(unknown.id)
            again.until { it.unknown.isEmpty() }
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
    fun aLostSettingIsOnlyHeldBackByAnotherOneOfTheSameKind() =
        test { ann, bo ->
            bo.record { it.foods.size == 2 }
            bo.become("removed")
            for (value in listOf(Amount.Pinned(200), TreatShare(5))) {
                assertTrue(runCatching { bo.phone.dogs(clock).addSetting(bo.session, "Test", value) }.isFailure)
            }
            bo.become("active")
            ann.phone.dogs(clock).addSetting(ann.session, "Test", Amount.Calculated(-10))
            val (amount, share) = bo.logs()
            assertEquals(listOf(State.OVERTAKEN, State.LOST), bo.triedAgain(amount.id))
            assertEquals(listOf(State.OVERTAKEN), bo.triedAgain(share.id))
            val stored = ann.record { it.treatShare == TreatShare(5) }
            assertEquals(Amount.Calculated(-10), stored.amount)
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

    private suspend fun lostRefusal(
        ann: Side,
        bo: Side,
    ): UnsavedLog {
        val new = Weight("new", 3_900, clock.instant(), clock.instant())
        ann.phone.dogs(clock).change(ann.session, "Test", checkNotNull(ann.record().changeWeight(new)))
        val seen = bo.record { it.weights.size == 2 }
        bo.become("removed")
        val refusal = checkNotNull(seen.changeWeight(seen.weights.first { it.id == "new" }.decided(false)))
        assertTrue(runCatching { bo.phone.dogs(clock).change(bo.session, "Test", refusal) }.isFailure)
        bo.become("active")
        return bo.logs().single()
    }

    @Test
    fun twoLostChangesOfTheSameWeightAreBothSentWhenTheLastIsTriedAgain() =
        test { _, bo ->
            val old = bo.record().weights.single()
            val moved = old.measuredAt.minus(Duration.ofDays(1))
            bo.offline()

            suspend fun change(weight: Weight) =
                with(bo) {
                    val known = phone.dogs(clock).observeRecord(session, puppy.dog)
                    val change = checkNotNull(known.first().value.changeWeight(weight))
                    val saving = start { phone.dogs(clock).change(session, "Test", change) }
                    known.first { read ->
                        read.value.weights
                            .single()
                            .grams == weight.grams
                    }
                    saving
                }
            val changes =
                listOf(old.copy(grams = 3_500, measuredAt = moved), old.copy(grams = 3_600, measuredAt = moved))
            val saving = changes.map { change(it) }
            bo.become("removed")
            bo.online()
            assertTrue(saving.awaitAll().all { it.isFailure })
            bo.become("active")
            bo.until { all -> all.logs.map { it.state } == listOf(State.LOST, State.LOST) }
            bo.phone.writes.tryAgain(bo.logs().last().id)
            bo.until { it.logs.isEmpty() }
            val stored = bo.record { it.weights.single().grams == 3_600 }.weights.single()
            assertEquals(moved, stored.measuredAt)
        }

    @Test
    fun aLostRefusalIsSentAgainWithWhatWasInUseBeforeAndTheNewTime() =
        test { ann, bo ->
            val lost = lostRefusal(ann, bo)
            bo.phone.writes.tryAgain(lost.id)
            bo.until { it.logs.isEmpty() }
            val stored =
                ann
                    .record { record ->
                        record.weights.any { it.use == false }
                    }.weights
                    .first { it.id == "new" }
            val used = checkNotNull(stored.usedBefore).last()
            assertEquals(listOf(3_470, 3_900), stored.usedBefore?.map { it.grams })
            assertEquals(bo.session.uid, used.by)
            assertEquals(stored.changedAt, used.at)
            assertTrue(used.at > lost.at)
        }

    @Test
    fun aLostRefusalIsNotSentAgainWithAnOldWeightWhenSomebodyHasWeighedTheDogSince() =
        test { ann, bo ->
            val lost = lostRefusal(ann, bo)
            val newer = Weight("newer", 4_000, clock.instant(), clock.instant())
            ann.phone.dogs(clock).change(ann.session, "Test", checkNotNull(ann.record().changeWeight(newer)))
            bo.phone.writes.tryAgain(lost.id)
            bo.until { it.logs.single().state == State.OVERTAKEN }
            val weights = ann.record { it.weights.size == 3 }.weights
            assertTrue(weights.none { it.use == false })
            assertEquals(listOf(3_900), weights.first { it.id == "newer" }.usedBefore?.map { it.grams })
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

    /** The server has taken in [writes], but the app was ended before it had read them back. */
    private suspend fun Side.endedBeforeTheAnswer(vararg writes: Job): Side {
        until { it.logs.size == writes.size }
        writes.forEach { it.cancel() }
        return restarted().also {
            it.phone.firestore
                .waitForPendingWrites()
                .await()
        }
    }

    private suspend fun Side.letInAgain() {
        become("active")
        assertFalse(phone.writes.isRemoved(session))
    }

    /** What is left in the list once the server has said what became of it. */
    private suspend fun Side.triedAgain(id: String): List<State> {
        phone.writes.tryAgain(id)
        val unsettled = setOf(State.LOST, State.AGAIN)
        return until { all -> all.logs.none { it.id == id && it.state in unsettled } }.logs.map { it.state }
    }

    private suspend fun Side.note(eaten: Int): MealEntry {
        val entry = cachedMeal { it.entries.isNotEmpty() }.entries.single()
        val noted = entry.copy(eatenPercent = eaten)
        phone.meals(clock).correct(session, "Test", dinner, entry, noted)
        return noted
    }

    @Test
    fun whatWasStoredBeforeThePhoneWasRemovedIsFoundWhenItIsTriedAgain() =
        test { ann, bo ->
            bo.record()
            bo.offline()
            val meal = async { runCatching { bo.give() } }
            bo.cachedMeal { it.entries.isNotEmpty() }
            val note = async { runCatching { bo.note(eaten = 50) } }
            bo.cachedMeal { it.entries.single().eatenPercent == 50 }
            val again = bo.endedBeforeTheAnswer(meal, note)
            val stored = ann.meal { it.entries.isNotEmpty() }
            assertEquals(50, stored.entries.single().eatenPercent)
            again.become("removed")
            assertTrue(again.phone.writes.confirm())
            assertEquals(listOf(State.LOST, State.LOST), again.states())

            again.letInAgain()
            assertEquals(emptyList<State>(), again.triedAgain(again.logs().last().id))
            assertEquals(stored, ann.meal())
        }

    /** The meal is on the server, and only the note about it was refused. */
    private suspend fun CoroutineScope.noteLostAfterItsMealWasStored(bo: Side): Side {
        bo.record()
        bo.offline()
        val meal = async { runCatching { bo.give() } }
        bo.cachedMeal { it.entries.isNotEmpty() }
        val again = bo.endedBeforeTheAnswer(meal)
        again.become("removed")
        assertTrue(runCatching { again.note(eaten = 50) }.exceptionOrNull() is RefusedException)
        assertEquals(listOf(State.LOST, State.LOST), again.states())
        again.letInAgain()
        return again
    }

    @Test
    fun whatWasBuiltOnSomethingStoredBeforeThePhoneWasRemovedIsSentWhenItIsTriedAgain() =
        test { ann, bo ->
            val again = noteLostAfterItsMealWasStored(bo)
            assertEquals(emptyList<State>(), again.triedAgain(again.logs().last().id))
            assertEquals(
                50,
                ann
                    .meal { it.entries.isNotEmpty() }
                    .entries
                    .single()
                    .eatenPercent,
            )
        }

    @Test
    fun whatSomebodyElseHasStoredSinceIsKeptAlsoWhenMyMealWasStoredBeforeThePhoneWasRemoved() =
        test { ann, bo ->
            val again = noteLostAfterItsMealWasStored(bo)
            val entry = ann.meal { it.entries.isNotEmpty() }.entries.single()
            ann.phone.meals(clock).correct(ann.session, "Test", dinner, entry, entry.copy(eatenPercent = 20))
            assertEquals(listOf(State.OVERTAKEN), again.triedAgain(again.logs().last().id))
            assertEquals(
                20,
                ann
                    .meal()
                    .entries
                    .single()
                    .eatenPercent,
            )
        }

    /** Something happens on the phone just before one of the changes of the list. */
    private class InterruptedList(
        private val list: DataStore<UnsavedLogs>,
    ) : DataStore<UnsavedLogs> by list {
        private var left = 0
        private var interruption: suspend () -> Unit = {}

        fun before(
            change: Int,
            interruption: suspend () -> Unit,
        ) {
            left = change
            this.interruption = interruption
        }

        override suspend fun updateData(transform: suspend (UnsavedLogs) -> UnsavedLogs): UnsavedLogs {
            if (--left == 0) interruption()
            return list.updateData(transform)
        }
    }

    private fun Side.keepingIn(list: DataStore<UnsavedLogs>) =
        Side(Phone(phone.auth, phone.firestore, SavedLogs(list)), session)

    /** Meals that were noted, but the app was ended before Firestore had them. */
    private suspend fun CoroutineScope.neverSent(
        ann: Side,
        vararg slots: String,
    ): List<UnsavedLog> {
        ann.offline()
        val left = async { runCatching { ann.give() } }
        val log = ann.until { it.logs.isNotEmpty() }.logs.single()
        ann.cachedMeal { it.entries.isNotEmpty() }
        left.cancel()
        ann.online()
        ann.until { it.logs.isEmpty() }
        return slots.map { slot ->
            val write = log.writes.single()
            val path = write.path.dropLast(dinner.slotId.length) + slot
            log.copy(
                id = slot,
                writes =
                    listOf(
                        write.copy(
                            path = path,
                            fields =
                                write.fields + (listOf("slotId") to slot),
                        ),
                    ),
            )
        }
    }

    /** The first takes a while to check, and meanwhile the other is refused and tried again. */
    @Test
    fun whatIsTriedAgainWhileTheAppIsStillCheckingIsSent() =
        test { ann, _ ->
            val notes = neverSent(ann, "a", "b")
            val store = newList()
            val list = InterruptedList(store)
            val checking = ann.keepingIn(list)
            checking.phone.saved.change { notes.fold(it, UnsavedLogs::noted) }
            list.before(change = 1) {
                store.updateData { it.with("b", State.LOST).again("b") }
            }
            assertTrue(checking.phone.writes.confirm())
            assertEquals(listOf("a" to State.LOST), checking.logs().map { it.id to it.state })
            val sent = notes.last().writes.single()
            val stored =
                ann.phone.firestore
                    .document(sent.path)
                    .get(Source.SERVER)
                    .await()
            assertTrue(stored.exists())
        }

    private suspend fun Side.mealIn(
        slot: String,
        done: (Meal) -> Boolean,
    ): Meal =
        phone
            .meals()
            .observe(session, "Test", dinner.date)
            .first { read -> read.current && read.value.any { it.key.slotId == slot && done(it) } }
            .value
            .first { it.key.slotId == slot }

    @Test
    fun whatIsTriedAgainIsNotSentTwiceWhenTheAppIsEndedBeforeTheAnswerIsNoted() =
        test { ann, bo ->
            val note = neverSent(ann, "a").single()
            val list = InterruptedList(newList())
            val full = ann.keepingIn(list)
            full.phone.saved.change { it.noted(note).with(note.id, State.LOST) }
            // The first is the tap, the second the new time, and the third what the server said.
            val isAnswered = CompletableDeferred<Unit>()
            list.before(change = 3) {
                isAnswered.complete(Unit)
                throw IOException("No space left")
            }
            full.phone.writes.tryAgain(note.id)
            isAnswered.await()
            val entry = bo.mealIn("a") { it.entries.isNotEmpty() }.entries.single()
            val key = MealKey(dinner.date, "a")
            bo.phone.meals(clock).correct(bo.session, "Test", key, entry, entry.copy(deleted = true))

            val again = full.restarted()
            assertEquals(listOf(State.AGAIN), again.states())
            assertTrue(again.phone.writes.confirm())
            assertTrue(again.logs().isEmpty())
            assertTrue(
                bo
                    .mealIn("a") { true }
                    .entries
                    .single()
                    .deleted,
            )
        }

    @Test
    fun whatIsTriedAgainWithoutAConnectionIsSentAfterTheAppWasEnded() =
        test { ann, bo ->
            val note = neverSent(ann, "a").single()
            ann.phone.saved.change { it.noted(note).with(note.id, State.LOST).again(note.id) }
            ann.offline()
            assertFalse(ann.phone.writes.confirm())
            assertEquals(listOf(State.AGAIN), ann.states())
            val again = ann.restarted()
            assertTrue(again.phone.writes.confirm())
            assertTrue(again.logs().isEmpty())
            assertEquals(1, bo.mealIn("a") { true }.entries.size)
        }

    /** The day of the weight is on the server, but the amount that was chosen after it was refused. */
    private suspend fun CoroutineScope.amountTriedAgain(
        bo: Side,
        meanwhile: suspend () -> Unit,
    ): List<State> {
        val old = bo.record { it.foods.size == 2 }.weights.single()
        val moved = old.copy(measuredAt = old.measuredAt.minus(Duration.ofDays(1)))
        val change = checkNotNull(bo.record().changeWeight(moved))
        bo.offline()
        val day = async { runCatching { bo.phone.dogs(clock).change(bo.session, "Test", change) } }
        bo.until { it.logs.isNotEmpty() }
        bo.phone
            .dogs()
            .observeRecord(bo.session, bo.puppy.dog)
            .first {
                it.value.weights
                    .single()
                    .measuredAt == moved.measuredAt
            }
        meanwhile()
        val again = bo.endedBeforeTheAnswer(day)
        again.become("removed")
        assertTrue(runCatching { again.phone.dogs(clock).addSetting(bo.session, "Test", Amount.Pinned(200)) }.isFailure)
        assertEquals(listOf(State.LOST, State.LOST), again.states())
        again.letInAgain()
        return again.triedAgain(again.logs().last().id)
    }

    @Test
    fun anAmountIsSentAgainWhenTheWeightItWasChosenForWasStoredBeforeThePhoneWasRemoved() =
        test { ann, bo ->
            assertEquals(emptyList<State>(), amountTriedAgain(bo) {})
            assertEquals(Amount.Pinned(200), ann.record { it.amount != Amount.Calculated(0) }.amount)
        }

    @Test
    fun anAmountIsNotSentAgainWhenSomebodyElsesWeightIsUnderMyStamp() =
        test { ann, bo ->
            val states =
                amountTriedAgain(bo) {
                    val record = ann.record()
                    val heavier = record.weights.single().copy(grams = 3_600)
                    ann.phone.dogs(clock).change(ann.session, "Test", checkNotNull(record.changeWeight(heavier)))
                }
            assertEquals(listOf(State.OVERTAKEN), states)
            assertEquals(Amount.Calculated(0), ann.record().amount)
            assertEquals(
                3_600,
                ann
                    .record()
                    .weights
                    .single()
                    .grams,
            )
        }

    /**
     * Without a connection, Bo changes the weight and then chooses an amount for it. The changes arrive, but the amount
     * is refused, because its time is wrong. The phone was never removed.
     */
    private suspend fun CoroutineScope.refusedAmountTriedAgain(
        bo: Side,
        changes: List<(Weight) -> Weight>,
        meanwhile: suspend () -> Unit = {},
    ): List<State> {
        bo.record { it.foods.size == 2 }
        bo.offline()
        val known = bo.phone.dogs().observeRecord(bo.session, bo.puppy.dog)
        val stored =
            changes.map { change ->
                val record = known.first().value
                val changed = change(record.weights.single())
                val saving =
                    async {
                        bo.phone.dogs(clock).change(bo.session, "Test", checkNotNull(record.changeWeight(changed)))
                    }
                known.first { read ->
                    val shown = read.value.weights.single()
                    shown.grams == changed.grams && shown.measuredAt == changed.measuredAt
                }
                saving
            }
        val amount =
            async { runCatching { bo.phone.dogs(wrongClock).addSetting(bo.session, "Test", Amount.Pinned(200)) } }
        val lost = bo.until { all -> all.logs.any { it.writes.single().settingKind == "amount" } }.logs.last()
        meanwhile()
        bo.online()
        stored.awaitAll()
        assertTrue(amount.await().isFailure)
        bo.until { all -> all.logs.map { it.state } == listOf(State.LOST) }
        return bo.triedAgain(lost.id)
    }

    private val dayBefore = { weight: Weight -> weight.copy(measuredAt = weight.measuredAt.minus(Duration.ofDays(1))) }

    @Test
    fun anAmountIsNotSentAgainWhenMyOwnChangeWasStoredOnTopOfSomebodyElsesWeight() =
        test { ann, bo ->
            val before = ann.record().weights.single()
            val states =
                refusedAmountTriedAgain(bo, listOf(dayBefore)) {
                    val change = checkNotNull(ann.record().changeWeight(before.copy(grams = 3_600)))
                    ann.phone.dogs(clock).change(ann.session, "Test", change)
                }
            val stored = ann.record { it.weights.single().changedBy == bo.session.uid }
            val weight = stored.weights.single()
            assertEquals(3_600 to dayBefore(before).measuredAt, weight.grams to weight.measuredAt)
            assertEquals(listOf(State.OVERTAKEN), states)
            assertEquals(Amount.Calculated(0), stored.amount)
        }

    @Test
    fun anAmountIsSentAgainWhenAllMyChangesOfTheWeightArrived() =
        test { ann, bo ->
            val changes = listOf(dayBefore, { it.copy(grams = 3_600) }, dayBefore)
            assertEquals(emptyList<State>(), refusedAmountTriedAgain(bo, changes))
            assertEquals(Amount.Pinned(200), ann.record { it.amount != Amount.Calculated(0) }.amount)
        }

    /** The first time it is sent, nothing is compared, so the household has to be told. */
    @Test
    fun anAmountChosenOfflineIsStoredAfterSomebodyElseChangedTheWeightAndEverybodyIsTold() =
        test { ann, bo ->
            val weight = bo.record { it.foods.size == 2 }.weights.single()
            bo.offline()
            val amount = async { bo.phone.dogs(clock).addSetting(bo.session, "Test", Amount.Pinned(200)) }
            bo.until { it.logs.isNotEmpty() }
            val change = checkNotNull(ann.record().changeWeight(weight.copy(grams = 3_600)))
            ann.phone.dogs(clock).change(ann.session, "Test", change)
            bo.online()
            amount.await()
            for (side in listOf(ann, bo)) {
                val record = side.record { it.amount == Amount.Pinned(200) && it.weights.single().grams == 3_600 }
                val told = record.recentChanges(clock.today(side.session), clock.instant())
                val bySetting = told.filterIsInstance<PlanChange.BySetting>().single()
                assertEquals(bo.session.uid to Amount.Pinned(200), bySetting.by to bySetting.setting.value)
                assertNotEquals(bySetting.before, bySetting.after)
            }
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
                mapOf("dry" to "Dry test"),
            )
        val logs =
            UnsavedLogs(State.entries.map { log.copy(state = it, dogName = null) } + log, setOf(RemovedFrom("a", "b")))
        assertEquals(logs, unsavedLogsFrom(logs.toText()))
    }
}
