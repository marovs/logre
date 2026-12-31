package logre.domain.food

import logre.domain.dog.AdultWeight
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.UsedBefore
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import logre.domain.dog.WeightQuestion
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.newestFoodMix
import logre.domain.dog.newestMealSlots
import logre.domain.dog.questionWithoutAnswer
import java.io.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

internal val TOLD_FOR = Duration.ofHours(48)

/** A recent change that the household is told about, most often because the food is another. */
sealed interface PlanChange : Serializable {
    /** The setting, weight or food. */
    val documentId: String

    /** When the person changed it, by the clock of their phone. */
    val at: Instant

    /** Differs for each time the same thing is changed. */
    val id: String get() = changeId(documentId, at)
    val by: String?

    data class BySetting(
        val setting: Setting,
        /**
         * The day's food as it would be without this change, but with the others. The dog may never have got it. Null
         * when nothing would be calculated.
         */
        val before: List<ServedFood>?,
        /** Null when nothing is calculated any more. */
        val after: List<ServedFood>?,
        /** Something later keeps the food as it is, also without this change. Then [before] is what the dog got before. */
        val isKeptByLater: Boolean = false,
        /** False when it isn't stored whether the food has changed since. */
        val isFoodChanged: Boolean = true,
    ) : PlanChange {
        override val documentId get() = setting.id
        override val at get() = setting.updatedAt
        override val by get() = setting.updatedBy
    }

    /** Another weight came into use. The food is what today's settings give with each of the two. */
    data class ByWeight(
        val weight: Weight,
        val usedBefore: UsedBefore,
        /** Null when nothing can be calculated with what was used before. */
        val before: List<ServedFood>?,
        val after: List<ServedFood>?,
        /** As for a setting. */
        val isKeptByLater: Boolean = false,
    ) : PlanChange {
        override val documentId get() = weight.id
        override val at get() = usedBefore.at
        override val by get() = usedBefore.by
        val event: WeightEvent = weight.eventAt(at)
    }

    /** Somebody said no to a weight that waited for an answer. The food is the same. */
    data class WeightNotUsed(
        val weight: Weight,
        val inUseGrams: Int?,
        /** What the app asks again if the no is taken back. */
        val question: WeightQuestion,
        override val at: Instant,
    ) : PlanChange {
        /** Another than for changed food, so that closing one of them never hides the other. */
        override val id get() = "${changeId(documentId, at)} not used"
        override val documentId get() = weight.id

        /** Null when the weight has been changed since, because then it isn't known here who said no. */
        override val by get() = weight.changedBy.takeIf { weight.changedAt == at }
    }

    /** Nobody noted what was in use before, so nobody knows whether the food changed. */
    data class WeightChanged(
        val weight: Weight,
    ) : PlanChange {
        override val documentId get() = weight.id
        override val at get() = weight.changedAt
        override val by get() = weight.changedBy
    }

    /** It isn't stored what the food was before, so nobody knows whether it changed. */
    data class SettingChanged(
        val setting: Setting,
    ) : PlanChange {
        override val documentId get() = setting.id
        override val at get() = setting.updatedAt
        override val by get() = setting.updatedBy
    }

    /** Other meals from tomorrow. The day's food is the same. */
    data class MealsTomorrow(
        val setting: Setting,
        val meals: MealSlots,
    ) : PlanChange {
        override val documentId get() = setting.id
        override val at get() = setting.updatedAt
        override val by get() = setting.updatedBy
    }

    /** A food change that gives other shares from tomorrow on. Today's food is the same. */
    data class SharesAhead(
        val setting: Setting,
    ) : PlanChange {
        override val documentId get() = setting.id
        override val at get() = setting.updatedAt
        override val by get() = setting.updatedBy
    }

    /** What the food was before isn't stored, so only the person who corrected it can change it back. */
    data class FoodCorrected(
        val food: Food,
    ) : PlanChange {
        override val documentId get() = food.id
        override val at get() = food.updatedAt
        override val by get() = food.updatedBy
    }
}

enum class WeightEvent { NEW, DELETED, APPROVED, REFUSED, CORRECTED_OR_RESTORED }

