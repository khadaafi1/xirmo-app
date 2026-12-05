package so.xirmo.auto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat

/**
 * Safka USSD-ga: hal USSD hal mar (labada SIM). Laba nooc oo shaqo ah:
 *  - SEND:    xirmo u dir macmiil (txn)
 *  - BALANCE: hubi haraaga shirkad (Balance)
 * Job-ka hadda socda waxaa akhriya UssdService (AccessibilityService).
 */
object QueueManager {

    class Job(
        val txnId: Long,
        val replies: ArrayDeque<String>,
        val successWords: List<String>,
        private val pin: String,
        val kind: String = "send",
        val operator: String = ""
    ) {
        /** Tallaabo kasta oo USSD ah (popup + jawaab) — PIN-ka waa la qariyaa. */
        val log = StringBuilder()
        fun mask(s: String) = if (pin.length >= 3) s.replace(pin, "••••") else s
        fun step(popup: String, reply: String?) {
            log.append("▸ ").append(mask(popup.replace("\n", " / "))).append('\n')
            if (reply != null) log.append("   ◂ ").append(mask(reply)).append('\n')
        }
    }

    @Volatile var current: Job? = null
        private set

    @Volatile var serviceAlive = false

    private val main = Handler(Looper.getMainLooper())
    private var timeoutTask: Runnable? = null

    fun kick(ctx: Context) {
        val app = ctx.applicationContext
        main.post { kickInternal(app) }
    }

