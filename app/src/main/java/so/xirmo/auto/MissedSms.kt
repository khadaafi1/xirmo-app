package so.xirmo.auto

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Payment SMS the phone received while the app could not (during an update, or while Android had stopped the app).
 * They are looked up in the phone's inbox and put in WAITING. Nothing here sends: the shop decides every one of them.
 */
object MissedSms {
    data class InboxSms(val address: String, val body: String, val subId: Int, val date: Long)

    private const val WORK = "missed-sms"
    private const val WINDOW_MS = 24 * 3600_000L
    /** Newer texts may still be on their way through SmsReceiver — leave those to it. */
    const val MIN_AGE_MS = 2 * 60_000L

    fun allowed(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Look now, and once more when a text that was lost a moment ago is old enough. */
    fun check(ctx: Context) {
        val app = ctx.applicationContext
        if (!allowed(app)) return
        try {
            val wm = WorkManager.getInstance(app)
            wm.enqueueUniqueWork("$WORK-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<MissedSmsWorker>().build())
            wm.enqueueUniqueWork("$WORK-later", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<MissedSmsWorker>().setInitialDelay(MIN_AGE_MS + 30_000L, TimeUnit.MILLISECONDS).build())
        } catch (e: Exception) { Crash.log(app, "missed sms", e) }
    }

    /** Reads the inbox. Returns how many payments were put in Waiting. */
    fun run(ctx: Context): Int {
        if (!allowed(ctx)) return 0
        val now = System.currentTimeMillis()
        return add(ctx, inbox(ctx, now - WINDOW_MS), now)
    }

    private fun inbox(ctx: Context, since: Long): List<InboxSms> {
        fun read(cols: Array<String>) = ctx.contentResolver.query(Uri.parse("content://sms/inbox"), cols,
            "date>=?", arrayOf(since.toString()), "date ASC")?.use { c ->
            buildList {
                while (c.moveToNext()) add(InboxSms(c.getString(0) ?: "", c.getString(1) ?: "", if (cols.size > 3) c.getInt(3) else -1, c.getLong(2)))
            }
        } ?: emptyList()
        return try { read(arrayOf("address", "body", "date", "sub_id")) }
        catch (_: IllegalArgumentException) { read(arrayOf("address", "body", "date")) }   // a phone without the SIM column
    }

    @Synchronized
    internal fun add(ctx: Context, list: List<InboxSms>, now: Long): Int {
        val prefs = Prefs(ctx)
        if (prefs.userRole == "superadmin" || prefs.deviceRole == "send") return 0
        val db = Db.get(ctx)
        val since = maxOf(now - WINDOW_MS, usedSince(ctx, db) ?: return 0)
        val subs = seenSubs(db)
        var added = 0
        for (s in list) {
            if (s.date < since || s.date > now - MIN_AGE_MS || s.body.isBlank()) continue
            if (!SmsParser.senderTrusted(prefs, s.address) || !SmsParser.isPaymentSms(prefs, s.body)) continue
            if ((subs + s.subId + -1).any { seen(db, print(it, s)) }) continue
            val at = SimpleDateFormat("HH:mm", Locale.US).format(Date(s.date))
            // No word here that a re-check looks for: this payment must never leave Waiting by itself
            val note = "📩 Missed SMS from $at — the app was not running when it arrived. " +
                "Check that this customer did not get the bundle already, then send it from here."
            val p = SmsParser.parse(prefs, s.body).first
            val id = if (p == null) db.insertTxn("H" + SmsParser.sha1(s.body).take(16), "", 0.0, null, Status.WAITING, note, s.body)
            else {
                val d = Incoming.decide(ctx, prefs, db, p.phone, p.amount)   // only for the bundle and the data number
                db.insertTxn(p.txid, d.dataPhone, p.amount, d.bundle?.id, Status.WAITING, note, s.body, payer = p.phone)
            }
            markSeen(db, s, now)   // if the phone delivers the text late, SmsReceiver ignores it
            if (id != -1L) added++
        }
        if (added > 0) {
            Notif.waiting(ctx, if (added == 1) "1 missed payment was found — check it in Waiting" else "$added missed payments were found — check them in Waiting")
            SyncManager.syncSoon(ctx)
        }
        return added
    }

    /** Since when this phone has been working with the app. Older texts were never the app's. null = no payment yet. */
    private fun usedSince(ctx: Context, db: Db): Long? {
        val first = db.readableDatabase.rawQuery(
            "SELECT MIN(t) FROM (SELECT MIN(created) t FROM txns UNION ALL SELECT MIN(created) FROM incoming_sms)", null)
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null } ?: return null
        return maxOf(first, ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime)
    }

    private fun seenSubs(db: Db): Set<Int> =
        db.readableDatabase.rawQuery("SELECT DISTINCT subscription_id FROM incoming_sms", null)
            .use { c -> buildSet { while (c.moveToNext()) add(c.getInt(0)) } }

    /** Same fingerprint as Db.storeIncomingSms. */
    private fun print(subId: Int, s: InboxSms) = MessageDigest.getInstance("SHA-256")
        .digest("$subId\u0000${s.address}\u0000${s.body}".toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun seen(db: Db, fingerprint: String) =
        db.readableDatabase.rawQuery("SELECT 1 FROM incoming_sms WHERE fingerprint=?", arrayOf(fingerprint)).use { it.moveToFirst() }

    private fun markSeen(db: Db, s: InboxSms, now: Long) {
        db.writableDatabase.insertWithOnConflict("incoming_sms", null, ContentValues().apply {
            put("fingerprint", print(s.subId, s)); put("address", ""); put("body", "")
            put("subscription_id", s.subId); put("status", "DONE"); put("created", now); put("updated", now)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }
}

class MissedSmsWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        try { MissedSms.run(applicationContext) } catch (e: Exception) { Crash.log(applicationContext, "missed sms", e) }
        return Result.success()
    }
}
