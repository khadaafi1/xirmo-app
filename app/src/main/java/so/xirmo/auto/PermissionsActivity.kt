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
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(BigText.wrap(base)) }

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
        if (receives) out.add(Step(R.drawable.ic_sms, "Payment SMS", "So the app can read EVC / eDahab / Zaad SMS when a customer pays.",
            granted(Manifest.permission.RECEIVE_SMS), true) { ask(Manifest.permission.RECEIVE_SMS) })
        if (sends) out.add(Step(R.drawable.ic_send, "Wicitaan (USSD)", "So the app can dial the bundle USSD code (e.g. *707#).",
            granted(Manifest.permission.CALL_PHONE), true) { ask(Manifest.permission.CALL_PHONE) })
        out.add(Step(R.drawable.ic_queue, "Phone & SIMs", "So the app can tell SIM 1 from SIM 2 (Hormuud, Somtel…) and send from the right SIM.",
            granted(Manifest.permission.READ_PHONE_STATE), true) { ask(Manifest.permission.READ_PHONE_STATE) })
        if (sends) out.add(Step(R.drawable.ic_check, "USSD access (Accessibility)",
            "Important! The app reads and answers the USSD popup (menu, number, PIN). It reads nothing else.",
            a11yOn(), true) { a11yDisclosure() })
        if (Build.VERSION.SDK_INT >= 33) out.add(Step(R.drawable.ic_warning, "Announcements", "Waiting list, low balance, announcements and promotions.",
            granted(Manifest.permission.POST_NOTIFICATIONS), false) { ask(Manifest.permission.POST_NOTIFICATIONS) })
        out.add(Step(R.drawable.ic_history, "Battery: don't stop", "So Android doesn't stop the app when the screen is off.",
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName), true) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        })
        out.add(Step(R.drawable.ic_download, "App update", "So the app can update itself (Install unknown apps).",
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
                "Xirmo Data uses Accessibility to:\n\n" +
                    "• read the USSD popup text (e.g. \"Enter number\", \"Enter PIN\")\n" +
                    "• reply to that popup and tap \"Send\"\n\n" +
                    "It only reads the USSD popup while a bundle is being sent. It never reads your messages, other apps or passwords. " +
                    "This information is never sent anywhere.\n\n" +
                    (if (Build.VERSION.SDK_INT >= 33) "If \"Restricted setting\" appears: first tap \"Open App info\", ⋮ (top right), then \"Allow restricted settings\".\n\n" else "") +
                    "Settings: Accessibility, Xirmo Data, On."
            )
            .setPositiveButton("Open Accessibility") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton("Open App info") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Not now", null)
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

    private var showList = false

    /** 3 simple steps (default). "Show all details" opens the full list below. */
    private fun render() {
        if (showList) { renderList(); return }
        page.removeAllViews()
        val list = Health.check(this)
        val by = list.associateBy { it.key }
        val groups = listOf(
            Triple("Allow permissions", "SMS, calls, SIM and notifications — one tap", listOf("sms", "calls", "sim", "notif")),
            Triple("Turn on USSD access", "Accessibility → XIRMO DATA → On. The app only reads the USSD popup.", listOf("ussd")),
            Triple("Battery & finish", "Unrestricted battery, SIM PIN and updates", listOf("battery", "pin", "install", "portal")))
        val state = groups.map { g -> g.third.mapNotNull { by[it] } }
        val okN = state.count { items -> items.all { it.ok || !it.required } && items.isNotEmpty() || items.isEmpty() }
        val cur = state.indexOfFirst { items -> items.any { !it.ok && it.required } }.let { if (it < 0) state.indexOfFirst { items -> items.any { !it.ok } } else it }
        page.text("Set up this phone", 22f, bold = true).setPadding(dp(4), dp(4), 0, dp(10))
        // progress: 3 bars
        val bars = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        page.addView(bars, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(7)).apply { bottomMargin = dp(14) })
        state.forEachIndexed { i, items ->
            val done = items.all { it.ok || !it.required }
            bars.addView(android.view.View(this).apply { background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(6f)
                setColor(if (done) C.SUCCESS else if (i == cur) C.PRIMARY else C.BORDER) } },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        state.forEachIndexed { i, items ->
            val g = groups[i]
            val done = items.all { it.ok || !it.required }
            val allOk = items.all { it.ok }
            val active = i == cur
            val c = page.card(bg = if (done && !active) alpha(C.SUCCESS, if (C.dark) 30 else 16) else C.CARD)
            (c.parent as? com.google.android.material.card.MaterialCardView)?.apply { if (active) { strokeWidth = dp(2); strokeColor = C.PRIMARY } }
            c.setPadding(dp(14), dp(12), dp(14), dp(12))
            c.row().apply {
                val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                t.text("${i + 1} · ${g.first}", 16f, bold = true)
                t.text(g.second, 12.5f, color = C.MUTED)
                text(if (allOk) "✓ Done" else if (done) "✓ OK" else if (active) "Now" else "—", 13.5f, bold = true,
                    color = if (done) C.SUCCESS else if (active) C.PRIMARY else C.MUTED).setPadding(dp(8), 0, 0, 0)
            }
            if (active || (!allOk && done)) items.filter { !it.ok }.forEach { it0 ->
                c.text("• " + it0.title + (if (it0.required) "" else "  (recommended)"), 13f, color = if (it0.required) C.DANGER else C.WARNING).setPadding(0, dp(6), 0, 0)
            }
            if (active) {
                when (i) {
                    0 -> c.button("Allow all", R.drawable.ic_check) { askAll() }
                    1 -> {
                        if (Build.VERSION.SDK_INT >= 33) c.text("\"Restricted setting\"? Tap Fix it for me — we open App info → ⋮ → Allow restricted settings.", 12.5f,
                            color = 0xFF92400E.toInt()).apply { setPadding(dp(10), dp(8), dp(10), dp(8)); background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10f); setColor(alpha(C.WARNING, 40)) } }
                        c.button("Open Accessibility", R.drawable.ic_check) { a11yDisclosure() }
                        if (Build.VERSION.SDK_INT >= 33) c.button("Fix it for me (restricted setting)", null, outlined = true) {
                            android.widget.Toast.makeText(this@PermissionsActivity, L("Tap ⋮ (top right) → Allow restricted settings, then come back"), android.widget.Toast.LENGTH_LONG).show()
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                    }
                    else -> items.filter { !it.ok }.forEach { it0 -> c.button(it0.title, null, outlined = !it0.required) { fixFor(it0.key) } }
                }
            }
        }
        val badReq = list.count { !it.ok && it.required }
        if (!Prefs(this).setupDone) {
            if (badReq == 0) page.button("✓ Required checks ready — Start", R.drawable.ic_check) {
                Prefs(this).setupDone = true
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish()
            } else page.button("Continue later", null, outlined = true) { Prefs(this).setupDone = true; finish() }
        } else if (badReq == 0) page.text(
            "✓ Required checks are ready ($okN/3)." + if (list.any { !it.ok && !it.required }) " Review recommended items above." else "",
            14f, bold = true, color = C.SUCCESS
        ).apply { gravity = android.view.Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        page.text("Show all details ›", 13.5f, bold = true, color = C.PRIMARY).apply {
            gravity = android.view.Gravity.CENTER; setPadding(0, dp(14), 0, dp(10)); setOnClickListener { showList = true; render() } }
    }

    /** Ask every missing runtime permission at once. */
    private fun askAll() {
        val role = Prefs(this).deviceRole
        val want = mutableListOf(Manifest.permission.READ_PHONE_STATE)
        if (role != "send") want.add(Manifest.permission.RECEIVE_SMS)
        if (role != "receive") want.add(Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= 33) want.add(Manifest.permission.POST_NOTIFICATIONS)
        val miss = want.filter { !granted(it) && declared(it) }
        if (miss.isEmpty()) render() else ActivityCompat.requestPermissions(this, miss.toTypedArray(), 7)
    }
    private fun declared(p: String) = try {
        packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(p) == true } catch (e: Exception) { false }

    private fun renderList() {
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
        page.button("← Simple setup (3 steps)", null, outlined = true) { showList = false; render() }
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
