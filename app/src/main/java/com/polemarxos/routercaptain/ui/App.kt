package com.polemarxos.routercaptain.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polemarxos.routercaptain.Link
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.data.Favourite
import com.polemarxos.routercaptain.data.OutageLog
import com.polemarxos.routercaptain.data.Settings

data class Saved(
    val settings: Settings = Settings(),
    val favourites: List<Favourite> = emptyList(),
    val pauses: Map<String, Long> = emptyMap(),
    val guestOff: Long = 0,
    val host: String = "",
    val remote: String = "",
    val language: String = "",
    val version: String = "",
    val wakes: Map<String, Long> = emptyMap(),
    val outages: OutageLog = OutageLog(),
    /** Name of the Firebase project, or empty. */
    val project: String = "",
    /** When the box last said whether there is a new FRITZ!OS. */
    val osChecked: Long = 0,
)

@Composable
fun AppScreen(
    tab: Tab,
    onTab: (Tab) -> Unit,
    state: State,
    saved: Saved,
    actions: Actions,
    login: LoginUi = LoginUi(),
    confirm: ConfirmUi? = null,
    outside: OutsideUi = OutsideUi(),
    push: PushUi = PushUi(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    now: Long = System.currentTimeMillis(),
) {
    val local = !saved.settings.fritz
    val out = !local && state.link == Link.LOGGED_OUT
    BackHandler(local && tab == Tab.SETTINGS) { onTab(Tab.HOME) }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!out && !local) NavigationBar {
                Tab.entries.forEach { t ->
                    val (icon, label) = when (t) {
                        Tab.HOME -> Icons.Outlined.PowerSettingsNew to R.string.tab_home
                        Tab.DEVICES -> Icons.Outlined.Devices to R.string.tab_devices
                        Tab.GUEST -> Icons.Outlined.Wifi to R.string.tab_guest
                        Tab.ROUTER -> Icons.Outlined.Router to R.string.tab_router
                        Tab.SETTINGS -> Icons.Outlined.Settings to R.string.tab_settings
                    }
                    NavigationBarItem(
                        selected = tab == t, onClick = { onTab(t) }, icon = {
                            val news = t == Tab.ROUTER && state.firmware?.update != null
                            val says = stringResource(R.string.os_news)
                            BadgedBox({ if (news) Badge(Modifier.semantics { contentDescription = says }) }) { Icon(icon, null) }
                        },
                        label = {
                            // Greek labels are long: shrink instead of cutting them.
                            BasicText(
                                stringResource(label), Modifier.padding(horizontal = 3.dp), maxLines = 1,
                                style = MaterialTheme.typography.labelMedium.copy(color = LocalContentColor.current),
                                autoSize = TextAutoSize.StepBased(minFontSize = 5.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
                            )
                        },
                    )
                }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).imePadding(),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (out) item { LoginScreen(login, actions) }
            else if (local && tab != Tab.SETTINGS) item { LocalScreen(state, saved, actions, now) { onTab(Tab.SETTINGS) } }
            else when (tab) {
                Tab.HOME -> home(state, saved, actions, now)
                Tab.DEVICES -> devices(state, saved, actions, now)
                Tab.GUEST -> item { GuestScreen(state, saved, actions, now) }
                Tab.ROUTER -> item { RouterScreen(state, saved.outages, actions, now, saved.osChecked) }
                Tab.SETTINGS -> item { SettingsScreen(saved, state, outside, push, actions, if (local) ({ onTab(Tab.HOME) }) else null) }
            }
        }
        ConfirmDialog(confirm, actions)
        UpdateDialog()
    }
}

@Composable
private fun ConfirmDialog(c: ConfirmUi?, actions: Actions) {
    if (c == null) return
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Outlined.TouchApp, null) },
        title = { Text(stringResource(if (c is ConfirmUi.Waiting) R.string.confirm_title else R.string.confirm_failed)) },
        text = {
            if (c is ConfirmUi.Waiting) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.confirm_text))
                if (c.dial != null) Text(stringResource(R.string.confirm_dial, c.dial))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else Text(stringResource(R.string.confirm_failed_text))
        },
        confirmButton = {
            TextButton(actions::closeConfirm) { Text(stringResource(if (c is ConfirmUi.Waiting) R.string.cancel else R.string.close)) }
        },
    )
}
