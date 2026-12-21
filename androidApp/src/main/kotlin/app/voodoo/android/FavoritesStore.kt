package app.voodoo.android

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Favorite(val url: String, val title: String)

/** Favoritos (solo en el almacenamiento privado de la app). */
class FavoritesStore(context: Context) {
    private val file = File(context.filesDir, "favorites.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Favorite>> = _items.asStateFlow()

    private fun load(): List<Favorite> =
        runCatching { json.decodeFromString<List<Favorite>>(file.readText()) }.getOrDefault(emptyList())

    private fun key(url: String): String {
        val u = url.substringBefore('#')
        return if (u.count { it == '/' } == 3 && u.endsWith("/")) u.dropLast(1) else u
    }

    fun isFavorite(url: String) = _items.value.any { key(it.url) == key(url) }

    @Synchronized
    fun toggle(url: String, title: String): Boolean {
        val k = key(url)
        val cur = _items.value
        val now = cur.none { key(it.url) == k }
        save(if (now) cur + Favorite(url, title.ifBlank { k.removePrefix("https://").removePrefix("http://") }) else cur.filterNot { key(it.url) == k })
        return now
    }

    @Synchronized
    fun remove(url: String) = save(_items.value.filterNot { key(it.url) == key(url) })

    private fun save(list: List<Favorite>) {
        _items.value = list
        scope.launch { runCatching { file.writeText(json.encodeToString(list)) } }
    }
}
