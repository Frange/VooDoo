package app.voodoo.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            handle(context, intent)
        } catch (e: Throwable) {
            // Un fallo aquí no debe cerrar la app: se muestra en la pantalla de actualización.
            runCatching { Graph.updater.fail("No se pudo continuar con la instalación: ${e.message ?: e.javaClass.simpleName}") }
        }
    }

    private fun handle(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION && status != PackageInstaller.STATUS_SUCCESS) {
            val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
            val hint = if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || why.contains("signature", true) || why.contains("INCONSISTENT", true))
                " (la firma no coincide: desinstala la app y vuelve a instalar la última versión)" else ""
            Graph.updater.fail("No se pudo instalar: $why$hint")
            return
        }
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // El sistema pide confirmación al usuario (y el permiso de "instalar apps desconocidas" la primera vez).
            // OJO: la versión con tipo (getParcelableExtra(nombre, clase)) solo existe desde Android 13; en Android 11 y 12
            // lanzaba NoSuchMethodError y la app se cerraba justo al terminar de descargar la actualización.
            @Suppress("DEPRECATION")
            val confirm = (if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(confirm)
        }
    }
}
