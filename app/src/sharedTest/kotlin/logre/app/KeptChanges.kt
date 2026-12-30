package logre.app

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import logre.app.data.SavedChanges
import logre.domain.food.KnownChanges

/** What a phone has had, kept in memory. */
class KeptChanges : SavedChanges {
    val known = MutableStateFlow(emptyMap<String, KnownChanges>())

    override fun observe(
        householdId: String,
        dogId: String,
    ): Flow<KnownChanges?> = known.map { it["$householdId/$dogId"] }

    override fun save(
        householdId: String,
        dogId: String,
        known: KnownChanges,
    ) = this.known.update { it + ("$householdId/$dogId" to known) }
}
