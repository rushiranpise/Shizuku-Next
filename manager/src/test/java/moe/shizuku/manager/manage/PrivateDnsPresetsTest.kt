package moe.shizuku.manager.manage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateDnsPresetsTest {

    @Test
    fun everyPresetHasAValidUniqueNameAndHostname() {
        val presets = PrivateDnsPresets.all
        assertTrue(presets.size >= 32)
        assertEquals(presets.size, presets.map { it.hostname }.toSet().size)
        assertEquals(presets.size, presets.map { it.name.lowercase() }.toSet().size)
        presets.forEach { preset ->
            assertFalse("Blank name", preset.name.isBlank())
            assertTrue(
                "Name too long: ${preset.name}",
                preset.name.length <= PrivateDns.MAX_PROFILE_NAME_LENGTH
            )
            assertTrue(
                "Invalid hostname: ${preset.hostname}",
                PrivateDns.isValidHostname(preset.hostname)
            )
        }
    }

    @Test
    fun presetsCoverTheProvidersFromTheReferenceAppsAndBackup() {
        val hostnames = PrivateDnsPresets.all.map { it.hostname }.toSet()
        listOf(
            "dns.adguard-dns.com",
            "one.one.one.one",
            "dns.google",
            "dns.quad9.net",
            "dns.nextdns.io",
            "dns.opendns.com",
            "dnsforge.de",
            "root.hagezi.org",
            "dns.mullvad.net",
            "family-filter-dns.cleanbrowsing.org",
            "family.dot.dns.yandex.net",
            "family.canadianshield.cira.ca"
        ).forEach { hostname ->
            assertTrue("Missing $hostname", hostname in hostnames)
        }
    }
}
