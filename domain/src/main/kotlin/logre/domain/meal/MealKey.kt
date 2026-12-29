package logre.domain.meal

import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal val SLOT_ID = Regex("[A-Za-z0-9]{1,40}")

data class MealKey(
    val date: LocalDate,
    val slotId: String,
) : Serializable {
    init {
        require(slotId.matches(SLOT_ID)) { "Invalid slot ID: $slotId" }
    }

    val id: String get() = "${date}_$slotId"

    companion object {
        fun at(
            now: Instant,
            householdZone: ZoneId,
            slotId: String,
        ) = MealKey(now.atZone(householdZone).toLocalDate(), slotId)
    }
}
