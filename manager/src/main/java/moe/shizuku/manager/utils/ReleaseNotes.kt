package moe.shizuku.manager.utils

/**
 * The release notes as plain text for the in-app update card and its dialog.
 *
 * GitHub returns the body in Markdown, and the release workflow appends a folded chores block
 * and a VirusTotal report. Neither is a change the user can act on, and raw `###` or `**`
 * would show as themselves in a Compose `Text`, so the noise is removed and the markers
 * become plain characters.
 */
internal fun releaseNotesText(body: String): String =
    body
        .replace("\r\n", "\n")
        .replace(Regex("(?s)<details>.*?</details>"), "")
        .replace(Regex("(?s)\n*###\\s*VirusTotal.*$"), "")
        .replace(Regex("(?m)^\\*\\*Full Changelog\\*\\*:.*$"), "")
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        .replace(Regex("(?m)^-\\s+"), "• ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
