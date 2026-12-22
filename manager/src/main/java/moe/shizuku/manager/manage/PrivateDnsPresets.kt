package moe.shizuku.manager.manage

/**
 * Ready-made DNS providers and their filtering variants.
 *
 * The list comes from three places: the public resolver catalog in ADNS (AdGuard, Cloudflare,
 * Google, Quad9, OpenDNS, DNSForge and HaGeZi), the hostname suggestions in Private DNS Quick
 * Setting (Mullvad), and the profiles in the backup attached to the issue (NextDNS,
 * CleanBrowsing, Yandex and CIRA). Every entry is a plain DoT hostname that Android Private DNS
 * accepts.
 *
 * Presets only fill the two fields in the Add DNS dialog. The saved profile is still an ordinary
 * custom profile, so the person can rename it, edit it, or delete it like any other.
 */
object PrivateDnsPresets {

    data class Preset(
        val name: String,
        val hostname: String
    )

    val all: List<Preset> = listOf(
        Preset("AdGuard DNS", "dns.adguard-dns.com"),
        Preset("AdGuard Unfiltered", "unfiltered.adguard-dns.com"),
        Preset("AdGuard Family", "family.adguard-dns.com"),
        Preset("Cloudflare", "one.one.one.one"),
        Preset("Cloudflare Security", "security.cloudflare-dns.com"),
        Preset("Cloudflare Family", "family.cloudflare-dns.com"),
        Preset("Google DNS", "dns.google"),
        Preset("Quad9", "dns.quad9.net"),
        Preset("Quad9 ECS", "dns11.quad9.net"),
        Preset("Quad9 Unsecured", "dns10.quad9.net"),
        Preset("NextDNS", "dns.nextdns.io"),
        Preset("OpenDNS", "dns.opendns.com"),
        Preset("OpenDNS FamilyShield", "familyshield.opendns.com"),
        Preset("DNSForge", "dnsforge.de"),
        Preset("DNSForge Clean", "clean.dnsforge.de"),
        Preset("DNSForge Hard", "hard.dnsforge.de"),
        Preset("DNSForge Blank", "blank.dnsforge.de"),
        Preset("HaGeZi Root", "root.hagezi.org"),
        Preset("HaGeZi Wurzn", "wurzn.hagezi.org"),
        Preset("HaGeZi Juuri", "juuri.hagezi.org"),
        Preset("HaGeZi Threats", "ctif.hagezi.org"),
        Preset("Mullvad DNS", "dns.mullvad.net"),
        Preset("Mullvad Adblock", "adblock.dns.mullvad.net"),
        Preset("Mullvad Base", "base.dns.mullvad.net"),
        Preset("Mullvad Extended", "extended.dns.mullvad.net"),
        Preset("Mullvad Family", "family.dns.mullvad.net"),
        Preset("Mullvad All", "all.dns.mullvad.net"),
        Preset("CleanBrowsing Family", "family-filter-dns.cleanbrowsing.org"),
        Preset("CleanBrowsing Adult", "adult-filter-dns.cleanbrowsing.org"),
        Preset("CleanBrowsing Security", "security-filter-dns.cleanbrowsing.org"),
        Preset("Yandex Family", "family.dot.dns.yandex.net"),
        Preset("CIRA Shield Family", "family.canadianshield.cira.ca")
    )
}
