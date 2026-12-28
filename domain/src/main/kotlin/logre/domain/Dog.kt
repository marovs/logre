package logre.domain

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
) : Serializable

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
) : Serializable {
    private val inForce = settingsInForce(settings, LocalDate.EPOCH, householdZone)
    val adultWeight: AdultWeight? = inForce.adultWeight
    val lifeStage: LifeStage? = inForce.lifeStage

    /** Null when the adult weight or life stage is missing. Then nothing says which weights to trust. */
    val review: WeightReview? = judge(weights)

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
