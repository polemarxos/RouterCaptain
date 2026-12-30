package com.polemarxos.routercaptain

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.polemarxos.routercaptain.core.*
import com.polemarxos.routercaptain.data.*
import com.polemarxos.routercaptain.ui.*
import com.polemarxos.routercaptain.widget.WakeWidget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.Calendar
import java.util.Locale

object Demo {
    val now: Long = Calendar.getInstance().apply { set(2026, 11, 29, 21, 10, 0) }.timeInMillis
    private fun h(n: Int, name: String, on: Boolean, link: String = "802.11", speed: Int = 866, blocked: Boolean = false, me: Boolean = false, guest: Boolean = false) =
        Host("02:00:5E:00:00:%02X".format(n), "192.168.178.${20 + n}", name, on, link, if (on) speed else 0, blocked = blocked, thisPhone = me, guest = guest)
    val hosts = listOf(
        h(1, "Office PC", false, "Ethernet", 1000), h(2, "Home server", true, "Ethernet", 2500), h(3, "Laptop", false),
        h(4, "Living room TV", true, blocked = true), h(5, "My phone", true, me = true), h(6, "Tablet", true, speed = 433), h(7, "Printer", true, speed = 72),
        h(8, "Guest phone", true, guest = true), h(9, "Playstation", false, "Ethernet"),
    )
    private fun wave(a: Long, b: Long) = List(20) { (a + b * (1 + Math.sin(it * 0.7 + 1)) + b * (it % 3) / 3).toLong() }
    val state = State(
        Link.OK, hosts, Line(true, "Connected", 1_216_800, "203.0.113.7", 300_000_000, 30_000_000),
        Traffic(wave(2_000_000, 5_000_000), wave(250_000, 600_000)), Guest("WLANConfiguration:3", true, "Home Guests", "welcome-2026"), true,
        Firmware("FRITZ!Box 7590", "154.08.20", 2_160_000, null), waking = mapOf(hosts[2].mac to WakeStep.WAITING), hostsFresh = true,
    )
    val saved = Saved(Settings(theme = ThemeMode.LIGHT), hosts.take(3).map { Favourite(it.mac, it.name) }, mapOf(hosts[3].mac to now + 3_000_000), now + 3 * 3_600_000, "fritz.box", "", "1.0.0", wakes = mapOf(hosts[0].mac to now - 90_000_000, hosts[1].mac to -(now - 600_000)), outages = OutageLog(listOf(12L, 9L, 6L, 3L, 2L, 1L).mapIndexed { i, d -> (now - d * 86_400_000L - i * 5_000_000L).let { Outage(it, it + listOf(45_000L, 620_000L, 95_000L, 4_000_000L, 38_000L, 0L)[i].let { x -> if (x == 0L) -it else x }, Cause.entries[i % 4]) } }, now - 20 * 86_400_000L, now, now - 15 * 86_400_000L, now - 14 * 86_400_000L))
}

