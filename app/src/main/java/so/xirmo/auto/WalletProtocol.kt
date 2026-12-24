package so.xirmo.auto

internal object WalletProtocol {
    // Do not advertise wallet-v1 until the portal's cross-phone safeguards are confirmed.
    const val ENABLED = false
    private const val DIAL_LIMIT_MS = 9 * 60_000L

    enum class Result { DONE, FAILED, UNKNOWN, EXPIRED, SKIPPED_DUPLICATE, BUNDLE_MISMATCH, BUSY }
    enum class AttemptState { QUEUED, SENDING, DONE, UNKNOWN, FAILED, EXPIRED, BUNDLE_MISMATCH, SKIPPED_DUPLICATE, BUSY }

    fun bootCount(context: android.content.Context): Int =
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)

    fun dialRemainingMs(started: Long, now: Long): Long =
        if (started < 0 || now < started) 0 else (DIAL_LIMIT_MS - (now - started)).coerceAtLeast(0)

    data class TimeWindow(
        val bootCount: Int,
        val notBeforeElapsed: Long,
        val expiresElapsed: Long
    ) {
        fun canStart(boot: Int, elapsed: Long): Boolean =
            boot >= 0 && boot == bootCount && elapsed >= notBeforeElapsed && elapsed < expiresElapsed
    }

    /**
     * The server timestamp was generated somewhere within the request round trip.
     * Use the latest possible time for expiry and the earliest for notBefore.
     */
    fun timeWindow(
        serverTime: Long, notBefore: Long, expiresAt: Long,
        requestStartedElapsed: Long, responseElapsed: Long, bootCount: Int
    ): TimeWindow? {
        if (serverTime <= 0 || notBefore <= 0 || expiresAt <= notBefore ||
            requestStartedElapsed < 0 || responseElapsed < requestStartedElapsed || bootCount < 0) return null
        val roundTrip = responseElapsed - requestStartedElapsed
        return try {
            val earliestStart = Math.addExact(responseElapsed, maxOf(0L, Math.subtractExact(notBefore, serverTime)))
            val remaining = Math.subtractExact(Math.subtractExact(expiresAt, serverTime), roundTrip)
            val latestEnd = Math.addExact(responseElapsed, remaining)
            TimeWindow(bootCount, earliestStart, latestEnd)
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun resultAfterSend(confirmed: Boolean, definitelyNotSent: Boolean): Result = when {
        confirmed && definitelyNotSent -> Result.UNKNOWN
        confirmed -> Result.DONE
        definitelyNotSent -> Result.FAILED
        else -> Result.UNKNOWN
    }

    fun mayAttemptAgain(previous: Iterable<AttemptState>): Boolean =
        previous.all { it == AttemptState.FAILED || it == AttemptState.EXPIRED ||
            it == AttemptState.BUNDLE_MISMATCH || it == AttemptState.BUSY }

    fun validRetry(renewalId: String, manualRetry: Boolean, supersedes: String): Boolean =
        if (manualRetry) supersedes.isNotBlank() && renewalId != supersedes
        else supersedes.isBlank()

    fun resolutionStatus(outcome: String, commandState: String): String = when {
        outcome == "not_sent" && commandState == "DONE" -> Status.UNKNOWN
        outcome == "sent" -> Status.DONE
        outcome == "not_sent" -> Status.REJECTED
        else -> throw IllegalArgumentException("Invalid wallet resolution")
    }

    fun bundleMatches(bundle: Xirmo?, bundleId: Long, ussdAmount: Double): Boolean =
        bundle != null && bundle.id == bundleId && bundle.active && ussdAmount.isFinite() &&
            ussdAmount > 0 && bundle.price == ussdAmount

    fun localDepositId(tenant: String, payer: String, operatorTxid: String): String {
        require(tenant.isNotBlank() && SomaliPhone.isValid(payer) && operatorTxid.isNotBlank())
        val key = "${tenant.length}:$tenant:${payer.length}:$payer:$operatorTxid"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return "WD" + digest.joinToString("") { "%02x".format(it) }
    }

    fun serverTimeUpperBound(expiresAt: Long, window: TimeWindow, boot: Int, elapsed: Long): Long? {
        if (boot < 0 || boot != window.bootCount || elapsed < 0) return null
        return try {
            Math.addExact(expiresAt, Math.subtractExact(elapsed, window.expiresElapsed)).takeIf { it > 0 }
        } catch (_: ArithmeticException) {
            null
        }
    }
}
