# Household hub

A shared home screen for calendar, reminders, weather, notes, photos and a whiteboard. One device runs the hub,
and the wall tablet and any paired browser show the same data.

Status: early. The calendar and the Mac app are built but not yet proven with real Apple data. Wiz and Govee control works with real devices. Smart Life control is tested only with stand-in devices.

- `hub/` The server: storage, device pairing, sync and locked backups. Plain JVM code that also runs inside the Android app.
- `android/` The tablet app: a full-screen view plus the hub running in the background.
- `mac/` A small Mac app that reads one Reminders list, one Notes folder and one photo album. `mac/build.sh` builds it on a Mac.
- `web/` The design, copied from the prototype. The hub adds its two sync scripts when it serves `index.html`, so these files stay unchanged. `index.html` must keep `<script src="data.js">` and `<script>boot()</script>`.
- `test/` Merge tests and a test with two real browsers.

## Run it on a computer (Java 17 or later)

    gradle :hub:installDist
    hub/build/install/hub/bin/hub data web 8420

Open http://localhost:8420 and type the code it prints.

## Build the tablet app

    ANDROID_HOME=/path/to/sdk gradle :android:assembleDebug

## Release and update the tablet app

    ./release.sh /path/to/keys /path/to/output "What is new"

This signs the app and writes `latest.json`. Put `latest.json` at the top of the `updates` branch and the app file in its `v<version>/` folder. That branch holds nothing else. The key folder never belongs in this project. Losing it means the tablet can only take a new version after an uninstall, which erases its data.

The tablet reads `latest.json` from that branch every hour. It accepts only a newer version with the same signature, or one that shows the old key handed over to a new one. A person taps Install, or chooses overnight updates. A paired browser can also send a build on the App version page. If the app fails to open three times, a rescue screen in a separate process takes over, and it installs a newer version by itself.

## Run it on a home server

`server/README.md` has the steps. `hub server` listens on 127.0.0.1 only, and Tailscale Serve hands it requests over https. It refuses anything that did not come through Serve from a named Tailscale user, or that came through Funnel. No caller counts as the hub's own device there, so iCloud is connected with `hub icloud` and a first screen is let in with `hub code`, both typed on the server. Secrets are locked with a key file that must sit outside the data folder.

Over https a browser can install the hub as an app. `sw.js` keeps the page files, never `/api/`, so the app opens while the server is off. The screen then shows its own last copy, keeps changes, and merges them when the hub is back. Removing a screen makes it drop that copy the next time it reaches the hub.

    node test/served.cjs        # needs Playwright and openssl

Only one hub at a time may run a household. Two would both run its routines and both write to its calendar.

## Calendar

The hub talks to iCloud's calendar service itself, because some tablets have no calendar store. Someone signs in on the hub's own device with an app-specific password, which is locked with a key Android keeps, sent only to Apple's calendar servers and left out of backups. Only the one chosen calendar is read or changed. Plain, repeating and all-day events can be changed. Events that a screen cannot change safely, such as those with guests, are only shown. Titles, places, times and notes are kept in step. Tags and colors stay in the hub (`eventTags`, by event UID). A delete waits 20 seconds for Undo, and if more than five events vanish from a screen at once they are put back.

## Reminders, notes and photos

Apple offers no web service for these, so a Mac signed in to the household's Apple account sends them when it is awake. The lists to share are chosen on the Mac, and nothing outside them leaves it. A paired Mac can use only `/api/mac/`, so it cannot read the household's data.

- Reminders go both ways (`Reminders.kt`). A change on a screen is offered until Apple's list shows it. Deletes wait 20 seconds for Undo, and more than five vanishing at once are put back. Ticked-off ones leave the screens after a week.
- Notes go both ways where Apple's scripting can do it safely (`NotesSync` in `Notes.kt`), once someone allows it on the Mac. Until then they are only shown. A note written on a screen is made in the folder. A change is written back only to a plain note, and only if nobody changed it in Apple's app meanwhile. If both sides changed, both versions are kept. Notes with lists, checklists, pictures or tables are only shown. Nothing is ever deleted in Apple's app. The hub cuts notes down to plain formatting, and locked notes are left out.
- Photos are the newest 500, made smaller, without location. Files stay on the hub and are not in backups.

