package logre.domain.dog

import java.io.Serializable
import java.time.LocalDate
import kotlin.math.roundToInt

/** The app suggests it from the first birthday. The dog is fed as a puppy until a person has confirmed it. */
fun DogRecord.canBecomeAdult(today: LocalDate): Boolean =
    lifeStage == LifeStage.Puppy && !isUnderOneYear(dog.birthDate, today)

/** What a person has typed about feeding the dog as an adult, before any of it is checked. */
data class AdultDraft(
    val target: String,
    val activity: Activity? = null,
    val confirmed: TargetConfirmation? = null,
) : Draft {
    override val entered get() = copy(target = target.trim(), confirmed = null)
}

/**
 * Suggests the middle of the expected adult weight. How active the dog is, nobody has said. Once somebody has confirmed
 * both, those are shown.
 */
fun DogRecord.adultDraft(decimalSeparator: Char): AdultDraft {
    val adult = lifeStage as? LifeStage.Adult
    val target = adult?.targetGrams ?: adultWeight?.middleGrams?.roundToInt()
    return AdultDraft(target?.let { kilosText(it, decimalSeparator) }.orEmpty(), adult?.activity)
}

fun AdultDraft.problems(expected: AdultWeight?): Set<DogField> =
    buildSet {
        if (parseAdultGrams(target) == null) add(DogField.TARGET)
        val toConfirm = targetToConfirm(expected)
        if (toConfirm != null && confirmed != toConfirm) add(DogField.TARGET_UNEXPECTED)
        if (activity == null) add(DogField.ACTIVITY)
    }

/** What a person must say is right, because the target weight is far from what the dog is expected to weigh. */
fun AdultDraft.targetToConfirm(expected: AdultWeight?): TargetConfirmation? = targetToConfirm(target, expected)

internal fun targetToConfirm(
    target: String,
    expected: AdultWeight?,
): TargetConfirmation? {
    val grams = parseAdultGrams(target) ?: return null
    if (expected == null || grams in expected.lowGrams..expected.highGrams) return null
    return TargetConfirmation(grams, expected)
}

/** Counts only while both are the same. */
data class TargetConfirmation(
    val targetGrams: Int,
    val expected: AdultWeight,
) : Serializable

fun AdultDraft.check(expected: AdultWeight?): LifeStage.Adult? {
    if (problems(expected).isNotEmpty()) return null
    return LifeStage.Adult(parseAdultGrams(target) ?: return null, activity ?: return null)
}
