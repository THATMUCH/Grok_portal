# Instructions for coding agents

This file is for coding agents and for people changing the code of **Portal Grok**.
Human contribution rules are in [CONTRIBUTING.md](CONTRIBUTING.md). Security reports go to
[SECURITY.md](SECURITY.md). Portal Grok is derived from
[THATMUCH/Muse_portal](https://github.com/THATMUCH/Muse_portal) (Apache 2.0); keep that credit and the licence.

Write issues, pull requests, commit messages and new comments in English.
User-facing strings in the app stay bilingual, as `tr("English", "French")`.

## Setup

- JDK 17 or later. On macOS use Android Studio's JDK:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
```

- Android SDK 35. No NDK or CMake is needed any more: the native "Hey Muse" detector was removed.
- **Never build with `XDG_CONFIG_HOME` set.** The Android Gradle plugin then creates another debug key
  under it, and `adb install -r` refuses the update (signatures do not match).

## Build and test

```bash
./gradlew :core:test                      # JVM tests, no device
./gradlew :app:assembleDebug :app:lintDebug
./gradlew :core:test :app:assembleRelease # the APK installed with adb install -r
```

## Repository layout

- `core/` — pure Kotlin, tested on the JVM. `GrokGadget.kt` is the Grok Gadgets protocol 0.1.0 client
  (hello, long-poll, ack with state, events, reconnection), tested by `GrokGadgetTest`. The device
  commands (`Display.kt`, `Tiles.kt`, `Home.kt`, …) are shared with the bridge. The Muse session code
  (pairing, Noise, calls) is still here but is not started by the app.
- `app/` — Android: kiosk activity, screens, services. `GrokBridge.kt` offers up to 16 capabilities to the
  gateway; `GadgetService` starts it. The home page is `app/src/main/assets/welcome.html`, with the Grok
  avatar (`#grok`, inline SVG; source in `docs/avatar/`).
- `tools/grok/` — a Python simulated Portal and an end-to-end test against a local gateway.
- `tools/release.sh` — publishes a GitHub release (untested since the fork).

## Protocol limits (Grok Gadgets 0.1.0)

At most 16 capabilities, a hello under 16 KiB, gateway replies under 2048 bytes, an ack within 10 s of
delivery. An ack carries no payload: results go into the state as `last_result`. `display.ask` acks at once
and sends the answer later as an `ask.answer` event.

## Continuous integration

`.github/workflows/tests.yml` runs `./gradlew --console=plain :core:test` on a push to `main` and on pull
requests. CodeQL (`codeql.yml`) is manual only (`workflow_dispatch`): code scanning needs GitHub Advanced
Security on a private repository. Dependabot opens weekly update pull requests.

## Ground rules

- **No secrets** in code, tests, fixtures, logs or screenshots: no gateway token, `grok.json`,
  `gateway-config/`, CA key, OAuth state or keystore. `.gitignore` covers them; check with `git grep` anyway.
- **The device port 8765 is never tunnelled**; only the gateway's MCP endpoint (127.0.0.1:8766) may be.
- **Logs carry no content**: no message text, token or address of a person.
- **Leave the Portal alone**: no system app removed or disabled, no bootloader unlock, no factory reset.
- New behaviour in `core/` comes with tests.

## Licences

Apache License 2.0 ([LICENSE](LICENSE)). Credit any third-party code or asset in [NOTICE](NOTICE) or
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The Grok avatar and icon are original drawings of this
project; do not replace them with the xAI or Grok logos.
