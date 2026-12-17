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

    /** Build number from a release version like "1.0.0-b76" (null if none). */
    private fun buildOf(v: String): Int? = Regex("-b(\\d+)$").find(v.trim())?.groupValues?.get(1)?.toIntOrNull()
    private fun sem(v: String) = v.trim().substringBefore("-b").split(".").map { it.toIntOrNull() ?: 0 }

    /**
     * Nooc cusub ma yahay? Releases: "1.0.0-b77" → build number ayaa la isbarbar dhigaa.
     * Nambarkii hore (3.x) waa ka hor 1.0 live-ka — marna "ka cusub" ma aha.
     */
    fun newer(remote: String, local: String = "${Config.APP_VERSION}-b${Config.APP_BUILD}"): Boolean {
        val rb = buildOf(remote); val lb = buildOf(local)
        if (rb != null && lb != null) return rb > lb
        val a = sem(remote); val b = sem(local)
        val la = a.firstOrNull() ?: 0; val lbm = b.firstOrNull() ?: 0
        if (la >= 3 && lbm < 3) return false        // old 3.x numbering is older than 1.x (live)
        if (lbm >= 3 && la < 3) return true
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun portalNewer(p: Prefs) = p.updateUrl.startsWith("https://") && p.updateVersion.isNotBlank() && newer(p.updateVersion)
    private fun ghNewer(p: Prefs) = p.ghVersion.isNotBlank() && newer(p.ghVersion)

    fun available(p: Prefs) = portalNewer(p) || ghNewer(p)

    /** Nooca la heli karo (kan ugu cusub ee portal-ka iyo GitHub). */
    fun latestVersion(p: Prefs): String = when {
        ghNewer(p) && (!portalNewer(p) || newer(p.ghVersion, p.updateVersion)) -> p.ghVersion
        portalNewer(p) -> p.updateVersion
        else -> Config.APP_VERSION
    }

    fun latestUrl(p: Prefs): String =
        if (BuildConfig.RENTAL) Config.RENTAL_APK_URL
        else if (ghNewer(p) && (!portalNewer(p) || newer(p.ghVersion, p.updateVersion))) p.ghUrl.ifBlank { Config.APK_URL } else p.updateUrl

    /**
     * Check update: GitHub-ka weydii nooca ugu dambeeyay.
     * silent=true → kaliya haddii nooc cusub jiro ayuu wax muujinayaa (app-ka marka la furo, maalintii hal mar).
     */
    fun check(act: Activity, silent: Boolean = false, done: (() -> Unit)? = null) {
        val p = Prefs(act)
        if (silent && System.currentTimeMillis() - p.lastUpdateCheck < 6 * 3600_000L) return
        if (!silent) Toast.makeText(act, L("Checking…"), Toast.LENGTH_SHORT).show()
        Thread {
            val err = fetchLatest(p)
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                done?.invoke()
                when {
                    available(p) && silent && p.autoUpdate -> {}   // AutoUpdate installs it when the phone is quiet
                    available(p) -> com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
                        .setTitle("New version: ${latestVersion(p)}")
                        .setIcon(R.drawable.ic_download)
                        .setMessage("You have ${Config.APP_VERSION}. Download and install now?\nYour data (bundles, customers, history) is kept.")
                        .setPositiveButton("Cusboonaysii") { _, _ -> start(act) }
                        .setNegativeButton("Not now", null)
                        .show()
                    silent -> {}
                    err != null -> Toast.makeText(act, L("Can't be verified: $err"), Toast.LENGTH_LONG).show()
                    else -> Toast.makeText(act, L("✅ You have the latest version (${Config.APP_VERSION})"), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** Ask the portal (then GitHub) for the latest version. Saves it in Prefs; returns an error text or null. Run off the main thread. */
    fun fetchLatest(p: Prefs): String? {
        var err: String? = null
        // 1) Portal-ka (Google) — link Google Drive ah; taleefannada aan gaari karin github.com
        val portalOk = try {
            if (p.serverUrl.isBlank() || BuildConfig.RENTAL) false else {   // the portal only knows the company app
                val r = Api.post(p.serverUrl, org.json.JSONObject().put("action", "update").put("build", Config.APP_BUILD))
                val v = r.optString("version"); val u = r.optString("url")
                if (r.optBoolean("ok") && v.isNotBlank() && u.startsWith("https://")) {
                    p.ghVersion = v; p.ghUrl = u; p.lastUpdateCheck = System.currentTimeMillis(); true
                } else false
            }
        } catch (e: Exception) { false }
        // 2) GitHub (haddii portal-ku fashilmo)
        if (!portalOk) try {
            val c = java.net.URL(Config.RELEASE_API).openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "XirmoAuto/${Config.APP_VERSION}")
            val code = c.responseCode
            if (code != 200) throw IllegalStateException("HTTP $code")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val tag = org.json.JSONObject(body).optString("tag_name").removePrefix("v").trim()
            if (tag.isNotBlank()) { p.ghVersion = tag; p.ghUrl = "" }
            p.lastUpdateCheck = System.currentTimeMillis()
        } catch (e: Exception) {
            err = if (e is java.net.UnknownHostException) "the phone's internet or DNS (github.com unreachable)" else (e.message ?: "internet")
        }
        return err
    }

    fun start(act: Activity) {
        val p = Prefs(act)
        val url = latestUrl(p)
        val ver = latestVersion(p)
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(act, L("Allow \"Install unknown apps\" for " + (if (BuildConfig.RENTAL) "XIRMO Rental" else "Xirmo Data") + ", then tap Update again"), Toast.LENGTH_LONG).show()
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
            return
        }
        // one tap: download inside the app (progress), then Android's "Update" sheet — not a fresh install
        val app = act.applicationContext
        val bar = android.widget.ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
        val msg = android.widget.TextView(act).apply { text = L("Downloading $ver… your data stays."); setPadding(0, 0, 0, 16) }
        val box = android.widget.LinearLayout(act).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(60, 30, 60, 10); addView(msg); addView(bar) }
        val dlg = com.google.android.material.dialog.MaterialAlertDialogBuilder(act).setTitle((if (BuildConfig.RENTAL) "XIRMO Rental " else "Xirmo Data ") + ver).setView(box).setCancelable(false).show()
        Thread {
            val res = try {
                val f = AutoUpdate.apkFor(app, ver)
                if (!(f.exists() && f.length() > 100_000)) AutoUpdate.downloadAny(url, f)
                if (!AutoUpdate.valid(app, f)) { f.delete(); "The downloaded file is not a newer XIRMO DATA" } else { AutoUpdate.installNow(app, f, ver); null }
            } catch (e: Exception) { e.message ?: "internet" }
            act.runOnUiThread {
                try { dlg.dismiss() } catch (_: Exception) {}
                if (res != null) Toast.makeText(act, L("Update failed: $res — try again"), Toast.LENGTH_LONG).show()
                else Toast.makeText(act, L("Installing $ver… tap Update if Android asks"), Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun install(ctx: Context, file: File) {
        if (!file.exists()) { Toast.makeText(ctx, L("Download failed"), Toast.LENGTH_LONG).show(); return }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
