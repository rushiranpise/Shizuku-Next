package moe.shizuku.manager.settings

import moe.shizuku.manager.settings.SettingsBackup.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupSchemaTest {

    private fun text(value: String) = Value.Text(value)

    @Test
    fun `a value of another type is left out`() {
        assertNull(SettingsBackupSchema.setting("watchdog", text("true")))
        assertNull(SettingsBackupSchema.setting("start_method", Value.Bool(true)))
        assertNull(SettingsBackupSchema.setting("tcp_port", Value.IntValue(5555)))
        assertNotNull(SettingsBackupSchema.setting("watchdog", Value.Bool(true)))
    }

    @Test
    fun `a value out of range is left out`() {
        assertNull(SettingsBackupSchema.setting("tcp_port", text("70000")))
        assertNull(SettingsBackupSchema.setting("start_method", Value.IntValue(9)))
        assertNotNull(SettingsBackupSchema.setting("tcp_port", text("5555")))
        assertNull(SettingsBackupSchema.setting("hiding_restore_delay_seconds", Value.IntValue(3601)))
        assertNotNull(SettingsBackupSchema.setting("hiding_restore_delay_seconds", Value.IntValue(0)))
    }

    @Test
    fun `internal state cannot be named`() {
        listOf(
            "auth_token", "module_trusted_x", "module_digest_x", "adb_paired", "boot_count",
            "forced_start_attempts", "auth_error_notice_at", "hiding_vpn_client",
            "labs_pending_autostart_disarm", "labs_pending_autostart_changes"
        ).forEach {
            assertFalse(SettingsBackupSchema.isSetting(it))
            assertNull(SettingsBackupSchema.setting(it, Value.Bool(true)))
        }
    }

    @Test
    fun `a list keeps only what is an app`() {
        val accepted = SettingsBackupSchema.setting(
            "firewall_blocked_packages",
            Value.StringSetValue(setOf("com.example", "10:com.example.work", "android", "a; reboot", "x\$(id)"))
        )
        assertEquals(
            Value.StringSetValue(setOf("com.example", "10:com.example.work", "android")),
            accepted
        )
    }

    @Test
    fun `the modes autostart restores are kept, and only those`() {
        val accepted = SettingsBackupSchema.setting(
            "labs_autostart_modes",
            Value.StringSetValue(
                setOf("ignore=com.example", "foreground=10:com.example.work", "allow=com.a", "deny; x=com.a", "ignore=a;b", "ignore")
            )
        )
        assertEquals(
            Value.StringSetValue(setOf("ignore=com.example", "foreground=10:com.example.work")),
            accepted
        )
    }

    @Test
    fun `what follows a prefix is checked too`() {
        assertNotNull(SettingsBackupSchema.setting("firewall_app_mode_com.example", text("FOREGROUND_ONLY")))
        assertNull(SettingsBackupSchema.setting("firewall_app_mode_a;b", text("FOREGROUND_ONLY")))
        assertNull(SettingsBackupSchema.setting("firewall_app_mode_com.example", text("SOMETHING")))
        assertNotNull(
            SettingsBackupSchema.setting("hiding_apps_USB_DEBUGGING", Value.StringSetValue(setOf("com.example")))
        )
        assertNull(SettingsBackupSchema.setting("hiding_apps_NOTHING", Value.StringSetValue(setOf("com.example"))))
    }

    @Test
    fun `accessibility takes services and nothing else`() {
        assertNotNull(SettingsBackupSchema.accessibility("pinned", text("com.example/com.example.Service:")))
        assertNull(SettingsBackupSchema.accessibility("pinned", text("com.example/.A; settings put")))
        assertNull(SettingsBackupSchema.accessibility("other", Value.Bool(true)))
    }

    @Test
    fun `a restore never loosens a security setting`() {
        val result = SettingsBackupSchema.guarded(
            had = mapOf("require_grant_authentication" to true, "module_access_mode" to "safe"),
            wants = mapOf(
                "require_intent_token" to Value.Bool(false),
                "require_grant_authentication" to Value.Bool(false),
                "module_allow_background" to Value.Bool(true),
                "module_access_mode" to text("full"),
            )
        )
        assertEquals(Value.Bool(true), result["require_intent_token"])
        assertEquals(Value.Bool(true), result["require_grant_authentication"])
        assertEquals(Value.Bool(false), result["module_allow_background"])
        assertEquals(text("safe"), result["module_access_mode"])
    }

    @Test
    fun `a restore may tighten one, and keeps what both agree on`() {
        val result = SettingsBackupSchema.guarded(
            had = mapOf(
                "require_intent_token" to false,
                "module_access_mode" to "full",
                "module_allow_background" to true
            ),
            wants = mapOf(
                "secure_quick_tiles" to Value.Bool(true),
                "module_access_mode" to text("full"),
            )
        )
        assertEquals(Value.Bool(false), result["require_intent_token"])
        assertEquals(Value.Bool(true), result["secure_quick_tiles"])
        assertEquals(text("full"), result["module_access_mode"])
        assertEquals(Value.Bool(false), result["module_allow_background"])
        assertTrue(result.keys.all(SettingsBackupSchema::isSetting))
    }
}
