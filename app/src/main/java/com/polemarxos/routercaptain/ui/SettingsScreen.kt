package com.polemarxos.routercaptain.ui

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.core.Text as Fmt
import com.polemarxos.routercaptain.data.DebugLog
import com.polemarxos.routercaptain.data.ThemeMode

@Composable
fun SettingsScreen(saved: Saved, state: State, outside: OutsideUi, push: PushUi, actions: Actions, back: (() -> Unit)? = null) {
    var out by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf<String?>(null) }
    val s = saved.settings
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (back != null) IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
            Title(stringResource(R.string.tab_settings))
        }
        SectionCard {
            SwitchRow(stringResource(R.string.fritz_support), s.fritz) { actions.setFritz(it) }
            Text(stringResource(if (s.fritz) R.string.fritz_on else R.string.fritz_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!s.fritz && (saved.pauses.isNotEmpty() || saved.guestOff > 0)) Text(stringResource(R.string.fritz_timers), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        if (s.fritz) SectionCard("FRITZ!Box") {
            InfoRow(stringResource(R.string.address), saved.host.ifEmpty { saved.remote })
            InfoRow(stringResource(R.string.model), state.firmware?.model)
            OutlinedButton({ out = true }) { Text(stringResource(R.string.logout)) }
        }
        if (s.fritz) OutsideCard(saved.remote, state.offered, outside, actions)
        if (s.fritz && (saved.remote.isNotEmpty() || saved.project.isNotEmpty())) WatchCard(saved, push, actions)
        SectionCard(stringResource(R.string.quick)) {
            Text(stringResource(R.string.quick_text), style = MaterialTheme.typography.bodyMedium)
            FilledTonalButton(actions::addWidget) { Text(stringResource(R.string.add_widget)) }
        }
        SectionCard(stringResource(R.string.look)) {
            Text(stringResource(R.string.theme), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.SYSTEM to R.string.system, ThemeMode.LIGHT to R.string.light, ThemeMode.DARK to R.string.dark).forEach { (m, t) ->
                    FilterChip(s.theme == m, { actions.updateSettings { it.copy(theme = m) } }, { Text(stringResource(t)) })
                }
            }
            if (Build.VERSION.SDK_INT >= 31) SwitchRow(stringResource(R.string.dynamic), s.dynamicColor) { v -> actions.updateSettings { it.copy(dynamicColor = v) } }
            Text(stringResource(R.string.language), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("" to stringResource(R.string.system), "el" to "Ελληνικά", "en" to "English").forEach { (tag, name) ->
                    FilterChip(saved.language == tag, { actions.setLanguage(tag) }, { Text(name) })
                }
            }
        }
        SectionCard(stringResource(R.string.about)) {
            Text(stringResource(R.string.about_text, saved.version), style = MaterialTheme.typography.bodyMedium)
            SwitchRow(stringResource(R.string.auto_update), s.autoUpdate) { v -> actions.updateSettings { it.copy(autoUpdate = v) } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(actions::checkUpdate) { Text(stringResource(R.string.check_updates)) }
                TextButton({ log = DebugLog.text() }) { Text(stringResource(R.string.log)) }
                TextButton(actions::openWebsite) { Text("polemarxos.github.io") }
                TextButton(actions::openGitHub) { Text("GitHub") }
            }
        }
    }
    if (out) AlertDialog(
        onDismissRequest = { out = false },
        title = { Text(stringResource(R.string.logout)) },
        text = { Text(stringResource(R.string.logout_text)) },
        confirmButton = { TextButton({ out = false; actions.logout() }) { Text(stringResource(R.string.logout)) } },
        dismissButton = { TextButton({ out = false }) { Text(stringResource(R.string.cancel)) } },
    )
    log?.let { text ->
        AlertDialog(
            onDismissRequest = { log = null },
            title = { Text(stringResource(R.string.log)) },
            text = {
                SelectionContainer(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(text.ifBlank { stringResource(R.string.log_empty) }, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Column(Modifier.fillMaxWidth()) {
                    Button(actions::copyLog, Modifier.fillMaxWidth(), enabled = text.isNotBlank()) {
                        Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.copy))
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({ actions.clearLog(); log = "" }) { Text(stringResource(R.string.clear)) }
                        TextButton(actions::shareLog) { Text(stringResource(R.string.share)) }
                        TextButton({ log = null }) { Text(stringResource(R.string.close)) }
                    }
                }
            },
        )
    }
}

