package app.voodoo.android

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * Estado de bloqueo de TODA la app. Usa el ciclo de vida del proceso, así que saltar entre
 * MainActivity y PlayerActivity no bloquea, pero salir de la app sí (tras el tiempo configurado).
 */
object AppLock : DefaultLifecycleObserver {
    var locked by mutableStateOf(true)
        private set

    /** Para lanzar el diálogo biométrico automáticamente solo una vez por bloqueo. */
    var autoPrompted = false

    private var backgroundAt = 0L

    fun install() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundAt = SystemClock.elapsedRealtime()
    }

    override fun onStart(owner: LifecycleOwner) {
        if (!locked && backgroundAt != 0L) {
            val timeout = Graph.settings.flow.value.lockTimeoutSec * 1000L
            if (SystemClock.elapsedRealtime() - backgroundAt >= timeout) lock()
        }
    }

    fun lock() {
        locked = true
        autoPrompted = false
    }

    fun unlock() {
        locked = false
    }
}
