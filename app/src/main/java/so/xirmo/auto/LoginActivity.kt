package so.xirmo.auto

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
        setContentView(scrollView)

        // --- Madaxa (header) ---
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.PRIMARY)
            setPadding(dp(24), dp(48), dp(24), dp(64))
        }
        root.addView(head)
        val top = head.row()
        top.icon(R.drawable.ic_sms, C.WHITE, 60)
        top.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f))
        head.text("Xirmo Data", 28f, bold = true, color = C.WHITE).setPadding(0, dp(14), 0, dp(2))
        head.text("Log in with your phone number and password.", 15f, color = alpha(C.WHITE, 225))
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            head.setPadding(dp(24), dp(40) + b.top, dp(24), dp(64))
            root.setPadding(0, 0, 0, b.bottom)
            insets
        }

        // --- Kaarka foomka ---
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = -dp(40) }
        }
        root.addView(wrap)
        phoneStatus(wrap, prefs)
        val form = wrap.card()

        val user = form.input("Phone number (or username)", prefs.userLogin)
        val pass = form.input("Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        val btn = form.button("Gal", R.drawable.ic_send) {}
        val err = form.text("", 14f, bold = true, color = C.DANGER)

        val info = wrap.card(bg = alpha(C.SUCCESS, 22), stroke = false)
        info.row().apply {
            icon(R.drawable.ic_check, C.SUCCESS, 34)
            text("Password-ka lama kaydiyo. PIN-ka SIM-ka kadib ayaad Settings ku gelinaysaa, telefoonkan keliya ayuuna ku jiraa.", 13f, color = C.TEXT)
                .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        wrap.text("Taleefan ID: ${prefs.deviceId.take(8)}", 11f, color = C.MUTED).gravity = Gravity.CENTER
        wrap.text("Rental receiver (Xirmo) ›", 12.5f, bold = true, color = C.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(4))
            setOnClickListener { RentalActivity.linkDialog(this@LoginActivity) }
        }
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
            btn.text = "Sug…"
            io.execute {
                val result: String? = try {
                    val res = Api.post(url, JSONObject()
                        .put("action", "login").put("username", u).put("password", p).put("device", prefs.deviceId).put("dk", 1))
                    if (res.optBoolean("ok")) {
                        val usr = res.getJSONObject("user")
                        prefs.serverUrl = ""
                        prefs.token = res.getString("token")
                        prefs.userLogin = usr.optString("username")
                        prefs.userName = usr.optString("name")
                        prefs.userRole = usr.optString("role")
                        prefs.lastSyncError = ""
                        prefs.loginAt = System.currentTimeMillis()
                        License.save(prefs, res.optJSONObject("license"), res.optLong("serverTime"), true)
                        val key = res.optString("deviceKey")
                        if (key.isNotBlank()) prefs.deviceKey = key
                        prefs.removedMsg = ""
                        val ends = res.optLong("sessionEnds")
                        prefs.sessionEnds = if (ends > 0) ends - prefs.serverOffset else 0L
                        res.optJSONObject("policy")?.let { prefs.lockMinutes = it.optInt("lockMinutes", 0) }
                        SettingsBackup.restore(prefs, res.optJSONObject("settings"))   // dib-u-rakibid: settings-kii hore
                        null
                    } else res.optString("message", "Login-ku wuu fashilmay")
                } catch (e: Exception) {
                    e.message ?: "Internet ama portal lama gaari karo"
                }
                main.post {
                    btn.isEnabled = true
                    btn.text = "Gal"
                    if (result == null) {
                        AppLock.markUnlocked(this)
                        SyncManager.start(this)
                        startActivity(Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        finish()
                    } else err.text = result
                }
            }
        }
    }

    /** Above the form: is this phone still sending while nobody is logged in — or was it removed? */
    private fun phoneStatus(wrap: LinearLayout, prefs: Prefs) {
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

