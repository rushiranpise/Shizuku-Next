# Manager architecture

## Home startup

`HomeScreen` expands the picker inside the stopped status card and consumes a pending one-time selection when it submits a manual start to `ShizukuReceiverStarter`. The explicit default action saves the choice in `ShizukuSettings`. The Wireless debugging preference controls whether a wireless start tries the no-Wi-Fi path first. A recoverable failure before dispatch can fall back to ordinary wireless debugging, and the running method records the attempt that launched the server. Root detection is informational in the picker, and the starter handles capability checks and configured fallbacks. One Start/Stop button reflects the service state. The neighboring boot-start button uses `ShizukuSettings.getStartOnBoot` and `setStartOnBoot`, including the battery prompt that the Settings switch applies.

`LockedBootStartService` tracks requests from foreground service creation to the first unlock. Successful completion releases startup to the ordinary Binder check. Retry and wireless fallback transfer once to WorkManager when credential storage is available. Request invalidation and the publication and scheduling of the handoff share one lock, so a cancelled or replaced request cannot submit a late continuation.

## Stealth migration

`StealthScreen` exports a clone APK and a verified `SettingsBackup` document into one user-selected tree. It opens the APK through Android's implicit APK handler, preserving the user's default installer such as InstallerX Revived. Because that handoff has no reliable installation result, the screen checks the expected clone package on resume and offers to uninstall the current app only after the package exists. A failed or cancelled install leaves the current app and backup in place.

The clone retains Shizuku's standard API permission and permission group because installed client apps look up that global permission name. Android rejects a second package that redeclares those names with a different certificate, including on devices that only bypass APK signature verification. An install that fails this coexistence check therefore never reaches the uninstall step. A true coexistence flow needs a staged permission migration, rather than changing the order of the existing clone install.

## Tab navigation

`ShizukuApp` owns the phone and watch tab layouts. The phone bar can compact while the content scrolls. Its backdrop samples a small rectangle of the pager display list for blur and edge refraction. A theme-colored translucent surface covers devices without hardware support. [Niagram's local sampling and glass effect](https://github.com/HSSkyBoy/Niagram/blob/25f58ad1dc40586fdb7c501a3ae42d4c427b60c1/TMessagesProj/src/main/java/org/telegram/ui/Components/blur3/LiquidGlassEffect.java) informed the design.

## APK handoff

`ExternalApkInstaller` opens one APK using Android's implicit `ACTION_VIEW` and grants temporary read access to its content URI. The file browser, More Apps and the manual updater use this path for ordinary APKs. Launching an installer provides no portable installation result. Update verification stays in `UpdateHelper`, and split archive handling stays in `AppInstall`.

## More Apps data

`ModuleCatalog` loads the community index for discovery, then checks release metadata with GitHub for relevant entries. `CatalogScreen` uses the effective release for the displayed version and date, recency filtering, sorting and installation. Lookup limits and caching keep the catalog usable without GitHub credentials.
