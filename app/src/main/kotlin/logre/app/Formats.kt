package logre.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import logre.domain.AdultWeight
import logre.domain.ageInWeeks
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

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
