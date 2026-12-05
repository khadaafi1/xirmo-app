package so.xirmo.auto

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Khaladaadka app-ka (crash) → waa la kaydiyaa, sync-ka xiga ayaa portal-ka u diraya
 * (Taleefanno → Khaladaadka app-ka). Sidaas khaladaadka waa la hagaajin karaa adigoon sawir dirin.
 */
object Crash {
    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { record(app, "crash [${t.name}]", e) } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    /** Khalad la qabtay (app-ku ma istaagin) — sidoo kale waa la soo sheegaa. */
    fun log(ctx: Context, where: String, e: Throwable) {
        try { record(ctx.applicationContext, where, e) } catch (_: Throwable) {}
    }

    private fun record(ctx: Context, where: String, e: Throwable) {
        val p = Prefs(ctx)
        val arr = try { JSONArray(p.pendingErrors) } catch (_: Exception) { JSONArray() }
        val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
        arr.put(JSONObject().put("time", System.currentTimeMillis()).put("version", Config.APP_VERSION)
            .put("message", "$where: ${e.javaClass.simpleName}: ${e.message ?: ""}".take(500))
            .put("stack", sw.toString().take(3000)))
        val keep = JSONArray(); val from = maxOf(0, arr.length() - 20)
        for (i in from until arr.length()) keep.put(arr.get(i))
        p.pendingErrorsSync(keep.toString())
    }
}
