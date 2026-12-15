package so.xirmo.auto

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.GravityCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Navigation drawer: madax gradient ah (avatar, magac, dukaan, nooca), kadib bogagga,
 * kadib qalabka (Settings, ogolaanshaha, update, caawimaad) iyo Ka bax.
 */
fun MainActivity.buildDrawer(panel: NestedScrollView) {
    val prefs = Prefs(this)
    val db = Db.get(this)
    panel.removeAllViews()
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, insetBottom + dp(16)) }
    panel.addView(col)

    // ---------- Madaxa ----------
    val head = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), insetTop + dp(22), dp(22), dp(22))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, C.BRAND?.let { C.heroColors() } ?: intArrayOf(0xFF1E3A8A.toInt(), if (C.dark) 0xFF1D4ED8.toInt() else 0xFF2563EB.toInt())).apply {
            cornerRadii = floatArrayOf(0f, 0f, dp(28f), dp(28f), dp(28f), dp(28f), 0f, 0f)
        }
    }
    col.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
    val name = prefs.userName.ifBlank { prefs.userLogin.ifBlank { "Dealer" } }
    val initials = name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
    head.addView(TextView(this).apply {
        text = initials; textSize = 22f; gravity = Gravity.CENTER
        setTextColor(0xFF1E3A8A.toInt()); setTypeface(typeface, Typeface.BOLD)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.WHITE) }
    }, LinearLayout.LayoutParams(dp(60), dp(60)))
    head.text(name, 19f, bold = true, color = C.WHITE).setPadding(0, dp(14), 0, 0)
    val role = when (prefs.userRole) { "admin" -> "Admin"; "superadmin" -> "Superadmin"; else -> "Dealer" }
    head.text(role + (if (prefs.licenseName.isNotBlank()) "  •  ${prefs.licenseName}" else ""), 13f, color = alpha(C.WHITE, 210))
    val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
    head.addView(chips)
    fun chip(s: String, bg: Int, fg: Int) = chips.addView(TextView(this).apply {
        text = s; textSize = 11f; setTextColor(fg); setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(bg) }
    }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(6) })
    chip("v${Config.APP_VERSION}", alpha(C.WHITE, 40), C.WHITE)
    val left = License.daysLeft(prefs)
    if (prefs.licenseExpires > 0) chip("Kiro: $left maalmood", if (left <= 30) C.ACCENT else alpha(C.WHITE, 40), if (left <= 30) C.WHITE else C.WHITE)
    if (Updater.available(prefs)) chip("Update ✦", C.WHITE, C.PRIMARY)

    // ---------- Shay (item) ----------
    fun item(icon: Int, label: String, selected: Boolean = false, badge: Int = 0, danger: Boolean = false, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            if (selected) background = GradientDrawable().apply { cornerRadius = dp(30f); setColor(C.ROSE) }
            isClickable = true; isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                drawer.closeDrawer(GravityCompat.START)
                it.postDelayed({ onClick() }, 220)
            }
        }
        col.addView(r, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), dp(2), dp(12), dp(2)) })
        val tint = when { danger -> C.DANGER; selected -> C.PRIMARY; else -> C.MUTED }
        r.addView(android.widget.ImageView(this).apply {
            setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(tint)
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
        r.text(label, 15f, bold = selected, color = if (danger) C.DANGER else C.TEXT)
            .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        if (badge > 0) r.addView(TextView(this).apply {
            text = if (badge > 99) "99+" else "$badge"; textSize = 11f; setTextColor(C.WHITE); setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER; minWidth = dp(26)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(C.ACCENT) }
        })
    }
    fun label(s: String) = col.text(s.uppercase(), 11f, bold = true, color = C.MUTED).apply {
        letterSpacing = 0.08f; setPadding(dp(28), dp(18), 0, dp(6))
    }

    label("Bogagga")
    val t = currentTab
    item(R.drawable.ic_dashboard, "Dashboard", t == R.id.nav_dashboard) { selectTab(R.id.nav_dashboard) }
    item(R.drawable.ic_hourglass, "Waiting list", t == R.id.nav_waiting, db.count(Status.WAITING)) { selectTab(R.id.nav_waiting) }
    item(R.drawable.ic_history, "Taariikhda", t == R.id.nav_history) { selectTab(R.id.nav_history) }
    item(R.drawable.ic_tag, "Xirmooyinka", t == R.id.nav_bundles, db.bundles(true).size) { selectTab(R.id.nav_bundles) }
    item(R.drawable.ic_people, "Macaamiisha", t == R.id.nav_customers, db.customerCount()) { selectTab(R.id.nav_customers) }
    if (prefs.can("billing")) item(R.drawable.ic_money, "Billing", t == R.id.nav_billing) { selectTab(R.id.nav_billing) }

    label("Ficil degdeg ah")
    if (prefs.can("send")) item(R.drawable.ic_send, "Dir xirmo gacanta") { manualSend() }
    if (prefs.userRole == "admin" && prefs.can("b_add")) item(R.drawable.ic_add, "Xirmo cusub") { editBundle(null) }
    item(R.drawable.ic_money, "Hubi haraaga") {
        Balance.forceAll(this)
        android.widget.Toast.makeText(this, L("Haraaga waa la hubinayaa…"), android.widget.Toast.LENGTH_SHORT).show()
    }

    if (prefs.deviceRole != "receive") {
        label("SIM for bundles")
        val cg = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true; chipSpacingHorizontal = dp(6); setPadding(dp(28), 0, dp(20), 0) }
        col.addView(cg)
        val sims = SimHelper.sims(this)
        (listOf(-1 to "Auto") + (sims.map { it.slot }.ifEmpty { listOf(0, 1) }).map { it to simLabel(this, it) }).forEach { (slot, lbl) ->
            cg.addView(Chip(this).apply {
                text = lbl; isCheckable = true; isChecked = prefs.simIndex == slot || (slot == -1 && prefs.simIndex < 0)
                setOnClickListener {
                    if (prefs.simIndex == slot) return@setOnClickListener
                    prefs.simIndex = slot; Audit.log(prefs, "sim", lbl)
                    android.widget.Toast.makeText(this@buildDrawer, L(if (slot < 0) "Auto: each bundle uses its operator's SIM" else "Bundles will be sent with $lbl"), android.widget.Toast.LENGTH_SHORT).show()
                }
            })
        }
        col.text(if (prefs.simIndex < 0) "Auto: each bundle is sent with its operator's SIM" else "All bundles are sent with ${simLabel(this, prefs.simIndex)}", 11.5f, color = C.MUTED)
            .setPadding(dp(28), dp(2), dp(20), 0)
    }

    label("Qalabka")
    item(R.drawable.ic_settings, "Settings") { startActivity(Intent(this, SettingsActivity::class.java)) }
    item(R.drawable.ic_check, "Setup check" + Health.problems(this).size.let { if (it > 0) "  ⚠ $it" else "" }) { startActivity(Intent(this, PermissionsActivity::class.java)) }
    item(R.drawable.ic_download, "Check update") { Updater.check(this) }
    item(R.drawable.ic_info, "Caawimaad / La xiriir") {
        MaterialAlertDialogBuilder(this)
            .setTitle("Xirmo Data ${Config.APP_VERSION}")
            .setIcon(R.drawable.ic_info)
            .setMessage(
                "• Lacagta (EVC, eDahab, MyCash…) SMS ahaan ayay timaadaa → xirmada si toos ah ayaa loo diraa.\n" +
                    "• Lacag aan xirmo u diiwaan gashnayn → Waiting list.\n" +
                    "• USSD: {phone} {pin} {amount} {amount*}\n\n" +
                    (if (prefs.contact.isNotBlank()) "La xiriir: ${prefs.contact}" else "La xiriir maamulaha (superadmin).") +
                    "\n\nDeveloped by ${Config.DEVELOPER}\n${Config.DEVELOPER_URL}"
            )
            .setPositiveButton("OK", null)
            .setNeutralButton(Config.DEVELOPER) { _, _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Config.DEVELOPER_URL))) } catch (e: Exception) {}
            }.show()
    }

    col.addView(android.view.View(this).apply { setBackgroundColor(C.BORDER) },
        LinearLayout.LayoutParams(MATCH, dp(1)).apply { setMargins(dp(24), dp(14), dp(24), dp(6)) })
    item(R.drawable.ic_logout, "Ka bax (logout)", danger = true) {
        val wipe = android.widget.CheckBox(this).apply {
            text = L("Sidoo kale tirtir PIN-ka (taleefanka qof kale ayaan siinayaa)")
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), 0); addView(wipe) }
        MaterialAlertDialogBuilder(this)
            .setTitle("Ka bax?")
            .setMessage(if (prefs.deviceKey.isNotBlank()) "This phone keeps sending bundles and reporting to the portal. Only the admin can stop it (Portal → Phones → Remove).\n\n🔐 PINs and settings stay on this phone."
                else "🔐 PIN-ka iyo settings-ka taleefankan way sii kaydsanaanayaan — marka aad mar kale gasho dib uma gelinaysid.\n\nPortal-ka lama isku xiri doono ilaa aad mar kale gasho.")
            .setView(box)
            .setPositiveButton("Ka bax") { _, _ ->
                if (wipe.isChecked) prefs.clearPin()
                prefs.logout()
                startActivity(Intent(this, LoginActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                finish()
            }
            .setNegativeButton("Maya", null).show()
    }
    col.text("Xirmo Data • ${Config.APP_VERSION}", 11f, color = C.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) }
    col.text("Developed by ${Config.DEVELOPER}", 11f, bold = true, color = C.PRIMARY).apply {
        gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(12))
        setOnClickListener { try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Config.DEVELOPER_URL))) } catch (e: Exception) {} }
    }
}
