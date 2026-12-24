package so.xirmo.auto

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Shaashadda login-ka. Link-ga portal-ka waxa uu ku dhex jiraa app-ka (Config.PORTAL_URL),
 * markaas user-ku kaliya username iyo password ayuu gelinayaa.
 */
class LoginActivity : AppCompatActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        C.init(this)
        val prefs = Prefs(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scrollView = ScrollView(this).apply { isFillViewport = true; addView(root) }
        val screen = FrameLayout(this).apply {
            addView(scrollView, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        val chatFab = whatsAppFloatingButton { showWhatsAppChat() }
        screen.addView(chatFab, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.END or Gravity.BOTTOM).apply {
            setMargins(0, 0, dp(20), dp(20))
        })
        setContentView(screen)
        ViewCompat.setOnApplyWindowInsetsListener(screen) { _, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()).bottom
            (chatFab.layoutParams as FrameLayout.LayoutParams).bottomMargin = dp(18) + bottom
            insets
        }

        // --- Header: brand gradient, logo, tagline, chips ---
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(C.shade(C.PRIMARY2, 0.15f), C.PRIMARY2, C.shade(C.PRIMARY2, -0.45f)))
            setPadding(dp(26), dp(48), dp(26), dp(70))
        }
        root.addView(head)
        head.addView(android.widget.TextView(this).apply {
            text = "X"; textSize = 30f; gravity = Gravity.CENTER; typeface = C.boldFace; setTextColor(C.PRIMARY2); elevation = dp(8f)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(20f); setColor(C.WHITE) }
        }, LinearLayout.LayoutParams(dp(64), dp(64)))
        head.text("XIRMO DATA", 30f, bold = true, color = C.WHITE).setPadding(0, dp(18), 0, dp(2))
        head.text("Bundles sent automatically — 24/7", 15f, color = alpha(C.WHITE, 220))
        val chips = com.google.android.material.chip.ChipGroup(this).apply { chipSpacingHorizontal = dp(6); setPadding(0, dp(12), 0, 0) }
        head.addView(chips)
        listOf("⚡ Auto send", "💰 EVC · eDahab · Zaad", "🔒 Secure").forEach { t ->
            chips.addView(android.widget.TextView(this).apply { text = t; textSize = 12f; typeface = C.boldFace; setTextColor(C.WHITE); setPadding(dp(11), dp(5), dp(11), dp(5))
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(14f); setColor(0x26FFFFFF) } })
        }
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            head.setPadding(dp(26), dp(40) + b.top, dp(26), dp(70))
            root.setPadding(0, 0, 0, b.bottom)
            insets
        }

        // --- Form card over the header ---
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = -dp(44) }
        }
        root.addView(wrap)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(22), dp(20), dp(20)); elevation = dp(10f)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(26f); setColor(C.CARD) }
        }
        wrap.addView(form, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
        form.text(if (prefs.userLogin.isNotBlank()) "Welcome back 👋" else "Log in", 21f, bold = true).setPadding(0, 0, 0, dp(4))
        phoneStatus(form, prefs)

        val user = form.input("Phone number (or username)", prefs.userLogin)
        val pass = form.input("Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        pass.typeface = user.typeface   // no monospace in the password box
        (pass.parent?.parent as? com.google.android.material.textfield.TextInputLayout)?.endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_PASSWORD_TOGGLE

        val bioOk = try { androidx.biometric.BiometricManager.from(this).canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS } catch (_: Exception) { false }
        val opts = form.row().apply { setPadding(dp(2), dp(10), dp(2), dp(4)) }
        val remember = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = L(if (bioOk) "Remember me (fingerprint)" else "Remember me"); textSize = 13f; isChecked = prefs.savedLogin.isNotBlank() || bioOk; setTextColor(C.TEXT) }
        opts.addView(remember, LinearLayout.LayoutParams(0, WRAP, 1f))
        opts.text("Forgot password?", 13f, bold = true, color = C.PRIMARY).setOnClickListener {
            try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Config.PORTAL_URL.substringBeforeLast("/") + "/#forgot"))) } catch (_: Exception) {} }

        val btn = form.button("Log in", null) {}
        btn.textSize = 16f
            val portalProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(C.PRIMARY)
                visibility = View.GONE
            }
            form.addView(portalProgress, LinearLayout.LayoutParams(MATCH, dp(4)).apply { topMargin = dp(12) })
            val portalState = form.text(
                "🔒  Secure portal · ${android.net.Uri.parse(Config.PORTAL_URL).host.orEmpty()}",
                12f, bold = true, color = C.SUCCESS
            ).apply { setPadding(0, dp(10), 0, dp(2)) }
        val err = form.text("", 14f, bold = true, color = C.DANGER)
        // fingerprint: fills the saved login and logs in
        if (bioOk && prefs.savedLogin.contains('\n')) form.button("☝  Log in with fingerprint", null, outlined = true) {
            val bp = androidx.biometric.BiometricPrompt(this, androidx.core.content.ContextCompat.getMainExecutor(this), object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                    val (u, pw) = prefs.savedLogin.split('\n', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    user.setText(u); pass.setText(pw); btn.performClick()
                }
            })
            bp.authenticate(androidx.biometric.BiometricPrompt.PromptInfo.Builder().setTitle(L("Log in to XIRMO DATA"))
                .setSubtitle(L("Touch the sensor")).setNegativeButtonText(L("Use password")).build())
        }

        wrap.text("New shop? Start free trial", 13f, bold = true, color = C.PRIMARY).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(2))
            setOnClickListener { try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Config.PORTAL_URL.substringBeforeLast("/") + "/#signup"))) } catch (_: Exception) {} }
        }
        wrap.text("v${Config.APP_VERSION} · Phone ID ${prefs.deviceId.take(8)} · PIN stays on this phone", 11f, color = C.MUTED).gravity = Gravity.CENTER
        wrap.text("Developed by ${Config.DEVELOPER}", 11.5f, bold = true, color = C.PRIMARY).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
            setOnClickListener { try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(Config.DEVELOPER_URL))) } catch (e: Exception) {} }
        }

        // Promotion-ka superadmin-ka (tusaale "Ku biir kirada sanadlaha") — dadka cusub
        val promoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        wrap.addView(promoBox)
        Config.PORTAL_URL.takeIf { it.startsWith("https://") }?.let { url ->
            io.execute {
                val list = try { Announce.parse(Api.post(url, JSONObject().put("action", "promo")).optJSONArray("announcements")) }
                    catch (e: Exception) { emptyList() }
                main.post { list.forEach { a -> Announce.card(this, promoBox, a, null) } }
            }
        }

        btn.setOnClickListener {
            val u = user.text.toString().trim()
            val p = pass.text.toString()
            val url = Config.PORTAL_URL   // link-ga portal-ka wuxuu ku dhex jiraa app-ka (server kale lama dooran karo)
            err.text = ""
            if (u.isBlank() || p.isBlank()) { err.text = "Enter your phone number and password"; return@setOnClickListener }

            btn.isEnabled = false
            btn.text = L("Connecting…")
            portalState.text = L("Connecting securely to the portal…")
            portalState.setTextColor(C.INFO)
            portalProgress.visibility = View.VISIBLE
            io.execute {
                var portalReached = false
                val result: String? = try {
                    val started = android.os.SystemClock.elapsedRealtime()
                    val res = Api.post(url, JSONObject()
                        .put("action", "login").put("username", u).put("password", p).put("device", prefs.deviceId).put("dk", 1)
                        .put("model", android.os.Build.MODEL ?: "").put("hw", prefs.hw))
                    val received = android.os.SystemClock.elapsedRealtime()
                    portalReached = true
                    if (res.optBoolean("ok")) {
                        val usr = res.getJSONObject("user")
                        val tenant = res.getString("tenantId")
                        require(tenant.isNotBlank() || usr.optString("role") == "superadmin") {
                            "The portal did not identify this company."
                        }
                        val previousTenant = prefs.licenseTenant
                        val sameLogin = prefs.userLogin == usr.optString("username")
                        val changingCompany = previousTenant.isNotBlank() && previousTenant != tenant
                        synchronized(SessionGuard) {
                            val local = Db.get(this).pendingPhoneData(previousTenant)
                            val unresolved = local.queued > 0 || local.sends > 0 ||
                                QueueManager.current?.kind == "send" || prefs.pendingAcks.isNotBlank() ||
                                prefs.pendingCustomers.isNotBlank() || JSONArray(prefs.pendingCustomerOps).length() > 0 ||
                                JSONArray(prefs.pendingBundleOps).length() > 0 || JSONArray(prefs.pendingRent).length() > 0
                            require(!unresolved || (!changingCompany && (previousTenant.isNotBlank() || sameLogin))) {
                                "Pending sends must be reviewed under the original company before changing accounts."
                            }
                            if (changingCompany) {
                                prefs.licenseClock = ""
                                prefs.licenseExpires = 0L
                            }
                            prefs.licenseTenant = tenant
                        }
                        prefs.serverUrl = ""
                        prefs.userLogin = usr.optString("username")
                        prefs.userName = usr.optString("name")
                        prefs.userRole = usr.optString("role")
                        prefs.lastSyncError = ""
                        prefs.loginAt = System.currentTimeMillis()
                        synchronized(SessionGuard) {
                            License.save(this, prefs, res.optJSONObject("license"), res.optLong("serverTime"), true, started, received)
                        }
                        prefs.removedMsg = ""
                        val ends = res.optLong("sessionEnds")
                        prefs.sessionEnds = if (ends > 0) ends - prefs.serverOffset else 0L
                        res.optJSONObject("policy")?.let { prefs.lockMinutes = it.optInt("lockMinutes", 0) }
                        SettingsBackup.restore(prefs, res.optJSONObject("settings"))   // dib-u-rakibid: settings-kii hore
                        synchronized(SessionGuard) {
                            if (WalletProtocol.ENABLED) prefs.walletTenantId = ""
                            prefs.token = res.getString("token")
                            res.optString("deviceKey").takeIf { it.isNotBlank() }?.let { prefs.deviceKey = it }
                            prefs.phoneSessionInvalid = false
                        }
                        try { History.restore(this, prefs) } catch (_: Exception) {}       // dib-u-rakibid: payments of the last 30 days
                        null
                    } else res.optString("message", "Login-ku wuu fashilmay")
                } catch (e: Exception) {
                    e.message ?: "Can't reach internet or portal"
                }
                main.post {
                    btn.isEnabled = true
                    btn.text = L("Log in")
                    portalProgress.visibility = View.GONE
                    if (result == null) {
                        prefs.savedLogin = if (remember.isChecked) user.text.toString().trim() + "\n" + pass.text.toString() else ""
                        AppLock.markUnlocked(this)
                        SyncManager.start(this)
                        startActivity(Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        finish()
                    } else {
                        err.text = result
                        portalState.text = if (portalReached) L("Portal reached · check your sign-in details")
                            else L("Could not reach the portal · check your internet")
                        portalState.setTextColor(if (portalReached) C.WARNING else C.DANGER)
                    }
                }
            }
        }
    }

    /** Above the form: is this phone still sending while nobody is logged in — or was it removed? */
    private fun phoneStatus(wrap: LinearLayout, prefs: Prefs) {
        if (prefs.phoneSessionInvalid) {
            val c = wrap.card(bg = alpha(C.DANGER, 26), stroke = false)
            c.text("Phone session expired — log in again to resume sending.", 13f, color = C.TEXT)
            return
        }
        if (prefs.removedMsg.isNotBlank()) {
            val c = wrap.card(bg = alpha(C.DANGER, 26), stroke = false)
            c.text("⛔ Phone stopped — not sending bundles", 15f, bold = true, color = C.DANGER)
            c.text(prefs.removedMsg + "\nOrders that arrive now stay in the portal's Waiting list. Log in to use this phone again (the admin may need to allow it).", 13f, color = C.TEXT)
            return
        }
        if (prefs.deviceKey.isBlank()) return
        val active = License.active(prefs)
        val today = try {
            val c = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
            Db.get(this).countSince(Status.DONE, c.timeInMillis)
        } catch (e: Exception) { 0 }
        val ago = if (prefs.lastSyncOk > 0) ((System.currentTimeMillis() - prefs.lastSyncOk) / 60000L).coerceAtLeast(0) else -1
        val c = wrap.card(bg = alpha(if (active) C.SUCCESS else C.DANGER, 26), stroke = false)
        c.text(if (active) "🟢 Still sending in the background" else "⛔ Not sending — " + License.title(License.state(prefs)), 15f, bold = true, color = if (active) C.SUCCESS else C.DANGER)
        c.text("$today bundles today" + (if (ago >= 0) " · portal updated ${if (ago < 1) "just now" else "$ago min ago"}" else "") +
            "\nYour session ended. Sales, settings and customers are hidden until you log in.", 13f, color = C.TEXT)
    }
}

