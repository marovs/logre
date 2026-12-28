package logre.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class MealKey(
    val date: LocalDate,
    val slotId: String,
) {
    init {
        require(slotId.matches(SLOT_ID)) { "Invalid slot ID: $slotId" }
    }

    val id: String get() = "${date}_$slotId"

    companion object {
        private val SLOT_ID = Regex("[A-Za-z0-9]{1,40}")

        fun at(
            now: Instant,
            householdZone: ZoneId,
            slotId: String,
        ) = MealKey(now.atZone(householdZone).toLocalDate(), slotId)
    }
}
