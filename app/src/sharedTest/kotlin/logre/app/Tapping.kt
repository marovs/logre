package logre.app

import logre.domain.food.TreatShareDraft
import logre.domain.food.replaceable
import logre.domain.food.changeOn
import logre.domain.food.StopChangeDraft
import logre.domain.food.StopAt
import logre.domain.food.OngoingChange
import logre.domain.food.FoodChangeDraft
import logre.domain.food.ChangeDaysDraft
import logre.app.dog.DogPage
import logre.app.dog.DogState
import logre.app.dog.DogViewModel
import logre.app.food.FoodForm
import logre.app.food.FoodPage
import logre.app.food.FoodState
import logre.app.food.FoodViewModel
import logre.domain.dog.DogRecord
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.adultWeightQuestions
import logre.domain.dog.kilosText
import logre.domain.dog.toDraft
import logre.domain.dog.weightQuestion
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.DayPlan
import logre.domain.food.FoodMixDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.bagChecks
import logre.domain.food.savedMealSlots
import logre.domain.food.toDraft
import logre.domain.food.toFoodMixDraft
import java.time.Clock
import java.time.LocalDate
import kotlin.random.Random

/**
 * Taps what the screens offer. What is chosen only depends on the seed and on how things are once everything has been
 * stored, so that the same taps can be made with and without a pause between them.
 */
