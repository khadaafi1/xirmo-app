package so.xirmo.auto

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * XIRMO Rental heartbeat: every ~15 minutes (and after a restart or an update) the receiver phone
 * contacts the portal, so it shows Online and any SMS that could not be sent earlier goes through —
 * even when Android has closed the app.
 */
class RentalBeat : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (!BuildConfig.RENTAL) return
        val app = ctx.applicationContext
        schedule(app)
        if (!Rental.active(app)) return
        val pr = goAsync()
        try { Rental.flush(app) { err -> if (err != null) schedule(app, 5 * 60_000L); pr.finish() } } catch (_: Throwable) { pr.finish() }
    }

    companion object {
        /** One wake-up that also fires while the phone sleeps (Doze); each wake-up books the next one. */
        fun schedule(ctx: Context, inMs: Long = 15 * 60_000L) {
            if (!BuildConfig.RENTAL) return
            val app = ctx.applicationContext
            val pi = PendingIntent.getBroadcast(app, 6401, Intent(app, RentalBeat::class.java).setAction("so.xirmo.rental.BEAT"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val am = app.getSystemService(AlarmManager::class.java) ?: return
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, android.os.SystemClock.elapsedRealtime() + inMs, pi)
        }
    }
}
