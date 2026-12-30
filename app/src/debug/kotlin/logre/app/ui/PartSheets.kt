package logre.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import logre.app.R
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.ChangedBy
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.Sex
import logre.domain.dog.UsualMeal
import logre.domain.dog.Weight
import logre.domain.food.Food
import logre.domain.food.FoodKind
import logre.domain.meal.NeedsAnswer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** Some of the shared parts in all their states. Previews, picture tests and the gallery draw these. */
internal class PartSheet(
    val id: String,
    val title: String,
    /** In a window of its own, such as a dialog. Only one of those can be open at a time. */
    val isWindow: Boolean = false,
    val content: @Composable () -> Unit,
) {
    override fun toString() = id
}

internal val partSheets =
    listOf(
        PartSheet("colours", "Colours and text") { ColoursAndText() },
        PartSheet("buttons", "Buttons") { Buttons() },
        PartSheet("cards", "Cards, rows and labels") { Cards() },
        PartSheet("messages", "Messages") { MessagesSheet() },
        PartSheet("lines", "Lines across the screen. Each kind is equally high whatever it says") { Lines() },
        PartSheet("fields", "Fields and choices") { FieldsSheet() },
        PartSheet("food-changes", "A food change in all its steps") { FoodChanges() },
        PartSheet("dogs", "Several dogs. As high with marks as without") { Dogs() },
        PartSheet("whole-pages", "Loading, empty, failed and lost access") { WholePages() },
        PartSheet("titles", "The top of a page") { Titles() },
        PartSheet("page", "A page with the bar at the bottom", isWindow = true) { PageWithBar() },
        PartSheet("form", "A form with a mistake", isWindow = true) { FormWithMistake() },
        PartSheet("question", "A question", isWindow = true) { Question() },
        PartSheet("removing", "A question before removing", isWindow = true) { Removing() },
        PartSheet("dialog-field", "A dialog with a field", isWindow = true) { DialogWithField() },
        PartSheet(
            "dialog-form",
            "A form in a dialog that somebody must read first",
            isWindow = true,
        ) { FormInDialog() },
        PartSheet("dialog-list", "A dialog with a list", isWindow = true) { DialogWithList() },
        PartSheet("sheet", "A sheet from the bottom", isWindow = true) { Sheet() },
        PartSheet("menu", "A small menu", isWindow = true) { Menu() },
    )

@Composable
private fun Samples(content: @Composable ColumnScope.() -> Unit) =
    Surface {
        Column(
            Modifier.fillMaxWidth().padding(LogreTheme.spacing.l),
            verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
            content = content,
        )
    }

@Composable
private fun ColoursAndText() =
    Samples {
        val colors = MaterialTheme.colorScheme
        val own = LogreTheme.meanings
        val text = MaterialTheme.typography
        for ((name, field, words) in listOf(
            Triple("Page", colors.surface, colors.onSurface),
            Triple("Card", colors.surfaceContainerLow, colors.onSurface),
            Triple("Bar at the bottom", colors.surfaceContainer, colors.onSurface),
            Triple("Dialog", colors.surfaceContainerHigh, colors.onSurface),
            Triple("Can be tapped", colors.primary, colors.onPrimary),
            Triple("Chosen", colors.secondaryContainer, colors.onSecondaryContainer),
            Triple("Given", own.givenContainer, own.onGivenContainer),
            Triple("Not logged", own.notLogged, own.onNotLogged),
            Triple("Skipped", colors.surfaceContainerHighest, colors.onSurface),
            Triple("Worth checking", own.warningContainer, own.onWarningContainer),
            Triple("Stop", colors.errorContainer, colors.onErrorContainer),
        )) {
            Colour(name, field, words)
        }
        Text("28: ABCD EFGH", style = text.headlineMedium)
        Text("24: Title of a dialog", style = text.headlineSmall)
        Text("22: Title of a page", style = text.titleLarge)
        Text("18: Title of a card", style = text.titleMedium)
        Text("16: Section heading", style = text.titleSmall)
        Text("16: Ordinary text, æøå ÆØÅ")
        Text("16: Buttons", style = text.labelLarge)
        Text("14: The name of a field", style = text.bodySmall)
        Text("13: The bar", style = text.labelMedium)
        Text("12: The growth chart", style = text.labelSmall)
        val foodName = LogreTheme.text.foodName.toSpanStyle()
        Text(
            buildAnnotatedString {
                append("92 g")
                withStyle(foodName) { append("  Dry test") }
            },
            style = LogreTheme.text.grams,
        )
    }

