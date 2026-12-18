package app.voodoo.android

import android.net.Uri

/** Acciones que necesitan una Activity (permiso de galería y diálogo del sistema para borrar originales). */
object GalleryBridge {
    var requestPermission: ((onResult: (Boolean) -> Unit) -> Unit)? = null
    var requestDelete: ((uris: List<Uri>, onResult: (Boolean) -> Unit) -> Unit)? = null
}
