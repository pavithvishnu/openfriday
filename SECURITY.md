# Security policy

Openfriday stores bank, investment and health data and can control a phone and a smart home, so security reports are
taken seriously.

## Reporting a vulnerability

Please **do not open a public issue**. Report it privately through GitHub's
[private vulnerability reporting](../../security/advisories/new) (Security tab > Report a vulnerability).

Include what you found, how to reproduce it, the app version and the impact you expect. Do not include real personal
data; use fake values. You can expect an acknowledgement within a week. Please give us a reasonable time to fix the
problem before you disclose it.

## Supported versions

Only the latest release on `main` gets security fixes.

## Scope

In scope: the phone app, the watch app and the code in this repository, for example data leaving the device
unexpectedly, weak storage of keys or tokens, the app lock, the backup encryption, the redactor that cleans cloud
prompts, the Accessibility phone control, MCP connections and exported Android components.

Out of scope: problems in third-party services (banks, SmartThings, Google, model providers) and attacks that need a
rooted or already-compromised device.

## If you run your own build

- Keep your signing keystore and its passwords out of the repository (`keystore.properties` and `*.jks` are
  git-ignored).
- API keys and tokens you enter in the app are stored encrypted on the phone; never paste them into issues or logs.
