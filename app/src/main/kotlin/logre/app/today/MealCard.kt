package logre.app.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.ui.ButtonKind
import logre.app.ui.CardKind
import logre.app.ui.CardTextButton
import logre.app.ui.CardTextButtons
import logre.app.ui.GivenMark
import logre.app.ui.GuardedMenu
import logre.app.ui.KeepsHeight
import logre.app.ui.LONG_TIME
import logre.app.ui.LabelKind
import logre.app.ui.LogreButton
import logre.app.ui.LogreCard
import logre.app.ui.LogreTheme
import logre.app.ui.Next
import logre.app.ui.PartEaten
import logre.app.ui.Small
import logre.app.ui.StateLabel
import logre.app.ui.grams
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.isTextLarge
import logre.app.ui.mealName
import logre.app.ui.time
import logre.domain.food.ServedFood
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealStatus
import logre.domain.meal.Resolution
import logre.domain.meal.ShownMeal
import java.time.LocalTime

/** What can be done with one meal. */
internal class CardActions(
    val state: TodayState.Ready,
    private val dogId: String,
    val shown: ShownMeal,
    private val actions: TodayActions,
) {
    /** Logged, but not on this phone. */
    val isFedByOthers = shown.meal.current.let { logs -> logs.isNotEmpty() && logs.none(::isMine) }

    fun isMine(entry: MealEntry) = entry.by == state.session.uid

    fun given() = actions.given(dogId, shown)

    fun open(entry: MealEntry? = null) = actions.open(dogId, shown, entry)

    fun undo(entry: MealEntry) = actions.undo(dogId, shown, entry)

    fun restore(entry: MealEntry) = actions.restore(dogId, shown, entry)

    fun eaten(
        entry: MealEntry,
        percent: Int?,
    ) = actions.eaten(dogId, shown, entry, percent)

    fun answer(answer: Resolution.Answer?) = actions.answer(dogId, shown, answer)
}

/**
 * Equally high whatever one person logs, undoes or corrects, so that no other meal moves. A meal that several have
 * logged may be higher. So may every card when the plan or the names in the household change.
 * [canLogNow] is false for a day that is over, where the time has to be chosen.
 */
@Composable
internal fun MealCard(
    state: TodayState.Ready,
    dogId: String,
    shown: ShownMeal,
    actions: TodayActions,
    canLogNow: Boolean,
    modifier: Modifier = Modifier,
) {
    val card = CardActions(state, dogId, shown, actions)
    val isNext = state.shown?.next == shown.meal.key
    val status = shown.meal.status
    LogreCard(
        modifier.ignoresTapsForOthers(shown to canLogNow),
        when (status) {
            MealStatus.NotLogged -> if (isNext) CardKind.NEXT else CardKind.ORDINARY
            MealStatus.Unreadable -> CardKind.ORDINARY
            is MealStatus.LoggedBySeveral -> CardKind.ASKS
            is MealStatus.Logged, is MealStatus.GivenTwice -> CardKind.DONE
        },
        PaddingValues(start = LogreTheme.spacing.l, top = LogreTheme.spacing.m, end = LogreTheme.spacing.m),
    ) {
        Column {
            Header(shown, isNext)
            when {
                status == MealStatus.NotLogged -> OneLog(card, entry = null, isNext, canLogNow)
                status == MealStatus.Unreadable -> OneLog(card, entry = null, isNext = false, canLogNow)
                shown.meal.current.size == 1 -> OneLog(card, shown.meal.current.single(), isNext = false, canLogNow)
                else -> SeveralLogs(status, card)
            }
        }
    }
}

@Composable
private fun Header(
    shown: ShownMeal,
    isNext: Boolean,
) {
    val name = mealName(shown.name)
    val title = shown.slot?.let { stringResource(R.string.name_and_time, name, time(it.time)) } ?: name
    val saysNext = !isTextLarge()
    KeepsHeight(alternatives = { Title(title, isNext = saysNext) }) {
        Title(title, isNext && saysNext, Modifier.semantics { heading() })
    }
    if (shown.slot == null) Small(stringResource(R.string.meal_not_in_plan))
}

