package logre.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** As long as a time gets, also where the clock has twelve hours. */
internal val LONG_TIME: LocalTime = LocalTime.of(22, 48)

/** With larger text, a line more would push *Given* on the first meal off a small phone. */
private const val LARGEST_WITH_ALL = 1.5f

@Composable
private fun isTextLargest() = LocalDensity.current.fontScale > LARGEST_WITH_ALL

/** What a page that isn't up to date may be without. */
internal enum class Others(
    @param:StringRes val mayHave: Int,
    @param:StringRes val mayHaveSince: Int,
) {
    FED(R.string.others_may_have_fed, R.string.others_may_have_fed_since),
    CHANGED(R.string.others_may_have_changed, R.string.others_may_have_changed_since),
}

internal fun statusKind(
    contact: Contact,
    sent: Boolean,
) = when (contact) {
    is Contact.NotUpToDate -> StatusKind.NOT_UP_TO_DATE
    is Contact.Checking -> StatusKind.CHECKING
    Contact.UpToDate -> if (sent) StatusKind.UP_TO_DATE else StatusKind.NOT_SENT
}

/** The warning alone when there is room for no more. With the largest text, only today has the time. */
@Composable
internal fun contactText(
    contact: Contact,
    sent: Boolean,
    others: Others,
    today: LocalDate,
    zone: ZoneId,
): String = contactText(contact, sent, others) { onDay(it, today, zone, hasTime = !isTextLargest()) }

/** Everything that [contactText] can say, for its height. */
@Composable
internal fun allContactTexts(others: Others): List<Pair<StatusKind, String>> {
    val last = LastContact.At(Instant.EPOCH)
    val old = listOf(last, LastContact.Never, LastContact.Unknown)
    val contacts = old.map(Contact::NotUpToDate) + old.map(Contact::Checking) + Contact.UpToDate
    val times = longTimes(hasTime = !isTextLargest()) + time(LONG_TIME)
    return times.flatMap { time ->
        contacts.flatMap { contact ->
            listOf(true, false).map { statusKind(contact, it) to contactText(contact, it, others) { time } }
        }
    }
}

@Composable
private fun contactText(
    contact: Contact,
    sent: Boolean,
    others: Others,
    asText: @Composable (Instant) -> String,
): String {
    val how =
        when (contact) {
            Contact.UpToDate -> return stringResource(if (sent) R.string.up_to_date else R.string.not_synced)
            is Contact.Checking ->
                when (val last = contact.last) {
                    is LastContact.At -> stringResource(R.string.checking_last, asText(last.time))
                    LastContact.Never, LastContact.Unknown -> stringResource(R.string.checking)
                }
            is Contact.NotUpToDate -> {
                val since = (contact.last as? LastContact.At)?.let { asText(it.time) }
                val isShort = !sent || isTextLargest()
                if (isShort) warning(others, since) else "${old(contact.last, since)} ${warning(others)}"
            }
        }
    return if (sent) how else "$how ${stringResource(R.string.not_sent)}"
}

@Composable
private fun old(
    last: LastContact,
    since: String?,
) = when (last) {
    is LastContact.At -> stringResource(R.string.not_up_to_date_since, since.orEmpty())
    LastContact.Never -> stringResource(R.string.never_up_to_date)
    LastContact.Unknown -> stringResource(R.string.last_contact_unknown)
}

@Composable
private fun warning(
    others: Others,
    since: String? = null,
) = if (since == null) stringResource(others.mayHave) else stringResource(others.mayHaveSince, since)

/** For a page that says nothing about when the dog was fed. */
@Composable
internal fun ContactLine(
    contact: Contact,
    sent: Boolean,
    today: LocalDate,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) = StatusLine(
    Status(statusKind(contact, sent), title = null, contactText(contact, sent, Others.CHANGED, today, zone)),
    allContactTexts(Others.CHANGED).map { (kind, text) -> Status(kind, title = null, text) },
    modifier,
)

/** A page that scrolls, with the [line] about contact from side to side at the top of it. */
@Composable
internal fun PageWithContact(
    modifier: Modifier,
    scroll: ScrollState,
    line: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.fillMaxSize().verticalScroll(scroll)) {
    line()
    GuardedColumn(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp), content)
}

/** The time, with the day when it isn't today. */
@Composable
internal fun onDay(
    at: Instant,
    today: LocalDate,
    zone: ZoneId,
    hasTime: Boolean = true,
): String {
    val local = at.atZone(zone)
    val time = time(local.toLocalTime())
    return when (val date = local.toLocalDate()) {
        today -> time
        today.minusDays(1) -> yesterday(time.takeIf { hasTime })
        else -> date(date, time.takeIf { hasTime })
    }
}

/** What [onDay] can say that takes the most room. */
@Composable
internal fun longTimes(hasTime: Boolean = true): List<String> {
    val time = time(LONG_TIME).takeIf { hasTime }
    val longest = (1..12).map { LocalDate.of(2026, it, 28) }.maxBy { shortDay(it).length }
    return listOf(yesterday(time), date(longest, time))
}

@Composable
private fun yesterday(time: String?) =
    if (time == null) stringResource(R.string.since_yesterday) else stringResource(R.string.yesterday_at, time)

/** Alone it ends a sentence, and in Norwegian most months already end with a full stop. */
@Composable
private fun date(
    date: LocalDate,
    time: String?,
) = if (time == null) shortDay(date).removeSuffix(".") else stringResource(R.string.name_and_day, shortDay(date), time)
