package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polemarxos.routercaptain.Link
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.core.OsCheck
import com.polemarxos.routercaptain.core.Text as Words
import com.polemarxos.routercaptain.core.Traffic

@Composable
fun RouterScreen(state: State, outages: com.polemarxos.routercaptain.data.OutageLog, actions: Actions, now: Long, osChecked: Long = 0) {
    var ask by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title(stringResource(R.string.tab_router), actions::refresh, state.link == Link.CONNECTING)
        LinkNotice(state, actions, now)
        val l = state.line
        if (l != null) SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(14.dp).background(if (l.connected) Good else MaterialTheme.colorScheme.error, CircleShape))
                Text(stringResource(if (l.connected) R.string.online else R.string.offline), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            if (l.connected && l.uptime > 0) InfoRow(stringResource(R.string.online_for), duration(l.uptime))
            InfoRow(stringResource(R.string.external_ip), l.ip)
            if (l.ip.isNotEmpty()) Text(stringResource(R.string.ip_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (l.downBps > 0) InfoRow(stringResource(if (l.portOnly) R.string.port_speed else R.string.line_speed), "↓ ${bits(l.downBps)}\n↑ ${bits(l.upBps)}")
        }
        state.traffic?.takeIf { it.down.isNotEmpty() }?.let { TrafficCard(it) }
        OutageCard(outages, now, actions, state.logUnread)
        state.firmware?.let { f ->
            SectionCard(f.model) {
                InfoRow("FRITZ!OS", Words.osVersion(f.version))
                InfoRow(stringResource(R.string.running_for), duration(f.uptime))
                OsUpdate(f.update, state.osCheck, osChecked, now, state.link == Link.OK, actions)
            }
        }
        val busy = state.busy.any { it == "reboot" || it == "reconnect" }
        val ready = state.link == Link.OK && !busy && state.restartingUntil <= now
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(Icons.Outlined.Public, R.string.new_ip, ready, Modifier.weight(1f)) { ask = "reconnect" }
            BigButton(Icons.Outlined.RestartAlt, R.string.reboot, ready, Modifier.weight(1f)) { ask = "reboot" }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    val a = ask ?: return
    val reboot = a == "reboot"
    AlertDialog(
        onDismissRequest = { ask = null },
        title = { Text(stringResource(if (reboot) R.string.reboot_ask else R.string.new_ip_ask)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(if (reboot) R.string.reboot_text else R.string.new_ip_text))
                if (state.outside) Text(stringResource(R.string.outside_cut), fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = { TextButton({ ask = null; if (reboot) actions.reboot() else actions.reconnect() }) { Text(stringResource(if (reboot) R.string.reboot else R.string.new_ip)) } },
        dismissButton = { TextButton({ ask = null }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun OsUpdate(update: String?, check: OsCheck, checked: Long, now: Long, ready: Boolean, actions: Actions) {
    val small = MaterialTheme.typography.bodySmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    if (update != null) {
        Text(stringResource(R.string.os_update, Words.osVersion(update)).trimEnd(' ', ':'), color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.os_install), style = small, color = quiet)
        return
    }
    when {
        check == OsCheck.FAILED -> Text(stringResource(R.string.os_failed), style = small, color = MaterialTheme.colorScheme.error)
        check == OsCheck.UNSURE -> Text(stringResource(R.string.os_unsure), style = small, color = quiet)
        checked > 0 -> Text(stringResource(R.string.os_newest, dayTime(checked, now)), style = small, color = quiet)
    }
    if (check == OsCheck.RUNNING) Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.os_checking))
    } else TextButton(actions::checkOs, enabled = ready) { Text(stringResource(R.string.os_check)) }
}

@Composable
private fun BigButton(icon: androidx.compose.ui.graphics.vector.ImageVector, text: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.heightIn(min = 76.dp), enabled = enabled, shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null)
            Text(stringResource(text), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
private fun TrafficCard(t: Traffic) {
    val down = MaterialTheme.colorScheme.primary
    val up = MaterialTheme.colorScheme.tertiary
    SectionCard(stringResource(R.string.traffic)) {
        Row {
            Speed(stringResource(R.string.download), bits(t.downNow * 8), bytes(t.downNow), down, Modifier.weight(1f))
            Speed(stringResource(R.string.upload), bits(t.upNow * 8), bytes(t.upNow), up, Modifier.weight(1f))
        }
        val label = stringResource(R.string.traffic_chart)
        val grid = MaterialTheme.colorScheme.outlineVariant
        val top = maxOf(t.down.max(), t.up.maxOrNull() ?: 0, 12_500L)
        Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = label }) {
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            fun line(v: List<Long>, c: Color, fill: Boolean) {
                if (v.size < 2) return
                val old = v.asReversed()
                fun at(i: Int) = Offset(size.width * i / (old.size - 1), size.height - (size.height - 6.dp.toPx()) * old[i] / top)
                val p = Path().apply { old.indices.forEach { i -> at(i).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
                if (fill) drawPath(Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }, c.copy(alpha = 0.16f))
                drawPath(p, c, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            line(t.down, down, true)
            line(t.up, up, false)
        }
        Text(stringResource(R.string.traffic_note, (t.down.size - 1).coerceAtLeast(0) * 5, bits(top * 8)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Speed(label: String, value: String, same: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(9.dp).background(color, CircleShape))
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        BasicText(
            value, Modifier.padding(end = 8.dp), maxLines = 1,
            style = MaterialTheme.typography.titleLarge.copy(color = LocalContentColor.current, fontWeight = FontWeight.SemiBold),
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 22.sp, stepSize = 0.5.sp),
        )
        Text(same, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
