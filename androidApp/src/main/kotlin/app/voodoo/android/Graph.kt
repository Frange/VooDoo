package app.voodoo.android

import android.app.Application
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Localizador de servicios mínimo (sin DI): todo vive mientras viva el proceso. */
object Graph {
    lateinit var app: Application
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var secrets: SecretStore
        private set
    lateinit var blocker: AdBlocker
        private set
    lateinit var sniffer: VideoSniffer
        private set
    lateinit var engine: DownloadEngine
        private set
    lateinit var updater: Updater
        private set
    lateinit var platform: AndroidPlatform
        private set

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun init(app: Application) {
        this.app = app
        settings = SettingsRepository(app)
        secrets = SecretStore(app)
        blocker = AdBlocker(app, http)
        sniffer = VideoSniffer(http)
        engine = DownloadEngine(app, http, settings)
        updater = Updater(app, http, settings, secrets)
        platform = AndroidPlatform(app)
    }
}