private fun Weight.eventAt(at: Instant): WeightEvent =
    when {
        at == createdAt -> WeightEvent.NEW
        at == decidedAt && use != null -> if (use == true) WeightEvent.APPROVED else WeightEvent.REFUSED
        at == changedAt && deleted -> WeightEvent.DELETED
        else -> WeightEvent.CORRECTED_OR_RESTORED
    }

/** Newest first. Worked out from the data, so that every phone tells its person, whoever made the change. */
fun DogRecord.recentChanges(
    today: LocalDate,
    now: Instant,
): List<PlanChange> {
    fun Instant.isRecent() = this > now - TOLD_FOR

    val after = foodOn(today).foods
    val moments = foodMoments { it.isRecent() }
    val bySetting = changesBySetting(today, now) { it.isRecent() }
    val byWeight = changesByWeight(today, after) { it.isRecent() }
    val unknown =
        weights
            .filter { it.usedBefore == null && known(it.id, it.changedAt).isRecent() && !onlyKeepsTheFood(it) }
            .map { PlanChange.WeightChanged(it) }
    val foods =
        foods
            .filter { known(it.id, it.updatedAt).isRecent() && it.isCorrected && uses(it.id, today) }
            .map { PlanChange.FoodCorrected(it) }
    val alone = (bySetting + byWeight).filterNot { isUnchangedSince(known(it), moments, today) } + unknown + foods
    val latest = moments.takeLastWhile { it.together() == moments.last().together() }
    val hidden =
        when {
            alone.isEmpty() -> moments
            latest.any { it.together() in cameLate.inUseBefore } && alone.none { cameLateAt(it) != null } -> latest
            else -> emptyList()
        }
    val told = alone + listOfNotNull(changeKeptByLater(hidden, bySetting, today))
    val ahead = sharesAhead(today, now)?.takeIf { ahead -> told.none { it.id == ahead.id } }
    val toldRefusals = told.filterIsInstance<PlanChange.ByWeight>().filter { it.event == WeightEvent.REFUSED }
    val notUsed =
        weights
            .filter { weight -> weight.decidedAt?.let { known(weight.id, it).isRecent() } == true }
            .mapNotNull { weightNotUsed(it) }
            .filter { no -> toldRefusals.none { it.weight.id == no.weight.id && it.at == no.at } }
    val coming = listOfNotNull(mealsTomorrow(today, now), ahead)
    return (told.map { saysOnlyWhatIsKnown(it, moments, today) } + notUsed + coming)
        .sortedWith(compareByDescending<PlanChange> { it.at }.thenBy { it.id })
}

/**
 * Null when the app wouldn't ask about it again, such as when a newer weight is used. Also when the [weight] was in use
 * until the no, because that is a change of food, or when nobody noted what was.
 */
private fun DogRecord.weightNotUsed(weight: Weight): PlanChange.WeightNotUsed? {
    val at = weight.decidedAt
    val noted = weight.usedBefore
    if (weight.use != false || at == null || noted == null) return null
    if (noted.any { it.at == at && it.grams == weight.grams }) return null
    val question = questionWithoutAnswer(weight) ?: return null
    return PlanChange.WeightNotUsed(weight, review?.inUse?.grams, question, at)
}

private fun DogRecord.changesBySetting(
    today: LocalDate,
    now: Instant,
    isRecent: (Instant) -> Boolean,
): List<PlanChange> {
    val after = foodOn(today)

    fun EarlierFood.isOther() = isComplete && foods != after.foods

    val changed = settings.filter { isRecent(known(it.id, it.updatedAt)) && it.value !is MealSlots }
    val alone =
        changed.mapNotNull { setting ->
            without(setting, now).foodOn(today).takeIf { it.isOther() }?.let {
                PlanChange.BySetting(setting, it.foods, after.foods)
            }
        }
    val repeated =
        changed.groupBy { it.value.kind }.flatMap { (kind, ofKind) ->
            val (same, others) = settings.partition { it.value.kind == kind }
            val moments =
                same
                    .flatMap { listOf(known(it.id, it.createdAt), known(it.id, it.updatedAt)) }
                    .filter(isRecent)
                    .distinct()
                    .sorted()
            val foods = moments.map { copy(settings = others + same.justBefore(it, ::known)).foodOn(today) } + after
            ofKind.mapNotNull { setting ->
                val moment = moments.indexOf(known(setting.id, setting.updatedAt))
                val before = foods[moment]
                val later = foods.drop(moment + 1)
                val isTold = before.isOther() && later.first().foods == after.foods && before !in later
                if (isTold) keptByLater(setting, today) else null
            }
        }
    return (alone + repeated).distinctBy { it.id }
}

