# Project status

This worktree is based on Shizuku-Next `v14.0.43-next`. See [manager architecture](architecture.md) for the affected component boundaries.

| Change | Reason and design |
| --- | --- |
| Start method picker on Home | The stopped status card expands the picker directly inside its own container. A single tap selects the method for the next manual start. An action on the selected option saves it as the default. Wireless debugging offers pairing, USB debugging comes before Root, and Root stays selectable when detection has no result. The ADB command button aligns with the method rows and opens the command directly. |
| Concurrent Root checks | The picker and Start wait in the background for the same shell probe. The cooldown starts after the probe finishes, so an outstanding Root prompt cannot trigger the ADB fallback. Stop and replacement requests discard a pending result. |
| Wireless startup without Wi-Fi | Selecting Wireless debugging on Home reveals the experimental checkbox below it. The leading alignment matches the other startup choices. The same preference is available in Settings, so either checkbox updates it independently of the selected or default start method. A connection failure before the server launches can fall back to ordinary wireless debugging. On devices that support wireless debugging, the old standalone default migrates to Wireless debugging and enables the checkbox if no preference was saved. |
| Startup across the first unlock | A completed locked attempt lets the boot receiver check the live server. A recoverable failure hands off one follow-up after credential storage is available. Stop and replacement invalidate the old request before changing progress or queued work. |
| Home service actions | Start and Stop share one stateful button. Start and Restart use the pending one-time method when present, then return to the saved method. The Home and Settings boot-start controls both observe the saved preference, so a change appears on both tabs while the pager keeps them composed. The preference still controls the boot receiver and keeps the battery prompt. |
| Collapsible Home diagnostics | Keep the long report folded on first view to shorten the page. The header toggles the report, and its copy button still copies the full text while folded. |
| Autostart switch direction | The Autostart screen and shared switch now read on as allowed and off as blocked. The underlying app-op list still stores blocked packages, so saved lists and reapplication keep their existing meaning. |
| Stealth migration | Save and verify a settings backup in the selected folder, hand the clone to the default APK handler, and wait until a resumed screen confirms that clone package is installed before offering to uninstall the current package. Failure or cancellation leaves the current app in place. |
| Floating navigation | Start with the full tab bar visible. Optional scroll compaction keeps each tab reachable. Use a theme-colored glass surface, local backdrop blur on Android 12+, and edge refraction on Android 13+. |
| Default APK installer | Ordinary APK actions open the package through Android's default file handler. This gives InstallerX Revived an opportunity to receive the file when InxLocker is active. Split bundles retain their existing installation flow. |
| More Apps release dates | Use the publication date of the release that provides the package. Refresh a limited number of relevant entries directly from GitHub and use the directory for initial results. |

The debug APK builds and its signature verifies. Android Lint and 470 unit tests pass, including the `dsh-Go` release metadata regression test.

For local APK handoff, use the existing Release build when testing does not require a debugger. It shrinks code and resources and uses the local debug certificate when no release signing configuration is set. For a Debug handoff, run `:manager:packageDebug --rerun :manager:assembleDebug` to write a fresh archive. Compare the compressed ZIP entry sizes if the APK grows unexpectedly. In this build, a fresh package reclaimed 3,436,969 bytes while preserving all 1,182 ZIP entries byte for byte.

Device acceptance still needs the stopped and running Home states, navigation in light and dark themes, and Android routing a known APK from both the file manager and Shizuku-Next to InstallerX Revived.
