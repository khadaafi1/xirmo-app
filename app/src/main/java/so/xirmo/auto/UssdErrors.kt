package so.xirmo.auto

/**
 * Jawaabta USSD → sabab cad oo Soomaali ah (PIN khaldan, haraag yar, koodh khaldan…).
 * kind: "pin" waxay joojinaysaa safka (PIN khaldan oo dhowr jeer la isku dayo akoonka ayuu xiri karaa).
 */
object UssdErrors {

    data class Reason(val kind: String, val text: String, val notSent: Boolean)

    private const val BALANCE_WORD = """(?:\b(?:balance|funds|credits?|money)\b|\b(?:lacag|haraag)\w*)"""
    private const val NOT_ENOUGH = """\b(?:insufficient|not\s+enough|kuguma\s+filna|kuma\s+filna)\b"""
    private val lowBalanceReply = Regex(
        """(?is)(?:$BALANCE_WORD.{0,25}$NOT_ENOUGH|$NOT_ENOUGH.{0,25}$BALANCE_WORD|""" +
            """\bharaag\w*.{0,25}\byar\b|\blacag\w*.{0,25}\b(?:kuma|ma)\s+filna\b|""" +
            """\bbalance\b.{0,25}\blow\b|\blow\b.{0,25}\bbalance\b)"""
    )

    private val rules: List<Triple<String, Regex, Pair<String, Boolean>>> = listOf(
        Triple("cancel", Regex("Dealer ayaa joojiyay|Cancelled by dealer"),
            "⛔ Cancelled — check that the bundle didn't go out before resending." to false),
        Triple("thirdparty", Regex("(?i)(third[- ]?party|times? out|return(s|ed)? an error|request (has )?failed|transaction (has )?failed|operation (has )?failed|could not be (processed|completed))"),
            "🔌 The telecom company's system did not answer (third-party error). The bundle was NOT confirmed — check with the customer, then Send again." to true),
        Triple("pin", Regex("(?i)(pin|lambarka sirta|furaha|password).{0,40}(khald|qald|wrong|incorrect|invalid|sax ma aha|ma saxna|not correct|error|qalad|ghalad)|" +
            "(khald|qald|wrong|incorrect|invalid).{0,20}(pin|password)"),
            "🔑 Wrong PIN — fix the PIN in the app Settings. Sending stopped so the account doesn't get locked." to true),
        Triple("blocked", Regex("(?i)(blocked|locked|xiran|la xiray|suspended|la hakiyay)"),
            "⛔ The account/SIM is blocked — contact the operator." to true),
        Triple("balance", Regex("(?i)(insufficient|not enough|ku filna|kuma filna|haraag.{0,25}(yar|ku fil)|low balance|lacag.{0,20}(kuma|ma) filna|balance.{0,15}(low|insufficient))"),
            "💰 Not enough balance — top up the SIM, then resend." to true),
        Triple("mmi", Regex("(?i)(invalid mmi|connection problem|mmi code|unknown application|ussd code.{0,10}(invalid|unknown))"),
            "📵 The phone rejected the USSD code — the code is wrong (* … #), or the SIM has no network / the wrong SIM was chosen." to true),
        Triple("nonetwork", Regex("(?i)(not registered on (the )?network|no service|emergency calls only|mobile network (is )?not available|network not available|cellular network|no network|sim (card )?(not ready|absent|not inserted)|no sim|airplane mode|radio (is )?off|out of service|shabakad (ma|lama))"),
            "📶 The SIM has no network (not registered on network). The bundle was NOT sent — check the SIM signal, or choose the other SIM, then Send again." to true),
        Triple("samenumber", Regex("(?is)\\bdiraha\\b.{0,30}\\bloo\\s+diraha\\b.{0,30}\\bkala\\s+duwan"),
            "📞 The sending SIM and the customer have the same number — the bundle was NOT sent. Check the customer's number." to true),
        Triple("number", Regex("(?i)((number|lambar|nambar|msisdn|subscriber|account|customer|user|macmiil).{0,30}(khald|qald|invalid|wrong|ma jiro|not exist|not found|not valid|unknown|does ?n.?t exist|not registered|ma diiwaan)|invalid (number|msisdn|recipient)|\\bno (such )?(subscriber|account|customer|user|number)|lama helin|ma jiro)"),
            "📞 The customer's number is wrong or not on this operator." to true),
        Triple("limit", Regex("(?i)(limit|xad|exceed)"),
            "📈 Limit reached — the operator refused." to true),
        Triple("service", Regex("(?i)(try again|isku day mar kale|service.{0,15}(unavailable|not available)|system (error|busy)|network (error|busy)|temporarily|ma shaqeynayo|cilad)"),
            "📶 The operator's service is down right now — try again shortly." to true),
        Triple("timeout", Regex("(?i)(waqtigii wuu dhamaaday|timeout|timed out)"),
            "⏱ No reply — is Accessibility on? Was the popup closed? Check the bundle didn't go out before resending." to false),
        Triple("error", Regex("(?i)\\b(error|qalad|ghalad|fashil|failed|unsuccessful|lama guulaysan|ma guulaysan)\\b"),
            "❌ The telecom replied with an error — the bundle was NOT sent. Read the reply, fix it, then Send again." to true),
        Triple("refused", Regex("(?i)\\b(sorry|unable|cannot|can'?t|not allowed|denied|rejected|declined|not possible|ma suurtagal|lama oggola|waa la diiday|raali ahow)\\b"),
            "❌ The telecom refused the request — the bundle was NOT sent. Read the reply, fix it, then Send again." to true),
        Triple("unexpected", Regex("(?i)su'aal aan la filayn|unexpected question"),
            "❓ USSD asked an unexpected question — check the bundle replies (the menu is different)." to true)
    )

    fun explain(message: String): Reason? {
        for ((kind, rx, v) in rules) if (rx.containsMatchIn(message)) return Reason(kind, v.first, v.second)
        return null
    }

    fun lowBalance(message: String): Reason? {
        if (!lowBalanceReply.containsMatchIn(message)) return null
        val (_, _, value) = rules.first { it.first == "balance" }
        return Reason("balance", value.first, value.second)
    }
}
