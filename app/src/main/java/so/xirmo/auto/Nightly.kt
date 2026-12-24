package so.xirmo.auto

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

/** Nightly summary at ~22:00: today's sales, profit, bundles, waiting, compared with yesterday. */
object Nightly {
    private const val HOUR = 22
    @Volatile private var scheduledFor = 0L

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, 43,
        Intent(ctx, NightlyReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun nextAt(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, HOUR); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        if (timeInMillis <= System.currentTimeMillis() + 60_000) add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis

    /** Schedules (or cancels) the next alarm. Inexact — no exact-alarm permission needed. */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val p = Prefs(app)
        if (!p.nightly || !p.phoneActive) { am.cancel(pending(app)); scheduledFor = 0L; return }
        val at = nextAt()
        if (at == scheduledFor) return
        scheduledFor = at
        // 15-minute window keeps it battery friendly while staying close to 22:00
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 15 * 60_000L, pending(app))
    }

    fun show(ctx: Context) {
        val p = Prefs(ctx)
        if (!p.phoneActive || !p.nightly) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val db = Db.get(ctx)
        val today = dayStart(0)
        val (sum, n) = db.doneBetween(today, Long.MAX_VALUE)
        val (ySum, _) = db.doneBetween(dayStart(-1), today)
        val profit = db.profitBetween(today, Long.MAX_VALUE)
        val waiting = db.count(Status.WAITING)
        val diff = if (ySum > 0) ((sum - ySum) / ySum * 100).toInt() else null
        val title = "Today: $" + "%.2f".format(sum) + " • $n bundle" + (if (n == 1) "" else "s")
        val lines = mutableListOf<String>()
        lines += "Profit: $" + "%.2f".format(profit)
        if (diff != null) lines += (if (diff >= 0) "▲ $diff%" else "▼ ${-diff}%") + " vs yesterday ($" + "%.2f".format(ySum) + ")"
        if (waiting > 0) lines += "⏳ $waiting payment" + (if (waiting == 1) "" else "s") + " still waiting for a decision"
        val failed = db.failedWaitingUpdatedSince(today)
        if (failed > 0) lines += "⚠ $failed failed or unconfirmed send" + (if (failed == 1) "" else "s") + " still waiting, updated today"
        val bal = try { Balance.list(p).joinToString("  ") { (op, v, low) -> "$op $v" + if (low) " ⚠" else "" } } catch (_: Exception) { "" }
        if (bal.isNotBlank()) lines += "SIM balance: $bal"
        val body = lines.joinToString("\n")

        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("nightly", "Nightly summary", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 44,
            Intent(ctx, MainActivity::class.java).putExtra("tab", if (waiting > 0) "waiting" else "history")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notif = NotificationCompat.Builder(ctx, "nightly")
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(6100, notif) } catch (_: SecurityException) {}
    }
}

class NightlyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val pr = goAsync()
        Thread {
            try { Nightly.show(app) } catch (_: Throwable) {}
            finally { try { Nightly.schedule(app) } catch (_: Throwable) {}; pr.finish() }
        }.start()
    }
}
