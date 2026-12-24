package so.xirmo.auto

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RentAttemptsTest {
    private lateinit var context: Context
    private val tenant = "test-company"
    private val device = "test-device"
    private val now = 1766570000000L

    @Before fun setUp() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "rent-test-${UUID.randomUUID()}"
        context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("$prefix-$name", mode)
        }
    }

    @After fun tearDown() {
        context.getSharedPreferences("rentAttempts", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun state() = RentAttempts.state(context, tenant, device, now)
    private fun begin() = RentAttempts.begin(context, tenant, device, "mycash", 15.0, now)
    private fun uncertain(): String = begin().also { RentAttempts.finish(context, tenant, it, "uncertain") }
    private fun prepare(): Pair<RentAttempts.Batch, JSONObject> {
        val req = JSONObject()
        return requireNotNull(RentAttempts.prepare(context, tenant, device, now, req)) to req
    }
    private fun decision(id: String, value: String, tenantId: String = tenant, deviceId: String = device) =
        JSONObject().put("attemptId", id).put("tenantId", tenantId).put("device", deviceId).put("decision", value)
    private fun recorded(id: String, tenantId: String = tenant, deviceId: String = device) =
        JSONObject().put("attemptId", id).put("tenantId", tenantId).put("device", deviceId)
            .put("paymentId", "payment-1").put("paymentNo", "RV-1").put("amount", 15.0)
            .put("paidTo", now + 86_400_000).put("recordedAt", now)
    private fun responseWithPending(pending: Any = JSONObject.NULL) =
        JSONObject().put("rentPay", JSONObject().put("pending", pending))
    private fun markPaid(): String {
        val id = uncertain()
        RentAttempts.apply(context, prepare().first,
            JSONObject().put("rentDecisions", JSONArray().put(decision(id, "paid"))))
        return id
    }

    @Test fun onlyUncertainAttemptsAreUploadedAndSeenKeepsBlocking() {
        val id = begin()
        assertNull(RentAttempts.prepare(context, tenant, device, now, JSONObject()))
        RentAttempts.finish(context, tenant, id, "uncertain")
        val (batch, req) = prepare()
        assertEquals(tenant, req.getString("rentAttemptTenant"))
        assertEquals(id, req.getJSONArray("rentAttempts").getJSONObject(0).getString("attemptId"))
        assertFalse(req.toString().contains("pin", ignoreCase = true))
        RentAttempts.apply(context, batch, JSONObject().put("rentAttemptsSeen", JSONArray().put(id)))
        val (_, next) = prepare()
        assertFalse(next.has("rentAttempts"))
        assertTrue(next.getBoolean("rentAttemptsPoll"))
        assertEquals("uncertain", state())
    }

    @Test fun legacyAttemptIsMigratedOnceWithoutInventingDetails() {
        context.getSharedPreferences("rentAttempts", Context.MODE_PRIVATE).edit().putString(tenant, "started").commit()
        val (batch, req) = prepare()
        val item = req.getJSONArray("rentAttempts").getJSONObject(0)
        assertTrue(item.getBoolean("legacy"))
        assertTrue(item.isNull("route"))
        assertTrue(item.isNull("amount"))
        assertTrue(item.isNull("from"))
        assertEquals(now, item.getLong("startedAt"))
        assertEquals(batch.attempts.single(), prepare().first.attempts.single())
        assertEquals("uncertain", state())
    }

    @Test fun wrongIdentityAndRejectionCannotClearAttempt() {
        val id = uncertain()
        val (batch, _) = prepare()
        val wrong = JSONObject().put("rentDecisions", JSONArray().put(decision(id, "not_paid", deviceId = "other")))
        RentAttempts.apply(context, batch, wrong)
        assertEquals("uncertain", state())
        assertFalse(prepare().second.has("rentAttemptAcks"))
        RentAttempts.apply(context, batch, JSONObject().put("rentAttemptRejected", "tenant_mismatch")
            .put("rentDecisions", JSONArray().put(decision(id, "not_paid"))))
        assertEquals("uncertain", state())
    }

    @Test fun conflictsAndInvalidAcknowledgementsKeepAttemptBlocked() {
        val id = uncertain()
        val (batch, _) = prepare()
        RentAttempts.apply(context, batch, JSONObject().put("rentAttemptsConflict",
            JSONArray().put(JSONObject().put("attemptId", id).put("why", "bad_id")))
            .put("rentDecisions", JSONArray().put(decision(id, "not_paid"))))
        assertEquals("uncertain", state())
        assertEquals(id, prepare().first.attempts.single())
        assertThrows(IllegalArgumentException::class.java) {
            RentAttempts.apply(context, batch, JSONObject().put("rentAttemptsSeen", JSONArray().put("unexpected-id-12345")))
        }
        assertEquals("uncertain", state())
    }

    @Test fun unknownDecisionIsAcknowledgedWithoutClearingCurrentAttempt() {
        val id = uncertain()
        val other = UUID.randomUUID().toString()
        val (batch, _) = prepare()
        RentAttempts.apply(context, batch, JSONObject().put("rentDecisions", JSONArray().put(decision(other, "not_paid"))))
        val (_, req) = prepare()
        assertEquals(other, req.getJSONArray("rentAttemptAcks").getString(0))
        assertEquals(id, req.getJSONArray("rentAttempts").getJSONObject(0).getString("attemptId"))
        assertEquals("uncertain", state())
    }

    @Test fun notPaidClearsOnlyItsOwnBlockAndAckSurvivesNewAttempt() {
        val first = uncertain()
        val (batch, _) = prepare()
        RentAttempts.apply(context, batch, JSONObject().put("rentDecisions", JSONArray().put(decision(first, "not_paid"))))
        assertEquals("", state())
        val second = uncertain()
        assertNotEquals(first, second)
        val (next, req) = prepare()
        assertEquals(first, req.getJSONArray("rentAttemptAcks").getString(0))
        RentAttempts.apply(context, next, JSONObject().put("rentAttemptsAcked", JSONArray().put(first)))
        assertEquals("uncertain", state())
        assertEquals(second, prepare().first.attempts.single())
    }

    @Test fun paidRemainsBlockedEvenAfterAcknowledgement() {
        val id = uncertain()
        val (batch, _) = prepare()
        RentAttempts.apply(context, batch, JSONObject().put("rentDecisions", JSONArray().put(decision(id, "paid"))))
        assertEquals("paid", state())
        val (next, _) = prepare()
        RentAttempts.apply(context, next, JSONObject().put("rentAttemptsAcked", JSONArray().put(id)))
        assertEquals("paid", state())
        assertTrue(prepare().second.getBoolean("rentAttemptsPoll"))
        assertThrows(IllegalStateException::class.java) { begin() }
    }

    @Test fun recordedSignalNeedsMatchingPaidIdentityAndValidPayment() {
        val id = markPaid()
        val (batch, _) = prepare()
        RentAttempts.apply(context, batch, JSONObject().put("rentRecorded",
            JSONArray().put(recorded(id, deviceId = "other"))))
        assertEquals("paid", state())
        assertFalse(prepare().second.has("rentRecordedAcks"))
        RentAttempts.apply(context, batch, JSONObject().put("rentRecorded",
            JSONArray().put(recorded(id).put("paymentId", ""))))
        assertEquals("paid", state())
        assertFalse(prepare().second.has("rentRecordedAcks"))
        RentAttempts.apply(context, batch, JSONObject().put("rentAttemptRejected", "tenant_mismatch")
            .put("rentRecorded", JSONArray().put(recorded(id))))
        assertEquals("paid", state())
        assertThrows(IllegalArgumentException::class.java) {
            RentAttempts.apply(context, batch, responseWithPending()
                .put("rentRecordedAcked", JSONArray().put(id)))
        }
        assertEquals("paid", state())
    }

    @Test fun recordedSignalWaitsForSeparateAckAndExplicitNullPending() {
        val id = markPaid()
        val (decisionBatch, _) = prepare()
        RentAttempts.apply(context, decisionBatch,
            JSONObject().put("rentAttemptsAcked", JSONArray().put(id)))
        assertEquals("paid", state())
        val (poll, _) = prepare()
        RentAttempts.apply(context, poll, responseWithPending().put("rentRecorded", JSONArray().put(recorded(id))))
        assertEquals("recorded", state())
        val (recordedBatch, request) = prepare()
        assertFalse(request.has("rentAttemptAcks"))
        assertEquals(id, request.getJSONArray("rentRecordedAcks").getString(0))
        RentAttempts.apply(context, recordedBatch,
            responseWithPending(JSONObject()).put("rentRecordedAcked", JSONArray().put(id)))
        assertEquals("recorded", state())
        assertFalse(prepare().second.has("rentRecordedAcks"))
        RentAttempts.apply(context, prepare().first, JSONObject())
        assertEquals("recorded", state())
        RentAttempts.apply(context, prepare().first, responseWithPending())
        assertEquals("", state())
        assertNotEquals(id, begin())
    }

    @Test fun recordedAndDecisionCanArriveTogetherWithoutSkippingAck() {
        val id = uncertain()
        val batch = prepare().first
        RentAttempts.apply(context, batch, responseWithPending()
            .put("rentDecisions", JSONArray().put(decision(id, "paid")))
            .put("rentRecorded", JSONArray().put(recorded(id))))
        assertEquals("recorded", state())
        val (next, request) = prepare()
        assertEquals(id, request.getJSONArray("rentAttemptAcks").getString(0))
        assertEquals(id, request.getJSONArray("rentRecordedAcks").getString(0))
        RentAttempts.apply(context, next, responseWithPending()
            .put("rentAttemptsAcked", JSONArray().put(id))
            .put("rentRecordedAcked", JSONArray().put(id))
            .put("rentRecorded", JSONArray().put(recorded(id))))
        assertEquals("", state())
    }

    @Test fun wrongIdentityAlongsideAnAckCannotReleaseThePaidSafeguard() {
        val id = markPaid()
        RentAttempts.apply(context, prepare().first,
            JSONObject().put("rentRecorded", JSONArray().put(recorded(id))))
        val batch = prepare().first
        RentAttempts.apply(context, batch, responseWithPending()
            .put("rentRecordedAcked", JSONArray().put(id))
            .put("rentRecorded", JSONArray().put(recorded(id, deviceId = "other"))))
        assertEquals("recorded", state())
        assertEquals(id, prepare().second.getJSONArray("rentRecordedAcks").getString(0))
        RentAttempts.apply(context, prepare().first,
            responseWithPending().put("rentRecordedAcked", JSONArray().put(id)))
        assertEquals("", state())
    }

    @Test fun recordedSignalCannotClearUnknownOrNotPaidAttempt() {
        val id = uncertain()
        val (batch, _) = prepare()
        RentAttempts.apply(context, batch, JSONObject().put("rentRecorded", JSONArray().put(recorded(id))))
        assertEquals("uncertain", state())
        assertFalse(prepare().second.has("rentRecordedAcks"))
        RentAttempts.apply(context, batch,
            JSONObject().put("rentDecisions", JSONArray().put(decision(id, "not_paid"))))
        val next = prepare().first
        RentAttempts.apply(context, next, JSONObject().put("rentRecorded", JSONArray().put(recorded(id))))
        assertEquals("", state())
        assertFalse(prepare().second.has("rentRecordedAcks"))
    }

    @Test fun recordedAckDoesNotClearANewerAttempt() {
        val id = markPaid()
        val (poll, _) = prepare()
        RentAttempts.apply(context, poll, JSONObject().put("rentRecorded", JSONArray().put(recorded(id))))
        val (ack, _) = prepare()
        RentAttempts.apply(context, ack, responseWithPending()
            .put("rentRecordedAcked", JSONArray().put(id)))
        assertEquals("", state())
        val next = uncertain()
        val (freshBatch, _) = prepare()
        RentAttempts.apply(context, freshBatch, JSONObject().put("rentRecorded", JSONArray().put(recorded(id))))
        assertEquals("uncertain", state())
        assertEquals(next, prepare().first.attempts.single())
    }

    @Test fun acceptedClaimClearsOnlyAfterALaterExplicitNullPending() {
        val id = begin()
        RentAttempts.finish(context, tenant, id, "accepted")
        val snapshot = RentAttempts.acceptedSnapshot(context, tenant)
        RentAttempts.clearAccepted(context, tenant, snapshot, JSONObject())
        assertEquals("accepted", state())
        RentAttempts.clearAccepted(context, tenant, snapshot, JSONObject().put("pending", JSONObject()))
        assertEquals("accepted", state())
        RentAttempts.clearAccepted(context, tenant, snapshot, JSONObject().put("pending", JSONObject.NULL))
        assertEquals("", state())
    }

    @Test fun legacyAcceptedClaimKeepsItsExistingClearanceRule() {
        context.getSharedPreferences("rentAttempts", Context.MODE_PRIVATE).edit()
            .putString(tenant, "accepted:APP-123").commit()
        val snapshot = RentAttempts.acceptedSnapshot(context, tenant)
        RentAttempts.clearAccepted(context, tenant, snapshot, JSONObject().put("pending", JSONObject()))
        assertEquals("accepted:APP-123", state())
        RentAttempts.clearAccepted(context, tenant, snapshot, JSONObject().put("pending", JSONObject.NULL))
        assertEquals("", state())
    }

    @Test fun anyNonNullPendingClaimBlocksPayment() {
        assertFalse(RentPay.hasPending(JSONObject()))
        assertFalse(RentPay.hasPending(JSONObject().put("pending", JSONObject.NULL)))
        assertTrue(RentPay.hasPending(JSONObject().put("pending", JSONObject())))
        assertTrue(RentPay.hasPending(JSONObject().put("pending", "unexpected")))
    }

    @Test fun malformedRouteEntriesDoNotHideTheRentExplanation() {
        val info = JSONObject().put("routes", JSONArray().put(JSONObject.NULL)
            .put("invalid").put(JSONObject().put("payOp", "Amtel")))
        assertEquals("Amtel", RentPay.configuredOperators(info))
        assertEquals("", RentPay.configuredOperators(JSONObject().put("routes", JSONArray().put(JSONObject.NULL))))
    }

    @Test fun rentRouteValidationWorksOnAndroidRegexEngine() {
        val route = RentPay.Route("mycash", "MyCash", "Amtel", "710000111", "Owner",
            "*888*{to}*{amount}#", "{pin}|1")
        assertTrue(RentPay.validRoute(route))
        assertTrue(RentPay.validRoute(route.copy(ussd = "*888*{to}*{amount*}*{pin}#")))
        assertFalse(RentPay.validRoute(route.copy(ussd = "*888*{unknown}#")))
    }
}
