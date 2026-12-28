package logre.app

import kotlinx.coroutines.flow.Flow
import logre.domain.Meal
import logre.domain.MealKey

data class ObservedMeal(
    val meal: Meal,
    /** Everything logged on this phone has reached the server. */
    val sent: Boolean,
    /** Read from the server, so other people's logs are included. */
    val current: Boolean,
)

interface MealRepository {
    fun observe(
        session: Session,
        key: MealKey,
    ): Flow<ObservedMeal>

    /**
     * Returns once the server has answered, which offline may be never. The log shows in [observe] at once.
     * Throws [RefusedException] if the server says no.
     */
    suspend fun logGiven(
        session: Session,
        key: MealKey,
    )
}
