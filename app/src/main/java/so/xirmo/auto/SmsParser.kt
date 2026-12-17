package so.xirmo.auto

import java.security.MessageDigest

data class Parsed(val amount: Double, val phone: String, val txid: String)

object SmsParser {

    /** Kaliya SMS ka yimid operator-ka ayaa la aaminayaa — SMS been ah xirmo ma keeni karo. */
    fun senderTrusted(prefs: Prefs, address: String): Boolean {
        val a = address.trim()
        return prefs.senderList().any { it.equals(a, ignoreCase = true) }
    }

    fun isPaymentSms(prefs: Prefs, body: String): Boolean =
        try { Regex(prefs.mustContain).containsMatchIn(body) } catch (e: Exception) { false }

    fun normalizePhone(prefs: Prefs, raw: String): String {
        val digits = raw.filter { it.isDigit() }
        val n = prefs.phoneDigits
        return if (n > 0 && digits.length > n) digits.takeLast(n) else digits
    }

    /** Wuxuu soo celiyaa (natiijo, khalad). */
    fun parse(prefs: Prefs, body: String): Pair<Parsed?, String> {
        return try {
            val m = Regex(prefs.amountRegex).find(body) ?: return null to "Amount not found"
            val amountStr = m.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return null to "Amount not found"
            val amount = amountStr.replace(",", ".").toDoubleOrNull()
                ?: return null to "Amount not understood: $amountStr"
            if (amount <= 0.0) return null to "Amount is 0 — check the amount regex (Settings)"

            val phoneRaw = Regex(prefs.phoneRegex).find(body)?.groupValues?.getOrNull(1)
                ?: return null to "Number not found"
            val phone = normalizePhone(prefs, phoneRaw)

            val txid = Regex(prefs.txidRegex).find(body)?.groupValues?.getOrNull(1)
                ?: ("H" + sha1(body).take(16)) // haddii ID uusan jirin, SMS-ka laftiisa ayaa ID noqonaya

            Parsed(amount, phone, txid) to ""
        } catch (e: Exception) {
            null to "Regex khaldan: ${e.message}"
        }
    }

    fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