/** Null when the dog got the same before it as now, and then something else has changed the food too. */
private fun DogRecord.keptByLater(
    setting: Setting,
    today: LocalDate,
): PlanChange? {
    val after = foodOn(today).foods
    val moment = known(setting.id, setting.updatedAt).together()
    val before = foodJustBefore(moment, today, isUncertain = { true }) ?: return PlanChange.SettingChanged(setting)
    if (!before.isComplete || before.foods == after) return null
    val got = foodGotJustBefore(moment, isUncertain = { true })
    return PlanChange.BySetting(setting, got?.foods, after, isKeptByLater = true)
}

private fun DogRecord.saysOnlyWhatIsKnown(
    change: PlanChange,
    moments: List<Instant>,
    today: LocalDate,
): PlanChange {
    if (change !is PlanChange.BySetting) return change
    val now = foodOn(today)
    val isFoodChanged =
        moments.togetherSince(known(change)).any { moment ->
            foodJustBefore(moment, today, isUncertain = { true })?.let { it != now } == true
        }
    return change.copy(isFoodChanged = isFoodChanged)
}

/** When something that can decide the food was changed, oldest first. */
private fun DogRecord.foodMoments(isRecent: (Instant) -> Boolean): List<Instant> =
    (
        settings.filter { it.value !is MealSlots }.flatMap { setting ->
            listOf(setting.createdAt, setting.updatedAt).map { known(setting.id, it) }
        } +
            weights.flatMap { weight ->
                (weight.usedBefore.orEmpty().map { it.at } + weight.createdAt + weight.changedAt)
                    .map { known(weight.id, it) }
            } +
            foods.filter { it.isCorrected }.map { known(it.id, it.updatedAt) }
    ).filter(isRecent).distinct().sorted()

/** Only when it is certain, because a notice too many is better than none. */
private fun DogRecord.isUnchangedSince(
    moment: Instant,
    moments: List<Instant>,
    today: LocalDate,
): Boolean {
    val now = foodOn(today)
    return moments.togetherSince(moment).all { foodJustBefore(it, today, isUncertain = { true }) == now }
}

private fun List<Instant>.togetherSince(moment: Instant) =
    map { it.together() }.distinct().filter { it >= moment.together() }

/**
 * Changes of different kinds can hide each other, as when an amount is fixed at what a new weight just gave. Then the
 * latest change that brought the food to what it is now is told about, with what the dog got before it. If that one has
 * been taken back, the next one keeps the food as it is.
 */
private fun DogRecord.changeKeptByLater(
    moments: List<Instant>,
    bySetting: List<PlanChange>,
    today: LocalDate,
): PlanChange? {
    val after = foodOn(today).foods

    fun wasOtherBefore(moment: Instant) =
        foodJustBefore(moment, today, isUncertain = { true })?.run { isComplete && foods != after } == true
    val known =
        moments.map { it.together() }.distinct().asReversed().firstNotNullOfOrNull { moment ->
            if (!wasOtherBefore(moment)) return@firstNotNullOfOrNull null
            val got = foodGotJustBefore(moment, isUncertain = { true })?.foods
            val latest = moments.lastOrNull { it.together() == moment && wasOtherBefore(it) } ?: moment
            moments.dropWhile { it < latest }.firstNotNullOfOrNull { changeAt(it, got, after) }
        }
    if (known != null) return bySetting.find { it.id == known.id } ?: known
    val first = moments.firstOrNull()?.takeUnless { isUnchangedSince(it, moments, today) } ?: return null
    return bySetting.firstOrNull() ?: changeOfUnknownFood(first, today)
}

