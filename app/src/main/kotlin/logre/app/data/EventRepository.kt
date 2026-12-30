package logre.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import logre.domain.event.Event
import java.time.Instant

/** The writes return and throw as those of [MealRepository]. */
interface EventRepository {
    /**
     * Those that happened at [from] or later, and those that were deleted since then, whenever they happened. Answers at
     * once and never fails: null means that they haven't been read, or with [Observed.incomplete] that they can't be.
     */
    fun observe(
        session: Session,
        dogId: String,
        from: Instant,
    ): Flow<Observed<List<Event>?>>

    fun newId(): String

    suspend fun add(
        session: Session,
        dogId: String,
        event: Event,
    )

    /** Changes only what differs, so that another person's change of something else survives. */
    suspend fun correct(
        session: Session,
        dogId: String,
        before: Event,
        after: Event,
    )
}

/**
 * Two queries as one. A query that finds nothing on the phone can wait long for the server, and the server can refuse
 * events alone when its rules are older than the app. Neither may hold back the meals. [untilConfirmed] gives both the
 * same view of what is on its way, because the two may have the same event.
 */
internal fun eventsFrom(
    happened: Flow<Reading<List<Event>>>,
    deleted: Flow<Reading<List<Event>>>,
    untilConfirmed: (Flow<Reading<List<Event>?>>) -> Flow<Observed<List<Event>?>>,
): Flow<Observed<List<Event>?>> {
    val both: Flow<Reading<List<Event>?>> =
        combine(happened.orUnread(), deleted.orUnread()) { first, second ->
            { unsettled -> eventsFrom(first(unsettled), second(unsettled)) }
        }
    return untilConfirmed(both).unreadAtFirst().unreadIfItFails()
}

private fun Flow<Reading<List<Event>>>.orUnread(): Flow<Reading<List<Event>?>> =
    onStart<Reading<List<Event>?>> { emit { UNREAD } }

private fun eventsFrom(
    first: Observed<List<Event>?>,
    second: Observed<List<Event>?>,
) = Observed(
    value = first.value?.with(second.value),
    sent = first.sent && second.sent,
    current = first.current && second.current,
    incomplete = first.incomplete || second.incomplete,
    expected = first.expected?.with(second.expected),
    under = first.under + second.under,
)

private fun List<Event>.with(more: List<Event>?) = (this + more.orEmpty()).distinctBy { it.id }
