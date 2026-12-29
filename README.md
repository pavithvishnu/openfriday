# Openfriday

A private personal assistant that runs on your Android phone. Built for India: it reads bank SMS and UPI alerts to track
spending, follows your investments, health and smart home, and answers by voice with on-device models first.

No Openfriday account, no ads, no Openfriday server. Your data stays in an encrypted database on the phone.

<p>
  <img src="docs/images/today.png" width="19%" alt="Today: spending this month, bills due and reminders">
  <img src="docs/images/friday.png" width="19%" alt="Chat: Friday answers questions about spending, budget and sleep">
  <img src="docs/images/money.png" width="19%" alt="Money: monthly spending, budgets and insights">
  <img src="docs/images/health.png" width="19%" alt="Health: readiness, steps, sleep, water and heart rate">
  <img src="docs/images/home.png" width="19%" alt="Home: lights, air conditioner and scenes by room">
</p>

<sub>App screens with made-up data.</sub>

**[Download](https://github.com/pavithvishnu/openfriday/releases)** · [Install](#installing-on-the-phone) ·
[Privacy](#privacy) · [Build it yourself](#building) · [Add your bank](#adding-a-bank-sms-format)

## Will it work for me?

- **Phone:** Android 12 or newer, 64-bit ARM. It is developed and tested on one Samsung Galaxy phone and Galaxy Watch, so
  expect rough edges elsewhere. Gemini Nano works only on phones that support it; built-in commands work without it.
- **Installing:** two editions, because Play Protect in India and some other countries blocks downloaded apps that can
  read SMS or notifications or control the screen. The **standard edition** leaves those out so you can install it
  straight from the phone. The **full edition** has everything and needs a computer and ADB. See
  [Installing](#installing-on-the-phone). It is not on the Play Store.
- **Banks:** HDFC, ICICI, Canara and SBI Card messages are recognised by name, and a generic reader tries the rest. If yours
  is missed, [send an anonymised sample](https://github.com/pavithvishnu/openfriday/issues/new?template=sms_format.yml).
- **Permissions:** the full edition asks for sensitive ones such as SMS, notification access and, for phone control,
  Accessibility. The standard edition does not contain them. Every setup step after the app lock can be skipped, and the
  code is here to check.

## Features

SMS reading, UPI app notifications, reading and answering your notifications, and phone control are in the full edition
only. In the standard edition, spending comes from receipts and from what you type or say. Reading bank alert emails also
works, but Gmail access has to be set up for the signing key first (see
[Google setup](#google-drive-backup-setup-optional-one-time)), so for most people that means a copy they built themselves.

- **Expenses**: reads debit and credit SMS (HDFC, ICICI, Canara, SBI Card, plus a generic fallback), UPI app
  notifications (Google Pay, Amazon Pay, PhonePe, Samsung Wallet) and bank alert emails. Merges duplicates, learns
  categories from your corrections, and keeps unreadable or low-confidence messages in a review inbox instead of
  guessing. Warns when small payments stop arriving. Budgets with suggested limits, one page for everything due, one for money
  owed and splits, receipt scan, spending trend per category, FASTag and fuel log, monthly reports and CSV export.
- **Portfolio**: stocks, mutual funds (AMFI NAV), FD, gold, crypto, EPF and SIPs from free public price feeds, with
  manual overrides, source and updated-at labels, XIRR, capital gains and tax helpers, net worth history and goals, with a
  monthly heads-up when a goal falls behind.
- **Health**: reads Health Connect (Samsung Health, Google Health / Fitbit), sleep coach, weekly summary, medicine and
  water reminders, workouts, mood, habits and lab report trends.
- **Camera**: point at a bill, warranty or medicine strip to add it with the details filled in, or let it count reps
  into the workout log. Recognition runs on the phone.
- **Smart home**: SmartThings devices and scenes through a token you paste in, and Tapo/ONVIF camera live view and
  motion alerts on the local network. Alerts when a device has been offline for 20 minutes. Routines can be described in
  one sentence ("when I leave home, turn off the AC, check the lights are off and remind me to carry my laptop"); each
  step is matched to a real device and shown to you before it is saved, and unlocking is never automated.
- **Assistant ("Friday")**: built-in rules for common commands, then Gemini Nano on the phone (ML Kit GenAI) or other
  on-device models, an optional model on your home network (Ollama or any OpenAI-compatible server), and optional
  cloud models with your own key. Offline wake word (Vosk), on-device speech recognition, natural voice (Kokoro via
  sherpa-onnx), MCP server connections, personal memory, morning brief and evening wrap-up, and an Accessibility-based
  phone control mode that shows its plan before acting. The model only proposes steps; fixed rules check each one
  against an allowlist, the screen and your request.
- **Friday's agents**: questions about you go to four on-device specialists (finance, health, home, life admin). Each
  reads only its own area, and a fixed policy lists the few plain words they may pass each other. The "Friday's agents"
  page shows what each one reads and can turn the sharing off.
- **Price tracker**: follow any product by its exact model. It keeps each shop's price by day, shows when it went up
  or down, notes offers, and says whether to buy or wait using its own history and the usual sale periods. Once a day it
  reads shops that allow it (it obeys robots.txt). Amazon, Flipkart and Samsung forbid automatic price reading, so you
  add those prices by hand or from a screenshot read on the phone.
- **Look back**: "what happened during my last trip to Goa?" joins expenses, calendar, bookings, places, journal,
  workouts and documents by date, place and name. It is worked out on the phone without a model.
- **Galaxy Watch app**: today's spending, budget, net worth, steps and sleep, quick expense entry, tiles,
  complications and "ask Friday" from the wrist.

## Privacy

- Everything is stored on the phone in a SQLCipher database whose key is wrapped by the Android Keystore. Tokens and
  API keys you enter are Keystore-encrypted too.
- Backup is optional. It is encrypted on the phone (Argon2id + AES-256-GCM) with your passphrase before it goes to
  Google Drive's hidden appDataFolder. It holds the database, your lists (journal, habits, documents and so on),
  settings, and document and meal photos. It leaves out keys, sign-ins, the voiceprint and downloaded models.
- Cloud AI is off unless you add a key. When it is on, only the question and recent chat are sent, after a redactor
  strips OTPs, card and account numbers, UPI IDs, Aadhaar, PAN, API keys and your name. Money, health and home data
  are not added to those questions, and answers Friday gives from them are left out of the chat a cloud model sees.
  What you type yourself is sent, so a question that contains an amount carries it.
- Phone control with a cloud model sends the text on the screen being controlled. Screens from bank, UPI and health
  apps never go to a cloud model, and chat and mail apps ask first. Screenshots are not sent.
- The city log (for "Look back") is off by default. When on, it keeps the name of the city the phone is in, encrypted on
  the phone. Android's own geocoder looks the name up.
- **Settings > Privacy > What was sent** lists what went to cloud models.
- Services you connect get what they need to work: SmartThings gets your device commands, and an MCP server gets the
  requests Friday makes to it. Requests that may change something there wait for your OK.
- Price feeds, weather (Open-Meteo), news (Google News RSS) and model downloads are public HTTPS requests. The app
  permits unencrypted HTTP because cameras and AI servers on a home network often have nothing else.

## Building

Requirements: JDK 17 or newer and the Android SDK (platform 36). No API keys or secrets are needed to build.

```
./gradlew :core:parsing:test :core:finance:test :core:health:test :core:home:test :core:assistant:test \
          :app:testFullDebugUnitTest                  # unit tests
./gradlew :app:lintStandardDebug :app:lintFullDebug   # Android lint
./gradlew :app:assembleDebug :wear:assembleDebug      # debug APKs
./gradlew :app:assembleRelease :wear:assembleRelease  # release APKs (see Signing)
```

Each phone build makes both editions, `standard` and `full`. What only the full edition declares is in
`app/src/full/AndroidManifest.xml`. Release builds include only the `arm64-v8a` native libraries.

The version code follows from `versionName` (0.28.0 becomes 2800), so raise `versionName` for every release and push a
tag with the same number (`v0.28.0`).

### Signing

Without a signing key, release builds fall back to the debug key, which is fine for trying the app but cannot update
a copy signed with another key. To sign with your own key, create a git-ignored `keystore.properties` in the project
root:

```
storeFile=/path/to/your-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

or set `OPENFRIDAY_KEYSTORE_PATH`, `OPENFRIDAY_KEYSTORE_PASSWORD`, `OPENFRIDAY_KEY_ALIAS` and
`OPENFRIDAY_KEY_PASSWORD`. The phone and watch apps must be signed with the same key (the Wearable Data Layer needs
it). Never commit a keystore or its passwords.

### Continuous integration

`.github/workflows/android.yml` runs the tests and lint and builds the phone and watch APKs on every push and pull request, including pull
requests from forks, with no secrets. On the main repository, if the `OPENFRIDAY_KEYSTORE_BASE64`,
`OPENFRIDAY_KEYSTORE_PASSWORD`, `OPENFRIDAY_KEY_ALIAS` and `OPENFRIDAY_KEY_PASSWORD` secrets are set, pushes to
`main` and `v*` tags are signed with that key and tags publish a GitHub release.

## Installing on the phone

Both editions are on the [Releases](https://github.com/pavithvishnu/openfriday/releases) page. They share the package name
and signing key, so you can install one over the other and keep your data.

### Standard edition

1. On the phone, download `openfriday-<version>.apk` and open it.
2. Allow your browser to install apps if Android asks. On Samsung, Auto Blocker must be off (Settings > Security and
   privacy > Auto Blocker).
3. Open Openfriday and follow the setup steps.

If Play Protect still blocks it, please [open an issue](https://github.com/pavithvishnu/openfriday/issues) with your phone
model, and use ADB as described below.

### Full edition

Adds bank SMS reading, UPI app notifications, notification summaries and replies, and phone control. In India and some other
countries, Play Protect blocks it when it is installed from a browser, chat app or file manager. ADB installs are not
covered by that block.

1. Phone: Settings > About phone > Software information, tap Build number 7 times, then turn on USB debugging in
   Developer options. On Samsung, Auto Blocker must be off.
2. Computer: download `openfriday-full-<version>.apk` and install Android platform-tools. Connect the phone, accept the
   prompt, then run `adb install -r openfriday-full-<version>.apk` (`-r` keeps your data).
3. Open Openfriday. If you came from the standard edition, turn on the new sources in Settings > Money sources.

## Google Drive backup setup (optional, one time)

Google requires your own OAuth client before the app can use Drive:

1. In the [Google Cloud console](https://console.cloud.google.com/), create a project.
2. Enable the **Google Drive API** (and the **Gmail API** if you want bank alert emails read).
3. Under **Google Auth Platform**, set up the consent screen as an *External* app and add your Google account as a
   test user. With only the `drive.appdata` scope you can publish it to *In production* without Google review;
   leaving it in *Testing* makes Google ask for consent again every 7 days. Gmail's `gmail.readonly` is a restricted
   scope, so if you add it, keep the app in *Testing* with yourself as a test user.
4. Create an **OAuth client ID** of type **Android** with package name `app.openfriday` (or `app.openfriday.debug`
   for debug builds) and the SHA-1 of the key your APK is signed with.

No client ID goes into the code: Google matches the package name and signing key.

## Code layout

- `core/parsing`, `core/finance`, `core/health`, `core/home`, `core/assistant`: plain Kotlin, no Android. Parsers,
  money and health maths, SmartThings and ONVIF clients, the assistant's rule parser and redactor. Most logic is
  tested here.
- `core/wearproto`: payloads shared by the phone and the watch.
- `app`: the Android app (Kotlin, Jetpack Compose, Material 3, Hilt, Room on SQLCipher, WorkManager, Glance).
- `wear`: the Wear OS app.
- `tools/orb`: source of the three.js voice orb, bundled into `app/src/main/assets/orb/orb.js`
  (`npm i && npm run build`).

## Adding a bank SMS format

Add a sample message to a test in `core/parsing/src/test/`, run the tests, and adjust the patterns in `SmsParser.kt`.
**Replace every real name, account or card digit, UPI ID, reference number and phone number with fake ones before you
commit or paste a message anywhere.** Messages the parser misses land in the app's review inbox, which is the quickest
way to collect new formats.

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
2. Paste it on the Home tab. It is stored encrypted with an Android Keystore key and is sent only to SmartThings.

Free personal tokens now expire after 24 hours (Samsung changed this in late 2026), so the app warns you
after 20 hours and asks for a fresh one when SmartThings rejects it. A paid SmartThings developer plan token
works the same way and lasts longer. Star devices and scenes to put them on top, on the watch and on the
quick settings "Run scene" tile. Unlocking a lock always asks for a confirmation and is refused from the watch.

## Assistant

Tap the Friday button to type, drag it up to talk, or, in the full edition, drag it sideways for phone control. The "Ask Openfriday" quick
settings tile also starts listening.
Common commands ("add 200 auto", "budget left", "spent on food this month", "net worth", "how did I sleep",
"turn off all lights", "set the AC to 24", "run Home") are understood by built-in rules. Anything else goes to
Gemini Nano running on the phone through ML Kit (AICore); download the model once from Settings > Assistant.
Speech is recognised on the device (en-IN) and replies can be read aloud. Nothing is sent to a cloud AI unless you add
a cloud model key in Settings (see [Privacy](#privacy)).
On the watch, Ask sends the spoken question to the phone and shows the answer.

### Wake word and voice

Settings > Assistant > Advanced: wake word listens offline with a small Vosk speech model (about 36 MB, downloaded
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

## Contributing

Contributions are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md), and report security problems privately as
described in [SECURITY.md](SECURITY.md).

## License

Openfriday is licensed under the [Apache License 2.0](LICENSE).

Models downloaded at runtime (Vosk, Kokoro, Gemini Nano and others) and third-party libraries keep their own licenses.
Openfriday is not affiliated with or endorsed by any bank, broker, Samsung, Google or any other company named here;
their names are used only to say which messages and services the app works with. Prices and figures come from
unofficial public sources and are not financial advice.
