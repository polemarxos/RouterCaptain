# Changes

## 1.7.1
- The app looks for a new FRITZ!OS only when you press the button on the Router screen, no longer by itself once a day

## 1.7.0
- FRITZ!OS updates: the app asks the FRITZ!Box to look for a new version, once a day when you open the app or with the button on the Router screen. A dot on the Router tab shows when there is one

## 1.6.0
- Alerts: choose the server key in the app as well, and it copies one finished command that installs the server program and sends a test. The key is not saved on the phone

## 1.5.0
- Alert when the internet at home is down: RouterCaptain Watch, a small program for your own server (folder `server`), sends it through your own Firebase project. The app reads `google-services.json` and gives you the finished install command. Nothing runs on the phone
- The server program updates itself with `sudo routercaptain-watch update`

## 1.3.0
- Internet outages: when the line was down, for how long and why, with totals for 7 and 30 days and a copy for your provider. The app reads them from the event log that the FRITZ!Box keeps by itself, so nothing runs in the background. It works from outside too

## 1.2.0
- FRITZ!Box support can be turned off in Settings: the app then shows only Wake on LAN, sent by the phone itself on the home Wi-Fi
- Each device to wake shows whether Wake on LAN works: when it last woke up, that it did not, or not tried yet
- Traffic: all lines of the FRITZ!Box are counted, compared with its byte counters, and shown in Mbit/s and MB/s with the highest value
- Fixed: old numbers and states no longer stay on the screen when the connection is lost
- Fixed: from outside, devices are not shown as disconnected while the list is still loading, and pauses made elsewhere are noticed
- Fixed: "Internet works" could show the wrong connection on some boxes
- Fixed: a guest Wi-Fi timer no longer stays set after the network was switched off elsewhere
- "New IP" says whether the address really changed
- Clearer names: IP from the provider, speed of the WAN socket, access profiles, Wi-Fi switched off

## 1.1.2
- Fixed: away from home the app stopped at the device list, because some FRITZ!Boxes do not hand out that file over the internet. The devices are now asked one by one
- From outside the devices to wake appear first, the full list follows
- The error log has a Copy button

## 1.1.1
- Fixed: the connection over the MyFRITZ! address stopped at the first step, because the FRITZ!Box asks for the login earlier there
- "Save and test" shows step by step how far it got and what is missing
- A user without a typed name also works from outside
- The certificate of the FRITZ!Box is read again whenever you are at home
- The error log no longer contains the MyFRITZ! address or your internet address

## 1.1.0
- From anywhere: everything also works away from home over your MyFRITZ! address (Settings → From anywhere)
- The app offers the address that the FRITZ!Box itself reports
- Outside, the app signs in only over HTTPS and only after it has checked that your own FRITZ!Box answers

## 1.0.0
- Wake on LAN with one big button per device, a home-screen widget and a Quick Settings tile
- All devices the FRITZ!Box knows, with a pause of the internet for each one (30 minutes, 1 or 3 hours, or until you bring it back)
- Guest Wi-Fi on and off, with a QR code, the password and automatic switch-off
- Internet state, public IP, line speed, live traffic, FRITZ!OS version
- New IP (reconnect) and restart
- Greek and English, light and dark theme
