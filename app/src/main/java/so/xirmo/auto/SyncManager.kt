package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

internal object SessionGuard

internal fun distinctCustomerRows(rows: Sequence<Customer>): List<Customer> {
    val byPayer = linkedMapOf<String, Customer>()
    rows.forEach { customer ->
        val existing = byPayer[customer.payPhone]
        require(existing == null || existing == customer) { "Conflicting customer records for the same payment phone" }
        if (existing == null) byPayer[customer.payPhone] = customer
    }
    return byPayer.values.toList()
}

/**
 * Isku-xirka portal-ka: 30-kii ilbiriqsi mar —
 *  ↑ wuxuu diraa dhaqdhaqaaqa isbeddelay + xaaladda taleefanka
 *  ↓ wuxuu helaa xirmooyinka + amarrada dealer-ka portal-ka ka soo diray
 */
object SyncManager {
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var started = false
    @Volatile private var soonPosted = false
    private var lastHealthCheck = 0L
    val isSyncing: Boolean get() = running

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (started) { syncNow(app); return }
        started = true
        RenewalReminder.schedule(app)
        loop(app)
    }

    private fun loop(app: Context) {
        XirmoApp.ensureZone()
        syncNow(app)
        QueueManager.kick(app) // hubinta haraaga iyo safka
        try { XirmoWidget.update(app); Nightly.schedule(app) } catch (_: Throwable) {}
        try { AutoUpdate.tick(app) } catch (_: Throwable) {}
        try { RentPay.remind(app) } catch (e: Exception) { Crash.log(app, "rent reminder", e) }
        if (System.currentTimeMillis() - lastHealthCheck >= 60_000L) {
            lastHealthCheck = System.currentTimeMillis()
            try {
                val prefs = Prefs(app)
                if (WalletProtocol.ENABLED) WalletStore(Db.get(app)).purgeEvidence()
                val problems = Health.alertProblems(app)
                if (problems.keys != prefs.healthAlertKeys && Notif.health(app, problems))
                    prefs.healthAlertKeys = problems.keys
            } catch (e: Exception) { Crash.log(app, "phone health", e) }
        }
        try { val h = Prefs(app).waitClearHours; if (h > 0) Db.get(app).clearOldWaiting(h).let { ids -> if (ids.isNotEmpty()) { ids.forEach { Notif.cancelPayment(app, it) }; syncSoon(app) } } } catch (_: Throwable) {}
        // Payments waiting (last 6 h) → sync every 10 s, so a customer saved in the portal is picked up quickly
        val fast = try { Db.get(app).countSince(Status.WAITING, System.currentTimeMillis() - 6 * 3600_000L) > 0 } catch (_: Exception) { false }
        main.postDelayed({ loop(app) }, (if (fast) 10 else Config.SYNC_SECONDS) * 1000L)
    }

    /** Isbeddel dhacay — 2 ilbiriqsi kadib sync samee. */
    fun syncSoon(ctx: Context) {
        val app = ctx.applicationContext
        if (soonPosted) return
        soonPosted = true
        main.postDelayed({ soonPosted = false; syncNow(app) }, 2000)
    }

    fun syncNow(ctx: Context) {
        val app = ctx.applicationContext
        if (running) return
        val prefs = Prefs(app)
        if (!prefs.phoneActive || prefs.serverUrl.isBlank()) return
        running = true
        exec.execute {
            try {
                doSync(app)
            } catch (e: Exception) {
                prefs.lastSyncError = e.message ?: "Can't reach internet or portal"
                if (e !is java.io.IOException && e !is org.json.JSONException) Crash.log(app, "sync", e)
            } finally {
                running = false
            }
        }
    }

    private fun doSync(app: Context) {
        val prefs = Prefs(app)
        val db = Db.get(app)

        val txns = db.unsyncedTxns()
        val sentErrs = prefs.pendingErrors
        val sentRent = prefs.pendingRent
        val sentOps = prefs.pendingCustomerOps
        val sentBOps = prefs.pendingBundleOps
        val (sentToken, sentDeviceKey, walletTenant) = synchronized(SessionGuard) {
            Triple(prefs.token, prefs.deviceKey, if (WalletProtocol.ENABLED) prefs.walletTenantId else "")
        }
        val sentTenant = prefs.licenseTenant
        val sentDevice = prefs.deviceId
        val sentServerUrl = prefs.serverUrl
        val sentRentAttempt = RentAttempts.acceptedSnapshot(app, sentTenant)
        val notSent = if (sentTenant.isNotBlank()) db.pendingNotSent(sentTenant) else emptyList()
        val expiryAudit = if (sentTenant.isNotBlank()) db.pendingExpiryAudit(sentTenant) else emptyList()
        val sentAcks = prefs.pendingAcks.split(",").filter { it.isNotBlank() && it !in notSent }.take(500)
        val deposits = if (walletTenant.isNotBlank()) WalletStore(db).pendingDeposits(walletTenant) else emptyList()
        val refusedDeposits = if (walletTenant.isNotBlank()) WalletStore(db).changedRefusedDeposits(walletTenant) else emptyList()
        val walletResults = if (walletTenant.isNotBlank()) WalletStore(db).pendingResults(walletTenant) else emptyList()
        val walletTxns = if (walletTenant.isNotBlank()) WalletStore(db).pendingTransactions(walletTenant) else emptyList()
        val req = JSONObject()
            .put("action", "sync")
            .put("token", sentToken)
            .put("deviceKey", sentDeviceKey)
            .put("device", sentDevice)
            .put("txns", JSONArray().apply {
                txns.forEach {
                    put(JSONObject()
                        .put("id", it.id).put("txid", it.txid).put("phone", it.phone).put("amount", it.amount)
                        .put("bundleId", it.bundleId ?: JSONObject.NULL).put("status", it.status)
                        .put("note", it.note).put("sms", it.sms).put("created", it.created).put("updated", it.updated)
                        .put("payer", it.payer).put("attempts", it.attempts))
                }
                deposits.forEach { deposit ->
                    val t = deposit.txn
                    put(JSONObject().put("id", t.id).put("tenantId", deposit.tenant)
                        .put("kind", "deposit").put("status", Status.DEPOSIT).put("txid", deposit.operatorTxid)
                        .put("payer", t.payer).put("amount", t.amount).put("customerId", deposit.customerId)
                        .put("sms", t.sms).put("created", t.created).put("updated", t.updated))
                }
                refusedDeposits.forEach { deposit ->
                    val t = deposit.txn
                    put(JSONObject().put("id", t.id).put("tenantId", deposit.tenant).put("txid", deposit.operatorTxid)
                        .put("phone", t.phone).put("amount", t.amount).put("bundleId", t.bundleId ?: JSONObject.NULL)
                        .put("status", t.status).put("note", t.note).put("sms", t.sms)
                        .put("created", t.created).put("updated", t.updated).put("payer", t.payer).put("attempts", t.attempts))
                }
                walletTxns.forEach { t ->
                    put(JSONObject().put("id", t.id).put("tenantId", walletTenant).put("txid", t.txid)
                        .put("phone", t.phone).put("amount", t.amount).put("bundleId", t.bundleId ?: JSONObject.NULL)
                        .put("status", t.status).put("note", t.note).put("sms", t.sms)
                        .put("created", t.created).put("updated", t.updated).put("payer", t.payer).put("attempts", t.attempts))
                }
            })
            .put("acks", JSONArray(sentAcks))
            .put("notSent", JSONArray().apply {
                notSent.forEach { put(JSONObject().put("id", it).put("reason", "expired")) }
            })
            .put("status", JSONObject()
                .put("settings", SettingsBackup.export(prefs))
                .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                .put("a11y", QueueManager.serviceAlive)
                .put("queued", db.count(Status.QUEUED) + db.count(Status.SENDING))
                .put("waiting", db.count(Status.WAITING))
                .put("version", Config.APP_VERSION)
                .put("role", prefs.deviceRole)
                .put("battery", batteryLevel(app)).put("charging", batteryCharging(app)).put("health", Health.report(app))
                .put("balances", Balance.json(prefs))
                .put("sims", JSONArray(SimHelper.sims(app).map { "SIM ${it.slot + 1}: ${it.carrier}" })))
            .put("audit", Audit.pending(prefs).apply {
                expiryAudit.forEach { put(JSONObject().put("time", it.created).put("action", "not sent").put("details", it.details)) }
            })
            .put("customers", JSONArray().apply {
                prefs.pendingCustomers.split(";").filter { it.contains(":") }.forEach {
                    val (pay, data) = it.split(":")
                    put(JSONObject().put("payPhone", pay).put("dataPhone", data).put("name", "SMS REG"))
                }
                val ops = try { JSONArray(sentOps) } catch (e: Exception) { JSONArray() }
                for (i in 0 until ops.length()) put(ops.getJSONObject(i))
            })
        if (notSent.isNotEmpty()) req.put("notSentTenant", sentTenant)
        val rentAttemptBatch = RentAttempts.prepare(app, sentTenant, sentDevice, License.trustedNow(prefs), req)
        if (WalletProtocol.ENABLED) {
            req.put("features", JSONArray().put("wallet-v1"))
            req.put("cmdResults", JSONArray().apply {
                walletResults.forEach { result ->
                    put(JSONObject().put("id", result.id).put("tenantId", result.tenant)
                        .put("renewalId", result.renewalId).put("status", result.state)
                        .put("localId", result.txnId ?: JSONObject.NULL).put("finishedAt", result.finishedAt)
                        .put("note", result.note))
                }
            })
        }
        try { JSONArray(sentBOps) } catch (e: Exception) { null }?.takeIf { it.length() > 0 }?.let { req.put("bundleOps", it) }
        try { JSONArray(sentErrs) } catch (e: Exception) { null }?.takeIf { it.length() > 0 }?.let { req.put("errors", it) }
        try { JSONArray(sentRent) } catch (e: Exception) { null }?.takeIf { it.length() > 0 }?.let { req.put("rentPayments", it) }
        if (!prefs.bundlesUploaded) {
            req.put("bundles", JSONArray().apply {
                db.bundles().forEach {
                    put(JSONObject().put("id", it.id).put("name", it.name).put("price", it.price)
                        .put("ussd", it.ussd).put("replies", it.replies).put("active", it.active))
                }
            })
        }

        val startedElapsed = android.os.SystemClock.elapsedRealtime()
        val res = Api.post(sentServerUrl, req)
        val receivedElapsed = android.os.SystemClock.elapsedRealtime()
        synchronized(SessionGuard) {
            if (prefs.token != sentToken || prefs.deviceKey != sentDeviceKey ||
                prefs.licenseTenant != sentTenant || prefs.deviceId != sentDevice || prefs.serverUrl != sentServerUrl) return
            if (res.optBoolean("ok") || res.optString("error") == "license") {
                val responseTenant = res.getString("tenantId")
                require(responseTenant.isNotBlank() || prefs.userRole == "superadmin") {
                    "The portal did not identify this company."
                }
                if (sentTenant.isNotBlank() && responseTenant != sentTenant) {
                    prefs.licenseClock = ""
                    error("Portal company changed; expired reports were retained.")
                }
                if (sentTenant.isBlank()) prefs.licenseTenant = responseTenant
                RentAttempts.apply(app, rentAttemptBatch, res)
                fun resultIds(field: String): List<String> = res.optJSONArray(field)?.let { arr ->
                    (0 until arr.length()).map { arr.getString(it) }
                } ?: emptyList()
                val accepted = resultIds("notSentAcked") + resultIds("notSentUnknown")
                val other = resultIds("notSentOther")
                require((accepted + other).all { it in notSent } &&
                    (accepted + other).distinct().size == accepted.size + other.size) {
                    "Invalid not-sent acknowledgment"
                }
                val rejected = if (res.isNull("notSentRejected")) "" else res.optString("notSentRejected")
                require(rejected.isEmpty() || rejected in setOf("tenant_missing", "tenant_mismatch")) {
                    "Invalid not-sent rejection"
                }
                if (rejected.isNotEmpty()) {
                    require(accepted.isEmpty() && other.isEmpty()) { "Conflicting not-sent response" }
                    db.quarantineNotSent(sentTenant, notSent)
                    Notif.waiting(app, "Expired command reports need company verification. Contact support.")
                    android.util.Log.e("License", "Not-sent batch rejected: $rejected")
                } else {
                    db.acknowledgeNotSent(sentTenant, accepted)
                    db.quarantineNotSent(sentTenant, other)
                    if (other.isNotEmpty()) {
                        other.forEach { android.util.Log.w("License", "Not-sent command belongs to another device: $it") }
                        Notif.waiting(app, "Expired command reports belong to another device. Contact support.")
                    }
                    prefs.pendingAcks = prefs.pendingAcks.split(",")
                        .filter { it.isNotBlank() && it !in accepted && it !in other }.joinToString(",")
                }
            }
            if (res.has("ok")) prefs.lastContact = System.currentTimeMillis()
            val sentCount = try { JSONArray(sentOps).length() } catch (e: Exception) { 0 }
            val sentBCount = try { JSONArray(sentBOps).length() } catch (e: Exception) { 0 }
            if (!res.optBoolean("ok")) {
                if (res.optString("error") == "license") {
                    // Kiradu way dhacday → app-ku wuu xirmayaa (sync-ku wuu sii socdaa si loo ogaado cusboonaysiinta)
                    License.save(app, prefs, res.optJSONObject("license"), res.optLong("serverTime"), false,
                        startedElapsed, receivedElapsed, res.optString("message"))
                    Announce.save(app, res.optJSONArray("announcements"))
                    if (res.has("rentPay")) {
                        prefs.rentPayJson = res.optJSONObject("rentPay")?.toString() ?: ""
                        RentAttempts.clearAccepted(app, sentTenant, sentRentAttempt, res.optJSONObject("rentPay"))
                    }
                    prefs.lastSyncOk = System.currentTimeMillis()
                    prefs.lastSyncError = ""
                    return
                }
                if (res.optString("error") == "removed") {
                    prefs.removePhone(res.optString("message", "This phone was removed in the portal."))
                    prefs.lastSyncError = prefs.removedMsg
                    Notif.loginNeeded(app)
                    return
                }
                if (res.optString("error") == "auth") {
                    val reset = synchronized(SessionGuard) {
                        if (prefs.token != sentToken || prefs.deviceKey != sentDeviceKey) false
                        else {
                            prefs.phoneSessionInvalid = true
                            if (WalletProtocol.ENABLED) prefs.walletTenantId = ""
                            prefs.logout(); prefs.deviceKey = ""
                            true
                        }
                    }
                    if (reset) {
                        prefs.lastSyncError = res.optString("message", "Phone session expired — log in again")
                        Notif.loginNeeded(app, phoneStopped = true)
                        main.post { (app as XirmoApp).showLoginIfNeeded() }
                    }
                    return
                }
                prefs.lastSyncError = res.optString("message", "Portal-ku wuu diiday")
                return
            }

            if (WalletProtocol.ENABLED) {
                refusedDeposits.forEach { WalletStore(db).markRefusedPushed(it) }
                val sentDeposits = deposits.associateBy { it.txn.id }
                res.optJSONArray("depositAcks")?.let { acks ->
                    for (i in 0 until acks.length()) {
                        val ack = acks.getJSONObject(i)
                        val deposit = sentDeposits[ack.getLong("localId")]
                            ?: throw IllegalArgumentException("Unexpected wallet deposit acknowledgement")
                        require(ack.optString("tenantId") == deposit.tenant && ack.optString("txid") == deposit.operatorTxid) {
                            "Wallet deposit acknowledgement does not match"
                        }
                        require(ack.opt("credited") is Boolean) { "Invalid wallet deposit acknowledgement" }
                        val credited = ack.getBoolean("credited")
                        val reason = ack.optString("reason")
                        if (WalletStore(db).acknowledgeDeposit(deposit, credited, reason, ack.optBoolean("retryLater"))) {
                            if (!credited) Notif.waiting(app, "Wallet deposit refused: $reason. Review the payment.")
                        }
                    }
                }
                val sentResults = walletResults.associateBy { it.id }
                res.optJSONArray("cmdResultAcks")?.let { acks ->
                    for (i in 0 until acks.length()) {
                        val id = acks.getString(i)
                        val result = sentResults[id] ?: throw IllegalArgumentException("Unexpected wallet result acknowledgement")
                        WalletStore(db).acknowledgeResult(result)
                    }
                }
            }

            // ✓ Guul
            License.save(app, prefs, res.optJSONObject("license"), res.optLong("serverTime"), true,
                startedElapsed, receivedElapsed)
            if (res.has("rentPay")) {
                prefs.rentPayJson = res.optJSONObject("rentPay")?.toString() ?: ""
                RentAttempts.clearAccepted(app, sentTenant, sentRentAttempt, res.optJSONObject("rentPay"))
            }
            prefs.removedMsg = ""
            res.optJSONObject("policy")?.let { prefs.lockMinutes = it.optInt("lockMinutes", prefs.lockMinutes) }
            if (res.has("session") && !res.optBoolean("session") && prefs.loggedIn) {
                val expired = synchronized(SessionGuard) {
                    if (prefs.token != sentToken || prefs.deviceKey != sentDeviceKey) false
                    else {
                        prefs.phoneSessionInvalid = true
                        if (WalletProtocol.ENABLED) prefs.walletTenantId = ""
                        prefs.logout(); prefs.deviceKey = ""
                        true
                    }
                }
                if (expired) {
                    Notif.loginNeeded(app, phoneStopped = true)
                    main.post { (app as XirmoApp).showLoginIfNeeded() }
                    return
                }
            }
            db.acknowledgeTxns(txns)
            if (txns.isNotEmpty()) prefs.lastPushAt = maxOf(prefs.lastPushAt, txns.maxOf { it.updated })
            db.acknowledgeExpiryAudit(sentTenant, expiryAudit.map { it.id })
            prefs.bundlesUploaded = true
            prefs.pendingAcks = prefs.pendingAcks.split(",").filter { it.isNotBlank() && it !in sentAcks }.joinToString(",")
            prefs.pendingCustomers = ""
            // Khaladaadka iyo lacagaha kirada ee la diray ka saar (kuwa cusub ha sugaan)
            fun dropSent(now: String, sent: String): String {
                val n = try { JSONArray(sent).length() } catch (e: Exception) { 0 }
                val a = try { JSONArray(now) } catch (e: Exception) { JSONArray() }
                return JSONArray().apply { for (i in n until a.length()) put(a.get(i)) }.toString()
            }
            prefs.pendingErrors = dropSent(prefs.pendingErrors, sentErrs)
            prefs.pendingRent = dropSent(prefs.pendingRent, sentRent)
            res.optJSONArray("rentResults")?.let { rr ->
                val log = try { JSONArray(prefs.rentLog) } catch (e: Exception) { JSONArray() }
                for (i in 0 until rr.length()) {
                    val r = rr.getJSONObject(i)
                    log.put(r.put("time", System.currentTimeMillis()))
                    Notif.waiting(app, if (r.optBoolean("ok")) "✅ Kiro: ${r.optString("tenant")} → ${r.optInt("months")} bilood"
                        else "⚠️ Kiro: ${r.optString("message")}")
                }
                val keep = JSONArray(); for (i in maxOf(0, log.length() - 50) until log.length()) keep.put(log.get(i))
                prefs.rentLog = keep.toString()
            }
            // Isbeddelada macaamiisha ee la diray ka saar; kuwa cusub (inta sync-gu socday) ha sugaan
            val opsNow = try { JSONArray(prefs.pendingCustomerOps) } catch (e: Exception) { JSONArray() }
            val remaining = JSONArray().apply { for (i in sentCount until opsNow.length()) put(opsNow.get(i)) }
            prefs.pendingCustomerOps = remaining.toString()
            val bNow = try { JSONArray(prefs.pendingBundleOps) } catch (e: Exception) { JSONArray() }
            val bRemaining = JSONArray().apply { for (i in sentBCount until bNow.length()) put(bNow.get(i)) }
            prefs.pendingBundleOps = bRemaining.toString()
            if (sentBCount > 0) {
                val errs = res.optJSONArray("bundleErrors")
                prefs.bundleErrors = if (errs == null) "" else (0 until errs.length()).joinToString("\n") { errs.getString(it) }
                if (prefs.bundleErrors.isNotBlank()) Notif.waiting(app, "Bundle not saved: ${prefs.bundleErrors}")
            }
            prefs.pendingAudit = "[]"
            Announce.save(app, res.optJSONArray("announcements"))
            res.optJSONObject("settings")?.let { st ->
                prefs.balanceChecks = (st.optJSONArray("balanceChecks") ?: JSONArray()).toString()
                prefs.dailyMaxCount = st.optInt("dailyMaxCount", 0)
                prefs.dailyMaxAmount = st.optDouble("dailyMaxAmount", 0.0)
                prefs.blacklist = st.optString("blacklist", "")
                prefs.refundChecks = (st.optJSONArray("refundChecks") ?: JSONArray()).toString()
            }
            res.optJSONObject("update")?.let { u ->
                prefs.updateVersion = u.optString("version", ""); prefs.updateUrl = u.optString("url", "")
            }
            if (res.has("brandColor")) res.optString("brandColor").let { bc -> if (bc != prefs.brandColor) { prefs.brandColor = bc; main.post { try { C.init(app) } catch (_: Throwable) {} } } }
            res.optJSONArray("operators")?.let { arr ->
                val s = (0 until arr.length()).joinToString(";") { i ->
                    val o = arr.getJSONObject(i)
                    val px = o.optJSONArray("prefixes")
                    val sim = o.optJSONArray("sim")
                    o.optString("name") + ":" + (0 until (px?.length() ?: 0)).joinToString(",") { px!!.getString(it) } +
                        (if (sim != null && sim.length() > 0) ":" + (0 until sim.length()).joinToString("|") { sim.getString(it) } else "")
                }
                if (s.isNotBlank()) prefs.operators = s
                OpLogo.update(app, prefs, arr)
            }
            res.optJSONArray("devices")?.let { prefs.devicesJson = it.toString() }
            res.optJSONObject("user")?.let {
                prefs.userName = it.optString("name"); prefs.userRole = it.optString("role")
            }

            // ↓ Xirmooyinka portal-ka
            res.optJSONObject("bundleMap")?.let { m ->
                val map = m.keys().asSequence().associate { it.toLong() to m.getLong(it) }
                if (map.isNotEmpty()) db.remapBundles(map)
            }
            if (bRemaining.length() == 0) res.optJSONArray("bundles")?.let { arr ->
                val list = (0 until arr.length()).map { i ->
                    val b = arr.getJSONObject(i)
                    Xirmo(b.getLong("id"), b.getString("name"), b.getDouble("price"),
                        b.optString("ussd"), b.optString("replies"), b.optBoolean("active", true), b.optString("operator"),
                        b.optDouble("cost", 0.0))
                }
                db.replaceBundles(list)
            }
            res.optJSONObject("bundleMeta")?.let { prefs.bundleMeta = it.toString(); try { BundleInfo.notifyPriceChanges(app, prefs) } catch (e: Exception) {} }
            res.optJSONArray("pendingBundles")?.let { prefs.pendingBundlesJson = it.toString() }
            res.optJSONObject("billing")?.let { prefs.billingJson = it.toString() }
            res.optJSONArray("perms")?.let { a -> prefs.perms = (0 until a.length()).map { a.getString(it) }.toSet() }

            // ↓ Macaamiisha (number lacag → number data)
            if (remaining.length() == 0) res.optJSONArray("customers")?.let { arr ->
                val tenant = if (WalletProtocol.ENABLED)
                    res.optString("walletTenantId").also { require(it.isNotBlank()) { "Wallet company ID missing" } }
                else ""
                val walletCustomers = linkedMapOf<String, String>()
                val walletStates = mutableMapOf<String, Boolean>()
                val customers = distinctCustomerRows((0 until arr.length()).asSequence().flatMap { i ->
                    val c = arr.getJSONObject(i)
                    val bid = c.optString("bundleId").toLongOrNull()
                    val ids = c.optJSONArray("bundleIds")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).toLongOrNull() } }
                        ?: listOfNotNull(bid)
                    val payPhones = c.optJSONArray("payPhones")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }
                    }?.takeIf { it.isNotEmpty() } ?: listOf(c.optString("payPhone"))
                    require(payPhones.all { it.isNotBlank() }) { "Customer has an empty payment phone" }
                    payPhones.map { SmsParser.normalizePhone(prefs, it) }.distinct().map { payPhone ->
                        if (WalletProtocol.ENABLED) {
                            val customerId = c.optString("id")
                            if (c.has("wallet") && !c.isNull("wallet")) require(c.optJSONObject("wallet") != null) {
                                "Invalid wallet customer data"
                            }
                            val wallet = c.optJSONObject("wallet")
                            if (wallet != null && wallet.has("on")) require(wallet.opt("on") is Boolean) {
                                "Invalid wallet customer status"
                            }
                            val on = wallet?.optBoolean("on", false) == true
                            if (customerId.isNotBlank()) {
                                val previous = walletStates.putIfAbsent(customerId, on)
                                require(previous == null || previous == on) { "Conflicting wallet customer data" }
                            }
                            if (on) {
                                require(customerId.isNotBlank()) { "Wallet customer ID missing" }
                                val previous = walletCustomers.putIfAbsent(payPhone, customerId)
                                require(previous == null || previous == customerId) { "Conflicting wallet payer" }
                            }
                        }
                        Customer(payPhone, SmsParser.normalizePhone(prefs, c.optString("dataPhone")), c.optString("name"),
                            ids.firstOrNull(), c.optString("id"), c.optString("status").ifBlank { "active" }, ids,
                            pricesFromJson(c.optJSONObject("prices")?.toString()))
                    }
                })
                synchronized(SessionGuard) {
                    if (prefs.token != sentToken || prefs.deviceKey != sentDeviceKey) return
                    val snapshot = if (WalletProtocol.ENABLED)
                        WalletStore.Snapshot(tenant, walletCustomers.map { WalletStore.Customer(it.key, it.value) })
                    else null
                    db.replaceCustomers(customers, snapshot)
                    if (WalletProtocol.ENABLED) prefs.walletTenantId = tenant
                }
                try { Incoming.recheckUnregistered(app) } catch (e: Exception) { }
            }
            try { Incoming.recheckSession(app) } catch (e: Exception) { Crash.log(app, "session waiting recheck", e) }

            if (WalletProtocol.ENABLED && prefs.walletTenantId.isNotBlank()) {
                require(res.optString("walletTenantId") == prefs.walletTenantId) { "Wallet company changed during sync" }
                val store = WalletStore(db)
                store.refreshWindows(prefs.walletTenantId, res.optLong("serverTime"), startedElapsed,
                    receivedElapsed, WalletProtocol.bootCount(app))
                res.optJSONArray("walletResolutions")?.let { resolutions ->
                    for (i in 0 until resolutions.length()) {
                        val resolution = resolutions.getJSONObject(i)
                        val tenant = resolution.getString("tenantId")
                        require(tenant == prefs.walletTenantId) { "Wallet resolution belongs to another company" }
                        store.applyResolution(WalletStore.Resolution(tenant, resolution.getString("orderId"),
                            resolution.getString("renewalId"), resolution.getString("outcome"),
                            resolution.getLong("resolvedAt")), res.getLong("serverTime"))
                    }
                }
                if (prefs.deviceRole == "receive" &&
                    store.expireReceiveOnly(prefs.walletTenantId, res.getLong("serverTime"))) syncSoon(app)
            }

            // ↓ Amarrada dealer-ka (portal)
            val acks = mutableListOf<String>()
            var changed = false
            res.optJSONArray("commands")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.getJSONObject(i)
                    val id = c.getString("id")
                    val localId = if (c.isNull("localId")) null else c.getLong("localId")
                    val bundleId = if (c.isNull("bundleId")) null else c.getLong("bundleId")
                    val phone = SmsParser.normalizePhone(prefs, c.optString("phone"))
                    var acknowledge = true
                    when (c.optString("action")) {
                        "walletRenew" -> {
                            if (!WalletProtocol.ENABLED) acknowledge = false
                            else {
                                val tenant = c.optString("tenantId")
                                if (tenant.isBlank() || tenant != prefs.walletTenantId) {
                                    android.util.Log.w("Wallet", "Wallet command belongs to another or unknown company")
                                    acknowledge = false
                                } else {
                                    val notBefore = c.getLong("notBefore")
                                    val expiresAt = c.getLong("expiresAt")
                                    val window = WalletProtocol.timeWindow(res.optLong("serverTime"), notBefore, expiresAt,
                                        startedElapsed, receivedElapsed, WalletProtocol.bootCount(app))
                                        ?: throw IllegalStateException("Cannot verify wallet command expiry")
                                    if (c.has("manualRetry")) require(c.opt("manualRetry") is Boolean) {
                                        "Invalid wallet manualRetry value"
                                    }
                                    if (c.has("supersedes")) require(c.opt("supersedes") is String) {
                                        "Invalid wallet supersedes value"
                                    }
                                    val walletCommand = WalletStore.Command(tenant, id, c.getString("renewalId"),
                                        c.getString("customerId"), requireNotNull(bundleId), phone,
                                        c.getDouble("chargeAmount"), c.getDouble("ussdAmount"), c.getInt("attempt"),
                                        notBefore, expiresAt, window, manualRetry = c.optBoolean("manualRetry", false),
                                        supersedes = c.optString("supersedes", ""))
                                    val store = WalletStore(db)
                                    store.insertCommand(walletCommand, prefs.deviceRole == "receive", res.getLong("serverTime"))
                                    store.resolution(tenant, id)?.let { store.applyResolution(it, res.getLong("serverTime")) }
                                    if (prefs.deviceRole == "receive") {
                                        store.command(tenant, id)?.let {
                                            if (it.state == "QUEUED") store.finish(it, WalletProtocol.Result.EXPIRED,
                                                "Receive-only phone cannot send renewals", res.getLong("serverTime"))
                                        }
                                        syncSoon(app)
                                    }
                                    changed = true
                                }
                            }
                        }
                        "send" -> {
                            val b = bundleId?.let { db.bundle(it) }
                            if (b != null && phone.isNotBlank() && prefs.licenseTenant.isNotBlank()) {
                                db.commandTransaction {
                                    if (!db.commandKnown(prefs.licenseTenant, id)) {
                                        val txnId = if (localId == null) {
                                            val inserted = db.insertTxn("P$id", phone, b.price, b.id, Status.QUEUED, "Portal: gacanta", "")
                                            if (inserted == -1L) db.txnByTxid("P$id")?.id else inserted
                                        } else {
                                            val t = db.txn(localId)
                                            if (t != null && (t.status == Status.WAITING || t.status == Status.REJECTED)) {
                                                if (t.attempts > 0 || t.note.hasAny("Fashil", "Failed")) db.bumpAttempts(localId)
                                                db.update(localId, Status.sendStatus(prefs), "Portal: resent (retry)", b.id, phone)
                                                localId
                                            } else null
                                        }
                                        if (txnId == null) acknowledge = false
                                        else {
                                            db.recordQueuedCommand(prefs.licenseTenant, id, txnId)
                                            changed = true
                                        }
                                    }
                                }
                            } else acknowledge = false
                        }
                        "bonus" -> {  // N xirmo kadib → xirmo bilaash ah (portal-ka ayaa go'aamiya)
                            val b = bundleId?.let { db.bundle(it) }
                            if (b != null && phone.isNotBlank() && prefs.licenseTenant.isNotBlank()) {
                                db.commandTransaction {
                                    if (!db.commandKnown(prefs.licenseTenant, id)) {
                                        val inserted = db.insertTxn("B$id", phone, 0.0, b.id, Status.sendStatus(prefs), "🎁 Bonus — loyal customer", "")
                                        val txnId = if (inserted == -1L) db.txnByTxid("B$id")?.id else inserted
                                        if (txnId == null) acknowledge = false
                                        else { db.recordQueuedCommand(prefs.licenseTenant, id, txnId); changed = true }
                                    }
                                }
                            } else acknowledge = false
                        }
                        "done" -> {   // fariinta shirkadda ayaa xaqiijisay inay baxday → dib ha loo dirin
                            val t = localId?.let { db.txn(it) }
                            if (t != null && t.status == Status.WAITING) {
                                db.update(t.id, Status.DONE, "Portal: manually confirmed (sent)")
                                changed = true
                            }
                        }
                        "refund" -> {  // lacagta macmiilka u celi (USSD)
                            val t = localId?.let { db.txn(it) }
                            if (t != null && (t.status == Status.WAITING || t.status == Status.REJECTED)) {
                                db.update(t.id, Status.REFUND_QUEUED, "Portal: refund ordered")
                                changed = true
                            }
                        }
                        "reject" -> {
                            val t = localId?.let { db.txn(it) }
                            if (t != null && t.status == Status.WAITING) {
                                db.update(t.id, Status.REJECTED, "Rejected by portal")
                                changed = true
                            }
                        }
                    }
                    if (acknowledge) acks.add(id)
                }
            }
            if (acks.isNotEmpty()) {
                prefs.pendingAcks = (prefs.pendingAcks.split(",").filter { it.isNotBlank() } + acks).distinct().joinToString(",")
                main.post { syncSoon(app) } // xaqiiji (ack) si degdeg ah
            }
            if (changed) QueueManager.kick(app)

            prefs.lastSyncOk = System.currentTimeMillis()
            prefs.lastSyncError = ""
        }
    }
}


/** Battery-ga taleefanka (%) — portal-ka iyo dashboard-ka. */
fun batteryLevel(ctx: Context): Int = try {
    (ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
} catch (e: Exception) { -1 }

fun batteryCharging(ctx: Context): Boolean = try {
    val i = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    val st = i?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
    st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
} catch (e: Exception) { false }
