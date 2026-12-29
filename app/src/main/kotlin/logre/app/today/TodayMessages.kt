package logre.app.today

import androidx.compose.foundation.ScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.LineMessage
import logre.app.ui.Message
import logre.app.ui.MessageKind
import logre.app.ui.MessageLine
import logre.app.ui.SectionHeading
import logre.domain.dog.canBecomeAdult
import logre.domain.dog.question
import logre.domain.food.DayPlan
import logre.domain.food.NotCalculatedReason
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.PoorAppetite

/** Everything Today has to tell besides the meals. It stands under them, and [MessageSign] says that it is there. */
internal class Messages(
    state: TodayState.Ready,
    shown: ShownDay,
    val isRefused: Boolean,
) {
    val reasons: Set<NotCalculatedReason> = (shown.plan as? DayPlan.NotCalculated)?.reasons.orEmpty()

    /** Unless the [reasons] say it already. */
    val isIncomplete = state.incomplete && NotCalculatedReason.UNREADABLE !in reasons

    /** The dog may have been fed later than what the status says. */
    val isMealUnreadable = shown.lastFed.mayBeLater
    private val asksAboutWeight = shown.record.review?.question != null

    /** Unless the [reasons] say it already. */
    val asksOnlyAboutWeight = asksAboutWeight && NotCalculatedReason.WEIGHT_NEEDS_DECISION !in reasons
    val appetite: PoorAppetite? = shown.appetite.takeIf { state.current }
    val hasTurnedOne = state.current && shown.record.canBecomeAdult(shown.date)

    /** One of today's meals, where the question is on the meal itself. */
    val askedAbout: MealKey? =
        shown.meals
            .find { it.meal.status is MealStatus.LoggedBySeveral }
            ?.meal
            ?.key
    val asksAboutFeeding = askedAbout != null || shown.unanswered.isNotEmpty()

    /** Without the questions about feeding. */
    val count =
        shown.changes.size +
            listOf(
                isRefused,
                isIncomplete,
                isMealUnreadable,
                reasons.isNotEmpty(),
                asksOnlyAboutWeight,
                shown.asksAboutAdultWeight,
                appetite != null,
                hasTurnedOne,
            ).count { it }

    val isUrgent =
        asksAboutFeeding || isRefused || isIncomplete || isMealUnreadable || reasons.isNotEmpty() || asksAboutWeight

    /** Those that stand under the meals. */
    val isEmpty = count == 0 && shown.unanswered.isEmpty()
}

/** Always as high as the longest text it can hold, so that it moves nothing when it comes, changes or goes. */
@Composable
internal fun MessageSign(
    messages: Messages,
    onSee: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fedTwice = stringResource(R.string.asks_fed_twice)
    val notSaved = stringResource(R.string.not_saved_title)
    val unreadable = stringResource(R.string.unreadable_meal)
    val noAmounts = stringResource(R.string.no_amounts)
    val count = messages.count
    val text =
        when {
            messages.asksAboutFeeding -> withMore(fedTwice, count)
            messages.isRefused -> withMore(notSaved, count - 1)
            messages.isMealUnreadable -> withMore(unreadable, count - 1)
            messages.reasons.isNotEmpty() -> withMore(noAmounts, count - 1)
            count > 0 -> pluralStringResource(R.plurals.messages_count, count, count)
            else -> null
        }
    val all =
        listOf(fedTwice, notSaved, unreadable, noAmounts).map { withMore(it, 88) } +
            pluralStringResource(R.plurals.messages_count, 88, 88)
    MessageLine(
        shown = text?.let { LineMessage(it, messages.isUrgent) },
        all = all.map { LineMessage(it, isRed = true) },
        none = stringResource(R.string.no_messages),
        view = stringResource(R.string.see),
        onView = onSee,
        modifier = modifier,
    )
}

@Composable
private fun withMore(
    text: String,
    others: Int,
) = if (others > 0) stringResource(R.string.and_more, text, others) else text

/** Those about the feeding first, because they matter most and [MessageSign] leads here. */
@Composable
internal fun MessageList(
    state: TodayState.Ready,
    shown: ShownDay,
    messages: Messages,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    modifier: Modifier,
) {
    val dog = shown.record.dog
    SectionHeading(stringResource(R.string.messages), modifier)
    MealsByDay(state, shown, shown.unanswered, actions)
    if (messages.isRefused) NotSaved()
    if (messages.isMealUnreadable) {
        Message(MessageKind.RED, stringResource(R.string.unreadable_meal)) {
            Text(stringResource(R.string.unreadable_meal_help))
        }
    }
    if (messages.isIncomplete) Incomplete()
    Questions(state, shown, messages, onDogs)
    Changes(state, shown, actions, onDogs)
    messages.appetite?.let { key(it) { EatsLess(shown, it, actions) } }
    if (messages.hasTurnedOne) TurnedOne(dog) { actions.openAdultForm(dog.id) }
}

@Composable
internal fun NotSaved() =
    Message(MessageKind.RED, stringResource(R.string.not_saved_title)) { Text(stringResource(R.string.not_saved)) }

@Composable
internal fun Incomplete() =
    Message(MessageKind.RED, stringResource(R.string.dog_incomplete_title)) {
        Text(stringResource(R.string.dog_incomplete))
    }

/** Scrolled to the end, everything would move down when something under the meals goes away. This leaves room instead. */
internal fun Modifier.staysWhenShorter(scroll: ScrollState) =
    layout { measurable, constraints ->
        val content = measurable.measure(constraints)
        layout(content.width, maxOf(content.height, scroll.value + constraints.minHeight)) {
            content.placeRelative(0, 0)
        }
    }
