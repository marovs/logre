package logre.domain.dog

import logre.domain.born
import logre.domain.fedPuppy
import logre.domain.food.AmountConfirmation
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.EnergyUnit
import logre.domain.food.Food
import logre.domain.food.FoodDraft
import logre.domain.food.FoodKind
import logre.domain.food.MealSlotDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.toDraft
import logre.domain.food.toFoodMixDraft
import logre.domain.meal.MealDraft
import logre.domain.meal.MealEntry
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** Whether a form asks before it throws away what was typed. */
class DraftTest {
    private val today = born.plusDays(84)

    private fun assertChanged(
        isChanged: Boolean,
        shown: Draft,
        typed: Draft,
    ) = assertEquals(isChanged, typed.differsFrom(shown), "$typed")

    @Test
    fun `a dog is changed by every field, and not by spaces or a yes that is asked for again`() {
        val shown = fedPuppy().toDraft('.')
        assertChanged(false, shown, shown)
        assertChanged(false, shown, shown.copy(name = "${shown.name} "))
        assertChanged(false, shown, shown.copy(confirmed = TargetConfirmation(20_000, AdultWeight(7_000, 9_000))))
        val changed =
            listOf(
                shown.copy(name = "Other"),
                shown.copy(birthDate = born.plusDays(1)),
                shown.copy(sex = Sex.MALE),
                shown.copy(breed = "Mixed"),
                shown.copy(low = "7"),
                shown.copy(high = "9"),
                shown.copy(target = "8"),
                shown.copy(activity = Activity.LOW),
            )
        for (typed in changed) assertChanged(true, shown, typed)
    }

    @Test
    fun `a target that is no longer shown, because the birth date was changed back, is nothing to lose`() {
        val puppy = fedPuppy()
        val shown = puppy.toDraft('.')
        val adult = shown.copy(birthDate = born.minusYears(2), target = "8", activity = Activity.LOW)

        fun DogDraft.seen() = asShown(today, puppy)
        assertChanged(true, shown.seen(), adult.seen())
        assertChanged(false, shown.seen(), adult.copy(birthDate = born).seen())
    }

    @Test
    fun `an adult dog's target and activity count`() {
        val stage = LifeStage.Adult(8_000, Activity.MODERATE)
        val adult =
            fedPuppy().run {
                copy(
                    settings =
                        settings.map {
                            if (it.value ==
                                LifeStage.Puppy
                            ) {
                                it.copy(value = stage)
                            } else {
                                it
                            }
                        },
                )
            }
        val shown = adult.toDraft('.')
        assertChanged(true, shown.asShown(today, adult), shown.copy(target = "7").asShown(today, adult))
        assertChanged(true, shown.asShown(today, adult), shown.copy(activity = Activity.LOW).asShown(today, adult))
        assertChanged(true, AdultDraft("8"), AdultDraft("8", Activity.LOW))
        assertChanged(true, AdultDraft("8"), AdultDraft("7"))
        assertChanged(
            false,
            AdultDraft("8"),
            AdultDraft("8 ", null, TargetConfirmation(8_000, AdultWeight(1_000, 2_000))),
        )
    }

    @Test
    fun `a weight is changed by its figure and its day`() {
        val shown = WeightDraft("", today)
        assertChanged(false, shown, WeightDraft(" ", today))
        assertChanged(true, shown, WeightDraft("4", today))
        assertChanged(true, shown, WeightDraft("", today.minusDays(1)))
    }

    @Test
    fun `a food whose kind was changed and changed back is as it was`() {
        val shown = Food("dry", "Test", FoodKind.DRY, 3_800).toDraft('.')
        assertChanged(false, shown, shown.copy(kind = FoodKind.DRY, unit = null))
        assertChanged(true, shown, shown.copy(unit = EnergyUnit.KJ_PER_KG))
        assertChanged(true, shown, shown.copy(kind = FoodKind.WET, unit = null))
        assertChanged(true, shown, shown.copy(energy = "3900"))
        assertChanged(true, shown, shown.copy(bagGrams = "100"))
        assertChanged(true, shown, shown.copy(bagKilos = "4"))
        assertChanged(true, FoodDraft(), FoodDraft(name = "A"))
        assertChanged(false, FoodDraft(), FoodDraft())
    }

    @Test
    fun `shares and an amount count as typed`() {
        val shares = fedPuppy().toFoodMixDraft(born.plusDays(84))
        assertChanged(false, shares, shares.copy(shares = shares.shares + ("dry" to "70 ")))
        assertChanged(true, shares, shares.copy(shares = shares.shares + ("dry" to "7")))
        val shown = AmountDraft(AmountKind.LESS, "40")
        assertChanged(false, shown, shown.copy(confirmation = AmountConfirmation(500.0)))
        assertChanged(true, shown, AmountDraft(AmountKind.AS_CALCULATED))
        assertChanged(true, shown, shown.copy(number = "30"))
        assertChanged(false, AmountDraft(AmountKind.AS_CALCULATED), AmountDraft(AmountKind.AS_CALCULATED))
    }

    @Test
    fun `a meal that was added and removed again leaves the meals as they were`() {
        for (shown in listOf(
            MealSlotsDraft.threeMeals(),
            checkNotNull(fedPuppy().settings.newestMealSlots()).toDraft(),
        )) {
            val more = shown.plusMeal()
            assertChanged(true, shown, more)
            assertChanged(false, shown, more.withoutMeal(more.slots.last().slotId))
            val first = shown.slots.first()

            fun with(change: MealSlotDraft) = MealSlotsDraft(listOf(change) + shown.slots.drop(1))
            assertChanged(true, shown, with(first.copy(time = LocalTime.of(6, 0))))
            assertChanged(true, shown, with(first.copy(percent = "1")))
            assertChanged(true, shown, shown.withoutMeal(first.slotId))
        }
        val usual = MealSlotsDraft.threeMeals()
        val typedAName = MealSlotsDraft(usual.slots.map { it.copy(own = "Snack") })
        assertChanged(false, usual, typedAName)
        assertChanged(true, usual, MealSlotsDraft(typedAName.slots.map { it.copy(usual = null) }))
    }

    @Test
    fun `the amounts of a skipped meal are nothing to lose`() {
        val at = LocalTime.of(12, 0)
        val given = MealDraft(MealEntry.State.GIVEN, at, "ann", mapOf("dry" to "20"))
        assertChanged(true, given, given.copy(grams = mapOf("dry" to "21")))
        assertChanged(true, given, given.copy(time = at.plusMinutes(1)))
        assertChanged(true, given, given.copy(doneBy = "bo"))
        val skipped = given.copy(state = MealEntry.State.SKIPPED)
        assertChanged(true, given, skipped)
        assertChanged(false, skipped, skipped.copy(grams = mapOf("dry" to "21")))
    }
}
