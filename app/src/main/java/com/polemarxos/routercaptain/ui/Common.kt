package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polemarxos.routercaptain.Link
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.core.Host
import com.polemarxos.routercaptain.core.Text as Fmt
import java.text.DateFormat
import java.util.Date

val Good = Color(0xFF22A45D)
val Amber = Color(0xFFFFB020)

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun InfoRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(0.45f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.55f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Title(text: String, onRefresh: (() -> Unit)? = null, loading: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (onRefresh != null) {
            if (loading) Box(Modifier.size(48.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
            else IconButton(onRefresh) { Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh)) }
        }
    }
}

/** Shown on every screen when the box does not answer. */
@Composable
fun LinkNotice(state: State, actions: Actions, now: Long) {
    if (state.restartingUntil > now) {
        SectionCard(stringResource(R.string.restarting)) {
            Text(stringResource(R.string.restarting_text), style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        return
    }
    val (title, text) = when (state.link) {
        Link.AWAY -> R.string.away to if (state.vpn) R.string.away_vpn else R.string.away_text
        Link.BAD_LOGIN -> R.string.bad_login to R.string.bad_login_text
        Link.NO_RIGHTS -> R.string.no_rights to R.string.no_rights_text
        Link.NO_OUTSIDE -> R.string.no_outside to R.string.no_outside_text
        Link.UNTRUSTED -> R.string.untrusted to R.string.untrusted_text
        Link.OK -> {
            if (state.outside) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Public, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.outside_now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            return
        }
        else -> return
    }
    SectionCard(stringResource(title)) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.link == Link.BAD_LOGIN) Button(actions::logout) { Text(stringResource(R.string.login_again)) }
            else Button(actions::refresh) { Text(stringResource(R.string.try_again)) }
            if (state.link == Link.AWAY && state.vpn) OutlinedButton(actions::openVpn) { Text(stringResource(R.string.open_vpn)) }
        }
    }
}

fun hostIcon(h: Host?): ImageVector {
    val n = h?.name?.lowercase().orEmpty()
    val parts = n.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    // Short words only as a word or at its end ("LivingroomTV"), so that "Camille" is not a camera.
    fun any(vararg w: String) = w.any { x -> if (x.length >= 4) x in n else parts.any { it == x || it.trimEnd { c -> c.isDigit() } == x || (x == "tv" && it.endsWith(x)) } }
    return when {
        h == null -> Icons.Outlined.DesktopWindows
        h.vpn -> Icons.Outlined.VpnKey
        any("tv", "chromecast", "shield", "bravia") -> Icons.Outlined.Tv
        any("iphone", "android", "xiaomi", "redmi", "galaxy", "pixel", "phone") -> Icons.Outlined.Smartphone
        any("ipad", "tablet", "tab") -> Icons.Outlined.Tablet
        any("laptop", "macbook", "notebook") -> Icons.Outlined.Laptop
        any("nas", "server", "synology", "diskstation") -> Icons.Outlined.Dns
        any("print", "epson", "brother", "canon", "officejet", "laserjet", "deskjet") -> Icons.Outlined.Print
        any("playstation", "ps4", "ps5", "xbox", "nintendo") -> Icons.Outlined.SportsEsports
        any("cam", "camera", "webcam", "ipcam") -> Icons.Outlined.Videocam
        any("desktop", "pc", "tower") || h.wired -> Icons.Outlined.DesktopWindows
        any("repeater", "powerline", "fritz") -> Icons.Outlined.Router
        else -> Icons.Outlined.Devices
    }
}

@Composable
fun clock(t: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT, LocalConfiguration.current.locales[0]).format(Date(t))

/** Only the time for today, else with the date. */
@Composable
fun dayTime(t: Long, now: Long): String {
    val l = LocalConfiguration.current.locales[0]
    val day = { x: Long -> DateFormat.getDateInstance(DateFormat.SHORT, l).format(Date(x)) }
    return if (day(t) == day(now)) clock(t) else day(t) + ", " + clock(t)
}

@Composable
fun bytes(b: Long): String = Fmt.bytes(b, LocalConfiguration.current.locales[0].language == "el")

@Composable
fun bits(bps: Long): String = Fmt.bits(bps, LocalConfiguration.current.locales[0].language == "el")

@Composable
fun duration(seconds: Long): String {
    val d = seconds / 86400
    val h = seconds % 86400 / 3600
    val m = seconds % 3600 / 60
    return when {
        d > 0 -> stringResource(R.string.dur_dh, d, h)
        h > 0 -> stringResource(R.string.dur_hm, h, m)
        else -> stringResource(R.string.dur_m, m)
    }
}
