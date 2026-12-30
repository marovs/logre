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
import java.time.Clock

interface NapActions : EventActions {
    /** One tap in the sheet. */
    fun start()

    /** One tap in the sheet. Stores nothing when somebody has ended or undone the nap already. */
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

    override fun end(nap: Event) = change(nap) { takeIf { it.isOpenNap }?.ended(clock.instant()) }

    override fun openPage() = change { copy(isPage = true) }

    override fun save(draft: SpanDraft) {
        val form = form.value ?: return
        save(form, form.event.check(draft, clock.instant()) ?: return)
    }
}
