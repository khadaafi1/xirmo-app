package so.xirmo.auto

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notif {
    private const val CH = "waiting"
    private const val HEALTH_ID = 901002

    fun health(ctx: Context, problems: Map<String, String>): Boolean {
        if (problems.isEmpty()) {
            NotificationManagerCompat.from(ctx).cancel(HEALTH_ID)
            return true
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val channel = "phone_health"
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "Phone health", NotificationManager.IMPORTANCE_DEFAULT))
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled() ||
            ctx.getSystemService(NotificationManager::class.java).getNotificationChannel(channel).importance == NotificationManager.IMPORTANCE_NONE)
            return false
        val open = PendingIntent.getActivity(ctx, HEALTH_ID, Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = problems.toSortedMap().values.joinToString("\n")
        val notification = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(L("Phone needs attention"))
            .setContentText(text.replace("\n", " • "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build()
        return try { NotificationManagerCompat.from(ctx).notify(HEALTH_ID, notification); true }
        catch (e: SecurityException) { android.util.Log.w("PhoneHealth", "Cannot show phone health alert", e); false }
    }

    /** Ogeysiis / promotion ka yimid superadmin-ka. */
    fun announce(ctx: Context, a: Announce.Ann) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("announce", "Announcements & promotions",
                if (a.important) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            ctx, a.id.hashCode(), Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, "announce")
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(a.title)
            .setContentText(a.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(a.body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(5000 + (a.id.hashCode() and 0xFFF), n) } catch (_: SecurityException) {}
    }

    /** Rent ends soon / has ended: tap opens the app (Pay rent). */
    fun rent(ctx: Context, title: String, text: String, urgent: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("rent", "Rent reminders", NotificationManager.IMPORTANCE_HIGH))
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled() ||
            manager.getNotificationChannel("rent").importance == NotificationManager.IMPORTANCE_NONE) return false
        val open = PendingIntent.getActivity(ctx, 6500, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, "rent")
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open).setAutoCancel(true).setOngoing(false)
            .build()
        return try { NotificationManagerCompat.from(ctx).notify(6500, n); true }
        catch (e: SecurityException) { android.util.Log.w("RentReminder", "Cannot show rent reminder", e); false }
    }

    fun loginNeeded(ctx: Context, phoneStopped: Boolean = false) {
        I18n.init(ctx)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "Waiting list", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, LoginActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(L("Portal: log in again"))
            .setContentText(L(if (phoneStopped) "Phone session expired. Log in again to resume sending."
                else "Your session expired. Automation keeps working, but the portal is not syncing."))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(9001, n) } catch (_: SecurityException) {}
    }

    fun waiting(ctx: Context, text: String) {
        I18n.init(ctx)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH, "Waiting list", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).putExtra("tab", "waiting")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(L("Waiting list: decision needed"))
            .setContentText(L(text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify((System.currentTimeMillis() % 100000).toInt(), n)
        } catch (_: SecurityException) {}
    }

    // ---------------- Lacag Waiting: notification leh badhamo (Send / Choose / Reject) ----------------
    private const val GROUP = "xirmo.waiting"
    private fun payId(txnId: Long) = 7000 + (txnId % 1500).toInt()

    /** Xirmada la soo jeediyay: xirmada macmiilka (qiimaheedu = lacagta) ama xirmada keliya ee qiimahaas leh. */
    fun suggest(ctx: Context, t: Txn): Pair<Xirmo, String>? {
        val db = Db.get(ctx); val prefs = Prefs(ctx)
        val payer = t.payer.ifBlank { t.phone }
        val cust = db.customerFor(SmsParser.normalizePhone(prefs, payer))
        val bundles = db.bundles(true)
        val same = { b: Xirmo -> kotlin.math.abs(b.price - t.amount) < 0.001 }
        val b = t.bundleId?.let { id -> bundles.firstOrNull { it.id == id } }
            ?: cust?.bundleId?.let { id -> bundles.firstOrNull { it.id == id && same(it) } }
            ?: bundles.filter(same).let { if (it.size == 1) it[0] else null }
            ?: return null
        return b to (cust?.dataPhone ?: t.phone)
    }

    fun payment(ctx: Context, txnId: Long) {
        I18n.init(ctx)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val t = Db.get(ctx).txn(txnId) ?: return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Waiting list", NotificationManager.IMPORTANCE_HIGH))
        val payer = t.payer.ifBlank { t.phone }
        val sug = try { suggest(ctx, t) } catch (e: Exception) { null }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val choose = PendingIntent.getActivity(ctx, (txnId % 100000).toInt(),
            Intent(ctx, MainActivity::class.java).putExtra("tab", "waiting").putExtra("decide", txnId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        fun act(action: String, code: Int) = PendingIntent.getBroadcast(ctx, (txnId % 100000).toInt() * 4 + code,
            Intent(ctx, NotifAction::class.java).setAction(action).putExtra("txn", txnId)
                .putExtra("bundle", sug?.first?.id ?: -1L).putExtra("phone", sug?.second ?: ""), flags)
        val body = L("$payer paid $${fmt(t.amount)}") + (t.note.takeIf { it.isNotBlank() }?.let { " • " + L(it) } ?: "") +
            (sug?.let { "\n" + L("Suggested: ${it.first.name} → ${it.second}") } ?: "")
        val b = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(L("⏳ Payment waiting — $${fmt(t.amount)}"))
            .setContentText(body.substringBefore("\n"))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(choose).setAutoCancel(true).setGroup(GROUP)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE).setPriority(NotificationCompat.PRIORITY_HIGH)
        val customer = dbCustomer(ctx, t)
        if (sug != null && !failedSend(t) && !Incoming.underpaid(t.amount, customer?.priceOf(sug.first) ?: sug.first.price))
            b.addAction(0, L("✓ Send ${sug.first.name}").take(30), act(NotifAction.SEND, 1))
        b.addAction(0, L("Choose…"), choose)
        b.addAction(0, L("✕ Reject"), act(NotifAction.REJECT, 2))
        try {
            val mgr = NotificationManagerCompat.from(ctx)
            mgr.notify(payId(txnId), b.build())
            val waiting = Db.get(ctx).txns(Status.WAITING, 200)
            if (waiting.size > 1) mgr.notify(6999, NotificationCompat.Builder(ctx, CH)
                .setSmallIcon(R.drawable.ic_launcher_mono)
                .setContentTitle(L("${waiting.size} payments waiting"))
                .setContentText(L("$" + fmt(waiting.sumOf { it.amount }) + " total"))
                .setGroup(GROUP).setGroupSummary(true).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(ctx, 6999, Intent(ctx, MainActivity::class.java).putExtra("tab", "waiting")
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags))
                .build())
        } catch (_: SecurityException) {}
    }

    private fun dbCustomer(ctx: Context, t: Txn): Customer? {
        val prefs = Prefs(ctx)
        return Db.get(ctx).customerFor(SmsParser.normalizePhone(prefs, t.payer.ifBlank { t.phone }))
    }

    fun cancelPayment(ctx: Context, txnId: Long) {
        try {
            val mgr = NotificationManagerCompat.from(ctx); mgr.cancel(payId(txnId))
            if (Db.get(ctx).txns(Status.WAITING, 5).isEmpty()) mgr.cancel(6999)
        } catch (_: Exception) {}
    }
}
