package logre.domain.dog

import logre.domain.food.Food
import java.io.Serializable
import java.time.Instant

/** Who has made something another than it was when a form was opened. */
enum class ChangedBy {
    SOMEBODY_ELSE,
    MYSELF,

    /** It is as it was before, because this person's own change was never saved. */
    NOBODY,
}

/**
 * Which version of a document it is. An older time says nothing about it, because a change that was made offline
 * arrives with the time when it was made.
 */
data class Version(
    val id: String,
    val at: Instant,
    val by: String?,
) : Serializable

/** Something that is stored as one document. */
interface Versioned : Serializable {
    val version: Version
}

/**
 * Compares every setting that [isAbout] it, because one that is taken back leaves an older one in force. [under] is
 * what this person's own changes were built on when the form was opened.
 */
fun DogRecord.settingChangedBy(
    before: DogRecord,
    under: Set<Versioned>,
    me: String,
    isAbout: (SettingValue) -> Boolean,
): ChangedBy {
    fun DogRecord.versions() = settings.filter { isAbout(it.value) }.map { it.version }.toSet()
    val changed = versions() - under.map { it.version }.toSet() - before.versions()
    return when {
        changed.any { it.by != me } -> ChangedBy.SOMEBODY_ELSE
        changed.isNotEmpty() -> ChangedBy.MYSELF
        else -> ChangedBy.NOBODY
    }
}

/** Only for a food that is no longer as it was in [before]. */
fun DogRecord.foodChangedBy(
    before: DogRecord,
    under: Set<Versioned>,
    me: String,
    foodId: String,
): ChangedBy {
    fun DogRecord.food() = foods.find { it.id == foodId }
    return changedBy(before.food(), food(), under, me)
}

/** Only for a dog that is no longer as it was in [before]. */
fun DogRecord.dogChangedBy(
    before: DogRecord,
    under: Set<Versioned>,
    me: String,
): ChangedBy = changedBy(before.dog, dog, under, me)

/** Firestore lays an own change that waits for an answer on what others have stored, so theirs can show with its stamp. */
private fun changedBy(
    shown: Versioned?,
    now: Versioned?,
    under: Set<Versioned>,
    me: String,
): ChangedBy =
    when {
        now != null && shown != null && now.isBackFrom(shown, under) -> ChangedBy.NOBODY
        now == null || now.version == shown?.version -> ChangedBy.SOMEBODY_ELSE
        now.version.by == me && under.none { it.version == now.version } -> ChangedBy.MYSELF
        else -> ChangedBy.SOMEBODY_ELSE
    }

/**
 * This person's own change, as they were [shown] it, was never saved: it is back at exactly what that was built on. The
 * stamp isn't enough, because fields are stored one by one, so what somebody else changed can be under an own stamp.
 */
internal fun Versioned.isBackFrom(
    shown: Versioned,
    under: Set<Versioned>,
): Boolean {
    val known = under.filter { it.version == version }
    return version != shown.version && known.isNotEmpty() && known.all { it == this }
}

/**
 * What the typed values are compared with, so that a change that only the form still has is stored with the rest. When
 * it can't be told whether it was lost, what is stored now is kept.
 */
fun Food.asItCame(
    now: Food,
    under: Set<Versioned>,
): Food = if (now.isBackFrom(this, under)) now else this

/** The same for the dog, its adult weight and its life stage. */
fun DogRecord.asItCame(
    now: DogRecord,
    under: Set<Versioned>,
    me: String,
): DogRecord {
    fun isLost(value: SettingValue) =
        when (value) {
            is AdultWeight -> now.settingChangedBy(this, under, me) { it is AdultWeight } == ChangedBy.NOBODY
            is LifeStage -> now.settingChangedBy(this, under, me) { it is LifeStage } == ChangedBy.NOBODY
            else -> false
        }
    return copy(
        dog = if (now.dog.isBackFrom(dog, under)) now.dog else dog,
        settings = settings.filterNot { isLost(it.value) } + now.settings.filter { isLost(it.value) },
    )
}