@Composable
private fun Colour(
    name: String,
    field: Color,
    words: Color,
) = Surface(Modifier.fillMaxWidth(), LogreTheme.corners.label, field, words) {
    Text(name, Modifier.padding(horizontal = LogreTheme.spacing.m, vertical = LogreTheme.spacing.xs))
}

@Composable
private fun Buttons() =
    Samples {
        val texts =
            mapOf(
                ButtonKind.FILLED to R.string.log_weight,
                ButtonKind.TONAL to R.string.sample_pee,
                ButtonKind.OUTLINED to R.string.mark_given,
                ButtonKind.TEXT to R.string.undo,
                ButtonKind.REMOVING to R.string.sample_remove,
            )
        for ((kind, text) in texts) {
            ButtonRow {
                LogreButton(stringResource(text), {}, kind = kind)
                LogreButton(stringResource(text), {}, kind = kind, isEnabled = false)
                LogreButton(stringResource(text), {}, kind = kind, isSaving = true)
            }
        }
        val save = stringResource(R.string.save)
        LogreButton(save, {}, Modifier.fillMaxWidth(), ButtonKind.FILLED, isLarge = true)
        LogreButton(save, {}, Modifier.fillMaxWidth(), ButtonKind.FILLED, isLarge = true, isSaving = true)
        MainCardButton(stringResource(R.string.mark_given), {}, kind = ButtonKind.FILLED)
        QuickButton(stringResource(R.string.sample_toilet), stringResource(R.string.sample_toilet_ago), {})
        Row {
            LogreIconButton(R.drawable.ic_arrow_back, stringResource(R.string.back), {})
            LogreIconButton(R.drawable.ic_close, stringResource(R.string.close), {})
        }
    }

/** Coming, on its way, slowed down, paused, and with the old food deleted. */
@Composable
private fun FoodChanges() =
    Samples {
        val today = LocalDate.of(2026, 12, 28)
        val begun = today.minusDays(2)
        val coming = FoodChange.Running("new", today.plusDays(2), 7)
        val steps =
            listOf(FoodChange.Running("new", begun, 7), coming.copy(startsOn = begun, days = 4, fromPercent = 20))
        for (change in listOf(coming) + steps + FoodChange.Paused("new", 40)) {
            FoodChangeCard(changing(change, today), today)
        }
        val gone = changing(steps.first(), today).run { copy(foods = foods.map { it.copy(deleted = it.id == "old") }) }
        FoodChangeCard(gone, today)
        LogreCard { FoodDayByDay(changing(steps.last(), today), today) }
    }

@Composable
private fun changing(
    change: FoodChange,
    today: LocalDate,
): DogRecord {
    val at = today.minusWeeks(1).atStartOfDay(ZoneOffset.UTC).toInstant()
    val slot = MealSlot("a", 100, MealName.Usual(UsualMeal.DINNER), LocalTime.of(17, 0))
    val mix = FoodMix(listOf(FoodPart("old", 100, change)))
    val settings = listOf(AdultWeight(7_000, 9_000), LifeStage.Adult(7_500, Activity.LOW), mix, MealSlots(listOf(slot)))
    return DogRecord(
        dog = Dog("dog", stringResource(R.string.sample_dog), today.minusYears(3), Sex.FEMALE, createdAt = at),
        weights = listOf(Weight("first", 7_500, at, at)),
        settings = settings.mapIndexed { index, value -> Setting("$index", value, at, at) },
        householdZone = ZoneOffset.UTC,
        foods =
            listOf(
                Food("old", stringResource(R.string.sample_old_food), FoodKind.DRY, 3_800, createdAt = at),
                Food("new", stringResource(R.string.sample_new_food), FoodKind.DRY, 4_000, createdAt = at),
            ),
    )
}

