package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.polemarxos.routercaptain.R

@Composable
fun LoginScreen(ui: LoginUi, actions: Actions) {
    var host by rememberSaveable(ui.host) { mutableStateOf(ui.host) }
    var user by rememberSaveable { mutableStateOf("") }
    // Not saved with the screen state: the password stays only in memory.
    var pass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val go = { if (!ui.busy && pass.isNotEmpty() && host.isNotBlank()) actions.login(host, user, pass) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Image(painterResource(R.drawable.logo), null, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)))
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.for_fritz), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(stringResource(R.string.login_intro), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.user)) },
            supportingText = { Text(stringResource(R.string.user_help)) }, singleLine = true, enabled = !ui.busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false))
        OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.password)) },
            singleLine = true, enabled = !ui.busy,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton({ show = !show }) {
                    Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, stringResource(if (show) R.string.hide else R.string.show))
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { go() }))
        OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.address)) },
            singleLine = true, enabled = !ui.busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        if (ui.error != null) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(stringResource(ui.error), color = MaterialTheme.colorScheme.onErrorContainer)
                if (ui.vpn) TextButton(actions::openVpn) { Text(stringResource(R.string.open_vpn)) }
            }
        }
        Button(go, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !ui.busy && pass.isNotEmpty() && host.isNotBlank()) {
            if (ui.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.connect))
        }
        OutlinedButton({ actions.setFritz(false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !ui.busy) { Text(stringResource(R.string.without_box)) }
        SectionCard(stringResource(R.string.howto)) {
            listOf(R.string.howto1, R.string.howto2, R.string.howto3).forEachIndexed { i, t ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${i + 1}.", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(t), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Text(stringResource(R.string.privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
