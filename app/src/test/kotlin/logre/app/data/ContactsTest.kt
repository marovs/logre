package logre.app.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import logre.app.FakeContacts
import logre.app.TestClock
import logre.domain.contact.Contact
import logre.domain.contact.ContactWatch.Companion.NOTICED_WITHIN
import logre.domain.contact.ContactWatch.Companion.PATIENCE
import logre.domain.contact.ContactWatch.Companion.SAVE_EVERY
import logre.domain.contact.LastContact
import logre.domain.contact.Remembered
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsTest {
    private val session = Session("ann", "home", ZoneOffset.UTC)
    private val opened = Instant.parse("2026-12-28T14:00:00Z")
    private val clock = TestClock(opened)
    private val answered = PageRead("ada", isAnswered = true)
    private val fromCopy = PageRead("ada", isAnswered = false)
    private val seen = mutableListOf<Contact>()
    private var timesRead = 0

    /** The clock follows the time of the test, unless a test moves it. */
    private fun TestScope.phone() = FakeContacts(clock) { testScheduler.currentTime }

    private fun TestScope.follow(
        phone: FakeContacts,
        pages: Flow<PageRead>,
        before: PageRead? = null,
    ): Job =
        backgroundScope
            .launch {
                phone.follow().follow(session, before, pages.onStart { timesRead++ }) { it }.collect {
                    seen +=
                        it.contact
                }
            }.also { runCurrent() }

    private fun TestScope.passes(time: Duration) {
        repeat(time.seconds.toInt()) {
            clock.now += Duration.ofSeconds(1)
            advanceTimeBy(1_000)
            runCurrent()
        }
    }

    private fun at(time: Duration) = LastContact.At(opened + time)

    @Test
    fun `a normal start checks and is then up to date, and is never marked`() =
        runTest {
            val pages = MutableStateFlow(fromCopy)
            follow(phone(), pages)
            passes(PATIENCE.minusSeconds(1))
            pages.value = answered
            passes(Duration.ofMinutes(10))
            assertEquals(listOf(Contact.Checking(LastContact.Never), Contact.UpToDate), seen)
        }

    @Test
    fun `a start without a connection is marked after a few seconds, with the time from the last run`() =
        runTest {
            val phone = phone()
            val pages = MutableStateFlow(answered)
            val run = follow(phone, pages)
            passes(Duration.ofMinutes(10))
            run.cancel()
            runCurrent()
            passes(Duration.ofHours(1))
            seen.clear()
            pages.value = fromCopy
            follow(phone, pages)
            val last = at(Duration.ofMinutes(10) - NOTICED_WITHIN)
            assertEquals(Contact.Checking(last), seen.last())
            passes(PATIENCE)
            assertEquals(Contact.NotUpToDate(last), seen.last())
            assertTrue(Contact.UpToDate !in seen)
        }

    @Test
    fun `what is stored if Android ends the app is never too new and only a little too old`() =
        runTest {
            val phone = phone()
            follow(phone, MutableStateFlow(answered))
            repeat(300) {
                passes(Duration.ofSeconds(1))
                val age =
                    Duration.between(
                        phone.stored.value.contacts
                            .getValue("ada")
                            .at,
                        clock.now,
                    )
                assertTrue(age >= minOf(NOTICED_WITHIN, Duration.between(opened, clock.now)), "$age")
                assertTrue(age <= NOTICED_WITHIN + SAVE_EVERY, "$age")
            }
        }

    @Test
    fun `small updates are not saved`() =
        runTest {
            val phone = phone()
            val pages = MutableStateFlow(0)
            backgroundScope.launch { phone.follow().follow(session, null, pages) { answered }.collect {} }
            repeat(30) {
                pages.value++
                passes(Duration.ofSeconds(1))
            }
            assertEquals(1, phone.saves)
        }

    @Test
    fun `a page that reads less than Today follows its own answers, but never says when Today was up to date`() =
        runTest {
            val phone = phone()
            phone.stored.value = Remembered(mapOf("ada" to phone.now()))
            val before = phone.stored.value
            passes(Duration.ofMinutes(5))
            val pages = MutableStateFlow(fromCopy)
            val run =
                backgroundScope.launch {
                    phone.follow().follow(session, null, pages, keeps = false) { it }.collect { seen += it.contact }
                }
            runCurrent()
            assertEquals(Contact.Checking(LastContact.At(opened)), seen.last())
            pages.value = answered
            passes(Duration.ofMinutes(5))
            assertEquals(Contact.UpToDate, seen.last())
            run.cancel()
            runCurrent()
            assertEquals(before, phone.stored.value)
            assertEquals(0, phone.saves)
        }

    @Test
    fun `a phone that has slept reads again, and is not up to date before it has an answer`() =
        runTest {
            val phone = phone()
            var hasConnection = true
            val pages = flow { if (hasConnection) emit(answered) else awaitCancellation() }
            follow(phone, pages)
            passes(Duration.ofMinutes(10))
            assertEquals(Contact.UpToDate, seen.last())
            assertEquals(1, timesRead)
            hasConnection = false
            phone.slept = Duration.ofHours(3)
            clock.now += Duration.ofHours(3)
            passes(Duration.ofSeconds(1))
            val last = at(Duration.ofMinutes(10) - NOTICED_WITHIN)
            assertEquals(Contact.Checking(last), seen.last())
            assertEquals(2, timesRead)
            assertEquals(
                last.time,
                phone.stored.value.contacts
                    .getValue("ada")
                    .at,
            )
            passes(PATIENCE)
            assertEquals(Contact.NotUpToDate(last), seen.last())
        }

    @Test
    fun `a page that closes in the middle of a sleep saves the time from before it`() =
        runTest {
            val phone = phone()
            val run = follow(phone, MutableStateFlow(answered))
            passes(Duration.ofMinutes(10))
            phone.slept = Duration.ofHours(3)
            clock.now += Duration.ofHours(3)
            run.cancel()
            runCurrent()
            val expected = opened + Duration.ofMinutes(10) - NOTICED_WITHIN
            assertEquals(
                expected,
                phone.stored.value.contacts
                    .getValue("ada")
                    .at,
            )
        }

    @Test
    fun `what was shown before comes first, and is not up to date`() =
        runTest {
            follow(phone(), flow { awaitCancellation() }, before = answered)
            assertIs<Contact.Checking>(seen.last())
            passes(PATIENCE)
            assertIs<Contact.NotUpToDate>(seen.last())
            assertTrue(Contact.UpToDate !in seen)
        }

    @Test
    fun `a clock that is moved while the page is open moves the time along`() =
        runTest {
            val pages = MutableStateFlow(answered)
            follow(phone(), pages)
            passes(Duration.ofSeconds(10))
            pages.value = fromCopy
            passes(PATIENCE)
            assertEquals(Contact.NotUpToDate(at(Duration.ZERO)), seen.last())
            clock.now -= Duration.ofHours(2)
            passes(Duration.ofSeconds(1))
            assertEquals(Contact.NotUpToDate(at(Duration.ofHours(-2))), seen.last())
        }

    @Test
    fun `a phone that cannot read what it stored still shows the page`() =
        runTest {
            val phone = phone().also { it.stored.value = Remembered(isIncomplete = true) }
            follow(phone, MutableStateFlow(fromCopy))
            assertEquals(Contact.Checking(LastContact.Unknown), seen.last())
        }

    @Test
    fun `a stored time is put right when the clock is, also for a dog that is not shown`() =
        runTest {
            val phone = phone()
            val pages = MutableStateFlow(answered)
            val run = follow(phone, pages)
            passes(Duration.ofSeconds(10))
            pages.value = answered.copy(dogId = "bob")
            passes(Duration.ofSeconds(10))
            run.cancel()
            runCurrent()
            clock.now -= Duration.ofHours(3)
            pages.value = fromCopy
            follow(phone, pages)
            val expected =
                mapOf(
                    "ada" to at(Duration.ofHours(-3)).time,
                    "bob" to at(Duration.ofSeconds(10 - 3 * 3_600)).time,
                )
            assertEquals(
                expected,
                phone.stored.value.contacts
                    .mapValues { it.value.at },
            )
        }
}