private fun DogRecord.changeAt(
    moment: Instant,
    before: List<ServedFood>?,
    after: List<ServedFood>?,
): PlanChange? {
    for (weight in weights.sortedBy { it.id }) {
        val noted = weight.usedBefore?.find { known(weight.id, it.at) == moment }
        val move = noted?.let { usedHere(weight, it) } ?: lateMove(weight, moment) ?: continue
        return PlanChange.ByWeight(weight, move, before, after, isKeptByLater = true)
    }
    return changedAt(moment, settings.filter { it.value !is MealSlots })?.let {
        PlanChange.BySetting(it, before, after, isKeptByLater = true)
    }
}

/** The phone that made a late change may have used another weight before it than this one did. */
private fun DogRecord.usedHere(
    weight: Weight,
    noted: UsedBefore,
): UsedBefore {
    val came = known(weight.id, noted.at).together()
    return if (came in cameLate.inUseBefore) noted.copy(grams = cameLate.inUseBefore[came]) else noted
}

/** The phone that made the change noted none when it changed nothing there. Here it may have. */
private fun DogRecord.lateMove(
    weight: Weight,
    moment: Instant,
): UsedBefore? =
    UsedBefore(null, weight.changedBy, weight.changedAt)
        .takeIf { known(weight.id, weight.changedAt) == moment }
        ?.let { usedHere(weight, it) }
        ?.takeIf { moment.together() in cameLate.inUseBefore }

private fun DogRecord.changedAt(
    moment: Instant,
    settings: List<Setting>,
): Setting? =
    settings.filter { known(it.id, it.updatedAt) == moment }.minByOrNull { it.id }
        ?: settings.filter { known(it.id, it.createdAt) == moment }.firstNotNullOfOrNull { repeated(it) }

/** The one that keeps what [undone] did, now that it has been taken back itself. */
private fun DogRecord.repeated(undone: Setting): Setting? {
    fun Setting.isLater() = known(id, updatedAt) > known(undone.id, undone.createdAt)
    return settings
        .filter { it.deletedAt == null && it.value.kind == undone.value.kind && it.isLater() }
        .minWithOrNull(compareBy({ it.value != undone.value }, { known(it.id, it.updatedAt) }, { it.id }))
}

/**
 * Only a setting that was taken back, or that decides which weights to trust or which corrected foods to use, can leave
 * the food before it unknown.
 */
private fun DogRecord.changeOfUnknownFood(
    first: Instant,
    today: LocalDate,
): PlanChange.SettingChanged? {
    fun Weight.isMovedSince(moment: Instant) = usedBefore.orEmpty().any { known(id, it.at) >= moment }
    val now = foodOn(today)
    val possible =
        settings.possiblyJustBefore(first, isUncertain = { true }, ::known).map { copy(settings = it).foodOn(today) }
    if (!possible.first().isComplete) return null
    val isCorrected = foods.any { it.isCorrected && known(it.id, it.updatedAt) >= first }
    val isAlike = now.foods != null && possible.all { it == now }
    if (isAlike && weights.none { it.isMovedSince(first) }) return null
    return settings
        .filter { known(it.id, it.updatedAt) >= first && it.value !is MealSlots }
        .filter {
            it.value is AdultWeight ||
                it.value is LifeStage ||
                it.updatedAt != it.createdAt ||
                it.value is FoodMix &&
                isCorrected
        }.maxWithOrNull(compareBy({ known(it.id, it.updatedAt) }, { it.id }))
        ?.let { PlanChange.SettingChanged(it) }
}

/**
 * What a later change of the same weight took back is not told about again, and neither is a new weight that was
 * deleted, unless nothing else would say that the food is another than before the first of them. The moves are in the
 * order of the clocks, because each phone notes what it saw when it made them. Of those that came late, only the last
 * is told about, or a phone that was away for weeks would get a notice for every weight.
 */