    private fun hasCall(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    private fun kickInternal(ctx: Context) {
        if (current != null) return
        if (!serviceAlive) return // Accessibility ma shidna — safku wuu sugayaa
        val prefs = Prefs(ctx)
        if (!License.active(prefs)) return // kirada/internet → app-ku wuu xiran yahay
        if (prefs.deviceRole == "receive") return

        val db = Db.get(ctx)
        db.resetStuckSending() // job ma socdo, markaas SENDING kasta wuu istaagay
        // Lacag celin (refund) ayaa mudnaanta leh — macmiilku lacagtiisa ha helo
        db.next(Status.REFUND_QUEUED)?.let { r -> startRefund(ctx, prefs, db, r); return }

        val t = db.nextQueued()
        if (t == null) {           // safku waa madhan yahay → hubi haraaga haddii wakhtigiisu yimid
            Balance.due(prefs)?.let { startBalance(ctx, prefs, it) }
            return
        }

        fun toWaiting(reason: String) {
            db.update(t.id, Status.WAITING, reason)
            Notif.waiting(ctx, "${t.phone}: $reason")
            main.postDelayed({ kickInternal(ctx) }, 500)
        }

        val b = t.bundleId?.let { db.bundle(it) } ?: return toWaiting("Xirmada lama helin")
        val pin = prefs.pin
        if (pin.isBlank()) return toWaiting("PIN-ka lama gelin (Settings)")
        if (t.phone.isBlank()) return toWaiting("Number-ka macmiilka ma jiro")
        if (!hasCall(ctx)) return toWaiting("Ogolaanshaha CALL_PHONE lama siin")
        if (b.operator.isNotBlank() && Balance.isLow(prefs, b.operator))
            return toWaiting("Haraaga ${b.operator} waa yar yahay (${Balance.valueText(prefs, b.operator)}) — ku shub, kadib dib u dir")

        fun fill(s: String) = s
            .replace("{phone}", t.phone)
            .replace("{pin}", pin)
            .replace("{amount}", fmt(t.amount))

        val code = fill(b.ussd.trim())
        val replies = ArrayDeque(b.replies.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map(::fill))

        db.update(t.id, Status.SENDING, "")
        current = Job(t.id, replies, prefs.successList(), pin, "send", b.operator)
        current?.log?.append("☎ ")?.append(current!!.mask(code))?.append('\n')
        start(ctx, prefs, code, b.operator)
    }

    /** Lacagta macmiilka u celi number-kii ka soo diray (EVC/eDahab…) — SIM-ka shirkadda number-kaas. */
    private fun startRefund(ctx: Context, prefs: Prefs, db: Db, t: Txn) {
        val payer = t.payer.ifBlank { t.phone }
        val op = Operators.of(prefs, payer)
        val check = Refund.checkFor(prefs, op)
        fun fail(reason: String) {
            db.update(t.id, Status.WAITING, reason)
            Notif.waiting(ctx, "Lacag celin: $reason")
            main.postDelayed({ kickInternal(ctx) }, 500)
        }
        if (check == null) return fail("Habka lacag celinta ee ${op ?: "number-kan"} lama dejin — portal: Settings → Lacag celin")
        if (prefs.pin.isBlank()) return fail("PIN-ka lama gelin (Settings)")
        if (!hasCall(ctx)) return fail("Ogolaanshaha CALL_PHONE lama siin")
        val pin = prefs.pin
        fun fill(s: String) = s.replace("{phone}", payer).replace("{amount}", fmt(t.amount)).replace("{pin}", pin)
        val code = fill(check.ussd.trim())
        val replies = ArrayDeque(check.replies.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map(::fill))
        db.update(t.id, Status.REFUNDING, "")
        current = Job(t.id, replies, prefs.successList(), pin, "refund", check.operator)
        current?.log?.append("↩ ")?.append(current!!.mask(code))?.append('\n')
        start(ctx, prefs, code, check.operator)
    }

    private fun startBalance(ctx: Context, prefs: Prefs, check: Balance.Check) {
        if (!hasCall(ctx) || prefs.pin.isBlank()) return
        val pin = prefs.pin
        val fill = { s: String -> s.replace("{pin}", pin) }
        val replies = ArrayDeque(check.replies.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map(fill))
        Balance.markChecked(prefs, check.operator)
        current = Job(-1, replies, emptyList(), pin, "balance", check.operator)
        start(ctx, prefs, fill(check.ussd.trim()), check.operator)
    }

    private fun start(ctx: Context, prefs: Prefs, code: String, operator: String) {
        try {
            dial(ctx, code, operator, prefs.simIndex)
        } catch (e: Exception) {
            finish(ctx, false, "Lama garaacin: ${e.message}")
            return
        }
        timeoutTask = Runnable { finish(ctx, false, "Waqtigii wuu dhamaaday — jawaab USSD lama helin") }
            .also { main.postDelayed(it, prefs.timeoutSec * 1000L) }
    }

    /** UssdService ayaa wacda marka popup-kii ugu dambeeyay la akhriyo. */
    fun finish(ctx: Context, success: Boolean, message: String) {
        val app = ctx.applicationContext
        main.post {
            val job = current ?: return@post
            current = null
            timeoutTask?.let { main.removeCallbacks(it) }
            timeoutTask = null

            if (job.kind == "balance") {
                Balance.record(app, job.operator, job.mask(message))
                SyncManager.syncSoon(app)
                main.postDelayed({ kickInternal(app) }, 4000)
                return@post
            }

            val db = Db.get(app)
            val msg = job.mask(message)
            val steps = if (job.log.isNotEmpty()) "\n\n— Tallaabooyinka USSD —\n${job.log}" else ""
            if (job.kind == "refund") {
                if (success) db.update(job.txnId, Status.REFUNDED, "Lacagta waa loo celiyay ✓\n$msg$steps")
                else {
                    // Dib si automatic ah looma celinayo (laba jeer ha noqon) — dealer-ka ayaa EVC-ga ka hubinaya
                    db.update(job.txnId, Status.WAITING, "Lacag celinta lama hubin — EVC ka hubi ka hor intaadan mar kale celin:\n$msg$steps")
                    Notif.waiting(app, "Lacag celinta lama hubin: $msg")
                }
                SyncManager.syncSoon(app)
                main.postDelayed({ kickInternal(app) }, 4000)
                return@post
            }
            if (success) {
                db.update(job.txnId, Status.DONE, msg + steps)
                Balance.afterSend(Prefs(app), job.operator)
            } else {
                // Si aan labo jeer loo dirin, automatic dib ugama dirno — dealer-ka ayaa hubinaya
                db.update(job.txnId, Status.WAITING, "Fashil ama lama hubo — akhri jawaabta:\n$msg$steps")
                Notif.waiting(app, "Dirista ma hubsana: $msg")
            }
            SyncManager.syncSoon(app)
            // Popup-ka ha xirmo ka hor USSD-ga xiga
            main.postDelayed({ kickInternal(app) }, 4000)
        }
    }

    @SuppressLint("MissingPermission")
    private fun dial(ctx: Context, code: String, operator: String, simIndex: Int) {
        val tm = ctx.getSystemService(TelecomManager::class.java)
        val extras = Bundle()
        // Dual SIM: xirmada Somtel → SIM-ka Somtel (magaca shirkadda ayaa lagu raadiyaa, ma aha booska)
        SimHelper.accountFor(ctx, operator, simIndex)?.let {
            extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it)
        }
        current?.log?.append("📶 ")?.append(if (operator.isNotBlank()) "SIM: $operator" else "SIM: default")?.append('\n')
        // Uri.fromParts wuxuu si sax ah u encode-gareeyaa "#"
        tm.placeCall(Uri.fromParts("tel", code, null), extras)
    }
}

/** Habka lacag celinta ee shirkad kasta (portal: Settings → Lacag celin). */
object Refund {
    data class Check(val operator: String, val ussd: String, val replies: String)

    fun checks(p: Prefs): List<Check> = try {
        val a = org.json.JSONArray(p.refundChecks)
        (0 until a.length()).map { i -> a.getJSONObject(i) }
            .map { Check(it.optString("operator"), it.optString("ussd"), it.optString("replies")) }
            .filter { it.operator.isNotBlank() && it.ussd.isNotBlank() }
    } catch (e: Exception) { emptyList() }

    fun checkFor(p: Prefs, operator: String?): Check? =
        checks(p).firstOrNull { operator != null && it.operator.equals(operator, ignoreCase = true) }

    fun available(p: Prefs, payer: String) = checkFor(p, Operators.of(p, payer)) != null
}
