package app.voodoo.android

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.voodoo.model.DownloadItem
import app.voodoo.model.DownloadStatus
import kotlinx.coroutines.*

/** Mantiene vivo el proceso mientras hay descargas activas y muestra el progreso. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, NOTIF_ID, build(Graph.engine.items.value.filter(::isActive)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (job == null) {
            job = scope.launch {
                Graph.engine.items.collect { all ->
                    val active = all.filter(::isActive)
                    if (active.isEmpty()) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        runCatching { NotificationManagerCompat.from(this@DownloadService).notify(NOTIF_ID, build(active)) }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun isActive(i: DownloadItem) = i.status == DownloadStatus.DOWNLOADING || i.status == DownloadStatus.QUEUED || i.status == DownloadStatus.PROCESSING

    private fun build(active: List<DownloadItem>): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val known = active.filter { it.progress >= 0 }
        val avg = if (known.isEmpty()) -1 else (known.map { it.progress }.average() * 100).toInt()
        return NotificationCompat.Builder(this, DownloadEngine.CH_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("VooDoo")
            .setContentText(if (active.size == 1) "1 descarga en curso" else "${active.size} descargas en curso")
            .setProgress(100, avg.coerceAtLeast(0), avg < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 1
        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java)) }
        }
    }
}
