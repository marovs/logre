package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import logre.app.data.EventRepository
import logre.domain.event.Event
import logre.domain.event.Sleep
import logre.domain.event.SpanDraft
import logre.domain.event.begins
import logre.domain.event.check
import logre.domain.event.ended
import logre.domain.event.isOpenNap
import logre.domain.event.sleepNow
import java.time.Clock
import java.time.Instant

interface NapActions : EventActions {
    /** One tap in the sheet. */
    fun start()

    /**
     * One tap in the sheet. Opens the page for a nap that the logs don't say goes on, because it may have ended long
     * ago. Does nothing when somebody has ended or undone it already.
     */
    fun end(nap: Event)

    fun openPage()

    fun save(draft: SpanDraft)
}

/** The part of [TodayViewModel] that logs sleep. */
class Naps(
    events: EventRepository,
    clock: Clock,
    saved: SavedStateHandle,
    scope: CoroutineScope,
    ready: () -> TodayPage?,
) : Events(events, clock, saved, "nap", scope, ready),
    NapActions {
    override fun start() {
        val form = form.value ?: return
        add(form, form.event.begins(Sleep, clock.instant()))
    }

    override fun end(nap: Event) {
        val dogId = form.value?.dogId ?: return
        val day = ready().day(dogId) ?: return
        when {
            day.doubts(nap) -> correct(dogId, nap, asksForEnd = true)
            else -> change(nap) { takeIf { it.isOpenNap }?.ended(clock.instant()) }
        }
    }

    /** The start for a nap that is doubted. It can't be saved, so the person must say when the nap ended. */
    override fun suggestedEnd(
        day: ShownDay,
        event: Event,
    ): Instant = if (day.doubts(event)) event.startedAt else super.suggestedEnd(day, event)

    private fun ShownDay.doubts(nap: Event) =
        events.expected
            .sleepNow(clock.instant())
            .doubted
            .any { it.event.id == nap.id && it.event.isOpenNap }

    override fun openPage() = change { copy(isPage = true) }

    override fun save(draft: SpanDraft) {
        val form = form.value ?: return
        save(form, form.event.check(draft, clock.instant()) ?: return)
    }
}