@Composable
private fun Title(
    title: String,
    isNext: Boolean,
    modifier: Modifier = Modifier,
) {
    val next = nextInColour()
    val text =
        buildAnnotatedString {
            append(title)
            if (isNext) append(next)
        }
    Text(text, modifier, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun nextInColour(): AnnotatedString {
    val next = stringResource(R.string.next_meal)
    val style = SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Next)
    return buildAnnotatedString { withStyle(style) { append(" · $next") } }
}

/** From the top: the foods with *Given* beside them, how it stands, and the small buttons. */
@Composable
private fun OneLog(
    card: CardActions,
    entry: MealEntry?,
    isNext: Boolean,
    canLogNow: Boolean,
) {
    val isLarge = isTextLarge()
    val key = card.shown.meal.key
    val notYet =
        card.state.shown
            ?.notYet
            .orEmpty()
    val isUnlogged = card.shown.meal.status == MealStatus.NotLogged
    val givenKind = if (isNext) ButtonKind.FILLED else ButtonKind.OUTLINED
    Row(
        horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { Amounts(card, entry) }
        if (!isLarge && canLogNow) PlaceForGiven(card, entry, givenKind)
    }
    KeepsHeight(alternatives = { AllLabels(card.state) }) {
        when {
            entry != null -> LogLabel(card.state, entry)
            isUnlogged -> UnloggedLabel(isNotYet = key in notYet, isNext = isNext && isLarge)
            else -> Text(stringResource(R.string.unreadable), color = MaterialTheme.colorScheme.error)
        }
    }
    if (isLarge && canLogNow) PlaceForGiven(card, entry, givenKind, Modifier.fillMaxWidth())
    KeepsHeight(
        alternatives = {
            SampleRestore(canLogNow)
            SampleButtons(isMine = true)
            SampleButtons(isMine = false)
        },
    ) {
        CardTextButtons {
            if (isUnlogged) UnloggedButtons(card, canLogNow)
            if (entry != null) LogButtons(card, entry, undone = card.shown.meal.undone())
        }
    }
}

/** No other button is ever here, so a slow second tap does nothing. */
@Composable
private fun PlaceForGiven(
    card: CardActions,
    entry: MealEntry?,
    kind: ButtonKind,
    modifier: Modifier = Modifier,
) = KeepsHeight(
    alternatives = { GivenButton(card, kind, modifier) },
    contentAlignment = Alignment.Center,
    keepsWidth = true,
) {
    if (card.shown.meal.status == MealStatus.NotLogged) GivenButton(card, kind, modifier)
    if (entry?.state == MealEntry.State.GIVEN) GivenMark()
}

@Composable
private fun GivenButton(
    card: CardActions,
    kind: ButtonKind,
    modifier: Modifier,
) {
    val given = stringResource(R.string.mark_given)
    val description = card.described(given)
    LogreButton(
        given,
        card::given,
        modifier.widthIn(min = 100.dp).heightIn(min = 60.dp).semantics { contentDescription = description },
        kind,
        isLarge = true,
    )
}

/** With the name of the meal, for those who can't see which card it is on. */
@Composable
internal fun CardActions.described(button: String) =
    stringResource(R.string.label_and_value, mealName(shown.name), button)

@Composable
internal fun MealButton(
    card: CardActions,
    text: String,
    description: String = card.described(text),
    onClick: () -> Unit,
) = CardTextButton(text, onClick, Modifier.semantics { contentDescription = description })

@Composable
private fun UnloggedButtons(
    card: CardActions,
    canLogNow: Boolean,
) {
    MealButton(card, openText(canLogNow)) { card.open() }
    val undone = card.shown.meal.undone()
    val only = undone.singleOrNull()
    if (only != null) {
        val description =
            stringResource(R.string.label_and_value, stringResource(R.string.restore), whatHappened(card.state, only))
        val at = only.at.atZone(card.state.session.timeZone).toLocalTime()
        MealButton(card, restoreText(only.state, at), card.described(description)) { card.restore(only) }
    } else if (undone.isNotEmpty()) {
        ButtonWithMenu(
            card,
            stringResource(R.string.restore),
            options = undone.map { entry -> whatHappened(card.state, entry) to { card.restore(entry) } },
        )
    }
}

@Composable
private fun openText(canLogNow: Boolean) = stringResource(if (canLogNow) R.string.more_choices else R.string.log_meal)

/** Says what comes back, because restoring a skipped meal gives the dog no food. */
@Composable
private fun restoreText(
    state: MealEntry.State,
    at: LocalTime,
): String {
    val text = if (state == MealEntry.State.GIVEN) R.string.restore_given else R.string.restore_skipped
    return stringResource(text, time(at))
}

@Composable
private fun SampleRestore(canLogNow: Boolean) {
    for (state in MealEntry.State.entries) {
        CardTextButtons {
            CardTextButton(openText(canLogNow), {})
            CardTextButton(restoreText(state, LONG_TIME), {})
        }
    }
}

internal fun Meal.undone() = entries.filter { it.deleted }

@Composable
private fun ButtonWithMenu(
    card: CardActions,
    text: String,
    description: String = card.described(text),
    options: List<Pair<String, () -> Unit>>,
) = Box {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    MealButton(card, text, description) { isOpen = true }
    GuardedMenu(isOpen, options, onClose = { isOpen = false })
}

/**
 * What is [undone] can be restored from a menu, so that the buttons need no more room when somebody else logs the meal
 * again. [isOneOfSeveral] tells TalkBack whose log each button is for.
 */
@Composable
internal fun LogButtons(
    card: CardActions,
    entry: MealEntry,
    isOneOfSeveral: Boolean = false,
    undone: List<MealEntry> = emptyList(),
) {
    val whose = whatHappened(card.state, entry)

    @Composable
    fun described(text: String) =
        card.described(if (isOneOfSeveral) stringResource(R.string.label_and_value, text, whose) else text)
    if (card.isMine(entry)) {
        val undo = stringResource(R.string.undo)
        MealButton(card, undo, described(undo)) { card.undo(entry) }
    }
    if (card.isFedByOthers && !isOneOfSeveral) MealButton(card, stringResource(R.string.fed_too)) { card.open() }
    val change = stringResource(R.string.change)
    if (undone.isEmpty()) {
        MealButton(card, change, described(change)) { card.open(entry) }
    } else {
        val restore = stringResource(R.string.restore)
        val restoring =
            undone.map {
                stringResource(R.string.label_and_value, restore, whatHappened(card.state, it)) to { card.restore(it) }
            }
        val changing = stringResource(R.string.change_log) to { card.open(entry) }
        ButtonWithMenu(card, change, options = listOf(changing) + restoring)
    }
    if (entry.state == MealEntry.State.GIVEN) {
        key(entry.key) {
            val eaten = eatenText(entry.eatenPercent)
            val options =
                PartEaten.entries.map { part ->
                    stringResource(part.text).replaceFirstChar { it.uppercase() } to { card.eaten(entry, part.percent) }
                }
            ButtonWithMenu(card, eaten, described(eaten), options)
        }
    }
}

@Composable
private fun eatenText(percent: Int?) =
    if (percent == null) stringResource(R.string.how_much_eaten) else stringResource(R.string.eaten_percent, percent)

@Composable
private fun SampleButtons(isMine: Boolean) =
    CardTextButtons {
        CardTextButton(stringResource(if (isMine) R.string.undo else R.string.fed_too), {})
        CardTextButton(stringResource(R.string.change), {})
        CardTextButton(eatenText(PartEaten.entries.mapNotNull { it.percent }.max()), {})
    }

/** *Next* stands here with large text, because beside the name it would take a line of its own on every card. */
@Composable
private fun UnloggedLabel(
    isNotYet: Boolean,
    isNext: Boolean,
) = FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
    if (isNotYet) {
        Text(stringResource(R.string.not_given_yet))
    } else {
        StateLabel(LabelKind.NOT_LOGGED, stringResource(R.string.not_logged))
    }
    if (isNext) Text(nextInColour())
}

