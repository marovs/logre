package logre.app.dog

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.ui.ButtonRow
import logre.app.ui.CardTextButton
import logre.app.ui.ContactLine
import logre.app.ui.DogChips
import logre.app.ui.Failed
import logre.app.ui.FormProblem
import logre.app.ui.ListRow
import logre.app.ui.LoadingPage
import logre.app.ui.LogreButton
import logre.app.ui.LogreCard
import logre.app.ui.LostAccess
import logre.app.ui.Message
import logre.app.ui.MessageKind
import logre.app.ui.NoDogYet
import logre.app.ui.Page
import logre.app.ui.PageScroll
import logre.app.ui.RowCard
import logre.app.ui.Small
import logre.app.ui.age
import logre.app.ui.day
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.kilos
import logre.app.ui.rememberPageScroll
import logre.domain.contact.Contact
import logre.domain.dog.AdultWeight
import logre.domain.dog.AdultWeightQuestion
import logre.domain.dog.DogRecord
import logre.domain.dog.Growth
import logre.domain.dog.LifeStage
import logre.domain.dog.ReviewedWeight
import logre.domain.dog.Weight
import logre.domain.dog.WeightOutcome
import logre.domain.dog.adultWeightSavedAt
import logre.domain.dog.growthAt
import logre.domain.dog.question

@Composable
fun DogScreen(
    onWeight: () -> Unit,
    onFood: (String) -> Unit,
    onJoin: () -> Unit,
    viewModel: DogViewModel,
) = WithForm(viewModel) { state, refused, news ->
    DogContent(state, refused, news, viewModel, onWeight, onFood, onJoin)
}

@Composable
fun WeightScreen(
    onBack: () -> Unit,
    onJoin: () -> Unit,
    viewModel: DogViewModel,
) = WithForm(viewModel) { state, refused, news -> WeightContent(state, refused, news, viewModel, onBack, onJoin) }

/** What has just happened to a weight. */
class DogNews(
    val notice: DogNotice? = null,
    val kept: KeptWeight? = null,
)

