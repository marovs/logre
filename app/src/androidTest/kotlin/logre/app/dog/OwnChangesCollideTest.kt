package logre.app.dog

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.SetClock
import logre.app.SlowDisk
import logre.app.data.AppClock
import logre.app.data.FirestoreSessions
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.today
import logre.app.newSettings
import logre.app.waitingFor
import logre.domain.dog.DogRecord
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.changeWeight
import logre.domain.dog.day
import logre.domain.unsaved.UnsavedLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.LocalDate

/**
 * Two changes of a weight are on their way from Ann's phone, and the second is never stored. Her first changes only the
 * day, so what Bo stored before it arrives is under it, with her stamp.
 */
@RunWith(AndroidJUnit4::class)
class OwnChangesCollideTest {
    @get:Rule
    val phones = Phones()

    private val clock = SetClock(AppClock().instant())
    private val disk = SlowDisk()
    private val scope = CoroutineScope(Job() + Dispatchers.Main)
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var viewModel: DogViewModel
    private lateinit var measuredOn: LocalDate

    @Before
    fun setUp() {
        waitingFor("a phone with a dog") {
            phone = phones.start(disk)
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
            phone.store(session, puppy())
        }
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        viewModel =
            onMain {
                phones.closeAfterTest(
                    DogViewModel(sessions, phone.dogs(clock), phone.follower(clock), clock, SavedStateHandle()),
                )
            }
        scope.launch { viewModel.state.collect {} }
        measuredOn = waitingFor("the dog") { ready { it.sent && it.shown != null } }.weight().day(session.timeZone)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun <T> onMain(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

    private fun puppy() = Samples.puppy(clock.today(session), session.timeZone)

    private suspend fun ready(until: (DogPage) -> Boolean) = viewModel.state.mapNotNull { it.ready }.first(until)

    private fun DogRecord.weight() = weights.single()

    private fun DogPage.weight() = checkNotNull(shown).weight()

    /** The dialog stays open until it is saved. */
    private fun open(until: (Weight) -> Boolean): Weight {
        waitingFor("the change to be on its way") {
            ready { state -> state.expected?.weight()?.let(until) == true }
        }
        return onMain {
            viewModel.startCorrecting("Test", viewModel.expected().id)
            checkNotNull(viewModel.weightForm.value).before
        }
    }

    private fun DogViewModel.expected() = checkNotNull(checkNotNull(state.value.ready).expected).weight()

    private fun save(
        kilos: String,
        daysBefore: Long,
        isTold: Boolean = false,
    ) = onMain {
        clock.now = clock.now.plusSeconds(1)
        val draft = WeightDraft(kilos, measuredOn.minusDays(daysBefore))
        viewModel.save(draft)
        assertEquals(isTold, viewModel.weightForm.value?.isWarned == true)
        if (isTold) viewModel.save(draft)
        assertEquals(null, viewModel.weightForm.value)
    }

    private fun setOnline(isOnline: Boolean) =
        waitingFor("the network") {
            phone.firestore.run { if (isOnline) enableNetwork() else disableNetwork() }.await()
        }

    private fun changedByBo(grams: Int) =
        waitingFor("Bo's change to be stored") {
            val bo = phones.start()
            Admin.setMember(session.householdId, bo.uid, "active")
            val theirs = session.copy(uid = bo.uid)
            val record = bo.dogs().observeRecord(theirs, puppy().dog).first { it.current && it.value.weights.size == 1 }
            val dog = record.value.copy(settings = puppy().settings)
            val change = checkNotNull(dog.changeWeight(dog.weight().copy(grams = grams)))
            bo.dogs(clock).change(theirs, "Test", change)
        }

    private fun stored() = phone.stored(session, phone.dogs(clock).observeRecord(session, puppy().dog)).weight()

    /** The server refuses a weight from three days ahead, which a phone with a wrong clock can send. */
    private fun saveRefused(kilos: String) {
        val now = clock.now
        clock.now = now.plus(Duration.ofDays(3))
        val ahead = clock.today(session)
        save(kilos, daysBefore = measuredOn.toEpochDay() - ahead.toEpochDay())
        clock.now = now.plusSeconds(2)
    }

    /** The job that Android runs in the app is what finds the first change on the server. */
    private fun refused(first: Weight): Weight =
        waitingFor("the refusal") {
            phone.saved.observe().first { logs -> logs?.logs.orEmpty().any { it.state == UnsavedLog.State.LOST } }
            phone.writes.confirm()
            ready { it.sent && it.weight().isLeftBy(first) }
        }.weight()

    private fun Weight.isLeftBy(first: Weight) = changedAt == first.changedAt && changedBy == session.uid

    @Test
    fun whatSomebodyElseStoredIsKeptWhenMyFirstChangeIsStoredAndMySecondRefused() {
        setOnline(false)
        open { true }
        save("3.47", daysBefore = 1)
        val first = open { it.day(session.timeZone) == measuredOn.minusDays(1) }
        saveRefused("3.6")
        open { it.grams == 3_600 }
        changedByBo(3_550)
        setOnline(true)
        val now = refused(first)
        assertEquals(3_550, now.grams)
        save("3.6", daysBefore = 2, isTold = true)
        assertEquals(3_550 to measuredOn.minusDays(2), stored().run { grams to day(session.timeZone) })
    }

    /** Refused for who sends it and not for what is in it, so that the server would take it the next time. */
    @Test
    fun whatSomebodyElseStoredIsKeptWhenITryMyRefusedChangeAgain() {
        setOnline(false)
        open { true }
        save("3.47", daysBefore = 1)
        val first = open { it.day(session.timeZone) == measuredOn.minusDays(1) }
        waitingFor("the note") { ready { it.weight() == first } }
        disk.hold()
        save("3.6", daysBefore = 1)
        open { it.grams == 3_600 }
        changedByBo(3_550)
        setOnline(true)
        waitingFor("the first change to be stored") { phone.firestore.waitForPendingWrites().await() }
        val now = waitingFor("Bo's figure") { ready { it.weight().grams == 3_550 } }.weight()
        assertEquals(true, now.isLeftBy(first))
        Admin.setMember(session.householdId, session.uid, "paused")
        disk.release()

        suspend fun logs(until: (List<UnsavedLog>) -> Boolean) =
            checkNotNull(phone.saved.observe().first { it != null && until(it.logs) }).logs
        val lost =
            waitingFor("the refusal") { logs { all -> all.any { it.state == UnsavedLog.State.LOST } } }
                .single { it.state == UnsavedLog.State.LOST }
        Admin.setMember(session.householdId, session.uid, "active")
        waitingFor("the first change to be confirmed") {
            phone.writes.confirm()
            logs { it.size == 1 }
        }
        phone.writes.tryAgain(lost.id)
        val unsettled = setOf(UnsavedLog.State.LOST, UnsavedLog.State.AGAIN)
        val after = waitingFor("the answer") { logs { all -> all.none { it.state in unsettled } } }
        assertEquals(3_550, stored().grams)
        assertEquals(listOf(UnsavedLog.State.OVERTAKEN), after.map { it.state })
    }

    @Test
    fun whatSomebodyElseStoredIsKeptWhenMySecondChangeCouldNotBeNoted() {
        setOnline(false)
        open { true }
        save("3.47", daysBefore = 1)
        val first = open { it.day(session.timeZone) == measuredOn.minusDays(1) }
        waitingFor("the note") { ready { it.weight() == first } }
        disk.hold()
        save("3.6", daysBefore = 1)
        open { it.grams == 3_600 }
        disk.fail()
        waitingFor("the note to fail") { viewModel.refused.first { it } }
        changedByBo(3_550)
        setOnline(true)
        val now = waitingFor("Bo's figure") { ready { it.sent && it.weight().grams == 3_550 } }.weight()
        assertEquals(true, now.isLeftBy(first))
        save("3.6", daysBefore = 2, isTold = true)
        assertEquals(3_550 to measuredOn.minusDays(2), stored().run { grams to day(session.timeZone) })
    }

    @Test
    fun everythingShownIsStoredWhenNobodyElseHasChangedAnything() {
        setOnline(false)
        open { true }
        save("3.5", daysBefore = 1)
        val first = open { it.grams == 3_500 }
        saveRefused("3.6")
        open { it.grams == 3_600 }
        setOnline(true)
        val now = refused(first)
        assertEquals(3_500, now.grams)
        save("3.6", daysBefore = 2, isTold = true)
        assertEquals(3_600 to measuredOn.minusDays(2), stored().run { grams to day(session.timeZone) })
    }
}
