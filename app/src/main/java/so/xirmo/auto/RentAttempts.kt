package so.xirmo.auto

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Phone-only, durable attempt ledger and decision acknowledgement outbox. */
internal object RentAttempts {
    private const val TAG = "RentAttempts"
    private const val PREFIX = "@ledger:"
    private val validId = Regex("^[A-Za-z0-9-]{16,64}$")
    private val active = mutableSetOf<String>()

    data class Batch(val tenant: String, val device: String, val attempts: List<String>,
                     val acks: List<String>, val recordedAcks: List<String>)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("rentAttempts", Context.MODE_PRIVATE)
    private fun key(tenant: String) = PREFIX + tenant
    private fun load(ctx: Context, tenant: String): JSONObject {
        val raw = prefs(ctx).getString(key(tenant), null)
        return if (raw == null) JSONObject().put("attempts", JSONArray()).put("acks", JSONArray()) else JSONObject(raw)
    }
    private fun save(ctx: Context, tenant: String, ledger: JSONObject, removeLegacy: Boolean = false) {
        val edit = prefs(ctx).edit().putString(key(tenant), ledger.toString())
        if (removeLegacy) edit.remove(tenant)
        check(edit.commit()) { "Could not save rent payment safeguard" }
    }
    private fun entries(ledger: JSONObject): List<JSONObject> {
        val arr = ledger.getJSONArray("attempts")
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }
    private fun strings(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else (0 until arr.length()).map { arr.getString(it) }
    private fun replaceEntries(ledger: JSONObject, values: List<JSONObject>) {
        ledger.put("attempts", JSONArray(values))
    }
    private fun acks(ledger: JSONObject, field: String = "acks"): List<JSONObject> {
        val arr = if (field == "recordedAcks" && !ledger.has(field)) JSONArray() else ledger.getJSONArray(field)
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun migrate(ctx: Context, tenant: String, device: String, trustedNow: Long?) {
        if (prefs(ctx).getString(tenant, "").orEmpty() != "started") return
        val time = trustedNow ?: System.currentTimeMillis()
        Log.w(TAG, "Legacy rent attempt start time unknown; using upgrade time" +
            if (trustedNow == null) " from phone clock" else " from trusted clock")
        val ledger = load(ctx, tenant)
        val attempt = JSONObject().put("attemptId", UUID.randomUUID().toString()).put("device", device)
            .put("state", "uncertain").put("seen", false).put("legacy", true)
            .put("route", JSONObject.NULL).put("amount", JSONObject.NULL).put("from", JSONObject.NULL)
            .put("startedAt", time)
        ledger.getJSONArray("attempts").put(attempt)
        save(ctx, tenant, ledger, removeLegacy = true)
    }

    fun state(ctx: Context, tenant: String, device: String, trustedNow: Long?): String = synchronized(SessionGuard) {
        if (tenant.isBlank()) return@synchronized ""
        migrate(ctx, tenant, device, trustedNow)
        val legacy = prefs(ctx).getString(tenant, "").orEmpty()
        if (legacy.isNotEmpty()) return@synchronized legacy
        entries(load(ctx, tenant)).firstOrNull { it.getString("state") !in setOf("resolved", "recorded_resolved") }
            ?.getString("state").orEmpty()
    }

    fun begin(ctx: Context, tenant: String, device: String, route: String, amount: Double, startedAt: Long): String =
        synchronized(SessionGuard) {
            check(tenant.isNotBlank() && device.isNotBlank() && route.isNotBlank() &&
                amount.isFinite() && amount > 0 && startedAt > 0)
            check(state(ctx, tenant, device, startedAt).isEmpty()) { "A rent payment is already blocked" }
            val id = UUID.randomUUID().toString()
            val ledger = load(ctx, tenant)
            ledger.getJSONArray("attempts").put(JSONObject().put("attemptId", id).put("device", device)
                .put("state", "dialing").put("seen", false).put("route", route).put("amount", amount)
                .put("from", "").put("startedAt", startedAt))
            save(ctx, tenant, ledger)
            active.add(id)
            id
        }

    fun finish(ctx: Context, tenant: String, id: String, newState: String) = synchronized(SessionGuard) {
        require(newState in setOf("uncertain", "accepted", "cancelled"))
        val ledger = load(ctx, tenant)
        val all = entries(ledger)
        val attempt = all.singleOrNull { it.getString("attemptId") == id }
        if (attempt != null && attempt.getString("state") == "dialing") {
            if (newState == "cancelled") replaceEntries(ledger, all.filterNot { it === attempt })
            else attempt.put("state", newState)
            save(ctx, tenant, ledger)
        }
        active.remove(id)
        attempt != null && (newState != "accepted" || attempt.optString("state") == "accepted")
    }

    fun acceptedSnapshot(ctx: Context, tenant: String): String = synchronized(SessionGuard) {
        if (tenant.isBlank()) return@synchronized ""
        val legacy = prefs(ctx).getString(tenant, "").orEmpty()
        if (legacy.startsWith("accepted:")) return@synchronized legacy
        entries(load(ctx, tenant)).singleOrNull { it.getString("state") == "accepted" }
            ?.getString("attemptId").orEmpty()
    }

    fun clearAccepted(ctx: Context, tenant: String, before: String, rent: JSONObject?) = synchronized(SessionGuard) {
        if (before.isBlank() || rent?.has("pending") != true || !rent.isNull("pending")) return@synchronized
        if (before.startsWith("accepted:")) {
            if (prefs(ctx).getString(tenant, "") == before)
                check(prefs(ctx).edit().remove(tenant).commit()) { "Could not clear rent claim" }
        } else {
            val ledger = load(ctx, tenant)
            val all = entries(ledger)
            if (all.any { it.getString("attemptId") == before && it.getString("state") == "accepted" }) {
                replaceEntries(ledger, all.filterNot { it.getString("attemptId") == before })
                save(ctx, tenant, ledger)
            }
        }
    }

    fun prepare(ctx: Context, tenant: String, device: String, trustedNow: Long?, req: JSONObject): Batch? =
        synchronized(SessionGuard) {
            if (tenant.isBlank() || device.isBlank()) return@synchronized null
            migrate(ctx, tenant, device, trustedNow)
            val ledger = load(ctx, tenant)
            val pending = entries(ledger).filter {
                it.getString("device") == device && it.getString("state") in setOf("dialing", "uncertain") &&
                    it.getString("attemptId") !in active
            }
            val paid = entries(ledger).filter {
                it.getString("device") == device && it.getString("state") in setOf("paid", "recorded")
            }
            val uploads = pending.filterNot { it.getBoolean("seen") }.take(20)
            val sentAcks = acks(ledger).filter { it.getString("device") == device }
                .map { it.getString("attemptId") }.take(50)
            val recordedAcks = acks(ledger, "recordedAcks").filter { it.getString("device") == device }
                .map { it.getString("attemptId") }.take(50)
            if (pending.isEmpty() && paid.isEmpty() && sentAcks.isEmpty() && recordedAcks.isEmpty()) return@synchronized null
            req.put("rentAttemptTenant", tenant)
            if (uploads.isNotEmpty()) req.put("rentAttempts", JSONArray().apply {
                uploads.forEach { a ->
                    put(JSONObject().put("attemptId", a.getString("attemptId"))
                        .put("route", a.get("route")).put("amount", a.get("amount")).put("from", a.get("from"))
                        .put("startedAt", a.getLong("startedAt")).apply {
                            if (a.optBoolean("legacy")) put("legacy", true)
                        })
                }
            })
            if (sentAcks.isNotEmpty()) req.put("rentAttemptAcks", JSONArray(sentAcks))
            if (recordedAcks.isNotEmpty()) req.put("rentRecordedAcks", JSONArray(recordedAcks))
            if (pending.isNotEmpty() || paid.isNotEmpty()) req.put("rentAttemptsPoll", true)
            Batch(tenant, device, uploads.map { it.getString("attemptId") }, sentAcks, recordedAcks)
        }

    fun apply(ctx: Context, batch: Batch?, res: JSONObject) = synchronized(SessionGuard) {
        if (batch == null) return@synchronized
        val rejection = if (res.isNull("rentAttemptRejected")) "" else res.optString("rentAttemptRejected")
        if (rejection.isNotEmpty()) {
            Log.e(TAG, "Rent attempt sync rejected: $rejection")
            return@synchronized
        }
        val seen = strings(res.optJSONArray("rentAttemptsSeen"))
        val acked = strings(res.optJSONArray("rentAttemptsAcked"))
        val recordedAcked = strings(res.optJSONArray("rentRecordedAcked"))
        require(seen.all { it in batch.attempts } && acked.all { it in batch.acks } &&
            recordedAcked.all { it in batch.recordedAcks }) {
            "Invalid rent attempt acknowledgement"
        }
        val conflicts = mutableSetOf<String>()
        res.optJSONArray("rentAttemptsConflict")?.let { items ->
            for (i in 0 until items.length()) {
                val conflict = items.getJSONObject(i)
                val id = conflict.getString("attemptId")
                require(id in batch.attempts && id !in seen && conflicts.add(id)) { "Invalid rent attempt conflict" }
                Log.e(TAG, "Rent attempt conflict: ${conflict.optString("attemptId")} ${conflict.optString("why")}")
            }
        }
        val ledger = load(ctx, batch.tenant)
        val all = entries(ledger)
        all.filter { it.getString("device") == batch.device && it.getString("attemptId") in seen }
            .forEach { it.put("seen", true) }
        val outbox = acks(ledger).filterNot {
            it.getString("device") == batch.device && it.getString("attemptId") in acked
        }.toMutableList()
        val recordedOutbox = acks(ledger, "recordedAcks").toMutableList()
        val confirmedRecordedAcks = recordedAcked.toMutableSet()
        fun enqueue(id: String) {
            if (outbox.none { it.getString("device") == batch.device && it.getString("attemptId") == id })
                outbox.add(JSONObject().put("device", batch.device).put("attemptId", id))
        }
        val decisionIds = mutableSetOf<String>()
        res.optJSONArray("rentDecisions")?.let { decisions ->
            for (i in 0 until decisions.length()) {
                val decision = decisions.getJSONObject(i)
                val id = decision.getString("attemptId")
                require(validId.matches(id) && decisionIds.add(id)) { "Invalid or duplicate rent decision" }
                if (id in conflicts) continue
                if (decision.optString("tenantId") != batch.tenant || decision.optString("device") != batch.device) {
                    Log.e(TAG, "Ignoring rent decision with mismatched identity")
                    continue
                }
                val value = decision.optString("decision")
                if (value !in setOf("paid", "not_paid")) {
                    Log.e(TAG, "Ignoring unknown rent decision")
                    continue
                }
                val attempt = all.singleOrNull { it.getString("attemptId") == id }
                if (attempt == null) {
                    enqueue(id)
                } else if (attempt.getString("device") != batch.device) {
                    Log.e(TAG, "Ignoring rent decision for another device")
                } else if (attempt.getString("state") in setOf("dialing", "uncertain", "resolved", "paid", "recorded", "recorded_resolved") &&
                    id !in active) {
                    if (attempt.getString("state") in setOf("dialing", "uncertain")) {
                        attempt.put("state", if (value == "paid") "paid" else "resolved")
                        attempt.put("decision", value)
                    } else if (attempt.optString("decision") != value) {
                        Log.e(TAG, "Ignoring conflicting rent decision")
                        continue
                    }
                    enqueue(id)
                }
            }
        }
        val recordedIds = mutableSetOf<String>()
        res.optJSONArray("rentRecorded")?.let { signals ->
            for (i in 0 until signals.length()) {
                val signal = signals.getJSONObject(i)
                val id = signal.getString("attemptId")
                require(validId.matches(id) && recordedIds.add(id)) { "Invalid or duplicate recorded rent signal" }
                if (id in conflicts || signal.optString("tenantId") != batch.tenant ||
                    signal.optString("device") != batch.device) {
                    confirmedRecordedAcks.remove(id)
                    Log.e(TAG, "Ignoring recorded rent signal with mismatched identity or conflict")
                    continue
                }
                val attempt = all.singleOrNull { it.getString("attemptId") == id }
                if (attempt == null || attempt.getString("device") != batch.device ||
                    attempt.getString("state") !in setOf("paid", "recorded", "recorded_resolved") ||
                    attempt.optString("decision") != "paid") {
                    confirmedRecordedAcks.remove(id)
                    Log.e(TAG, "Ignoring recorded rent signal without a matching paid attempt")
                    continue
                }
                val paymentId = signal.opt("paymentId") as? String
                val paymentNo = signal.opt("paymentNo") as? String
                val amount = signal.opt("amount") as? Number
                val paidTo = signal.opt("paidTo") as? Number
                val recordedAt = signal.opt("recordedAt") as? Number
                if (paymentId.isNullOrBlank() || paymentNo.isNullOrBlank() || amount == null ||
                    !amount.toDouble().isFinite() || amount.toDouble() < 0 || paidTo == null ||
                    paidTo.toLong() < 0 || recordedAt == null || recordedAt.toLong() <= 0 ||
                    (attempt.has("paymentId") && attempt.getString("paymentId") != paymentId)) {
                    confirmedRecordedAcks.remove(id)
                    Log.e(TAG, "Ignoring invalid or conflicting recorded rent signal")
                    continue
                }
                if (attempt.getString("state") == "paid") {
                    attempt.put("state", "recorded").put("paymentId", paymentId).put("paymentNo", paymentNo)
                        .put("recordedAmount", amount).put("paidTo", paidTo).put("recordedAt", recordedAt)
                        .put("recordedAcked", false)
                }
                if (!attempt.optBoolean("recordedAcked") && recordedOutbox.none {
                        it.getString("device") == batch.device && it.getString("attemptId") == id
                    }) recordedOutbox.add(JSONObject().put("device", batch.device).put("attemptId", id))
            }
        }
        recordedOutbox.removeAll {
            it.getString("device") == batch.device && it.getString("attemptId") in confirmedRecordedAcks
        }
        all.filter { it.getString("device") == batch.device && it.getString("attemptId") in confirmedRecordedAcks &&
            it.getString("state") in setOf("recorded", "recorded_resolved") }
            .forEach { it.put("recordedAcked", true) }
        val rent = res.optJSONObject("rentPay")
        if (rent?.has("pending") == true && rent.isNull("pending")) {
            all.filter { it.getString("device") == batch.device && it.getString("state") == "recorded" &&
                it.optBoolean("recordedAcked") }.forEach { it.put("state", "recorded_resolved") }
        }
        replaceEntries(ledger, all.filterNot { attempt ->
            val id = attempt.getString("attemptId")
            (attempt.getString("state") == "resolved" && id in acked) ||
                (attempt.getString("state") == "recorded_resolved" &&
                    outbox.none { it.getString("device") == attempt.getString("device") && it.getString("attemptId") == id } &&
                    recordedOutbox.none { it.getString("device") == attempt.getString("device") && it.getString("attemptId") == id })
        })
        ledger.put("acks", JSONArray(outbox))
        ledger.put("recordedAcks", JSONArray(recordedOutbox))
        save(ctx, batch.tenant, ledger)
    }
}
