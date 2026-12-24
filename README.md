<div align="center">

<img src="docs/logo.png" width="132" alt="Shizuku Next">

# Shizuku-Next

An enhanced fork of Shizuku that lets apps use system APIs through ADB or root.

<img width="200" alt="Home screen" src="docs/screenshots/home.png">
<img width="200" alt="Apps screen" src="docs/screenshots/apps.png">
<img width="200" alt="Settings screen" src="docs/screenshots/settings.png">

[![Stars](https://img.shields.io/github/stars/rushiranpise/Shizuku-Next?style=for-the-badge)](https://github.com/rushiranpise/Shizuku-Next/stargazers)
[![Downloads](https://img.shields.io/github/downloads/rushiranpise/Shizuku-Next/total?style=for-the-badge)](https://github.com/rushiranpise/Shizuku-Next/releases)
[![Latest Stable](https://img.shields.io/github/v/release/rushiranpise/Shizuku-Next?style=for-the-badge&label=Latest%20Stable)](https://github.com/rushiranpise/Shizuku-Next/releases/latest)
[![Latest Beta](https://img.shields.io/github/v/release/rushiranpise/Shizuku-Next?include_prereleases&style=for-the-badge&label=Latest%20Beta)](https://github.com/rushiranpise/Shizuku-Next/releases)
[![Issues](https://img.shields.io/github/issues/rushiranpise/Shizuku-Next?style=for-the-badge)](https://github.com/rushiranpise/Shizuku-Next/issues)
[![Crowdin](https://img.shields.io/badge/Translate-Crowdin-2e3340?style=for-the-badge&logo=crowdin)](https://crowdin.com/project/Shizuku-Next)

</div>

## About

Shizuku-Next continues development of [thedjchi's Shizuku fork](https://github.com/thedjchi/Shizuku), based on the original [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku).

It keeps Shizuku's package name and API, so compatible apps continue to work.

> **Important:** This fork uses a different signing key. Uninstall the official Shizuku or thedjchi's fork before installing Shizuku-Next. A server started by the previous app may remain active until stopped or the device is rebooted.

If you want the original app, visit [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku).

## Download

Get the latest build from [Releases](https://github.com/rushiranpise/Shizuku-Next/releases).

## Features

### Starting and reliability
- Start through wireless debugging, USB debugging, root, or the Samsung FOTA-agent system UID path where supported.
- Automatically handles wireless-debugging pairing, including reading the pairing code on supported devices.
- Optional start on boot, watchdog restarts, automatic recovery, and configurable restart timing.
- TCP mode, USB-port recovery, and experimental startup without Wi-Fi on Android 11 to 16.
- Optional mode to hide Developer options and ADB settings.
- Clearer startup status, diagnostics, and failure logs.

### Manager tools
- Material 3 interface with Home, Apps, Modules, Labs, and Settings.
- Manage Shizuku access, app permissions, app ops, battery settings, and app network access, with a fallback to the platform's own firewall API on ROMs whose connectivity command is missing.
- Inspect app details and launch activities.
- Built-in shell, log viewer, file browser, and app installer.
- Manage saved Wi-Fi networks and export/import their credentials.
- Force dark mode and hide selected device settings for chosen apps.
- Batch permission changes, searchable app lists, and device information.
- Dhizuku: become the Device Owner and share that access with apps that use the Dhizuku API. Apps grant Dhizuku access separately from Shizuku access.
- Tasker and other automation support through intents and status broadcasts.

### Firewall

The firewall uses Android's OEM deny chain 3. It can exist from Android 11, but some Android 11 and 12 ROMs do not expose it. The Firewall row appears only after the device answers that the chain is available. Open **Labs > Firewall**, turn the switch at the top on, then switch on the apps whose network access should be blocked. Work profile and cloned apps appear as their own rows, keyed by user. On Android 13 and newer, the cellular icon beside a blocked app blocks it only on mobile data instead of on every network.

**Smart Foreground** is optional on Android 14 and newer and requires a ROM with readable firewall rules. It temporarily lifts the selected app's block while Android reports it in focus and the screen is unlocked. Other selected apps, packages sharing a UID, and copies outside the manager's Android profile group keep their blocks. The service checks about once a second and uses the existing firewall without occupying the VPN slot. Its notification lets you end the session and restore the block.

**Hybrid** lets each selected app use its own rule. **Always block** keeps the saved block. **Foreground only** lifts it for the focused app while the screen is unlocked. Rules are saved separately for each Android profile. Returning to **Default** restores the selected apps' static blocks.

If Android stops the monitor or Shizuku becomes unavailable, temporary exceptions can remain until the manager can reach Shizuku and restore them. Dynamic modes do not start Shizuku or enable ADB. Avoid running two rule managers against the same chain and UID, because Android stores one rule for that pair and cannot distinguish their policies.

### Modules and compatibility
- Experimental ADB module support, including module actions, services, and WebUI. [Writing a module](docs/adb-modules.md) covers the format: `module.prop`, the environment a script runs in, the WebUI bridge, trust, and how a module gets found.
- Stealth mode and in-app updates.
- Android TV and VR-friendly UI support.
- MediaTek compatibility fixes and improvements for some devices.

Some features are experimental or device-dependent. Root, Samsung FOTA-agent system-UID, and no-Wi-Fi startup methods are not available on every device. Only install modules and scripts you trust.

## Requirements

- **Android 7.0 or newer**
- **Wireless debugging:** Android 11 or newer; supported Android TVs are also compatible.
- **USB/PC start:** A computer with ADB.
- **Root start:** A rooted device with working root access.
- **System UID start:** Samsung devices that ship the FOTA agent (`com.sdet.fotaagent`). For SMTShell on older One UI, use the Custom command system start.
- **Start on boot:** Supported start methods only.

See the [wiki](https://github.com/thedjchi/Shizuku/wiki) for setup and troubleshooting guidance.

## Privacy

- No tracking or analytics.
- No telemetry or proprietary libraries.
- No Google Play Services dependency.
- Open-source code and reproducible builds.
- Internet access is used for wireless-debugging connections, for checking and downloading GitHub
  updates, and for the module lists, which are read from GitHub.

The app requests permissions for features such as notifications, background services, wireless debugging, and boot startup. See the app's permission page and source code for details.

## Translations

Help translate Shizuku-Next on [Crowdin](https://crowdin.com/project/Shizuku-Next). See [`docs/translations.md`](docs/translations.md) for translation details.

## Support the project

Shizuku-Next is free and contains no ads. If you'd like to support development, you can [buy me a coffee](https://www.buymeacoffee.com/rushiranpise).

Please also consider supporting the upstream projects: [thedjchi](https://www.buymeacoffee.com/thedjchi) and [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku).

## Developer guide

### API

The API documentation and demo project are available in the [Shizuku-API repository](https://github.com/thedjchi/Shizuku-API).

Shizuku may run with different privileges depending on the start method. Check the server UID and permissions before assuming root access. Prefer `ShizukuBinderWrapper` over calling `transactRemote` directly when possible.

### Build

```bash
git clone --recurse-submodules https://github.com/rushiranpise/Shizuku-Next.git
cd Shizuku-Next
./gradlew :manager:assembleDebug
```

For a release build, run:

```bash
./gradlew :manager:assembleRelease
```

The debug task builds a debuggable server. In Android Studio, enable **Always install with package manager** in the Run/Debug configuration when debugging `shizuku_server`.

### Contributing

1. Fork the repository.
2. Create a feature branch.
3. Make and test your changes.
4. Commit and push your branch.
5. Open a pull request.

## Credits

- [RikkaW / RikkaApps](https://github.com/RikkaApps/Shizuku) - original Shizuku, server, and API.
- [thedjchi](https://github.com/thedjchi/Shizuku) - upstream fork and many inherited features.
- [kerneldroid](https://github.com/kerneldroid) - [Nightzuku](https://github.com/kerneldroid/Nightzuku), where the ADB modules feature comes from: the module format itself, actions and services, and the `window.Shizuku` WebUI bridge.
- [Shevery](https://github.com/HmnDev-Tech/shevery) - the published module API and guide this app's module support is written against, and the module catalogue it searches.
- [ShizuWall](https://github.com/AhmetCanArslan/ShizuWall) (AhmetCanArslan) - the firewall's fallback to the system API where a ROM has no connectivity command for it to use, and the technique behind it: the interface reached as Shizuku with a wrapped binder, by reflection.
- [NetToggle](https://github.com/Dhangofa/NetToggle) (Dhangofa) - the reference for the 4G/5G network mode tile: the supported network modes, the Shizuku telephony approach and the tile cycle.
- [iamr0s](https://github.com/iamr0s) - [Dhizuku](https://github.com/iamr0s/Dhizuku) and [Dhizuku-API](https://github.com/iamr0s/Dhizuku-API): the Device Owner sharing protocol and the UserService design used by Dhizuku.
- [thejaustin](https://github.com/thejaustin) - [ShizukuPlus](https://github.com/thejaustin/ShizukuPlus): the Dhizuku activation flow and grant storage that this mode is adapted from, and the per-app API scopes and shell blocking rule.
- [Xhizuku](https://github.com/xeonleonreal/Xhizuku) - the other implementation of that format, whose documentation this one is checked against.
- [KernelSU-Next](https://github.com/KernelSU-Next/KernelSU-Next) - the card, chip and tab layout the modules list and the Material 3 interface follow.
- [MMRL](https://github.com/MMRLApp/MMRL) - the label component whose default accent colour the module cards' size chip follows.
- All upstream contributors and Crowdin translators.
- [![Powered by 100milionseek](https://100milionseek.top/badge.svg)](https://100milionseek.top)

## License

Licensed under [Apache License 2.0](LICENSE).

## Star History

<a href="https://www.star-history.com/?repos=rushiranpise%2Fshizuku-next&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=rushiranpise/shizuku-next&type=date&theme=dark&legend=top-left" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=rushiranpise/shizuku-next&type=date&legend=top-left" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=rushiranpise/shizuku-next&type=date&legend=top-left" />
 </picture>
</a>