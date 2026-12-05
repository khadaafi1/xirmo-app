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
        page = scrollPage("Ogolaanshaha")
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

    private fun render() {
        page.removeAllViews()
        val list = steps()
        val done = list.count { it.ok }
        val req = list.filter { it.required }
        page.text("Diyaarinta taleefanka", 24f, bold = true).setPadding(dp(4), dp(4), 0, 0)
        page.text("$done / ${list.size} waa diyaar. Kuwa ✱ leh waa qasab si automatic-ku u shaqeeyo.", 13f, color = C.MUTED)
            .setPadding(dp(4), 0, 0, dp(12))

        list.forEach { s ->
            val c = page.card()
            c.row().apply {
                icon(s.icon, if (s.ok) C.SUCCESS else if (s.required) C.WARNING else C.MUTED, 42)
                val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
                t.text(s.title + if (s.required) " ✱" else "", 15f, bold = true)
                t.text(s.why, 12f, color = C.MUTED)
                text(if (s.ok) "✓" else "", 22f, bold = true, color = C.SUCCESS)
            }
            if (!s.ok) c.button("Shid", null, outlined = !s.required) { s.action() }
        }

        if (req.all { it.ok }) {
            page.button("Dhammaan waa diyaar — Bilow", R.drawable.ic_check) {
                Prefs(this).setupDone = true
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                finish()
            }
        } else {
            page.button("Hadhow sii wad", null, outlined = true) {
                Prefs(this).setupDone = true
                finish()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }
}
