package so.xirmo.auto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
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
        val pin: String,
        val kind: String = "send",
        val operator: String = "",
        var silent: Boolean = false,
        /** Kaarka "processing": tusaale "1GB · $1 → 710000594" */
        val title: String = "",
        val walletStartedElapsed: Long? = null,
        val licenseGeneration: Long = -1,
        val deliveryType: DeliveryType = DeliveryType.LEGACY,
        val deliveryPhone: String = "",
        val deliveryAmount: Double = 0.0,
        val deliverySmsSender: String = ""
    ) {
        @Volatile var cancelled = false
        @Volatile var dialStarted = false
        /** The saved PIN was typed once for a PIN question that had no planned answer. */
        @Volatile var pinUsed = false
        /** The planned replies (for the "Sending now" progress on Home) and when the send started. */
        val plan: List<String> = replies.toList()
        val startedAt = System.currentTimeMillis()
        /** Tallaabo kasta oo USSD ah (popup + jawaab) — PIN-ka waa la qariyaa. */
        val log = StringBuilder()
        fun isSuccessReply(message: String): Boolean =
            if (kind == "rent")
                DeliveryConfirmation.matches(DeliveryType.TRANSFER, message, deliveryPhone, deliveryAmount)
            else if (kind != "send" || deliveryType == DeliveryType.LEGACY)
                UssdErrors.isSuccessReply(message, successWords)
            else DeliveryConfirmation.matches(deliveryType, message, deliveryPhone, deliveryAmount)
        fun mask(s: String) = if (pin.length >= 3) s.replace(pin, "••••") else s
        fun step(popup: String, reply: String?) {
            if (kind == "rent") return
            log.append("▸ ").append(mask(popup.replace("\n", " / "))).append('\n')
            if (reply != null) log.append("   ◂ ").append(mask(reply)).append('\n')
        }
    }

    @Volatile var current: Job? = null
        private set

    /** DEBUG screenshots only: pretend a bundle is being sent (step 3 of 5). */
    fun demoJob(ctx: Context) {
        if (!BuildConfig.DEBUG || current != null) return
        val t = Db.get(ctx).txns(Status.DONE, 1).firstOrNull() ?: return
        current = Job(t.id, ArrayDeque(listOf("1", "2", t.phone, "1234")), emptyList(), "1234", "send", "Amtel", false, "demo")
            .also { it.replies.removeFirst(); it.replies.removeFirst() }
    }

    @Volatile var serviceAlive = false

    private val main = Handler(Looper.getMainLooper())
    private var timeoutTask: Runnable? = null
    private var lastA11yWarn = 0L
    private var screenWakeLock: PowerManager.WakeLock? = null

    @Suppress("DEPRECATION")
    private fun wakeScreenForUssd(ctx: Context) {
        releaseScreenWakeLock()
        try {
            val timeout = (Prefs(ctx).timeoutSec * 1000L + 75_000L).coerceIn(120_000L, 600_000L)
            screenWakeLock = ctx.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "XirmoData:USSD")
                .apply {
                    setReferenceCounted(false)
                    acquire(timeout)
                }
        } catch (e: RuntimeException) {
            android.util.Log.w("QueueManager", "Unable to wake the screen for USSD", e)
        }
    }

    private fun releaseScreenWakeLock() {
        val lock = screenWakeLock ?: return
        screenWakeLock = null
        if (lock.isHeld) lock.release()
    }

    fun kick(ctx: Context) {
        val app = ctx.applicationContext
        main.post { kickInternal(app) }
    }

    private fun hasCall(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    private fun kickInternal(ctx: Context) {
        val prefs = Prefs(ctx)
        if (prefs.phoneSessionInvalid) return
        val state = License.state(prefs)
        if (state == License.State.EXPIRED && prefs.licenseTenant.isNotBlank()) {
            synchronized(SessionGuard) {
                if (prefs.licenseTenant.isNotBlank() && License.state(prefs) == License.State.EXPIRED)
                    License.holdExpired(ctx, prefs)
            }
            SyncManager.syncSoon(ctx)
        }
        if (state != License.State.OK && state != License.State.EXPIRED) return
        if (current != null) return
        if (prefs.pinBlocked) return // PIN khaldan → ha isku dayin mar kale (akoonka ayaa xirmi kara)

        // a call on the phone (often the customer calling the shop's SIM) cuts USSD → wait, don't fail the payment
        if (Balance.inCall(ctx)) { main.postDelayed({ kickInternal(ctx) }, 15_000); return }
        val db = Db.get(ctx)
        val walletStore = WalletStore(db)
        if (walletStore.recoverInterrupted()) SyncManager.syncSoon(ctx)
        db.resetStuckSending() // job ma socdo, markaas SENDING kasta wuu istaagay
        // Lacag celin (refund) ayaa mudnaanta leh — macmiilku lacagtiisa ha helo
        db.next(Status.REFUND_QUEUED)?.let { r -> startRefund(ctx, prefs, db, r); return }
        if (!License.active(prefs)) {
            if (License.state(prefs) == License.State.EXPIRED)
                Balance.due(prefs)?.let { startBalance(ctx, prefs, it) }
            return
        }
        if (prefs.licenseTenant.isBlank()) return
        // a receive-only phone does refunds (the money came in on its SIM) but never sends bundles
        if (prefs.deviceRole == "receive") {
            synchronized(SessionGuard) {
                if (WalletProtocol.ENABLED && prefs.walletTenantId.isNotBlank() &&
                    walletStore.expireReceiveOnly(prefs.walletTenantId, 0)) SyncManager.syncSoon(ctx)
            }
            return
        }

        Balance.due(prefs)?.takeIf { Balance.isForced(prefs, it.operator) }?.let {
            startBalance(ctx, prefs, it)
            return
        }

        if (WalletProtocol.ENABLED && prefs.walletTenantId.isNotBlank()) {
            val boot = WalletProtocol.bootCount(ctx)
            if (boot >= 0 && walletStore.expireQueued(prefs.walletTenantId, boot, android.os.SystemClock.elapsedRealtime()))
                SyncManager.syncSoon(ctx)
        }
        val t = db.nextQueued()
        if (t == null) {           // safku waa madhan yahay → hubi haraaga haddii wakhtigiisu yimid
            // never during a phone call — a USSD would cut it; the next kick (sync loop) tries again
            if (!Balance.inCall(ctx)) Balance.due(prefs)?.let { startBalance(ctx, prefs, it) }
            return
        }

        val walletCommand = walletStore.commandForTxn(t.id)
        fun toWaiting(reason: String, result: WalletProtocol.Result = WalletProtocol.Result.FAILED) {
            if (walletCommand != null) {
                walletStore.finish(walletCommand, result, reason,
                    WalletProtocol.serverTimeUpperBound(walletCommand.expiresAt, walletCommand.window,
                        WalletProtocol.bootCount(ctx), android.os.SystemClock.elapsedRealtime()) ?: 0)
                SyncManager.syncSoon(ctx)
            } else db.update(t.id, Status.WAITING, reason)
            Notif.waiting(ctx, "${t.phone}: $reason")
            main.postDelayed({ kickInternal(ctx) }, 500)
        }

        val b = t.bundleId?.let { db.bundle(it) } ?: return toWaiting("Bundle not found",
            if (walletCommand != null) WalletProtocol.Result.BUNDLE_MISMATCH else WalletProtocol.Result.FAILED)
        if (walletCommand != null && !WalletProtocol.bundleMatches(b, walletCommand.bundleId, walletCommand.ussdAmount))
            return toWaiting("Wallet bundle changed — sync before sending", WalletProtocol.Result.BUNDLE_MISMATCH)
        // Never send the same bundle to the same number twice within a minute (double SMS, double payment, double tap).
        // A person who approves it from Waiting ("ansixiyay" / "dib ayaa loo diray") overrides this.
        val approved = t.note.hasAny("ansixiyay", "Approved by") || t.note.hasAny("dib ayaa loo diray", "resent")
        if (!approved) db.recentSendTo(t.phone, b.id, t.id)?.let { prev ->
            val sec = ((System.currentTimeMillis() - prev.updated) / 1000).coerceAtLeast(1)
            return toWaiting("⚠️ Possible duplicate — ${b.name} was sent to ${t.phone} ${sec}s ago. Send again only if the customer really paid twice.")
        }
        val slot = SimHelper.slotFor(ctx, b.operator, prefs.simIndex)
        val walletSim = if (walletCommand != null) {
            val sims = SimHelper.sims(ctx)
            (if (slot != null) sims.firstOrNull { it.slot == slot } else sims.singleOrNull())
                ?: return toWaiting("Choose an available SIM for wallet renewals")
        } else null
        val pin = prefs.pinFor(slot)
        if (pin.isBlank()) return toWaiting("PIN not set for ${slot?.let { "SIM ${it + 1}" } ?: "this SIM"} (Settings → SIM PINs)")
        if (!SomaliPhone.isValid(t.phone)) return toWaiting(SomaliPhone.ERROR)
        if (!hasCall(ctx)) return toWaiting("CALL_PHONE permission not granted")
        if (b.operator.isNotBlank() && b.operator.lowercase() in prefs.pausedOps)
            return toWaiting("Automation for ${b.operator} is turned off (Dashboard → Automatic) — send manually or turn it on")
        if (b.operator.isNotBlank() && Balance.isLow(prefs, b.operator))
            return toWaiting("Balance ${b.operator} is low (${Balance.valueText(prefs, b.operator)}) — top up, then resend")

        val executionAmount = walletCommand?.ussdAmount ?: t.amount
        fun fill(s: String) = s
            .replace("{phone}", t.phone)
            .replace("{pin}", pin)
            .replace("{amount*}", ussdAmount(executionAmount))
            .replace("{amount}", fmt(executionAmount))

        val code = fill(b.ussd.trim())
        val replies = ArrayDeque(b.replies.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map(::fill))

        val silent = useSilent(prefs, replies)
        if (!silent && !serviceAlive) {
            // The bundle needs the USSD popup, but Android switched off the app's "USSD service" (often at night).
            // Don't leave the payment stuck in the queue: wait 3 minutes for it to come back, then Waiting with the reason.
            if (System.currentTimeMillis() - t.created > 3 * 60_000L)
                return toWaiting("🔧 USSD service is off on this phone (Android turned it off). Open Bundle → Setup check → Fix \"USSD service\", then Send again.")
            if (System.currentTimeMillis() - lastA11yWarn > 10 * 60_000L) { lastA11yWarn = System.currentTimeMillis(); Notif.waiting(ctx, "USSD service is off — open Bundle → Setup check") }
            main.postDelayed({ kickInternal(ctx) }, 30_000)
            return
        }
        fun beginSend() {
            if (db.txn(t.id)?.status != Status.QUEUED) {
                main.post { kickInternal(ctx) }
                return
            }
            val deliveryType = db.deliveryType(prefs.licenseTenant, b.id)
            if (walletCommand != null) {
                val boot = WalletProtocol.bootCount(ctx)
                val elapsed = android.os.SystemClock.elapsedRealtime()
                if (!WalletProtocol.ENABLED || !prefs.phoneActive || prefs.phoneSessionInvalid || prefs.deviceRole == "receive" ||
                    prefs.walletTenantId != walletCommand.tenant || !walletCommand.window.canStart(boot, elapsed)) return
                when (walletStore.markSending(walletCommand, checkNotNull(walletSim).subId)) {
                    WalletStore.SendStart.BUSY -> {
                        toWaiting("Another send to this number and bundle needs review", WalletProtocol.Result.BUSY)
                        return
                    }
                    WalletStore.SendStart.NOT_QUEUED -> return
                    WalletStore.SendStart.STARTED -> Unit
                }
                db.recordDeliveryAttempt(t.id, deliveryType)
            } else {
                db.recordDeliveryAttempt(t.id, deliveryType)
                db.update(t.id, Status.SENDING, "")
            }
            current = Job(t.id, replies, prefs.successList(), pin, "send", b.operator, silent,
                "${b.name} · $${fmt(executionAmount)} → ${t.phone}",
                if (walletCommand != null) android.os.SystemClock.elapsedRealtime() else null, prefs.licenseGeneration,
                deliveryType, t.phone, executionAmount,
                db.deliverySmsSender(prefs.licenseTenant, b.id))
            current?.log?.append("Confirmation mode: ")?.append(when (deliveryType) {
                DeliveryType.LEGACY -> "Existing rules"
                DeliveryType.DATA -> "Data bundle"
                DeliveryType.AIRTIME -> "Airtime sale"
                DeliveryType.TRANSFER -> "MyCash transfer"
                DeliveryType.REVIEW -> "Review required"
            })?.append('\n')
            current?.log?.append("☎ ")?.append(current!!.mask(code))?.append('\n')
            start(ctx, prefs, code, b.operator)
        }
        synchronized(SessionGuard) { beginSend() }
    }

    /** Lacagta macmiilka u celi number-kii ka soo diray (EVC/eDahab…) — SIM-ka shirkadda number-kaas. */
    @Volatile private var refundSlot: Int? = null
    @Volatile private var rentSlot: Int? = null
    @Volatile private var rentDone: ((Boolean) -> Unit)? = null

    /**
     * Pay rent (asked by the person on screen, also when the rental has run out).
     * Returns null when it started, otherwise why not. [done] reports whether the operator reply matched.
     */
    fun startRent(ctx: Context, ussd: String, repliesTpl: String, operator: String, to: String, amount: Double,
                  pin: String, done: (Boolean) -> Unit): String? {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (current != null) return "The phone is busy with another USSD — try again in a minute"
        if (Balance.inCall(app)) return "End the phone call first"
        if (!hasCall(app)) return "Allow phone calls for the app (Setup check)"
        val slot = SimHelper.slotFor(app, operator, -1) ?: return "No $operator SIM in this phone"
        if (ussd.contains("{pin}") && (pin.isBlank() || pin.any { !it.isDigit() })) return "Enter the wallet PIN"
        fun fill(s: String) = s.replace("{to}", to).replace("{amount*}", ussdAmount(amount)).replace("{amount}", fmt(amount))
        val code = fill(ussd.trim())
            .replace("{pin}", pin)
        val replies = ArrayDeque(repliesTpl.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map(::fill))
        if (replies.any { it.contains("{pin}") && it != "{pin}" }) return "This route needs a separate PIN prompt"
        if (!serviceAlive) return "Turn on the USSD service first (Menu → Setup check → Fix)"
        rentSlot = slot; rentDone = done
        current = Job(-2, replies, emptyList(), "", "rent", operator, false, "Rent $${fmt(amount)} → $to",
            deliveryPhone = to, deliveryAmount = amount)
        start(app, prefs, code, operator)
        return null
    }
    private fun startRefund(ctx: Context, prefs: Prefs, db: Db, t: Txn) {
        val payer = t.payer.ifBlank { t.phone }
        val picked = Refund.pick(ctx, prefs, t)
        val check = picked?.first
        val op = Refund.origin(ctx, t)
        fun fail(reason: String) {
            db.update(t.id, Status.WAITING, reason)
            Notif.waiting(ctx, "Refund: $reason")
            main.postDelayed({ kickInternal(ctx) }, 500)
        }
        if (check == null) return fail("Refund for $op is not set up — portal: Settings → Refund")
        val slot = picked.second ?: SimHelper.slotFor(ctx, check.operator, -1)
        val pin = prefs.pinFor(slot)
        if (pin.isBlank()) return fail("PIN not set for ${slot?.let { "SIM ${it + 1}" } ?: "this SIM"} (Settings → SIM PINs)")
        if (!hasCall(ctx)) return fail("CALL_PHONE permission not granted")
        fun fill(s: String) = s.replace("{phone}", payer).replace("{amount*}", ussdAmount(t.amount))
            .replace("{amount}", fmt(t.amount)).replace("{pin}", pin)
        val code = fill(check.ussd.trim())
        val replies = ArrayDeque(check.replies.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map(::fill))
        val silent = useSilent(prefs, replies)
        if (!silent && !serviceAlive) {
            // was: a silent return → the refund stayed "Refunding…" forever with no message
            if (System.currentTimeMillis() - t.updated > 3 * 60_000L)
                return fail("🔧 USSD service is off on this phone (Android turned it off). Open Bundle → Setup check → Fix \"USSD service\", then Refund again.")
            if (System.currentTimeMillis() - lastA11yWarn > 10 * 60_000L) { lastA11yWarn = System.currentTimeMillis(); Notif.waiting(ctx, "USSD service is off — the refund waits. Open Bundle → Setup check") }
            main.postDelayed({ kickInternal(ctx) }, 30_000)
            return
        }
        db.update(t.id, Status.REFUNDING, "")
        current = Job(t.id, replies, prefs.successList(), pin, "refund", check.operator, silent,
            "Refund $${fmt(t.amount)} → $payer")
        current?.log?.append("↩ ")?.append(current!!.mask(code))?.append(" · SIM ")?.append(slot?.let { "${it + 1}" } ?: "auto")?.append('\n')
        refundSlot = slot
        start(ctx, prefs, code, check.operator)
    }

    private fun startBalance(ctx: Context, prefs: Prefs, check: Balance.Check) {
        val forced = Balance.isForced(prefs, check.operator)
        fun fail(reason: String) {
            if (!forced) return
            Balance.clearForce(prefs, check.operator)
            Notif.waiting(ctx, reason)
            if (Balance.due(prefs)?.let { Balance.isForced(prefs, it.operator) } == true)
                main.postDelayed({ kickInternal(ctx) }, 500)
        }
        val slot = SimHelper.slotFor(ctx, check.operator, -1)
        if (slot == null) return fail("No ${check.operator} SIM found in this phone")
        val pin = prefs.pinFor(slot)
        if (pin.isBlank()) return fail("PIN not set for SIM ${slot + 1} (Settings → SIM PINs)")
        if (!hasCall(ctx)) return fail("Phone-call permission is required for a balance check")
        val fill = { s: String -> s.replace("{pin}", pin) }
        val replies = ArrayDeque(check.replies.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map(fill))
        // a balance code may ask for the PIN — popup mode lets the app answer it (silent mode can't)
        val silent = useSilent(prefs, replies) && !serviceAlive
        if (!silent && !serviceAlive) return fail("USSD service is off — enable it in Setup check to answer balance prompts")
        Balance.markChecked(prefs, check.operator)
        current = Job(-1, replies, emptyList(), pin, "balance", check.operator, silent,
            "Balance check ${check.operator}")
        start(ctx, prefs, fill(check.ussd.trim()), check.operator)
    }

    /**
     * USSD qarsoon (sendUssdRequest, Android 8+): popup ma soo baxo, Accessibility looma baahna.
     * Kaliya koodh hal tallaabo ah (menu-gii oo dhan koodhka ku jira, tusaale *123*2*1*{phone}*{pin}#).
     */
    private fun useSilent(prefs: Prefs, replies: ArrayDeque<String>): Boolean =
        Build.VERSION.SDK_INT >= 26 && prefs.ussdMode != "popup" && replies.isEmpty()

    internal fun walletJobActive(ctx: Context, job: Job): Boolean {
        val started = job.walletStartedElapsed ?: return true
        if (job.cancelled) return false
        if (WalletProtocol.dialRemainingMs(started, android.os.SystemClock.elapsedRealtime()) > 0) return true
        job.cancelled = true
        UssdService.instance?.dismissUssd()
        finish(ctx, false, "Timed out — wallet renewal not confirmed")
        return false
    }

    private fun walletMayDial(ctx: Context, job: Job): Boolean {
        if (!walletJobActive(ctx, job)) return false
        val prefs = Prefs(ctx)
        val lapsed = job.kind == "send" && job.licenseGeneration != prefs.licenseGeneration
        if (job.kind == "send" && (lapsed || !License.canSend(prefs))) {
            if (lapsed || License.state(prefs) == License.State.EXPIRED) {
                if (job.dialStarted) {
                    Db.get(ctx).recordExpiredRetry(job.txnId)
                    finish(ctx, false, "Retry not started: rental expired. Check the earlier attempt before resending.")
                } else {
                    Db.get(ctx).finishCommandDial(prefs.licenseTenant, job.txnId, false)
                    Db.get(ctx).holdExpiredQueue(job.txnId, onlyBeforeDial = lapsed && License.active(prefs))
                    current = null
                    releaseScreenWakeLock()
                    timeoutTask?.let { main.removeCallbacks(it) }
                    timeoutTask = null
                    UssdService.instance?.hideProgress(false, "Not sent: rental expired")
                }
                SyncManager.syncSoon(ctx)
            } else if (!job.dialStarted) {
                Db.get(ctx).finishCommandDial(prefs.licenseTenant, job.txnId, false)
                Db.get(ctx).update(job.txnId, Status.QUEUED)
                current = null
                releaseScreenWakeLock()
                timeoutTask?.let { main.removeCallbacks(it) }
                timeoutTask = null
                UssdService.instance?.hideProgress(false, "Connect to the portal before sending")
            } else {
                finish(ctx, false, "Retry not started: connect to the portal. Check the earlier attempt before resending.")
            }
            return false
        }
        if (job.walletStartedElapsed == null) return true
        val command = checkNotNull(WalletStore(Db.get(ctx)).commandForTxn(job.txnId)) {
            "Wallet command is missing before dial"
        }
        if (command.window.canStart(WalletProtocol.bootCount(ctx), android.os.SystemClock.elapsedRealtime())) return true
        finish(ctx, false, "Wallet command expired before dialling", walletExpiredBeforeDial = true)
        return false
    }

    private fun recordLateWalletResponse(ctx: Context, job: Job, message: String) {
        main.post {
            val store = WalletStore(Db.get(ctx))
            val command = store.commandForTxn(job.txnId) ?: return@post
            val finishedAt = WalletProtocol.serverTimeUpperBound(command.expiresAt, command.window,
                WalletProtocol.bootCount(ctx), android.os.SystemClock.elapsedRealtime()) ?: 0
            if (store.confirmLateSuccess(command, "Late operator response: ${job.mask(message)}", finishedAt)) {
                val warning = if (store.resolution(command.tenant, command.id)?.outcome == "not_sent")
                    "Wallet renewal confirmed after the shop marked it not sent — review immediately."
                else "Wallet renewal confirmed late — waiting for portal."
                Notif.waiting(ctx, warning)
                SyncManager.syncSoon(ctx)
            }
        }
    }

    private fun start(ctx: Context, prefs: Prefs, code: String, operator: String) {
        val job = current ?: return
        wakeScreenForUssd(ctx)
        current?.let { j -> if (j.kind != "balance" && j.kind != "rent") UssdService.instance?.showProgress(j, operator) }
        val timeoutMs = job.walletStartedElapsed?.let {
            minOf(prefs.timeoutSec * 1000L, WalletProtocol.dialRemainingMs(it, android.os.SystemClock.elapsedRealtime()))
        } ?: (prefs.timeoutSec * 1000L)
        fun scheduleTimeout() {
            timeoutTask = Runnable {
                if (current === job) {
                    if (job.walletStartedElapsed != null || job.kind == "rent") {
                        job.cancelled = true
                        UssdService.instance?.dismissUssd()
                    }
                    finish(ctx, false, "Timed out — no USSD response")
                }
            }.also { main.postDelayed(it, timeoutMs.coerceAtLeast(0)) }
        }
        if (job.walletStartedElapsed != null) scheduleTimeout()
        try {
            // "SIM for bundles" applies to bundle sends only — refunds and balance checks always use their company's SIM
            // refunds: the SIM the money came in on (Refund.pick)
            val simIdx = when (current?.kind) { "send" -> prefs.simIndex; "refund" -> refundSlot ?: -1; "rent" -> rentSlot ?: -1; else -> -1 }
            if (!walletJobActive(ctx, job)) return
            if (current?.silent == true) sendSilent(ctx, prefs, code, operator, simIdx)
            else dial(ctx, code, operator, simIdx)
        } catch (e: Exception) {
            finish(ctx, false, "Not dialed: ${e.message}")
            return
        }
        if (job.walletStartedElapsed == null) scheduleTimeout()
    }

    /** Dealer-ka ayaa riixay "Jooji" kaarka processing-ka. */
    fun cancel(ctx: Context) {
        val app = ctx.applicationContext
        main.post {
            val job = current ?: return@post
            job.cancelled = true
            job.log.append("⛔ Cancelled by dealer\n")
            UssdService.instance?.dismissUssd()
            finish(app, false, "⛔ Cancelled by dealer (Cancel)")
        }
    }

    internal fun completeOperatorReply(ctx: Context, job: Job, message: String) {
        val ok = job.isSuccessReply(message)
        if (ok || job.kind != "send" || job.deliveryType == DeliveryType.LEGACY ||
            job.deliverySmsSender.isBlank() || job.walletStartedElapsed != null || UssdErrors.explain(message) != null) {
            finish(ctx, ok, message)
            return
        }
        timeoutTask?.let { main.removeCallbacks(it) }
        timeoutTask = null
        val deadline = android.os.SystemClock.elapsedRealtime() + 30_000L
        fun check() {
            if (current !== job) return
            if (Incoming.confirmedForJob(job)) {
                finish(ctx, true, "Confirmed by the operator's SMS")
            } else if (android.os.SystemClock.elapsedRealtime() >= deadline) {
                finish(ctx, false, message)
            } else main.postDelayed({ check() }, 1_000)
        }
        check()
    }

    /** UssdService ayaa wacda marka popup-kii ugu dambeeyay la akhriyo. */
    fun finish(ctx: Context, success: Boolean, message: String, walletExpiredBeforeDial: Boolean = false) {
        val app = ctx.applicationContext
        main.post {
            val job0 = current ?: return@post
            val job = job0
            current = null
            releaseScreenWakeLock()
            timeoutTask?.let { main.removeCallbacks(it) }
            timeoutTask = null

            val walletTimedOut = job.walletStartedElapsed?.let {
                WalletProtocol.dialRemainingMs(it, android.os.SystemClock.elapsedRealtime()) == 0L
            } == true
            val message = if (walletTimedOut) "Timed out — wallet renewal not confirmed" else message
            var success = success && !walletTimedOut
            val responseError = UssdErrors.explain(message)
            if (responseError != null) success = false
            val walletCommand = WalletStore(Db.get(app)).commandForTxn(job.txnId)
            if (!success && job.kind == "send" && responseError == null && walletCommand == null) {
                val ph = Db.get(app).txn(job.txnId)?.phone.orEmpty()
                if (job.deliveryType == DeliveryType.LEGACY && ph.isNotBlank() && Incoming.confirmedRecently(ph) ||
                    job.deliveryType != DeliveryType.LEGACY && Incoming.confirmedForJob(job)) success = true
            }
            if (job.deliveryType != DeliveryType.LEGACY) Incoming.clearJobConfirmation(job)
            if (!success && job.kind == "refund" && message.isNotBlank() && UssdErrors.explain(message) == null &&
                !message.hasAny("Waqtigii", "Timed out") && !message.hasAny("Lama garaacin", "Not dialed") && !message.hasAny("USSD qarsoon wuu fashilmay", "Silent USSD failed") && !message.hasAny("Dealer ayaa joojiyay", "Cancelled by dealer")) {
                // the wallet's last reply is not an error → the money went back ("$1 ayaad u dirtay 61…", "sent", "transferred")
                if (Regex("(?i)(u dirtay|u wareejisay|ayaad dirtay|transferred|sent|success|guul|waad ku guul|received by|lacagta waa)").containsMatchIn(message) ||
                    job.log.contains("▸") || job.silent) success = true
            }
            if (job.kind == "rent") {
                val why0 = UssdErrors.explain(message)
                val ok = success && why0 == null
                UssdService.instance?.hideProgress(ok, if (ok) null else (why0?.text ?: "Not confirmed"))
                if (why0?.kind == "pin") Prefs(app).pinBlocked = true
                val cb = rentDone; rentDone = null
                cb?.invoke(ok)
                main.postDelayed({ kickInternal(app) }, 4000)
                return@post
            }
            val why = if (success) null else UssdErrors.explain(message)
            UssdService.instance?.hideProgress(success, if (success) null else (why?.text ?: "Unconfirmed — Waiting list"))
            if (why?.kind == "pin") { Prefs(app).pinBlocked = true; Notif.waiting(app, why.text) }
            if (why?.kind == "balance" && job.kind == "send") Balance.markEmpty(app, job.operator, job.mask(message))
            if (job.kind == "balance") {
                Balance.record(app, job.operator, job.mask(message))
                SyncManager.syncSoon(app)
                main.postDelayed({ kickInternal(app) }, 4000)
                return@post
            }

            val db = Db.get(app)
            val msg = job.mask(message)
            val steps = if (job.log.isNotEmpty()) "\n\n— USSD steps —\n${job.log}" else ""
            if (job.kind == "refund") {
                if (success) { db.update(job.txnId, Status.REFUNDED, "Money refunded ✓\n$msg$steps"); Notif.cancelPayment(app, job.txnId) }
                else {
                    // Dib si automatic ah looma celinayo (laba jeer ha noqon) — dealer-ka ayaa EVC-ga ka hubinaya
                    db.update(job.txnId, Status.WAITING, (why?.let { "${it.text}\n" } ?: "Refund not confirmed — check EVC before refunding again:\n") + "$msg$steps")
                    Notif.waiting(app, why?.text ?: "Refund not confirmed: $msg")
                }
                SyncManager.syncSoon(app)
                main.postDelayed({ kickInternal(app) }, 4000)
                return@post
            }
            if (walletCommand != null) {
                val definitelyNotSent = why?.kind == "balance" && why.notSent
                val result = if (walletExpiredBeforeDial) WalletProtocol.Result.EXPIRED
                    else WalletProtocol.resultAfterSend(success, definitelyNotSent)
                WalletStore(db).finish(walletCommand, result, msg + steps,
                    WalletProtocol.serverTimeUpperBound(walletCommand.expiresAt, walletCommand.window,
                        WalletProtocol.bootCount(app), android.os.SystemClock.elapsedRealtime()) ?: 0)
                if (result == WalletProtocol.Result.DONE &&
                    WalletStore(db).resolution(walletCommand.tenant, walletCommand.id)?.outcome == "not_sent")
                    Notif.waiting(app, "Wallet renewal was sent after the shop marked it not sent — review immediately.")
                if (success) {
                    Sounds.success(app)
                    val cost = walletCommand.bundleId.let { db.bundle(it) }?.cost ?: 0.0
                    Balance.afterSend(app, job.operator, message, cost)
                } else {
                    Notif.waiting(app, if (result == WalletProtocol.Result.UNKNOWN)
                        "Wallet renewal is unconfirmed — check before retrying." else "Wallet renewal was not sent: $msg")
                    Sounds.fail(app)
                }
            } else if (success) {
                db.update(job.txnId, Status.DONE, msg + steps)
                Sounds.success(app)
                val cost = try { db.txn(job.txnId)?.bundleId?.let { db.bundle(it) }?.cost ?: 0.0 } catch (_: Exception) { 0.0 }
                Balance.afterSend(app, job.operator, message, cost)
            } else if (job.deliveryType == DeliveryType.LEGACY &&
                (why == null || why.kind in setOf("service", "timeout", "thirdparty", "mmi", "nonetwork")) && Balance.inCall(app) &&
                License.active(Prefs(app)) && Prefs(app).licenseGeneration == job.licenseGeneration &&
                db.txn(job.txnId)?.note?.contains("↻ Retried") != true) {
                // a phone call interrupted the USSD → try once more after the call (the duplicate guard still applies)
                db.update(job.txnId, Status.QUEUED, "↻ Retried automatically: a phone call interrupted the USSD\n\n— earlier —\n$msg$steps")
                SyncManager.syncSoon(app)
                main.postDelayed({ kickInternal(app) }, 20_000)
                return@post
            } else {
                // Si aan labo jeer loo dirin, automatic dib ugama dirno — dealer-ka ayaa hubinaya
                db.update(job.txnId, Status.WAITING, (why?.let { "${it.text}\n\nReply: " } ?: "Failed or unconfirmed — read the reply:\n") + "$msg$steps")
                Notif.waiting(app, why?.text ?: "Send not confirmed: $msg")
                Sounds.fail(app)
            }
            SyncManager.syncSoon(app)
            // Popup-ka ha xirmo ka hor USSD-ga xiga
            main.postDelayed({ kickInternal(app) }, 4000)
        }
    }

    @SuppressLint("MissingPermission", "NewApi")
    private fun sendSilent(ctx: Context, prefs: Prefs, code: String, operator: String, simIdx: Int) {
        var tm = ctx.getSystemService(TelephonyManager::class.java)
        val sim = if (simIdx >= 0) SimHelper.sims(ctx).firstOrNull { it.slot == simIdx }
            ?: throw IllegalStateException("SIM ${simIdx + 1} is not on this phone")
        else if (operator.isNotBlank()) SimHelper.simFor(ctx, operator) ?: throw IllegalStateException(
            "SIM-ka $operator not found in this phone. Available SIMs: " +
                SimHelper.sims(ctx).joinToString { "SIM ${it.slot + 1}: ${it.carrier.ifBlank { it.display }}" }.ifBlank { "—" })
        else null
        if (sim != null) tm = tm.createForSubscriptionId(sim.subId)
        val job = current ?: return
        job.log.append("🔇 USSD qarsoon · ").append(if (sim != null) "SIM ${sim.slot + 1} (${sim.carrier.ifBlank { sim.display }})" else "SIM: default").append('\n')

        synchronized(SessionGuard) {
        if (!walletMayDial(ctx, job)) return
        if (!job.dialStarted && job.kind == "send") Db.get(ctx).markCommandsStarted(prefs.licenseTenant, job.txnId)
        if (!walletMayDial(ctx, job)) return
        job.dialStarted = true
        tm.sendUssdRequest(code, object : TelephonyManager.UssdResponseCallback() {
            override fun onReceiveUssdResponse(t: TelephonyManager, request: String, response: CharSequence) {
                val msg = response.toString().trim()
                if (current !== job || !walletJobActive(ctx, job)) {
                    if (job.walletStartedElapsed != null && job.isSuccessReply(msg))
                        recordLateWalletResponse(ctx, job, msg)
                    return
                }
                job.step(msg, null)
                completeOperatorReply(ctx, job, msg)
            }

            override fun onReceiveUssdResponseFailed(t: TelephonyManager, request: String, failureCode: Int) {
                if (current !== job) return
                if (!walletJobActive(ctx, job)) return
                val why = if (failureCode == TelephonyManager.USSD_ERROR_SERVICE_UNAVAIL) "adeegga USSD lama heli karo" else "the operator did not reply / the code opened a menu"
                job.log.append("⚠ Silent USSD failed ($failureCode: $why)\n")
                if (job.walletStartedElapsed != null) {
                    finish(ctx, false, "Silent USSD failed ($why); wallet renewal not confirmed.")
                    return
                }
                if (job.kind == "send" && job.deliveryType != DeliveryType.LEGACY) {
                    finish(ctx, false, "Silent USSD failed ($why); check the operator before resending.")
                    return
                }
                // auto: popup ku celi — xirmo diris kaliya marka aan la hubin inaan wax la dirin (service unavailable)
                val safe = job.kind == "balance" || failureCode == TelephonyManager.USSD_ERROR_SERVICE_UNAVAIL
                if (Prefs(ctx).ussdMode == "auto" && serviceAlive && safe) {
                    job.silent = false
                    job.log.append("↪ Retrying with popup (Accessibility)\n")
                    try { dial(ctx, code, operator, simIdx) }
                    catch (e: Exception) { finish(ctx, false, "Not dialed: ${e.message}") }
                } else if (job.kind == "send" && Prefs(ctx).ussdMode == "auto" && serviceAlive) {
                    // -1: the operator may still have sent the bundle (busy network at night, lost reply).
                    // Wait up to 60 s for its confirmation SMS → Sent. No SMS → try once more with the popup (handles menus).
                    job.log.append("⏳ Waiting 60 s for the operator's SMS before trying the popup\n")
                    timeoutTask?.let { main.removeCallbacks(it) }
                    val ph = try { Db.get(ctx).txn(job.txnId)?.phone.orEmpty() } catch (_: Exception) { "" }
                    val t0 = System.currentTimeMillis()
                    fun check() {
                        if (current !== job) return
                        if (job.deliveryType == DeliveryType.LEGACY && ph.isNotBlank() && Incoming.confirmedRecently(ph, 90_000L) ||
                            job.deliveryType != DeliveryType.LEGACY && Incoming.confirmedForJob(job, 90_000L)) {
                            job.log.append("✅ Operator SMS confirmed it\n"); finish(ctx, true, "Confirmed by the operator's SMS"); return
                        }
                        if (System.currentTimeMillis() - t0 < 60_000L) { main.postDelayed({ check() }, 5_000L); return }
                        if (Balance.inCall(ctx)) { main.postDelayed({ check() }, 5_000L); return }
                        job.silent = false
                        job.log.append("↪ No SMS — trying the popup (Accessibility)\n")
                        try { dial(ctx, code, operator, simIdx) }
                        catch (e: Exception) { finish(ctx, false, "Not dialed: ${e.message}"); return }
                        timeoutTask = Runnable { finish(ctx, false, "Timed out — no USSD response") }
                            .also { main.postDelayed(it, Prefs(ctx).timeoutSec * 1000L) }
                    }
                    main.postDelayed({ check() }, 5_000L)
                } else {
                    finish(ctx, false, "Silent USSD failed ($why). If the bundle needs a step-by-step menu, choose Settings → USSD mode → Popup.")
                }
            }
        }, main)
        if (job.kind == "send") Db.get(ctx).finishCommandDial(prefs.licenseTenant, job.txnId, true)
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
        val job = current ?: return
        synchronized(SessionGuard) {
            if (!walletMayDial(ctx, job)) return
            if (!job.dialStarted && job.kind == "send") Db.get(ctx).markCommandsStarted(Prefs(ctx).licenseTenant, job.txnId)
            if (!walletMayDial(ctx, job)) return
            job.dialStarted = true
            tm.placeCall(Uri.fromParts("tel", code, null), extras)
            if (job.kind == "send") Db.get(ctx).finishCommandDial(Prefs(ctx).licenseTenant, job.txnId, true)
        }
    }
}

/** USSD-ga "." ma garto — Amtel/MyCash: 0.10 → 0*10, 1.5 → 1*50, 2 → 2 */
fun ussdAmount(a: Double): String = fmt(a).replace('.', '*')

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

    private fun key(s: String) = s.lowercase().filter { it in 'a'..'z' }
    private fun same(a: String, b: String) = key(a).isNotEmpty() && key(b).isNotEmpty() && (key(a).contains(key(b)) || key(b).contains(key(a)))
    /** Wallet words in the payment SMS → operator name (EVC = Hormuud, eDahab = Somtel/Dahabshiil, Jeeb = Somnet…). */
    private val WALLET = listOf("evc" to listOf("hormuud", "evc"), "zaad" to listOf("telesom", "zaad"), "edahab" to listOf("somtel", "dahab", "edahab"),
        "jeeb" to listOf("somnet", "jeeb"), "sahal" to listOf("golis", "sahal"), "mycash" to listOf("amtel", "mycash"), "premier" to listOf("premier"))

    /**
     * The money goes back from the wallet (SIM) it first came in on — EVC, eDahab, Somnet Jeeb…
     * 1) the SIM the payment SMS arrived on, 2) the wallet named in the SMS, 3) the payer's number prefix.
     * Returns the refund method and the SIM slot to dial from (null = the method's own SIM).
     */
    fun pick(ctx: Context, p: Prefs, t: Txn): Pair<Check, Int?>? {
        val all = checks(p); if (all.isEmpty()) return null
        val slot = Regex("Received on SIM (\\d+)").find(t.note)?.groupValues?.get(1)?.toIntOrNull()?.minus(1)
        val simName = Regex("Received on SIM \\d+ \\(([^)]+)\\)").find(t.note)?.groupValues?.get(1).orEmpty()
        val carrier = slot?.let { sl -> SimHelper.sims(ctx).firstOrNull { it.slot == sl }?.carrier }.orEmpty().ifBlank { simName }
        if (carrier.isNotBlank()) all.firstOrNull { same(it.operator, carrier) }?.let { return it to slot }
        val sms = t.sms.lowercase()
        WALLET.firstOrNull { (w, _) -> sms.contains(w) }?.let { (_, names) ->
            all.firstOrNull { c -> names.any { n -> key(c.operator).contains(n) } }?.let { return it to slot } }
        val payer = t.payer.ifBlank { t.phone }
        return checkFor(p, Operators.of(p, payer))?.let { it to null }
    }
    /** "EVC (SIM 2 · Hormuud)" — where the money came in, for messages. */
    fun origin(ctx: Context, t: Txn): String {
        val simName = Regex("Received on (SIM \\d+ \\([^)]+\\))").find(t.note)?.groupValues?.get(1)
        val w = WALLET.firstOrNull { (w, _) -> t.sms.lowercase().contains(w) }?.first?.let { if (it == "evc") "EVC" else it.replaceFirstChar { c -> c.uppercase() } }
        return listOfNotNull(w, simName).joinToString(" · ").ifBlank { "this wallet" }
    }
}
