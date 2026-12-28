package logre.app

import kotlinx.coroutines.flow.Flow
import logre.domain.Meal
import logre.domain.MealEntry
import logre.domain.MealKey
import logre.domain.Resolution
import java.time.LocalDate

/**
 * The writes return once the server has answered, which offline may be never. The change shows at once in [observe].
 * They throw [RefusedException] if the server says no.
 */
interface MealRepository {
    /** Every meal that somebody has logged on [from] or later. */
    fun observe(
        session: Session,
        dogId: String,
        from: LocalDate,
    ): Flow<Observed<List<Meal>>>

    /** Replaces this person's own entry as a whole, and leaves everyone else's alone. */
    suspend fun log(
        session: Session,
        dogId: String,
        key: MealKey,
        entry: MealEntry,
    )

    /** Changes only what differs in one entry, so that another person's change of something else survives. */
    suspend fun correct(
        session: Session,
        dogId: String,
        key: MealKey,
        before: MealEntry,
        after: MealEntry,
    )

    /** Stores an answer to whether it was the same meal. Null takes it back, and the question is asked again. */
    suspend fun answer(
        session: Session,
        dogId: String,
        key: MealKey,
        resolution: Resolution?,
    )
}