@Composable
private fun Cards() =
    Samples {
        val names =
            mapOf(
                CardKind.ORDINARY to R.string.breakfast,
                CardKind.NEXT to R.string.lunch,
                CardKind.ASKS to R.string.dinner,
                CardKind.DONE to R.string.breakfast,
            )
        for ((kind, name) in names) {
            LogreCard(kind = kind) {
                Text(stringResource(name), style = MaterialTheme.typography.titleMedium)
                when (kind) {
                    CardKind.ORDINARY -> StateLabel(LabelKind.NOT_LOGGED, stringResource(R.string.sample_not_logged))
                    CardKind.NEXT -> Text(stringResource(R.string.not_given_yet))
                    CardKind.ASKS -> Text(stringResource(R.string.asks_fed_twice))
                    CardKind.DONE -> {
                        GivenMark()
                        StateLabel(LabelKind.GIVEN, stringResource(R.string.sample_given))
                    }
                }
                if (kind == CardKind.DONE) {
                    CardTextButtons {
                        CardTextButton(stringResource(R.string.undo), {})
                        CardTextButton(stringResource(R.string.how_much_eaten), {})
                    }
                }
            }
        }
        StateLabel(LabelKind.SKIPPED, stringResource(R.string.mark_skipped))
        SectionHeading(stringResource(R.string.sample_who))
        RowCard(
            { ListRow(stringResource(R.string.sample_person), text = stringResource(R.string.sample_growth_text)) },
            {
                ListRow(
                    stringResource(R.string.sample_growth),
                    text = stringResource(R.string.sample_growth_text),
                    onClick = {},
                )
            },
            { ListRow(stringResource(R.string.sample_meals_a_day), value = "3", onClick = {}) },
            { ListRow(stringResource(R.string.sample_meals_a_day), value = "3", isEnabled = false, onClick = {}) },
            {
                val title = stringResource(R.string.sample_reminders)
                SwitchRow(title, isOn = true, {}, text = stringResource(R.string.sample_reminders_text))
            },
            { SwitchRow(stringResource(R.string.sample_reminders), isOn = false, {}) },
        )
    }

@Composable
private fun MessagesSheet() =
    Samples {
        QuestionMessage(
            MessageKind.RED,
            stringResource(R.string.asks_fed_twice),
            asked = Unit,
            yes = stringResource(R.string.same_meal) to {},
            no = stringResource(R.string.fed_twice) to {},
        ) { Text(stringResource(R.string.sample_fed_twice_text)) }
        Message(MessageKind.YELLOW, stringResource(R.string.sample_bag)) {
            Text(stringResource(R.string.sample_bag_text))
            ButtonRow {
                LogreButton(stringResource(R.string.still_right), {}, isOnColour = true)
                LogreButton(stringResource(R.string.close), {}, kind = ButtonKind.TEXT, isOnColour = true)
            }
        }
        Message(MessageKind.NEWS, stringResource(R.string.sample_changed)) {
            Text(stringResource(R.string.sample_changed_text))
            CardTextButtons { CardTextButton(stringResource(R.string.close), {}) }
        }
        Message(MessageKind.NEWS, stringResource(R.string.sample_changed))
    }

@Composable
internal fun sampleStatuses(): List<Status> {
    val fed = stringResource(R.string.sample_fed_you)
    val known = stringResource(R.string.sample_known)
    return listOf(
        Status(StatusKind.UP_TO_DATE, fed, stringResource(R.string.sample_up_to_date)),
        Status(
            StatusKind.UP_TO_DATE,
            stringResource(R.string.sample_fed_long),
            stringResource(R.string.sample_up_to_date),
        ),
        Status(StatusKind.CHECKING, fed, stringResource(R.string.sample_checking)),
        Status(StatusKind.NOT_SENT, fed, stringResource(R.string.sample_not_sent)),
        Status(StatusKind.NOT_UP_TO_DATE, known, stringResource(R.string.sample_old)),
        Status(StatusKind.NOT_UP_TO_DATE, known, stringResource(R.string.sample_old_not_sent)),
    )
}

