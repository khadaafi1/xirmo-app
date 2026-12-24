package so.xirmo.auto

import android.app.Activity
import android.database.sqlite.SQLiteException
import android.os.Handler
import android.os.Looper
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException

internal data class PhoneMoveCounts(val sends: Int, val reports: Int, val other: Int, val review: Int, val queued: Int) {
    val unsynced: Int get() = sends + reports + other
}

internal object PhoneMove {
    internal fun counts(p: Prefs, db: Db): PhoneMoveCounts {
        val local = db.pendingPhoneData(p.licenseTenant)
        val other = JSONArray(p.pendingCustomerOps).length() + JSONArray(p.pendingBundleOps).length() +
            JSONArray(p.pendingRent).length() + JSONArray(p.pendingErrors).length() +
            p.pendingCustomers.split(";").count { it.isNotBlank() } + p.pendingAcks.split(",").count { it.isNotBlank() }
        return PhoneMoveCounts(local.sends, local.reports, other, local.reviewReports, local.queued)
    }

    internal fun message(state: PhoneMoveCounts, logout: Boolean, hasDeviceKey: Boolean, syncing: Boolean, result: String): String =
        buildString {
            append("Not yet synced: ${state.unsynced}")
            append("\nTransaction updates: ${state.sends} · Reports: ${state.reports} · Other changes: ${state.other}")
            if (state.unsynced > 0) append("\n\nSome updates are not yet acknowledged by the portal. Sync before changing phone.")
            else append("\n\nNo pending updates counted on this phone. This does not verify that all older records match the portal.")
            if (state.review > 0) append("\n\n${state.review} report(s) need review under the original company and cannot be moved to another phone.")
            if (state.queued > 0) append("\n\n${state.queued} item(s) are queued or processing on this phone. They do not move to a new phone.")
            append("\n\nDuplicate checks on this phone do not prevent another phone from sending the same payment. Coordinate sending phones with the owner.")
            if (logout && hasDeviceKey)
                append("\n\nThis phone can keep sending after logout until the owner removes it in the portal.")
            append("\n\nOn the new phone, log in and sync. Phone-only PINs and settings need to be set up again.")
            if (syncing) append("\n\nSyncing…")
            else if (result.isNotBlank()) append("\n\n$result")
        }

    fun show(activity: Activity, logout: (() -> Unit)? = null, offerPinRemoval: Boolean = false) {
        val p = Prefs(activity)
        val handler = Handler(Looper.getMainLooper())
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(24), activity.dp(8), activity.dp(24), activity.dp(8))
        }
        val details = TextView(activity).apply { textSize = 15f; setTextColor(C.TEXT) }
        box.addView(details)
        val wipe = if (offerPinRemoval) CheckBox(activity).apply {
            text = L("Also delete the PIN (I'm giving this phone to someone else)")
            box.addView(this)
        } else null
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(if (logout != null) "Log out?" else "Change phone / uninstall")
            .setView(box)
            .setNeutralButton("Sync now", null)
            .setNegativeButton(if (logout != null) "Cancel" else "Close", null)
        if (logout != null) builder.setPositiveButton("Log out") { _, _ ->
            if (wipe?.isChecked == true) p.clearPin()
            logout()
        }
        val dialog = builder.create()
        var draining = false
        var previous = 0
        var previousSyncAt = 0L
        var result = ""
        val update = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                val state = try {
                    counts(p, Db.get(activity))
                } catch (e: SQLiteException) {
                    android.util.Log.e("PhoneMove", "Could not count unsynced items", e)
                    null
                } catch (e: JSONException) {
                    android.util.Log.e("PhoneMove", "Could not read pending sync data", e)
                    null
                }
                if (state == null) {
                    draining = false
                    details.text = L("Could not check unsynced items. Do not change phone or uninstall until the problem is resolved.")
                } else {
                    if (draining && !SyncManager.isSyncing) {
                        if (state.unsynced > 0 && state.unsynced < previous && p.phoneActive) {
                            previous = state.unsynced
                            previousSyncAt = p.lastSyncOk
                            SyncManager.syncNow(activity)
                        } else {
                            draining = false
                            result = if (state.unsynced == 0 && p.lastSyncOk > previousSyncAt) "Sync completed; no items counted in this check remain pending."
                            else p.lastSyncError.ifBlank {
                                if (state.unsynced > 0) "Some items still need sync or owner review."
                                else "No sync completed. Check the connection or sign in again."
                            }
                        }
                    }
                    details.text = L(message(state, logout != null, p.deviceKey.isNotBlank(), draining || SyncManager.isSyncing, result))
                }
                dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL)?.isEnabled = !SyncManager.isSyncing && !draining
                handler.postDelayed(this, 1000)
            }
        }
        dialog.setOnDismissListener { handler.removeCallbacks(update) }
        dialog.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            try {
                previous = counts(p, Db.get(activity)).unsynced
                previousSyncAt = p.lastSyncOk
                draining = true
                result = ""
                SyncManager.syncNow(activity)
                handler.removeCallbacks(update)
                handler.post(update)
            } catch (e: SQLiteException) {
                android.util.Log.e("PhoneMove", "Could not count unsynced items", e)
                result = "Could not check unsynced items."
                handler.post(update)
            } catch (e: JSONException) {
                android.util.Log.e("PhoneMove", "Could not read pending sync data", e)
                result = "Could not check unsynced items."
                handler.post(update)
            }
        }
        handler.post(update)
    }
}
