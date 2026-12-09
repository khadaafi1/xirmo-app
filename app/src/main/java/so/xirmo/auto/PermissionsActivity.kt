package so.xirmo.auto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Hage ogolaanshaha: tallaabo-tallaabo u shid wixii app-ku u baahan yahay — gaar ahaan
 * USSD access (Accessibility) oo xirmooyinka si automatic ah u dira.
 */
class PermissionsActivity : AppCompatActivity() {

    private lateinit var page: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        C.init(this)
        page = scrollPage("Setup check")
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun a11yOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return QueueManager.serviceAlive || s.contains("$packageName/")
    }

    data class Step(val icon: Int, val title: String, val why: String, val ok: Boolean, val required: Boolean, val action: () -> Unit)

    @SuppressLint("BatteryLife")
    private fun steps(): List<Step> {
        val prefs = Prefs(this)
        val sends = prefs.deviceRole != "receive"
        val receives = prefs.deviceRole != "send"
        val out = mutableListOf<Step>()
        if (receives) out.add(Step(R.drawable.ic_sms, "SMS-ka lacagta", "Si app-ku u akhriyo SMS-ka EVC / eDahab / Zaad marka macmiil lacag soo diro.",
            granted(Manifest.permission.RECEIVE_SMS), true) { ask(Manifest.permission.RECEIVE_SMS) })
        if (sends) out.add(Step(R.drawable.ic_send, "Wicitaan (USSD)", "Si app-ku u garaaco code-ka USSD-ga (tusaale *707#) ee xirmada lagu diro.",
            granted(Manifest.permission.CALL_PHONE), true) { ask(Manifest.permission.CALL_PHONE) })
        out.add(Step(R.drawable.ic_queue, "Taleefanka & SIM-yada", "Si app-ku u garto SIM 1 iyo SIM 2 (Hormuud, Somtel…) oo xirmada ugu diro SIM-ka saxda ah.",
            granted(Manifest.permission.READ_PHONE_STATE), true) { ask(Manifest.permission.READ_PHONE_STATE) })
        if (sends) out.add(Step(R.drawable.ic_check, "USSD access (Accessibility)",
            "Muhiim! App-ku wuxuu akhriyaa popup-ka USSD-ga oo ku jawaabaa (menu, number, PIN). Wax kale ma akhriyo.",
            a11yOn(), true) { a11yDisclosure() })
        if (Build.VERSION.SDK_INT >= 33) out.add(Step(R.drawable.ic_warning, "Ogeysiisyada", "Waiting list, haraag yar, ogeysiisyada iyo promotion-ka.",
            granted(Manifest.permission.POST_NOTIFICATIONS), false) { ask(Manifest.permission.POST_NOTIFICATIONS) })
        out.add(Step(R.drawable.ic_history, "Battery: ha joojin", "Si Android uusan u xirin app-ka marka shaashaddu xiran tahay.",
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName), true) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        })
        out.add(Step(R.drawable.ic_download, "Update-ka app-ka", "Si app-ku isu cusboonaysiiyo (Install unknown apps).",
            packageManager.canRequestPackageInstalls(), false) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        })
        return out
    }

    private fun ask(p: String) = ActivityCompat.requestPermissions(this, arrayOf(p), 7)

    /** Sharaxaad cad (Google ayaa u baahan) ka hor inta aan Accessibility la furin. */
    private fun a11yDisclosure() {
        MaterialAlertDialogBuilder(this)
            .setTitle("USSD access")
            .setMessage(
                "Xirmo Auto wuxuu isticmaalaa Accessibility si uu:\n\n" +
                    "• u akhriyo qoraalka popup-ka USSD-ga (tusaale \"Geli number\", \"Geli PIN\")\n" +
                    "• ugu jawaabo popup-kaas oo riixo \"Send\"\n\n" +
                    "Kaliya popup-ka USSD-ga ayuu akhriyaa, marka xirmo la dirayo. Ma akhriyo fariimahaaga, apps-ka kale iyo password-yada. " +
                    "Xogtaas meelna looma diro.\n\n" +
                    (if (Build.VERSION.SDK_INT >= 33) "Haddii \"Restricted setting\" kuu soo baxdo: marka hore riix \"Fur App info\", ⋮ (sare midig), kadib \"Allow restricted settings\".\n\n" else "") +
                    "Settings: Accessibility, Xirmo Auto, Shid."
            )
            .setPositiveButton("Fur Accessibility") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton("Fur App info") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Hadda maya", null)
            .show()
    }

    private fun fixFor(key: String) {
        when (key) {
            "sms" -> ask(Manifest.permission.RECEIVE_SMS)
            "ussd" -> a11yDisclosure()
            "calls" -> ask(Manifest.permission.CALL_PHONE)
            "sim" -> if (!granted(Manifest.permission.READ_PHONE_STATE)) ask(Manifest.permission.READ_PHONE_STATE)
                     else android.widget.Toast.makeText(this, L("Put a SIM card in the phone"), android.widget.Toast.LENGTH_LONG).show()
            "portal" -> { SyncManager.syncNow(this); android.widget.Toast.makeText(this, L("Syncing with the portal…"), android.widget.Toast.LENGTH_SHORT).show()
                          page.postDelayed({ render() }, 4000) }
            "battery" -> try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
                         catch (e: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            "notif" -> if (Build.VERSION.SDK_INT >= 33) ask(Manifest.permission.POST_NOTIFICATIONS)
            "pin" -> startActivity(Intent(this, MainActivity::class.java).putExtra("askPin", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            "install" -> startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        }
    }

    private fun render() {
        page.removeAllViews()
        val list = Health.check(this)
        val done = list.count { it.ok }
        val bad = list.filter { !it.ok }
        val badReq = bad.count { it.required }
        // --- Score card ---
        val sc = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
            val c1 = if (badReq > 0) 0xFFB45309.toInt() else if (bad.isNotEmpty()) 0xFF1D4ED8.toInt() else 0xFF047857.toInt()
            val c2 = if (badReq > 0) 0xFF92400E.toInt() else if (bad.isNotEmpty()) 0xFF1E3A8A.toInt() else 0xFF065F46.toInt()
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply { cornerRadius = dp(22f) }
        }
        page.addView(sc, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        sc.addView(GoalRing(this).apply { pct = done.toFloat() / list.size.coerceAtLeast(1); caption = "$done/${list.size}" },
            LinearLayout.LayoutParams(dp(62), dp(62)).apply { marginEnd = dp(14) })
        val st = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sc.addView(st, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        st.text(when { bad.isEmpty() -> "Everything is ready"; bad.size == 1 -> "1 thing needs fixing"; else -> "${bad.size} things need fixing" }, 17f, bold = true, color = C.WHITE)
        st.text(when { badReq > 0 -> "Fix them so bundles are sent without stopping."; bad.isNotEmpty() -> "Required items are OK. Fix the rest for the best results."
                       else -> "This phone is set up correctly." }, 12.5f, color = alpha(C.WHITE, 215))
        // --- Lists ---
        fun section(title: String, items: List<Health.Item>) {
            if (items.isEmpty()) return
            page.text(title, 11.5f, bold = true, color = C.MUTED).apply { letterSpacing = 0.08f; setPadding(dp(4), dp(14), 0, dp(2)) }
            items.forEach { it0 ->
                val c = page.card()
                c.setPadding(dp(12), dp(10), dp(12), dp(10))
                c.row().apply {
                    val col = if (it0.ok) C.SUCCESS else if (it0.required) C.DANGER else C.WARNING
                    addView(android.widget.TextView(context).apply {
                        text = if (it0.ok) "✓" else "!"; textSize = 16f; gravity = android.view.Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(col)
                        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(11f); setColor(alpha(col, 36)) }
                    }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) })
                    val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    t.text(it0.title, 14.5f, bold = true)
                    t.text(it0.detail, 12f, color = C.MUTED)
                    if (!it0.ok) addView(com.google.android.material.button.MaterialButton(context).apply {
                        text = L("Fix"); textSize = 13f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                        setPadding(dp(14), dp(6), dp(14), dp(6)); cornerRadius = dp(18)
                        setOnClickListener { fixFor(it0.key) }
                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
                }
            }
        }
        section("REQUIRED", list.filter { it.required })
        section("RECOMMENDED", list.filter { !it.required })
        page.button("Check again", R.drawable.ic_history, outlined = true) { render() }
        if (!Prefs(this).setupDone) {
            if (badReq == 0) page.button("Everything required is ready — Start", R.drawable.ic_check) {
                Prefs(this).setupDone = true
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish()
            } else page.button("Continue later", null, outlined = true) { Prefs(this).setupDone = true; finish() }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }
}
