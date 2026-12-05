package so.xirmo.auto

import org.json.JSONObject

/**
 * Settings-ka taleefanka (PIN-ka MA AHA) → portal-ka ayaa lagu kaydiyaa sync kasta.
 * Marka app-ka dib loo rakibo oo la galo, si toos ah ayaa loo soo celiyaa.
 */
object SettingsBackup {
    fun export(p: Prefs): JSONObject = JSONObject()
        .put("senders", p.senders).put("mustContain", p.mustContain).put("amountRegex", p.amountRegex)
        .put("phoneRegex", p.phoneRegex).put("txidRegex", p.txidRegex).put("phoneDigits", p.phoneDigits)
        .put("successWords", p.successWords).put("simIndex", p.simIndex).put("ussdMode", p.ussdMode)
        .put("ussdStepMs", p.ussdStepMs).put("timeoutSec", p.timeoutSec).put("lenientSuccess", p.lenientSuccess)
        .put("showProgress", p.showProgress).put("autoEnabled", p.autoEnabled).put("deviceRole", p.deviceRole).put("lang", p.lang)

    fun restore(p: Prefs, o: JSONObject?) {
        if (o == null || o.length() == 0) return
        o.optString("senders").takeIf { it.isNotBlank() }?.let { p.senders = it }
        o.optString("mustContain").takeIf { it.isNotBlank() }?.let { p.mustContain = it }
        o.optString("amountRegex").takeIf { it.isNotBlank() }?.let { p.amountRegex = it }
        o.optString("phoneRegex").takeIf { it.isNotBlank() }?.let { p.phoneRegex = it }
        o.optString("txidRegex").takeIf { it.isNotBlank() }?.let { p.txidRegex = it }
        o.optString("successWords").takeIf { it.isNotBlank() }?.let { p.successWords = it }
        o.optString("ussdMode").takeIf { it.isNotBlank() }?.let { p.ussdMode = it }
        o.optString("deviceRole").takeIf { it.isNotBlank() }?.let { p.deviceRole = it }
        o.optString("lang").takeIf { it.isNotBlank() }?.let { p.lang = it }
        if (o.has("phoneDigits")) p.phoneDigits = o.optInt("phoneDigits", p.phoneDigits)
        if (o.has("simIndex")) p.simIndex = o.optInt("simIndex", p.simIndex)
        if (o.has("ussdStepMs")) p.ussdStepMs = o.optInt("ussdStepMs", p.ussdStepMs)
        if (o.has("timeoutSec")) p.timeoutSec = o.optInt("timeoutSec", p.timeoutSec)
        if (o.has("lenientSuccess")) p.lenientSuccess = o.optBoolean("lenientSuccess", p.lenientSuccess)
        if (o.has("showProgress")) p.showProgress = o.optBoolean("showProgress", p.showProgress)
        if (o.has("autoEnabled")) p.autoEnabled = o.optBoolean("autoEnabled", p.autoEnabled)
    }
}
