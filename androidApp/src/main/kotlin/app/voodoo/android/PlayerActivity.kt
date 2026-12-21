package app.voodoo.android

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.voodoo.ui.VooDooTheme
import kotlinx.coroutines.delay
import java.io.File

/** Recuerda por dónde ibas en cada vídeo (se guarda en el almacenamiento privado de la app). */
object PlaybackMemory {
    private val prefs get() = Graph.app.getSharedPreferences("voodoo_playback", Context.MODE_PRIVATE)
    fun get(path: String): Long = prefs.getLong(path, 0L)
    fun save(path: String, posMs: Long, durMs: Long) {
        // Al principio o casi al final no se recuerda: se empieza de cero.
        if (posMs < 10_000 || (durMs > 0 && posMs > durMs - 15_000)) prefs.edit().remove(path).apply()
        else prefs.edit().putLong(path, posMs).apply()
    }
}

/** El reproductor vive fuera de la Activity: sigue sonando en segundo plano y al volver continúa. */
object PlayerHolder {
    var player: ExoPlayer? = null
        private set
    var path: String? = null
        private set

    fun obtain(ctx: Context, file: String): ExoPlayer {
        val cur = player
        if (cur != null && path == file) return cur
        release(ctx)
        val p = ExoPlayer.Builder(ctx.applicationContext)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        p.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        p.setMediaItem(
            if (file.endsWith(".m3u8")) MediaItem.Builder().setUri(Uri.fromFile(File(file))).setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8).build()
            else if (Exporter.isDocUri(file)) MediaItem.Builder().setUri(Uri.parse(file)).setMimeType(androidx.media3.common.MimeTypes.VIDEO_MP4).build() // .vdo = MP4
            else MediaItem.fromUri(Uri.fromFile(File(file)))
        )
        p.prepare()
        val resumeAt = PlaybackMemory.get(file)
        if (resumeAt > 0) p.seekTo(resumeAt)
        p.playWhenReady = true
        player = p
        path = file
        PlaybackService.start(ctx.applicationContext)
        return p
    }

    /** Guarda la posición actual (al pausar, al salir y cada pocos segundos mientras suena). */
    fun remember() {
        val p = player ?: return
        val f = path ?: return
        runCatching { PlaybackMemory.save(f, p.currentPosition, p.duration.takeIf { it > 0 } ?: 0L) }
    }

    fun release(ctx: Context) {
        remember()
        player?.release()
        player = null
        path = null
        ctx.applicationContext.stopService(Intent(ctx.applicationContext, PlaybackService::class.java))
    }
}

