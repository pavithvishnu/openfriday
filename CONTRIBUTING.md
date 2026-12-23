# Contributing to Openfriday

Thanks for helping. Openfriday handles people's bank messages, money and health data, so privacy comes first in every
change.

## Ground rules

- **Never commit real personal data.** Test messages, screenshots, logs and issue reports must use fake names,
  account and card digits, UPI IDs, reference numbers, phone numbers, emails and amounts.
- **Never commit secrets**: keystores, `keystore.properties`, `local.properties`, API keys, tokens or OAuth client
  secrets. They are git-ignored; keep it that way.
- **Keep data on the device.** New features must not send money, health, home or message data off the phone. Anything
  that goes to a cloud model must pass through `Redactor` and be off by default.
- **Free and offline first.** Prefer on-device processing and free public sources. A paid API can only be an optional
  extra the user turns on with their own key.

## Getting started

1. Fork the repository and create a branch from `main`.
2. Install JDK 17+ and the Android SDK (platform 36). No keys or secrets are needed to build.
3. Run the unit tests:

   ```
   ./gradlew :core:parsing:test :core:finance:test :core:health:test :core:home:test :core:assistant:test :app:testFullDebugUnitTest
   ```

4. Build debug APKs with `./gradlew :app:assembleDebug :wear:assembleDebug` and install with `adb install -r`.
   Debug builds use the package `app.openfriday.debug`, so they install next to a release build.

## Making changes

- Put logic that does not need Android in the `core/*` modules and cover it with unit tests there.
- Anything that needs SMS, notification access or Accessibility belongs to the full edition: declare it in
  `app/src/full/AndroidManifest.xml` and hide its screens with `Edition.FULL`.
- Follow the existing Kotlin style (`kotlin.code.style=official`) and keep functions small and readable.
- New bank or biller formats: add the (anonymised) message to a test in `core/parsing/src/test/` first, then change
  the parser.
- Database changes need a Room migration (an `AutoMigration` or a manual one) so existing data survives updates.
- Keep pull requests focused on one change and describe how you tested it (tests, device and Android version).

## Pull requests

CI runs the unit tests and builds both APKs for every pull request, including ones from forks, without any secrets.
A maintainer reviews every pull request before it is merged.

By contributing, you agree that your contributions are licensed under the Apache License 2.0, the license of this
project.

## Reporting bugs and ideas

Use the issue templates. For anything security related, follow [SECURITY.md](SECURITY.md) instead of opening a
public issue.