private fun DogRecord.changesByWeight(
    today: LocalDate,
    after: List<ServedFood>?,
    isRecent: (Instant) -> Boolean,
): List<PlanChange.ByWeight> {
    val moves = weights.flatMap { it.usedBefore.orEmpty() }.distinct().sortedBy { it.at }
    val usedAfter = moves.zip(moves.drop(1).map { it.grams } + review?.inUse?.grams).toMap()

    fun UsedBefore.isTakenBackIn(weight: Weight): Boolean {
        val own = weight.usedBefore.orEmpty().sortedBy { it.at }
        val since = own.drop(own.indexOf(this) + 1).map { usedAfter[it] }
        return own.take(own.indexOf(this) + 1).any { it.grams in since }
    }

    val recent =
        moves.mapNotNull { used ->
            val together = weights.filter { used in it.usedBefore.orEmpty() }
            if (together.none { isRecent(known(it.id, used.at)) }) return@mapNotNull null
            val weight = together.minWith(compareBy({ it.eventAt(used.at) == WeightEvent.APPROVED }, { it.id }))
            PlanChange.ByWeight(weight, used, using(used.grams).foodOn(today).foods, after)
        }
    val different = recent.filter { it.before != after }
    val told =
        different.filterNot { change ->
            val isDeletedAgain = change.event == WeightEvent.NEW && change.weight.deleted
            isDeletedAgain || change.usedBefore.isTakenBackIn(change.weight)
        }
    val isSilent = told.isEmpty() && recent.firstOrNull() in different
    val shown = if (isSilent) different.takeLast(1) else told
    val (late, inTime) = shown.partition { cameLateAt(it) != null }
    return inTime +
        late.takeLast(1).map {
            val used = usedHere(it.weight, it.usedBefore)
            it.copy(usedBefore = used, before = using(used.grams).foodOn(today).foods)
        }
}

/**
 * The day's food before the first of several [changes], and before the changes just ahead of them that [recentChanges]
 * leaves out. Null when that says no more than the only change does, or when it isn't stored what something was then.
 */
fun DogRecord.foodsBefore(
    changes: List<PlanChange>,
    today: LocalDate,
    now: Instant,
): List<ServedFood>? {
    val moves = changes.filter { it is PlanChange.BySetting || it is PlanChange.ByWeight }
    val firstShown = moves.minOfOrNull { known(it) } ?: return null
    val shown = changes.map { it.id }.toSet()
    val lastClosed =
        recentChanges(today, now)
            .filter { it !is PlanChange.WeightNotUsed && it !is PlanChange.SharesAhead }
            .filter { it.id !in shown && known(it) < firstShown }
            .maxOfOrNull { known(it) }
    val since = maxOf(now - TOLD_FOR, lastClosed ?: Instant.MIN)
    val first = (foodMoments { it > since && it < firstShown }.firstOrNull() ?: firstShown).together()
    val before = foodJustBefore(first, today)?.foods
    val got = foodGotJustBefore(first)?.foods
    return when (val only = moves.singleOrNull()) {
        null -> got
        is PlanChange.ByWeight -> got.takeIf { only.before !in listOf(before, got) && before != only.after }
        is PlanChange.BySetting -> got.takeIf { only.before !in listOf(before, got) && before != only.after }
        else -> null
    }
}

/** The weight in use gets a yes together with a change of another weight, so that the food stays as it is. */
private fun DogRecord.onlyKeepsTheFood(weight: Weight): Boolean =
    weight.use == true &&
        !weight.deleted &&
        weight.decidedAt == weight.changedAt &&
        weights.any { it.id != weight.id && it.changedAt == weight.changedAt }

/** Whether it is as undoing the [change] would leave it, such as when Undo is pressed twice. */
fun DogRecord.isUndone(change: PlanChange): Boolean {
    fun isTurned(setting: Setting) =
        settings.find { it.id == setting.id }?.let { (it.deletedAt == null) != (setting.deletedAt == null) } == true

    fun isTurned(change: PlanChange.ByWeight): Boolean {
        val weight = weights.find { it.id == change.weight.id } ?: return false
        return if (change.event == WeightEvent.REFUSED) weight.use != false else weight.deleted != change.weight.deleted
    }
    return when (change) {
        is PlanChange.BySetting -> isTurned(change.setting)
        is PlanChange.MealsTomorrow -> isTurned(change.setting)
        is PlanChange.SharesAhead -> isTurned(change.setting)
        is PlanChange.ByWeight -> isTurned(change)
        is PlanChange.WeightNotUsed -> weights.find { it.id == change.weight.id }?.run { use != false } == true
        is PlanChange.WeightChanged, is PlanChange.SettingChanged, is PlanChange.FoodCorrected -> false
    }
}