/** Such as "Given 07:05 by Bo". */
@Composable
internal fun LogLabel(
    state: TodayState.Ready,
    entry: MealEntry,
) = StateLabel(
    if (entry.state == MealEntry.State.GIVEN) LabelKind.GIVEN else LabelKind.SKIPPED,
    whatHappened(state, entry, ::shortened),
)

@Composable
private fun AllLabels(state: TodayState.Ready) {
    UnloggedLabel(isNotYet = true, isNext = isTextLarge())
    UnloggedLabel(isNotYet = false, isNext = isTextLarge())
    Text(stringResource(R.string.unreadable))
    for (name in peopleToName(state)) {
        StateLabel(LabelKind.GIVEN, stringResource(R.string.given_at_by, time(LONG_TIME), name))
        StateLabel(LabelKind.SKIPPED, stringResource(R.string.skipped_at_by, time(LONG_TIME), name))
    }
}

/** Keeps the height of what is planned, also when nothing is. A log with more than that is shortened. */
@Composable
private fun Amounts(
    card: CardActions,
    entry: MealEntry?,
) {
    val planned = card.shown.planned?.foods
    val usual =
        card.state.shown
            ?.usualFoods()
            .orEmpty()
    KeepsHeight(
        alternatives = {
            NoAmounts()
            Text("", style = LogreTheme.text.grams)
            FoodLines(planned.orEmpty())
            FoodLines(usual)
        },
        contentAlignment = Alignment.CenterStart,
        isLimit = entry != null,
    ) {
        when {
            entry != null -> LoggedFoods(entry.foods)
            card.shown.meal.status == MealStatus.Unreadable -> Unit
            planned == null -> NoAmounts()
            else -> FoodLines(planned)
        }
    }
}

