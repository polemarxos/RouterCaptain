package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.routercaptain.Link
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.core.Host

fun LazyListScope.devices(state: State, saved: Saved, actions: Actions, now: Long) {
    val sorted = state.hosts.sortedBy { it.name.lowercase() }
    val paused = sorted.filter { it.blocked }
    val on = sorted.filter { it.active && !it.blocked }
    val off = sorted.filter { !it.active && !it.blocked }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Title(stringResource(R.string.tab_devices), actions::refresh, state.link == Link.CONNECTING)
            LinkNotice(state, actions, now)
        }
    }
    if (!state.hostsFresh) {
        if (state.link == Link.OK) item {
            Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.loading_devices))
            }
        }
        return
    }
    listOf(R.string.paused_now to paused, R.string.connected_now to on, R.string.not_connected to off).forEach { (title, list) ->
        if (list.isNotEmpty()) {
            item(title) { Text(stringResource(title) + " · ${list.size}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
            items(list, key = { "${it.mac}/${it.ip}/${it.name}" }) { HostRow(it, state, saved, now, actions) }
        }
    }
}

@Composable
private fun HostRow(h: Host, state: State, saved: Saved, now: Long, actions: Actions) {
    var ask by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(hostIcon(h), null, tint = if (h.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
        Column(Modifier.weight(1f)) {
            Text(h.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val until = saved.pauses[h.mac]
            val note = when {
                h.blocked && until != null && until <= now -> stringResource(R.string.resume_due)
                h.denied -> stringResource(R.string.denied)
                h.blocked && until != null -> stringResource(R.string.paused_until, dayTime(until, now))
                h.blocked -> stringResource(R.string.paused_open)
                h.thisPhone -> stringResource(R.string.this_phone)
                else -> listOfNotNull(
                    if (h.vpn) "VPN" else if (h.wired) stringResource(R.string.cable) else if (h.wifi) "Wi-Fi" else null,
                    if (h.guest) stringResource(R.string.guest) else null,
                    if (h.active && h.speed > 0) stringResource(R.string.link_speed, bits(h.speed * 1_000_000L)) else null,
                    h.ip.ifBlank { null },
                ).joinToString(" · ")
            }
            Text(note, style = MaterialTheme.typography.bodySmall, color = if (h.blocked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            h.mac in state.busy && h.mac.isNotEmpty() -> Box(Modifier.size(48.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
            h.blocked && !h.fixed -> IconButton({ actions.resume(h) }) { Icon(Icons.Outlined.PlayCircle, stringResource(R.string.resume_name, h.name), tint = Good) }
            h.canPause -> IconButton({ ask = true }) { Icon(Icons.Outlined.PauseCircle, stringResource(R.string.pause_name, h.name)) }
        }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.pause_name, h.name)) },
        text = {
            Column {
                Text(stringResource(R.string.pause_text), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                listOf(30 to R.string.min30, 60 to R.string.hour1, 180 to R.string.hours3, 0 to R.string.until_me).forEach { (m, t) ->
                    TextButton({ ask = false; actions.pause(h, m) }, Modifier.fillMaxWidth()) { Text(stringResource(t)) }
                }
            }
        },
        confirmButton = { TextButton({ ask = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
