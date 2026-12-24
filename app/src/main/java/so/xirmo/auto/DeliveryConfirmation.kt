package so.xirmo.auto

import java.math.BigDecimal

enum class DeliveryType { LEGACY, DATA, AIRTIME, TRANSFER, REVIEW }

internal object DeliveryConfirmation {
    private val transfer = Regex(
        "(?i)-mycash-\\s*usd\\s*([0-9]+(?:\\.[0-9]{1,2})?)(?![0-9.])\\s+ayaad\\s+u\\s*(?:wareejisay|dirtay)\\s+[^()]{1,120}\\(\\s*((?:\\+?252|0)?[0-9]{9})\\s*\\)\\s*(?:tar|tariikhda)\\s*:"
    )
    private val airtime = Regex(
        "(?i)\\bconfirmed\\s*\\.\\s*you\\s+sell\\s*\\$\\s*\\+?([0-9]+(?:\\.[0-9]{1,2})?)(?![0-9.])\\s+of\\s+airtime\\s+to\\s+((?:\\+?252|0)?[0-9]{9})(?![0-9])"
    )
    private val negative = Regex("(?i)\\b(lama|laguma|ma|not|failed|cancelled|canceled|declined|rejected|unsuccessful|fashil|qalad)\\b")

    fun matches(type: DeliveryType, message: String, phone: String, amount: Double): Boolean {
        if (!SomaliPhone.isValid(phone) || !amount.isFinite() || amount <= 0 ||
            UssdErrors.explain(message) != null || negative.containsMatchIn(message)) return false
        val match = when (type) {
            DeliveryType.TRANSFER -> transfer.find(message)
            DeliveryType.AIRTIME -> airtime.find(message)
            DeliveryType.LEGACY, DeliveryType.DATA, DeliveryType.REVIEW -> null
        } ?: return false
        val expected = BigDecimal.valueOf(amount)
        val received = match.groupValues[1].toBigDecimalOrNull() ?: return false
        return received.compareTo(expected) == 0 &&
            SomaliPhone.normalize(match.groupValues[2]) == SomaliPhone.normalize(phone)
    }
}
