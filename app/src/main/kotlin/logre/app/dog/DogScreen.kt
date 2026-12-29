package logre.app.dog

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.start.LostAccess
import logre.app.today.Problem
import logre.app.ui.SyncLines
import logre.app.ui.WeightDialog
import logre.app.ui.age
import logre.app.ui.day
import logre.app.ui.decimalSeparator
import logre.app.ui.kilos
import logre.app.ui.rememberSaved
import logre.domain.dog.AdultWeight
import logre.domain.dog.AdultWeightQuestion
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.Growth
import logre.domain.dog.LifeStage
import logre.domain.dog.ReviewedWeight
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightOutcome
import logre.domain.dog.adultWeightSavedAt
import logre.domain.dog.growthAt
import logre.domain.dog.kilosText
import logre.domain.dog.outcomeOf
import logre.domain.dog.question
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun DogScreen(
    onBack: () -> Unit,
    onFood: (String) -> Unit,
    onJoin: () -> Unit,
    viewModel: DogViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val kept by viewModel.kept.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val open = form
    if (open == null || state is DogState.AccessLost) {
        BackHandler(onBack = onBack)
        DogContent(state, refused, notice, kept, viewModel, onFood, onJoin, onBack)
    } else {
        val ready = state as? DogState.Ready
        val now = ready?.shown?.takeIf { it.dog.id == open.before?.dog?.id }
        val today = ready?.today ?: open.today
        key(open.id) {
            DogFormScreen(open, now, today, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitleBar(
    title: String,
    onBack: () -> Unit,
) = TopAppBar(
    title = { Text(title) },
    navigationIcon = {
        IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
    },
)

@Composable
fun DogContent(
    state: DogState,
    refused: Boolean,
    notice: DogNotice?,
    kept: KeptWeight?,
    actions: DogActions,
    onFood: (String) -> Unit,
    onJoin: () -> Unit,
    onBack: () -> Unit,
) {
    val shown = (state as? DogState.Ready)?.shown
    Scaffold(topBar = { TitleBar(shown?.dog?.name ?: stringResource(R.string.dogs), onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (refused) Text(stringResource(R.string.dog_not_saved), color = MaterialTheme.colorScheme.error)
            when (state) {
                DogState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                DogState.CannotStart -> Problem(stringResource(R.string.cannot_start), actions::tryAgain)
                DogState.AccessLost -> LostAccess(actions::tryAgain, onJoin)
                DogState.NoStorage -> Problem(stringResource(R.string.no_storage), actions::tryAgain)
                is DogState.Ready -> {
                    Trust(state)
                    when {
                        state.dogs.isEmpty() -> {
                            Text(stringResource(if (state.current) R.string.no_dogs else R.string.no_dogs_here))
                            Button(onClick = actions::startAdding) { Text(stringResource(R.string.add_dog)) }
                        }
                        shown == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                        else -> key(shown.dog.id) { ShownDog(state, shown, notice, kept, actions, onFood) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DogChips(
    dogs: List<Dog>,
    shownId: String,
    onSelect: (String) -> Unit,
) {
    if (dogs.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (dog in dogs) FilterChip(dog.id == shownId, { onSelect(dog.id) }, { Text(dog.name) })
        }
    }
}

@Composable
private fun Trust(state: DogState.Ready) {
    if (state.incomplete) Text(stringResource(R.string.dog_incomplete), color = MaterialTheme.colorScheme.error)
    SyncLines(state.sent, state.current)
}

@Composable
private fun ShownDog(
    state: DogState.Ready,
    record: DogRecord,
    notice: DogNotice?,
    kept: KeptWeight?,
    actions: DogActions,
    onFood: (String) -> Unit,
) {
    DogChips(state.dogs, record.dog.id, actions::select)
    val dogId = record.dog.id
    val review = record.review
    val adultWeight = record.adultWeight
    val missing = state.missingSettings
    if (review == null || adultWeight == null) {
        val text =
            when (missing) {
                MissingSettings.NOT_ON_THIS_PHONE -> R.string.dog_not_here
                MissingSettings.NOT_STORED -> R.string.settings_missing
                MissingSettings.UNREADABLE, null -> null
            }
        if (text != null) Text(stringResource(text), color = MaterialTheme.colorScheme.error)
    } else {
        notice?.takeIf { it.dogId == record.dog.id }?.let { NoticeCard(it, actions) }
        kept
            ?.takeIf { it.dogId == record.dog.id }
            ?.takeIf { it.weight.id == review.inUse?.id && it.weight.grams == review.inUse?.grams }
            ?.let { KeptCard(it, actions) }
        review.question?.let { WeightQuestionCard(dogId, it, review.inUse, actions) }
        if (state.adultWeightQuestions.isNotEmpty()) {
            AdultWeightCard(state.adultWeightQuestions, record, adultWeight, actions)
        }
        GrowthCard(record, adultWeight, review.inUse)
        LogWeight(record, state.today, actions)
    }
    if (review != null) {
        Text(stringResource(R.string.food_and_meals_help))
        Button(onClick = { onFood(dogId) }) { Text(stringResource(R.string.food_and_meals)) }
    }
    if (review != null) Weights(record, state.today, actions)
    if (missing == null || missing == MissingSettings.NOT_STORED) {
        OutlinedButton(onClick = { actions.startEditing(dogId, reviewsAdultWeight = false) }) {
            Text(stringResource(R.string.edit_dog, record.dog.name))
        }
    }
    OutlinedButton(onClick = actions::startAdding) { Text(stringResource(R.string.add_another_dog)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Question(
    yes: String,
    no: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(onClick = onYes) { Text(yes) }
            OutlinedButton(onClick = onNo) { Text(no) }
        }
    }
}

@Composable
private fun WeightQuestionCard(
    dogId: String,
    asked: ReviewedWeight,
    inUse: Weight?,
    actions: DogActions,
) = Question(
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
    yes = stringResource(R.string.still_right),
    no = stringResource(R.string.change),
    onYes = { actions.keepAdultWeight(record.dog.id) },
    onNo = { actions.startEditing(record.dog.id, reviewsAdultWeight = true) },
) {
    Text(stringResource(R.string.adult_weight_question), style = MaterialTheme.typography.titleMedium)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeCard(
    notice: DogNotice,
    actions: DogActions,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
        val before = notice.usedBefore
        val after = notice.usedAfter
        val undo = notice.undo
        if (undo != null) {
            val done =
                when {
                    !undo.deleted -> R.string.weight_deleted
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
        FlowRow {
            if (undo != null) {
                TextButton(
                    onClick = { actions.setDeleted(notice.dogId, undo, undo.deleted) },
                ) { Text(stringResource(R.string.undo)) }
            }
            TextButton(onClick = actions::closeNotice) { Text(stringResource(R.string.close)) }
        }
    }
}

@Composable
private fun GrowthCard(
    record: DogRecord,
    adultWeight: AdultWeight,
    inUse: Weight?,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val stage = record.lifeStage
        if (stage == LifeStage.Puppy) {
            Text(stringResource(R.string.growth), style = MaterialTheme.typography.titleMedium)
        }
        val summary =
            if (inUse == null) {
                stringResource(R.string.no_weight_used)
            } else {
                val age = age(record.dog.birthDate, inUse.day(record.householdZone))
                stringResource(R.string.weight_at_age, kilos(inUse.grams), age)
            }
        Text(summary, style = MaterialTheme.typography.headlineSmall)
        if (stage is LifeStage.Adult) {
            Text(stringResource(R.string.adult_target, kilos(stage.targetGrams)))
        } else {
            val growth = inUse?.let { record.growthAt(it) }
            val comparison = growth?.let { comparison(it) }
            if (comparison != null) Text(comparison)
            if (inUse != null && growth == null) Text(stringResource(R.string.growth_too_young))
            val (points, tooOld) =
                record.review
                    ?.weights
                    .orEmpty()
                    .filter { it.outcome == WeightOutcome.ACCEPTED }
                    .mapNotNull { record.growthAt(it.weight) }
                    .map { ChartPoint(it.ageWeeks, it.weight.grams) }
                    .partition { it.ageWeeks <= CHART_WEEKS.last }
            GrowthChart(
                adultWeight = adultWeight,
                points = points,
                description = listOfNotNull(summary, comparison).joinToString(". "),
            )
            Text(stringResource(R.string.growth_chart_weeks), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(R.string.growth_chart_help), style = MaterialTheme.typography.bodySmall)
            if (tooOld.isNotEmpty()) {
                Text(stringResource(R.string.growth_chart_ends), style = MaterialTheme.typography.bodySmall)
            }
        }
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

@Composable
private fun LogWeight(
    record: DogRecord,
    today: LocalDate,
    actions: DogActions,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Button(onClick = { isOpen = true }) { Text(stringResource(R.string.log_weight)) }
    if (isOpen) {
        WeightDialog(
            title = stringResource(R.string.log_weight_for, record.dog.name),
            initial = WeightDraft("", today),
            birthDate = record.dog.birthDate,
            today = today,
            onSave = { actions.log(record.dog.id, it) },
            onClose = { isOpen = false },
        )
    }
}

@Composable
private fun Weights(
    record: DogRecord,
    today: LocalDate,
    actions: DogActions,
) {
    val review = record.review ?: return
    val deleted = record.weights.filter { it.deleted }
    var showsDeleted by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var correctedId by rememberSaveable { mutableStateOf<String?>(null) }
    Column {
        Text(stringResource(R.string.weights), style = MaterialTheme.typography.titleMedium)
        for (reviewed in review.weights.asReversed()) {
            val isInUse = reviewed.weight.id == review.inUse?.id
            WeightRow(reviewed.weight, status(reviewed.outcome, isInUse), record.householdZone) {
                openId = reviewed.weight.id
            }
        }
        if (deleted.isNotEmpty()) {
            TextButton(onClick = { showsDeleted = !showsDeleted }) {
                Text(stringResource(if (showsDeleted) R.string.hide_deleted else R.string.show_deleted))
            }
        }
        if (showsDeleted) {
            for (weight in deleted.sortedByDescending { it.measuredAt }) {
                WeightRow(weight, R.string.weight_is_deleted, record.householdZone) { openId = weight.id }
            }
        }
    }
    record.weights.find { it.id == openId }?.let { weight ->
        WeightActions(
            dogId = record.dog.id,
            weight = weight,
            outcome = review.outcomeOf(weight.id),
            zone = record.householdZone,
            actions = actions,
            onCorrect = { correctedId = weight.id },
            onClose = { openId = null },
        )
    }
    record.weights.find { it.id == correctedId }?.let {
        key(it.id) { CorrectWeight(it, record, today, actions) { correctedId = null } }
    }
}

@Composable
private fun CorrectWeight(
    weight: Weight,
    record: DogRecord,
    today: LocalDate,
    actions: DogActions,
    onClose: () -> Unit,
) {
    val shown by rememberSaved { weight }
    WeightDialog(
        title = stringResource(R.string.correct_weight, record.dog.name),
        initial = WeightDraft(kilosText(shown.grams, decimalSeparator), shown.day(record.householdZone)),
        birthDate = record.dog.birthDate,
        today = today,
        onSave = { actions.correct(record.dog.id, shown, it) },
        onClose = onClose,
    )
}

private fun Weight.day(zone: ZoneId) = measuredAt.atZone(zone).toLocalDate()

@StringRes
private fun status(
    outcome: WeightOutcome,
    isInUse: Boolean,
): Int? =
    when (outcome) {
        WeightOutcome.ACCEPTED -> if (isInUse) R.string.weight_in_use else null
        WeightOutcome.REFUSED -> R.string.weight_refused
        WeightOutcome.HELD_ENTERED_LATE -> R.string.weight_late
        WeightOutcome.HELD_SLIGHTLY_LOWER -> R.string.weight_slightly_lower
        WeightOutcome.HELD_LOWER -> R.string.weight_lower
        WeightOutcome.HELD_UNUSUAL_GAIN -> R.string.weight_gain
        WeightOutcome.HELD_UNEXPECTED_FIRST -> R.string.weight_unexpected
    }

@Composable
private fun WeightRow(
    weight: Weight,
    @StringRes status: Int?,
    zone: ZoneId,
    onOpen: () -> Unit,
) = Column(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
    Column(Modifier.padding(vertical = 12.dp)) {
        Text(stringResource(R.string.label_and_value, day(weight.day(zone)), kilos(weight.grams)))
        if (status != null) Text(stringResource(status), style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
}

@Composable
private fun WeightActions(
    dogId: String,
    weight: Weight,
    outcome: WeightOutcome?,
    zone: ZoneId,
    actions: DogActions,
    onCorrect: () -> Unit,
    onClose: () -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.label_and_value, day(weight.day(zone)), kilos(weight.grams))) },
    text = {
        @Composable
        fun action(
            @StringRes text: Int,
            onClick: () -> Unit,
        ) = TextButton(
            onClick = {
                onClose()
                onClick()
            },
        ) { Text(stringResource(text)) }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (weight.deleted) {
                action(R.string.restore) { actions.setDeleted(dogId, weight, deleted = false) }
            } else {
                if (outcome != WeightOutcome.ACCEPTED) {
                    action(R.string.use_weight) { actions.decide(dogId, weight, use = true) }
                }
                if (outcome != WeightOutcome.REFUSED) {
                    action(R.string.do_not_use_weight) { actions.decide(dogId, weight, use = false) }
                }
                action(R.string.correct, onCorrect)
                action(R.string.delete) { actions.setDeleted(dogId, weight, deleted = true) }
            }
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
)
