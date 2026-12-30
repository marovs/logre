package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import logre.app.data.EventRepository
import logre.app.data.Observed
import logre.app.data.Session
import logre.app.data.store
import logre.app.ui.savedValue
import logre.domain.dog.Versioned
import logre.domain.event.Event
import logre.domain.event.EventToLog
import logre.domain.event.LastExercise
import logre.domain.event.LastTrip
import logre.domain.event.SleepNow
import logre.domain.event.Stool
import logre.domain.event.ahead
import logre.domain.event.comparedWith
import logre.domain.event.exercises
import logre.domain.event.lastExercise
import logre.domain.event.lastTrip
import logre.domain.event.naps
import logre.domain.event.recent
import logre.domain.event.saysTheSameAs
import logre.domain.event.sleepNow
import logre.domain.event.treats
import logre.domain.event.trips
import java.io.Serializable
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/** The days that Today shows, with today. */
internal const val EVENT_DAYS = 3L

internal fun Session.eventsFrom(today: LocalDate): Instant =
    today.minusDays(EVENT_DAYS - 1).atStartOfDay(timeZone).toInstant()

/** What has happened to one dog in the last days, besides meals. */
data class ShownEvents(
    val stored: List<Event> = emptyList(),
    /** Newest first, with those that can still be restored. */
    val trips: List<Event> = emptyList(),
    val treats: List<Event> = emptyList(),
    val naps: List<Event> = emptyList(),
    val exercises: List<Event> = emptyList(),
    val lastTrip: LastTrip = LastTrip(),
    /** Logged for a time that hasn't come. It may have been given already, by somebody whose clock is ahead. */
    val treatAhead: Event? = null,
    val sleep: SleepNow = SleepNow(),
    val lastExercise: LastExercise = LastExercise(),
    /** Without it, [stored] is only what was on the screen before. */
    val isRead: Boolean = true,
    val incomplete: Boolean = false,
    /** Only for forms and what is saved. */
    val expected: List<Event> = stored,
    val under: Set<Versioned> = emptySet(),
)

/** Until they have been read again, those that were [known] stay on the screen. */
internal fun Observed<List<Event>?>.shown(known: ShownEvents?): ShownEvents {
    val read = value
    return when {
        read != null ->
            ShownEvents(stored = read, incomplete = incomplete, expected = expected.orEmpty(), under = under)
        incomplete -> ShownEvents(isRead = false, incomplete = true)
        else -> (known ?: ShownEvents()).copy(isRead = false)
    }
}

internal fun ShownEvents.at(now: Instant) =
    copy(
        trips = stored.trips().recent(now),
        treats = stored.treats().recent(now),
        lastTrip = stored.trips().lastTrip(now),
        treatAhead = stored.treats().ahead(now),
        naps = stored.naps().recent(now),
        exercises = stored.exercises().recent(now),
        sleep = stored.sleepNow(now),
        lastExercise = stored.lastExercise(now),
    )

/** The sheet, and the page for what isn't in it. */
data class EventForm(
    val session: Session,
    val dogId: String,
    val dogName: String,
    val event: EventToLog,
    /** The event being corrected, as far as this person has been told. */
    val seen: Event? = event.before,
    val under: Set<Versioned> = emptySet(),
    val isPage: Boolean = false,
    /** Chosen in the sheet for a trip before the page was opened. */
    val isAccident: Boolean = false,
    val stool: Stool? = null,
) : Serializable {
    /** The person has pressed save once, and been told what has changed. */
    val isWarned: Boolean get() = event.before?.let { seen?.saysTheSameAs(it) } == false
}

internal fun TodayPage?.day(dogId: String): ShownDay? = this?.shown?.takeIf { it.record.dog.id == dogId }

/** It comes back after it was saved, if the app was ended before Android noted that it was closed. */
internal fun EventForm.isStoredIn(day: ShownDay?) = event.before == null && day.eventWith(event.id) != null

/** Null while nobody can tell what a correction would replace. */
internal fun TodayPage?.dayFor(form: EventForm): ShownDay? =
    day(form.dogId)?.takeIf { form.event.before == null || it.events.isRead || it.eventWith(form.event.id) != null }