/** What doesn't fit is said in a number, and all of it is under *Change*. The grams are never cut. */
@Composable
private fun LoggedFoods(foods: List<ServedFood>) =
    BoxWithConstraints {
        val measurer = rememberTextMeasurer()
        val style = LogreTheme.text.grams
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        val width = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
        val texts = foods.map { gramsAndName(it) }
        if (texts.sumOf { measurer.measure(it, style, constraints = width).size.height } <= constraints.maxHeight) {
            FoodLines(foods, color)
        } else {
            val line = measurer.measure(gramsAndName(foods.first()), style, maxLines = 1).size.height
            val lines = (constraints.maxHeight / line).coerceIn(1, foods.size)
            Column {
                for (text in texts.take(lines - 1)) OneLine(text, color, Modifier)
                Row {
                    OneLine(texts[lines - 1], color, Modifier.weight(1f, fill = false))
                    val left = foods.size - lines
                    if (left > 0) {
                        val more = pluralStringResource(R.plurals.more_foods, left, left)
                        Text(" $more", color = color, style = style)
                    }
                }
            }
        }
    }

@Composable
private fun OneLine(
    text: AnnotatedString,
    color: Color,
    modifier: Modifier,
) = Text(text, modifier, color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = LogreTheme.text.grams)

@Composable
private fun NoAmounts() = Text(stringResource(R.string.no_amounts))

@Composable
internal fun FoodLines(
    foods: List<ServedFood>,
    color: Color = LocalContentColor.current,
) = Column { for (food in foods) Text(gramsAndName(food), color = color, style = LogreTheme.text.grams) }

@Composable
private fun gramsAndName(food: ServedFood): AnnotatedString {
    val text = grams(food)
    return buildAnnotatedString {
        append(text)
        addStyle(LogreTheme.text.foodName.toSpanStyle(), text.length - food.name.length, text.length)
    }
}

/** The foods in the mix, with an amount that is only for measuring. */
private fun ShownDay.usualFoods(): List<ServedFood> =
    plan.settings.foodMix
        ?.parts
        .orEmpty()
        .filter { it.percent > 0 }
        .mapNotNull { part -> record.foods.find { it.id == part.foodId }?.run { ServedFood(id, name, 100, kcalPerKg) } }

@Composable
internal fun person(
    state: TodayState.Ready,
    uid: String,
): String =
    if (uid == state.session.uid) {
        stringResource(R.string.you)
    } else {
        state.names[uid] ?: stringResource(R.string.someone_else)
    }

/** Such as "Given 17:05 by you". */
@Composable
internal fun whatHappened(
    state: TodayState.Ready,
    entry: MealEntry,
    name: (String) -> String = { it },
): String {
    val text = if (entry.state == MealEntry.State.GIVEN) R.string.given_at_by else R.string.skipped_at_by
    val at = time(entry.at.atZone(state.session.timeZone).toLocalTime())
    return stringResource(text, at, name(person(state, entry.doneBy)))
}

/** With the amounts, such as "Given 17:05 by you, 48 g A". */
@Composable
internal fun asLogged(
    state: TodayState.Ready,
    entry: MealEntry,
): String {
    val happened = whatHappened(state, entry)
    if (entry.deleted) return stringResource(R.string.undone_log, happened)
    return (listOf(happened) + entry.foods.map { grams(it) }).joinToString()
}
