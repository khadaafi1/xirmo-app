package so.xirmo.auto

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject

/** After the app is installed again: bring back the finished payments of the last 30 days from the portal. */
object History {
    fun restore(ctx: Context, p: Prefs) {
        val db = Db.get(ctx)
        if (db.txns(null, 1).isNotEmpty()) return            // only on an empty phone
        val res = Api.post(p.serverUrl.ifBlank { Config.PORTAL_URL }, JSONObject().put("action", "history").put("token", p.token)
            .put("device", p.deviceId).put("deviceKey", p.deviceKey))
        val arr = res.optJSONArray("txns") ?: return
        var maxUpd = 0L
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val st = o.optString("status")
                if (st !in setOf(Status.DONE, Status.REJECTED, Status.REFUNDED)) continue   // never anything that could be sent again
                val upd = o.optLong("updated").takeIf { it > 0 } ?: o.optLong("created")
                val v = ContentValues().apply {
                    put("txid", "R:" + o.optString("txid")); put("phone", o.optString("phone")); put("amount", o.optDouble("amount"))
                    put("payer", o.optString("payer"))
                    if (o.isNull("bundleId")) putNull("bundle_id") else put("bundle_id", o.optLong("bundleId"))
                    put("status", st); put("note", o.optString("note")); put("sms", o.optString("sms"))
                    put("created", o.optLong("created")); put("updated", upd)
                    put("sync_revision", 1); put("synced_revision", 1)
                }
                if (w.insertWithOnConflict("txns", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) maxUpd = maxOf(maxUpd, upd)
            }
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        // restored rows are already in the portal → never upload them again
        if (maxUpd > p.lastPushAt) p.lastPushAt = maxUpd
    }
}
