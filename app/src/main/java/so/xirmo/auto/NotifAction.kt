package so.xirmo.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Badhamada notification-ka lacagta Waiting: Send (xirmada la soo jeediyay) iyo Reject. */
class NotifAction : BroadcastReceiver() {
    companion object {
        const val SEND = "so.xirmo.auto.NOTIF_SEND"
        const val REJECT = "so.xirmo.auto.NOTIF_REJECT"
    }

    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getLongExtra("txn", -1L)
        if (id <= 0) return
        I18n.init(ctx)
        val db = Db.get(ctx); val prefs = Prefs(ctx)
        Notif.cancelPayment(ctx, id)
        val t = db.txn(id)
        if (t == null || t.status != Status.WAITING) {
            android.widget.Toast.makeText(ctx, L("This payment was already handled"), android.widget.Toast.LENGTH_SHORT).show(); return
        }
        val payer = t.payer.ifBlank { t.phone }
        when (i.action) {
            SEND -> {
                val bId = i.getLongExtra("bundle", -1L)
                val b = db.bundles(true).firstOrNull { it.id == bId }
                val phone = SmsParser.normalizePhone(prefs, i.getStringExtra("phone").orEmpty())
                // an older notification may still offer a bundle that is not in the customer's package
                val outside = Packages.choice(prefs, db, t)?.let { it.bundle?.id != bId } == true
                if (b == null || phone.length < 7 || outside) {
                    android.widget.Toast.makeText(ctx, L("Open the app to choose the bundle"), android.widget.Toast.LENGTH_LONG).show(); return
                }
                db.update(id, Status.sendStatus(prefs), "Approved by dealer (notification)", b.id, phone)
                Audit.log(prefs, "dir", "$payer $${fmt(t.amount)} → $phone (${b.name}) • notification")
                android.widget.Toast.makeText(ctx, L("Sending ${b.name} → $phone"), android.widget.Toast.LENGTH_SHORT).show()
                SyncManager.syncSoon(ctx); QueueManager.kick(ctx)
            }
            REJECT -> {
                db.update(id, Status.REJECTED, "Rejected by dealer (notification)")
                Audit.log(prefs, "celi", "$payer $${fmt(t.amount)} • notification")
                android.widget.Toast.makeText(ctx, L("Payment rejected"), android.widget.Toast.LENGTH_SHORT).show()
                SyncManager.syncSoon(ctx)
            }
        }
    }
}
