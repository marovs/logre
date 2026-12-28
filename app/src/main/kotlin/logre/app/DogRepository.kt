package logre.app

import kotlinx.coroutines.flow.Flow
import logre.domain.Dog
import logre.domain.DogChange
import logre.domain.DogRecord
import logre.domain.SettingValue
import logre.domain.Weight
import logre.domain.WeightChange

/** Something read from Firestore, and how far to trust it. */
data class Observed<out T>(
    val value: T,
    /** Everything changed on this phone has reached the server. */
    val sent: Boolean,
    /** Read from the server, so other people's changes are included. */
    val current: Boolean,
    /** Something was left out because this version of the app can't read it. */
    val incomplete: Boolean,
)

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
}
