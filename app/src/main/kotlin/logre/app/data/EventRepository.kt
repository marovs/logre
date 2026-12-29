package logre.app.data

import kotlinx.coroutines.flow.Flow
import logre.domain.event.Event
import java.time.Instant

/** The writes return and throw as those of [MealRepository]. */
interface EventRepository {
    /** Those that happened at [from] or later, and those that were deleted since then, whenever they happened. */
    fun observe(
        session: Session,
        dogId: String,
        from: Instant,
    ): Flow<Observed<List<Event>>>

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
