package app.halo.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingTest {
    private fun plan(
        mode: Mode,
        categories: Set<String> = emptySet(),
        sites: List<UserSite> = emptyList(),
        leak: Boolean = true,
    ) = ConfigBuilder.routing(mode, categories, sites, setOf("blocked.app"), true, leak, Doh.Google)

    private val vpnDns = "${Doh.Google.url}#VPN"
    private val vpnTail = listOf("NETWORK,UDP,VPN", "NETWORK,UDP,REJECT", "MATCH,VPN")

    @Test fun blockedRussianDomainsWinBeforeDomesticExceptionsEvenWithoutRknCategory() {
        val (rules, dns) = plan(Mode.ExceptRu)
        val blocked = rules.indexOf("GEOSITE,ru-blocked,VPN")
        assertTrue(blocked >= 0)
        assertEquals("AND,((NETWORK,UDP),(GEOSITE,ru-blocked)),REJECT", rules[blocked + 1])
        for (direct in listOf("GEOSITE,ru-available-only-inside", "GEOSITE,category-ru",
            "DOMAIN-SUFFIX,ru", "DOMAIN-SUFFIX,su", "DOMAIN-SUFFIX,xn--p1ai", "DOMAIN-SUFFIX,sberbank.com", "GEOIP,RU")) {
            assertTrue(direct, rules.indexOf("$direct,DIRECT") > blocked + 1)
        }
        assertEquals(vpnTail, rules.takeLast(3))
        assertEquals("geosite:ru-blocked", dns.keys.first())
        assertEquals(vpnDns, dns.values.first())
        for (key in listOf("+.ru", "+.su", "+.xn--p1ai", "+.sberbank.com")) {
            assertEquals("https://77.88.8.8/dns-query", dns[key])
        }
    }

    @Test fun manualRulesPrecedeListsAndProtectInternationalDomains() {
        val (rules, dns) = plan(Mode.ExceptRu, sites = listOf(
            UserSite("пример.рф", SiteAction.Vpn), UserSite("vk.company", SiteAction.Vpn),
            UserSite("example.org", SiteAction.Direct), UserSite("example.ru", SiteAction.Block),
        ))
        val beforeLists = rules.takeWhile { it != "GEOSITE,category-ads-all,REJECT" }
        val domain = "xn--e1afmkfd.xn--p1ai"
        assertTrue("DOMAIN-SUFFIX,$domain,VPN" in beforeLists)
        assertTrue("AND,((NETWORK,UDP),(DOMAIN-SUFFIX,$domain)),REJECT" in beforeLists)
        assertTrue("DOMAIN-SUFFIX,example.org,DIRECT" in beforeLists)
        assertTrue("DOMAIN-SUFFIX,example.ru,REJECT" in beforeLists)
        assertEquals(vpnDns, dns["+.$domain"])
        assertEquals(vpnDns, dns["+.vk.company"])
        assertEquals("PROCESS-NAME,blocked.app,REJECT", rules[1])
    }

    @Test fun selectedCategoriesGuardUdpAndRespectDisabledRkn() {
        val (rules, dns) = plan(Mode.Blocked, setOf("telegram"), leak = false)
        val ip = rules.indexOf("GEOIP,telegram,VPN,no-resolve")
        assertTrue(ip >= 0)
        assertEquals("AND,((NETWORK,UDP),(GEOIP,telegram,no-resolve)),REJECT", rules[ip + 1])
        assertTrue("AND,((NETWORK,UDP),(GEOSITE,telegram)),REJECT" in rules)
        assertFalse(rules.any { "ru-blocked" in it })
        assertEquals("MATCH,DIRECT", rules.last())
        assertEquals(mapOf("geosite:telegram" to vpnDns), dns)
    }

    @Test fun globalHasNoRussianExceptions() {
        val (rules, dns) = plan(Mode.Global)
        assertFalse(rules.any { it == "GEOIP,RU,DIRECT" || it.startsWith("DOMAIN-SUFFIX,ru,") })
        assertEquals(vpnTail, rules.takeLast(3))
        assertEquals(mapOf("geosite:ru-blocked" to vpnDns), dns)
    }

    @Test fun disabledLeakProtectionKeepsBlockedDnsButRemovesStunOverrides() {
        val (rules, dns) = plan(Mode.ExceptRu, leak = false)
        assertEquals(mapOf("geosite:ru-blocked" to vpnDns), dns)
        assertFalse(rules.any { "DST-PORT" in it })
        val guarded = plan(Mode.ExceptRu).rules.filter { "DST-PORT" in it }
        assertEquals(listOf("VPN", "REJECT"), guarded.map { it.substringAfterLast(',') })
    }
}
