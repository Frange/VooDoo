package app.voodoo.android

import android.content.Context
import app.voodoo.model.VideoGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Grupos del Reproductor (solo el nombre; a qué grupo pertenece cada vídeo lo guarda el propio vídeo). */
class GroupsStore(context: Context) {
    private val file = File(context.filesDir, "groups.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val _groups = MutableStateFlow(load())
    val groups: StateFlow<List<VideoGroup>> = _groups.asStateFlow()

    private fun load(): List<VideoGroup> =
        runCatching { json.decodeFromString<List<VideoGroup>>(file.readText()) }.getOrDefault(emptyList())

    @Synchronized
    fun create(name: String): String {
        val g = VideoGroup("g-" + System.nanoTime().toString(36), name.trim().ifBlank { "Grupo" }, System.currentTimeMillis())
        save(_groups.value + g)
        return g.id
    }

    @Synchronized
    fun rename(id: String, name: String) = save(_groups.value.map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it })

    @Synchronized
    fun remove(id: String) = save(_groups.value.filterNot { it.id == id })

    private fun save(list: List<VideoGroup>) {
        _groups.value = list
        runCatching { file.writeText(json.encodeToString(list)) }
    }
}