/** The setting with the change taken back: deleted if it is there, and there if it is deleted. */
fun Setting.undone(now: Instant): Setting = copy(deletedAt = if (deletedAt == null) now else null)

private fun DogRecord.without(
    setting: Setting,
    now: Instant,
) = copy(settings = settings.replacing(setting.undone(now)))

/** Takes the change of a setting back. Null when that doesn't give the food that the notice says, as the record is now. */
fun DogRecord.undo(
    change: PlanChange.BySetting,
    today: LocalDate,
    now: Instant,
): Setting? {
    if (change.isKeptByLater || change.before == null) return null
    val setting = settings.find { it.id == change.setting.id && it.updatedAt == change.at } ?: return null
    val without = without(setting, now)
    if (setting.value is FoodMix && without.hasMovedSince(change.at, today)) return null
    return setting.undone(now).takeIf { without.foodOn(today).foods == change.before }
}

/**
 * A food change goes by the date, so one that was stopped or paused has come further when it is brought back later. The
 * dog would then jump over the steps between, and somebody may have stopped it because of the dog's stomach.
 */
private fun DogRecord.hasMovedSince(
    moment: Instant,
    today: LocalDate,
): Boolean =
    foodMix?.run { percentPerFood(today) != percentPerFood(moment.atZone(householdZone).toLocalDate()) } == true

/** Null when the meals would still be the same, because somebody has saved them again. */
fun DogRecord.undo(
    change: PlanChange.MealsTomorrow,
    now: Instant,
): Setting? {
    val setting = settings.find { it.id == change.setting.id && it.updatedAt == change.at } ?: return null
    return setting.undone(now).takeIf { without(setting, now).savedMealSlots != change.meals }
}

/** Null when that would change today's food, or nothing of what comes. */
fun DogRecord.undo(
    change: PlanChange.SharesAhead,
    today: LocalDate,
    now: Instant,
): Setting? {
    val setting = settings.find { it.id == change.setting.id && it.updatedAt == change.at } ?: return null
    val without = without(setting, now)
    val mix = without.foodMix ?: return null
    val isOther = foodMix?.isAlikeAfter(today, mix) == false
    return setting.undone(now).takeIf { isOther && without.foodOn(today) == foodOn(today) }
}

/**
 * Takes the change of a weight back. Null when that doesn't put back the weight that was in use, as the record is now,
 * or when somebody has changed the weight since or another one would need a yes.
 */
fun DogRecord.undo(change: PlanChange.ByWeight): WeightChange? {
    if (change.isKeptByLater) return null
    val weight = weights.find { it.id == change.weight.id && it.changedAt == change.at } ?: return null

    fun ifItPutsBack(changed: Weight) =
        changeWeight(changed)?.takeIf { it.confirm == null && it.usedAfter?.grams == change.usedBefore.grams }
    return when (change.event) {
        WeightEvent.NEW -> ifItPutsBack(weight.copy(deleted = true))
        WeightEvent.DELETED -> ifItPutsBack(weight.copy(deleted = false))
        WeightEvent.REFUSED ->
            ifItPutsBack(weight.copy(decision = null))
                ?: ifItPutsBack(weight.decided(true))?.takeIf {
                    it.usedAfter?.id == weight.id && othersAreAsTheyWere(weight, change.at)
                }
        WeightEvent.APPROVED, WeightEvent.CORRECTED_OR_RESTORED -> null
    }
}

/**
 * Takes a no back, so that the app asks about the weight again. Null when that isn't what the notice said, as the record
 * is now, or when it would do more than ask.
 */
