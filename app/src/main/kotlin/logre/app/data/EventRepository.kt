package logre.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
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
 * events alone when its rules are older than the app. Neither may hold back the meals.
 */
internal fun eventsFrom(
    happened: Flow<Observed<List<Event>>>,
    deleted: Flow<Observed<List<Event>>>,
): Flow<Observed<List<Event>?>> =
    combine(happened.orUnread(), deleted.orUnread()) { first, second ->
        Observed(
            value = first.value?.with(second.value),
            sent = first.sent && second.sent,
            current = first.current && second.current,
            incomplete = first.incomplete || second.incomplete,
            expected = first.expected?.with(second.expected),
            under = first.under + second.under,
        )
    }.catch {
        if (it !is AccessLostException && it !is NoConnectionException) throw it
        emit(Observed(null, sent = true, current = true, incomplete = true))
    }

private fun List<Event>.with(more: List<Event>?) = (this + more.orEmpty()).distinctBy { it.id }

private fun Flow<Observed<List<Event>>>.orUnread(): Flow<Observed<List<Event>?>> =
    map<_, Observed<List<Event>?>> { it }
        .onStart { emit(Observed(null, sent = true, current = false, incomplete = false)) }
