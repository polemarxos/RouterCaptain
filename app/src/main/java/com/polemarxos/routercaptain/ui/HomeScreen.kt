package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.routercaptain.Link
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.WakeStep
import com.polemarxos.routercaptain.core.Host
import com.polemarxos.routercaptain.data.Favourite

fun LazyListScope.home(state: State, saved: Saved, actions: Actions, now: Long) {
    item {
        var choose by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Title(stringResource(R.string.wake_title), actions::refresh, state.link == Link.CONNECTING)
            LinkNotice(state, actions, now)
            if (saved.favourites.isEmpty()) SectionCard(stringResource(R.string.no_favs)) {
                Text(stringResource(R.string.no_favs_text), style = MaterialTheme.typography.bodyMedium)
                Button({ choose = true }, enabled = state.hosts.isNotEmpty()) { Text(stringResource(R.string.choose)) }
            }
            saved.favourites.forEach { f -> WakeCard(f, state, saved.wakes[f.mac] ?: 0, now, actions) }
            if (saved.favourites.isNotEmpty()) TextButton({ choose = true }) {
                Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.change_devices))
            }
        }
        if (choose) ChooseDialog(state.hosts, saved.favourites, actions) { choose = false }
    }
    if (saved.favourites.isNotEmpty()) item {
        Text(stringResource(R.string.wake_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** [wake] = when it last woke up by the button, negative = it did not, 0 = never tried. */
@Composable
fun WakeCard(f: Favourite, state: State, wake: Long, now: Long, actions: Actions, onEdit: (() -> Unit)? = null) {
    val h = state.hosts.firstOrNull { it.mac == f.mac }
    val on = h?.active == true
    val step = state.waking[f.mac]
    val waiting = step == WakeStep.SENDING || step == WakeStep.WAITING
    Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(hostIcon(h), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(f.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val text = when (step) {
                    WakeStep.SENDING -> R.string.wake_sending
                    WakeStep.WAITING -> R.string.wake_waiting
                    WakeStep.AWAKE -> R.string.wake_awake
                    WakeStep.SENT -> R.string.wake_sent
                    WakeStep.NO_ANSWER -> R.string.wake_no_answer
                    WakeStep.FAILED -> R.string.wake_failed
                    null -> if (h == null || state.link != Link.OK) R.string.unknown_state else if (on) R.string.is_on else R.string.is_off
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (step == null && h != null && state.link == Link.OK) Box(Modifier.size(9.dp).background(if (on) Good else MaterialTheme.colorScheme.outline, CircleShape))
                    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium,
                        color = if (step == WakeStep.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!waiting) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val (icon, tint) = when {
                        wake > 0 -> Icons.Outlined.CheckCircle to Good
                        wake < 0 -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.tertiary
                        else -> Icons.AutoMirrored.Outlined.HelpOutline to MaterialTheme.colorScheme.outline
                    }
                    Icon(icon, null, Modifier.size(15.dp), tint = tint)
                    Text(
                        when {
                            wake > 0 -> stringResource(R.string.wol_ok, dayTime(wake, now))
                            wake < 0 -> stringResource(R.string.wol_bad, dayTime(-wake, now))
                            else -> stringResource(R.string.wol_untried)
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onEdit != null) IconButton(onEdit) { Icon(Icons.Outlined.Edit, stringResource(R.string.edit_name, f.name)) }
            FilledIconButton(
                { actions.wake(f.mac) }, Modifier.size(68.dp), enabled = !waiting,
                colors = if (on) IconButtonDefaults.filledTonalIconButtonColors()
                else IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer),
            ) {
                if (waiting) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                else Icon(if (step == WakeStep.AWAKE) Icons.Outlined.Check else Icons.Outlined.PowerSettingsNew, stringResource(R.string.wake_name, f.name), Modifier.size(34.dp))
            }
        }
    }
}

@Composable
private fun ChooseDialog(hosts: List<Host>, favs: List<Favourite>, actions: Actions, close: () -> Unit) {
    var list by remember { mutableStateOf(favs) }
    // The cable ones first: those are the ones that wake reliably.
    val rows = remember(hosts) {
        hosts.filter { it.mac.isNotEmpty() && !it.thisPhone && !it.vpn && !it.guest }.sortedWith(compareBy({ !it.wired }, { it.name.lowercase() }))
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.choose)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                if (list.size > 1) item { Text(stringResource(R.string.choose_order), style = MaterialTheme.typography.bodySmall) }
                items(list, key = { "f" + it.mac }) { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(true, { list = list - f })
                        Text(f.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        val i = list.indexOf(f)
                        if (i > 0) IconButton({ list = list.toMutableList().apply { add(i - 1, removeAt(i)) } }) {
                            Icon(Icons.Outlined.ArrowUpward, stringResource(R.string.move_up, f.name))
                        }
                    }
                }
                items(rows.filter { h -> list.none { it.mac == h.mac } }, key = { it.mac }) { h ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).toggleable(false, role = Role.Checkbox) { list = list + Favourite(h.mac, h.name, h.ip) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(false, null, Modifier.padding(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(h.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(if (h.wired) R.string.cable else R.string.wifi_sleep), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ actions.setFavourites { list }; close() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}
