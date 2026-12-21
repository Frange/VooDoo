package app.voodoo.android

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

/**
 * Carpeta permanente elegida por el usuario (Storage Access Framework): sobrevive a desinstalar la app.
 * Los vídeos van a una subcarpeta ".voodoo" (oculta en los gestores de ficheros) con un .nomedia (la galería no la indexa)
 * y con la extensión propia ".vdo" (para Android no es un vídeo: ninguna otra app lo ofrece ni lo cataloga).
 * Por dentro siguen siendo MP4 normales; VooDoo los reproduce indicando ese formato.
 */
object Exporter {
    const val SUBDIR = ".voodoo"
    const val EXT = "vdo"

    private fun vdoName(name: String) = name.substringBeforeLast('.', name) + "." + EXT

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
        val wanted = vdoName(displayName)
        var name = wanted
        var n = 2
        while (dir.findFile(name) != null) { // no se pisa nada
            name = wanted.substringBeforeLast('.') + " ($n)." + EXT
            n++
        }
        // "octet-stream": así el sistema respeta el nombre tal cual (con un tipo de vídeo añadiría ".mp4").
        val out = dir.createFile("application/octet-stream", name) ?: throw IOException("No se pudo crear el fichero")
        if (out.name?.endsWith(".$EXT") != true) { runCatching { out.delete() }; throw IOException("El sistema cambió el nombre del fichero") }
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
        dir.listFiles().filter { it.isFile && (it.name?.endsWith(".$EXT", true) == true || it.type?.startsWith("video/") == true || it.name?.endsWith(".mp4", true) == true) }
            .map { Triple(it.uri.toString(), it.name ?: "video.mp4", it.length()) }
    }.getOrDefault(emptyList())

    /** ¿Es un vídeo de la carpeta guardado con el nombre antiguo (.mp4)? */
    fun isLegacyName(ctx: Context, uri: String): Boolean =
        runCatching { DocumentFile.fromSingleUri(ctx, Uri.parse(uri))?.name?.endsWith(".mp4", true) == true }.getOrDefault(false)

    /** Renombra un vídeo antiguo (.mp4) de la carpeta a .vdo. Devuelve su nueva dirección, o null si no se pudo. */
    fun renameToVdo(ctx: Context, uri: String): String? = runCatching {
        val name = DocumentFile.fromSingleUri(ctx, Uri.parse(uri))?.name ?: return@runCatching null
        if (name.endsWith(".$EXT", true)) return@runCatching uri
        android.provider.DocumentsContract.renameDocument(ctx.contentResolver, Uri.parse(uri), vdoName(name))?.toString()
    }.onFailure { android.util.Log.e("VooDoo", "no se pudo renombrar a .vdo", it) }.getOrNull()
}
