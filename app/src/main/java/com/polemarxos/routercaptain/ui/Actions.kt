package com.polemarxos.routercaptain.ui

import com.polemarxos.routercaptain.core.Host
import com.polemarxos.routercaptain.data.Favourite
import com.polemarxos.routercaptain.data.Settings

enum class Tab { HOME, DEVICES, GUEST, ROUTER, SETTINGS }

/** The "From anywhere" card: busy, and what came out of the last try. */
data class OutsideUi(val busy: Boolean = false, val result: Int? = null, val good: Boolean = false,
    /** How far the last try got, and the technical reason. */
    val step: com.polemarxos.routercaptain.net.Route.Step? = null, val detail: String = "",
)

/** The alert card: busy, and why the last try failed. */
data class PushUi(val busy: Boolean = false, val error: Int? = null, val muted: Boolean = false, val key: Boolean = false, val keyError: Int? = null)

/** What the login screen shows. */
data class LoginUi(val host: String = "fritz.box", val busy: Boolean = false, val error: Int? = null, val vpn: Boolean = false)

sealed interface ConfirmUi {
    /** [dial] is a code to dial on a phone of the box, when it offers one. */
    data class Waiting(val dial: String?) : ConfirmUi
    data object Failed : ConfirmUi
}

interface Actions {
    fun login(host: String, user: String, password: String) {}
    fun logout() {}
    fun refresh() {}
    fun wake(mac: String) {}
    fun setFavourites(change: (List<Favourite>) -> List<Favourite>) {}
    fun pause(host: Host, minutes: Int) {}
    fun resume(host: Host) {}
    fun setGuest(on: Boolean, hours: Int) {}
    fun copyPassword(text: String) {}
    fun copyText(text: String) {}
    fun reboot() {}
    fun checkOs() {}
    fun reconnect() {}
    fun closeConfirm() {}
    fun updateSettings(change: (Settings) -> Settings) {}
    fun setLanguage(tag: String) {}
    fun addWidget() {}
    fun setOutside(address: String) {}
    fun setFritz(on: Boolean) {}
    fun copyWatchCommand() {}
    fun loadFirebase() {}
    fun removeFirebase() {}
    fun loadServerKey() {}
    fun openWatchGuide() {}
    fun openVpn() {}
    fun checkUpdate() {}
    fun copyLog() {}
    fun shareLog() {}
    fun clearLog() {}
    fun openGitHub() {}
    fun openWebsite() {}

    object None : Actions
}
