package logre.domain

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
) : Serializable

/** Suggests the middle of the expected adult weight. How active the dog is, nobody has said. */
fun DogRecord.adultDraft(decimalSeparator: Char): AdultDraft =
    AdultDraft(target = adultWeight?.let { kilosText(it.middleGrams.roundToInt(), decimalSeparator) }.orEmpty())

fun AdultDraft.problems(): Set<DogField> =
    buildSet {
        if (parseAdultGrams(target) == null) add(DogField.TARGET)
        if (activity == null) add(DogField.ACTIVITY)
    }

fun AdultDraft.check(): LifeStage.Adult? {
    return LifeStage.Adult(parseAdultGrams(target) ?: return null, activity ?: return null)
}
