package app.voodoo.android

/** Acción que necesita una Activity: el selector de carpetas del sistema (SAF). */
object ExportBridge {
    var pickFolder: ((onResult: (String?) -> Unit) -> Unit)? = null
}
