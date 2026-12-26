package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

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
    val isSyncing: Boolean get() = running

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (started) { syncNow(app); return }
        started = true
        loop(app)
    }

    private fun loop(app: Context) {
        XirmoApp.ensureZone()
        syncNow(app)
        QueueManager.kick(app) // hubinta haraaga iyo safka
        try { XirmoWidget.update(app); Nightly.schedule(app) } catch (_: Throwable) {}
        try { AutoUpdate.tick(app) } catch (_: Throwable) {}
        try { RentPay.remind(app) } catch (_: Throwable) {}
        try { val h = Prefs(app).waitClearHours; if (h > 0) Db.get(app).clearOldWaitingExceptExpiryReview(h).let { ids -> if (ids.isNotEmpty()) { ids.forEach { Notif.cancelPayment(app, it) }; syncSoon(app) } } } catch (_: Throwable) {}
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

        License.prepareForSync(prefs)
        val txns = db.txnsUpdatedSinceExcludingUnknown(prefs.lastPushAt)
        val sentErrs = prefs.pendingErrors
        val sentRent = prefs.pendingRent
        val sentOps = prefs.pendingCustomerOps
        val sentBOps = prefs.pendingBundleOps
        val sentToken = prefs.token
        val sentDeviceKey = prefs.deviceKey
        val sentBinding = prefs.authBinding(sentToken, sentDeviceKey)
        val sentTenant = prefs.boundTenant(sentBinding)
        // off: reports stored by an earlier build stay on the phone, unsent
        val expiryReports = if (BuildConfig.EXPIRY_STOP) db.pendingExpiryReports(sentTenant) else emptyList()
        val commandReports = expiryReports.filter { it.commandId != null }
        val localReports = expiryReports.filter { it.commandId == null }
        val audit = Audit.pending(prefs)
        localReports.forEach {
            audit.put(JSONObject().put("time", it.created).put("action", "not sent").put("details", it.details))
        }
        val req = JSONObject()
            .put("action", "sync")
            .put("token", sentToken)
            .put("deviceKey", sentDeviceKey)
            .put("device", prefs.deviceId)
            .put("txns", JSONArray().apply {
                txns.forEach {
                    put(JSONObject()
                        .put("id", it.id).put("txid", it.txid).put("phone", it.phone).put("amount", it.amount)
                        .put("bundleId", it.bundleId ?: JSONObject.NULL).put("status", it.status)
                        .put("note", it.note).put("sms", it.sms).put("created", it.created).put("updated", it.updated)
                        .put("payer", it.payer).put("attempts", it.attempts))
                }
            })
            .put("acks", JSONArray(prefs.pendingAcks.split(",").filter { it.isNotBlank() }))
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
            .put("audit", audit)
            .put("customers", JSONArray().apply {
                prefs.pendingCustomers.split(";").filter { it.contains(":") }.forEach {
                    val (pay, data) = it.split(":")
                    put(JSONObject().put("payPhone", pay).put("dataPhone", data).put("name", "SMS REG"))
                }
                val ops = try { JSONArray(sentOps) } catch (e: Exception) { JSONArray() }
                for (i in 0 until ops.length()) put(ops.getJSONObject(i))
            })
        if (sentTenant.isNotBlank()) req.put("tenantId", sentTenant)
        if (commandReports.isNotEmpty()) {
            req.put("notSentTenant", sentTenant)
            req.put("notSent", JSONArray().apply {
                commandReports.forEach { put(JSONObject().put("id", it.commandId).put("reason", "expired")) }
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

        val requestBoot = android.provider.Settings.Global.getInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        val requestElapsed = android.os.SystemClock.elapsedRealtime()
        val res = Api.post(prefs.serverUrl, req)
        val receivedElapsed = android.os.SystemClock.elapsedRealtime()
        val receivedBoot = android.provider.Settings.Global.getInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        val responseBoot = if (requestBoot == receivedBoot) receivedBoot else -1
        fun checkAccount() {
            check(prefs.token == sentToken && prefs.deviceKey == sentDeviceKey) {
                "The account changed during sync; retrying with the current account"
            }
        }
        checkAccount()
        if (res.has("ok")) {
            License.holdOldQueue(prefs)   // before anything below can unlock the app
            prefs.lastContact = System.currentTimeMillis()
            if (responseBoot >= 0) prefs.markLicenseContact(responseBoot, receivedElapsed)
        }
        val wasLocked = !License.active(prefs)
        val sentCount = try { JSONArray(sentOps).length() } catch (e: Exception) { 0 }
        val sentBCount = try { JSONArray(sentBOps).length() } catch (e: Exception) { 0 }
        if (!res.optBoolean("ok")) {
            if (res.optString("error") == "license") {
                // Kiradu way dhacday → app-ku wuu xirmayaa (sync-ku wuu sii socdaa si loo ogaado cusboonaysiinta)
                License.saveSync(prefs, res.optJSONObject("license"), res.optLong("serverTime"), false,
                    res.optString("message"), res.optString("tenantId"), receivedElapsed, responseBoot, requestElapsed, sentBinding)
                prefs.saveReceiptShop(res, sentBinding)
                processExpiryReply(app, db, sentTenant, commandReports, res)
                db.retryRejectedExpiryReports(prefs.licenseTenant, prefs.loginAt)
                Announce.save(app, res.optJSONArray("announcements"))
                if (res.has("rentPay")) prefs.rentPayJson = res.optJSONObject("rentPay")?.toString() ?: ""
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
                // the person (or the phone key) must log in again. Don't lock now: the phone keeps sending until the
                // normal offline limit, which gives the admin time to log in.
                prefs.savedLogin = ""; prefs.logout(); prefs.deviceKey = ""; prefs.lastContact = 0L
                Notif.loginNeeded(app)
            }
            prefs.lastSyncError = res.optString("message", "The portal refused")
            return
        }

        // ✓ Guul
        if (txns.isNotEmpty()) prefs.lastPushAt = txns.last().updated
        License.saveSync(prefs, res.optJSONObject("license"), res.optLong("serverTime"), true,
            "", res.optString("tenantId"), receivedElapsed, responseBoot, requestElapsed, sentBinding)
        prefs.saveReceiptShop(res, sentBinding)
        processExpiryReply(app, db, sentTenant, commandReports, res)
        db.retryRejectedExpiryReports(prefs.licenseTenant, prefs.loginAt)
        if (res.has("rentPay")) prefs.rentPayJson = res.optJSONObject("rentPay")?.toString() ?: ""
        prefs.removedMsg = ""
        res.optJSONObject("policy")?.let { prefs.lockMinutes = it.optInt("lockMinutes", prefs.lockMinutes) }
        if (res.has("session") && !res.optBoolean("session") && prefs.loggedIn) prefs.logout()   // the person's session ended; the phone continues
        if (wasLocked && License.active(prefs)) try { Incoming.recheckLocked(app) } catch (e: Exception) { }   // payments that arrived while locked → send now
        db.finishExpiryReports(sentTenant, localReports.map { it.id }, 1)
        prefs.bundlesUploaded = true
        prefs.pendingAcks = ""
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
                Notif.waiting(app, if (r.optBoolean("ok")) "✅ Rental: ${r.optString("tenant")} → ${r.optInt("months")} months"
                    else "⚠️ Rental: ${r.optString("message")}")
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
        Packages.saveList(prefs, res)
        if (remaining.length() == 0) res.optJSONArray("customers")?.let { arr ->
            Packages.saveCustomers(prefs, arr)
            db.replaceCustomers((0 until arr.length()).map { i ->
                val c = arr.getJSONObject(i)
                val bid = c.optString("bundleId").toLongOrNull()
                val ids = c.optJSONArray("bundleIds")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).toLongOrNull() } }
                    ?: listOfNotNull(bid)
                Customer(SmsParser.normalizePhone(prefs, c.optString("payPhone")),
                    SmsParser.normalizePhone(prefs, c.optString("dataPhone")), c.optString("name"),
                    ids.firstOrNull(), c.optString("id"), c.optString("status").ifBlank { "active" }, ids,
                    pricesFromJson(c.optJSONObject("prices")?.toString()))
            })
            try { Incoming.recheckUnregistered(app) } catch (e: Exception) { }
        }

        // ↓ Amarrada dealer-ka (portal)
        val acks = mutableListOf<String>()
        var changed = false
        val commandTenant = res.optString("tenantId")   // blank for the superadmin: nothing to link, but the send must still work
        res.optJSONArray("commands")?.let { arr ->
            for (i in 0 until arr.length()) {
                checkAccount()
                val c = arr.getJSONObject(i)
                val id = c.getString("id")
                val localId = if (c.isNull("localId")) null else c.getLong("localId")
                val bundleId = if (c.isNull("bundleId")) null else c.getLong("bundleId")
                val phone = SmsParser.normalizePhone(prefs, c.optString("phone"))
                when (c.optString("action")) {
                    "send" -> {
                        val b = bundleId?.let { db.bundle(it) }
                        if (b != null && phone.isNotBlank()) {
                            db.expiryTransaction {
                                checkAccount()
                                if (localId == null) {
                                    val txnId = db.insertTxn("P$id", phone, b.price, b.id, Status.QUEUED, "Portal: gacanta", "")
                                    if (txnId > 0 && commandTenant.isNotBlank()) db.linkExpiryCommand(txnId, commandTenant, id, sentBinding)
                                    changed = true
                                } else {
                                    val t = db.txn(localId)
                                    if (t != null && !db.isExpiryReviewBlockedForPortal(localId) &&
                                        (t.status == Status.WAITING || t.status == Status.REJECTED)) {
                                        if (t.attempts > 0 || t.note.hasAny("Fashil", "Failed")) db.bumpAttempts(localId)
                                        val status = Status.sendStatus(prefs)
                                        db.update(localId, status, "Portal: resent (retry)", b.id, phone)
                                        if (commandTenant.isNotBlank()) db.linkExpiryCommand(localId, commandTenant, id, sentBinding)
                                        changed = true
                                    }
                                }
                            }
                        }
                    }
                    "bonus" -> {  // N xirmo kadib → xirmo bilaash ah (portal-ka ayaa go'aamiya)
                        val b = bundleId?.let { db.bundle(it) }
                        if (b != null && phone.isNotBlank()) {
                            db.expiryTransaction {
                                checkAccount()
                                val status = Status.sendStatus(prefs)
                                val txnId = db.insertTxn("B$id", phone, 0.0, b.id, status, "🎁 Bonus — loyal customer", "")
                                if (txnId > 0 && commandTenant.isNotBlank()) db.linkExpiryCommand(txnId, commandTenant, id, sentBinding)
                                changed = true
                            }
                        }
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
                acks.add(id)
            }
        }
        if (acks.isNotEmpty()) {
            prefs.pendingAcks = acks.joinToString(",")
            main.post { syncSoon(app) } // xaqiiji (ack) si degdeg ah
        }
        if (changed) QueueManager.kick(app)

        prefs.lastSyncOk = System.currentTimeMillis()
        prefs.lastSyncError = ""
    }

    internal fun processExpiryReply(app: Context, db: Db, tenant: String, reports: List<Db.ExpiryReport>, res: JSONObject) {
        if (reports.isEmpty()) return
        fun ids(key: String): List<String> {
            val array = requireNotNull(res.optJSONArray(key)) { "Missing $key in expiry response" }
            return (0 until array.length()).map { array.getString(it) }
        }
        val acked = ids("notSentAcked")
        val unknown = ids("notSentUnknown")
        val other = ids("notSentOther")
        require(res.has("notSentRejected")) { "Missing notSentRejected in expiry response" }
        val rejected = if (res.isNull("notSentRejected")) "" else res.optString("notSentRejected")
        require(rejected.isEmpty() || rejected in setOf("tenant_missing", "tenant_mismatch")) { "Invalid expiry rejection" }
        val submitted = reports.mapNotNull { it.commandId }
        val returned = acked + unknown + other
        require(returned.distinct().size == returned.size && returned.all { it in submitted }) { "Invalid expiry acknowledgements" }
        require(rejected.isEmpty() || returned.isEmpty()) { "Conflicting expiry response" }
        if (rejected.isNotEmpty()) {
            db.finishExpiryReports(tenant, reports.map { it.id }, 3)
            Notif.waiting(app, "Expired send reports need company verification. Contact the owner.")
            return
        }
        db.finishExpiryReports(tenant, reports.filter { it.commandId in acked || it.commandId in unknown }.map { it.id }, 1)
        val quarantined = reports.filter { it.commandId in other }.map { it.id }
        if (quarantined.isNotEmpty()) {
            db.finishExpiryReports(tenant, quarantined, 2)
            android.util.Log.e("SyncManager", "Expired send reports belong to another device")
            Notif.waiting(app, "Expired send reports need device verification. Contact the owner.")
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
