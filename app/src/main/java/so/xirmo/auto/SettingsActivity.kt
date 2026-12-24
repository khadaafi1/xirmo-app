package so.xirmo.auto

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Settings, short: account + both balances, then Essentials (SIM PINs first), Customers & security, App.
 * Every change saves at once. Technical options live in AdvancedSettingsActivity.
 */
class SettingsActivity : AppCompatActivity() {
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(BigText.wrap(base)) }
    override fun onUserInteraction() { super.onUserInteraction(); AppLock.touch() }

    private var built = false
    private val portalHandler = Handler(Looper.getMainLooper())
    private var portalStatusView: TextView? = null
    private var portalDetailView: TextView? = null
    private var portalDotView: TextView? = null
    private var portalProgressView: ProgressBar? = null
    private var portalSyncButton: TextView? = null
    private val fileWorker = Executors.newSingleThreadExecutor()
    private var logoOwner: ReceiptBranding.Owner? = null
    private val logoLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val owner = logoOwner
        logoOwner = null
        if (uri != null && owner != null) {
            fileWorker.execute {
                try {
                    ReceiptBranding.save(this, owner, uri)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(this, L("Receipt logo saved"), Toast.LENGTH_SHORT).show()
                            build()
                        }
                    }
                } catch (e: IOException) { reportFileFailure("Could not save receipt logo", e) }
                catch (e: SecurityException) { reportFileFailure("Could not save receipt logo", e) }
            }
        } else if (uri != null) Toast.makeText(this, L("Choose the logo again"), Toast.LENGTH_LONG).show()
    }
    private val portalWatcher = object : Runnable {
        override fun run() {
            updatePortalSyncUi()
            if (!isFinishing) portalHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val account = savedInstanceState?.getString("logoAccount")
        val company = savedInstanceState?.getString("logoCompany")
        if (account != null && company != null) logoOwner = ReceiptBranding.Owner(account, company)
        C.init(this)
        build()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        logoOwner?.let { outState.putString("logoAccount", it.account); outState.putString("logoCompany", it.company) }
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (built) build() // back from Setup check / Advanced / PIN → fresh values
        built = true
        portalHandler.removeCallbacks(portalWatcher)
        portalHandler.post(portalWatcher)
    }

    override fun onPause() {
        portalHandler.removeCallbacks(portalWatcher)
        super.onPause()
    }

    override fun onDestroy() {
        fileWorker.shutdown()
        super.onDestroy()
    }

    private fun reportFileFailure(action: String, error: Exception) {
        Log.e("SettingsActivity", action, error)
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this, "$action: ${error.message ?: "Unknown error"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updatePortalSyncUi() {
        val p = Prefs(this)
        val syncing = SyncManager.isSyncing
        val status = portalStatusView ?: return
        val detail = portalDetailView ?: return
        portalProgressView?.visibility = if (syncing) android.view.View.VISIBLE else android.view.View.GONE
        portalSyncButton?.apply {
            isEnabled = !syncing
            text = if (syncing) "Syncing…" else "Sync now"
            alpha = if (syncing) 0.65f else 1f
        }
        when {
            syncing -> {
                status.text = L("Connecting securely to the portal…")
                status.setTextColor(C.INFO)
                detail.text = L("Sending updates and checking for new data")
            }
            p.lastSyncError.isNotBlank() -> {
                status.text = L("Portal connection needs attention")
                status.setTextColor(C.DANGER)
                detail.text = p.lastSyncError.take(90)
            }
            p.lastSyncOk > 0L -> {
                val ago = (System.currentTimeMillis() - p.lastSyncOk).coerceAtLeast(0L)
                status.text = if (ago < 15 * 60_000L) L("Portal connected") else L("Last portal connection")
                status.setTextColor(if (ago < 15 * 60_000L) C.SUCCESS else C.WARNING)
                detail.text = L("Last successful sync ${agoText(ago)}")
            }
            else -> {
                status.text = L("Portal not connected yet")
                status.setTextColor(C.WARNING)
                detail.text = L("Tap Sync now to connect")
            }
        }
        val color = status.currentTextColor
        portalDotView?.apply {
            setTextColor(color)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(alpha(color, 42))
            }
        }
    }

    private fun build() {
        portalHandler.removeCallbacks(portalWatcher)
        val page = scrollPage("Settings")
        val p = Prefs(this)

        // ---------- account ----------
        val acc = page.card(bg = C.PRIMARY2)
        acc.row().apply {
            addView(TextView(context).apply {
                text = (p.userName.ifBlank { p.userLogin }.take(1)).uppercase(); textSize = 18f; gravity = Gravity.CENTER
                setTextColor(C.PRIMARY2); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.WHITE) }
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
            val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text("${p.userName.ifBlank { p.userLogin }} • ${if (p.userRole == "admin") "Admin" else "Dealer"}", 16f, bold = true, color = C.WHITE)
            if (p.licenseExpires > 0) t.text("${p.licenseName} • rental ${License.daysLeft(p)} days left", 12.5f, color = alpha(C.WHITE, 220))
        }
        val portalCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f)
                setColor(0x20FFFFFF)
                setStroke(dp(1), 0x35FFFFFF)
            }
        }
        acc.addView(portalCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
        portalCard.row().apply {
            val dot = TextView(this@SettingsActivity).apply {
                text = "●"; textSize = 15f; gravity = Gravity.CENTER
                setTextColor(C.SUCCESS)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x26FFFFFF) }
            }
            portalDotView = dot
            addView(dot, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })
            val info = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
            portalStatusView = info.text("", 13f, bold = true, color = C.WHITE).apply { maxLines = 1 }
            portalDetailView = info.text("", 11.5f, color = alpha(C.WHITE, 220)).apply { maxLines = 2 }
            portalSyncButton = TextView(this@SettingsActivity).apply {
                text = L("Sync now"); textSize = 12f; setTextColor(C.WHITE)
                typeface = C.boldFace
                setPadding(dp(11), dp(8), dp(11), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(alpha(C.WHITE, 45)) }
                setOnClickListener { SyncManager.syncNow(this@SettingsActivity); updatePortalSyncUi() }
            }
            addView(portalSyncButton, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
        }
        portalProgressView = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(C.WHITE)
            visibility = android.view.View.GONE
        }
        portalCard.addView(portalProgressView, LinearLayout.LayoutParams(MATCH, dp(3)).apply { topMargin = dp(8) })
        updatePortalSyncUi()

        // ---------- the two balances ----------
        val bal = page.row().apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(4) }
        fun balCard(title: String, lines: List<Triple<String, String, Int>>, foot: String, empty: String) {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply { cornerRadius = dp(18f); setColor(C.CARD); setStroke(dp(1), C.BORDER) }
            }
            bal.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                if (bal.childCount > 0) marginStart = dp(8) })
            c.text(title, 11f, bold = true, color = C.MUTED).letterSpacing = 0.06f
            if (lines.isEmpty()) c.text(empty, 12.5f, color = C.MUTED).setPadding(0, dp(6), 0, 0)
            lines.take(4).forEach { (n, v, col) ->
                c.row().apply {
                    setPadding(0, dp(5), 0, 0)
                    text(n, 13.5f).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                    text(v, 15f, bold = true, color = col)
                }
            }
            if (foot.isNotBlank() && lines.isNotEmpty()) c.text(foot, 10.5f, color = C.MUTED).setPadding(0, dp(6), 0, 0)
        }
        val data = Balance.list(p)
        val dataT = Balance.checks(p).maxOfOrNull { Balance.time(p, it.operator) } ?: 0L
        balCard("📶  DATA BALANCE", data.map { (op, v, low) -> Triple(op, v + if (low) " ⚠" else "", if (low) C.WARNING else C.TEXT) },
            if (dataT > 0) "SIM • checked " + DateFormat.format("HH:mm", dataT) else "SIM",
            "Set balance checks in the portal (Settings → Balance)")
        val wal = Wallets.list(p)
        balCard("💵  MONEY BALANCE", wal.map { (n, v, _) -> Triple(n, v, C.TEXT) },
            wal.firstOrNull()?.third?.let { "From payment SMS • " + DateFormat.format("HH:mm", it) } ?: "",
            "Shows after the next payment SMS")

        // ---------- essentials ----------
        page.settingsHeader("Essentials")
        val sends = p.deviceRole != "receive"
        if (sends) {
            val (sum, ok) = pinSummary(this, p)
            page.settingsGroup(highlight = if (ok) null else C.DANGER).settingsRow(R.drawable.ic_key, if (ok) C.SUCCESS else C.DANGER,
                "SIM PINs", sum, value = if (ok) "Change ›" else "Set ›", valueColor = if (ok) C.PRIMARY else C.DANGER,
                subColor = if (ok) C.MUTED else C.DANGER) { pinSheet { build() } }
        }
        val g1 = page.settingsGroup()
        g1.settingsRow(R.drawable.ic_company, C.INFO, "Receipt contact",
            if (p.licenseName.isBlank() || p.userLogin.isBlank()) "Sign in and sync your company name first"
            else "${p.licenseName} · ${p.receiptContact.ifBlank { "Not set" }}") {
            if (p.licenseName.isBlank() || p.userLogin.isBlank()) {
                Toast.makeText(this, L("Sign in and sync your company name before setting a receipt contact"), Toast.LENGTH_LONG).show()
            } else {
                val company = p.licenseName
                val account = p.userLogin
                val f = FormSheet(this, "Receipt contact", company, R.drawable.ic_company)
                f.info("Customer-facing contact, saved on this phone for this company and account.", C.INFO)
                val contact = f.field("Contact details", p.receiptContact, hint = "Phone, WhatsApp or email")
                f.actions("Save", R.drawable.ic_check, onPrimary = {
                    val value = contact.text.toString().trim()
                    if (company != p.licenseName || account != p.userLogin) {
                        f.error("The company or account changed. Reopen this setting."); false
                    } else if (value.length > 100 || value.contains('\n')) {
                        f.error("Use a single line of at most 100 characters"); false
                    } else { p.receiptContact = value; build(); true }
                })
                f.show()
            }
            val owner = ReceiptBranding.owner(p)
            g1.settingsRow(R.drawable.ic_company, C.PRIMARY, "Receipt logo",
                if (owner == null) "Sign in and sync your company name first"
                else if (ReceiptBranding.hasLogo(this, owner)) "Logo saved on this phone" else "No logo selected") {
                if (owner == null) Toast.makeText(this, L("Sign in and sync your company name first"), Toast.LENGTH_LONG).show()
                else {
                    val dialog = MaterialAlertDialogBuilder(this).setTitle("Receipt logo")
                        .setMessage("Choose an image you have permission to use. It stays on this phone and appears on shared receipts.")
                        .setPositiveButton("Choose image") { _, _ -> logoOwner = owner; logoLauncher.launch(arrayOf("image/*")) }
                        .setNegativeButton("Cancel", null)
                    if (ReceiptBranding.hasLogo(this, owner)) dialog.setNeutralButton("Remove") { _, _ ->
                        try { ReceiptBranding.remove(this, owner); build() }
                        catch (e: IOException) { reportFileFailure("Could not remove receipt logo", e) }
                    }
                    dialog.show()
                }
            }
        }
        g1.settingsRow(R.drawable.ic_bolt, C.PRIMARY2, "Automatic sending", "Send the customer's first available bundle when fully paid", switch = p.autoEnabled,
            onSwitch = { _, c -> p.autoEnabled = c; Audit.log(p, "automatic", (if (c) "shid" else "dami") + " • settings")
                if (c) QueueManager.kick(this); SyncManager.syncSoon(this); XirmoWidget.update(this) })
        val roles = listOf("both" to "Receives payments + sends bundles", "receive" to "Receives payments only (EVC SIM)", "send" to "Sends bundles only (data SIM)")
        g1.settingsRow(R.drawable.ic_phone, C.PURPLE, "This phone", roles.firstOrNull { it.first == p.deviceRole }?.second ?: roles[0].second) {
            val f = FormSheet(this, "This phone", "Two phones? Pick \"Receives\" on the EVC phone and \"Sends\" on the other", R.drawable.ic_phone)
            val pick = f.chips(roles.map { it.second }, roles.indexOfFirst { it.first == p.deviceRole }.coerceAtLeast(0))
            f.actions("Save", R.drawable.ic_check, onPrimary = {
                roles.getOrNull(pick())?.let { p.deviceRole = it.first }; SyncManager.syncSoon(this); build(); true })
            f.show()
        }
        if (sends) {
            val sims = SimHelper.sims(this)
            val simNow = if (p.simIndex < 0) "Auto — the bundle's company SIM" else simLabel(this, p.simIndex)
            g1.settingsRow(R.drawable.ic_sim, C.INFO, "SIM for bundles", simNow) {
                val slots = sims.map { it.slot }.ifEmpty { listOf(0, 1) }
                val opts = listOf("Auto — the bundle's company SIM (recommended)") + slots.map { simLabel(this, it) }
                val f = FormSheet(this, "SIM for bundles", "Refunds and balance checks always use their own company's SIM", R.drawable.ic_sim)
                val pick = f.chips(opts, if (p.simIndex < 0) 0 else slots.indexOf(p.simIndex) + 1)
                f.actions("Save", R.drawable.ic_check, onPrimary = {
                    val i = pick(); p.simIndex = if (i <= 0) -1 else slots[i - 1]; build(); true })
                f.show()
            }
        }

        // ---------- customers & security ----------
        page.settingsHeader("Customers & security")
        val g2 = page.settingsGroup()
        g2.settingsRow(R.drawable.ic_lock, C.WARNING, "App lock", "Fingerprint, face or a 4-digit passcode", switch = p.appLock,
            onSwitch = { sw, c ->
                if (!c) { p.appLock = false; return@settingsRow }
                AppLock.confirmEnable(this) { ok -> p.appLock = ok; if (!ok) sw.isChecked = false
                    else Toast.makeText(this, L("App lock is on"), Toast.LENGTH_SHORT).show() }
            })
        val wOpts = listOf(0 to "Never", 1 to "1 hour", 3 to "3 hours", 6 to "6 hours", 24 to "24 hours")
        g2.settingsRow(R.drawable.ic_hourglass, C.WARNING, "Clear old Waiting", "No decision after this time → cleared (kept in History, not refunded)",
            value = wOpts.firstOrNull { it.first == p.waitClearHours }?.second ?: "${p.waitClearHours} h") {
            MaterialAlertDialogBuilder(this).setTitle("Clear Waiting after")
                .setSingleChoiceItems(wOpts.map { it.second }.toTypedArray(), wOpts.indexOfFirst { it.first == p.waitClearHours }.coerceAtLeast(0)) { d, w ->
                    p.waitClearHours = wOpts[w].first; d.dismiss(); build() }.setNegativeButton("Cancel", null).show()
        }
        g2.settingsRow(R.drawable.ic_moon, C.PURPLE, "Nightly summary", "22:00 notification", switch = p.nightly,
            onSwitch = { _, c -> p.nightly = c; Nightly.schedule(this) })

        // ---------- sound & display ----------
        page.settingsHeader("Sound & display")
        val gs = page.settingsGroup()
        val sName = { Sounds.CHOICES.firstOrNull { it.first == p.cashSound }?.second ?: "Ka-ching" }
        var cashSoundValue: TextView? = null
        fun chooseCashSound(onCancel: (() -> Unit)? = null) {
            var chosen = false
            var cancelled = false
            fun cancelIfUnchosen() {
                if (!chosen && !cancelled) {
                    cancelled = true
                    onCancel?.invoke()
                }
            }
            val dialog = MaterialAlertDialogBuilder(this).setTitle("Choose cash sound")
                .setSingleChoiceItems(Sounds.CHOICES.map { it.second }.toTypedArray(),
                    Sounds.CHOICES.indexOfFirst { it.first == p.cashSound }.coerceAtLeast(0)) { d, w ->
                    chosen = true
                    p.cashSound = Sounds.CHOICES[w].first
                    cashSoundValue?.text = "▶ " + sName()
                    Sounds.play(this, p.cashSound)
                    d.dismiss()
                }
                .setNegativeButton("Cancel") { _, _ -> cancelIfUnchosen() }
                .create()
            dialog.setOnCancelListener { cancelIfUnchosen() }
            dialog.show()
        }
        lateinit var cashSoundRow: android.view.View
        lateinit var cashSoundDivider: android.view.View
        gs.settingsRow(R.drawable.ic_money, C.SUCCESS, "Cash sound", "Plays when money arrives", switch = p.cashSound.isNotBlank(),
            onSwitch = { sw, c ->
                p.cashSound = if (c) "kaching" else ""
                val visibility = if (c) android.view.View.VISIBLE else android.view.View.GONE
                cashSoundRow.visibility = visibility
                cashSoundDivider.visibility = visibility
                if (c) chooseCashSound { sw.isChecked = false }
            })
        val cashSoundSubtitle = gs.settingsRow(R.drawable.ic_bolt, C.PRIMARY, "Sound",
            Sounds.CHOICES.joinToString(" · ") { it.second }, value = "▶ " + sName()) { chooseCashSound() }
        cashSoundRow = cashSoundSubtitle.parent.parent as android.view.View
        cashSoundDivider = gs.getChildAt(gs.indexOfChild(cashSoundRow) - 1)
        cashSoundValue = (cashSoundRow as LinearLayout).getChildAt(2) as TextView
        val cashSoundVisibility = if (p.cashSound.isNotBlank()) android.view.View.VISIBLE else android.view.View.GONE
        cashSoundRow.visibility = cashSoundVisibility
        cashSoundDivider.visibility = cashSoundVisibility
        gs.settingsRow(R.drawable.ic_moon, C.PURPLE, "Quiet at night", "No sounds 22:00 – 06:00", switch = p.quietNight,
            onSwitch = { _, c -> p.quietNight = c })
        gs.settingsRow(R.drawable.ic_check, C.SUCCESS, "Sound when a bundle is sent", "Short happy chime", switch = p.okSound,
            onSwitch = { _, c -> p.okSound = c; if (c) Sounds.play(this, "ok") })
        gs.settingsRow(R.drawable.ic_warning, C.DANGER, "Sound when a send fails", "Short buzz", switch = p.failSound,
            onSwitch = { _, c -> p.failSound = c; if (c) Sounds.play(this, "fail") })
        gs.settingsRow(R.drawable.ic_settings, C.MUTED, "Big text", "Bigger letters and buttons", switch = p.bigText,
            onSwitch = { _, c -> p.bigText = c; recreate() })

        // ---------- app ----------
        page.settingsHeader("App")
        val g3 = page.settingsGroup()
        val miss = try { Health.problems(this).size } catch (e: Exception) { 0 }
        val total = try { Health.check(this) } catch (e: Exception) { emptyList() }
        g3.settingsRow(R.drawable.ic_check, if (miss == 0) C.SUCCESS else C.WARNING, "Setup check",
            if (total.isEmpty()) "Permissions, USSD, battery" else "${total.count { it.ok }}/${total.size} ready",
            subColor = if (miss == 0) C.SUCCESS else C.WARNING) { startActivity(Intent(this, PermissionsActivity::class.java)) }
        val themes = arrayOf("system", "light", "dark")
        val themeNames = arrayOf("Same as phone", "Light", "Dark")
        g3.settingsRow(R.drawable.ic_settings, C.MUTED, "Theme", value = themeNames[themes.indexOf(p.theme).coerceAtLeast(0)]) {
            MaterialAlertDialogBuilder(this).setTitle("Theme")
                .setSingleChoiceItems(themeNames, themes.indexOf(p.theme).coerceAtLeast(0)) { d, which ->
                    d.dismiss(); if (themes[which] != p.theme) { p.theme = themes[which]; C.init(this); recreate() } }
                .setNegativeButton("Cancel", null).show()
        }
        g3.settingsRow(R.drawable.ic_download, C.MUTED, "Updates", value = Config.APP_VERSION) { Updater.check(this) }
        g3.settingsRow(R.drawable.ic_bolt, C.PRIMARY, "Auto update", "Installs new versions when the phone is idle", switch = p.autoUpdate,
            onSwitch = { _, c -> p.autoUpdate = c })
        g3.settingsRow(R.drawable.ic_phone_call, C.INFO, "Change phone / uninstall", "Check unsynced items before leaving this phone") {
            PhoneMove.show(this)
        }
        g3.settingsRow(R.drawable.ic_wand, C.MUTED, "Advanced", "SMS senders, regex, USSD, test SMS") {
            startActivity(Intent(this, AdvancedSettingsActivity::class.java))
        }

        page.text("Log out", 15f, bold = true, color = C.DANGER).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(8))
            setOnClickListener {
                PhoneMove.show(this@SettingsActivity, logout = {
                        p.logout()
                        startActivity(Intent(this@SettingsActivity, LoginActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        finish()
                })
            }
        }
        portalHandler.post(portalWatcher)
    }
}
