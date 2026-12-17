package so.xirmo.auto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Automatic app update (no Play Store).
 *
 * Called from the sync loop. Every 6 h it asks for the newest version; if there is one it downloads
 * the APK in the background, and installs it only when the phone is quiet:
 *  - nothing being sent / refunded / balance-checked, nothing in the queue,
 *  - no phone call,
 *  - and it has been quiet for 10 minutes in a row.
 *
 * Android 12+ lets an app update itself without a tap (UPDATE_PACKAGES_WITHOUT_USER_ACTION).
 * Older phones, or phones whose maker blocks it, get one notification: "Tap to install".
 * After the update Android restarts the USSD service by itself, which restarts the sync loop.
 */
object AutoUpdate {
    private const val CHECK_MS = 6 * 3600_000L
    private const val QUIET_MS = 10 * 60_000L
    private const val NOTIF_ID = 6200
    private const val CH = "update"
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false
    @Volatile private var quietSince = 0L

    private fun dir(ctx: Context) = File(ctx.filesDir, "upd").apply { mkdirs() }
    fun apkFor(ctx: Context, ver: String) = File(dir(ctx), (if (BuildConfig.RENTAL) "XirmoRental-" else "XirmoAuto-") + ver.replace(Regex("[^0-9A-Za-z.\\-]"), "") + ".apk")

    /** Sync-loop hook (every ~30 s). Cheap when there is nothing to do. */
    fun tick(ctx: Context) {
        val app = ctx.applicationContext
        if (BuildConfig.RENTAL) return
        val p = Prefs(app)
        if (!p.autoUpdate || busy) return
        val now = System.currentTimeMillis()
        if (!idle(app)) { quietSince = 0L } else if (quietSince == 0L) quietSince = now

        val needCheck = now - p.lastUpdateCheck >= CHECK_MS
        val ready = Updater.available(p) && apkFor(app, Updater.latestVersion(p)).let { it.exists() && it.length() > 100_000 }
        if (!needCheck && !Updater.available(p)) return
        if (ready && (quietSince == 0L || now - quietSince < QUIET_MS)) return

        busy = true
        exec.execute {
            try {
                if (needCheck) Updater.fetchLatest(p)
                if (!Updater.available(p)) { cleanup(app, keep = null); return@execute }
                val ver = Updater.latestVersion(p)
                val f = apkFor(app, ver)
                if (!(f.exists() && f.length() > 100_000)) { cleanup(app, keep = null); downloadAny(Updater.latestUrl(p), f) }
                if (!valid(app, f)) { f.delete(); return@execute }
                // the phone refused a silent install of this version (Play Protect / Auto Blocker) → only the "Tap to update" notification
                if (AutoUpdate.st(app).getString("updBlocked", "") == ver) { if (System.currentTimeMillis() - AutoUpdate.st(app).getLong("updAsked", 0L) > 12 * 3600_000L) askUser(app, f, ver); return@execute }
                if (quietSince != 0L && System.currentTimeMillis() - quietSince >= QUIET_MS && idle(app)) install(app, f, ver)
            } catch (e: Throwable) {
                // no internet / server not reachable for a moment → just try again later, don't report it
                val net = e is java.net.UnknownHostException || e is java.net.SocketException || e is java.net.SocketTimeoutException ||
                    e is javax.net.ssl.SSLException || e is java.io.InterruptedIOException
                if (!net) try { Crash.log(app, "update", e) } catch (_: Throwable) {}
            } finally { busy = false }
        }
    }

    /** Nothing is running or waiting to run, and no call is active. */
    private fun idle(ctx: Context): Boolean = try {
        QueueManager.current == null && !Balance.inCall(ctx) &&
            Db.get(ctx).let { it.nextQueued() == null && it.countSince(Status.REFUND_QUEUED, 0L) == 0 }
    } catch (_: Exception) { false }

    /** Try the given link, then GitHub: some hosts answer with a small web page (bot check) instead of the APK. */
    fun downloadAny(url: String, f: File) {
        val urls = listOf(url, if (BuildConfig.RENTAL) Config.RENTAL_APK_URL else Config.APK_URL).filter { it.startsWith("https://") }.distinct()
        var last: Exception? = null
        for (u in urls) { try { download(u, f); if (f.exists() && f.length() > 100_000) return } catch (e: Exception) { last = e } }
        throw last ?: IllegalStateException("download failed")
    }

    fun download(url: String, f: File) {
        val part = File(f.path + ".part"); part.delete()
        var u = URL(url); var c: HttpURLConnection
        var hops = 0
        while (true) {   // follow GitHub → objects.githubusercontent.com redirects (https only)
            c = u.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false; c.connectTimeout = 20000; c.readTimeout = 60000
            c.setRequestProperty("User-Agent", "XirmoAuto/${Config.APP_VERSION}")
            val code = c.responseCode
            if (code in 300..399 && hops++ < 5) {
                val loc = c.getHeaderField("Location") ?: throw IllegalStateException("redirect")
                u = URL(u, loc); if (u.protocol != "https") throw IllegalStateException("not https"); c.disconnect(); continue
            }
            if (code != 200) throw IllegalStateException("HTTP $code")
            if ((c.contentType ?: "").startsWith("text/")) { c.disconnect(); throw IllegalStateException("got a web page, not the APK") }
            break
        }
        c.inputStream.use { i -> part.outputStream().use { o -> i.copyTo(o) } }
        if (part.length() < 100_000) { part.delete(); throw IllegalStateException("APK too small") }
        part.renameTo(f)
    }

