package com.polemarxos.routercaptain.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.polemarxos.routercaptain.Link
import com.polemarxos.routercaptain.R
import com.polemarxos.routercaptain.State
import com.polemarxos.routercaptain.core.Text as Fmt

fun qr(text: String): ImageBitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8"))
    val b = android.graphics.Bitmap.createBitmap(m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888)
    for (y in 0 until m.height) for (x in 0 until m.width) b.setPixel(x, y, if (m[x, y]) 0xFF0B2A4A.toInt() else 0xFFFFFFFF.toInt())
    return b.asImageBitmap()
}

@Composable
fun GuestScreen(state: State, saved: Saved, actions: Actions, now: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title(stringResource(R.string.guest_title), actions::refresh, state.link == Link.CONNECTING)
        LinkNotice(state, actions, now)
        val g = state.guest
        if (g == null) {
            if (state.guestKnown) SectionCard { Text(stringResource(R.string.no_guest)) }
            return@Column
        }
        var hours by remember { mutableIntStateOf(4) }
        val busy = "guest" in state.busy
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(g.ssid, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (!g.on) stringResource(R.string.guest_is_off)
                        else if (g.radioOff) stringResource(R.string.guest_radio_off)
                        else if (saved.guestOff > now) stringResource(R.string.guest_until, dayTime(saved.guestOff, now))
                        else if (g.boxTimer) stringResource(R.string.guest_box_timer)
                        else stringResource(R.string.guest_is_on),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (busy) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                else Switch(g.on, { actions.setGuest(it, hours) })
            }
            if (!g.on) {
                Text(stringResource(R.string.auto_off), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2, 4, 8, 0).forEach { h ->
                        FilterChip(hours == h, { hours = h }, { Text(if (h == 0) stringResource(R.string.never) else stringResource(R.string.after_hours, h)) }, enabled = !busy)
                    }
                }
                if (hours > 0) Text(stringResource(R.string.auto_off_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (g.on && (g.open || g.password.isNotEmpty())) SectionCard(stringResource(R.string.guest_join)) {
            val code = remember(g.ssid, g.password) { qr(Fmt.wifiQr(g.ssid, g.password)) }
            Box(Modifier.fillMaxWidth(), Alignment.Center) {
                Image(code, stringResource(R.string.qr_label), Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f)
                    .background(Color.White, RoundedCornerShape(16.dp)).padding(18.dp), filterQuality = FilterQuality.None)
            }
            if (!g.open) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.password), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(g.password, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                }
                IconButton({ actions.copyPassword(g.password) }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy)) }
            }
        }
    }
}
