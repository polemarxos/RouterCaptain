package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.core.Cause
import com.polemarxos.routercaptain.core.Outage
import com.polemarxos.routercaptain.core.Outages
import com.polemarxos.routercaptain.data.OutageLog
import java.text.DateFormat
import java.util.Date

private const val DAY = 86_400_000L

@Composable
private fun length(s: Long) = if (s < 60) stringResource(R.string.dur_s, s) else duration(s)

@Composable
private fun cause(c: Cause) = when (c) {
    Cause.LINE -> stringResource(R.string.cause_line)
    Cause.PROVIDER -> stringResource(R.string.cause_provider)
    Cause.OWN -> stringResource(R.string.cause_own)
    Cause.UNKNOWN -> null
}

@Composable
fun OutageCard(log: OutageLog, now: Long, actions: Actions, unread: Boolean = false) {
    if (log.from == 0L) return
    var all by rememberSaveable { mutableStateOf(false) }
    val l = log.list.sortedByDescending { it.start }
    val locale = LocalConfiguration.current.locales[0]
    val date = { t: Long -> DateFormat.getDateInstance(DateFormat.SHORT, locale).format(Date(t)) }
    SectionCard(stringResource(R.string.outages)) {
        if (unread) {
            Text(stringResource(R.string.outages_unread), style = MaterialTheme.typography.bodyMedium)
            if (l.isEmpty()) return@SectionCard
        }
        val days = ((now - log.from) / DAY).toInt()
        listOf(7, 30).filter { it == 7 || days >= 7 }.forEach { d ->
            val s = Outages.sum(l, now - d * DAY)
            InfoRow(stringResource(R.string.last_days, d), if (s.count == 0) stringResource(R.string.none) else stringResource(R.string.times_total, s.count, length(s.seconds)))
        }
        val shown = if (all) l else l.take(5)
        // Lines for the provider, built here so that they have the language of the screen.
        val lines = l.map { o -> line(o) }
        shown.forEach { o ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(dayTime(o.start, now), style = MaterialTheme.typography.bodyMedium)
                    cause(o.cause)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Text(if (o.end > 0) length(o.seconds) else stringResource(R.string.end_unknown), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        if (l.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (l.size > 5) TextButton({ all = !all }) { Text(if (all) stringResource(R.string.show_less) else stringResource(R.string.show_all, l.size)) }
            val head = stringResource(R.string.outages) + "\n"
            TextButton({ actions.copyText(head + lines.joinToString("\n")) }) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.copy))
            }
        }
        Text(stringResource(R.string.outages_note, date(log.from)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (log.gapTo > 0) Text(stringResource(R.string.outages_gap, date(log.gapFrom), date(log.gapTo)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
private fun line(o: Outage): String {
    val f = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM, LocalConfiguration.current.locales[0])
    return listOfNotNull(f.format(Date(o.start)) + " – " + if (o.end > 0) f.format(Date(o.end)) else "?", if (o.end > 0) length(o.seconds) else null, cause(o.cause)).joinToString(" · ")
}
