package app.halo.vpn.core

import org.junit.Assert.*
import org.junit.Test

class AppRoutesTest {
    @Test fun defaultAndOverrides() {
        val rules = AppRoutes()
        assertEquals(AppRoute.Rules, rules.route("new.app"))
        val vpn = rules.assign(setOf("chat.app", "game.app"), AppRoute.Vpn)
        val mixed = vpn.assign(setOf("game.app"), AppRoute.Direct)
        assertEquals(AppRoute.Vpn, mixed.route("chat.app"))
        assertEquals(setOf("game.app"), mixed.excluded(emptySet()))
        assertTrue(mixed.excluded(setOf("game.app")).isEmpty())
        assertFalse("game.app" in mixed.vpn)
        assertEquals(rules, mixed.assign(setOf("game.app", "chat.app"), AppRoute.Rules))
    }

    @Test fun oldProfilesPreserveTheActiveList() {
        val selected = AppRoutes.legacy(true, setOf("browser"), setOf("stale"))
        assertEquals(AppRoute.Rules, selected.route("browser"))
        assertEquals(AppRoute.Direct, selected.route("new.app"))
        assertEquals(setOf("browser", "blocked"), selected.allowed(setOf("blocked")))
        val except = AppRoutes.legacy(false, setOf("stale"), setOf("bank"))
        assertEquals(AppRoute.Direct, except.route("bank"))
        assertEquals(AppRoute.Rules, except.route("stale"))
    }

    @Test fun appVpnPrecedesSiteRoutesAndKeepsFirewall() {
        for (mode in Mode.entries) {
            val r = ConfigBuilder.routing(mode, emptySet(),
                listOf(UserSite("example.ru", SiteAction.Direct), UserSite("deny.ru", SiteAction.Block)),
                setOf("blocked.app"), true, true, Doh.Google, setOf("chat.app", "blocked.app")).rules
            val vpn = r.indexOf("PROCESS-NAME,chat.app,VPN")
            assertTrue(vpn >= 0)
            assertTrue(r.indexOf("DOMAIN-SUFFIX,deny.ru,REJECT") in 0 until vpn)
            assertTrue(r.indexOf("DOMAIN-SUFFIX,example.ru,DIRECT") > vpn)
            assertTrue("PROCESS-NAME,blocked.app,REJECT" in r)
            assertFalse("PROCESS-NAME,blocked.app,VPN" in r)
            assertEquals("AND,((NETWORK,UDP),(PROCESS-NAME,chat.app)),REJECT", r[vpn + 1])
        }
    }
}
