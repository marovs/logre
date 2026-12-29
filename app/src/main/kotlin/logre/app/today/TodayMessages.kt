package logre.app.today

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.ui.NotCalculated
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
    val asksAboutWeight = shown.record.review?.question != null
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
                reasons.isNotEmpty(),
                asksAboutWeight && NotCalculatedReason.WEIGHT_NEEDS_DECISION !in reasons,
                shown.asksAboutAdultWeight,
                appetite != null,
                hasTurnedOne,
            ).count { it }

    val isUrgent = asksAboutFeeding || isRefused || isIncomplete || reasons.isNotEmpty() || asksAboutWeight

    /** Those that stand under the meals. */
    val isEmpty = count == 0 && shown.unanswered.isEmpty()
}

/** Always as high as the longest text it can hold, so that it moves nothing when it comes, changes or goes. */
@Composable
internal fun MessageSign(
    messages: Messages,
    onSee: () -> Unit,
) = Box(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
    val fedTwice = stringResource(R.string.asks_fed_twice)
    val notSaved = stringResource(R.string.not_saved_title)
    val noAmounts = stringResource(R.string.no_amounts)
    val hidden = Modifier.alpha(0f).clearAndSetSemantics {}
    for (text in listOf(fedTwice, notSaved, noAmounts)) SignText(withMore(text, 88), hidden)
    SignText(pluralStringResource(R.plurals.messages_count, 88, 88), hidden)
    val count = messages.count
    if (count > 0 || messages.asksAboutFeeding) {
        val colors = MaterialTheme.colorScheme
        Surface(
            onClick = onSee,
            modifier = Modifier.matchParentSize(),
            color = if (messages.isUrgent) colors.errorContainer else colors.secondaryContainer,
        ) {
            SignText(
                when {
                    messages.asksAboutFeeding -> withMore(fedTwice, count)
                    messages.isRefused -> withMore(notSaved, count - 1)
                    messages.reasons.isNotEmpty() -> withMore(noAmounts, count - 1)
                    else -> pluralStringResource(R.plurals.messages_count, count, count)
                },
            )
        }
    }
}

@Composable
private fun withMore(
    text: String,
    others: Int,
) = if (others > 0) stringResource(R.string.and_more, text, others) else text

@Composable
private fun SignText(
    text: String,
    modifier: Modifier = Modifier,
) = Row(
    modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(
        stringResource(R.string.see),
        Modifier.padding(start = 16.dp),
        style = MaterialTheme.typography.labelLarge,
    )
}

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
    val error = MaterialTheme.colorScheme.error
    Text(
        stringResource(R.string.messages),
        modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    MealsByDay(state, shown, shown.unanswered, actions)
    if (messages.isRefused) Text(stringResource(R.string.not_saved), color = error)
    if (messages.isIncomplete) Text(stringResource(R.string.dog_incomplete), color = error)
    if (messages.reasons.isNotEmpty()) NotCalculated(messages.reasons, state.current)
    Questions(shown, messages.reasons, onDogs)
    Changes(state, shown, actions, onDogs)
    messages.appetite?.let { key(it) { EatsLess(shown, it, actions) } }
    if (messages.hasTurnedOne) TurnedOne(dog) { actions.openAdultForm(dog.id) }
}

/** Scrolled to the end, everything would move down when something under the meals goes away. This leaves room instead. */
internal fun Modifier.staysWhenShorter(scroll: ScrollState) =
    layout { measurable, constraints ->
        val content = measurable.measure(constraints)
        layout(content.width, maxOf(content.height, scroll.value + constraints.minHeight)) {
            content.placeRelative(0, 0)
        }
    }