@Composable
private fun OutsideCard(saved: String, offered: String?, ui: OutsideUi, actions: Actions) {
    var text by rememberSaveable(saved) { mutableStateOf(saved) }
    val address = Fmt.outside(text)
    SectionCard(stringResource(R.string.outside_title)) {
        Text(stringResource(R.string.outside_text), style = MaterialTheme.typography.bodyMedium)
        if (saved.isEmpty() && offered != null && text.isEmpty()) FilledTonalButton({ text = offered }) { Text(stringResource(R.string.outside_fill)) }
        OutlinedTextField(
            text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.outside_address)) },
            placeholder = { Text("abc.myfritz.net:49317") }, singleLine = true, enabled = !ui.busy,
            isError = text.isNotBlank() && address == null,
            supportingText = if (text.isNotBlank() && address == null) ({ Text(stringResource(R.string.outside_bad)) }) else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Button({ address?.let { actions.setOutside(it) } }, enabled = address != null && !ui.busy) { Text(stringResource(R.string.outside_save)) }
            if (saved.isNotEmpty()) TextButton({ text = ""; actions.setOutside("") }, enabled = !ui.busy) { Text(stringResource(R.string.remove)) }
            if (ui.busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        if (ui.step != null) {
            val steps = listOf(R.string.step_name, R.string.step_port, R.string.step_certificate, R.string.step_login, R.string.step_commands)
            steps.forEachIndexed { i, t ->
                if (i <= ui.step.ordinal) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val ok = i < ui.step.ordinal
                    Icon(if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, Modifier.size(20.dp), tint = if (ok) Good else MaterialTheme.colorScheme.error)
                    Text(stringResource(t), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (ui.result != null) Text(stringResource(ui.result), style = MaterialTheme.typography.bodyMedium, color = if (ui.good) Good else MaterialTheme.colorScheme.tertiary)
        if (ui.detail.isNotEmpty()) SelectionContainer { Text(DebugLog.clean(ui.detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        listOf(R.string.outside1, R.string.outside2).forEachIndexed { i, t ->
            Text("${i + 1}. " + stringResource(t), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRow(text: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(end = 12.dp))
        Switch(on, change)
    }
}

/** Alerts from the user's own server through the user's own Firebase project. */
@Composable
fun WatchCard(saved: Saved, push: PushUi, actions: Actions) {
    SectionCard(stringResource(R.string.watch_title)) {
        Text(stringResource(R.string.watch_text), style = MaterialTheme.typography.bodyMedium)
        TextButton(actions::openWatchGuide) { Text(stringResource(R.string.watch_guide)) }
        Text("1. " + stringResource(if (saved.project.isEmpty()) R.string.watch1 else R.string.watch1_done, saved.project), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (saved.project.isEmpty()) FilledTonalButton(actions::loadFirebase, enabled = !push.busy) { Text(stringResource(R.string.watch_load)) }
            else TextButton(actions::removeFirebase, enabled = !push.busy) { Text(stringResource(R.string.remove)) }
            if (push.busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        if (push.error != null) Text(stringResource(push.error), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (push.muted && saved.project.isNotEmpty()) Text(stringResource(R.string.watch_muted), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Text("2. " + stringResource(if (push.key) R.string.watch2_done else R.string.watch2), style = MaterialTheme.typography.bodyMedium)
        val ready = saved.project.isNotEmpty() && saved.remote.isNotEmpty() && !push.busy
        if (!push.key) FilledTonalButton(actions::loadServerKey, enabled = ready) { Text(stringResource(R.string.watch_load)) }
        if (push.keyError != null) Text(stringResource(push.keyError), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Text("3. " + stringResource(R.string.watch3), style = MaterialTheme.typography.bodyMedium)
        FilledTonalButton(actions::copyWatchCommand, enabled = ready && push.key) {
            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.watch_copy))
        }
    }
}