## What survives a restart

The hub writes every change to disk before it answers, so shared data, paired screens, connected lights, keys and routines are there after a power cut. Each screen's own settings, such as its theme, rail and home layout, are kept in its browser and also on the hub (`Looks.kt`), in case the browser loses them. On the Devices page a screen can copy another's. After a reboot the hub starts by itself, looks for lights that got a new address, and opens the app if Android lets it show over other apps. Photos picked for one screen's screensaver stay only in that browser.

## Routines

A routine sets several lights and plugs at once: at a time, around sunrise or sunset, or when someone taps Run. `/routines` works in any paired browser and on the tablet. The hub runs them itself (`Routines.kt`), so no screen has to be open. A device that fails gets one more try, and the page says which one did not respond. A time missed by more than ten minutes, such as during a power cut, is skipped. Sun times are calculated on the hub from the town chosen on the weather screen. Routines stay on the hub with the devices and are not in backups.

## Around town

Settings lists public calendars and closings lists to read, such as a library's. The hub fetches them (`Around.kt`), follows only public web addresses, and keeps answers for two hours, or ten minutes for closings. The list is the household's own data and is not in this project.

## Send from a phone

`/share` makes a key for one phone's share button and shows it as a code for the camera. The page it opens on the phone has a box to send a link from, and gives the steps for Apple's Shortcuts app. The button opens `/send/<key>?link=<what was shared>`. A page that holds a recipe goes to `mealin` (`Share.kt`), and the next open screen turns it into a recipe. A calendar or closings list, or up to 12 of them on lines like `Name | link | words to watch for`, goes to Around town's sources once the hub has read it. A key can only add these. It is listed on the Devices page and can be removed there.

## Tailscale on the tablet

Phones and computers reach the tablet's hub through the Tailscale app. After the tablet restarts, the app asks Tailscale to connect (`Tailnet.kt`), if it has been connected on that tablet before. Settings, Screens and backup shows whether it is on, connects it, and opens Tailscale or Android's VPN list, where Always-on VPN keeps it connected.

## Recipes to a phone

"Send to phone" on a recipe shows a code for the phone's camera. One opens the recipe's own website. The other opens `/pick/<key>`, a plain page with that recipe only (`Pick.kt`), kept in memory for a day. A recipe that a phone sends in becomes a favorite, and the wall tablet opens it when nobody is typing or cooking.

## Test

    gradle :hub:test
    node --test test/merge.test.cjs test/notes-script.test.cjs
    node test/browsers.cjs      # needs Playwright
    node test/reboot.cjs        # stops the hub without warning, and a screen that loses its storage
    node test/mac.cjs           # needs Playwright
    node test/routines.cjs      # needs Playwright, takes up to two minutes

## Security

- The hub answers only its own device and devices on the household's Tailscale network, which encrypts the traffic. Other devices on the Wi-Fi are refused.
- On a home server the same rule is kept by listening on 127.0.0.1 behind Tailscale Serve. Funnel must stay off, and is refused.
- Every screen is paired with a one-time code and gets its own key. Only a hash of the key is stored. Removing a screen locks it out.
- Wiz, Govee and Smart Life device addresses and keys stay on the hub. Keys are locked, never shown again and never in backups. The Tuya access details are used once and not kept. The Smart Life messages follow what the TinyTuya project (MIT) documented.
- Backups are encrypted with AES-256-GCM using a password you choose. They leave out paired screens and provider keys.
- On Android the data sits in the app's private storage, and Android's cloud backup is turned off for it.

License: to be chosen. Third-party pieces in `web/` are listed in `web/LICENSES.md`.

A debug build (`gradle :android:assembleDebug`) lets anyone with a cable read the app's data. Use a release build on a tablet that holds real data.