@Composable
internal fun sampleLineMessages(): List<LineMessage> =
    listOf(
        LineMessage(stringResource(R.string.sample_news), isRed = false),
        LineMessage(stringResource(R.string.and_more, stringResource(R.string.asks_fed_twice), 88), isRed = true),
    )

@Composable
private fun Lines() =
    Surface {
        Column(verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s)) {
            val statuses = sampleStatuses()
            for (status in statuses) StatusLine(status, statuses)
            StatusLine(statuses.first(), statuses, hasLogresDog = true)
            val messages = sampleLineMessages()
            for (message in listOf(null) + messages) {
                MessageLine(
                    message,
                    messages,
                    none = stringResource(R.string.sample_no_messages),
                    view = stringResource(R.string.see),
                    onView = {},
                )
            }
            for (text in listOf(
                R.string.sample_not_saved,
                R.string.sample_not_saved_two,
                R.string.sample_sending_again,
            )) {
                NotSavedLine(stringResource(text)) {
                    LogreButton(stringResource(R.string.see), {}, kind = ButtonKind.TEXT, isOnColour = true)
                }
            }
        }
    }

@Composable
private fun FieldsSheet() =
    Samples {
        val name = stringResource(R.string.name)
        val dog = stringResource(R.string.sample_dog)
        val grams = stringResource(R.string.sample_grams)
        Field(name, "", {})
        Field(name, dog, {})
        Field(name, dog, {}, isEnabled = false)
        Field(grams, "23000", {}, problem = stringResource(R.string.sample_grams_wrong))
        Field(stringResource(R.string.sample_code), "ABCD-EFGH", {}, help = stringResource(R.string.invite_code_help))
        PickerField(stringResource(R.string.time), "17:02", {})
        PickerField(
            stringResource(R.string.birth_date),
            stringResource(R.string.choose_date),
            {},
            problem = stringResource(R.string.birth_date_problem),
        )
        val options = listOf(0 to stringResource(R.string.mark_given), 1 to stringResource(R.string.mark_skipped))
        val given = stringResource(R.string.was_it_given)
        Choice(given, options, 0, {})
        Choice(given, options, null, {}, problem = stringResource(R.string.sex_problem))
        Choice(given, options, 0, {}, isEnabled = false)
        val meals = listOf(R.string.breakfast, R.string.lunch, R.string.dinner, R.string.supper, R.string.other_meal)
        Choice(stringResource(R.string.sample_meal), meals.map { it to stringResource(it) }, R.string.lunch, {})
        val scores = listOf(4 to R.string.body_4, 5 to R.string.body_5)
        val described = scores.map { (score, text) -> Described(score, "$score", stringResource(text)) }
        DescribedChoice(stringResource(R.string.which_fits), described, 5, {})
        DescribedChoice(
            stringResource(R.string.which_fits),
            described,
            null,
            {},
            problem = stringResource(R.string.which_fits_problem),
        )
        Confirmation(stringResource(R.string.sample_sure), true) {}
        Confirmation(stringResource(R.string.sample_sure), false) {}
    }

@Composable
private fun Dogs() =
    Samples {
        val names =
            listOf(R.string.sample_dog, R.string.sample_other_dog, R.string.sample_person).map { stringResource(it) }
        val dogs = names.map { Dog(it, it, LocalDate.ofEpochDay(0), Sex.FEMALE, createdAt = Instant.EPOCH) }
        val (shown, second, third) = names
        val marked = setOf(NeedsAnswer.FED_TWICE)
        for (marks in listOf(emptyMap(), mapOf(second to marked), mapOf(second to marked, third to marked))) {
            DogChips(dogs, shown, {}, marks)
        }
        DogChips(dogs.take(2), shown, {}, mapOf(second to marked))
    }

@Composable
private fun WholePages() =
    Surface {
        Column {
            LoadingPage(lasts = true)
            NoDogYet(hasLogresDog = true) {}
            Loading()
            Failed(stringResource(R.string.cannot_start), stringResource(R.string.cannot_start_help)) {}
            LostAccess({}, {})
        }
    }

@Composable
private fun Titles() =
    Column {
        val dog = stringResource(R.string.sample_dog)
        TitleBar(dog, onBack = null)
        TitleBar(dog, onBack = {})
        TitleBar(dog, onBack = null, subtitle = stringResource(R.string.sample_date))
        TitleBar(stringResource(R.string.sample_long_title), onBack = {})
    }

