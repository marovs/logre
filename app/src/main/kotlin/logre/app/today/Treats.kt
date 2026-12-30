package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import logre.app.data.EventRepository
import logre.domain.event.Treat
import logre.domain.event.TreatDraft
import logre.domain.event.check
import logre.domain.event.now
import logre.domain.event.treatsToRepeat
import java.time.Clock

interface TreatActions : EventActions {
    /** One tap in the sheet on something that the dog has got before. */
    fun give(treat: Treat)

    fun openPage()

    fun save(draft: TreatDraft)
}

/** The part of [TodayViewModel] that logs treats. */
class Treats(
    events: EventRepository,
    clock: Clock,
    saved: SavedStateHandle,
    scope: CoroutineScope,
    ready: () -> TodayState.Ready?,
) : Events(events, clock, saved, "treat", scope, ready),
    TreatActions {
    /** The sheet only has something to choose when the dog has got a treat lately. */
    override fun open(dogId: String) {
        super.open(dogId)
        if (toRepeat(dogId).isEmpty()) openPage()
    }

    private fun toRepeat(dogId: String) =
        ready().day(dogId)?.run { events.stored.treatsToRepeat(expected.foods) }.orEmpty()

    override fun openPage() = change { copy(isPage = true) }

    override fun give(treat: Treat) {
        val form = form.value ?: return
        add(form, form.event.now(treat, clock.instant()))
    }

    override fun save(draft: TreatDraft) {
        val form = form.value ?: return
        val foods = ready().foodsFor(form)
        save(form, form.event.check(draft, foods, clock.instant()) ?: return)
    }
}

/** With those that have been saved here but aren't stored yet. */
internal fun TodayState.Ready?.foodsFor(form: EventForm) =
    day(form.dogId)
        ?.expected
        ?.foods
        .orEmpty()
