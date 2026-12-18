package app.voodoo.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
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
            val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(confirm)
        }
    }
}
