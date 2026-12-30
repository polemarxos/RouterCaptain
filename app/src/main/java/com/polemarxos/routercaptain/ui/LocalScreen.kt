package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polemarxos.routercaptain.Link
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.core.Text as Fmt
import com.polemarxos.routercaptain.core.Wol
import com.polemarxos.routercaptain.data.Favourite

/** The whole app when FRITZ!Box support is off: only Wake on LAN, sent by the phone itself. */
@Composable
fun LocalScreen(state: State, saved: Saved, actions: Actions, now: Long, openSettings: () -> Unit) {
    var edit by remember { mutableStateOf<Favourite?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.wake_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            IconButton(actions::refresh) { Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh)) }
            IconButton(openSettings) { Icon(Icons.Outlined.Settings, stringResource(R.string.tab_settings)) }
        }
        if (!state.localWifi) SectionCard(stringResource(R.string.local_no_wifi)) {
            Text(stringResource(R.string.local_no_wifi_text), style = MaterialTheme.typography.bodyMedium)
        }
        if (saved.favourites.isEmpty()) SectionCard(stringResource(R.string.no_favs)) {
            Text(stringResource(R.string.local_empty), style = MaterialTheme.typography.bodyMedium)
        }
        val here = state.copy(link = Link.OK, hosts = if (state.localWifi) state.local else emptyList())
        saved.favourites.forEach { f -> WakeCard(f, here, saved.wakes[f.mac] ?: 0, now, actions) { edit = f } }
        FilledTonalButton({ edit = Favourite("", "") }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Outlined.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.add_device))
        }
        Text(stringResource(R.string.local_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    edit?.let { f -> DeviceDialog(f, saved.favourites, actions) { edit = null } }
}

@Composable
private fun DeviceDialog(f: Favourite, all: List<Favourite>, actions: Actions, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(f.name) }
    var mac by rememberSaveable { mutableStateOf(f.mac) }
    var ip by rememberSaveable { mutableStateOf(f.ip) }
    val new = f.mac.isEmpty()
    val good = Wol.parseMac(mac)
    val taken = good != null && good != f.mac && all.any { it.mac == good }
    val ipOk = ip.isBlank() || (ip.trim().first().isDigit() && Fmt.isHome(ip))
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (new) R.string.add_device else R.string.edit_device)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.device_name)) }, singleLine = true)
                OutlinedTextField(
                    mac, { mac = it.take(24) }, label = { Text("MAC") }, placeholder = { Text("AA:BB:CC:DD:EE:FF") }, singleLine = true,
                    isError = taken || (mac.isNotBlank() && good == null),
                    supportingText = { Text(stringResource(if (taken) R.string.mac_taken else R.string.mac_help)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                )
                OutlinedTextField(
                    ip, { ip = it.take(15) }, label = { Text(stringResource(R.string.ip_optional)) }, placeholder = { Text("192.168.1.20") }, singleLine = true,
                    isError = !ipOk, supportingText = { Text(stringResource(R.string.ip_help)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (!new) FlowRow {
                    if (all.firstOrNull()?.mac != f.mac) TextButton({ actions.setFavourites { l -> listOf(f) + l.filter { it.mac != f.mac } }; close() }) { Text(stringResource(R.string.make_first)) }
                    TextButton({ actions.setFavourites { l -> l.filter { it.mac != f.mac } }; close() }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton({
                val d = Favourite(good!!, name.trim(), ip.trim())
                actions.setFavourites { l -> if (new) l + d else l.map { if (it.mac == f.mac) d else it } }
                close()
            }, enabled = good != null && !taken && ipOk && name.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}