/** The form for the dog lies on top of the page that it was opened from. */
@Composable
private fun WithForm(
    viewModel: DogViewModel,
    page: @Composable (DogState, refused: Boolean, DogNews) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val kept by viewModel.kept.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val open = form
    if (open == null || state is DogState.AccessLost) {
        page(state, refused, DogNews(notice, kept))
    } else {
        val ready = state as? DogState.Ready
        val now = ready?.expected?.takeIf { it.dog.id == open.before?.dog?.id }
        val today = ready?.today ?: open.today
        val canSave = if (open.before == null) ready != null else now != null
        key(open.id) {
            DogFormScreen(open, now, today, canSave, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        }
    }
}

@Composable
fun DogContent(
    state: DogState,
    refused: Boolean,
    news: DogNews,
    actions: DogActions,
    onWeight: () -> Unit,
    onFood: (String) -> Unit,
    onJoin: () -> Unit,
) {
    val shown = (state as? DogState.Ready)?.shown
    Page(
        shown?.dog?.name ?: stringResource(R.string.dogs),
        scroll = rememberDogScroll(state, refused, news),
        line = { Line(state) },
    ) {
        Known(state, refused, actions, onJoin) { ready, record ->
            DogChips(ready.dogs, record.dog.id, actions::select)
            WeightNews(ready, record, news, actions)
            if (record.review != null && record.adultWeight != null) {
                LogWeight(record, ready.expected ?: record, ready.today, actions)
            }
            Rows(ready, record, actions, onWeight, onFood)
            AddAnother(actions)
        }
    }
}

/** What there is to weigh, and how the dog grows. Questions about a weight stand here too, because it is changed here. */
@Composable
fun WeightContent(
    state: DogState,
    refused: Boolean,
    news: DogNews,
    actions: DogActions,
    onBack: () -> Unit,
    onJoin: () -> Unit,
) {
    val shown = (state as? DogState.Ready)?.shown
    Page(
        stringResource(R.string.weight_and_growth),
        onBack = onBack,
        subtitle = shown?.dog?.name,
        scroll = rememberDogScroll(state, refused, news),
        line = { Line(state) },
    ) {
        Known(state, refused, actions, onJoin) { ready, record ->
            WeightNews(ready, record, news, actions)
            val review = record.review
            val adultWeight = record.adultWeight
            if (review != null && adultWeight != null) GrowthCard(record, adultWeight, review.inUse)
            if (review != null) Weights(ready, record, actions)
        }
    }
}

@Composable
private fun rememberDogScroll(
    state: DogState,
    refused: Boolean,
    news: DogNews,
): PageScroll {
    val ready = state as? DogState.Ready
    val asks =
        ready?.shown?.review?.question != null || news.kept != null || !ready?.adultWeightQuestions.isNullOrEmpty()
    val isUnsure = ready?.incomplete == true || ready?.contact is Contact.NotUpToDate
    return rememberPageScroll(warns = refused || isUnsure || ready?.missingSettings != null || asks)
}

@Composable
private fun Line(state: DogState) {
    if (state is DogState.Ready) ContactLine(state.contact, state.sent, state.today, state.session.timeZone)
}

/** What to say while there is no dog to show, and how sure the phone is when there is one. */
@Composable
private fun ColumnScope.Known(
    state: DogState,
    refused: Boolean,
    actions: DogActions,
    onJoin: () -> Unit,
    page: @Composable ColumnScope.(DogState.Ready, DogRecord) -> Unit,
) {
    if (refused) FormProblem(stringResource(R.string.dog_not_saved))
    when (state) {
        DogState.Loading -> LoadingPage()
        DogState.CannotStart ->
            Failed(
                stringResource(R.string.cannot_start),
                stringResource(R.string.cannot_start_help),
                actions::tryAgain,
            )
        DogState.AccessLost -> LostAccess(actions::tryAgain, onJoin)
        DogState.NoStorage ->
            Failed(
                stringResource(R.string.no_storage),
                stringResource(R.string.no_storage_help),
                actions::tryAgain,
            )
        is DogState.Ready -> {
            if (state.incomplete) FormProblem(stringResource(R.string.dog_incomplete))
            for (dog in state.coming) Small(stringResource(R.string.being_saved, dog.name))
            val shown = state.shown
            when {
                state.dogs.isEmpty() && state.coming.isNotEmpty() -> AddAnother(actions)
                state.dogs.isEmpty() && state.current ->
                    NoDogYet(hasLogresDog = state.sent && !state.incomplete && !refused, actions::startAdding)
                state.dogs.isEmpty() -> {
                    Text(stringResource(R.string.no_dogs_here))
                    LogreButton(stringResource(R.string.add_dog), actions::startAdding)
                }
                shown == null -> LoadingPage()
                else -> key(shown.dog.id) { page(state, shown) }
            }
        }
    }
}

/** What must be answered or known before the weights can be trusted. */
@Composable
private fun WeightNews(
    state: DogState.Ready,
    record: DogRecord,
    news: DogNews,
    actions: DogActions,
) {
    val dogId = record.dog.id
    val review = record.review
    val adultWeight = record.adultWeight
    if (review == null || adultWeight == null) {
        val text =
            when (state.missingSettings) {
                MissingSettings.NOT_ON_THIS_PHONE -> R.string.dog_not_here
                MissingSettings.NOT_STORED -> R.string.settings_missing
                MissingSettings.UNREADABLE, null -> null
            }
        if (text != null) FormProblem(stringResource(text))
        return
    }
    news.notice?.takeIf { it.dogId == dogId }?.let { NoticeCard(it, actions) }
    news.kept
        ?.takeIf { it.dogId == dogId }
        ?.takeIf { it.weight.id == review.inUse?.id && it.weight.grams == review.inUse?.grams }
        ?.let { KeptCard(it, actions) }
    review.question?.let { WeightQuestionCard(dogId, it, review.inUse, actions) }
    if (state.adultWeightQuestions.isNotEmpty()) {
        AdultWeightCard(state.adultWeightQuestions, record, adultWeight, actions)
    }
}

@Composable
private fun Rows(
    state: DogState.Ready,
    record: DogRecord,
    actions: DogActions,
    onWeight: () -> Unit,
    onFood: (String) -> Unit,
) {
    val dog = record.dog
    val review = record.review
    val missing = state.missingSettings
    val rows =
        buildList<@Composable () -> Unit> {
            if (review != null) {
                add {
                    val growth = growthNow(record, review.inUse).takeIf { record.adultWeight != null }
                    val text = listOfNotNull(weightNow(record, review.inUse), growth).joinToString(". ")
                    ListRow(stringResource(R.string.weight_and_growth), text = text, onClick = onWeight)
                }
                add {
                    val text = stringResource(R.string.food_and_meals_help)
                    ListRow(stringResource(R.string.food_and_meals), text = text) { onFood(dog.id) }
                }
            }
            if (missing == null || missing == MissingSettings.NOT_STORED) {
                add {
                    val text = stringResource(R.string.born_on, day(dog.birthDate))
                    ListRow(stringResource(R.string.about_dog, dog.name), text = text) {
                        actions.startEditing(dog.id, reviewsAdultWeight = false)
                    }
                }
            }
        }
    if (rows.isNotEmpty()) RowCard(*rows.toTypedArray())
}

@Composable
private fun AddAnother(actions: DogActions) =
    LogreButton(stringResource(R.string.add_another_dog), actions::startAdding)

/** [asked] is what the answer is about, so that a tap meant for something else doesn't answer it. */
@Composable
private fun Question(
    kind: MessageKind,
    title: String,
    asked: Any,
    yes: String,
    no: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = Message(kind, title, Modifier.ignoresTapsForOthers(asked)) {
    content()
    ButtonRow {
        LogreButton(yes, onYes)
        LogreButton(no, onNo)
    }
}

@Composable
private fun WeightQuestionCard(
    dogId: String,
    asked: ReviewedWeight,
    inUse: Weight?,
    actions: DogActions,
) = Question(
    MessageKind.RED,
    stringResource(R.string.weight_needs_answer),
    asked.weight,
    yes = stringResource(R.string.yes_use_it),
    no = stringResource(R.string.no_it_is_wrong),
    onYes = { actions.decide(dogId, asked.weight, use = true) },
    onNo = { actions.decide(dogId, asked.weight, use = false) },
) {
    val grams = kilos(asked.weight.grams)
    Text(
        when {
            inUse == null -> stringResource(R.string.question_first, grams)
            asked.outcome == WeightOutcome.HELD_LOWER ->
                stringResource(R.string.question_lower, grams, kilos(inUse.grams))
            else -> stringResource(R.string.question_gain, grams, kilos(inUse.grams))
        },
    )
}

@Composable
private fun KeptCard(
    kept: KeptWeight,
    actions: DogActions,
) = Question(
    MessageKind.RED,
    stringResource(R.string.weight_needs_answer),
    kept.weight,
    yes = stringResource(R.string.yes_it_is_right),
    no = stringResource(R.string.no_it_is_wrong),
    onYes = actions::closeKept,
    onNo = { actions.decide(kept.dogId, kept.weight, use = false) },
) {
    val text = if (kept.outcome == WeightOutcome.HELD_UNUSUAL_GAIN) R.string.kept_gain else R.string.kept_other
    Text(stringResource(text, kilos(kept.weight.grams)))
}

@Composable
private fun AdultWeightCard(
    questions: Set<AdultWeightQuestion>,
    record: DogRecord,
    adultWeight: AdultWeight,
    actions: DogActions,
) = Question(
    MessageKind.NEWS,
    stringResource(R.string.adult_weight_question),
    adultWeight,
    yes = stringResource(R.string.still_right),
    no = stringResource(R.string.change),
    onYes = { actions.keepAdultWeight(record.dog.id) },
    onNo = { actions.startEditing(record.dog.id, reviewsAdultWeight = true) },
) {
    val savedOn = record.adultWeightSavedAt?.atZone(record.householdZone)?.toLocalDate()
    if (savedOn != null) Text(stringResource(R.string.adult_weight_now, kilos(adultWeight), day(savedOn)))
    for (question in questions) {
        Text(
            stringResource(
                when (question) {
                    AdultWeightQuestion.A_MONTH_HAS_PASSED -> R.string.adult_weight_month
                    AdultWeightQuestion.OUTSIDE_THE_GROWTH_AREA -> R.string.adult_weight_outside
                    AdultWeightQuestion.NEAR_THE_ADULT_WEIGHT -> R.string.adult_weight_near
                },
            ),
        )
    }
}

@Composable
private fun NoticeCard(
    notice: DogNotice,
    actions: DogActions,
) = LogreCard {
    val before = notice.usedBefore
    val after = notice.usedAfter
    val saved = notice.saved
    if (saved != null) {
        val done =
            when {
                saved.deleted -> R.string.weight_deleted
                before?.id == after?.id && before?.grams == after?.grams -> R.string.weight_logged_not_used
                else -> null
            }
        if (done != null) Text(stringResource(done))
    }
    if (before?.id != after?.id || before?.grams != after?.grams) {
        Text(
            when {
                after == null -> stringResource(R.string.weight_used_none, kilos(checkNotNull(before).grams))
                before == null || before.grams == after.grams ->
                    stringResource(R.string.weight_used_first, kilos(after.grams))
                else -> stringResource(R.string.weight_used_changed, kilos(after.grams), kilos(before.grams))
            },
        )
    }
    CardTextButton(stringResource(R.string.close), actions::closeNotice)
}

@Composable
private fun weightNow(
    record: DogRecord,
    inUse: Weight?,
): String {
    if (inUse == null) return stringResource(R.string.no_weight_used)
    val age = age(record.dog.birthDate, inUse.day(record.householdZone))
    return stringResource(R.string.weight_at_age, kilos(inUse.grams), age)
}

/** Null while there is no weight to say it about. */
@Composable
private fun growthNow(
    record: DogRecord,
    inUse: Weight?,
): String? {
    val stage = record.lifeStage
    if (stage is LifeStage.Adult) return stringResource(R.string.adult_target, kilos(stage.targetGrams))
    if (inUse == null) return null
    return record.growthAt(inUse)?.let { comparison(it) } ?: stringResource(R.string.growth_too_young)
}

@Composable
private fun GrowthCard(
    record: DogRecord,
    adultWeight: AdultWeight,
    inUse: Weight?,
) = LogreCard {
    val now = weightNow(record, inUse)
    val growth = growthNow(record, inUse)
    Text(now, style = MaterialTheme.typography.titleLarge)
    if (growth != null) Text(growth)
    if (record.lifeStage !is LifeStage.Adult) {
        val (points, tooOld) =
            record.review
                ?.weights
                .orEmpty()
                .filter { it.outcome == WeightOutcome.ACCEPTED }
                .mapNotNull { record.growthAt(it.weight) }
                .map { ChartPoint(it.ageWeeks, it.weight.grams) }
                .partition { it.ageWeeks <= CHART_WEEKS.last }
        GrowthChart(adultWeight, points, description = listOfNotNull(now, growth).joinToString(". "))
        Small(stringResource(R.string.growth_chart_weeks))
        Small(stringResource(R.string.growth_chart_help))
        if (tooOld.isNotEmpty()) Small(stringResource(R.string.growth_chart_ends))
    }
}

@Composable
internal fun comparison(growth: Growth): String =
    stringResource(
        when (growth.position) {
            Growth.Position.BELOW -> R.string.growth_below
            Growth.Position.WITHIN -> R.string.growth_within
            Growth.Position.ABOVE -> R.string.growth_above
        },
        kilos(growth.expected),
    )
