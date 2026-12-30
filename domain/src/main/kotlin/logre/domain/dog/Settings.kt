package logre.domain.dog

import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal val SLOT_ID = Regex("[A-Za-z0-9]{1,40}")

data class Setting(
    val id: String,
    val value: SettingValue,
    val effectiveFrom: Instant,
    val createdAt: Instant,
    val deletedAt: Instant? = null,
    val updatedBy: String? = null,
    val updatedAt: Instant = maxOf(createdAt, deletedAt ?: createdAt),
) : Versioned {
    override val version get() = Version(id, updatedAt, updatedBy)
}

sealed interface SettingValue : Serializable

data class AdultWeight(
    val lowGrams: Int,
    val highGrams: Int,
) : SettingValue {
    init {
        require(
            lowGrams in 500..highGrams && highGrams <= 120_000,
        ) { "Invalid adult weight: $lowGrams to $highGrams g" }
    }

    val middleGrams: Double get() = (lowGrams + highGrams) / 2.0
}

sealed interface LifeStage : SettingValue {
    data object Puppy : LifeStage

    data class Adult(
        val targetGrams: Int,
        val activity: Activity,
    ) : LifeStage {
        init {
            require(targetGrams in 500..120_000) { "Invalid target weight: $targetGrams g" }
        }
    }
}

enum class Activity { LOW, MODERATE, HIGH_IMPACT }

sealed interface Amount : SettingValue {
    data class Calculated(
        val percent: Int,
    ) : Amount {
        init {
            require(percent in -90..200) { "Invalid adjustment: $percent%" }
        }
    }

    data class Pinned(
        val dailyKcal: Int,
    ) : Amount {
        init {
            require(dailyKcal in 1..10_000) { "Invalid pinned amount: $dailyKcal kcal" }
        }
    }
}

data class TreatShare(
    val percent: Int,
) : SettingValue {
    init {
        require(percent in 0..50) { "Invalid treat share: $percent%" }
    }
}

data class MealSlots(
    val slots: List<MealSlot>,
) : SettingValue {
    val isValid: Boolean
        get() =
            slots.all { it.percent in 0..100 } &&
                slots.sumOf { it.percent } == 100 &&
                slots.distinctBy { it.slotId }.size == slots.size
}

data class MealSlot(
    val slotId: String,
    val percent: Int,
    val name: MealName,
    val time: LocalTime,
) : Serializable {
    init {
        require(slotId.matches(SLOT_ID)) { "Invalid slot ID: $slotId" }
    }
}

sealed interface MealName : Serializable {
    /** Shown in the language of each phone. */
    data class Usual(
        val meal: UsualMeal,
    ) : MealName

    data class Own(
        val text: String,
    ) : MealName
}

enum class UsualMeal { BREAKFAST, LUNCH, DINNER, SUPPER }

data class FoodMix(
    val parts: List<FoodPart>,
) : SettingValue {
    val isValid: Boolean
        get() =
            parts.all { it.percent in 0..100 && it.change?.isValid != false } &&
                parts.sumOf { it.percent } == 100

    fun percentPerFood(date: LocalDate): Map<String, Double> {
        val shares = linkedMapOf<String, Double>()

        fun add(
            foodId: String,
            percent: Double,
        ) {
            shares[foodId] = (shares[foodId] ?: 0.0) + percent
        }
        for (part in parts) {
            val changed = part.change?.percentOn(date) ?: 0.0
            add(part.foodId, part.percent * (100 - changed) / 100)
            if (part.change != null) add(part.change.toFoodId, part.percent * changed / 100)
        }
        return shares.filterValues { it > 0 }
    }
}

data class FoodPart(
    val foodId: String,
    val percent: Int,
    val change: FoodChange? = null,
) : Serializable

sealed interface FoodChange : Serializable {
    val toFoodId: String
    val isValid: Boolean

    fun percentOn(date: LocalDate): Double

    /** The same in whole percent, and never less, so that the new food doesn't go back when the plan is changed. */
    fun wholePercentOn(date: LocalDate): Int