fun DogRecord.undo(change: PlanChange.WeightNotUsed): WeightChange? {
    val weight = weights.find { it.id == change.weight.id }?.takeIf { weightNotUsed(it) == change } ?: return null
    return changeWeight(weight.copy(decision = null))?.takeIf { it.confirm == null && it.usedAfter == it.usedBefore }
}

/** What can be taken back now. The screens show it on the thing itself, whether the notice about it was closed or not. */
data class Undoable(
    val changes: List<PlanChange> = emptyList(),
    /** Weights and foods that were deleted so recently that they stay where they were. */
    val deletedIds: Set<String> = emptySet(),
)

fun DogRecord.undoable(
    today: LocalDate,
    now: Instant,
): Undoable {
    fun canUndo(change: PlanChange) =
        when (change) {
            is PlanChange.BySetting -> undo(change, today, now) != null
            is PlanChange.MealsTomorrow -> undo(change, now) != null
            is PlanChange.SharesAhead -> undo(change, today, now) != null
            is PlanChange.ByWeight -> undo(change) != null
            is PlanChange.WeightNotUsed,
            is PlanChange.WeightChanged,
            is PlanChange.SettingChanged,
            is PlanChange.FoodCorrected,
            -> false
        }

    val since = now - TOLD_FOR
    return Undoable(
        (recentChanges(today, now) + newWeights { it > since }).filter { canUndo(it) }.distinctBy { it.id },
        weights.filter { it.deleted && known(it.id, it.changedAt) > since }.map { it.id }.toSet() +
            foods.filter { it.deleted && known(it.id, it.updatedAt) > since }.map { it.id },
    )
}

/** Today only tells about those that changed the food. The others can be taken back on the weight itself. */
private fun DogRecord.newWeights(isRecent: (Instant) -> Boolean): List<PlanChange.ByWeight> =
    weights.filter { !it.deleted && it.changedAt == it.createdAt }.mapNotNull { weight ->
        if (!isRecent(known(weight.id, weight.createdAt))) return@mapNotNull null
        val inUse = UsedBefore(review?.inUse?.grams, weight.changedBy, weight.createdAt)
        val noted = weight.usedBefore ?: return@mapNotNull null
        val before = noted.find { it.at == weight.createdAt } ?: inUse
        if (before.grams == null) null else PlanChange.ByWeight(weight, before, before = null, after = null)
    }

/** Only the grams of the weight in use are noted, so one that was changed since may be the one that was in use. */
private fun DogRecord.othersAreAsTheyWere(
    weight: Weight,
    at: Instant,
): Boolean {
    val moment = known(weight.id, at)
    return weights.none {
        it.id != weight.id && known(it.id, it.createdAt) < moment && known(it.id, it.changedAt) >= moment
    }
}

private fun DogRecord.mealsTomorrow(
    today: LocalDate,
    now: Instant,
): PlanChange.MealsTomorrow? {
    if (!mealSlotsWaitUntilTomorrow(today)) return null
    val meals = savedMealSlots ?: return null
    val saved = settings.filter { it.value is MealSlots }
    val moment =
        saved
            .flatMap { listOf(known(it.id, it.createdAt), known(it.id, it.updatedAt)) }
            .filter { it > now - TOLD_FOR && saved.justBefore(it.together(), ::known).newestMealSlots() != meals }
            .maxOrNull() ?: return null
    return changedAt(moment, saved)?.let { PlanChange.MealsTomorrow(it, meals) }
}

/** Without grams for today there is nothing to say about the coming days either. */
private fun DogRecord.sharesAhead(
    today: LocalDate,
    now: Instant,
): PlanChange.SharesAhead? {
    val mix = foodMix?.takeIf { foodOn(today).foods != null } ?: return null
    val saved = settings.filter { it.value is FoodMix }
    val moment =
        saved
            .flatMap { listOf(known(it.id, it.createdAt), known(it.id, it.updatedAt)) }
            .filter { it > now - TOLD_FOR }
            .filter { saved.justBefore(it.together(), ::known).newestFoodMix()?.isAlikeAfter(today, mix) == false }
            .maxOrNull() ?: return null
    return changedAt(moment, saved)?.let { PlanChange.SharesAhead(it) }
}
