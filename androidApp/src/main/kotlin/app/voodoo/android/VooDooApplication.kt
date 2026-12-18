package app.voodoo.android

import android.app.Application

class VooDooApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        AppLock.install()
    }
}
