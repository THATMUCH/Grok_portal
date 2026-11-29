# Contributing

Portal Grok turns a Meta Portal into a [Grok Gadgets](https://grokgadgets.org/) gadget. It is derived from
[THATMUCH/Muse_portal](https://github.com/THATMUCH/Muse_portal). A vulnerability is not a public issue:
see [SECURITY.md](SECURITY.md).

## Getting started

1. Follow [Construire et installer](README.md#construire-et-installer).
2. Most logic lives in `core/`, which runs on the JVM without a device:

```bash
./gradlew :core:test
```

3. Check the Android app before opening a pull request:

```bash
./gradlew :app:assembleDebug :app:lintDebug
```

4. Without a Portal, try the protocol with `tools/grok/run_e2e.sh` (a simulated Portal and a local gateway).

## Ground rules

- **No secrets** in code, tests, fixtures, logs or screenshots (gateway tokens, `grok.json`, CA keys, OAuth state).
- **Only the gateway's MCP endpoint goes through a tunnel**, never the device port.
- **Logs carry no content**: no message text or address of a person.
- **Leave the Portal alone**: no system app removed or disabled, no bootloader unlock.
- New behaviour in `core/` comes with tests.

## Code

- Kotlin, 4 spaces, lines up to about 120 characters. Comments explain why, not what.
- Say in the pull request what you tried on a real device, and what you could not try.

## Good first contributions

- Make the layouts better on the **Portal Mini** held upright (800 × 1280).
- More Grok capabilities within the 16-name limit (for example lights when a Hue bridge is paired).
- Report how it runs on **other Portal models**.

By contributing you agree that your work is released under the [Apache License 2.0](LICENSE).
