# Openfriday

A private personal assistant app for one Samsung Galaxy S26 Ultra, built for India (INR, UPI, Indian banks).
It is installed directly as an APK and is never published on the Play Store.

The full product spec is in the project's spec doc. This repository builds it in phases:

| Phase | What | Status |
|---|---|---|
| 0 | Foundations: encrypted database, app lock, settings, encrypted Google Drive backup, morning brief | Done |
| 1 | Expenses: bank SMS and UPI notification capture, categories that learn, budgets, bills, Money tab, widget, quick tile | Done (receipt scan and statement import later) |
| 2 | Portfolio | Next |
| 3 | Smart home (SmartThings) | |
| 4 | Health Connect and Galaxy Watch | |
| 5 | On-device assistant (Gemini Nano) | |

## What it does today

- **Automatic expense capture**
  - Reads debit and credit SMS from HDFC Bank, ICICI Bank and Canara Bank, with a generic fallback for other banks.
  - Reads payment notifications from Google Pay, Amazon Pay, PhonePe, Samsung Wallet and the HDFC, ICICI and Canara apps.
  - When the same payment arrives as both an SMS and a notification, it is merged into one transaction (amount, a
    20 minute window and the UPI reference number).
  - OTPs, failed payments, collect requests and promotions are ignored.
  - Bank-looking messages that could not be read go to a **Not parsed** inbox, so you can add them by hand.
  - Credit card statement SMS create a card due-date reminder.
- **Categories that learn**: built-in merchant rules (Swiggy and Zomato are Food, Uber and Ola are Transport, and so
  on). When you change a transaction's category, Openfriday remembers it for that merchant and can re-file the past
  ones too. Transfers between your own accounts and investments do not count as spending.
- **Budgets**: a monthly total and per category, with alerts at 80% and 100%.
- **Bills and subscriptions**: found automatically from repeating payments (Netflix, electricity, EMI), plus manual
  ones and credit card dues, with reminders a few days before.
- **Unusual spend alert** when a charge is 3× the usual at that merchant.
- **Money tab**: month view, daily chart, category breakdown, top merchants, transactions; search and filters;
  accounts with balances from the latest SMS; CSV export.
- **Today tab** with the morning brief, spending, bills due and latest transactions.
- **Morning brief** notification at the time you choose (default 7:30 AM).
- **Home screen widget** (spent this month, budget left, today, quick add) and a **quick settings tile** to add an expense.
- **Security**: SQLCipher-encrypted database whose key is wrapped by the Android Keystore; fingerprint, face or PIN
  app lock that locks again after a minute in the background; screenshots blocked; "Hide amounts" mode.
- **Backup**: nightly on Wi-Fi while charging, encrypted on the phone (Argon2id + AES-256-GCM) with your passphrase,
  stored in Drive's hidden appDataFolder. Keeps 7 daily and 4 weekly copies. Restore from Settings.

Nothing leaves the phone except the encrypted backup.

## Installing on the phone

1. Download the APK from the latest GitHub Actions run (the `openfriday-apk` artifact) or from a release.
2. Install it with ADB from a computer. In India, Google Play Protect blocks apps that ask for SMS or notification
   access when they are installed from a browser, chat app or file manager, and there is no "install anyway" option.
   ADB installs are not covered by that block.
   - Phone: Settings > About phone > Software information, tap Build number 7 times, then turn on USB debugging in
     Developer options. Samsung's Auto Blocker must be off (Settings > Security and privacy > Auto Blocker).
   - Computer: install Android platform-tools, connect the phone, accept the prompt, then run
     `adb install -r openfriday.apk` (`-r` keeps your data on updates).
   - Alternative: turn off "Scan apps with Play Protect" in the Play Store, install from Files, then turn it back on.
3. Open Openfriday and follow the setup steps. Every step after the app lock can be skipped.

Updates install over the old version as long as they are signed with the same key (see below).

## Google Drive backup setup (one time)

Google requires an OAuth client before an app can use Drive:

