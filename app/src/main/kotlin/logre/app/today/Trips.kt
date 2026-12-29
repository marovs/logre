package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import logre.app.data.EventRepository
import logre.app.data.NotNotedException
import logre.app.data.Observed
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.ui.savedValue
import logre.domain.dog.Version
import logre.domain.event.Event
import logre.domain.event.Happened
import logre.domain.event.LastTrip
import logre.domain.event.Stool
import logre.domain.event.TripDraft
import logre.domain.event.TripToLog
import logre.domain.event.check
import logre.domain.event.comparedWith
import logre.domain.event.lastTrip
import logre.domain.event.now
import logre.domain.event.recent
import logre.domain.event.saysTheSameAs
import logre.domain.event.trips
import java.io.Serializable
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/** The days that Today shows, with today. */
internal const val TRIP_DAYS = 3L

internal fun Session.tripsFrom(today: LocalDate): Instant =
    today.minusDays(TRIP_DAYS - 1).atStartOfDay(timeZone).toInstant()

/** What has happened to one dog in the last days, besides meals. */
data class ShownTrips(
    val stored: List<Event> = emptyList(),
    /** Newest first, with those that can still be restored. */
    val recent: List<Event> = emptyList(),
    val last: LastTrip = LastTrip(),
    /** Without it, [stored] is only what was on the screen before. */
    val isRead: Boolean = true,
    val incomplete: Boolean = false,
    /** Only for forms and what is saved. */
    val expected: List<Event> = stored,
    val under: Set<Version> = emptySet(),
)

/** Until they have been read again, those that were [known] stay on the screen. */
internal fun Observed<List<Event>?>.shown(known: ShownTrips?): ShownTrips {
    val read = value
    return when {
        read != null ->
            ShownTrips(
                stored = read.trips(),
                incomplete = incomplete,
                expected = expected.orEmpty().trips(),
                under = under,
            )
        incomplete -> ShownTrips(isRead = false, incomplete = true)
        else -> (known ?: ShownTrips()).copy(isRead = false)
    }
}

/** On the outside of everything that waits for an answer, so that the time never stands still on an old page. */
internal fun TodayState.Ready.withTripsAt(now: Instant) = copy(shown = shown?.run { copy(trips = trips.at(now)) })

internal fun ShownTrips.at(now: Instant) = copy(recent = stored.recent(now), last = stored.lastTrip(now))

/** The sheet, and the page for what isn't in it. */
data class TripForm(
    val session: Session,
    val dogId: String,
    val dogName: String,
    val trip: TripToLog,
    /** The trip being corrected, as far as this person has been told. */
    val seen: Event? = trip.before,
    val under: Set<Version> = emptySet(),
    val isPage: Boolean = false,
    /** Chosen in the sheet before the page was opened. */
    val isAccident: Boolean = false,
    val stool: Stool? = null,
) : Serializable {
    /** The person has pressed save once, and been told what has changed. */
    val isWarned: Boolean get() = trip.before?.let { seen?.saysTheSameAs(it) } == false
}

internal fun TodayState.Ready?.day(dogId: String): ShownDay? = this?.shown?.takeIf { it.record.dog.id == dogId }

/** It comes back after it was saved, if the app was ended before Android noted that it was closed. */
internal fun TripForm.isStoredIn(day: ShownDay?) = trip.before == null && day.tripWith(trip.id) != null

/** Null while nobody can tell what a correction would replace. */
internal fun TodayState.Ready?.dayFor(form: TripForm): ShownDay? =
    day(form.dogId)?.takeIf { form.trip.before == null || it.trips.isRead || it.tripWith(form.trip.id) != null }

internal fun ShownDay?.tripWith(id: String): Event? = this?.trips?.expected?.find { it.id == id }

/** A log names the dog it was made for, also if the screen has moved on by then. */
interface TripActions {
    fun open(dogId: String)

    fun undo(
        dogId: String,
        trip: Event,
    )

    fun restore(
        dogId: String,
        trip: Event,
    )

    fun correct(
        dogId: String,
        trip: Event,
    )

    /** One tap in the sheet. */
    fun log(
        happened: Happened,
        isAccident: Boolean,
        stool: Stool?,
    )

    fun openPage(
        isAccident: Boolean,
        stool: Stool?,
    )

    fun save(draft: TripDraft)

    fun close()

    fun now(): Instant
}

/** The part of [TodayViewModel] that logs trips. */
class Trips(
    private val events: EventRepository,
    private val clock: Clock,
    saved: SavedStateHandle,
    private val scope: CoroutineScope,
    private val ready: () -> TodayState.Ready?,
) : TripActions {
    private val opened = saved.savedValue<TripForm>("trip")
    val form: StateFlow<TripForm?> = opened.flow

    override fun open(dogId: String) {
        val day = ready().day(dogId) ?: return
        val session = ready()?.session ?: return
        val trip = TripToLog(events.newId(), before = null, clock.instant(), session.uid, session.timeZone)
        opened.value = TripForm(session, dogId, day.record.dog.name, trip)
    }

    override fun correct(
        dogId: String,
        trip: Event,
    ) {
        val day = ready().day(dogId) ?: return
        val session = ready()?.session ?: return
        val shown = day.tripWith(trip.id) ?: trip
        val correction = TripToLog(trip.id, shown, shown.startedAt, session.uid, session.timeZone)
        opened.value =
            TripForm(session, dogId, day.record.dog.name, correction, under = day.trips.under, isPage = true)
    }

    override fun openPage(
        isAccident: Boolean,
        stool: Stool?,
    ) {
        opened.value = opened.value?.copy(isPage = true, isAccident = isAccident, stool = stool)
    }

    override fun log(
        happened: Happened,
        isAccident: Boolean,
        stool: Stool?,
    ) {
        val form = opened.value ?: return
        add(form, form.trip.now(happened, isAccident, stool, clock.instant()) ?: return)
    }

    private fun add(
        form: TripForm,
        event: Event,
    ) {
        val day = ready().day(form.dogId) ?: return
        if (!form.isStoredIn(day)) store { events.add(form.session, form.dogId, event) }
        close()
    }

    /** Stays open when the trip has been changed meanwhile. Saving once more stores the correction. */
    override fun save(draft: TripDraft) {
        val form = opened.value ?: return
        val corrected = form.trip.check(draft, clock.instant()) ?: return
        val before = form.trip.before ?: return add(form, corrected)
        val day = ready().dayFor(form) ?: return
        val seen = form.seen ?: before
        val now = day.tripWith(before.id) ?: seen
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
        trip: Event,
    ) = setDeleted(dogId, trip, clock.instant())

    override fun restore(
        dogId: String,
        trip: Event,
    ) = setDeleted(dogId, trip, null)

    private fun setDeleted(
        dogId: String,
        trip: Event,
        at: Instant?,
    ) {
        val session = ready()?.session ?: return
        val now = ready().day(dogId).tripWith(trip.id) ?: trip
        if (now.deleted == (at != null)) return
        store { events.correct(session, dogId, now, now.copy(deletedAt = at)) }
    }

    override fun close() {
        opened.value = null
    }

    override fun now(): Instant = clock.instant()

    /** Never waits for the server. The list of unsaved logs tells about one that failed, however it failed. */
    private fun store(write: suspend () -> Unit) {
        scope.launch {
            try {
                write()
            } catch (_: NotNotedException) {
            } catch (_: RefusedException) {
            }
        }
    }
}
