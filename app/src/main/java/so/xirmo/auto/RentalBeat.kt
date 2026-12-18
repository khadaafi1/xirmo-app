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
        try { Rental.flush(app) { pr.finish() } } catch (_: Throwable) { pr.finish() }
    }

    companion object {
        fun schedule(ctx: Context) {
            if (!BuildConfig.RENTAL) return
            val app = ctx.applicationContext
            val pi = PendingIntent.getBroadcast(app, 6401, Intent(app, RentalBeat::class.java).setAction("so.xirmo.rental.BEAT"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val am = app.getSystemService(AlarmManager::class.java) ?: return
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, android.os.SystemClock.elapsedRealtime() + 60_000L,
                AlarmManager.INTERVAL_FIFTEEN_MINUTES, pi)
        }
    }
}
