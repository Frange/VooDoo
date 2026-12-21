package app.voodoo.android

import org.junit.Assert.*
import org.junit.Test

class BlockRulesTest {
    private val set = setOf("doubleclick.net", "ads.example.com", "tracker.io")

    @Test fun bloqueaDominioYSubdominios() {
        assertTrue(BlockRules.domainBlocked(set, "doubleclick.net"))
        assertTrue(BlockRules.domainBlocked(set, "static.doubleclick.net"))
        assertTrue(BlockRules.domainBlocked(set, "A.B.Tracker.io"))
        assertFalse(BlockRules.domainBlocked(set, "example.com"))
        assertFalse(BlockRules.domainBlocked(set, "net"))
        assertFalse(BlockRules.domainBlocked(set, null))
    }

    @Test fun gestorDeEtiquetasSeDejaPasar() {
        val s = setOf("googletagmanager.com")
        assertFalse(BlockRules.domainBlocked(s, "www.googletagmanager.com"))
    }

    @Test fun siteOf() {
        assertEquals("example.com", BlockRules.siteOf("www.example.com"))
        assertEquals("example.com", BlockRules.siteOf("m.cdn.example.com"))
        assertEquals("bbc.co.uk", BlockRules.siteOf("news.bbc.co.uk"))
    }

    @Test fun rutaDeAnunciosSoloEnTerceros() {
        assertTrue(BlockRules.thirdPartyAdPath("miweb.com", "cdn.otro.com", "/ads/banner.js"))
        assertTrue(BlockRules.thirdPartyAdPath("miweb.com", "x.otro.com", "/pagead/show"))
        // Una ruta de anuncios del PROPIO sitio nunca se bloquea.
        assertFalse(BlockRules.thirdPartyAdPath("miweb.com", "static.miweb.com", "/ads/banner.js"))
        assertFalse(BlockRules.thirdPartyAdPath("miweb.com", "cdn.otro.com", "/img/foto.jpg"))
        // "roads" o "leads" no son "ads".
        assertFalse(BlockRules.thirdPartyAdPath("miweb.com", "cdn.otro.com", "/roads/map.js"))
        assertFalse(BlockRules.thirdPartyAdPath("miweb.com", "cdn.otro.com", "/leads/form"))
    }
}