    /** Whether the dog gets only the new food that day. */
    fun isDoneOn(date: LocalDate): Boolean

    data class Running(
        override val toFoodId: String,
        val startsOn: LocalDate,
        val days: Int,
        val fromPercent: Int = 0,
    ) : FoodChange {
        override val isValid get() = days >= 1 && fromPercent in 0..100
        val lastDay: LocalDate get() = startsOn.plusDays(days - 1L)

        private fun dayOn(date: LocalDate) =
            (ChronoUnit.DAYS.between(startsOn, date) + 1).coerceIn(0, days.toLong()).toInt()

        override fun percentOn(date: LocalDate): Double =
            fromPercent + (100 - fromPercent) * dayOn(date).toDouble() / days

        override fun wholePercentOn(date: LocalDate) =
            fromPercent + Math.ceilDiv((100 - fromPercent) * dayOn(date), days)

        override fun isDoneOn(date: LocalDate) = date >= lastDay || fromPercent == 100
    }

    data class Paused(
        override val toFoodId: String,
        val holdPercent: Int,
    ) : FoodChange {
        override val isValid get() = holdPercent in 0..100

        override fun percentOn(date: LocalDate): Double = holdPercent.toDouble()

        override fun wholePercentOn(date: LocalDate) = holdPercent

        override fun isDoneOn(date: LocalDate) = holdPercent == 100
    }
}

data class SettingsInForce(
    val adultWeight: AdultWeight?,
    val lifeStage: LifeStage?,
    val amount: Amount,
    val foodMix: FoodMix?,
    val mealSlots: MealSlots?,
    val treatShare: TreatShare,
) : Serializable

fun settingsInForce(
    settings: List<Setting>,
    date: LocalDate,
    householdZone: ZoneId,
): SettingsInForce {
    val current = settings.filter { it.deletedAt == null }
    return SettingsInForce(
        adultWeight = current.newest<AdultWeight>(),
        lifeStage = current.newest<LifeStage>(),
        amount = current.newest<Amount>() ?: Amount.Calculated(0),
        foodMix = current.newest<FoodMix>(),
        mealSlots = settings.inForceAt(date.atStartOfDay(householdZone).toInstant()),
        treatShare = current.newest<TreatShare>() ?: TreatShare(0),
    )
}

private val oldestFirst = compareBy<Setting>({ it.effectiveFrom }, { it.createdAt }, { it.id })

private inline fun <reified T : SettingValue> List<Setting>.newest(): T? =
    filter { it.value is T }.maxWithOrNull(oldestFirst)?.value as T?

internal fun List<Setting>.adultWeightInForce(): Setting? =
    filter { it.deletedAt == null && it.value is AdultWeight }.maxWithOrNull(oldestFirst)

internal fun List<Setting>.amountInForce(): Setting? =
    filter { it.deletedAt == null && it.value is Amount }.maxWithOrNull(oldestFirst)

internal fun List<Setting>.newestFoodMix(): FoodMix? = filter { it.deletedAt == null }.newest<FoodMix>()

/** The one that was in force when the day ended, so that a change today never says what the dog got yesterday. */
internal fun List<Setting>.foodMixAtTheEndOf(
    date: LocalDate,
    householdZone: ZoneId,
): FoodMix? = inForceAt(date.plusDays(1).atStartOfDay(householdZone).toInstant())

internal fun List<Setting>.newestMealSlots(): MealSlots? = filter { it.deletedAt == null }.newest<MealSlots>()

/** The oldest one also counts before it was saved, because nothing else says what was meant then. */
private inline fun <reified T : SettingValue> List<Setting>.inForceAt(midnight: Instant): T? {
    val atMidnight = filter { it.effectiveFrom <= midnight && (it.deletedAt == null || it.deletedAt > midnight) }
    return atMidnight.newest<T>()
        ?: filter { it.value is T && it.deletedAt == null }.minWithOrNull(oldestFirst)?.value as T?
}