@Composable
private fun PageWithBar() =
    Column {
        Box(Modifier.weight(1f)) {
            Page(stringResource(R.string.household)) {
                SectionHeading(stringResource(R.string.sample_who))
                RowCard({ ListRow(stringResource(R.string.sample_person), onClick = {}) })
            }
        }
        val parts =
            listOf(
                BarPart(stringResource(R.string.today), R.drawable.ic_home, R.drawable.ic_home_filled),
                BarPart(stringResource(R.string.sample_dog), R.drawable.ic_pets, R.drawable.ic_pets),
                BarPart(stringResource(R.string.household), R.drawable.ic_group, R.drawable.ic_group_filled),
            )
        BottomBar(parts, chosen = 2, onChoose = {})
    }

@Composable
private fun FormWithMistake() =
    FormPage(
        stringResource(R.string.dinner),
        stringResource(R.string.save),
        {},
        {},
        problem = stringResource(R.string.form_has_problems),
    ) {
        PickerField(stringResource(R.string.time), "17:02", {})
        Field(
            stringResource(R.string.sample_grams),
            "23000",
            {},
            problem = stringResource(R.string.sample_grams_wrong),
        )
    }

@Composable
private fun Cancel() = DialogButton(stringResource(R.string.cancel), {})

@Composable
private fun Question() =
    LogreDialog(
        stringResource(R.string.which_day),
        {},
        confirm = {
            DialogButton(stringResource(R.string.meal_yesterday), {})
            DialogButton(stringResource(R.string.meal_today), {})
        },
        dismiss = { Cancel() },
    ) { Text(stringResource(R.string.sample_fed_twice_text)) }

@Composable
private fun Removing() =
    LogreDialog(
        stringResource(R.string.sample_remove_title),
        {},
        confirm = { DialogButton(stringResource(R.string.sample_remove), {}, kind = ButtonKind.REMOVING) },
        dismiss = { Cancel() },
    ) { Text(stringResource(R.string.sample_remove_text)) }

@Composable
private fun DialogWithField() =
    LogreDialog(
        stringResource(R.string.change_name),
        {},
        confirm = { DialogButton(stringResource(R.string.save), {}) },
        dismiss = { Cancel() },
    ) { Field(stringResource(R.string.your_name), stringResource(R.string.sample_person), {}) }

@Composable
private fun FormInDialog() =
    FormDialog(
        stringResource(R.string.change_name),
        {},
        save = stringResource(R.string.save_anyway),
        onSave = {},
        decidesSave = Unit,
        isChanged = { false },
    ) {
        MayStopSaving(true) {
            ChangedMeanwhile(stringResource(R.string.sample_person), ChangedBy.SOMEBODY_ELSE)
            Text(stringResource(R.string.save_again))
        }
        Field(stringResource(R.string.your_name), stringResource(R.string.sample_person), {})
    }

@Composable
private fun DialogWithList() =
    LogreDialog(
        stringResource(R.string.sample_growth),
        {},
        confirm = { DialogButton(stringResource(R.string.close), {}) },
    ) {
        RowCard(
            { ListRow(stringResource(R.string.change), onClick = {}) },
            { ListRow(stringResource(R.string.delete), onClick = {}) },
        )
    }

@Composable
private fun Sheet() =
    BottomSheet(stringResource(R.string.sample_toilet), {}) {
        for (text in listOf(R.string.sample_pee, R.string.sample_poo, R.string.sample_both)) {
            LogreButton(stringResource(text), {}, Modifier.fillMaxWidth(), ButtonKind.TONAL)
        }
    }

@Composable
private fun Menu() =
    Surface {
        Box(Modifier.padding(LogreTheme.spacing.l)) {
            CardTextButton(stringResource(R.string.how_much_eaten), {})
            val options = listOf(R.string.sample_all_eaten, R.string.sample_half_eaten, R.string.sample_none_eaten)
            SmallMenu(isOpen = true, options.map { stringResource(it) to {} }, {})
        }
    }
