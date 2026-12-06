# Manager architecture

## Home startup

`HomeScreen` expands the picker inside the stopped status card and consumes a pending one-time selection when it submits a manual start to `ShizukuReceiverStarter`. The explicit default action saves the choice in `ShizukuSettings`. Root detection is informational in the picker, and the starter handles capability checks and configured fallbacks. One Start/Stop button reflects the service state. The neighboring boot-start button uses `ShizukuSettings.getStartOnBoot` and `setStartOnBoot`, including the battery prompt that the Settings switch applies.

## Tab navigation

`ShizukuApp` owns the phone and watch tab layouts. The phone bar can compact while the content scrolls. Its backdrop samples a small rectangle of the pager display list for blur and edge refraction. A theme-colored translucent surface covers devices without hardware support. [Niagram's local sampling and glass effect](https://github.com/HSSkyBoy/Niagram/blob/25f58ad1dc40586fdb7c501a3ae42d4c427b60c1/TMessagesProj/src/main/java/org/telegram/ui/Components/blur3/LiquidGlassEffect.java) informed the design.

## APK handoff

`ExternalApkInstaller` opens one APK using Android's implicit `ACTION_VIEW` and grants temporary read access to its content URI. The file browser, More Apps and the manual updater use this path for ordinary APKs. Launching an installer provides no portable installation result. Update verification stays in `UpdateHelper`, and split archive handling stays in `AppInstall`.

## More Apps data

`ModuleCatalog` loads the community index for discovery, then checks release metadata with GitHub for relevant entries. `CatalogScreen` uses the effective release for the displayed version and date, recency filtering, sorting and installation. Lookup limits and caching keep the catalog usable without GitHub credentials.
