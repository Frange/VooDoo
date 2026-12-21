package app.voodoo.android

/** Reglas puras de bloqueo (sin Android), para poder probarlas. */
object BlockRules {
    /** El dominio o cualquiera de sus padres está en la lista (sin pasar del segundo nivel: "a.b" sí, "b" no). */
    fun domainBlocked(set: Set<String>, host: String?): Boolean {
        var h = host?.lowercase() ?: return false
        // Gestor de etiquetas: muchas webs dependen de él para su propio código; lo que cargue se bloquea por dominio.
        if (h == "googletagmanager.com" || h.endsWith(".googletagmanager.com")) return false
        while (true) {
            if (h in set) return true
            val i = h.indexOf('.')
            if (i < 0 || h.indexOf('.', i + 1) < 0) return false
            h = h.substring(i + 1)
        }
    }

    /** Dominio "de sitio" aproximado: los dos últimos tramos (tres si el penúltimo es co/com/org/net/gov/edu). */
    fun siteOf(host: String?): String? {
        val parts = host?.lowercase()?.removePrefix("www.")?.split('.') ?: return null
        if (parts.size < 2) return host
        val second = parts[parts.size - 2]
        return if (parts.size >= 3 && second in setOf("co", "com", "org", "net", "gov", "edu", "ac")) parts.takeLast(3).joinToString(".")
        else parts.takeLast(2).joinToString(".")
    }

    private val AD_PATH = Regex(
        """(^|/)(ads|adserver|adservice|adframe|adsense|adsbygoogle|pagead|popunder|popads|advertising|advertisement)(/|\.|$)"""
    )

    /**
     * Petición de TERCEROS cuya ruta es típica de anuncios (p. ej. https://cdn.otro.com/ads/banner.js).
     * Solo se aplica a otro sitio distinto del de la página: así nunca rompe las rutas propias de una web.
     */
    fun thirdPartyAdPath(pageHost: String?, reqHost: String?, path: String?): Boolean {
        if (pageHost == null || reqHost == null || path == null) return false
        if (siteOf(pageHost) == siteOf(reqHost)) return false
        return AD_PATH.containsMatchIn(path.lowercase())
    }
}
