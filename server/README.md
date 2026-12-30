# RouterCaptain Watch

[Οδηγίες στα ελληνικά](README.el.md)

Tells your phone when the internet at home is down, and when it is back. Nothing runs on the phone for it.

When the line at home is down, nothing at home can send a message. So a small program on a server **outside** your home looks once a minute whether your router still answers. After three failures in a row it sends a notification through Google's Firebase, to the RouterCaptain app.

Everyone uses their **own** Firebase project. It is free, and nobody else can send you messages or see yours.

## What you need
- The RouterCaptain app, already connected over your MyFRITZ! address (Settings → *From anywhere*)
- A Linux server that is always on and not in your home, with systemd 247 or newer, Python 3.8 or newer and openssl. Ubuntu 22.04 and Debian 11 or newer have all of it. The smallest server is enough
- A Google account, and Google Play services on the phone

You will download **two files** from Firebase. Do not mix them up:

| File | Goes to | Secret? |
|---|---|---|
| `google-services.json` | the phone | no |
| `…-firebase-adminsdk-….json` (private key) | the server, through the app's command | **yes** |

## 1. Create the Firebase project
1. Open [console.firebase.google.com](https://console.firebase.google.com) and create a new project, for example `my-home`. Use one only for this
2. Google Analytics is not needed, turn it off

## 2. Load the project in the app
1. In the project, add an **Android** app
2. Package name, exactly: `com.polemarxos.routercaptain`. Leave the other fields empty
3. Download `google-services.json`. Skip the remaining steps there, they are for programmers
4. Get the file onto your phone
5. RouterCaptain → Settings → *Alert when the internet is down* → **Choose file**. It should say that it is connected to your project. Allow notifications when asked

<img src="../store/screenshots/6.png" width="240">

## 3. Get the key for the server
1. In Firebase: the gear → **Project settings** → **Service accounts** → **Generate new private key** → **Generate key**. A file is downloaded
2. In the app, step 2: **Choose file** and pick it. The app does not save it, it only puts it into the command

Whoever has this file can send notifications through your project. Never put it on GitHub or in a chat, and delete the download when you are done.

## 4. Install on the server
In the app press **Copy command**, paste it into the terminal of your server and press Enter. It installs the program and sends you a test notification.

The command contains the key and your address, so do not share it. It starts with a space so that Ubuntu and Debian leave it out of the history.

## Commands
```
sudo routercaptain-watch status    # what it sees now
sudo routercaptain-watch test      # sends a test notification
sudo routercaptain-watch install   # change something: --address, --lang, --key
sudo routercaptain-watch update    # gets the newest version, keeps the settings
sudo routercaptain-watch remove    # removes everything, the key too
journalctl -u routercaptain-watch  # its log
```
It never updates by itself, only when you run `update`. If the new version does not start, the old one comes back.

## If something does not work
| What you see | What to do |
|---|---|
| *Your router does not answer from here* | Check the address and port, and that internet access over HTTPS is on in the FRITZ!Box. If your home has only IPv6, the server needs IPv6 too |
| *Both must be the same* | The key and `google-services.json` come from two different projects. Download both from the same one |
| *Google answered 403* | Project settings → Cloud Messaging: the *Firebase Cloud Messaging API (V1)* must be enabled |
| *Google answered 400* or *401* | The key was deleted in Firebase, or the clock of the server is wrong (`timedatectl`). Generate a new key, choose it in the app and run the new command |
| *routercaptain-watch: command not found* | The program is not installed yet. Run the command from the app first |
| *Cannot ask here* or *Missing: Firebase private key* | The command came from version 1.5.0 or was copied without the key. Update the app and copy it again |
| *systemd … is too old* | The server needs Ubuntu 22.04, Debian 11 or newer |
| Google took the message, but nothing arrives | Allow notifications for the app. A new channel can take a few minutes, so try again. Check that the command came from this phone |
| The app says the file is for another app | The package name in Firebase is not `com.polemarxos.routercaptain` |

## Good to know
- **It never signs in to your router.** It opens a connection, sees that something answers and closes it. It does not know your password
- Address, channel and key are in `/etc/routercaptain-watch.conf` and `/etc/routercaptain-watch-firebase.json`, readable by root alone, and never in the log
- The notification passes through Google and says only that the internet is down or back, and for how long. Your address is not sent
- If the server itself has no internet, it says nothing about your home and sends what it missed later
- It cannot tell a dead line from a power cut or a hung router
- On your home Wi-Fi the notification arrives only when the phone switches to mobile data
- If the key ever leaks, delete it in the Google Cloud console under *Service accounts* and make a new one

## Tests
```
python3 -m unittest server/test_watch.py
```
