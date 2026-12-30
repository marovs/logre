package logre.app.data

import kotlinx.coroutines.flow.Flow
import logre.domain.dog.Dog
import logre.domain.dog.DogChange
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import logre.domain.food.Food

/**
 * The writes return once the server has answered, which offline may be never. The change shows at once in what is
 * observed once the phone has noted it, and in [Observed.expected] from the start. They throw [RefusedException] if the
 * server says no.
 */
interface DogRepository {
    fun observeDogs(session: Session): Flow<Observed<List<Dog>>>

    /** [tells] is for the page that tells what others have changed. What came late counts from when it is read there. */
    fun observeRecord(
        session: Session,
        dog: Dog,
        tells: Boolean = false,
    ): Flow<Observed<DogRecord>>

    fun newId(): String

    suspend fun add(
        session: Session,
        dog: Dog,
        settings: List<SettingValue>,
        weight: Weight,
    )

    suspend fun change(
        session: Session,
        change: DogChange,
    )

    suspend fun change(
        session: Session,
        dogId: String,
        change: WeightChange,
    )

    suspend fun addSetting(
        session: Session,
        dogId: String,
        value: SettingValue,
    )

    /** Changes only what differs from [before], or adds the food if that is null. Stores [mix] in the same write. */
    suspend fun saveFood(
        session: Session,
        dogId: String,
        before: Food?,
        after: Food,
        mix: FoodMix? = null,
    )

    /** Takes a setting back, or brings it back. That is all that is ever changed about one. */
    suspend fun change(
        session: Session,
        dogId: String,
        before: Setting,
        after: Setting,
    )
}
