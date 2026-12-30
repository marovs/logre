package logre.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.dog.Dog
import logre.domain.meal.NeedsAnswer

/**
 * Marks the other dogs that [needsAnswer], by dog ID, because the page itself tells about the one that is shown. It is
 * always as high as with all of them marked, so that a mark moves nothing under it. Null on a page without marks.
 */
@Composable
internal fun DogChips(
    dogs: List<Dog>,
    shownId: String,
    onSelect: (String) -> Unit,
    needsAnswer: Map<String, Set<NeedsAnswer>>? = null,
) {
    if (dogs.size < 2) return

    @Composable
    fun row(chip: @Composable (Dog) -> Unit) = ChipRow { for (dog in dogs) chip(dog) }

    @Composable
    fun marked(asked: (Dog) -> Set<NeedsAnswer>) =
        row { dog ->
            val isShown = dog.id == shownId
            DogChip(dog, isShown, if (isShown) emptySet() else asked(dog)) { onSelect(dog.id) }
        }
    if (needsAnswer == null) {
        row { Chip(it.name, it.id == shownId, { onSelect(it.id) }) }
    } else {
        KeepsHeight(alternatives = { marked { NeedsAnswer.entries.toSet() } }) {
            marked { needsAnswer[it.id].orEmpty() }
        }
    }
}

@Composable
private fun DogChip(
    dog: Dog,
    isShown: Boolean,
    needsAnswer: Set<NeedsAnswer>,
    onSelect: () -> Unit,
) {
    if (needsAnswer.isEmpty()) return Chip(dog.name, isShown, onSelect, Modifier.ignoresTapsForOthers())
    val about = needsAnswer.sorted().map { stringResource(it.text()) }.joinToString(" ")
    Chip(
        stringResource(R.string.dog_needs_answer, dog.name),
        isShown,
        onSelect,
        Modifier.ignoresTapsForOthers(),
        asks = stringResource(R.string.label_and_value, dog.name, about),
    )
}

private fun NeedsAnswer.text() =
    when (this) {
        NeedsAnswer.FED_TWICE -> R.string.asks_fed_twice
        NeedsAnswer.WEIGHT -> R.string.weight_needs_answer
    }
