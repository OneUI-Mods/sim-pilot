# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](README.md) | **English** | [한국어](docs/README.ko.md) | [简体中文](docs/README.zh-CN.md) | [繁體中文](docs/README.zh-TW.md) | [Русский](docs/README.ru.md) | [Português (BR)](docs/README.pt-BR.md) | [Bahasa Indonesia](docs/README.id.md) | [Türkçe](docs/README.tr.md) | [Español](docs/README.es.md)

Manage default SIMs for data, calls, and messages separately on a dual-SIM device. Compare signal and connection quality to switch the data SIM automatically.

## Automatic startup after boot

In **Settings**, **Start automatically after device boot** is on by default. If you previously turned it off, it stays off. After boot, SIM Pilot resumes only the monitoring and Wi-Fi restore features you enabled. Feature switches, permissions, and lock-screen restrictions remain unchanged. Even with automatic startup off, you can resume these features by opening the app.

## Features

- Manual switching and automatic switching when connectivity degrades.
- When Wi-Fi connects, restore your preferred SIM for each of data, calls, and messages.
- Per-SIM signal, cell, and connection-quality information (including `SignalStrength` fallback support on Android 16 and One UI 7/8/9).
- Data-plan management for monthly plans, custom periods, multiple top-ups, and manually entered remaining allowances.
- Switching is suppressed during calls. Safeguards include consecutive checks, cooldowns, hysteresis, ping-pong suppression, per-candidate backoff, and a temporary hold after manual switches.
- SIM Pilot checks connection quality before a temporary switch so a signal dip alone won't trigger it. If Android is slow to report network validation, SIM Pilot runs bounded connectivity probes directly to avoid DNS stalls.
- When enough data is available, speed tests prioritize steady-state throughput, excluding initial connection overhead.
- **Power Saving Mode (5G Auto-style automatic 4G control)**: Uses Android's `ALLOWED_NETWORK_TYPES_REASON_POWER` via Shizuku / Sui to temporarily exclude 5G NR on Wi-Fi, when the screen is off (15s grace delay), during high-speed transit (serving-cell handover detection with a 3-minute hold), or on low battery (≤20%, clears at ≥25% or while charging) without overwriting your preferred network type (`REASON_USER`), with target SIM selection, active-call protection, and guaranteed automatic restoration.
- Battery and data optimizations: monitoring pauses while the screen is off, unnecessary wakeups are avoided when automatic switching is off (Wi-Fi restore only), periodic speed tests, alternate-SIM checks, and radio refreshes are throttled in Power Saving Mode and high-speed transit, stable Wi-Fi connections back off to a 5-minute interval while suppressing cellular triggers, and enabled features resume after device boot or app updates.
- View and export diagnostic logs stored on the device.
- The **Home**, **Radio**, and **Settings** screens use Jetpack Compose and Material 3. In **Settings**, **Material You** is on by default and matches the theme to your wallpaper using Dynamic Color. Turn it off to restore the standard blue theme.
- Open **Settings** → **Licenses** for a single full-screen list covering SIM Pilot and its open-source libraries. Search by name, license, or ID, then open an entry to read the full license text or copy it to the clipboard.
- **Full 10-language localization**: Available in English, Japanese, Korean, Simplified Chinese, Traditional Chinese, Russian, Portuguese (Brazil), Indonesian, Turkish, and Spanish, with Android 13+ per-app language settings (`locales_config.xml`) support.

## Requirements and setup

You need an `arm64-v8a` DSDV device running Android 12 (API 31) or later and either Shizuku or Shizuku Plus. Android 16 and One UI 7/8/9 are supported, and features are enabled only when a compatible switching method is detected on the device.

The stable release `v1.12.2` targets API 37. To keep the APK small, the release build shrinks code with R8, removes unused resources, and packages only the 10 supported locales (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

1. Install the APK from [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest).
2. Start Shizuku and authorize SIM Pilot.
3. Grant phone and location permissions. Exclude the app from battery optimization if needed.
4. Review quality thresholds, Wi-Fi behavior, and data plans in **Settings**.
5. Enable **Automatically switch data SIM**.

## Data use and limitations

Quality measurements use network data. Automatic failover and cellular triggers stop on Wi-Fi, and monitoring/network measurements stop while the screen is off. Switching or comparison may briefly interrupt connectivity. Switching during calls is suppressed, but uninterrupted operation of every communication app is not guaranteed.

OS data-usage accounting can lag. Consult your carrier for billing and exact remaining allowances. Enter the remaining balance manually if needed. Even with automatic restoration enabled, switching waits until Shizuku is running.

## Privacy and disabling

Diagnostic logs are stored locally. Phone numbers, ICCIDs, and IMEIs are not logged. Logs contain carrier names, signal values, cell identifiers, data usage, and switching history. Review them before sharing. Connectivity checks use Android's connectivity-check endpoints, and speed measurements use Cloudflare Speed Test.

Turn the automatic-switching option OFF to stop it. Restore the default data/call/message SIMs manually if needed.

## Development and license

See the [developer guide (Japanese)](docs/development.md) for build instructions, architecture, and verification, and the [build environment](docs/build-environment.md) for tool versions. Report problems through [Issues](https://github.com/OneUI-Mods/sim-pilot/issues), including your device model, OS and target app versions, and steps to reproduce the issue.

SIM Pilot is **All rights reserved**, as stated in [LICENSE](LICENSE). A public repository does not grant redistribution permission. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party components.

[OneUI Mods app catalog](https://github.com/OneUI-Mods)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
