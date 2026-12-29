package logre.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.dog.WeightOutcome
import logre.domain.dog.WeightQuestion

/**
 * Two answers that look equally strong. [asked] is everything the person is shown before they answer. When it changes,
 * this is another question, which neither a tap that has begun nor one that comes at once can answer.
 */
@Composable
internal fun QuestionMessage(
    kind: MessageKind,
    title: String,
    asked: Any,
    yes: Pair<String, () -> Unit>,
    no: Pair<String, () -> Unit>,
    more: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = key(asked) {
    val isOnColour = kind == MessageKind.YELLOW
    Message(kind, title, Modifier.ignoresTapsForOthers()) {
        content()
        ButtonRow {
            for ((text, onClick) in listOf(yes, no)) LogreButton(text, onClick, isOnColour = isOnColour)
        }
        more?.invoke()
    }
}

/** [help] is what else to know before answering. */
@Composable
internal fun WeightQuestionMessage(
    question: WeightQuestion,
    onAnswer: (use: Boolean) -> Unit,
    help: String? = null,
    more: (@Composable () -> Unit)? = null,
) = QuestionMessage(
    MessageKind.RED,
    stringResource(R.string.weight_needs_answer),
    asked = question,
    yes = stringResource(R.string.yes_use_it) to { onAnswer(true) },
    no = stringResource(R.string.no_it_is_wrong) to { onAnswer(false) },
    more = more,
) {
    val grams = kilos(question.grams)
    val inUse = question.inUseGrams?.let { kilos(it) }
    Text(
        when {
            inUse == null -> stringResource(R.string.question_first, grams)
            question.outcome == WeightOutcome.HELD_LOWER -> stringResource(R.string.question_lower, grams, inUse)
            else -> stringResource(R.string.question_gain, grams, inUse)
        },
    )
    if (help != null) Text(help)
}