/** Every screen at 320 dp with 130 % text, both languages and themes → app/build/layout; store pictures with -Pscreenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h780dp-xhdpi")
class Screens {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var content by mutableStateOf<@Composable () -> Unit>({})
    private var started = false
    private val root = File(System.getProperty("outDir") ?: ".")
    private val write = System.getProperty("screenshots") == "true"

    private fun local(lang: String, dark: Boolean, scale: Float): Context {
        val c = Configuration(rule.activity.resources.configuration)
        c.setLocale(Locale.forLanguageTag(lang)); c.fontScale = scale
        c.uiMode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        return rule.activity.createConfigurationContext(c)
    }

    private fun show(lang: String, dark: Boolean, scale: Float, block: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        if (!started) { rule.setContent { content() }; started = true }
        val ctx = local(lang, dark, scale)
        val fresh = Any()
        content = {
            key(fresh) {
                CompositionLocalProvider(LocalContext provides ctx, LocalConfiguration provides ctx.resources.configuration,
                    LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    CaptainTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT, false, block)
                }
            }
        }
        repeat(4) { rule.waitForIdle(); rule.mainClock.advanceTimeBy(500) }
        rule.waitForIdle()
    }

    private fun settle() = repeat(4) { rule.waitForIdle(); rule.mainClock.advanceTimeBy(300) }

    private fun save(v: View, path: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        if (write) File(root, path).apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun page() = rule.activity.window.decorView
    private fun dialog() = ShadowDialog.getLatestDialog().window!!.decorView

    @Test fun everything() {
        val none = Actions.None
        for (lang in listOf("en", "el")) for (dark in listOf(false, true)) {
            val t = "app/build/layout/$lang-${if (dark) "dark" else "light"}"
            for (tab in Tab.entries) {
                show(lang, dark, 1.3f) { AppScreen(tab, {}, Demo.state, Demo.saved, none, now = Demo.now) }
                save(page(), "$t-${tab.name.lowercase()}.png")
            }
            show(lang, dark, 1.3f) { AppScreen(Tab.HOME, {}, State(), Saved(), none, LoginUi("192.168.178.1", error = R.string.away_vpn, vpn = true), now = Demo.now) }
            save(page(), "$t-login.png")
            show(lang, dark, 1.3f) { AppScreen(Tab.HOME, {}, Demo.state.copy(link = Link.AWAY, vpn = true), Demo.saved.copy(favourites = emptyList()), none, now = Demo.now) }
            save(page(), "$t-away.png")
            show(lang, dark, 1.3f) { AppScreen(Tab.HOME, {}, Demo.state.copy(outside = true), Demo.saved, none, now = Demo.now) }
            save(page(), "$t-outside.png")
            show(lang, dark, 1.3f) { androidx.compose.foundation.layout.Column { OutageCard(Demo.saved.outages, Demo.now, none) } }
            save(page(), "$t-outages.png")
            show(lang, dark, 1.3f) { androidx.compose.foundation.layout.Column { OutageCard(OutageLog(from = 1), Demo.now, none, true) } }
            save(page(), "$t-unread.png")
            show(lang, dark, 1.3f) { AppScreen(Tab.DEVICES, {}, Demo.state.copy(hostsFresh = false, outside = true), Demo.saved, none, now = Demo.now) }
            save(page(), "$t-loading.png")
            for ((n, o) in listOf("offered" to OutsideUi(), "works" to OutsideUi(result = R.string.outside_works, good = true, step = com.polemarxos.routercaptain.net.Route.Step.DONE), "login" to OutsideUi(result = R.string.no_outside_text, step = com.polemarxos.routercaptain.net.Route.Step.LOGIN, detail = "401"))) {
                show(lang, dark, 1.3f) {
                    AppScreen(Tab.SETTINGS, {}, Demo.state.copy(offered = "abc.myfritz.net:49317"), if (n == "offered") Demo.saved else Demo.saved.copy(remote = "abc.myfritz.net:49317"), none, outside = o, now = Demo.now)
                }
                save(page(), "$t-settings-$n.png")
            }
            show(lang, dark, 1.3f) { AppScreen(Tab.GUEST, {}, Demo.state.copy(guest = Demo.state.guest!!.copy(on = false)), Demo.saved, none, now = Demo.now) }
            save(page(), "$t-guest-off.png")
            show(lang, dark, 1.3f) { AppScreen(Tab.ROUTER, {}, State(Link.AWAY, restartingUntil = Demo.now + 9999), Demo.saved, none, confirm = ConfirmUi.Waiting("*11234"), now = Demo.now) }
            save(page(), "$t-restarting.png"); save(dialog(), "$t-confirm.png")
        }
        // Pictures for the README, normal text size
        for ((i, tab) in listOf(Tab.HOME, Tab.DEVICES, Tab.GUEST, Tab.ROUTER).withIndex()) for (lang in listOf("en", "el")) {
            show(lang, false, 1f) { AppScreen(tab, {}, Demo.state, Demo.saved, none, now = Demo.now) }
            save(page(), "store/screenshots/${if (lang == "en") "" else "el/"}${i + 1}.png")
        }
        for (lang in listOf("en", "el")) for (i in 5..6) {
            show(lang, false, 1f) {
                androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp)) {
                        if (i == 5) OutageCard(Demo.saved.outages, Demo.now, none)
                        else WatchCard(Demo.saved.copy(remote = "abc.myfritz.net:49317", project = "my-home"), PushUi(key = true), none)
                    }
                }
            }
            save(page(), "store/screenshots/${if (lang == "en") "" else "el/"}$i.png")
        }
    }

    @Test fun choosingDevicesAndPausing() {
        var favs = Demo.saved.favourites
        var paused: Pair<String, Int>? = null
        val a = object : Actions {
            override fun setFavourites(change: (List<Favourite>) -> List<Favourite>) { favs = change(favs) }
            override fun pause(host: Host, minutes: Int) { paused = host.name to minutes }
        }
        show("en", false, 1f) { AppScreen(Tab.HOME, {}, Demo.state.copy(waking = emptyMap()), Demo.saved, a, now = Demo.now) }
        rule.onNodeWithText("Change devices").performScrollTo().performClick(); settle()
        save(dialog(), "app/build/layout/choose.png")
        rule.onNodeWithContentDescription("Move Home server up").performClick(); settle()
        rule.onNodeWithText("Playstation").performScrollTo().performClick(); settle()
        rule.onNodeWithText("Save").performClick(); settle()
        assertEquals(listOf("Home server", "Office PC", "Laptop", "Playstation"), favs.map { it.name })
        show("en", false, 1f) { AppScreen(Tab.DEVICES, {}, Demo.state, Demo.saved, a, now = Demo.now) }
        rule.onNodeWithContentDescription("Pause internet: Tablet").performClick(); settle()
        save(dialog(), "app/build/layout/pause.png")
        rule.onNodeWithText("1 hour").performClick(); settle()
        assertEquals("Tablet" to 60, paused)
    }

    @Test fun withoutFritzBox() {
        var favs = Demo.saved.favourites.mapIndexed { i, f -> if (i < 2) f.copy(ip = "192.168.1.2$i") else f }
        val a = object : Actions { override fun setFavourites(change: (List<Favourite>) -> List<Favourite>) { favs = change(favs) } }
        val s = Demo.saved.copy(settings = Settings(fritz = false), favourites = favs)
        val st = State(local = Demo.hosts.take(2))
        for (lang in listOf("en", "el")) for (dark in listOf(false, true)) {
            val t = "app/build/layout/$lang-${if (dark) "dark" else "light"}-local"
            show(lang, dark, 1.3f) { AppScreen(Tab.HOME, {}, st, s, a, now = Demo.now) }; save(page(), "$t.png")
            show(lang, dark, 1.3f) { AppScreen(Tab.SETTINGS, {}, st, s, a, now = Demo.now) }; save(page(), "$t-settings.png")
            show(lang, dark, 1.3f) { AppScreen(Tab.HOME, {}, st.copy(localWifi = false), s.copy(favourites = emptyList()), a, now = Demo.now) }; save(page(), "$t-empty.png")
        }
        show("en", false, 1f) { AppScreen(Tab.ROUTER, {}, st, s, a, now = Demo.now) } // any other tab falls back to this screen
        rule.onNodeWithText("Router").assertDoesNotExist()
        rule.onNodeWithContentDescription("Edit Home server").performClick(); settle()
        save(dialog(), "app/build/layout/device.png")
        rule.onNodeWithText("Put first").performClick(); settle()
        assertEquals("Home server", favs.first().name)
        rule.onNodeWithText("Add device").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); settle()
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithText("Name").performTextInput("NAS"); settle()
        rule.onNodeWithText("MAC").performTextInput("02-00-5e-00-00-aa"); settle()
        rule.onNodeWithText("Save").performClick(); settle()
        assertEquals(Favourite("02:00:5E:00:00:AA", "NAS"), favs.last())
    }

    @Test fun firebaseFile() {
        fun file(pkg: String) = """{"project_info":{"project_number":"123","project_id":"my-home-1"},"client":[{"client_info":{"mobilesdk_app_id":"1:9:android:x","android_client_info":{"package_name":"other.app"}},"api_key":[{"current_key":"no"}]},{"client_info":{"mobilesdk_app_id":"1:123:android:ab","android_client_info":{"package_name":"$pkg"}},"api_key":[{"current_key":"AIza"}]}]}"""
        val me = "com.polemarxos.routercaptain"
        val c = FirebaseConfig.parse(file(me), me)
        assertEquals(FirebaseConfig("my-home-1", "1:123:android:ab", "AIza", "123"), c); assertEquals(c, FirebaseConfig.saved(c.json())); assertEquals(null, FirebaseConfig.saved(null))
        fun problem(s: String) = org.junit.Assert.assertThrows(FirebaseConfig.Wrong::class.java) { FirebaseConfig.parse(s, me) }.problem
        assertEquals(FirebaseConfig.Problem.OTHER_APP, problem(file("x.y"))); assertEquals(FirebaseConfig.Problem.NOT_JSON, problem("hello")); assertEquals(FirebaseConfig.Problem.NOT_JSON, problem("{}"))
        assertEquals(FirebaseConfig.Problem.SERVER_KEY, problem("""{"type":"service_account","private_key":"x"}"""))
        val key = """{"type":"service_account","project_id":"my-home-1","client_email":"x@y.z","private_key":"-----BEGIN\nabc/+=\n","client_id":"7"}"""
        val sent = org.json.JSONObject(String(java.util.Base64.getDecoder().decode(ServerKey.parse(key, "my-home-1"))))
        assertEquals("-----BEGIN\nabc/+=\n", sent.getString("private_key")); assertEquals(4, sent.length())
        fun keyProblem(s: String) = org.junit.Assert.assertThrows(FirebaseConfig.Wrong::class.java) { ServerKey.parse(s, "my-home-1") }.problem
        assertEquals(FirebaseConfig.Problem.PHONE_FILE, keyProblem(file(me))); assertEquals(FirebaseConfig.Problem.NOT_KEY, keyProblem("x"))
        assertEquals(FirebaseConfig.Problem.OTHER_PROJECT, keyProblem(key.replace("my-home-1", "other-1")))
        // Without a project of the user, Firebase must not start at all.
        assertEquals(0, com.google.firebase.FirebaseApp.getApps(rule.activity).size)
        for ((n, p) in listOf("new" to PushUi(error = R.string.watch_err_key), "key" to PushUi(keyError = R.string.watch_err_phone), "done" to PushUi(key = true))) {
            show("el", false, 1.3f) { WatchCard(Demo.saved.copy(remote = "abc.myfritz.net:49317", project = if (n != "new") "my-home-1" else ""), p, Actions.None) }
            save(rule.activity.findViewById<View>(android.R.id.content), "app/build/layout/push-$n.png")
        }
    }

    @Test fun fritzOs() {
        val f = Demo.state.firmware!!
        val cases = listOf("found" to Demo.state.copy(firmware = f.copy(update = "154.08.21")), "newest" to Demo.state, "running" to Demo.state.copy(osCheck = OsCheck.RUNNING), "failed" to Demo.state.copy(osCheck = OsCheck.FAILED), "unsure" to Demo.state.copy(osCheck = OsCheck.UNSURE))
        for ((n, st) in cases) {
            show("el", false, 1.3f) { AppScreen(Tab.ROUTER, {}, st.copy(line = null, traffic = null), Demo.saved.copy(outages = OutageLog(), osChecked = Demo.now - 7_200_000), Actions.None, now = Demo.now) }
            save(page(), "app/build/layout/os-$n.png")
        }
    }

    @Test fun logCanBeCopied() {
        var copied = 0
        val a = object : Actions { override fun copyLog() { copied++ } }
        DebugLog.log("a line")
        show("en", false, 1.3f) { AppScreen(Tab.SETTINGS, {}, Demo.state, Demo.saved, a, now = Demo.now) }
        // Not performScrollTo: it waits for a scroll that never ends while the test clock stands still.
        rule.onNodeWithText("Error log").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); settle()
        save(dialog(), "app/build/layout/log.png")
        rule.onNodeWithText("Copy").performClick(); settle()
        assertEquals(1, copied)
    }

    @Test fun qrCanBeRead() {
        val text = Text.wifiQr("Σπίτι; Guests", "a\\b:c")
        val small = qr(text).asAndroidBitmap()
        val s = 8; val m = 40; val w = small.width * s + 2 * m
        val px = IntArray(w * w) { i -> val x = (i % w - m).floorDiv(s); val y = (i / w - m).floorDiv(s); if (x in 0 until small.width && y in 0 until small.height) small.getPixel(x, y) else -1 }
        assertEquals(text, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, w, px)))).text)
    }

    @Test fun anotherRouterNeverGetsTheLogin() {
        val fake = FakeBox()
        val l = com.polemarxos.routercaptain.net.Login("127.0.0.1", fake.user, fake.password, "uuid:box-1", fake.port)
        assertEquals(5, com.polemarxos.routercaptain.net.Route.box(rule.activity, l).hosts().size)
        fake.log.clear()
        org.junit.Assert.assertThrows(com.polemarxos.routercaptain.net.Unreachable::class.java) {
            com.polemarxos.routercaptain.net.Route.box(rule.activity, l.copy(udn = "uuid:my-own-box"))
        }
        assertEquals(emptyList<String>(), fake.log)
        // Without the home Wi-Fi the internet address is used, and only that box gets the login.
        val away = FakeBox(tls = "box")
        val pin = com.polemarxos.routercaptain.net.Tls.read("127.0.0.1", away.port, javax.net.SocketFactory.getDefault())!!
        val r = com.polemarxos.routercaptain.net.Login("", away.user, away.password, "uuid:box-1", remote = "localhost:${away.port}", pins = setOf(pin))
        org.junit.Assert.assertTrue(com.polemarxos.routercaptain.net.Route.box(rule.activity, r).outside)
        assertEquals(null, com.polemarxos.routercaptain.net.Route.address("8.8.8.8", null))
        // A name that leads to the internet (or nowhere) is not used.
        assertEquals(null, com.polemarxos.routercaptain.net.Route.address("fritz.box.invalid", null))
    }

    @Test fun widget() {
        Prefs.setFavourites { Demo.saved.favourites }
        for (dark in listOf(false, true)) {
            val ctx = local("el", dark, 1f)
            val frame = FrameLayout(ctx)
            frame.addView(WakeWidget.views(ctx).apply(ctx, frame))
            frame.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
            frame.layout(0, 0, 400, 400)
            save(frame, "app/build/layout/widget-$dark.png")
        }
        Prefs.setFavourites { emptyList() }
    }
}
