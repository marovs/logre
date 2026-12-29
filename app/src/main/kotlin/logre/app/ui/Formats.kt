package logre.app.ui

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.MealName
import logre.domain.dog.UsualMeal
import logre.domain.dog.ageInWeeks
import logre.domain.food.ServedFood
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

internal val decimalSeparator: Char get() = DecimalFormatSymbols.getInstance().decimalSeparator

private fun number(grams: Int): String =
    NumberFormat
        .getInstance()
        .apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 3
        }.format(grams.toBigDecimal().movePointLeft(3))

@Composable
internal fun kilos(grams: Int): String = stringResource(R.string.kilos, number(grams))

@Composable
internal fun kilos(range: IntRange): String =
    if (range.first == range.last) {
        kilos(range.first)
    } else {
        stringResource(R.string.range, number(range.first), kilos(range.last))
    }

@Composable
internal fun kilos(range: AdultWeight): String = kilos(range.lowGrams..range.highGrams)

internal fun day(date: LocalDate): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(date)

/** Without the year, for days that have just been. */
internal fun shortDay(date: LocalDate): String =
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "dMMM")).format(date)

internal fun time(time: LocalTime): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(time)

@Composable
internal fun kcal(kcal: Double): String = stringResource(R.string.kcal, kcal.roundToInt())

@Composable
internal fun grams(food: ServedFood): String = stringResource(R.string.grams_of, food.grams, food.name)

@Composable
internal fun mealName(name: MealName?): String =
    when (name) {
        null -> stringResource(R.string.meal)
        is MealName.Own -> name.text
        is MealName.Usual -> stringResource(name.meal.label())
    }

@StringRes
internal fun UsualMeal.label(): Int =
    when (this) {
        UsualMeal.BREAKFAST -> R.string.breakfast
        UsualMeal.LUNCH -> R.string.lunch
        UsualMeal.DINNER -> R.string.dinner
        UsualMeal.SUPPER -> R.string.supper
    }

@StringRes
internal fun Activity.label(): Int =
    when (this) {
        Activity.LOW -> R.string.activity_low
        Activity.MODERATE -> R.string.activity_moderate
        Activity.HIGH_IMPACT -> R.string.activity_high_impact
    }

@Composable
internal fun age(
    birthDate: LocalDate,
    date: LocalDate,
): String {
    val years = ChronoUnit.YEARS.between(birthDate, date).toInt()
    if (years > 0) return pluralStringResource(R.plurals.years, years, years)
    val weeks = ageInWeeks(birthDate, date).toInt()
    return pluralStringResource(R.plurals.weeks, weeks, weeks)
}

internal enum class PartEaten(
    val percent: Int?,
    @param:StringRes val text: Int,
) {
    ALL(null, R.string.ate_all),
    MOST(90, R.string.ate_most),
    THREE_QUARTERS(75, R.string.ate_three_quarters),
    HALF(50, R.string.ate_half),
    QUARTER(25, R.string.ate_quarter),
    NOTHING(0, R.string.ate_nothing),
}

/** Null means all of it. */
@Composable
internal fun eaten(percent: Int?): String {
    val part = PartEaten.entries.find { it.percent == percent }
    val howMuch = if (part == null) stringResource(R.string.ate_percent, percent ?: 0) else stringResource(part.text)
    return stringResource(R.string.eaten, howMuch)
}
