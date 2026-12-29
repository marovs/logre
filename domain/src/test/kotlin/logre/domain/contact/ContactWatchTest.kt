package logre.domain.contact

import logre.domain.contact.ContactWatch.Companion.LONGEST_SILENCE
import logre.domain.contact.ContactWatch.Companion.NOTICED_WITHIN
import logre.domain.contact.ContactWatch.Companion.PATIENCE
import logre.domain.contact.ContactWatch.Companion.SAVE_EVERY
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContactWatchTest {
    private val opened = Moment(Instant.parse("2026-12-28T14:00:00Z"), Duration.ofHours(10), start = 7)
    private val yesterday = opened - Duration.ofDays(1)

    private fun after(seconds: Long) = opened - Duration.ofSeconds(-seconds)

    private fun watch(dog: String = "ada") = ContactWatch(dog, opened)

    private fun ContactWatch.shows(
        isAnswered: Boolean,
        seconds: Long,
        dog: String = "ada",
    ) = shows(dog, isAnswered, after(seconds))

    /** Hears about every second, as the app does. */
    private fun ContactWatch.runs(seconds: LongRange) =
        seconds.fold(this) { watch, second -> watch.beat(after(second)) }

    private fun ContactWatch.contact(
        seconds: Long,
        stored: Map<String, Moment> = emptyMap(),
    ) = contact(Remembered(stored), after(seconds))

    private fun at(moment: Moment) = LastContact.At(moment.at)

    @Test
    fun `without an answer it checks for a few seconds and then says so`() {
        val stored = mapOf("ada" to yesterday)
        val watch = watch().shows(isAnswered = false, seconds = 0)
        assertEquals(Contact.Checking(at(yesterday)), watch.contact(0, stored))
        assertEquals(Contact.Checking(at(yesterday)), watch.contact(PATIENCE.seconds - 1, stored))
        assertEquals(Contact.NotUpToDate(at(yesterday)), watch.contact(PATIENCE.seconds, stored))
    }

    @Test
    fun `more from the phone's own copy does not make it wait longer`() {
        var watch = watch()
        for (second in 0..PATIENCE.seconds) watch = watch.shows(isAnswered = false, seconds = second)
        assertEquals(Contact.NotUpToDate(LastContact.Never), watch.contact(PATIENCE.seconds))
    }

    @Test
    fun `an answer makes it up to date, and it is checked again for a few seconds when that is lost`() {
        val answered = watch().shows(isAnswered = true, seconds = 2)
        assertEquals(Contact.UpToDate, answered.contact(2))
        val lost = answered.runs(3..60L).shows(isAnswered = false, seconds = 60)
        assertEquals(Contact.Checking(at(after(2))), lost.contact(60))
        assertEquals(Contact.NotUpToDate(at(after(2))), lost.contact(60 + PATIENCE.seconds))
        assertEquals(Contact.UpToDate, lost.shows(isAnswered = true, seconds = 70).contact(70))
    }

    @Test
    fun `the last contact is from before the connection can have died, and not older than the answer`() {
        val answered = watch().shows(isAnswered = true, seconds = 2)
        val lostAt = 600L
        val lost = answered.runs(3..lostAt).shows(isAnswered = false, seconds = lostAt)
        assertEquals(Contact.Checking(at(after(lostAt - NOTICED_WITHIN.seconds))), lost.contact(lostAt))
        val soon = answered.runs(3..NOTICED_WITHIN.seconds)
        assertEquals(
            Contact.Checking(at(after(2))),
            soon.shows(false, NOTICED_WITHIN.seconds).contact(NOTICED_WITHIN.seconds),
        )
    }

    @Test
    fun `more answers while it is up to date are no newer contact`() {
        var watch = watch()
        for (second in 0..30L) watch = watch.shows(isAnswered = true, seconds = second)
        val lost = watch.shows(isAnswered = false, seconds = 31)
        assertEquals(Contact.Checking(at(opened)), lost.contact(31))
    }

    @Test
    fun `another dog has its own last contact`() {
        val stored = mapOf("ada" to yesterday - Duration.ofDays(1), "bob" to yesterday)
        val ada = watch().shows(isAnswered = true, seconds = 0).runs(1..10L)
        val bob = ada.shows(isAnswered = false, seconds = 11, dog = "bob")
        assertEquals(Contact.Checking(at(yesterday)), bob.contact(11, stored))
        assertEquals(Contact.NotUpToDate(at(yesterday)), bob.contact(30, stored))
        assertEquals(Contact.Checking(LastContact.Never), bob.contact(11))
        val back = bob.shows(isAnswered = false, seconds = 30)
        assertEquals(Contact.NotUpToDate(at(opened)), back.contact(30, stored))
    }

    @Test
    fun `a dog that is shown without a connection is marked at once when the last one was`() {
        val ada = watch().shows(isAnswered = false, seconds = 0)
        val bob = ada.shows(isAnswered = false, seconds = 60, dog = "bob")
        assertEquals(Contact.NotUpToDate(LastContact.Never), bob.contact(60))
    }

    @Test
    fun `a stored time that cannot be right is unknown, and never up to date`() {
        val watch = watch().shows(isAnswered = false, seconds = 0)
        val future = mapOf("ada" to opened.copy(at = opened.at + Duration.ofDays(1), start = 6))
        assertEquals(Contact.Checking(LastContact.Unknown), watch.contact(0, future))
        assertEquals(Contact.NotUpToDate(LastContact.Unknown), watch.contact(60, future))
    }

    @Test
    fun `when something stored cannot be read, a dog without a time may have had one`() {
        val watch = watch().shows(isAnswered = false, seconds = 0)
        val left = Remembered(mapOf("bob" to yesterday), isIncomplete = true)
        assertEquals(Contact.NotUpToDate(LastContact.Unknown), watch.contact(left, after(60)))
        val bob = watch.shows(isAnswered = false, seconds = 1, dog = "bob")
        assertEquals(Contact.NotUpToDate(at(yesterday)), bob.contact(left, after(60)))
    }

    @Test
    fun `two dogs that are both up to date keep a time each`() {
        val ada = watch().shows(isAnswered = true, seconds = 0)
        val bob = ada.shows(isAnswered = true, seconds = 10, dog = "bob").runs(11..600L)
        assertEquals(mapOf("ada" to opened, "bob" to after(600 - NOTICED_WITHIN.seconds)), bob.unsaved())
    }

    @Test
    fun `every time is put right and saved when the clock has been changed`() {
        val hour = Duration.ofHours(1)

        fun early(seconds: Long) = after(seconds).let { it.copy(at = it.at - hour) }
        val stored =
            Remembered(mapOf("ada" to opened - Duration.ofMinutes(10), "bob" to opened - Duration.ofMinutes(20)))
        val watch = watch().shows(isAnswered = false, seconds = 0)
        assertEquals(emptyMap(), watch.putRight(stored, after(1)).toSave())
        val moved = watch.beat(early(1)).putRight(stored, early(1))
        assertEquals(stored.contacts.mapValues { it.value.copy(at = it.value.at - hour) }, moved.toSave())
        val saved = moved.handedOver(moved.toSave())
        assertEquals(emptyMap(), saved.beat(early(2)).putRight(stored, early(2)).toSave())
    }

    @Test
    fun `a clock that is changed while the page is open changes its own time too`() {
        fun early(seconds: Long) = after(seconds).let { it.copy(at = it.at - Duration.ofHours(1)) }
        val answered = watch().shows(isAnswered = true, seconds = 0).runs(1..10L)
        val watch = answered.handedOver(answered.toSave()).beat(early(11)).putRight(Remembered(), early(11))
        assertEquals(mapOf("ada" to early(0)), watch.unsaved())
    }

    @Test
    fun `how long it waits does not depend on the clock`() {
        val watch = watch().shows(isAnswered = false, seconds = 0)
        val moved = after(PATIENCE.seconds).let { it.copy(at = it.at - Duration.ofDays(1)) }
        assertEquals(Contact.NotUpToDate(LastContact.Never), watch.contact(Remembered(), moved))
        val soon = after(1).let { it.copy(at = it.at + Duration.ofDays(1)) }
        assertEquals(Contact.Checking(LastContact.Never), watch.contact(Remembered(), soon))
    }

    @Test
    fun `after a sleep nothing is up to date, and the time is from before it`() {
        val answered = watch().shows(isAnswered = true, seconds = 0).runs(1..300L)
        assertFalse(answered.hasSlept(after(300 + LONGEST_SILENCE.seconds)))
        val woken = 300 + LONGEST_SILENCE.seconds + 1
        assertTrue(answered.hasSlept(after(woken)))
        val again = answered.startedAgain(after(woken))
        val before = at(after(300 - NOTICED_WITHIN.seconds))
        assertEquals(Contact.Checking(before), again.contact(woken))
        assertEquals(Contact.NotUpToDate(before), again.contact(woken + PATIENCE.seconds))
    }

    @Test
    fun `it is saved when contact is made, now and then, and when it is lost`() {
        val saves = mutableListOf<Long>()
        var watch = watch()

        fun save(second: Long) {
            val due = watch.toSave()
            if (due.isNotEmpty()) saves += second
            watch = watch.handedOver(due)
        }
        for (second in 0..600L) {
            watch = if (second % 7 == 0L) watch.shows(true, second) else watch.beat(after(second))
            save(second)
        }
        val first = NOTICED_WITHIN.seconds + SAVE_EVERY.seconds
        assertEquals(listOf(0L) + (first..600 step SAVE_EVERY.seconds), saves)
        for (second in 601..700L) {
            watch = watch.shows(isAnswered = false, seconds = second)
            save(second)
        }
        assertEquals(601, saves.last())
        assertEquals(emptyMap(), watch.unsaved())
    }

    @Test
    fun `what is saved is never newer than what is shown, and at most a little older`() {
        var watch = watch()
        var saved = emptyMap<String, Moment>()
        for (second in 0..600L) {
            watch = if (second == 0L) watch.shows(true, second) else watch.beat(after(second))
            saved = saved + watch.toSave()
            watch = watch.handedOver(watch.toSave())
            val age = after(second).sinceStart - saved.getValue("ada").sinceStart
            assertTrue(second < NOTICED_WITHIN.seconds || age >= NOTICED_WITHIN, "$second: $age")
            assertTrue(age <= NOTICED_WITHIN + SAVE_EVERY, "$second: $age")
        }
    }

    @Test
    fun `a page that closes saves the rest`() {
        val watch = watch().shows(isAnswered = true, seconds = 0)
        val handedOver = watch.handedOver(watch.toSave()).runs(1..100L)
        assertEquals(emptyMap(), handedOver.toSave())
        assertEquals(mapOf("ada" to after(100 - NOTICED_WITHIN.seconds)), handedOver.unsaved())
    }
}
