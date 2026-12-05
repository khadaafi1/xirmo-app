package so.xirmo.auto

import org.json.JSONArray
import org.json.JSONObject

/** Go'aannada dealer-ka ee taleefanka → portal-ka Audit log (sync-ka xiga). */
object Audit {
    fun log(p: Prefs, action: String, details: String) {
        val a = try { JSONArray(p.pendingAudit) } catch (e: Exception) { JSONArray() }
        a.put(JSONObject().put("time", System.currentTimeMillis()).put("action", action).put("details", details.take(300)))
        while (a.length() > 100) a.remove(0)
        p.pendingAudit = a.toString()
    }

    fun pending(p: Prefs): JSONArray = try { JSONArray(p.pendingAudit) } catch (e: Exception) { JSONArray() }
}
