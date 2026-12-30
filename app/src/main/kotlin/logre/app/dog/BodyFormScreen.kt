package logre.app.dog

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.CannotSaveYet
import logre.app.ui.DateField
import logre.app.ui.Described
import logre.app.ui.DescribedChoice
import logre.app.ui.Field
import logre.app.ui.Form
import logre.app.ui.SectionHeading
import logre.app.ui.rememberTyped
import logre.domain.dog.BODY_SCORES
import logre.domain.dog.BodyCheckDraft
import logre.domain.dog.BodyCheckField
import logre.domain.dog.DogRecord
import logre.domain.dog.problems
import java.time.LocalDate

/** [record] is null while the dog and its body checks are being read. */
@Composable
internal fun BodyFormScreen(
    form: BodyForm,
    record: DogRecord?,
    today: LocalDate,
    onSave: (BodyCheckDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { BodyCheckDraft(score = null, date = form.openedOn) }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = record?.let { draft.problems(it.dog.birthDate, today) }.orEmpty()

    @Composable
    fun problem(
        field: BodyCheckField,
        text: Int,
    ) = if (isChecked && field in problems) stringResource(text) else null

    val obstacle: @Composable ColumnScope.() -> Unit = { CannotSaveYet(onTryAgain) }
    Form(
        title =
            record?.let { stringResource(R.string.body_check_of, it.dog.name) } ?: stringResource(R.string.check_body),
        onClose = onClose,
        save = stringResource(R.string.save),
        onSave = {
            isChecked = true
            if (problems.isEmpty()) onSave(draft)
        },
        decidesSave = form.id,
        isChanged = typed::isChanged,
        obstacle = obstacle.takeIf { record == null },
    ) {
        SectionHeading(stringResource(R.string.feel_ribs_first))
        Text(stringResource(R.string.feel_ribs_first_help))
        DescribedChoice(
            label = stringResource(R.string.which_fits),
            options =
                BODY_SCORES.map { score ->
                    Described(score, stringResource(R.string.body_score, score), bodyScore(score))
                },
            chosen = draft.score,
            onChoose = { draft = draft.copy(score = it) },
            problem = problem(BodyCheckField.SCORE, R.string.which_fits_problem),
        )
        DateField(
            label = stringResource(R.string.checked_on),
            date = draft.date,
            today = today,
            onChange = { draft = draft.copy(date = it) },
            problem = problem(BodyCheckField.DATE, R.string.checked_on_problem),
        )
        Field(
            label = stringResource(R.string.note),
            value = draft.note,
            onChange = { draft = draft.copy(note = it) },
            problem = problem(BodyCheckField.NOTE, R.string.note_problem),
        )
    }
}

/** In our own words, from table VII-2 in FEDIAF's guidelines. */
@Composable
internal fun bodyScore(score: Int): String =
    stringResource(
        when (score) {
            1 -> R.string.body_1
            2 -> R.string.body_2
            3 -> R.string.body_3
            4 -> R.string.body_4
            5 -> R.string.body_5
            6 -> R.string.body_6
            7 -> R.string.body_7
            8 -> R.string.body_8
            else -> R.string.body_9
        },
    )
