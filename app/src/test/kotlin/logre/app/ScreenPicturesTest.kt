package logre.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.flowOf
import logre.app.data.LogKeeper
import logre.app.data.Member
import logre.app.data.NewInvite
import logre.app.data.Session
import logre.app.data.Unsaved
import logre.app.data.fields
import logre.app.data.plain
import logre.app.dog.BodyActions
import logre.app.dog.BodyContent
import logre.app.dog.BodyForm
import logre.app.dog.BodyFormScreen
import logre.app.dog.BodyPage
import logre.app.dog.CorrectWeight
import logre.app.dog.DogActions
import logre.app.dog.DogContent
import logre.app.dog.DogForm
import logre.app.dog.DogFormScreen
import logre.app.dog.DogNews
import logre.app.dog.DogNotice
import logre.app.dog.DogPage
import logre.app.dog.WeightContent
import logre.app.dog.WeightForm
import logre.app.food.AmountForm
import logre.app.food.Bag
import logre.app.food.ChangeDaysForm
import logre.app.food.FoodActions
import logre.app.food.FoodContent
import logre.app.food.FoodFields
import logre.app.food.FoodForm
import logre.app.food.FoodPage
import logre.app.food.MealsForm
import logre.app.food.SetAside
import logre.app.food.SharesForm
import logre.app.food.StartChangeForm
import logre.app.food.StopChangeForm
import logre.app.food.TreatShareForm
import logre.app.household.HouseholdActions
import logre.app.household.HouseholdContent
import logre.app.household.HouseholdPage
import logre.app.household.Removal
import logre.app.start.ChooseScreen
import logre.app.start.DamagedScreen
import logre.app.start.FoundScreen
import logre.app.start.JoinScreen
import logre.app.start.JoinedScreen
import logre.app.today.AdultForm
import logre.app.today.AdultFormScreen
import logre.app.today.DayQuestion
import logre.app.today.MealFields
import logre.app.today.MealForm
import logre.app.today.MessageList
import logre.app.today.Messages
import logre.app.today.TodayActions
import logre.app.today.TodayContent
import logre.app.today.TodayPage
import logre.app.today.at
import logre.app.ui.BarePage
import logre.app.ui.FoodChangeCard
import logre.app.ui.Now
import logre.app.ui.PartSheet
import logre.app.ui.PhoneSetup
import logre.app.ui.Pictures
import logre.app.ui.StartLoading
import logre.app.unsaved.UnsavedDialog
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import logre.domain.contact.PageState
import logre.domain.dog.AdultWeightQuestion
import logre.domain.dog.Amount
import logre.domain.dog.BodyCheck
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.dog.Weight
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.sorted
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.food.BagCheck
import logre.domain.food.BagReading
import logre.domain.food.Food
import logre.domain.food.Undoable
import logre.domain.food.recentChanges
import logre.domain.food.undoable
import logre.domain.food.with
import logre.domain.household.InviteCode
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.mealToLog
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.ToldLog
import logre.domain.unsaved.UnknownLog
import logre.domain.unsaved.UnsavedLog
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import java.lang.reflect.Proxy
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Every screen in its main states, with made-up people and dogs. */
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class ScreenPicturesTest(
    setup: PhoneSetup,
) : Pictures(setup) {
    override val withFields =
        setOf("start-found", "start-join", "dog-new", "dog-form", "dog-form-waits") + formsWithFields + corrections

    private val corrections
        get() = setOf("weights-correcting", "weights-changed", "weights-deleted-meanwhile", "weights-waits")

    private val formsWithFields
        get() =
            setOf(
                "food-new",
                "food-form",
                "food-shares",
                "food-meals",
                "food-amount",
                "food-amount-waits",
                "food-treats",
            ) +
                setOf("food-change-start", "food-change-days", "food-change-resume") +
                setOf("food-change-shares", "food-change-over") +
                setOf("meal-new", "meal-logged", "meal-change", "meal-waits", "adult", "body-new", "body-waits")

    private val joined = Instant.parse("2026-12-28T12:00:00Z")
    private val household =
        HouseholdPage(
            session = Session("ann", "home", ZoneOffset.UTC),
            me = Member("ann", "Ann", true, joined),
            others = listOf(Member("bo", "Bo", true, joined)),
            removed = listOf(Member("cat", "Cat", false, joined)),
            invite = null,
            joined = null,
            sent = true,
            contact = Contact.UpToDate,
            today = LocalDate.of(2026, 12, 28),
            incomplete = false,
        )
    private val invite = NewInvite(checkNotNull(InviteCode.from("ABCD-EFGH-2345")), joined.plusSeconds(3_600))

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> nothing() =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T

    private fun sheet(
        id: String,
        content: @Composable () -> Unit,
    ) = PartSheet(id, id, isWindow = true, content)

    private val nothingLost =
        object : LogKeeper {
            override fun observe() = flowOf(Unsaved())

            override fun tryAgain(id: String) = Unit

            override fun forget(id: String) = Unit
        }

    private fun household(
        id: String,
        page: HouseholdPage,
        removal: Removal? = null,
    ) = household(id, PageState.Ready(page), removal = removal)

    private fun household(
        id: String,
        state: PageState<HouseholdPage>,
        problem: Int? = null,
        removal: Removal? = null,
    ) = sheet("household-$id") {
        val bar = @Composable { PartBar(Part.HOUSEHOLD, "Ada") {} }
        Frame(nothingLost, bar.takeIf { state.ready != null }) {
            HouseholdContent(state, problem, isWorking = false, removal, nothing<HouseholdActions>(), {})
        }
    }

    private val today = LocalDate.of(2026, 12, 28)
    private val ada = Samples.puppy(today, ZoneOffset.UTC, "Ada")
    private val heavier =
        ada.weights.single().run { copy(id = "second", grams = 3_900, measuredAt = joined, createdAt = joined) }

    private fun dog(change: DogRecord.() -> DogRecord = { copy(weights = weights + heavier) }): DogPage {
        val record = ada.change()
        return DogPage(
            session = household.session,
            dogs = listOf(record.dog),
            shown = record,
            adultWeightQuestions = emptySet(),
            today = today,
            sent = true,
            contact = Contact.UpToDate,
            incomplete = false,
        )
    }

    private val old = Contact.NotUpToDate(LastContact.At(joined))

    private fun dog(
        id: String,
        page: DogPage,
        notice: DogNotice? = null,
    ) = sheet("dog-$id") {
        val bar = @Composable { PartBar(Part.DOG, "Ada") {} }
        Frame(nothingLost, bar) {
            DogContent(PageState.Ready(page), false, DogNews(notice), nothing<DogActions>(), {}, {}, {}, {})
        }
    }

    private fun weights(
        id: String,
        page: DogPage,
    ) = sheet("weights-$id") {
        val bar = @Composable { PartBar(Part.DOG, "Ada") {} }
        Frame(
            nothingLost,
            bar,
        ) { WeightContent(PageState.Ready(page), false, DogNews(), nothing<DogActions>(), {}, {}) }
    }

    private fun corrected(change: Weight.() -> Weight) =
        ada.copy(weights = ada.weights.map { it.change().copy(changedAt = joined, changedBy = "bo") })

    private fun correction(
        id: String,
        now: DogRecord?,
        isTold: Boolean = false,
    ) = sheet("weights-$id") {
        val weight = ada.weights.single()
        val seen = if (isTold) checkNotNull(now).weights.single() else weight
        val form = WeightForm(household.session, today, "Ada", "Ada", weight, seen = seen)
        CorrectWeight(form, now, today, {}, {}, {})
    }

    private fun check(
        score: Int,
        daysAgo: Long,
        note: String? = null,
        deleted: Boolean = false,
    ) = joined.minus(Duration.ofDays(daysAgo)).let { at ->
        BodyCheck("$score", score, at, note, createdAt = at, deleted = deleted, changedAt = joined)
    }

    private fun body(
        id: String,
        vararg checks: BodyCheck,
        change: BodyPage.() -> BodyPage = { this },
    ) = sheet("body-$id") {
        val all = checks.toList().sorted(joined)
        val page = BodyPage(household.session, ada, all, today, sent = true, contact = Contact.UpToDate)
        val bar = @Composable { PartBar(Part.DOG, "Ada") {} }
        Frame(nothingLost, bar) { BodyContent(PageState.Ready(page.change()), nothing<BodyActions>(), {}, {}) }
    }

    private fun bodyForm(
        id: String,
        record: DogRecord?,
    ) = sheet("body-$id") {
        BodyFormScreen(BodyForm(household.session, "Ada", today, "id"), record, today, {}, {}, {})
    }

    @Test
    fun theBodyCheckLooksAndWorksAsDecided() =
        assertLookAndWorkAsDecided(
            listOf(
                body("page", check(5, 1, note = "After grooming"), check(6, 40), check(7, 70, deleted = true)),
                body("none"),
                body("offline") { copy(sent = false, contact = old) },
                body("unreadable") { copy(checks = null, incomplete = true) },
                bodyForm("new", ada),
                bodyForm("waits", record = null),
            ),
        )

    private fun dogForm(
        id: String,
        before: DogRecord?,
        canSave: Boolean = true,
        now: DogRecord? = before,
    ) = sheet("dog-$id") {
        DogFormScreen(DogForm(household.session, today, before), now, today, canSave, { _, _ -> }, {}, {})
    }

    private fun food(
        id: String,
        page: FoodPage,
        refused: Boolean = false,
    ) = sheet("food-$id") {
        val bar = @Composable { PartBar(Part.DOG, "Ada") {} }
        Frame(nothingLost, bar) { FoodContent(PageState.Ready(page), refused, nothing<FoodActions>(), {}, {}) }
    }

    private fun food(record: DogRecord = ada) =
        FoodPage(household.session, record, today, sent = true, contact = Contact.UpToDate)

    private fun DogRecord.with(vararg values: SettingValue) =
        copy(settings = settings + values.mapIndexed { index, value -> Setting("new$index", value, joined, joined) })

    private fun foodForm(
        id: String,
        kind: FoodForm.Kind,
        food: Food? = null,
        now: DogRecord? = ada,
        before: DogRecord = ada,
    ) = sheet("food-$id") {
        val form = FoodForm(kind, household.session, before, today, food)
        val shown = now?.let { Now(it, today) }
        when (kind) {
            FoodForm.Kind.FOOD -> FoodFields(form, shown, {}, { _, _, _ -> }, {}, {})
            FoodForm.Kind.SHARES -> SharesForm(form, shown, {}, {}, {})
            FoodForm.Kind.MEALS -> MealsForm(form, shown, {}, {}, {})
            FoodForm.Kind.AMOUNT -> AmountForm(form, shown, {}, {}, {})
            FoodForm.Kind.TREATS -> TreatShareForm(form, shown, {}, {}, {})
            FoodForm.Kind.START_CHANGE -> StartChangeForm(form, shown, {}, {}, {})
            FoodForm.Kind.CHANGE_DAYS -> ChangeDaysForm(form, shown, {}, {}, {})
            FoodForm.Kind.STOP_CHANGE -> StopChangeForm(form, shown, {}, {}, {})
        }
    }

    private fun mealForm(
        id: String,
        state: TodayPage?,
        entry: MealEntry? = null,
    ) = sheet("meal-$id") {
        val shown = checkNotNull((state ?: Samples.ready(ada, today)).shown).meals.first()
        val meal = ada.mealToLog(shown, entry, "ann", joined)
        MealFields(MealForm(household.session, "Ada", meal, emptySet()), state, { joined }, {}, {}, {}, {})
    }

    private fun logged(entry: MealEntry): TodayPage {
        val key = MealKey(today, "a")
        return Samples.ready(ada, today, listOf(Meal(key, listOf(entry))))
    }

    @Test
    fun theFoodLooksAndWorksAsDecided() {
        val bag = BagReading(gramsPerDay = 90, dogGrams = 3_470, readOn = today)
        val old = ada.foods.last().copy(id = "old", name = "Old test", deleted = true, updatedAt = joined)
        val treated = ada.with(TreatShare(10))
        val less = ada.with(Amount.Calculated(-10)).let { it.copy(foods = it.foods + old) }
        val given = Samples.given("bo", 60, joined)
        assertLookAndWorkAsDecided(
            listOf(
                food("page", food()),
                food("undo", food(less).copy(undoable = less.undoable(today, joined.plusSeconds(60)))),
                sheet("food-bag") {
                    BarePage {
                        for ((plan, isOld) in listOf(450.0 to false, 340.0 to false, 340.0 to true)) {
                            Bag(BagCheck(ada.foods.first(), bag, 342.0, plan, 497.0, false, isOld)) {}
                        }
                    }
                },
                food("offline", food().copy(sent = false, contact = this.old), refused = true),
                food("none", food(ada.copy(foods = emptyList(), settings = ada.settings.take(2)))),
                foodForm("new", FoodForm.Kind.FOOD),
                foodForm("form", FoodForm.Kind.FOOD, ada.foods.first()),
                foodForm("shares", FoodForm.Kind.SHARES),
                foodForm("meals", FoodForm.Kind.MEALS),
                foodForm("amount", FoodForm.Kind.AMOUNT, now = less),
                foodForm("amount-waits", FoodForm.Kind.AMOUNT, now = null),
                foodForm("treats", FoodForm.Kind.TREATS, before = treated),
                food("set-aside", food(treated)),
                sheet("food-share") {
                    BarePage {
                        for (record in listOf(ada, treated)) {
                            val state = food(record).copy(undoable = record.undoable(today, joined.plusSeconds(60)))
                            SetAside(state, record, record.plan(today), nothing<FoodActions>())
                        }
                    }
                },
                mealForm("new", Samples.ready(ada, today)),
                mealForm("logged", logged(given)),
                mealForm("change", logged(given), given),
                mealForm("waits", state = null),
                sheet(
                    "adult",
                ) { AdultFormScreen(AdultForm(household.session, ada), Samples.ready(ada, today), {}, {}, {}) },
            ),
        )
    }

    private fun changing(change: FoodChange) =
        ada.with(FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30))))

    private val secondDay = changing(FoodChange.Running("wet", today.minusDays(1), 5))
    private val paused = changing(FoodChange.Paused("wet", 40))

    @Test
    fun aFoodChangeLooksAndWorksAsDecided() {
        val coming = changing(FoodChange.Running("wet", today.plusDays(2), 5))
        val stop = FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30)))
        val at = joined.plusSeconds(1)
        val stopped = secondDay.copy(settings = secondDay.settings + Setting("stop", stop, at, at))
        val now = joined.plusSeconds(60)

        val before = secondDay.weights.last().run { copy(id = "low", grams = 3_200, usedBefore = null) }
        val early = joined.minus(Duration.ofHours(60))
        val asked = secondDay.copy(weights = secondDay.weights + before)
        val said = asked.with(checkNotNull(asked.changeWeight(before.decided(false))).stored("bo", early))
        val pinned = Setting("pinned", Amount.Pinned(400), early, early, updatedBy = "bo")
        val corrected = said.foods.first().copy(kcalPerKg = 4_200, updatedAt = early, updatedBy = "bo")
        val sent = said.copy(settings = said.settings + pinned, foods = listOf(corrected) + said.foods.drop(1))
        val had = null.with(asked, "ann", now, isCurrent = true)
        val late = sent.copy(cameLate = checkNotNull(had.with(sent, "ann", now, isCurrent = true)).cameLate)

        @Composable
        fun told(record: DogRecord) =
            BarePage {
                val state = withChanges(record, now)
                val shown = checkNotNull(state.shown)
                MessageList(state, shown, Messages(state, shown, false), nothing<TodayActions>(), {}, Modifier)
            }
        assertLookAndWorkAsDecided(
            listOf(
                food("change", food(secondDay)),
                food("change-paused", food(paused)),
                food("change-waits", food(coming).copy(undoable = coming.undoable(today, now))),
                foodForm("change-start", FoodForm.Kind.START_CHANGE),
                foodForm("change-days", FoodForm.Kind.CHANGE_DAYS, now = secondDay, before = secondDay),
                foodForm("change-resume", FoodForm.Kind.CHANGE_DAYS, now = paused, before = paused),
                foodForm("change-stop", FoodForm.Kind.STOP_CHANGE, now = secondDay, before = secondDay),
                foodForm("change-shares", FoodForm.Kind.SHARES, now = secondDay, before = secondDay),
                dog("change", dog { secondDay }),
                sheet("today-change") {
                    BarePage {
                        FoodChangeCard(secondDay, today)
                        FoodChangeCard(paused, today)
                    }
                },
                sheet("food-change-over") {
                    val form = FoodForm(FoodForm.Kind.SHARES, household.session, secondDay, today)
                    SharesForm(form, Now(secondDay, today.plusDays(3)), {}, {}, {})
                },
                sheet("today-change-told") { told(coming) },
                sheet("today-change-ended") { told(stopped) },
                sheet("today-late") { told(late) },
                today("late-sign", withChanges(late, now)),
            ),
        )
    }

    private fun withChanges(
        record: DogRecord,
        now: Instant,
    ) = day(record).run { copy(shown = shown?.copy(changes = record.recentChanges(today, now))) }

    private fun today(
        id: String,
        page: TodayPage,
        logs: LogKeeper = nothingLost,
        question: DayQuestion? = null,
    ) = sheet("today-$id") {
        Frame(logs, @Composable { PartBar(Part.TODAY, "Ada") {} }) {
            TodayContent(PageState.Ready(page), false, recordingActions { }, {}, {}, {}, question)
        }
    }

    /** At 11:40, after breakfast. */
    private fun day(
        record: DogRecord = ada,
        vararg logs: MealEntry = arrayOf(givenAt(7)),
    ) = Samples.ready(record, today, listOf(Meal(MealKey(today, "a"), logs.toList()))) {
        at(today.atTime(11, 40).toInstant(ZoneOffset.UTC))
    }

    private fun givenAt(
        hour: Int,
        by: String = "bo",
    ) = Samples.given(by, 37, today.atTime(hour, 5).toInstant(ZoneOffset.UTC))

    private val newWeight =
        NotedWrite(
            "households/home/dogs/Ada/weights/second",
            NotedWrite.Kind.NEW,
            heavier
                .fields("ann", Timestamp(joined))
                .plus(listOf("createdAt", "updatedAt").associateWith { Timestamp(joined) })
                .plus(listOf("createdBy", "updatedBy").associateWith { "ann" })
                .mapKeys { listOf(it.key) }
                .mapValues { it.value.plain() },
        )
    private val lost =
        ToldLog(
            UnsavedLog("id", "ann", "home", joined, ZoneOffset.UTC, listOf(newWeight), UnsavedLog.State.LOST, "Ada"),
            ToldLog.Reason.LOST,
        )
    private val overtaken = lost.copy(reason = ToldLog.Reason.OVERTAKEN)

    private val oneLost =
        object : LogKeeper by nothingLost {
            override fun observe() = flowOf(Unsaved(listOf(lost)))
        }

    private val unknown = listOf(UnknownLog("a", "Ada", joined.atZone(ZoneOffset.UTC)), UnknownLog("b"))

    private val oneUnknown =
        object : LogKeeper by nothingLost {
            override fun observe() = flowOf(Unsaved(unknown = unknown))
        }

    @Test
    fun todayLooksAndWorksAsDecided() {
        val meals = checkNotNull(day().shown).meals
        assertLookAndWorkAsDecided(
            listOf(
                today("page", day()),
                today("several", day(ada, givenAt(7), givenAt(8, by = "ann"))),
                today("asks", day(ada.copy(weights = ada.weights + heavier.copy(grams = 3_000)))),
                today("offline", day().copy(sent = false, contact = old)),
                today("none", day().copy(dogs = emptyList(), shown = null)),
                today("which-day", day(), question = DayQuestion("Ada", meals.last(), meals.last(), joined)),
                today("unsaved", day(), oneLost),
                sheet("unsaved-dialog") { UnsavedDialog(Unsaved(listOf(lost)), {}, {}) {} },
                sheet("unsaved-overtaken-dialog") { UnsavedDialog(Unsaved(listOf(overtaken)), {}, {}) {} },
                today("unknown", day(), oneUnknown),
                sheet("unknown-dialog") { UnsavedDialog(Unsaved(unknown = unknown), {}, {}) {} },
                sheet("unknown-too-dialog") { UnsavedDialog(Unsaved(listOf(lost), unknown), {}, {}) {} },
            ),
        )
    }

    @Test
    fun theDogLooksAndWorksAsDecided() =
        assertLookAndWorkAsDecided(
            listOf(
                dog("page", dog()),
                dog("notice", dog(), DogNotice("Ada", ada.weights.single(), heavier, saved = heavier)),
                dog(
                    "asks",
                    dog { copy(weights = weights + heavier.copy(grams = 3_000)) }
                        .copy(adultWeightQuestions = setOf(AdultWeightQuestion.A_MONTH_HAS_PASSED)),
                ),
                dog("offline", dog().copy(sent = false, contact = old, incomplete = true)),
                dog("missing", dog { copy(settings = emptyList()) }),
                weights("page", dog()),
                weights(
                    "deleted",
                    dog { copy(weights = weights + heavier.copy(deleted = true)) }
                        .copy(undoable = Undoable(deletedIds = setOf("second"))),
                ),
                correction("correcting", ada),
                correction("changed", corrected { copy(grams = 3_600) }, isTold = true),
                correction("deleted-meanwhile", corrected { copy(deleted = true) }, isTold = true),
                correction("waits", now = null),
                weights("asks", dog { copy(weights = weights + heavier.copy(grams = 3_000)) }),
                dog("none", dog().copy(dogs = emptyList(), shown = null)),
                dogForm("new", before = null),
                dogForm("form", ada),
                dogForm("form-waits", ada, canSave = false, now = null),
            ),
        )

    @Test
    fun lookAndWorkAsDecided() =
        assertLookAndWorkAsDecided(
            listOf(
                sheet("start-choose") { ChooseScreen {} },
                sheet("start-found") { FoundScreen("Ann", R.string.cannot_start_problem, false, {}, {}) },
                sheet("start-join") { JoinScreen("Bo", R.string.join_wrong_code, false, { _, _ -> }, {}) },
                sheet("start-joined") { JoinedScreen {} },
                sheet("start-damaged") { DamagedScreen(hasCopy = true, null, isWorking = false) {} },
                sheet("start-damaged-alone") {
                    DamagedScreen(hasCopy = false, R.string.no_storage_problem, isWorking = false) {}
                },
                sheet("start-loading") { StartLoading(lasts = true) },
                household("people", household),
                household("invite", household.copy(invite = invite)),
                household("offline", household.copy(sent = false, contact = old, incomplete = true)),
                household("removing", household, removal = Removal("bo", "Bo", replacesPhone = false)),
                household("lost", PageState.AccessLost),
                sheet("update-needed") { NewEnough(isTooOld = true, oneLost) {} },
            ),
        )

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun setups() =
            listOf(
                arrayOf(PhoneSetup("nb", isDark = false, fontScale = 1f)),
                arrayOf(PhoneSetup("en", isDark = true, fontScale = 1f)),
                arrayOf(PhoneSetup("nb", isDark = true, fontScale = 2f, width = 360)),
            )
    }
}