class PlayerActivity : FragmentActivity() {
    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        bindSecureFlag(this)
        volumeControlStream = AudioManager.STREAM_MUSIC // el volumen solo con los botones del móvil
        val path = intent.getStringExtra(EXTRA_PATH)
        val playable = path != null && (Exporter.isDocUri(path) || File(path).exists())
        if (!playable) {
            // Reentrada desde la notificación: si ya hay reproducción, se reutiliza.
            if (PlayerHolder.player == null) { finish(); return }
        }
        player = if (playable) PlayerHolder.obtain(this, path!!) else PlayerHolder.player
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            LockGate(this) { VooDooTheme { PlayerScreen(this, player!!) } }
        }
    }

    private fun videoTrack(enabled: Boolean) {
        player?.let {
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled).build()
        }
    }

    // Sin pantalla no se decodifica vídeo, pero el audio sigue.
    override fun onStart() { super.onStart(); videoTrack(true) }
    override fun onStop() { PlayerHolder.remember(); videoTrack(false); super.onStop() }

    override fun onDestroy() {
        if (isFinishing) PlayerHolder.release(this)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_TITLE = "title"
    }
}

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun PlayerScreen(activity: FragmentActivity, player: ExoPlayer) {
    val seekMs = Graph.settings.flow.collectAsStateCompat().seekSeconds * 1000L
    var pos by remember { mutableLongStateOf(player.currentPosition) }
    var dur by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var barVisible by remember { mutableStateOf(true) }
    var seeking by remember { mutableStateOf(false) }
    var seekFrac by remember { mutableFloatStateOf(0f) }
    var hud by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var touch by remember { mutableIntStateOf(0) }

    // ---- VR: el modo se recuerda por vídeo ----
    val prefs = remember { activity.getSharedPreferences("vr_modes", android.content.Context.MODE_PRIVATE) }
    val vrKey = PlayerHolder.path ?: ""
    var vrMode by remember { mutableStateOf(runCatching { VrMode.valueOf(prefs.getString(vrKey, "OFF")!!.substringBefore('|')) }.getOrDefault(VrMode.OFF)) }
    var glasses by remember { mutableStateOf(prefs.getString(vrKey, "")!!.substringAfter('|', "1") == "1") }
    var vrMenu by remember { mutableStateOf(false) }
    var vrView by remember { mutableStateOf<VrView?>(null) }
    fun saveVr() { prefs.edit().putString(vrKey, vrMode.name + "|" + (if (glasses) "1" else "0")).apply() }

    fun say(t: String) { hud = ((hud?.first ?: 0) + 1) to t }
    fun poke() { barVisible = true; touch++ }

    var brightness by remember {
        mutableFloatStateOf(
            activity.window.attributes.screenBrightness.takeIf { it >= 0 }
                ?: (Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
        )
    }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player) {
        var n = 0
        while (true) {
            pos = player.currentPosition
            dur = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            if (++n % 17 == 0 && player.isPlaying) PlayerHolder.remember() // cada ~5 s
            delay(300)
        }
    }
    LaunchedEffect(touch, playing, vrMenu) {
        if (barVisible && playing && !vrMenu) { delay(3000); barVisible = false }
    }
    LaunchedEffect(hud) { if (hud != null) { delay(900); hud = null } }

    fun skip(by: Long) {
        val target = (player.currentPosition + by).coerceAtLeast(0).let { if (dur > 0) it.coerceAtMost(dur) else it }
        player.seekTo(target)
        pos = target
        say((if (by > 0) "+" else "−") + "${seekMs / 1000} s")
        poke()
    }

    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
        if (vrMode == VrMode.OFF) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    PlayerView(c).also {
                        it.useController = false
                        it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        it.keepScreenOn = true
                        it.player = player
                    }
                },
                update = { it.player = player },
            )

            // Tercio izquierdo: doble toque = −X s y arrastre vertical = brillo (un toque solo no hace nada).
            // Tercio central: un toque = pausa / reproducir. Tercio derecho: doble toque = +X s.
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .pointerInput(seekMs) {
                            detectTapGestures(
                                onTap = { poke() },
                                onDoubleTap = { skip(-seekMs) },
                            )
                        }
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { change, dy ->
                                change.consume()
                                brightness = (brightness - dy / size.height * 1.4f).coerceIn(0.02f, 1f)
                                activity.window.attributes = activity.window.attributes.also { it.screenBrightness = brightness }
                                say("Brillo ${(brightness * 100).toInt()}%")
                            }
                        }
                )
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { if (player.playWhenReady) player.pause() else player.play(); poke() })
                        }
                )
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .pointerInput(seekMs) {
                            detectTapGestures(
                                onTap = { poke() },
                                onDoubleTap = { skip(seekMs) },
                            )
                        }
                )
            }

        } else {
            key("vr") {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c -> VrView(c, player).also { it.mode = vrMode; it.glasses = glasses; vrView = it } },
                    update = { it.mode = vrMode; it.glasses = glasses },
                    onRelease = { vrView = null },
                )
            }
            // En VR: toque en el centro = pausa, doble toque en los lados = saltar, arrastrar = mirar alrededor.
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(seekMs) {
                        detectTapGestures(
                            onTap = { o -> if (o.x > size.width / 3 && o.x < size.width * 2 / 3) { if (player.playWhenReady) player.pause() else player.play() }; poke() },
                            onDoubleTap = { o -> if (o.x >= size.width * 2 / 3) skip(seekMs) else if (o.x <= size.width / 3) skip(-seekMs) },
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, d ->
                            change.consume()
                            vrView?.let { v ->
                                v.dragYaw -= d.x * 0.15f
                                v.dragPitch = (v.dragPitch + d.y * 0.15f).coerceIn(-80f, 80f)
                            }
                        }
                    }
            )
        }

        hud?.let { (_, text) ->
            Text(
                text, color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.Center)
                    .background(androidx.compose.ui.graphics.Color(0x99000000), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        if (barVisible || !playing) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                    .background(androidx.compose.ui.graphics.Color(0x66000000))
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    androidx.compose.material3.TextButton(onClick = { vrMenu = true; touch++ }) {
                        Text("VR", color = if (vrMode == VrMode.OFF) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.primary)
                    }
                    androidx.compose.material3.DropdownMenu(expanded = vrMenu, onDismissRequest = { vrMenu = false }) {
                        VrMode.entries.forEach { m ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text((if (m == vrMode) "● " else "") + m.label) },
                                onClick = { vrMode = m; saveVr(); vrMenu = false; poke() },
                            )
                        }
                        if (vrMode != VrMode.OFF) {
                            androidx.compose.material3.HorizontalDivider()
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(if (glasses) "Sin gafas (mover el móvil)" else "Con gafas (pantalla partida)") },
                                onClick = { glasses = !glasses; saveVr(); vrMenu = false; poke() },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Centrar vista") },
                                onClick = { vrView?.recenter(); vrMenu = false; poke() },
                            )
                        }
                    }
                }
                var speedMenu by remember { mutableStateOf(false) }
                var speed by remember { mutableStateOf(player.playbackParameters.speed) }
                Box {
                    androidx.compose.material3.TextButton(onClick = { speedMenu = true; touch++ }) {
                        Text("${if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString()}x", color = androidx.compose.ui.graphics.Color.White)
                    }
                    androidx.compose.material3.DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { v ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text((if (v == speed) "● " else "") + "${v}x") },
                                onClick = { speed = v; player.setPlaybackSpeed(v); speedMenu = false; poke() },
                            )
                        }
                    }
                }
                Text(fmt(if (seeking) (seekFrac * dur).toLong() else pos), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = if (seeking) seekFrac else if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                    onValueChange = { seeking = true; seekFrac = it; touch++ },
                    onValueChangeFinished = {
                        if (dur > 0) { player.seekTo((seekFrac * dur).toLong()); pos = (seekFrac * dur).toLong() }
                        seeking = false
                        touch++
                    },
                    enabled = dur > 0,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text(if (dur > 0) fmt(dur) else "--:--", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun kotlinx.coroutines.flow.StateFlow<app.voodoo.model.AppSettings>.collectAsStateCompat(): app.voodoo.model.AppSettings {
    val s by collectAsState()
    return s
}