class Tapping(
    private val dogs: DogViewModel,
    private val food: FoodViewModel,
    private val clock: Clock,
    seed: Int,
) {
    private val random = Random(seed)

    private val today: LocalDate get() = (food.state.value as FoodPage).today
    private val shown: DogRecord get() = checkNotNull((dogs.state.value as DogPage).shown)
    private val expected: DogRecord get() = checkNotNull((dogs.state.value as DogPage).expected)
    private val id: String get() = shown.dog.id

    /** An answer about figures that have been corrected since doesn't count, so nobody is asked to give one here. */
    private val before = shown

    /** The first tap is when all taps are made at once, so only what could be undone by then is on the screen. */
    private val undoable = (food.state.value as? FoodPage)?.undoable?.changes.orEmpty()

    /** What was tapped, for the message when a test fails. */
    fun tap(): String {
        val (number, kind) = random.draw()
        val weight =
            expected.weights
                .filter { it.createdAt < clock.instant().minusSeconds(86_400) }
                .sortedBy { it.createdAt }
                .let { it[number % it.size] }
        val onScreen = shown.weights.first { it.id == weight.id }
        return when (kind) {
            0, 1 -> {
                val draft = WeightDraft(kilosText(3_000 + number % 1_500, '.'), today.minusDays(number % 3L))
                dogs.log(id, "logged ${clock.instant()}", draft)
                "log"
            }
            2, 3 -> {
                val grams = if (number % 2 == 0) 3_470 else 3_200 + number % 700
                val day = weight.measuredAt.atZone(expected.householdZone).toLocalDate()
                dogs.correct(id, weight, (dogs.state.value as DogPage).under, WeightDraft(kilosText(grams, '.'), day))
                "correct to $grams"
            }
            4 -> {
                if (!weight.deleted) dogs.setDeleted(id, onScreen, deleted = true)
                "delete"
            }
            5, 6 -> {
                val saved = dogs.notice.value?.saved
                val setting = undoable.firstOrNull()
                if (saved != null) dogs.setDeleted(id, saved, !saved.deleted) else if (setting != null) food.undo(id, setting)
                "undo"
            }
            7 -> {
                val isAsBefore = weight.grams == before.weights.first { it.id == weight.id }.grams
                val use = number % 2 == 0
                if (isAsBefore && !weight.deleted && weight.use != use) dogs.decide(id, onScreen, use)
                "decide"
            }
            8 -> {
                if (shown.adultWeightQuestions(clock).isNotEmpty()) dogs.keepAdultWeight(id)
                "still right"
            }
            9 -> {
                dogs.startEditing(id, reviewsAdultWeight = false)
                val draft = checkNotNull(dogs.form.value?.before).toDraft('.')
                val new = if (number % 2 == 0) draft.copy(low = "6.${number % 9}") else draft.copy(high = "9.${number % 9}")
                dogs.save(if (number % 5 == 0) new.copy(name = "Name $number") else new, null)
                "dog form"
            }
            10 -> {
                food.open(id, FoodForm.Kind.AMOUNT)
                val less = AmountDraft(AmountKind.LESS, "${1 + number % 9}")
                food.save(if (number % 3 == 0) AmountDraft(AmountKind.AS_CALCULATED) else less)
                "amount"
            }
            11 -> {
                food.open(id, FoodForm.Kind.SHARES)
                val dry = 10 + number % 80
                val shares = checkNotNull(food.form.value).before.toFoodMixDraft(today).shares
                food.save(FoodMixDraft(shares + ("dry" to "$dry") + ("wet" to "${100 - dry}")))
                "shares"
            }
            12 -> {
                food.open(id, FoodForm.Kind.MEALS)
                val slots = checkNotNull(food.form.value?.before?.savedMealSlots).toDraft().slots
                val moved = 1 + number % 9
                val (first, second) = slots.map { it.percent.toInt() }
                val rest = slots.drop(2)
                food.save(
                    MealSlotsDraft(
                        listOf(
                            slots[0].copy(percent = "${first - moved}"),
                            slots[1].copy(percent = "${second + moved}"),
                        ) + rest,
                    ),
                )
                "meals"
            }
            ANSWERING -> {
                val question = expected.weightQuestion
                val isOnScreen = question != null && question == before.weightQuestion
                if (isOnScreen) dogs.answer(id, question, number % 2 == 0)
                if (isOnScreen) ANSWER else "no question"
            }
            14 -> changeFood(number)
            15 -> {
                food.open(id, FoodForm.Kind.TREATS)
                food.save(TreatShareDraft("${number % 11}"))
                "treats"
            }
            else -> {
                val dry = shown.foods.first { it.id == "dry" }
                val check = shown.bagCheck()
                val isForAnotherWeight = expected.bagCheck()?.isForAnotherWeight != false
                if (number % 2 == 0) {
                    if (check?.isOld == true && !isForAnotherWeight) food.confirmBag(id, check.food)
                } else {
                    food.open(id, FoodForm.Kind.FOOD, dry)
                    val draft = checkNotNull(food.form.value?.food).toDraft('.')
                    val grams = "${100 + number % 100}"
                    food.save(if (number % 3 == 0) draft.copy(energy = "38$grams".take(4)) else draft.copy(bagGrams = grams))
                }
                "food"
            }
        }
    }

    /** What the page offers in the step that the food change has come to. */
    private fun changeFood(number: Int): String {
        val mix = checkNotNull(expected.foodMix)
        val step = mix.changeOn(today)?.step
        val days = "${2 + number % 9}"
        when {
            step == null -> {
                food.open(id, FoodForm.Kind.START_CHANGE)
                val from = expected.replaceable(today).run { get(number % size) }.id
                val to = if (from == "dry") "wet" else "dry"
                food.save(FoodChangeDraft(from, to, today.plusDays(number % 3L), days))
                return "start food change"
            }
            step is OngoingChange.Step.Starts -> food.cancelChange(id, mix)
            step is OngoingChange.Step.Paused || number % 3 == 0 -> {
                food.open(id, FoodForm.Kind.CHANGE_DAYS)
                food.save(ChangeDaysDraft(days))
            }
            number % 3 == 1 -> food.pauseChange(id, mix)
            else -> {
                food.open(id, FoodForm.Kind.STOP_CHANGE)
                food.save(StopChangeDraft(StopAt.entries[number % 2]))
            }
        }
        return "food change after $step"
    }

    companion object {
        const val ANSWER = "answer"
        private const val ANSWERING = 13
        private const val KINDS = 17

        private fun Random.draw() = nextInt(10_000) to nextInt(KINDS)

        /** Whether one of the first [taps] is an answer about a weight, if the app still asks when it comes. */
        fun mayAnswer(
            seed: Int,
            taps: Int,
        ): Boolean = Random(seed).run { List(taps) { draw().second } }.contains(ANSWERING)
    }

    private fun DogRecord.bagCheck() =
        (plan(today) as? DayPlan.Calculated)?.let { bagChecks(it, today) }?.find { it.food.id == "dry" }
}