internal fun ShownDay?.eventWith(id: String): Event? = this?.events?.expected?.find { it.id == id }

/** What can be done with every type of event. It names the dog it was made for, also if the screen has moved on. */
interface EventActions {
    fun open(dogId: String)

    fun undo(
        dogId: String,
        event: Event,
    )

    fun restore(
        dogId: String,
        event: Event,
    )

    fun correct(
        dogId: String,
        event: Event,
    )

    fun close()

    fun now(): Instant
}

/** The part of [TodayViewModel] that is the same for every type of event. */
abstract class Events(
    private val events: EventRepository,
    protected val clock: Clock,
    saved: SavedStateHandle,
    key: String,
    private val scope: CoroutineScope,
    protected val ready: () -> TodayPage?,
) : EventActions {
    private val opened = saved.savedValue<EventForm>(key)
    val form: StateFlow<EventForm?> = opened.flow

    protected fun change(changed: EventForm.() -> EventForm) {
        opened.value = opened.value?.changed()
    }

    override fun open(dogId: String) {
        val day = ready().day(dogId) ?: return
        val session = ready()?.session ?: return
        val new = EventToLog(events.newId(), before = null, clock.instant(), session.uid, session.timeZone)
        opened.value = EventForm(session, dogId, day.record.dog.name, new)
    }

    override fun correct(
        dogId: String,
        event: Event,
    ) = correct(dogId, event, asksForEnd = false)

    /** What the page suggests for an event without an end. */
    protected open fun suggestedEnd(
        day: ShownDay,
        event: Event,
    ): Instant = clock.instant()

    protected fun correct(
        dogId: String,
        event: Event,
        asksForEnd: Boolean,
    ) {
        val day = ready().day(dogId) ?: return
        val session = ready()?.session ?: return
        val shown = day.eventWith(event.id) ?: event
        val end = shown.endedAt ?: suggestedEnd(day, shown)
        val correction = EventToLog(event.id, shown, shown.startedAt, session.uid, session.timeZone, end, asksForEnd)
        opened.value =
            EventForm(session, dogId, day.record.dog.name, correction, under = day.events.under, isPage = true)
    }

    protected fun add(
        form: EventForm,
        event: Event,
    ) {
        val day = ready().day(form.dogId) ?: return
        if (!form.isStoredIn(day)) store { events.add(form.session, form.dogId, event) }
        close()
    }

    /** From the sheet, so that nothing is typed. What it is changed from is as it is now. */
    protected fun change(
        event: Event,
        changed: Event.() -> Event?,
    ) {
        val form = opened.value ?: return
        val now = ready().day(form.dogId).eventWith(event.id) ?: return
        val after = now.changed() ?: return
        store { events.correct(form.session, form.dogId, now, after) }
        close()
    }

    /** Stays open when the event has been changed meanwhile. Saving once more stores the correction. */
    protected fun save(
        form: EventForm,
        corrected: Event,
    ) {
        val before = form.event.before ?: return add(form, corrected)
        val day = ready().dayFor(form) ?: return
        val seen = form.seen ?: before
        val now = day.eventWith(before.id) ?: seen
        if (!now.saysTheSameAs(seen)) {
            opened.value = form.copy(seen = now)
            return
        }
        val compared = before.comparedWith(corrected, now, form.under)
        store { events.correct(form.session, form.dogId, compared, corrected.copy(deletedAt = compared.deletedAt)) }
        close()
    }

    override fun undo(
        dogId: String,
        event: Event,
    ) = setDeleted(dogId, event, clock.instant())

    override fun restore(
        dogId: String,
        event: Event,
    ) = setDeleted(dogId, event, null)

    private fun setDeleted(
        dogId: String,
        event: Event,
        at: Instant?,
    ) {
        val session = ready()?.session ?: return
        val now = ready().day(dogId).eventWith(event.id) ?: event
        if (now.deleted == (at != null)) return
        store { events.correct(session, dogId, now, now.copy(deletedAt = at)) }
    }

    override fun close() {
        opened.value = null
    }

    override fun now(): Instant = clock.instant()

    /** The bar for what wasn't saved has an event also when it couldn't be noted. */
    private fun store(write: suspend () -> Unit) = scope.store(onNotNoted = {}, write = write)
}
