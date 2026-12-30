package com.polemarxos.routercaptain

import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.polemarxos.routercaptain.core.BoxError
import com.polemarxos.routercaptain.core.FirebaseConfig
import com.polemarxos.routercaptain.core.ServerKey
import com.polemarxos.routercaptain.core.Host
import com.polemarxos.routercaptain.core.Text
import com.polemarxos.routercaptain.data.DebugLog
import com.polemarxos.routercaptain.data.Favourite
import com.polemarxos.routercaptain.data.Prefs
import com.polemarxos.routercaptain.net.LoginError
import com.polemarxos.routercaptain.net.NeedsConfirm
import com.polemarxos.routercaptain.net.Route
import com.polemarxos.routercaptain.net.Route.Step
import com.polemarxos.routercaptain.net.Unreachable
import com.polemarxos.routercaptain.net.Untrusted
import com.polemarxos.routercaptain.push.Push
import com.polemarxos.routercaptain.ui.*
import com.polemarxos.routercaptain.update.Updater
import com.polemarxos.routercaptain.widget.WakeWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity(), Actions {
    private var tab by mutableStateOf(Tab.HOME)
    private var loginUi by mutableStateOf(LoginUi())
    private var confirmUi by mutableStateOf<ConfirmUi?>(null)
    private var host by mutableStateOf("")
    private var remote by mutableStateOf("")
    private var outsideUi by mutableStateOf(OutsideUi())
    private var pushUi by mutableStateOf(PushUi(key = Push.serverKey != null))
    private var now by mutableLongStateOf(System.currentTimeMillis())
    private var confirmJob: Job? = null
    private val snackbar = SnackbarHostState()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("tab")?.let { t -> tab = Tab.entries.firstOrNull { it.name == t } ?: Tab.HOME }
        readLogin()
        loginUi = LoginUi(Route.wifi(this)?.gateway?.takeIf { Text.isHome(it) } ?: "fritz.box")
        UpdateUi.onDownload = { downloadUpdate(it) }
        setContent {
            val settings by Prefs.settings.collectAsState()
            val favs by Prefs.favourites.collectAsState()
            val pauses by Prefs.pauses.collectAsState()
            val guestOff by Prefs.guestOff.collectAsState()
            val wakes by Prefs.wakes.collectAsState()
            val outages by Prefs.outages.collectAsState()
            val firebase by Prefs.firebase.collectAsState()
            val osChecked by Prefs.osChecked.collectAsState()
            val state by Captain.state.collectAsState()
            CaptainTheme(settings.theme, settings.dynamicColor) {
                AppScreen(
                    tab, { tab = it }, state,
                    Saved(settings, favs, pauses, guestOff, host, remote, AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore('-'), BuildConfig.VERSION_NAME, wakes, outages, firebase?.project.orEmpty(), osChecked),
                    this, loginUi, confirmUi, outsideUi, pushUi, snackbar, now,
                )
            }
        }
        // Talks to the box only while the app is on the screen.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Captain.refresh()
                var tick = 0
                launch { snapshotFlow { tab }.collect { if (it == Tab.ROUTER && Captain.state.value.link == Link.OK) Captain.refreshTraffic() } }
                while (true) {
                    delay(5_000)
                    now = System.currentTimeMillis()
                    val s = Captain.state.value
                    tick++
                    if (!Prefs.settings.value.fritz) {
                        if (tick % 2 == 0 && tab != Tab.SETTINGS) Captain.refreshLocal()
                        continue
                    }
                    if (s.link == Link.LOGGED_OUT || s.link == Link.BAD_LOGIN) continue
                    if (s.restartingUntil > now || s.link == Link.AWAY) {
                        if (tick % 4 == 0) Captain.refresh()
                    } else if (s.link == Link.OK) {
                        if (tab == Tab.ROUTER) Captain.refreshTraffic()
                        if (tick % 4 == 0 && tab == Tab.HOME) Captain.refreshHosts(false)
                        if (tick % (if (s.outside) 12 else 4) == 0 && tab == Tab.DEVICES) Captain.refreshHosts()
                    }
                }
            }
        }
        if (savedInstanceState == null) autoCheckUpdate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("tab", tab.name)
    }

    override fun onResume() {
        super.onResume()
        checkMuted()
    }

    private fun say(id: Int) { lifecycleScope.launch { snackbar.showSnackbar(getString(id)) } }

    override fun login(host: String, user: String, password: String) {
        val plain = host.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore('#')
        val h = if (Text.isHome(plain)) plain else Text.outside(host)
        if (h == null) { loginUi = loginUi.copy(error = R.string.err_address); return }
        loginUi = loginUi.copy(host = h, busy = true, error = null)
        lifecycleScope.launch {
            loginUi = try {
                Captain.login(h, user, password)
                readLogin()
                tab = Tab.HOME
                Captain.refresh()
                loginUi.copy(busy = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.error("login", e)
                val vpn = e is Unreachable && e !is Untrusted && Text.isHome(h) && Route.vpnActive(this@MainActivity)
                val text = when {
                    e is LoginError -> if (e.outside) R.string.err_login_outside else R.string.err_login
                    e is Untrusted -> R.string.untrusted_text
                    vpn -> R.string.away_vpn
                    e is Unreachable -> if (Text.isHome(h)) R.string.err_unreachable else R.string.err_unreachable_outside
                    e is BoxError && e.code == 606 -> R.string.no_rights_text
                    else -> R.string.err_not_fritz
                }
                loginUi.copy(busy = false, error = text, vpn = vpn)
            }
        }
    }

    override fun logout() {
        Captain.logout()
        readLogin()
        outsideUi = OutsideUi()
        loginUi = loginUi.copy(error = null, busy = false)
    }

    private fun readLogin() {
        val l = Prefs.login()
        host = l?.host.orEmpty()
        remote = l?.remote.orEmpty()
    }

    override fun setOutside(address: String) {
        outsideUi = OutsideUi(busy = true)
        lifecycleScope.launch {
            outsideUi = try {
                val r = Captain.setOutside(address)
                val text = when {
                    r.step == Step.DONE -> R.string.outside_works
                    r.missingRight -> R.string.no_outside_text
                    r.step == Step.NAME -> R.string.fail_name
                    r.step == Step.PORT -> R.string.outside_saved
                    r.step == Step.CERTIFICATE -> R.string.untrusted_text
                    r.step == Step.LOGIN -> R.string.err_login_outside
                    else -> R.string.fail_commands
                }
                if (address.isEmpty()) OutsideUi() else OutsideUi(false, text, r.step == Step.DONE, r.step, r.detail)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.error("internet address", e)
                OutsideUi(result = R.string.err_change)
            }
            readLogin()
            if (address.isNotEmpty() && Captain.state.value.link != Link.OK) Captain.refresh()
        }
    }

    override fun refresh() { lifecycleScope.launch { Route.forget(); Captain.refresh() } }

    override fun wake(mac: String) = Captain.wake(mac)

    override fun setFavourites(change: (List<Favourite>) -> List<Favourite>) {
        Prefs.setFavourites(change)
        WakeWidget.refresh(this)
        if (!Prefs.settings.value.fritz) lifecycleScope.launch { Captain.refreshLocal() }
    }

    override fun setFritz(on: Boolean) {
        Prefs.update { it.copy(fritz = on) }
        DebugLog.log("FRITZ!Box support ${if (on) "on" else "off"}")
        if (on && Prefs.login() == null) tab = Tab.HOME
        lifecycleScope.launch { Captain.refresh() }
    }

    /** Runs a change; when the box wants a button press first, shows that and repeats it. */
    private fun change(done: Int?, afterConfirm: suspend () -> Unit = { Captain.refresh() }, f: suspend () -> Unit) {
        confirmJob = lifecycleScope.launch {
            try {
                try {
                    f()
                } catch (e: NeedsConfirm) {
                    confirmUi = ConfirmUi.Waiting(null)
                    val end = Captain.confirm(e) { m ->
                        confirmUi = ConfirmUi.Waiting(m.split(',').firstOrNull { it.startsWith("dtmf;") }?.substringAfter(';'))
                    }
                    if (end != null) { confirmUi = ConfirmUi.Failed; return@launch }
                    confirmUi = null
                    afterConfirm()
                }
                if (done != null) say(done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.error("change", e)
                if (confirmUi != null) confirmUi = ConfirmUi.Failed
                else say(
                    when {
                        e is Untrusted -> R.string.untrusted
                        e is Unreachable -> R.string.away
                        e is LoginError -> if (e.outside) R.string.no_outside else R.string.bad_login
                        e is BoxError && e.code == 606 -> R.string.no_rights_text
                        e is BoxError && e.code == 880 -> R.string.err_cannot_pause
                        e is BoxError && e.code == 867 -> R.string.err_confirm_blocked
                        else -> R.string.err_change
                    }
                )
            }
        }
    }

    override fun closeConfirm() {
        confirmJob?.cancel()
        confirmUi = null
    }

    override fun pause(host: Host, minutes: Int) {
        val until = if (minutes == 0) 0L else System.currentTimeMillis() + minutes * 60_000L
        change(null) { Captain.pause(host, until) }
    }

    override fun resume(host: Host) = change(null) { Captain.resume(host.mac) }

    override fun setGuest(on: Boolean, hours: Int) =
        change(null) { Captain.setGuest(on, if (on && hours > 0) System.currentTimeMillis() + hours * 3_600_000L else 0) }

    override fun reboot() = change(null, { Captain.rebootStarted() }) { Captain.reboot(); now = System.currentTimeMillis() }

    override fun reconnect() = change(null) {
        val r = Captain.reconnect()
        say(when (r) { true -> R.string.new_ip_done; false -> R.string.new_ip_same; null -> R.string.new_ip_wait })
    }

    override fun copyPassword(text: String) {
        val clip = ClipData.newPlainText("Wi-Fi", text)
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) say(R.string.copied)
    }

    override fun updateSettings(change: (com.polemarxos.routercaptain.data.Settings) -> com.polemarxos.routercaptain.data.Settings) = Prefs.update(change)

    override fun setLanguage(tag: String) = AppCompatDelegate.setApplicationLocales(
        if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag)
    )

    override fun addWidget() {
        val m = AppWidgetManager.getInstance(this)
        if (!m.isRequestPinAppWidgetSupported || !m.requestPinAppWidget(ComponentName(this, WakeWidget::class.java), null, null)) say(R.string.widget_manual)
    }

    override fun openVpn() {
        val aspida = packageManager.getLaunchIntentForPackage("com.polemarxos.aspida")
        if (aspida == null || !openSafely(aspida)) openSafely(Intent(Settings.ACTION_VPN_SETTINGS))
    }

    private fun logText() =
        "RouterCaptain ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL} · ${Captain.state.value.firmware?.let { it.model + " " + it.version }.orEmpty()}\n\n" + DebugLog.text()

    override fun copyText(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("RouterCaptain", text))
        android.widget.Toast.makeText(this, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun copyLog() {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("RouterCaptain log", logText()))
        android.widget.Toast.makeText(this, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun shareLog() {
        val f = File(File(cacheDir, "export").apply { mkdirs() }, "RouterCaptain-log.txt")
        f.writeText(logText())
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        openSafely(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
    }

    override fun clearLog() = DebugLog.clear()
    override fun copyWatchCommand() {
        val c = Prefs.firebase.value ?: return
        val key = Push.serverKey ?: return
        val clip = ClipData.newPlainText("RouterCaptain", Text.watchCommand(remote, Prefs.watchTopic(), c.project, resources.configuration.locales[0].language == "el", key))
        // Android then hides the text in its clipboard preview. The name is a constant only since Android 13.
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        android.widget.Toast.makeText(this, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
    }

    private val pickFirebase = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) useFirebase(uri) }
    private val pickKey = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) useServerKey(uri) }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { checkMuted() }

    private fun checkMuted() { pushUi = pushUi.copy(muted = !NotificationManagerCompat.from(this).areNotificationsEnabled()) }

    // Some file apps give .json another type, so every file can be picked and its content is checked.
    override fun loadFirebase() { runCatching { pickFirebase.launch(arrayOf("*/*")) } }

    override fun loadServerKey() { runCatching { pickKey.launch(arrayOf("*/*")) } }

    private suspend fun readFile(uri: Uri): String = withContext(Dispatchers.IO) {
        contentResolver.openInputStream(uri)!!.use { s -> ByteArray(200_000).let { b -> var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; String(b, 0, n) } }
    }

    private fun useServerKey(uri: Uri) {
        val c = Prefs.firebase.value ?: return
        lifecycleScope.launch {
            Push.serverKey = null
            val error = try {
                Push.serverKey = ServerKey.parse(readFile(uri), c.project)
                null
            } catch (e: FirebaseConfig.Wrong) {
                when (e.problem) {
                    FirebaseConfig.Problem.PHONE_FILE -> R.string.watch_err_phone
                    FirebaseConfig.Problem.OTHER_PROJECT -> R.string.watch_err_project
                    else -> R.string.watch_err_nokey
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.log("server key: ${e.javaClass.simpleName}")
                R.string.watch_err_nokey
            }
            pushUi = pushUi.copy(key = Push.serverKey != null, keyError = error)
        }
    }

    private fun useFirebase(uri: Uri) {
        pushUi = PushUi(busy = true)
        lifecycleScope.launch {
            pushUi = try {
                val text = readFile(uri)
                Push.connect(applicationContext, FirebaseConfig.parse(text, packageName))
                PushUi()
            } catch (e: FirebaseConfig.Wrong) {
                PushUi(error = when (e.problem) {
                    FirebaseConfig.Problem.SERVER_KEY -> R.string.watch_err_key
                    FirebaseConfig.Problem.OTHER_APP -> R.string.watch_err_app
                    else -> R.string.watch_err_file
                })
            } catch (e: Exception) {
                if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                DebugLog.error("firebase", e)
                PushUi(error = R.string.watch_err_google)
            }
            checkMuted()
            if (pushUi.error == null && pushUi.muted && Build.VERSION.SDK_INT >= 33) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun removeFirebase() {
        pushUi = PushUi(busy = true)
        lifecycleScope.launch { Push.disconnect(applicationContext); pushUi = PushUi() }
    }

    override fun openWatchGuide() { openSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Updater.REPO}/tree/main/server"))) }

    override fun openGitHub() { openSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Updater.REPO}"))) }
    override fun openWebsite() { openSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://polemarxos.github.io"))) }

    private fun openSafely(i: Intent) = try { startActivity(i); true } catch (e: Exception) { false }

    // ---- Updates of the app itself ----

    private fun autoCheckUpdate() {
        val t = System.currentTimeMillis()
        if (!Prefs.settings.value.autoUpdate || !Updater.autoCheckDue(Prefs.lastUpdateCheck(), t)) return
        lifecycleScope.launch {
            val r = try { Updater.check().also { Prefs.setLastUpdateCheck(t) } } catch (e: Exception) { null }
            if (r != null && UpdateUi.state == null) UpdateUi.state = UpdateState.Available(r)
        }
    }

    override fun checkOs() { lifecycleScope.launch { Captain.checkOs(true) } }

    override fun checkUpdate() {
        UpdateUi.state = UpdateState.Checking
        lifecycleScope.launch {
            UpdateUi.state = try {
                Updater.check()?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
            } catch (e: Exception) {
                UpdateState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun downloadUpdate(r: Updater.Release) {
        if (!Updater.canInstall(this)) { openSafely(Updater.allowInstallIntent(this)); return }
        UpdateUi.state = UpdateState.Downloading(0f)
        lifecycleScope.launch {
            try {
                val apk = Updater.download(this@MainActivity, r) { UpdateUi.state = UpdateState.Downloading(it) }
                UpdateUi.state = null
                Updater.install(this@MainActivity, apk)
            } catch (e: Exception) {
                DebugLog.error("update download", e)
                UpdateUi.state = UpdateState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}
