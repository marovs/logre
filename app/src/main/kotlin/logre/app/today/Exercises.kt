package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import logre.app.data.EventRepository
import logre.domain.event.Exercise
import logre.domain.event.ExerciseKind
import logre.domain.event.SpanDraft
import logre.domain.event.begins
import logre.domain.event.check
import java.time.Clock

interface ExerciseActions : EventActions {
    /** One tap in the sheet. */
    fun log(kind: ExerciseKind)

    fun openPage()

    fun save(draft: SpanDraft)
}

/** The part of [TodayViewModel] that logs walks, play and training. */
class Exercises(
    events: EventRepository,
    clock: Clock,
    saved: SavedStateHandle,
    scope: CoroutineScope,
    ready: () -> TodayPage?,
) : Events(events, clock, saved, "exercise", scope, ready),
    ExerciseActions {
    override fun log(kind: ExerciseKind) {
        val form = form.value ?: return
        add(form, form.event.begins(Exercise(kind), clock.instant()))
    }

    override fun openPage() = change { copy(isPage = true) }

    override fun save(draft: SpanDraft) {
        val form = form.value ?: return
        save(form, form.event.check(draft, clock.instant()) ?: return)
    }
}
