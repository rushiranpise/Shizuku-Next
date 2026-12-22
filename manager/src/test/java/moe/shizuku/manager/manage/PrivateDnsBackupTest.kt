package moe.shizuku.manager.manage

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateDnsBackupTest {

    @Test
    fun hostnameValidationAcceptsDnsNames() {
        assertTrue(PrivateDns.isValidHostname("dns.example.com"))
        assertTrue(PrivateDns.isValidHostname("one.one.one.one"))
        assertTrue(PrivateDns.isValidHostname("a-b.c1.example"))
        assertTrue(PrivateDns.isValidHostname("localhost"))
        assertTrue(PrivateDns.isValidHostname("  dns.example.com  "))
        assertTrue(PrivateDns.isValidHostname("DNS.EXAMPLE.COM"))
        // QuickTile Settings uses Unicode letters and digits, so the same rule is kept here.
        assertTrue(PrivateDns.isValidHostname("münchen.example"))
        assertTrue(PrivateDns.isValidHostname("dns.例子.测试"))
        assertTrue(PrivateDns.isValidHostname("tls://dns.google"))
        assertTrue(PrivateDns.isValidHostname("dns.google/"))
    }

    @Test
    fun hostnameValidationRejectsBadNames() {
        assertFalse(PrivateDns.isValidHostname(""))
        assertFalse(PrivateDns.isValidHostname("   "))
        assertFalse(PrivateDns.isValidHostname(".example.com"))
        assertFalse(PrivateDns.isValidHostname("example.com."))
        assertFalse(PrivateDns.isValidHostname("example..com"))
        assertFalse(PrivateDns.isValidHostname("-bad.example.com"))
        assertFalse(PrivateDns.isValidHostname("bad-.example.com"))
        assertFalse(PrivateDns.isValidHostname("bad_example.com"))
        assertFalse(PrivateDns.isValidHostname("bad example.com"))
        assertFalse(PrivateDns.isValidHostname("dns.example.com/path"))
        assertFalse(PrivateDns.isValidHostname("1.1.1.1"))
        assertFalse(PrivateDns.isValidHostname("2606:4700:4700::1111"))
        assertFalse(PrivateDns.isValidHostname("a".repeat(64) + ".example.com"))
        assertFalse(PrivateDns.isValidHostname("a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(63) + ".com"))
        // IDN conversion fails for this label, so it must not pass as raw Unicode.
        assertFalse(PrivateDns.isValidHostname(tooLongIdnName() + ".com"))
    }

    @Test
    fun normalizeHostnameTrimsLowercasesAndConvertsIdn() {
        assertEquals("dns.example.com", PrivateDns.normalizeHostname("  DNS.Example.COM "))
        assertEquals("dns.example.com", PrivateDns.normalizeHostname("tls://DNS.Example.COM/"))
        assertEquals("xn--mnchen-3ya.example", PrivateDns.normalizeHostname("münchen.example"))
        assertTrue(PrivateDns.normalizeHostname("dns.例子.测试").startsWith("dns.xn--"))
    }

    @Test
    fun hostnameProblemSaysWhatToFix() {
        assertEquals(PrivateDns.HostnameProblem.NONE, PrivateDns.hostnameProblem("dns.google"))
        assertEquals(PrivateDns.HostnameProblem.NONE, PrivateDns.hostnameProblem("tls://dns.google/"))
        assertEquals(PrivateDns.HostnameProblem.EMPTY, PrivateDns.hostnameProblem("   "))
        assertEquals(PrivateDns.HostnameProblem.IP_ADDRESS, PrivateDns.hostnameProblem("1.1.1.1"))
        assertEquals(
            PrivateDns.HostnameProblem.IP_ADDRESS,
            PrivateDns.hostnameProblem("2606:4700:4700::1111")
        )
        assertEquals(
            PrivateDns.HostnameProblem.URL_SCHEME,
            PrivateDns.hostnameProblem("https://dns.google")
        )
        assertEquals(PrivateDns.HostnameProblem.URL_PATH, PrivateDns.hostnameProblem("dns.google/path"))
        assertEquals(PrivateDns.HostnameProblem.PORT, PrivateDns.hostnameProblem("dns.google:853"))
        assertEquals(PrivateDns.HostnameProblem.INVALID, PrivateDns.hostnameProblem("bad_host.example"))
        assertEquals(
            PrivateDns.HostnameProblem.INVALID,
            PrivateDns.hostnameProblem(tooLongIdnName() + ".com")
        )
    }

    @Test
    fun hasHostnameFindsDuplicatesExceptTheSameProfile() {
        val profiles = listOf(
            PrivateDns.Profile("one", "One", "dns.example.com"),
            PrivateDns.Profile("two", "Two", "dns2.example.com")
        )
        assertTrue(PrivateDns.hasHostname(profiles, "DNS.EXAMPLE.COM"))
        assertTrue(PrivateDns.hasHostname(profiles, "dns2.example.com", exceptId = "one"))
        assertFalse(PrivateDns.hasHostname(profiles, "dns2.example.com", exceptId = "two"))
        assertFalse(PrivateDns.hasHostname(profiles, "dns3.example.com"))
    }

    @Test
    fun decodeQuickTileBackupReadsDnsHostnames() {
        val text = """
            {
              "schemaVersion": 1,
              "exportedAtEpochMillis": 1730000000000,
              "exportedAtIso8601": "2024-10-27T00:00:00Z",
              "dns": {
                "toggleOff": true,
                "toggleAuto": true,
                "hostnames": [
                  {
                    "id": "11111111-1111-1111-1111-111111111111",
                    "name": "My Cloudflare",
                    "hostname": "cloudflare.example.com",
                    "isPredefined": false,
                    "isSelectedForCycle": true
                  },
                  {
                    "id": "cloudflare_default",
                    "name": "Cloudflare",
                    "hostname": "1dot1dot1dot1.cloudflare-dns.com",
                    "isPredefined": true,
                    "isSelectedForCycle": true,
                    "descriptionResId": 2131493005
                  },
                  {
                    "id": "22222222-2222-2222-2222-222222222222",
                    "name": "AdGuard",
                    "hostname": "dns.adguard-dns.com",
                    "isPredefined": false,
                    "isSelectedForCycle": false
                  }
                ],
                "sortMode": "alphabetical"
              },
              "usb": {},
              "shortcuts": {},
              "features": {}
            }
        """.trimIndent()

        val decoded = PrivateDnsBackup.decode(text)
        assertNotNull(decoded)
        decoded!!
        assertEquals(3, decoded.profiles.size)
        assertEquals(0, decoded.skipped)
        assertEquals("My Cloudflare", decoded.profiles[0].name)
        assertEquals("cloudflare.example.com", decoded.profiles[0].hostname)
        assertFalse(decoded.profiles[0].isPredefined)
        assertEquals("cloudflare_default", decoded.profiles[1].id)
        assertTrue(decoded.profiles[1].isPredefined)
        // A known built-in takes QuickTile Settings' canonical fields, like its restore does.
        assertEquals("Cloudflare (1.1.1.1)", decoded.profiles[1].name)
        assertEquals("one.one.one.one", decoded.profiles[1].hostname)
        assertEquals(2131493005, decoded.profiles[1].descriptionResId)
        assertFalse(decoded.profiles[2].isSelectedForCycle)
        assertNull(decoded.profiles[2].descriptionResId)
    }

    @Test
    fun decodeAcceptsBareArrayAndHostnamesOnlyObject() {
        val array = """
            [
              {"name": "Quad9", "hostname": "dns.quad9.net"}
            ]
        """.trimIndent()
        val fromArray = PrivateDnsBackup.decode(array)
        assertNotNull(fromArray)
        assertEquals(1, fromArray!!.profiles.size)
        assertTrue(fromArray.profiles[0].id.isNotEmpty())
        assertTrue(fromArray.profiles[0].isSelectedForCycle)

        val objectText = """
            {"hostnames": [{"id": "custom", "name": "Quad9", "hostname": "DNS.QUAD9.NET"}]}
        """.trimIndent()
        val fromObject = PrivateDnsBackup.decode(objectText)
        assertNotNull(fromObject)
        assertEquals("dns.quad9.net", fromObject!!.profiles[0].hostname)
    }

    @Test
    fun decodeSkipsInvalidEntriesAndMakesDuplicateIdsUnique() {
        val text = """
            {
              "dns": {
                "hostnames": [
                  {"id": "same", "name": "Good", "hostname": "dns.example.com"},
                  {"id": "same", "name": "Second", "hostname": "dns2.example.com"},
                  {"id": "bad-host", "name": "Bad", "hostname": "not a host"},
                  {"id": "no-name", "name": "  ", "hostname": "dns3.example.com"},
                  {"id": "no-host", "name": "No host"},
                  "not an object"
                ]
              }
            }
        """.trimIndent()

        val decoded = PrivateDnsBackup.decode(text)
        assertNotNull(decoded)
        decoded!!
        assertEquals(2, decoded.profiles.size)
        assertEquals(4, decoded.skipped)
        assertEquals("same", decoded.profiles[0].id)
        assertTrue(decoded.profiles[1].id.isNotEmpty())
        assertTrue(decoded.profiles[1].id != decoded.profiles[0].id)
    }

    @Test
    fun decodeAppliesQuickTileSettingsBuiltInAndLimitRules() {
        val hostnames = JSONArray()
        hostnames.put(
            JSONObject()
                .put("id", "cloudflare_default")
                .put("name", "Custom borrowing a built-in id")
                .put("hostname", "dns.example.com")
        )
        hostnames.put(
            JSONObject()
                .put("id", "unknown_default")
                .put("name", "Unknown built-in")
                .put("hostname", "builtin.example.com")
                .put("isPredefined", true)
        )
        hostnames.put(
            JSONObject()
                .put("id", "quad9_default")
                .put("isPredefined", true)
                .put("isSelectedForCycle", false)
        )
        for (index in 0 until 252) {
            hostnames.put(
                JSONObject()
                    .put("id", "custom-$index")
                    .put("name", "Profile $index")
                    .put("hostname", "dns$index.example.com")
            )
        }

        val root = JSONObject().put("dns", JSONObject().put("hostnames", hostnames))
        val decoded = PrivateDnsBackup.decode(root.toString())
        assertNotNull(decoded)
        decoded!!
        assertEquals(251, decoded.profiles.size)
        assertEquals(4, decoded.skipped)

        val custom = decoded.profiles[0]
        assertFalse(custom.isPredefined)
        assertTrue(custom.id != "cloudflare_default")
        assertTrue(custom.id.isNotEmpty())
        assertNull(custom.descriptionResId)

        val quad9 = decoded.profiles[1]
        assertEquals("quad9_default", quad9.id)
        assertTrue(quad9.isPredefined)
        assertEquals("Quad9 Security", quad9.name)
        assertEquals("dns.quad9.net", quad9.hostname)
        assertFalse(quad9.isSelectedForCycle)

        val customCount = decoded.profiles.count { !it.isPredefined }
        assertEquals(PrivateDns.MAX_CUSTOM_PROFILES, customCount)
    }

    @Test
    fun decodeReadsPrivateDnsQuickSettingBackup() {
        val text = """
            {
              "version": "1",
              "dnsOffToggle": true,
              "dnsAutoToggle": true,
              "requireUnlock": false,
              "showInTileTitle": false,
              "dnsAutoAsInactiveTile": false,
              "dnsOffShortcut": true,
              "dnsAutoShortcut": true,
              "dnsToggleShortcut": true,
              "dnsProviders": [
                {
                  "hostname": "one.one.one.one",
                  "label": "Cloudflare",
                  "shortcutEnabled": false,
                  "enabled": true,
                  "iconBase64": null
                },
                {
                  "hostname": "DNS.QUAD9.NET",
                  "label": null,
                  "shortcutEnabled": false,
                  "enabled": false
                },
                {
                  "hostname": "ONE.ONE.ONE.ONE",
                  "label": "Duplicate",
                  "shortcutEnabled": false,
                  "enabled": false
                },
                {
                  "hostname": "bad host",
                  "label": "Bad",
                  "shortcutEnabled": false,
                  "enabled": true
                }
              ]
            }
        """.trimIndent()

        val decoded = PrivateDnsBackup.decode(text)
        assertNotNull(decoded)
        decoded!!
        assertEquals(2, decoded.profiles.size)
        assertEquals(2, decoded.skipped)
        assertEquals("Cloudflare", decoded.profiles[0].name)
        assertEquals("one.one.one.one", decoded.profiles[0].hostname)
        assertTrue(decoded.profiles[0].isSelectedForCycle)
        assertFalse(decoded.profiles[0].isPredefined)
        assertEquals("dns.quad9.net", decoded.profiles[1].name)
        assertEquals("dns.quad9.net", decoded.profiles[1].hostname)
        assertFalse(decoded.profiles[1].isSelectedForCycle)
    }

    @Test
    fun decodeDropsDuplicateHostnamesAndPrefersPredefinedProfiles() {
        val text = """
            {
              "dns": {
                "hostnames": [
                  {"id": "custom-1", "name": "adguard dns", "hostname": "dns.adguard-dns.com"},
                  {"id": "adguard_default", "isPredefined": true},
                  {"id": "custom-2", "name": "Quad9 copy", "hostname": "dns.quad9.net"},
                  {"id": "quad9_default", "isPredefined": true},
                  {"id": "custom-3", "name": "First", "hostname": "dns.example.com"},
                  {"id": "custom-4", "name": "Second", "hostname": "DNS.EXAMPLE.COM"},
                  {"id": "custom-5", "name": "AdGuard again", "hostname": "dns.adguard-dns.com"}
                ]
              }
            }
        """.trimIndent()

        val decoded = PrivateDnsBackup.decode(text)
        assertNotNull(decoded)
        decoded!!
        assertEquals(3, decoded.profiles.size)
        assertEquals(4, decoded.skipped)
        assertEquals("adguard_default", decoded.profiles[0].id)
        assertEquals("quad9_default", decoded.profiles[1].id)
        assertEquals("custom-3", decoded.profiles[2].id)
        assertEquals(2, decoded.profiles.count { it.isPredefined })
        assertEquals(1, decoded.profiles.count { !it.isPredefined })
    }

    @Test
    fun decodeMigratesRetiredAdGuardHostnameAndCollapsesDuplicates() {
        val text = """
            {
              "dns": {
                "hostnames": [
                  {"id": "old", "name": "Old AdGuard", "hostname": "dns.adguard.com"},
                  {"id": "new", "name": "New AdGuard", "hostname": "dns.adguard-dns.com"}
                ]
              }
            }
        """.trimIndent()

        val decoded = PrivateDnsBackup.decode(text)
        assertNotNull(decoded)
        decoded!!
        assertEquals(1, decoded.profiles.size)
        assertEquals(1, decoded.skipped)
        assertEquals("old", decoded.profiles[0].id)
        assertEquals("dns.adguard-dns.com", decoded.profiles[0].hostname)
    }

    @Test
    fun decodeReadsLegacyMinifiedQuickTileBackup() {
        val text = """
            {
              "a": 1730000000000,
              "b": "2024-10-27T00:00:00Z",
              "c": {
                "a": true,
                "b": true,
                "c": [
                  {"a": "minified-legacy", "b": "Legacy 1.3", "c": "legacy13.example.com", "d": false, "e": true},
                  {"a": "quad9_default", "b": "Old Quad9", "c": "old.example.com", "d": true, "e": false, "f": 123}
                ],
                "d": false,
                "e": false,
                "f": 5,
                "g": false,
                "h": "tile_only",
                "i": false,
                "j": "tile_only",
                "k": "off",
                "l": null,
                "m": "opportunistic",
                "n": null
              },
              "d": {"a": true, "b": true, "c": false, "d": false, "e": false, "f": 5, "g": false},
              "e": {"a": [], "b": [], "c": false},
              "f": {}
            }
        """.trimIndent()

        val decoded = PrivateDnsBackup.decode(text)
        assertNotNull(decoded)
        decoded!!
        assertEquals(2, decoded.profiles.size)
        assertEquals(0, decoded.skipped)
        assertEquals("Legacy 1.3", decoded.profiles[0].name)
        assertEquals("legacy13.example.com", decoded.profiles[0].hostname)
        assertEquals("quad9_default", decoded.profiles[1].id)
        assertEquals("Quad9 Security", decoded.profiles[1].name)
        assertEquals("dns.quad9.net", decoded.profiles[1].hostname)
        assertFalse(decoded.profiles[1].isSelectedForCycle)
        assertEquals(123, decoded.profiles[1].descriptionResId)
    }

    @Test
    fun decodeRejectsTextThatIsNotAProfileFile() {
        assertNull(PrivateDnsBackup.decode(""))
        assertNull(PrivateDnsBackup.decode("not json"))
        assertNull(PrivateDnsBackup.decode("{\"dns\": {}}"))
        assertNull(PrivateDnsBackup.decode("{}"))
    }

    @Test
    fun exportWritesQuickTileSettingsSkeletonAndRoundTrips() {
        val profiles = listOf(
            PrivateDns.Profile(
                id = "cloudflare_default",
                name = "Cloudflare (1.1.1.1)",
                hostname = "one.one.one.one",
                isPredefined = true,
                isSelectedForCycle = true,
                descriptionResId = 7
            ),
            PrivateDns.Profile(
                id = "custom-id",
                name = "Mine",
                hostname = "dns.example.com",
                isPredefined = false,
                isSelectedForCycle = false
            )
        )

        val text = PrivateDnsBackup.encodeExport(profiles, 1730000000000L, requireUnlock = true)
        val root = JSONObject(text)
        assertEquals(1, root.getInt("schemaVersion"))
        assertEquals(1730000000000L, root.getLong("exportedAtEpochMillis"))
        assertTrue(root.getString("exportedAtIso8601").endsWith("Z"))
        assertTrue(root.has("usb"))
        assertTrue(root.has("shortcuts"))
        assertTrue(root.has("features"))

        val dns = root.getJSONObject("dns")
        assertTrue(dns.getBoolean("toggleOff"))
        assertTrue(dns.getBoolean("toggleAuto"))
        assertTrue(dns.getBoolean("requireUnlock"))
        assertEquals("alphabetical", dns.getString("sortMode"))
        assertEquals(5, dns.getInt("autoRevertDelaySeconds"))
        assertEquals("tile_only", dns.getString("vpnDetectionMode"))
        assertEquals("tile_only", dns.getString("networkTypeDetectionMode"))
        assertEquals("off", dns.getString("dnsStateOnWifi"))
        assertEquals("opportunistic", dns.getString("dnsStateOnMobile"))
        assertEquals(0, dns.getJSONArray("wifiNetworkRules").length())
        assertEquals(0, dns.getJSONArray("knownWifiNetworks").length())

        val usb = root.getJSONObject("usb")
        assertTrue(usb.getBoolean("toggleEnable"))
        assertTrue(usb.getBoolean("toggleDisable"))
        assertFalse(usb.getBoolean("alsoHideDevOptions"))
        assertEquals(5, usb.getInt("autoRevertDelaySeconds"))

        val shortcuts = root.getJSONObject("shortcuts")
        assertEquals(0, shortcuts.getJSONArray("enabledShortcutIds").length())
        assertEquals(0, shortcuts.getJSONArray("favoriteShortcutIds").length())

        val hostnames = dns.getJSONArray("hostnames")
        assertEquals(2, hostnames.length())
        assertEquals("cloudflare_default", hostnames.getJSONObject(0).getString("id"))
        assertTrue(hostnames.getJSONObject(0).getBoolean("isPredefined"))
        assertEquals(7, hostnames.getJSONObject(0).getInt("descriptionResId"))
        assertEquals("custom-id", hostnames.getJSONObject(1).getString("id"))
        assertFalse(hostnames.getJSONObject(1).getBoolean("isSelectedForCycle"))

        val decoded = PrivateDnsBackup.decode(text)
        assertNotNull(decoded)
        assertEquals(profiles, decoded!!.profiles)
    }

    @Test
    fun encodeStoredDecodesBackToTheSameProfiles() {
        val profiles = listOf(
            PrivateDns.Profile("id-1", "One", "dns.example.com"),
            PrivateDns.Profile("id-2", "Two", "dns2.example.com", isSelectedForCycle = false)
        )
        val stored = PrivateDnsBackup.encodeStored(profiles)
        assertTrue(stored.startsWith("["))
        val decoded = PrivateDnsBackup.decode(stored)
        assertEquals(profiles, decoded?.profiles)
    }

    @Test
    fun exportEscapesProfileTextThroughJson() {
        val profiles = listOf(
            PrivateDns.Profile("id-1", "Quote \" and \\ slash", "dns.example.com")
        )
        val text = PrivateDnsBackup.encodeExport(profiles, 0L, requireUnlock = false)
        val hostnames = JSONObject(text).getJSONObject("dns").getJSONArray("hostnames")
        val array = hostnames
        assertEquals("Quote \" and \\ slash", array.getJSONObject(0).getString("name"))
        assertEquals(profiles, PrivateDnsBackup.decode(text)?.profiles)
    }

    private fun tooLongIdnName(): String = buildString {
        for (index in 0 until 45) append((0x4E00 + index).toChar())
    }
}
