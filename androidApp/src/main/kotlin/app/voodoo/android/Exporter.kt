package app.voodoo.android

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

/**
 * Carpeta permanente elegida por el usuario (Storage Access Framework): sobrevive a desinstalar la app.
 * Los vídeos van a una subcarpeta ".voodoo" (oculta en los gestores de ficheros) con un .nomedia (la galería no la indexa).
 */
object Exporter {
    const val SUBDIR = ".voodoo"

    fun label(ctx: Context, uri: String): String =
        runCatching { DocumentFile.fromTreeUri(ctx, Uri.parse(uri))?.name }.getOrNull() ?: "(carpeta no disponible)"

    fun isDocUri(path: String?) = path != null && path.startsWith("content://")

    /** La subcarpeta oculta de vídeos (se crea si no existe) con su .nomedia. */
    private fun hiddenDir(ctx: Context, treeUri: String): DocumentFile {
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(treeUri)) ?: throw IOException("Carpeta no válida")
        if (!root.canWrite()) throw IOException("Sin permiso en la carpeta: elígela de nuevo en Ajustes")
        val dir = root.findFile(SUBDIR)?.takeIf { it.isDirectory } ?: root.createDirectory(SUBDIR) ?: throw IOException("No se pudo crear $SUBDIR")
        if (dir.findFile(".nomedia") == null) runCatching { dir.createFile("application/octet-stream", ".nomedia") }
        return dir
    }

    /** Copia [file] a la carpeta oculta y verifica el tamaño. Devuelve la dirección (content://) del fichero creado. */
    fun copy(ctx: Context, treeUri: String, file: File, displayName: String): String {
        val dir = hiddenDir(ctx, treeUri)
        var name = displayName
        var n = 2
        while (dir.findFile(name) != null) { // no se pisa nada
            val dot = displayName.lastIndexOf('.')
            name = if (dot > 0) displayName.substring(0, dot) + " ($n)" + displayName.substring(dot) else "$displayName ($n)"
            n++
        }
        val out = dir.createFile("video/mp4", name) ?: throw IOException("No se pudo crear el fichero")
        try {
            ctx.contentResolver.openOutputStream(out.uri, "w")!!.use { o -> file.inputStream().use { it.copyTo(o, 512 * 1024) } }
            if (out.length() != file.length()) throw IOException("La copia no coincide en tamaño")
        } catch (e: Exception) {
            runCatching { out.delete() }
            throw e
        }
        return out.uri.toString()
    }

    fun exists(ctx: Context, uri: String): Boolean =
        runCatching { DocumentFile.fromSingleUri(ctx, Uri.parse(uri))?.exists() == true }.getOrDefault(false)

    fun size(ctx: Context, uri: String): Long =
        runCatching { DocumentFile.fromSingleUri(ctx, Uri.parse(uri))?.length() ?: 0L }.getOrDefault(0L)

    fun delete(ctx: Context, uri: String): Boolean =
        runCatching { DocumentFile.fromSingleUri(ctx, Uri.parse(uri))?.delete() == true }.getOrDefault(false)

    /** Vídeos que hay en la carpeta oculta: (dirección, nombre, tamaño). Sirve para recuperarlos tras reinstalar. */
    fun list(ctx: Context, treeUri: String): List<Triple<String, String, Long>> = runCatching {
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(treeUri)) ?: return@runCatching emptyList()
        val dir = root.findFile(SUBDIR) ?: return@runCatching emptyList()
        dir.listFiles().filter { it.isFile && (it.type?.startsWith("video/") == true || it.name?.endsWith(".mp4", true) == true) }
            .map { Triple(it.uri.toString(), it.name ?: "video.mp4", it.length()) }
    }.getOrDefault(emptyList())
}
