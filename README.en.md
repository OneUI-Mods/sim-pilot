# SIM Pilot

[日本語](README.md) · [English](README.en.md)

Manage default SIMs for data, calls, and messages separately on a dual-SIM device. Compare signal and connection quality to switch the data SIM automatically.

## Automatic startup after boot

In **Settings**, **Start automatically after device boot** is on by default. If you previously turned it off, it stays off. After boot, SIM Pilot resumes only the monitoring and Wi-Fi restore features you enabled. Feature switches, permissions, and lock-screen restrictions remain unchanged. Even with automatic startup off, you can resume these features by opening the app.

## Features

- Manual switching and automatic switching when connectivity degrades.
- When Wi-Fi connects, restore your preferred SIM for each of data, calls, and messages.
- Per-SIM signal, cell, and connection-quality information.
- Data-plan management for monthly plans, custom periods, multiple top-ups, and manually entered remaining allowances.
- Switching is suppressed during calls. Safeguards include consecutive checks, cooldowns, hysteresis, ping-pong suppression, per-candidate backoff, and a temporary hold after manual switches.
- SIM Pilot checks connection quality before a temporary switch so a signal dip alone won't trigger it. If Android is slow to report network validation, SIM Pilot tests connectivity directly.
- When enough data is available, speed tests prioritize steady-state throughput, excluding initial connection overhead.
- Monitoring pauses while the screen is off. SIM Pilot avoids unnecessary wakeups when automatic switching is off (Wi-Fi restore only) and can resume enabled features after device boot or app updates.
- View and export diagnostic logs stored on the device.
- The **Home**, **Radio**, and **Settings** screens use Jetpack Compose and Material 3. In **Settings**, **Material You** is on by default and matches the theme to your wallpaper using Dynamic Color. Turn it off to restore the standard blue theme.
- Open **Settings** → **Licenses** for a single full-screen list covering SIM Pilot and its open-source libraries. Search by name, license, or ID, then open an entry to read the full license text or copy it to the clipboard.

## Requirements and setup

You need an `arm64-v8a` DSDV device running Android 12 (API 31) or later and either Shizuku or Shizuku Plus. Features are enabled only when a compatible switching method is detected on the device.

The stable release v1.11.3 targets API 37. To keep the APK small, the release build shrinks code with R8, removes unused resources, and includes only the English and Japanese locales.

1. Install the APK from [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest).
2. Start Shizuku and authorize SIM Pilot.
3. Grant phone and location permissions. Exclude the app from battery optimization if needed.
4. Review quality thresholds, Wi-Fi behavior, and data plans in **Settings**.
5. Enable **Automatically switch data SIM**.

## Data use and limitations

Quality measurements use network data. Automatic failover stops on Wi-Fi, and monitoring/network measurements stop while the screen is off. Switching or comparison may briefly interrupt connectivity. Switching during calls is suppressed, but uninterrupted operation of every communication app is not guaranteed.

OS data-usage accounting can lag. Consult your carrier for billing and exact remaining allowances. Enter the remaining balance manually if needed. Even with automatic restoration enabled, switching waits until Shizuku is running.

## Privacy and disabling

Diagnostic logs are stored locally. Phone numbers, ICCIDs, and IMEIs are not logged. Logs contain carrier names, signal values, cell identifiers, data usage, and switching history. Review them before sharing. Connectivity checks use Android's connectivity-check endpoints, and speed measurements use Cloudflare Speed Test.

Turn the automatic-switching option OFF to stop it. Restore the default data/call/message SIMs manually if needed.

## Development and license

See the [developer guide (Japanese)](docs/development.md) for build instructions, architecture, and verification, and the [build environment](docs/build-environment.md) for tool versions. Report problems through [Issues](https://github.com/OneUI-Mods/sim-pilot/issues), including your device model, OS and target app versions, and steps to reproduce the issue.

SIM Pilot is **All rights reserved**, as stated in [LICENSE](LICENSE). A public repository does not grant redistribution permission. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party components.

[OneUI Mods app catalog](https://github.com/OneUI-Mods)
