package logre.app.dog

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.SlowDisk
import logre.app.data.AppClock
import logre.app.data.FirestoreSessions
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.today
import logre.app.newSettings
import logre.app.waitUntilConfirmed
import logre.app.waitingFor
import logre.app.writtenAndRead
import logre.domain.dog.AdultWeight
import logre.domain.dog.DogDraft
import logre.domain.dog.LifeStage
import logre.domain.dog.Sex
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.changeDog
import logre.domain.dog.check
import logre.domain.dog.toDraft
import logre.domain.unsaved.UnsavedLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The form for a new dog is saved again, because the first time didn't show or the app was ended. */
@RunWith(AndroidJUnit4::class)
class AddedTwiceTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private val disk = SlowDisk()
    private val scope = CoroutineScope(Job() + Dispatchers.Main)
    private val opened = ViewModelStore()
    private var saved = SavedStateHandle()
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var viewModel: DogViewModel

    @Before
    fun setUp() {
        waitingFor("a phone") {
            phone = phones.start(disk)
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
        }
        open()
        waitingFor("the empty list") { ready { it.current && it.sent } }
    }

    @After
    fun tearDown() = scope.cancel()

    private fun <T> onMain(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

    private fun open() {
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        viewModel =
            onMain {
                DogViewModel(
                    sessions,
                    phone.dogs(clock),
                    phone.follower(clock),
                    clock,
                    saved,
                ).also { opened.put("dogs", it) }
            }
        scope.launch { viewModel.state.collect {} }
    }

    private suspend fun ready(until: (DogState.Ready) -> Boolean) =
        viewModel.state.filterIsInstance<DogState.Ready>().first(until)

    private val draft get() = DogDraft("Test", clock.today(session).minusWeeks(12), Sex.FEMALE, "", "8", "")

    private fun save() = onMain { viewModel.save(draft, WeightDraft("3.4", clock.today(session))) }

    /** What Android has saved for the app while the form is open. */
    private fun startAdding(): SavedStateHandle =
        onMain {
            viewModel.startAdding()
            saved.writtenAndRead()
        }

    private fun namesOnServer() = documents("dogs").map { it["name"] }

    private fun documents(path: String) =
        waitingFor("the documents in $path") {
            phone.firestore
                .collection("households/${session.householdId}/$path")
                .get(Source.SERVER)
                .await()
                .documents
                .map { it.data.orEmpty() }
        }

    private fun assertStoredOnce(dogId: String) {
        phone.writes.waitUntilConfirmed(session)
        assertEquals(listOf("Test"), namesOnServer())
        assertEquals(listOf(3_400L), documents("dogs/$dogId/weights").map { it["grams"] })
        assertEquals(setOf("adultWeight", "lifeStage"), documents("dogs/$dogId/settings").map { it["kind"] }.toSet())
        assertEquals(2, documents("dogs/$dogId/settings").size)
    }

    @Test
    fun aNewDogIsToldAboutFromTheTapAndIsAmongTheDogsOnceItIsNoted() {
        disk.hold()
        startAdding()
        save()
        val coming = waitingFor("the dog to be on its way") { ready { it.coming.isNotEmpty() } }
        assertEquals("Test", coming.coming.single().name)
        assertTrue(coming.dogs.isEmpty())
        assertFalse(coming.sent)
        disk.release()
        val stored = waitingFor("the dog") { ready { it.dogs.isNotEmpty() && it.coming.isEmpty() && it.sent } }
        assertStoredOnce(stored.dogs.single().id)
    }

    @Test
    fun aNewDogThatCouldNotBeNotedIsSaidNotToBeSaved() {
        disk.hold()
        startAdding()
        save()
        waitingFor("the dog to be on its way") { ready { it.coming.isNotEmpty() } }
        disk.fail()
        val after = waitingFor("the note to fail") { ready { it.coming.isEmpty() && it.sent } }
        waitingFor("the message") { viewModel.refused.first { it } }
        assertTrue(after.dogs.isEmpty())
        assertEquals(emptyList<Any?>(), namesOnServer())
    }

    @Test
    fun aFormThatComesBackAfterAnOfflineSaveClosesAndAddsNoSecondDog() {
        waitingFor("no network") { phone.firestore.disableNetwork().await() }
        val before = startAdding()
        val id = checkNotNull(viewModel.form.value).id
        save()
        waitingFor("the dog") { ready { it.dogs.isNotEmpty() } }
        onMain { opened.clear() }
        phone = waitingFor("the app to start again") { phones.restart(phone) }
        saved = before
        open()
        assertNotNull(viewModel.form.value)
        waitingFor("the dog that was saved") { ready { it.shown?.dog?.id == id } }
        waitingFor("the form to close") { viewModel.form.first { it == null } }
        save()
        waitingFor("the answer") { phone.writes.confirm() }
        assertStoredOnce(id)
    }

    @Test
    fun aFormThatComesBackCanBeSavedWhenOnlyTheNoteOfTheFirstWasStored() {
        waitingFor("no network") { phone.firestore.disableNetwork().await() }
        val before = startAdding()
        val id = checkNotNull(viewModel.form.value).id
        save()
        waitingFor("the dog") { ready { it.dogs.isNotEmpty() } }
        onMain { opened.clear() }
        waitingFor("the app to be ended before the dog was sent") {
            phone.firestore.terminate().await()
            phone.firestore.clearPersistence().await()
        }
        phone = waitingFor("the app to start again") { phones.restart(phone) }
        waitingFor("the server to be asked") { phone.writes.confirm() }
        assertEquals(listOf(UnsavedLog.State.LOST), logs().map { it.state })
        saved = before
        open()
        waitingFor("the list") { ready { it.current } }
        assertEquals(id, viewModel.form.value?.id)
        save()
        waitingFor("the dog") { ready { it.dogs.isNotEmpty() && it.sent } }
        assertStoredOnce(id)
        assertEquals(emptyList<UnsavedLog>(), logs())
    }

    @Test
    fun aWeightThatIsSavedAgainFromTheSameDialogAfterTheAppWasEndedIsStoredOnce() {
        startAdding()
        save()
        val dogId = waitingFor("the dog") { ready { it.shown != null && it.sent } }.dogs.single().id
        phone.writes.waitUntilConfirmed(session)
        waitingFor("no network") { phone.firestore.disableNetwork().await() }
        val again = WeightDraft("3.6", clock.today(session))
        onMain { viewModel.log(dogId, "from the dialog", again) }
        waitingFor("the weight") { ready { it.shown?.weights?.size == 2 } }
        onMain { opened.clear() }
        phone = waitingFor("the app to start again") { phones.restart(phone) }
        open()
        waitingFor("the weight that was saved") { ready { it.shown?.weights?.size == 2 } }
        onMain { viewModel.log(dogId, "from the dialog", again) }
        waitingFor("the answer") { phone.writes.confirm() }
        phone.writes.waitUntilConfirmed(session)
        assertEquals(setOf(3_400L, 3_600L), documents("dogs/$dogId/weights").map { it["grams"] }.toSet())
        assertEquals(2, documents("dogs/$dogId/weights").size)
        assertFalse(viewModel.refused.value)
    }

    private fun logs() = waitingFor("the list of logs") { phone.saved.now() }?.logs.orEmpty()

    @Test
    fun theSameNewDogOnceMoreNeverUndoesWhatSomebodyElseHasChanged() {
        startAdding()
        save()
        val mine = waitingFor("the dog") { ready { it.sent && it.shown?.weights?.size == 1 } }
        val record = checkNotNull(mine.shown)
        val other = waitingFor("another phone") { phones.start() }
        Admin.setMember(session.householdId, other.uid, "active")
        waitingFor("their change") {
            val checked = checkNotNull(record.toDraft('.').copy(name = "Theirs").check(clock.today(session), record))
            other.dogs(clock).change(session.copy(uid = other.uid), record.changeDog(checked))
        }
        val now = clock.instant()
        val weight = Weight("again", 3_400, now, now)
        assertThrows(RefusedException::class.java) {
            waitingFor("the refusal") {
                val again = record.dog.copy(createdAt = now)
                phone.dogs(clock).add(session, again, listOf(AdultWeight(8_000, 8_000), LifeStage.Puppy), weight)
            }
        }
        assertEquals(listOf("Theirs"), namesOnServer())
        assertEquals(1, documents("dogs/${record.dog.id}/weights").size)
        assertEquals(2, documents("dogs/${record.dog.id}/settings").size)
    }
}