    /** Same app, newer build. (Android itself also refuses an APK signed with another key.) */
    fun valid(ctx: Context, f: File): Boolean = try {
        val info = ctx.packageManager.getPackageArchiveInfo(f.path, 0)
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info?.longVersionCode ?: 0L else (info?.versionCode ?: 0).toLong()
        info != null && info.packageName == ctx.packageName && code > Config.APP_BUILD
    } catch (_: Exception) { false }

    private fun cleanup(ctx: Context, keep: File?) {
        dir(ctx).listFiles()?.forEach { if (it != keep) it.delete() }
    }

    /** The app is on screen → Android's "Update?" sheet can be shown straight away instead of a notification. */
    @Volatile var onScreen = false

    /** "Update now" from the app: same session install as the automatic one, so this app becomes the installer
     *  and the next updates install by themselves (Android 12+). The first time Android may ask once: Update. */
    fun installNow(ctx: Context, f: File, ver: String) = install(ctx.applicationContext, f, ver)

    private fun install(ctx: Context, f: File, ver: String) {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            notifyNeedPermission(ctx, ver); return
        }
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            f.inputStream().use { i -> s.openWrite("base.apk", 0, f.length()).use { o -> i.copyTo(o); s.fsync(o) } }
            val status = PendingIntent.getBroadcast(ctx, 6201,
                Intent(ctx, UpdateReceiver::class.java).setAction(UpdateReceiver.STATUS).putExtra("ver", ver),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            try { Audit.log(Prefs(ctx), "update", "${Config.APP_VERSION} → $ver (auto)") } catch (_: Throwable) {}
            s.commit(status.intentSender)
        }
    }

    fun st(ctx: Context): android.content.SharedPreferences = ctx.applicationContext.getSharedPreferences("upd", Context.MODE_PRIVATE)

    /** Silent install was refused: the normal Android installer screen, opened from a notification. */
    fun askUser(ctx: Context, f: File? = null, ver: String = "") {
        val v = ver.ifBlank { st(ctx).getString("updBlocked", "") ?: "" }
        val apk = f ?: apkFor(ctx, v)
        if (!apk.exists()) return
        st(ctx).edit().putLong("updAsked", System.currentTimeMillis()).apply()
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        notify(ctx, "Xirmo Data $v is ready — tap to update", "This phone does not allow updates by themselves. Tap, then Install (if asked: Install anyway).",
            PendingIntent.getActivity(ctx, 6205, view, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }

    private fun channel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CH, "App updates", NotificationManager.IMPORTANCE_DEFAULT))

    fun notify(ctx: Context, title: String, text: String, tap: PendingIntent?) {
        channel(ctx)
        val n = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).apply { tap?.let { setContentIntent(it) } }.build()
        try { NotificationManagerCompat.from(ctx).notify(NOTIF_ID, n) } catch (_: SecurityException) {}
    }

    private fun notifyNeedPermission(ctx: Context, ver: String) {
        val p = Prefs(ctx)
        if (p.updAskedFor == ver) return
        p.updAskedFor = ver
        val tap = PendingIntent.getActivity(ctx, 6202,
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        notify(ctx, "Xirmo Data $ver is ready", "Allow \"Install unknown apps\" for Xirmo Data once, so updates install by themselves.", tap)
    }
}

/** Install result + "app was updated" (MY_PACKAGE_REPLACED). */
class UpdateReceiver : BroadcastReceiver() {
    companion object { const val STATUS = "so.xirmo.auto.UPDATE_STATUS" }

    override fun onReceive(ctx: Context, i: Intent) {
        when (i.action) {
            STATUS -> when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    // Older Android / phone maker asks the user once: show a notification instead of popping a screen
                    @Suppress("DEPRECATION")
                    val confirm = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        else i.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val ver = i.getStringExtra("ver") ?: ""
                    // app on screen → show Android's one-tap "Update" sheet now; otherwise a notification
                    if (AutoUpdate.onScreen) try { ctx.startActivity(confirm); return } catch (_: Exception) {}
                    AutoUpdate.notify(ctx, "Xirmo Data $ver is ready", "Tap, then Update. Your data stays.",
                        PendingIntent.getActivity(ctx, 6203, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                }
                PackageInstaller.STATUS_SUCCESS -> {}
                PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                else -> {
                    val ver = i.getStringExtra("ver") ?: ""
                    val first = AutoUpdate.st(ctx).getString("updBlocked", "") != ver
                    AutoUpdate.st(ctx).edit().putString("updBlocked", ver).apply()
                    if (first) try { Crash.log(ctx, "update", Exception("install refused by the phone (" + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) + ") — asking the user to tap Install")) } catch (_: Throwable) {}
                    try { AutoUpdate.askUser(ctx, null, ver) } catch (_: Throwable) {}
                }
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                File(ctx.filesDir, "upd").listFiles()?.forEach { it.delete() }
                try { Nightly.schedule(ctx) } catch (_: Throwable) {}
                try { SyncManager.start(ctx) } catch (_: Throwable) {}
                AutoUpdate.notify(ctx, "Xirmo Data updated to ${Config.APP_VERSION}", "Automatic sending continues as before.",
                    PendingIntent.getActivity(ctx, 6204, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            }
        }
    }
}
