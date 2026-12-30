<p align="center"><img src="docs/icon.png" width="128" alt="RouterCaptain icon"></p>

# RouterCaptain for FRITZ!Box

An Android companion for the FRITZ!Box: the everyday things with one tap, without searching through menus. Independent app, not made by FRITZ!.

<p align="center">
  <img src="store/screenshots/1.png" width="160">
  <img src="store/screenshots/2.png" width="160">
  <img src="store/screenshots/3.png" width="160">
  <img src="store/screenshots/4.png" width="160">
  <img src="store/screenshots/5.png" width="160">
  <img src="store/screenshots/6.png" width="160">
</p>

## Features
- **Wake on LAN**: one big button per device you choose. The FRITZ!Box sends the wake-up itself, and the app shows whether the device is on and whether its Wake on LAN has worked
- **Widget** with up to four devices and a **Quick Settings tile** for the first one
- **Devices**: everything the FRITZ!Box knows, connected or not
- **Pause the internet** of a device for 30 minutes, 1 or 3 hours, or until you bring it back
- **Guest Wi-Fi**: on and off, QR code, password, automatic switch-off after 2, 4 or 8 hours
- **From anywhere**: with your MyFRITZ! address every button also works away from home, without a VPN
- **Router**: internet state, public IP, line speed, live traffic, FRITZ!OS version with a check for updates, new IP, restart
- **Without a FRITZ!Box**: turn off FRITZ!Box support and the app is a plain Wake on LAN app for any router, on the home Wi-Fi only
- **Internet outages**: when, how long and why, read from the FRITZ!Box's own event log when you open the app. No background work
- **Alert when the internet is down**: a notification on your phone, sent by a small program on your own server. The app gives you one command that installs it, see [below](#alert-when-the-internet-is-down)
- If the FRITZ!Box wants a change confirmed at the box, the app says so and carries on after the button press
- Greek and English, light and dark theme, error log, looks for new versions by itself and installs them from GitHub Releases

## Set up the FRITZ!Box
1. System → FRITZ!Box Users: create a separate user for this app
2. Give that user the right “FRITZ!Box Settings”
3. Home Network → Network → Network Settings: allow access for applications

To use it away from home as well:

4. Internet → Permit Access → FRITZ!Box Services: turn on internet access over HTTPS
5. System → FRITZ!Box Users: allow that user access from the internet, with a strong password
6. In the app: Settings → From anywhere, while you are on the home Wi-Fi

## Alert when the internet is down
When the line at home is down, nothing at home can send a message. [RouterCaptain Watch](server/README.md) runs on a Linux server outside your home, looks once a minute whether your FRITZ!Box answers and notifies your phone through your own free Firebase project. Nothing runs on the phone for it.

1. Create a project at [console.firebase.google.com](https://console.firebase.google.com) and add an Android app with the package name `com.polemarxos.routercaptain`
2. In RouterCaptain: Settings → Alert when the internet is down. Choose `google-services.json`, then the private key from Project settings → Service accounts
3. Press **Copy command** and paste it into your server. It installs the program and sends a test notification

All steps with solutions for common problems: [English](server/README.md), [Ελληνικά](server/README.el.md). Everything else in the app works without a server and without Firebase.

## Security
- The password is encrypted with a key in the phone's Keystore and is never sent as text (digest login)
- Your Firebase project's settings stay on the phone. The server's private key is never saved in the app, it is only put into the command you copy
- From outside only HTTPS is used, and only with a certificate that Android trusts or whose key the app has read from your box inside the home network
- The box's identity is saved at the first login; another router at the same address does not get the login
- `fritz.box` counts only when it leads to a home address
- Inside the home network the FRITZ!Box interface uses plain HTTP, so other data (such as the guest password) is protected by the Wi-Fi encryption only

## Limits
- The device must support Wake on LAN and have it turned on (BIOS and system). A cable works best
- Timers run on the phone. If it cannot reach the FRITZ!Box at that time, they are done as soon as it can
- The MyFRITZ! address needs a public IPv4 or IPv6 address from your provider
- A change that the FRITZ!Box wants confirmed at the box cannot be confirmed from far away
- A VPN into the home network works too
- If another VPN on the phone blocks the home network, let RouterCaptain skip that VPN

## Download
Get `RouterCaptain.apk` from [Releases](https://github.com/polemarxos/RouterCaptain/releases). Needs Android 10 or newer. After that the app finds new versions by itself, or press Settings → Check for updates.

## Build
```
./gradlew testDebugUnitTest lintDebug assembleRelease
./gradlew testDebugUnitTest -Pscreenshots    # pictures in store/screenshots and app/build/layout
python3 -m unittest server/test_watch.py     # the server program
```
Kotlin + Jetpack Compose. The tests run against a fake FRITZ!Box that checks the login for real. The signing key is not in the repository; without it the APK is signed with your own debug key.

More apps: [polemarxos.github.io](https://polemarxos.github.io)
