package logre.app

import kotlinx.coroutines.flow.Flow
import logre.domain.Dog
import logre.domain.DogChange
import logre.domain.DogRecord
import logre.domain.Food
import logre.domain.FoodMix
import logre.domain.Setting
import logre.domain.SettingValue
import logre.domain.Weight
import logre.domain.WeightChange

/**
 * The writes return once the server has answered, which offline may be never. The change shows at once in what is
 * observed. They throw [RefusedException] if the server says no.
 */
interface DogRepository {
    fun observeDogs(session: Session): Flow<Observed<List<Dog>>>

    fun observeRecord(
        session: Session,
        dog: Dog,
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
