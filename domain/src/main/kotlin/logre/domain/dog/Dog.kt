package logre.domain.dog

import logre.domain.food.CameLate
import logre.domain.food.DayPlan
import logre.domain.food.FeedingData
import logre.domain.food.Food
import logre.domain.food.NotCalculatedReason
import logre.domain.food.planDay
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Dog(
    val id: String,
    val name: String,
    val birthDate: LocalDate,
    val sex: Sex,
    val breed: String? = null,
    val createdAt: Instant,
    val deleted: Boolean = false,
    val changedAt: Instant = createdAt,
    val changedBy: String? = null,
) : Versioned {
    override val version get() = Version(id, changedAt, changedBy)
}

enum class Sex { FEMALE, MALE }

fun isUnderOneYear(
    birthDate: LocalDate,
    date: LocalDate,
): Boolean = date < birthDate.plusYears(1)

data class DogRecord(
    val dog: Dog,
    val weights: List<Weight>,
    val settings: List<Setting>,
    val householdZone: ZoneId,
    val foods: List<Food> = emptyList(),
    /** Something was left out because this version of the app can't read it, so no amount can be trusted. */
    val hasUnreadable: Boolean = false,
    /** What others had changed long before this phone got it. Only for notices, and never for the food. */
    val cameLate: CameLate = CameLate(),
) : Serializable {
    private val inForce = settingsInForce(settings, LocalDate.EPOCH, householdZone)
    val adultWeight: AdultWeight? = inForce.adultWeight
    val lifeStage: LifeStage? = inForce.lifeStage
    val foodMix: FoodMix? = settings.newestFoodMix()
    val amount: Amount = inForce.amount
    val treatShare: TreatShare = inForce.treatShare

    /** Null when the adult weight or life stage is missing. Then nothing says which weights to trust. */
    val review: WeightReview? = judge(weights)

    fun plan(date: LocalDate): DayPlan {
        val plan = planDay(FeedingData(dog.birthDate, weights, settings, foods), date, householdZone)
        if (!hasUnreadable) return plan
        return DayPlan.NotCalculated(
            setOf(NotCalculatedReason.UNREADABLE),
            plan.estimate,
            plan.settings,
            plan.weights,
        )
    }

    internal fun judge(
        weights: List<Weight>,
        birthDate: LocalDate = dog.birthDate,
        adultWeight: AdultWeight? = this.adultWeight,
        lifeStage: LifeStage? = this.lifeStage,
    ): WeightReview? {
        if (adultWeight == null || lifeStage == null) return null
        return reviewWeights(weights, birthDate, adultWeight, lifeStage, householdZone)
    }
}
