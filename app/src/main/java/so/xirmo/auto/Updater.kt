package so.xirmo.auto

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

/** Update automatic ah: APK-ga cusub waxaa laga soo dejiyaa link-ga superadmin-ku portal-ka ku qoray (Play Store la'aan). */
object Updater {

    /** "3.10" > "3.9" */
    fun newer(remote: String, local: String = Config.APP_VERSION): Boolean {
        val a = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val b = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun available(p: Prefs) = p.updateUrl.startsWith("https://") && p.updateVersion.isNotBlank() && newer(p.updateVersion)

    fun start(act: Activity) {
        val p = Prefs(act)
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(act, "Ogolow \"Install unknown apps\" Xirmo Auto, kadib mar kale riix Cusboonaysii", Toast.LENGTH_LONG).show()
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
            return
        }
        val file = File(act.getExternalFilesDir(null), "XirmoAuto-update.apk")
        if (file.exists()) file.delete()
        val dm = act.getSystemService(DownloadManager::class.java)
        val id = dm.enqueue(DownloadManager.Request(Uri.parse(p.updateUrl))
            .setTitle("Xirmo Auto ${p.updateVersion}")
            .setDescription("Update-ka app-ka")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(act, null, "XirmoAuto-update.apk"))
        Toast.makeText(act, "Waa la soo dejinayaa…", Toast.LENGTH_SHORT).show()

        val app = act.applicationContext
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return
                try { app.unregisterReceiver(this) } catch (_: Exception) {}
                install(app, file)
            }
        }
        ContextCompat.registerReceiver(app, rx, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED)
    }

    private fun install(ctx: Context, file: File) {
        if (!file.exists()) { Toast.makeText(ctx, "Soo dejintu way fashilantay", Toast.LENGTH_LONG).show(); return }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
