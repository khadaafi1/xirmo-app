package so.xirmo.auto

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

object RenewalReminder {
    private const val WORK = "renewal-reminders"
    private val zone = ZoneId.of(XirmoApp.ZONE)

    fun owner(p: Prefs): String? = ReceiptBranding.owner(p)?.let {
        "${it.account.length}:${it.account}:${it.company}"
    }

    fun schedule(ctx: Context) {
        WorkManager.getInstance(ctx.applicationContext).enqueueUniquePeriodicWork(
            WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RenewalWorker>(15, TimeUnit.MINUTES).build()
        )
    }

    internal fun targetExpiry(now: LocalDateTime): String? =
        if (now.hour >= 17) now.toLocalDate().plusDays(1).toString() else null

    @Synchronized fun scan(ctx: Context) {
        val prefs = Prefs(ctx)
        if (!prefs.phoneActive || prefs.phoneSessionInvalid) return
        val owner = owner(prefs) ?: return
        val expiry = targetExpiry(LocalDateTime.now(zone)) ?: return
        val db = Db.get(ctx)
        for (r in db.dueRenewals(owner, expiry)) {
            fun skip(reason: String) {
                if (db.claimRenewal(owner, r, 1)) {
                    db.renewalResult(owner, r.key, r.expiry, "FAILED")
                    Notif.waiting(ctx, "Renewal reminder not sent to ${r.payer}: $reason")
                }
            }
            val customer = db.customerFor(r.payer)
            if (customer == null || customer.key != r.key || customer.status != "active") {
                skip("the customer or payment number is no longer active. Review the customer.")
                continue
            }
            if (!SomaliPhone.isValid(r.payer)) {
                skip("the payment number is invalid.")
                continue
            }
            val contact = prefs.receiptContact
            val message = "Hello ${customer.name.ifBlank { "Customer" }}, your bundle expires on ${r.expiry}. " +
                "Please contact ${prefs.licenseName} to renew: $contact."
            @Suppress("DEPRECATION")
            val sms = SmsManager.getDefault()
            val parts = sms.divideMessage(message)
            if (parts.isEmpty()) {
                skip("the SMS message could not be prepared.")
                continue
            }
            if (!db.claimRenewal(owner, r, parts.size)) continue
            if (contact.isBlank() || ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                db.renewalResult(owner, r.key, r.expiry, "FAILED")
                Notif.waiting(ctx, "Renewal reminder not sent to ${r.payer}: set the receipt contact and allow SMS sending.")
                continue
            }
            val current = db.renewal(owner, r.key)
            if (current != r || owner(prefs) != owner || prefs.phoneSessionInvalid) {
                db.renewalResult(owner, r.key, r.expiry, "CANCELLED")
                continue
            }
            val sent = ArrayList<PendingIntent>()
            parts.indices.forEach { index ->
                val intent = Intent(ctx, RenewalResultReceiver::class.java).apply {
                    data = Uri.Builder().scheme("xirmo").authority("renewal")
                        .appendPath(owner).appendPath(r.key).appendPath(r.expiry).appendPath(index.toString()).build()
                    putExtra("owner", owner); putExtra("key", r.key); putExtra("expiry", r.expiry)
                    putExtra("part", index); putExtra("payer", r.payer)
                }
                sent.add(PendingIntent.getBroadcast(ctx, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            }
            try {
                sms.sendMultipartTextMessage(r.payer, null, parts, sent, null)
            } catch (e: RuntimeException) {
                db.renewalResult(owner, r.key, r.expiry, "FAILED")
                Crash.log(ctx, "renewal SMS", e)
                Notif.waiting(ctx, "Renewal reminder could not be sent to ${r.payer}. Check SMS permission and the default SMS SIM.")
            }
        }
    }
}

class RenewalWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        RenewalReminder.scan(applicationContext)
        Result.success()
    } catch (e: Exception) {
        Crash.log(applicationContext, "renewal reminders", e)
        Result.retry()
    }
}

class RenewalResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val owner = intent.getStringExtra("owner") ?: return
        val key = intent.getStringExtra("key") ?: return
        val expiry = intent.getStringExtra("expiry") ?: return
        val part = intent.getIntExtra("part", -1)
        if (part < 0) return
        val success = resultCode == Activity.RESULT_OK
        val pending = goAsync()
        val app = ctx.applicationContext
        Thread {
            try {
                val changed = Db.get(app).renewalPartResult(owner, key, expiry, part, success)
                if (changed && !success) Notif.waiting(app, "Renewal SMS to ${intent.getStringExtra("payer").orEmpty()} failed. Check the default SMS SIM and contact the customer.")
            } catch (e: Exception) { Crash.log(app, "renewal SMS result", e) }
            finally { pending.finish() }
        }.start()
    }
}
