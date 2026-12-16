package so.xirmo.auto

/**
 * Jawaabta USSD → sabab cad oo Soomaali ah (PIN khaldan, haraag yar, koodh khaldan…).
 * kind: "pin" waxay joojinaysaa safka (PIN khaldan oo dhowr jeer la isku dayo akoonka ayuu xiri karaa).
 */
object UssdErrors {

    data class Reason(val kind: String, val text: String, val notSent: Boolean)

    private val rules: List<Triple<String, Regex, Pair<String, Boolean>>> = listOf(
        Triple("cancel", Regex("Dealer ayaa joojiyay"),
            "⛔ Waa la joojiyay (Jooji) — hubi in xirmadu aysan bixin ka hor intaadan dib u dirin." to false),
        Triple("thirdparty", Regex("(?i)(third[- ]?party|times? out|return(s|ed)? an error|request (has )?failed|transaction (has )?failed|operation (has )?failed|could not be (processed|completed))"),
            "🔌 The telecom company's system did not answer (third-party error). The bundle was NOT confirmed — check with the customer, then Send again." to true),
        Triple("pin", Regex("(?i)(pin|lambarka sirta|furaha|password).{0,40}(khald|qald|wrong|incorrect|invalid|sax ma aha|ma saxna|not correct|error|qalad|ghalad)|" +
            "(khald|qald|wrong|incorrect|invalid).{0,20}(pin|password)"),
            "🔑 PIN-ka waa khaldan yahay — Settings-ka app-ka ku sax PIN-ka. Dirista waa la joojiyay si akoonku u xirmin." to true),
        Triple("blocked", Regex("(?i)(blocked|locked|xiran|la xiray|suspended|la hakiyay)"),
            "⛔ Akoonka/SIM-ka waa la xiray (blocked) — shirkadda la xiriir." to true),
        Triple("balance", Regex("(?i)(insufficient|not enough|ku filna|kuma filna|haraag.{0,25}(yar|ku fil)|low balance|lacag.{0,20}(kuma|ma) filna|balance.{0,15}(low|insufficient))"),
            "💰 Haraagaagu kuma filna — ku shub SIM-ka, kadib dib u dir." to true),
        Triple("mmi", Regex("(?i)(invalid mmi|connection problem|mmi code|unknown application|ussd code.{0,10}(invalid|unknown))"),
            "📵 Taleefanka ayaa diiday koodhka USSD — koodhku waa khaldan yahay (* … #), ama SIM-ka shabakad ma leh / SIM khaldan ayaa la doortay." to true),
        Triple("nonetwork", Regex("(?i)(not registered on (the )?network|no service|emergency calls only|mobile network (is )?not available|network not available|cellular network|no network|sim (card )?(not ready|absent|not inserted)|no sim|airplane mode|radio (is )?off|out of service|shabakad (ma|lama))"),
            "📶 The SIM has no network (not registered on network). The bundle was NOT sent — check the SIM signal, or choose the other SIM, then Send again." to true),
        Triple("number", Regex("(?i)((number|lambar|nambar|msisdn|subscriber|account|customer|user|macmiil).{0,30}(khald|qald|invalid|wrong|ma jiro|not exist|not found|not valid|unknown|does ?n.?t exist|not registered|ma diiwaan)|invalid (number|msisdn|recipient)|\\bno (such )?(subscriber|account|customer|user|number)|lama helin|ma jiro)"),
            "📞 Number-ka macmiilka waa khaldan yahay ama shirkaddan ma aha." to true),
        Triple("limit", Regex("(?i)(limit|xad|exceed)"),
            "📈 Xadka (limit) ayaa la gaaray — shirkadda ayaa diiday." to true),
        Triple("service", Regex("(?i)(try again|isku day mar kale|service.{0,15}(unavailable|not available)|system (error|busy)|network (error|busy)|temporarily|ma shaqeynayo|cilad)"),
            "📶 Adeegga shirkadda hadda ma shaqeynayo — in yar kadib isku day." to true),
        Triple("timeout", Regex("(?i)(waqtigii wuu dhamaaday|timeout|timed out)"),
            "⏱ Jawaab lama helin — Accessibility ma shidan yahay? Popup-ka ma la xiray? Hubi in xirmadu aysan bixin ka hor intaadan dib u dirin." to false),
        Triple("error", Regex("(?i)\\b(error|qalad|ghalad|fashil|failed|unsuccessful|lama guulaysan|ma guulaysan)\\b"),
            "❌ The telecom replied with an error — the bundle was NOT sent. Read the reply, fix it, then Send again." to true),
        Triple("refused", Regex("(?i)\\b(sorry|unable|cannot|can'?t|not allowed|denied|rejected|declined|not possible|ma suurtagal|lama oggola|waa la diiday|raali ahow)\\b"),
            "❌ The telecom refused the request — the bundle was NOT sent. Read the reply, fix it, then Send again." to true),
        Triple("unexpected", Regex("(?i)su'aal aan la filayn"),
            "❓ USSD-gu wuxuu weydiiyay su'aal aan la filayn — Jawaabaha xirmada hubi (menu-ga ayaa ka duwan)." to true)
    )

    fun explain(message: String): Reason? {
        for ((kind, rx, v) in rules) if (rx.containsMatchIn(message)) return Reason(kind, v.first, v.second)
        return null
    }
}