1. In the [Google Cloud console](https://console.cloud.google.com/), create a project (for example "Openfriday").
2. Enable the **Google Drive API**.
3. Under **Google Auth Platform**, set up the consent screen as an *External* app, add your own Google account as a
   test user, then **publish** it to *In production* (the only scope is `drive.appdata`, which needs no Google review).
   Leaving it in *Testing* makes Google ask for consent again every 7 days.
4. Create an **OAuth client ID** of type **Android** with package name `app.openfriday` and the SHA-1 of the release
   signing key.

## Signing

Release builds are signed with the key in these GitHub Actions secrets:
`OPENFRIDAY_KEYSTORE_BASE64`, `OPENFRIDAY_KEYSTORE_PASSWORD`, `OPENFRIDAY_KEY_ALIAS`, `OPENFRIDAY_KEY_PASSWORD`.
Without them CI signs with a throwaway debug key, and that APK cannot update an installed copy.

For local release builds, create a `keystore.properties` file (git-ignored) in the project root:

```
storeFile=/path/to/openfriday-release.jks
storePassword=...
keyAlias=openfriday
keyPassword=...
```

## Building

Requirements: JDK 17 or newer and the Android SDK (platform 36).

```
./gradlew :core:parsing:test :app:testDebugUnitTest   # unit tests
./gradlew :app:assembleRelease                         # app/build/outputs/apk/release/app-release.apk
```

## Code layout

- `core/parsing`: plain Kotlin, no Android. SMS and notification parsers, merchant names, categoriser, duplicate
  matching, recurring bill detection, budget rules and the morning brief text. Most of the logic is tested here.
- `app`: the Android app (Kotlin, Jetpack Compose, Material 3, Hilt, Room on SQLCipher, WorkManager, Glance).
  - `core/`: database, security, settings, backup, notifications, background jobs.
  - `expenses/`: capture (SMS receiver, notification listener, ingest pipeline), bills worker, widget, tile, screens.
  - `brief/`: morning brief.
  - `ui/`: app shell, navigation, Today, settings, onboarding, backup.

Later phases add their own packages (and modules where it helps build times).

## Adding a bank SMS format

Add the sample message to `core/parsing/src/test/.../SmsParserTest.kt`, run the tests, and adjust the patterns in
`SmsParser.kt`. Messages the parser misses land in the app's Not parsed inbox, which is the quickest way to collect
new samples.

## Galaxy Watch app

The watch app (`:wear`) uses the same package name and signing key as the phone app, which the Wearable Data Layer needs. It shows today's spending, budget left, net worth, steps and sleep, has a quick expense number pad, two tiles (Today, Net worth) and three complications (budget left, spent today, net worth change).

Install it over Wi-Fi with ADB:

1. On the watch: Settings > About watch > Software > tap Software version 5 times to turn on Developer options.
2. Settings > Developer options: turn on ADB debugging and Wireless debugging. Tap "Pair new device" to see an IP, port and pairing code.
3. On the PC: `adb pair <ip>:<pair-port>` and enter the code, then `adb connect <ip>:<port>` (the port shown on the Wireless debugging screen).
4. `adb -s <ip>:<port> install -r openfriday-watch-<version>.apk`

## Health

The Health tab reads Health Connect, where Samsung Health (Galaxy Watch) and Google Health write. Grant "Access in background" as well so the watch tiles and morning brief stay current.

## Smart home (SmartThings)

The Home tab talks to the SmartThings REST API with a token you paste in.

1. Open https://account.smartthings.com/tokens, sign in with your Samsung account and create a token with the
   device and scene scopes (Devices: list, see, control; Locations: see; Scenes: see, control).
2. Paste it on the Home tab. It is stored encrypted with an Android Keystore key and never leaves the phone.

Free personal tokens now expire after 24 hours (Samsung changed this in late 2026), so the app warns you
after 20 hours and asks for a fresh one when SmartThings rejects it. A paid SmartThings developer plan token
works the same way and lasts longer. Star devices and scenes to put them on top, on the watch and on the
quick settings "Run scene" tile. Unlocking a lock always asks for a confirmation and is refused from the watch.

## Assistant

Tap the sparkle button to type, or hold it (or use the "Ask Openfriday" quick settings tile) to talk.
Common commands ("add 200 auto", "budget left", "spent on food this month", "net worth", "how did I sleep",
"turn off all lights", "set the AC to 24", "run Home") are understood by built-in rules. Anything else goes to
Gemini Nano running on the phone through ML Kit (AICore); download the model once from Settings > Assistant.
Speech is recognised on the device (en-IN) and replies can be read aloud. Nothing is sent to a cloud AI.
On the watch, Ask sends the spoken question to the phone and shows the answer.

### Wake word and voice

Settings > Assistant > Wake word "Friday" listens offline with a small Vosk speech model (about 36 MB, downloaded
once from alphacephei.com). Say "Friday", wait for the beep, then ask. The answer is spoken and shown in the
notification. Android only lets the microphone start while the app is on screen, so after a restart open Openfriday
once to resume listening. Allow unrestricted battery use so Samsung doesn't stop it.
Settings > Assistant voice picks the speech engine (Samsung or Google), the voice, speed and pitch.

### Natural voice

Settings > Assistant voice > "Natural voice" downloads the Kokoro neural voice model (about 100 MB, from the
sherpa-onnx GitHub releases) and speaks on the phone with sherpa-onnx; 11 voices (American and British).
The sherpa-onnx AAR comes from its GitHub release through an Ivy repository in settings.gradle.kts.

### Digital assistant instead of the wake word

Settings > Assistant > "Open Friday without an always-on mic" opens Android's default apps; pick Openfriday as the
Digital assistant app, then swipe up from a bottom corner (or hold Home) to talk.
