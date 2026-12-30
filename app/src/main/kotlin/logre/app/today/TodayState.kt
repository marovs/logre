package logre.app.today

import logre.app.data.Session
import logre.domain.contact.Contact
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Versioned
import logre.domain.dog.WeightQuestion
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.ServedFood
import logre.domain.meal.LastFed
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.MealToLog
import logre.domain.meal.NeedsAnswer
import logre.domain.meal.PoorAppetite
import logre.domain.meal.Resolution
import logre.domain.meal.ShownMeal
import logre.domain.meal.Unlogged
import logre.domain.meal.lastFed
import logre.domain.meal.nextMeal
import logre.domain.meal.unlogged
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One dog's day. */
data class ShownDay(
    val record: DogRecord,
    val date: LocalDate,
    val plan: DayPlan,
    val meals: List<ShownMeal>,
    /** Everything logged in the last days. */
    val logged: List<Meal> = emptyList(),
    val yesterday: List<ShownMeal> = emptyList(),
    /** Meals from earlier days where nobody has said whether the dog was fed twice. */
    val unanswered: List<ShownMeal> = emptyList(),
    /** Double logs from before yesterday that somebody has answered. */
    val answered: List<ShownMeal> = emptyList(),
    /** Yesterday's meals can still be given. */
    val isNight: Boolean = false,
    val changes: List<PlanChange> = emptyList(),
    /** The notices that have been closed on this phone, which aren't among the [changes]. */
    val closed: Set<String> = emptySet(),
    /** What the dog got before the first of several [changes], when that is known. */
    val foodsBefore: List<ServedFood>? = null,
    val appetite: PoorAppetite? = null,
    val asksAboutAdultWeight: Boolean = false,
    val lastFed: LastFed = record.lastFed(logged),
    /** The meal that stands out. */
    val next: MealKey? = null,
    /** Those whose time hasn't come. */
    val notYet: Set<MealKey> = emptySet(),
    /** [record] with what has been saved here but isn't stored yet. Only for forms and what is saved. */
    val expected: DogRecord = record,
    val under: Set<Versioned> = emptySet(),
    val events: ShownEvents = ShownEvents(),
)

/** What decides whether a dog is marked in the switcher. */
data class LoggedDog(
    val record: DogRecord,
    val logged: List<Meal>,
)

/** What follows the clock while the day is on the screen. */
internal fun ShownDay.at(now: Instant): ShownDay =
    copy(
        next = record.nextMeal(now, logged)?.meal?.key,
        notYet =
            meals
                .filter { it.unlogged(now, record.householdZone) == Unlogged.NOT_GIVEN_YET }
                .map { it.meal.key }
                .toSet(),
        events = events.at(now),
    )

/** A log that somebody writes or corrects. */
data class MealForm(
    val session: Session,
    val dogId: String,
    val meal: MealToLog,
    /** What others had logged, as far as this person has been told. */
    val seen: Set<Resolution.Covered>,
    /** The log being corrected, as far as this person has been told. */
    val seenEntry: MealEntry? = meal.entry,
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    /** The person has pressed save once, and been told what somebody else has made of the log being corrected. */
    val isWarned: Boolean get() = !seenEntry.looksLike(meal.entry)
}

/** How much was eaten isn't in the form, so a note about it is no reason to ask. */
internal fun MealEntry?.looksLike(other: MealEntry?) =
    this?.copy(eatenPercent = null) == other?.copy(eatenPercent = null)

/** The meal is missing both yesterday and today, and it is night. */
data class DayQuestion(
    val dogId: String,
    val today: ShownMeal,
    val yesterday: ShownMeal,
    /** When the person tapped, which may be long before they answer. */
    val at: Instant,
) : Serializable {
    val date get() = today.meal.key.date
}

data class AdultForm(
    val session: Session,
    /** What the person was shown when they opened the form. */
    val before: DogRecord,
    /** The newest that the person has been told about. */
    val seen: LifeStage? = before.lifeStage,
    /** What this person's own changes were built on, and are back at if they are never stored. */
    val under: Set<Versioned> = emptySet(),
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    /** The person has pressed save once, and been told what has changed. */
    val isWarned: Boolean get() = seen != before.lifeStage
}

sealed interface TodayState {
    data object Loading : TodayState

    data object CannotStart : TodayState

    data object AccessLost : TodayState

    data object NoStorage : TodayState

    data class Ready(
        val session: Session,
        val dogs: List<Dog>,
        /** Null without dogs, and for a moment while one is being read. */
        val shown: ShownDay?,
        /** By user ID. Also those who were removed, because the history mentions them. */
        val names: Map<String, String>,
        /** By user ID. Those who can feed the dog now. */
        val active: List<String>,
        val sent: Boolean,
        /** About the dog that is shown and what the household has. What was read about [several] dogs doesn't count. */
        val contact: Contact,
        val incomplete: Boolean,
        /** By dog ID, and only those that have been read. Empty in a household with one dog. */
        val several: Map<String, LoggedDog> = emptyMap(),
        /** By dog ID, worked out from [several]. A dog without anything here may just not have been read. */
        val needsAnswer: Map<String, Set<NeedsAnswer>> = emptyMap(),
    ) : TodayState {
        /** Everything was read from the server. Otherwise something may be missing or out of date. */
        val current: Boolean get() = contact == Contact.UpToDate
    }
}

/** A log names the dog and the meal it was made for, also if the screen has moved on by then. */
interface TodayActions {
    val trips: TripActions
    val treats: TreatActions

    fun tryAgain()

    fun select(dogId: String)

    fun given(
        dogId: String,
        shown: ShownMeal,
    )

    fun undo(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    )

    fun restore(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    )

    /** Without an [entry] it is a new log. */
    fun open(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry? = null,
    )

    /** The answer to a [DayQuestion]. Null closes it. */
    fun chooseDay(meal: ShownMeal?)

    /** Null means that all of it was eaten. */
    fun eaten(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
        percent: Int?,
    )

    /** Null takes the answer back. */
    fun answer(
        dogId: String,
        shown: ShownMeal,
        answer: Resolution.Answer?,
    )

    fun undo(
        dogId: String,
        change: PlanChange,
    )

    fun close(change: PlanChange)

    /** Feeds the dog the proposed amount, or keeps the one it gets if [accept] is false. */
    fun answer(
        dogId: String,
        appetite: PoorAppetite,
        accept: Boolean,
    )

    /** Whether to use a weight. Stores nothing when the [question] isn't as it was shown any more. */
    fun answer(
        dogId: String,
        question: WeightQuestion,
        use: Boolean,
    )

    fun openAdultForm(dogId: String)
}

/** The meal as it is now. Null if another dog is shown, or while the dog is being read. */
internal fun TodayState.Ready.latest(
    dogId: String,
    key: MealKey,
): Meal? = shown?.takeIf { it.record.dog.id == dogId }?.run { logged.find { it.key == key } ?: Meal(key) }

/** Not when one was skipped, because then the dog hasn't had all its food. */
internal fun ShownDay.isEveryMealGiven() =
    meals.isNotEmpty() &&
        meals.all { (it.meal.status as? MealStatus.Logged)?.entry?.state == MealEntry.State.GIVEN }
