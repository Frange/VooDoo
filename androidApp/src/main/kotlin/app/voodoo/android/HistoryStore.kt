package app.voodoo.android

import android.content.Context
import android.net.Uri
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
data class HistoryEntry(val url: String, val title: String, val visits: Int, val last: Long)

/** Historial local (solo en el almacenamiento privado de la app). Alimenta las sugerencias de la barra. */
class HistoryStore(context: Context) {
    private val file = File(context.filesDir, "history.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    private val _size = MutableStateFlow(_entries.value.size)
    val size: StateFlow<Int> = _size.asStateFlow()

    private fun load(): List<HistoryEntry> =
        runCatching { json.decodeFromString<List<HistoryEntry>>(file.readText()) }.getOrDefault(emptyList())

    private fun normalize(url: String): String {
        val u = url.substringBefore('#')
        return if (u.count { it == '/' } == 3 && u.endsWith("/")) u.dropLast(1) else u
    }

    @Synchronized
    fun record(url: String, title: String) {
        val key = normalize(url)
        val now = System.currentTimeMillis()
        val cur = _entries.value
        val old = cur.firstOrNull { it.url == key }
        val entry = HistoryEntry(key, title.ifBlank { old?.title.orEmpty() }, (old?.visits ?: 0) + 1, now)
        update((listOf(entry) + cur.filterNot { it.url == key }).take(MAX))
    }

    fun recent(limit: Int): List<HistoryEntry> = _entries.value.take(limit)

    fun suggest(query: String, limit: Int): List<HistoryEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return recent(limit)
        return _entries.value.mapNotNull { e ->
            val host = (Uri.parse(e.url).host ?: "").removePrefix("www.").lowercase()
            val score = when {
                host.startsWith(q) -> 100
                e.url.lowercase().contains(q) -> 50
                e.title.lowercase().contains(q) -> 30
                else -> return@mapNotNull null
            } + minOf(e.visits, 20)
            score to e
        }.sortedWith(compareByDescending<Pair<Int, HistoryEntry>> { it.first }.thenByDescending { it.second.last })
            .take(limit).map { it.second }
    }

    @Synchronized
    fun clear() = update(emptyList())

    private fun update(list: List<HistoryEntry>) {
        _entries.value = list
        _size.value = list.size
        scope.launch { runCatching { file.writeText(json.encodeToString(list)) } }
    }

    companion object { private const val MAX = 2000 }
}
