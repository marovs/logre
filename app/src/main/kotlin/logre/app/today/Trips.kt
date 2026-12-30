package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import logre.app.data.EventRepository
import logre.domain.event.Happened
import logre.domain.event.Stool
import logre.domain.event.TripDraft
import logre.domain.event.check
import logre.domain.event.now
import java.time.Clock

interface TripActions : EventActions {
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
}

/** The part of [TodayViewModel] that logs trips. */
class Trips(
    events: EventRepository,
    clock: Clock,
    saved: SavedStateHandle,
    scope: CoroutineScope,
    ready: () -> TodayState.Ready?,
) : Events(events, clock, saved, "trip", scope, ready),
    TripActions {
    override fun openPage(
        isAccident: Boolean,
        stool: Stool?,
    ) = change { copy(isPage = true, isAccident = isAccident, stool = stool) }

    override fun log(
        happened: Happened,
        isAccident: Boolean,
        stool: Stool?,
    ) {
        val form = form.value ?: return
        add(form, form.event.now(happened, isAccident, stool, clock.instant()) ?: return)
    }

    override fun save(draft: TripDraft) {
        val form = form.value ?: return
        save(form, form.event.check(draft, clock.instant()) ?: return)
    }
}
